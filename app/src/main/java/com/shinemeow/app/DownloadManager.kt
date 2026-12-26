package com.shinemeow.app

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import java.util.concurrent.atomic.AtomicLong

/** 下载队列条目状态 */
enum class QStatus { QUEUED, RUNNING, DONE, FAILED, CANCELED }

/** 下载队列条目：一个文件一条；状态被下载管理页与全屏预览页共同读取（单一真相源） */
class QueueItem(val handle: Int, val name: String, val type: String, val stamp: String) {
    /** 队列内唯一稳定 ID：避免同句柄反复重下时 LazyColumn key 冲突 */
    val uid: Long = nextUid.incrementAndGet()
    val status = mutableStateOf(QStatus.QUEUED)
    val total = mutableStateOf(0L)
    val got = mutableStateOf(0L)
    /** 入队后后台预取的文件大小（0x9421）；0 = 未知，总进度分母按已知均值估计 */
    val expectedBytes = mutableStateOf(0L)
    val speed = mutableStateOf("")
    @Volatile var cancelRequested = false
    /** 断联冻结（2026-10-23）：true = 仍属于待下载任务，但 worker 不再消费它 ——
     *  等重连后 `resumeAll()` 自动继续。 */
    val paused = mutableStateOf(false)
    /** 实际下载耗时（ms）：DONE 时有效，0 = 未完成/被取消 */
    var elapsedMs: Long = 0

    @Volatile private var lastProgressMs = 0L

    fun publishProgress(nowGot: Long, total: Long) {
        val now = System.currentTimeMillis()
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

    companion object {
        private val nextUid = AtomicLong(0L)
    }
}

/** 下载队列：状态与串行调度的单一真相源（单张/批量全量入队，串行 worker 消费）。
 *  - 内部 [items] 在 [lock] 下维护调度真源；对外 [queue] 为 Compose SnapshotStateList，
 *    全部结构变更经 [onMain] 派发至主线程提交，杜绝跨线程修改 SnapshotStateList 引发 CME。
 *  - 后台只读遍历请调用 [snapshot]，不要直接迭代 [queue]。 */
class DownloadManager(
    private val runItem: (QueueItem) -> Unit,
    private val onWorkerExit: (ok: Int, fail: Int) -> Unit,
    private val onMain: (() -> Unit) -> Unit = { it() }
) {
    val queue = mutableStateListOf<QueueItem>()
    private val items = ArrayList<QueueItem>()
    private val lock = Object()
    private val syncSeq = AtomicLong(0L)
    @Volatile private var workerRunning = false

    private fun publishQueueLocked() {
        val snap = items.toList()
        val seq = syncSeq.incrementAndGet()
        onMain {
            if (seq != syncSeq.get()) return@onMain
            queue.clear()
            queue.addAll(snap)
        }
    }

    /** 线程安全快照（供后台测速/大小预取线程读取，绝不触发 SnapshotStateList CME） */
    fun snapshot(): List<QueueItem> = synchronized(lock) { items.toList() }

    /** 活跃任务数（顶栏队列按钮角标） */
    val activeCount: Int
        get() = synchronized(lock) {
            items.count {
                val st = it.status.value
                st == QStatus.QUEUED || st == QStatus.RUNNING
            }
        }

    private fun isActiveStatus(st: QStatus): Boolean = st == QStatus.QUEUED || st == QStatus.RUNNING

    /** 入队（去重：同句柄已有 QUEUED/RUNNING 则忽略；其余终态含 FAILED/DONE/CANCELED 全部先清再入） */
    fun enqueue(row: PhotoRow) {
        enqueueItem(QueueItem(row.handle, row.name, row.type, row.stamp))
    }

    /** 内部/测试直入一条（按 handle 去重并拉起 worker） */
    internal fun enqueueItem(item: QueueItem) {
        synchronized(lock) {
            if (items.any { it.handle == item.handle && isActiveStatus(it.status.value) }) return
            items.removeAll { it.handle == item.handle }
            items.add(item)
            publishQueueLocked()
        }
        ensureWorker()
    }

    /** 批量入队（锁内统一按 handle 去重，清理旧终态含 FAILED，杜绝 LazyColumn 重复 key 崩溃） */
    fun enqueueAll(newItems: List<QueueItem>) {
        var added = false
        synchronized(lock) {
            for (item in newItems) {
                if (items.any { it.handle == item.handle && isActiveStatus(it.status.value) }) continue
                items.removeAll { it.handle == item.handle }
                items.add(item)
                added = true
            }
            if (added) publishQueueLocked()
        }
        if (added) ensureWorker()
    }

    /** 演示数据入队：只入队、不起 worker（假下载由 PerfTrace 诊断线程自己驱动进度） */
    fun enqueueDemo(newItems: List<QueueItem>) {
        synchronized(lock) {
            for (item in newItems) {
                items.removeAll { it.handle == item.handle }
                items.add(item)
            }
            publishQueueLocked()
        }
    }

    /** 清空调度队列（演示模式退出 / 重置用；不触碰 cancelRequested） */
    fun clearAll() {
        synchronized(lock) {
            items.clear()
            publishQueueLocked()
        }
    }

    /** 失败/取消后的重试：锁内校验终态后复位状态重新排队，防止误清 RUNNING 项进度 */
    fun retry(item: QueueItem) {
        var shouldStart = false
        synchronized(lock) {
            if (!isActiveStatus(item.status.value)) {
                item.cancelRequested = false
                item.paused.value = false
                item.resetProgress()
                item.speed.value = ""
                item.elapsedMs = 0L
                item.status.value = QStatus.QUEUED
                if (items.none { it === item }) {
                    items.removeAll { it.handle == item.handle && !isActiveStatus(it.status.value) }
                    items.add(item)
                    publishQueueLocked()
                }
                shouldStart = true
            }
        }
        if (shouldStart) ensureWorker()
    }

    /* ---------- 断联冻结 / 重连续传 ---------- */

    /** 断联：冻结所有 QUEUED/RUNNING 项（RUNNING 由 runItem 的断联分支退回 QUEUED）。 */
    fun pauseAll() {
        synchronized(lock) {
            items.forEach {
                val st = it.status.value
                if (st == QStatus.QUEUED || st == QStatus.RUNNING) {
                    it.paused.value = true
                }
            }
        }
    }

    /** 重连：解除冻结（含仍在途的 RUNNING 项，防快速重连退回 QUEUED 后永久冻死）+ 重排失败项。 */
    fun resumeAll(): Int {
        var n = 0
        synchronized(lock) {
            items.forEach {
                when (it.status.value) {
                    QStatus.RUNNING -> if (it.paused.value) { it.paused.value = false }
                    QStatus.QUEUED -> if (it.paused.value) { it.paused.value = false; n++ }
                    QStatus.FAILED -> {
                        it.paused.value = false
                        it.cancelRequested = false
                        it.resetProgress()
                        it.speed.value = ""
                        it.elapsedMs = 0L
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
        get() = synchronized(lock) {
            items.any {
                val st = it.status.value
                it.paused.value && (st == QStatus.QUEUED || st == QStatus.FAILED)
            }
        }

    /** 取消：统一先置 cancelRequested（堵住 QUEUED→RUNNING TOCTOU 幽灵下载）；排队中同步移除 */
    fun cancel(item: QueueItem) {
        synchronized(lock) {
            val st = item.status.value
            if (st == QStatus.QUEUED || st == QStatus.RUNNING) {
                item.cancelRequested = true
            }
            if (st == QStatus.QUEUED) {
                if (items.remove(item)) publishQueueLocked()
            }
        }
    }

    /** 划走条目（滑动删除）：活动项先置取消标志并立即移出队列 */
    fun dismiss(item: QueueItem) {
        synchronized(lock) {
            val st = item.status.value
            if (st == QStatus.QUEUED || st == QStatus.RUNNING) {
                item.cancelRequested = true
            }
            if (items.remove(item)) publishQueueLocked()
        }
    }

    /** 清空已完成/已取消条目（失败项保留以便重试） */
    fun clearFinished() {
        synchronized(lock) {
            val removed = items.removeAll {
                val st = it.status.value
                st == QStatus.DONE || st == QStatus.CANCELED
            }
            if (removed) publishQueueLocked()
        }
    }

    /** 一键取消所有活动任务：排队中/下载中一律置取消标志并移出列表 */
    fun cancelAll() {
        synchronized(lock) {
            val removed = items.removeAll { item ->
                val st = item.status.value
                if (st == QStatus.QUEUED || st == QStatus.RUNNING) {
                    item.cancelRequested = true
                    true
                } else {
                    false
                }
            }
            if (removed) publishQueueLocked()
        }
    }

    /** 串行 worker：锁内原子取项并切 RUNNING、取空与复位 workerRunning 在同一锁内完成，
     *  外层 try/finally 兜底确保异常绝不永久锁死队列，onWorkerExit 放锁外避免丢唤醒。 */
    fun ensureWorker() {
        synchronized(lock) {
            if (workerRunning) return
            workerRunning = true
        }
        Thread {
            var ok = 0
            var fail = 0
            try {
                while (true) {
                    val item = synchronized(lock) {
                        val next = items.firstOrNull {
                            it.status.value == QStatus.QUEUED && !it.paused.value && !it.cancelRequested
                        }
                        if (next == null) {
                            workerRunning = false
                            null
                        } else {
                            next.status.value = QStatus.RUNNING
                            next
                        }
                    } ?: break
                    try {
                        runItem(item)
                    } catch (t: Throwable) {
                        AppLog.e("DL", "runItem 异常 handle=${item.handle}: ${t.message}", t)
                        val st = item.status.value
                        if (st == QStatus.RUNNING || st == QStatus.QUEUED) {
                            item.status.value = QStatus.FAILED
                        }
                    }
                    when (item.status.value) {
                        QStatus.DONE -> ok++
                        QStatus.FAILED -> fail++
                        else -> {}
                    }
                }
            } finally {
                synchronized(lock) { workerRunning = false }
            }
            try {
                onWorkerExit(ok, fail)
            } catch (t: Throwable) {
                AppLog.e("DL", "onWorkerExit 异常: ${t.message}", t)
            }
        }.apply {
            isDaemon = true
            name = "download-worker"
            start()
        }
    }
}
