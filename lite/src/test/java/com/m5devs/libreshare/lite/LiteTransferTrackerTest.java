package com.m5devs.libreshare.lite;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LiteTransferTrackerTest {

    @Test
    public void tracksProgressAndCompletion() {
        LiteTransferTracker tracker = new LiteTransferTracker();
        tracker.start("a", "photo.jpg", LiteTransferTracker.Direction.INCOMING, 1000L);
        tracker.update("a", 500L, 1000L, true);

        LiteTransferTracker.Transfer active = tracker.snapshot().get(0);
        assertEquals(LiteTransferTracker.Status.ACTIVE, active.status);
        assertEquals(0.5f, active.getFraction(), 0.001f);
        assertTrue(active.crcVerified);

        tracker.complete("a");
        LiteTransferTracker.Transfer done = tracker.snapshot().get(0);
        assertEquals(LiteTransferTracker.Status.COMPLETED, done.status);
        assertEquals(1000L, done.bytesTransferred);
        assertEquals(1f, done.getFraction(), 0.001f);
    }

    @Test
    public void capsHistoryAndRecordsFailures() {
        LiteTransferTracker tracker = new LiteTransferTracker();
        tracker.start("a", "a.bin", LiteTransferTracker.Direction.OUTGOING, 10L);
        tracker.start("b", "b.bin", LiteTransferTracker.Direction.OUTGOING, 10L);
        tracker.start("c", "c.bin", LiteTransferTracker.Direction.OUTGOING, 10L);

        List<LiteTransferTracker.Transfer> entries = tracker.snapshot();
        assertEquals(3, entries.size());

        tracker.fail("c", "connection lost");
        LiteTransferTracker.Transfer failed = tracker.snapshot().get(2);
        assertEquals(LiteTransferTracker.Status.FAILED, failed.status);
        assertEquals("connection lost", failed.error);
    }
}
