package com.m5devs.libreshare.shara

/**
 * UI-facing facade for persisted transfers. The factory lets the caller attach
 * authentication headers and the current Shara configuration.
 */
class SharaTransferManager(
    private val stateStore: SharaTransferStateStore,
    private val runnerFactory: (SharaTransferState) -> SharaTransferRunner,
) {

    fun listResumableTransfers(): List<SharaTransferState> =
        stateStore.listResumableTransfers()

    suspend fun resumeTransfer(id: String, config: SharaConfig): SharaTransferResult? {
        val state = stateStore.load(id) ?: return null
        return runnerFactory(state).resume(state, config)
    }

    /**
     * Uses the persisted chunk/verification settings with a conservative
     * default concurrency. Call the overload above when the current device
     * profile should drive the scheduler.
     */
    suspend fun resumeTransfer(id: String): SharaTransferResult? {
        val state = stateStore.load(id) ?: return null
        return resumeTransfer(
            id,
            SharaConfig(
                preset = SharaPreset.CUSTOM,
                concurrency = 4,
                chunkSizeBytes = state.chunkSizeBytes,
                bufferSizeBytes = 128L * 1024L,
                verifyChecksums = state.verifyChecksums,
            ),
        )
    }

    fun discardTransfer(id: String) {
        stateStore.discardTransfer(id)
    }
}
