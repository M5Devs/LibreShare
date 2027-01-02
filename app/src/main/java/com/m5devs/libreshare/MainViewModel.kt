package com.m5devs.libreshare

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.m5devs.libreshare.apps.AppCatalogRepository
import com.m5devs.libreshare.apps.AppEntry
import com.m5devs.libreshare.apps.AppNaming
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.discovery.NearbyPeer
import com.m5devs.libreshare.auth.AuthSnapshot
import com.m5devs.libreshare.media.MediaCategory
import com.m5devs.libreshare.network.NetworkMode
import com.m5devs.libreshare.network.NetworkModeStore
import com.m5devs.libreshare.media.MediaItem
import com.m5devs.libreshare.media.MediaStoreRepository
import com.m5devs.libreshare.shara.SharaPreset
import com.m5devs.libreshare.shara.SharaSelfTestResult
import com.m5devs.libreshare.shara.SharaSettings
import com.m5devs.libreshare.shara.SharaUiState
import com.m5devs.libreshare.server.LocalWebServer
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.storage.StorageInfo
import com.m5devs.libreshare.storage.StorageInfoProvider
import com.m5devs.libreshare.wifi.WifiDirectState
import com.m5devs.libreshare.server.TextMessage
import com.m5devs.libreshare.server.TextSource
import com.m5devs.libreshare.transfer.ActiveTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val _service = MutableStateFlow<ShareForegroundService?>(null)
    private val pendingFiles = mutableListOf<Uri>()
    private val pendingFileShares = mutableListOf<PendingFileShare>()
    private val pendingText = mutableListOf<String>()
    private val storageProvider = StorageInfoProvider(app)
    private val appRepository = AppCatalogRepository(app)
    private val mediaRepository = MediaStoreRepository(app)
    private val networkModeStore = NetworkModeStore(app)
    private val _networkModeFallback = MutableStateFlow(networkModeStore.mode)

    private data class PendingFileShare(val file: File, val name: String, val mimeType: String)

    val networkMode: StateFlow<NetworkMode> = _service
        .flatMapLatest { it?.networkMode ?: _networkModeFallback }
        .stateIn(viewModelScope, SharingStarted.Eagerly, networkModeStore.mode)

    val lanIp: StateFlow<String?> = _service
        .flatMapLatest { it?.lanIp ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val pairingToken: StateFlow<String?> = _service
        .flatMapLatest { it?.pairingToken ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val discoveryEnabled: StateFlow<Boolean> = _service
        .flatMapLatest { it?.discoveryEnabled ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val nearbyPeers: StateFlow<List<NearbyPeer>> = _service
        .flatMapLatest { it?.nearbyPeers ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val wifiState: StateFlow<WifiDirectState> = _service
        .flatMapLatest { it?.wifiState ?: flowOf(WifiDirectState.Idle) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, WifiDirectState.Idle)

    val serverRunning: StateFlow<Boolean> = _service
        .flatMapLatest { it?.serverRunning ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val serverPort: StateFlow<Int> = _service
        .flatMapLatest { it?.serverPort ?: flowOf(LocalWebServer.DEFAULT_PORT) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, LocalWebServer.DEFAULT_PORT)

    val serverError: StateFlow<String?> = _service
        .flatMapLatest { it?.serverError ?: flowOf<String?>(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val files: StateFlow<List<SharedFile>> = _service
        .flatMapLatest { it?.files ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val transfers: StateFlow<List<ActiveTransfer>> = _service
        .flatMapLatest { it?.transfers ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val messages: StateFlow<List<TextMessage>> = _service
        .flatMapLatest { it?.messages ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _seenMessageIds = MutableStateFlow<Set<String>>(emptySet())

    val unreadMessages: StateFlow<Int> = combine(messages, _seenMessageIds) { list, seen ->
        list.count { it.source == TextSource.BROWSER && it.id !in seen }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val addingFiles: StateFlow<Boolean> = _service
        .flatMapLatest { it?.addingFiles ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val authState: StateFlow<AuthSnapshot> = _service
        .flatMapLatest { it?.authState ?: flowOf(AuthSnapshot.empty()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, AuthSnapshot.empty())

    private val sharaSettings = SharaSettings(application)
    private val _sharaUiState = MutableStateFlow(loadSharaUiState())
    val sharaUiState: StateFlow<SharaUiState> = _sharaUiState.asStateFlow()

    val sharaSelfTestRunning: StateFlow<Boolean> = _service
        .flatMapLatest { it?.sharaSelfTestRunning ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val sharaSelfTestResult: StateFlow<SharaSelfTestResult?> = _service
        .flatMapLatest { it?.sharaSelfTestResult ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val sharaSelfTestError: StateFlow<String?> = _service
        .flatMapLatest { it?.sharaSelfTestError ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _storageInfo = MutableStateFlow(StorageInfo(totalBytes = 0L, availableBytes = 0L))
    val storageInfo: StateFlow<StorageInfo> = _storageInfo.asStateFlow()

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()
    private val _appsLoading = MutableStateFlow(false)
    val appsLoading: StateFlow<Boolean> = _appsLoading.asStateFlow()
    private val _includeSystemApps = MutableStateFlow(false)
    val includeSystemApps: StateFlow<Boolean> = _includeSystemApps.asStateFlow()
    private var appsLoadedFor: Boolean? = null

    private val _mediaCategory = MutableStateFlow(MediaCategory.IMAGES)
    val mediaCategory: StateFlow<MediaCategory> = _mediaCategory.asStateFlow()
    private val _mediaItems = MutableStateFlow<List<MediaItem>>(emptyList())
    val mediaItems: StateFlow<List<MediaItem>> = _mediaItems.asStateFlow()
    private val _mediaLoading = MutableStateFlow(false)
    val mediaLoading: StateFlow<Boolean> = _mediaLoading.asStateFlow()
    private val _mediaPermissionDenied = MutableStateFlow(false)
    val mediaPermissionDenied: StateFlow<Boolean> = _mediaPermissionDenied.asStateFlow()
    private var loadedMediaCategory: MediaCategory? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val service = (binder as? ShareForegroundService.LocalBinder)?.service ?: return
            _service.value = service
            if (pendingFiles.isNotEmpty()) {
                service.addFiles(pendingFiles.toList())
                pendingFiles.clear()
            }
            if (pendingFileShares.isNotEmpty()) {
                pendingFileShares.forEach { service.addFile(it.file, it.name, it.mimeType) }
                pendingFileShares.clear()
            }
            if (pendingText.isNotEmpty()) {
                pendingText.forEach(service::sendText)
                pendingText.clear()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            _service.value = null
        }
    }

    init {
        app.bindService(
            Intent(app, ShareForegroundService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
        refreshStorage()
        viewModelScope.launch {
            files.drop(1).collect { refreshStorage() }
        }
    }

    fun startGroup() = ShareForegroundService.startGroup(app)

    fun stopGroup() = ShareForegroundService.stopGroup(app)

    fun setNetworkMode(mode: NetworkMode) {
        networkModeStore.mode = mode
        _networkModeFallback.value = mode
        _service.value?.setNetworkMode(mode)
    }

    fun setDiscoveryEnabled(enabled: Boolean) {
        _service.value?.setDiscoveryEnabled(enabled)
    }

    fun refreshPairingToken() {
        _service.value?.refreshPairingToken()
    }

    fun stopEverything() = ShareForegroundService.stopAll(app)

    fun setServerEnabled(enabled: Boolean) {
        if (enabled) ShareForegroundService.startServer(app) else ShareForegroundService.stopServer(app)
    }

    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val service = _service.value
        if (service != null) service.addFiles(uris) else pendingFiles.addAll(uris)
    }

    fun deleteFile(id: String) {
        _service.value?.removeSharedFile(id)
    }

    fun markMessagesSeen() {
        _seenMessageIds.value = messages.value
            .filter { it.source == TextSource.BROWSER }
            .map { it.id }
            .toSet()
    }

    fun sendText(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val service = _service.value
        if (service != null) service.sendText(trimmed) else pendingText.add(trimmed)
    }

    fun setAuthMode(mode: AuthMode) {
        _service.value?.setAuthMode(mode)
    }

    fun regeneratePin() {
        _service.value?.regeneratePin()
    }

    fun approveRequest(requestId: String) {
        _service.value?.approveRequest(requestId)
    }

    fun denyRequest(requestId: String) {
        _service.value?.denyRequest(requestId)
    }

    fun revokeSession(token: String) {
        _service.value?.revokeSession(token)
    }

    fun revokeAllSessions() {
        _service.value?.revokeAllSessions()
    }

    fun setSharaPreset(preset: SharaPreset) {
        sharaSettings.preset = preset
        refreshSharaUiState()
    }

    fun setSharaConcurrency(value: Int) {
        sharaSettings.customConcurrency = value
        refreshSharaUiState()
    }

    fun setSharaChunkBytes(value: Long) {
        sharaSettings.customChunkSizeBytes = value
        refreshSharaUiState()
    }

    fun setSharaVerifyChecksums(value: Boolean) {
        sharaSettings.verifyChecksums = value
        refreshSharaUiState()
    }

    fun runSharaSelfTest() {
        _service.value?.runSharaSelfTest()
    }

    fun clearSharaSelfTest() {
        _service.value?.clearSharaSelfTest()
    }

    private fun refreshSharaUiState() {
        _sharaUiState.value = loadSharaUiState()
    }

    private fun loadSharaUiState(): SharaUiState {
        val resolved = runCatching { sharaSettings.resolvedConfig() }
        return SharaUiState(
            deviceProfile = sharaSettings.deviceProfile,
            preset = sharaSettings.preset,
            customConcurrency = sharaSettings.customConcurrency,
            customChunkBytes = sharaSettings.customChunkSizeBytes,
            customBufferBytes = sharaSettings.customBufferSizeBytes,
            verifyChecksums = sharaSettings.verifyChecksums,
            resolved = resolved.getOrNull(),
            error = resolved.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName },
        )
    }

    fun refreshStorage() {
        viewModelScope.launch {
            _storageInfo.value = withContext(Dispatchers.IO) { storageProvider.snapshot() }
        }
    }

    fun setIncludeSystemApps(includeSystem: Boolean) {
        if (_includeSystemApps.value == includeSystem) return
        _includeSystemApps.value = includeSystem
        loadApps(force = true)
    }

    fun loadApps(force: Boolean = false) {
        val includeSystem = _includeSystemApps.value
        if (!force && appsLoadedFor == includeSystem) return
        viewModelScope.launch {
            _appsLoading.value = true
            try {
                _apps.value = appRepository.load(includeSystem)
                appsLoadedFor = includeSystem
            } finally {
                _appsLoading.value = false
            }
        }
    }

    fun shareApp(entry: AppEntry) {
        val name = AppNaming.apkFileName(entry.label, entry.versionName)
        val file = File(entry.sourceDir)
        val service = _service.value
        if (service != null) {
            service.addFile(file, name, AppCatalogRepository.APK_MIME)
        } else {
            pendingFileShares += PendingFileShare(file, name, AppCatalogRepository.APK_MIME)
        }
    }

    fun selectMediaCategory(category: MediaCategory) {
        if (_mediaCategory.value == category) return
        _mediaCategory.value = category
        loadedMediaCategory = null
        _mediaItems.value = emptyList()
        _mediaPermissionDenied.value = false
    }

    fun loadMedia(category: MediaCategory = _mediaCategory.value, force: Boolean = false) {
        if (!force && loadedMediaCategory == category) return
        viewModelScope.launch {
            _mediaLoading.value = true
            _mediaPermissionDenied.value = false
            try {
                val loaded = mediaRepository.load(category)
                if (_mediaCategory.value == category) {
                    _mediaItems.value = loaded
                    loadedMediaCategory = category
                }
            } finally {
                _mediaLoading.value = false
            }
        }
    }

    fun onMediaPermissionDenied() {
        _mediaPermissionDenied.value = true
        _mediaItems.value = emptyList()
        _mediaLoading.value = false
    }

    fun shareMedia(items: List<MediaItem>) {
        addFiles(items.map { it.contentUri })
    }

    override fun onCleared() {
        runCatching { app.unbindService(connection) }
        super.onCleared()
    }
}
