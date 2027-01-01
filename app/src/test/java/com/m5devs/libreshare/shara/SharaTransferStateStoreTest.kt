package com.m5devs.libreshare.shara

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharaTransferStateStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun savesAndLoadsAtomically() {
        val store = SharaTransferStateStore(temporaryFolder.root)
        val state = sampleState("atomic")

        val saved = store.save(state)
        val loaded = store.load("atomic")

        assertNotNull(loaded)
        assertEquals("atomic", loaded!!.transferId)
        assertEquals(state.sourceUrl, loaded.sourceUrl)
        assertEquals(state.completedSegments, loaded.completedSegments)
        assertTrue(loaded.updatedAt >= state.updatedAt)
        assertTrue(saved.updatedAt >= state.updatedAt)
        assertFalse(File(temporaryFolder.root, ".atomic.shara.state.tmp").exists())
        assertTrue(store.stateFile("atomic")!!.isFile)
    }

    @Test
    fun ignoresCorruptedStateFile() {
        val store = SharaTransferStateStore(temporaryFolder.root)
        File(temporaryFolder.root, "broken.shara.state").writeText("{not-json")

        assertNull(store.load("broken"))
        assertTrue(store.listResumableTransfers().isEmpty())
        assertFalse(store.discardTransfer("../escape"))
    }

    @Test
    fun listsOnlyResumableTransfersNewestFirst() {
        val store = SharaTransferStateStore(temporaryFolder.root)
        store.save(sampleState("running", status = SharaTransferStatus.RUNNING, updatedAt = 10L))
        store.save(sampleState("paused", status = SharaTransferStatus.PAUSED, updatedAt = 20L))
        store.save(sampleState("failed", status = SharaTransferStatus.FAILED, updatedAt = 30L))
        store.save(sampleState("completed", status = SharaTransferStatus.COMPLETED, updatedAt = 40L))

        val resumable = store.listResumableTransfers()

        assertEquals(listOf("failed", "paused", "running"), resumable.map { it.transferId })
        assertEquals(3, resumable.size)
    }

    @Test
    fun discardRemovesStateFile() {
        val store = SharaTransferStateStore(temporaryFolder.root)
        store.save(sampleState("discard-me"))

        assertTrue(store.discardTransfer("discard-me"))
        assertNull(store.load("discard-me"))
        assertFalse(store.stateFile("discard-me")!!.exists())
    }

    private fun sampleState(
        id: String,
        status: SharaTransferStatus = SharaTransferStatus.RUNNING,
        updatedAt: Long = 1_000L,
    ): SharaTransferState = SharaTransferState(
        transferId = id,
        sourceUrl = "http://192.168.49.1:8080/api/download/$id",
        destinationPath = File(temporaryFolder.root, "$id.bin").absolutePath,
        totalBytes = 15L,
        chunkSizeBytes = 5L,
        verifyChecksums = true,
        expectedSha256 = "abc123",
        completedSegments = listOf(
            SharaTransferSegment(0, 0L, 4L, 0x1234L),
            SharaTransferSegment(1, 5L, 9L, 0x5678L),
        ),
        status = status,
        createdAt = 500L,
        updatedAt = updatedAt,
        remoteEtag = "\"etag-$id\"",
        remoteSize = 15L,
    )
}
