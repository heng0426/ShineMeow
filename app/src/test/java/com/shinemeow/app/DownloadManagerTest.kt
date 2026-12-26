package com.shinemeow.app

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadManagerTest {

    private fun newItem(handle: Int, name: String = "IMG_$handle.JPG"): QueueItem =
        QueueItem(handle, name, "JPG", "20261226-120000")

    @Test
    fun enqueueAllDeduplicatesActiveAndReplacesFailed() {
        val firstDone = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        val attempt = AtomicInteger(0)
        val dm = DownloadManager(
            runItem = { item ->
                if (attempt.incrementAndGet() == 1) {
                    item.status.value = QStatus.FAILED
                    firstDone.countDown()
                } else {
                    item.status.value = QStatus.DONE
                    secondDone.countDown()
                }
            },
            onWorkerExit = { _, _ -> },
        )

        val first = newItem(101)
        dm.enqueueAll(listOf(first))
        assertTrue(firstDone.await(3, TimeUnit.SECONDS))
        assertEquals(QStatus.FAILED, first.status.value)

        val second = newItem(101)
        assertNotEquals(first.uid, second.uid)
        dm.enqueueAll(listOf(second, newItem(101)))
        assertTrue(secondDone.await(3, TimeUnit.SECONDS))

        val snap = dm.snapshot()
        assertEquals(1, snap.size)
        assertEquals(second.uid, snap[0].uid)
        assertEquals(QStatus.DONE, snap[0].status.value)
    }

    @Test
    fun runItemExceptionMarksFailedWithoutDeadlockingSubsequentItems() {
        val batchDone = CountDownLatch(1)
        val thirdDone = CountDownLatch(1)
        val ran = CopyOnWriteArrayList<Int>()
        val dm = DownloadManager(
            runItem = { item ->
                ran.add(item.handle)
                if (item.handle == 1) throw RuntimeException("boom")
                item.status.value = QStatus.DONE
                if (item.handle == 3) thirdDone.countDown()
            },
            onWorkerExit = { ok, fail ->
                if (ok == 1 && fail == 1) batchDone.countDown()
            },
        )

        val i1 = newItem(1)
        val i2 = newItem(2)
        dm.enqueueAll(listOf(i1, i2))
        assertTrue(batchDone.await(3, TimeUnit.SECONDS))
        assertEquals(QStatus.FAILED, i1.status.value)
        assertEquals(QStatus.DONE, i2.status.value)

        // Worker must remain restartable after exception in previous batch
        val i3 = newItem(3)
        dm.enqueueAll(listOf(i3))
        assertTrue(thirdDone.await(3, TimeUnit.SECONDS))
        assertEquals(listOf(1, 2, 3), ran)
    }

    @Test
    fun cancelAndDismissMarkQueuedItemsCanceledAndPreventExecution() {
        val item1Started = CountDownLatch(1)
        val releaseItem1 = CountDownLatch(1)
        val workerDone = CountDownLatch(1)
        val executed = CopyOnWriteArrayList<Int>()
        val dm = DownloadManager(
            runItem = { item ->
                executed.add(item.handle)
                if (item.handle == 1) {
                    item1Started.countDown()
                    releaseItem1.await(3, TimeUnit.SECONDS)
                }
                item.status.value = QStatus.DONE
            },
            onWorkerExit = { _, _ -> workerDone.countDown() },
        )

        val i1 = newItem(1)
        val i2 = newItem(2)
        val i3 = newItem(3)
        dm.enqueueAll(listOf(i1, i2, i3))
        assertTrue(item1Started.await(3, TimeUnit.SECONDS))

        dm.cancel(i2)
        dm.dismiss(i3)
        assertTrue(i2.cancelRequested)
        assertTrue(i3.cancelRequested)

        releaseItem1.countDown()
        assertTrue(workerDone.await(3, TimeUnit.SECONDS))
        assertEquals(listOf(1), executed)
        assertEquals(1, dm.snapshot().size)
    }

    @Test
    fun pauseAllAndResumeAllUnpausesRunningAndRetriesQueuedAndFailed() {
        val item1Started = CountDownLatch(1)
        val releaseItem1 = CountDownLatch(1)
        val allFinished = CountDownLatch(2)
        val dm = DownloadManager(
            runItem = { item ->
                if (item.handle == 1) {
                    item1Started.countDown()
                    releaseItem1.await(3, TimeUnit.SECONDS)
                }
                item.status.value = QStatus.DONE
                if (item.handle == 2 || item.handle == 3) allFinished.countDown()
            },
            onWorkerExit = { _, _ -> },
        )

        val i1 = newItem(1)
        val i2 = newItem(2)
        val i3 = newItem(3).apply { status.value = QStatus.FAILED }
        dm.enqueueAll(listOf(i1, i2))
        dm.enqueueDemo(listOf(i3))
        assertTrue(item1Started.await(3, TimeUnit.SECONDS))

        dm.pauseAll()
        assertTrue(i1.paused.value)
        assertTrue(i2.paused.value)

        val resumed = dm.resumeAll()
        assertEquals(2, resumed)
        assertFalse(i1.paused.value)
        assertFalse(i2.paused.value)
        assertEquals(QStatus.QUEUED, i3.status.value)

        releaseItem1.countDown()
        assertTrue(allFinished.await(3, TimeUnit.SECONDS))
        assertEquals(QStatus.DONE, i2.status.value)
        assertEquals(QStatus.DONE, i3.status.value)
    }

    @Test
    fun cancelAllMarksRunningAndQueuedAndClearsActiveItems() {
        val item1Started = CountDownLatch(1)
        val releaseItem1 = CountDownLatch(1)
        val dm = DownloadManager(
            runItem = { item ->
                item1Started.countDown()
                releaseItem1.await(3, TimeUnit.SECONDS)
                item.status.value = QStatus.CANCELED
            },
            onWorkerExit = { _, _ -> },
        )

        val i1 = newItem(1)
        val i2 = newItem(2)
        dm.enqueueAll(listOf(i1, i2))
        assertTrue(item1Started.await(3, TimeUnit.SECONDS))

        dm.cancelAll()
        assertTrue(i1.cancelRequested)
        assertTrue(i2.cancelRequested)
        assertTrue(dm.snapshot().isEmpty())
        releaseItem1.countDown()
    }

    @Test
    fun dateKeyRoundTripMatchesUtcMidnightAcrossTimeZones() {
        val orig = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Shanghai"))
            val ms = keyToMillis("20261226")!!
            assertEquals("20261226", millisToKey(ms))
            assertEquals(0L, ms % 86_400_000L)
        } finally {
            java.util.TimeZone.setDefault(orig)
        }
    }
}
