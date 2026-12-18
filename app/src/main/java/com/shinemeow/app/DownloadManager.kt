package com.shinemeow.app

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

/** 下载队列条目状态 */
enum class QStatus { QUEUED, RUNNING, DONE, FAILED, CANCELED }

/** 下载队列条目：一个文件一条；状态被下载管理页与全屏预览页共同读取（单一真相源） */
class QueueItem(val handle: Int, val name: String, val type: String, val stamp: String) {
    val status = mutableStateOf(QStatus.QUEUED)
    val total = mutableStateOf(0L)
    val got = mutableStateOf(0L)
    /** 入队后后台预取的文件大小（0x9421）；0 = 未知，总进度分母按已知均值估计 */
    val expectedBytes = mutableStateOf(0L)
    val speed = mutableStateOf("")
    @Volatile var cancelRequested = false
    /** 断联冻结（2026-10-23）：true = 仍属于待下载任务，但 worker 不再消费它 ——
     *  等重连后 `resumeAll()` 自动继续。与 CANCELED 的区别是**不丢任务**；
     *  与 FAILED 的区别是**不计数为失败**、不弹「下载完成：失败 N」。
     *  用 State 而非普通字段：下载页的「等待重连…」文案要跟着它变。 */
    val paused = mutableStateOf(false)
    /** 实际下载耗时（ms）：DONE 时有效，0 = 未完成/被取消 */
    var elapsedMs: Long = 0

    /* ---------- 进度写入节流 ----------
     * USB 整包模式是"每 64KB bulk 回调一次"（50MB NEF ≈ 800 次），分段/Wi-Fi 是
     * 每 1MB 一次。got 是可观察状态，每次写入都会推进快照并唤醒观察者 —— 下载页顶层
     * 的多个 count/any/firstOrNull 会被全部重算，整页重组 = 下载页卡顿的主因。
     * 节流放在写入侧（而不是 UI 读取侧）：读取侧节流省不掉快照写入本身的开销。
     * 完成时强制 flush，否则进度条会停在 97% 然后直接跳"完成"。 */
    @Volatile private var lastProgressMs = 0L

    fun publishProgress(nowGot: Long, total: Long) {
        val now = System.currentTimeMillis()
        // V 级：逐块明细（仅"详细日志"开启时入文件）—— 判断"卡在哪一块/哪一块特别慢"
        if (AppLog.verbose) AppLog.v(
            "DL", "块 got=$nowGot/$total dt=${now - lastProgressMs}ms"
        )
        if (nowGot >= total || now - lastProgressMs >= UiSpec.PROGRESS_THROTTLE_MS) {
            got.value = nowGot
            lastProgressMs = now
        }
    }

    /** 终态前强制写入一次真实进度（完成/失败/取消） */
    fun flushProgress(nowGot: Long) {
        got.value = nowGot
        lastProgressMs = System.currentTimeMillis()
    }

    fun resetProgress() {
        got.value = 0
        lastProgressMs = 0L
    }
}

/** 下载队列：状态与串行调度的单一真相源（单张/批量全量入队，串行 worker 消费）。
 *  传输 IO 不在这里 —— runItem 由 MainViewModel 注入（持 camMutex 走 PTP 分块读取+保存），
 *  worker 收尾回调 onWorkerExit(ok, fail) 供 VM 做批量完成提醒与通知栏清理。 */
class DownloadManager(
    private val runItem: (QueueItem) -> Unit,
    private val onWorkerExit: (ok: Int, fail: Int) -> Unit
) {
    val queue = mutableStateListOf<QueueItem>()
    private val lock = Object()
    @Volatile private var workerRunning = false

    /** 活跃任务数（顶栏队列按钮角标） */
    val activeCount: Int
        get() = queue.count { it.status.value in setOf(QStatus.QUEUED, QStatus.RUNNING) }

    /** 入队（去重：同一文件已在排队/下载中则忽略；重新下载清掉同句柄旧完成/取消条目） */
    fun enqueue(row: PhotoRow) {
        synchronized(lock) {
            if (queue.any {
                    it.handle == row.handle &&
                        it.status.value in setOf(QStatus.QUEUED, QStatus.RUNNING)
                }) return
            queue.removeAll {
                it.handle == row.handle && it.status.value in setOf(QStatus.DONE, QStatus.CANCELED)
            }
            queue.add(QueueItem(row.handle, row.name, row.type, row.stamp))
        }
        ensureWorker()
    }

    /** 批量入队（调用方已按句柄去重；锁内追加与单条入队互斥） */
    fun enqueueAll(items: List<QueueItem>) {
        synchronized(lock) { items.forEach { queue.add(it) } }
        ensureWorker()
    }

    /** 演示数据入队：只入队、不起 worker（假下载由 PerfTrace 诊断线程自己驱动进度） */
    fun enqueueDemo(items: List<QueueItem>) {
        synchronized(lock) { queue.addAll(items) }
    }

    /** 清空调度队列（演示模式退出 / 重置用；不触碰 cancelRequested） */
    fun clearAll() {
        synchronized(lock) { queue.clear() }
    }

    /** 失败/取消后的重试：复用条目，状态复位重新排队 */
    fun retry(item: QueueItem) {
        item.cancelRequested = false
        item.paused.value = false    // 手动重试 = 明确要下，不再受"等待重连"冻结
        item.got.value = 0
        synchronized(lock) {
            if (item.status.value !in setOf(QStatus.QUEUED, QStatus.RUNNING)) {
                item.status.value = QStatus.QUEUED
                if (queue.none { it === item }) queue.add(item)
            }
        }
        ensureWorker()
    }

    /* ---------- 断联冻结 / 重连续传（2026-10-23 用户要）----------
     * 旧行为：断联后 worker 继续取 QUEUED 项，每条 runItem 开头 `if (!connected)` 直接
     * 置 FAILED —— 几百个任务几十毫秒内全变失败，重连后得手动一个个点重试。
     * 现在断联先把队列冻住（paused），重连后 resumeAll() 把冻结项和失败项一起重排。 */

    /** 断联：冻结所有 QUEUED/RUNNING 项（RUNNING 由 runItem 的断联分支退回 QUEUED）。 */
    fun pauseAll() {
        synchronized(lock) {
            queue.forEach {
                if (it.status.value == QStatus.QUEUED || it.status.value == QStatus.RUNNING) {
                    it.paused.value = true
                }
            }
        }
    }

    /** 重连：解除冻结 + 把失败项重新排队。返回本次恢复的任务数（0 = 无事可做）。 */
    fun resumeAll(): Int {
        var n = 0
        synchronized(lock) {
            queue.forEach {
                when (it.status.value) {
                    QStatus.QUEUED -> if (it.paused.value) { it.paused.value = false; n++ }
                    // 失败项一并重试（用户要求"重连后自动继续全部的失败任务"）：
                    // 因为断联瞬间可能有几条已经被判失败（IO 先于 pauseAll 返回）
                    QStatus.FAILED -> {
                        it.paused.value = false
                        it.cancelRequested = false
                        it.resetProgress()
                        it.status.value = QStatus.QUEUED
                        n++
                    }
                    else -> {}
                }
            }
        }
        if (n > 0) ensureWorker()
        return n
    }

    /** 队列里是否还有"等重连"的条目（worker 提前退出的判定依据） */
    val hasPaused: Boolean
        get() = queue.any {
            it.paused.value && it.status.value in setOf(QStatus.QUEUED, QStatus.FAILED)
        }

    /** 取消：排队中 = 直接移除；下载中 = 置取消标志（当前分块写完后停止） */
    fun cancel(item: QueueItem) {
        when (item.status.value) {
            QStatus.QUEUED -> synchronized(lock) { queue.remove(item) }
            QStatus.RUNNING -> item.cancelRequested = true
            else -> {}
        }
    }

    /** 划走条目（滑动删除）：未下载 → 移出队列；下载中 → 置取消标志（当前分块写完即停）
     *  并立刻移出列表 —— worker 收尾对已移除条目写终态无副作用（对象不再被任何 UI 引用，
     *  queueStats/总览卡都只遍历列表）；已完成/已取消/失败 → 直接移除。 */
    fun dismiss(item: QueueItem) {
        if (item.status.value == QStatus.RUNNING) item.cancelRequested = true
        synchronized(lock) { queue.remove(item) }
    }

    /** 清空已完成/已取消条目（失败项保留以便重试） */
    fun clearFinished() {
        synchronized(lock) {
            queue.removeAll { it.status.value in setOf(QStatus.DONE, QStatus.CANCELED) }
        }
    }

    /** 一键取消所有活动任务：排队中直接移除；下载中置取消标志（当前分块写完即停）
     *  并立刻移出列表 —— 语义与单条滑动删除（dismiss）一致，取消即清场，列表只剩
     *  已完成/失败，无需再点「清空已完成」。worker 收尾对已移除条目写终态无副作用
     *  （对象不再被任何 UI 引用，queueStats/总览卡只遍历列表）。 */
    fun cancelAll() {
        synchronized(lock) {
            queue.removeAll { item ->
                when (item.status.value) {
                    QStatus.QUEUED -> true
                    QStatus.RUNNING -> {
                        item.cancelRequested = true
                        true
                    }
                    else -> false
                }
            }
        }
    }

    /** 串行 worker：逐条取 QUEUED 交给 runItem；队列清空后回调收尾并复位。
     *  **paused 条目不算可消费任务** —— 断联冻结时 worker 自然退出，队列原样留着等重连。 */
    fun ensureWorker() {
        synchronized(lock) {
            if (workerRunning) return
            workerRunning = true
        }
        var ok = 0
        var fail = 0
        Thread {
            while (true) {
                val item = synchronized(lock) {
                    queue.firstOrNull { it.status.value == QStatus.QUEUED && !it.paused.value }
                } ?: break
                runItem(item)
                when (item.status.value) {
                    QStatus.DONE -> ok++
                    QStatus.FAILED -> fail++
                    else -> {}
                }
            }
            onWorkerExit(ok, fail)
            synchronized(lock) { workerRunning = false }
        }.apply {
            isDaemon = true
            name = "download-worker"
            start()
        }
    }
}
