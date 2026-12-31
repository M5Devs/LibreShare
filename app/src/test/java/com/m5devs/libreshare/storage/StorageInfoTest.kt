package com.m5devs.libreshare.storage

import org.junit.Assert.assertEquals
import org.junit.Test

class StorageInfoTest {

    @Test
    fun calculatesUsedBytesAndFraction() {
        val info = StorageInfo(totalBytes = 1_000L, availableBytes = 400L)

        assertEquals(600L, info.usedBytes)
        assertEquals(0.6f, info.usedFraction, 0.0001f)
    }

    @Test
    fun clampsInconsistentValues() {
        assertEquals(0L, StorageInfo(totalBytes = 100L, availableBytes = 200L).usedBytes)
        assertEquals(0f, StorageInfo(totalBytes = 0L, availableBytes = 0L).usedFraction, 0f)
    }

    @Test
    fun formatsBytes() {
        assertEquals("0 B", StorageFormat.bytes(0L))
        assertEquals("512 B", StorageFormat.bytes(512L))
        assertEquals("1.0 KB", StorageFormat.bytes(1_024L))
        assertEquals("1.5 KB", StorageFormat.bytes(1_536L))
        assertEquals("1.0 MB", StorageFormat.bytes(1_024L * 1_024L))
        assertEquals("1.0 GB", StorageFormat.bytes(1_024L * 1_024L * 1_024L))
    }
}
