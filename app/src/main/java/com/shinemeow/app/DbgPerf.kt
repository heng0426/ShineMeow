package com.shinemeow.app

import android.view.Choreographer
import androidx.compose.runtime.mutableStateOf
import java.util.Locale

/**
 * 应用内录制开关（诊断，2026-10-23）。
 *
 * 为什么不用 adb 采：`adb shell input swipe` 注入不出手指那种事件节奏，测出来永远满帧；
 * atrace 本身又把每帧从 5ms 拉到 15ms，数据被污染。
 * 所以改成**用户自己控制区间**：点开关开始记，滑完点停止，只统计这段区间内的帧，
 * 结果同时写 logcat 并显示在开关旁边。
 *
 * 采集内容（全部主线程，开销 = 每帧几个加法）：
 *  - dt：相邻两次 vsync 回调间隔，>10ms 视为错过 120Hz 的一帧
 *  - animUsed：本回调之前（Compose 重组 + 所有 Animatable）已花掉的时间
 *  - 各埋点累计：格子组装次数/耗时、置顶胶囊、滚动条、分块加载
 *  - 最慢 6 帧明细
 */
object DbgPerf {
    /** 由 `am start --ez dbgpanel true` 打开：Compose 可观测状态，触发录制浮标显隐 */
    private val availableState = mutableStateOf(false)
    var available: Boolean
        get() = availableState.value
        set(v) { availableState.value = v }

    /** 自测模式：`--ez dbgscroll true` 时自动滚一段并出报告（本地量，不用手滑） */
    @Volatile var autoScroll = false

    /** 由调用方注入：录制时读它的 layoutInfo（可见格子数、首索引、视口高） */
    @Volatile var gridState: androidx.compose.foundation.lazy.grid.LazyGridState? = null

    /** 埋点是否生效（= 正在录制） */
    @Volatile var on = false
        private set

    /** UI 用：是否正在录制 */
    val armed = mutableStateOf(false)
    /** UI 用：实时摘要 / 结果摘要 */
    val liveText = mutableStateOf("")

    // ---- 一帧内的累计（主线程读写，无需原子） ----
    var cellN = 0
    var cellNs = 0L
    var gridNs = 0L
    var pillNs = 0L
    var sbNs = 0L
    var chunkNs = 0L
    var chunkN = 0
    var gridN = 0
    var evN = 0          // 本帧处理的指针事件数（历史采样也算一条）
    var measN = 0        // 本帧网格被测量了几次
    var measNs = 0L      // 这些测量耗时合计
    var cellMeasNs = 0L  // 其中"格子自身布局"耗时（用来区分网格簿记 vs 格子布局）

    private val keyCount = HashMap<String, Int>()

    fun cell(t0: Long, key: String) {
        if (on) {
            cellN++
            cellNs += System.nanoTime() - t0
            keyCount[key] = (keyCount[key] ?: 0) + 1
        }
    }

    fun addGrid(ns: Long) { if (on) gridNs += ns }
    fun addPill(ns: Long) { if (on) pillNs += ns }
    fun addSb(ns: Long) { if (on) sbNs += ns }
    fun addChunk(ns: Long) {
        if (on) {
            chunkN++
            chunkNs += ns
        }
    }

    // ---- 录制缓冲（按需分配，Release 常规使用零内存开销） ----
    private const val MAX_FRAMES = 20000
    private var dts = FloatArray(0)
    private var useds = FloatArray(0)
    private var nCells = IntArray(0)
    private var cellMs = FloatArray(0)
    private var pillMs = FloatArray(0)
    private var sbMs = FloatArray(0)
    private var chunkCnt = IntArray(0)
    private var evs = IntArray(0)
    private var meas = IntArray(0)
    private var measMs = FloatArray(0)
    private var cellMeasMs = FloatArray(0)
    private var vis = IntArray(0)
    private var firstIdx = IntArray(0)
    private var vpH = FloatArray(0)
    private var distinct = IntArray(0)
    private var maxRep = IntArray(0)

    private fun ensureBuffers() {
        if (dts.size == MAX_FRAMES) return
        dts = FloatArray(MAX_FRAMES)
        useds = FloatArray(MAX_FRAMES)
        nCells = IntArray(MAX_FRAMES)
        cellMs = FloatArray(MAX_FRAMES)
        pillMs = FloatArray(MAX_FRAMES)
        sbMs = FloatArray(MAX_FRAMES)
        chunkCnt = IntArray(MAX_FRAMES)
        evs = IntArray(MAX_FRAMES)
        meas = IntArray(MAX_FRAMES)
        measMs = FloatArray(MAX_FRAMES)
        cellMeasMs = FloatArray(MAX_FRAMES)
        vis = IntArray(MAX_FRAMES)
        firstIdx = IntArray(MAX_FRAMES)
        vpH = FloatArray(MAX_FRAMES)
        distinct = IntArray(MAX_FRAMES)
        maxRep = IntArray(MAX_FRAMES)
    }

    private var count = 0
    private var startNs = 0L
    private var prevNs = 0L
    private var installed = false
    private var lastLiveNs = 0L

    private var totCellN = 0
    private var totCellMs = 0.0
    private var totPillMs = 0.0
    private var totSbMs = 0.0
    private var totChunkN = 0
    private var totChunkMs = 0.0
    private var totEv = 0
    private var totMeas = 0
    private var maxEv = 0
    private var maxMeas = 0
    private var maxVis = 0
    private var maxRepeatSeen = 0
    private var grow = 0

    fun install() {
        ensureBuffers()
        if (installed) return
        installed = true
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val now = System.nanoTime()
                if (on) record(frameTimeNanos, now)
                cellN = 0; cellNs = 0; gridNs = 0; pillNs = 0; sbNs = 0; chunkN = 0; chunkNs = 0; gridN = 0
                evN = 0; measN = 0; measNs = 0; cellMeasNs = 0
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        Choreographer.getInstance().postFrameCallback(cb)
        AppLog.w("DbgPerf", "录制器已安装")
    }

    private fun record(frameTimeNanos: Long, now: Long) {
        if (count >= MAX_FRAMES) return
        val used = (now - frameTimeNanos) / 1_000_000.0
        val dt = if (prevNs == 0L) 0.0 else (now - prevNs) / 1_000_000.0
        prevNs = now
        val i = count
        dts[i] = dt.toFloat()
        useds[i] = used.toFloat()
        nCells[i] = cellN
        cellMs[i] = (cellNs / 1_000_000.0).toFloat()
        pillMs[i] = (pillNs / 1_000_000.0).toFloat()
        sbMs[i] = (sbNs / 1_000_000.0).toFloat()
        chunkCnt[i] = chunkN
        val li = gridState?.layoutInfo
        vis[i] = li?.visibleItemsInfo?.size ?: -1
        firstIdx[i] = gridState?.firstVisibleItemIndex ?: -1
        vpH[i] = if (li == null) -1f else (li.viewportEndOffset - li.viewportStartOffset) / 1000f
        if (vis[i] > maxVis) maxVis = vis[i]
        evs[i] = evN
        meas[i] = measN
        measMs[i] = (measNs / 1_000_000.0).toFloat()
        cellMeasMs[i] = (cellMeasNs / 1_000_000.0).toFloat()
        totEv += evN
        totMeas += measN
        distinct[i] = keyCount.size
        maxRep[i] = if (keyCount.isEmpty()) 0 else keyCount.values.max()
        if (distinct[i] > 0 && keyCount.isNotEmpty()) grow++
        if (maxRep[i] > maxRepeatSeen) maxRepeatSeen = maxRep[i]
        keyCount.clear()
        if (evN > maxEv) maxEv = evN
        if (measN > maxMeas) maxMeas = measN
        totCellN += cellN
        totCellMs += cellMs[i]
        totPillMs += pillMs[i]
        totSbMs += sbMs[i]
        totChunkN += chunkN
        totChunkMs += chunkNs / 1_000_000.0
        count++

        if (now - lastLiveNs > 500_000_000L && count > 20) {
            lastLiveNs = now
            var jank = 0
            for (k in 0 until count) if (dts[k] > 10f) jank++
            liveText.value = String.format(
                Locale.US, "● %.0ffps 掉帧%.1f%% %.1fs",
                count * 1e9 / (now - startNs), jank * 100.0 / count, (now - startNs) / 1e9
            )
        }
    }

    fun arm() {
        ensureBuffers()
        count = 0
        totCellN = 0; totCellMs = 0.0; totPillMs = 0.0; totSbMs = 0.0; totChunkN = 0; totChunkMs = 0.0
        totEv = 0; totMeas = 0; maxEv = 0; maxMeas = 0; maxVis = 0; maxRepeatSeen = 0; grow = 0
        keyCount.clear()
        startNs = System.nanoTime()
        prevNs = 0L
        lastLiveNs = 0L
        on = true
        armed.value = true
        liveText.value = "● 开始…"
        AppLog.w("DbgPerf", "===== 开始录制 =====")
    }

    /** 停止并输出报告；返回同一份文本（UI 显示用） */
    fun stop(): String {
        on = false
        armed.value = false
        val endNs = System.nanoTime()
        val n = count
        if (n < 10) {
            liveText.value = "样本太少(${n}帧)"
            AppLog.w("DbgPerf", "样本太少: $n 帧")
            return liveText.value!!
        }
        val secs = (endNs - startNs) / 1e9
        val fps = n / secs
        var jank = 0
        var jank2 = 0
        for (k in 0 until n) {
            if (dts[k] > 10f) jank++
            if (dts[k] > 20f) jank2++
        }
        val sDt = sorted(dts, n)
        val sUsed = sorted(useds, n)
        val sb = StringBuilder()
        sb.append(String.format(Locale.US, "录制 %.2fs / %d 帧 / %.1ffps", secs, n, fps))
        sb.append(
            String.format(
                Locale.US, "\n帧间隔 P50 %.1f P90 %.1f P99 %.1f max %.1f ms",
                sDt[n / 2], sDt[(n * 9) / 10], sDt[(n * 99) / 100], sDt[n - 1]
            )
        )
        sb.append(
            String.format(
                Locale.US, "\n错过120Hz %d 帧 (%.1f%%)，>20ms %d 帧 (%.1f%%)",
                jank, jank * 100.0 / n, jank2, jank2 * 100.0 / n
            )
        )
        sb.append(
            String.format(
                Locale.US, "\nanimUsed P50 %.2f P90 %.2f P99 %.2f max %.2f ms",
                sUsed[n / 2], sUsed[(n * 9) / 10], sUsed[(n * 99) / 100], sUsed[n - 1]
            )
        )
        sb.append(
            String.format(
                Locale.US, "\n测量 总 %d 次（最多 %d 次/帧）| 可见最多 %d 个 | 同一格最多重复 %d 次/帧",
                totMeas, maxMeas, maxVis, maxRepeatSeen
            )
        )
        sb.append(
            String.format(
                Locale.US, "\n格子重组 %d 次 / %.1fms（均 %.2fms）",
                totCellN, totCellMs, if (totCellN > 0) totCellMs / totCellN else 0.0
            )
        )
        sb.append(
            String.format(
                Locale.US, "\n置顶胶囊 %.1fms | 滚动条 %.1fms | 分块 %d 次 %.0fms",
                totPillMs, totSbMs, totChunkN, totChunkMs
            )
        )
        val order = (0 until n).sortedByDescending { dts[it] }
        for (k in 0 until minOf(6, order.size)) {
            val i = order[k]
            sb.append(
                String.format(
                    Locale.US, "\n最慢 dt=%.1f used=%.1f meas=%d(%.1fms 其中格子布局%.1fms) cells=%d comp=%.2f vis=%d idx=%d",
                    dts[i], useds[i], meas[i], measMs[i], cellMeasMs[i], nCells[i], cellMs[i], vis[i], firstIdx[i]
                )
            )
        }
        val text = sb.toString()
        for (line in text.split("\n")) AppLog.w("DbgPerf", line)
        liveText.value = String.format(
            Locale.US, "%.0ffps 掉帧%.1f%% P90 %.1fms",
            fps, jank * 100.0 / n, sDt[(n * 9) / 10]
        )
        return text
    }

    private fun sorted(src: FloatArray, n: Int): FloatArray {
        val a = FloatArray(n)
        System.arraycopy(src, 0, a, 0, n)
        a.sort()
        return a
    }
}
