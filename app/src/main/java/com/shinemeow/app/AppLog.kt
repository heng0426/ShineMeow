package com.shinemeow.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/* =====================================================================
 *  AppLog — 可导出的运行日志（2026-10-23）
 *  ---------------------------------------------------------------------
 *  为什么不用 logcat：相机连着时手机没有 adb 通道，出了问题只能事后回忆；
 *  而"换机型适配"这类问题恰恰要在真机上复现，必须能把现场带回来。
 *
 *  结构：
 *    · 内存环形队列（保留最近 MAX_LINES 行，供 App 内查看/即时导出）
 *    · 会话文件 filesDir/logs/app-<时间>.log（逐行 flush，崩溃最多丢当前行）
 *    · 崩溃兜底：UncaughtExceptionHandler 写 E/CRASH + 单独 crash-*.txt
 *    · 卡顿兜底：看门狗监控主线程心跳，>2.5s 记 W/ANR 并附主线程堆栈
 *    · 导出：zip 内含 app.log / device.txt / session.txt / settings.txt / crashes/
 *
 *  级别（5 档，与 logcat 同名）：
 *    V 详细（帧级/循环内，默认不写文件，仅 logcat）
 *    D 调试（开发期细节，默认写文件但导出时保留）
 *    I 信息（状态机推进、连接阶段、参数读写结果 —— **排查主力**）
 *    W 警告（可恢复失败：一次重试、某属性被拒、降级路径）
 *    E 错误（功能失败 / 未捕获异常）
 *  ---------------------------------------------------------------------
 *  ⚠️ 所有条目单行化（消息里的换行转成 " ⏎ "），栈单独成缩进行：导出后可直接 grep。
 * ===================================================================== */

object AppLog {
    private const val MAX_LINES = 5000
    private const val MAX_FILE_BYTES = 2L * 1024 * 1024
    private const val KEEP_SESSIONS = 4
    private const val WATCHDOG_GAP_MS = 2500L

    const val V = 'V'
    const val D = 'D'
    const val I = 'I'
    const val W = 'W'
    const val E = 'E'

    private val lock = Any()
    private val ring = ArrayDeque<String>(MAX_LINES)
    private val fileFmt = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.US)
    private fun nowFileStamp(): String = java.time.LocalDateTime.now().format(fileFmt)

    private class DayCache(val epochDay: Long, val text: String)
    /* 不可变对象一次发布：彻底避免 dayKey 先于 dayStr 更新导致跨零点并发读错日期 */
    @Volatile private var dayCache = DayCache(Long.MIN_VALUE, "")
    private val tz = java.util.TimeZone.getDefault()

    /* ---------- 异步落盘（2026-10-23：不能让日志拖慢主线程） ----------
     * 原来每条日志都在**调用线程**上 write + flush：主线程打一条日志就是一次磁盘 syscall
     * （实测 0.1~1ms），滑动手势那几十条日志会让一帧直接超预算。
     * 现在：调用方只做「拼字符串 + 进环形缓冲 + 塞队列」(≈1µs)，真正的 IO 由一个
     * 守护线程批量做——取到一条后把队列里现有的全取走，**一批 flush 一次**。 */
    private const val QUEUE_CAP = 4096
    /** 队列元素：logcat 镜像也由写线程发出（主线程只入队，≈几微秒） */
    private class Entry(
        val line: String?,          // 已格式化的文件行；toFile=false 时为 null
        val level: Char,
        val tag: String,
        val msg: String,
        val tr: Throwable?,
        val toFile: Boolean
    )

    private val queue = java.util.concurrent.LinkedBlockingQueue<Entry>(QUEUE_CAP)
    private val dropped = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var writing = false
    /** 最近一次 log() 调用耗时（微秒），用于自检"日志本身贵不贵" */
    @Volatile private var lastCostUs = 0L

    @Volatile private var appCtx: Context? = null
    @Volatile private var out: BufferedWriter? = null
    @Volatile private var sessionFile: File? = null
    @Volatile private var sessionTag = ""
    @Volatile private var inited = false

    /** 同时写 logcat（开发时开，正式包也建议开：adb 在时更直观） */
    @Volatile var logcat = true

    /* 日志记录始终开启（2026-10-24 用户要求：删掉"记录日志"总开关）。
     * 原 `enabled` 总开关连同 applyEnabled / prefs 键一起删除：日志是本项目现场排障的唯一通道
     * （相机连着时没有 adb），关掉等于自断后路。详细日志开关（verbose）仍然保留。 */

    /** 低于该级别不写文件/环形队列（V 默认仅 logcat，避免帧级日志撑爆文件） */
    @Volatile var fileMinLevel: Char = D
    /** 详细日志：V 级（逐帧/逐块明细）也写文件。设置页开关，默认关 —— 开后会明显变大 */
    @Volatile var verbose = false

    /** 级别优先级：**数字越大越严重**。⚠️ 不能直接比字符 —— ASCII 里 `'V'(86) > 'I'(73)`，
     *  用 `level >= fileMinLevel` 会得到反的结果：`fileMinLevel='V'`（详细日志开）时
     *  I/W/E 全被判成"低于阈值"而不写文件（2026-10-24 实测踩到：开详细日志后文件里
     *  只剩 V 行和会话头，`日志记录已关闭` 那条凭空消失）。
     *  未知字符给 99：`fileMinLevel='Z'` 可作"文件全关"的自检手段。 */
    private fun prio(c: Char): Int = when (c) {
        V -> 2
        D -> 3
        I -> 4
        W -> 5
        E -> 6
        else -> 99
    }
    /** 设置页/VM 调用：切换详细日志（同步改文件级别下限）。
     *  ⚠️ 不能叫 `setVerbose` —— `var verbose` 自动生成的 setter 会与它 JVM 签名冲突（同 §9 主题模式那坑） */
    fun applyVerbose(on: Boolean) {
        verbose = on
        fileMinLevel = if (on) V else D
        // 自身留痕：这条本身就是 V 级 —— 文件里出现它，就证明 V 级确实在落盘
        if (on) v("LOG", "详细日志已开启：V 级（逐帧取景 / 逐块下载）开始写入文件")
    }

    /** VM 注入：导出时输出当前相机/连接现场（型号、序列号、通道、IP、能力数等） */
    @Volatile var sessionSnapshot: (() -> String)? = null

    // ---------------------------------------------------------------- init

    fun init(ctx: Context) {
        if (inited) return
        synchronized(lock) {
            if (inited) return
            inited = true
            appCtx = ctx.applicationContext
            sessionTag = nowFileStamp()
            openSessionFileLocked()
            startWriter()
            installCrashHandler()
            startWatchdog()
        }
        i("SESSION", "==== 日志开始 ${sessionTag} ====")
        i("SESSION", deviceHeader())
    }

    private fun logDir(): File =
        File(appCtx?.filesDir ?: File("/data/local/tmp"), "logs").apply { mkdirs() }

    private fun crashDir(): File =
        File(appCtx?.filesDir ?: File("/data/local/tmp"), "crash").apply { mkdirs() }

    private fun openSessionFileLocked() {
        try {
            val dir = logDir()
            // 清理旧会话：只留最近 KEEP_SESSIONS-1 个（本次新建的算一个）
            dir.listFiles { f -> f.name.startsWith("app-") && f.name.endsWith(".log") }
                ?.sortedByDescending { it.name }
                ?.drop(KEEP_SESSIONS - 1)
                ?.forEach { it.delete() }
            val f = File(dir, "app-$sessionTag.log")
            sessionFile = f
            out = BufferedWriter(OutputStreamWriter(FileOutputStream(f, true), "UTF-8"), 8 * 1024)
        } catch (t: Throwable) {
            out = null
        }
    }

    // ------------------------------------------------------------- 写入口

    fun v(tag: String, msg: String) = log(V, tag, msg, null)
    fun d(tag: String, msg: String) = log(D, tag, msg, null)
    fun i(tag: String, msg: String) = log(I, tag, msg, null)
    fun w(tag: String, msg: String) = log(W, tag, msg, null)
    fun e(tag: String, msg: String) = log(E, tag, msg, null)
    fun v(tag: String, msg: String, tr: Throwable) = log(V, tag, msg, tr)
    fun d(tag: String, msg: String, tr: Throwable) = log(D, tag, msg, tr)
    fun i(tag: String, msg: String, tr: Throwable) = log(I, tag, msg, tr)
    fun w(tag: String, msg: String, tr: Throwable) = log(W, tag, msg, tr)
    fun e(tag: String, msg: String, tr: Throwable) = log(E, tag, msg, tr)

    /** 结构化事件：`AppLog.event("CONN", "usb.open", "rc" to rc, "dt" to 214)`
     *  → `I/CONN usb.open rc=0x2001 dt=214`。跨机型对比时按事件名 grep 最省事。 */
    fun event(tag: String, name: String, vararg kv: Pair<String, Any?>) {
        log(I, tag, name + " " + kv.joinToString(" ") { "${it.first}=${render(it.second)}" }, null)
    }

    private fun render(v: Any?): String = when (v) {
        null -> "null"
        is String -> if (v.isEmpty() || v.any { it == ' ' || it == '=' || it == '|' }) "\"$v\"" else v
        else -> v.toString()   // 协议码请调用方自行 "0x%04x".format(rc)：这里统一十进制，避免计数被当码
    }

    private fun levelName(c: Char) = when (c) {
        V -> "V"; D -> "D"; I -> "I"; W -> "W"; else -> "E"
    }

    /** 记一条日志。**调用方线程只做**：判级别 / 拼行 / 进环形缓冲 / 入队（≈几微秒）。
     *  logcat 镜像与文件 IO 全部在写线程完成 —— 主线程打日志不再碰磁盘和 logd。 */
    private fun log(level: Char, tag: String, msg: String, tr: Throwable?) {
        val t0 = System.nanoTime()
        val toFile = prio(level) >= prio(fileMinLevel)
        if (!toFile && !logcat) {
            lastCostUs = (System.nanoTime() - t0) / 1000
            return
        }
        var line: String? = null
        if (toFile) {
            val head = fmtTime(System.currentTimeMillis())
            line = "$head ${levelName(level)}/$tag [${Thread.currentThread().name}] ${msg.replace('\n', '⏎')}"
            // 环形缓冲同步写（内存操作）：崩溃时 recentLines 一定拿得到
            synchronized(lock) {
                ring.addLast(line)
                while (ring.size > MAX_LINES) ring.removeFirst()
            }
        }
        if (!queue.offer(Entry(line, level, tag, msg, tr, toFile))) dropped.incrementAndGet()
        lastCostUs = (System.nanoTime() - t0) / 1000
    }

    /** 写线程：阻塞取一条 → 把队列里现有的全取走 → logcat 镜像 + 批量写文件，
     *  **一批只 flush 一次**。这样高频日志（滑动/取景）从"每条一次 syscall"变成"一批一次"。 */
    private fun startWriter() {
        Thread({
            val batch = ArrayList<Entry>(256)
            while (true) {
                try {
                    val first = queue.take()
                    batch.clear()
                    batch.add(first)
                    queue.drainTo(batch, 511)
                    writing = true
                    try {
                        // ① logcat 镜像（与文件同序；logd 本身异步，但别占主线程）
                        if (logcat) for (e in batch) logToLogcat(e)
                        // ② 文件（只有 toFile 的条目才写）
                        val w = out
                        if (w != null && batch.any { it.toFile }) {
                            for (e in batch) {
                                val l = e.line ?: continue
                                w.write(l); w.newLine()
                                e.tr?.let { t ->
                                    for (sl in stackOf(t).split('\n')) {
                                        w.write("    | "); w.write(sl); w.newLine()
                                    }
                                }
                            }
                            w.flush()
                            rotateIfNeeded(w)
                        }
                    } finally {
                        writing = false
                    }
                } catch (_: InterruptedException) {
                    return@Thread
                } catch (_: Throwable) {
                    try { out?.close() } catch (_: Throwable) {}
                    out = null
                }
            }
        }, "applog-writer").apply { isDaemon = true }.start()
    }

    private fun logToLogcat(e: Entry) {
        try {
            when (e.level) {
                V -> android.util.Log.v(e.tag, e.msg, e.tr)
                D -> android.util.Log.d(e.tag, e.msg, e.tr)
                I -> android.util.Log.i(e.tag, e.msg, e.tr)
                W -> android.util.Log.w(e.tag, e.msg, e.tr)
                else -> android.util.Log.e(e.tag, e.msg, e.tr)
            }
        } catch (_: Throwable) {
        }
    }

    /** 文件超限：轮转覆盖 -2.log 后继续写原文件名（单会话封顶 2×MAX_FILE_BYTES，避免无限占盘） */
    private fun rotateIfNeeded(w: BufferedWriter) {
        val f = sessionFile ?: return
        if (f.length() <= MAX_FILE_BYTES) return
        val roll = File(f.parentFile, f.name.removeSuffix(".log") + "-2.log")
        try {
            w.flush(); w.close()
            if (roll.exists()) roll.delete()
            out = if (f.renameTo(roll)) {
                BufferedWriter(OutputStreamWriter(FileOutputStream(f, true), "UTF-8"), 8 * 1024)
            } else {
                BufferedWriter(OutputStreamWriter(FileOutputStream(f, false), "UTF-8"), 8 * 1024)
            }
        } catch (_: Throwable) {
            out = null
        }
    }

    /** 等队列落盘（导出 / 崩溃前调用）：只等队列空且写线程空闲，不直接碰 writer。
     *  ⚠️ 不要在主线程长时间调用；崩溃处理里最多等 300ms。 */
    fun flushSync(timeoutMs: Long = 400) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while ((queue.isNotEmpty() || writing) && System.currentTimeMillis() < deadline) {
            try {
                Thread.sleep(5)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    /** 自检用：队列/丢弃/单次调用耗时 */
    fun stats(): String =
        "队列=${queue.size}/$QUEUE_CAP 丢弃=${dropped.get()} 写日志=${if (out != null) "在" else "停"} 单次=${lastCostUs}us"

    /** `yyyy-MM-dd HH:mm:ss.SSS`：纯整数拼装，日期前缀按天不可变发布缓存。 */
    private fun fmtTime(now: Long): String {
        val local = now + tz.getOffset(now)
        val sec = Math.floorDiv(local, 1000L)
        val epochDay = Math.floorDiv(sec, 86_400L)
        var dc = dayCache
        if (dc.epochDay != epochDay) {
            dc = DayCache(epochDay, java.time.LocalDate.ofEpochDay(epochDay).toString())
            dayCache = dc
        }
        val sod = sec - epochDay * 86_400L
        val h = sod / 3600
        val m = (sod % 3600) / 60
        val s = sod % 60
        val ms = Math.floorMod(local, 1000L)
        val sb = StringBuilder(23)
        sb.append(dc.text).append(' ')
        p2(sb, h.toInt()); sb.append(':')
        p2(sb, m.toInt()); sb.append(':')
        p2(sb, s.toInt()); sb.append('.')
        sb.append(((ms / 100).toInt())).append(((ms / 10 % 10).toInt())).append((ms % 10).toInt())
        return sb.toString()
    }

    private fun p2(sb: StringBuilder, v: Int) {
        if (v < 10) sb.append('0')
        sb.append(v)
    }

    private fun stackOf(t: Throwable): String = try {
        android.util.Log.getStackTraceString(t).trim().take(4000)
    } catch (_: Throwable) {
        t.toString()
    }

    // ------------------------------------------------------------- 崩溃/卡顿

    private fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, ex ->
            try {
                val st = stackOf(ex)
                e("CRASH", "未捕获异常 thread=${t.name} type=${ex.javaClass.name} msg=${ex.message}\n$st")
                // 进程马上要死：先把队列逼空（最多等 300ms），崩溃前的日志才进得了 app.log
                flushSync(300)
                val f = File(crashDir(), "crash-${nowFileStamp()}.txt")
                f.writeText(buildString {
                    appendLine(deviceHeader())
                    appendLine("thread=${t.name}")
                    appendLine("type=${ex.javaClass.name} msg=${ex.message}")
                    appendLine("---- 崩溃前最后 80 行日志 ----")
                    recentLines(80).forEach { appendLine(it) }
                    appendLine("---- 异常栈 ----")
                    appendLine(st)
                })
                crashDir().listFiles { cf -> cf.name.startsWith("crash-") }
                    ?.sortedByDescending { it.name }
                    ?.drop(10)
                    ?.forEach { it.delete() }
            } catch (_: Throwable) {
            }
            prev?.uncaughtException(t, ex)
        }
    }

    /** 看门狗：主线程 2.5s 内没心跳 → 记一条 W/ANR 并附主线程堆栈（排查卡死/无响应） */
    private fun startWatchdog() {
        val h = Handler(Looper.getMainLooper())
        val beat = java.util.concurrent.atomic.AtomicLong(SystemClock.uptimeMillis())
        val ticker = object : Runnable {
            override fun run() {
                beat.set(SystemClock.uptimeMillis())
                h.postDelayed(this, 500)
            }
        }
        h.post(ticker)
        Thread({
            var lastReport = 0L
            var prevWake = SystemClock.uptimeMillis()
            while (true) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                val now = SystemClock.uptimeMillis()
                // 进程被系统冻结（Android 12+ Cached App Freezer）后解冻：sleep(1000) 实际跨度远超 2.5s，
                // 属于整进程冻结而非主线程单独阻塞，刷新心跳避免误报假 ANR。
                if (now - prevWake > WATCHDOG_GAP_MS) {
                    beat.set(now)
                    prevWake = now
                    continue
                }
                prevWake = now
                val gap = now - beat.get()
                if (gap > WATCHDOG_GAP_MS && now - lastReport > 5000) {
                    lastReport = now
                    val main = try {
                        Looper.getMainLooper().thread.stackTrace
                    } catch (_: Throwable) { null }
                    val frames = main?.take(20)?.joinToString("\n") { "at $it" } ?: "(取不到主线程栈)"
                    w("ANR", "主线程 ${gap}ms 无心跳\n$frames")
                }
            }
        }, "applog-watchdog").apply { isDaemon = true }.start()
    }

    // ------------------------------------------------------------- 现场快照

    fun deviceHeader(): String {
        val ctx = appCtx
        val ver = try {
            val pi = ctx?.packageManager?.getPackageInfo(ctx.packageName, 0)
            "${pi?.versionName}(${pi?.longVersionCode})"
        } catch (_: Throwable) {
            "?"
        }
        val mem = try {
            val am = ctx?.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
            "total=${mi.totalMem / 1048576}MB avail=${mi.availMem / 1048576}MB low=${mi.lowMemory}"
        } catch (_: Throwable) {
            "?"
        }
        val dm = ctx?.resources?.displayMetrics
        return "app=$ver pkg=${ctx?.packageName} | ${Build.MANUFACTURER}/${Build.BRAND} ${Build.MODEL} " +
            "(${Build.DEVICE}) | Android ${Build.VERSION.RELEASE}(SDK ${Build.VERSION.SDK_INT}) " +
            "| abi=${Build.SUPPORTED_ABIS.joinToString(",")} | 屏幕=${dm?.widthPixels}x${dm?.heightPixels}" +
            "@${dm?.densityDpi}dpi | $mem | uptime=${SystemClock.elapsedRealtime() / 1000}s"
    }

    private fun settingsDump(): String {
        val ctx = appCtx ?: return "(无 context)"
        val p = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        return buildString {
            appendLine("# 设置快照（SharedPreferences \"cfg\"，键=值）")
            p.all.toSortedMap().forEach { (k, v) ->
                // 相机 IP 不是敏感信息，但统一脱敏容易误伤排查；这里原样保留并标注
                appendLine("$k = ${v ?: "null"}${if (k == "camera_ip") "   # 上次连接相机 IP" else ""}")
            }
        }
    }

    // ------------------------------------------------------------- 导出

    /** 导出打包：app.log（最近两个会话）+ device.txt + session.txt + settings.txt + crashes/
     *  返回 zip 文件（失败返回 null）。调用方负责分享。 */
    fun export(ctx: Context): File? {
        init(ctx)
        val outDir = File(ctx.cacheDir, "logs").apply { mkdirs() }
        // 清理过旧的导出 zip，只保留最近 2 份
        outDir.listFiles { f -> f.name.startsWith("shinemeow-log-") && f.name.endsWith(".zip") }
            ?.sortedByDescending { it.name }
            ?.drop(2)
            ?.forEach { it.delete() }
        val zip = File(outDir, "shinemeow-log-${nowFileStamp()}.zip")
        try {
            flushSync(600)   // 先把队列里待写的日志落盘，否则包里会少最后几十行
            ZipOutputStream(FileOutputStream(zip).buffered()).use { zos ->
                fun put(name: String, text: String) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(text.toByteArray())
                    zos.closeEntry()
                }
                fun putFile(name: String, f: File) {
                    zos.putNextEntry(ZipEntry(name))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
                put("README.txt", readmeText())
                put("device.txt", deviceHeader())
                put("session.txt", sessionSnapshot?.invoke() ?: "(无会话快照)")
                put("settings.txt", settingsDump())
                // 最近两个会话文件（含滚动文件），旧的太远意义不大
                logDir().listFiles { f -> f.name.startsWith("app-") && f.name.endsWith(".log") }
                    ?.sortedByDescending { it.name }?.take(2)?.forEach { putFile("logs/${it.name}", it) }
                crashDir().listFiles { f -> f.name.startsWith("crash-") }
                    ?.sortedByDescending { it.name }?.take(5)?.forEach { putFile("crashes/${it.name}", it) }
                put("logs/app-recent-${MAX_LINES}.txt", recentLines(MAX_LINES).joinToString("\n"))
            }
            i("LOG", "日志已导出 → ${zip.absolutePath}（${zip.length() / 1024}KB）")
            return zip
        } catch (t: Throwable) {
            e("LOG", "日志导出失败: ${t.message}", t)
            return null
        }
    }

    /** 另存到公共「下载/ShineMeow日志/」（不走分享面板，用户事后能自己找得到）。
     *  Android 10+ 走 MediaStore；9 及以下落到应用外部目录。返回可读路径/Uri 字符串。 */
    fun exportToDownloads(ctx: Context): String? {
        val zip = export(ctx) ?: return null
        return try {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, zip.name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                    put(
                        android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        "Download/ShineMeow日志"
                    )
                    put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return null
                try {
                    val outStream = ctx.contentResolver.openOutputStream(uri)
                        ?: throw java.io.IOException("无法打开日志输出流")
                    outStream.use { o -> zip.inputStream().use { it.copyTo(o) } }
                    val updated = ctx.contentResolver.update(
                        uri,
                        android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0)
                        },
                        null, null
                    )
                    if (updated <= 0) throw java.io.IOException("解除日志 pending 失败")
                } catch (t: Throwable) {
                    runCatching { ctx.contentResolver.delete(uri, null, null) }
                    throw t
                } finally {
                    zip.delete()
                }
                i("LOG", "日志已保存到 下载/ShineMeow日志/${zip.name}")
                "下载/ShineMeow日志/${zip.name}"
            } else {
                val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "logs").apply { mkdirs() }
                val dst = File(dir, zip.name)
                zip.copyTo(dst, overwrite = true)
                zip.delete()
                i("LOG", "日志已保存到 ${dst.absolutePath}（${dst.length() / 1024}KB）")
                dst.absolutePath
            }
        } catch (t: Throwable) {
            e("LOG", "保存日志到下载失败: ${t.message}", t)
            null
        }
    }

    private fun readmeText(): String = """        # 拾影喵 运行日志包
        生成时间：${Date()}
        应用：${deviceHeader()}

        ## 文件说明
        - logs/app-*.log        本次与上次会话的完整日志（按时间顺序，最新在最后）
        - logs/app-recent.txt   内存中保留的最近 $MAX_LINES 行（纯文本，便于快速 grep）
        - device.txt            手机/系统/应用版本等环境信息
        - session.txt           导出时的连接现场（相机型号/序列号/通道/IP/能力数等）
        - settings.txt          全部设置项当前值（排查"某项功能没生效"）
        - crashes/*.txt         未捕获异常（若有）

        ## 日志格式
        MM-dd HH:mm:ss.SSS 级别/分类 [线程] 消息
        级别：V 详细 / D 调试 / I 信息 / W 警告 / E 错误
        分类：SESSION 会话 · DEV 设备识别 · CONN 连接 · PTP 协议 · PARAM 参数 ·
              GRID 网格/枚举 · DL 下载 · VIDEO 视频 · UI 界面 · PERF 性能 ·
              CRASH 崩溃 · ANR 卡顿 · LOG 日志自身

        ## 常见排查检索
        - 连接失败：grep "CONN\|discover\|OpenSession\|握手"
        - 换机型不适配：grep "DEV\|能力查询\|不支持\|0x2005\|0x200A\|0x200F"
        - 参数写不进：grep "PARAM\|写值\|读回"
        - 崩溃：grep "E/CRASH" 或看 crashes/
        - 卡顿：grep "W/ANR"
    """.trimIndent()

    fun recentLines(n: Int): List<String> = synchronized(lock) {
        ring.toList().takeLast(n)
    }
}
