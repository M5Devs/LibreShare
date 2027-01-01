package com.m5devs.libreshare.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferTrackerTest {

    @Test
    fun `reports smoothed speed and eta while a transfer is active`() {
        var now = 1_000L
        val tracker = TransferTracker(clock = { now }, speedSmoothing = 1.0)

        tracker.start("t1", "photo.jpg", TransferDirection.INCOMING, totalBytes = 2_000L)
        now += 1_000L
        tracker.update("t1", bytesTransferred = 1_000L, totalBytes = 2_000L)

        val active = tracker.state.value.single()
        assertEquals(TransferStatus.ACTIVE, active.status)
        assertEquals(0.5f, active.fraction, 0.001f)
        assertEquals(1_000L, active.speedBytesPerSec)
        assertEquals(1L, active.etaSeconds)
    }

    @Test
    fun `completion clamps progress and keeps crc state`() {
        var now = 5_000L
        val tracker = TransferTracker(clock = { now }, speedSmoothing = 1.0)

        tracker.start("t2", "video.mp4", TransferDirection.OUTGOING, totalBytes = 4_000L)
        now += 500L
        tracker.update("t2", bytesTransferred = 3_000L, crcVerified = true)
        tracker.complete("t2")

        val completed = tracker.state.value.single()
        assertEquals(TransferStatus.COMPLETED, completed.status)
        assertEquals(4_000L, completed.bytesTransferred)
        assertEquals(1f, completed.fraction, 0.001f)
        assertTrue(completed.crcVerified)
        assertEquals(0L, completed.speedBytesPerSec)
    }

    @Test
    fun `failure records the message and legacy entries are trimmed`() {
        val tracker = TransferTracker(maxEntries = 2)
        tracker.start("a", "a.bin", TransferDirection.INCOMING, 10L)
        tracker.start("b", "b.bin", TransferDirection.INCOMING, 10L)
        tracker.start("c", "c.bin", TransferDirection.INCOMING, 10L)

        assertEquals(listOf("b", "c"), tracker.state.value.map { it.id })

        tracker.fail("c", "connection lost")
        val failed = tracker.state.value.last()
        assertEquals(TransferStatus.FAILED, failed.status)
        assertEquals("connection lost", failed.error)
        assertFalse(failed.crcVerified)
    }
}
