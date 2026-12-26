package com.shinemeow.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.os.SystemClock
import android.net.nsd.NsdServiceInfo
import android.provider.MediaStore
import android.provider.DocumentsContract
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import java.util.concurrent.ConcurrentLinkedDeque
import kotlin.math.roundToInt

/** 照片行：预览位图异步填充（原生会话单通道，必须串行取块）
 *  fileNo：真实文件编号（文件名去扩展名，如 "DSC_1234"；USB 枚举提供，Wi-Fi 枚举为 null），
 *  是 RAW+JPG 合并配对的精确键 —— 尼康同一张的 JPG/NEF 同名不同扩展名。 */
class PhotoRow(val name: String, val handle: Int, val type: String, val stamp: String,
               val fileNo: String? = null,
               /** U 盘 / 读卡器：SAF document Uri。非空 = 字节来源不是 PTP 会话 */
               val sourceUri: android.net.Uri? = null,
               /** 文件大小（U 盘枚举时从 SAF COLUMN_SIZE 取，作下载进度分母） */
               val sizeBytes: Long = 0L) {
    /** 视频（MOV/MP4）。`0x1014` 对视频返 0x200A → 没有真实文件名/EXIF/时长；
     *  容器类型由文件头 ftyp brand 判定（MP4 / MOV），名字与保存 MIME 跟着它走。 */
    val isVideo: Boolean get() = isVideoType(type)
    val preview = mutableStateOf<Bitmap?>(null)
    val selected = mutableStateOf(false)
    val downloaded = mutableStateOf(false)
    /** 相机端写保护（GetObjectInfo.ProtectionStatus != 0）：机内删除会被相机拒绝。
     *  三个来源：①枚举后后台渐进扫描（事前显示徽标）②删除预检（选中即查）
     *  ③0x2009 失败学习（相机端确认受保护后回写）。 */
    val isProtected = mutableStateOf(false)
    /** 格子是否在屏幕上：由 GridCell 进入/离开组合维护。滑动中读回的位图若格子
     *  已滚出屏幕则只写 LRU 缓存、不写 preview —— 避免滑动中位图填充触发的重组风暴。 */
    @Volatile var onScreen = false
    /** 格子是否曾进入过组合（进入后永不清 false）。区分"首轮加载"（格子尚未组合，
     *  位图可直接写 preview，无重组成本）与"滑动中滚出"（只写 LRU）。 */
    @Volatile var enteredOnce = false
}

/** 合并视图格子：同一拍摄张的 JPG+NEF 成对（或孤儿单格式）。
 *  实例每次派生时重建，选中态存在 VM 的 pairSelection 里（键 = key，非 stamp ——
 *  连拍同一秒会产生多格，stamp 不唯一）。 */
data class PairRow(
    val key: String,
    val stamp: String,
    val jpg: PhotoRow?,
    val nef: PhotoRow?,
    /** 视频行：MOV 独立成格，不参与 JPG+NEF 配对（R15-P2） */
    val video: PhotoRow? = null
) {
    val previewBmp: Bitmap? get() = only?.preview?.value
    /** 代表行：JPG → NEF → 视频。缩略图/预览/EXIF/下载统一从这里取 */
    val only: PhotoRow? get() = jpg ?: nef ?: video
    val isVideo: Boolean get() = video != null
    val hasJpg get() = jpg != null
    val hasNef get() = nef != null
    val jpgDownloaded get() = jpg?.downloaded?.value == true
    val nefDownloaded get() = nef?.downloaded?.value == true
    /** 下载状态筛选的"补全"语义：两个格式都落地才算已下载。
     *  视频行没有 JPG/NEF，必须单独判它自己的下载标记，否则会被当成"已下载"。 */
    val allDownloaded get() =
        if (isVideo) video?.downloaded?.value == true
        else (!hasJpg || jpgDownloaded) && (!hasNef || nefDownloaded)
}

/** 视频类型：容器判定结果（MP4 = ftyp mp42/isom…，MOV = QuickTime ftyp qt）。
 *  统一入口，避免各处 `type == "MOV"` 漏掉 MP4。 */
fun isVideoType(type: String) = type.equals("MOV", true) || type.equals("MP4", true)

fun badgeColor(type: String) = when {
    type.equals("JPG", true) -> UiSpec.JPG_BADGE
    isVideoType(type) -> UiSpec.MOV_ORANGE
    else -> UiSpec.NEF_PURPLE
}

/** "20261001-162351" → "2026-10-01 16:23:51"（相机时钟，可能比手机慢） */
fun prettyStamp(s: String): String =
    if (s.length >= 15 && s[8] == '-')
        "${s.slice(0..3)}-${s.slice(4..5)}-${s.slice(6..7)} ${s.slice(9..10)}:${s.slice(11..12)}:${s.slice(13..14)}"
    else s

/** 下载队列条目状态 / QueueItem / 队列调度：见 DownloadManager.kt */

fun humanSize(b: Long): String = when {
    b >= 1L shl 30 -> "%.1fGB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1fMB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0fKB".format(b / 1024.0)
    else -> "${b}B"
}

/** 已下载统计（设置·存储分区展示）：按 JPG / NEF / MP4 / MOV 四类分别计数 + 占用空间。
 *  2026-10-24 用户要求：改成逐格式分行，数量为 0 的格式由 UI 隐藏该行。 */
data class DlPhotoStats(
    val jpgCount: Int, val jpgBytes: Long,
    val nefCount: Int, val nefBytes: Long,
    val mp4Count: Int, val mp4Bytes: Long,
    val movCount: Int, val movBytes: Long
) {
    val totalCount: Int get() = jpgCount + nefCount + mp4Count + movCount
    val totalBytes: Long get() = jpgBytes + nefBytes + mp4Bytes + movBytes
}

/** 连接与相册的全部状态和逻辑。
 *  放在 ViewModel 里：MIUI 等系统在 App 切后台后可能销毁重建 Activity，
 *  ViewModel 跨重建存活 —— 前台服务维持的相机会话不会被 UI 重置丢掉。 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val ACTION_USB_PERMISSION = "com.shinemeow.app.USB_PERMISSION"


    private val ctx: Context get() = getApplication()
    private val prefs get() = ctx.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /* ---------- 连接状态机 ---------- */
    private val camMutex = Object()
    @Volatile var connected = false
    /** U 盘 / 读卡器是**独立流程**：只复用网格/预览/多选/下载的组件，
     *  状态与相机连接状态机完全隔离 —— 不写 connected / connPhase / connChannel / connFailMsg，
     *  因此回前台体检、自动重连、热点提醒、断联卡片都不会因 U 盘而触发。 */
    val storageMode = mutableStateOf(false)
    /** U 盘断开（拔卡）：只显示「回到主页」卡片；重新插卡自动恢复 */
    val storageDisconnected = mutableStateOf(false)
    /** 合并前文件数（SAF 枚举结果），供按文件口径核对读取完整性 */
    val storageFileCount = mutableStateOf(0)
    /** U 盘流程自己的文案（卷名 / 读取进度 / 失败原因），不写相机连接状态 */
    val storageNote = mutableStateOf("")
    /** 正在枚举卡上文件（主页显示「正在读取…」并转圈，避免点完授权后毫无反馈） */
    val storageBusy = mutableStateOf(false)
    /** 进入 U 盘前的合并开关 / 格式勾选，退出时还原，避免污染相机模式 */
    private var mergePairsBeforeStorage = false
    private var batchFmtJpgBeforeStorage = true
    private var batchFmtNefBeforeStorage = false
    @Volatile private var storageTreeUri: android.net.Uri? = null
    @Volatile private var ptpPath = ""

    /** 数据管线专用：相机连着或 U 盘已连接，都可以读字节。
     *  相机专属逻辑一律继续读 connected，U 盘模式恒为 false。 */
    private val hasSource: Boolean
        get() = connected || (storageMode.value && !storageDisconnected.value)
    @Volatile var connecting = false
    val connPhase = mutableStateOf("disconnected")   // disconnected / connecting / connected
    val connText = mutableStateOf("未连接 · 点按连接相机")
    val connDetail = mutableStateOf("")              // "型号|序列号"
    val connectedIp = mutableStateOf("")
    val showConnDetail = mutableStateOf(false)
    val scanResults = mutableStateListOf<Pair<String, String>>()  // ip to "型号|序列号"
    val scanning = mutableStateOf(false)
    val scanText = mutableStateOf("")

    /** 当前连接通道（供 UI 决定图标/详情）：usb / wifi / empty（未连接） */
    val connChannel = mutableStateOf("")
    /** 最近一次成功连接的通道（断开后不清除，供 UI 断开时仍显示对应图标）：usb / wifi / empty */
    val lastConnChannel = mutableStateOf("")
    /** 双卡选择的通道：usb / wifi / null（null = 未点击，走自动连接偏好） */
    val pendingChannel = mutableStateOf<String?>(null)
    /** 最近一次连接失败的原因（显示在双卡下方） */
    val connFailMsg = mutableStateOf("")

    /** 连接卡片（ConnInfoCard）主行文案 —— **UI 的唯一来源**（2026-10-24 全面梳理）。
     *  此前两处调用各写一套 when，配合 connFailMsg 十几个写入点，出现三类症状：
     *  “该显示时空白 / 中途消失 / 显示了上一次的旧原因”。规则：
     *   - connecting → 进度文案（空则兜底，绝不留白）
     *   - connected → 详情未就绪时“正在读取照片列表…”，就绪后返回空（不占位）
     *   - disconnected → **只认 connFailMsg**。
     *  ⚠️ 绝不能用 connText 兜底：它在已连接时是「USB 已连接 · 型号」，
     *     任何漏写 connFailMsg 的断开路径都会把这句“已连接”当错误显示出来
     *     （2026-10-24 用户实测 USB 拔线时错误区显示“USB 已连接 · Nikon Z62”）。
     *     漏写时退回通用文案；从未连过（冷启动）则返回空，不占位。 */
    fun connCardText(): String = when (connPhase.value) {
        "connecting" -> connText.value.ifEmpty { "正在连接相机…" }
        "connected" -> if (connDetail.value.isEmpty()) "正在读取照片列表…" else ""
        else -> connFailMsg.value.ifEmpty {
            if (everConnected) "连接已断开，请选择连接方式重新连接" else ""
        }
    }
    /** Wi-Fi 连接取消请求（探测/扫描阶段检查；进入配对后不可打断） */
    @Volatile private var wifiCancelRequested = false

    /* ---------- USB 直连通道（PTP over bulk）---------- */
    @Volatile var usbSession: UsbPtpSession? = null  // 非空 = 当前走 USB
    private val usbPermissionPending = mutableStateOf(false)
    /** 最近一次 USB 权限请求（设备+时刻）：同一设备短时间内不重复请求，避免多路触发连弹几个框 */
    @Volatile private var lastPermDevId = -1
    @Volatile private var lastPermAt = 0L
    private val usbManager get() = ctx.getSystemService(Context.USB_SERVICE) as UsbManager

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev: UsbDevice? = i.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            when (i.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    // U 盘重插：自动重新枚举，「回到主页」卡片随即消失
                    if (storageDisconnected.value) storageTreeUri?.let { openUsbStorageTree(it) }
                    if (dev?.vendorId == UsbPtpSession.VENDOR_NIKON) onUsbAttached(dev)
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    // 读卡器/U 盘（非尼康 VID）拔出：只切 U 盘状态，不碰相机状态机
                    if (storageMode.value && !storageDisconnected.value &&
                        dev?.vendorId != UsbPtpSession.VENDOR_NIKON
                    ) onUsbStorageDetached()
                    if (dev?.vendorId == UsbPtpSession.VENDOR_NIKON) onUsbDetached()
                }
                ACTION_USB_PERMISSION -> {
                    usbPermissionPending.value = false
                    if (i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && dev != null) {
                        onUsbAttached(dev)
                    } else {
                        connText.value = "未获得 USB 权限，请重新插拔数据线"
                        connFailMsg.value = "未获得 USB 权限，请重新插拔数据线"
                    }
                }
            }
        }
    }

    private fun registerUsbReceiver() {
        val f = IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply {
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        androidx.core.content.ContextCompat.registerReceiver(
            ctx, usbReceiver, f, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    // receiver 字段声明之后才能注册（init 块按源码顺序执行，提前注册会拿到未初始化的 receiver → NPE）
    init { registerUsbReceiver() }

    // 插线拉起场景（device_filter + USB_DEVICE_ATTACHED intent-filter）：相机插线拉起
    // 本 app 时 ATTACHED 广播已经发过、不会重播——启动后主动扫一次已插相机，走与
    // 广播相同的 onUsbAttached 路径（已授权直接连 / 未授权弹权限，连失败落失败 UI）。
    // 延迟 800ms：等 Activity 前台就绪再弹权限框；用户手动开着 app 时此扫描幂等无害。
    init {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!connected && !connecting) {
                UsbPtpSession.findCamera(usbManager)?.let { onUsbAttached(it) }
            }
        }, 800)
    }

    /** 插线拉起入口（MainActivity onCreate/onNewIntent 调用）：launch intent 携带
     *  USB 设备时走与 ATTACHED 广播相同的 onUsbAttached；无设备（普通启动）无操作。
     *  与 800ms 扫描/广播三路并发安全：onUsbAttached 的 connecting 守卫 +
     *  tryConnectUsbCore 的 synchronized 保证只连一次。 */
    fun handleUsbLaunchIntent(intent: Intent?) {
        val dev: UsbDevice? = intent?.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        if (dev?.vendorId == UsbPtpSession.VENDOR_NIKON) onUsbAttached(dev)
    }

    /** 该 UsbDevice 是否**此刻仍真实插着**（按 deviceId 在 deviceList 里查）。
     *  ⚠️ 不校验就会拿「启动 intent / 延迟广播里缓存的过期 UsbDevice」去弹权限框：
     *  App 被插线拉起过 → 拔线 → Activity 重建时 onCreate 会复用**原始 launch intent**，
     *  里面还带着那台相机的 EXTRA_DEVICE → 对已拔出的设备 requestPermission
     *  → 用户看到"没插 USB 也弹允许访问"（2026-10-24 用户报）。 */
    private fun isUsbDevicePresent(dev: UsbDevice): Boolean =
        usbManager.deviceList.values.any { it.deviceId == dev.deviceId }

    private fun onUsbAttached(dev: UsbDevice) {
        if (connecting) return
        if (!isUsbDevicePresent(dev)) {
            AppLog.i("UsbPtp", "忽略已拔出的 USB 设备（${dev.deviceName}），不请求权限")
            return
        }
        if (usbManager.hasPermission(dev)) {
            Thread { tryConnectUsbCore(dev, auto = true) }.start()
        } else {
            // 广播 / 800ms 扫描 / 启动 intent 三路可能同时撞进来：同一设备 3 秒内只请求一次，
            // 否则系统会连着弹好几个"允许访问"
            val now = System.currentTimeMillis()
            if (usbPermissionPending.value && lastPermDevId == dev.deviceId && now - lastPermAt < 3000) return
            lastPermDevId = dev.deviceId
            lastPermAt = now
            usbPermissionPending.value = true
            val pi = android.app.PendingIntent.getBroadcast(
                ctx, 0,
                Intent(ACTION_USB_PERMISSION).setPackage(ctx.packageName),
                android.app.PendingIntent.FLAG_MUTABLE
            )
            connText.value = "已检测到 USB 相机，请在弹窗中允许访问"
            usbManager.requestPermission(dev, pi)
        }
    }

    private fun onUsbDetached() {
        usbPermissionPending.value = false   // 拔线即作废待授权的等待（否则会挡住下次请求）
        // 仅当当前是 USB 会话（或正在 USB 通道上）才处理：Wi-Fi 连着时拔 Nikon USB 线不能破坏 Wi-Fi 会话
        if (usbSession == null && connChannel.value != "usb") return
        val oldSession = usbSession
        usbSession = null
        connected = false
        warmedUp = false
        stopBurst()
        closeRemote()
        resetMovieState()
        setVideoMode(null)
        stopEventPolling()
        downloads.pauseAll()      // 拔线：冻结队列，重新插上后自动续传
        connChannel.value = ""
        connPhase.value = "disconnected"
        connText.value = "USB 已断开，请选择连接方式"
        connFailMsg.value = "USB 已断开，插回数据线或改用 Wi-Fi 连接"
        camStorage.value = null
        deletePlan.value = null
        clearReconnState()
        pendingChannel.value = null
        // 避免在 BroadcastReceiver 主线程同步抢 camMutex（传输期间可能阻塞导致 ANR）
        if (oldSession != null) {
            Thread {
                synchronized(camMutex) { runCatching { oldSession.close() } }
            }.apply { isDaemon = true; name = "usb-detach-close"; start() }
        }
    }

    /** USB 连接核心：成功返回 true（connPhase/connText/listFiles 全部就位）。
     *  ⚠️ synchronized(this)：广播 / onNewIntent / 800ms 扫描三路都可能并发进入——
     *  connecting 检查到赋值非原子，不加锁会双线程同时 openDevice 抢同一台相机
     *  （实测表现为连接转圈直到 bulk 超时）。锁对象 = VM 实例，仅此方法使用。 */
    private fun tryConnectUsbCore(dev: UsbDevice, auto: Boolean): Boolean = synchronized(this) {
        if (connecting) return false
        // Wi-Fi 已连接时先干净断开（USB 优先切换）
        if (connected && usbSession == null) {
            stopEventPolling()
            stopKeepAlive()
            synchronized(camMutex) { GPhoto2Bridge.nativeTransferClose() }
            Thread.sleep(1500)
            connected = false
        }
        connecting = true
        connPhase.value = "connecting"
        try {
            connText.value = "正在通过 USB 连接相机…"
            val session = UsbPtpSession(usbManager, dev)
            synchronized(camMutex) { session.openSession() }
            usbSession = session
            connected = true
            lastConnectedAt = System.currentTimeMillis()   // 抖动保护基准（见 RECONN_BACKOFF_MS）
            connPhase.value = "connected"
            connChannel.value = "usb"
            lastConnChannel.value = "usb"
            connDetail.value = session.modelInfo
            connectedIp.value = ""
            connText.value = "正在读取照片列表…"
            uiLog = listFiles()
            refreshCamStorage()      // 容量展示（连接详情浮层）
            startEventPolling()      // USB 同样走常驻事件轮询（0x4006 参数变更 + 拍后句柄）
            warmUpAfterList("usb")   // 静默预热：能力表 + 全量状态（见函数注释）
            val model = session.modelInfo.split("|").first()
            connText.value = "USB 已连接 · $model"
            everConnected = true     // 与 Wi-Fi 分支一致：断开时卡片能给出通用兜底提示
            connFailMsg.value = ""   // 连上了就清掉上一次的失败原因，否则以后断开时会把它翻出来显示
            clearReconnState()       // 连上即撤掉断联卡片副行
            resumeDownloads()        // 拔线期间冻结/失败的下载任务：自动续传（2026-10-23）
            AppLog.i("UsbPtp", "USB 直连建立: ${session.modelInfo} (auto=$auto)")
            clockNoteDismissed.value = false
            refreshCamClock()        // 相机时钟（0x5011 只读，USB 同样可读）
            return true
        } catch (t: Throwable) {
            AppLog.w("UsbPtp", "USB 连接失败: $t")
            usbSession = null
            connected = false
            connPhase.value = "disconnected"
            connText.value = "USB 连接失败：${t.message}"
            connFailMsg.value = "USB 连接失败：${t.message}"
            pendingChannel.value = null
            return false
        } finally {
            connecting = false
        }
    }

    /* ---------- 相册 / 下载 / 预览 ---------- */
    val photoRows = mutableStateListOf<PhotoRow>()

    /** handle → 行的索引。下载队列行/预览页按句柄取缩略图时原来是
     *  `photoRows.firstOrNull { it.handle == handle }` —— 20 个队列行 × 886 行
     *  = 每次重组一万多次比较，而且这个查找发生在每个队列行的组合里。 */
    private val rowByHandle = java.util.concurrent.ConcurrentHashMap<Int, PhotoRow>()

    fun rowForHandle(handle: Int): PhotoRow? = rowByHandle[handle]

    /** photoRows 整体替换后调用（枚举 / 演示数据 / 清空） */
    private fun rebuildRowIndex() {
        rowByHandle.clear()
        for (r in photoRows) rowByHandle[r.handle] = r
    }
    @Volatile private var previewGen = 0
    @Volatile private var nefDumped = false
    @Volatile private var downloadBusy = false
    val downloadProgress = mutableStateOf("")

    /* ---------- 自动化性能测量：请求打开某个页面 ----------
     * 页面显隐是 Activity 内的 remember 状态，VM 够不到。用计数器形式下发意图：
     * 计数值变化即触发一次打开（避免"打开→关闭→再打开"被去重）。 */
    val openDownloadsRequest = mutableStateOf(0)
    val openSettingsRequest = mutableStateOf(0)
    fun requestOpenDownloads() { openDownloadsRequest.value++ }
    fun requestOpenSettings() { openSettingsRequest.value++ }

    /* ---------- 多选模式 ---------- */
    val selectMode = mutableStateOf(false)

    /* 文件模式选中计数：与 pairSelection 对等的独立计数器。
     * 旧实现 UI 侧写 `photoRows.count { it.selected.value }` —— 这个表达式订阅了
     * 每一行的 selected，于是"勾一格"会让整个 MainScreen（含两个网格）重组，
     * 再叠加多选栏展开动画每帧改变高度 → 网格每帧 re-measure → 滑动/勾选卡顿。
     * 改由 VM 维护后读取是 O(1)，且订阅点只有一个。 */
    val selectedCount = mutableStateOf(0)

    /** 文件模式：每个日期节的选中数（表头"当天已选 N"用）。
     *  原来表头组合时 `sec.rows.count { it.selected.value }` —— 一天几十次状态读取，
     *  而表头在滚动条跳转时每次都重组 → 文件模式拖动比合并模式慢的主因
     *  （实测 60 次跳转 1325→903ms；合并侧本来就只读一次 pairSelection）。
     *  改为在唯一的选中写入口同步维护，表头只读这个 Map（一次状态读取）。 */
    val selectedByDay = mutableStateOf(emptyMap<String, Int>())
    /** 文件模式已选行集合：供多选栏 O(K) 统计分格式张数，避免 O(N) 扫描 photoRows */
    val selectedRowsSet = mutableStateOf<Set<PhotoRow>>(emptySet())

    private fun bumpDaySelected(dateKey: String, delta: Int) {
        if (dateKey.isEmpty()) return
        val m = selectedByDay.value.toMutableMap()
        val v = (m[dateKey] ?: 0) + delta
        if (v > 0) m[dateKey] = v else m.remove(dateKey)
        selectedByDay.value = m
    }

    /** 唯一的选中态写入口：同步维护计数器。UI 不要再直接写 row.selected。 */
    fun setRowSelected(row: PhotoRow, on: Boolean) {
        if (row.selected.value == on) return
        row.selected.value = on
        selectedCount.value = (selectedCount.value + if (on) 1 else -1).coerceAtLeast(0)
        bumpDaySelected(row.stamp.take(8), if (on) 1 else -1)
        selectedRowsSet.value = if (on) selectedRowsSet.value + row else selectedRowsSet.value - row
    }

    fun toggleRowSelected(row: PhotoRow) = setRowSelected(row, !row.selected.value)

    /** 批量选中/取消（全选、选当天）：一次性聚合更新计数与 Map，消除大图库 O(K*D) 复制 */
    fun setSelectedAll(rows: List<PhotoRow>, on: Boolean) {
        if (rows.isEmpty()) return
        var countDelta = 0
        val dayMap = selectedByDay.value.toMutableMap()
        val selSet = selectedRowsSet.value.toMutableSet()
        for (r in rows) {
            if (r.selected.value == on) continue
            r.selected.value = on
            val delta = if (on) 1 else -1
            countDelta += delta
            val dk = r.stamp.take(8)
            if (dk.isNotEmpty()) {
                val nv = (dayMap[dk] ?: 0) + delta
                if (nv > 0) dayMap[dk] = nv else dayMap.remove(dk)
            }
            if (on) selSet.add(r) else selSet.remove(r)
        }
        if (countDelta != 0) {
            selectedCount.value = (selectedCount.value + countDelta).coerceAtLeast(0)
            selectedByDay.value = dayMap
            selectedRowsSet.value = selSet
        }
    }

    /* ---------- 照片筛选（会话内有效，不跨启动记忆）---------- */
    val filterFormat = mutableStateOf("全部")          // 全部 / JPG / NEF（单选）
    val filterDl = mutableStateOf("全部")              // 全部 / 未下载 / 已下载（单选，与文件类型同款交互）
    val filterStart = mutableStateOf<String?>(null)   // "YYYYMMDD"，null = 不限
    private var filterEndAnchorDay = todayKey()
    val filterEnd = mutableStateOf<String?>(filterEndAnchorDay)  // 默认跟随今天（含）

    private fun todayKey(): String {
        val d = java.time.LocalDate.now()
        return "%04d%02d%02d".format(d.year, d.monthValue, d.dayOfMonth)
    }

    /** 跨午夜有效结束日期（纯读无副作用）：若用户未手动改动默认值，跨 00:00 自动推进至新今日 */
    private fun effectiveFilterEnd(): String? {
        val v = filterEnd.value
        return if (v == filterEndAnchorDay) todayKey() else v
    }

    /** 是否有偏离默认的筛选条件（决定筛选按钮高亮） */
    val filterActive: Boolean
        get() = filterFormat.value != "全部" || filterDl.value != "全部" ||
            filterStart.value != null || effectiveFilterEnd() != todayKey()

    fun resetFilter() {
        val today = todayKey()
        filterEndAnchorDay = today
        filterFormat.value = "全部"
        filterDl.value = "全部"
        filterStart.value = null
        filterEnd.value = today
    }

    /* ---------- 短/长按反转（网格点选交互）----------
     *  关（默认）= 短按进预览、长按选中（进入多选）；
     *  开 = 反转：短按选中、长按进预览。合并/文件两模式共用，持久化 set_swap_press。 */
    val swapPressOn = mutableStateOf(prefs.getBoolean("set_swap_press", false))
    fun setSwapPress(on: Boolean) {
        swapPressOn.value = on
        prefs.edit().putBoolean("set_swap_press", on).apply()
    }

    /* ---------- 分块加载：照片很多时先显示一部分，滚近已加载末尾自动追加 ----------
     *  关闭 = 全量显示（现状）。合并模式按合并格计块，文件模式按照片计块。
     *  全选/选当天/下载统计等口径一律基于"已加载可见项"，与网格所见一致。 */
    val chunkedLoad = mutableStateOf(prefs.getBoolean("set_chunked_load", false))
    /** 分块加载每块大小：固定 100（原「每块加载量」设置项已移除，2026-10-23 用户要求） */
    val chunkSize = mutableStateOf(100)
    /** 当前已放行的显示条数；Int.MAX_VALUE = 不限 */
    private val displayLimit = mutableStateOf(Int.MAX_VALUE)

    private fun <T> applyChunk(list: List<T>): List<T> =
        if (!chunkedLoad.value || displayLimit.value >= list.size) list else list.take(displayLimit.value)

    fun setChunkedLoad(on: Boolean) {
        chunkedLoad.value = on
        prefs.edit().putBoolean("set_chunked_load", on).apply()
        displayLimit.value = if (on) chunkSize.value else Int.MAX_VALUE
    }


    /** 网格滚近已加载末尾时调用：追加一块（已全部加载则忽略） */
    fun loadMoreChunks() {
        if (!chunkedLoad.value) return
        val full = if (mergePairs.value) filteredPairs.value.size else filteredPhotos.value.size
        if (displayLimit.value >= full) return
        displayLimit.value += chunkSize.value
    }

    /** 筛选后的完整可见照片数（分块前），供置顶胶囊显示"已加载 X/Y" */
    fun fullVisibleCount(): Int =
        if (mergePairs.value) filteredPairs.value.size else filteredPhotos.value.size

    /** 当前筛选下的**照片**数（不含视频）：总数胶囊与分块进度用这个口径，
     *  视频单独一枚胶囊显示（用户 2026-10-22 定：共 xx 张里不算视频）。 */
    fun fullVisiblePhotoCount(): Int =
        if (mergePairs.value) filteredPairs.value.count { !it.isVideo }
        else filteredPhotos.value.count { !it.isVideo }

    /* ---------- 派生结果缓存（批2 核心）----------
     * 原来是四个"每次读都重算"的 getter，且每次返回新的 List 实例 ——
     * 后果不是"多算几次"，而是让下游 MainActivity 里三个 derivedStateOf 完全失效：
     *   derivedStateOf 靠"读到的值是否变化"决定是否输出新值，
     *   源每次都返回新 List → 永远判定变化 → 滑动/勾选时每帧全量 filter + regroup。
     * 改成 derivedStateOf 后：只有真正读到的状态（筛选条件 / 分块上限 / 折叠 /
     * downloaded）变化才重算，且返回同一个 List 实例，下游缓存随即生效。
     * 注意 downloaded 只在"按下载状态筛选"开启时才被读到 —— 默认关闭时，
     * 勾一格多选、或某张下载完成，都不会触发这里重算。 */
    val filteredPhotos: State<List<PhotoRow>> = derivedStateOf { computeFilteredPhotos() }

    /** 筛选后的可见照片（分块前全量）—— 网格 / 全屏预览翻页 / 多选全选的统一数据源 */
    private fun computeFilteredPhotos(): List<PhotoRow> {
        PerfTrace.tick("filterPhotos#重算")
        val fmt = filterFormat.value
        val dl = filterDl.value
        val st = filterStart.value
        val en = effectiveFilterEnd()
        return photoRows.filter { r ->
            if (fmt != "全部" && !r.type.equals(fmt, true)) return@filter false
            // ⚠️ 只有真的按下载状态筛选时才读 r.downloaded —— 这是**有状态的**（每行一个
            // mutableStateOf）。无条件读会让 filteredPhotos 挂上 3030 个依赖，每次读取
            // 都要做 3030 次失效检查：文件模式每帧读 visibleSections → 每帧多 ~8ms
            // （2026-10-24 实测：合并/文件拖动差 2-3 倍的全部来源；注释与实现不一致的坑）。
            if (dl != "全部") {
                val isDl = r.downloaded.value
                if (dl == "未下载" && isDl) return@filter false
                if (dl == "已下载" && !isDl) return@filter false
            }
            val d = if (r.stamp.length >= 8) r.stamp.substring(0, 8) else ""
            if (st != null && (d.isEmpty() || d < st)) return@filter false
            if (en != null && (d.isEmpty() || d > en)) return@filter false
            true
        }
    }

    /** 分块加载后的可见照片 */
    val visiblePhotos: List<PhotoRow> by derivedStateOf { applyChunk(filteredPhotos.value) }

    /** 按日期分组的可见照片：日期从新到旧，组内保持原排序 */
    data class DateSection(val dateKey: String, val rows: List<PhotoRow>)

    val visibleSections: List<DateSection> by derivedStateOf {
        PerfTrace.tick("sections#重算")
        val order = ArrayList<String>()
        val map = LinkedHashMap<String, MutableList<PhotoRow>>()
        for (r in visiblePhotos) {
            val d = if (r.stamp.length >= 8) r.stamp.substring(0, 8) else "00000000"
            val list = map.getOrPut(d) { mutableListOf() }
            if (list.isEmpty()) order.add(d)
            list.add(r)
        }
        order.map { DateSection(it, map[it]!!) }
    }

    /** 节头文案："10月1日 周四 · 6 张"；当天有视频时追加 "· 2 视频"（用户 2026-10-22 定的格式） */
    fun dateLabel(dateKey: String, count: Int, videoCount: Int = 0): String {
        val tail = if (videoCount > 0) " · $videoCount 视频" else ""
        if (dateKey.length != 8) return "$dateKey · $count 张$tail"
        return try {
            val ld = java.time.LocalDate.of(
                dateKey.substring(0, 4).toInt(),
                dateKey.substring(4, 6).toInt(),
                dateKey.substring(6, 8).toInt()
            )
            val wd = arrayOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")[ld.dayOfWeek.value - 1]
            "${ld.monthValue}月${ld.dayOfMonth}日 $wd · $count 张$tail"
        } catch (_: Exception) {
            "$dateKey · $count 张$tail"
        }
    }

    /** 总数文案（置顶槽右侧胶囊）：`共 442 张 · 6 视频`（视频 0 时省掉后半段，与 dateLabel 同格式）；
     *  分块加载时换成 `已加载 40/442 张 · 6 视频`。**张数不含视频**，视频单独一段跟在后头
     *  （用户 2026-10-22 定：并入同一枚胶囊，不再另起一枚「6 视频」）。 */
    fun totalCountLabel(photoCount: Int, videoCount: Int, chunked: Boolean, photoTotal: Int): String {
        val head = if (chunked) "已加载 $photoCount/$photoTotal 张" else "共 $photoCount 张"
        return if (videoCount > 0) "$head · $videoCount 视频" else head
    }

    /* ---------- 合并展示（RAW+JPG 同时间戳合成一格，设置开关即时生效）---------- */
    val mergePairs = mutableStateOf(false)

    fun setMergePairs(on: Boolean) {
        mergePairs.value = on
        prefs.edit().putBoolean("set_merge_pairs", on).apply()
        clearSelection()   // 切换视图形态时清空多选，避免跨模式选中态混乱
    }

    /* ---------- 合并 ⇄ 文件视图互切时的位置锚点（2026-10-23 用户反馈） ----------
     * 两套 `LazyGridState` 各自 remember（`mergeGridState` / `fileGridState`），位置本来就是
     * 独立的 —— 于是"切完找不到刚才那张"。切换那一刻记下**视口第一格**的照片句柄，
     * 新模式渲染时把它滚回顶部。用 handle 而不是文件名：Wi-Fi 枚举拿不到真实文件名、
     * 视频名是合成的，只有 handle 在两种视图里指向同一个对象。 */
    /** 待恢复的锚点句柄（0 = 没有待办）。由切视图的调用方写入，目标网格消费后清零 */
    var pendingGridAnchorHandle: Int = 0

    /** 某模式下第 itemIndex 项（**含节头项**）对应的照片句柄；节头/越界 → 0 */
    fun gridAnchorHandleAt(merge: Boolean, itemIndex: Int): Int {
        if (itemIndex < 0) return 0
        var idx = 0
        if (merge) {
            for (sec in pairSections) {
                if (idx == itemIndex) return 0            // 节头条目
                idx++
                if (sec.dateKey in collapsedDates.value) continue   // 折叠节只渲染节头
                for (p in sec.rows) {
                    if (idx == itemIndex) return p.only?.handle ?: 0
                    idx++
                }
            }
        } else {
            for (sec in visibleSections) {
                if (idx == itemIndex) return 0
                idx++
                if (sec.dateKey in collapsedDates.value) continue
                for (r in sec.rows) {
                    if (idx == itemIndex) return r.handle
                    idx++
                }
            }
        }
        return 0
    }

    /** 反查：某模式下该句柄所在 item 索引（**含节头项**）；找不到 → -1 */
    fun gridItemIndexForHandle(merge: Boolean, handle: Int): Int {
        if (handle == 0) return -1
        var idx = 0
        if (merge) {
            for (sec in pairSections) {
                idx++                                     // 节头
                if (sec.dateKey in collapsedDates.value) continue
                for (p in sec.rows) {
                    if (p.jpg?.handle == handle || p.nef?.handle == handle || p.video?.handle == handle) {
                        return idx
                    }
                    idx++
                }
            }
        } else {
            for (sec in visibleSections) {
                idx++
                if (sec.dateKey in collapsedDates.value) continue
                for (r in sec.rows) {
                    if (r.handle == handle) return idx
                    idx++
                }
            }
        }
        return -1
    }

    fun clearSelection() {
        photoRows.forEach { it.selected.value = false }
        selectedCount.value = 0
        selectedByDay.value = emptyMap()
        selectedRowsSet.value = emptySet()
        pairSelection.value = emptySet()
    }

    /** 合并模式的多选（键 = 时间戳），与文件模式的多选相互独立 */
    val pairSelection = mutableStateOf<Set<String>>(emptySet())

    /** 折叠的日期（dateKey 集合，会话内有效：切视图/重连保留，退出 App 重置）。
     *  折叠语义 = 只藏不见：网格不渲染该天照片，但全选/统计口径不变（Q4=B）。 */
    val collapsedDates = mutableStateOf<Set<String>>(emptySet())

    fun toggleDateCollapsed(dateKey: String) {
        collapsedDates.value =
            if (dateKey in collapsedDates.value) collapsedDates.value - dateKey
            else collapsedDates.value + dateKey
    }

    fun togglePair(key: String) {
        pairSelection.value =
            if (key in pairSelection.value) pairSelection.value - key
            else pairSelection.value + key
    }

    /** 多选批量下载的格式勾选框（合并模式；默认只勾 JPG） */
    val batchFmtJpg = mutableStateOf(true)
    val batchFmtNef = mutableStateOf(false)

    /** 全部照片按拍摄张配对（孤儿单格式也成一项），从新到旧。
     *  配对键优先用真实文件编号（尼康同一张的 JPG/NEF 同名不同扩展名，USB 枚举提供）；
     *  无文件名（Wi-Fi 枚举）退回时间戳。同键同格式多张（连拍同一秒）按句柄升序
     *  zip 一一配对 —— 旧实现 firstOrNull 会把同秒其余照片整格吞掉（丢图根因）。
     *  结果缓存：配对只依赖 photoRows 内容（仅在 listFiles 重建后失效）。此前每次
     *  读取都重新分组+排序（O(n log n) 大量分配），滑动中任何读到它的重组都会踩到。 */
    @Volatile private var pairRowsCache: List<PairRow>? = null
    /** 配对缓存版本号：仅在重建时自增。
     *  旧实现只写 @Volatile 字段 —— derivedStateOf 读不到它，所以重连/重新枚举后
     *  配对结果变了，下游 derivedStateOf 也不会失效（网格继续显示旧配对）。
     *  下游只要读一次 pairRowsAll（内部读 version）就建立了正确依赖。 */
    private val pairRowsVersion = mutableStateOf(0)

    val pairRowsAll: List<PairRow>
        get() {
            pairRowsVersion.value          // 建立依赖
            return pairRowsCache ?: buildPairRows().also { pairRowsCache = it }
        }

    /** 重建配对缓存：枚举线程上调用（首次读取不落在主线程） */
    fun refreshPairRows() {
        pairRowsCache = buildPairRows()
        pairRowsVersion.value++
    }

    /* ---------- 同秒排序 ----------
     * stamp 只有秒级精度，sortedByDescending 是稳定排序：同一秒并列时完全保留
     * 枚举输出顺序 —— USB 快路径 = BFS 文件夹序（JPG 目录整段在前、NEF 在后，
     * 各自旧→新），Wi-Fi = C 侧 qsort 句柄升序（旧→新）。表现为同秒连拍内部
     * 顺序与整体"从新到旧"相反、同张 JPG/NEF 被文件夹分组拆开。 */
    /** 同秒并列时的拍摄序键：fileNo 数字部分（"DSC_1234"→1234）优先；
     *  USB 快路径（0x9434 表只回 3 段）与 Wi-Fi 枚举都拿不到文件名，
     *  兜底句柄低 16 位槽位号（尼康句柄 = 目录<<16 | 槽位，同目录内随拍摄递增，
     *  JPG/NEF 同一张的槽位号一致 → 跨类型可比）。值越大 = 拍摄越晚。 */
    private fun PhotoRow.captureSeq(): Int =
        fileNo?.takeLastWhile { c -> c.isDigit() }?.toIntOrNull() ?: (handle and 0xffff)

    /** 配对行的同秒拍摄序：取代表行（JPG 优先，缺则为 NEF）按同规则计算 */
    private fun PairRow.captureSeq(): Int =
        only?.captureSeq() ?: -1

    private fun buildPairRows(): List<PairRow> {
        val byKey = LinkedHashMap<String, MutableList<PhotoRow>>()
        for (r in photoRows) {
            if (r.isVideo) continue                    // 视频单独成格，不参与 JPG+NEF 配对
            val key = r.fileNo ?: "T${r.stamp}"
            byKey.getOrPut(key) { mutableListOf() }.add(r)
        }
        val rows = ArrayList<PairRow>()
        for ((key, list) in byKey) {
            val jpgs = list.filter { it.type.equals("JPG", true) }.sortedBy { it.handle }
            val nefs = list.filter { it.type.equals("NEF", true) }.sortedBy { it.handle }
            for (i in 0 until maxOf(jpgs.size, nefs.size)) {
                val jpg = jpgs.getOrNull(i)
                val nef = nefs.getOrNull(i)
                val stamp = (jpg ?: nef)!!.stamp
                rows.add(PairRow("$key#$i", stamp, jpg, nef))
            }
        }
        // 视频：一部一格（合成名 + 占位图，没有 JPG/NEF 可配）
        for (v in photoRows) if (v.isVideo) rows.add(PairRow("V${v.handle}", v.stamp, null, null, v))
        // 同秒并列按拍摄序打破（从新到旧）：不依赖 photoRows 恰好已排好序，
        // 显式声明，防止上游排序变化悄悄破坏配对组间的先后
        return rows.sortedWith(
            compareByDescending<PairRow> { it.stamp }
                .thenByDescending { it.captureSeq() }
        )
    }

    /** 合并模式的可见对（分块前全量）：格式筛选隐藏（①b）；下载状态=补全语义（②a）；日期照旧
     *  同 filteredPhotos：派生缓存，避免每次读都全表 filter + 每次返回新实例。 */
    val filteredPairs: State<List<PairRow>> = derivedStateOf { computeFilteredPairs() }

    private fun computeFilteredPairs(): List<PairRow> {
        PerfTrace.tick("filterPairs#重算")
        val dl = filterDl.value
        val st = filterStart.value
        val en = effectiveFilterEnd()
        return pairRowsAll.filter { p ->
            if (dl == "未下载" && p.allDownloaded) return@filter false
            if (dl == "已下载" && !p.allDownloaded) return@filter false
            val d = p.stamp.take(8)
            if (st != null && d < st) return@filter false
            if (en != null && d > en) return@filter false
            true
        }
    }

    /** 分块加载后的可见对 */
    val visiblePairs: List<PairRow> by derivedStateOf { applyChunk(filteredPairs.value) }

    data class PairSection(val dateKey: String, val rows: List<PairRow>)

    val pairSections: List<PairSection> by derivedStateOf {
        PerfTrace.tick("pairSections#重算")
        val order = ArrayList<String>()
        val map = LinkedHashMap<String, MutableList<PairRow>>()
        for (p in visiblePairs) {
            val d = p.stamp.take(8)
            val list = map.getOrPut(d) { mutableListOf() }
            if (list.isEmpty()) order.add(d)
            list.add(p)
        }
        order.map { PairSection(it, map[it]!!) }
    }

    /* ---------- 已下载标记（跨会话持久化，键 = 合成文件名）---------- */
    private val downloadedNames = mutableStateOf<Set<String>>(emptySet())

    /* ---------- 存储位置（Q1=A 默认 Pictures/ShineMeow/<拍摄日期>/，可 SAF 自定义）---------- */
    val dateFolderOn = mutableStateOf(true)          // 按拍摄日期文件夹保存，默认开（Q3=A）
    val customDirUri = mutableStateOf<String?>(null) // SAF tree URI，null = 默认位置
    val dirDisplay = mutableStateOf("Pictures/ShineMeow")

    fun setDateFolder(on: Boolean) {
        dateFolderOn.value = on
        prefs.edit().putBoolean("set_date_folder", on).apply()
    }

    /** 按格式文件夹保存（2026-10-24 用户要求，默认关）：JPG / NEF 各自进子目录。
     *  可与「按拍摄日期」叠加；视频不受影响，统一进 Video/。 */
    val formatFolderOn = mutableStateOf(prefs.getBoolean("set_format_folder", false))
    fun setFormatFolder(on: Boolean) {
        formatFolderOn.value = on
        prefs.edit().putBoolean("set_format_folder", on).apply()
    }

    /** 保存子目录（相对根的多级路径，可能为 null = 直接放根）。
     *  - 按日期开：`<拍摄日期>/...`
     *  - 按格式开：图片进 `JPG` / `NEF` 子夹
     *  - 视频：始终 `Video`（MP4/MOV 不分开，用户要求）
     *  例：日期开+格式开 → `2026-10-01/JPG`；日期关+格式开 → `JPG`；视频 → `2026-10-01/Video`。 */
    private fun saveSubDir(type: String, dateSub: String?): String? {
        val parts = ArrayList<String>(2)
        if (dateFolderOn.value && dateSub != null) parts.add(dateSub)
        when {
            isVideoType(type) -> parts.add("Video")
            formatFolderOn.value -> parts.add(if (type.equals("NEF", true)) "NEF" else "JPG")
        }
        return if (parts.isEmpty()) null else parts.joinToString("/")
    }

    /* ---------- 整理文件位置（2026-10-24 用户要求）---------- */

    /** 整理结果文案（"" = 尚未整理过）。设置页直接显示，不弹窗。 */
    val tidyState = mutableStateOf("")

    private val nameStampRe = Regex("^(?:IMG|VID)_(\\d{8}-\\d{6})_")

    /** 从本 App 的合成文件名解析相机时间戳（IMG_20261001-162351_0001.jpg）；解析不到返回 null */
    private fun stampFromName(name: String): String? =
        nameStampRe.find(name)?.groupValues?.getOrNull(1)

    /** 扩展名 → 格式（只认本 App 会保存的四种） */
    private fun typeOfName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "JPG"
        "nef", "nrw" -> "NEF"
        "mp4" -> "MP4"
        "mov" -> "MOV"
        else -> null
    }

    private fun mimeOfName(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "nef", "nrw" -> "image/x-nikon-nef"
        "mov" -> "video/quicktime"
        "mp4" -> "video/mp4"
        else -> "image/jpeg"
    }

    /** 目标相对路径（"Pictures/ShineMeow[/日期][/JPG|NEF|Video]"），按当前两个开关算。 */
    private fun targetRelFor(type: String, name: String): String? {
        val stamp = stampFromName(name)
        // 按日期开但文件名认不出日期 → 无法判断该进哪个日期夹，交回调用方跳过
        if (dateFolderOn.value && stamp == null) return null
        val sub = saveSubDir(type, stamp?.let { stampDateSub(it) })
        return "Pictures/ShineMeow" + (sub?.let { "/$it" } ?: "")
    }

    /** 整理文件位置：按当前「按日期 / 按格式」开关，把已下载文件移到对应目录。
     *  - 默认位置（MediaStore）：改 RELATIVE_PATH，由系统搬文件（Android 11+ 支持，29 只读会失败计入 failed）
     *  - 自定义目录（SAF）：流式复制到目标子夹 + 删旧文件（DocumentProvider 普遍不支持跨目录 move）
     *  只扫本 App 目录（Pictures/Download/Movies 下的 ShineMeow*），不碰其它文件；
     *  文件名不变 → "已下载"标记按文件名匹配，移动后状态不受影响。 */
    fun tidyFiles() {
        if (tidyState.value.endsWith("…")) return          // 防连点
        tidyState.value = "整理中…"
        Thread {
            val (moved, skipped, failed) = try {
                if (customDirUri.value != null) tidySaf() else tidyMediaStore()
            } catch (t: Throwable) {
                AppLog.e("GPhoto2", "整理文件位置异常", t)
                Triple(0, 0, -1)
            }
            // 搬完再清空目录：搬走的日期夹/格式夹如果空了就删掉（2026-10-24 用户要求）
            val purged = try {
                if (customDirUri.value != null) purgeSafDirs() else purgeMediaDirs()
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "清理空目录异常", t)
                0
            }
            tidyState.value = when {
                failed < 0 -> "整理失败，可导出日志查看原因"
                purged < 0 -> "已整理 $moved 个，跳过 $skipped，失败 $failed（清理空目录需先在下方授权）"
                purged > 0 -> "已整理 $moved 个，跳过 $skipped，失败 $failed，清理空目录 $purged 个"
                else -> "已整理 $moved 个，跳过 $skipped，失败 $failed"
            }
            AppLog.i("GPhoto2", "整理文件位置：移动 $moved / 跳过 $skipped / 失败 $failed / 清空目录 $purged")
            if (moved > 0) refreshDownloadStats()
        }.start()
    }

    /** 诊断（只读，不删不弹窗）：打印 ShineMeow 目录树的原始行与空目录判定。
     *  adb `--ez dircensus true`，结果看 logcat「DIRCENSUS」。 */
    fun dumpDirCensus() {
        Thread {
            val files = MediaStore.Files.getContentUri("external_primary")
            val rel = MediaStore.MediaColumns.RELATIVE_PATH
            val mt = MediaStore.Files.FileColumns.MEDIA_TYPE
            var total = 0
            var dirRows = 0
            try {
                ctx.contentResolver.query(
                    files,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, rel, mt),
                    "($rel LIKE ? OR $rel LIKE ? OR $rel LIKE ?)",
                    arrayOf("Pictures/ShineMeow%", "Download/ShineMeow%", "Movies/ShineMeow%"),
                    null
                )?.use { c ->
                    while (c.moveToNext()) {
                        total++
                        if (c.isNull(3)) {
                            dirRows++
                            AppLog.i(
                                "DIRCENSUS",
                                "DIR id=${c.getLong(0)} name=${c.getString(1)} rel=${c.getString(2)}"
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("DIRCENSUS", "查询失败", t)
            }
            AppLog.i("DIRCENSUS", "共 $total 行 · 目录 $dirRows 行 · 根前缀=Pictures/ShineMeow%")
        }.start()
    }

    /** 空目录清理用的 SAF 授权树（用户选一次相册根目录，如 Pictures）。
     *  ⚠️ 为什么必须走 SAF：MediaProvider **不向第三方 App 返回"目录记录"**
     *  （实测 App 查到 372 行全是文件、目录 0 行；adb shell 能查到 12 条）→ 拿不到目录 uri，
     *  `createDeleteRequest` 也无从下手；`delete()` 目录更是静默返回 0。只有 SAF 有权限删
     *  「由别人（MediaProvider）创建的目录」。未授权时空目录清理跳过，不影响文件搬运。 */
    val purgeTreeUri = mutableStateOf(prefs.getString("purge_tree_uri", null))

    fun setPurgeTree(uri: String?) {
        purgeTreeUri.value = uri
        if (uri == null) prefs.edit().remove("purge_tree_uri").apply()
        else prefs.edit().putString("purge_tree_uri", uri).apply()
        AppLog.i("GPhoto2", "空目录清理授权目录 → ${uri ?: "无"}")
    }

    /** 在已授权的 SAF 树里删空目录，**只删 ShineMeow 之下**的（用户的其它空文件夹不碰）。 */
    private fun purgeTreeDirs(treeUri: android.net.Uri): Int {
        var removed = 0
        fun clean(dirId: String, insideShineMeow: Boolean): Boolean {
            val subDirs = ArrayList<Pair<String, String>>()   // (id, 名字)
            var hasFile = false
            try {
                ctx.contentResolver.query(
                    android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId),
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val nm = c.getString(1) ?: continue
                        if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                            subDirs.add(id to nm)
                        else hasFile = true
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "清理空目录：遍历失败", t)
                return false
            }
            var allSubGone = true
            for ((id, nm) in subDirs) {
                val childInside = insideShineMeow || nm == "ShineMeow"
                if (clean(id, childInside)) {
                    if (childInside) {
                        try {
                            android.provider.DocumentsContract.deleteDocument(
                                ctx.contentResolver,
                                android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            )
                            removed++
                            AppLog.i("GPhoto2", "清理空目录（SAF）：$nm")
                        } catch (t: Throwable) {
                            AppLog.w("GPhoto2", "清理空目录失败（SAF）：$nm", t)
                            allSubGone = false
                        }
                    }
                } else {
                    allSubGone = false
                }
            }
            return !hasFile && allSubGone
        }
        clean(android.provider.DocumentsContract.getTreeDocumentId(treeUri), false)
        return removed
    }

    /** 清理空目录。返回删除个数；**-1 = 未授权**（需用户在设置里选一次相册目录）。
     *  ⚠️ 不能靠 MediaStore：第三方 App 查不到「目录记录」（实测 372 行全是文件、目录 0 行），
     *  拿不到目录 uri → `createDeleteRequest` 无从下手；对目录直接 `delete()` 静默返回 0。
     *  所以默认位置下的空目录只能用 SAF 删（见 purgeTreeUri / purgeTreeDirs）。 */
    private fun purgeMediaDirs(): Int {
        purgeTreeUri.value?.let { u ->
            return try {
                purgeTreeDirs(android.net.Uri.parse(u))
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "清理空目录异常", t)
                0
            }
        }
        return -1
    }

    /** 清理自定义 SAF 目录下的空子夹，返回删除个数。同样自底向上、不动根目录。 */
    private fun purgeSafDirs(): Int {
        val uriStr = customDirUri.value ?: return 0
        val treeUri = android.net.Uri.parse(uriStr)
        var removed = 0
        // 返回 true = 该目录现在已空（调用方可以删它）
        fun clean(dirId: String): Boolean {
            val subDirs = ArrayList<String>()
            var hasFile = false
            try {
                ctx.contentResolver.query(
                    android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId),
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        if (c.getString(1) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                            subDirs.add(id)
                        else hasFile = true
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "清理空目录：遍历失败", t)
                return false
            }
            var allSubGone = true
            for (sd in subDirs) {
                if (clean(sd)) {
                    try {
                        android.provider.DocumentsContract.deleteDocument(
                            ctx.contentResolver,
                            android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, sd)
                        )
                        removed++
                    } catch (t: Throwable) {
                        AppLog.w("GPhoto2", "清理空目录失败（SAF）", t)
                        allSubGone = false
                    }
                } else {
                    allSubGone = false
                }
            }
            return !hasFile && allSubGone
        }
        clean(android.provider.DocumentsContract.getTreeDocumentId(treeUri))
        return removed
    }

    /** MediaStore 侧整理，返回 (移动, 跳过, 失败) */
    private fun tidyMediaStore(): Triple<Int, Int, Int> {
        var moved = 0
        var skipped = 0
        var failed = 0
        val col = MediaStore.Files.getContentUri("external_primary")
        val rows = ArrayList<Triple<Long, String, String>>()   // (id, 文件名, 当前相对路径)
        val mediaTypes = HashMap<Long, Int>()                  // id → media_type
        try {
            ctx.contentResolver.query(
                col,
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.Files.FileColumns.MEDIA_TYPE
                ),
                "(${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)" +
                    " AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} IS NOT NULL",   // 排除目录行
                arrayOf("Pictures/ShineMeow%", "Download/ShineMeow%", "Movies/ShineMeow%"),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    rows.add(
                        Triple(
                            id,
                            c.getString(1) ?: "",
                            (c.getString(2) ?: "").trimEnd('/')
                        )
                    )
                    mediaTypes[id] = c.getInt(3)
                }
            }
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "整理：查询本地文件失败", t)
            return Triple(0, 0, -1)
        }
        for ((id, name, curRel) in rows) {
            val type = typeOfName(name)
            if (type == null) { skipped++; continue }
            val target = targetRelFor(type, name)
            if (target == null) { skipped++; continue }
            if (curRel == target) { skipped++; continue }
            if (moveMediaItem(id, mediaTypes[id] ?: 0, name, target)) moved++ else failed++
        }
        return Triple(moved, skipped, failed)
    }

    /** 搬一个 MediaStore 条目到 targetRel。返回是否成功。
     *  ① 优先改 RELATIVE_PATH（只改索引，不搬数据，瞬时完成）
     *  ⚠️ **必须用文件真实所属的集合 URI**（Images/Video），不能用 Files 集合：
     *     Files 集合的白名单只有 Download/Documents，改到 Pictures 会抛
     *     "Primary directory Pictures not allowed"（2026-10-24 用户实测 355 个全失败）。
     *  ② 仍被拒 → 退化为「读流 → 按类型插到目标目录 → 删旧条目」（慢但能过）。 */
    private fun moveMediaItem(id: Long, mediaType: Int, name: String, targetRel: String): Boolean {
        val typeCol = when (mediaType) {
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Files.getContentUri("external_primary")
        }
        val filesUri = MediaStore.Files.getContentUri("external_primary")
        val fromUri = android.content.ContentUris.withAppendedId(filesUri, id)
        // ① 直接改路径
        try {
            val n = ctx.contentResolver.update(
                android.content.ContentUris.withAppendedId(typeCol, id),
                ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, targetRel) },
                null, null
            )
            if (n > 0) return true
            AppLog.w("GPhoto2", "整理：改路径未生效 $name，改用复制")
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "整理：改路径被拒 $name，改用复制", t)
        }
        // ② 复制 + 删旧（严控输出流非空与 IS_PENDING 解锁成功，失败必删 newUri 且绝不删原图）
        var newUri: android.net.Uri? = null
        return try {
            newUri = ctx.contentResolver.insert(typeCol, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeOfName(name))
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, targetRel)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }) ?: return false
            val targetUri = newUri
            val copied = ctx.contentResolver.openInputStream(fromUri)?.use { input ->
                ctx.contentResolver.openOutputStream(targetUri)?.use { out ->
                    input.copyTo(out, 64 * 1024)
                    out.flush()
                    true
                } ?: false
            } ?: false
            val ok = if (copied && android.os.Build.VERSION.SDK_INT >= 29) {
                ctx.contentResolver.update(
                    targetUri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null, null
                ) > 0
            } else copied
            if (ok) {
                ctx.contentResolver.delete(fromUri, null, null)
            } else {
                runCatching { ctx.contentResolver.delete(targetUri, null, null) }
            }
            ok
        } catch (t: Throwable) {
            newUri?.let { runCatching { ctx.contentResolver.delete(it, null, null) } }
            AppLog.w("GPhoto2", "整理：复制失败 $name", t)
            false
        }
    }

    /** SAF 侧整理，返回 (移动, 跳过, 失败) */
    private fun tidySaf(): Triple<Int, Int, Int> {
        var moved = 0
        var skipped = 0
        var failed = 0
        val uriStr = customDirUri.value ?: return Triple(0, 0, 0)
        val treeUri = android.net.Uri.parse(uriStr)
        val files = ArrayList<Triple<String, String, String>>()   // (docId, 文件名, 当前相对路径)
        fun walk(dirId: String, path: String, depth: Int) {
            val dirs = ArrayList<Pair<String, String>>()
            try {
                ctx.contentResolver.query(
                    android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId),
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null, null, null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val nm = c.getString(1) ?: continue
                        if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR) dirs.add(id to nm)
                        else files.add(Triple(id, nm, path))
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "整理：遍历 SAF 目录失败", t)
            }
            if (depth < 2) for ((id, nm) in dirs) walk(id, if (path.isEmpty()) nm else "$path/$nm", depth + 1)
        }
        walk(android.provider.DocumentsContract.getTreeDocumentId(treeUri), "", 0)

        for ((docId, name, curPath) in files) {
            val type = typeOfName(name)
            if (type == null) { skipped++; continue }
            val stamp = stampFromName(name)
            if (dateFolderOn.value && stamp == null) { skipped++; continue }
            val sub = saveSubDir(type, stamp?.let { stampDateSub(it) }) ?: ""
            if (curPath == sub) { skipped++; continue }
            try {
                val src = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                val ok = ctx.contentResolver.openInputStream(src)?.use { input ->
                    saveToSafStream(uriStr, name, mimeOfName(name), input, sub.ifEmpty { null })
                } ?: false
                if (ok) {
                    // 复制成功才删旧文件；删不掉就留着（宁可多一份也别丢）
                    android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, src)
                    moved++
                } else failed++
            } catch (t: Throwable) {
                failed++
                AppLog.w("GPhoto2", "整理：SAF 移动失败 $name", t)
            }
        }
        return Triple(moved, skipped, failed)
    }

    fun setCustomDir(uri: String?) {
        customDirUri.value = uri
        if (uri == null) prefs.edit().remove("save_dir_uri").apply()
        else prefs.edit().putString("save_dir_uri", uri).apply()
        refreshDirDisplay()
    }

    /** 目录行的友好显示：默认 = 相对路径；自定义 = 目录名（SAF 查询 DISPLAY_NAME） */
    fun refreshDirDisplay() {
        val u = customDirUri.value
        if (u == null) {
            dirDisplay.value = "Pictures/ShineMeow（默认）"
            return
        }
        try {
            val treeUri = android.net.Uri.parse(u)
            val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            )
            ctx.contentResolver.query(
                doc, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    dirDisplay.value = c.getString(0) ?: u
                    return
                }
            }
            dirDisplay.value = u
        } catch (t: Throwable) {
            dirDisplay.value = u
        }
    }

    private fun loadDownloaded() {
        downloadedNames.value =
            prefs.getStringSet("downloaded_names", emptySet()) ?: emptySet()
        syncDownloadedNames()   // 本地文件可能已被用户删除，先与磁盘对齐
    }

    private fun markDownloaded(name: String) {
        val s = downloadedNames.value + name
        downloadedNames.value = s
        prefs.edit().putStringSet("downloaded_names", s).apply()
    }

    /** 扫描本地实际存在的文件名：MediaStore 默认位置 + SAF 自定义目录（含两级子夹）。
     *  Movies/ShineMeow% 兼容 2026-10-24 之前把视频存到 Movies 的旧文件（新文件改存 Pictures）。 */
    private fun queryLocalFileNames(): Set<String> {
        val out = HashSet<String>()
        try {
            val col = MediaStore.Files.getContentUri("external_primary")
            ctx.contentResolver.query(
                col,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("Pictures/ShineMeow%", "Download/ShineMeow%", "Movies/ShineMeow%"),
                null
            )?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out.add(it) }
            }
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "MediaStore 已下载扫描失败", t)
        }
        customDirUri.value?.let { uriStr ->
            try {
                val treeUri = android.net.Uri.parse(uriStr)
                // 递归两层：日期/格式 两级子夹里的文件也要算进来（按格式保存后是两级）
                fun walk(dirId: String, depth: Int) {
                    val dirs = mutableListOf<String>()
                    ctx.contentResolver.query(
                        android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId),
                        arrayOf(
                            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                        ),
                        null, null, null
                    )?.use { c ->
                        while (c.moveToNext()) {
                            if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                                dirs.add(c.getString(0))
                            else c.getString(1)?.let { out.add(it) }
                        }
                    }
                    if (depth < 2) for (d in dirs) walk(d, depth + 1)
                }
                walk(android.provider.DocumentsContract.getTreeDocumentId(treeUri), 0)
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "SAF 已下载扫描失败", t)
            }
        }
        return out
    }

    /** 已下载状态与本地文件对齐：磁盘上已不存在的条目从 downloaded_names 移除 */
    private fun syncDownloadedNames() {
        val before = downloadedNames.value
        if (before.isEmpty()) return
        val disk = queryLocalFileNames()
        val valid = before.filterTo(HashSet()) { it in disk }
        if (valid.size != before.size) {
            downloadedNames.value = valid
            prefs.edit().putStringSet("downloaded_names", valid).apply()
            AppLog.i("GPhoto2", "已下载同步：${before.size} → ${valid.size}（本地已删除的条目已清除）")
        }
    }

    /* ---------- 存储统计：已下载照片（设置·存储分区展示）---------- */

    val dlPhotoStats = mutableStateOf<DlPhotoStats?>(null)

    /** 后台重算已下载照片统计（进入设置页时与手动「刷新」触发） */
    fun refreshDownloadStats() {
        Thread {
            try {
                dlPhotoStats.value = computeDownloadStats()
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "存储统计失败", t)
            }
        }.start()
    }

    /** 统计数据源与保存逻辑对齐（两处同时统计——换过目录的旧文件也真实占用空间）：
     *  ① 默认位置（MediaStore）：Pictures/ShineMeow% + NEF 回退 Download/ShineMeow%；
     *  ② 自定义目录（SAF tree）：根 + 日期子目录（写入最多两级，遍历同深防失控）。
     *  按扩展名分类：jpg/jpeg → JPG，nef/nrw → RAW（尼康 RAW 家族），其余忽略。 */
    private fun computeDownloadStats(): DlPhotoStats {
        var jpgN = 0
        var jpgB = 0L
        var nefN = 0
        var nefB = 0L
        var mp4N = 0
        var mp4B = 0L
        var movN = 0
        var movB = 0L
        fun add(name: String?, size: Long) {
            val ext = name?.substringAfterLast('.', "")?.lowercase() ?: return
            when (ext) {
                "jpg", "jpeg" -> { jpgN++; jpgB += size }
                "nef", "nrw" -> { nefN++; nefB += size }
                "mp4" -> { mp4N++; mp4B += size }
                "mov" -> { movN++; movB += size }
            }
        }
        try {
            val col = MediaStore.Files.getContentUri("external_primary")
            ctx.contentResolver.query(
                col,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("Pictures/ShineMeow%", "Download/ShineMeow%", "Movies/ShineMeow%"),
                null
            )?.use { c ->
                while (c.moveToNext())
                    add(c.getString(0), if (c.isNull(1)) 0L else c.getLong(1))
            }
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "存储统计 MediaStore 查询失败", t)
        }
        customDirUri.value?.let { uriStr ->
            try {
                val treeUri = android.net.Uri.parse(uriStr)
                fun walk(docId: String, depth: Int) {
                    val dirs = mutableListOf<String>()
                    ctx.contentResolver.query(
                        android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId),
                        arrayOf(
                            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                            android.provider.DocumentsContract.Document.COLUMN_SIZE
                        ),
                        null, null, null
                    )?.use { c ->
                        while (c.moveToNext()) {
                            if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR)
                                c.getString(0)?.let { dirs.add(it) }
                            else
                                add(c.getString(1), if (c.isNull(3)) 0L else c.getLong(3))
                        }
                    }
                    if (depth < 2) for (d in dirs) walk(d, depth + 1)
                }
                walk(android.provider.DocumentsContract.getTreeDocumentId(treeUri), 0)
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "存储统计 SAF 遍历失败", t)
            }
        }
        return DlPhotoStats(jpgN, jpgB, nefN, nefB, mp4N, mp4B, movN, movB)
    }

    /* ---------- 高清预览开关（默认关，持久化；Q3 定案）---------- */
    // 默认开（2026-10-23 用户要求）：仍可手动关，prefs 里存过以存的为准
    var hiresOn: Boolean by mutableStateOf(prefs.getBoolean("set_hires_preview", true))

    fun setHiresPreview(v: Boolean) {
        hiresOn = v
        prefs.edit().putBoolean("set_hires_preview", v).apply()
    }

    /* ---------- 下载过滤（跳过已下载；仅批量下载所选，预览页重下不受影响）---------- */
    var skipDownloadedOn: Boolean by mutableStateOf(prefs.getBoolean("set_skip_downloaded", true))

    fun setSkipDownloaded(v: Boolean) {
        skipDownloadedOn = v
        prefs.edit().putBoolean("set_skip_downloaded", v).apply()
    }

    /* ---------- 连接状态机：本会话是否连接成功过（决定断开时用红图标还是状态条）---------- */
    var everConnected: Boolean by mutableStateOf(false)

    /* ---------- 外观：深浅色（2026-10-23 用户改为自适应）----------
     * 三态 themeMode：0 = 跟随系统（默认）· 1 = 浅色 · 2 = 深色。
     * 整个 App 的取色都读 `darkModeOn`（派生值），所以"跟随系统"时系统一切换，
     * 所有 UiSpec 取色处随状态重组自动变色，不需要重启。
     * 系统深浅由 Application 的 ComponentCallbacks 维护：比在 Activity 里读
     * isSystemInDarkTheme() 更早、且 Activity 因 uiMode 重建时也不会丢。 */
    /** 旧 boolean 键 `set_dark_mode` 迁移：**只有存过 true 才迁成"深色"**；
     *  存过 false / 从没动过的一律落到"跟随系统"——用户这次明确要自适应，默认就该跟手机走。 */
    private fun readThemeMode(): Int {
        if (prefs.contains("set_theme_mode")) return prefs.getInt("set_theme_mode", 0).coerceIn(0, 2)
        return if (prefs.getBoolean("set_dark_mode", false)) 2 else 0
    }

    private fun currentSystemDark(): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** 0=跟随系统 1=浅色 2=深色（设置页三选，持久化） */
    var themeMode: Int by mutableStateOf(readThemeMode())
        private set

    /** 系统当前是否深色（ComponentCallbacks 维护，实时） */
    var systemDark: Boolean by mutableStateOf(currentSystemDark())
        private set

    /** 界面实际是否深色：跟随系统时取 systemDark —— 所有取色处读的就是这个 */
    val darkModeOn: Boolean
        get() = when (themeMode) {
            0 -> systemDark
            1 -> false
            else -> true
        }

    private var configCallbacks: ComponentCallbacks? = null

    init {
        val cb = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                val dark = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
                if (dark != systemDark) {
                    systemDark = dark
                    AppLog.i("GPhoto2", "系统深浅色切换 → %s（当前模式=%d）".format(
                        if (dark) "深色" else "浅色", themeMode))
                }
            }

            override fun onLowMemory() {}
        }
        configCallbacks = cb
        ctx.registerComponentCallbacks(cb)
    }

    fun setAppearance(m: Int) {
        themeMode = m.coerceIn(0, 2)
        prefs.edit().putInt("set_theme_mode", themeMode).apply()
        AppLog.i("GPhoto2", "外观模式 → %s（实际=%s）".format(
            THEME_MODE_LABELS[themeMode], if (darkModeOn) "深色" else "浅色"))
    }

    /* 日志总开关已删除（2026-10-24 用户要求：始终记录），只剩详细日志这一档 */

    /* ---------- 详细日志（V 级也入文件，2026-10-23 用户要求） ---------- */
    val verboseLog = mutableStateOf(prefs.getBoolean("set_verbose_log", false))

    fun setVerboseLog(on: Boolean) {
        verboseLog.value = on
        prefs.edit().putBoolean("set_verbose_log", on).apply()
        AppLog.applyVerbose(on)
        AppLog.i("LOG", "详细日志 → ${if (on) "开（帧级/块级明细入文件）" else "关（仅 logcat）"}")
    }

    /* ---------- 实时帧率叠加显示（2026-10-23 用户要求） ---------- */
    val showFps = mutableStateOf(prefs.getBoolean("set_show_fps", false))

    fun setShowFps(on: Boolean) {
        showFps.value = on
        prefs.edit().putBoolean("set_show_fps", on).apply()
        AppLog.i("LOG", "帧率叠加 → ${if (on) "开" else "关"}")
    }

    /* ---------- 性能/诊断分区：默认隐藏，连点「关于」版本号 6 次才显示（2026-10-23 用户要求） ----------
     *  动机：诊断项都是"改错会变慢/变怪"的调优开关，普通用户不该在设置主路径上看到。
     *  显示后状态持久化（下次进设置仍在），分区底部有「隐藏」按钮可再收起。 */
    val diagVisible = mutableStateOf(prefs.getBoolean("set_diag_visible", false))

    fun setDiagVisible(on: Boolean) {
        diagVisible.value = on
        prefs.edit().putBoolean("set_diag_visible", on).apply()
        AppLog.i("LOG", "性能/诊断 → ${if (on) "显示" else "隐藏"}")
    }

    /** 日志开销自检（诊断）：`--ez logbench true`
     *  分三种配置测**调用方成本**（主线程真正付出的那部分），再单独测落盘总耗时。
     *  ⚠️ 每阶段只灌 400 条并先 flushSync：一次灌几千条会把 logd 打满、队列溢出，
     *  测出来的是"洪泛场景"而不是日常场景（第一版就踩了这个坑）。 */
    fun runLogBench() {
        Thread {
            fun phase(logcatOn: Boolean, fileOn: Boolean): Double {
                AppLog.logcat = logcatOn
                AppLog.fileMinLevel = if (fileOn) AppLog.D else 'Z'
                AppLog.flushSync(800)
                repeat(50) { AppLog.i("BENCH", "预热 $it") }
                AppLog.flushSync(800)
                val t = System.nanoTime()
                repeat(400) { AppLog.i("BENCH", "第 $it 条 a=0x%04x b=%d".format(it and 0xFFFF, it)) }
                return (System.nanoTime() - t) / 400.0 / 1000.0
            }

            val onlyFile = phase(logcatOn = false, fileOn = true)
            val onlyLogcat = phase(logcatOn = true, fileOn = false)
            val both = phase(logcatOn = true, fileOn = true)
            // 落盘吞吐：400 条从入队到全部写进文件的总耗时（在写线程上，不占主线程）
            AppLog.flushSync(1000)
            val t0 = System.nanoTime()
            repeat(400) { AppLog.i("BENCH", "落盘测速 $it") }
            AppLog.flushSync(3000)
            val drainMs = (System.nanoTime() - t0) / 1_000_000.0

            mainHandler.post {
                val t1 = System.nanoTime()
                repeat(200) { AppLog.i("BENCH", "主线程第 $it 条 a=0x%04x b=%d".format(it and 0xFFFF, it)) }
                val mn = (System.nanoTime() - t1) / 200.0 / 1000.0
                AppLog.flushSync(1000)
                AppLog.i(
                    "BENCH",
                    "日志开销 调用方: 只文件=%.1fus 只logcat=%.1fus 两者=%.1fus 主线程=%.1fus ｜ 落盘400条=%.1fms %s"
                        .format(onlyFile, onlyLogcat, both, mn, drainMs, AppLog.stats())
                )
            }
        }.apply { isDaemon = true; name = "log-bench"; start() }
    }

    init {
        // 启动即应用持久化的详细日志开关（AppLog.init 已在 Activity onCreate 里先跑过）
        AppLog.applyVerbose(verboseLog.value)
        // 导出日志时的「现场快照」：光看日志不知道当时连的是哪台机、哪个通道、什么状态。
        // 只在导出那一刻求值（不是每帧），不影响性能。
        AppLog.sessionSnapshot = {
            buildString {
                appendLine("# 导出瞬间的 App / 连接现场")
                appendLine("连接: connected=$connected connecting=$connecting phase=${connPhase.value} channel=${connChannel.value}")
                appendLine("相机: ${connDetail.value}")
                appendLine("通道详情: ${connText.value}")
                appendLine("相机 IP: ${connectedIp.value}")
                appendLine("枚举: 照片=${photoRows.size} 配对=${pairRowsAll.size} 合并=${mergePairs.value} 分块=${chunkedLoad.value} 上限=${displayLimit.value}")
                appendLine("滚动条: 显示阈值=${scrollbarThreshold.value} 中段步长=${sbMidStep.value}px 快段步长=${sbFastStep.value}px")
                appendLine("参数: readOnly=${paramsReadOnly.value} 能力表=${descCache.size} 视频能力表=${videoDescCache.size} version=${paramsVersion.value}")
                appendLine("取景: active=${lvActive.value} enabled=${lvEnabled.value} fps=${lvFps.value} 空间=${lvSpaceW}x${lvSpaceH} 水平=${lvLevelDeg.value}")
                appendLine("外观: themeMode=$themeMode(${THEME_MODE_LABELS.getOrElse(themeMode) { "?" }}) 实际深色=$darkModeOn 主题=${UiSpec.currentTheme}")
                appendLine("日志: 文件下限=${AppLog.fileMinLevel} 详细=${AppLog.verbose} logcat=${AppLog.logcat} 内存保留=${AppLog.recentLines(Int.MAX_VALUE).size}行")
            }
        }
    }

    companion object {
        val THEME_MODE_LABELS = listOf("跟随系统", "浅色", "深色")
    }

    /* ---------- 外观：顶栏到状态栏余量（dp）：主页/下载队列/设置三页共用，
       0 = 紧贴状态栏，按机型显示状态自由调整（默认取 UiSpec.TOPBAR_GAP）---------- */
    val topBarGapDp = mutableStateOf(prefs.getInt("set_topbar_gap", UiSpec.TOPBAR_GAP.value.toInt()))

    fun setTopBarGap(v: Int) {
        topBarGapDp.value = v.coerceIn(0, 32)
        prefs.edit().putInt("set_topbar_gap", topBarGapDp.value).apply()
    }

    /* ---------- 外观：配色主题（设置·外观切换 → 写 UiSpec.currentTheme，
       取色处自动重组，实时生效；持久化到 set_ui_theme）---------- */
    val themeKey = mutableStateOf(
        runCatching {
            ThemeKey.valueOf(prefs.getString("set_ui_theme", ThemeKey.DEFAULT.name) ?: ThemeKey.DEFAULT.name)
        }.getOrDefault(ThemeKey.DEFAULT)
    )

    fun setTheme(k: ThemeKey) {
        themeKey.value = k
        UiSpec.currentTheme = k
        prefs.edit().putString("set_ui_theme", k.name).apply()
        AppLog.i("GPhoto2", "外观: 配色主题切换为 ${k.label}")
    }

    // 放在 themeKey 声明之后：init 块按源码顺序执行，启动时恢复上次选择的配色主题
    init { UiSpec.currentTheme = themeKey.value }

    init {
        loadDownloaded()
        mergePairs.value = prefs.getBoolean("set_merge_pairs", false)
        dateFolderOn.value = prefs.getBoolean("set_date_folder", true)   // 默认开（Q3=A）
        customDirUri.value = prefs.getString("save_dir_uri", null)
        refreshDirDisplay()
    }

    /* ---------- 日志 ---------- */
    var uiLog by mutableStateOf("")

    /* ---------- 事件轮询 ---------- */
    @Volatile private var pollerRunning = false
    private var eventThread: Thread? = null
    /** USB 侧 ObjectAdded 句柄缓冲：事件线程常驻消费后，拍后刷新改从这里取
     *  （否则谁先读谁拿走，句柄会丢 → 只能回退全量枚举）。 */
    private val usbPendingHandles = java.util.Collections.synchronizedSet(LinkedHashSet<Int>())

    /* ---------- 后台保活 ---------- */
    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null

    /** 连接时相机流量实际走的**受管网络**（2026-10-23）。
     *  热点直连模式（相机连手机热点）为 null —— 那走本机 AP 接口，与本机 Wi-Fi 是否掉线
     *  无关，绝不能拿 Wi-Fi 掉线事件去判它失联。 */
    @Volatile private var camNetwork: android.net.Network? = null
    /** 系统网络事件监听（Wi-Fi onLost/onAvailable），见 registerNetWatch */
    private var netWatch: android.net.ConnectivityManager.NetworkCallback? = null

    fun splitInfo(info: String): Pair<String, String> {
        val p = info.split('|')
        return (p.getOrNull(0)?.ifEmpty { "Nikon" } ?: "Nikon") to (p.getOrNull(1)?.ifEmpty { "?" } ?: "?")
    }

    /** 手机热点是否开启（本 App 的主拓扑 = 相机连手机热点，热点是前提）。
     *  getWifiApState 是隐藏 API，走反射取；WIFI_AP_STATE_ENABLED = 13。
     *  检测失败（机型差异/权限）一律视为开启，绝不误拦连接。 */
    fun isHotspotOn(): Boolean {
        return try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            val state = wm.javaClass.getMethod("getWifiApState").invoke(wm) as Int
            state == 13
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "热点状态检测失败（按开启处理）: ${t.message}")
            true
        }
    }

    /** 热点状态的可观察缓存：初始化时求值一次（isHotspotOn 是 fun 无顺序问题），onResume 时刷新（从热点设置页返回即生效） */
    var hotspotOnState by mutableStateOf(isHotspotOn())
        private set

    fun refreshHotspot() { hotspotOnState = isHotspotOn() }

    /** 热点未开提示开关（设置项，默认开）：未连接且热点未开时，连接页 Wi-Fi 卡下方显示跳转提示 */
    val hotspotHintOn = mutableStateOf(prefs.getBoolean("set_hotspot_hint", true))
    fun setHotspotHint(v: Boolean) {
        hotspotHintOn.value = v
        prefs.edit().putBoolean("set_hotspot_hint", v).apply()
    }

    /** USB 整文件传输开关（默认开=单事务 0x1009 整包读取更快，进度按 bulk 轮回调）：
     *  关闭后下载走 1MB 分段 0x101B（兼容优先）。两种模式失败均自动回退另一路径。 */
    val usbWholeTransfer = mutableStateOf(prefs.getBoolean("set_usb_whole", true))
    fun setUsbWholeTransfer(v: Boolean) {
        usbWholeTransfer.value = v
        prefs.edit().putBoolean("set_usb_whole", v).apply()
    }

    /* ---------- 扫描 ---------- */

    /** Wi-Fi 侧 /24 网段及其「出接口方式」：
     *  ① 受管 Wi-Fi 网络（手机连 Wi-Fi/相机热点）：带 Network 对象，扫描 socket
     *     由 network.socketFactory 创建（逐 socket 精确绑定，不污染进程默认网络）；
     *  ② 本机热点接口（MIUI 开热点不建 NetworkAgent，热点不是受管网络）：带本机
     *     热点地址，socket 绑定该源地址即可从热点接口出包。
     *  小米 11 实测：热点网段的目标命中规则链 fwmark 0x0/0x10000 → 热点直连
     *  路由表（表 97 = 192.168.18.0/24 dev wlan1），无需任何进程级绑定。 */
    private data class WifiRoute(val prefix: String, val network: Network?, val localAddr: java.net.InetAddress?)

    private fun wifiRoutes(): List<WifiRoute> {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val out = LinkedHashMap<String, WifiRoute>()
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val lp = cm.getLinkProperties(net) ?: continue
            for (la in lp.linkAddresses) {
                val a = la.address.address
                if (a is Array<*> || a.size != 4) continue
                if (la.prefixLength == 24) {
                    val p = "${a[0].toInt() and 0xFF}.${a[1].toInt() and 0xFF}.${a[2].toInt() and 0xFF}"
                    if (!out.containsKey(p)) out[p] = WifiRoute(p, net, null)
                }
            }
        }
        // 接口枚举兜底（热点非受管网络时的唯一来源）；受管已覆盖的网段跳过
        for ((p, addr) in interfaceWifiAddrs())
            if (!out.containsKey(p)) out[p] = WifiRoute(p, null, addr)
        return out.values.toList()
    }

    /** 网卡侧 Wi-Fi 接口的 IPv4（/24 前缀 → 本机地址）。
     *  接口典型名：wlan0（Wi-Fi 客户端）/ swlan0、ap0、softap0（热点）；
     *  蜂窝（rmnet/ccmni）与回环排除。枚举失败返回空表（不阻断扫描）。 */
    private fun interfaceWifiAddrs(): List<Pair<String, java.net.InetAddress>> {
        val out = LinkedHashMap<String, java.net.InetAddress>()
        try {
            for (nif in java.net.NetworkInterface.getNetworkInterfaces()) {
                if (nif == null || !nif.isUp || nif.isLoopback) continue
                val name = nif.name.lowercase()
                val wifiSide = name.startsWith("wlan") || name.startsWith("swlan") ||
                    name.startsWith("softap") || name.startsWith("ap")
                if (!wifiSide) continue
                for (ia in nif.inetAddresses) {
                    val a = (ia as? java.net.Inet4Address)?.address ?: continue
                    if (a.size != 4) continue
                    val prefix = "${a[0].toInt() and 0xFF}.${a[1].toInt() and 0xFF}.${a[2].toInt() and 0xFF}"
                    if (!out.containsKey(prefix)) out[prefix] = ia
                }
            }
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "网卡网段枚举失败: ${t.message}")
        }
        return out.map { it.key to it.value }
    }

    /** 热点网段 = 本机 Wi-Fi 侧接口网段中「不在受管网络列表」的部分。
     *  MIUI 等机型开热点时只挂接口（wlan1/swlan0）不建 NetworkAgent，热点不是
     *  受管网络——cm.allNetworks 拿不到 Network 对象。发往热点网段的连接
     *  【无需绑定】：未标记 socket 命中规则链 fwmark 0x0/0x10000 → 热点直连
     *  路由表（小米 11 实测表 97）。
     *  返回 (网段前缀, 本机热点地址)，null = 无热点或热点即受管网络（手机连相机热点场景）。 */
    private fun hotspotSubnet(): Pair<String, java.net.InetAddress>? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val managed = HashSet<String>()
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val lp = cm.getLinkProperties(net) ?: continue
            for (la in lp.linkAddresses) {
                val a = la.address.address
                if (a is Array<*> || a.size != 4) continue
                managed.add("${a[0].toInt() and 0xFF}.${a[1].toInt() and 0xFF}.${a[2].toInt() and 0xFF}")
            }
        }
        return interfaceWifiAddrs().firstOrNull { it.first !in managed }
    }

    /** mDNS 服务发现找相机（主路径）：相机在 Wi-Fi 上广播
     *  _ptp._tcp / _nikon._tcp 服务，系统 NsdManager（netd mdnsd）在【所有】
     *  接口上做多播收听，不受 App 进程默认网络/路由绑定影响——一次发现直接
     *  拿到相机 IP，免去 /24 全网段扫描（16~20s）。返回 PTP/IP 端口(15740)
     *  在监听的相机 IP 列表。 */
    private fun mdnsDiscoverCameras(timeoutMs: Long = 8000L): List<String> {
        val nsd = try {
            ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager
        } catch (_: Throwable) { null }
        if (nsd == null) {
            AppLog.i("GPhoto2", "发现: NsdManager 不可用，走网段扫描")
            return emptyList()
        }
        val found = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        val listeners = ArrayList<NsdManager.DiscoveryListener>()
        for (svc in arrayOf("_ptp._tcp.", "_nikon._tcp.")) {
            val l = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(type: String?) {
                    AppLog.i("GPhoto2", "发现: mDNS 开始 $type")
                }
                override fun onDiscoveryStopped(type: String?) {}
                override fun onStartDiscoveryFailed(type: String?, err: Int) {
                    AppLog.w("GPhoto2", "发现: mDNS 启动失败($err) $type")
                }
                override fun onStopDiscoveryFailed(type: String?, err: Int) {}
                override fun onServiceLost(si: NsdServiceInfo?) {}
                override fun onServiceFound(si: NsdServiceInfo?) {
                    si ?: return
                    AppLog.i("GPhoto2", "发现: mDNS 找到 ${si.serviceName} @ ${si.serviceType}")
                    try {
                        nsd.resolveService(si, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo?, err: Int) {
                                AppLog.w("GPhoto2", "发现: resolve 失败($err) ${info?.serviceName}")
                            }
                            override fun onServiceResolved(info: NsdServiceInfo?) {
                                val ip = info?.host?.hostAddress ?: return
                                if (info.port != 15740) {
                                    AppLog.i("GPhoto2", "发现: ${info.serviceName} → $ip:${info.port} 非 PTP/IP 端口，跳过")
                                    return
                                }
                                if (found.add(ip))
                                    AppLog.i("GPhoto2", "发现: mDNS 命中相机 $ip（${info.serviceName}）")
                            }
                        })
                    } catch (t: Throwable) {
                        AppLog.w("GPhoto2", "发现: resolve 异常 ${t.message}")
                    }
                }
            }
            listeners.add(l)
            try {
                nsd.discoverServices(svc, NsdManager.PROTOCOL_DNS_SD, l)
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "发现: mDNS 启动异常($svc) ${t.message}")
            }
        }
        // 睡眠窗口改为分段轮询（原 Thread.sleep(8000) 硬睡满：点取消后要等 8s 才退出，
        // 且命中相机后也傻等满窗）：
        //  · 每 200ms 查一次 wifiCancelRequested → 点取消亚秒级退出
        //  · 提前命中相机（found 非空）→ 多留 600ms 收尾 resolve 回调即返回，
        //    正常路径也不再等满 8s
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        var earlyExitAt = 0L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (wifiCancelRequested) break
            if (found.isNotEmpty()) {
                if (earlyExitAt == 0L) earlyExitAt = SystemClock.elapsedRealtime() + 600
                if (SystemClock.elapsedRealtime() >= earlyExitAt) break
            }
            val remain = deadline - SystemClock.elapsedRealtime()
            try { Thread.sleep(minOf(200L, remain.coerceAtLeast(1L))) } catch (_: InterruptedException) {}
        }
        for (l in listeners) try { nsd.stopServiceDiscovery(l) } catch (_: Throwable) {}
        Thread.sleep(300)   // 给最后的 resolve 回调留收尾时间
        val out = found.toList()
        AppLog.i("GPhoto2", "发现: mDNS 结果 $out (cancel=$wifiCancelRequested)")
        return out
    }

    /** 相机 IP 所在网段的进程绑定（供 native 探测/会话用——native socket 无法
     *  逐 socket 绑 Network）：
     *  - 受管 Wi-Fi 网段（手机连相机热点 AP 模式）：bindProcessToNetwork 该网络，
     *    默认网络是移动数据时 native socket 不绑定到不了相机；
     *  - 本机热点网段（相机连手机热点）：【不绑定】——未标记 socket 命中规则链
     *    fwmark 0x0/0x10000 → 热点直连路由表（小米 11 实测表 97）；
     *    此前的热点 netId 手工绑定（反射/Parcel 伪造）全属多余且有害（会打上
     *    explicit 标记反而错过直连规则）。 */
    private fun bindProcessForCameraSubnet(cameraIp: String) {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val camBytes = try {
            java.net.InetAddress.getByName(cameraIp).address
        } catch (_: Exception) { return }
        if (camBytes.size != 4) return
        val camPrefix = "${camBytes[0].toInt() and 0xFF}.${camBytes[1].toInt() and 0xFF}.${camBytes[2].toInt() and 0xFF}"
        for (r in wifiRoutes()) {
            if (r.prefix != camPrefix) continue
            // 热点网段：相机在手机热点里，没有受管 Network → 与本机 Wi-Fi 掉线无关
            val net = r.network ?: run { camNetwork = null; return }
            if (cm.bindProcessToNetwork(net)) {
                camNetwork = net                 // 供 Wi-Fi 掉线事件比对（见 registerNetWatch）
                AppLog.i("GPhoto2", "网络策略: 相机 $cameraIp 在受管网段 $camPrefix.x，进程绑定该网络")
            } else {
                AppLog.w("GPhoto2", "网络策略: 相机 $cameraIp 受管网段绑定失败，走默认网络")
            }
            return
        }
    }

    /** 并发扫描网段的 15740 端口（PTP/IP），返回开放的 IP 列表。
     *  abort 非空时逐任务检查，命中即跳过剩余目标提前收尾（Wi-Fi 取消用）。
     *  出接口选择（不做进程级绑定）：
     *  - 受管网络网段：socket 由该 Network 的 socketFactory 创建（逐 socket 绑定）；
     *  - 热点网段：socket 绑定本机热点接口源地址，内核按源地址匹配直连路由出包。 */
    private fun scanSubnet(
        route: WifiRoute,
        abort: (() -> Boolean)? = null,
        progress: (Int, Int) -> Unit
    ): List<String> {
        val found = java.util.Collections.synchronizedList(ArrayList<String>())
        val pool = java.util.concurrent.Executors.newFixedThreadPool(16)
        val ips = (1..254).map { "${route.prefix}.$it" }
        val latch = java.util.concurrent.CountDownLatch(ips.size)
        val done = java.util.concurrent.atomic.AtomicInteger()
        for (ip in ips) {
            pool.execute {
                try {
                    if (abort?.invoke() == true) return@execute   // 取消：跳过本目标
                    val s = route.network?.socketFactory?.createSocket() ?: java.net.Socket()
                    try {
                        route.localAddr?.let {
                            try { s.bind(java.net.InetSocketAddress(it, 0)) } catch (_: Throwable) {}
                        }
                        // 热点 Wi-Fi 高 RTT（实测 ping 52~235ms，SoftAp 排队/省电唤醒更慢），
                        // 300ms 会把唯一在线的相机漏成"无设备"；1200ms 下 16 并发扫 /24
                        // 最坏 ~19s，仍在 40s latch 内
                        s.connect(java.net.InetSocketAddress(ip, 15740), 400)
                        found.add(ip)
                    } finally { s.close() }
                } catch (_: Throwable) {
                } finally {
                    progress(done.incrementAndGet(), ips.size)
                    latch.countDown()
                }
            }
        }
        latch.await(40, java.util.concurrent.TimeUnit.SECONDS)
        pool.shutdownNow()
        return found
    }

    /** 设置页「扫描相机」：mDNS 发现（秒级）优先，无果再网段扫描 + 读取相机名 */
    fun scanForCameras() {
        scanning.value = true
        try {
            GPhoto2Bridge.setup(ctx)
            val candidates = ArrayList<String>()
            scanText.value = "正在搜索局域网内的相机…"
            candidates.addAll(mdnsDiscoverCameras())
            val routes = wifiRoutes()
            if (candidates.isEmpty() && routes.isEmpty()) {
                scanText.value = "未检测到可用 Wi-Fi，请确认已连入 Wi-Fi 或开启热点"
                return
            }
            if (candidates.isEmpty()) {
                for (r in routes) {
                    scanText.value = "正在扫描 ${r.prefix}.x…"
                    candidates.addAll(
                        scanSubnet(r) { done, total ->
                            scanText.value = "正在扫描 ${r.prefix}.x…（$done/$total）"
                        }
                    )
                }
            }
            val probed = ArrayList<Pair<String, String>>()
            for (ip in candidates.distinct()) {
                bindProcessForCameraSubnet(ip)   // 受管网段先绑定（native 探测用）；热点网段直连
                val info = synchronized(camMutex) { GPhoto2Bridge.nativeProbeCameraInfo(ip) } ?: "|"
                probed.add(ip to info)
            }
            runOnMain {
                scanResults.clear()
                scanResults.addAll(probed)
            }
            if (probed.isEmpty())
                scanText.value = "未找到相机，请确认相机已开启 Wi-Fi 等待连接"
        } finally {
            scanning.value = false
        }
    }

    /** 自动连接优先通道：usb（默认）/ wifi。仅影响启动时自动连接的尝试顺序，
     *  手动点双卡与 USB 插线自动连接均不受影响。 */
    /* ---------- 连接流程 ---------- */

    /** 当前所连 Wi-Fi 的网关 IP（手机连相机热点时 = 相机自身）；无 Wi-Fi 或无网关返回 null */
    private fun wifiGateway(): String? {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val lp = cm.getLinkProperties(net) ?: continue
            for (r in lp.routes) {
                if (r.isDefaultRoute) {
                    val g = r.gateway ?: continue
                    val a = g.address
                    if (a.size == 4) {
                        return "${a[0].toInt() and 0xFF}.${a[1].toInt() and 0xFF}." +
                            "${a[2].toInt() and 0xFF}.${a[3].toInt() and 0xFF}"
                    }
                }
            }
        }
        return null
    }

    /** 双卡入口（IO 线程）：按选择通道直连；未选则 USB 优先。成功后清双卡状态。
     *  Wi-Fi 进行中点 USB 卡 = 取消 Wi-Fi（探测/扫描阶段立即生效）+ 接力启动 USB。 */
    fun startConnect(channel: String?): Boolean {
        if (connected && !storageMode.value) return false
        // 从 U 盘切回相机：走独立退出流程，清空卡上文件与 U 盘状态
        if (storageMode.value) exitUsbStorage()
        // 用户手动发起（或手动切 USB）：作废排队中的自动重连并撤掉倒计时副行 ——
        // 否则几秒后那次定时重连会插进来抢相机通道（2026-10-23）。
        if (!autoReconnAttempt) {
            reconnGen++
            reconnWaiting = false
            reconnAttempt = 0
            clearReconnState()
        }
        // Wi-Fi 进行中点 USB 卡：请求取消 Wi-Fi（①②③ 阶段生效），其退出后自动启动 USB
        if (connecting && pendingChannel.value == "wifi" && channel == "usb") {
            wifiCancelRequested = true
            pendingChannel.value = "usb"
            connText.value = "已取消 Wi-Fi，USB 连接中…"
            setConnFailMsg("已取消 Wi-Fi，正在尝试 USB 连接")
            Thread { waitForWifiExitThenUsb() }.start()
            return true
        }
        if (connecting) return false
        if (!autoReconnAttempt) connFailMsg.value = ""   // 自动重连时保留断联原因
        pendingChannel.value = channel
        return when (channel) {
            "usb" -> tryConnectManualUsb()
            "wifi" -> wifiConnectFlow(preferScan = false)
            else -> connectionFlow()
        }
    }

    /** Wi-Fi 取消后的 USB 接力：等 Wi-Fi 线程退出后启动 USB 直连。
     *  不设超时——Wi-Fi 流程内部各调用（probe/扫描）都有自身超时、必然返回；
     *  旧实现 8s 放弃会导致 probe 长阻塞时永远卡在"连接中"。camMutex 保证两条
     *  PTP 通道不并发；Wi-Fi 意外成功（connected）则放弃 USB 接力。
     *  接力终止（无相机/未授权）必须把 connPhase 恢复 disconnected——
     *  否则 UI 卡在 connecting 转圈且无任何线程在跑。 */
    private fun waitForWifiExitThenUsb() {
        while (connecting && !connected) {
            try { Thread.sleep(20) } catch (_: InterruptedException) { return }
        }
        if (connecting || connected) return
        if (!autoReconnAttempt) connFailMsg.value = ""   // 自动重连期间保留断联原因，别清空主行
        val dev = UsbPtpSession.findCamera(usbManager)
        if (dev == null) {
            connPhase.value = "disconnected"
            connText.value = "未连接，请选择连接方式"
            connFailMsg.value = "未检测到尼康相机，请用数据线连接相机与手机"
            pendingChannel.value = null
            return
        }
        if (!UsbPtpSession.hasPermission(usbManager, dev)) {
            connPhase.value = "disconnected"
            connText.value = "未连接，请选择连接方式"
            UsbPtpSession.requestPermission(ctx, usbManager, dev)
            connFailMsg.value = "已请求 USB 权限，请在弹窗中允许"
            pendingChannel.value = null
            return
        }
        tryConnectUsbCore(dev, auto = false)
    }

    /** 连接代次：区分每一次 Wi-Fi 连接尝试，防止旧取消看门狗或滞后旧线程覆写新连接状态 */
    private val connectGen = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var cancelledConnectGen = 0

    /** Wi-Fi 卡连接中再点卡片 = 取消：探测/扫描阶段立即生效；进入配对后不可打断 */
    fun cancelWifiConnect() {
        if (connecting && pendingChannel.value == "wifi") {
            val gen = connectGen.get()
            cancelledConnectGen = gen
            wifiCancelRequested = true
            connText.value = "正在取消 Wi-Fi 连接…"
            armCancelWatchdog(gen)
        }
    }

    /** 取消看门狗：3s 未退出则复位 UI 状态，但不清零旧代次的取消标记（避免旧线程醒来误判未取消） */
    private fun armCancelWatchdog(gen: Int) {
        mainHandler.postDelayed(Runnable {
            if (gen != connectGen.get() || !connecting || !wifiCancelRequested) return@Runnable
            AppLog.w("GPhoto2", "取消看门狗：3s 未退出，强制复位连接状态（后台流程仍在收尾 gen=$gen）")
            connecting = false
            pendingChannel.value = null
            connPhase.value = "disconnected"
            connText.value = "已取消 · 点按重连"
            setConnFailMsg("已取消 Wi-Fi 连接，后台清理中…")
        }, 3000)
    }

    /** 手动点 USB 卡：已插线→直连；未插线→提示（UI 侧读 connFailMsg） */
    private fun tryConnectManualUsb(): Boolean {
        val dev = UsbPtpSession.findCamera(usbManager)
        if (dev == null) {
            connFailMsg.value = "未检测到尼康相机，请用数据线连接相机与手机"
            pendingChannel.value = null
            return false
        }
        if (!UsbPtpSession.hasPermission(usbManager, dev)) {
            UsbPtpSession.requestPermission(ctx, usbManager, dev)
            connFailMsg.value = "已请求 USB 权限，请在弹窗中允许"
            pendingChannel.value = null
            return false
        }
        return tryConnectUsbCore(dev, auto = false)
    }

    /** Wi-Fi 取消检查（①②③ 阶段调用）：按连接代次判断，命中即收尾退出。 */
    private fun wifiCancelled(gen: Int = connectGen.get()): Boolean {
        val cancelled = wifiCancelRequested || cancelledConnectGen == gen || connectGen.get() != gen
        if (!cancelled) return false
        if (connectGen.get() != gen) return true
        if (pendingChannel.value == "usb") {
            connText.value = "已取消 Wi-Fi，USB 连接中…"
        } else {
            connText.value = "已取消"
            connPhase.value = "disconnected"
            setConnFailMsg("已取消 Wi-Fi 连接")
            pendingChannel.value = null
        }
        return true
    }

    /** Wi-Fi 连接（IO 线程）：上次 IP → mDNS 发现 → 网段扫描（兜底）→ 命中即连。 */
    private fun wifiConnectFlow(preferScan: Boolean): Boolean {
        val gen = connectGen.incrementAndGet()
        wifiCancelRequested = false
        connecting = true
        connPhase.value = "connecting"
        pendingChannel.value = "wifi"   // 标记当前尝试通道（双卡进度归位用）
        var ok = false                  // 供 finally 判断"自动重连这次到底连上没有"
        try {
            GPhoto2Bridge.setup(ctx)
            if (wifiCancelled(gen)) return false
            if (!preferScan) {
                val lastIp = prefs.getString("camera_ip", null)
                if (lastIp != null) {
                    connText.value = "正在连接上次的相机 $lastIp…"
                    bindProcessForCameraSubnet(lastIp)
                    val info = synchronized(camMutex) { GPhoto2Bridge.nativeProbeCameraInfo(lastIp) }
                    if (wifiCancelled(gen)) return false
                    if (info != null) return finishConnect(lastIp, info).also { ok = it }
                    AppLog.i("GPhoto2", "上次 IP $lastIp 不可达，转为 mDNS/网段发现")
                }
            }
            connText.value = "正在搜索局域网内的相机…"
            var candidates = mdnsDiscoverCameras()
            if (wifiCancelled(gen)) return false
            val routes = wifiRoutes()
            if (candidates.isEmpty() && routes.isEmpty()) {
                connText.value = "未检测到可用 Wi-Fi"
                connPhase.value = "disconnected"
                setConnFailMsg("未检测到可用 Wi-Fi，请确认已连入 Wi-Fi 或开启热点")
                pendingChannel.value = null
                return false
            }
            if (candidates.isEmpty()) {
                for (r in routes) {
                    if (wifiCancelled(gen)) return false
                    connText.value = "正在扫描网络 ${r.prefix}.x…"
                    candidates = scanSubnet(r, abort = { wifiCancelRequested || cancelledConnectGen == gen || connectGen.get() != gen }) { done, total ->
                        if (!wifiCancelRequested && connectGen.get() == gen)
                            connText.value = "正在扫描网络 ${r.prefix}.x…（$done/$total）"
                    }
                    if (wifiCancelled(gen)) return false
                    if (candidates.isNotEmpty()) break
                }
            }
            if (candidates.isEmpty()) {
                connText.value = "未找到相机，请确认相机已开启 Wi-Fi 等待连接"
                connPhase.value = "disconnected"
                setConnFailMsg("未找到相机，请确认相机已开启 Wi-Fi 等待连接")
                pendingChannel.value = null
                return false
            }
            val named = ArrayList<Pair<String, String>>()
            for (ip in candidates) {
                if (wifiCancelled(gen)) return false
                bindProcessForCameraSubnet(ip)
                val info = synchronized(camMutex) { GPhoto2Bridge.nativeProbeCameraInfo(ip) } ?: "|"
                named.add(ip to info)
            }
            if (named.size == 1) {
                val (ip, info) = named[0]
                return finishConnect(ip, info).also { ok = it }
            }
            runOnMain {
                scanResults.clear()
                scanResults.addAll(named)
            }
            connText.value = "发现 ${named.size} 台相机，请在上方选择"
            connPhase.value = "disconnected"
            setConnFailMsg("发现 ${named.size} 台相机，请在下方选择")
            pendingChannel.value = null
            return false
        } finally {
            val isCurrent = connectGen.get() == gen
            val cancelled = wifiCancelRequested || cancelledConnectGen == gen
            if (isCurrent) {
                connecting = false
                wifiCancelRequested = false
            }
            if (!ok && !connected && isCurrent) {
                if (autoReconnAttempt) {
                    if (cancelled) {
                        reconnAttempt = 0
                        clearReconnState()
                        connPhase.value = "disconnected"
                        connText.value = "已取消 · 点按重连"
                        setConnFailMsg("已取消自动重连")
                        pendingChannel.value = null
                        AppLog.i("GPhoto2", "自动重连被用户取消 → 停止退避")
                    } else {
                        onAutoReconnectAttemptFailed()
                        if (connPhase.value == "connecting") {
                            connPhase.value = "disconnected"
                            pendingChannel.value = null
                        }
                    }
                } else if (connPhase.value == "connecting" && pendingChannel.value != "usb") {
                    // 手动连接遇未捕获异常兜底复位，防止 UI 永久卡在 connecting
                    connPhase.value = "disconnected"
                    pendingChannel.value = null
                    if (connFailMsg.value.isEmpty()) {
                        connFailMsg.value = "连接失败，请重试或改用其他连接方式"
                    }
                }
            }
        }
    }

    /** 连接总流程（IO 线程）：USB 直连优先（插线即走 USB）→ 未选通道时按自动连接偏好
     *  决定先试哪条；Wi-Fi 内部 = 上次 IP → 网段扫描（热点网段优先）→ 命中即连。 */
    fun connectionFlow(): Boolean {
        if (connecting || connected) return false
        // 手动点了 Wi-Fi 卡 → 跳过 USB 直抢（用户意图优先）
        if (pendingChannel.value == "wifi") {
            pendingChannel.value = null
            return wifiConnectFlow(preferScan = false)
        }
        connFailMsg.value = ""
        // ⓪ USB 直连优先：插着已授权的尼康相机 → 直接走 USB，跳过整个 Wi-Fi 流程
        UsbPtpSession.findCamera(usbManager)?.let { dev ->
            if (UsbPtpSession.hasPermission(usbManager, dev)) {
                pendingChannel.value = "usb"   // 标记当前尝试通道（双卡进度归位用）
                if (tryConnectUsbCore(dev, auto = false)) return true
            }
        }
        // Wi-Fi 已连接 + 自动连接偏好 USB 但没插线 → 维持现状，不折腾
        if (connected && usbSession == null) return true
        // ① U 盘 / 读卡器：上次授权过的卷仍可读 → 直接进 U 盘模式
        //    自动连接顺序 = USB 连相机 → U 盘 / 读卡器 → Wi-Fi（2026-11-07 用户定）
        if (autoConnectUsbStorage()) return true
        return wifiConnectFlow(preferScan = false)
    }

    /** 已授权的可移动卷（U 盘 / 读卡器）tree URI：点卡片 / 自动连接时优先复用，
     *  避免每次都弹 SAF 授权页。只匹配 StorageManager 里 isRemovable 的卷 UUID，
     *  不会把手机内部存储或自定义保存目录误判成 U 盘。
     *  Android 的 SAF 规则：同一张卡授权过一次就有持久权限，换新卡才需要再点一次。 */
    fun findAuthorizedStorageTree(): android.net.Uri? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val sm = ctx.getSystemService(android.os.storage.StorageManager::class.java)
            ?: return null
        val uuids = sm.storageVolumes
            .filter {
                it.isRemovable && it.state == android.os.Environment.MEDIA_MOUNTED
            }
            .mapNotNull { it.uuid }
            .toSet()
        if (uuids.isEmpty()) return null
        for (p in ctx.contentResolver.persistedUriPermissions) {
            if (!p.isReadPermission) continue
            val uri = p.uri
            val rootId = try {
                DocumentsContract.getTreeDocumentId(uri)
            } catch (_: Throwable) { continue }
            if (rootId.substringBefore(':') !in uuids) continue
            if (storageTreeReadable(uri)) return uri
        }
        return null
    }

    /** 自动连接 U 盘：已授权的可读卷 → 异步枚举（顺序 USB → U 盘 → Wi-Fi）。
     *  返回 true = 已发起（枚举收尾由 openUsbStorageTree 负责）；false = 跳过继续 Wi-Fi。 */
    private fun autoConnectUsbStorage(): Boolean {
        val uri = findAuthorizedStorageTree()
            ?: prefs.getString("storage_tree_uri", null)
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
                ?.takeIf { storageTreeReadable(it) }
            ?: run {
                AppLog.i("DL", "自动连接：没有可读的 U 盘卷，跳过")
                return false
            }
        AppLog.i("DL", "自动连接：命中 U 盘 / 读卡器")
        storageNote.value = "正在读取…"
        openUsbStorageTree(uri)
        return true
    }

    /** 连接入口（带防并发守卫，设置页扫描结果点击触发） */
    fun connectToCamera(ip: String, info: String): Boolean {
        if (connecting) { scanText.value = "有连接正在进行…"; return false }
        connecting = true
        connPhase.value = "connecting"
        try {
            return finishConnect(ip, info)
        } finally {
            connecting = false
        }
    }

    /** 与指定相机完成连接（配对探针 + 常驻传输会话）并自动列目录 */
    private fun finishConnect(ip: String, info: String): Boolean {
        val (model, serial) = splitInfo(info)
        connText.value = "正在连接 $model ($serial)…"
        // 已连接则先干净断开旧会话（相机需要时间复位）
        if (usbSession != null) {          // USB 在连时改走 Wi-Fi：先关 USB 会话
            synchronized(camMutex) { usbSession?.close() }
            usbSession = null
            connected = false
        }
        if (connected) {
            stopEventPolling()
            synchronized(camMutex) { GPhoto2Bridge.nativeTransferClose() }
            Thread.sleep(3000)
        }
        bindToWifiNetwork(ip)
        connText.value = "正在建立连接…"
        val ret = synchronized(camMutex) { GPhoto2Bridge.nativePairingProbe(ip) }
        if (ret != 0) {
            connected = false
            ptpPath = ""
            stopKeepAlive()       // 重连失败时清理可能残留的保活
            connText.value = "连接失败（$ret），请确认相机已开启 Wi-Fi 等待连接后重试"
            setConnFailMsg("连接失败（$ret），请确认相机已开启 Wi-Fi 等待连接后重试")
            AppLog.event("CONN", "wifi.connect_failed", "ip" to ip, "rc" to ret)
            connPhase.value = "disconnected"
            pendingChannel.value = null
            return false
        }
        connected = true
        lastConnectedAt = System.currentTimeMillis()   // 抖动保护基准（见 RECONN_BACKOFF_MS）
        ptpPath = "ptpip:$ip"
        connChannel.value = "wifi"
        lastConnChannel.value = "wifi"
        startEventPolling()
        startKeepAlive()          // 前台服务 + WifiLock：后台不再被冻结断连
        prefs.edit().putString("camera_ip", ip).apply()
        connectedIp.value = ip
        connDetail.value = info
        connText.value = "正在读取照片列表…"
        uiLog = listFiles()
        warmUpAfterList("wifi")      // 静默预热：能力表 + 全量状态（见函数注释）
        refreshCamStorage()          // 容量展示（连接详情浮层）
        connText.value = "$model ($serial) · $ip"
        connPhase.value = "connected"
        AppLog.event(
            "CONN", "wifi.connected",
            "ip" to ip, "model" to model, "serial" to serial,
            "bind" to (if (camNetwork != null) "managed-net" else "hotspot-direct")
        )
        connFailMsg.value = ""     // 连上了就清掉上一次的失败原因（同 USB 分支）
        clearReconnState()         // 连上即撤掉断联卡片副行（倒计时/重连中）
        resumeDownloads()          // 断联期间冻结/失败的下载任务：自动续传（2026-10-23）
        everConnected = true
        clockNoteDismissed.value = false
        refreshCamClock()            // 连上就读一次相机时钟（差 >3 分钟 → 列表页提示校时）
        return true
    }

    /**
     * 连接/传输阶段（native 会话建立前）的网络绑定：
     * - 相机在本机热点网段（相机连手机热点，热点非受管网络）：【不绑定】——
     *   未标记 socket 命中规则链 fwmark 0x0/0x10000 → 热点直连路由表
     *   （小米 11 实测：表 97 = 192.168.18.0/24 dev wlan1）。
     *   此前对热点 netId 的手工绑定（反射/Parcel 伪造）全属多余且有害——
     *   explicit 标记反而错过直连规则、走进默认网络黑洞。
     * - 相机在受管 Wi-Fi 网段（手机连相机热点 AP 模式）：bindProcessToNetwork
     *   该网络——默认网络是移动数据时 native socket 不绑定到不了相机。
     */
    private fun bindToWifiNetwork(cameraIp: String): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val camBytes = try {
            java.net.InetAddress.getByName(cameraIp).address
        } catch (e: Exception) {
            AppLog.i("GPhoto2", "IP 解析失败($cameraIp)，未绑定网络")
            return "IP 解析失败，未绑定网络"
        }
        if (camBytes.size == 4) {
            val camPrefix = "${camBytes[0].toInt() and 0xFF}.${camBytes[1].toInt() and 0xFF}.${camBytes[2].toInt() and 0xFF}"
            val hs = hotspotSubnet()
            if (hs != null && hs.first == camPrefix) {
                val desc = "直连模式（相机在本机热点网段 $camPrefix.x）"
                AppLog.i("GPhoto2", "网络策略: $desc")
                camNetwork = null        // 本机热点不是受管网络，Wi-Fi 掉线不影响它
                return desc
            }
        }
        var desc = "未发现受管 Wi-Fi 网络"
        for (net in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
            val lp = cm.getLinkProperties(net) ?: continue
            for (la in lp.linkAddresses) {
                if (la is LinkAddress && ipInSubnet(la, camBytes)) {
                    if (cm.bindProcessToNetwork(net)) {
                        camNetwork = net     // 供 Wi-Fi 掉线事件比对（见 registerNetWatch）
                        desc = "绑定到相机所在网络（${la.address.hostName ?: ""}${la.address.hostAddress}）"
                        AppLog.i("GPhoto2", "网络策略: $desc")
                        return desc
                    }
                }
            }
        }
        // 相机 IP 不在任何 Wi-Fi 网段：不绑定，走默认网络
        camNetwork = null
        AppLog.i("GPhoto2", "网络策略: $desc，相机 IP=$cameraIp 直连模式")
        return desc
    }

    /** 相机 IP 是否落在 IP/prefix 子网内 */
    private fun ipInSubnet(la: LinkAddress, camBytes: ByteArray): Boolean {
        val addr = la.address.address
        if (addr.size != camBytes.size) return false
        val prefix = la.prefixLength
        val full = prefix / 8
        val rem = prefix % 8
        for (i in 0 until full) if (addr[i] != camBytes[i]) return false
        if (rem > 0) {
            val mask = (0xFF shl (8 - rem))
            if ((addr[full].toInt() and 0xFF and mask) != (camBytes[full].toInt() and 0xFF and mask)) return false
        }
        return true
    }

    /* ---------- 列目录 / 下载 / 预览 ---------- */

    /** 通道分发：对象大小（USB=GetObjectInfo 缓存；Wi-Fi=0x9421 native） */
    private fun sizeOf(handle: Int): Long = synchronized(camMutex) {
        rowForHandle(handle)?.sizeBytes?.takeIf { it > 0 }?.let { return@synchronized it }
        val u = usbSession
        if (u != null) {
            val a = u.objectSize(handle)
            // 视频的 0x1014 返 0x200A → objectSize=-1，改走 raw 0x9421（双通道实测均可用）
            if (a > 0) a else u.objectSizeByRaw(handle)
        } else GPhoto2Bridge.nativeObjectSizeNative(handle)
    }

    /** 通道分发：偏移读（USB=GetPartialObject；Wi-Fi=native 64 位偏移读） */
    private fun readOff(handle: Int, off: Long, len: Int): ByteArray? = synchronized(camMutex) {
        usbSession?.partialRead(handle, off, len)
            ?: GPhoto2Bridge.nativePreviewNative(handle, off, len)
    }

    /** 视频容器类型：读文件头 32B 看 ftyp brand，不按句柄位段猜。
     *  - brand 以 `qt` 开头 → `MOV`（QuickTime；Nikon「H.265 10bit」档的产物）
     *  - 其余 ftyp 系（mp42/isom/avc1…）→ `MP4`（Nikon「H.264 8bit」档）
     *  - 读到非 ftyp → 返回 ""，调用方丢弃（表里可能有非媒体对象）
     *  - 读失败 → 按 MP4 兜底（别因为一次超时让整行消失）
     *  2026-10-22 实测：视频格式切 MOV 后新视频句柄落在 0x5a 段（并非常量 0x62），
     *  所以类型只能信文件头。 */
    private fun probeContainerType(handle: Int): String {
        val head = try { readOff(handle, 0, 32) } catch (_: Throwable) { null } ?: return "MP4"
        if (head.size < 12) return "MP4"
        if (head[4] != 'f'.code.toByte() || head[5] != 't'.code.toByte() ||
            head[6] != 'y'.code.toByte() || head[7] != 'p'.code.toByte()) {
            AppLog.i("GPhoto2", "视频容器 %08x 非 ftyp（首 8B=%s）→ 丢弃".format(
                handle, head.take(8).joinToString(" ") { "%02x".format(it) }))
            return ""
        }
        val brand = String(head, 8, 4, Charsets.US_ASCII)
        val t = if (brand.startsWith("qt")) "MOV" else "MP4"
        AppLog.i("GPhoto2", "视频容器 %08x ftyp=%s → %s".format(handle, brand.trim(), t))
        return t
    }

    /** 枚举耗时计入 PerfTrace（"枚举"），明细日志由 verbose 开关控制 */
    fun listFiles(): String = withLvPaused { PerfTrace.measure("枚举") { listFilesInner() } }

    private fun listFilesInner(): String = synchronized(camMutex) {
        if (demoMode.value) return "演示模式：共 ${photoRows.size} 个文件"
        if (!connected) return "未连接相机，请先连接后再读取照片"
        // USB 全量枚举（逐对象 GetObjectInfo）需数秒：立即给出加载提示，替代旧日志（如"就绪"）
        uiLog = "正在读取照片列表…"
        // 配对模式原生列目录："句柄:YYYYMMDD-HHMMSS:类型|..."
        val failMsg = "读取照片列表失败，连接可能已断开，请重新连接"
        val res: String = if (usbSession != null) {
            val s = usbSession!!
            val r = s.enumerate()
            when {
                r == null -> return "读取照片列表失败：${s.lastDiag}"
                r.isEmpty() -> return "相机中未找到照片：${s.lastDiag}"
                else -> r
            }
        } else {
            GPhoto2Bridge.nativeListNative() ?: return failMsg
        }
        val rows = res.split('|').filter { it.isNotBlank() }
        if (rows.isEmpty()) return "相机中没有可传输的照片"
        // 视频容器判定要读文件头（每条约 50~100ms），限制探测数量防极端机型拖慢枚举；
        // 超出的按"不是视频"丢弃（宁可少几行，也不让列表卡住）。
        var vidProbed = 0
        val parsed = rows.mapNotNull { row ->
            val p = row.split(':', limit = 4)
            if (p.size < 3) return@mapNotNull null
            val handle = p[0].toIntOrNull() ?: return@mapNotNull null
            val stamp = p[1]
            var type = p[2].uppercase()
            if (type == "VID") {
                // 超出探测预算的行按 MP4 兜底保留 —— 预算只限制网络读次数，绝不因此丢文件
                type = if (vidProbed < 32) { vidProbed++; probeContainerType(handle) } else "MP4"
                if (type.isEmpty()) return@mapNotNull null     // 不是 ftyp 容器 → 不是视频
            }
            // 第 4 段 = 真实文件名（USB 枚举提供；Wi-Fi 枚举无此段）。仅作配对键，
            // name 仍用合成名 —— 保持已下载标记（downloadedNames 键）与既有保存名不变。
            val fileNo = p.getOrNull(3)?.substringBeforeLast('.')
            val seq = p[0].takeLast(4).padStart(4, '0')
            // 扩展名跟着容器类型走：MP4 → .mp4 / MOV → .mov。
            // 以前一律 .mov，写进 MediaStore 时 MIME=video/mp4 与扩展名不符，
            // 系统会把 DISPLAY_NAME 改写成 "xxx.mov.mp4"（用户实测）。
            val name = when (type) {
                "JPG" -> "IMG_${stamp}_$seq.jpg"
                "NEF" -> "IMG_${stamp}_$seq.nef"
                "MOV" -> "VID_${stamp}_$seq.mov"
                else -> "VID_${stamp}_$seq.mp4"
            }
            PhotoRow(name, handle, type, stamp, fileNo)
        }.sortedWith(
            compareByDescending<PhotoRow> { it.stamp }                  // 从新到旧
                .thenByDescending { it.captureSeq() }                   // 同秒：晚拍的在前（连拍不再内部倒序）
                .thenBy { if (it.type.equals("NEF", true)) 1 else 0 }   // 同张兜底：JPG 在 NEF 前
        )
        syncDownloadedNames()                          // 本地删除过的照片不再标记已下载
        parsed.forEach { it.downloaded.value = it.name in downloadedNames.value }
        clearHiresCache()
        thumbRowByKey.clear()
        rowByHandle.clear()
        parsed.forEach { rowByHandle[it.handle] = it }
        // 主线程原子替换 photoRows（先去重再重建索引并清选择与受保护计数，杜绝 IO 线程写 SnapshotStateList）
        runOnMain {
            clearSelection()
            photoRows.clear()
            photoRows.addAll(parsed)
            dedupePhotoRows()
            rebuildRowIndex()
            protectedCountState.value = 0
            refreshPairRows()
            displayLimit.value = if (chunkedLoad.value) chunkSize.value else Int.MAX_VALUE
        }
        startProtectionScan(parsed)       // 后台渐进采集保护状态（网格徽标 + 删除预警）
        val autoPreview = prefs.getBoolean("set_auto_preview", true)
        if (autoPreview) {
            startPreviewLoading(parsed)                // 异步逐个取内嵌缩略图
            return "共 ${parsed.size} 个文件"
        }
        return "共 ${parsed.size} 个文件"
    }

    /* =====================================================================
     *  U 盘 / 读卡器：第三条数据源（主页第三张卡）
     *  卡上文件直接枚举成 PhotoRow，进同一套网格/合并/预览/多选/下载队列；
     *  缩略图、高清预览、下载三处按 sourceUri 走 ContentResolver，不碰 PTP 会话。
     * ===================================================================== */

    /** U 盘模式按文件数扩大缩略图 LRU：相机通道的 64MB 硬顶装不下几百张 320px 位图，
     *  逐出后滚动会白格。退出该模式立刻还原，避免相机流程长期占大内存。 */
    private fun applyStorageThumbBudget(fileCount: Int) {
        val heapCap = Runtime.getRuntime().maxMemory() / 2
        val upper = minOf(256L * 1024 * 1024, heapCap)
        val lower = 64L * 1024 * 1024
        // 320px RGB_565 平均约 180KB/张，留 30% 余量
        val want = fileCount.toLong() * 240L * 1024L
        val budget = want.coerceIn(lower, maxOf(lower, upper)).toInt()
        thumbMem.resize(budget)
        AppLog.i("DL", "U 盘缩略图内存预算 ${budget / 1024 / 1024}MB / $fileCount 文件")
    }

    private fun restoreThumbBudget() {
        thumbMem.resize(
            (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(64 * 1024 * 1024)
        )
    }

    private fun storageTypeOf(name: String): String? =
        when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "JPG"
            "nef", "nrw" -> "NEF"
            "mov" -> "MOV"
            "mp4" -> "MP4"
            else -> null
        }

    /** 主页「U 盘 / 读卡器」卡片选完 SAF 目录树后调用：后台枚举 → 原子替换 photoRows。
     *  伪 handle 用 0x7000_0000 段避开相机对象 ID；fileNo 用文件名去扩展名，
     *  这样同名 JPG/NEF 仍能按现有规则合并成一格，thumbKey 也沿用原有口径。 */
    fun openUsbStorageTree(treeUri: android.net.Uri) {
        if (connecting) return
        // 兜底：用户若在 SAF 里选到手机内部存储（treeId 以 primary: 开头），
        // 那不是 U 盘卷，文件会是本 App 以前下载保存的 IMG_… 合成名，直接拒绝并让他重选
        val pickedRootId = try {
            DocumentsContract.getTreeDocumentId(treeUri)
        } catch (_: Throwable) { "" }
        if (pickedRootId.startsWith("primary:")) {
            // 选到手机内部存储：不进 U 盘模式。已有网格 → 顶部断开卡片；空页面 → 留在主页
            // 由 U 盘卡下方的提示行说明原因（否则用户点完授权什么反馈都没有）
            val hasGrid = photoRows.isNotEmpty()
            storageMode.value = hasGrid
            storageDisconnected.value = hasGrid
            storageNote.value = "选到了手机内部存储，请点击上方卡片重选 U 盘"
            AppLog.w("DL", "拒绝非 U 盘目录 treeId=$pickedRootId")
            return
        }
        connecting = true
        storageBusy.value = true
        storageNote.value = "正在读取…"
        Thread {
            // 进 U 盘流程前先在后台线程收掉相机会话（若有），避免阻塞主线程
            if (usbSession != null || connected) disconnect()
            val rows = mutableListOf<PhotoRow>()
            var vol = ""
            var err: String? = null
            var visited = 0
            try {
                val resolver = ctx.contentResolver
                val rootId = DocumentsContract.getTreeDocumentId(treeUri)
                val rootUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
                resolver.query(
                    rootUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null, null, null
                )?.use { c -> if (c.moveToFirst()) vol = c.getString(0) ?: "" }

                val queue = ArrayDeque<Pair<String, Int>>()
                queue.add(rootId to 0)
                val skip = setOf("ANDROID", "LOST.DIR", "SYSTEM VOLUME INFORMATION", ".TRASHES")
                val fmt = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                var seq = 0
                // 不限文件数：700+ 张要全量读进来；目录上限只作死循环兜底，放宽到 10000
                while (queue.isNotEmpty() && visited < 10000) {
                    val (dirId, depth) = queue.removeFirst()
                    visited++
                    val childDirs = mutableListOf<String>()
                    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, dirId)
                    resolver.query(
                        childrenUri,
                        arrayOf(
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED
                        ),
                        null, null, null
                    )?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: continue
                            val mime = c.getString(2) ?: ""
                            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                                if (depth < 8 && !name.startsWith(".") &&
                                    name.uppercase() !in skip
                                ) childDirs.add(id)
                                continue
                            }
                            val type = storageTypeOf(name) ?: continue
                            val size = if (c.isNull(3)) 0L else c.getLong(3)
                            val mod = if (c.isNull(4)) System.currentTimeMillis() else c.getLong(4)
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)
                            rows.add(
                                PhotoRow(
                                    name, 0x7000_0000 + seq++, type,
                                    fmt.format(java.util.Date(mod)),
                                    name.substringBeforeLast('.'), docUri, size
                                )
                            )
                            // 每 100 个回报一次已读数量（State 只在主线程写）
                            if (rows.size % 100 == 0) {
                                mainHandler.post {
                                    storageNote.value = "正在读取… ${rows.size} 个"
                                }
                            }
                        }
                    }
                    if (depth < 8) childDirs.forEach { queue.add(it to depth + 1) }
                }
            } catch (t: Throwable) {
                err = t.message ?: "读取失败"
                AppLog.e("DL", "U 盘枚举异常", t)
            }
            // 排序与已下载核对留在后台枚举线程，避免卡主线程
            if (err == null && rows.isNotEmpty()) {
                rows.sortWith(
                    compareByDescending<PhotoRow> { it.stamp }
                        .thenByDescending { it.captureSeq() }
                        .thenBy { if (it.type.equals("NEF", true)) 1 else 0 }
                )
                syncDownloadedNames()
                rows.forEach { it.downloaded.value = it.name in downloadedNames.value }
            }
            mainHandler.post {
                connecting = false
                storageBusy.value = false
                if (err != null || rows.isEmpty()) {
                    val hasGrid = photoRows.isNotEmpty()
                    storageMode.value = hasGrid
                    storageDisconnected.value = hasGrid
                    storageNote.value = if (err != null) "读取失败：$err"
                    else "该目录中未找到照片，请重选 U 盘根目录"
                    storageFileCount.value = 0
                    return@post
                }
                clearHiresCache()
                thumbRowByKey.clear()
                clearSelection()
                photoRows.clear()
                photoRows.addAll(rows)
                dedupePhotoRows()
                rebuildRowIndex()
                protectedCountState.value = 0
                refreshPairRows()
                displayLimit.value = if (chunkedLoad.value) chunkSize.value else Int.MAX_VALUE
                storageTreeUri = treeUri
                // 记住这次授权的卷：下次启动自动连接按 USB → U 盘 → Wi-Fi 顺序时用得上
                prefs.edit().putString("storage_tree_uri", treeUri.toString()).apply()
                storageWatchRunning = false
                if (!storageMode.value) {
                    mergePairsBeforeStorage = mergePairs.value
                    batchFmtJpgBeforeStorage = batchFmtJpg.value
                    batchFmtNefBeforeStorage = batchFmtNef.value
                }
                storageMode.value = true
                storageDisconnected.value = false
                storageNote.value = vol.ifEmpty { "U 盘 / 读卡器" }
                storageFileCount.value = rows.size
                // 清晰度提到 320px 后，按文件数把 LRU 预算放大，780 张全部常驻
                applyStorageThumbBudget(rows.size)
                demoMode.value = false
                // U 盘模式强制合并：成对 NEF/JPG 同一项展示，但 photoRows 里两个文件都在。
                // 格式勾选用 U 盘自己的偏好（默认两种都下），不覆盖相机模式的设置
                mergePairs.value = true
                batchFmtJpg.value = prefs.getBoolean("set_storage_fmt_jpg", true)
                batchFmtNef.value = prefs.getBoolean("set_storage_fmt_nef", true)
                // 完整读取：不受「分块加载」影响，网格一次拿到全部合并项
                displayLimit.value = Int.MAX_VALUE
                val resumed = downloads.resumeAll()   // 拔卡后重插：恢复冻结的下载队列
                if (resumed > 0) AppLog.i("DL", "U 盘重连恢复 $resumed 个下载任务")
                if (prefs.getBoolean("set_auto_preview", true)) startPreviewLoading(rows)
                AppLog.i(
                    "DL",
                    "U 盘枚举完成 文件=${rows.size} 目录=$visited 卷=$vol " +
                        "示例=${rows.take(5).joinToString(",") { it.name }}"
                )
            }
        }.apply { name = "usb-storage-enum"; isDaemon = true }.start()
    }

    /** 「回到主页」卡片：退出 U 盘流程，清空卡上文件并还原相机模式的偏好。
     *  不写任何相机连接状态 —— 两套流程互不影响。 */
    fun exitUsbStorage() {
        storageWatchRunning = false
        storageMode.value = false
        storageDisconnected.value = false
        storageTreeUri = null
        storageNote.value = ""
        storageFileCount.value = 0
        mergePairs.value = mergePairsBeforeStorage
        // 记住 U 盘模式自己的 JPG/NEF 勾选，再把相机模式的值还原回去
        prefs.edit()
            .putBoolean("set_storage_fmt_jpg", batchFmtJpg.value)
            .putBoolean("set_storage_fmt_nef", batchFmtNef.value)
            .apply()
        batchFmtJpg.value = batchFmtJpgBeforeStorage
        batchFmtNef.value = batchFmtNefBeforeStorage
        previewGen++                 // 打断 U 盘缩略图 loader
        restoreThumbBudget()         // 回到相机流程，内存预算还原成 64MB
        clearHiresCache()
        thumbRowByKey.clear()
        // 不清下载队列：相机侧若还有冻结任务，重连后仍按原逻辑续传；列表变更必须走主线程
        runOnMain {
            clearSelection()
            photoRows.clear()
            rebuildRowIndex()
            protectedCountState.value = 0
            refreshPairRows()
        }
        AppLog.i("DL", "退出 U 盘流程，回到相机主页")
    }

    /** 拔卡：只切 U 盘自己的状态，不产生任何相机侧提醒/卡片/重连。 */
    private fun onUsbStorageDetached() {
        if (!storageMode.value || storageDisconnected.value) return
        storageDisconnected.value = true
        // 清掉卷名：否则断开卡片会拼成「5D41-82E4 · 点此回到主页」，
        // 用户看不到「已断开」字样（2026-11-07 实测反馈）
        storageNote.value = ""
        downloads.pauseAll()
        startStorageWatch()
        AppLog.i("DL", "U 盘已拔出，显示回到主页卡片")
    }

    @Volatile private var storageWatchRunning = false

    /** SAF 卷是否重新可读（重插卡后 tree URI 恢复）。 */
    private fun storageTreeReadable(treeUri: android.net.Uri): Boolean = try {
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        val u = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
        ctx.contentResolver.query(
            u, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null
        )?.use { it.moveToFirst() } ?: false
    } catch (_: Throwable) {
        false
    }

    /** 重连兜底：除了 USB ATTACHED 广播，再轮询卷是否回来 —— 保证卡片自动消失。 */
    private fun startStorageWatch() {
        if (storageWatchRunning) return
        storageWatchRunning = true
        Thread {
            while (storageWatchRunning && storageDisconnected.value) {
                val uri = storageTreeUri
                if (uri != null && storageTreeReadable(uri)) {
                    mainHandler.post {
                        if (storageDisconnected.value) openUsbStorageTree(uri)
                        storageWatchRunning = false
                    }
                    break
                }
                try { Thread.sleep(1500) } catch (_: InterruptedException) { break }
            }
            storageWatchRunning = false
        }.apply { isDaemon = true; name = "usb-storage-watch" }.start()
    }

    /* =====================================================================
     *  演示数据模式（性能诊断）
     *  ---------------------------------------------------------------------
     *  相机连着时没有任何 adb 通道：USB 口被相机占着，Wi-Fi 又与相机热点互斥，
     *  连不了家里网络 —— 所以 UI 流畅度只能在离线状态下测。
     *  缩略图刻意用代码生成的渐变位图（解码成本≈0、886 行复用 8 个实例）：
     *  若 mock 下仍然掉帧，就能 100% 锁定是重组问题而不是 IO/解码问题。
     * ===================================================================== */
    val demoMode = mutableStateOf(false)
    /** 假下载回调粒度（KB）：64 = 复刻 USB 整包模式的高频回调（50MB≈800 次）；1024 = 分段模式 */
    val demoStepKb = mutableStateOf(64)
    val demoDownloadRunning = mutableStateOf(false)
    /* 进度条补间时长（ms），0 = snap（不插值）。默认 250 —— 与 got 的 250ms 节流严格
     * 匹配，每段补间恰好走完，进度条匀速线性推进。
     * 历史教训：曾默认 0(snap)。旧实现把动画值读在组合期（`by` 委托），补间期间
     * 每帧重组整行（实测 120Hz / 8.33ms 预算下 p50 16.5ms，任何时长都超支），
     * 只好关掉插值靠节流频率撑观感。进度读取下沉到绘制阶段后（drawBehind 内读
     * State.value，见 RowFillLayer / OverallFill / PreviewRunningButton），动画帧
     * 只剩一次 drawRect，零重组零布局 —— 补间成本近零，线性插值默认打开。
     * 实测（120Hz 真机，同进程四轮交替对照，演示下载 20 张）：tween250 p50=8.2ms /
     * jank 7.6% / fps≈108，snap p50=16.5ms / jank 54~57% / fps≈72 —— snap 下内容
     * 近静态，HyperOS 智能刷新率把屏幕降回 60Hz，帧距翻倍反被计入掉帧；补间让内容
     * 持续有帧，屏幕稳在 120Hz。线性补间在此设备上是双赢：更平滑且测得更"快"。
     * 测具仍可运行时调（广播 cmd=tween；0 回退 snap 做对照）。 */
    val progressTweenMs = mutableStateOf(250)
    /** 测量用：运行时摘掉总进度条（定位 M3 LinearProgressIndicator 自带补间的开销） */
    val perfHideOverallBar = mutableStateOf(false)
    /** 测量用：运行时摘掉队列行的进度填充层 */
    val perfHideRowFill = mutableStateOf(false)
    /** 测量用：运行时摘掉队列行缩略图 */
    val perfHideRowThumb = mutableStateOf(false)
    /** 诊断开关：暂停**全部**缩略图加载（磁盘读回 + 相机拉取），格子保持灰底。
     *  用来一刀切开"快速滑动卡顿"的来源：打开后仍卡 = 滚动/组合本身；
     *  开关一开就顺 = 卡在缩略图加载与回填路径上。 */
    val thumbLoadOff = mutableStateOf(prefs.getBoolean("set_thumb_off", false))
    fun setThumbLoadOff(v: Boolean) {
        thumbLoadOff.value = v
        prefs.edit().putBoolean("set_thumb_off", v).apply()
    }
    /* ---------- 网格快滑 A/B 诊断开关（2026-10-23）----------
       `am start ... --ez dbg_nosb true` 之类注入，用来把"快滑卡顿"拆成几块单独量。
       合成一版就能跑 5 组对照，比逐次改代码编译快得多。默认全 false = 正常行为。 */
    /** 摘掉网格右上那层滚动条（库的 fillMaxSize 覆盖层 + 拖动热区） */
    val dbgNoScrollbar = mutableStateOf(false)
    /** 摘掉条目的 Modifier.animateItem（增删淡入淡出 + 重排弹簧） */
    val dbgNoAnimItem = mutableStateOf(false)
    /** 摘掉置顶日期胶囊（含 derivedStateOf 的 layoutInfo 观察） */
    val dbgNoPill = mutableStateOf(false)
    /** 角标永不显示（等价于"一直快滑"状态，排除角标排版开销） */
    val dbgNoChrome = mutableStateOf(false)

    /** 摘掉照片图（格子只剩灰底 + 角标），用来切分"画位图"的代价 */
    val dbgNoImage = mutableStateOf(false)


    /** 下载队列的回弹（overscroll stretch）开关：默认开（2026-10-20 用户确认要回弹手感）。
     *  测量注意：回弹只改图层变换、不重绘列表内容，滑到两端时测出来的帧率是假的，
     *  做滚动对比前先 `--es cmd overscroll` 关掉，或按 §9#35 的协议远离两端滑。 */
    val overscrollOn = mutableStateOf(true)

    /** 进度补间的 AnimationSpec：0 = snap。
     *  注意补间时长与更新间隔的关系 —— 500ms 补间配 250ms 更新，动画永远跑不完，
     *  于是每一帧都在重组 + 重新测量；时长小于更新间隔时动画才能停下来。 */
    fun progressSpec(): androidx.compose.animation.core.AnimationSpec<Float> {
        val ms = progressTweenMs.value
        return if (ms <= 0) androidx.compose.animation.core.snap()
        else androidx.compose.animation.core.tween(ms, easing = androidx.compose.animation.core.LinearEasing)
    }
    @Volatile private var demoStop = false

    private val demoBitmaps = ArrayList<Bitmap>()

    /** 8 张共享渐变位图：行数再多内存开销也不变，且零解码 */
    private fun demoBitmap(i: Int): Bitmap {
        if (demoBitmaps.isEmpty()) {
            repeat(8) { k ->
                val b = Bitmap.createBitmap(160, 160, Bitmap.Config.RGB_565)
                val cv = android.graphics.Canvas(b)
                val g = android.graphics.LinearGradient(
                    0f, 0f, 160f, 160f,
                    android.graphics.Color.HSVToColor(floatArrayOf(k * 45f, 0.35f, 0.92f)),
                    android.graphics.Color.HSVToColor(floatArrayOf(k * 45f + 30f, 0.5f, 0.55f)),
                    android.graphics.Shader.TileMode.CLAMP
                )
                cv.drawRect(0f, 0f, 160f, 160f, android.graphics.Paint().apply { shader = g })
                demoBitmaps.add(b)
            }
        }
        return demoBitmaps[i % demoBitmaps.size]
    }

    /* ---------- 演示假属性存储（参数面板/滚轮/胶囊离线演练）----------
     * 在 readPropRaw / writePropRaw 底层注入内存假属性：真实的整条写值链
     * （Busy 退避重试 → 40/90/160ms 读回验证 → 读回更新显示）在演示模式
     * 原样跑通，UI 联动与真机行为一致，只是"相机"变成了这个 HashMap。 */
    private val demoProps = HashMap<Int, Long>()

    /** 演示属性的 PTP DataType（1=i8 2=u8 3=i16 4=u16 5=i32 6=u32） */
    private fun demoPropDt(prop: Int): Int = when (prop) {
        0xD061 -> 2                    // 对焦模式 u8
        0x5001 -> 2                    // 电池 u8
        0xD054 -> 2                    // AutoISO 开关 u8
        0x5004, 0xD030, 0xD138, 0xD068 -> 2   // R9.1：图像品质/裁切/减震/低速连拍 u8
        0xD131, 0xD078 -> 2            // R9.2 追加：HDR 曝光差异 / 包围类型 u8
        0x5010 -> 3                    // 曝光补偿 i16
        0xD14E -> 4                    // R9.1：动态 D-Lighting u16
        0xD069 -> 2                    // 连拍最大张数 u8（1~200）
        0xD100, 0x500D, 0xD067 -> 6    // 快门/水平仪 u32
        0xD183, 0xD164 -> 6            // AutoISO 上限 / 最慢快门（u32）
        else -> 4                      // ISO/光圈/WB/曝光模式/AF 区域/测光/优化校准/释放模式 u16
    }

    private fun demoPropRead(prop: Int): ByteArray? {
        val v = demoProps[prop] ?: return null
        val n = dtSize(demoPropDt(prop))
        return ByteArray(n) { i -> ((v shr (8 * i)) and 0xFF).toByte() }
    }

    private fun demoPropWrite(prop: Int, value: ByteArray) {
        val n = minOf(dtSize(demoPropDt(prop)), value.size)
        var v = 0L
        for (i in n - 1 downTo 0) v = (v shl 8) or (value[i].toLong() and 0xFF)
        demoProps[prop] = v
    }

    /** 初始假参数：Z6 II 典型拍摄状态（M 档 / f4 / 1/125 / ISO400 / 自动WB / AF-S 单点） */
    private fun resetDemoProps() {
        demoProps.clear()
        demoProps[0x5001] = 78L                    // 电池 78%
        demoProps[0x500E] = 1L                     // 曝光模式 M
        demoProps[0x500F] = 400L                   // ISO 400
        demoProps[0x5007] = 400L                   // f/4.0
        demoProps[0xD100] = (1L shl 16) or 125L    // 1/125s（num<<16|den）
        demoProps[0x5005] = 0x0002L                // 白平衡 自动
        demoProps[0xD061] = 0L                     // AF-S
        demoProps[0x5010] = 0L                     // EV ±0
        demoProps[0xD05D] = 0x8010L                // AF 单点
        demoProps[0xD067] = 0L                     // 水平 0.0°
        demoProps[0x500B] = 3L                     // 测光 矩阵
        demoProps[0xD200] = 1L                     // 优化校准 标准
        demoProps[0x5013] = 1L                     // 释放模式 单张
        demoProps[0xD054] = 0L                     // AutoISO 关
        demoProps[0xD183] = 6400L                  // AutoISO 上限 ISO6400
        // R9.1 P0 七项
        demoProps[0x5004] = 4L                     // 图像品质 JPG 精细
        demoProps[0xD030] = 0L                     // 裁切 FX
        demoProps[0xD14E] = 3L                     // 动态 D-Lighting 标准
        demoProps[0xD138] = 1L                     // 减震 标准
        demoProps[0xD164] = 0x10064L               // AutoISO 最慢快门 1/100s
        demoProps[0xD069] = 200L                   // 连拍最大张数 200（机身默认）
        demoProps[0xD068] = 3L                     // 低速连拍 3fps
        // R9.2 P1 二十项（取真机当前值，演示与真机一致）
        demoProps[0xD070] = 3L; demoProps[0xD06B] = 1L; demoProps[0xD0F7] = 4L
        demoProps[0xD0F8] = 1L; demoProps[0xD0BA] = 1L; demoProps[0xD0B7] = 0L
        demoProps[0xD130] = 0L; demoProps[0xD132] = 3L; demoProps[0xD133] = 0L
        demoProps[0xD0C0] = 0L; demoProps[0xD0C1] = 6L; demoProps[0xD0C2] = 0L
        demoProps[0xD20D] = 2L; demoProps[0xD1AD] = 0L
        demoProps[0xD046] = 3L; demoProps[0xD17A] = 0L; demoProps[0xD1B9] = 2L
        demoProps[0xD1AC] = 2L; demoProps[0xD1BC] = 0L; demoProps[0xD17B] = 1L
        // 追加两项：HDR 曝光差异 / 包围类型（2026-10-20 扫出的真属性码）
        demoProps[0xD131] = 255L                   // HDR 曝光差异 自动
        demoProps[0xD078] = 1L                     // 包围类型 AE
    }

    /** 演示能力表（Z6 II 口径）：枚举/滚轮候选与真机同一套代码取到 */
    private fun demoDescCache(): Map<Int, PropDesc> = mapOf(
        0x500F to PropDesc(4, true, 400, 2, ISO_LADDER.map { it.toLong() }),
        0x5007 to PropDesc(4, true, 400, 2, AP_LADDER.map { it.toLong() }),
        0x5005 to PropDesc(4, true, 0x0002, 2, WB_FALLBACK),
        0xD061 to PropDesc(2, true, 0, 2, listOf(0L, 1L, 4L)),
        0x5010 to PropDesc(3, true, 0, 2, (-15..15).map { (it * 1000.0 / 3.0).toInt().toLong() }),
        0xD05D to PropDesc(4, true, 0x8010, 2, AF_AREA_LABELS.keys.sorted()),
        // R9 参数扩展（Z6 II 口径；优化校准 31 值 / 释放模式 10 值按 CSV 全表）
        0x500B to PropDesc(4, true, 3, 2, METER_FALLBACK),
        0xD200 to PropDesc(4, true, 1, 2, PIC_CONTROL_LABELS.keys.sorted()),
        0x5013 to PropDesc(4, true, 1, 2, RELEASE_LABELS.keys.sorted()),
        0xD054 to PropDesc(2, true, 0, 2, listOf(0L, 1L)),
        0xD183 to PropDesc(6, true, 6400, 2, ISO_LADDER.filter { it >= 200 }.map { it.toLong() }),
        // R9.1 P0 七项（演示口径：枚举与真机同形，0xD164 用 53 档演示快门序列）
        0x5004 to PropDesc(2, true, 4, 2, IMAGE_QUALITY_FALLBACK),
        0xD030 to PropDesc(2, true, 0, 2, CROP_FALLBACK),
        0xD14E to PropDesc(4, true, 3, 2, ADL_FALLBACK),
        0xD138 to PropDesc(2, true, 1, 2, VR_FALLBACK),
        0xD164 to PropDesc(6, true, 0x10064, 2, DEMO_MIN_SHUTTER),
        0xD069 to PropDesc(2, true, 200, 1, emptyList(), min = 1, max = 200, step = 1),
        0xD068 to PropDesc(2, true, 3, 2, CONT_LOW_FALLBACK),
        // R9.2 P1 二十项（form=1 为区间布尔/数值，form=2 为枚举）
        0xD070 to PropDesc(4, true, 3, 2, listOf(0L, 2L, 3L, 4L)),
        0xD06B to PropDesc(2, true, 1, 1, emptyList(), min = 0, max = 1, step = 1),
        0xD0F7 to PropDesc(4, true, 4, 2, listOf(0L, 2L, 3L, 4L)),
        0xD0F8 to PropDesc(2, true, 1, 1, emptyList(), min = 0, max = 1, step = 1),
        0xD0BA to PropDesc(2, true, 1, 2, listOf(0L, 1L)),
        0xD0B7 to PropDesc(2, true, 0, 1, emptyList(), min = 0, max = 1, step = 1),
        0xD130 to PropDesc(4, true, 0, 2, listOf(0L, 1L, 0x101L)),
        0xD132 to PropDesc(4, true, 3, 2, listOf(2L, 3L, 4L)),
        0xD133 to PropDesc(2, true, 0, 2, listOf(0L, 1L)),
        0xD0C0 to PropDesc(2, true, 0, 1, emptyList(), min = 0, max = 1, step = 1),
        0xD0C1 to PropDesc(2, true, 6, 2, listOf(2L, 4L, 6L, 12L, 18L)),
        0xD0C2 to PropDesc(4, true, 0, 2,
            listOf(0L, 0x102L, 0x202L, 0x103L, 0x203L, 0x403L, 0x405L, 0x407L, 0x409L)),
        0xD20D to PropDesc(2, true, 2, 2, listOf(0L, 1L, 2L)),
        0xD1AD to PropDesc(2, true, 0, 1, emptyList(), min = 0, max = 1, step = 1),
        0xD046 to PropDesc(2, true, 3, 1, emptyList(), min = 1, max = 5, step = 1),
        0xD17A to PropDesc(2, true, 0, 2, listOf(0L, 1L)),
        0xD1B9 to PropDesc(2, true, 2, 2, listOf(0L, 1L, 2L, 3L)),
        0xD131 to PropDesc(2, true, 255, 2, listOf(6L, 12L, 18L, 255L)),
        0xD078 to PropDesc(2, true, 1, 2, listOf(0L, 1L, 2L, 3L, 4L)),
        0xD1AC to PropDesc(2, true, 2, 2, listOf(1L, 2L, 3L)),
        0xD1BC to PropDesc(2, true, 0, 2, listOf(0L, 1L, 2L, 3L, 4L, 5L)),
        0xD17B to PropDesc(2, true, 1, 2, listOf(0L, 1L))
    )

    /** 演示参数状态直接上屏（不经相机线程；开启演示后立即可见） */
    private fun loadDemoParamStates() {
        mainHandler.post {
            paramsSupported.value = true
            paramsReadOnly.value = false
            paramHint.value = null
            paramIso.value = demoProps[0x500F]?.toInt()
            paramAperture.value = demoProps[0x5007]?.toInt()
            paramShutter.value = demoProps[0xD100]?.let {
                val num = (it shr 16) and 0xFFFF; val den = it and 0xFFFF
                if (den != 0L) num.toDouble() / den else null
            }
            batteryPct.value = demoProps[0x5001]?.toInt()
            expMode.value = demoProps[0x500E]?.toInt()
            focusMode.value = demoProps[0xD061]
            syncPeakWithFocus()   // 演示模式同样：切 MF 自动开峰值，方便离线演练
            wbValue.value = demoProps[0x5005]
            expComp.value = demoProps[0x5010]?.toInt()
            afAreaMode.value = demoProps[0xD05D]
            meteringMode.value = demoProps[0x500B]
            picControl.value = demoProps[0xD200]
            releaseMode.value = demoProps[0x5013]
            autoIsoOn.value = demoProps[0xD054]
            autoIsoMax.value = demoProps[0xD183]
            imageQuality.value = demoProps[0x5004]
            cropArea.value = demoProps[0xD030]
            activeDLighting.value = demoProps[0xD14E]
            vibrationReduction.value = demoProps[0xD138]
            autoIsoMinShutter.value = demoProps[0xD164]
            burstNumber.value = demoProps[0xD069]
            contLowSpeed.value = demoProps[0xD068]
            // R9.2：P1 二十项一次性上屏
            enumState.putAll(ENUM_SPECS.mapNotNull { s -> demoProps[s.prop]?.let { s.prop to it } })
        }
    }

    /* ---------- 演示实时取景：代码生成动态帧（零相机依赖）----------
     * 目的：取景页布局/构图网格/水平仪/点按对焦反馈可离线演练。
     * 双缓冲位图交替绘制（状态值在两实例间切换触发重组），循环内零分配；
     * ≈15fps，画面含滚动渐变 + 移动"主体" + 倾斜地平线 + 时间戳。
     * 帧尺寸 1200×800 = 3:2，与 Z6 II 真机取景同形（铺满不失真）。 */
    @Volatile private var demoLvRunning = false
    private var demoLvA: Bitmap? = null
    private var demoLvB: Bitmap? = null

    private fun startDemoLiveView() {
        if (demoLvRunning) return
        demoLvRunning = true
        lvThreadRunning = true          // 与真机取景共用停止开关（closeRemote 直接停）
        val gen = lvGen.incrementAndGet()
        lvSpaceW = 6048; lvSpaceH = 4024; lvAfBoxes = emptyList()   // 与 Z6 II 照片分辨率同口径（点按对焦坐标空间）
        mainHandler.post {
            lvSupported.value = true
            lvActive.value = true
            lvText.value = "演示取景"
            lvFrame.value = null
        }
        val t0 = System.currentTimeMillis()
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var i = 0
            while (lvThreadRunning && connected && demoMode.value && demoLvRunning && lvGen.get() == gen) {
                val deg = 2.5f * kotlin.math.sin((System.currentTimeMillis() - t0) / 5000.0 * Math.PI).toFloat()
                val fg = i % 2 == 0
                // 演示帧按 3:2 生成（与 Z6 II 真机取景同形；原来是 800×600=4:3，
                // 会让取景框为演示画面变形）。比例只进内存，不覆盖真机记住的值。
                val bmp = (if (fg) demoLvA else demoLvB)
                    ?: Bitmap.createBitmap(1200, 800, Bitmap.Config.ARGB_8888).also {
                        if (fg) demoLvA = it else demoLvB = it
                    }
                drawDemoLvFrame(bmp, (System.currentTimeMillis() - t0) / 1000f, deg, i)
                processLvOverlays(bmp)   // 演示帧同样走直方图/峰值，离线也能演练
                mainHandler.post { if (lvThreadRunning) publishFrame(bmp, persist = false) }
                // 演示水平仪：与画面地平线同源的 ±2.5° 摆动（真实轮询口径 200ms ≈ 每 3 帧，5fps）
                if (i % 3 == 0 && lvLevelOn.value) {
                    mainHandler.post { lvLevelDeg.value = deg }
                }
                i++
                try { Thread.sleep(66) } catch (_: InterruptedException) { break }
            }
            if (lvGen.get() == gen) {
                demoLvRunning = false
                lvThreadRunning = false
                mainHandler.post {
                    if (lvGen.get() != gen) return@post
                    lvActive.value = false
                    lvFrame.value = null
                    lvLevelDeg.value = null
                    lvHist.value = null
                    lvPeak.value = null
                    lvFps.value = null
                    lvText.value = ""
                }
            }
        }.apply { isDaemon = true; name = "demo-liveview"; start() }
    }

    private fun stopDemoLiveView() {
        demoLvRunning = false
        lvThreadRunning = false
        lvActive.value = false
        lvSupported.value = null
        lvFrame.value = null
        lvLevelDeg.value = null
        lvHist.value = null
        lvPeak.value = null
    }

    private fun drawDemoLvFrame(b: Bitmap, tSec: Float, deg: Float, i: Int) {
        val cv = android.graphics.Canvas(b)
        val w = b.width.toFloat(); val h = b.height.toFloat()
        // 底：色相缓慢漂移的滚动渐变
        val hue = (tSec * 12f) % 360f
        val g = android.graphics.LinearGradient(
            0f, 0f, w, h,
            android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.40f, 0.34f)),
            android.graphics.Color.HSVToColor(floatArrayOf(hue + 60f, 0.55f, 0.16f)),
            android.graphics.Shader.TileMode.CLAMP
        )
        cv.drawRect(0f, 0f, w, h, android.graphics.Paint().apply { shader = g })
        // 移动"主体"：横穿画面的圆（给点按对焦一个明显目标）
        val cx = w * (0.5f + 0.38f * kotlin.math.sin(tSec * 0.7f))
        val cy = h * (0.42f + 0.10f * kotlin.math.cos(tSec * 0.9f))
        cv.drawCircle(cx, cy, h * 0.09f, android.graphics.Paint().apply {
            color = 0xDDFFFFFF.toInt(); isAntiAlias = true
        })
        cv.drawCircle(cx, cy, h * 0.09f, android.graphics.Paint().apply {
            style = android.graphics.Paint.Style.STROKE
            color = 0x66345678
            strokeWidth = 3f; isAntiAlias = true
        })
        // 地平线：与演示水平仪同一 deg（水平仪叠加线应与画面参照物吻合）
        val rad = Math.toRadians(deg.toDouble())
        val dx = (h / 3f) * kotlin.math.sin(rad).toFloat()
        val dy = (h / 3f) * kotlin.math.cos(rad).toFloat()
        val midY = h * 0.62f
        cv.drawLine(w / 2f - dx, midY - dy, w / 2f + dx, midY + dy,
            android.graphics.Paint().apply {
                color = 0xB3FFFFFF.toInt(); strokeWidth = 2f; isAntiAlias = true
            })
        // 角标：时间戳 + 帧号（tnum：时间/帧号逐帧刷新，等宽才不抖）
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        cv.drawText("演示取景 $ts  #$i", 24f, h - 32f, android.graphics.Paint().apply {
            color = 0xE6FFFFFF.toInt(); textSize = h * 0.05f; isAntiAlias = true
            fontFeatureSettings = com.shinemeow.app.ui.theme.TNUM
            setShadowLayer(6f, 0f, 2f, 0x99000000.toInt())
        })
    }

    /** 演示队列条目：文件名/类型/大小贴近真实（JPG 9~20MB / NEF 26~37MB，DSC_6xxx，日期逐张回退） */
    private fun demoQueueItem(i: Int): QueueItem {
        val nef = i % 3 == 0
        val type = if (nef) "NEF" else "JPG"
        val mb = (if (nef) 26 else 9) + (i * 7) % 12
        val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MINUTE, -i) }
        val stamp = "%04d%02d%02d-%02d%02d%02d".format(
            cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH), cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE), cal.get(java.util.Calendar.SECOND)
        )
        return QueueItem(0xD00000 + i, "DSC_${6300 + i}.${type.lowercase()}", type, stamp)
            .apply { total.value = mb.toLong() * 1024 * 1024 }
    }

    /** 演示拍摄落卡：假写卡延时后把新"照片"插入列表顶部（演练拍后增量刷新路径） */
    private fun addDemoCapturedRow() {
        if (!demoMode.value) return
        val now = java.time.LocalDateTime.now()
        val stamp = "%04d%02d%02d-%02d%02d%02d".format(
            now.year, now.monthValue, now.dayOfMonth, now.hour, now.minute, now.second
        )
        val no = 6300 + (photoRows.size % 3000)
        val r = PhotoRow("DSC_$no.JPG", (photoRows.maxOfOrNull { it.handle } ?: 0x900000) + 1,
            "JPG", stamp, "DSC_$no")
        r.preview.value = demoBitmap((stamp.hashCode() and 0x7FFFFFFF) % 8 + photoRows.size)
        photoRows.add(0, r)
        rebuildRowIndex()
        refreshPairRows()
        connText.value = "演示模式 · ${photoRows.size} 张"
        // demoRowTotal 不动：净额 = 删除 - 拍摄，容量随之回升/回落
        refreshCamStorage()
    }

    /** 演示张数（可调）：切换/重载演示数据用 */
    val demoCount = mutableStateOf(886)
    fun setDemoCount(n: Int) {
        demoCount.value = n
        if (demoMode.value) loadDemoRows(n)
    }

    fun setDemoMode(on: Boolean) {
        demoMode.value = on
        if (on) {
            resetDemoProps()
            descDeadChannel = null
            loadDemoRows(demoCount.value)
            loadDemoParamStates()
        } else clearDemo()
    }

    private fun loadDemoRows(n: Int) {
        stopDemoDownloads()
        val rows = ArrayList<PhotoRow>(n)
        var demoProt = 0
        for (i in 0 until n) {
            val ld = java.time.LocalDate.now().minusDays((i % 30).toLong())
            val hh = 8 + (i / 30) % 12
            val stamp = "%04d%02d%02d-%02d%02d%02d".format(
                ld.year, ld.monthValue, ld.dayOfMonth, hh, (i * 7) % 60, (i * 13) % 60
            )
            val type = if (i % 3 == 0) "NEF" else "JPG"
            val r = PhotoRow(
                "IMG_${stamp}_$i.${type.lowercase()}", 0x900000 + i, type, stamp, "DSC_${1000 + i}"
            )
            r.preview.value = demoBitmap(i)
            if (i % 89 == 7) { r.isProtected.value = true; demoProt++ }
            rows.add(r)
        }
        rows.sortWith(
            compareByDescending<PhotoRow> { it.stamp }
                .thenByDescending { it.captureSeq() }
                .thenBy { if (it.type.equals("NEF", true)) 1 else 0 }
        )
        clearHiresCache()
        clearSelection()
        photoRows.clear()
        photoRows.addAll(rows)
        rebuildRowIndex()
        protectedCountState.value = demoProt
        refreshPairRows()
        displayLimit.value = if (chunkedLoad.value) chunkSize.value else Int.MAX_VALUE
        connected = true
        connPhase.value = "connected"
        connChannel.value = "usb"
        lastConnChannel.value = "usb"
        connDetail.value = "Nikon Z 6_2 (演示)|DEMO"
        connectedIp.value = "演示模式"
        connText.value = "演示模式 · ${photoRows.size} 张"
        uiLog = "演示模式：${photoRows.size} 张假数据"
        demoRowTotal = photoRows.size
        refreshCamStorage()   // 演示假容量：连接详情浮层立即可见
    }

    private fun clearDemo() {
        stopDemoDownloads()
        stopDemoLiveView()
        clearHiresCache()
        clearSelection()
        photoRows.clear()
        rebuildRowIndex()
        protectedCountState.value = 0
        refreshPairRows()
        connected = false
        connPhase.value = "disconnected"
        connChannel.value = ""
        lastConnChannel.value = ""
        connDetail.value = ""
        connectedIp.value = ""
        connText.value = "未连接 · 点按连接相机"
        camStorage.value = null
        deletePlan.value = null
        deleteResult.value = null
        deleteResultTitle.value = null
        // 参数面板复位（假属性/假能力表一并清空）
        demoProps.clear()
        descCache = emptyMap()
        descDeadChannel = null
        paramsSupported.value = null
        paramsReadOnly.value = false
        paramHint.value = null
        paramIso.value = null
        paramAperture.value = null
        paramShutter.value = null
        batteryPct.value = null
        expMode.value = null
        focusMode.value = null
        wbValue.value = null
        expComp.value = null
        afAreaMode.value = null
        afBox.value = null
        paramsVersion.value++
    }

    /** 假下载：走与真实下载同一条进度节流路径，用来复现/验证下载页的更新压力 */
    fun startDemoDownloads(count: Int) {
        stopDemoDownloads()
        val step = demoStepKb.value * 1024L
        val items = ArrayList<QueueItem>()
        repeat(count) { i -> items.add(demoQueueItem(i)) }
        downloads.enqueueDemo(items)
        ensureSpeedTicker()   // 诊断页假下载同样走批次速度统计
        demoStop = false
        demoDownloadRunning.value = true
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            for (it in items) {
                if (demoStop) { it.status.value = QStatus.CANCELED; continue }
                it.status.value = QStatus.RUNNING
                val fStart = System.currentTimeMillis()   // 队列口径统计要累加每张纯下载用时
                var got = 0L
                val total = it.total.value
                var idx = 0
                val every = paceEvery(total, step)
                while (got < total) {
                    if (demoStop) break
                    got = minOf(got + step, total)
                    it.publishProgress(got, total)
                    if (idx++ % every == 0) paceOnce()   // 见下：按步数均摊，两档总时长一致
                }
                if (demoStop) { it.status.value = QStatus.CANCELED; break }
                it.elapsedMs = System.currentTimeMillis() - fStart
                it.flushProgress(total)
                it.status.value = QStatus.DONE
                Thread.sleep(40)
            }
            demoDownloadRunning.value = false
        }.apply { isDaemon = true; name = "demo-download"; start() }
    }

    /** 只入队不跑：用来把"页面本身的开销"和"下载活动带来的开销"分开测 */
    fun enqueueDemoItems(count: Int) {
        val items = ArrayList<QueueItem>()
        repeat(count) { i -> items.add(demoQueueItem(i)) }
        downloads.enqueueDemo(items)
    }

    /* 假下载的节拍控制。
     * 两个坑都踩过：
     *  ① 每步 Thread.sleep(1)：64KB 档 384 步/文件 ≈ 每秒几百次定时器唤醒，
     *     实测把帧率从 108 压到 54 —— 这是 sleep 空转造出来的假象，真实 USB 是阻塞读。
     *  ② 只给 64KB 档配节拍：1MB 档（24 步）不睡，20 个文件瞬间跑完，
     *     测出来的"1MB 很流畅"其实是空页面在空转。
     * 现在按步数均摊：每个文件固定 12 次 sleep，与步长无关，
     * 于是"回调频率"成为两档之间唯一的变量 —— 这才是我要测的东西。
     * 2026-10-20：单文件耗时改为可调（默认 300ms，原写死 1200ms）。演示队列动辄几十上百张，
     * 1.2s/张 连造 120 条要等两分半，日常验收太慢；帧率对照实验可广播 `pace` 调回 1200。 */
    val demoFileMs = mutableStateOf(300)

    private fun paceEvery(total: Long, step: Long): Int =
        maxOf(1, ((total / step.coerceAtLeast(1)) / 12L).toInt())

    private fun paceOnce() {
        // 12 步均摊单文件耗时；下限 1ms，避免 0 睡变成忙等
        val ms = (demoFileMs.value / 12).coerceAtLeast(1)
        try { Thread.sleep(ms.toLong()) } catch (_: InterruptedException) {}
    }

    fun stopDemoDownloads() {
        demoStop = true
        demoDownloadRunning.value = false
        downloads.clearAll()
    }

    /* ---------- 对照实验用：把"后台线程活动"与"Compose 状态写入"拆开测 ----------
     * 实测发现下载页一有活动就稳定掉到 60fps，且与队列长度无关（1 条和 20 条一样），
     * 说明开销是个常量，跟"画多少行"没关系。三组对照定位它到底来自哪里。 */
    @Volatile private var spinStop = false

    /** A：纯空转，完全不碰 Compose 状态 */
    fun spinOnly() {
        spinStop = true
        Thread {
            spinStop = false
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var i = 0
            while (!spinStop && i < 384 * 20) {
                i++
                if (i % 32 == 0) try { Thread.sleep(100) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; name = "spin-only"; start() }
    }

    /** B/C：同样的循环，但每次迭代调用 publishProgress。
     *  live=false → 写在一个没人订阅的孤儿 QueueItem 上（只有快照写入成本）
     *  live=true  → 写在一个已入队、UI 正在订阅的 QueueItem 上（还有重组成本） */
    fun spinWriting(live: Boolean) {
        spinStop = true
        val dummy = QueueItem(0xE00001, "SPIN.JPG", "JPG", "20261001-120000").apply {
            total.value = 24L * 1024 * 1024
        }
        val target = if (live) {
            downloads.enqueueDemo(listOf(dummy)); dummy
        } else dummy
        Thread {
            spinStop = false
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            var got = 0L
            var i = 0
            while (!spinStop && i < 384 * 20) {
                i++
                got += 65536L
                target.publishProgress(got, 24L * 1024 * 1024)
                if (i % 32 == 0) try { Thread.sleep(100) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; name = "spin-write"; start() }
    }

    fun stopSpin() { spinStop = true }

    /** 演示模式下点单张下载：假驱动，不碰相机 */
    private fun runDemoItem(item: QueueItem) {
        if (item.total.value <= 0) item.total.value = 24L * 1024 * 1024
        val total = item.total.value
        val step = demoStepKb.value * 1024L
        var got = 0L
        var idx = 0
        val fStart = System.currentTimeMillis()   // 队列口径统计要累加每张纯下载用时
        val every = paceEvery(total, step)
        while (got < total) {
            if (demoStop || item.cancelRequested) {
                item.status.value = QStatus.CANCELED
                return
            }
            got = minOf(got + step, total)
            item.publishProgress(got, total)
            if (idx++ % every == 0) paceOnce()
        }
        item.elapsedMs = System.currentTimeMillis() - fStart
        item.flushProgress(total)
        item.status.value = QStatus.DONE
    }

    /** 保存到系统相册：自定义 SAF 目录优先；否则 MediaStore。
     *  「按拍摄日期文件夹保存」开启时，JPG 与 NEF 同入 <根>/<拍摄日期>/ 子夹（Q2=A）。 */
    private fun savePhoto(name: String, type: String, data: ByteArray, stamp: String): Boolean {
        // MIME 必须与文件扩展名一致：MediaStore 发现 DISPLAY_NAME=.mov 而 MIME=video/mp4 时
        // 会把名字改写成 "xxx.mov.mp4"（2026-10-22 用户实测下载名 VID_xxx.mov.mp4）。
        val mime = when {
            type.equals("NEF", true) -> "image/x-nikon-nef"
            type.equals("MOV", true) -> "video/quicktime"
            type.equals("MP4", true) -> "video/mp4"
            else -> "image/jpeg"
        }
        val sub = saveSubDir(type, stampDateSub(stamp))
        // 自定义目录（SAF tree URI）：多级子目录逐级创建（日期/JPG 这种两级也能建）
        customDirUri.value?.let { uriStr ->
            return saveToSaf(uriStr, name, mime, data, sub)
        }
        // 默认 MediaStore 位置
        return try {
            // 视频**统一进照片目录下的 Video/**（2026-10-24 用户要求）：
            // 原来写 Movies/ShineMeow，而"已下载"扫描只认 Pictures/ShineMeow 与 Download/ShineMeow
            // → 重启后视频全被判成未下载（用户反馈的现象）。
            if (isVideoType(type)) return saveVideoMedia(name, mime, sub, data)
            val rel = "Pictures/ShineMeow" + (sub?.let { "/$it" } ?: "")
            val dlRel = "Download/ShineMeow" + (sub?.let { "/$it" } ?: "")
            // NEF（raw 图像，Android 10+ 识别为 image media）必须走 Images 集合：
            // Files 集合只允许 Download/Documents 路径，Pictures 会直接被拒。
            if (type.equals("NEF", true) && android.os.Build.VERSION.SDK_INT >= 29) {
                if (writeMediaStoreItem(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, name, mime, rel) { it.write(data) }) {
                    true
                } else {
                    AppLog.w("GPhoto2", "NEF 写 Pictures 失败，回退 Download")
                    writeMediaStoreItem(MediaStore.Files.getContentUri("external_primary"), name, mime, dlRel) { it.write(data) }
                }
            } else {
                val isNef = type.equals("NEF", true)
                val collection = if (isNef) {
                    if (android.os.Build.VERSION.SDK_INT >= 29) MediaStore.Files.getContentUri("external_primary")
                    else MediaStore.Files.getContentUri("external")
                } else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val targetRel = if (isNef) dlRel else rel
                writeMediaStoreItem(collection, name, mime, targetRel) { it.write(data) }
            }
        } catch (t: Throwable) {
            AppLog.e("GPhoto2", "savePhoto 失败: $name", t)
            false
        }
    }

    /** 统一安全写 MediaStore：API 29+ 使用 IS_PENDING=1→0，空流或异常自动删半成品，绝不留 0B 脏条目 */
    private fun writeMediaStoreItem(
        collection: android.net.Uri,
        name: String,
        mime: String,
        relativePath: String,
        writer: (java.io.OutputStream) -> Unit
    ): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }
        val uri = try {
            ctx.contentResolver.insert(collection, values)
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "MediaStore insert 失败 ($collection, $relativePath): ${t.message}")
            null
        } ?: return false
        return try {
            val out = ctx.contentResolver.openOutputStream(uri)
                ?: throw java.io.IOException("openOutputStream 返回 null")
            out.use { o ->
                writer(o)
                o.flush()
            }
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val updated = ctx.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null, null
                )
                if (updated <= 0) throw java.io.IOException("IS_PENDING 解锁失败")
            }
            true
        } catch (t: Throwable) {
            runCatching { ctx.contentResolver.delete(uri, null, null) }
            AppLog.w("GPhoto2", "MediaStore 写入失败并已清理 ($name): ${t.message}")
            false
        }
    }

    /** "20261001-…" → "2026-10-01"（拍摄日期，取自相机时间戳） */
    private fun stampDateSub(stamp: String): String? {
        if (stamp.length < 8) return null
        return try {
            val ld = java.time.LocalDate.of(
                stamp.substring(0, 4).toInt(),
                stamp.substring(4, 6).toInt(),
                stamp.substring(6, 8).toInt()
            )
            "%04d-%02d-%02d".format(ld.year, ld.monthValue, ld.dayOfMonth)
        } catch (_: Exception) {
            null
        }
    }

    /** 视频落盘：优先 Pictures/ShineMeow[/日期]/Video/，Files 集合兜底走 Download/ShineMeow（Android 10+ Files 拒 Pictures） */
    private fun saveVideoMedia(name: String, mime: String, sub: String?, data: ByteArray): Boolean {
        val rel = "Pictures/ShineMeow" + (sub?.let { "/$it" } ?: "")
        val dlRel = "Download/ShineMeow" + (sub?.let { "/$it" } ?: "")
        val filesCol = if (android.os.Build.VERSION.SDK_INT >= 29)
            MediaStore.Files.getContentUri("external_primary")
        else MediaStore.Files.getContentUri("external")
        if (writeMediaStoreItem(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, name, mime, rel) { it.write(data) }) {
            return true
        }
        if (writeMediaStoreItem(filesCol, name, mime, dlRel) { it.write(data) }) {
            return true
        }
        AppLog.e("GPhoto2", "视频保存失败：$name（$rel）")
        return false
    }

    private fun saveToSaf(
        uriStr: String,
        name: String,
        mime: String,
        data: ByteArray,
        subDir: String?
    ): Boolean = saveToSafChunked(uriStr, name, mime, subDir) { it.write(data) }

    /** SAF 通用流式/分块写入：空流或异常/取消自动 deleteDocument，绝不留 0B/半截坏文件 */
    private fun saveToSafChunked(
        uriStr: String,
        name: String,
        mime: String,
        subDir: String?,
        writer: (java.io.OutputStream) -> Unit
    ): Boolean {
        var newDoc: android.net.Uri? = null
        return try {
            val treeUri = android.net.Uri.parse(uriStr)
            val rootId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            var parentId = rootId
            subDir?.split('/')?.forEach { seg ->
                if (seg.isNotEmpty()) {
                    parentId = findOrCreateSafDir(treeUri, parentId, seg) ?: return false
                }
            }
            val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
            newDoc = android.provider.DocumentsContract.createDocument(
                ctx.contentResolver, parentUri, mime, name
            ) ?: return false
            val out = ctx.contentResolver.openOutputStream(newDoc)
                ?: throw java.io.IOException("SAF openOutputStream 返回 null")
            out.use { o ->
                writer(o)
                o.flush()
            }
            true
        } catch (t: Throwable) {
            newDoc?.let { runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, it) } }
            AppLog.e("GPhoto2", "saveToSafChunked 失败（已清理半成品）: $name", t)
            false
        }
    }

    /** saveToSaf 的流式版本（整理大文件与 U 盘导入用：NEF/视频不吃进内存） */
    private fun saveToSafStream(
        uriStr: String,
        name: String,
        mime: String,
        input: java.io.InputStream,
        subDir: String?,
        onProgress: ((Long) -> Unit)? = null
    ): Boolean = saveToSafChunked(uriStr, name, mime, subDir) { o ->
        val buf = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            o.write(buf, 0, n)
            copied += n
            onProgress?.invoke(copied)
        }
    }

    /** 通用流式/分块落盘（相机 USB/Wi-Fi 分块下载与 U 盘流式导入共用，峰值内存 ≤1MB，彻底根治大视频 OOM） */
    private fun savePhotoChunked(
        name: String,
        type: String,
        stamp: String,
        writer: (java.io.OutputStream) -> Unit
    ): Boolean {
        val mime = mimeOfName(name)
        val sub = saveSubDir(type, stampDateSub(stamp))
        customDirUri.value?.let { uriStr ->
            return saveToSafChunked(uriStr, name, mime, sub, writer)
        }
        val rel = "Pictures/ShineMeow" + (sub?.let { "/$it" } ?: "")
        val dlRel = "Download/ShineMeow" + (sub?.let { "/$it" } ?: "")
        val filesCol = if (android.os.Build.VERSION.SDK_INT >= 29)
            MediaStore.Files.getContentUri("external_primary")
        else MediaStore.Files.getContentUri("external")
        val primaryCol = if (isVideoType(type)) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        // 仅在主集合 insert/open 阶段失败时才换集合；writer 内部抛出业务中断（如取消/断联）不可重试第二个集合
        val targets = listOf(primaryCol to rel, filesCol to dlRel)
        for ((col, targetRel) in targets) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, targetRel)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = try {
                ctx.contentResolver.insert(col, values)
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "流式落盘目标创建失败 ($col, $targetRel)，尝试兜底: ${t.message}")
                continue
            } ?: continue
            val out = try {
                ctx.contentResolver.openOutputStream(uri)
            } catch (t: Throwable) {
                runCatching { ctx.contentResolver.delete(uri, null, null) }
                AppLog.w("GPhoto2", "流式落盘打开输出流失败 ($col)，尝试兜底: ${t.message}")
                continue
            }
            if (out == null) {
                runCatching { ctx.contentResolver.delete(uri, null, null) }
                continue
            }
            return try {
                out.use { o ->
                    writer(o)
                    o.flush()
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val updated = ctx.contentResolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                        null, null
                    )
                    if (updated <= 0) throw java.io.IOException("IS_PENDING 解锁失败")
                }
                true
            } catch (t: Throwable) {
                runCatching { ctx.contentResolver.delete(uri, null, null) }
                if (t.message != "canceled" && t.message != "disconnected") {
                    AppLog.e("GPhoto2", "流式下载写入失败（已清理半成品）: $name", t)
                }
                false
            }
        }
        return false
    }

    /** 下载的流式版本：U 盘/读卡器数据源用（不经 PTP、不整块进内存）。 */
    private fun savePhotoStream(
        name: String,
        type: String,
        input: java.io.InputStream,
        stamp: String,
        onProgress: (Long) -> Unit
    ): Boolean = savePhotoChunked(name, type, stamp) { o ->
        val buf = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            o.write(buf, 0, n)
            copied += n
            onProgress(copied)
        }
    }

    /** 在 SAF 目录树里找名为 dirName 的子目录，找不到就创建，返回其 documentId */
    private fun findOrCreateSafDir(
        treeUri: android.net.Uri,
        rootId: String,
        dirName: String
    ): String? {
        return try {
            val children = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootId)
            ctx.contentResolver.query(
                children,
                arrayOf(
                    android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
                ),
                null, null, null
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(2) == android.provider.DocumentsContract.Document.MIME_TYPE_DIR &&
                        c.getString(1) == dirName
                    ) return c.getString(0)
                }
            }
            val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, rootId)
            val docUri = android.provider.DocumentsContract.createDocument(
                ctx.contentResolver, parentUri,
                android.provider.DocumentsContract.Document.MIME_TYPE_DIR, dirName
            )
            docUri?.let { android.provider.DocumentsContract.getDocumentId(it) }
        } catch (t: Throwable) {
            AppLog.e("GPhoto2", "findOrCreateSafDir 失败", t)
            null
        }
    }

    /* ---------- 下载队列（状态与调度在 DownloadManager；传输 IO 在本类，注入回调）---------- */
    val downloads: DownloadManager = DownloadManager(
        runItem = { item -> runQueueItem(item) },
        onWorkerExit = { ok, fail -> onQueueWorkerExit(ok, fail) },
        onMain = { action -> runOnMain(action) }
    )
    val downloadQueue get() = downloads.queue
    val activeDownloadCount get() = downloads.activeCount

    /* 队列统计：一次遍历算出全部计数，取代下载页顶层的
     * 2×any + 4×count + firstOrNull（7 次全队列遍历，且每次都订阅所有条目的 status）。
     * 只订阅 status/total/expected（低频），**不读 got** —— got 是高频状态（节流后 250ms
     * 一次），读它会把统计拖进每次进度更新，进而让整个下载页重组。
     * got 相关读取单独放在下载页 OverallCard 的窄作用域（OverallFill/PercentPill）里。 */
    data class QueueStats(
        val running: Int, val queued: Int, val done: Int,
        val failed: Int, val canceled: Int,
        val runningItem: QueueItem?,     // 正在下载的条目（串行 worker，至多一条）
        val byteDone: Long,              // Σ DONE.total：已完成字节
        val byteQueuedKnown: Long,       // Σ QUEUED 已知大小（预取 expected / 演示预置 total）
        val queuedUnknown: Int,          // 大小未知的排队条目数（分母按均值估计）
        val byteRunningTotal: Long,      // RUNNING 条目 total 之和（开始下载时才写入）
        val msDone: Long                 // Σ DONE.elapsedMs：队列内已完成照片的纯下载用时
    ) {
        val hasActive get() = running + queued > 0
        val hasFinished get() = done + canceled > 0
        val denom get() = done + running + queued
        /** 已知大小条目的平均字节（估计未知排队条目用）；整批全未知时 0 */
        val avgKnownBytes: Long
            get() {
                val cnt = done + running + queued - queuedUnknown
                return if (cnt > 0) (byteDone + byteRunningTotal + byteQueuedKnown) / cnt else 0L
            }
        /** 字节权重分母：已完成 + 下载中 + 排队（已知/均值估计）。全未知时 0 → UI 退回按张数 */
        val byteDenom: Long
            get() = byteDone + byteRunningTotal + byteQueuedKnown + queuedUnknown * avgKnownBytes
        /** 队列口径平均速度：全部已完成照片一起算 —— Σ字节 / Σ纯下载用时。
         *  批次间空闲与排队等待不计入用时，跨批次自然累计；清空已完成即归零重来。 */
        val queueAvgBps: Long get() = if (msDone > 0) byteDone * 1000 / msDone else 0L
    }

    private fun scanQueueStats(source: List<QueueItem> = downloadQueue): QueueStats {
        var r = 0; var q = 0; var d = 0; var f = 0; var c = 0
        var run: QueueItem? = null
        var bDone = 0L; var bQueued = 0L; var qUnknown = 0; var bRun = 0L; var ms = 0L
        for (it in source) when (it.status.value) {
            QStatus.RUNNING -> { r++; if (run == null) run = it; bRun += it.total.value }
            QStatus.QUEUED -> {
                q++
                val sz = if (it.expectedBytes.value > 0) it.expectedBytes.value else it.total.value
                if (sz > 0) bQueued += sz else qUnknown++
            }
            QStatus.DONE -> { d++; bDone += it.total.value; ms += it.elapsedMs }
            QStatus.FAILED -> f++
            QStatus.CANCELED -> c++
        }
        return QueueStats(r, q, d, f, c, run, bDone, bQueued, qUnknown, bRun, ms)
    }

    val queueStats: QueueStats by derivedStateOf { scanQueueStats(downloadQueue) }

    /* ---------- 批次速度 / 剩余时间（总览卡第二排·下载中）---------- */
    val batchSpeedBps = mutableStateOf(0L)   // 滑窗瞬时速度（字节/秒）
    val batchEtaMs = mutableStateOf(0L)      // 按滑窗速度推算的剩余毫秒
    private val speedTickerLock = Object()
    @Volatile private var speedTicker: Thread? = null

    /** 500ms 采样线程：读取线程安全快照 downloads.snapshot() 杜绝 CME；shutdown() 可安全中断退出。 */
    private fun ensureSpeedTicker(): Unit = synchronized(speedTickerLock) {
        if (speedTicker?.isAlive == true) return
        speedTicker = Thread {
            val window = ArrayDeque<Pair<Long, Long>>()   // (tMs, 队列累计字节)
            while (!Thread.currentThread().isInterrupted) {
                val st = scanQueueStats(downloads.snapshot())
                val now = System.currentTimeMillis()
                val cur = st.runningItem
                if (cur != null) {
                    val cum = st.byteDone + cur.got.value
                    window.addLast(now to cum)
                    while (window.size > 2 && now - window.first().first > 8000) window.removeFirst()
                    val (t0, b0) = window.first()
                    val dt = now - t0
                    if (dt >= 1500 && cum > b0) {
                        val bps = (cum - b0) * 1000 / dt
                        batchSpeedBps.value = bps
                        val remain = st.byteDenom - st.byteDone - cur.got.value
                        batchEtaMs.value = if (bps > 0 && remain > 0) remain * 1000 / bps else 0L
                    }
                } else if (!st.hasActive) {
                    window.clear()
                    if (batchSpeedBps.value != 0L) batchSpeedBps.value = 0L
                    if (batchEtaMs.value != 0L) batchEtaMs.value = 0L
                }
                try { Thread.sleep(500) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; name = "batch-speed"; start() }
    }

    private val prefetchRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var prefetchDirty = false

    /** 入队后预取文件大小（0x9421，走 camMutex 串行）：使用 dirty 标记循环补扫，避免并发追加漏预取 */
    private fun prefetchSizes() {
        if (demoMode.value) return
        prefetchDirty = true
        if (!prefetchRunning.compareAndSet(false, true)) return
        Thread {
            try {
                while (prefetchDirty && !Thread.currentThread().isInterrupted) {
                    prefetchDirty = false
                    for (it in downloads.snapshot()) {
                        if (it.status.value != QStatus.QUEUED) continue
                        if (it.expectedBytes.value > 0 || it.total.value > 0) continue
                        val s = sizeOf(it.handle)
                        if (s > 0) it.expectedBytes.value = s
                    }
                }
            } finally {
                prefetchRunning.set(false)
                if (prefetchDirty) prefetchSizes()
            }
        }.apply { isDaemon = true; name = "size-prefetch"; start() }
    }

    /** 入队（单张：全屏预览页与网格触发统一走队列；单张不触发完成提醒） */
    fun enqueueDownload(row: PhotoRow) {
        downloads.enqueue(row)
        prefetchSizes()
    }

    fun retryDownload(item: QueueItem) {
        downloads.retry(item)
        prefetchSizes()   // 复位重排的条目可能还没预取到大小
    }

    fun cancelDownload(item: QueueItem) = downloads.cancel(item)

    /** 划走队列条目：未下载/下载中 → 取消下载，已完成/已取消/失败 → 移出队列（见 DownloadManager.dismiss） */
    fun dismissDownload(item: QueueItem) = downloads.dismiss(item)

    fun clearFinished() = downloads.clearFinished()

    fun cancelAllDownloads() = downloads.cancelAll()

    /* ---------- 队列完成提醒（震动 + 通知；设置可关，仅批量生效）---------- */
    var notifyDoneOn: Boolean by mutableStateOf(prefs.getBoolean("set_notify_done", true))
    fun setNotifyDone(v: Boolean) {
        notifyDoneOn = v
        prefs.edit().putBoolean("set_notify_done", v).apply()
    }

    @Volatile private var batchMode = false            // 本次批次是否来自批量下载

    private fun vibrateOnce() {
        val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator ?: return
        if (android.os.Build.VERSION.SDK_INT >= 26)
            v.vibrate(android.os.VibrationEffect.createOneShot(200, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
        else @Suppress("DEPRECATION") v.vibrate(200)
    }

    /** worker 收尾：批量模式弹震动+通知（设置可关）；无论单张/批量都清理通知栏进度 */
    private fun onQueueWorkerExit(ok: Int, fail: Int) {
        // 队列被冻结（断联）导致的提前退出：不能报"下载完成"——任务还在，只是等重连
        val frozen = downloads.hasPaused
        if (!frozen && batchMode && (ok > 0 || fail > 0) && notifyDoneOn) {
            vibrateOnce()
            CameraKeepAliveService.notifyDone(ctx, "下载完成：成功 $ok 张，失败 $fail 张")
        }
        if (frozen) AppLog.i("GPhoto2", "下载 worker 退出：队列冻结（断联），本轮 ok=$ok fail=$fail 待重连续传")
        CameraKeepAliveService.clearProgress(ctx)
    }

    /** 重连后自动续传（2026-10-23 用户要）：把断联冻结项和失败项一起重新排队。
     *  只在真有任务时提示 —— 每次连接都冒一句"继续下载 0 个"太吵。 */
    private fun resumeDownloads() {
        val n = downloads.resumeAll()
        if (n > 0) {
            uiLog = "连接已恢复 · 继续下载 $n 个文件"
            AppLog.i("GPhoto2", "重连后自动续传 ${n} 个任务")
        }
    }

    /** 串行消费一个队列条目：取总大小（0x9421）→ 0x9431 按 128KB 分块拉取拼装 → 保存。
     *  全程持有 camMutex（事件轮询与文件传输不能在同一条 PTP 流上交错）。
     *  每块更新进度（UI 250ms 节流）；通知栏 1s 节流。 */
    /** 断联/中断时的收尾状态（2026-10-23）：队列被冻结（`paused`）= 用户还会重连，
     *  条目退回 QUEUED 等重连续传；否则才是真失败。 */
    private fun abortStatus(item: QueueItem): QStatus =
        if (item.paused.value) QStatus.QUEUED else QStatus.FAILED

    /** U 盘 / 读卡器下载：SAF 输入流直接流式落盘，走同一个队列的进度/速度/完成回调。
     *  取消时回调抛 IOException，savePhotoStream 会删掉 MediaStore 半成品。 */
    private fun runStorageItem(item: QueueItem, uri: android.net.Uri, startMs: Long) {
        val total = rowForHandle(item.handle)?.sizeBytes ?: 0L
        if (total <= 0) { item.status.value = QStatus.FAILED; return }
        item.total.value = total
        var lastUi = 0L
        var lastGot = 0L
        var lastT = System.currentTimeMillis()
        fun updateSpeed(nowGot: Long) {
            val now = System.currentTimeMillis()
            if (now - lastUi >= 250) {
                val dt = (now - lastT).coerceAtLeast(1)
                item.speed.value = humanSize((nowGot - lastGot).coerceAtLeast(0) * 1000 / dt) + "/s"
                lastUi = now; lastGot = nowGot; lastT = now
            }
        }
        val ok = try {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                savePhotoStream(item.name, item.type, input, item.stamp) { copied ->
                    if (item.cancelRequested) throw java.io.IOException("canceled")
                    item.publishProgress(copied, total)
                    updateSpeed(copied)
                }
            } ?: false
        } catch (t: Throwable) {
            AppLog.e("DL", "U 盘下载失败: ${item.name}", t)
            false
        }
        if (item.cancelRequested) {
            item.status.value = QStatus.CANCELED
            return
        }
        if (ok) {
            item.flushProgress(total)
            item.elapsedMs = System.currentTimeMillis() - startMs
            item.status.value = QStatus.DONE
            rowForHandle(item.handle)?.downloaded?.value = true
            markDownloaded(item.name)
        } else {
            item.status.value = abortStatus(item)
        }
    }

    private fun runQueueItem(item: QueueItem) = synchronized(camMutex) {
        if (item.cancelRequested) { item.status.value = QStatus.CANCELED; return }
        if (!hasSource) { item.status.value = abortStatus(item); return }
        item.status.value = QStatus.RUNNING
        item.resetProgress()
        ensureSpeedTicker()
        if (demoMode.value) { runDemoItem(item); return }
        val startMs = System.currentTimeMillis()
        // U 盘 / 读卡器：按 sourceUri 分流，不进 PTP 会话
        val storageUri = rowForHandle(item.handle)?.sourceUri
        if (storageUri != null) {
            runStorageItem(item, storageUri, startMs)
            return
        }

        val total = sizeOf(item.handle)
        if (total <= 0) { item.status.value = abortStatus(item); return }
        item.total.value = total

        var lastUi = 0L
        var lastGot = 0L
        var lastT = System.currentTimeMillis()
        fun updateSpeed(nowGot: Long) {
            val now = System.currentTimeMillis()
            if (now - lastUi >= 250) {
                val dt = (now - lastT).coerceAtLeast(1)
                item.speed.value = humanSize((nowGot - lastGot).coerceAtLeast(0) * 1000 / dt) + "/s"
                lastUi = now; lastGot = nowGot; lastT = now
            }
        }

        val usb = usbSession
        if (usb != null) {
            // USB 整包模式：仅在 <=512MB 时允许整包进内存（超大 4K 视频强制走流式分块防 OOM）
            if (usbWholeTransfer.value && total <= 512L * 1024 * 1024) {
                if (item.cancelRequested) { item.status.value = QStatus.CANCELED; return }
                if (!connected) { item.status.value = abortStatus(item); return }
                val whole = usb.getObject(item.handle) { n ->
                    val g = minOf(n, total)
                    item.publishProgress(g, total)
                    updateSpeed(g)
                }
                if (item.cancelRequested) { item.status.value = QStatus.CANCELED; return }
                if (whole != null) {
                    item.flushProgress(total)
                    if (savePhoto(item.name, item.type, whole, item.stamp)) {
                        item.elapsedMs = System.currentTimeMillis() - startMs
                        item.status.value = QStatus.DONE
                        rowForHandle(item.handle)?.downloaded?.value = true
                        markDownloaded(item.name)
                    } else {
                        item.status.value = QStatus.FAILED
                    }
                    return
                }
                item.resetProgress()
                lastGot = 0; lastT = System.currentTimeMillis(); lastUi = 0
            }

            // USB 默认分块流式落盘（0x101B，峰值内存 ≤1MB；首块即失败且 <=512MB 回退整对象）
            var fallbackWhole = false
            var aborted = false
            val streamedOk = savePhotoChunked(item.name, item.type, item.stamp) { out ->
                var got = 0L
                while (got < total) {
                    if (item.cancelRequested) throw java.io.IOException("canceled")
                    if (!connected) { aborted = true; throw java.io.IOException("disconnected") }
                    val want = minOf(0x100000L, total - got).toInt()
                    val chunk = readOff(item.handle, got, want)
                    if (chunk == null || chunk.isEmpty()) {
                        if (got == 0L && total <= 512L * 1024 * 1024) fallbackWhole = true
                        throw java.io.IOException("usb-chunk-fail")
                    }
                    val len = minOf(chunk.size.toLong(), total - got).toInt()
                    out.write(chunk, 0, len)
                    got += len
                    item.publishProgress(got, total)
                    updateSpeed(got)
                }
            }
            if (item.cancelRequested) { item.status.value = QStatus.CANCELED; return }
            if (streamedOk) {
                item.flushProgress(total)
                item.elapsedMs = System.currentTimeMillis() - startMs
                item.status.value = QStatus.DONE
                rowForHandle(item.handle)?.downloaded?.value = true
                markDownloaded(item.name)
                return
            }
            if (fallbackWhole && connected) {
                val whole = usb.getObject(item.handle)
                if (item.cancelRequested) { item.status.value = QStatus.CANCELED; return }
                if (whole == null) { item.status.value = abortStatus(item); return }
                item.flushProgress(total)
                if (savePhoto(item.name, item.type, whole, item.stamp)) {
                    item.elapsedMs = System.currentTimeMillis() - startMs
                    item.status.value = QStatus.DONE
                    rowForHandle(item.handle)?.downloaded?.value = true
                    markDownloaded(item.name)
                } else {
                    item.status.value = QStatus.FAILED
                }
                return
            }
            item.status.value = if (aborted || !connected) abortStatus(item) else abortStatus(item)
            return
        }

        // Wi-Fi 通道：0x9431 1MB 分块流式直接落盘（不分配整文件 ByteArray，支持数 GB 4K 视频）
        var lastNotif = 0L
        val wifiOk = savePhotoChunked(item.name, item.type, item.stamp) { out ->
            var got = 0L
            var retries = 0
            while (got < total) {
                if (item.cancelRequested) throw java.io.IOException("canceled")
                if (!connected) throw java.io.IOException("disconnected")
                val want = minOf(0x100000L, total - got).toInt()
                val chunk = readOff(item.handle, got, want)
                if (chunk == null || chunk.isEmpty()) {
                    retries++
                    if (retries >= 3) throw java.io.IOException("wifi-chunk-fail")
                    try { Thread.sleep(300) } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw java.io.IOException("canceled")
                    }
                    continue
                }
                retries = 0
                val len = minOf(chunk.size.toLong(), total - got).toInt()
                out.write(chunk, 0, len)
                got += len
                item.publishProgress(got, total)
                updateSpeed(got)
                val now = System.currentTimeMillis()
                if (now - lastNotif >= 1000) {
                    CameraKeepAliveService.notifyProgress(
                        ctx, "${item.name} ${humanSize(got)}/${humanSize(total)}"
                    )
                    lastNotif = now
                }
            }
        }
        if (item.cancelRequested) { item.status.value = QStatus.CANCELED; return }
        if (wifiOk) {
            item.flushProgress(total)
            item.elapsedMs = System.currentTimeMillis() - startMs
            item.status.value = QStatus.DONE
            rowForHandle(item.handle)?.downloaded?.value = true
            markDownloaded(item.name)
        } else {
            item.status.value = abortStatus(item)
        }
    }

    /** 单张下载 → 入队（全屏预览页与网格触发统一走队列；单张不触发完成提醒） */
    fun downloadOne(row: PhotoRow) {
        batchMode = false
        enqueueDownload(row)
    }

    /** 批量下载勾选的照片 → 逐条入队（worker 串行消费）。
     *  合并模式：按格式勾选框（JPG/NEF）展开；skipDownloaded 开启时排除已下载文件。 */
    fun downloadSelected() {
        batchMode = true
        val skip = skipDownloadedOn
        val rows = mutableListOf<PhotoRow>()
        if (mergePairs.value) {
            // 严格按 JPG / NEF 勾选下载（U 盘与相机同一套规则）。
            // 上一版为了「合并不过滤」强制两个都下，导致只勾一种也会全下（2026-11-09 用户）
            val wantJpg = batchFmtJpg.value
            val wantNef = batchFmtNef.value
            visiblePairs.filter { it.key in pairSelection.value }.forEach { p ->
                if (wantJpg) p.jpg?.takeUnless { skip && it.downloaded.value }?.let { rows.add(it) }
                if (wantNef) p.nef?.takeUnless { skip && it.downloaded.value }?.let { rows.add(it) }
                // 视频不受 JPG/NEF 格式勾选影响（它没有格式可切换），选中就下载
                p.video?.takeUnless { skip && it.downloaded.value }?.let { rows.add(it) }
            }
        } else {
            photoRows.filter { it.selected.value && !(skip && it.downloaded.value) }
                .forEach { rows.add(it) }
        }
        val activeHandles = downloads.snapshot()
            .filter { it.status.value == QStatus.QUEUED || it.status.value == QStatus.RUNNING }
            .mapTo(HashSet()) { it.handle }
        val fresh = rows.filter { it.handle !in activeHandles }
        if (fresh.isEmpty()) {
            downloadProgress.value =
                if (rows.isEmpty() && skip) "所选均已下载，已跳过"
                else "所选照片已在下载队列中"
            return
        }
        downloads.enqueueAll(fresh.map { QueueItem(it.handle, it.name, it.type, it.stamp) })
        prefetchSizes()       // 字节权重进度：入队即后台预取各文件大小
        clearSelection()   // 进度由队列页接管（走统一出口，选中计数器一并归零）
    }

    private fun decodeScaled(buf: ByteArray, off: Int, len: Int): Bitmap? = try {
        // 两步降采样：先量尺寸算 inSampleSize，再直接解出小图（避免全尺寸中间位图引发 GC 抖动）
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(buf, off, len, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 640) sample *= 2
            val bmp = BitmapFactory.decodeByteArray(
                buf, off, len,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
            )
            if (bmp != null) {
                val trimmed = trimBlackBars(bmp)
                if (trimmed.width > 640) {
                    val s = 640f / trimmed.width
                    Bitmap.createScaledBitmap(trimmed, 640, (trimmed.height * s).toInt().coerceAtLeast(1), true)
                } else trimmed
            } else null
        }
    } catch (_: Throwable) { null }

    /** 裁掉位图上下贴边的纯黑条：Z6_2 内嵌缩略图（JPG 的 EXIF 缩略图与 NEF 的
     *  RGB 条带）自带 letterbox 黑边，布局层 Crop 裁不掉（黑边长在位图里）。
     *  保守策略：整行平均亮度 <20 才算黑行，单边最多裁 35%，避免误裁暗色照片。 */
    private fun trimBlackBars(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 16 || h < 16) return src
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        fun rowLum(y: Int): Int {
            var sum = 0L
            var n = 0
            val step = (w / 24).coerceAtLeast(1)
            var x = 0
            while (x < w) {
                val p = px[y * w + x]
                sum += ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)
                n++
                x += step
            }
            return (sum / (n * 3L)).toInt()
        }
        val maxTrim = (h * 0.35f).toInt()
        var top = 0
        while (top < maxTrim && rowLum(top) < 20) top++
        if (top >= h - 16) return src                     // 几乎全黑，别裁
        var bot = 0
        while (bot < maxTrim && rowLum(h - 1 - bot) < 20) bot++
        if (top + bot >= h - 16) return src
        if (top == 0 && bot == 0) return src
        val nh = h - top - bot
        // 使用 Bitmap.createBitmap 裁切保留原始 Config（RGB_565），避免强转 ARGB_8888 令缩略图缓存翻倍
        return Bitmap.createBitmap(src, 0, top, w, nh)
    }

    /** 从对象前 128KB 里抠出可解码的完整 JPEG（EXIF/TIFF 内嵌缩略图）。
     *  实测 Z6_2 JPG 首块结构：SOI@0(主图) … SOI@33352(缩略图) … EOI@43956 ——
     *  主图前缀段和缩略图共享同一个 EOI，所以不能"跳到段尾继续扫"，
     *  必须收集全部 SOI→最近EOI 候选段，按段长升序尝试解码：
     *  真缩略图段最短（约 10KB），优先命中；主图截断段解码失败自动跳过。 */
    private fun extractPreviewJpeg(chunk: ByteArray): Bitmap? {
        val n = chunk.size
        val sois = ArrayList<Int>()
        var i = 0
        while (i + 1 < n) {
            if (chunk[i] == 0xFF.toByte() && chunk[i + 1] == 0xD8.toByte()) sois.add(i)
            i++
        }
        data class Cand(val start: Int, val len: Int)
        val cands = ArrayList<Cand>()
        for (s in sois) {
            var j = s + 2
            var eoi = -1
            while (j + 1 < n) {
                if (chunk[j] == 0xFF.toByte() && chunk[j + 1] == 0xD9.toByte()) { eoi = j + 2; break }
                j++
            }
            if (eoi > s) cands.add(Cand(s, eoi - s))
        }
        cands.sortBy { it.len }
        for (c in cands) {
            if (c.len < 512) continue              // 过短的伪配对忽略
            val bmp = decodeScaled(chunk, c.start, c.len)
            if (bmp != null) return bmp
        }
        return null
    }

    /** TIFF/NEF 结构感知：走 IFD 链（IFD0 → next / SubIFD 0x014a），
     *  找内嵌 JPEG 缩略图 tags 0x0201(JPEGInterchangeFormat)+0x0202(长度)。
     *  返回 longArrayOf(偏移, 长度)，找不到返回 null。 */
    private fun tiffThumbRange(chunk: ByteArray): LongArray? {
        if (chunk.size < 16) return null
        val bb = java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        if (bb.getShort(0).toInt() != 0x4949) return null          // "II"（Nikon 小端）
        if (bb.getShort(2).toInt() != 42) return null              // TIFF 魔数
        val visited = HashSet<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(bb.getInt(4))
        var offset = -1L
        var length = -1L
        fun value(e: Int, typ: Int, num: Int): Long =
            if (typ == 3 && num == 1) bb.getShort(e + 8).toLong() and 0xFFFF
            else bb.getInt(e + 8).toLong() and 0xFFFFFFFFL
        while (queue.isNotEmpty() && visited.size < 8) {
            val base = queue.removeFirst()
            if (base <= 0 || base.toLong() + 2L > chunk.size.toLong() || !visited.add(base)) continue
            val cnt = bb.getShort(base).toInt() and 0xFFFF
            if (base.toLong() + 2L + cnt.toLong() * 12L + 4L > chunk.size.toLong()) continue
            for (i in 0 until cnt) {
                val e = base + 2 + i * 12
                val tag = bb.getShort(e).toInt() and 0xFFFF
                val typ = bb.getShort(e + 2).toInt() and 0xFFFF
                val num = bb.getInt(e + 4)
                when (tag) {
                    0x0201 -> if (num >= 1 && offset < 0) offset = value(e, typ, num)
                    0x0202 -> if (num >= 1 && length < 0) length = value(e, typ, num)
                    0x014a -> when {                               // SubIFD
                        num == 1 -> queue.add(value(e, typ, 1).toInt())
                        num in 2..8 -> {
                            if (typ == 3) {
                                val p = if (num <= 2) e + 8 else bb.getInt(e + 8)
                                if (p > 0 && p.toLong() + num.toLong() * 2L <= chunk.size.toLong()) {
                                    for (k in 0 until num) queue.add(bb.getShort(p + k * 2).toInt() and 0xFFFF)
                                }
                            } else {
                                val p = bb.getInt(e + 8)
                                if (p > 0 && p.toLong() + num.toLong() * 4L <= chunk.size.toLong()) {
                                    for (k in 0 until num) queue.add(bb.getInt(p + k * 4))
                                }
                            }
                        }
                    }
                }
            }
            val nxt = bb.getInt(base + 2 + cnt * 12)
            if (nxt > 0) queue.add(nxt)
        }
        return if (offset > 0 && length > 0) longArrayOf(offset, length) else null
    }

    /** NEF（TIFF）缩略图条带解析：实测 Z6_2 NEF 的 IFD0 直接描述 160×120
     *  未压缩 RGB 条带 —— 0x0100/0x0101=宽高、0x0103=1(未压缩)、0x0106=2(RGB)、
     *  0x0111=StripOffsets、0x0117=StripByteCounts(=w*h*3)。
     *  返回 Triple(宽, 高, [数据偏移, 字节数])，结构不符返回 null。 */
    private fun tiffRgbStrip(chunk: ByteArray): Triple<Int, Int, LongArray>? {
        if (chunk.size < 16) return null
        val bb = java.nio.ByteBuffer.wrap(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        if (bb.getShort(0).toInt() != 0x4949 || bb.getShort(2).toInt() != 42) return null
        val base = bb.getInt(4)
        if (base <= 0 || base.toLong() + 2L > chunk.size.toLong()) return null
        val cnt = bb.getShort(base).toInt() and 0xFFFF
        if (base.toLong() + 2L + cnt.toLong() * 12L > chunk.size.toLong()) return null
        var w = -1; var h = -1; var compression = -1; var photometric = -1
        var off = -1L; var byteCount = -1L
        for (i in 0 until cnt) {
            val e = base + 2 + i * 12
            val tag = bb.getShort(e).toInt() and 0xFFFF
            val typ = bb.getShort(e + 2).toInt() and 0xFFFF
            val num = bb.getInt(e + 4)
            val v: Long = when {
                typ == 3 && num == 1 -> bb.getShort(e + 8).toLong() and 0xFFFF
                typ == 4 && num == 1 -> bb.getInt(e + 8).toLong() and 0xFFFFFFFFL
                else -> -1L
            }
            when (tag) {
                0x0100 -> w = v.toInt()
                0x0101 -> h = v.toInt()
                0x0103 -> compression = v.toInt()
                0x0106 -> photometric = v.toInt()
                0x0111 -> if (num >= 1) off = v
                0x0117 -> if (num >= 1) byteCount = v
            }
        }
        if (w <= 0 || h <= 0 || off < 0 || byteCount <= 0) return null
        if (compression != 1 || photometric != 2) return null   // 只支持未压缩 RGB
        if (byteCount != w.toLong() * h * 3) return null        // 必须是 24bpp packed
        return Triple(w, h, longArrayOf(off, byteCount))
    }

    /** 未压缩 RGB24 字节 → Bitmap */
    private fun rawRgbToBitmap(data: ByteArray, w: Int, h: Int): Bitmap? {
        if (w <= 0 || h <= 0) return null
        val needBytes = w.toLong() * h.toLong() * 3L
        if (needBytes <= 0L || needBytes > data.size.toLong() || w.toLong() * h.toLong() > 16_000_000L) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        var p = 0
        for (y in 0 until h) {
            var o = y * w * 3
            for (x in 0 until w) {
                pixels[p++] = 0xFF000000.toInt() or
                    ((data[o].toInt() and 0xFF) shl 16) or
                    ((data[o + 1].toInt() and 0xFF) shl 8) or
                    (data[o + 2].toInt() and 0xFF)
                o += 3
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        return bmp
    }

    /** 预览加载管线（原生会话单通道，camMutex 串行取块）：
     *  ① 首 128KB 纯 JPEG 段扫描（JPG 的 EXIF 缩略图必在）
     *  ② TIFF/NEF 解析：EXIF 式 0x0201/0x0202 缩略图，或 IFD0 未压缩 RGB 条带
     *  ③ 盲扩块扫描（最多到 768KB），兜底非标准布局
     *  列表变化（重新连接/列目录）会使旧加载线程失效。 */
    /* ---------- 缩略图磁盘缓存（cache/thumbs，键=时间戳_类型，跨会话稳定）---------- */
    var thumbCacheLimitMb: Int by mutableStateOf(prefs.getInt("set_thumb_cache_mb", 200))
    fun setThumbCacheMb(v: Int) {
        thumbCacheLimitMb = v
        prefs.edit().putInt("set_thumb_cache_mb", v).apply()
    }

    /** 快速滚动条显示阈值：照片数达到该值才显示右侧滚动条；-1 = 不显示。
     *  计数口径 = 未折叠的照片数（折叠天不参与，UI 侧按 collapsedDates 计算）。
     *  2026-10-24 用户定默认 200（原 50）；键名加 _v2，让旧设备上存的 50 不盖住新默认。 */
    val scrollbarThreshold = mutableStateOf(prefs.getInt("set_scrollbar_threshold_v2", 200))
    fun setScrollbarThreshold(v: Int) {
        scrollbarThreshold.value = v
        prefs.edit().putInt("set_scrollbar_threshold_v2", v).apply()
    }

    /* ---------- 滚动条分档粒度（2026-10-24 用户要求可调，实机测最优值） ----------
     * 中段 / 快速段的量化步长（px）。范围 50~1000、步进 50，夹取后直接写进 UiSpec
     * （它是 var，手势回调用的时候现读，改完下一次拖动就生效）。 */
    val sbMidStep = mutableStateOf(prefs.getInt("set_sb_mid_step", 100))
    val sbFastStep = mutableStateOf(prefs.getInt("set_sb_fast_step", 200))

    private fun clampStep(v: Int): Int = ((v.coerceIn(50, 1000) + 25) / 50) * 50

    fun setSbMidStep(v: Int) {
        val n = clampStep(v)
        sbMidStep.value = n
        UiSpec.SB_MID_STEP = n.toFloat()
        prefs.edit().putInt("set_sb_mid_step", n).apply()
        AppLog.i("LOG", "滚动条中段步长 → ${n}px")
    }

    fun setSbFastStep(v: Int) {
        val n = clampStep(v)
        sbFastStep.value = n
        UiSpec.SB_FAST_STEP = n.toFloat()
        prefs.edit().putInt("set_sb_fast_step", n).apply()
        AppLog.i("LOG", "滚动条快段步长 → ${n}px")
    }

    /** 恢复之前实测定下的默认（中段 100 / 快段 200） */
    fun resetSbSteps() {
        setSbMidStep(100)
        setSbFastStep(200)
    }

    // ⚠️ init 必须放在上面两个属性之后：Kotlin init 按源码顺序执行，提前访问委托属性会拿到未初始化值
    init {
        UiSpec.SB_MID_STEP = sbMidStep.value.toFloat()
        UiSpec.SB_FAST_STEP = sbFastStep.value.toFloat()
    }

    var thumbCacheBytes: Long by mutableStateOf(0L)
    // lazy 一次性创建：原 getter 每次访问都 mkdirs()，主线程反复系统调用造成滑动 IO 风暴
    private val thumbDir: java.io.File by lazy {
        java.io.File(ctx.cacheDir, "thumbs").apply { mkdirs() }
    }
    private fun thumbFile(key: String) =
        java.io.File(thumbDir, "$key.jpg")

    /** 目录遍历 + 逐个 length() —— 只能在后台线程调用。
     *  设置页首帧曾在主线程跑它（LaunchedEffect 直接调 refreshThumbCacheSize），
     *  与 320ms 滑入动画撞在一起 → 打开设置页偶现卡顿。 */
    fun computeThumbCacheBytes(): Long = thumbDir.listFiles()?.sumOf { it.length() } ?: 0L

    fun refreshThumbCacheSize() {
        thumbCacheBytes = computeThumbCacheBytes()
    }

    /** 清空缩略图缓存（设置页手动入口：删盘在后台执行，同步清空 thumbRowByKey） */
    fun clearThumbCache() {
        thumbNoCache.clear()
        thumbRowByKey.clear()
        thumbMem.evictAll()
        thumbFast.clear()
        Thread {
            thumbDir.listFiles()?.forEach { it.delete() }
            refreshThumbCacheSize()
        }.apply { isDaemon = true; name = "thumb-clear"; start() }
    }

    /** 软上限：超过 thumbCacheMb 按最后修改时间从旧到新清理 */
    private fun enforceThumbCacheLimit() {
        val max = thumbCacheLimitMb.toLong() * 1024 * 1024
        val files = thumbDir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= max) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= max) break
            total -= f.length()
            f.delete()
        }
    }

    /* ---------- 缩略图内存 LRU：防全列表位图常驻内存引发 GC 滑动卡顿。
     *  预算 = 堆上限/8（≤64MB）；逐出时把对应行 preview 置 null（UI 回退占位），
     *  行滑回可视区由 ensureThumb 从磁盘缓存自动恢复。 ---------- */
    private val thumbRowByKey = java.util.concurrent.ConcurrentHashMap<String, PhotoRow>()
    /** 主线程无锁读路径：ensureThumb 的内存命中走这里（LruCache.get 是 synchronized，
     *  loader/读回线程高频 put 时主线程 get 会被锁住 → 滑动帧被拉长）。 */
    private val thumbFast = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()
    private val thumbMem = object : android.util.LruCache<String, Bitmap>(1) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: String, old: Bitmap?, new: Bitmap?) {
            thumbFast.remove(key)
            // 逐出时行若仍在屏上则不清 preview——列表从新到旧加载时，在屏格子恰是
            // 最早放入 LRU 的一批，刷新触发全量重载必然把它们逐出 → 屏上格子
            // 集体变白（划出划回才恢复的元凶）。位图由行 preview 继续持有，出屏
            // 后的下一次逐出（onScreen=false）才真正释放。
            if (evicted) {
                val row = thumbRowByKey.remove(key)
                if (row != null && !row.onScreen) row.preview.value = null
            }
        }
    }

    init {
        thumbMem.resize(
            (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtMost(64 * 1024 * 1024)
        )
    }

    /** 缩略图缓存键：优先真实文件编号（USB 枚举，连拍同秒多张互不冲突）；
     *  Wi-Fi 枚举无文件名，退回句柄（相机对象 ID，跨会话稳定）。
     *  旧的 "时间戳_类型" 键在连拍同秒时会让多张照片共用缓存 → 缩略图串图。 */
    private fun thumbKey(row: PhotoRow) =
        "${row.fileNo ?: "h${row.handle}"}_${row.type.uppercase()}" +
            // U 盘缩略图口径又变（320px），升级 key 让磁盘缓存重新生成，
            // 避免读回旧的 192px 小图（糊）或 640px 大图（撑爆 LRU）
            (if (row.sourceUri != null) "_sd4" else "")

    /** 加载完成统一入口：写内存 LRU；格子在屏上、或尚未组合过（首轮加载，重连后
     *  loader 跑在网格重组之前）时直接写 preview 触发显示 —— 旧实现只认 onScreen，
     *  首轮位图全被压进 LRU，屏上格子留白、要滑出滑回才显示。
     *  滑动中滚出屏幕的只进 LRU，格子再进屏幕时 ensureThumb 缓存命中秒显。 */
    private fun putThumb(row: PhotoRow, bmp: Bitmap) {
        val key = thumbKey(row)
        thumbRowByKey[key] = row
        thumbNoCache.remove(key)
        // 先写 thumbFast 再 put 进 LRU：若 put 触发即时逐出，entryRemoved 能干净删掉 thumbFast，不留孤儿 Bitmap
        thumbFast[key] = bmp
        thumbMem.put(key, bmp)
        PerfTrace.tick("thumb#加载")
        if (row.onScreen || !row.enteredOnce) row.preview.value = bmp
    }

    /* ---------- 磁盘读回串行队列：启动后首滑时内存 LRU 是冷的，滑动经过的每个
     *  新格子都会触发读磁盘。原实现"每格子开一个新线程"= 每秒 10~30 个线程创建
     *  + 并发 IO/解码争抢——首滑卡顿的元凶（多滑几次变流畅 = 格子进了内存缓存）。
     *  改为常驻单线程串行处理 + in-flight 去重 + 磁盘 miss 负缓存。 ---------- */
    /** LIFO 队列：最近进入可视区的格子优先读回（快速滑动时用户看的是当前位置，
     *  而不是 3 秒前滑过的那批）。旧的 FIFO 无界队列会把滑过的旧请求全部排完，
     *  新位置的缩略图要等几百次读盘才轮到 —— 表现为"越滑越空白"。 */
    private val thumbIoQueue = ConcurrentLinkedDeque<PhotoRow>()
    private val thumbInFlight = java.util.Collections.newSetFromMap(
        java.util.Collections.synchronizedMap(java.util.IdentityHashMap<PhotoRow, Boolean>())
    )
    /** 磁盘 miss 负缓存：key → 记录时刻。带 TTL —— 永不过期会把清缓存/重连后的
     *  读回路径永久挡死（磁盘刚被清空时打的标记，之后 ensureThumb 一律直接 return）。 */
    private val thumbNoCache = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 常驻读回线程：原实现每次队列从空变满都 `new Thread`（快速来回滑时每秒建十几次
     *  线程，线程创建 + GC 都在跟 UI 抢），改成单线程常驻 + 队列空时等待唤醒。
     *  另加**滚动中不读盘**：与 thumb-loader 同一策略 —— 快速滑动时磁盘解码（decodeFile
     *  是 native CPU 活）会和 UI 抢 CPU/内存带宽，滑停后再补，可见格子仍是 LIFO 优先。 */
    @Volatile private var thumbIoStarted = false
    @Volatile private var thumbIoThread: Thread? = null
    private val thumbIoLock = Object()

    private fun startThumbIoWorker() {
        if (thumbIoStarted) return
        synchronized(thumbIoLock) {
            if (thumbIoStarted) return
            thumbIoStarted = true
        }
        thumbIoThread = Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            while (!Thread.currentThread().isInterrupted) {
                if (gridScrolling && !storageMode.value) {
                    try { Thread.sleep(40) } catch (_: InterruptedException) { break }
                    continue
                }
                val row = thumbIoQueue.pollLast()
                if (row == null) {
                    synchronized(thumbIoLock) {
                        if (thumbIoQueue.isEmpty()) {
                            try { thumbIoLock.wait(500) } catch (_: InterruptedException) { break }
                        }
                    }
                    continue
                }
                try {
                    // 出屏取消：排队期间格子已滚出可视区（且不是首轮加载）→ 直接丢弃。
                    // 与 LIFO 配套：快速滑动时被滑过的请求不再占用读盘/解码。
                    if (row.enteredOnce && !row.onScreen) continue
                    // 排队期间可能已被 loader 填充，再查一次避免重复 IO
                    if (row.preview.value == null && !thumbFast.containsKey(thumbKey(row))) {
                        val bmp = loadThumbFromCache(thumbKey(row))
                        if (bmp != null) putThumb(row, bmp)
                        else thumbNoCache[thumbKey(row)] = System.currentTimeMillis()
                    }
                } catch (_: Throwable) {
                } finally {
                    thumbInFlight.remove(row)
                }
            }
        }.apply {
            isDaemon = true
            name = "thumb-io"
            start()
        }
    }

    private fun pumpThumbIo() {
        startThumbIoWorker()
        synchronized(thumbIoLock) { thumbIoLock.notifyAll() }
    }

    /** 格子进入可视区的兜底：内存命中走无锁 thumbFast（主线程不与后台 put 抢 LruCache 锁）；
     *  磁盘缓存经串行队列读回（主线程零文件 IO、零线程创建） */
    fun ensureThumb(row: PhotoRow) {
        if (thumbLoadOff.value) return   // 诊断：暂停全部缩略图加载
        if (row.preview.value != null) return
        val key = thumbKey(row)
        thumbFast[key]?.let { row.preview.value = it; return }
        val now = System.currentTimeMillis()
        thumbNoCache[key]?.let { marked ->
            if (now - marked < 15_000L) return     // 磁盘确认无缓存（loader 会补），不反复空读
            thumbNoCache.remove(key)               // 标记过期放行：清缓存/重连后自愈
        }
        if (!thumbInFlight.add(row)) return      // 已在队列，去重
        thumbIoQueue.addLast(row)
        pumpThumbIo()
    }

    private fun loadThumbFromCache(key: String): Bitmap? = try {
        val f = thumbFile(key)
        if (f.exists()) BitmapFactory.decodeFile(
            f.absolutePath,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        ) else null
    } catch (_: Throwable) {
        null
    }

    private fun saveThumbToCache(key: String, bmp: Bitmap) {
        try {
            java.io.File(thumbDir, "tmp_${System.nanoTime()}_${Thread.currentThread().id}.jpg").let { tmp ->
                tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                tmp.renameTo(thumbFile(key)) || tmp.delete()
            }
            // 节流：listFiles 全目录扫描较贵，连续写盘时每 25 张刷一次（设置页的显示值允许滞后）
            if (++thumbCacheWrites % 25 == 0) {
                refreshThumbCacheSize()
                enforceThumbCacheLimit()
            }
        } catch (_: Throwable) {
        }
    }
    @Volatile private var thumbCacheWrites = 0

    /** U 盘缩略图目标宽度（2026-11-07 修「滚动大量白网格」+ 用户要求提高清晰度）。
     *  相机通道 LRU 只有 64MB（堆上限/8）；640px 位图约 0.5MB/张只能装 ~120 张 →
     *  780 张被逐出 → 滚回旧格子时 thumbFast 未命中 → 磁盘读回队列挂起 → 白格。
     *  现在 320px（约 130~300KB/张），并由 applyStorageThumbBudget() 按文件数把
     *  LRU 扩到最多 256MB（或堆的一半），让全部位图常驻；退出该模式还原 64MB。 */
    private val STORAGE_THUMB_PX = 320

    private fun shrinkStorageThumb(bmp: Bitmap): Bitmap {
        if (bmp.width <= STORAGE_THUMB_PX) return bmp
        val s = STORAGE_THUMB_PX.toFloat() / bmp.width
        return Bitmap.createScaledBitmap(
            bmp, STORAGE_THUMB_PX, (bmp.height * s).toInt().coerceAtLeast(1), true
        )
    }

    /** 完整 JPG 直接按目标尺寸降采样解码，不先生成 640px 中间大图。
     *  （上一轮「只显示上半截」是因为只喂了截断的前 256KB，这里读整文件。） */
    private fun decodeStorageJpeg(full: ByteArray): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(full, 0, full.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
        else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= STORAGE_THUMB_PX * 2) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = BitmapFactory.decodeByteArray(full, 0, full.size, opts)
            if (bmp != null) shrinkStorageThumb(trimBlackBars(bmp)) else null
        }
    } catch (_: Throwable) {
        null
    }

    /** U 盘缩略图：JPG 整文件解码；NEF/视频扫头部内嵌 JPEG，TIFF 段超出头部时按范围补读。 */
    private fun decodeStorageThumb(uri: android.net.Uri, type: String): Bitmap? = try {
        if (type.equals("JPG", true)) {
            val full = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            decodeStorageJpeg(full)
        } else {
            val head = ctx.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(512 * 1024)
                var off = 0
                while (off < buf.size) {
                    val n = input.read(buf, off, buf.size - off)
                    if (n < 0) break
                    off += n
                }
                if (off > 0) buf.copyOf(off) else null
            } ?: return null
            val embedded = extractPreviewJpeg(head) ?: run {
                val r = tiffThumbRange(head) ?: return null
                val off = r[0].toInt()
                val len = r[1].toInt()
                if (off < 0 || len <= 0 || len > 8 * 1024 * 1024) return null
                val seg = if (off + len <= head.size) head.copyOfRange(off, off + len)
                else readStorageRange(uri, off.toLong(), len)
                seg?.let { decodeScaled(it, 0, it.size) }
            }
            embedded?.let { shrinkStorageThumb(it) }
        }
    } catch (t: Throwable) {
        AppLog.w("DL", "U 盘缩略图解码失败: $uri", t)
        null
    }

    /** 从 SAF 文件指定偏移读一段完整字节（InputStream.skip 不保证一次跳够）。 */
    private fun readStorageRange(uri: android.net.Uri, off: Long, len: Int): ByteArray? = try {
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            var left = off
            while (left > 0) {
                val n = input.skip(left)
                if (n > 0) left -= n
                else if (input.read() < 0) return null
                else left--
            }
            val buf = ByteArray(len)
            var read = 0
            while (read < len) {
                val n = input.read(buf, read, len - read)
                if (n < 0) break
                read += n
            }
            if (read == len) buf else null
        }
    } catch (_: Throwable) {
        null
    }

    private fun startPreviewLoading(rows: List<PhotoRow>) {
        val myGen = ++previewGen
        val CH = 0x10000
        AppLog.i("GPhoto2", "thumb-loader 启动 ${rows.size} 行 gen=$myGen")
        Thread {
            // BACKGROUND 优先级把线程放进 background cgroup → 调度到小核，
            // 解码/写盘不与 UI 线程争抢大核（Thread.priority 只调 nice 不换核）
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            for (row in rows) {
                if (!hasSource || previewGen != myGen) return@Thread
                // 滑动感知暂停：网格滚动 / 滚动条拖动进行时挂起重活（Glide 式策略），停止后自动继续
                // U 盘是本地 SAF 文件，滑动中继续加载缩略图；相机两通道仍按原策略挂起
                while (gridScrolling && !storageMode.value && hasSource && previewGen == myGen) {
                    try { Thread.sleep(50) } catch (_: InterruptedException) { return@Thread }
                }
                // 磁盘缓存命中：直接显示，跳过网络拉取
                val cached = loadThumbFromCache(thumbKey(row))
                if (cached != null) {
                    putThumb(row, cached)
                    continue
                }
                // U 盘 / 读卡器：从 SAF 直读文件头，复用现成的内嵌 JPEG/TIFF 解析
                row.sourceUri?.let { uri ->
                    decodeStorageThumb(uri, row.type)?.let { b ->
                        putThumb(row, b)
                        saveThumbToCache(thumbKey(row), b)
                    }
                    continue
                }
                var bmp: Bitmap? = null
                val usb = usbSession
                val first = if (usb != null) null else synchronized(camMutex) {
                    GPhoto2Bridge.nativePreviewNative(row.handle, 0L, 2 * CH)
                }
                if (usb != null) {
                    // USB：无偏移读能力 → GetThumb 直接取相机内嵌缩略图
                    val t = synchronized(camMutex) { usb.getThumb(row.handle) }
                    if (t != null) {
                        bmp = BitmapFactory.decodeByteArray(t, 0, t.size)?.let { trimBlackBars(it) }
                        if (bmp == null) AppLog.w("UsbPtp", "thumb: ${row.name} 解码失败 ${t.size}B")
                    } else {
                        AppLog.w("UsbPtp", "thumb: ${row.name} GetThumb 失败")
                    }
                } else if (first != null) {
                    bmp = extractPreviewJpeg(first)
                    if (bmp == null) {
                        val range = tiffThumbRange(first)
                        AppLog.i("GPhoto2", "preview: ${row.name} TIFF解析=${range?.joinToString("/") ?: "null"}")
                        if (range != null) {
                            val off = range[0].toInt()
                            val len = range[1].toInt()
                            // 大小不限：小缩略图整取；大预览（如全尺寸 JPEG）先取头部 256KB 再扫内嵌小图
                            val take = if (off + len <= first.size) {
                                bmp = decodeScaled(first, off, len); null
                            } else if (len <= 2 * 1024 * 1024) {
                                longArrayOf(off.toLong(), len.toLong())
                            } else {
                                longArrayOf(off.toLong(), 256L * 1024)
                            }
                            if (bmp == null && take != null) {
                                AppLog.i("GPhoto2", "preview: NEF 缩略图在 ${take[0]}+${take[1]}，扩块取")
                                val aligned = (((take[1] + CH - 1) / CH * CH).toInt()).coerceAtMost(1024 * 1024)
                                val extra = synchronized(camMutex) {
                                    GPhoto2Bridge.nativePreviewNative(row.handle, take[0], aligned)
                                }
                                if (extra != null) {
                                    bmp = extractPreviewJpeg(extra) ?: decodeScaled(extra, 0, extra.size)
                                }
                            }
                        }
                    }
                    if (bmp == null) {
                        val strip = tiffRgbStrip(first)
                        if (strip != null) {
                            val (w, h, range) = strip
                            AppLog.i("GPhoto2", "preview: ${row.name} NEF RGB 条带 ${w}x${h} @${range[0]}(${range[1]}B)")
                            val aligned = ((range[1] + CH - 1) / CH * CH).toInt()
                            val data = if (range[0] + range[1] <= first.size)
                                first.copyOfRange(range[0].toInt(), range[0].toInt() + range[1].toInt())
                            else synchronized(camMutex) {
                                GPhoto2Bridge.nativePreviewNative(row.handle, range[0], aligned)
                            }
                            if (data != null) bmp = rawRgbToBitmap(data, w, h)?.let { trimBlackBars(it) }
                        }
                    }
                    // 视频（MOV/MP4）走同一套兜底：Nikon 的 MP4 头段里带一张 JPEG 缩略图，
                    // 实测 `extractPreviewJpeg(首 128KB)` 直接命中（缓存里 *_MOV.jpg 仅 1.6~4KB）。
                    // 不做"视频跳过盲扫"的特化 —— 换机型/换固件缩略图位置可能不同，共用路径更稳。
                    if (bmp == null) {
                        // 诊断转储：只存第一个失败的 NEF 首 128KB，供离线分析
                        if (row.type.equals("NEF", true) && !nefDumped) {
                            nefDumped = true
                            try {
                                java.io.File(ctx.filesDir, "debug_nef.bin").writeBytes(first)
                                AppLog.i("GPhoto2", "preview: 已转储 NEF 首 128KB 供分析")
                            } catch (_: Throwable) {}
                        }
                        for (seg in 2..4) {                        // 256K/512K/768K 盲扫
                            if (!hasSource || previewGen != myGen) return@Thread
                            val more = synchronized(camMutex) {
                                GPhoto2Bridge.nativePreviewNative(row.handle, seg.toLong() * 2L * CH, 2 * CH)
                            }
                            if (more == null) break
                            bmp = extractPreviewJpeg(more)
                            if (bmp != null) { AppLog.i("GPhoto2", "preview: ${row.name} 在 ${seg * 256}KB 处命中"); break }
                        }
                    }
                }
                if (bmp != null) {
                    putThumb(row, bmp)
                    saveThumbToCache(thumbKey(row), bmp)
                }
            }
            AppLog.i("GPhoto2", "thumb-loader 结束 gen=$myGen（被新枚举打断或全部遍历完）")
            }.apply {
                isDaemon = true
                name = "preview-loader"
                start()
            }
    }

    /* ---------- 高清预览（结构解析 + 0x9431 定向读嵌入大图） ----------
     *  抓包实证（capture-hires.pcap，2026-10-02）：
     *  JPG：头 128KB 内 APP2 MPF 元数据列出各内嵌图（size+offset），取最大条目
     *       一次读出即完整 JPEG（实测 0.7~0.9MB，offset+len 恰为文件尾）。
     *  NEF：补读 0x20000..0x80000（TIFF IFD0 的 SubIFD 链所在），解析压缩=7
     *       （JPEG）SubIFD 的 StripOffsets/ByteCounts，定向读出全尺寸嵌入预览
     *       （实测 0.67~0.83MB），RAW 数据一个字节不传。
     *  这里加 LRU 缓存与 ±1 页预取，翻回秒显。 */

    /** 内存 LRU：高清位图（解码采样至最长边 ≤2048px）。
     *  ⚠️ 单张实际内存 = 2048×1536×4 ≈ **12.6MB**（ARGB_8888 解码后，不是文件大小）——
     *  旧预算 maxMemory/16（12~32MB）只装得下 1~2 张：每 put 一张就 trim 逐出旧的，
     *  **往回翻（访问最早、最久未 get 的页）必 miss** → 重新解码 50MB NEF 期间
     *  显示缩略图（糊）+ EXIF 表保留不清 → "EXIF 出来了但预览是糊"的直接来源。
     *  Android 8+ 位图像素数据在 native heap，Java 堆压力低，预算给足：
     *  64~160MB 可稳定持有 5~12 张，预览 ±1 预取窗口 + 往回翻 2~3 页全部命中。 */
    private val hiresCache = object : android.util.LruCache<Int, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 4).toInt().coerceIn(64 * 1024 * 1024, 160 * 1024 * 1024)
    ) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
        override fun entryRemoved(evicted: Boolean, key: Int?, old: Bitmap?, new: Bitmap?) {
            if (evicted) runOnMain { hiresTick.value++ }
        }
    }
    private val hiresTick = mutableStateOf(0)

    /** 切换数据源/断开连接时彻底清空高清缓存与进度/EXIF 状态 */
    private fun clearHiresCache() {
        hiresWanted = emptySet()
        hiresQueue.clear()
        hiresQueued.clear()
        hiresCache.evictAll()
        runOnMain {
            hiresProgress.clear()
            hiresFailed.clear()
            exifLines.clear()
            hiresTick.value++
        }
    }

    /** 加载进度：handle → (-1=结构解析期不定长；0..1=定向读取)。完成/失败即移除 */
    val hiresProgress = mutableStateMapOf<Int, Float>()
    /** 加载失败的句柄：UI 显示小字，翻回该页自动重试 */
    val hiresFailed = mutableStateMapOf<Int, Boolean>()
    /** EXIF 摘要：handle → "F2.8 · 1/500s · ISO400 · 70mm"（高清加载时解析） */
    val exifLines = mutableStateMapOf<Int, List<String>>()

    /** 网格滚动进行中（MainScreen 同步写入）：缩略图 loader 循环据此挂起重活 */
    @Volatile
    var gridScrolling = false

    private enum class HiresKind { JPG, NEF }
    private data class HiresTask(val handle: Int, val kind: HiresKind)

    /** 供 UI 读取：内部读一次 tick 建立重组依赖（缓存变化 → 重取位图） */
    fun hiresBitmap(handle: Int): Bitmap? {
        hiresTick.value
        return hiresCache.get(handle)
    }

    @Volatile private var hiresWanted: Set<Int> = emptySet()
    private val hiresQueued: MutableSet<Int> =
        java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())
    private val hiresQueue = java.util.concurrent.LinkedBlockingQueue<HiresTask>()
    private val hiresWorkerUp = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 进入/翻动预览页时调用：targets[0] 为当前页，其余为相邻预取。
     *  重设 wanted 窗口 —— 窗口外的任务被跳过/中途丢弃（省流量，不占相机）。 */
    fun requestHires(targets: List<PhotoRow>) {
        if (!hiresOn || targets.isEmpty()) return
        val wanted = HashSet<Int>()
        val fresh = ArrayList<HiresTask>()
        for (r in targets) {
            // 视频不进高清队列：MP4 容器里没有可解析的内嵌大图（0x1014/0x100A 均被相机拒绝），
            // 排进去必然失败 → 预览页会挂一条"高清图加载失败"。视频预览只显示缩略图（R15-P3）。
            if (r.isVideo) continue
            wanted.add(r.handle)
            if (hiresCache.get(r.handle) == null && hiresQueued.add(r.handle)) {
                fresh.add(
                    HiresTask(r.handle, if (r.type.equals("JPG", true)) HiresKind.JPG else HiresKind.NEF)
                )
            }
        }
        hiresWanted = wanted
        hiresQueue.addAll(fresh)
        ensureHiresWorker()
    }

    /** 退出预览页：停止一切加载（含中途丢弃），清进度与失败标记。
     *  exifLines 不清——退出再进时位图缓存命中不重新解析，保留才能持续显示。 */
    fun clearHires() {
        hiresWanted = emptySet()
        runOnMain {
            hiresProgress.clear()
            hiresFailed.clear()
        }
    }

    /** EXIF 参数解析（高清数据源自主文件头）：返回 [F, 快门, ISO, 焦距, (镜头)] 胶囊文本。
     *  getAttribute 返回有理数字符串（如 "28/10"），必须用 getAttributeDouble/Int 解析；
     *  Nikon 常写旧 ISO 标签 0x8827（IsoSpeedRatings）而非 0x8830，两者都查。 */
    private fun parseExifParts(jpeg: ByteArray): List<String>? = try {
        val ex = androidx.exifinterface.media.ExifInterface(java.io.ByteArrayInputStream(jpeg))
        fun d(tag: String) = ex.getAttributeDouble(tag, 0.0).takeIf { it > 0.0 }
        fun i(tag: String) = ex.getAttributeInt(tag, 0).takeIf { it > 0 }
        val f = d(androidx.exifinterface.media.ExifInterface.TAG_F_NUMBER)
        val shutter = d(androidx.exifinterface.media.ExifInterface.TAG_EXPOSURE_TIME)
        val iso = i(androidx.exifinterface.media.ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            ?: i(androidx.exifinterface.media.ExifInterface.TAG_ISO_SPEED_RATINGS)
        val fl = d(androidx.exifinterface.media.ExifInterface.TAG_FOCAL_LENGTH)
        val lens = ex.getAttribute(androidx.exifinterface.media.ExifInterface.TAG_LENS_MODEL)
            ?.trim()?.takeIf { it.isNotEmpty() }
        val parts = buildList {
            f?.let { add("F${"%.1f".format(it)}") }
            shutter?.let { add(if (it >= 1) "${"%.1f".format(it)}s" else "1/${(1 / it).roundToInt()}s") }
            iso?.let { add("ISO$it") }
            fl?.let { add("${fl.roundToInt()}mm") }
        }
        if (parts.isEmpty()) null else {
            val out = parts.toMutableList()
            lens?.let(out::add)
            out
        }
    } catch (_: Throwable) {
        null
    }

    private fun ensureHiresWorker() {
        if (!hiresWorkerUp.compareAndSet(false, true)) return
        Thread {
            try {
                while (true) {
                    val t = hiresQueue.poll() ?: break
                    if (t.handle !in hiresWanted) { hiresQueued.remove(t.handle); continue }
                    loadHires(t)
                }
            } finally {
                hiresWorkerUp.set(false)
                if (hiresQueue.isNotEmpty()) ensureHiresWorker()   // 退出瞬间来新任务的兜底
            }
        }.apply {
            isDaemon = true
            name = "hires-loader"
            start()
        }
    }

    private fun loadHires(task: HiresTask) {
        val h = task.handle
        try {
            if (!hasSource) throw IllegalStateException("未连接")
            runOnMain { hiresProgress[h] = -1f }
            // ---------- U 盘 / 读卡器：SAF 直读整文件，复用现成的 NEF/MPF 解析 ----------
            val storageUri = rowForHandle(h)?.sourceUri
            if (storageUri != null) {
                val full = ctx.contentResolver.openInputStream(storageUri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("U 盘读取失败")
                val probeLen = minOf(full.size, 0x80000)
                val probe = full.copyOf(probeLen)
                val bmp = if (task.kind == HiresKind.JPG) {
                    decodeHires(full)
                } else {
                    val mid = if (probeLen > 0x20000) probe.copyOfRange(0x20000, probeLen)
                    else ByteArray(0)
                    val r = nefPreviewRange(
                        probe.copyOf(minOf(probeLen, 0x20000)), mid, full.size.toLong()
                    ) ?: throw IllegalStateException("NEF 无嵌入预览")
                    if (r[0] < 0L || r[1] <= 0L || r[0] >= full.size.toLong())
                        throw IllegalStateException("NEF 预览偏移越界")
                    val off = r[0].toInt()
                    val end = (r[0] + r[1]).coerceAtMost(full.size.toLong()).toInt()
                    decodeHires(full.copyOfRange(off, end))
                } ?: throw IllegalStateException("解码失败")
                if (h !in hiresWanted) throw IllegalStateException("已翻页")
                val exif = parseExifParts(probe)
                hiresCache.put(h, bmp)
                runOnMain {
                    hiresTick.value++
                    hiresFailed.remove(h)
                    if (exif != null) exifLines[h] = exif
                }
                AppLog.i("DL", "hires(U盘): ${task.kind} $h ✓ (${full.size}B)")
                return
            }
            // ---------- USB 通道：优先偏移读（0x101B，与 Wi-Fi 管线同构）；失败回退整对象 ----------
            val usb = usbSession
            if (usb != null) {
                try {
                    val fileSize = sizeOf(h)
                    val (range, exifSource) = when (task.kind) {
                        HiresKind.JPG -> {
                            val head = readOff(h, 0, 0x20000)
                                ?: throw IllegalStateException("读 JPG 头失败")
                            mpfLargestRange(head, fileSize)?.let { it to head }
                                ?: throw IllegalStateException("MPF 无可用大图")
                        }
                        HiresKind.NEF -> {
                            val head = readOff(h, 0, 0x20000)
                                ?: throw IllegalStateException("读 NEF 头失败")
                            val mid = readOff(h, 0x20000, 0x60000)
                                ?: throw IllegalStateException("读 NEF 中段失败")
                            val joined = ByteArray(head.size + mid.size).also {
                                System.arraycopy(head, 0, it, 0, head.size)
                                System.arraycopy(mid, 0, it, head.size, mid.size)
                            }
                            nefPreviewRange(head, mid, fileSize)?.let { it to joined }
                                ?: throw IllegalStateException("TIFF 无嵌入预览")
                        }
                    }
                    if (h !in hiresWanted) throw IllegalStateException("已翻页")
                    val jpeg = readHiresChunks(h, range[0], range[1])
                    val bmp = decodeHires(jpeg) ?: throw IllegalStateException("解码失败")
                    val exif = parseExifParts(exifSource)
                    hiresCache.put(h, bmp)
                    runOnMain {
                        hiresTick.value++
                        hiresFailed.remove(h)
                        if (exif != null) exifLines[h] = exif
                    }
                    if (exif != null) AppLog.i("UsbPtp", "exif: handle=$h ${exif.joinToString(" · ")}")
                    AppLog.i("UsbPtp", "hires(0x101B偏移读): ${task.kind} $h ✓")
                    return
                } catch (t: Throwable) {
                    AppLog.w("UsbPtp", "偏移读管线失败，回退整对象: $t")
                    runOnMain { hiresProgress[h] = -1f }
                }
                // 回退：整对象下载 + 内存切片（慢但可用）
                val full = synchronized(camMutex) { usb.getObject(h) }
                    ?: throw IllegalStateException("整对象读取失败")
                if (h !in hiresWanted) throw IllegalStateException("已翻页")
                val exifSource = full.copyOf(minOf(full.size, 0x80000))
                val bmp = if (task.kind == HiresKind.JPG) {
                    decodeHires(full) ?: throw IllegalStateException("JPEG 解码失败")
                } else {
                    val probeLen = minOf(full.size, 0x80000)
                    val probe = full.copyOf(probeLen)
                    val mid = if (probeLen > 0x20000) probe.copyOfRange(0x20000, probeLen) else ByteArray(0)
                    val r = nefPreviewRange(probe.copyOf(minOf(probeLen, 0x20000)), mid, full.size.toLong())
                        ?: throw IllegalStateException("NEF 无嵌入预览")
                    if (r[0] < 0L || r[1] <= 0L || r[0] >= full.size.toLong())
                        throw IllegalStateException("NEF 预览偏移越界")
                    val off = r[0].toInt()
                    val end = (r[0] + r[1]).coerceAtMost(full.size.toLong()).toInt()
                    decodeHires(full.copyOfRange(off, end))
                        ?: throw IllegalStateException("NEF 预览解码失败")
                }
                val exif = parseExifParts(exifSource)
                hiresCache.put(h, bmp)
                runOnMain {
                    hiresTick.value++
                    hiresFailed.remove(h)
                    if (exif != null) exifLines[h] = exif
                }
                AppLog.i("UsbPtp", "hires(整对象): ${task.kind} $h ✓ (${full.size}B)")
                return
            }
            // ---------- Wi-Fi 通道：偏移读（gphoto2 native 自动截断越界块） ----------
            val fileSize = sizeOf(h)
            // EXIF 数据源：拍摄参数在主文件头部（大图/嵌入预览的 EXIF 只有尺寸）——
            // JPG=主 JPEG 头部（APP1 完整 EXIF）；NEF=TIFF 头部拼接（ExifInterface 支持 RAW）
            val (range, exifSource) = when (task.kind) {
                HiresKind.JPG -> {
                    val head = readOff(h, 0, 0x20000)
                        ?: throw IllegalStateException("读 JPG 头失败")
                    mpfLargestRange(head, fileSize)?.let { it to head }
                        ?: throw IllegalStateException("MPF 无可用大图 (fileSize=$fileSize)")
                }
                HiresKind.NEF -> {
                    val head = readOff(h, 0, 0x20000)
                        ?: throw IllegalStateException("读 NEF 头失败")
                    val mid = readOff(h, 0x20000, 0x60000)
                        ?: throw IllegalStateException("读 NEF 中段失败")
                    val joined = ByteArray(head.size + mid.size).also {
                        System.arraycopy(head, 0, it, 0, head.size)
                        System.arraycopy(mid, 0, it, head.size, mid.size)
                    }
                    nefPreviewRange(head, mid, fileSize)?.let { it to joined }
                        ?: throw IllegalStateException("TIFF 无嵌入预览 (fileSize=$fileSize)")
                }
            }
            if (h !in hiresWanted) throw IllegalStateException("已翻页")
            val jpeg = readHiresChunks(h, range[0], range[1])
            val full = trimJpegTail(jpeg)
            val bmp = decodeHires(full) ?: throw IllegalStateException("JPEG 解码失败")
            val exif = parseExifParts(exifSource)
            hiresCache.put(h, bmp)
            runOnMain {
                hiresTick.value++
                hiresFailed.remove(h)
                if (exif != null) exifLines[h] = exif
            }
            if (exif != null) AppLog.i("GPhoto2", "exif: handle=$h ${exif.joinToString(" · ")}")
            AppLog.i("GPhoto2", "hires: ${task.kind} handle=$h @${range[0]}+${range[1]} ✓")
        } catch (t: Throwable) {
            if (h in hiresWanted && hasSource) {
                runOnMain { hiresFailed[h] = true }
                AppLog.w("GPhoto2", "hires: handle=$h 失败: ${t.message}")
            }
        } finally {
            runOnMain { hiresProgress.remove(h) }
            hiresQueued.remove(h)
        }
    }

    /** 分块读取（单块 ≤0xF0000，JNI 上限 1MB）；中途翻页立即中止 */
    private fun readHiresChunks(handle: Int, off: Long, len: Long): ByteArray {
        if (off <= 0 || off > Int.MAX_VALUE - len || len <= 0 || len > 32L * 1024 * 1024)
            throw IllegalStateException("读参数异常 off=$off len=$len")
        val out = ByteArray(len.toInt())
        val cap = 0xF0000
        var done = 0L
        while (done < len) {
            if (handle !in hiresWanted) throw IllegalStateException("已翻页")
            val n = minOf(cap.toLong(), len - done).toInt()
            val b = readOff(handle, off + done, n)
            ?: throw IllegalStateException("读块失败 @${off + done}")
            if (b.isEmpty()) throw IllegalStateException("读块为空 @${off + done}")
            System.arraycopy(b, 0, out, done.toInt(), minOf(n, b.size))
            done += b.size
            val prog = (done.toFloat() / len).coerceIn(0f, 1f)
            runOnMain { if (handle in hiresWanted) hiresProgress[handle] = prog }
        }
        return out
    }

    /** 裁掉 JPEG 前导垃圾与尾部余量，保证 SOI..EOI 完整 */
    private fun trimJpegTail(b: ByteArray): ByteArray {
        var s = 0
        while (s + 1 < b.size && !(b[s] == 0xFF.toByte() && b[s + 1] == 0xD8.toByte())) s++
        if (s + 1 >= b.size) return b
        var e = b.size
        var i = b.size - 2
        while (i >= s) {
            if (b[i] == 0xFF.toByte() && b[i + 1] == 0xD9.toByte()) { e = i + 2; break }
            i--
        }
        return if (s == 0 && e == b.size) b else b.copyOfRange(s, e)
    }

    /** 高清解码：采样至最长边 ≤2048px（6048px 原图取 1/4 ≈ 6MB 位图，LRU 6 张可控） */
    private fun decodeHires(jpeg: ByteArray): Bitmap? = try {
        val bo = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bo)
        if (bo.outWidth <= 0 || bo.outHeight <= 0) null
        else {
            var s = 1
            while (maxOf(bo.outWidth, bo.outHeight) / s > 2048) s *= 2
            val o = BitmapFactory.Options().apply { inSampleSize = s }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, o)
        }
    } catch (_: Throwable) { null }

    private fun findBytes(data: ByteArray, pat: ByteArray): Int? {
        outer@ for (i in 0..data.size - pat.size) {
            for (j in pat.indices) if (data[i + j] != pat[j]) continue@outer
            return i
        }
        return null
    }

    /** JPG：从头 128KB 找 APP2 MPF（"MPF\0"+TIFF 头），取最大内嵌图条目。
     *  返回 longArrayOf(绝对偏移, 长度)；MPEntry 端序不确定，两种都试，
     *  须通过文件大小越界校验才算数。 */
    private fun mpfLargestRange(head: ByteArray, fileSize: Long): LongArray? {
        val mpf = findBytes(head, byteArrayOf(0x4D, 0x50, 0x46, 0x00)) ?: return null   // "MPF\0"
        var t = -1
        var i = mpf + 4
        while (i + 4 <= head.size && i < mpf + 24) {      // TIFF 头紧随其后（允许少量填充）
            val m = ((head[i].toInt() and 0xFF) shl 8) or (head[i + 1].toInt() and 0xFF)
            val ii = m == 0x4949 && head[i + 2] == 0x2A.toByte() && head[i + 3].toInt() == 0
            val mm = m == 0x4D4D && head[i + 2].toInt() == 0 && head[i + 3] == 0x2A.toByte()
            if (ii || mm) { t = i; break }
            i++
        }
        if (t < 0) return null
        val big = (head[t].toInt() and 0xFF) == 0x4D
        return mpfEntries(head, t, big, fileSize) ?: mpfEntries(head, t, !big, fileSize)
    }

    /** MPEntry 布局：属性 2B | 大小 4B | 数据偏移 4B（相对 TIFF 头） | 依赖 2×2B */
    private fun mpfEntries(head: ByteArray, t: Int, big: Boolean, fileSize: Long): LongArray? {
        fun u16(o: Int): Int = if (big)
            ((head[o].toInt() and 0xFF) shl 8) or (head[o + 1].toInt() and 0xFF)
        else (head[o].toInt() and 0xFF) or ((head[o + 1].toInt() and 0xFF) shl 8)
        fun u32(o: Int): Long = if (big)
            ((head[o].toLong() and 0xFF) shl 24) or ((head[o + 1].toLong() and 0xFF) shl 16) or
                ((head[o + 2].toLong() and 0xFF) shl 8) or (head[o + 3].toLong() and 0xFF)
        else (head[o].toLong() and 0xFF) or ((head[o + 1].toLong() and 0xFF) shl 8) or
            ((head[o + 2].toLong() and 0xFF) shl 16) or ((head[o + 3].toLong() and 0xFF) shl 24)
        if (t + 8 > head.size) return null
        val ifd0L = t.toLong() + u32(t + 4)
        if (ifd0L <= 0L || ifd0L + 2L > head.size.toLong()) return null
        val ifd0 = ifd0L.toInt()
        val cnt = u16(ifd0)
        if (cnt <= 0 || cnt > 512) return null
        var nImages = 0
        var entryPos = -1
        for (k in 0 until cnt) {
            val eL = ifd0L + 2L + k.toLong() * 12L
            if (eL + 12L > head.size.toLong()) return null
            val e = eL.toInt()
            when (u16(e)) {
                0xB001 -> {
                    val v = u32(e + 8)
                    nImages = if (v in 1L..16L) v.toInt() else 0
                }
                0xB002 -> {
                    val ep = t.toLong() + u32(e + 8)
                    entryPos = if (ep in 1L..head.size.toLong()) ep.toInt() else -1
                }
            }
        }
        if (entryPos <= 0 || nImages <= 0 || nImages > 16) return null
        var bestSize = 0L
        var bestOff = 0L
        for (k in 0 until nImages) {
            val pL = entryPos.toLong() + k.toLong() * 16L
            if (pL + 16L > head.size.toLong()) break
            val p = pL.toInt()
            // 实测布局（抓包逐字节闭合）：attr 4B | 大小 4B@+4 | 偏移 4B@+8（相对 TIFF 头）| 依赖 4B
            val sz = u32(p + 4)
            val off = u32(p + 8)
            if (off <= 0 || sz <= 0) continue               // 偏移 0 = 主图自身
            if (sz < 65536) continue                        // 过小 = 缩略图级，不参与
            val abs = t + off
            // fileSize 异常（0x9421 失败返回 -1）时退化为宽松上限，靠读后解码兜底
            val sizeOk = if (fileSize > 0) abs + sz <= fileSize else sz <= 24L * 1024 * 1024
            if (!sizeOk) continue                           // 越界 = 端序/结构不符
            if (sz > bestSize) { bestSize = sz; bestOff = abs }
        }
        return if (bestSize > 0) longArrayOf(bestOff, bestSize) else null
    }

    /** NEF：head[0,0x20000)+mid[0x20000,0x80000) 拼接 → TIFF IFD 链（IFD0 + 0x014a SubIFD），
     *  收集所有带 0x0201(JPEGInterchangeFormat)/0x0202(长度) 的 IFD（内嵌 JPEG 预览；
     *  实测压缩值=6 而非 7，RAW IFD(34713) 不带 0x0201 天然排除），
     *  取长度最小者（669KB 小预览而非 1.34MB 大预览）。 */
    private fun nefPreviewRange(head: ByteArray, mid: ByteArray, fileSize: Long): LongArray? {
        if (head.size < 16 || mid.isEmpty()) return null
        val full = ByteArray(head.size + mid.size)
        System.arraycopy(head, 0, full, 0, head.size)
        System.arraycopy(mid, 0, full, head.size, mid.size)
        val bb = java.nio.ByteBuffer.wrap(full)
        val magic = ((full[0].toInt() and 0xFF) shl 8) or (full[1].toInt() and 0xFF)
        if (magic != 0x4949 && magic != 0x4D4D) return null
        bb.order(if (magic == 0x4D4D) java.nio.ByteOrder.BIG_ENDIAN else java.nio.ByteOrder.LITTLE_ENDIAN)
        if (bb.getShort(2).toInt() != 42) return null
        var best = LongArray(0)
        var bestLen = Long.MAX_VALUE
        val visited = HashSet<Long>()
        val queue = ArrayDeque<Long>()
        queue.add(bb.getInt(4).toLong() and 0xFFFFFFFFL)
        var steps = 0
        while (queue.isNotEmpty() && visited.size < 12 && steps++ < 24) {
            val baseL = queue.removeFirst()
            if (baseL <= 0L || baseL + 2L > full.size.toLong() || !visited.add(baseL)) continue
            val base = baseL.toInt()
            val cnt = bb.getShort(base).toInt() and 0xFFFF
            if (cnt <= 0 || baseL + 2L + cnt.toLong() * 12L + 4L > full.size.toLong()) continue
            var jOff = -1L
            var jLen = -1L
            for (k in 0 until cnt) {
                val e = base + 2 + k * 12
                val tag = bb.getShort(e).toInt() and 0xFFFF
                val typ = bb.getShort(e + 2).toInt() and 0xFFFF
                val num = bb.getInt(e + 4)
                val v: Long = when {
                    typ == 3 && num == 1 -> bb.getShort(e + 8).toLong() and 0xFFFF
                    typ == 4 && num == 1 -> bb.getInt(e + 8).toLong() and 0xFFFFFFFFL
                    else -> -1L
                }
                when (tag) {
                    0x0201 -> jOff = v
                    0x0202 -> jLen = v
                    0x014a -> when {
                        num == 1 -> { if (v > 0L) queue.add(v) }
                        num in 2..8 -> {
                            val pL = bb.getInt(e + 8).toLong() and 0xFFFFFFFFL
                            if (pL > 0L && pL + num.toLong() * 4L <= full.size.toLong()) {
                                val p = pL.toInt()
                                for (q in 0 until num) {
                                    val sv = bb.getInt(p + q * 4).toLong() and 0xFFFFFFFFL
                                    if (sv > 0L) queue.add(sv)
                                }
                            }
                        }
                    }
                }
            }
            if (jOff > 0 && jLen >= 65536 && jLen < bestLen &&
                (fileSize <= 0 || jOff + jLen <= fileSize)
            ) { best = longArrayOf(jOff, jLen); bestLen = jLen }
            val nxt = bb.getInt(base + 2 + cnt * 12).toLong() and 0xFFFFFFFFL
            if (nxt > 0L) queue.add(nxt)
        }
        return if (best.size == 2) best else null
    }

    /** 手动断开当前连接（USB 关会话 + Wi-Fi 关传输会话 + 清通道状态），供详情浮层「断开」按钮使用。
     *  断开后保持照片网格（usbSession=null / connected=false），UI 回到双卡/选择条。 */
    fun disconnect() {
        val oldUsb = usbSession
        val wasWifi = connected && oldUsb == null && !storageMode.value
        cancelAutoReconnect()       // 用户主动断开：作废排队中的自动重连
        stopBurst()
        downloads.pauseAll()
        connected = false
        warmedUp = false
        usbSession = null
        ptpPath = ""
        lvActiveGen.set(0)
        lvThreadRunning = false
        lvGen.incrementAndGet()
        lvThread = null
        stopEventPolling()
        stopKeepAlive()
        if (oldUsb != null) {
            synchronized(camMutex) { runCatching { oldUsb.close() } }
        }
        // 仅 Wi-Fi 会话才关闭 native 会话（U 盘 / USB 模式不碰 native）
        if (wasWifi) {
            synchronized(camMutex) {
                GPhoto2Bridge.nativeTransferClose()
                runCatching { GPhoto2Bridge.nativeExit() }
            }
        }
        clearHiresCache()
        runOnMain {
            clearSelection()
            // U 盘状态由 exitUsbStorage() 单独管理，相机断开不碰它
            connPhase.value = "disconnected"
            connChannel.value = ""
            connDetail.value = ""
            connectedIp.value = ""
            connText.value = "已断开 · 选择连接方式"
            // 主动断开也要有主行文案：断联时卡片读的是 connFailMsg，不写会残留上一次的失败原因（或空白不显示）
            connFailMsg.value = "已断开连接，选择连接方式重新连接"
            clearReconnState()          // 撤掉可能残留的重连倒计时/“已用尽”副行
            showConnDetail.value = false
            pendingChannel.value = null
            camStorage.value = null
            deletePlan.value = null
            deleteResult.value = null
            deleteResultTitle.value = null
            paramsReadOnly.value = false
            paramHint.value = null
            paramsPanelOpen.value = false
            lvActive.value = false
            lvFrame.value = null
            lvFps.value = null
            lvLevelDeg.value = null
            lvHist.value = null
            lvPeak.value = null
            lvSupported.value = null
            lvText.value = ""
            resetMovieState()
            setVideoMode(null)
            remoteOpen.value = false
        }
        AppLog.i("GPhoto2", "手动断开连接")
    }

    /* ---------- 机内删除（0x100B DeleteObject）+ 存储容量（0x1005）----------
     * ZENCHE 五端均无机内删除，对标落地任务 7。双通道分发：
     *   USB   → UsbPtpSession.deleteObject / storageInfo / objectProtected
     *   Wi-Fi → nativeDeleteNative / nativeStorageInfoNative / nativeObjectProtectedNative
     * 流程：requestDelete 队列冲突前置拦截 + 写保护预检（IO 线程）→ deletePlan
     * 弹确认框 → confirmDelete 逐句柄执行 → deleteResult 单次汇总对话框。
     * 删除成功只移除本地枚举行并重建配对缓存；不碰已下载标记与本地文件。 */

    /** 存储容量（连接详情浮层展示；连接成功后刷新，删除成功后刷新） */
    val camStorage = mutableStateOf<CamStorageInfo?>(null)

    /** 删除确认计划：预检完成后由 UI 弹出确认框（total=选中数，protectedCount=已确认受保护将跳过，
     *  unchecked=预检预算内没轮到/通道不支持所以状态未知的个数）。 */
    data class DeletePlan(
        val total: Int,
        val protectedCount: Int,
        val rows: List<PhotoRow>,
        val unchecked: Int = 0
    )
    val deletePlan = mutableStateOf<DeletePlan?>(null)

    /** 删除结果汇总（单次 AlertDialog 展示；null=不显示）。
     *  全部删除成功时保持 null（静默不弹窗），仅受保护跳过/失败/中断才提示。 */
    val deleteResult = mutableStateOf<String?>(null)
    /** 结果框标题（与 deleteResult 成对出现）："无法删除"/"删除失败"/"删除中断"/"删除未完成" */
    val deleteResultTitle = mutableStateOf<String?>(null)
    /** 删除成功气泡事件（一次性）：Triple(序列 id, 成功数, 是否含视频)。UI 消费后置 null。
     *  id 递增保证「连续删 1 张再删 1 张」也能各自触发气泡（值相同 key 不同）。
     *  第三项用于量词：含视频时显示"个文件"，纯照片显示"张"。 */
    val deleteOkEvent = mutableStateOf<Triple<Int, Int, Boolean>?>(null)
    private val deleteOkSeq = java.util.concurrent.atomic.AtomicInteger(0)
    val deleteBusy = mutableStateOf(false)

    fun dismissDeleteResult() { deleteResult.value = null; deleteResultTitle.value = null }
    fun consumeDeleteOk() { deleteOkEvent.value = null }
    fun cancelDeletePlan() { deletePlan.value = null }

    /* =====================================================================
     *  拍照控制（任务 5；grilling A/B/A/A 确认 2026-10-17）
     *  - 快门：USB/Wi-Fi 同走 0x100E InitiateCapture（照片进存储卡，非 SDRAM
     *    ——拍完网格刷新即见新照片，与"传输工具"心智一致）。写卡完成检测：
     *    USB 轮询 0x90c7 GetEvent 等 0x4002 ObjectAdded（通道不支持则固定延时）。
     *  - 参数：0x1015 读 / 0x1016 写（ZENCHE 实测口径）；ISO 0x500f(u16) /
     *    光圈 0x5007(u16=f×100) / 快门回退链 {0xd100(u32=(num<<16)|den),
     *    0x500d(u32=sec×10000)}。Wi-Fi 会话可用性未知（0x1008 曾被拒）——
     *    首次读取即探针，全失败则 UI 降级隐藏参数面板。
     * ===================================================================== */
    val shutterBusy = mutableStateOf(false)
    /** 拍摄结果气泡（一次性）：Pair(序列 id, 消息)；UI 消费后置 null */
    val captureEvent = mutableStateOf<Pair<Int, String>?>(null)
    private val captureSeq = java.util.concurrent.atomic.AtomicInteger(0)
    fun consumeCapture() { captureEvent.value = null }

    /* ---------- 参数面板 ---------- */
    val paramsPanelOpen = mutableStateOf(false)
    /** null=未探测；true=通道可用；false=通道不支持参数读写（UI 隐藏参数条） */
    val paramsSupported = mutableStateOf<Boolean?>(null)
    /** Wi-Fi 会话写参数被拒（0x201F AccessDenied，Z6 II 实测）→ 参数只读，步进禁用 */
    val paramsReadOnly = mutableStateOf(false)
    /** 面板底部提示行（步进失败原因/只读说明；null=不显示） */
    val paramHint = mutableStateOf<String?>(null)
    val paramIso = mutableStateOf<Int?>(null)        // 原生 ISO（64..102400）
    val paramAperture = mutableStateOf<Int?>(null)   // f×100（400 = f/4.0）
    /** 快门秒值（由 0xd100 或 0x500d 换算），null=未读到 */
    val paramShutter = mutableStateOf<Double?>(null)
    @Volatile private var shutterProp = 0xD100       // 最近命中的快门属性（写优先用它）

    /* ---------- T3 状态三件套（电池/对焦模式/曝光模式）+ T5/T6 当前值 ---------- */
    val batteryPct = mutableStateOf<Int?>(null)      // 0x5001 u8 0-100
    val expMode = mutableStateOf<Int?>(null)         // 0x500E 只读：1=M 2=P 3=A 4=S 0x8010=Auto
    val focusMode = mutableStateOf<Long?>(null)      // 0xD061 当前值（写见 setFocusModeIdx）
    val wbValue = mutableStateOf<Long?>(null)        // 0x5005 枚举码
    val expComp = mutableStateOf<Int?>(null)         // 0x5010 千分位 EV（有符号 ±5000）

    /* ---------- R9 参数扩展（2026-10-19）：测光/优化校准/释放模式/AutoISO ---------- */
    val meteringMode = mutableStateOf<Long?>(null)   // 0x500B 枚举（2/3/4/32784）
    val picControl = mutableStateOf<Long?>(null)     // 0xD200 优化校准（1~11 / 101~120）
    val releaseMode = mutableStateOf<Long?>(null)    // 0x5013 释放模式（0x8010 段为机身拨盘专用）
    val autoIsoOn = mutableStateOf<Long?>(null)      // 0xD054 0=关 1=开（u8）
    val autoIsoMax = mutableStateOf<Long?>(null)     // 0xD183 AutoISO 上限（ISO 数值）

    /* ---------- R9.1 P0 参数（2026-10-19）：画质 / 构图 / 成像 / 驱动补完 ---------- */
    val imageQuality = mutableStateOf<Long?>(null)     // 0x5004 JPEG/RAW/RAW+JPEG 13 档（u8）
    val cropArea = mutableStateOf<Long?>(null)         // 0xD030 FX/DX/1:1/16:9（u8）
    val activeDLighting = mutableStateOf<Long?>(null)  // 0xD14E 动态 D-Lighting（u16）
    val vibrationReduction = mutableStateOf<Long?>(null) // 0xD138 减震（u8）
    val autoIsoMinShutter = mutableStateOf<Long?>(null)  // 0xD164 AutoISO 最慢快门（u32）
    /** 连拍最大张数 = 机身「连拍最大张数」（自定义设置里 1~200）。
     *  ⚠️ 不是 0x5018：那个 u16 "Burst Number"（1~65535，实机常年 1）与机身菜单对不上
     *  （用户 2026-10-20 实测），已弃用；真正的设置项是 0xD069 u8 1~200（实机 cur=200）。 */
    val burstNumber = mutableStateOf<Long?>(null)      // 0xD069 连拍最大张数（u8 区间 1~200）
    val contLowSpeed = mutableStateOf<Long?>(null)     // 0xD068 低速连拍帧率（u8）

    fun expModeLabel(): String = when (expMode.value) {
        1 -> "M"; 2 -> "P"; 3 -> "A"; 4 -> "S"; 0x8010 -> "AUTO"
        null -> "—"; else -> "场景"
    }

    /* ---------- 相机时钟（0x5011 只读，UTF-16 字符串）：与手机比对，差 >3 分钟提醒校时 ---------- */

    /** 相机时间 − 手机时间（分钟，正=相机快）。null=未读到 */
    val camClockSkewMin = mutableStateOf<Int?>(null)
    @Volatile private var lastClockCheckAt = 0L

    /** 解析 0x5011 的 UTF-16LE 字符串 "YYYYMMDDTHHMMSS" → epoch（按手机本地时区解释） */
    private fun parseCamDateTime(b: ByteArray?): Long? {
        if (b == null || b.size < 30) return null
        val sb = StringBuilder()
        // ⚠️ 返回值带 **1 字节 PTP 字符串长度前缀**（Z6 II 实测 33B = 1 + 15 字符×2 + 00 00，
        // 首字节 0x10 = 字符数含结尾 null）。不跳过会把整串读错位 → t[8] 不是 'T'（2026-10-21 踩到）。
        var i = if ((b.size and 1) == 1) 1 else 0
        while (i + 1 < b.size) {
            val c = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
            if (c == 0) break
            sb.append(c.toChar())
            i += 2
        }
        val t = sb.toString()
        if (t.length < 15 || t[8] != 'T') return null
        return try {
            val cal = java.util.Calendar.getInstance()
            cal.set(t.substring(0, 4).toInt(), t.substring(4, 6).toInt() - 1, t.substring(6, 8).toInt(),
                t.substring(9, 11).toInt(), t.substring(11, 13).toInt(), t.substring(13, 15).toInt())
            cal.set(java.util.Calendar.MILLISECOND, 0)
            cal.timeInMillis
        } catch (_: Throwable) { null }
    }

    /** 本次连接内用户已忽略校时提醒（断开/重连时重置） */
    val clockNoteDismissed = mutableStateOf(false)

    fun dismissClockNote() { clockNoteDismissed.value = true }

    /** UI 用：相机时间偏差提醒（|差| > 3 分钟才出；null = 正常或没读到） */
    fun clockSkewNote(): String? = camClockSkewMin.value?.let { d ->
        if (Math.abs(d) < 3) null
        else "相机时间比手机${if (d > 0) "快" else "慢"} ${Math.abs(d)} 分钟，建议在机身校时"
    }

    /** 立即读一次相机时钟（连接成功 / 手动刷新时用） */
    fun refreshCamClock() {
        if (!connected || demoMode.value) return
        Thread {
            val raw = try {
                synchronized(camMutex) { readPropRaw(0x5011) }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "相机时钟: 0x5011 读取异常 ${t.message}"); null
            }
            if (raw == null) { AppLog.w("GPhoto2", "相机时钟: 0x5011 读取失败（该通道不支持？）"); return@Thread }
            val ms = parseCamDateTime(raw)
            if (ms == null) {
                AppLog.w("GPhoto2", "相机时钟: 解析失败 len=${raw.size} hex=${probeHex(raw, 40)}")
                return@Thread
            }
            val diff = ((ms - System.currentTimeMillis()) / 60_000L).toInt()
            lastClockCheckAt = System.currentTimeMillis()
            camClockSkewMin.value = diff
            AppLog.i("GPhoto2", "相机时钟: 差 $diff 分钟（${if (diff >= 0) "相机快" else "相机慢"}）")
        }.apply { isDaemon = true; name = "cam-clock"; start() }
    }

    /** 批量读状态 + 新参数当前值（camMutex 串行；单属性失败不阻断）
     *  演示模式同样走全链路：readPropRaw 在演示下返回假属性值。 */
    fun refreshStatus() {
        if (!connected) return
        Thread { refreshStatusCore() }.start()
    }

    /** 全量状态读取（同步执行，调用方保证不在主线程）。拆出来是为了让「连接后静默预热」
     *  能按顺序跑：能力表 → 全量状态 → 曝光三项，而不是三个线程抢同一把锁。 */
    private fun refreshStatusCore() {
        if (!connected) return
        run {
            var bat: Int? = null; var em: Int? = null; var fm: Long? = null; var wb: Long? = null; var ec: Int? = null
            var aa: Long? = null
            var mt: Long? = null; var pc: Long? = null; var rm: Long? = null
            var ai: Long? = null; var am: Long? = null
            var iq: Long? = null; var ca: Long? = null; var adl: Long? = null
            var vr: Long? = null; var ams: Long? = null; var bn: Long? = null; var cl: Long? = null
            var vid: Boolean? = null      // R15：0xD1A6 照片/视频档位（只读）
            val videoGot = HashMap<Int, Long>()   // R15：视频档时同轮读完视频参数
            var skew: Int? = null
            val p1Read = HashMap<Int, Long>()   // R9.2：P1 二十项
            try {
                synchronized(camMutex) {
                    readPropRaw(0x5001)?.firstOrNull()?.let { bat = it.toInt() and 0xFF }
                    if (!photoProbeDone && photoW == 0) {
                        val d = readPropRaw(0x5003)
                        if (d == null) {
                            photoProbeDone = true
                            AppLog.w("GPhoto2", "0x5003 读取失败（该通道不支持，AF 空间走 LV头/标定）")
                        } else {
                            parsePhotoSize(d)
                            if (photoW > 0) photoProbeDone = true
                        }
                    }
                    readPropRaw(0x500E)?.let { d ->
                        em = if (d.size >= 2) le16(d) else (d[0].toInt() and 0xFF)
                    }
                    readPropRaw(0xD061)?.let { d -> if (d.isNotEmpty()) fm = numAt(d, 0, descCache[0xD061]?.dt ?: 2) }
                    readPropRaw(0xD05D)?.let { d -> if (d.isNotEmpty()) aa = numAt(d, 0, descCache[0xD05D]?.dt ?: 4) }
                    readPropRaw(0x5005)?.let { d -> if (d.isNotEmpty()) wb = numAt(d, 0, descCache[0x5005]?.dt ?: 4) }
                    readPropRaw(0x5010)?.let { d -> if (d.size >= dtSize(descCache[0x5010]?.dt ?: 3)) ec = numAt(d, 0, descCache[0x5010]?.dt ?: 3).toInt() }
                    // R9：新参数当前值（单属性失败不阻断，读不到就保持上一次显示）
                    readPropRaw(0x500B)?.let { d -> if (d.isNotEmpty()) mt = numAt(d, 0, descCache[0x500B]?.dt ?: 4) }
                    readPropRaw(0xD200)?.let { d -> if (d.isNotEmpty()) pc = numAt(d, 0, descCache[0xD200]?.dt ?: 4) }
                    readPropRaw(0x5013)?.let { d -> if (d.isNotEmpty()) rm = numAt(d, 0, descCache[0x5013]?.dt ?: 4) }
                    readPropRaw(0xD054)?.let { d -> if (d.isNotEmpty()) ai = numAt(d, 0, descCache[0xD054]?.dt ?: 2) }
                    readPropRaw(0xD183)?.let { d -> if (d.size >= dtSize(descCache[0xD183]?.dt ?: 6)) am = numAt(d, 0, descCache[0xD183]?.dt ?: 6) }
                    // R9.1：P0 七项（画质/裁切/减震/D-Lighting/AutoISO 最慢快门/连拍张数/低速连拍）
                    readPropRaw(0x5004)?.let { d -> if (d.isNotEmpty()) iq = numAt(d, 0, descCache[0x5004]?.dt ?: 2) }
                    readPropRaw(0xD030)?.let { d -> if (d.isNotEmpty()) ca = numAt(d, 0, descCache[0xD030]?.dt ?: 2) }
                    readPropRaw(0xD14E)?.let { d -> if (d.isNotEmpty()) adl = numAt(d, 0, descCache[0xD14E]?.dt ?: 4) }
                    readPropRaw(0xD138)?.let { d -> if (d.isNotEmpty()) vr = numAt(d, 0, descCache[0xD138]?.dt ?: 2) }
                    readPropRaw(0xD164)?.let { d -> if (d.size >= dtSize(descCache[0xD164]?.dt ?: 6)) ams = numAt(d, 0, descCache[0xD164]?.dt ?: 6) }
                    readPropRaw(0xD069)?.let { d -> if (d.isNotEmpty()) bn = numAt(d, 0, descCache[0xD069]?.dt ?: 2) }
                    readPropRaw(0xD068)?.let { d -> if (d.isNotEmpty()) cl = numAt(d, 0, descCache[0xD068]?.dt ?: 2) }
                    // 相机时钟：60s 节流（校时偏差变化很慢，没必要每次刷状态都读字符串属性）
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastClockCheckAt > 60_000L) {
                        lastClockCheckAt = nowMs
                        parseCamDateTime(readPropRaw(0x5011))?.let { camMs ->
                            skew = ((camMs - nowMs) / 60_000L).toInt()
                        }
                    }
                    // R9.2：P1 二十项（逐项失败只跳过该项，不影响其余）
                    for (s in ENUM_SPECS) {
                        val dt = descCache[s.prop]?.dt ?: s.dt
                        readPropRaw(s.prop)?.let { d ->
                            if (d.size >= dtSize(dt)) p1Read[s.prop] = numAt(d, 0, dt)
                        }
                    }
                    readPropRaw(0xD1A6)?.firstOrNull()?.let { vid = (it.toInt() and 0xFF) == 1 }
                    if (vid == true) {
                        for (vs in VIDEO_SPECS) {
                            val vdt = videoDt(vs.prop, vs.dt)
                            readPropRaw(vs.prop)?.let { d ->
                                if (d.size >= dtSize(vdt)) videoGot[vs.prop] = numAt(d, 0, vdt)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "状态读取异常: ${t.message}")
            }
            mainHandler.post {
                bat?.let { batteryPct.value = it }
                em?.let { expMode.value = it }
                fm?.let { focusMode.value = it; syncPeakWithFocus() }
                aa?.let { afAreaMode.value = it }
                wb?.let { wbValue.value = it }
                ec?.let { expComp.value = it }
                mt?.let { meteringMode.value = it }
                pc?.let { picControl.value = it }
                rm?.let { releaseMode.value = it }
                ai?.let { autoIsoOn.value = it }
                am?.let { autoIsoMax.value = it }
                iq?.let { imageQuality.value = it }
                ca?.let { cropArea.value = it }
                adl?.let { activeDLighting.value = it }
                vr?.let { vibrationReduction.value = it }
                ams?.let { autoIsoMinShutter.value = it }
                bn?.let { burstNumber.value = it }
                cl?.let { contLowSpeed.value = it }
                if (videoGot.isNotEmpty()) {
                    videoState.putAll(videoGot)
                    AppLog.i("GPhoto2", "视频参数: " + videoGot.entries.sortedBy { it.key }
                        .joinToString(" ") { "0x%04x=%d".format(it.key, it.value) })
                }
                vid?.let { setVideoMode(it) }        // 档位最后切：值先到位，面板一出现就是对的
                skew?.let { camClockSkewMin.value = it }
                if (p1Read.isNotEmpty()) enumState.putAll(p1Read)   // R9.2
            }
            AppLog.i("GPhoto2", "状态: bat=$bat expMode=$em focusMode=$fm afArea=$aa wb=$wb expComp=$ec " +
                "metering=$mt picCtrl=$pc release=$rm autoIso=$ai autoIsoMax=$am " +
                "iq=$iq crop=$ca adl=$adl vr=$vr minShutter=$ams burst=$bn contLow=$cl " +
                "videoMode=$vid")
        }
    }

    /** 慢轮询（遥控页生命周期）：状态 + 能力缓存重建。
     *  Wi-Fi 已有 0x4006 事件驱动（见 onPropsChanged）→ 全量刷新降为 120s 兜底
     *  （兜住不推事件的属性，如电池）；USB 没有常驻事件轮询，保持 30s。 */
    private val statusPoll = object : Runnable {
        override fun run() {
            if (!connected) return
            refreshStatus()
            queryPropDesc()
            mainHandler.postDelayed(this, if (usbSession != null) 30_000 else 120_000)
        }
    }

    fun startStatusPoll() {
        mainHandler.removeCallbacks(statusPoll)
        // 刚预热过（15s 内）→ 首次全量推到 15s 后：进页瞬间总线留给取景起流，不要抢
        val fresh = System.currentTimeMillis() - lastWarmAt <= 15_000L
        mainHandler.postDelayed(statusPoll, if (fresh) 15_000 else 600)
    }

    fun stopStatusPoll() { mainHandler.removeCallbacks(statusPoll) }

    /* ---------- P2 事件驱动：只回读 App 真正显示的属性 ----------
     * 相机在 Wi-Fi 上会主动推 `0x4006 DevicePropChanged`（param = 属性码，不带新值），
     * 所以收到事件后要回读一次该项。这里的三条原则：
     *  ① **白名单制**：只有 App 真正显示/写入的属性才回读（见 EVENT_PROPS）。新增参数项
     *     必须同时加进白名单，否则机身改档只能等兜底轮询（现在 Wi-Fi 120s）。
     *  ② **过滤噪声**：`0xD1B1`(曝光指示状态) / `0xD0B5`(实际 ISO) / `0x501C` / `0xD1FA` /
     *     `0xD1BB` / `0xD0B4` App 从不显示，取景测光时每秒都在变，一条都不回读。
     *  ③ **限量**：一轮最多 4 项、每轮之间让出 120ms，避免连转拨盘时把取景总线占满。 */

    /** 事件白名单（App 实际使用的属性码）。ENUM_SPECS 全量自动纳入 + 旧版逐项参数。 */
    private val EVENT_PROPS: Set<Int> by lazy {
        val s = HashSet<Int>(64)
        ENUM_SPECS.forEach { s.add(it.prop) }
        VIDEO_SPECS.forEach { s.add(it.prop) }   // R15：视频参数同样靠 0x4006 实时同步
        s.addAll(
            listOf(
                0x5001, 0x500E, 0xD061, 0xD05D, 0x5005, 0x5010, 0x500B, 0xD200, 0x5013,
                0xD054, 0xD183, 0x5004, 0xD030, 0xD14E, 0xD138, 0xD164, 0xD069, 0xD068,
                0x500F, 0x5007, 0xD100,
                // 0x500D = ExposureTime(std)：与 0xD100 同源（转快门盘时成对推），
                // 不能直接取值——它可能正是当前生效的快门编码 → 走 readShutterSec()
                0x500D,
                // R15：档位（照片/视频）只读，但机身拨动会推事件 → 大快门要立刻变 REC/快门
                0xD1A6
            )
        )
        s
    }

    private val eventSyncExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val eventSyncRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    /** 待回读的属性（去重；0x4006 高频重复进来也只留一份） */
    private val pendingProps = java.util.Collections.synchronizedSet(LinkedHashSet<Int>())
    private val PROP_MAX_PER_CYCLE = 4
    private val PROP_CYCLE_GAP_MS = 120L

    /** 事件线程取到变更码后调用（后台线程） */
    private fun onPropsChanged(codes: IntArray) {
        val matched = ArrayList<Int>(codes.size)
        for (c in codes) if (c in EVENT_PROPS) { pendingProps.add(c); matched.add(c) }
        if (matched.isEmpty()) return
        AppLog.i("GPhoto2", "事件同步: 待回读 " + matched.joinToString(",") { "0x%04x".format(it) })
        scheduleEventSync()
    }

    private fun scheduleEventSync() {
        if (!eventSyncRunning.compareAndSet(false, true)) return
        val scheduled = runCatching {
            eventSyncExec.execute {
                try {
                    while (connected) {
                        val batch: List<Int> = synchronized(pendingProps) {
                            val take = pendingProps.take(PROP_MAX_PER_CYCLE)
                            take.forEach { pendingProps.remove(it) }
                            take
                        }
                        if (batch.isEmpty()) break
                        for (p in batch) {
                            if (p == 0xD100 || p == 0x500D) {
                                // 快门两套编码统一走解码链（含 0xD100→0x500D 回退）
                                val sec = try {
                                    synchronized(camMutex) { readShutterSec()?.first }
                                } catch (_: Throwable) { null }
                                if (sec != null) mainHandler.post { paramShutter.value = sec }
                                continue
                            }
                            val d = try {
                                synchronized(camMutex) { readPropRaw(p) }
                            } catch (_: Throwable) { null }
                            if (d != null) mainHandler.post { applyPropValue(p, d) }
                        }
                        try { Thread.sleep(PROP_CYCLE_GAP_MS) } catch (_: InterruptedException) { break }
                    }
                } catch (_: Throwable) {
                } finally {
                    eventSyncRunning.set(false)
                    if (connected && pendingProps.isNotEmpty()) scheduleEventSync()
                }
            }
        }.isSuccess
        if (!scheduled) eventSyncRunning.set(false)
    }

    /** 单属性值 → 对应 UI 状态（只在主线程调用，不做 IO） */
    private fun applyPropValue(prop: Int, d: ByteArray) {
        // R15：视频参数（与拍照参数完全独立的一套状态）
        VIDEO_SPECS.firstOrNull { it.prop == prop }?.let { s ->
            val dt = videoDt(prop, s.dt)
            if (d.size >= dtSize(dt)) videoState[prop] = numAt(d, 0, dt)
            if (prop == 0xD1FA) syncPeakWithFocus()   // 视频对焦模式被机身/面板改动
            return
        }
        fun num(defDt: Int): Long? {
            val dt = descCache[prop]?.dt ?: defDt
            return if (d.size >= dtSize(dt)) numAt(d, 0, dt) else null
        }
        when (prop) {
            0x5001 -> if (d.isNotEmpty()) batteryPct.value = d[0].toInt() and 0xFF
            0x500E -> expMode.value = if (d.size >= 2) le16(d) else (d[0].toInt() and 0xFF)
            0xD061 -> num(2)?.let { focusMode.value = it; syncPeakWithFocus() }
            0xD05D -> num(4)?.let { afAreaMode.value = it }
            0x5005 -> num(4)?.let { wbValue.value = it }
            0x5010 -> num(3)?.let { expComp.value = it.toInt() }
            0x500B -> num(4)?.let { meteringMode.value = it }
            0xD200 -> num(4)?.let { picControl.value = it }
            0x5013 -> num(4)?.let { releaseMode.value = it }
            0xD054 -> num(2)?.let { autoIsoOn.value = it }
            0xD183 -> num(6)?.let { autoIsoMax.value = it }
            0x5004 -> num(2)?.let { imageQuality.value = it }
            0xD030 -> num(2)?.let { cropArea.value = it }
            0xD14E -> num(4)?.let { activeDLighting.value = it }
            0xD138 -> num(2)?.let { vibrationReduction.value = it }
            0xD164 -> num(6)?.let { autoIsoMinShutter.value = it }
            0xD069 -> num(2)?.let { burstNumber.value = it }
            0xD068 -> num(2)?.let { contLowSpeed.value = it }
            0x500F -> if (d.size >= 2) paramIso.value = le16(d)
            0x5007 -> if (d.size >= 2) paramAperture.value = le16(d)
            0xD1A6 -> if (d.isNotEmpty()) {
                val video = (d[0].toInt() and 0xFF) == 1
                if (!video) {
                    setVideoMode(false)
                } else if (camVideoMode.value != true && !videoSwitching) {
                    // 切到视频档：**先等能力表就绪 + 读一遍视频参数，再切 UI**。
                    // 直接切会让视频面板先用上一次留下的 videoState 渲染，0.7s 后读到真值再跳一下
                    // （照片→视频每次都跳，视频→照片不跳，因为照片属性一直在轮询）。
                    videoSwitching = true
                    Thread {
                        try {
                            ensureVideoDescBlocking()
                            // 首次进视频档：全量读（20 项，约 0.7s，一次就够）；
                            // 之后每次切换只读**会随档位联动**的 6 项（曝光四件 + AF 两项，约 0.2s）：
                            // 白平衡/优化校准/D-Lighting/尺寸帧率这些是机身菜单里的设置，
                            // 不会因为拨档而变，videoState 里的存档就是对的。
                            if (videoFullReadDone) readVideoPropsCore(VIDEO_QUICK_PROPS)
                            else { readVideoPropsCore(); videoFullReadDone = true }
                        } finally {
                            videoSwitching = false
                        }
                        mainHandler.post { setVideoMode(true) }
                    }.apply { isDaemon = true; name = "video-mode-switch"; start() }
                }
            }
            else -> {
                val s = ENUM_SPECS.firstOrNull { it.prop == prop } ?: return
                val dt = descCache[prop]?.dt ?: s.dt
                if (d.size >= dtSize(dt)) enumState[prop] = numAt(d, 0, dt)
            }
        }
    }

    /** 连接 + 枚举完照片列表后**静默预热**：能力表 → 全量状态 → 曝光三项。
     *  目的：第一次进拍摄页时参数已经是真值，不再"先占位 → 再被刷新纠正"地乱跳。
     *  时机选在这里，是因为列表刚出、用户还在看网格，此时没有取景流抢帧（总线最空）；
     *  代价是首屏缩略图会和这 ~80 个事务（Wi-Fi 约 2~3s）抢同一把锁——实测可接受。
     *  ⚠️ 每次连接只跑一次；断线重连会重新预热（见 markSessionLost 里的重置）。 */
    @Volatile private var warmedUp = false
    /** 预热完成时刻：进拍摄页时据此跳过重复的全量读（避免刚预热完又刷一遍，参数反而"跳"） */
    @Volatile private var lastWarmAt = 0L
    private fun warmUpAfterList(tag: String) {
        if (demoMode.value || warmedUp) return
        warmedUp = true
        Thread {
            try {
                Thread.sleep(1500)                  // 先让首屏缩略图抢到总线
                if (!connected) return@Thread
                val t0 = System.currentTimeMillis()
                AppLog.i("GPhoto2", "预热[$tag]: 能力表 + 全量状态（静默）")
                queryPropDescCore()
                refreshStatusCore()
                refreshCamParamsCore()
                lastWarmAt = System.currentTimeMillis()
                AppLog.i("GPhoto2", "预热[$tag] 完成 ${System.currentTimeMillis() - t0}ms")
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "预热[$tag] 异常: ${t.message}")
            }
        }.apply { isDaemon = true; name = "warm-up" }.start()
    }

    private fun readPropRaw(prop: Int): ByteArray? =
        if (demoMode.value) demoPropRead(prop)
        else usbSession?.getDeviceProp(prop) ?: GPhoto2Bridge.nativeGetPropNative(prop)

    /** 可选属性单读（无自愈）：被拒只返回 null，绝不触发 USB 会话重建。
     *  用于支持性未知的属性（0xD057 水平仪 / 0xD1A4 起取景诊断）——
     *  Z6 II 对不支持属性回 0x200A，走 readPropRaw 的 withRecovery 会误判
     *  管道死亡触发会话重建风暴（2026-10-18 实机事故，见 AI_CONTEXT §6.10）。 */
    private fun readPropOnce(prop: Int): ByteArray? =
        if (demoMode.value) demoPropRead(prop)
        else usbSession?.getDevicePropOnce(prop) ?: GPhoto2Bridge.nativeGetPropNative(prop)

    private fun writePropRaw(prop: Int, value: ByteArray): Int =
        if (demoMode.value) { demoPropWrite(prop, value); 0x2001 }
        else usbSession?.setDeviceProp(prop, value) ?: GPhoto2Bridge.nativeSetPropNative(prop, value)

    private fun le16(d: ByteArray) = (d[0].toInt() and 0xFF) or ((d[1].toInt() and 0xFF) shl 8)
    private fun le32(d: ByteArray) = (d[0].toLong() and 0xFF) or ((d[1].toLong() and 0xFF) shl 8) or
        ((d[2].toLong() and 0xFF) shl 16) or ((d[3].toLong() and 0xFF) shl 24)
    private fun le16b(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
    private fun le32b(v: Long) = byteArrayOf(
        (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
    )

    /* ---------- 数值编解码（按 PTP DataType；dt: 1=i8 2=u8 3=i16 4=u16 5=i32 6=u32 7=i64 8=u64）---------- */
    private fun dtSize(dt: Int) = when (dt) { 1, 2 -> 1; 3, 4 -> 2; 5, 6 -> 4; else -> 8 }
    private fun le32at(d: ByteArray, off: Int) = (d[off].toLong() and 0xFF) or ((d[off + 1].toLong() and 0xFF) shl 8) or
        ((d[off + 2].toLong() and 0xFF) shl 16) or ((d[off + 3].toLong() and 0xFF) shl 24)
    private fun numAt(d: ByteArray, off: Int, dt: Int): Long = when (dt) {
        1 -> d[off].toLong()
        2 -> d[off].toLong() and 0xFF
        3 -> (((d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8)).toShort()).toLong()
        4 -> (d[off].toLong() and 0xFF) or ((d[off + 1].toLong() and 0xFF) shl 8)
        5 -> le32at(d, off).toInt().toLong()
        6 -> le32at(d, off)
        else -> { var v = 0L; for (i in 7 downTo 0) v = (v shl 8) or (d[off + i].toLong() and 0xFF); v }
    }
    private fun encodeNum(v: Long, dt: Int): ByteArray = when (dt) {
        1, 2 -> byteArrayOf(v.toByte())
        3, 4 -> le16b(v.toInt())
        5, 6 -> le32b(v)
        else -> ByteArray(8) { i -> ((v shr (8 * i)) and 0xFF).toByte() }
    }

    /* ---------- T1 写后可靠性（Z 传实证链路）：Busy 退避重试 + 读回三档验证 ---------- */
    /** 写属性，DeviceBusy(0x2019) 时 120/240ms 退避重试 ×2（连拍后立即调参的常见拒绝） */
    private fun writePropBusyRetry(prop: Int, value: ByteArray): Int {
        var rc = writePropRaw(prop, value)
        if (rc == 0x2019) { try { Thread.sleep(120); rc = writePropRaw(prop, value) } catch (_: InterruptedException) {} }
        if (rc == 0x2019) { try { Thread.sleep(240); rc = writePropRaw(prop, value) } catch (_: InterruptedException) {} }
        return rc
    }

    /** 写 + 读回验证循环（40/90/160ms 三档，Z 传同款）：消除"UI 已显示、机身未生效"假成功。
     *  返回写响应码；验证未命中仅告警（显示以读回为准，不阻断）。 */
    private fun writePropVerified(prop: Int, value: ByteArray, expect: (ByteArray) -> Boolean): Int {
        val rc = writePropBusyRetry(prop, value)
        if (rc != 0x2001) return rc
        for (ms in intArrayOf(40, 90, 160)) {
            try { Thread.sleep(ms.toLong()) } catch (_: InterruptedException) { break }
            val back = readPropRaw(prop)
            if (back != null && expect(back)) return rc
        }
        AppLog.w("GPhoto2", "写后验证未命中 0x%04x（读回与目标不一致，显示以读回为准）".format(prop))
        return rc
    }

    /* ---------- T2 能力查询（0x101B GetDevicePropDesc；Wi-Fi pcap 实证，USB 语义分裂自动降级）---------- */
    data class PropDesc(
        val dt: Int, val rw: Boolean, val cur: Long, val form: Int,
        val values: List<Long> = emptyList(),
        val min: Long = 0, val max: Long = 0, val step: Long = 0
    )

    @Volatile private var descCache: Map<Int, PropDesc> = emptyMap()
    /** 能力查询不可用的通道记忆（"usb"/"wifi"）：Wi-Fi 上 0x101B 被拒、0x1014=GetObjectInfo
     *  不可用（Z 传 pcap 复核从未发过查询）；USB 上 0x1014 标准 1 参调用待实测。
     *  通道切换后自动重试一轮。 */
    @Volatile private var descDeadChannel: String? = null
    /** 已成功拉过能力表的通道：**能力表在一次会话内是静态的**，查过一次就不再重查
     *  （40 个 0x101B 事务 ≈1.4s，每轮都查会把取景总线堵死；换通道自动重查）。 */
    @Volatile private var descLoadedFor: String? = null
    /** 描述缓存版本号：查询完成后自增，参数胶囊以此重建候选列表 */
    val paramsVersion = mutableStateOf(0)

    fun propDesc(prop: Int): PropDesc? = descCache[prop]

    /** 结构校验解析：USB 上 0x101B 语义分裂（=GetPartialObject），垃圾响应靠
     *  dt/form 越界 + 数量上限过滤；解析失败 = 该通道不支持能力查询。 */
    private fun parsePropDesc(d: ByteArray): PropDesc? {
        if (d.size < 6) return null
        val dt = (d[2].toInt() and 0xFF) or ((d[3].toInt() and 0xFF) shl 8)
        if (dt !in 1..8) return null
        val rw = d[4].toInt() == 1
        val sz = dtSize(dt)
        if (d.size < 5 + sz * 2 + 1) return null
        val cur = numAt(d, 5 + sz, dt)
        val form = d[5 + sz * 2].toInt()
        var off = 6 + sz * 2
        var values = emptyList<Long>(); var min = 0L; var max = 0L; var step = 0L
        when (form) {
            1 -> {
                if (d.size < off + sz * 3) return null
                min = numAt(d, off, dt); max = numAt(d, off + sz, dt); step = numAt(d, off + sz * 2, dt)
            }
            2 -> {
                if (d.size < off + 2) return null
                val n = (d[off].toInt() and 0xFF) or ((d[off + 1].toInt() and 0xFF) shl 8)
                if (n > 512) return null
                off += 2
                if (d.size < off + n * sz) return null
                values = (0 until n).map { numAt(d, off + it * sz, dt) }
            }
            else -> if (form != 0) return null
        }
        return PropDesc(dt, rw, cur, form, values, min, max, step)
    }

    /* ============ R8 探针：特殊拍摄 opcode（0x9445 / 0x9446 / 0x9447） ============ */

    /** 通道无关的 raw opcode 调用 → (rc, Data 阶段字节, 传输层返回码)。
     *  USB 走 UsbPtpSession 的 PTP 事务；Wi-Fi 走 native 的 pp_data_in2（2026-10-20 新增通用入口，
     *  此前 native 只有 0x9204/0x90C1/0x9205 几个写死的专用函数，探针发不出别的 opcode）。 */
    private fun rawOpAny(code: Int, params: IntArray = intArrayOf()): Triple<Int, ByteArray, Int> {
        val s = usbSession
        if (s != null) {
            val (rc, d) = s.rawOpWithData(code, params)
            return Triple(rc, d, if (rc == -1) -1 else 0)
        }
        val b = GPhoto2Bridge.nativeRawOpNative(code, params) ?: return Triple(-1, ByteArray(0), -1)
        if (b.size < 8) return Triple(-1, ByteArray(0), -2)
        val rc = le16(b)                                   // [0..1] 设备响应码
        val r = (b[2].toInt() and 0xFF) or ((b[3].toInt() and 0xFF) shl 8)          // [2..3] 传输码
        val len = (b[4].toInt() and 0xFF) or ((b[5].toInt() and 0xFF) shl 8) or
            ((b[6].toInt() and 0xFF) shl 16) or ((b[7].toInt() and 0xFF) shl 24)    // [4..7] len
        val n = len.coerceIn(0, b.size - 8)
        val data = if (n > 0) b.copyOfRange(8, 8 + n) else ByteArray(0)
        return Triple(rc, data, if (r >= 0x8000) r - 0x10000 else r)
    }

    private fun probeHex(d: ByteArray, max: Int = 96): String {
        if (d.isEmpty()) return "空"
        val sb = StringBuilder()
        for (i in 0 until minOf(d.size, max)) sb.append("%02x ".format(d[i]))
        if (d.size > max) sb.append("… ")
        sb.append("(${d.size}B)")
        return sb.toString()
    }

    private fun probeU32(d: ByteArray, max: Int = 24): String {
        if (d.size < 4) return "—"
        val n = minOf(d.size / 4, max)
        return (0 until n).joinToString(" ") { i ->
            val o = i * 4
            val v = (d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8) or
                ((d[o + 2].toInt() and 0xFF) shl 16) or ((d[o + 3].toInt() and 0xFF) shl 24)
            "$i:$v"
        }
    }

    @Volatile private var probeOpenShootBusy = false

    /** R8 探针（2026-10-20，Q1=A 保守策略）。
     *  入口：`adb shell am start -n com.shinemeow.app/.MainActivity --ez openshoot true`
     *
     *  **为什么必须先探针**：`0x9445 InitiateOpenCaptureV` / `0x9446 TerminateOpenCaptureV` /
     *  `0x9447 GetOpenCaptureInfoV` 在全部资料（影控台报告、Z 传文档、339 属性表）里只有名字，
     *  参数个数、含义、Data 阶段返回结构零记载，仓库里也没有 pcap；而 `0x1D002 Special Shooting
     *  Mode` 在 Z6 II 上**不支持**（339 属性普查实证），所以"先写属性配置再启动"这条路不存在，
     *  间隔秒数/张数只能通过 opcode 本身传。
     *
     *  **保守约束**（这套一旦成功就把机身锁进特殊拍摄态，而 0x9446 能否真退出尚未验证）：
     *  - 先只调 `0x9447` 两次（纯查询，验证幂等 + 摸返回结构）
     *  - `0x9445` 一组一组试，**一旦返回 0x2001 立刻停手**
     *  - 成功后先 `0x9447` 记状态、再 `0x9446` 退出、再 `0x9447` 确认是否真的退出了
     *  - 前后备份/还原 `0x5013` 释放模式、`0x5018` 连拍张数、`0xD054` AutoISO、`0xD061` 对焦模式
     */
    fun runOpenShootProbe() {
        if (!connected) { AppLog.w("GPhoto2", "R8探针跳过：未连接"); return }
        if (demoMode.value) { AppLog.w("GPhoto2", "R8探针跳过：演示模式"); return }
        if (probeOpenShootBusy) { AppLog.w("GPhoto2", "R8探针已在运行，忽略重复触发"); return }
        probeOpenShootBusy = true
        Thread {
            try {
                val ch = if (usbSession != null) "usb" else "wifi"
                AppLog.i("GPhoto2", "R8探针开始 通道=$ch lv=${lvActive.value}")

                // ---- 备份：特殊拍摄可能改动这几个（影控台说连拍前会读 0x5013/0x5018）----
                val backup = intArrayOf(0x5013, 0x5018, 0xD054, 0xD061)
                val before = HashMap<Int, Long>()
                synchronized(camMutex) {
                    for (p in backup) readPropRaw(p)?.let { d ->
                        val dt = descCache[p]?.dt ?: 4
                        if (d.size >= dtSize(dt)) before[p] = numAt(d, 0, dt)
                    }
                }
                AppLog.i("GPhoto2", "R8探针 备份 " + backup.joinToString(" ") { "0x%04x=%s".format(it, before[it] ?: -1) })

                // ---- 阶段 0：对照实验（证明这个通用入口本身是好的，否则 0x2005 说明不了任何事）----
                // 0x90C8 设备就绪：无参、幂等、必然支持 → 期望 0x2001
                val (rcC, _, _) = synchronized(camMutex) { rawOpAny(0x90C8) }
                AppLog.i("GPhoto2", "R8探针 对照 90c8 rc=0x%04x（期望 0x2001，否则通用入口本身有问题）"
                    .format(rcC and 0xFFFF))
                // 0x101B 取 0xD061 的 desc：验证 Data 阶段解析也正常 → 期望 rc=0x2001 且 len>0
                val (rcD, dD, _) = synchronized(camMutex) { rawOpAny(0x101B, intArrayOf(0xD061)) }
                AppLog.i("GPhoto2", "R8探针 对照 101b(0xd061) rc=0x%04x len=%d"
                    .format(rcD and 0xFFFF, dD.size))

                // ---- 阶段 0b：GetDeviceInfo 的 OperationsSupported（相机自报，最权威的证据）----
                // ⚠️ 这是 **MTP 结构**，比标准 PTP 前面多一个 u16 StandardVersion（实测 hex：
                //    64 00 | ff ff ff ff | 6e 00 | 22 "Microsoft.com/DeviceServices: 1.0" | 00 00 | 5f 00 00 00 …）
                //    u16 StandardVersion=100 / u32 VendorExtID=0xFFFFFFFF / u16 Ver=110 / PTPString Desc /
                //    u16 FunctionalMode / AUINT16 Operations（**u32 计数** + u16×count）
                // 连接流程里那版解析把前 2 字节当 count，是错的。
                val (rcI, di, _) = synchronized(camMutex) { rawOpAny(0x1001) }
                if (rcI == 0x2001 && di.size > 16) {
                    AppLog.i("GPhoto2", "R8探针 DeviceInfo len=${di.size} hex96=${probeHex(di, 96)}")
                    var p = 0
                    fun u8(): Int = if (p < di.size) (di[p++].toInt() and 0xFF) else 0
                    fun u16(): Int = u8() or (u8() shl 8)
                    fun u32(): Long = (u16().toLong() or (u16().toLong() shl 16)) and 0xFFFFFFFFL
                    fun skipPtpString(): Int { val n = u8(); p += n * 2; return n }
                    val stdVer = u16()                               // MTP 独有：StandardVersion
                    val vid = u32(); val ver = u16()
                    val descN = skipPtpString()
                    val funcMode = u16()
                    AppLog.i("GPhoto2", "R8探针 DeviceInfo stdVer=$stdVer vendorId=0x%x ver=%d descLen=%d funcMode=%d off=%d"
                        .format(vid, ver, descN, funcMode, p))
                    var cnt = u32()
                    if (cnt > 4096) {                                 // 偏移仍不对时按 u16 计数兜底
                        AppLog.w("GPhoto2", "R8探针 DeviceInfo count=$cnt 不合理 → 按 u16 重解析")
                        p -= 4
                        cnt = u16().toLong()
                    }
                    val ops = ArrayList<Int>(cnt.toInt().coerceIn(0, 512))
                    repeat(cnt.toInt().coerceAtMost(512)) { if (p + 2 <= di.size) ops.add(u16()) }
                    AppLog.i("GPhoto2", "R8探针 DeviceInfo 操作码总数=$cnt 解析到=${ops.size} " +
                        "含9445=${ops.contains(0x9445)} 含9446=${ops.contains(0x9446)} 含9447=${ops.contains(0x9447)}")
                    val nikon9 = ops.filter { it in 0x9400..0x94FF }.map { "0x%04x".format(it) }
                    AppLog.i("GPhoto2", "R8探针 DeviceInfo 0x94xx 支持: " +
                        if (nikon9.isEmpty()) "无" else nikon9.joinToString(" "))
                    val nikon92 = ops.filter { it in 0x9200..0x92FF }.map { "0x%04x".format(it) }
                    AppLog.i("GPhoto2", "R8探针 DeviceInfo 0x92xx 支持: " +
                        if (nikon92.isEmpty()) "无" else nikon92.joinToString(" "))
                } else {
                    AppLog.i("GPhoto2", "R8探针 DeviceInfo 读取失败 rc=0x%04x len=%d"
                        .format(rcI and 0xFFFF, di.size))
                }

                // ---- 阶段 0c：SupportedOperations 里 0x9445/46/47 不存在，但 0x9455~0x945a 在 ----
                // 怀疑影控台把 opcode 记错一位（0x9445 vs 0x9455）。无参调用是安全的：
                // 需要参数的 opcode 会回 0x2006（Parameter Not Supported）而不会真的执行；
                // 只有回 0x2001 才是"真的执行了"，此时立刻停手。
                for (op in 0x9455..0x945A) {
                    val (rc, d, tr) = synchronized(camMutex) { rawOpAny(op) }
                    AppLog.i("GPhoto2", "R8探针 候选 0x%04x rc=0x%04x tr=%d len=%d hex=%s"
                        .format(op, rc and 0xFFFF, tr, d.size, probeHex(d, 48)))
                    if (rc != 0x2005 && rc != 0x2006) {
                        AppLog.w("GPhoto2", "R8探针 候选 0x%04x 返回 0x%04x（非 2005/2006）→ 可能已执行，停止扫描"
                            .format(op, rc and 0xFFFF))
                        break
                    }
                    Thread.sleep(250)
                }

                // ---- 阶段 A：0x9447 只查（按 ptp_operations 的 evidence「GetOpenCaptureInfo before」）----
                repeat(2) { i ->
                    val (rc, d, tr) = synchronized(camMutex) { rawOpAny(0x9447) }
                    AppLog.i("GPhoto2", "R8探针 9447#$i rc=0x%04x tr=%d len=%d hex=%s"
                        .format(rc and 0xFFFF, tr, d.size, probeHex(d)))
                    if (d.size >= 4) AppLog.i("GPhoto2", "R8探针 9447#$i u32 " + probeU32(d))
                    Thread.sleep(300)
                }

                // ---- 阶段 B：0x9445 试参（参数个数/含义全未知，按最常见形态逐组试）----
                val cands = listOf(
                    intArrayOf(),                                        // 0 参
                    intArrayOf(0), intArrayOf(1), intArrayOf(2), intArrayOf(3),   // 1 参：模式枚举猜测
                    intArrayOf(0, 0), intArrayOf(1, 0), intArrayOf(0, 1)  // 2 参：模式 + 参数
                )
                var hit: IntArray? = null
                for (c in cands) {
                    val (rc, d, tr) = synchronized(camMutex) { rawOpAny(0x9445, c) }
                    val tag = if (c.isEmpty()) "[]" else c.joinToString(",", "[", "]")
                    AppLog.i("GPhoto2", "R8探针 9445$tag rc=0x%04x tr=%d len=%d hex=%s"
                        .format(rc and 0xFFFF, tr, d.size, probeHex(d)))
                    if (rc == 0x2001) { hit = c; break }
                    Thread.sleep(400)
                }

                if (hit != null) {
                    AppLog.i("GPhoto2", "R8探针 9445 命中参数 " + hit.joinToString(",", "[", "]"))
                    Thread.sleep(400)
                    val (rc1, d1, _) = synchronized(camMutex) { rawOpAny(0x9447) }
                    AppLog.i("GPhoto2", "R8探针 开启后 9447 rc=0x%04x len=%d hex=%s"
                        .format(rc1 and 0xFFFF, d1.size, probeHex(d1)))
                    if (d1.size >= 4) AppLog.i("GPhoto2", "R8探针 开启后 9447 u32 " + probeU32(d1))
                    // 立刻退出——不能把机身留在特殊拍摄态
                    val (rc2, _, _) = synchronized(camMutex) { rawOpAny(0x9446) }
                    AppLog.i("GPhoto2", "R8探针 9446 终止 rc=0x%04x".format(rc2 and 0xFFFF))
                    Thread.sleep(800)
                    val (rc3, d3, _) = synchronized(camMutex) { rawOpAny(0x9447) }
                    AppLog.i("GPhoto2", "R8探针 终止后 9447 rc=0x%04x len=%d hex=%s"
                        .format(rc3 and 0xFFFF, d3.size, probeHex(d3)))
                    if (d3.size >= 4) AppLog.i("GPhoto2", "R8探针 终止后 9447 u32 " + probeU32(d3))
                } else {
                    AppLog.i("GPhoto2", "R8探针 9445 全部 8 组参数均未成功")
                    // 顺手取 0x9446 的基线返回码（未开启时它该返回什么，是判断"是否处于特殊拍摄态"的对照组）
                    val (rc, _, _) = synchronized(camMutex) { rawOpAny(0x9446) }
                    AppLog.i("GPhoto2", "R8探针 9446 基线 rc=0x%04x".format(rc and 0xFFFF))
                }

                // ---- 还原被改动的属性 ----
                Thread.sleep(300)
                for (p in backup) {
                    val old = before[p] ?: continue
                    synchronized(camMutex) {
                        var now: Long? = null
                        readPropRaw(p)?.let { d ->
                            val dt = descCache[p]?.dt ?: 4
                            if (d.size >= dtSize(dt)) now = numAt(d, 0, dt)
                        }
                        val cur = now
                        if (cur != null && cur != old) {
                            val dt = descCache[p]?.dt ?: 4
                            val rc = writePropVerified(p, encodeNum(old, dt)) { it.size >= dtSize(dt) && numAt(it, 0, dt) == old }
                            AppLog.i("GPhoto2", "R8探针 还原 0x%04x: %s→%s rc=0x%04x"
                                .format(p, cur, old, rc and 0xFFFF))
                        }
                    }
                }
                AppLog.i("GPhoto2", "R8探针完成")
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "R8探针异常: ${t.message}")
            } finally {
                probeOpenShootBusy = false
            }
        }.apply { isDaemon = true; name = "openshoot-probe"; start() }
    }

    /** 属性普查（诊断，2026-10-19）：一次性把候选属性的 desc 全扫一遍并打日志，
     *  用来回答"这台机身到底支持哪些参数、哪些可写、枚举多少档"。
     *  入口：`adb shell am start -n com.shinemeow.app/.MainActivity --ez census true`
     *  （走 onNewIntent，不影响正常连接/取景；不要在连接路径里自动跑，几十个事务会卡首帧） */
    fun runPropCensus() {
        if (!connected) { AppLog.w("GPhoto2", "普查跳过：未连接"); return }
        Thread {
            val t0 = System.currentTimeMillis()
            // 339 个属性（影控台 ptp_properties 全表；由脚本生成，勿手改）
            val cand = intArrayOf(
                0x5001, 0x5003, 0x5004, 0x5005, 0x5007, 0x5008, 0x500A, 0x500B, 0x500C, 0x500D, 0x500E, 0x500F,
                0x5010, 0x5011, 0x5013, 0x5018, 0x501C, 0x501E, 0x501F, 0xD016, 0xD017, 0xD018, 0xD019, 0xD01A,
                0xD01B, 0xD01C, 0xD01D, 0xD01E, 0xD01F, 0xD021, 0xD022, 0xD023, 0xD024, 0xD026, 0xD027, 0xD028,
                0xD029, 0xD02F, 0xD030, 0xD032, 0xD034, 0xD038, 0xD039, 0xD03A, 0xD03B, 0xD03C, 0xD03D, 0xD041,
                0xD042, 0xD043, 0xD044, 0xD046, 0xD047, 0xD048, 0xD049, 0xD04F, 0xD053, 0xD054, 0xD055, 0xD056,
                0xD059, 0xD05A, 0xD05B, 0xD05C, 0xD05D, 0xD060, 0xD061, 0xD068, 0xD069, 0xD06A, 0xD06B, 0xD06C,
                0xD070, 0xD072, 0xD073, 0xD074, 0xD075, 0xD078, 0xD079, 0xD07A, 0xD08A, 0xD08D, 0xD08F, 0xD090,
                0xD091, 0xD092, 0xD093, 0xD09F, 0xD0A0, 0xD0A2, 0xD0A3, 0xD0A7, 0xD0A8, 0xD0AA, 0xD0AC, 0xD0AD,
                0xD0AE, 0xD0AF, 0xD0B4, 0xD0B5, 0xD0B6, 0xD0B7, 0xD0BA, 0xD0BC, 0xD0C0, 0xD0C1, 0xD0C2, 0xD0C3,
                0xD0C4, 0xD0C5, 0xD0C6, 0xD0C7, 0xD0CD, 0xD0E0, 0xD0E1, 0xD0E2, 0xD0E3, 0xD0E4, 0xD0E5, 0xD0E6,
                0xD0E7, 0xD0F6, 0xD0F7, 0xD0F8, 0xD0FC, 0xD100, 0xD102, 0xD104, 0xD105, 0xD106, 0xD109, 0xD10C,
                0xD112, 0xD113, 0xD118, 0xD119, 0xD121, 0xD122, 0xD124, 0xD125, 0xD126, 0xD12D, 0xD12E, 0xD12F,
                0xD130, 0xD132, 0xD133, 0xD138, 0xD141, 0xD148, 0xD14E, 0xD14F, 0xD150, 0xD152, 0xD153, 0xD154,
                0xD155, 0xD156, 0xD158, 0xD159, 0xD15A, 0xD15B, 0xD15C, 0xD15E, 0xD164, 0xD16A, 0xD16E, 0xD17A,
                0xD17B, 0xD17C, 0xD17D, 0xD17E, 0xD180, 0xD183, 0xD197, 0xD199, 0xD19D, 0xD19E, 0xD1A4, 0xD1A6,
                0xD1A9, 0xD1AA, 0xD1AB, 0xD1AC, 0xD1AD, 0xD1AF, 0xD1B0, 0xD1B1, 0xD1B2, 0xD1B3, 0xD1B4, 0xD1B7,
                0xD1B8, 0xD1B9, 0xD1BA, 0xD1BB, 0xD1BC, 0xD1BD, 0xD1C5, 0xD1DE, 0xD1DF, 0xD1ED, 0xD1F1, 0xD1F2,
                0xD1F4, 0xD1F8, 0xD1F9, 0xD1FA, 0xD1FB, 0xD1FC, 0xD1FD, 0xD1FE, 0xD200, 0xD20D, 0xD20E, 0xD20F,
                0xD211, 0xD212, 0xD213, 0xD214, 0xD215, 0xD216, 0xD217, 0xD218, 0xD21A, 0xD21B, 0xD21C, 0xD21D,
                0xD21E, 0xD21F, 0xD220, 0xD221, 0xD222, 0xD223, 0xD224, 0xD225, 0xD226, 0xD227, 0xD228, 0xD229,
                0xD22A, 0xD22B, 0xD22C, 0xD22D, 0xD22E, 0xD22F, 0xD230, 0xD231, 0xD232, 0xD233, 0xD234, 0xD236,
                0xD237, 0xD239, 0xD23A, 0xD23B, 0xD23C, 0xD23D, 0xD23E, 0xD23F, 0xD303, 0xD314, 0xD406, 0x1D000,
                0x1D001, 0x1D002, 0x1D004, 0x1D005, 0x1D006, 0x1D007, 0x1D008, 0x1D009, 0x1D00A, 0x1D00B, 0x1D00C, 0x1D00E,
                0x1D00F, 0x1D010, 0x1D011, 0x1D012, 0x1D014, 0x1D015, 0x1D016, 0x1D017, 0x1D018, 0x1D019, 0x1D01A, 0x1D01B,
                0x1D01C, 0x1D01D, 0x1D01E, 0x1D01F, 0x1D025, 0x1D026, 0x1D028, 0x1D029, 0x1D02A, 0x1D031, 0x1D032, 0x1D033,
                0x1D036, 0x1D03B, 0x1D03C, 0x1D03D, 0x1D03F, 0x1D041, 0x1D042, 0x1D043, 0x1D045, 0x1D046, 0x1D047, 0x1D048,
                0x1D049, 0x1D04A, 0x1D04B, 0x1D04C, 0x1D04D, 0x1D04E, 0x1D04F, 0x1D050, 0x1D051, 0x1D05F, 0x1D060, 0x1D062,
                0x1D063, 0x1D064, 0x1D065, 0x1D067, 0x1D068, 0x1D069, 0x1D070, 0x1D071, 0x1D072, 0x1D073, 0x1D074, 0x1D075,
                0x1D09D, 0x1D09E, 0x1D0A1,
            )
            var ok = 0
            try {
                synchronized(camMutex) {
                    for (p in cand) {
                        val raw = try {
                            usbSession?.getDevicePropDesc(p) ?: GPhoto2Bridge.nativePropDescNative(p)
                        } catch (t: Throwable) { null }
                        val d = raw?.let { parsePropDesc(it) }
                        if (raw == null) {
                            AppLog.i("GPhoto2", "普查 0x%04x 不支持".format(p))
                        } else if (d == null) {
                            // 有响应但结构不是标准 desc（字符串/数组等）——单独归类，别误报"不支持"
                            AppLog.i("GPhoto2", "普查 0x%04x 解析失败 raw=%d".format(p, raw.size))
                        } else {
                            ok++
                            AppLog.i("GPhoto2", "普查 0x%04x dt=%d rw=%s form=%d n=%d cur=%d min=%d max=%d step=%d".format(
                                p, d.dt, d.rw, d.form, d.values.size, d.cur, d.min, d.max, d.step))
                        }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "普查异常: ${t.message}")
            }
            AppLog.i("GPhoto2", "普查完成：${ok}/${cand.size} 支持，耗时 ${System.currentTimeMillis() - t0}ms")
        }.apply { isDaemon = true; name = "prop-census"; start() }
    }

    /** 诊断：扫任意属性码区间（desc + 枚举值全量），用于验证"某个属性码到底存不存在"。
     *  `adb shell am start -n com.shinemeow.app/.MainActivity --ei scanFrom 53546 --ei scanTo 53570`
     *  结果看 logcat「属性扫描」。不进连接路径，只在显式触发时跑。 */
    fun runPropScan(from: Int, to: Int) {
        if (!connected) { AppLog.w("GPhoto2", "属性扫描跳过：未连接"); return }
        Thread {
            val ch = if (usbSession != null) "usb" else "wifi"
            var ok = 0
            try {
                synchronized(camMutex) {
                    for (p in from..to) {
                        val raw = try {
                            usbSession?.getDevicePropDesc(p) ?: GPhoto2Bridge.nativePropDescNative(p)
                        } catch (t: Throwable) { null }
                        val d = raw?.let { parsePropDesc(it) }
                        if (raw == null) {
                            AppLog.i("GPhoto2", "属性扫描[$ch] 0x%04x 不支持".format(p))
                        } else if (d == null) {
                            AppLog.i("GPhoto2", "属性扫描[$ch] 0x%04x 解析失败 raw=%d".format(p, raw.size))
                        } else {
                            ok++
                            AppLog.i("GPhoto2", "属性扫描[$ch] 0x%04x dt=%d rw=%s form=%d n=%d cur=%d vals=%s".format(
                                p, d.dt, d.rw, d.form, d.values.size, d.cur,
                                d.values.take(24).joinToString(",")))
                        }
                    }
                }
            } catch (t: Throwable) { AppLog.w("GPhoto2", "属性扫描异常: ${t.message}") }
            AppLog.i("GPhoto2", "属性扫描完成[$ch]：$ok/${to - from + 1} 支持")
        }.apply { isDaemon = true; name = "prop-scan"; start() }
    }

    /* ==================== R15 视频探针（P0，2026-10-22） ==================== */

    @Volatile private var probeVideoBusy = false

    /** 待探的视频相关属性（普查口径的候选集 + 几个只读状态；desc 真机复核用） */
    private val VIDEO_PROBE_PROPS = intArrayOf(
        0xD0A0, 0xD0A2, 0xD0A3, 0xD0A7, 0xD0A8, 0xD0AA, 0xD0AC, 0xD0AD, 0xD0AE, 0xD0AF, 0xD0BC,
        0xD17C, 0xD17D, 0xD17E, 0xD197,
        0xD1A6, 0xD1A9, 0xD1AA, 0xD1AB, 0xD1AF,
        0xD1F8, 0xD1F9, 0xD1FA, 0xD1FC, 0xD1FD, 0xD1FE,
        0xD20F, 0xD211, 0xD214, 0xD21A, 0xD21C,
        0xD236, 0xD237, 0xD23A, 0xD23B, 0xD23C, 0xD23D, 0xD23E, 0xD23F,
        0x1D016, 0x1D018, 0x1D01A, 0x1D01B, 0x1D01F, 0x1D032,
        0x1D048, 0x1D049, 0x1D067, 0x1D068, 0x1D069, 0x1D070, 0x1D074, 0x1D075
    )

    /** 视频探针（**只读**，不改机身）：① `0x1001` 操作码表里有没有录像等 opcode；
     *  ② 视频参数 desc 全扫（可写性 / 枚举全值 / 当前值）；③ 当前档位 `0xD1A6`。
     *  `adb shell am start -n com.shinemeow.app/.MainActivity --ez videoprobe true`
     *  结果看 logcat「视频探针」。双通道各跑一次（Wi-Fi / USB）。 */
    fun runVideoProbe() {
        if (!connected) { AppLog.w("GPhoto2", "视频探针跳过：未连接"); return }
        if (demoMode.value) { AppLog.w("GPhoto2", "视频探针跳过：演示模式"); return }
        if (probeVideoBusy) { AppLog.w("GPhoto2", "视频探针已在运行，忽略重复触发"); return }
        probeVideoBusy = true
        Thread {
            val ch = if (usbSession != null) "usb" else "wifi"
            val t0 = System.currentTimeMillis()
            AppLog.i("GPhoto2", "视频探针开始 通道=$ch")
            try {
                // ① 能力表：录像/远控模式相关 opcode 是否在 SupportedOperations
                val (rcI, di, _) = synchronized(camMutex) { rawOpAny(0x1001) }
                if (rcI == 0x2001 && di.size > 16) {
                    var p = 0
                    fun u8(): Int = if (p < di.size) (di[p++].toInt() and 0xFF) else 0
                    fun u16(): Int = u8() or (u8() shl 8)
                    fun u32(): Long = u16().toLong() or (u16().toLong() shl 16)
                    fun skipStr() { val n = u8(); p += n * 2 }
                    u16()                                   // MTP StandardVersion
                    u32(); u16()                            // VendorExtensionID / Version
                    skipStr(); u16()                        // VendorExtensionDesc / FunctionalMode
                    var opCnt = u32()
                    if (opCnt > 4096) { p -= 4; opCnt = u16().toLong() }
                    val ops = HashSet<Int>(opCnt.toInt().coerceIn(0, 512))
                    repeat(opCnt.toInt().coerceAtMost(512)) { if (p + 2 <= di.size) ops.add(u16()) }
                    val keys = intArrayOf(0x920A, 0x920B, 0x9435, 0x90C2, 0x100E, 0x9207, 0x920F, 0x9434, 0xD406)
                    AppLog.i("GPhoto2", "视频探针 操作码表(共${ops.size}): " +
                        keys.joinToString(" ") { "0x%04x=%s".format(it, ops.contains(it)) })
                } else {
                    AppLog.w("GPhoto2", "视频探针 DeviceInfo 读取失败 rc=0x%04x len=%d"
                        .format(rcI and 0xFFFF, di.size))
                }

                // ② 视频属性 desc（可写性 + 枚举全值 + 当前值）
                var ok = 0
                val writable = ArrayList<Int>()
                synchronized(camMutex) {
                    for (p in VIDEO_PROBE_PROPS) {
                        val raw = try {
                            usbSession?.getDevicePropDesc(p) ?: GPhoto2Bridge.nativePropDescNative(p)
                        } catch (t: Throwable) { null }
                        val d = raw?.let { parsePropDesc(it) }
                        when {
                            raw == null -> AppLog.i("GPhoto2", "视频探针 0x%04x 不支持".format(p))
                            d == null -> AppLog.i("GPhoto2", "视频探针 0x%04x 解析失败 raw=%d".format(p, raw.size))
                            else -> {
                                ok++
                                if (d.rw) writable.add(p)
                                AppLog.i("GPhoto2",
                                    "视频探针 0x%04x dt=%d rw=%s form=%d n=%d cur=%d min=%d max=%d vals=%s".format(
                                        p, d.dt, d.rw, d.form, d.values.size, d.cur, d.min, d.max,
                                        d.values.take(12).joinToString(",")))
                            }
                        }
                    }
                }
                AppLog.i("GPhoto2", "视频探针 汇总: 支持 $ok/${VIDEO_PROBE_PROPS.size}；可写 " +
                    (if (writable.isEmpty()) "无" else writable.joinToString(",") { "0x%04x".format(it) }))

                // ③ 当前档位（只读属性：0=照片档 1=视频档）
                val mv = try { synchronized(camMutex) { readPropRaw(0xD1A6) } } catch (_: Throwable) { null }
                val mode = mv?.takeIf { it.isNotEmpty() }?.get(0)?.toInt()?.and(0xFF)
                AppLog.i("GPhoto2", "视频探针 当前档位 0xD1A6=" +
                    when (mode) { null -> "读不到"; 0 -> "0(照片档)"; 1 -> "1(视频档)"; else -> "$mode(未知)" })
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "视频探针异常: ${t.message}")
            }
            AppLog.i("GPhoto2", "视频探针完成 耗时 ${System.currentTimeMillis() - t0}ms")
            probeVideoBusy = false
        }.apply { isDaemon = true; name = "video-probe"; start() }
    }

    /** 只读探针：USB 侧 0x9435 的参数形态矩阵（不录像、不改机身设置）。
     *  `--ez appmode true`，结果看 logcat「应用模式」。 */
    fun runAppModeProbe() {
        if (!connected) { AppLog.w("GPhoto2", "应用模式探针跳过：未连接"); return }
        Thread {
            val ch = if (usbSession != null) "usb" else "wifi"
            AppLog.i("GPhoto2", "应用模式探针开始 通道=$ch")
            try {
                fun op(code: Int, params: IntArray, tag: String) {
                    val (rc, d, _) = synchronized(camMutex) { rawOpAny(code, params) }
                    AppLog.i("GPhoto2", "应用模式 %s 0x%04x%s rc=0x%04x len=%d".format(
                        tag, code, params.joinToString(",", "[", "]"), rc and 0xFFFF, d.size))
                }
                op(0x9435, intArrayOf(), "空参")
                op(0x9435, intArrayOf(0), "参数0")
                op(0x9435, intArrayOf(1), "参数1")
                op(0x90C2, intArrayOf(0), "控制模式0")
                op(0x9435, intArrayOf(1), "控制0后参数1")
                op(0x90C2, intArrayOf(1), "控制模式1(还原)")
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "应用模式探针异常: ${t.message}")
            }
            AppLog.i("GPhoto2", "应用模式探针完成")
        }.apply { isDaemon = true; name = "appmode-probe"; start() }
    }

    /** 视频可调参数写入实测（**会改机身设置但立刻还原**）：逐项"试写相邻档 → 读回校验 → 还原原值"。
     *  三要素（快门/光圈/ISO）+ EV 优先，其后 WB/优化校准/D-Lighting/AF/减震等；
     *  结构性参数（0xD0A0 尺寸帧率 / 0xD0AF 文件格式）放最后，写完多等 1.5s 让取景重启。
     *  `--ez videowrite true`，结果看 logcat「视频写入」。 */
    fun runVideoWriteProbe() {
        if (!connected) { AppLog.w("GPhoto2", "视频写入跳过：未连接"); return }
        if (demoMode.value) { AppLog.w("GPhoto2", "视频写入跳过：演示模式"); return }
        if (probeVideoBusy) { AppLog.w("GPhoto2", "视频写入跳过：探针在跑"); return }
        probeVideoBusy = true
        Thread {
            val ch = if (usbSession != null) "usb" else "wifi"
            AppLog.i("GPhoto2", "视频写入开始 通道=$ch")
            var okN = 0; var failN = 0
            val order = intArrayOf(
                // 三要素 + EV
                0xD1A8, 0xD1A9, 0xD1AA, 0xD1AB,
                // AutoISO 链
                0xD0AD, 0xD0AE,
                // 色彩
                0xD23A, 0xD237, 0xD23B, 0xD23E, 0xD23F, 0xD236, 0xD0BC,
                // 对焦 / 减震
                0xD1F8, 0xD1FA, 0xD1F9, 0xD17C, 0xD17D, 0xD17E,
                // 测光 / 裁切
                0xD1AF, 0xD20F,
                // 音频 / 人像
                0x1D068, 0x1D070, 0x1D018, 0x1D01A,
                // 快门形态
                0x1D074, 0x1D075,
                // 结构性（最后，恢复慢）
                0xD0A0, 0xD0AF
            )
            var deadStreak = 0
            for (p in order) {
                val r = try { videoWriteTest(p) } catch (t: Throwable) {
                    AppLog.w("GPhoto2", "视频写入 0x%04x 异常: ${t.message}".format(p)); -1
                }
                when {
                    r > 0 -> { okN++; deadStreak = 0 }
                    r < 0 -> { failN++; deadStreak++ }
                    else -> failN++
                }
                if (deadStreak >= 3) {
                    AppLog.w("GPhoto2", "视频写入 连续 3 项 desc 失败，中止（会话可能已失效）")
                    break
                }
            }
            AppLog.i("GPhoto2", "视频写入完成：可写且已还原 $okN 项，失败/只读 $failN 项")
            probeVideoBusy = false
        }.apply { isDaemon = true; name = "video-write-probe"; start() }
    }

    /** 单项：desc → 选相邻档试写 → 读回校验 → 还原原值。
     *  返回 1=写入且还原都成功 / 0=只读或无测试值（跳过）/ -1=desc 失败（疑似会话失效）。 */
    private fun videoWriteTest(p: Int): Int {
        // ⚠️ desc 必须在 camMutex 内读：Wi-Fi 的 nativePropDescNative 走全局 transfer 会话，
        // 不持锁会与取景/事件线程撞帧，表现为 r=-3 rc=0 且每次卡 4s（2026-10-22 实测踩到）
        val raw = try {
            synchronized(camMutex) {
                usbSession?.getDevicePropDesc(p) ?: GPhoto2Bridge.nativePropDescNative(p)
            }
        } catch (_: Throwable) { null }
        val d = raw?.let { parsePropDesc(it) }
        if (d == null) {
            AppLog.i("GPhoto2", "视频写入 0x%04x desc 失败，跳过".format(p)); return -1
        }
        val vals = if (d.values.isEmpty()) "区间${d.min}~${d.max}/步${d.step}"
                   else d.values.joinToString(",")
        AppLog.i("GPhoto2", "视频写入 0x%04x dt=%d rw=%s form=%d cur=%d n=%d vals=%s".format(
            p, d.dt, d.rw, d.form, d.cur, d.values.size, vals))
        if (!d.rw) { AppLog.i("GPhoto2", "视频写入 0x%04x 只读，跳过".format(p)); return 0 }
        val test: Long? = when {
            d.values.size >= 2 -> {
                val i = d.values.indexOf(d.cur)
                d.values.getOrNull(i + 1) ?: d.values.getOrNull(i - 1)
                    ?: d.values.firstOrNull { it != d.cur }
            }
            d.max > d.min -> {
                val st = if (d.step > 0) d.step else (d.max - d.min)
                val up = d.cur + st
                if (up <= d.max) up else d.cur - st
            }
            else -> null
        }
        if (test == null || test == d.cur) {
            AppLog.i("GPhoto2", "视频写入 0x%04x 无可用测试值，跳过".format(p)); return 0
        }
        val tb = encodeNum(test, d.dt)
        val rc = try { synchronized(camMutex) { writePropBusyRetry(p, tb) } } catch (_: Throwable) { -1 }
        Thread.sleep(if (p == 0xD0A0 || p == 0xD0AF) 1500 else 120)
        val back = try { synchronized(camMutex) { readPropRaw(p) } } catch (_: Throwable) { null }
        val ok = back != null && back.size >= tb.size && back.copyOfRange(0, tb.size).contentEquals(tb)
        AppLog.i("GPhoto2", "视频写入 0x%04x 试写 %d rc=0x%04x 读回=%s %s".format(
            p, test, rc and 0xFFFF,
            back?.takeIf { it.size >= dtSize(d.dt) }?.let { numAt(it, 0, d.dt) } ?: -1L,
            if (ok) "一致" else "不一致"))
        // 还原
        val ob = encodeNum(d.cur, d.dt)
        val rb = try { synchronized(camMutex) { writePropBusyRetry(p, ob) } } catch (_: Throwable) { -1 }
        Thread.sleep(if (p == 0xD0A0 || p == 0xD0AF) 1500 else 120)
        val back2 = try { synchronized(camMutex) { readPropRaw(p) } } catch (_: Throwable) { null }
        val ok2 = back2 != null && back2.size >= ob.size && back2.copyOfRange(0, ob.size).contentEquals(ob)
        AppLog.i("GPhoto2", "视频写入 0x%04x 还原 %d rc=0x%04x %s".format(
            p, d.cur, rb and 0xFFFF,
            if (ok2) "成功" else "失败（读回=${back2?.takeIf { it.size >= dtSize(d.dt) }?.let { numAt(it, 0, d.dt) } ?: -1L}）"))
        return if (ok && ok2) 1 else 0
    }

    /** 录像实测（**会往相机卡写一个 3 秒短片**）：仅在视频档执行。
     *  `0x920A` 起录 → 3s → `0x920B` 停 → 刷新列表 + 句柄段直方图（P2 扩类型要用）。
     *  `--ez videorec true`，结果看 logcat「视频实测」。 */
    fun runVideoRecTest() {
        if (!connected) { AppLog.w("GPhoto2", "视频实测跳过：未连接"); return }
        if (demoMode.value) { AppLog.w("GPhoto2", "视频实测跳过：演示模式"); return }
        if (probeVideoBusy) { AppLog.w("GPhoto2", "视频实测跳过：探针在跑"); return }
        probeVideoBusy = true
        Thread {
            val ch = if (usbSession != null) "usb" else "wifi"
            try {
                val mv = synchronized(camMutex) { readPropRaw(0xD1A6) }
                val mode = mv?.takeIf { it.isNotEmpty() }?.get(0)?.toInt()?.and(0xFF)
                AppLog.i("GPhoto2", "视频实测 通道=$ch 档位 0xD1A6=$mode")
                if (mode != 1) {
                    AppLog.w("GPhoto2", "视频实测 跳过：相机不在视频档，请把机身拨到视频档后重跑")
                    probeVideoBusy = false
                    return@Thread
                }
                val before = photoRows.size
                // ① 录制禁止条件位图 0xD0A4（Z 传：bit14/0x4000 = 可远控录像）
                val prohib = try { synchronized(camMutex) { readPropRaw(0xD0A4) } } catch (_: Throwable) { null }
                val bits = prohib?.takeIf { it.size >= 4 }?.let {
                    (it[0].toLong() and 0xFF) or ((it[1].toLong() and 0xFF) shl 8) or
                        ((it[2].toLong() and 0xFF) shl 16) or ((it[3].toLong() and 0xFF) shl 24)
                }
                AppLog.i("GPhoto2", "视频实测 0xD0A4 禁止位图=" +
                    (bits?.let { "0x%08x".format(it) + if (it and 0x4000L != 0L) "（bit14=可远控）" else "（bit14未置位）" }
                        ?: "读不到"))
                if (bits != null && bits and 0x4000L == 0L) {
                    AppLog.w("GPhoto2", "视频实测 跳过：机身当前条件不允许远控录像")
                    probeVideoBusy = false
                    return@Thread
                }
                // ② 进入远控应用模式（Z 传 OZ：0x9435[1]，被拒则降级写 0xD1F0=1）
                //    USB 侧实测 0x9435 直接 0x200F(AccessDenied)，补一发 0x90C2 控制模式再试
                val (rcMode, _, _) = synchronized(camMutex) { rawOpAny(0x90C2, intArrayOf(1)) }
                AppLog.i("GPhoto2", "视频实测 0x90C2 控制模式 rc=0x%04x".format(rcMode and 0xFFFF))
                if (rcMode == 0x2001) Thread.sleep(300)
                val (rcApp, appData, _) = synchronized(camMutex) { rawOpAny(0x9435, intArrayOf(1)) }
                AppLog.i("GPhoto2", "视频实测 0x9435 应用模式 rc=0x%04x len=%d".format(rcApp and 0xFFFF, appData.size))
                if (rcApp != 0x2001) {
                    val w = try {
                        synchronized(camMutex) {
                            usbSession?.setDeviceProp(0xD1F0, byteArrayOf(1))
                                ?: GPhoto2Bridge.nativeSetPropNative(0xD1F0, byteArrayOf(1))
                        }
                    } catch (_: Throwable) { -1 }
                    AppLog.i("GPhoto2", "视频实测 降级写 0xD1F0=1 rc=0x%04x".format(w and 0xFFFF))
                    Thread.sleep(500)
                }
                val lvWasOn = lvActive.value
                if (!lvWasOn) {
                    val rc = synchronized(camMutex) {
                        usbSession?.startLiveView() ?: GPhoto2Bridge.nativeStartLiveViewNative()
                    }
                    AppLog.i("GPhoto2", "视频实测 补开取景 rc=0x%04x".format(rc and 0xFFFF))
                    if (rc == 0x2001) Thread.sleep(1500)
                }
                val rcStart = synchronized(camMutex) {
                    usbSession?.startMovie() ?: GPhoto2Bridge.nativeStartMovieNative()
                }
                AppLog.i("GPhoto2", "视频实测 0x920A 起录 rc=0x%04x".format(rcStart and 0xFFFF))
                if (rcStart != 0x2001) {
                    AppLog.w("GPhoto2", "视频实测 起录失败，未产生文件")
                } else {
                    Thread.sleep(3000)
                    val rcStop = synchronized(camMutex) {
                        usbSession?.endMovie() ?: GPhoto2Bridge.nativeEndMovieNative()
                    }
                    AppLog.i("GPhoto2", "视频实测 0x920B 停录 rc=0x%04x".format(rcStop and 0xFFFF))
                    Thread.sleep(2000)                       // 等写卡入表
                    val msg = listFiles()
                    AppLog.i("GPhoto2", "视频实测 列表 录像前=$before 张，刷新后=${photoRows.size} 张；$msg")
                    dumpHandleSegments()
                }
                if (!lvWasOn) {
                    synchronized(camMutex) {
                        usbSession?.endLiveView() ?: GPhoto2Bridge.nativeEndLiveViewNative()
                    }
                }
                // ③ 收尾：退出远控应用模式，把机身还给用户正常操作
                val (rcExit, _, _) = synchronized(camMutex) { rawOpAny(0x9435, intArrayOf(0)) }
                AppLog.i("GPhoto2", "视频实测 0x9435 退出应用模式 rc=0x%04x".format(rcExit and 0xFFFF))
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "视频实测异常: ${t.message}")
            }
            probeVideoBusy = false
        }.apply { isDaemon = true; name = "video-rec-test"; start() }
    }

    /** 句柄段直方图（诊断）：`0x1004` 存储 ID → `0x9434` 时间戳表 → 按句柄 bit16~23 统计。
     *  用途：确认视频文件（MOV/NEV）落在哪个位段——枚举目前只认 0x2a00(JPG)/0x0a00(NEF)。 */
    private fun hexHead(b: ByteArray, n: Int) =
        b.take(n).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** UTF-16LE 可打印串扫描（PTP 字符串都是 u8 长度 + UTF-16；调试 unknown 结构用） */
    private fun utf16Runs(b: ByteArray): String {
        val out = ArrayList<String>()
        var i = 0
        while (i + 1 < b.size && out.size < 6) {
            val c = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
            if (c in 0x20..0x7E) {
                val sb = StringBuilder()
                var j = i
                while (j + 1 < b.size) {
                    val cc = (b[j].toInt() and 0xFF) or ((b[j + 1].toInt() and 0xFF) shl 8)
                    if (cc !in 0x20..0x7E) break
                    sb.append(cc.toChar()); j += 2
                }
                if (sb.length >= 4) out.add(sb.toString())
                i = j
            } else i += 2
        }
        return if (out.isEmpty()) "无" else out.joinToString("|")
    }

    private fun dumpHandleSegments() {
        try {
            val (rc, d, _) = synchronized(camMutex) { rawOpAny(0x1004) }
            AppLog.i("GPhoto2", "视频实测 段统计 0x1004 rc=0x%04x len=%d raw=%s"
                .format(rc and 0xFFFF, d.size, hexHead(d, 24)))
            if (rc != 0x2001 || d.size < 4) {
                AppLog.w("GPhoto2", "视频实测 段统计 0x1004 失败")
                return
            }
            fun le32(b: ByteArray, o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or
                ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
            val n = le32(d, 0)
            AppLog.i("GPhoto2", "视频实测 段统计 存储数=$n")
            val hist = HashMap<Int, Int>()
            val others = ArrayList<String>()
            for (i in 0 until n.coerceIn(0, 8)) {
                val o = 4 + i * 4
                if (o + 3 >= d.size) break
                val sid = le32(d, o)
                val (r2, t2, _) = synchronized(camMutex) { rawOpAny(0x9434, intArrayOf(sid, 0, 0)) }
                val cnt = if (t2.size >= 8) le32(t2, 4) else -1
                AppLog.i("GPhoto2", "视频实测 段统计 sid=$sid rc=0x%04x len=%d cnt=%d raw=%s"
                    .format(r2 and 0xFFFF, t2.size, cnt, hexHead(t2, 24)))
                if (r2 != 0x2001 || t2.size < 8) continue
                for (k in 0 until cnt.coerceIn(0, 4096)) {
                    val q = 8 + k * 16
                    if (q + 4 > t2.size) break
                    val h = le32(t2, q)
                    val seg = (h ushr 24) and 0xFF          // 句柄高字节：0x2a=JPG 0x0a=NEF
                    hist[seg] = (hist[seg] ?: 0) + 1
                    if (seg != 0x2A && seg != 0x0A && others.size < 12)
                        others.add("0x%08x".format(h))
                }
            }
            AppLog.i("GPhoto2", "视频实测 句柄段直方图: " + (if (hist.isEmpty()) "空"
            else hist.entries.sortedByDescending { it.value }
                .joinToString(" ") { "0x%02x××%d".format(it.key, it.value) }))
            AppLog.i("GPhoto2", "视频实测 非 JPG/NEF 句柄样本(${others.size}): " +
                (if (others.isEmpty()) "无" else others.joinToString(" ")))
            // 取对象信息：确认视频文件名/扩展名，验证 0x1014 是否认得视频句柄（P2 依赖）
            for (s in others.take(4)) {
                val h = s.removePrefix("0x").toIntOrNull(16) ?: continue
                val info = try {
                    synchronized(camMutex) {
                        usbSession?.objectInfoLine(h) ?: GPhoto2Bridge.nativeObjectInfoNative(h)
                    }
                } catch (_: Throwable) { null }
                AppLog.i("GPhoto2", "视频实测 视频对象 $s → ${info ?: "无信息"}")
                // 0x1014 原始字节 + UTF-16 字符串扫描（现有解析器只认 .JPG/.NEF，会漏视频）
                try {
                    val (r4, d4, _) = synchronized(camMutex) { rawOpAny(0x1014, intArrayOf(h)) }
                    AppLog.i("GPhoto2", "视频实测 0x1014 $s rc=0x%04x len=%d 字符串=%s raw=%s".format(
                        r4 and 0xFFFF, d4.size, utf16Runs(d4), hexHead(d4, 64)))
                } catch (t: Throwable) {
                    AppLog.w("GPhoto2", "视频实测 0x1014 $s 异常: ${t.message}")
                }
                // 大小 + 头部 32B：确认能否读取视频对象（0x9421 大小 / 0x9431 偏移读）
                try {
                    val (sz, head) = synchronized(camMutex) {
                        val usb = usbSession
                        val sVal = usb?.objectSize(h) ?: GPhoto2Bridge.nativeObjectSizeNative(h)
                        val hVal = usb?.partialRead(h, 0L, 32) ?: GPhoto2Bridge.nativePreviewNative(h, 0L, 32)
                        sVal to hVal
                    }
                    AppLog.i("GPhoto2", "视频实测 大小 $s=${sz}B 头部=${hexHead(head ?: ByteArray(0), 32)}")
                    // 0x9421 GetObjectSize 原始调用（USB 侧 objectSize() 走 0x1014 会失败）
                    val (rs, ds, _) = synchronized(camMutex) { rawOpAny(0x9421, intArrayOf(h)) }
                    AppLog.i("GPhoto2", "视频实测 0x9421 $s rc=0x%04x len=%d raw=%s".format(
                        rs and 0xFFFF, ds.size, hexHead(ds, 16)))
                } catch (t: Throwable) {
                    AppLog.w("GPhoto2", "视频实测 大小/头部 $s 异常: ${t.message}")
                }
            }
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "视频实测 段统计异常: ${t.message}")
        }
    }

    /** 只读：dump 一次句柄段直方图（录像后确认 MOV 落在哪个位段用）。
     *  `--ez videodump true`，结果看 logcat「视频实测 段统计」。 */
    fun runVideoDump() {
        if (!connected) { AppLog.w("GPhoto2", "段统计跳过：未连接"); return }
        Thread {
            dumpHandleSegments()
        }.apply { isDaemon = true; name = "video-dump"; start() }
    }

    /** 诊断：按属性码写一个值（走与 UI 相同的 encode + 写后读回），用于还原被误改 / 验证写入。
     *  `adb shell am start -n com.shinemeow.app/.MainActivity --ei setProp 53353 --ei setVal 171`
     *  结果看 logcat「属性写入」。0xD069=53353（连拍最大张数）等属性排查时用。 */
    fun runPropWrite(prop: Int, value: Long) {
        if (!connected) { AppLog.w("GPhoto2", "属性写入跳过：未连接"); return }
        Thread {
            try {
                val dt = descCache[prop]?.dt ?: 2
                val (rc, back) = synchronized(camMutex) {
                    val wrc = writePropVerified(prop, encodeNum(value, dt)) {
                        it.size >= dtSize(dt) && numAt(it, 0, dt) == value
                    }
                    val rb = readPropRaw(prop)?.let { numAt(it, 0, dt) }
                    wrc to rb
                }
                AppLog.i("GPhoto2", "属性写入 0x%04x = %d rc=0x%04x 读回=%s".format(
                    prop, value, rc, back?.toString() ?: "null"))
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "属性写入异常 0x%04x: %s".format(prop, t.message))
            }
        }.apply { isDaemon = true; name = "prop-write"; start() }
    }

    /* ---------- R16 探针：相机校时（0x952A）与照片评分（0x9804）---------- */

    @Volatile private var probeToolboxBusy = false

    /** R16 探针（2026-10-21）：这两个 opcode 的资料只有一句"10 字节负载 / 写对象属性"，
     *  参数布局全靠实测。
     *  `adb shell am start -n com.shinemeow.app/.MainActivity --ez toolboxprobe true`
     *  结果看 logcat「R16探针」。
     *  ① 读 0x5011 DateTime 现值 + 描述（判断能不能直接写属性）
     *  ② 0x952A 依次试三种 10 字节布局，每写完读 0x5011 校验
     *  ③ 0x9804 试 [handle,rating] / [handle,prop,rating] 两种参数形态（挑最新一张，写完还原 0） */
    fun runToolboxProbe() {
        if (!connected) { AppLog.w("GPhoto2", "R16探针跳过：未连接"); return }
        if (demoMode.value) { AppLog.w("GPhoto2", "R16探针跳过：演示模式"); return }
        if (probeToolboxBusy) { AppLog.w("GPhoto2", "R16探针已在运行，忽略重复触发"); return }
        probeToolboxBusy = true
        Thread {
            // 等 am start 触发的前台体检跑完（抢总线会让体检 0x0000 失败并判死会话）
            Thread.sleep(8000)
            val ch = if (usbSession != null) "usb" else "wifi"
            AppLog.i("GPhoto2", "R16探针开始 通道=$ch")

            fun asciiOf(b: ByteArray?): String {
                if (b == null) return "null"
                val sb = StringBuilder()
                for (x in b) {
                    val c = x.toInt() and 0xFF
                    sb.append(if (c in 0x20..0x7E) c.toChar() else '.')
                }
                return sb.toString()
            }
            fun readDt(): String? = synchronized(camMutex) { readPropRaw(0x5011)?.let { asciiOf(it) } }
            fun nowParts(): IntArray {
                val c = java.util.Calendar.getInstance()
                return intArrayOf(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1,
                    c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.HOUR_OF_DAY),
                    c.get(java.util.Calendar.MINUTE), c.get(java.util.Calendar.SECOND))
            }
            fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
            fun dataOut(op: Int, params: IntArray, data: ByteArray): Int? =
                synchronized(camMutex) {
                    GPhoto2Bridge.nativeRawDataOutNative(op, params, data)?.let {
                        if (it.size >= 2) (it[0].toInt() and 0xFF) or ((it[1].toInt() and 0xFF) shl 8) else null
                    }
                }

            try {
                // ① 现值与描述
                AppLog.i("GPhoto2", "R16探针 0x5011 现值 = ${readDt()}")
                val desc = synchronized(camMutex) { GPhoto2Bridge.nativePropDescNative(0x5011) }
                AppLog.i("GPhoto2", "R16探针 0x5011 描述 ${probeHex(desc ?: ByteArray(0), 76)} " +
                    "ascii=${asciiOf(desc)}")
                val p = nowParts()
                AppLog.i("GPhoto2", "R16探针 本机时间 = ${p.joinToString("-")}")

                // ② 校时结论（2026-10-21 实测，Wi-Fi）：
                //    · 0x5011 DateTime 的 desc 第三字节 GetSet=**0x01 = Get Only（只读）**
                //      （PTP 标准里 0 才是可读写；之前按"rw"理解是错的）→ 写它返 0x201B
                //    · 0x952A UpdateClockData 三种 10 字节布局全部 rc=0x0000（传输失败）
                //      并且当场把 Wi-Fi 会话打挂（心跳 3 次失败 → 自动重连）
                //    · 想用 0x1001 的能力表核对也没法自证：MTP 结构的 OperationsSupported
                //      不是简单的 u16 对齐数组，粗扫连 0x1016（确定支持）都判 false，故不做此路
                AppLog.i("GPhoto2", "R16探针 校时：0x5011 只读、0x952A 写即挂会话 → Wi-Fi 侧不可行")

                // ③ 0x9804 评分：挑最新一张（对象列表最后一个）
                val (rcL, dL, _) = synchronized(camMutex) { rawOpAny(0x1007, intArrayOf(0x00020001, 0, 0)) }
                var lastHandle = -1
                if (rcL == 0x2001 && dL.size >= 8) {
                    val n = le32at(dL, 0).toInt().coerceAtMost(4096)
                    if (n > 0 && dL.size >= 4 + n * 4) lastHandle = le32at(dL, 4 + (n - 1) * 4).toInt()
                }
                AppLog.i("GPhoto2", "R16探针 0x9804 目标句柄=0x%08x（列表 ${rcL and 0xFFFF}）".format(lastHandle))
                if (lastHandle > 0) {
                    for (params in listOf(intArrayOf(lastHandle, 3), intArrayOf(lastHandle, 0x4003, 3),
                                          intArrayOf(lastHandle, 0xD0D0, 3))) {
                        val (rc, d, r) = synchronized(camMutex) { rawOpAny(0x9804, params) }
                        AppLog.i("GPhoto2", "R16探针 9804 params=${params.joinToString(",")} " +
                            "rc=0x%04x r=%d len=%d hex=%s".format(rc and 0xFFFF, r, d.size, probeHex(d, 16)))
                    }
                    // 还原成 0 星（若上面哪次真写进去了）
                    val (rcR, _, _) = synchronized(camMutex) { rawOpAny(0x9804, intArrayOf(lastHandle, 0)) }
                    AppLog.i("GPhoto2", "R16探针 9804 还原 0 星 rc=0x%04x".format(rcR and 0xFFFF))
                }
                AppLog.i("GPhoto2", "R16探针完成")
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "R16探针异常: ${t.message}")
            } finally {
                probeToolboxBusy = false
            }
        }.apply { isDaemon = true; name = "toolbox-probe"; start() }
    }

    /* ---------- P2 调查：事件驱动可行性（相机到底推不推属性变更事件） ---------- */

    @Volatile private var probeEventBusy = false

    /** 事件探针（2026-10-21，回答"30s 轮询能不能换成事件驱动"）：
     *  `adb shell am start -n com.shinemeow.app/.MainActivity --ez eventprobe true`
     *  - ① 解析 `0x1001` 的 **EventsSupported**（相机自报支持哪些事件）+ 操作码表里有没有
     *    `0x943D RegisterDevicePropGroup`（影控台资料称注册后由相机批量推属性值）
     *  - ② 60 秒内把**全部**事件码打出来（含以前白名单丢掉的），统计每码出现次数
     *  - ⚠️ 探针只读事件，不改机身；期间请**手动**转拨盘 / 改 ISO / 切曝光模式，
     *    否则相机没有变化可推，看到的只会是空事件（那是"没变化"，不是"不支持"）
     *  结果看 logcat 标签 `事件探针`（原生侧另有一行 `ev:`）。 */
    fun runEventProbe() {
        if (!connected) { AppLog.w("GPhoto2", "事件探针跳过：未连接"); return }
        if (demoMode.value) { AppLog.w("GPhoto2", "事件探针跳过：演示模式"); return }
        if (probeEventBusy) { AppLog.w("GPhoto2", "事件探针已在运行，忽略重复触发"); return }
        probeEventBusy = true
        Thread {
            Thread.sleep(8000)      // 等 am start 触发的前台体检跑完（§9#42）
            val ch = if (usbSession != null) "usb" else "wifi"
            AppLog.i("GPhoto2", "事件探针开始 通道=$ch 时长=60s（请现在开始改变机身参数）")
            try {
                // ① 相机自报的能力表
                val (rcI, di, _) = synchronized(camMutex) { rawOpAny(0x1001) }
                if (rcI == 0x2001 && di.size > 16) {
                    var p = 0
                    fun u8(): Int = if (p < di.size) (di[p++].toInt() and 0xFF) else 0
                    fun u16(): Int = u8() or (u8() shl 8)
                    fun u32(): Long = u16().toLong() or (u16().toLong() shl 16)
                    fun skipStr() { val n = u8(); p += n * 2 }
                    u16()                                   // MTP StandardVersion
                    u32(); u16()                            // VendorExtensionID / Version
                    skipStr(); u16()                        // VendorExtensionDesc / FunctionalMode
                    var opCnt = u32()
                    if (opCnt > 4096) { p -= 4; opCnt = u16().toLong() }   // 偏移兜底
                    val ops = ArrayList<Int>(opCnt.toInt().coerceIn(0, 512))
                    repeat(opCnt.toInt().coerceAtMost(512)) { if (p + 2 <= di.size) ops.add(u16()) }
                    var evCnt = u32()
                    if (evCnt > 4096) { p -= 4; evCnt = u16().toLong() }
                    val evs = ArrayList<Int>(evCnt.toInt().coerceIn(0, 512))
                    repeat(evCnt.toInt().coerceAtMost(512)) { if (p + 2 <= di.size) evs.add(u16()) }
                    val evStr = evs.joinToString(" ") { "0x%04x".format(it) }.ifEmpty { "无" }
                    AppLog.i("GPhoto2", "事件探针 事件表 共${evs.size}项: $evStr")
                    AppLog.i("GPhoto2", "事件探针 关键判断: 0x4006(DevicePropChanged)=${evs.contains(0x4006)} " +
                        "0xC101(对象)=${evs.contains(0xC101)} 0x4002(对象)=${evs.contains(0x4002)} " +
                        "0xC103=${evs.contains(0xC103)} 0xC104=${evs.contains(0xC104)}")
                    AppLog.i("GPhoto2", "事件探针 注册类操作: 0x943D(RegisterDevicePropGroup)=${ops.contains(0x943D)} " +
                        "0x943E=${ops.contains(0x943E)} 0x943F=${ops.contains(0x943F)} " +
                        "总操作码=${ops.size}")
                } else {
                    AppLog.w("GPhoto2", "事件探针 DeviceInfo 读取失败 rc=0x%04x len=%d"
                        .format(rcI and 0xFFFF, di.size))
                }

                // ② 60s 收集全部事件码
                val counts = LinkedHashMap<Int, Int>()
                var total = 0
                val t0 = System.currentTimeMillis()
                while (System.currentTimeMillis() - t0 < 60_000L) {
                    val list: List<Pair<Int, Int>> = if (usbSession != null) {
                        // USB：事件走 Interrupt-IN，只有本探针在收，得自己轮询
                        synchronized(camMutex) { usbSession?.getEvents() } ?: emptyList()
                    } else {
                        // Wi-Fi：0x941c 保活每 850ms 已经在收，C 层台账里全都有
                        synchronized(camMutex) { GPhoto2Bridge.nativeEventLogNative() }?.let { arr ->
                            (0 until arr.size / 2).map { arr[it * 2] to arr[it * 2 + 1] }
                        } ?: emptyList()
                    }
                    for ((c, pv) in list) {
                        counts[c] = (counts[c] ?: 0) + 1
                        total++
                        AppLog.i("GPhoto2", "事件探针 0x%04x p=%d(0x%08x)".format(c, pv, pv))
                    }
                    try { Thread.sleep(500) } catch (_: InterruptedException) { break }
                }
                AppLog.i("GPhoto2", "事件探针结束：共 $total 条；按码统计 " +
                    (if (counts.isEmpty()) "无（60s 内没有任何事件）"
                     else counts.entries.joinToString(" ") { "0x%04x×%d".format(it.key, it.value) }))
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "事件探针异常: ${t.message}")
            } finally {
                probeEventBusy = false
            }
        }.apply { isDaemon = true; name = "event-probe"; start() }
    }

    /** 批量查询参数能力（按通道记忆降级：该通道空结果一轮后不再重复，换通道自动重试）     *  演示模式：直接装载假能力表（Z6 II 口径），paramsVersion 照常自增驱动 UI 重建。 */
    fun queryPropDesc() {
        if (demoMode.value) {
            descCache = demoDescCache()
            mainHandler.post { paramsVersion.value++ }
            return
        }
        Thread { queryPropDescCore() }.start()
    }

    /** 能力表查询（同步执行，调用方保证不在主线程） */
    private fun queryPropDescCore() {
        if (demoMode.value) return
        val ch = if (usbSession != null) "usb" else "wifi"
        if (descDeadChannel == ch || !connected) return
        if (descLoadedFor == ch && descCache.isNotEmpty()) return   // 本通道已查过，能力表不会变
        var capPropsUsed: IntArray = IntArray(0)   // 供收尾的 caps.summary 用（原数组在 synchronized 内）
        run {
            val m = HashMap<Int, PropDesc>()
            try {
                synchronized(camMutex) {
                    val capProps = intArrayOf(0x500F, 0x5007, 0x5005, 0xD061, 0x5010, 0xD05D,
                        0x500B, 0xD200, 0x5013, 0xD054, 0xD183,
                        // R9.1 P0：图像品质 / 裁切区域 / 减震 / 动态 D-Lighting /
                        //          AutoISO 最慢快门 / 连拍张数 / 低速连拍帧率
                        0x5004, 0xD030, 0xD138, 0xD14E, 0xD164, 0xD069, 0xD068,
                        // R9.2 P1：HDR 三件套 / 包围曝光三件套 / 降噪二 / 镜头校正三 / 防闪烁 /
                        //          电子前帘 / 静音拍摄 / AF 主体记忆 / 低光照 AF / 峰值对焦 /
                        //          取景压缩 / 取景尺寸 / 设置应用到取景画布
                        0xD130, 0xD132, 0xD133, 0xD0C0, 0xD0C1, 0xD0C2,
                        0xD070, 0xD06B, 0xD0F7, 0xD0F8, 0xD0BA, 0xD0B7,
                        0xD20D, 0xD1AD, 0xD046, 0xD17A, 0xD1B9,
                        0xD1BC, 0xD1AC, 0xD17B,
                        // 0xD131 HDR 曝光差异 / 0xD078 包围类型（2026-10-20 扫出，真机 rw=true）
                        0xD131, 0xD078)
                    capPropsUsed = capProps
                    for (p in capProps) {
                        val raw = try {
                            usbSession?.getDevicePropDesc(p) ?: GPhoto2Bridge.nativePropDescNative(p)
                        } catch (t: Throwable) { null }
                        raw?.let { parsePropDesc(it)?.let { d -> m[p] = d } }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "能力查询异常: ${t.message}")
            }
            descCache = m
            if (m.isEmpty()) descDeadChannel = ch else { descDeadChannel = null; descLoadedFor = ch }
            mainHandler.post { paramsVersion.value++ }
            AppLog.i("GPhoto2", "能力查询[$ch] " + m.entries.joinToString(" ") {
                "0x%04x(dt=%d,rw=%s,n=%d)".format(it.key, it.value.dt, it.value.rw, it.value.values.size)
            }.ifEmpty { "不可用 → 硬编码阶梯" })
            // 跨机型适配的关键一行：这台相机**不支持**哪些属性（换机型第一眼就看它）
            run {
                val missing = capPropsUsed.filter { it !in m }
                AppLog.event(
                    "PARAM", "caps.summary",
                    "channel" to ch,
                    "requested" to capPropsUsed.size,
                    "ok" to m.size,
                    "rw" to m.count { it.value.rw },
                    "enumProps" to m.count { it.value.values.isNotEmpty() },
                    "missing" to if (missing.isEmpty()) "无" else
                        missing.joinToString(",") { "0x%04x".format(it) }
                )
            }
            // 取证：枚举值全量打印（相机实际枚举与 CSV 表有出入时靠这行定位——
            // Z6 II Wi-Fi 实测 0xD200 n=37（CSV 31）、0x5013 n=5（CSV 10））
            m[0xD183]?.let { d ->
                AppLog.i("GPhoto2", "枚举值 0xd183: ${d.values.joinToString(",")}")
            }
            // R9.1：P0 七项 + R9 四项统一打 form/min/max/step/cur/枚举（区间型靠 min/max 建候选表）
            // R9.2：P1 二十项同样打明细（0xD20D/0xD17A 的 CSV 没有名字，实机枚举是唯一依据）
            for (p in intArrayOf(0x5004, 0xD030, 0xD138, 0xD14E, 0xD164, 0xD069, 0xD068,
                0x500B, 0xD200, 0x5013, 0xD054, 0xD183,
                0xD130, 0xD132, 0xD133, 0xD0C0, 0xD0C1, 0xD0C2,
                0xD070, 0xD06B, 0xD0F7, 0xD0F8, 0xD0BA, 0xD0B7,
                0xD20D, 0xD1AD, 0xD046, 0xD17A, 0xD1B9,
                0xD1BC, 0xD1AC, 0xD17B, 0xD131, 0xD078)) m[p]?.let { d ->
                AppLog.i("GPhoto2", "参数明细 0x%04x dt=%d form=%d cur=%d min=%d max=%d step=%d n=%d vals=%s".format(
                    p, d.dt, d.form, d.cur, d.min, d.max, d.step, d.values.size,
                    if (d.values.size > 60) d.values.take(60).joinToString(",") { "0x%04x".format(it) } + ",…"
                    else d.values.joinToString(",") { "0x%04x".format(it) }))
            }
        }
    }

    /** 读快门（ZENCHE 照片链 {0xd100, 0x500d}），返回 秒值 to 命中属性。
     *  加合理性校验：0xd100 解析出 sec ∉ (0,60] 视为编码误读（Z6 II 实测出现过
     *  num=0 / 编码方向存疑），自动落到 0x500d；原始值全量打日志供取证。 */
    private fun readShutterSec(): Pair<Double, Int>? {
        readPropRaw(0xD100)?.let { if (it.size >= 4) {
            val v = le32(it)
            val num = (v ushr 16) and 0xFFFF; val den = v and 0xFFFF
            AppLog.i("GPhoto2", "shutter 0xd100 raw=0x%08x num=%d den=%d".format(v, num, den))
            if (den != 0L && num != 0L) {
                val sec = num.toDouble() / den
                if (sec in 0.0001..60.0) return sec to 0xD100
            }
        } }
        readPropRaw(0x500D)?.let { if (it.size >= 4) {
            val v = le32(it)
            AppLog.i("GPhoto2", "shutter 0x500d raw=0x%08x (%d)".format(v, v))
            if (v in 1..600000) return (v / 10000.0) to 0x500D
        } }
        return null
    }

    /** 后台刷新三参数 + 状态三件套（连接后/面板展开/2s 轮询调用；单属性失败不阻断其余）
     *  演示模式同样走全链路（readPropRaw 返回假属性值）→ paramsSupported=true。 */
    fun refreshCamParams() {
        if (!connected) return
        Thread { refreshCamParamsCore() }.start()
    }

    /** 曝光三项 + 状态三件套（同步执行，调用方保证不在主线程） */
    private fun refreshCamParamsCore() {
        if (!connected) return
        run {
            var iso: Int? = null; var ap: Int? = null; var sh: Double? = null
            var bat: Int? = null; var em: Int? = null; var fm: Long? = null; var wb: Long? = null; var ec: Int? = null
            try {
                synchronized(camMutex) {
                    readPropRaw(0x500F)?.let { if (it.size >= 2) iso = le16(it) }
                    readPropRaw(0x5007)?.let { if (it.size >= 2) ap = le16(it) }
                    readShutterSec()?.let { sh = it.first; shutterProp = it.second }
                    // 状态三件套 + WB/EV 当前值（同一把锁顺带读，省线程开销）
                    readPropRaw(0x5001)?.firstOrNull()?.let { bat = it.toInt() and 0xFF }
                    readPropRaw(0x500E)?.let { d -> em = if (d.size >= 2) le16(d) else (d[0].toInt() and 0xFF) }
                    readPropRaw(0xD061)?.let { d -> if (d.isNotEmpty()) fm = numAt(d, 0, descCache[0xD061]?.dt ?: 2) }
                    readPropRaw(0x5005)?.let { d -> if (d.isNotEmpty()) wb = numAt(d, 0, descCache[0x5005]?.dt ?: 4) }
                    readPropRaw(0x5010)?.let { d -> if (d.size >= dtSize(descCache[0x5010]?.dt ?: 3)) ec = numAt(d, 0, descCache[0x5010]?.dt ?: 3).toInt() }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "参数读取异常: ${t.message}")
            }
            val any = iso != null || ap != null || sh != null
            // 三个永远存在的属性全读空 = 通道已死（现象：界面还"连着"，数值全停在旧值/占位值，
            // 用户看到的就是"Wi-Fi 连接卡住"）。连 3 轮（≈6s）才判，避免拍摄/切档瞬时抖动误杀。
            if (!any) {
                if (++paramsNullStreak >= 3 && connected) {
                    AppLog.w("GPhoto2", "参数连续 $paramsNullStreak 轮全空 → 判定会话已死")
                    markSessionLost("相机无响应")
                }
            } else paramsNullStreak = 0
            mainHandler.post {
                paramsSupported.value = any
                iso?.let { paramIso.value = it }
                ap?.let { paramAperture.value = it }
                sh?.let { paramShutter.value = it }
                bat?.let { batteryPct.value = it }
                em?.let { expMode.value = it }
                fm?.let { focusMode.value = it; syncPeakWithFocus() }
                wb?.let { wbValue.value = it }
                ec?.let { expComp.value = it }
            }
            AppLog.i("GPhoto2", "参数读取: iso=$iso aperture=$ap shutter=$sh bat=$bat expMode=$em focusMode=$fm wb=$wb ec=$ec")
        }
    }

    fun stepCamParam(which: Int, dir: Int) {
        if (!connected || shutterBusy.value || paramsReadOnly.value) return
        Thread {
            try {
                synchronized(camMutex) {
                    when (which) {
                        0 -> stepIso(dir)
                        // 光圈方向取反：UI「+」= 光圈开大 = f 值变小（数值越大光圈越小）
                        1 -> stepAperture(-dir)
                        2 -> stepShutter(dir)
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "参数步进异常: ${t.message}")
            }
        }.start()
    }

    /* ---------- 曝光模式能力（2026-10-20 用户定：按档位功能分项禁用，不是"非 M 全锁"）----------
     * 0x500E 只读：1=M 2=P 3=A 4=S 0x8010=AUTO（其余为场景/自定义档）
     *  M：光圈 + 快门 都可调
     *  A：只可调光圈（快门由相机算）
     *  S：只可调快门（光圈由相机算）
     *  P / AUTO / 场景：两个都不给调（App 未实现程序偏移）
     * 未读到曝光模式（null）时一律放行 —— 宁可按老行为让相机回错误码，也不要在没依据时误锁。 */

    /** 光圈是否可调（A / M 档） */
    fun apAdjustable(): Boolean {
        val em = expMode.value ?: return true
        return em == 1 || em == 3
    }

    /** 快门是否可调（S / M 档） */
    fun shAdjustable(): Boolean {
        val em = expMode.value ?: return true
        return em == 1 || em == 4
    }

    /** 光圈/快门被档位限制时的原因文案（kind：1=光圈 2=快门） */
    private fun exposureBlockReason(kind: Int): String? {
        val em = expMode.value ?: return null
        if (kind == 1 && apAdjustable()) return null
        if (kind == 2 && shAdjustable()) return null
        val knob = if (kind == 1) "光圈" else "快门"
        return when (em) {
            3 -> "A 档：快门由相机自动决定，切到 M/S 档才能调"      // 只有快门会走到这
            4 -> "S 档：光圈由相机自动决定，切到 M/A 档才能调"      // 只有光圈会走到这
            2 -> "P 档：光圈与快门由程序决定，切到 M/A/S 档才能调"
            else -> "${expModeLabel()} 档：$knob 由相机自动决定"
        }
    }

    private fun stepIso(dir: Int) {
        val ladder = isoLadder()
        val cur = readPropRaw(0x500F)?.let { if (it.size >= 2) le16(it) else null } ?: return
        val i = ladder.indexOf(cur).let { idx -> if (idx < 0) ladder.indexOfFirst { v -> v >= cur } else idx }
        val next = (i + dir).takeIf { it in ladder.indices } ?: return
        writeIsoValue(ladder[next])
    }

    private fun stepAperture(dir: Int) {
        exposureBlockReason(1)?.let { flashHint(it, 3000); return }
        val ladder = apLadder()
        val cur = readPropRaw(0x5007)?.let { if (it.size >= 2) le16(it) else null } ?: return
        val i = ladder.indexOf(cur).let { idx -> if (idx < 0) ladder.indexOfFirst { v -> v >= cur } else idx }
        val next = (i + dir).takeIf { it in ladder.indices } ?: return
        writeApertureValue(ladder[next])
    }

    private fun stepShutter(dir: Int) {
        exposureBlockReason(2)?.let { flashHint(it, 3000); return }
        val cur = readShutterSec()?.first ?: return
        val next = SHUTTER_LADDER[(nearestShutterIdx(cur) + dir).takeIf { it in SHUTTER_LADDER.indices } ?: return]
        writeShutterStep(next)
    }

    /** 快门秒值 → 阶梯最近挡索引（相对误差最小；相机值不在阶梯上时也能落到正确方向） */
    private fun nearestShutterIdx(sec: Double): Int {
        var idx = 0; var best = Double.MAX_VALUE
        SHUTTER_LADDER.forEachIndexed { k, p ->
            val d = Math.abs(p.sec - sec) / Math.max(sec, 1e-9)
            if (d < best) { best = d; idx = k }
        }
        return idx
    }

    /* ---------- 挡位写值核心（步进与滚轮直接写共用）：写 + 读回验证 + 主线程更新 ---------- */

    /** 动态阶梯（T2 能力枚举优先，硬编码 Z6 II 实测为兜底） */
    private fun isoLadder(): List<Int> =
        descCache[0x500F]?.values?.takeIf { it.isNotEmpty() }?.map { it.toInt() } ?: ISO_LADDER.toList()
    private fun apLadder(): List<Int> =
        descCache[0x5007]?.values?.takeIf { it.isNotEmpty() }?.map { it.toInt() } ?: AP_LADDER.toList()

    private fun writeIsoValue(v: Int) {
        val rc = writePropVerified(0x500F, le16b(v)) { it.size >= 2 && le16(it) == v }
        if (rc == 0x2001) {
            val back = readPropRaw(0x500F)?.let { if (it.size >= 2) le16(it) else null } ?: v
            mainHandler.post { paramIso.value = back; paramHint.value = null }
            AppLog.i("GPhoto2", "ISO → 目标 $v 实际 $back")
        } else stepFailHint("ISO", rc)
    }

    private fun writeApertureValue(v: Int) {
        val rc = writePropVerified(0x5007, le16b(v)) { it.size >= 2 && le16(it) == v }
        if (rc == 0x2001) {
            val back = readPropRaw(0x5007)?.let { if (it.size >= 2) le16(it) else null } ?: v
            mainHandler.post { paramAperture.value = back; paramHint.value = null }
            AppLog.i("GPhoto2", "光圈 → 目标 f/${v / 100.0} 实际 f/${back / 100.0}")
        } else stepFailHint("光圈", rc)
    }

    private fun writeShutterStep(next: ShutterStep) {
        // 写：d100 = (num<<16)|den（小数挡分母 10，与相机上报风格一致）；
        // 非 OK 且非传输失败 → 回退 0x500d = sec×10000（1.3″ 档 d100 编码被拒时兜底）
        val secMs = Math.round(next.sec * 10000.0)
        var rc = writePropBusyRetry(0xD100, le32b(((next.num.toLong() and 0xFFFF) shl 16) or (next.den.toLong() and 0xFFFF)))
        var used = 0xD100
        if (rc != 0x2001 && rc != -1 && rc != -2) {
            rc = writePropBusyRetry(0x500D, le32b(secMs))
            used = 0x500D
        }
        if (rc == 0x2001) {
            // 读回验证三档循环（T1）：sec 相对误差 <2% 视为生效
            var verified = false
            for (ms in intArrayOf(40, 90, 160)) {
                try { Thread.sleep(ms.toLong()) } catch (_: InterruptedException) { break }
                readShutterSec()?.let { if (Math.abs(it.first - next.sec) < next.sec * 0.02) { verified = true; return@let } }
                if (verified) break
            }
            if (!verified) AppLog.w("GPhoto2", "快门写后验证未命中（目标 ${next.label}，显示以读回为准）")
            val back = readShutterSec()            // 读回相机实际值（编码方向取证以它为准）
            val shown = back?.first ?: next.sec
            if (back != null) shutterProp = back.second
            mainHandler.post { paramShutter.value = shown; paramHint.value = null }
            AppLog.i("GPhoto2", "快门 → 目标 ${next.label} 实际 ${shown}s (写 0x%04x)".format(used))
        } else stepFailHint("快门", rc)
    }

    /* ---------- 滚轮直接写（参数条/滚轮弹窗用）----------
     * UI 序（index 0 = 最亮端，上滑=更亮=index 减）：
     *   ISO = 阶梯降序、快门 = 秒升序、光圈 = f 值升序（f 小=开大=亮）。
     *   which=3 = 白平衡（枚举序）、which=4 = 曝光补偿（EV 升序）。
     * 光圈 ± 步进的 dir 取反（#30）只影响 stepCamParam；滚轮按曝光序直接定挡。 */

    /** 白平衡枚举码表（libgphoto2 官方 Nikon 映射；Z 传写值 4=晴天/6=白炽 实证一致） */
    private val WB_LABELS = mapOf(
        0x0001L to "手动", 0x0002L to "自动", 0x0003L to "一键自动", 0x0004L to "晴天",
        0x0005L to "荧光", 0x0006L to "白炽", 0x0007L to "闪光", 0x8010L to "阴天",
        0x8011L to "阴影", 0x8012L to "色温", 0x8013L to "手动预设", 0x8016L to "自然光自动"
    )
    private val WB_FALLBACK = listOf(
        0x0002L, 0x0004L, 0x0005L, 0x0006L, 0x0007L, 0x8010L, 0x8011L, 0x8012L, 0x8013L, 0x8016L
    )

    /** 白平衡枚举（desc 能力优先，硬编码兜底） */
    fun wbList(): List<Long> = descCache[0x5005]?.values?.takeIf { it.isNotEmpty() } ?: WB_FALLBACK
    fun wbLabelOf(code: Long): String = WB_LABELS[code] ?: "0x%04x".format(code)

    /* ================= R9.2 P1 参数（2026-10-20 USB 真机取证） =================
     * 20 项全部 desc rw=true。用「规格表 + 通用读写」而非 20 份重复代码：
     * 枚举值一律 desc 优先（跨机型自适应），desc 死通道时用 fallback 静态表。
     * 编码推断项在注释里明确标出——推断不等于实证。 */

    private data class EnumSpec(
        val prop: Int,
        val name: String,
        val dt: Int,
        val fallback: List<Long>,
        val labels: Map<Long, String>,
        /** 该项改动后是否需要重开取景才生效（取景链路参数） */
        val needLvRestart: Boolean = false,
        /** UI 只暴露这组候选（优先于 desc）：用于 desc 里含"同义重复码"的属性
         *  （包围张数 258/514 都是 2 张，直接列 9 项会出现两个"2 张"） */
        val exact: List<Long>? = null,
        /** 机身回报的值不在 UI 候选里时先归一（包围张数会保留旧类型位编码） */
        val normalize: ((Long) -> Long)? = null
    )

    private val ENUM_SPECS: List<EnumSpec> = listOf(
        // ---- 成像处理 ----
        EnumSpec(0xD070, "高ISO降噪", 4, listOf(0L, 2L, 3L, 4L),
            mapOf(0L to "关", 2L to "低", 3L to "标准", 4L to "高")),
        EnumSpec(0xD06B, "长曝降噪", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        EnumSpec(0xD0F7, "暗角控制", 4, listOf(0L, 2L, 3L, 4L),
            mapOf(0L to "关", 2L to "低", 3L to "标准", 4L to "高")),
        EnumSpec(0xD0F8, "自动畸变", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        EnumSpec(0xD0BA, "衍射补偿", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        EnumSpec(0xD0B7, "防闪烁", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        // ---- 特效：HDR ----
        EnumSpec(0xD130, "HDR 模式", 4, listOf(0L, 1L, 0x101L),
            mapOf(0L to "关", 1L to "开·单张", 0x101L to "开·连续")),
        // 0xD132 名字按真机实测更正：机身菜单里这一项是「HDR 平滑」（3 档），不是「HDR 强度」
        // （影控台 CSV 写成 HDR Strength/5 档，与 Z6 II 实机不符）
        EnumSpec(0xD132, "HDR 平滑", 4, listOf(2L, 3L, 4L),
            mapOf(2L to "低", 3L to "标准", 4L to "高", 5L to "超高", 65535L to "自动")),
        EnumSpec(0xD133, "HDR 存单张", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        // ---- 特效：包围曝光 ----
        EnumSpec(0xD0C0, "包围曝光", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        EnumSpec(0xD0C1, "包围步长", 2, listOf(2L, 4L, 6L, 12L, 18L),
            mapOf(2L to "0.3EV", 4L to "0.7EV", 6L to "1.0EV", 12L to "2.0EV", 18L to "3.0EV")),
        // 0xD0C2 真机 9 值：0 / 258(0x102) / 514(0x202) / 259(0x103) / 515(0x203) /
        // 1027(0x403) / 1029(0x405) / 1031(0x407) / 1033(0x409)。
        // 低字节 = 张数（1027=3 张、1029=5 张、1031=7 张、1033=9 张，与影控台 CSV 的
        // AE Bracketing Pattern 逐值一致）；高字节那套"类型位"写下去只改张数、类型不生效
        // （用户实测 2026-10-20）→ UI 只暴露一组按张数排列的码，旧码用 normalize 归位。
        EnumSpec(0xD0C2, "包围张数", 4,
            listOf(0L, 258L, 1027L, 1029L, 1031L, 1033L),
            mapOf(0L to "关", 258L to "2 张", 259L to "3 张", 514L to "2 张", 515L to "3 张",
                1027L to "3 张", 1029L to "5 张", 1031L to "7 张", 1033L to "9 张"),
            exact = listOf(0L, 258L, 1027L, 1029L, 1031L, 1033L),
            normalize = { v -> when (v) { 514L -> 258L; 259L, 515L -> 1027L; else -> v } }),
        // ---- 驱动 ----
        // 0xD20D 三档标签为推断（Nikon 菜单：关 / 开 / 开·高速帧捕获）
        EnumSpec(0xD20D, "电子前帘", 2, listOf(0L, 1L, 2L),
            mapOf(0L to "关", 1L to "开", 2L to "开·高速")),
        EnumSpec(0xD1AD, "静音拍摄", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        // ---- 对焦 ----
        EnumSpec(0xD046, "AF 记忆", 2, listOf(1L, 2L, 3L, 4L, 5L),
            mapOf(1L to "1", 2L to "2", 3L to "3", 4L to "4", 5L to "5")),
        EnumSpec(0xD17A, "低光照 AF", 2, listOf(0L, 1L),
            mapOf(0L to "关", 1L to "开")),
        EnumSpec(0xD1B9, "峰值对焦", 2, listOf(0L, 1L, 2L, 3L),
            mapOf(0L to "关", 1L to "低", 2L to "标准", 3L to "高")),
        // ---- 取景链路（改动需重开取景才生效）----
        EnumSpec(0xD1AC, "取景尺寸", 2, listOf(1L, 2L, 3L),
            mapOf(1L to "QVGA", 2L to "VGA", 3L to "XGA"), needLvRestart = true),
        EnumSpec(0xD1BC, "取景压缩", 2, listOf(0L, 1L, 2L, 3L, 4L, 5L),
            mapOf(0L to "BASIC·尺寸", 1L to "BASIC·画质", 2L to "NORMAL·尺寸",
                3L to "NORMAL·画质", 4L to "FINE·尺寸", 5L to "FINE·画质"),
            needLvRestart = true),
        EnumSpec(0xD17B, "设置应用取景", 2, listOf(0L, 1L),
            mapOf(0L to "拍摄优先", 1L to "易视优先"), needLvRestart = true),
        // ---- 追加项（索引 120/121）：放末尾是为了不打乱既有 which 100~119 的编号 ----
        // 0xD131 HDR 曝光差异（真机 2026-10-20 扫到：rw=true n=4 vals=6,12,18,255）
        // 6/12/18 以 1/6 EV 为单位 = 1EV/2EV/3EV，255=自动——与机身 HDR 菜单四档一致。
        EnumSpec(0xD131, "HDR 曝光差异", 2, listOf(6L, 12L, 18L, 255L),
            mapOf(6L to "1EV", 12L to "2EV", 18L to "3EV", 255L to "自动")),
        // 0xD078 包围类型（真机 rw=true n=5，当前 1=AE）：0xD0C2 的高字节"类型位"实测无效，
        // 类型必须走这一项；张数仍由 0xD0C2 决定
        EnumSpec(0xD078, "包围类型", 2, listOf(0L, 1L, 2L, 3L, 4L),
            mapOf(0L to "AE+闪光", 1L to "AE", 2L to "闪光", 3L to "WB", 4L to "ADL"))
    )

    /** P1 二十项当前值（prop → code）。用 stateMap 而非 20 个字段，UI 按 prop 直读。 */
    private val enumState = mutableStateMapOf<Int, Long>()

    /** 写值失败计数：滚轮据此归位到真值（唯一允许回弹的时机——写确实失败了）。
     *  ⚠️ 不要用它做"写值后兜底回弹"：相机异步写值时真值还没回来，会变成"先滚回去再滚回来"。 */
    val paramFailTick = mutableStateOf(0)

    private fun specOf(prop: Int): EnumSpec? = ENUM_SPECS.firstOrNull { it.prop == prop }

    /** 候选值：exact（UI 限定组）优先 → desc 枚举 → 静态兜底 */
    private fun specValues(s: EnumSpec): List<Long> =
        s.exact ?: descCache[s.prop]?.values?.takeIf { it.isNotEmpty() } ?: s.fallback

    /** 标签：表里有就用，没有就显示原始码（不编造语义） */
    private fun specLabel(s: EnumSpec, v: Long): String = s.labels[v] ?: "0x%x".format(v)

    /** UI 用：该项是否有候选（desc 与兜底都空 → 不显示胶囊） */
    fun enumHasValues(prop: Int): Boolean = specOf(prop)?.let { specValues(it).isNotEmpty() } ?: false

    /** UI 用：当前值文本 */
    fun enumLabel(prop: Int): String {
        val s = specOf(prop) ?: return "—"
        val v = enumState[prop] ?: return "—"
        return specLabel(s, v)
    }

    fun enumLabelOf(prop: Int, code: Long): String = specOf(prop)?.let { specLabel(it, code) } ?: "0x%x".format(code)

    /** 取景链路参数（改后需重开取景生效） */
    fun enumNeedsLvRestart(prop: Int): Boolean = specOf(prop)?.needLvRestart ?: false

    /** UI 用：直接读当前码（联动灰置，如包围曝光关 → 步长/张数灰置） */
    fun enumValue(prop: Int): Long? = enumState[prop]

    /** 互斥项被对方顶掉时的原因文案；null = 当前没被互斥（UI 据此灰置，写值也据此拦截）。
     *  2026-10-20 真机实证：HDR（0xD130）与包围曝光（0xD0C0）都靠多帧改曝光，机身侧互斥——
     *  一方开启时写另一方返回 0x200F(Access Denied)。互斥只在**开关**上，
     *  各自的强度/步长/张数不受影响。 */
    private fun exclusiveBlockHint(prop: Int): String? = when (prop) {
        0xD0C0 -> if ((enumValue(0xD130) ?: 0L) != 0L) "HDR 已开启，需先关闭 HDR 才能用包围曝光" else null
        0xD130 -> if (enumValue(0xD0C0) == 1L) "包围曝光已开启，需先关闭包围曝光才能开 HDR" else null
        else -> null
    }

    /** UI 用：该项是否因互斥而灰置不可用 */
    fun enumConflictBlocked(prop: Int): Boolean = exclusiveBlockHint(prop) != null

    /** UI 用：特效组当前灰置原因（没有任何互斥生效时为 null） */
    fun exclusiveBlockReason(): String? = exclusiveBlockHint(0xD0C0) ?: exclusiveBlockHint(0xD130)

    /** 通道限制：长曝降噪 `0xD06B` / 电子前帘 `0xD20D` 在 **USB 通道写入无效**（用户实测 2026-10-20，
     *  Wi-Fi 通道正常）→ USB 连接时直接灰置。与互斥同一策略：前置灰置 + 原因，不靠"点了报错"。 */
    private fun channelBlockHint(prop: Int): String? =
        if (connChannel.value == "usb" && (prop == 0xD06B || prop == 0xD20D))
            "该项仅在 Wi-Fi 连接下可调" else null

    /** UI 用：该项是否因当前通道不支持而灰置 */
    fun enumChannelBlocked(prop: Int): Boolean = channelBlockHint(prop) != null

    /** UI 用：USB 通道下的参数禁用说明（null = 无需提示） */
    fun usbParamBlockNote(): String? =
        if (connChannel.value == "usb") "USB 连接下「长曝降噪」和「电子前帘」暂不可调，改用 Wi-Fi 后可用" else null

    /** which 下标 → 属性码（P1 项 which>=100 按 ENUM_SPECS 顺序） */
    private fun propOfWhich(which: Int): Int? =
        if (which in 100..199) ENUM_SPECS.getOrNull(which - 100)?.prop else null

    /** 参数面板「联动灰置」统一判定（2026-10-20 用户逐条确认的规则表）。
     *  返回 null = 可调；非 null = 不可调原因。
     *  UI（ParamCapsule）与写值入口（applyParamWheel）都读这里 —— 规则只写一处，不会漂移。
     *
     *  规则表：
     *  - **光圈/快门**：非 M 档一律灰（用户定：保持"非 M 全锁"，不按 A/S 细分）
     *  - **ISO**：AUTO/场景档由相机定；AutoISO 开启时 A/S/P 档由相机定
     *    （**M 档保留** —— 那是自动 ISO 的基准 ISO，锁了就没法控制起步感光度）
     *  - **EV**：任何档位都可调（M 档机身也支持，用户确认不做锁）
     *  - **特效**：HDR ↔ 包围互斥（机身 0x200F 实测）；HDR 开 → 曝光差异/平滑/存单张；
     *    包围开 → 类型/步长/张数；HDR 开 → 动态 D-Lighting 不可用
     *  - **快门机制**：静音拍摄开 → 电子前帘不适用、防闪烁不可用
     *  - **对焦**：MF → AF 记忆/低光照 AF 不可用；峰值对焦只在取景打开时显示
     *  - **驱动**：连拍张数只在连拍模式生效；低速连拍帧率只在 CL 生效
     */
    fun paramBlockHint(which: Int): String? {
        // 机身侧硬互斥 / 通道限制先判（P1 项：HDR↔包围、USB 不可写项）
        propOfWhich(which)?.let { p ->
            exclusiveBlockHint(p)?.let { return it }
            channelBlockHint(p)?.let { return it }
        }
        val em = expMode.value
        val mMode = em == 1
        val hdrOn = (enumValue(0xD130) ?: 0L) != 0L
        val brkOn = enumValue(0xD0C0) == 1L
        val silentOn = enumValue(0xD1AD) == 1L
        val mfMode = focusMode.value == 0x04L
        val rm = releaseMode.value
        return when (which) {
            // ---- 曝光组（按档位功能分别禁用：M 全可 / A 只光圈 / S 只快门 / P 与 AUTO 都不行）----
            1 -> exposureBlockReason(1)
            2 -> exposureBlockReason(2)
            0 -> when {
                em != null && em !in setOf(1, 2, 3, 4) -> "${expModeLabel()} 档：ISO 由相机自动决定"
                autoIsoOn.value == 1L && em != null && !mMode ->
                    "AutoISO 已开启，${expModeLabel()} 档 ISO 由相机决定"
                else -> null
            }
            // ---- 驱动组（AutoISO 父项联动）----
            8, 13 -> if (autoIsoOn.value != 1L) "请先开启 AutoISO" else null
            // ---- 特效组（HDR/包围的子项联动）----
            11 -> if (hdrOn) "HDR 开启时无法同时使用动态 D-Lighting" else null
            107, 108, 120 -> if (hdrOn) null else "HDR 未开启"
            110, 111, 121 -> if (brkOn) null else "包围曝光未开启"
            // ---- 快门机制 ----
            105 -> if (silentOn) "静音拍摄开启时，防闪烁不可用" else null
            // ---- 对焦组 ----
            114 -> if (mfMode) "手动对焦(MF)下 AF 记忆不可用" else null
            115 -> if (mfMode) "手动对焦(MF)下低光照 AF 不可用" else null
            116 -> if (!lvEnabled.value) "请先开启取景，峰值对焦仅在取景时生效" else null
            // ---- 驱动组 ----
            14 -> if (rm != null && rm != 2L && rm != 32784L)
                "当前为「${releaseModeLabel()}」，连拍张数仅在连拍模式下生效" else null
            15 -> if (rm != null && rm != 32784L)
                "低速连拍帧率仅在 CL 模式下生效" else null
            else -> null
        }
    }

    /** 灰置胶囊被点击时的说明（不占面板行高：只在标题下闪一句） */
    fun showBlockHint(which: Int) {
        paramBlockHint(which)?.let { flashHint(it, 3000) }
    }

    /** UI 用：该项是否因联动/互斥/通道而灰置 */
    fun paramBlocked(which: Int): Boolean = paramBlockHint(which) != null

    /** 下标写值（滚轮/点击共用） */
    fun setEnumByIndex(prop: Int, idx: Int) {
        if (!connected || paramsReadOnly.value) return
        val s = specOf(prop) ?: return
        // 互斥项：UI 已灰置，这里再拦一道（灰置只挡手势，程序路径仍可能进来）
        exclusiveBlockHint(prop)?.let { hint ->
            mainHandler.post { paramHint.value = hint }
            return
        }
        // 通道限制项（USB 下无效）：同样先拦
        channelBlockHint(prop)?.let { hint ->
            mainHandler.post { paramHint.value = hint }
            return
        }
        Thread {
            try {
                synchronized(camMutex) {
                    specValues(s).getOrNull(idx)?.let { code ->
                        if (code != enumState[prop]) {
                            val rc = writeEnumProp(s.prop, code, s.dt, s.name) { v ->
                                enumState[s.prop] = v
                                // 取景链路参数：取景开着就自动关-开一次让它生效（用户定 2026-10-20）
                                if (s.needLvRestart) restartLvForLvProp(s.name)
                            }
                            // 2026-10-20 真机实证：HDR 开启时写包围曝光开关返回 0x200f（Access Denied），
                            // 两者互斥（都改曝光）。给明确原因，否则用户只看到"设置失败"。
                            // 兜底提示也给自动收起：正常路径已被 UI 灰置挡住，这里是"机身端先改了状态"的情形
                            if (rc == 0x200F && s.prop == 0xD0C0) {
                                mainHandler.post { flashHint("HDR 开启时不能启用包围曝光，请先关闭 HDR", 6000) }
                            } else if (rc == 0x200F && s.prop == 0xD130) {
                                mainHandler.post { flashHint("包围曝光开启时不能启用 HDR，请先关闭包围曝光", 6000) }
                            }
                            // 写失败 → 让滚轮归位到真值：否则胶囊停在用户拖到的位置，
                            // 显示"开"而机身仍是"关"（比失败本身更误导）。这是唯一该回弹的时机。
                            if (rc != 0x2001) mainHandler.post { paramFailTick.value++ }
                        }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "P1 写值异常(${s.name}): ${t.message}")
            }
        }.start()
    }

    /** 滚轮候选值标签（UI 序）
     *  0 ISO / 1 光圈 / 2 快门 / 3 白平衡 / 4 EV / 5 测光 / 6 释放模式 / 7 优化校准 / 8 AutoISO 上限
     *  R9.1「更多」页：9 图像品质 / 10 裁切 / 11 D-Lighting / 12 减震 / 13 AutoISO 最慢快门 /
     *                  14 连拍张数 / 15 低速连拍帧率 */
    /* ================= R15 视频参数（与拍照参数完全独立） =================
     * 值域全部来自 2026-10-22 真机写入实测（--ez videowrite，29/29 可写可还原）。
     * UI 复用同一套 ParamCapsule/分组组件，布局与拍照面板对齐；which 段用 200+ 隔开。 */

    private data class VideoSpec(
        val prop: Int,
        val name: String,
        val dt: Int,
        val fallback: List<Long>,
        /** 值 → 显示文本；为空则用 labels 或原始码 */
        val labelFn: ((Long) -> String)? = null,
        /** UI 顺序反转（ISO 这类"上滑更亮"沿用拍照习惯） */
        val reverse: Boolean = false
    )

    /** 视频快门 25 档（编码同 0xD100：num<<16|den） */
    private val V_SHUTTER = listOf(
        73536L, 71936L, 70536L, 69536L, 68736L, 68036L, 67536L, 67136L, 66786L, 66536L,
        66336L, 66176L, 66036L, 65936L, 65856L, 65786L, 65736L, 65696L, 65661L, 65636L,
        65616L, 65596L, 65586L, 65576L, 65566L
    )
    /** 视频光圈 20 档（值 ÷100 = f 值） */
    private val V_APERTURE = listOf(
        180L, 200L, 220L, 250L, 280L, 320L, 350L, 400L, 450L, 500L,
        560L, 630L, 710L, 800L, 900L, 1000L, 1100L, 1300L, 1400L, 1600L
    )
    /** 视频 ISO 32 档 */
    private val V_ISO = listOf(
        100L, 125L, 160L, 200L, 250L, 320L, 400L, 500L, 640L, 800L, 1000L, 1250L,
        1600L, 2000L, 2500L, 3200L, 4000L, 5000L, 6400L, 8000L, 10000L, 12800L, 16000L,
        20000L, 25600L, 32000L, 40000L, 51200L, 64000L, 81200L, 102400L, 204800L
    )
    /** 视频 EV 19 档（值 ÷1000 = EV） */
    private val V_EV = listOf(
        -3000L, -2666L, -2333L, -2000L, -1666L, -1333L, -1000L, -666L, -333L, 0L,
        333L, 666L, 1000L, 1333L, 1666L, 2000L, 2333L, 2666L, 3000L
    )

    private fun vShutterLabel(v: Long): String {
        val n = (v shr 16).toInt(); val d = (v and 0xFFFF).toInt()
        return if (n == 1) "1/$d" else "$n/$d"
    }

    private fun vApertureLabel(v: Long): String =
        if (v % 100L == 0L) "f/${v / 100}" else "f/${v / 100.0}"

    /** 视频档/照片档共用的编码：尺寸/帧率 u64 = 宽<<48 | 高<<32 | 帧率<<16 */
    private fun vSizeLabel(v: Long): String {
        val w = (v ushr 48) and 0xFFFF
        val h = (v ushr 32) and 0xFFFF
        val fps = (v ushr 16) and 0xFFFF
        return if (w == 0L || h == 0L) "0x%x".format(v) else "%d×%d %dp".format(w, h, fps)
    }

    private val V_AUTOISO_LABELS = mapOf(0L to "关", 1L to "开")
    private val V_DLIGHT_LABELS = mapOf(0L to "关", 2L to "低", 3L to "标准", 4L to "高", 5L to "超高", 100L to "自动")
    private val V_VIGNETTE_LABELS = mapOf(0L to "关", 2L to "低", 3L to "标准", 4L to "高", 100L to "自动")
    private val V_ONOFF_LABELS = mapOf(0L to "关", 1L to "开")
    private val V_NR_LABELS = mapOf(0L to "关", 2L to "低", 3L to "标准", 4L to "高")
    /** 视频对焦模式：0/1/2/4 → AF-S/AF-C/AF-F/MF（2=AF-F 为视频新增档，推断，待机身核对） */
    private val V_FOCUS_LABELS = mapOf(0L to "AF-S", 1L to "AF-C", 2L to "AF-F", 4L to "MF")
    /** 视频减震：0/1/2/100（100=电子减震，推断） */
    private val V_VR_LABELS = mapOf(0L to "关", 1L to "普通", 2L to "运动", 100L to "电子")
    /** 视频裁切：0=FX / 2=DX（推断） */
    private val V_CROP_LABELS = mapOf(0L to "FX", 2L to "DX")

    /** 视频参数表：索引 0.. → which 200+；顺序即 UI 取值顺序（面板另排布） */
    private val VIDEO_SPECS: List<VideoSpec> = listOf(
        VideoSpec(0xD1A8, "视频快门", 6, V_SHUTTER, labelFn = { vShutterLabel(it) }),
        VideoSpec(0xD1A9, "视频光圈", 4, V_APERTURE, labelFn = { vApertureLabel(it) }),
        VideoSpec(0xD1AA, "视频ISO", 6, V_ISO, labelFn = { "$it" }, reverse = true),
        VideoSpec(0xD1AB, "视频EV", 3, V_EV, labelFn = { expCompLabel(it.toInt()) }),
        VideoSpec(0xD0A0, "尺寸/帧率", 8, listOf(
            1080873187702210560L, 1080873187701555200L, 1080873187700244480L,
            1080873187699916800L, 1080873187699851264L, 540436593857003520L,
            540436593855692800L, 540436593853071360L, 540436593852416000L,
            540436593851105280L, 540436593850777600L, 540436593850712064L),
            labelFn = { vSizeLabel(it) }),
        VideoSpec(0xD0AF, "文件格式", 2, listOf(0L, 1L)),
        VideoSpec(0xD23A, "白平衡", 4, WB_FALLBACK, labelFn = { wbLabelOf(it) }),
        VideoSpec(0xD237, "优化校准", 4, listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L),
            labelFn = { picControlLabelOf(it) }),
        VideoSpec(0xD23B, "D-Lighting", 4, listOf(0L, 2L, 3L, 4L, 5L, 100L),
            labelFn = { V_DLIGHT_LABELS[it] ?: adlLabelOf(it) }),
        VideoSpec(0xD1AF, "测光", 4, listOf(2L, 3L, 32784L), labelFn = { meteringLabelOf(it) }),
        VideoSpec(0xD1F8, "AF 区域", 4, listOf(32784L, 32785L, 32792L, 32793L, 32794L, 32795L, 32800L, 32801L),
            labelFn = { AF_AREA_LABELS[it] ?: "0x%04x".format(it) }),
        VideoSpec(0xD1FA, "对焦模式", 2, listOf(0L, 1L, 2L, 4L), labelFn = { V_FOCUS_LABELS[it] ?: "$it" }),
        VideoSpec(0xD1F9, "减震", 2, listOf(0L, 1L, 2L, 100L), labelFn = { V_VR_LABELS[it] ?: "$it" }),
        VideoSpec(0xD20F, "裁切", 2, listOf(0L, 2L), labelFn = { V_CROP_LABELS[it] ?: "$it" }),
        VideoSpec(0xD23E, "暗角控制", 4, listOf(0L, 2L, 3L, 4L, 100L), labelFn = { V_VIGNETTE_LABELS[it] ?: "$it" }),
        VideoSpec(0xD23F, "衍射补偿", 2, listOf(0L, 1L), labelFn = { V_ONOFF_LABELS[it] ?: "$it" }),
        VideoSpec(0xD236, "高ISO降噪", 4, listOf(0L, 2L, 3L, 4L), labelFn = { V_NR_LABELS[it] ?: "$it" }),
        VideoSpec(0xD0BC, "自动畸变", 2, listOf(0L, 1L), labelFn = { V_ONOFF_LABELS[it] ?: "$it" }),
        VideoSpec(0xD0AD, "AutoISO", 2, listOf(0L, 1L), labelFn = { V_AUTOISO_LABELS[it] ?: "$it" }),
        VideoSpec(0xD0AE, "ISO 上限", 6, V_ISO, labelFn = { "$it" }, reverse = true)
    )

    /** 视频参数当前值（prop → 原始码）。与拍照的 enumState/paramXxx 完全独立。 */
    private val videoState = androidx.compose.runtime.mutableStateMapOf<Int, Long>()

    /** **视频档口径的能力表**：`descCache` 按通道只查一次（连接时多半还在照片档），
     *  而 0xD1A9 视频光圈在照片档只有 1 个值、视频档 20 个；0xD1F8 的枚举两个档位也不是同一组。
     *  所以视频专有一份，首次切到视频档时查、换通道失效。**不硬编码枚举**——换机型照样以真机 desc 为准。 */
    @Volatile private var videoDescCache: HashMap<Int, PropDesc> = HashMap()
    @Volatile private var videoDescChannel: String? = null
    @Volatile private var videoDescLoading = false
    /** 正在"读齐参数再切档"（防事件连发时并发切档） */
    @Volatile private var videoSwitching = false
    /** 本次连接内是否已做过一次视频参数全量读（之后切档只读快速子集） */
    @Volatile private var videoFullReadDone = false

    /** 随档位联动的视频参数：曝光四件 + AF 区域/AF 模式。切档时只阻塞读这几项，其余靠存档/事件 */
    private val VIDEO_QUICK_PROPS = setOf(0xD1A8, 0xD1A9, 0xD1AA, 0xD1AB, 0xD1F8, 0xD1FA)

    /** 档位的唯一写入口：切到视频档时补查该档位的能力表；null（断线）时缓存作废 */
    private fun setVideoMode(v: Boolean?) {
        camVideoMode.value = v
        if (v == true) ensureVideoDesc()
        if (v == null) {
            videoDescCache = HashMap(); videoDescChannel = null; videoFullReadDone = false
        }
    }

    /** 查视频专有属性的 desc（真机返回，跨机型自动适配）。约 20 项，持锁连查一次 */
    private fun ensureVideoDesc() {
        val ch = if (usbSession != null) "usb" else "wifi"
        if (videoDescChannel == ch && videoDescCache.isNotEmpty()) return
        if (videoDescLoading) return
        videoDescLoading = true
        Thread {
            val m = HashMap<Int, PropDesc>()
            try {
                synchronized(camMutex) {
                    for (s in VIDEO_SPECS) {
                        val raw = try {
                            usbSession?.getDevicePropDesc(s.prop) ?: GPhoto2Bridge.nativePropDescNative(s.prop)
                        } catch (_: Throwable) { null }
                        raw?.let { parsePropDesc(it) }?.let { m[s.prop] = it }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "视频能力表查询异常: ${t.message}")
            }
            videoDescCache = m
            videoDescChannel = ch
            videoDescLoading = false
            AppLog.i("GPhoto2", "视频能力表[$ch] ${m.size}/${VIDEO_SPECS.size} 项")
            if (m.isNotEmpty()) mainHandler.post { paramsVersion.value++ }
        }.apply { isDaemon = true; name = "video-desc"; start() }
    }

    /** 等视频档能力表就绪（首次切档要查 20 项；之后命中缓存直接返回） */
    private fun ensureVideoDescBlocking(timeoutMs: Long = 2500) {
        ensureVideoDesc()
        val t0 = System.currentTimeMillis()
        while (videoDescLoading && System.currentTimeMillis() - t0 < timeoutMs) {
            try { Thread.sleep(40) } catch (_: InterruptedException) { return }
        }
    }

    /** 视频属性的数据类型：视频档 desc 优先，其次连接时那份，最后用规格默认 */
    private fun videoDt(prop: Int, fallback: Int): Int =
        videoDescCache[prop]?.dt ?: descCache[prop]?.dt ?: fallback

    /** UI 用：视频参数的 which（200+）；未登记返回 -1 */
    fun videoWhich(prop: Int): Int {
        val i = VIDEO_SPECS.indexOfFirst { it.prop == prop }
        return if (i < 0) -1 else 200 + i
    }

    /** UI 用：视频参数当前原始值 */
    fun videoValue(prop: Int): Long? = videoState[prop]

    fun videoAutoIsoOn(): Boolean = videoState[0xD0AD] == 1L

    /* ---- R15.1 视频对焦：底行胶囊 + 对焦面板共用（与照片 0xD061/0xD05D 各自独立）---- */

    /** 视频对焦模式当前值（0xD1FA：0/1/2/4） */
    fun videoFocusModeValue(): Long? = videoState[0xD1FA]

    fun videoFocusModeChoices(): List<Pair<Long, String>> {
        val vals = videoDescCache[0xD1FA]?.values?.takeIf { it.isNotEmpty() } ?: listOf(0L, 1L, 2L, 4L)
        return vals.map { it to (V_FOCUS_LABELS[it] ?: "0x%02x".format(it)) }
    }

    fun videoFocusModeLabel(): String =
        videoFocusModeValue()?.let { V_FOCUS_LABELS[it] ?: "0x%02x".format(it) } ?: "—"

    fun videoFocusIsMf(): Boolean = videoFocusModeValue() == 4L

    fun setVideoFocusModeIdx(idx: Int) {
        val code = videoFocusModeChoices().getOrNull(idx)?.first ?: return
        writeVideoValue(0xD1FA, code, descCache[0xD1FA]?.dt ?: 2)
    }

    /** 视频 AF 区域当前值（0xD1F8，与照片 0xD05D 共用 AF_AREA_LABELS） */
    fun videoAfAreaValue(): Long? = videoState[0xD1F8]

    /** 视频 AF 区域的**兜底** 8 档（仅当视频档 desc 还没回来时用）：
     *  Z6 II 视频档实测 cur=0x8020、vals=8010/8011/8018/8019/801A/801B/8020/8021。
     *  正式来源是 `videoDescCache[0xD1F8]`（切到视频档时按真机 desc 查的），换机型自动适配。 */
    private val VIDEO_AF_AREA = listOf(
        0x8010L, 0x8011L, 0x8018L, 0x8019L, 0x801AL, 0x801BL, 0x8020L, 0x8021L
    )

    fun videoAfAreaChoices(): List<Pair<Long, String>> {
        val vals = videoDescCache[0xD1F8]?.values?.takeIf { it.isNotEmpty() } ?: VIDEO_AF_AREA
        return vals.map { it to (AF_AREA_LABELS[it] ?: "0x%04x".format(it)) }
    }

    fun videoAfAreaLabel(): String =
        videoAfAreaValue()?.let { AF_AREA_LABELS[it] ?: "0x%04x".format(it) } ?: ""

    fun setVideoAfAreaIdx(idx: Int) {
        val code = videoAfAreaChoices().getOrNull(idx)?.first ?: return
        writeVideoValue(0xD1F8, code, descCache[0xD1F8]?.dt ?: 4)
    }

    /** 视频 AutoISO 开关（0xD0AD，u8） */
    fun setVideoAutoIso(on: Boolean) {
        if (!connected || paramsReadOnly.value) return
        writeVideoValue(0xD0AD, if (on) 1L else 0L, 2)
    }

    private fun videoSpec(which: Int): VideoSpec? = VIDEO_SPECS.getOrNull(which - 200)

    private fun videoValues(s: VideoSpec): List<Long> =
        videoDescCache[s.prop]?.values?.takeIf { it.isNotEmpty() } ?: s.fallback

    private fun videoLabel(s: VideoSpec, v: Long): String =
        s.labelFn?.invoke(v) ?: v.toString()

    /** 写一个视频参数并把成功值落到 videoState（失败给可见提示） */
    private fun writeVideoValue(prop: Int, value: Long, dt0: Int) {
        if (paramsReadOnly.value) return
        val dt = videoDt(prop, dt0)
        Thread {
            val rc = try {
                synchronized(camMutex) {
                    writePropVerified(prop, encodeNum(value, dt)) {
                        it.size >= dtSize(dt) && numAt(it, 0, dt) == value
                    }
                }
            } catch (_: Throwable) { -1 }
            if (rc == 0x2001) mainHandler.post {
                videoState[prop] = value
                if (prop == 0xD1FA) syncPeakWithFocus()   // 视频档切到 MF → 自动开峰值
            }
            else mainHandler.post {
                flashHint("视频参数写入失败 (0x%04x)".format(rc and 0xFFFF), 2600)
            }
        }.apply { isDaemon = true; name = "video-write"; start() }
    }

    /** 读一遍视频参数（视频档时由 refreshStatus/模式切换调用；事件驱动是主路） */
    private fun readVideoPropsCore(only: Set<Int>? = null) {
        if (!connected) return
        val got = HashMap<Int, Long>()
        try {
            synchronized(camMutex) {
                for (s in VIDEO_SPECS) {
                    if (only != null && s.prop !in only) continue
                    val d = readPropRaw(s.prop) ?: continue
                    val dt = videoDt(s.prop, s.dt)
                    if (d.size >= dtSize(dt)) got[s.prop] = numAt(d, 0, dt)
                }
            }
        } catch (_: Throwable) {}
        if (got.isNotEmpty()) mainHandler.post { videoState.putAll(got) }
    }

    fun paramWheelLabels(which: Int): List<String> {
        if (which >= 200) {   // R15 视频参数
            val s = videoSpec(which) ?: return emptyList()
            val list = videoValues(s).map { videoLabel(s, it) }
            return if (s.reverse) list.reversed() else list
        }
        if (which >= 100) {   // R9.2：P1 二十项（ENUM_SPECS 索引）
            val s = ENUM_SPECS.getOrNull(which - 100) ?: return emptyList()
            return specValues(s).map { specLabel(s, it) }
        }
        return paramWheelLabelsLegacy(which)
    }

    private fun paramWheelLabelsLegacy(which: Int): List<String> = when (which) {
        0 -> isoLadder().reversed().map { it.toString() }
        1 -> apLadder().map { if (it % 100 == 0) "f/${it / 100}" else "f/${it / 100.0}" }
        2 -> SHUTTER_LADDER.reversed().map { it.label }
        3 -> wbList().map { wbLabelOf(it) }
        4 -> evLadder().map { expCompLabel(it) }
        5 -> meteringList().map { meteringLabelOf(it) }
        6 -> releaseList().map { releaseLabelOf(it) }
        7 -> picControlList().map { picControlLabelOf(it) }
        8 -> autoIsoMaxList().map { it.toString() }
        9 -> imageQualityList().map { imageQualityLabelOf(it) }
        10 -> cropList().map { cropLabelOf(it) }
        11 -> adlList().map { adlLabelOf(it) }
        12 -> vrList().map { vrLabelOf(it) }
        13 -> autoIsoMinShutterList().map { autoIsoMinShutterLabelOf(it) }
        14 -> burstList().map { burstLabelOf(it) }
        15 -> contLowList().map { contLowLabelOf(it) }
        else -> emptyList()
    }

    /** 当前值在 UI 序中的索引；-1 = 未知（相机值不在阶梯上） */
    fun paramWheelIndex(which: Int): Int {
        if (which >= 200) {   // R15 视频参数
            val s = videoSpec(which) ?: return -1
            val cur = videoState[s.prop] ?: return -1
            val vals = videoValues(s)
            val i = vals.indexOf(cur)
            return if (i < 0) -1 else if (s.reverse) vals.size - 1 - i else i
        }
        if (which >= 100) {   // R9.2：P1 二十项
            val s = ENUM_SPECS.getOrNull(which - 100) ?: return -1
            val raw = enumState[s.prop] ?: return -1
            val v = s.normalize?.invoke(raw) ?: raw
            return specValues(s).indexOf(v)
        }
        return paramWheelIndexLegacy(which)
    }

    private fun paramWheelIndexLegacy(which: Int): Int = when (which) {
        0 -> paramIso.value?.let { v -> isoLadder().indexOf(v) }?.takeIf { it >= 0 }?.let { isoLadder().size - 1 - it } ?: -1
        1 -> paramAperture.value?.let { v -> apLadder().indexOf(v).takeIf { it >= 0 } } ?: -1
        2 -> paramShutter.value?.let { nearestShutterIdx(it) }?.let { SHUTTER_LADDER.size - 1 - it } ?: -1
        3 -> wbValue.value?.let { v -> wbList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        4 -> expComp.value?.let { nearestEvIdx(it) } ?: -1
        5 -> meteringMode.value?.let { v -> meteringList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        6 -> releaseMode.value?.let { v -> releaseList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        7 -> picControl.value?.let { v -> picControlList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        8 -> autoIsoMax.value?.let { v -> autoIsoMaxList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        9 -> imageQuality.value?.let { v -> imageQualityList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        10 -> cropArea.value?.let { v -> cropList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        11 -> activeDLighting.value?.let { v -> adlList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        12 -> vibrationReduction.value?.let { v -> vrList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        13 -> autoIsoMinShutter.value?.let { v -> autoIsoMinShutterList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        14 -> burstNumber.value?.let { v -> burstList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        15 -> contLowSpeed.value?.let { v -> contLowList().indexOf(v) }?.takeIf { it >= 0 } ?: -1
        else -> -1
    }

    /** 滚轮选定后直接写目标挡（松手/确认时调用） */
    fun applyParamWheel(which: Int, uiIdx: Int) {
        if (!connected || paramsReadOnly.value) return
        // 联动灰置统一拦截（非 M 档的光圈/快门、AutoISO×ISO、互斥、通道…）：
        // UI 已灰置，这里再拦一道（灰置只挡手势，程序路径仍可能进来）
        paramBlockHint(which)?.let { flashHint(it, 3000); return }
        if (which >= 200) {   // R15 视频参数
            val s = videoSpec(which) ?: return
            val vals = videoValues(s)
            val raw = vals.getOrNull(if (s.reverse) vals.size - 1 - uiIdx else uiIdx) ?: return
            val dt = descCache[s.prop]?.dt ?: s.dt
            writeVideoValue(s.prop, raw, dt)
            return
        }
        if (which >= 100) {   // R9.2：P1 二十项
            val s = ENUM_SPECS.getOrNull(which - 100) ?: return
            setEnumByIndex(s.prop, uiIdx); return
        }
        if (uiIdx !in paramWheelLabels(which).indices) return
        Thread {
            try {
                synchronized(camMutex) {
                    when (which) {
                        0 -> isoLadder().getOrNull(isoLadder().size - 1 - uiIdx)?.let { writeIsoValue(it) }
                        1 -> apLadder().getOrNull(uiIdx)?.let { writeApertureValue(it) }
                        2 -> SHUTTER_LADDER.getOrNull(SHUTTER_LADDER.size - 1 - uiIdx)?.let { writeShutterStep(it) }
                        3 -> wbList().getOrNull(uiIdx)?.let { writeWbValue(it) }
                        4 -> evLadder().getOrNull(uiIdx)?.let { setExpComp(it) }
                        5 -> meteringList().getOrNull(uiIdx)?.let { writeEnumProp(0x500B, it, 4, "测光模式") { v -> meteringMode.value = v } }
                        6 -> releaseList().getOrNull(uiIdx)?.takeIf { it != releaseMode.value }
                            ?.let { writeEnumProp(0x5013, it, 4, "释放模式") { v -> releaseMode.value = v } }
                        7 -> picControlList().getOrNull(uiIdx)?.let { writeEnumProp(0xD200, it, 4, "优化校准") { v -> picControl.value = v } }
                        8 -> autoIsoMaxList().getOrNull(uiIdx)?.let { writeEnumProp(0xD183, it, 6, "AutoISO 上限") { v -> autoIsoMax.value = v } }
                        9 -> imageQualityList().getOrNull(uiIdx)?.let { writeEnumProp(0x5004, it, 2, "图像品质") { v -> imageQuality.value = v } }
                        10 -> cropList().getOrNull(uiIdx)?.let { writeEnumProp(0xD030, it, 2, "裁切区域") { v -> cropArea.value = v } }
                        11 -> adlList().getOrNull(uiIdx)?.let { writeEnumProp(0xD14E, it, 4, "动态D-Lighting") { v -> activeDLighting.value = v } }
                        12 -> vrList().getOrNull(uiIdx)?.let { writeEnumProp(0xD138, it, 2, "减震") { v -> vibrationReduction.value = v } }
                        13 -> autoIsoMinShutterList().getOrNull(uiIdx)?.let { writeEnumProp(0xD164, it, 6, "AutoISO 最慢快门") { v -> autoIsoMinShutter.value = v } }
                        14 -> burstList().getOrNull(uiIdx)?.let { writeEnumProp(0xD069, it, 2, "连拍最大张数") { v -> burstNumber.value = v } }
                        15 -> contLowList().getOrNull(uiIdx)?.let { writeEnumProp(0xD068, it, 2, "低速连拍") { v -> contLowSpeed.value = v } }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "滚轮写值异常: ${t.message}")
            }
        }.start()
    }

    /* ---------- T5 白平衡（0x5005，pcap SET_PROP ×2 实证；0x5014 为 0x101B 探测备选）---------- */

    private fun writeWbValue(code: Long) {
        val dt = descCache[0x5005]?.dt ?: 4
        val rc = writePropVerified(0x5005, encodeNum(code, dt)) { it.size >= dtSize(dt) && numAt(it, 0, dt) == code }
        if (rc == 0x2001) {
            val back = readPropRaw(0x5005)?.let { numAt(it, 0, dt) } ?: code
            mainHandler.post { wbValue.value = back; paramHint.value = null }
            AppLog.i("GPhoto2", "白平衡 → 0x%04x 实际 0x%04x".format(code, back))
        } else stepFailHint("白平衡", rc)
    }

    /* ---------- T4 对焦模式（0xD061 可写，pcap SET_PROP 实证：00=AF-S / 01=AF-C / 04=MF）---------- */

    private val FM_LABELS = mapOf(0x00L to "AF-S", 0x01L to "AF-C", 0x04L to "MF", 0x03L to "AF-A")

    fun focusModeChoices(): List<Pair<Long, String>> {
        val vals = descCache[0xD061]?.values?.takeIf { it.isNotEmpty() } ?: listOf(0L, 1L, 4L)
        return vals.map { it to (FM_LABELS[it] ?: "0x%02x".format(it)) }
    }

    fun focusModeLabel(): String =
        focusMode.value?.let { FM_LABELS[it] ?: "0x%02x".format(it) } ?: "—"

    /** choices 索引 → 写挡（写后验证 + 读回更新） */
    fun setFocusModeIdx(idx: Int) {
        if (!connected || paramsReadOnly.value) return
        val code = focusModeChoices().getOrNull(idx)?.first ?: return
        val dt = descCache[0xD061]?.dt ?: 2
        Thread {
            try {
                synchronized(camMutex) {
                    val rc = writePropVerified(0xD061, encodeNum(code, dt)) { it.size >= dtSize(dt) && numAt(it, 0, dt) == code }
                    if (rc == 0x2001) {
                        val back = readPropRaw(0xD061)?.let { numAt(it, 0, dt) } ?: code
                        mainHandler.post {
                            focusMode.value = back; paramHint.value = null
                            syncPeakWithFocus()   // 写回确认后再同步：MF → 自动开峰值
                            // 2026-10-19 用户改：**不再自动改直拍**——拍摄模式是用户自己的选择，
                            // 强制改会让人以为"AF 拍被灰掉了、切不动"。MF + AF 拍会在面板上
                            // 给琥珀提示（真失败时 0x2002 也会照常报错）。
                        }
                        AppLog.i("GPhoto2", "对焦模式 → 0x%02x 实际 0x%02x".format(code, back))
                    } else stepFailHint("对焦模式", rc)
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "对焦模式异常: ${t.message}")
            }
        }.start()
    }

    /* ---------- R1 AF 区域模式（0xD05D u16 枚举，影控台 CSV 15 值）+ R2 点按对焦 ---------- */

    val afAreaMode = mutableStateOf<Long?>(null)     // 0xD05D 当前值（写见 setAfAreaIdx）

    /** 点按对焦 AF 框：nx/ny 为取景显示区归一化坐标（0..1）；green=false 红框（对焦中/失败保持）、true 绿框（成功） */
    data class AfBox(val nx: Float, val ny: Float, val green: Boolean)
    val afBox = mutableStateOf<AfBox?>(null)
    @Volatile private var focusBusy = false

    /** 全 15 值标签（影控台 ptp_enum_values.csv 实测表；0x0002 为老机型 Dynamic AF S） */
    private val AF_AREA_LABELS = mapOf(
        0x0002L to "动态AF·S", 0x8010L to "单点", 0x8011L to "自动区域", 0x8012L to "3D追踪",
        0x8013L to "动态AF·M", 0x8014L to "动态AF·L", 0x8017L to "精确",
        0x8018L to "宽区域S", 0x8019L to "宽区域L", 0x801AL to "宽区域L·人物",
        0x801BL to "宽区域L·动物", 0x801EL to "宽区域C1", 0x801FL to "宽区域C2",
        0x8020L to "自动·人物", 0x8021L to "自动·动物"
    )
    /** desc 死通道降级：常用 6 值（覆盖绝大多数拍摄场景） */
    private val AF_AREA_FALLBACK = listOf(0x8010L, 0x8011L, 0x8012L, 0x8018L, 0x801AL, 0x801BL)

    fun afAreaChoices(): List<Pair<Long, String>> {
        val vals = descCache[0xD05D]?.values?.takeIf { it.isNotEmpty() } ?: AF_AREA_FALLBACK
        return vals.map { it to (AF_AREA_LABELS[it] ?: "0x%04x".format(it)) }
    }

    fun afAreaLabel(): String =
        afAreaMode.value?.let { AF_AREA_LABELS[it] ?: "0x%04x".format(it) } ?: ""

    /** 对焦胶囊双段文本（Q9：对焦模式 · AF 区域；MF 下只显示 MF）。
     *  **R15.1（2026-10-22 用户定）**：随档位自动切换 —— 照片档读 0xD061/0xD05D，
     *  视频档读 0xD1FA/0xD1F8，与点开后那个对焦面板同源。 */
    fun focusCapsuleLabel(): String {
        if (camVideoMode.value == true) {
            val vfm = videoFocusModeLabel()
            if (vfm == "MF") return "MF"
            val varea = videoAfAreaLabel()
            return if (varea.isEmpty()) vfm else "$vfm · $varea"
        }
        val fm = focusModeLabel()
        if (fm == "MF") return "MF"
        val ar = afAreaLabel()
        return if (ar.isEmpty()) fm else "$fm · $ar"
    }

    /** choices 索引 → 写 AF 区域挡（0xD05D u16，写后验证 + 读回更新；Wi-Fi 只读通道拦在 paramsReadOnly） */
    fun setAfAreaIdx(idx: Int) {
        if (!connected || paramsReadOnly.value) return
        val code = afAreaChoices().getOrNull(idx)?.first ?: return
        val dt = descCache[0xD05D]?.dt ?: 4   // u16（pcap 实证 2 字节 LE：0x8010 等）
        Thread {
            try {
                synchronized(camMutex) {
                    val rc = writePropVerified(0xD05D, encodeNum(code, dt)) { it.size >= dtSize(dt) && numAt(it, 0, dt) == code }
                    if (rc == 0x2001) {
                        val back = readPropRaw(0xD05D)?.let { numAt(it, 0, dt) } ?: code
                        mainHandler.post { afAreaMode.value = back; paramHint.value = null }
                        AppLog.i("GPhoto2", "AF 区域 → 0x%04x 实际 0x%04x".format(code, back))
                    } else stepFailHint("AF 区域", rc)
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "AF 区域异常: ${t.message}")
            }
        }.start()
    }

    /* ---------- R2 点按对焦三连（0x9205→0x90C1→0x90C8，两份 pcap 10 次全成功实证）---------- */

    /** AF 坐标空间（LV 帧元数据头上报，机型自适应；0 = 未知，兜底取景 JPEG 像素尺寸） */
    @Volatile private var lvSpaceW = 0
    @Volatile private var lvSpaceH = 0
    /** 相机当前 AF 框列表 [w,h,x,y]（LV 头 @0x30 起；暂存供后续叠加显示） */
    @Volatile private var lvAfBoxes: List<IntArray> = emptyList()
    private var lvHeaderLogged = false

    /** 解析 0x9203/0x9428 响应元数据头（JPEG SOI 之前，Z 传 nZ.2 同款结构）：
     *  u16@0=1(版本) u16@2=0 u64@8=头长(0x200/0x400) u16@0x14=AF空间宽 u16@0x16=高
     *  u16@0x18=AF框数 框@0x30+8i=(w,h,x,y)。不匹配（纯 JPEG 老机型）静默跳过。 */
    private fun parseLvHeader(raw: ByteArray) {
        var j = -1
        val lim = raw.size - 1
        var i = 0
        while (i < lim) {
            if (raw[i] == 0xFF.toByte() && raw[i + 1] == 0xD8.toByte()) { j = i; break }
            i++
        }
        if (j < 0x40) return
        fun u16(o: Int) = (raw[o].toInt() and 0xFF) or ((raw[o + 1].toInt() and 0xFF) shl 8)
        fun u64(o: Int): Long { var v = 0L; for (k in 7 downTo 0) v = (v shl 8) or (raw[o + k].toLong() and 0xFF); return v }
        if (u16(0) != 1 || u16(2) != 0) return
        val hdr = u64(8)
        if (hdr != 0x200L && hdr != 0x400L) return
        val w = u16(0x14); val h = u16(0x16)
        if (w < 400 || w > 8000 || h < 400 || h > 8000 || w == h) return
        lvSpaceW = w; lvSpaceH = h
        val boxes = ArrayList<IntArray>()
        val n = u16(0x18)
        if (hdr >= 0x30L + n * 8L && n in 1..64) {
            for (k in 0 until n) {
                val o = 0x30 + k * 8
                val bw = u16(o); val bh = u16(o + 2); val bx = u16(o + 4); val by = u16(o + 6)
                if (bw in 1..w && bh in 1..h && bx < w && by < h) boxes.add(intArrayOf(bw, bh, bx, by))
            }
        }
        lvAfBoxes = boxes
        if (!lvHeaderLogged) {
            lvHeaderLogged = true
            AppLog.i("GPhoto2", "LV头: AF坐标空间=${w}x${h} AF框=${boxes.size} 头长=$hdr")
        }
    }

    private fun afAreaOp(x: Int, y: Int): Int =
        usbSession?.changeAfArea(x, y) ?: GPhoto2Bridge.nativeChangeAfAreaNative(x, y)

    /* ---------- R2 标定：点按对焦坐标空间手动标定（拖动实时生效 + 持久化）----------
     *  0 = 自动（照片分辨率 0x5003 → LV 元数据头 → JPEG 像素兜底）；>0 = 手动空间宽/高。
     *  标定 UI 默认隐藏（set_af_cal 设置开关控制），点按对焦位置不准时再打开。 */
    val afCalOn = mutableStateOf(prefs.getBoolean("set_af_cal", false))
    fun setAfCalOn(on: Boolean) {
        afCalOn.value = on
        prefs.edit().putBoolean("set_af_cal", on).apply()
    }

    val afCalW = mutableStateOf(prefs.getInt("af_cal_w", 0))
    val afCalH = mutableStateOf(prefs.getInt("af_cal_h", 0))

    fun setAfCalW(v: Int) { afCalW.value = v.coerceIn(0, 8000); prefs.edit().putInt("af_cal_w", afCalW.value).apply() }
    fun setAfCalH(v: Int) { afCalH.value = v.coerceIn(0, 8000); prefs.edit().putInt("af_cal_h", afCalH.value).apply() }
    fun resetAfCal() { setAfCalW(0); setAfCalH(0) }

    /** 当前生效坐标空间（标定 > 照片分辨率 > LV头 > 兜底 bitmap），返回 null=无从取（无帧且未标定） */
    fun afSpace(): Pair<Int, Int>? = when {
        afCalW.value > 0 && afCalH.value > 0 -> afCalW.value to afCalH.value
        photoW > 0 && photoH > 0 -> photoW to photoH
        lvSpaceW > 0 && lvSpaceH > 0 -> lvSpaceW to lvSpaceH
        else -> null
    }

    /* ---------- R2 补充：照片分辨率（0x5003 ImageSize）= AF 坐标空间的机型自适应来源 ----------
     *  实测定案（2026-10-18 用户标定）：Z6 II 的 0x9205 坐标系 = 传感器原生分辨率 6048×4024，
     *  与照片分辨率一致——无需逐机标定，读 0x5003 即可。 */
    @Volatile private var photoW = 0
    @Volatile private var photoH = 0
    private var photoProbeDone = false

    /** 解析 0x5003 响应（实测尼康 Wi-Fi 固件把 STR 编成 UTF-16LE：0A "6048x4024\0"）。
     *  依次尝试：PTP STR ASCII → STR UTF-16LE。⚠️ 不做 u16 对兜底（会产生 13834×12288 类误报）。 */
    private fun parsePhotoSize(d: ByteArray) {
        if (photoW > 0 || d.isEmpty()) return
        val n = (d[0].toInt() and 0xFF)
        var w = 0; var h = 0
        if (n in 1..d.size - 1) {
            val m = Regex("(\\d+)\\D+(\\d+)").find(String(d, 1, n, Charsets.US_ASCII))
            if (m != null) {
                w = m.groupValues[1].toIntOrNull() ?: 0
                h = m.groupValues[2].toIntOrNull() ?: 0
            }
        }
        if (w !in 400..20000 || h !in 400..20000) {
            // 尼康 Wi-Fi 变体：STR 内容为 UTF-16LE（len 同为字符数）
            if (n in 1..(d.size - 1) / 2) {
                val sb = StringBuilder(n)
                for (k in 0 until n) {
                    val o = 1 + k * 2
                    if (o + 1 >= d.size) break
                    sb.append((((d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8)).toChar()))
                }
                val m = Regex("(\\d+)\\D+(\\d+)").find(sb.toString())
                if (m != null) {
                    w = m.groupValues[1].toIntOrNull() ?: 0
                    h = m.groupValues[2].toIntOrNull() ?: 0
                }
            }
        }
        if (w in 400..20000 && h in 400..20000) {
            photoW = w; photoH = h
            AppLog.i("GPhoto2", "照片分辨率(0x5003)=$w×$h → 用作 AF 坐标空间")
        } else {
            AppLog.w("GPhoto2", "0x5003 解析失败 len=${d.size} head=${d.take(20).joinToString("") { "%02x".format(it) }}")
        }
    }

    private fun afDriveOp(): Int =
        usbSession?.autoFocusDrive() ?: GPhoto2Bridge.nativeAfDriveNative()
    private fun readyOp(): Int =
        usbSession?.deviceReady() ?: GPhoto2Bridge.nativeDeviceReadyNative()

    /** 点按对焦：nx/ny 为取景显示区归一化坐标（0..1）。
     *  MF 下忽略+气泡提示；对焦中连点忽略（快门不锁，抢拍优先）。
     *  反馈：点按=红框 → 成功=震动+绿框（持续到下次点按）→ 失败=红框保持。 */
    fun tapFocus(nx: Float, ny: Float) {
        if (!lvActive.value || !connected) return
        val isMf = if (camVideoMode.value == true) videoFocusIsMf() else focusMode.value == 0x04L
        if (demoMode.value) {
            // 演示：完整反馈链（红框 → 700ms 对焦 → 绿框 + 震动），MF 拦截同真机
            if (focusBusy) return
            if (isMf) {
                captureEvent.value = Pair(captureSeq.incrementAndGet(), "MF 模式下不可点按对焦")
                return
            }
            focusBusy = true
            afBox.value = AfBox(nx, ny, false)
            Thread {
                try { Thread.sleep(700) } catch (_: InterruptedException) {}
                focusBusy = false
                mainHandler.post {
                    afBox.value = afBox.value?.copy(green = true)
                    vibrateOnce()
                }
            }.start()
            return
        }
        if (focusBusy) return
        if (isMf) {   // MF：本就不需对焦
            captureEvent.value = Pair(captureSeq.incrementAndGet(), "MF 模式下不可点按对焦")
            return
        }
        // 坐标系优先级：手动标定 > 相机 LV 头上报（机型自适应）> 取景 JPEG 像素（兜底，会偏左上）
        val bmp = lvFrame.value
        val space = afSpace() ?: (bmp?.let { it.width.coerceAtLeast(1) to it.height.coerceAtLeast(1) })
        val (fw, fh) = space ?: return
        val px = (nx.coerceIn(0f, 1f) * (fw - 1)).toInt()
        val py = (ny.coerceIn(0f, 1f) * (fh - 1)).toInt()
        AppLog.i("GPhoto2", "点按对焦 tap=(${"%.3f".format(nx)},${"%.3f".format(ny)}) → ($px,$py) 空间=${fw}x${fh}")
        focusBusy = true
        afBox.value = AfBox(nx, ny, false)   // 红框立即反馈
        Thread {
            var ok = false
            try {
                synchronized(camMutex) {
                    // ① 0x9205 移动 AF 区域（0x2019 忙退避重试 ×2，属性写同款节奏）
                    var rc = afAreaOp(px, py)
                    if (rc == 0x2019) { try { Thread.sleep(120); rc = afAreaOp(px, py) } catch (_: InterruptedException) {} }
                    if (rc == 0x2019) { try { Thread.sleep(240); rc = afAreaOp(px, py) } catch (_: InterruptedException) {} }
                    if (rc == 0x2001) {
                        // ② 0x90C1 驱动对焦马达（忙则退避一次）
                        var rc2 = afDriveOp()
                        if (rc2 == 0x2019) { try { Thread.sleep(200); rc2 = afDriveOp() } catch (_: InterruptedException) {} }
                        if (rc2 == 0x2001) {
                            // ③ 0x90C8 轮询就绪：0x2019=对焦进行中；200ms × 20（4s 超时）
                            for (i in 0 until 20) {
                                try { Thread.sleep(200) } catch (_: InterruptedException) { break }
                                val r3 = readyOp()
                                if (r3 == 0x2001) { ok = true; break }
                                if (r3 != 0x2019) break   // 其他错误码/传输失败不空等
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "点按对焦异常: ${t.message}")
            }
            focusBusy = false
            val success = ok
            AppLog.i("GPhoto2", "点按对焦 ($px,$py) ${if (ok) "成功" else "失败"}")
            mainHandler.post {
                if (success) {
                    afBox.value = afBox.value?.copy(green = true)
                    vibrateOnce()
                }
                // 失败：红框保持（Q6），下次点按覆盖
            }
        }.start()
    }

    /* ---------- T6 曝光补偿（0x5010 i16 /1000，pcap SET_PROP ×5 实证；0xD0B8 为兼容备选）----------
     *  EV 胶囊（which=4）：1/3 EV 千分位截断编码（见 evLadder），UI 序 = EV 升序。 */

    private fun evLadder(): List<Int> {
        // 相机枚举优先（USB 实测 0x5010 desc = 31 值枚举）
        descCache[0x5010]?.values?.takeIf { it.isNotEmpty() }?.let { return it.map { v -> v.toInt() } }
        val d = descCache[0x5010]
        if (d != null && d.form == 1 && d.step > 0 && d.max > d.min) {
            val out = ArrayList<Int>()
            var v = d.min
            while (v <= d.max) { out.add(v.toInt()); v += d.step }
            if (out.last() != d.max.toInt()) out.add(d.max.toInt())
            return out
        }
        // 1/3 EV × 1000 截断编码（pcap 实证：Z 传写 333/1000/1333/1666——即 k×1000/3
        // 向零取整，-4.7 = -4666 而非 -4700；一位小数取整值会被相机拒绝）
        val out = ArrayList<Int>(31)
        for (k in -15..15) {
            out.add((k * 1000.0 / 3.0).toInt())
        }
        return out
    }

    fun expCompLabel(ev: Int): String {
        val v = ev / 1000.0
        val s = String.format(if (v % 1.0 == 0.0) "%.0f" else "%.1f", Math.abs(v))
        return (if (ev > 0) "+" else if (ev < 0) "−" else "") + s
    }

    private fun nearestEvIdx(ev: Int): Int {
        var idx = 0; var best = Double.MAX_VALUE
        evLadder().forEachIndexed { k, v ->
            val d = Math.abs(v - ev).toDouble()
            if (d < best) { best = d; idx = k }
        }
        return idx
    }

    fun setExpComp(ev: Int) {
        if (!connected || paramsReadOnly.value) return
        val dt = descCache[0x5010]?.dt ?: 3
        Thread {
            try {
                synchronized(camMutex) {
                    val rc = writePropVerified(0x5010, encodeNum(ev.toLong(), dt)) { it.size >= dtSize(dt) && numAt(it, 0, dt) == ev.toLong() }
                    if (rc == 0x2001) {
                        val back = readPropRaw(0x5010)?.let { numAt(it, 0, dt).toInt() } ?: ev
                        mainHandler.post { expComp.value = back; paramHint.value = null }
                        AppLog.i("GPhoto2", "曝光补偿 → $ev 实际 $back")
                    } else stepFailHint("曝光补偿", rc)
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "曝光补偿异常: ${t.message}")
            }
        }.start()
    }

    /* =====================================================================
     *  R9 参数扩展（2026-10-19；grilling 定：四类全上 / 分组平铺 /
     *  释放模式安全子集 / 新参数仅进遥控页）
     *  ---------------------------------------------------------------------
     *  属性码与枚举全部取自影控台 ptp_properties.csv（Z 传文档无此组素材）：
     *    测光      0x500B  2 中央重点 / 3 矩阵 / 4 点测 / 32784 高光重点
     *    优化校准  0xD200  1 标准…11 丰富色调人像 + 101~120 创意档（共 31 值）
     *    释放模式  0x5013  1 单张 / 2 高速连拍 / 32784 低速 / 32785 自拍 /
     *                      32793 扩展高速 / 33024 快速设置位 / 33039 C15 /
     *                      33054 C30 / 33084 C60 / 33144 C120
     *    AutoISO   0xD054  0=关 1=开（u8）；上限 0xD183 = ISO 数值
     *  ⚠️ 路线图原写的「0xD040 开关 + 0xD059 上限」有误：0xD040 在 CSV 中不存在，
     *     0xD059 实为 Center-Weighted Range（中央重点测光范围）。此处按 CSV 勘误。
     *  写值统一走 writePropVerified（Busy 退避 + 读回验证），desc 死通道降级静态表。
     *  释放模式只开放安全子集（单张/高速/低速/自拍）——C15~C120 是高速帧捕获档，
     *  需机身拨盘或快速设置位配合，App 内写入行为未知，故不提供写入口。
     * ===================================================================== */

    private val METER_LABELS = mapOf(
        2L to "中央重点", 3L to "矩阵", 4L to "点测", 32784L to "高光重点"
    )
    private val METER_FALLBACK = listOf(2L, 3L, 4L, 32784L)

    private val PIC_CONTROL_LABELS = mapOf(
        1L to "标准", 2L to "中性", 3L to "鲜艳", 4L to "单色", 5L to "人像", 6L to "风景",
        7L to "扁平", 8L to "自动", 9L to "扁平单色", 10L to "深色调单色", 11L to "丰富色调人像",
        101L to "梦幻", 102L to "清晨", 103L to "流行", 104L to "星期天", 105L to "忧郁",
        106L to "戏剧", 107L to "寂静", 108L to "漂白", 109L to "怀旧", 110L to "纯净",
        111L to "牛仔", 112L to "玩具", 113L to "棕褐", 114L to "蓝色", 115L to "暖色",
        116L to "粉色", 117L to "炭黑", 118L to "石墨", 119L to "双色", 120L to "碳黑",
        // Z6 II 实机 desc 末尾另有 0xC9~0xD1（201~209）九档：CSV 与 Z 传资料均无定义，
        // 按"机身自定义优化校准槽位 C-1…C-9"处理（推断，待机身菜单核对；标错只影响文案）
        201L to "自定义1", 202L to "自定义2", 203L to "自定义3", 204L to "自定义4",
        205L to "自定义5", 206L to "自定义6", 207L to "自定义7", 208L to "自定义8",
        209L to "自定义9"
    )
    /** desc 死通道兜底：8 个基础档（创意档跨机型差异大，只在 desc 可用时出现） */
    private val PIC_CONTROL_FALLBACK = listOf(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L)

    private val RELEASE_LABELS = mapOf(
        1L to "单张", 2L to "高速连拍", 32784L to "低速连拍", 32785L to "自拍",
        32793L to "扩展高速", 33024L to "快速设置位", 33039L to "C15",
        33054L to "C30", 33084L to "C60", 33144L to "C120"
    )
    /** 可写安全子集：常规静态/连拍/自拍（C 系列与拨盘专用档不写） */
    private val RELEASE_SAFE = setOf(1L, 2L, 32784L, 32785L)

    private fun meteringList(): List<Long> =
        descCache[0x500B]?.values?.takeIf { it.isNotEmpty() } ?: METER_FALLBACK

    private fun picControlList(): List<Long> =
        descCache[0xD200]?.values?.takeIf { it.isNotEmpty() } ?: PIC_CONTROL_FALLBACK

    /** 释放模式候选：desc 枚举 ∩ 安全子集（机身当前档不在子集时不出现，UI 另有注记）
     *  ⚠️ 机身处于不可写档（C15~C120 等）时把当前值临时置顶，否则胶囊会谎报"单张"
     *  （index -1 → coerceIn(0) 落到第一个候选）——真实档位必须如实显示。 */
    private fun releaseList(): List<Long> {
        val safe = (descCache[0x5013]?.values?.takeIf { it.isNotEmpty() } ?: RELEASE_LABELS.keys.toList())
            .filter { it in RELEASE_SAFE }
        val cur = releaseMode.value
        return if (cur != null && cur !in safe) listOf(cur) + safe else safe
    }

    /** AutoISO 上限候选：desc 枚举 → desc 区间 → ISO 阶梯（≥200，上限档不涉及扩展低感） */
    private fun autoIsoMaxList(): List<Long> {
        descCache[0xD183]?.values?.takeIf { it.isNotEmpty() }?.let { return it }
        val d = descCache[0xD183]
        if (d != null && d.form == 1 && d.step > 0 && d.max > d.min) {
            val out = ArrayList<Long>()
            var v = d.min
            while (v <= d.max) { out.add(v); v += d.step }
            if (out.isNotEmpty() && out.last() != d.max) out.add(d.max)
            return out
        }
        return ISO_LADDER.filter { it >= 200 }.map { it.toLong() }
    }

    fun meteringLabelOf(code: Long): String = METER_LABELS[code] ?: "0x%04x".format(code)
    fun picControlLabelOf(code: Long): String = PIC_CONTROL_LABELS[code] ?: "0x%04x".format(code)
    fun releaseLabelOf(code: Long): String = RELEASE_LABELS[code] ?: "0x%04x".format(code)

    fun meteringLabel(): String = meteringMode.value?.let { meteringLabelOf(it) } ?: "—"
    fun picControlLabel(): String = picControl.value?.let { picControlLabelOf(it) } ?: "—"
    fun releaseModeLabel(): String = releaseMode.value?.let { releaseLabelOf(it) } ?: "—"
    fun autoIsoMaxLabel(): String = autoIsoMax.value?.toString() ?: "—"

    /** 机身当前释放模式是否落在 App 不可写档（C 系列/拨盘专用档 → UI 注记） */
    fun releaseModeAppLocked(): Boolean = releaseMode.value?.let { it !in RELEASE_SAFE } ?: false

    /** 枚举属性通用写值链：写后验证 → 读回 → 主线程上屏；失败统一提示。
     *  调用方须已持有 camMutex（与既有 writeIsoValue 等保持一致）。 */
    private fun writeEnumProp(prop: Int, code: Long, fallbackDt: Int, name: String, apply: (Long) -> Unit): Int {
        val dt = descCache[prop]?.dt ?: fallbackDt
        val rc = writePropVerified(prop, encodeNum(code, dt)) { it.size >= dtSize(dt) && numAt(it, 0, dt) == code }
        if (rc == 0x2001) {
            val back = readPropRaw(prop)?.let { numAt(it, 0, dt) } ?: code
            mainHandler.post { apply(back); paramHint.value = null }
            AppLog.i("GPhoto2", "$name → 0x%04x 实际 0x%04x".format(code, back))
        } else stepFailHint(name, rc)
        return rc
    }

    fun setMeteringIdx(idx: Int) = writeNewParam(0x500B, meteringList().getOrNull(idx), 4, "测光模式") { meteringMode.value = it }
    fun setPicControlIdx(idx: Int) = writeNewParam(0xD200, picControlList().getOrNull(idx), 4, "优化校准") { picControl.value = it }
    /** 释放模式：选中"当前档"时不写（机身不可写档会回 0x201C，徒增误导性报错） */
    fun setReleaseModeIdx(idx: Int) {
        val code = releaseList().getOrNull(idx) ?: return
        if (code == releaseMode.value) return
        writeNewParam(0x5013, code, 4, "释放模式") { releaseMode.value = it }
    }
    fun setAutoIsoMaxIdx(idx: Int) = writeNewParam(0xD183, autoIsoMaxList().getOrNull(idx), 6, "AutoISO 上限") { autoIsoMax.value = it }

    /** AutoISO 总开关（0xD054 u8：0=关 1=开） */
    fun setAutoIsoOn(on: Boolean) {
        if (!connected || paramsReadOnly.value) return
        Thread {
            try {
                synchronized(camMutex) {
                    writeEnumProp(0xD054, if (on) 1L else 0L, 2, "AutoISO") { autoIsoOn.value = it }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "AutoISO 开关异常: ${t.message}")
            }
        }.start()
    }

    /* ---------- R9.1 P0 参数（2026-10-19）：画质 / 构图 / 成像 / 驱动补完 ----------
     *  跨机型口径来自影控台 CSV，Z6 II 实机 desc 优先；desc 死通道时用下列静态表兜底。
     * ===================================================================== */

    /** 0x5004 图像品质（13 档；★ = 尺寸优先，Nikon 机身 UI 中的「★」小标） */
    private val IMAGE_QUALITY_LABELS = mapOf(
        0L to "JPG 基本", 1L to "JPG 基本★", 2L to "JPG 标准", 3L to "JPG 标准★",
        4L to "JPG 精细", 5L to "JPG 精细★", 7L to "RAW",
        8L to "RAW+JPG 基本", 9L to "RAW+JPG 基本★", 10L to "RAW+JPG 标准",
        11L to "RAW+JPG 标准★", 12L to "RAW+JPG 精细", 13L to "RAW+JPG 精细★"
    )
    private val IMAGE_QUALITY_FALLBACK = IMAGE_QUALITY_LABELS.keys.sorted()

    /** 0xD030 裁切区域（Z6 II 实机 4 档：0=FX 2=DX 4=1:1 5=16:9） */
    private val CROP_LABELS = mapOf(0L to "FX", 2L to "DX", 4L to "1:1", 5L to "16:9")
    private val CROP_FALLBACK = listOf(0L, 2L, 4L, 5L)

    /** 0xD138 减震（0=关 1=标准 2=运动） */
    private val VR_LABELS = mapOf(0L to "关", 1L to "标准", 2L to "运动")
    private val VR_FALLBACK = listOf(0L, 1L, 2L)

    /** 0xD14E 动态 D-Lighting：Z6 II 实机 desc 为 0,2,3,4,**5=超高**,65535=自动（n=6）；
     *  CSV 里的 261/517（超高 1/2）是 Z8/Z9 口径，保留在表里只为跨机型兜底。 */
    private val ADL_LABELS = mapOf(
        0L to "关", 2L to "低", 3L to "标准", 4L to "高", 5L to "超高",
        261L to "超高1", 517L to "超高2", 65535L to "自动"
    )
    private val ADL_FALLBACK = listOf(0L, 2L, 3L, 4L, 5L, 65535L)

    /** 0xD069 连拍最大张数：机身是 1~200 纯区间（desc form=1），滚轮候选只能自建常用档；
     *  当前值不在表内时并入候选，避免胶囊谎报（同 releaseList 的做法）。 */
    private val BURST_FALLBACK = listOf(
        1L, 2L, 3L, 5L, 10L, 15L, 20L, 25L, 30L, 40L, 50L, 60L, 80L, 100L, 120L, 150L, 200L
    )

    /** 0xD068 低速连拍帧率（1~7 fps；实机 n=5，具体档位走 desc） */
    private val CONT_LOW_LABELS = (1L..7L).associateWith { "$it fps" }
    private val CONT_LOW_FALLBACK = (1L..7L).toList()

    /** 演示用 AutoISO 最慢快门序列：**照抄 Z6 II 真机 desc 的 53 个原始值**
     *  （1/4000…1/2.5、1"…30"、最后 0xFFFFFFFF=自动），保证演示与真机档位完全一致 */
    private val DEMO_MIN_SHUTTER: List<Long> = listOf(
        0x10fa0L, 0x10c80L, 0x109c4L, 0x107d0L, 0x10640L, 0x104e2L, 0x103e8L, 0x10320L,
        0x10280L, 0x101f4L, 0x10190L, 0x10140L, 0x100faL, 0x100c8L, 0x100a0L, 0x1007dL,
        0x10064L, 0x10050L, 0x1003cL, 0x10032L, 0x10028L, 0x1001eL, 0x10019L, 0x10014L,
        0x1000fL, 0x1000dL, 0x1000aL, 0x10008L, 0x10006L, 0x10005L, 0x10004L, 0x10003L,
        0xa0019L, 0x10002L, 0xa0010L, 0xa000dL, 0x10001L, 0xd000aL, 0x10000aL, 0x20001L,
        0x19000aL, 0x30001L, 0x40001L, 0x50001L, 0x60001L, 0x80001L, 0xa0001L, 0xd0001L,
        0xf0001L, 0x140001L, 0x190001L, 0x1e0001L, 0xffffffffL
    )

    private fun imageQualityList(): List<Long> =
        descCache[0x5004]?.values?.takeIf { it.isNotEmpty() } ?: IMAGE_QUALITY_FALLBACK
    private fun cropList(): List<Long> =
        descCache[0xD030]?.values?.takeIf { it.isNotEmpty() } ?: CROP_FALLBACK
    private fun vrList(): List<Long> =
        descCache[0xD138]?.values?.takeIf { it.isNotEmpty() } ?: VR_FALLBACK
    private fun adlList(): List<Long> =
        descCache[0xD14E]?.values?.takeIf { it.isNotEmpty() } ?: ADL_FALLBACK
    private fun contLowList(): List<Long> =
        descCache[0xD068]?.values?.takeIf { it.isNotEmpty() } ?: CONT_LOW_FALLBACK

    private fun burstList(): List<Long> {
        val cur = burstNumber.value
        return if (cur != null && cur !in BURST_FALLBACK) (BURST_FALLBACK + cur).sorted() else BURST_FALLBACK
    }

    /** 0xD164 AutoISO 最慢快门：desc 枚举 53 档，Nikon 未公开编码，但 Z6 II 实测 53 值全部符合
     *  **快门标准编码 `分子 << 16 | 分母`**（与 0xD100 快门同一套）：
     *    `1/100 → 0x00010064`、`1/2.5 → 0x000A0019`、`1.3" → 0x000D000A`、`30" → 0x001E0001`、
     *    `0xFFFFFFFF → 自动`。解不出来（num/den 为 0）才退回 hex，不编造快门值。 */
    private fun autoIsoMinShutterList(): List<Long> =
        descCache[0xD164]?.values?.takeIf { it.isNotEmpty() } ?: emptyList()

    private fun shortNum(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else String.format(java.util.Locale.US, "%.1f", v)

    fun autoIsoMinShutterLabelOf(code: Long): String {
        if (code == 0xFFFFFFFFL || code == 0x7FFFFFFFL) return "自动"
        val num = (code ushr 16) and 0xFFFF
        val den = code and 0xFFFF
        if (num == 0L || den == 0L) return "0x%08x".format(code)
        return if (num < den) "1/${shortNum(den.toDouble() / num)}"
        else "${shortNum(num.toDouble() / den)}\""
    }

    fun imageQualityLabelOf(code: Long): String = IMAGE_QUALITY_LABELS[code] ?: "0x%02x".format(code)
    fun cropLabelOf(code: Long): String = CROP_LABELS[code] ?: "0x%02x".format(code)
    fun vrLabelOf(code: Long): String = VR_LABELS[code] ?: "0x%02x".format(code)
    fun adlLabelOf(code: Long): String = ADL_LABELS[code] ?: "0x%04x".format(code)
    fun contLowLabelOf(code: Long): String = CONT_LOW_LABELS[code] ?: "$code fps"
    fun burstLabelOf(code: Long): String = "$code 张"

    fun imageQualityLabel(): String = imageQuality.value?.let { imageQualityLabelOf(it) } ?: "—"
    fun cropLabel(): String = cropArea.value?.let { cropLabelOf(it) } ?: "—"
    fun adlLabel(): String = activeDLighting.value?.let { adlLabelOf(it) } ?: "—"
    fun vrLabel(): String = vibrationReduction.value?.let { vrLabelOf(it) } ?: "—"
    fun autoIsoMinShutterLabel(): String = autoIsoMinShutter.value?.let { autoIsoMinShutterLabelOf(it) } ?: "—"
    fun burstLabel(): String = burstNumber.value?.let { burstLabelOf(it) } ?: "—"
    fun contLowLabel(): String = contLowSpeed.value?.let { contLowLabelOf(it) } ?: "—"

    fun setImageQualityIdx(idx: Int) =
        writeNewParam(0x5004, imageQualityList().getOrNull(idx), 2, "图像品质") { imageQuality.value = it }
    fun setCropIdx(idx: Int) =
        writeNewParam(0xD030, cropList().getOrNull(idx), 2, "裁切区域") { cropArea.value = it }
    fun setDlIdx(idx: Int) =
        writeNewParam(0xD14E, adlList().getOrNull(idx), 4, "动态D-Lighting") { activeDLighting.value = it }
    fun setVrIdx(idx: Int) =
        writeNewParam(0xD138, vrList().getOrNull(idx), 2, "减震") { vibrationReduction.value = it }
    fun setAutoIsoMinShutterIdx(idx: Int) =
        writeNewParam(0xD164, autoIsoMinShutterList().getOrNull(idx), 6, "AutoISO 最慢快门") { autoIsoMinShutter.value = it }
    fun setBurstIdx(idx: Int) =
        writeNewParam(0xD069, burstList().getOrNull(idx), 2, "连拍最大张数") { burstNumber.value = it }
    fun setContLowIdx(idx: Int) =
        writeNewParam(0xD068, contLowList().getOrNull(idx), 2, "低速连拍") { contLowSpeed.value = it }

    /** 新参数写值统一入口（线程 + camMutex 包裹；code 为空直接忽略） */
    private fun writeNewParam(prop: Int, code: Long?, fallbackDt: Int, name: String, apply: (Long) -> Unit) {
        if (!connected || paramsReadOnly.value) return
        if (code == null) return
        Thread {
            try {
                synchronized(camMutex) { writeEnumProp(prop, code, fallbackDt, name, apply) }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "$name 写值异常: ${t.message}")
            }
        }.start()
    }

    /** 步进失败 → 面板底部提示（0x201F 额外置只读态，禁用全部步进） */
    private fun stepFailHint(name: String, rc: Int) {
        AppLog.w("GPhoto2", "$name 设置失败 rc=0x${(rc and 0xFFFF).toString(16)}")
        val hint = when {
            rc == 0x201F -> {
                paramsReadOnly.value = true
                "Wi-Fi 连接下相机不支持修改参数，请改用 USB 连接"
            }
            rc == 0x2019 -> "相机正忙，请稍后再试"
            isPropCompatError(rc) -> "当前模式不支持调节$name，请检查模式转盘或镜头光圈环"
            else -> "$name 设置失败 (0x${(rc and 0xFFFF).toString(16)})"
        }
        mainHandler.post { paramHint.value = hint }
    }

    /** 属性不兼容类错误（ZENCHE 同款集合）：快门回退链才允许换下一个属性 */
    private fun isPropCompatError(rc: Int) = rc in intArrayOf(0x2005, 0x200A, 0x200F, 0x201C, 0x201D)

    /** 秒值 → 机身原标法（最近档匹配；相机值不在阶梯上时退回通用格式化） */
    fun shutterLabel(sec: Double): String {
        if (!sec.isFinite() || sec <= 0.0) return "—"
        var best: ShutterStep? = null; var bd = Double.MAX_VALUE
        for (s in SHUTTER_LADDER) {
            val d = Math.abs(s.sec - sec) / sec
            if (d < bd) { bd = d; best = s }
        }
        if (best != null && bd < 0.05) return best.label
        return if (sec >= 1.0) "%.1f″".format(sec) else "1/${Math.round(1.0 / sec)}"
    }

    /* ---------- 快门触发 ---------- */
    /** 拍摄模式：true=自动对焦后拍摄（0x100E，实测相机先 AF 合焦后释放）；
     *  false=直接拍摄（0x9207 [0xFFFFFFFF,0]，不对焦立即拍，照片仍进卡）。 */
    val shootAf = mutableStateOf(true)

    /** 拍摄后写卡等待 + 列表刷新专用单线程（连拍多张排队执行，不阻塞快门） */
    private val refreshExec = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun capturePhoto() {
        if (shutterBusy.value) return
        if (demoMode.value) {
            // 演示：假写卡延时 → 新"照片"插入列表顶部（演练拍后增量刷新 + 容量减少）
            shutterBusy.value = true
            captureEvent.value = Pair(captureSeq.incrementAndGet(),
                if (shootAf.value) "演示模式：AF + 快门已模拟" else "演示模式：快门已模拟")
            Thread {
                try { Thread.sleep(1200) } catch (_: InterruptedException) {}
                mainHandler.post {
                    shutterBusy.value = false
                    addDemoCapturedRow()
                }
            }.start()
            return
        }
        if (!connected) return
        shutterBusy.value = true
        val af = shootAf.value
        Thread {
            var ok = false
            var msg: String
            var code = 0
            try {
                code = fireShutterOnce(af)
                if (code == 0x2001) {
                    ok = true
                    msg = if (captureRefreshOn.value) "拍摄成功 · 已存入存储卡，正在刷新列表…"
                          else "拍摄成功 · 已存入存储卡"
                } else {
                    msg = shutterFailMsg(code, af)
                }
            } catch (t: Throwable) {
                msg = "拍摄失败：${t.message ?: "传输异常"}"
            }
            mainHandler.post { shutterBusy.value = false }   // 快门指令返回即解锁：连拍不等写卡/刷新
            if (!ok || captureBubbleOn.value) {
                val ev = Pair(captureSeq.incrementAndGet(), msg)
                mainHandler.post { captureEvent.value = ev }
            }
            AppLog.i("GPhoto2", "遥控拍摄: ok=$ok code=0x${(code and 0xFFFF).toString(16)}")
            if (ok) refreshAfterCapture()
        }.start()
    }

    /** 发一次快门（含"取景态被拒 → 暂停拉帧重试一次"），返回 PTP 响应码。
     *  单张与连拍共用；**只发指令，不刷新列表**（连拍时每次刷新会把通道压死）。 */
    private fun fireShutterOnce(af: Boolean): Int {
        fun fire(): Int = if (af) {
            usbSession?.initiateCapture() ?: GPhoto2Bridge.nativeCaptureNative()
        } else {
            usbSession?.captureDirect() ?: GPhoto2Bridge.nativeCapture2Native(-1, 0)
        }
        var code = synchronized(camMutex) { fire() }
        // 取景中失败：暂停拉帧重试一次（部分固件取景态拒拍；ZENCHE 同款拆流思路的轻量版）
        // ⚠️ 0x2019（相机忙）不走这条：它是"上一张还在写卡"，暂停取景 300ms 纯属白等，
        //    交给连拍循环按节奏重试（2026-10-20 实测：带这条时每张要多花 300ms）
        if (code != 0x2001 && code != 0x2019 && lvThreadRunning) {
            lvPause = true
            try {
                Thread.sleep(300)
                code = synchronized(camMutex) { fire() }
            } finally { lvPause = false }
            AppLog.i("GPhoto2", "取景态拒拍 → 暂停取景重试: code=0x${(code and 0xFFFF).toString(16)}")
        }
        return code
    }

    private fun shutterFailMsg(code: Int, af: Boolean): String = when {
        code == 0x2019 -> "相机正忙，请稍后再拍"
        code == 0x2005 -> "当前模式不支持遥控快门"
        // 0x2002=GeneralError：AF 模式下实测为对焦未合焦被相机拒绝
        code == 0x2002 && af -> "未合焦，已取消拍摄（可改用直拍模式）"
        code == 0x201D -> "相机拒绝了直拍指令 (0x201D)"
        code == -1 || code == -2 -> "拍摄失败：连接已中断"
        else -> "拍摄失败 (0x${(code and 0xFFFF).toString(16)})"
    }

    /** 拍后刷新（后台单线程排队）：先试增量（只拉新对象），失败/通道不可用再回退全量枚举。
     *  Wi-Fi 事件由原生缓冲统一汇总（0x941c 保活与 0x90c7 谁消费都入缓冲），无需挂起保活。 */
    private fun refreshAfterCapture() {
        refreshExec.execute {
            try {
                // Wi-Fi 事件的 ObjectAdded 在拍进卡模式下多为 SDRAM 临时 id
                // （0x1014 查无此对象），不可作差集依据 → 统一走 0x9434 全表差集：
                // 表由相机在写卡完成时维护，差集即真新照片，天然等写完。
                val handles: List<Int>? = if (usbSession != null) waitForCaptureHandles() else wifiDiffRefresh()
                AppLog.i("GPhoto2", "拍后刷新: handles=${handles?.size ?: "null(通道不可用)"}")
                if (handles.isNullOrEmpty() || !appendNewObjects(handles)) {
                    AppLog.i("GPhoto2", "增量不可用 → 回退全量枚举")
                    Thread.sleep(if (usbSession != null) 4000 else 3000)
                    if (captureRefreshOn.value) {
                        try { listFiles() } catch (t: Throwable) {
                            AppLog.w("GPhoto2", "拍摄后刷新失败: ${t.message}")
                        }
                    }
                }
                refreshStatus()            // T3：拍后状态可能变化（曝光模式/AutoISO 等）
            } catch (_: Throwable) {}
        }
    }

    /* ---------- 机身快门拍摄 → 自动刷新列表（2026-10-24 用户要求）----------
     * 实测（Z6 II / USB）：机身拍一张，事件轮询收到 **0x400D CaptureComplete**，p=0、**不带句柄**；
     * 而 App 自己拍摄收到的是 0x4002/0xC101 ObjectAdded（带句柄，走 waitForCaptureHandles）。
     * 所以这条路径只能：防抖 → 用 0x9434 全表取句柄做差集 → 增量插行（不动已有行，滚动位置不跳）。
     * Wi-Fi 侧 nativeEventPollNative 未把事件码暴露给 Kotlin，此功能目前只对 USB 生效。 */
    @Volatile private var bodyShotSeq = 0
    @Volatile private var bodyShotScheduled = false

    private fun onBodyCaptureComplete() {
        if (shutterBusy.value) return          // App 自己拍的：有独立刷新路径，别抢
        if (!captureRefreshOn.value) return    // 沿用「拍摄后自动刷新照片列表」开关
        bodyShotSeq++
        if (bodyShotScheduled) return          // 静默窗已在跑，只累加计数（连拍合并）
        bodyShotScheduled = true
        Thread {
            var last = -1
            while (last != bodyShotSeq) {      // 1.2s 内没有新事件 = 这一轮拍完了
                last = bodyShotSeq
                try { Thread.sleep(1200) } catch (_: InterruptedException) { break }
            }
            bodyShotScheduled = false
            refreshAfterBodyCapture()
        }.apply { name = "body-shot-debounce"; start() }
    }

    private fun refreshAfterBodyCapture() {
        refreshExec.execute {
            try {
                // USB：等 0.8s（0x400D 早于写卡）后拉 0x9434 全表做差集
                // Wi-Fi：wifiDiffRefresh 内部自带 1.5s 起步 + 15s 轮询等写卡完成
                val fresh: List<Int> = if (usbSession != null) {
                    Thread.sleep(800)
                    val table = synchronized(camMutex) { usbSession?.enumerate() } ?: return@execute
                    table.split('|').mapNotNull { tok ->
                        tok.substringBefore(':').trim().toIntOrNull()
                    }.filter { !rowByHandle.containsKey(it) }
                } else {
                    wifiDiffRefresh() ?: return@execute
                }
                AppLog.i("GPhoto2", "机身拍摄：新增 ${fresh.size} 个句柄")
                if (fresh.isEmpty()) return@execute        // 还没写完卡：这一轮不刷，用户可手动刷新
                if (!appendNewObjects(fresh)) {
                    Thread.sleep(2000)
                    try { listFiles() } catch (t: Throwable) {
                        AppLog.w("GPhoto2", "机身拍摄刷新回退全量失败", t)
                    }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "机身拍摄刷新失败", t)
            }
        }
    }

    /* ---------- 连拍（遥控页大快门按住即连发） ---------- */

    /** 连拍进行中（UI 用它把快门换成"已拍 N 张"） */
    val burstActive = mutableStateOf(false)
    val burstCount = mutableStateOf(0)
    @Volatile private var burstWanted = false

    /** 连发间隔：PTP 一次往返才是真正瓶颈（Wi-Fi 单次 100~250ms），这里只留一点喘息，
     *  太密会撞 0x2019 busy。机身释放模式建议 CH；CL 也能连，只是每张都按一次快门。 */
    private val BURST_GAP_MS = 40L

    /** 按住快门：开始连发（松手由 stopBurst 停）。上限 = 机身「连拍最大张数」0xD069。
     *  ⚠️ 这是 App 端连发（循环 0x100E / 0x9207），不是机身 CH——0x100E 一次只释放一次，
     *  所以速度受 PTP 往返限制（Wi-Fi 约 3~5 张/秒、USB 更快），做不到机身 12fps。 */
    fun startBurst() {
        if (burstActive.value || !connected || paramsReadOnly.value) return
        if (demoMode.value) {
            // 演示：假连拍 5 张（每张也插一格假照片，演练列表增量）
            burstWanted = true
            burstActive.value = true
            burstCount.value = 0
            Thread {
                var i = 0
                while (burstWanted && i < 5) {
                    i++
                    val n = i
                    mainHandler.post { burstCount.value = n; addDemoCapturedRow() }
                    try { Thread.sleep(150) } catch (_: InterruptedException) { break }
                }
                burstWanted = false
                mainHandler.post {
                    burstActive.value = false
                    captureEvent.value = Pair(captureSeq.incrementAndGet(), "演示模式：连拍 $i 张已模拟")
                }
            }.start()
            return
        }
        val max = (burstNumber.value ?: 200L).toInt().coerceAtLeast(1)
        val af = shootAf.value
        AppLog.i("GPhoto2", "连拍: startBurst 按住开始 (max=$max af=$af)")
        burstWanted = true
        burstActive.value = true
        burstCount.value = 0
        Thread {
            var n = 0
            var abortMsg: String? = null
            val tStart = System.currentTimeMillis()
            // 连拍第一张按用户设置决定是否 AF（跟机身一样：首张合焦后锁焦连拍），
            // 后续走 0x9207 直拍——0x100E 每张都要等 AF，实测 2 秒只出 2 张
            var firstShot = true
            try {
                while (burstWanted && connected && n < max) {
                    val useAf = af && firstShot
                    val code = try { fireShutterOnce(useAf) } catch (t: Throwable) { -2 }
                    if (code == 0x2001) {
                        firstShot = false
                        n++
                        mainHandler.post { burstCount.value = n }
                    } else if (code == 0x2019) {
                        // 相机忙（写卡/缓存未清）：不退，等一会儿再按
                        try { Thread.sleep(160) } catch (_: InterruptedException) { break }
                    } else {
                        abortMsg = shutterFailMsg(code, af)
                        break
                    }
                    try { Thread.sleep(BURST_GAP_MS) } catch (_: InterruptedException) { break }
                }
            } finally {
                burstWanted = false
                mainHandler.post {
                    burstActive.value = false
                    captureEvent.value = Pair(captureSeq.incrementAndGet(),
                        abortMsg ?: "连拍结束 · 共 $n 张")
                }
                val dt = System.currentTimeMillis() - tStart
                AppLog.i("GPhoto2", "连拍结束: $n 张 用时 ${dt}ms (${if (dt > 0) n * 1000L / dt else 0} 张/秒) abort=${abortMsg ?: "-"}")
                if (n > 0) refreshAfterCapture()
            }
        }.apply { isDaemon = true; name = "burst" }.start()
    }

    /** 松手：停止连发（当前这一张拍完就退，不会打断曝光） */
    fun stopBurst() {
        AppLog.i("GPhoto2", "连拍: stopBurst (松手) 已拍 ${burstCount.value} 张")
        burstWanted = false
        if (demoMode.value) burstActive.value = false
    }

    /** 取拍后新对象句柄（USB）：**读事件线程的缓冲**，不再自己发 0x90c7 ——
     *  事件线程是唯一消费方，两边都读会互相把事件抢走。
     *  ⚠️ 同一对象可能同时发 0x4002 与 0xC101 两条事件 → LinkedHashSet 去重
     *  （曾因重复句柄进列表触发 LazyGrid key 重复闪退）。命中后留 1.2s 静默窗
     *  收集连拍余量；空列表 = 超时（调用方回退全量）。 */
    private fun waitForCaptureHandles(): List<Int> {
        val deadline = System.currentTimeMillis() + 15_000
        var lastHit = 0L
        val got = LinkedHashSet<Int>()
        while (System.currentTimeMillis() < deadline) {
            if (usbSession == null) return got.toList()      // 会话已断
            val drained = synchronized(usbPendingHandles) {
                val l = usbPendingHandles.toList(); usbPendingHandles.clear(); l
            }
            if (drained.isNotEmpty()) {
                got.addAll(drained)
                lastHit = System.currentTimeMillis()
            }
            if (lastHit > 0 && System.currentTimeMillis() - lastHit > 1200) break
            Thread.sleep(120)
        }
        return got.toList()
    }

    /** Wi-Fi 拍后差集刷新：0x9434 全表 ∖ rowByHandle = 新照片句柄（写卡完成才入表）。
     *  返回 null = 表拉取失败（回退全量）；空列表 = 窗口内没等到新照片（回退全量兜底）。 */
    private fun wifiDiffRefresh(): List<Int>? {
        try { Thread.sleep(1500) } catch (_: InterruptedException) { return null }   // 写卡起步
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline && connected) {
            val table = synchronized(camMutex) { GPhoto2Bridge.nativeStampTableNative() }
                ?: return null
            val fresh = ArrayList<Int>()
            for (tok in table.split('|')) {
                if (tok.isBlank()) continue
                val h = tok.substringBefore(':').trim().toIntOrNull() ?: continue
                if (!rowByHandle.containsKey(h)) fresh.add(h)
            }
            if (fresh.isNotEmpty()) return fresh
            try { Thread.sleep(1200) } catch (_: InterruptedException) { return null }
        }
        return emptyList()
    }

    /** 视频对象拿不到 0x1014（返 0x200A）→ 从 0x9434 时间戳表合成一行 `"h:stamp:VID"`。
     *  表里没有该句柄 = 不是媒体文件 → 返回 null（调用方回退全量枚举）。
     *  录像结束后的增量刷新就走这条：newMov 句柄只在表里、0x1014 一问就失败。 */
    private fun videoLineFromStampTable(handle: Int): String? {
        val table = synchronized(camMutex) { GPhoto2Bridge.nativeStampTableNative() } ?: return null
        for (tok in table.split('|')) {
            if (tok.isBlank()) continue
            val h = tok.substringBefore(':').trim().toIntOrNull() ?: continue
            if (h != handle) continue
            val stamp = tok.substringAfter(':', "").substringBefore(':').trim()
            if (stamp.length >= 15) return "$h:$stamp:VID"
        }
        return null
    }

    /** 拍摄后增量刷新：ObjectAdded 句柄 → 单对象信息行 → 追加进列表（不全量枚举）。
     *  行格式与 listFilesInner 解析同源（"h:stamp:type[:fname]"）；新行内存重排序，
     *  与全量枚举的排序规则一致。返回 false = 拉取失败（调用方回退全量）。 */
    private fun appendNewObjects(handles: List<Int>): Boolean {
        val parsed = synchronized(camMutex) {
            val lines = ArrayList<String>(handles.size)
            val seen = HashSet<Int>()                              // 局部去重：handles 本身可能含重复事件
            for (h in handles) {
                if (!seen.add(h)) continue
                if (rowByHandle.containsKey(h)) continue           // 重复事件/上次已入列
                val line = usbSession?.objectInfoLine(h) ?: GPhoto2Bridge.nativeObjectInfoNative(h)
                // 视频 0x1014 必失败 → 改从 0x9434 表合成 VID 行（录像结束的增量刷新依赖这条）
                val finalLine = line ?: videoLineFromStampTable(h)
                if (finalLine == null) { AppLog.w("GPhoto2", "增量 info($h) 失败 → 回退全量"); return false }
                lines.add(finalLine)
            }
            if (lines.isEmpty()) return true
            lines.mapNotNull { row ->
                val p = row.split(':', limit = 4)
                if (p.size < 3) return@mapNotNull null
                val handle = p[0].toIntOrNull() ?: return@mapNotNull null
                if (rowByHandle.containsKey(handle)) return@mapNotNull null   // 双保险去重
                val stamp = p[1]
                var type = p[2].uppercase()
                if (type == "VID") {
                    type = probeContainerType(handle)
                    if (type.isEmpty()) return@mapNotNull null
                }
                val fileNo = p.getOrNull(3)?.substringBeforeLast('.')
                val seq = p[0].takeLast(4).padStart(4, '0')
                val name = when (type) {
                    "JPG" -> "IMG_${stamp}_$seq.jpg"
                    "NEF" -> "IMG_${stamp}_$seq.nef"
                    "MOV" -> "VID_${stamp}_$seq.mov"
                    else -> "VID_${stamp}_$seq.mp4"
                }
                PhotoRow(name, handle, type, stamp, fileNo)
            }
        }
        if (parsed.isEmpty()) return true
        parsed.forEach { rowByHandle[it.handle] = it }
        // 主线程原子提交：杜绝 IO 线程与 Compose 组合并发写 SnapshotStateList
        runOnMain {
            photoRows.addAll(parsed)
            photoRows.sortWith(
                compareByDescending<PhotoRow> { it.stamp }
                    .thenByDescending { it.captureSeq() }
                    .thenBy { if (it.type.equals("NEF", true)) 1 else 0 }
            )
            dedupePhotoRows()
            rebuildRowIndex()
            refreshPairRows()
            if (chunkedLoad.value) displayLimit.value += parsed.size
        }
        startPreviewLoading(parsed)
        if (protScanState.value != "running") startProtectionScan(parsed)
        AppLog.i("GPhoto2", "增量刷新 +${parsed.size}")
        return true
    }

    /** 防御性全表句柄去重：任何写入路径的并发交错都可能在 photoRows 留下重复
     *  句柄 → LazyGrid key 重复直接闪退。发现重复时保留首条、剔除其余并落日志。 */
    private fun dedupePhotoRows() {
        val dedup = photoRows.distinctBy { it.handle }
        if (dedup.size == photoRows.size) return
        val dupKeys = photoRows.groupBy { it.handle }.filter { it.value.size > 1 }.keys
        AppLog.w("GPhoto2", "photoRows 重复句柄 ${photoRows.size - dedup.size} 条（$dupKeys）→ 去重")
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot {
            photoRows.clear()
            photoRows.addAll(dedup)
        }
    }

    private val ISO_LADDER = intArrayOf(
        64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000,
        2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600, 32000,
        40000, 51200, 64000, 102400
    )
    private val AP_LADDER = intArrayOf(   // f×100，1/3 档（f/1.2 … f/32）
        120, 140, 160, 180, 200, 220, 250, 280, 320, 350, 400, 450, 500, 560, 630, 710,
        800, 900, 1000, 1100, 1300, 1400, 1600, 1800, 2000, 2200, 2500, 2800, 3200
    )
    /** 快门阶梯：Z6 II 机身实测挡位（2026-10-17 用户逐档确认）。
     *  长曝段无 3/3.2s（4″→2.5″ 直达）；亚秒段全为 1/x 标法（1/1.3、1/1.6、
     *  1/2.5、1/3），非 0.8/0.6/0.4/0.3。label = 机身原标法。
     *  ⚠️ 0xd100 编码实证：相机把 1.6″ 报告为 0x0010000a=16/10——**小数挡
     *  分母固定 10**（1.3″=13/10、2.5″=25/10、1/1.3=10/13），不约分。 */
    private class ShutterStep(val num: Int, val den: Int, val label: String) {
        val sec: Double get() = num.toDouble() / den
    }
    private val SHUTTER_LADDER = listOf(
        ShutterStep(30, 1, "30″"), ShutterStep(25, 1, "25″"), ShutterStep(20, 1, "20″"),
        ShutterStep(15, 1, "15″"), ShutterStep(13, 1, "13″"), ShutterStep(10, 1, "10″"),
        ShutterStep(8, 1, "8″"), ShutterStep(6, 1, "6″"), ShutterStep(5, 1, "5″"),
        ShutterStep(4, 1, "4″"), ShutterStep(25, 10, "2.5″"), ShutterStep(2, 1, "2″"),
        ShutterStep(16, 10, "1.6″"), ShutterStep(13, 10, "1.3″"), ShutterStep(1, 1, "1″"),
        ShutterStep(10, 13, "1/1.3"), ShutterStep(10, 16, "1/1.6"), ShutterStep(1, 2, "1/2"),
        ShutterStep(10, 25, "1/2.5"), ShutterStep(1, 3, "1/3"), ShutterStep(1, 4, "1/4"),
        ShutterStep(1, 5, "1/5"), ShutterStep(1, 6, "1/6"), ShutterStep(1, 8, "1/8"),
        ShutterStep(1, 10, "1/10"), ShutterStep(1, 13, "1/13"), ShutterStep(1, 15, "1/15"),
        ShutterStep(1, 20, "1/20"), ShutterStep(1, 25, "1/25"), ShutterStep(1, 30, "1/30"),
        ShutterStep(1, 40, "1/40"), ShutterStep(1, 50, "1/50"), ShutterStep(1, 60, "1/60"),
        ShutterStep(1, 80, "1/80"), ShutterStep(1, 100, "1/100"), ShutterStep(1, 125, "1/125"),
        ShutterStep(1, 160, "1/160"), ShutterStep(1, 200, "1/200"), ShutterStep(1, 250, "1/250"),
        ShutterStep(1, 320, "1/320"), ShutterStep(1, 400, "1/400"), ShutterStep(1, 500, "1/500"),
        ShutterStep(1, 640, "1/640"), ShutterStep(1, 800, "1/800"), ShutterStep(1, 1000, "1/1000"),
        ShutterStep(1, 1250, "1/1250"), ShutterStep(1, 1600, "1/1600"), ShutterStep(1, 2000, "1/2000"),
        ShutterStep(1, 2500, "1/2500"), ShutterStep(1, 3200, "1/3200"), ShutterStep(1, 4000, "1/4000"),
        ShutterStep(1, 5000, "1/5000"), ShutterStep(1, 6400, "1/6400"), ShutterStep(1, 8000, "1/8000")
    )

    /* =====================================================================
     *  实时取景 / 遥控拍摄（任务 6；grilling A/A/A + B门移出，2026-10-17）
     *  取景流：0x9201 开启 → 循环 0x9203 拉帧（只保留最新帧）→ 0x9202 关闭。
     *  Wi-Fi 0x9203 可用性未实证 → 首启探针，被拒则遥控页降级提示。
     *  独占操作经 withLvPaused 暂停拉帧（相机保持取景态，ZENCHE 同款护栏；
     *  camMutex 保证事务级互斥，暂停只为抢带宽）。录像 0x920a/b 文件留卡。
     * ===================================================================== */
    val remoteOpen = mutableStateOf(false)
    val lvSupported = mutableStateOf<Boolean?>(null)   // null=探测中；false=通道不支持（页内降级提示）
    val lvActive = mutableStateOf(false)
    val lvFrame = mutableStateOf<android.graphics.Bitmap?>(null)
    /** 取景画面宽高比（= 最近一帧实测像素比，**持久化**）。
     *  用户定（2026-10-22）：进拍摄页第一帧到达前就用正确比例，避免每次都先铺 4:3 再跳一下；
     *  换画幅/切 DX/改取景尺寸导致比例变化时，UI 侧用动画过渡（不再跳变）。
     *  默认 3:2（Z6 II FX 口径），首次连接若不符会在首帧到达后自动校正并记住。 */
    val lvFrameAspect = mutableStateOf(
        prefs.getFloat("lv_frame_aspect", 3f / 2f).let { if (it in 0.3f..4f) it else 3f / 2f }
    )
    /** 取景实测帧率（2s 统计窗口，取景框右上角显示；停流置 null → 角标消失） */
    val lvFps = mutableStateOf<Float?>(null)
    val lvText = mutableStateOf("")
    val movieRecording = mutableStateOf(false)
    /** R15 录制已进行秒数（录制中每秒刷新；停止/断线归 0） */
    val movieElapsedSec = mutableStateOf(0)
    /** R15 相机档位：true=视频档（0xD1A6=1）/ false=照片档 / null=未知（读不到） */
    val camVideoMode = mutableStateOf<Boolean?>(null)
    @Volatile private var movieBusy = false
    @Volatile private var movieStartAt = 0L
    /** 录制计时器：每秒把 movieElapsedSec 推一格（停止时把自己从队列摘掉） */
    private val movieTick = object : Runnable {
        override fun run() {
            if (!movieRecording.value) { movieElapsedSec.value = 0; return }
            movieElapsedSec.value = ((System.currentTimeMillis() - movieStartAt) / 1000L).toInt()
            mainHandler.postDelayed(this, 1000L)
        }
    }
    val focusStep = mutableStateOf(2)                  // 对焦步长档 1/2/3 → MF 步进量
    /** MF 面板底部提示（写值被拒/通道不支持时给用户看得见的反馈，null = 无提示） */
    val focusHint = mutableStateOf<String?>(null)
    @Volatile private var lvPause = false
    @Volatile private var lvThreadRunning = false
    private var lvThread: Thread? = null
    /** 取景线程代数：setLvEnabled/closeRemote 快速关开时旧线程凭代数退出，绝不复活 */
    private val lvGen = java.util.concurrent.atomic.AtomicInteger(0)
    /** 当前拥有相机取景态的会话代数（0=无活跃会话；用于防止旧线程退出时误杀新会话） */
    private val lvActiveGen = java.util.concurrent.atomic.AtomicInteger(0)

    /* ---------- 拍摄设置（设置页「拍摄」分区） ---------- */
    val captureRefreshOn = mutableStateOf(prefs.getBoolean("set_capture_refresh", true))
    val lvEcoOn = mutableStateOf(prefs.getBoolean("set_lv_eco", false))
    val captureBubbleOn = mutableStateOf(prefs.getBoolean("set_capture_bubble", true))
    fun setCaptureRefresh(on: Boolean) { captureRefreshOn.value = on; prefs.edit().putBoolean("set_capture_refresh", on).apply() }
    fun setLvEco(on: Boolean) { lvEcoOn.value = on; prefs.edit().putBoolean("set_lv_eco", on).apply() }
    fun setCaptureBubble(on: Boolean) { captureBubbleOn.value = on; prefs.edit().putBoolean("set_capture_bubble", on).apply() }

    /* ---------- 遥控页构图网格（CompositionGrid，类型持久化） ---------- */
    val remoteGrid = mutableStateOf(prefs.getInt("remote_grid", 0))   // GridType.ordinal，0=关
    fun setRemoteGrid(t: Int) { remoteGrid.value = t; prefs.edit().putInt("remote_grid", t).apply() }

    /* ---------- R7 机身水平仪（0xD067，INT32 Q16.16 /65536=度，模 360 归一 ±180） ----------
     *  ⚠️ 属性码勘误（2026-10-18 23:20 pcap 实证）：Z 传文档"0xD057(53351)"系十进制/十六进制
     *  混写——53351 = **0xD067**；0xD057(53335) 相机两通道均拒 0x200A。GetDevicePropDesc(0xD067)
     *  Wi-Fi 实证返回 INT32 CurrentValue（85198=1.30°；360.08°≡0.08° 模 360 回绕）。
     *  取景期间 200ms 轮询（5fps，2026-10-21 用户定；原为 500ms 低频）；**独立开关**（2026-10-18 用户定），
     *  遥控页构图面板内切换，开才轮询+叠加。
     *  属性单读必须无自愈（readPropOnce），被拒一次即锁停本会话轮询，否则 withRecovery
     *  会话重建风暴会把取景帧全部冲掉（2026-10-18 实机事故）。 */
    val lvLevelDeg = mutableStateOf<Float?>(null)   // 水平角（0xD067 单轴，Q16.16），null=无数据
    @Volatile private var lvLevelSupported = true    // 会话级锁存：0xD067 被拒一次即停轮询
    @Volatile private var lvHeaderLogged2: Int? = null  // 首帧响应长度日志
    val lvLevelOn = mutableStateOf(prefs.getBoolean("set_lv_level", true))
    fun setLvLevel(on: Boolean) { lvLevelOn.value = on; prefs.edit().putBoolean("set_lv_level", on).apply() }

    /* ---------- 取景叠加：直方图 + 峰值对焦（2026-10-23，遥控页顶栏两个图标） ----------
     *  两者都在**取景线程**里从同一帧降采样算（见 processLvOverlays），UI 只画结果。
     *  直方图是纯统计（便宜）；峰值对焦是 App 端 Sobel 边缘检测（贵，关掉即零开销），
     *  与机身 0xD1B9 的峰值对焦是两件事 —— 那个只作用于机身屏幕/EVF，PTP 取景流不带。 */
    /** 直方图模式：0=关 1=亮度 2=RGB（左下角小窗） */
    val histMode = mutableStateOf(prefs.getInt("set_hist_mode", 0))
    fun setHistMode(m: Int) { histMode.value = m; prefs.edit().putInt("set_hist_mode", m).apply() }
    /** 峰值对焦：开关 + 颜色索引（0红 1白 2黄 3蓝）+ 灵敏度（0低 1中 2高） */
    val peakOn = mutableStateOf(prefs.getBoolean("set_peak_on", false))
    /** 峰值是不是"进 MF 时自动开的"：离开 MF 时只收回这种自动开的，用户手动开的不动 */
    @Volatile private var peakAutoOn = false
    /** 上一次同步时的 MF 状态（null=还没同步过）：只在**跨档**那一刻动作，
     *  否则 30s 状态轮询每次都调 syncPeakWithFocus 会把用户手动关掉的峰值反复打开 */
    private var lastFocusWasMf: Boolean? = null
    fun setPeakOn(on: Boolean) {
        peakOn.value = on
        peakAutoOn = false      // 用户手动操作过 → 此后不再由对焦模式自动收回
        prefs.edit().putBoolean("set_peak_on", on).apply()
    }

    /** 对焦模式变化后同步峰值（照片 0xD061 / 视频 0xD1FA 两条路径都走这里）：
     *  **切到 MF 自动开**（手对焦需要看合焦点）；离开 MF 只关掉"自动开的"那一次，
     *  用户自己开着的保持不动。只在跨档瞬间动作，轮询重复读到同一个模式不触发。
     *  ⚠️ 自动开关**不写 prefs**：`set_peak_on` 只记录用户手动选择，否则"进 MF 自动开"
     *  会把用户原本关着的偏好在后台改掉，下次启动就莫名其妙开着。 */
    private fun syncPeakWithFocus() {
        val mf = if (camVideoMode.value == true) videoFocusIsMf() else focusMode.value == 0x04L
        val was = lastFocusWasMf
        lastFocusWasMf = mf
        if (was == mf) return
        if (mf) {
            if (!peakOn.value) {
                peakOn.value = true
                peakAutoOn = true
                AppLog.i("GPhoto2", "对焦模式切到 MF → 自动开启峰值对焦（仅本次会话）")
            }
        } else if (peakAutoOn) {
            peakAutoOn = false
            peakOn.value = false
            AppLog.i("GPhoto2", "离开 MF → 自动关闭峰值对焦（本次是进 MF 时自动开的）")
        }
    }
    val peakColor = mutableStateOf(prefs.getInt("set_peak_color", 0))
    fun setPeakColor(i: Int) { peakColor.value = i; prefs.edit().putInt("set_peak_color", i).apply() }
    val peakSens = mutableStateOf(prefs.getInt("set_peak_sens", 1))
    fun setPeakSens(i: Int) { peakSens.value = i; prefs.edit().putInt("set_peak_sens", i).apply() }
    /** 算好的叠加结果（取景线程算完 post 上来，UI 侧按开关决定画不画） */
    val lvHist = mutableStateOf<LvHistogram?>(null)
    val lvPeak = mutableStateOf<android.graphics.Bitmap?>(null)
    private val lvOverlayProc = LvOverlayProcessor()
    @Volatile private var overlayPeakLogged = false
    @Volatile private var overlayHistLogged = false

    /** 诊断入口（adb）：`--ez overlays true` —— **只改内存状态不写 prefs**，
     *  同时开「亮度直方图 + 峰值（红·中）」，用于无相机（演示模式）验证算路与耗时。 */
    fun debugEnableOverlays() {
        histMode.value = 1
        peakOn.value = true
        overlayPeakLogged = false
        overlayHistLogged = false
        AppLog.i("GPhoto2", "诊断: 取景叠加已开启（亮度直方图 + 峰值 红/中）")
    }

    /** 叠加层算路自检（诊断）：`--ez overlayprobe true`
     *  造一张“左黑右灰 + 白圆”的合成图，跑完整 beginFrame/histogram/peak 链，
     *  打耗时与点亮像素数 —— 不碰相机、不写 prefs、不依赖 UI，用来验证算法与
     *  Android 绘制通道（drawBitmap→getPixels→setPixels）都是通的。
     *  预期：点亮 > 0（半屏硬边 + 圆边），luma[128] > 0（灰阶 0x80 → 亮度约 128）。 */
    fun runOverlayProbe() {
        Thread {
            try {
                val w = 800
                val h = 600
                val bmp = android.graphics.Bitmap.createBitmap(
                    w, h, android.graphics.Bitmap.Config.ARGB_8888
                )
                val cv = android.graphics.Canvas(bmp)
                cv.drawColor(android.graphics.Color.BLACK)
                val p = android.graphics.Paint()
                p.color = 0xFF808080.toInt()
                cv.drawRect(0f, 0f, w / 2f, h.toFloat(), p)
                p.color = android.graphics.Color.WHITE
                cv.drawCircle(w * 0.78f, h * 0.5f, 90f, p)

                val t0 = SystemClock.uptimeMillis()
                val proc = LvOverlayProcessor()
                proc.beginFrame(bmp)
                val hist = proc.histogram(rgb = true)
                val t1 = SystemClock.uptimeMillis()
                val peak = proc.peak(0xFFFF3B30.toInt(), UiSpec.peakThreshold(1))
                    ?: throw IllegalStateException("peak 未初始化")
                val t2 = SystemClock.uptimeMillis()

                // 稳定态成本：预热 5 帧后取 30 帧平均（首帧含 JIT/分配，不能当逐帧成本看）
                var down = 0L; var hSum = 0L; var pSum = 0L
                for (i in 0 until 35) {
                    val a = SystemClock.uptimeMillis()
                    proc.beginFrame(bmp)
                    val b = SystemClock.uptimeMillis()
                    proc.histogram(rgb = true)
                    val c = SystemClock.uptimeMillis()
                    proc.peak(0xFFFF3B30.toInt(), UiSpec.peakThreshold(1))
                    val d = SystemClock.uptimeMillis()
                    if (i >= 5) { down += b - a; hSum += c - b; pSum += d - c }
                }
                val n = 30f

                val arr = IntArray(peak.width * peak.height)
                peak.getPixels(arr, 0, peak.width, 0, 0, peak.width, peak.height)
                val lit = arr.count { (it ushr 24) != 0 }
                // 三档灵敏度各点亮多少像素（同一张合成图；对比度够直观看出档位间距是否合理）
                val litBySens = (0..2).map { s ->
                    val b = proc.peak(0xFFFF3B30.toInt(), UiSpec.peakThreshold(s)) ?: return@map 0
                    val a2 = IntArray(b.width * b.height)
                    b.getPixels(a2, 0, b.width, 0, 0, b.width, b.height)
                    a2.count { (it ushr 24) != 0 }
                }
                AppLog.i("GPhoto2", "叠加自检: 源%dx%d → %dx%d 首帧 直方图=%dms 峰值=%dms；稳定态 降采样=%.1fms 直方图=%.1fms 峰值=%.1fms 合计=%.1fms 点亮(中)=%d/%d 三档(低/中/高)=%s luma[128]=%.2f r[255]=%.2f".format(
                    w, h, peak.width, peak.height, t1 - t0, t2 - t1,
                    down / n, hSum / n, pSum / n, (down + hSum + pSum) / n,
                    lit, arr.size, litBySens.joinToString("/"),
                    hist.luma[128], hist.r?.get(255) ?: -1f
                ))
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "叠加自检失败: ${t.message}", t)
            }
        }.apply { isDaemon = true; name = "overlay-probe"; start() }
    }

    /** 锚点换算自检（诊断）：`--ez anchorprobe true`
     *  拿当前真实分区（演示 886 张也行）对每个格子做 **索引 → 句柄 → 索引** 往返，
     *  任何一个格子回不去就是差行 bug（节头是否算 1 项、折叠节是否跳过）。
     *  只读，不改任何状态；结果打 logcat「锚点自检」。 */
    fun runAnchorProbe() {
        val sb = StringBuilder()
        for (merge in booleanArrayOf(true, false)) {
            var total = 0
            var cells = 0
            var bad = 0
            if (merge) {
                for (sec in pairSections) {
                    total += 1 + if (sec.dateKey in collapsedDates.value) 0 else sec.rows.size
                }
            } else {
                for (sec in visibleSections) {
                    total += 1 + if (sec.dateKey in collapsedDates.value) 0 else sec.rows.size
                }
            }
            for (i in 0 until total) {
                val h = gridAnchorHandleAt(merge, i)
                if (h == 0) continue          // 节头条目
                cells++
                if (gridItemIndexForHandle(merge, h) != i) bad++
            }
            sb.append("merge=%s 总项=%d 格子=%d 往返不符=%d | ".format(merge, total, cells, bad))
        }
        AppLog.i("GPhoto2", "锚点自检: $sb")
    }

    /* ---------- 悬浮快门球（体验优化：拖动吸边/模式胶囊/隐藏开关/首次提示） ----------
     * 默认**隐藏**（2026-10-24 用户定）：首页没有取景画面，盲拍对单反价值低，
     * 而常驻浮层会压住缩略图。需要在相册页随手拍/长按调参的人，到设置里打开。
     * ⚠️ 键名保留旧的 `set_shutter_ball_hide`（语义未变：true = 隐藏），
     *    设备上存过值以存的为准 —— 之前手动打开过球的人不会被这次默认值覆盖。 */
    val shutterBallHidden = mutableStateOf(prefs.getBoolean("set_shutter_ball_hide", true))
    fun setShutterBallHidden(on: Boolean) {
        shutterBallHidden.value = on
        prefs.edit().putBoolean("set_shutter_ball_hide", on).apply()
    }
    /** 首次长按提示：显示一次后记住 */
    val ballHintShown = mutableStateOf(prefs.getBoolean("set_ball_hint_shown", false))
    fun markBallHintShown() { ballHintShown.value = true; prefs.edit().putBoolean("set_ball_hint_shown", true).apply() }
    /** 球位置持久化：距最近边的比例（0~1，边内坐标）+ 所在侧 */
    var ballSide = prefs.getInt("ball_side", 1)                        // 0=左 1=右
    var ballYFrac = prefs.getFloat("ball_yfrac", 0.72f)                 // 球中心 y / 可用高度
    fun saveBallPos(side: Int, yFrac: Float) {
        ballSide = side; ballYFrac = yFrac
        prefs.edit().putInt("ball_side", side).putFloat("ball_yfrac", yFrac).apply()
    }

    /** 独占操作期间暂停取景拉帧（相机保持取景态；try/finally 保证恢复） */
    private fun <T> withLvPaused(block: () -> T): T {
        val was = lvThreadRunning
        if (was) lvPause = true
        try { return block() } finally { if (was) lvPause = false }
    }

    fun openRemote() {
        // U 盘是只读数据源：没有 PTP 命令通道，遥控/取景/参数都不可用
        if (storageMode.value) {
            uiLog = "U 盘模式不支持遥控拍摄"
            return
        }
        remoteOpen.value = true
        // 2026-10-19 用户定：进取景页默认打开参数卡片
        remoteSheet.value = RemoteSheet.PARAMS
        if (connected) {
            if (lvEnabled.value) ensureLiveView()   // 取景开关关闭时不自动起流
            // 刚预热过就不再重读：那会把"已经正确的值"再刷一遍，反而让面板在进取景页瞬间跳一下
            if (System.currentTimeMillis() - lastWarmAt > 15_000L) refreshCamParams()
            startStatusPoll()
        }
    }

    fun closeRemote() {
        remoteOpen.value = false
        stopBurst()
        resetMovieState()
        cancelLvAutoRestart()
        stopStatusPoll()
        lvActiveGen.set(0)
        lvThreadRunning = false    // 循环自行退出并 EndLiveView
        lvGen.incrementAndGet()    // 代数失效：防快速关开后旧线程复活
        lvThread = null
    }

    /* ---------- 遥控页 UI 状态（2026-10-19 重排，grilling 三轮确认）---------- */
    /** 取景开关：关闭即停流（EndLiveView / 演示线程同停），网格/水平仪/AF 框随帧消失；
     *  不是对焦模式选择器（AF-S/AF-C/MF 胶囊不受影响）。 */
    val lvEnabled = mutableStateOf(true)

    /** 自动重启任务（取景链路参数写成功后关-开取景）：用户手动切换取景时作废 */
    private var lvRestartJob: Runnable? = null
    private fun cancelLvAutoRestart() {
        lvRestartJob?.let { mainHandler.removeCallbacks(it) }
        lvRestartJob = null
    }

    /** 取景启停的内部实现（不取消自动重启任务——否则自动流程会把自己作废） */
    private fun applyLvEnabled(on: Boolean) {
        lvEnabled.value = on
        if (on) { ensureLiveView(); return }
        // 取景关闭：构图卡片依赖取景画面，若开着则一并收起（按钮同时变灰禁点）
        if (remoteSheet.value == RemoteSheet.GRID) remoteSheet.value = RemoteSheet.NONE
        demoLvRunning = false
        lvActiveGen.set(0)
        lvThreadRunning = false
        lvGen.incrementAndGet()   // 旧取景线程（真机/演示）即刻退出
    }

    fun setLvEnabled(on: Boolean) {
        if (lvEnabled.value == on) return
        cancelLvAutoRestart()   // 用户手动切换取景 → 作废待执行的重开
        applyLvEnabled(on)
    }

    /** 取景链路参数（尺寸/压缩/设置应用取景）写成功后：取景开着就自动关-开一次让它生效。
     *  取景没开 → 只提示"重开取景后生效"（用户自己会开）。
     *  ⚠️ 间隔 800ms：旧线程在 sleep 里最多 200ms 才看到退出标志，太短会出现两路同时取景。
     *  ⚠️ 这两句是**一次性成功提示**，必须走 flashHint 自动消失——早先直接赋 paramHint.value
     *  导致"取景压缩已写入…"永远挂在面板上（用户 2026-10-20 报）。 */
    private fun restartLvForLvProp(name: String) {
        mainHandler.post {
            if (!lvEnabled.value || !lvThreadRunning) {
                flashHint("已更新${name}，重新开启取景后生效")
                return@post
            }
            cancelLvAutoRestart()
            flashHint("已更新${name}，正在重新开启取景…", 3500)
            applyLvEnabled(false)
            val job = Runnable {
                lvRestartJob = null
                if (connected) applyLvEnabled(true)
            }
            lvRestartJob = job
            mainHandler.postDelayed(job, 800)
        }
    }

    /** 一次性提示：到点自动收起（只在文案没被后续提示替换时才清，避免抢掉新提示）。
     *  写成功类提示一律用它——否则会一直挂在参数面板标题下。 */
    private fun flashHint(msg: String, ms: Long = 3000) {
        paramHint.value = msg
        mainHandler.postDelayed({
            if (paramHint.value == msg) paramHint.value = null
        }, ms)
    }

    /** 底部互斥面板：同一时间只开一个（NONE=全收起） */
    val remoteSheet = mutableStateOf(RemoteSheet.NONE)
    fun setRemoteSheet(s: RemoteSheet) {
        remoteSheet.value = if (remoteSheet.value == s) RemoteSheet.NONE else s
        // 刚预热过（15s 内）就跳过：值已经是对的，再全量读一遍只会让面板数字在打开瞬间跳
        val fresh = System.currentTimeMillis() - lastWarmAt <= 15_000L
        if (remoteSheet.value == RemoteSheet.PARAMS && !fresh) {
            refreshCamParams()
            refreshStatus()   // R9：测光/优化校准/释放模式/AutoISO 当前值只在 refreshStatus 里读，开面板即同步
        }
        if (remoteSheet.value == RemoteSheet.FOCUS && !fresh) refreshStatus()
    }

    /** 面板底部提示统一口径（步进失败原因 / Wi-Fi 只读兜底），主页面板与参数面板共用 */
    fun paramHintText(): String? =
        paramHint.value ?: if (paramsReadOnly.value) "Wi-Fi 连接下仅支持查看参数，请改用 USB 调节" else null

    /** 发布取景帧：同步刷新画面 + 记录实测宽高比。
     *  比例写进 `lvFrameAspect`（持久化）→ 下次进拍摄页在第一帧到达前就按正确比例铺框，
     *  不再"先 4:3，首帧到了跳一下"。`persist=false` 用于演示帧（不污染真机记住的比例）。
     *  只在主线程调用（调用点都在 mainHandler.post 内）。 */
    private fun publishFrame(bmp: android.graphics.Bitmap?, persist: Boolean = true) {
        lvFrame.value = bmp
        if (bmp == null || bmp.height <= 0 || bmp.width <= 0) return
        val a = bmp.width.toFloat() / bmp.height
        if (a < 0.3f || a > 4f) return
        if (kotlin.math.abs(a - lvFrameAspect.value) < 0.004f) return
        lvFrameAspect.value = a
        if (persist) prefs.edit().putFloat("lv_frame_aspect", a).apply()
        AppLog.i("GPhoto2", "取景比例: %dx%d → %.3f%s".format(
            bmp.width, bmp.height, a, if (persist) "（已记住）" else "（演示，不持久化）"))
    }

    /** 取景叠加层计算（**只在取景线程调用**，别放主线程）：同一帧降采样一次，
     *  直方图与峰值共用；两者都关时立即返回（零开销）。
     *  返回本帧耗时 ms，由取景循环并进 2s 统计日志的 `ov=` 字段。 */
    private fun processLvOverlays(bmp: android.graphics.Bitmap, gen: Int = lvGen.get()): Long {
        val hm = histMode.value
        val pk = peakOn.value
        if (hm == 0 && !pk) return 0L
        val t0 = SystemClock.uptimeMillis()
        var hist: LvHistogram? = null
        var peak: android.graphics.Bitmap? = null
        try {
            lvOverlayProc.beginFrame(bmp)
            if (hm != 0) hist = lvOverlayProc.histogram(rgb = hm == 2)
            if (pk) {
                val argb = UiSpec.PEAK_COLORS[
                    peakColor.value.coerceIn(0, UiSpec.PEAK_COLORS.lastIndex)
                ].toArgb()
                peak = lvOverlayProc.peak(argb, UiSpec.peakThreshold(peakSens.value))
            }
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "取景叠加计算失败: ${t.message}")
        }
        val ms = SystemClock.uptimeMillis() - t0
        // 首次出结果的单条日志（每轮开启只打一次）：确认算路真的跑了 + 实测耗时
        if (peak != null && !overlayPeakLogged) {
            overlayPeakLogged = true
            AppLog.i("GPhoto2", "叠加: 峰值首帧 %dx%d 阈值=%d 耗时=%dms（%s）".format(
                peak.width, peak.height, UiSpec.peakThreshold(peakSens.value), ms,
                UiSpec.PEAK_COLOR_LABELS.getOrElse(peakColor.value) { "?" }))
        }
        if (hist != null && !overlayHistLogged) {
            overlayHistLogged = true
            AppLog.i("GPhoto2", "叠加: 直方图首帧 mode=%d rgb=%b 耗时=%dms".format(hm, hist.r != null, ms))
        }
        if (hist != null || peak != null) {
            mainHandler.post {
                if (!lvThreadRunning || lvGen.get() != gen) return@post
                hist?.let { lvHist.value = it }
                peak?.let { lvPeak.value = it }
            }
        }
        return ms
    }

    private fun ensureLiveView() {
        if (demoMode.value) { startDemoLiveView(); return }   // 演示：代码生成动态帧，取景页全功能可演练
        if (lvThreadRunning) return
        lvThreadRunning = true
        val gen = lvGen.incrementAndGet()   // 本轮取景会话代数
        lvActiveGen.set(gen)
        wifiLvEx = null          // R5：每次取景会话重新探测 0x9428 优先路径
        wifiLvFallback = 0
        lvLevelSupported = true   // R7：每次取景会话重置水平仪可用锁存
        lvHeaderLogged2 = null
        runOnMain { lvFps.value = null }    // 新会话先清帧率角标，等首个 2s 窗口出数
        val th = Thread {
            var opened = false
            try {
                synchronized(camMutex) {
                    // T1：StartLiveView 重试 ×5（300ms，Z 传同款）——刚拍完/相机忙时的 0x2019 瞬拒
                    for (attempt in 0 until 5) {
                        if (lvGen.get() != gen) break
                        opened = (usbSession?.startLiveView()
                            ?: GPhoto2Bridge.nativeStartLiveViewNative()) == 0x2001
                        if (opened) break
                        AppLog.w("GPhoto2", "StartLiveView 第${attempt + 1}次被拒，300ms 重试")
                        try { Thread.sleep(300) } catch (_: InterruptedException) { break }
                    }
                }
            } catch (t: Throwable) { AppLog.w("GPhoto2", "StartLiveView 异常: ${t.message}") }
            mainHandler.post {
                if (lvGen.get() != gen) return@post
                lvSupported.value = opened
                lvActive.value = opened
                lvText.value = if (opened) "正在连接取景…" else "当前连接方式不支持实时取景"
            }
            AppLog.i("GPhoto2", "StartLiveView opened=$opened")
            if (!opened) {
                if (lvActiveGen.compareAndSet(gen, 0)) lvThreadRunning = false
                // R6 起取景诊断：重试全败后读 0xD1A4 禁止条件位图（相机 IO 在取景线程做，勿占主线程）
                val diag = if (lvGen.get() == gen) lvProhibitText() else null
                mainHandler.post {
                    if (lvGen.get() != gen) return@post
                    lvSupported.value = false; lvActive.value = false
                    lvText.value = diag ?: "当前连接方式不支持实时取景"
                }
                return@Thread
            }
            mainHandler.post { if (lvGen.get() == gen) lvFrame.value = null }
            lvSpaceW = 0; lvSpaceH = 0; lvAfBoxes = emptyList(); lvHeaderLogged = false
            var failStreak = 0
            var decFailStreak = 0
            var lastLevelAt = 0L   // R7 水平仪节流
            // 取景性能测量（2026-10-18 低帧率排查：Z 传 pcap 23fps/间隔34ms 为基准）
            var statFrames = 0; var statMiss = 0
            var statWin = SystemClock.uptimeMillis()
            var statFetch = 0L; var statDecode = 0L; var statBytes = 0L; var statOverlay = 0L
            while (lvThreadRunning && connected && lvGen.get() == gen) {
                if (lvPause) { try { Thread.sleep(150) } catch (_: InterruptedException) {}; continue }
                // R7 水平仪：200ms 轮询 0xD067（5fps，2026-10-21 用户定；原 500ms 太顿）。
                // INT32 Q16.16 /65536=度，模 360 收拢 ±180；独立开关，开才读；
                // 单读无自愈，被拒一次即锁停——防会话重建风暴。
                // 实测响应 4B 单轴，随倾斜 ±45° 精确跟踪——单轴即用户确认保留的全部需求）
                val nowMs = SystemClock.uptimeMillis()
                if (lvLevelSupported && lvLevelOn.value && nowMs - lastLevelAt >= 200L) {
                    lastLevelAt = nowMs
                    val lraw = try { synchronized(camMutex) { readPropOnce(0xD067) } } catch (_: Throwable) { null }
                    val deg = lraw?.takeIf { it.size >= 4 }?.let {
                        var x = it.let { bb -> java.nio.ByteBuffer.wrap(bb).order(java.nio.ByteOrder.LITTLE_ENDIAN).int / 65536.0f }
                        x = ((x % 360f) + 360f) % 360f
                        if (x > 180f) x -= 360f
                        x
                    }
                    if (lvHeaderLogged2 == null && lraw != null) {
                        lvHeaderLogged2 = lraw.size
                        AppLog.i("GPhoto2", "R7: 0xD067 响应 %dB deg=%s".format(lraw.size, deg))
                    }
                    if (deg == null) {
                        lvLevelSupported = false
                        AppLog.i("GPhoto2", "R7: 0xD067 不可用，本会话水平仪停用")
                        mainHandler.post { if (lvGen.get() == gen) lvLevelDeg.value = null }
                    } else if (lvLevelOn.value) {
                        // 读取期间开关被关掉：只锁存数据不上屏（UI 侧同样按开关显隐）
                        mainHandler.post { if (lvGen.get() == gen && lvLevelOn.value) lvLevelDeg.value = deg }
                    }
                }
                val f0 = SystemClock.uptimeMillis()
                val raw = try {
                    synchronized(camMutex) {
                        usbSession?.getLiveViewFrame() ?: wifiLvRaw()
                    }
                } catch (t: Throwable) { null }
                val fMs = SystemClock.uptimeMillis() - f0
                if (raw != null) {
                    failStreak = 0
                    parseLvHeader(raw)   // AF 坐标空间 + AF 框（点按对焦映射基准）
                    val jpeg = extractJpegFrame(raw)
                    val d0 = SystemClock.uptimeMillis()
                    val bmp = jpeg?.let { android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) }
                    val dMs = SystemClock.uptimeMillis() - d0
                    statFrames++; statFetch += fMs; statDecode += dMs; statBytes += raw.size
                    val nowU = SystemClock.uptimeMillis()
                    if (nowU - statWin >= 2000) {
                        val n = statFrames.coerceAtLeast(1)
                        val fps = statFrames * 1000f / (nowU - statWin)
                        // 取景框右上角显示实测帧率（UI 侧只在有画面时显示）
                        mainHandler.post { if (lvThreadRunning && lvGen.get() == gen) lvFps.value = fps }
                        AppLog.i("GPhoto2", "LV fps=%.1f fetch=%.0fms decode=%.0fms ov=%.1fms %dKB/帧 miss=%d".format(
                            fps,
                            statFetch.toDouble() / n, statDecode.toDouble() / n,
                            statOverlay.toDouble() / n,
                            statBytes / n / 1024, statMiss))
                        statFrames = 0; statMiss = 0; statWin = nowU
                        statFetch = 0; statDecode = 0; statBytes = 0; statOverlay = 0
                    }
                    if (bmp != null) {
                        decFailStreak = 0
                        // 叠加层（直方图/峰值）先算，再发布画面：同一帧只降采样一次
                        val ovMs = processLvOverlays(bmp, gen)
                        statOverlay += ovMs
                        // V 级：逐帧明细（仅"详细日志"开启时入文件；平时只走 logcat）
                        if (AppLog.verbose) AppLog.v(
                            "GPhoto2", "LV帧 fetch=${fMs}ms decode=${dMs}ms ov=${ovMs}ms bytes=${raw.size}"
                        )
                        // publishFrame：画面 + 实测比例一起发布（比例持久化，下次开页不再先 4:3 后跳）
                        mainHandler.post { if (lvThreadRunning && lvGen.get() == gen) publishFrame(bmp) }
                    } else {
                        // 截出了 JPEG 但解码失败：数据半截/格式异常，计入连败防止无限刷
                        if (++decFailStreak >= 40) { AppLog.w("GPhoto2", "LV 解码连败 40 帧退出"); break }
                        if (decFailStreak % 10 == 0) AppLog.w("GPhoto2", "LV 解码失败 rawLen=${raw.size}")
                        try { Thread.sleep(200) } catch (_: InterruptedException) {}
                    }
                    if (lvEcoOn.value) try { Thread.sleep(100) } catch (_: InterruptedException) {}
                } else {
                    statMiss++
                    if (++failStreak > 40) break   // 连续丢帧 ~10s：通道异常，退出收尾
                    try { Thread.sleep(200) } catch (_: InterruptedException) {}
                }
            }
            // 仅当尚无新一轮取景接管时才发送 EndLiveView 并清理 UI（防快速关-开误杀新会话）
            val noSuccessor = lvActiveGen.compareAndSet(gen, 0) || lvActiveGen.get() == 0
            if (noSuccessor) {
                try {
                    synchronized(camMutex) {
                        if (lvActiveGen.get() == 0) {
                            usbSession?.endLiveView() ?: GPhoto2Bridge.nativeEndLiveViewNative()
                        }
                    }
                } catch (_: Throwable) {}
                if (lvActiveGen.get() == 0) lvThreadRunning = false
                mainHandler.post {
                    if (lvActiveGen.get() != 0) return@post
                    lvActive.value = false; lvFrame.value = null; lvFps.value = null; lvLevelDeg.value = null
                    lvHist.value = null; lvPeak.value = null
                    // 循环退出（异常连败或正常关闭）：lvSupported 置 false 让 UI 落到文案分支，
                    // 避免停在"正在连接取景…"转圈（2026-10-18 实机反馈）
                    lvSupported.value = false
                    lvText.value = "取景已断开"
                }
            }
        }
        lvThread = th
        th.start()
    }

    /** Wi-Fi 取景帧操作码锁存（R5）：null=未探测（首帧试 0x9428，被拒锁回 0x9203）；
     *  true=0x9428 优先（失败帧仅本帧兜底，不降锁）；false=锁定 0x9203，但每
     *  LV_EX_RETRY 帧重试一次 0x9428（传输停滞/相机忙造成的偶发首败不该判死刑） */
    @Volatile private var wifiLvEx: Boolean? = null
    private var wifiLvFallback = 0    // 0x9203 兜底帧计数（周期重试用）
    private val LV_EX_RETRY = 30

    /** Wi-Fi 取景原始帧（R5：0x9428 探测优先 + 周期重试，0x9203 兜底）：nativeLiveViewFrame*
     *  返回原始字节（与 USB 同构：[元数据头][JPEG]）。JPEG 截取由取景线程统一
     *  extractJpegFrame 处理（此前漏截原始数据直接解码恒败 → 黑屏转圈）。 */
    private fun wifiLvRaw(): ByteArray? {
        if (wifiLvEx != false || wifiLvFallback >= LV_EX_RETRY) {
            val ex = GPhoto2Bridge.nativeLiveViewFrameExNative()
            if (ex != null) {
                if (wifiLvEx != true) { wifiLvEx = true; AppLog.i("GPhoto2", "R5: Wi-Fi 取景走 0x9428") }
                wifiLvFallback = 0
                return ex
            }
            if (wifiLvEx == null) AppLog.w("GPhoto2", "R5: Wi-Fi 0x9428 首帧失败 → 锁定 0x9203，每${LV_EX_RETRY}帧重试")
            wifiLvEx = false
            wifiLvFallback = 0
            // 本帧继续走下方 0x9203 兜底，不丢帧
        }
        if (wifiLvEx == false) wifiLvFallback++
        val raw = GPhoto2Bridge.nativeLiveViewFrameNative() ?: return null
        if (!extractJpegFrame(raw).let { it != null }) {
            val head = raw.take(16).joinToString("") { "%02x".format(it) }
            AppLog.w("GPhoto2", "Wi-Fi LV 帧无 JPEG len=${raw.size} head=$head")
        }
        return raw
    }

    /** JPEG 流截取（与 UsbPtpSession.extractJpeg 同款）：向前找首个 FFD8（SOI），
     *  从尾向前找最后一个 FFD9（EOI，避免误中缩略图内嵌标记）。 */
    private fun extractJpegFrame(d: ByteArray): ByteArray? {
        var start = -1
        val n = d.size
        for (i in 0 until n - 1) {
            if (d[i] == 0xFF.toByte() && d[i + 1] == 0xD8.toByte()) { start = i; break }
        }
        if (start < 0) return null
        for (i in n - 2 downTo start + 1) {
            if (d[i] == 0xFF.toByte() && d[i + 1] == 0xD9.toByte()) {
                return d.copyOfRange(start, i + 2)
            }
        }
        return null
    }

    /** R6 起取景诊断：读 0xD1A4（Live View Prohibition Condition，u32 位图）映射中文提示。
     *  资料实证仅 bit14(0x4000)=远控不可用（Z 传分析行 113）；其余位影控台 512 枚举字典无定义
     *  → 原样展示十六进制（上机置位实验后逐步补映射）。null=读不到/未禁止（走通用文案）。 */
    private fun lvProhibitText(): String? {
        val raw = try { synchronized(camMutex) { readPropOnce(0xD1A4) } } catch (_: Throwable) { null } ?: return null
        if (raw.size < 4) return null
        val v = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        if (v == 0) return null
        return if (v and 0x4000 != 0) "相机远控已被占用，请检查机身连接设置后重试"
        else "相机拒绝开启取景（0x${v.toString(16).uppercase()}）"
    }

    /** 单次 AF（0x90c1，仅取景态） */
    fun autoFocusDrive() {
        if (!lvActive.value || !connected) return
        if (demoMode.value) {
            captureEvent.value = Pair(captureSeq.incrementAndGet(), "演示模式：AF 已模拟")
            return
        }
        Thread {
            val rc = synchronized(camMutex) {
                usbSession?.autoFocusDrive() ?: GPhoto2Bridge.nativeAfDriveNative()
            }
            AppLog.i("GPhoto2", "AF rc=0x${(rc and 0xFFFF).toString(16)}")
            if (rc != 0x2001) mainHandler.post {
                lvText.value = if (rc == 0x2019) "相机正忙，AF 稍后再试" else "AF 失败 (0x${(rc and 0xFFFF).toString(16)})"
            }
        }.start()
    }

    /** 手动对焦驱动（0x9204）：dir 1=近 / 2=远，步长档 focusStep 1..3
     *
     *  ⚠️ 2026-10-19 真机实证（Z6 II · Wi-Fi）：**MF 档下 0x9204 恒返回 0xA004**（22 组
     *  dir×amount 全试 + 0x9203/0x9428 两种取景态都试过），而同一时刻 AF-S 下返回 0x2001
     *  且对焦真的驱动（0x90C1 亦 0x2001）。这是机身策略（MF = 对焦交给用户），**不是**
     *  App 的 UI/长按改动导致，也不是参数格式问题。
     *  → 因此不在 MF 档偷偷切 AF-S（用户明确否决），改为如实告知：按钮灰置 + 面板注记。 */
    fun stepFocus(dir: Int) {
        if (!lvActive.value || demoMode.value || !connected) return   // 演示：MF 步进无反馈可模拟，静默忽略
        Thread {
            val drive = intArrayOf(128, 512, 1024)[focusStep.value.coerceIn(1, 3) - 1]
            val rc = synchronized(camMutex) {
                usbSession?.manualFocusDrive(dir, focusStep.value)
                    ?: GPhoto2Bridge.nativeFocusDriveNative(dir, drive)
            }
            AppLog.i("GPhoto2", "MF dir=$dir drive=$drive rc=0x${(rc and 0xFFFF).toString(16)}")
            // 失败要让用户看见（此前只打日志 → 按下去毫无反馈，像是按钮坏了）
            if (rc != 0x2001) mainHandler.post {
                focusHint.value = when {
                    rc == 0x2019 -> "相机正忙，对焦稍后再试"
                    rc == -1 -> "对焦指令发送失败（连接异常）"
                    rc == 0xA004 -> "MF 档下不支持远程对焦，请使用镜头对焦环"
                    isPropCompatError(rc) -> "当前状态下不可对焦（0x${(rc and 0xFFFF).toString(16)}）"
                    else -> "手动对焦失败 (0x${(rc and 0xFFFF).toString(16)})"
                }
            } else mainHandler.post { focusHint.value = null }
        }.start()
    }

    /** R15 录像开关（Wi-Fi）。文件写在相机卡内，App 不落盘。
     *  流程（P0 实测）：0xD1A6 视频档 → 0xD0A4 bit14 → **0x9435[1] 进远控应用模式** → 0x920A 起录；
     *  再点 → 0x920B 停录 → 0x9435[0] 退出应用模式。
     *  ⚠️ USB 通道 0x9435 恒 0x200F（AccessDenied）→ 录像不可用，按钮灰置并提示。 */
    fun toggleMovie() {
        if (!connected) { bubble("未连接相机"); return }
        if (movieBusy) return
        if (demoMode.value) {                     // 演示：只跑 UI 计时，不碰协议
            if (movieRecording.value) {
                resetMovieState()
                bubble("录像已结束（演示）")
            } else {
                movieStartAt = System.currentTimeMillis()
                movieElapsedSec.value = 0
                movieRecording.value = true
                mainHandler.removeCallbacks(movieTick)
                mainHandler.postDelayed(movieTick, 1000L)
                bubble("开始录像（演示）")
            }
            return
        }
        if (usbSession != null) { bubble("USB 连接暂不支持录像，请改用 Wi-Fi"); return }
        movieBusy = true
        Thread {
            try {
                if (!movieRecording.value) {
                    // ① 必须视频档（0xD1A6 只读，只能机身拨）
                    val mode = synchronized(camMutex) { readPropRaw(0xD1A6) }
                        ?.firstOrNull()?.toInt()?.and(0xFF)
                    mainHandler.post { setVideoMode(mode == 1) }
                    if (mode != 1) { bubble("请先将相机切至视频档"); return@Thread }
                    // ② 录制禁止位图 bit14（0x4000=允许远控录像）
                    val bits = synchronized(camMutex) { readPropRaw(0xD0A4) }?.takeIf { it.size >= 4 }?.let {
                        (it[0].toLong() and 0xFF) or ((it[1].toLong() and 0xFF) shl 8) or
                            ((it[2].toLong() and 0xFF) shl 16) or ((it[3].toLong() and 0xFF) shl 24)
                    }
                    if (bits != null && bits and 0x4000L == 0L) {
                        bubble("相机当前状态不支持远控录像"); return@Thread
                    }
                    // ③ 进远控应用模式：不进就别发 0x920A（否则 0xA004）
                    val (rcApp, _, _) = synchronized(camMutex) { rawOpAny(0x9435, intArrayOf(1)) }
                    if (rcApp != 0x2001) {
                        bubble("进入远控模式失败 (0x%04x)".format(rcApp and 0xFFFF)); return@Thread
                    }
                    // ④ 取景必须先开着（实测起录要求 LV 活跃）
                    if (!lvActive.value) {
                        ensureLiveView()
                        var wait = 0
                        while (!lvActive.value && wait < 40) { Thread.sleep(100); wait++ }
                    }
                    val rc = synchronized(camMutex) { GPhoto2Bridge.nativeStartMovieNative() }
                    if (rc == 0x2001) {
                        movieStartAt = System.currentTimeMillis()
                        mainHandler.post {
                            movieRecording.value = true
                            movieElapsedSec.value = 0
                            mainHandler.removeCallbacks(movieTick)
                            mainHandler.postDelayed(movieTick, 1000L)
                        }
                        bubble("开始录像 · 保存至存储卡")
                    } else {
                        synchronized(camMutex) { rawOpAny(0x9435, intArrayOf(0)) }
                        bubble("录像启动失败 (0x%04x)".format(rc and 0xFFFF))
                    }
                } else {
                    val rc = synchronized(camMutex) { GPhoto2Bridge.nativeEndMovieNative() }
                    mainHandler.post { resetMovieState() }
                    synchronized(camMutex) { rawOpAny(0x9435, intArrayOf(0)) }
                    if (rc == 0x2001) {
                        bubble("录像已结束 · 已保存至存储卡")
                        try { refreshCamStorage() } catch (_: Throwable) {}
                        // 停录后自动刷列表（用户 2026-10-22 要求）：相机要 1~2s 封装落盘，
                        // 之后新 MOV/MP4 才进 0x9434 表 → 交给统一的拍后刷新（Wi-Fi 走表差集轮询，
                        // 视频 0x1014 失败由 appendNewObjects 的表合成兜底）。
                        refreshAfterCapture()
                    } else bubble("录像结束失败 (0x%04x)".format(rc and 0xFFFF))
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "录像异常: ${t.message}")
            } finally {
                movieBusy = false
            }
        }.apply { isDaemon = true; name = "movie-toggle"; start() }
    }

    /** 录像状态的统一收尾：停计时、清秒数（断线/关页/停录都走这里） */
    private fun resetMovieState() {
        movieRecording.value = false
        movieElapsedSec.value = 0
        mainHandler.removeCallbacks(movieTick)
    }

    /** 取景内气泡提示（受"拍摄气泡"开关控制） */
    private fun bubble(msg: String) {
        if (captureBubbleOn.value) mainHandler.post { captureEvent.value = Pair(captureSeq.incrementAndGet(), msg) }
    }

    /** 后台刷新存储容量（双通道分发；失败静默留空，不影响主流程）
     *  演示模式：假容量（64GB 卡），剩余 = 基数 43GB + 已删张数 × 24MB（单张口径与假下载一致），
     *  删除成功后 confirmDelete 的 refreshCamStorage 会同步回升，可离线验证容量展示。 */
    private var demoRowTotal = 0
    fun refreshCamStorage() {
        if (demoMode.value) {
            val per = 24L * 1024 * 1024
            // 允许负差（演示拍摄使 size > demoRowTotal）：删除回升、拍摄回落，净额口径
            val free = 43L * 1024 * 1024 * 1024 +
                (demoRowTotal - photoRows.size) * per
            camStorage.value = CamStorageInfo(
                64L * 1024 * 1024 * 1024, free, free / per, "演示"
            )
            return
        }
        if (!connected) { camStorage.value = null; return }
        Thread {
            val info = try {
                synchronized(camMutex) {
                    usbSession?.storageInfo()
                        ?: GPhoto2Bridge.nativeStorageInfoNative()?.let { parseCamStorage(it) }
                }
            } catch (t: Throwable) {
                AppLog.w("GPhoto2", "存储容量读取失败", t)
                null
            }
            camStorage.value = info
        }.start()
    }

    private fun parseCamStorage(s: String): CamStorageInfo? {
        val p = s.split('|')
        if (p.size < 3) return null
        return CamStorageInfo(
            p[0].toLongOrNull() ?: return null,
            p[1].toLongOrNull() ?: return null,
            p[2].toLongOrNull() ?: -1L,
            p.getOrNull(3)?.trim() ?: ""
        )
    }

    /* ---------- 保护状态采集（GetObjectInfo.ProtectionStatus）----------
     * 枚举快路径（0x9434 表 + 句柄位段）不含保护位；删除预检按需查询只覆盖选中项。
     * 为让网格/预览能"事前"显示保护徽标、删除前给出预警，枚举完成后启用后台
     * 渐进扫描：新→旧逐句柄查询，命中即回写 row.isProtected（主线程）。
     * 查询连续失败（通道不支持 0x1008 / 管道损坏）达阈值即静默放弃 —— 保护知识
     * 另有删除预检 + 0x2009 学习两条兜底路径，不影响主流程。
     * 代价：886 句柄 × 一次 0x1008 小事务，与缩略图加载共享 camMutex 交替执行。 */
    private val protScanGen = java.util.concurrent.atomic.AtomicInteger(0)

    /** 保护扫描状态（UI 可见诊断）：idle 未开始 / running 扫描中 / done 完成 /
     *  unsupported 通道不支持 / off 设置里关闭了自动扫描 */
    val protScanState = mutableStateOf("idle")
    /** 连接后是否自动扫描保护状态（0x1008）。**默认关闭**（2026-10-22 用户定）：
     *  886 句柄 × 一次事务会把 USB 连接后的缩略图加载拖慢，而保护标记还有
     *  「删除预检」「0x2009 失败学习」两条兜底路径，删除安全性不依赖它。 */
    val protScanOn = mutableStateOf(prefs.getBoolean("set_prot_scan", false))
    fun setProtScan(on: Boolean) {
        protScanOn.value = on
        prefs.edit().putBoolean("set_prot_scan", on).apply()
        if (!on) {
            protScanGen.incrementAndGet()      // 立刻让正在跑的扫描退出
            protScanState.value = "off"
        } else if (connected && usbSession != null && photoRows.isNotEmpty()) {
            startProtectionScan(photoRows.toList())   // 开着时打开开关：立刻补扫一轮
        }
    }
    /** 受保护张数（增量维护，避免 derivedStateOf 逐行订阅 O(N) 依赖爆炸） */
    private val protectedCountState = mutableStateOf(0)
    val protectedCount: State<Int> get() = protectedCountState

    private fun markRowProtected(r: PhotoRow) {
        runOnMain {
            if (!r.isProtected.value) {
                r.isProtected.value = true
                protectedCountState.value++
            }
        }
    }

    fun startProtectionScan(rows: List<PhotoRow>) {
        if (demoMode.value || !connected) return
        if (!protScanOn.value) {
            protScanState.value = "off"
            return                              // 设置里关了：不扫，徽标靠删除预检/0x2009 学习兜底
        }
        if (usbSession == null) {
            // Wi-Fi 会话 0x1008 已实测被拒（§6.4）：扫描必以 6 次失败告终，纯浪费；
            // 且曾在此路径触发 native 空指针崩溃 → 直接跳过，保护知识走删除预检 + 0x2009 学习兜底。
            protScanState.value = "unsupported"
            return
        }
        val gen = protScanGen.incrementAndGet()          // 重新枚举/断开 → 旧扫描自行退出
        protScanState.value = "running"
        val ch = if (usbSession != null) "usb" else "wifi"
        AppLog.i("GPhoto2", "保护扫描开始：${rows.size} 张（通道=$ch）")
        Thread {
            var failStreak = 0
            var hit = 0
            var miss = 0
            for (r in rows) {
                if (gen != protScanGen.get() || !connected) {
                    protScanState.value = "idle"        // 断开/重枚举：不留"扫描中"僵尸态
                    return@Thread
                }
                val p = try {
                    synchronized(camMutex) {
                        usbSession?.objectProtected(r.handle)
                            ?: GPhoto2Bridge.nativeObjectProtectedNative(r.handle)
                                .let { c -> if (c < 0) null else c == 1 }
                    }
                } catch (t: Throwable) { null }
                if (p == null) {
                    miss++
                    if (++failStreak >= 6) {
                        // 通道不配合（0x1008 不支持/管道坏）→ 如实标记，别卡在"扫描中"
                        protScanState.value = "unsupported"
                        AppLog.w("GPhoto2", "保护扫描放弃：连续 6 次查询失败（通道=$ch，多为 0x1008 不支持）")
                        return@Thread
                    }
                    continue
                }
                failStreak = 0
                if (p) {
                    hit++
                    mainHandler.post {
                        if (gen == protScanGen.get()) markRowProtected(r)
                    }
                }
            }
            if (gen == protScanGen.get()) protScanState.value = if (miss > 0) "unsupported" else "done"
            AppLog.i("GPhoto2", "保护扫描结束：命中=$hit 查询失败=$miss 状态=${protScanState.value}")
        }.start()
    }

    /** 选中项收集（与 downloadSelected 同口径：合并模式按选中对展开 JPG/NEF 两张） */
    private fun collectSelectedRows(): List<PhotoRow> {
        val rows = mutableListOf<PhotoRow>()
        if (mergePairs.value) {
            visiblePairs.filter { it.key in pairSelection.value }.forEach { p ->
                p.jpg?.let { rows.add(it) }
                p.nef?.let { rows.add(it) }
                // 视频（R15-P2.3）：合并格只有 video 没有 jpg/nef，漏了这句会导致
                // "选中视频格点删除 → 未选中任何照片"。视频受保护预检走 0x1008 会失败，
                // 按"未知"放行，最终由相机 0x100B 响应码决定（0x200D=只读 / 其他=失败）。
                p.video?.let { rows.add(it) }
            }
        } else {
            photoRows.filter { it.selected.value }.forEach { rows.add(it) }
        }
        return rows
    }

    /* ---------- 删除预检预算（2026-10-22 用户实测「多文件删除预检很久」后加）----------
     * 0x1008 GetObjectInfo 是**每对象一次完整 PTP 往返**，且全程持 camMutex（相机通道独占，
     * 期间缩略图/参数刷新全排队）——原来对选中项全量串行问：100 张 ≈ 2~4s（USB）；
     * Wi-Fi 下 0x1008 本就被拒，白问 N 次更慢，看起来像点了没反应。
     * 但预检结果只服务确认框里一句「其中 N 个受保护，将被跳过」；真正删除时相机还会用
     * 0x200D 再判一次并回写徽标 → 截断/放弃预检只损失提示精度，不影响删除正确性与安全性。
     * 三个上限：最多问 24 个句柄 / 累计 800ms / 连续 3 次失败（通道不配合）即停。 */
    private val DELETE_PRECHECK_MAX = 24
    private val DELETE_PRECHECK_BUDGET_MS = 800L
    private val DELETE_PRECHECK_FAILS = 3

    /** 删除所选 → 预检（IO 线程）→ deletePlan 弹确认框。
     *  rows=null 取当前多选；非 null = 预览页单张删除入口。
     *  队列冲突：有选中正在下载/排队即整体拦截（删了正在读的句柄会让该次下载半路失败），
     *  提示用户先取消下载——不静默删一部分，避免"选了 10 张只删 6 张"的困惑。
     *  演示模式同样走全流程（预检→确认框→逐张执行），仅执行结果为模拟值。 */
    fun requestDelete(rows: List<PhotoRow>? = null) {
        if (!connected && !storageMode.value) { uiLog = "未连接相机，无法删除"; return }
        if (deleteBusy.value || deletePlan.value != null) return
        val picked = rows ?: collectSelectedRows()
        if (picked.isEmpty()) { uiLog = "未选中任何照片"; return }
        val busy = downloadQueue
            .filter { it.status.value == QStatus.QUEUED || it.status.value == QStatus.RUNNING }
            .mapTo(HashSet()) { it.handle }
        val conflict = picked.count { it.handle in busy }
        if (conflict > 0) {
            uiLog = "所选照片中有 $conflict 张正在下载，请先取消或等待完成后再删除"
            return
        }
        // U 盘：没有 PTP 会话，跳过写保护预检，直接进同一个删除确认框
        if (storageMode.value) {
            deletePlan.value = DeletePlan(picked.size, 0, picked, 0)
            return
        }
        deleteBusy.value = true
        Thread {
            // 写保护预检：①已知状态（后台扫描确认过 / 上次 0x200D 拒过）直接用，不问相机
            // ②未知才问，且受 DELETE_PRECHECK_* 预算约束（见上方常量注释）
            // ③视频不问：0x1014 对视频返 0x200A，0x1008 同样按不可用处理，问只是白等往返
            // ④演示模式不问相机（无通道）：预置 isProtected 之外一律按未保护
            var prot = 0
            var unchecked = 0
            var asked = 0
            var failStreak = 0
            var giveUp = false
            val ch = if (usbSession != null) "usb" else "wifi"
            val t0 = SystemClock.elapsedRealtime()
            for (r in picked) {
                if (r.isProtected.value) { prot++; continue }
                if (demoMode.value) continue
                if (giveUp || r.isVideo) { unchecked++; continue }
                if (asked >= DELETE_PRECHECK_MAX ||
                    SystemClock.elapsedRealtime() - t0 >= DELETE_PRECHECK_BUDGET_MS
                ) {
                    giveUp = true
                    unchecked++
                    continue
                }
                asked++
                val p = try {
                    synchronized(camMutex) {
                        usbSession?.objectProtected(r.handle)
                            ?: GPhoto2Bridge.nativeObjectProtectedNative(r.handle)
                                .let { c -> if (c < 0) null else c == 1 }
                    }
                } catch (t: Throwable) { null }
                when (p) {
                    true -> {
                        prot++
                        failStreak = 0
                        markRowProtected(r)   // 预检确认：回写徽标并同步计数
                    }
                    false -> failStreak = 0
                    null -> {
                        unchecked++
                        if (++failStreak >= DELETE_PRECHECK_FAILS) {
                            giveUp = true
                            AppLog.w("GPhoto2", "删除预检放弃：连续 $failStreak 次查询失败（通道=$ch，" +
                                "多为 0x1008 不支持）→ 剩余按未知处理，由 0x200D 兜底")
                        }
                    }
                }
            }
            if (asked > 0) AppLog.i("GPhoto2", "删除预检：问了 $asked 个 / 共 ${picked.size}，" +
                "确认受保护=$prot 未知=$unchecked 耗时=${SystemClock.elapsedRealtime() - t0}ms（通道=$ch）")
            deleteBusy.value = false
            deletePlan.value = DeletePlan(picked.size, prot, picked, unchecked)
        }.start()
    }

    /** 预览页单张删除入口 */
    fun requestDeleteOne(row: PhotoRow) = requestDelete(listOf(row))

    /** 确认框「删除」→ IO 线程逐句柄执行（串行 camMutex，与下载互斥）。
     *  0x2001=已删除；0x200D=受保护/只读（跳过，Z6 II 实测拒绝码）；
     *  0x2009=句柄无效（同按跳过计）；其他=失败（记响应码）。
     *  演示模式：无相机通道，未受保护的行一律模拟 0x2001 成功（受保护行在
     *  上方已被 isProtected 跳过），覆盖"全成功气泡 / 混合结果框"两条 UI 路径。 */
    fun confirmDelete() {
        val plan = deletePlan.value ?: return
        deletePlan.value = null
        deleteBusy.value = true
        // U 盘 / 读卡器：走 SAF deleteDocument，复用同一套确认框与结果提示
        if (storageMode.value) { runStorageDelete(plan); return }
        Thread {
            var ok = 0; var prot = 0; var fail = 0
            val deletedHandles = HashSet<Int>()
            val codes = StringBuilder()
            for (r in plan.rows) {
                if (!connected) break
                // 已知受保护（扫描确认 / 上次 0x200D 拒过）：不发命令，直接跳过——
                // 发了必被拒，还会让整批多等一次往返
                if (r.isProtected.value) { prot++; continue }
                val code = if (demoMode.value) 0x2001 else try {
                    synchronized(camMutex) {
                        usbSession?.deleteObject(r.handle)
                            ?: GPhoto2Bridge.nativeDeleteNative(r.handle)
                    }
                } catch (t: Throwable) { -2 }
                when {
                    code == 0x2001 -> { ok++; deletedHandles.add(r.handle) }
                    // 0x200D = PTP_RC_ReadOnlyObject：相机端「保护/只读」（Z6 II 实测拒绝码）。
                    // 0x2009 = Invalid ObjectHandle 也按受保护计（句柄失效/跨会话旧句柄）。
                    code == 0x200D || code == 0x2009 -> {
                        prot++
                        // 从相机端确认受保护：回写徽标并同步计数，下次删除前有预警
                        markRowProtected(r)
                    }
                    else -> {
                        fail++
                        if (codes.length < 100)
                            codes.append("0x").append((code and 0xFFFF).toString(16)).append(' ')
                    }
                }
            }
            if (deletedHandles.isNotEmpty()) removePhotoRows(deletedHandles)
            deleteBusy.value = false
            val interrupted = ok + prot + fail < plan.rows.size
            if (prot == 0 && fail == 0 && !interrupted) {
                // 全部删除成功：不弹结果框，改由 UI 弹底部小气泡（删除成功 N 张）后自动消失
                deleteResult.value = null
                deleteResultTitle.value = null
                deleteOkEvent.value = Triple(deleteOkSeq.incrementAndGet(), ok, plan.rows.any { it.isVideo })
                AppLog.i("GPhoto2", "机内删除完成: ok=$ok / 共${plan.rows.size}（成功静默，气泡提示）")
            } else {
                deleteResultTitle.value = when {
                    ok == 0 && fail == 0 && !interrupted -> "无法删除"      // 全是受保护
                    ok == 0 && fail == 0 -> "删除中断"
                    fail > 0 && ok == 0 -> "删除失败"
                    else -> "删除未完成"
                }
                // 视频用"个"、照片用"张"（同一批里只要含视频就统一用"个"）
                val cu = if (plan.rows.any { it.isVideo }) "个" else "张"
                deleteResult.value = buildString {
                    if (ok > 0) append("已删除 ").append(ok).append(" ").append(cu)
                    if (prot > 0) {
                        if (ok > 0) append("；")
                        append(prot).append(" ").append(cu)
                            .append("已设保护并跳过，需在相机上取消保护后才能删除")
                    }
                    if (fail > 0) {
                        if (ok > 0 || prot > 0) append("；")
                        append(fail).append(" ").append(cu).append("失败（").append(codes.toString().trim()).append("）")
                    }
                    if (interrupted) append("；连接已中断，剩余未处理")
                }
                AppLog.i("GPhoto2", "机内删除完成: ok=$ok prot=$prot fail=$fail / 共${plan.rows.size}（弹结果框）")
            }
            if (ok > 0) refreshCamStorage()
        }.start()
    }

    /** U 盘 / 读卡器删除：用 SAF `DocumentsContract.deleteDocument` 删卡上原文件，
     *  不走 PTP 0x100B。确认框、成功气泡、失败结果框、网格行移除全部沿用现有流程。 */
    private fun runStorageDelete(plan: DeletePlan) {
        Thread {
            var ok = 0
            var fail = 0
            val deletedHandles = HashSet<Int>()
            for (r in plan.rows) {
                val uri = r.sourceUri
                if (uri == null) { fail++; continue }
                val done = try {
                    DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                } catch (t: Throwable) {
                    AppLog.w("DL", "U 盘删除失败: ${r.name}", t)
                    false
                }
                if (done) {
                    ok++
                    deletedHandles.add(r.handle)
                    AppLog.i("DL", "U 盘已删除 ${r.name}")
                } else fail++
            }
            if (deletedHandles.isNotEmpty()) removePhotoRows(deletedHandles, updateStorageCount = true)
            deleteBusy.value = false
            val cu = if (plan.rows.any { it.isVideo }) "个" else "张"
            if (fail == 0) {
                deleteResult.value = null
                deleteResultTitle.value = null
                deleteOkEvent.value = Triple(deleteOkSeq.incrementAndGet(), ok, plan.rows.any { it.isVideo })
                AppLog.i("DL", "U 盘删除完成 ok=$ok / 共${plan.rows.size}")
            } else {
                deleteResultTitle.value = if (ok == 0) "删除失败" else "删除未完成"
                deleteResult.value = buildString {
                    if (ok > 0) append("已删除 ").append(ok).append(" ").append(cu).append("；")
                    append(fail).append(" ").append(cu)
                        .append("删除失败，文件可能已保护或已被移除")
                }
                AppLog.i("DL", "U 盘删除完成 ok=$ok fail=$fail / 共${plan.rows.size}")
            }
        }.apply { name = "usb-storage-delete"; isDaemon = true }.start()
    }

    /** 删除成功后批量本地行移除 + 选中态/受保护计数同步 + 单次配对缓存重建（已下载标记与本地文件不动）。
     *  ⚠️ 必须整体跑在主线程：photoRows 是 SnapshotStateList，杜绝并发修改与 O(K×N log N) 重建。 */
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun runOnMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else mainHandler.post(block)
    }

    private fun removePhotoRows(handles: Set<Int>, updateStorageCount: Boolean = false) {
        if (handles.isEmpty()) return
        runOnMain {
            var removedSelected = 0
            var removedProt = 0
            val removedRows = ArrayList<PhotoRow>(handles.size)
            for (r in photoRows) {
                if (r.handle !in handles) continue
                removedRows.add(r)
                if (r.selected.value) {
                    removedSelected++
                    bumpDaySelected(r.stamp.take(8), -1)
                }
                if (r.isProtected.value) removedProt++
            }
            if (removedRows.isEmpty()) return@runOnMain
            if (removedSelected > 0) {
                selectedCount.value = (selectedCount.value - removedSelected).coerceAtLeast(0)
                selectedRowsSet.value = selectedRowsSet.value - removedRows.toSet()
            }
            if (removedProt > 0) {
                protectedCountState.value = (protectedCountState.value - removedProt).coerceAtLeast(0)
            }
            photoRows.removeAll { it.handle in handles }
            handles.forEach { rowByHandle.remove(it) }
            refreshPairRows()
            val alive = pairRowsAll.mapTo(HashSet()) { it.key }
            if (pairSelection.value.any { it !in alive }) {
                pairSelection.value = pairSelection.value.filterTo(LinkedHashSet()) { it in alive }
            }
            if (updateStorageCount && storageMode.value) {
                storageFileCount.value = photoRows.size
            }
        }
    }

    /** Wi-Fi 卡内「扫描相机」：直接走网段扫描（跳过上次 IP） */
    fun requestWifiScan() {
        Thread { wifiConnectFlow(preferScan = true) }.start()
    }

    /** 双卡失败原因清除（用户重新点卡时调用） */
    fun clearConnFailure() {
        connFailMsg.value = ""
        scanResults.clear()
    }

    /* ---------- 事件轮询 + 失联检测 ---------- */

    /** refreshCamParams 连续全空计数：用于识别"事件通道还活着、命令通道已死"的僵死会话 */
    @Volatile private var paramsNullStreak = 0

    /** 事件轮询（**双通道**）：Wi-Fi 走原生 `0x941c GetEventEx`，USB 走 `0x90c7 GetEvent`。
     *  两条通道各做三件事：
     *   ① 会话健康（连续 3 次失败 = 死；USB 另有每 4 拍一次 `0x90C8` 命令通道体检）
     *   ② `0x4006 DevicePropChanged` → `onPropsChanged()`（白名单决定回读哪些）
     *   ③ ObjectAdded 句柄入 `usbPendingHandles` 缓冲 —— USB 侧原来是 `waitForCaptureHandles()`
     *      自己抢事件，现在有了常驻消费方，**必须改成读缓冲**，否则拍后增量刷新永远拿不到句柄。 */
    private fun startEventPolling() {
        stopEventPolling()
        usbPendingHandles.clear()
        pollerRunning = true
        eventThread = Thread {
            var failStreak = 0
            var cmdFailStreak = 0
            var beats = 0
            val t0 = System.currentTimeMillis()
            while (pollerRunning && connected) {
                val usb = usbSession
                var ok: Boolean
                if (usb != null) {
                    // USB：事件走 Interrupt-IN。返回 null = 相机忙/无事件（0x2019 也走这条），不算死。
                    val evs = try { synchronized(camMutex) { usb.getEvents() } } catch (t: Throwable) { null }
                    ok = true
                    if (evs != null) {
                        try {
                            var props: MutableList<Int>? = null
                            for ((c, p) in evs) {
                                when (c) {
                                    0x4002, 0xC101 -> usbPendingHandles.add(p)
                                    // 机身快门拍摄完成（PTP CaptureComplete，实测不带句柄）：
                                    // 机身拍不会走 App 的拍摄流程，只能靠事件触发刷新（2026-10-24）
                                    0x400D -> onBodyCaptureComplete()
                                    0x4006 -> (props ?: ArrayList<Int>(4).also { props = it }).add(p)
                                    // 其余事件码留痕（量很小）：判断 USB 上到底会推哪些事件
                                    else -> AppLog.i("GPhoto2", "usb事件 0x%04x p=%d".format(c, p))
                                }
                            }
                            props?.let { if (it.isNotEmpty()) onPropsChanged(it.toIntArray()) }
                        } catch (t: Throwable) {
                            AppLog.w("GPhoto2", "usb事件分发异常: ${t.message}")
                        }
                    }
                } else {
                    ok = try {
                        synchronized(camMutex) { GPhoto2Bridge.nativeEventPollNative() == 0 }
                    } catch (t: Throwable) { false }
                    // P2：本拍顺带取走属性变更（0x4006），按白名单决定回读哪些
                    if (ok) {
                        try {
                            val changes = synchronized(camMutex) { GPhoto2Bridge.nativePropChangesNative() }
                            if (changes != null && changes.isNotEmpty()) onPropsChanged(changes)
                        } catch (_: Throwable) {}
                        // 机身拍摄完成（0x400D）：Wi-Fi 的事件码只有 native 台账里有（取完即清空），
                        // 取出来扫一遍，命中就触发刷新（2026-10-24，与 USB 分支对齐）
                        try {
                            val ledger = synchronized(camMutex) { GPhoto2Bridge.nativeEventLogNative() }
                            if (ledger != null && ledger.isNotEmpty()) {
                                // 只打非属性事件（0x4006 会很频繁，打了会刷屏）—— 用于确认 Wi-Fi 是否上报 0x400D
                                val others = (ledger.indices step 2).map { ledger[it] }.filter { it != 0x4006 }
                                if (others.isNotEmpty())
                                    AppLog.i("GPhoto2", "wifi非属性事件: ${others.joinToString(" ") { "0x%04x".format(it) }}")
                                var i = 0
                                while (i + 1 < ledger.size) {
                                    if (ledger[i] == 0x400D) { onBodyCaptureComplete(); break }
                                    i += 2
                                }
                            }
                        } catch (_: Throwable) {}
                    }
                }
                beats++
                if (!ok) {
                    failStreak++
                    AppLog.w("GPhoto2", "poll 失败 #$failStreak (t=+${(System.currentTimeMillis() - t0) / 1000}s)")
                    if (failStreak >= 3 && connected) {
                        markSessionLost("连接超时")
                        break
                    }
                } else {
                    failStreak = 0
                    val logEvery = if (usb != null) 20 else 4
                    if (beats % logEvery == 0)
                        AppLog.i("GPhoto2", "poll ok #${beats / logEvery} (t=+${(System.currentTimeMillis() - t0) / 1000}s)")
                }
                // 命令通道体检：**事件通道活着不等于命令通道活着**（2026-10-20 卡死现场：
                // poll 一直 ok、所有 getprop 却 r=-3 rc=0x0000，App 就一直"连着"但什么都不动）。
                // 0x90C8 DeviceReady 最便宜；只有 rc=0x0000（传输层失败）才算死，0x2019(忙) 不算。
                // 使用独立计数 cmdFailStreak，避免被事件 poll ok 拍清零。
                if (ok && beats % 4 == 0) {
                    val hbRc = try {
                        synchronized(camMutex) {
                            val curUsb = usbSession
                            if (curUsb != null) curUsb.deviceReady()
                            else {
                                val b = GPhoto2Bridge.nativeRawOpNative(0x90C8, intArrayOf())
                                if (b != null && b.size >= 2)
                                    (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) else -1
                            }
                        }
                    } catch (t: Throwable) { -1 }
                    if (hbRc == 0 || hbRc == -1) {
                        cmdFailStreak++
                        AppLog.w("GPhoto2", "命令通道体检失败 rc=$hbRc → cmdFailStreak=$cmdFailStreak")
                        if (cmdFailStreak >= 3 && connected) {
                            markSessionLost("相机无响应")
                            break
                        }
                    } else {
                        cmdFailStreak = 0
                    }
                }
                // USB 用 300ms（事务便宜，求实时）；连拍时放宽到 800ms，别跟快门抢管道。
                val gap = when {
                    usbSession == null -> 850L
                    burstActive.value -> 800L
                    else -> 300L
                }
                try { Thread.sleep(gap) } catch (e: InterruptedException) { break }
            }
        }.apply {
            isDaemon = true
            name = "gphoto2-event"
            start()
        }
    }

    private fun stopEventPolling() {
        pollerRunning = false
        val t = eventThread
        eventThread = null
        t?.join(1500)
    }

    /* ---------- 自动重连（2026-10-23：1 次 → 3 次退避） ----------
     * 旧实现失联后 1.5s 只试一次就停：相机重启要 10s+，那一次必然打在"还没起来"上，
     * 用户只能手动点。现在按 5s / 15s / 45s 退避试 3 次。
     * 抖动保护：连接存活 ≥10s 才算"上一轮结束"、退避计数清零；否则沿用计数 ——
     * 否则"连上 1s 又掉"会在几秒内把 3 次机会烧完（旧版用 60s 窗口做同一件事）。 */
    private val RECONN_BACKOFF_MS = longArrayOf(5_000L, 15_000L, 45_000L)
    /** 本轮已排期的尝试次数（0..3） */
    @Volatile private var reconnAttempt = 0
    /** 取消令牌：用户手动连接/主动断开时自增，排队中的线程醒来发现 gen 变了就放弃 */
    @Volatile private var reconnGen = 0
    /** 有排期正在等待（网络恢复事件据此提前唤醒） */
    @Volatile private var reconnWaiting = false
    /** 上次连接成功时刻（抖动保护用；Wi-Fi/USB 成功都写） */
    @Volatile private var lastConnectedAt = 0L

    /** 自动重连的一次尝试正在跑（2026-10-23 用户反馈"两行信息被顶掉"）：
     *  期间**禁止任何连接流程改写 connFailMsg** —— 卡片主行必须始终是
     *  「相机连接已断开（原因）」，副行才对得上倒计时。否则每失败一次就被
     *  「未发现相机…」「自动重连未能发起…」覆盖，用户既看不到断因也看不到进度。 */
    @Volatile private var autoReconnAttempt = false

    /** 连接失败文案统一入口：自动重连期间只写日志，不抢主行（见 autoReconnAttempt） */
    private fun setConnFailMsg(msg: String) {
        if (autoReconnAttempt) { AppLog.i("GPhoto2", "自动重连：$msg"); return }
        connFailMsg.value = msg
    }

    /* ---------- 重连进度（UI 可见，2026-10-23 用户：别在后台静默重连）----------
     * 断联卡片（ConnInfoCard 副行）读这三个状态显示倒计时与阶段，让用户知道
     * "还要等几秒 / 正在连 / 已经放弃"，而不是盯着一条静态的失败原因干等。 */
    /** idle 未在重连 · waiting 倒计时等待 · connecting 正在建立会话 · exhausted 3 次用尽 */
    val reconnStage = mutableStateOf("idle")
    /** 当前是第几次（1..3；idle/exhausted 时保留最后一次的值供文案用） */
    val reconnAttemptNo = mutableStateOf(0)
    /** 距下次尝试还剩几秒（waiting 阶段每 200ms 校准一次） */
    val reconnCountdown = mutableStateOf(0)

    /** 断联卡片副行文案（null = 不显示副行） */
    fun reconnStatusText(): String? = when (reconnStage.value) {
        "waiting" -> "${reconnCountdown.value} 秒后自动重连（第 ${reconnAttemptNo.value}/${RECONN_BACKOFF_MS.size} 次）"
        "connecting" -> "正在自动重连…（第 ${reconnAttemptNo.value}/${RECONN_BACKOFF_MS.size} 次）"
        "exhausted" -> "自动重连 ${RECONN_BACKOFF_MS.size} 次失败，请点击上方卡片手动连接"
        else -> null
    }

    private fun clearReconnState() {
        reconnStage.value = "idle"
        reconnCountdown.value = 0
        reconnAttemptNo.value = 0
    }

    /** 会话失联（心跳失败/回前台体检失败）：如实更新状态，不假装还连着 */
    private fun markSessionLost(reason: String) {
        if (demoMode.value) return   // 演示模式无真实会话，"失联"无从谈起（见 resumeHealthCheck 注释）
        if (storageMode.value) return  // U 盘独立流程，不进相机失联/重连状态机
        if (!connected) return
        val wasUsb = usbSession != null
        connected = false
        pollerRunning = false
        // 断联：下载队列整体冻结（不判失败、不丢任务），重连后 resumeDownloads() 自动续传
        downloads.pauseAll()
        ptpPath = ""
        connPhase.value = "disconnected"
        connText.value = "连接已断开 · 点按重连"
        connFailMsg.value = "相机连接已断开（$reason）"
        uiLog = "相机连接已断开（$reason）"
        camStorage.value = null
        deletePlan.value = null      // 删除中失联：撤下确认框，confirmDelete 循环自行中断
        paramsReadOnly.value = false
        paramHint.value = null
        lvThreadRunning = false
        lvActive.value = false
        lvFrame.value = null
        lvSupported.value = null
        resetMovieState()
        setVideoMode(null)
        remoteOpen.value = false
        clockNoteDismissed.value = false      // 重连后重新评估是否需要提醒校时
        camClockSkewMin.value = null
        warmedUp = false                      // 重连后重新静默预热
        AppLog.i("GPhoto2", "markSessionLost: $reason")
        stopKeepAlive()
        scheduleAutoReconnect(if (wasUsb) "usb" else "wifi", reason)
    }

    /** 失联后自动重连（2026-10-20 用户要，2026-10-23 改为 3 次退避）。
     *  - 只对 Wi-Fi 主动重建会话；USB 拔线有系统广播接管，重连反而会抢在广播前面报错
     *  - 退避 5s / 15s / 45s 共 3 次；连接存活 ≥10s 才把计数清零（见 RECONN_BACKOFF_MS 注释）
     *  - 首次延迟从 1.5s 提到 5s：相机侧释放旧 PTP 会话需要时间，太早连常被 0x200F 拒
     *  - 网络恢复事件（onAvailable）可提前唤醒，不必干等退避
     *  - 3 次都失败就停在"点按重连"，原因写进 connFailMsg */
    private fun scheduleAutoReconnect(channel: String, reason: String) {
        if (channel != "wifi") {
            // USB 走系统广播接管、不自动重连 —— 但必须清掉可能残留的重连副行，
            // 否则卡片上会挂着上一轮 Wi-Fi 重连留下的“3 次均失败”（2026-10-24 修）
            clearReconnState()
            AppLog.i("GPhoto2", "失联（$reason）走 USB：等系统广播接管，不自动重连")
            return
        }
        val now = System.currentTimeMillis()
        // 稳定连接过才清零。**续排（connecting/waiting）时绝不清零** —— 否则刚 ++ 的计数被抹掉，
        // 退避永远停在第一档（表现就是无限 5 秒重试）。
        val resuming = reconnStage.value == "connecting" || reconnStage.value == "waiting"
        if (!resuming && now - lastConnectedAt >= 10_000L) reconnAttempt = 0
        if (reconnAttempt >= RECONN_BACKOFF_MS.size) {
            connText.value = "连接已断开 · 点按重连"
            // 主行保留断联原因（用户 2026-10-23：别用\"重连失败\"顶掉），"用尽"由副行说
            if (connFailMsg.value.isEmpty()) connFailMsg.value = "自动重连 ${reconnAttempt} 次均失败，请手动重连"
            reconnStage.value = "exhausted"
            reconnAttemptNo.value = reconnAttempt
            reconnCountdown.value = 0
            AppLog.i("GPhoto2", "失联（$reason）：${reconnAttempt} 次自动重连已用尽，等用户手动")
            return
        }
        val delay = RECONN_BACKOFF_MS[reconnAttempt]
        reconnAttempt++
        val gen = ++reconnGen
        reconnWaiting = true
        reconnStage.value = "waiting"
        reconnAttemptNo.value = reconnAttempt
        val deadline = now + delay
        reconnCountdown.value = (delay / 1000).toInt()
        connText.value = "连接已断开 · ${delay / 1000} 秒后自动重连（第 $reconnAttempt/${RECONN_BACKOFF_MS.size} 次）"
        AppLog.i("GPhoto2", "失联（$reason）→ ${delay}ms 后自动重连（第 $reconnAttempt/${RECONN_BACKOFF_MS.size} 次）")
        // 倒计时 ticker：200ms 校准一次（值只在整秒变化时才写 State，避免无意义重组）。
        // gen 变了 / 已不再等待 → 自行停止（不会泄漏 Handler 任务）。
        mainHandler.post(object : Runnable {
            override fun run() {
                if (gen != reconnGen || !reconnWaiting) return
                val remain = ((deadline - System.currentTimeMillis() + 999) / 1000)
                    .toInt().coerceAtLeast(0)
                if (remain != reconnCountdown.value) reconnCountdown.value = remain
                if (remain > 0) mainHandler.postDelayed(this, 200)
            }
        })
        Thread {
            try { Thread.sleep(delay) } catch (_: InterruptedException) { return@Thread }
            fireReconnect(gen, "定时")
        }.apply { isDaemon = true; name = "auto-reconnect" }.start()
        // 看门狗：相机端旧会话没释放时 probe 可能长时间阻塞，界面会一直停在"正在自动重连…"。
        // 计时从**退避到期**起算（delay + 20s）：Wi-Fi 流程本身可能要走 mDNS + /24 扫描，
        // 若从排期时刻算 15s，首轮 5s 退避后就只剩 10s，正常连接会被误杀。
        mainHandler.postDelayed(Runnable {
            if (gen != reconnGen) return@Runnable   // 已被下一轮排期取代，别误杀新的尝试
            if (!connecting) return@Runnable
            AppLog.w("GPhoto2", "自动重连 20s 未完成 → 计数为一次失败并排下一次")
            connecting = false
            wifiCancelRequested = false
            pendingChannel.value = null
            connPhase.value = "disconnected"
            connText.value = "连接已断开 · 点按重连"
            // 超时原因只记日志：主行留给断联原因，副行给倒计时（同一原因反复刷屏没意义）
            AppLog.w("GPhoto2", "自动重连超时（相机可能仍占着上一个会话）")
            onAutoReconnectAttemptFailed()      // 超时同样算一次失败，继续退避
        }, delay + 20_000)
    }

    /** 真正发起一次重连：定时到期 / 网络恢复事件共用。gen 不匹配 = 已被取消。 */
    private fun fireReconnect(gen: Int, via: String) {
        if (gen != reconnGen) { AppLog.i("GPhoto2", "自动重连（$via）已作废（gen=$gen/${reconnGen}）"); return }
        if (connected || connecting) { reconnWaiting = false; clearReconnState(); return }
        reconnWaiting = false
        reconnStage.value = "connecting"       // UI 副行切"正在自动重连…"
        reconnCountdown.value = 0
        // ⚠️ startConnect() 的返回值是**这次连接的结果**，不是"有没有发起"。
        // 相机 Wi-Fi 关着时它必然是 false（流程完整跑完、没找到相机），旧代码当成
        // "未能发起" → clearReconnState() 抹掉阶段与倒计时，还把主行改成
        // "自动重连未能发起，请手动重连"（2026-10-23 用户实测：两行信息被顶掉）。
        // 现在只以阶段推进为准：成功由 finishConnect 收尾（idle），失败由 finally 续排（waiting）。
        autoReconnAttempt = true
        val ok = try { startConnect("wifi") } catch (t: Throwable) {
            AppLog.w("GPhoto2", "自动重连异常（$via）: ${t.message}"); false
        } finally { autoReconnAttempt = false }
        AppLog.i("GPhoto2", "自动重连（$via）结束：ok=$ok connected=$connected stage=${reconnStage.value}")
        // 阶段还停在 connecting = 流程根本没跑起来（被并发守卫挡回 / 提前抛异常）：
        // 按一次失败继续退避，不能停在这里干等用户手动点。
        if (!connected && reconnStage.value == "connecting") {
            AppLog.i("GPhoto2", "自动重连（$via）未真正发起 → 按一次失败继续退避")
            onAutoReconnectAttemptFailed()
        }
    }

    /** 一次自动重连尝试结束但没连上：把下一次退避排上（用户 2026-10-23 反馈
     *  "别在后台静默重连"时顺带发现的缺陷 —— 旧代码只排一次，第一次失败就永远停了）。 */
    private fun onAutoReconnectAttemptFailed() {
        if (reconnStage.value != "connecting") return   // 用户手动发起的连接：不自动续排
        // 先占位成 waiting：看门狗与 wifiConnectFlow 的 finally 都可能调这里，
        // 占位后第二次进来 stage 已不是 connecting，直接返回（不会把退避计数烧两次）。
        reconnStage.value = "waiting"
        AppLog.i("GPhoto2", "自动重连第 ${reconnAttempt} 次未成功 → 排下一次")
        scheduleAutoReconnect("wifi", "第 ${reconnAttempt} 次重连未成功")
    }

    /** 用户主动断开 / 退出：作废排队中的自动重连，清掉网络监听。 */
    private fun cancelAutoReconnect() {
        reconnGen++                 // 让 sleep 中的线程醒来即放弃
        reconnWaiting = false
        reconnAttempt = 0
        camNetwork = null
        clearReconnState()
        unregisterNetWatch()
    }

    /* ---------- 系统网络事件（2026-10-23）：Wi-Fi 掉线不等心跳 ----------
     * 旧行为：网络层断开只能靠心跳失败发现 —— 相机被 RST 时约 2.5s，
     * 相机静默消失时每次要等满 socket 的 4s 读超时，最坏 12s 界面还显示"已连接"。
     * 现在直接向 ConnectivityManager 要 Wi-Fi 网络的生死：
     *   · onLost(相机所在受管网络) → 立即 markSessionLost → 进入退避重连（5s 首轮）
     *   · onAvailable（相机网段回来了，例如相机重启完成）→ 若正卡在退避等待里，提前发起
     * 热点直连模式（相机连手机热点）没有受管 Network（camNetwork=null），只能靠心跳 ——
     * 那是本机 AP，手机 Wi-Fi 断不断都不影响它，也不该被误判。 */
    private fun registerNetWatch() {
        if (netWatch != null) return
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val req = android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: android.net.Network) {
                val cam = camNetwork ?: return          // 热点直连：与本机 Wi-Fi 无关
                if (network != cam || !connected) return
                AppLog.w("GPhoto2", "网络事件：相机所在 Wi-Fi 已断开 → 立即判失联")
                mainHandler.post { markSessionLost("相机 Wi-Fi 已断开") }
            }

            override fun onAvailable(network: android.net.Network) {
                if (camNetwork == null) return          // 热点直连模式：与本机 Wi-Fi 无关
                if (connected || connecting || !reconnWaiting) return
                val gen = ++reconnGen                  // 作废挂起的退避定时
                AppLog.i("GPhoto2", "网络事件：Wi-Fi 已恢复 → 提前发起重连")
                Thread { fireReconnect(gen, "网络恢复") }.apply {
                    isDaemon = true
                    name = "net-reconnect"
                    start()
                }
            }
        }
        try {
            cm.registerNetworkCallback(req, cb)
            netWatch = cb
            AppLog.i("GPhoto2", "网络事件监听已注册（Wi-Fi 掉线即时判定）")
        } catch (t: Throwable) {
            AppLog.w("GPhoto2", "注册网络事件监听失败: ${t.message}")
        }
    }

    private fun unregisterNetWatch() {
        val cb = netWatch ?: return
        netWatch = null
        try {
            (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
                .unregisterNetworkCallback(cb)
            AppLog.i("GPhoto2", "网络事件监听已注销")
        } catch (_: Throwable) {}
    }

    /** 诊断：模拟一次会话失联，用于验证自动重连
     *  `adb shell am start -n com.shinemeow.app/.MainActivity --ez dropsession true` */
    fun debugDropSession() {
        if (!connected) { AppLog.w("GPhoto2", "模拟失联跳过：未连接"); return }
        AppLog.i("GPhoto2", "诊断：模拟会话失联")
        markSessionLost("诊断模拟")
    }

    /** 回前台体检：后台期间会话可能已被相机/系统掐掉 */
    fun resumeHealthCheck() {
        // 演示模式的"会话"是假数据源，没有真实 PTP 通道 → 体检必然失败，
        // 会导致 connected 被误置 false（后续写参数全被 connected 守卫静默拦掉）。
        // 2026-10-19 R9 联调实测：`am start --ez demo true` 后立刻回前台即触发。
        if (demoMode.value) return
        // U 盘是独立流程，没有 PTP 会话；绝不能让它进相机体检（否则回前台必判失联 →
        // 自动重连 + 断联卡片 + 紧凑三卡 + 热点提醒，2026-11-07 用户实测）
        if (storageMode.value) return
        if (!connected || connecting) return
        if (usbSession != null) return   // USB 会话健康由 IO 错误与拔线广播处理，无 Wi-Fi 心跳
        Thread {
            val ok = try {
                synchronized(camMutex) { GPhoto2Bridge.nativeEventPollNative() == 0 }
            } catch (t: Throwable) { false }
            if (!ok && connected) markSessionLost("连接已失效")
        }.start()
    }

    /* ---------- 后台保活（前台服务 + WifiLock）---------- */

    private fun startKeepAlive() {
        try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            if (wifiLock == null) {
                val lockMode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(lockMode, "nikon-cam")
                    .apply { setReferenceCounted(false); acquire() }
            }
            AppLog.i("GPhoto2", "WifiLock isHeld=${wifiLock?.isHeld}")
        } catch (t: Throwable) {
            AppLog.i("GPhoto2", "WifiLock 失败: $t")
        }
        CameraKeepAliveService.start(ctx)
        registerNetWatch()          // Wi-Fi onLost 即时判失联（2026-10-23）
        requestBatteryExemption()   // 首次连接弹一次系统确认框
    }

    /** 只放 WifiLock + 停前台服务。**故意不注销网络监听**：
     *  失联后正是靠 onAvailable 提前唤醒退避重连；监听随 disconnect()/shutdown() 注销。 */
    private fun stopKeepAlive() {
        try { wifiLock?.let { if (it.isHeld) it.release() } } catch (_: Throwable) {}
        wifiLock = null
        CameraKeepAliveService.stop(ctx)
    }

    /** 电池优化豁免：MIUI/原生系统会限制后台网络，豁免后前台服务才能真正保活 */
    private fun requestBatteryExemption() {
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) {
                ctx.startActivity(
                    Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:${ctx.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        } catch (t: Throwable) {
            AppLog.i("GPhoto2", "电池豁免请求失败: $t")
        }
    }

    private val shutdownDone = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onCleared() {
        super.onCleared()
        shutdown()
    }

    /** App 真正退出（isFinishing / onCleared）时整体清理 */
    fun shutdown() {
        if (!shutdownDone.compareAndSet(false, true)) return
        connected = false
        stopBurst()
        closeRemote()
        stopEventPolling()
        cancelAutoReconnect()       // 作废排队中的重连 + 注销网络监听
        stopKeepAlive()
        speedTicker?.interrupt()
        thumbIoThread?.interrupt()
        eventSyncExec.shutdownNow()
        refreshExec.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { ctx.unregisterReceiver(usbReceiver) }
        configCallbacks?.let {
            runCatching { ctx.unregisterComponentCallbacks(it) }
            configCallbacks = null
        }
        AppLog.sessionSnapshot = null
        clearHiresCache()
        thumbMem.evictAll()
        thumbFast.clear()
        thumbRowByKey.clear()
        val oldUsb = usbSession
        usbSession = null
        val hadPtp = ptpPath.isNotEmpty()
        ptpPath = ""
        synchronized(camMutex) {
            runCatching { oldUsb?.close() }
            GPhoto2Bridge.nativeTransferClose()
            if (hadPtp) runCatching { GPhoto2Bridge.nativeExit() }
        }
    }
}
