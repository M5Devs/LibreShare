package com.m5devs.libreshare

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.m5devs.libreshare.auth.AuthManager
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.auth.AuthSnapshot
import com.m5devs.libreshare.auth.SharedPreferencesAuthSettings
import com.m5devs.libreshare.discovery.NearbyPeer
import com.m5devs.libreshare.discovery.NsdPeerManager
import com.m5devs.libreshare.network.LanNetworkInfo
import com.m5devs.libreshare.network.NetworkMode
import com.m5devs.libreshare.network.NetworkModeStore
import com.m5devs.libreshare.server.LocalWebServer
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.server.SharedFileStore
import com.m5devs.libreshare.shara.SharaSelfTestResult
import com.m5devs.libreshare.shara.SharaSelfTestRunner
import com.m5devs.libreshare.shara.SharaSettings
import com.m5devs.libreshare.wifi.WifiDirectManager
import com.m5devs.libreshare.wifi.WifiDirectState
import com.m5devs.libreshare.server.TextMessage
import com.m5devs.libreshare.server.TextSource
import com.m5devs.libreshare.transfer.ActiveTransfer
import com.m5devs.libreshare.transfer.TransferTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Owns the local web server, the Wi-Fi Direct group and the device locks so a
 * transfer keeps running while the screen is off or the app is backgrounded.
 */
class ShareForegroundService : Service() {

    inner class LocalBinder : Binder() {
        val service: ShareForegroundService get() = this@ShareForegroundService
    }

    private val binder = LocalBinder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var store: SharedFileStore
    private lateinit var server: LocalWebServer
    private lateinit var wifi: WifiDirectManager
    private lateinit var auth: AuthManager
    private lateinit var sharaSettings: SharaSettings
    private lateinit var transferTracker: TransferTracker
    private lateinit var nsd: NsdPeerManager
    private lateinit var networkModeStore: NetworkModeStore

    private val _networkMode = MutableStateFlow(NetworkMode.WIFI_DIRECT)
    val networkMode: StateFlow<NetworkMode> = _networkMode.asStateFlow()

    private val _lanIp = MutableStateFlow<String?>(null)
    val lanIp: StateFlow<String?> = _lanIp.asStateFlow()

    private val _pairingToken = MutableStateFlow<String?>(null)
    val pairingToken: StateFlow<String?> = _pairingToken.asStateFlow()

    private val _discoveryEnabled = MutableStateFlow(false)
    val discoveryEnabled: StateFlow<Boolean> = _discoveryEnabled.asStateFlow()

    val nearbyPeers: StateFlow<List<NearbyPeer>>
        get() = nsd.nearbyPeers

    val authState: StateFlow<AuthSnapshot>
        get() = auth.state

    private val _serverRunning = MutableStateFlow(false)
    val serverRunning: StateFlow<Boolean> = _serverRunning.asStateFlow()

    private val _serverPort = MutableStateFlow(LocalWebServer.DEFAULT_PORT)
    val serverPort: StateFlow<Int> = _serverPort.asStateFlow()

    private val _serverError = MutableStateFlow<String?>(null)
    val serverError: StateFlow<String?> = _serverError.asStateFlow()

    private val _files = MutableStateFlow<List<SharedFile>>(emptyList())
    val files: StateFlow<List<SharedFile>> = _files.asStateFlow()

    private val _messages = MutableStateFlow<List<TextMessage>>(emptyList())
    val messages: StateFlow<List<TextMessage>> = _messages.asStateFlow()

    val transfers: StateFlow<List<ActiveTransfer>>
        get() = transferTracker.state

    private val _addingFiles = MutableStateFlow(false)
    val addingFiles: StateFlow<Boolean> = _addingFiles.asStateFlow()

    private val _sharaSelfTestRunning = MutableStateFlow(false)
    val sharaSelfTestRunning: StateFlow<Boolean> = _sharaSelfTestRunning.asStateFlow()

    private val _sharaSelfTestResult = MutableStateFlow<SharaSelfTestResult?>(null)
    val sharaSelfTestResult: StateFlow<SharaSelfTestResult?> = _sharaSelfTestResult.asStateFlow()

    private val _sharaSelfTestError = MutableStateFlow<String?>(null)
    val sharaSelfTestError: StateFlow<String?> = _sharaSelfTestError.asStateFlow()

    val wifiState: StateFlow<WifiDirectState> get() = wifi.state

    private var serverManuallyStarted = false
    private var serverDisabledByUser = false
    private var foregroundStarted = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        store = SharedFileStore(applicationContext)
        _files.value = store.list()
        _messages.value = store.textHistory()
        store.onChange = { refreshFiles() }
        store.onTextChange = {
            _messages.value = store.textHistory()
        }
        auth = AuthManager(SharedPreferencesAuthSettings(applicationContext))
        sharaSettings = SharaSettings(applicationContext)
        transferTracker = TransferTracker()
        server = LocalWebServer(
            applicationContext,
            store,
            hostName = { deviceName() },
            auth = auth,
            sharaConfigProvider = { sharaSettings.serverConfig() },
            transferTracker = transferTracker,
        )
        wifi = WifiDirectManager(applicationContext)
        networkModeStore = NetworkModeStore(applicationContext)
        _networkMode.value = networkModeStore.mode
        nsd = NsdPeerManager(applicationContext)
        createNotificationChannel()
        scope.launch {
            wifi.state.collect { state -> onWifiState(state) }
        }
        scope.launch {
            auth.state.collect {
                if (foregroundStarted) ensureForeground()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_GROUP -> {
                serverDisabledByUser = false
                ensureForeground()
                if (_networkMode.value == NetworkMode.LAN) startServer() else wifi.startGroup()
            }
            ACTION_STOP_GROUP -> {
                if (_networkMode.value == NetworkMode.LAN) stopServer() else wifi.stopGroup()
            }
            ACTION_START_SERVER -> {
                serverManuallyStarted = true
                serverDisabledByUser = false
                ensureForeground()
                startServer()
            }
            ACTION_STOP_SERVER -> {
                serverManuallyStarted = false
                serverDisabledByUser = true
                stopServer()
            }
            ACTION_STOP_ALL -> stopEverything()
        }
        return START_NOT_STICKY
    }

    fun setNetworkMode(mode: NetworkMode) {
        if (_networkMode.value == mode) return
        val wasSharing = _serverRunning.value ||
            wifi.state.value is WifiDirectState.Active ||
            wifi.state.value is WifiDirectState.Starting
        networkModeStore.mode = mode
        _networkMode.value = mode
        if (mode == NetworkMode.LAN) {
            wifi.stopGroup()
            if (wasSharing) {
                serverDisabledByUser = false
                ensureForeground()
                startServer()
            } else {
                refreshLanAddress()
            }
        } else {
            if (_serverRunning.value) stopServerInternal()
            _lanIp.value = null
        }
        updateLocks()
        updateForeground()
    }

    fun setDiscoveryEnabled(enabled: Boolean) {
        _discoveryEnabled.value = enabled
        if (enabled && _serverRunning.value) nsd.startDiscovery() else nsd.stopDiscovery()
        updateLocks()
        if (foregroundStarted) ensureForeground()
    }

    fun refreshPairingToken() {
        if (!_serverRunning.value) {
            _pairingToken.value = null
            return
        }
        _pairingToken.value = auth.issuePairingToken().token
    }

    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            _addingFiles.value = true
            try {
                withContext(Dispatchers.IO) {
                    uris.forEach { store.addFromUri(it) }
                }
            } finally {
                _addingFiles.value = false
                refreshFiles()
            }
        }
    }

    fun addFile(file: File, fileName: String, mimeType: String) {
        scope.launch {
            _addingFiles.value = true
            try {
                withContext(Dispatchers.IO) {
                    store.addFromFile(file, fileName, mimeType)
                }
            } finally {
                _addingFiles.value = false
                refreshFiles()
            }
        }
    }

    fun removeSharedFile(id: String) {
        scope.launch {
            withContext(Dispatchers.IO) { store.remove(id) }
            refreshFiles()
        }
    }

    fun sendText(text: String) {
        store.setSharedText(text, TextSource.APP)
    }

    fun setAuthMode(mode: AuthMode) {
        auth.setMode(mode)
        refreshPairingToken()
        if (foregroundStarted) ensureForeground()
    }

    fun regeneratePin() {
        auth.regeneratePin()
        refreshPairingToken()
        if (foregroundStarted) ensureForeground()
    }

    fun approveRequest(requestId: String) {
        auth.approve(requestId)
        if (foregroundStarted) ensureForeground()
    }

    fun denyRequest(requestId: String) {
        auth.deny(requestId)
        if (foregroundStarted) ensureForeground()
    }

    fun revokeSession(token: String) {
        auth.revokeSession(token)
        if (foregroundStarted) ensureForeground()
    }

    fun revokeAllSessions() {
        auth.revokeAll()
        refreshPairingToken()
        if (foregroundStarted) ensureForeground()
    }

    fun runSharaSelfTest() {
        if (_sharaSelfTestRunning.value) return
        _sharaSelfTestRunning.value = true
        _sharaSelfTestResult.value = null
        _sharaSelfTestError.value = null
        scope.launch {
            try {
                _sharaSelfTestResult.value = SharaSelfTestRunner(
                    context = applicationContext,
                    store = store,
                    server = server,
                    auth = auth,
                    settings = sharaSettings,
                    transferTracker = transferTracker,
                ).run()
            } catch (e: Exception) {
                _sharaSelfTestError.value = e.message ?: e.javaClass.simpleName
            } catch (e: LinkageError) {
                _sharaSelfTestError.value = e.message ?: e.javaClass.simpleName
            } finally {
                _sharaSelfTestRunning.value = false
            }
        }
    }

    fun clearSharaSelfTest() {
        _sharaSelfTestResult.value = null
        _sharaSelfTestError.value = null
    }

    private fun onWifiState(state: WifiDirectState) {
        if (_networkMode.value == NetworkMode.LAN) {
            refreshLanAddress()
            updateForeground()
            return
        }
        when (state) {
            is WifiDirectState.Active -> {
                if (!serverDisabledByUser) startServer()
                ensureForeground()
            }
            WifiDirectState.Starting -> ensureForeground()
            WifiDirectState.Idle, is WifiDirectState.Error -> {
                serverDisabledByUser = false
                if (!serverManuallyStarted) stopServerInternal()
                updateForeground()
            }
        }
    }

    private fun startServer() {
        if (server.isRunning) {
            _serverRunning.value = true
            _serverPort.value = server.port
            onServerStarted()
            updateLocks()
            updateForeground()
            return
        }
        _serverError.value = null
        if (server.start()) {
            _serverRunning.value = true
            _serverPort.value = server.port
            onServerStarted()
            updateLocks()
        } else {
            _serverRunning.value = false
            _serverError.value = getString(R.string.server_port_in_use, LocalWebServer.DEFAULT_PORT)
            _lanIp.value = null
        }
        updateForeground()
    }

    private fun stopServer() {
        stopServerInternal()
        updateForeground()
    }

    private fun stopServerInternal() {
        server.stop()
        _serverRunning.value = false
        nsd.stopAdvertising()
        nsd.stopDiscovery()
        auth.revokePairingTokens()
        _pairingToken.value = null
        _lanIp.value = null
        updateLocks()
    }

    private fun onServerStarted() {
        refreshLanAddress()
        nsd.startAdvertising(deviceName(), _serverPort.value)
        if (_discoveryEnabled.value) nsd.startDiscovery()
        if (_pairingToken.value == null) refreshPairingToken()
    }

    private fun refreshLanAddress() {
        _lanIp.value = if (_networkMode.value == NetworkMode.LAN) {
            LanNetworkInfo.current()?.ip
        } else {
            null
        }
    }

    private fun updateLocks() {
        val active = _serverRunning.value ||
            _discoveryEnabled.value ||
            wifi.state.value is WifiDirectState.Active
        if (active) acquireLocks() else releaseLocks()
    }

    @SuppressLint("WakelockTimeout")
    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            runCatching {
                wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                    .apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            }
        }
        if (wifiLock == null) {
            runCatching {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = (getSystemService(Context.WIFI_SERVICE) as WifiManager)
                    .createWifiLock(mode, WIFI_LOCK_TAG)
                    .apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            }
        }
    }

    private fun releaseLocks() {
        wakeLock?.let { lock -> runCatching { if (lock.isHeld) lock.release() } }
        wakeLock = null
        wifiLock?.let { lock -> runCatching { if (lock.isHeld) lock.release() } }
        wifiLock = null
    }

    private fun updateForeground() {
        val state = wifi.state.value
        val active = _serverRunning.value ||
            state is WifiDirectState.Active ||
            state is WifiDirectState.Starting
        if (active) {
            ensureForeground()
            return
        }
        if (foregroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
    }

    private fun ensureForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        foregroundStarted = true
    }

    private fun buildNotification(): Notification {
        val state = wifi.state.value
        val url = when {
            _networkMode.value == NetworkMode.LAN && _lanIp.value != null ->
                "http://${_lanIp.value}:${_serverPort.value}"
            state is WifiDirectState.Active -> "http://${state.hostIp}:${_serverPort.value}"
            else -> "http://localhost:${_serverPort.value}"
        }
        val title: String
        val text: String
        when {
            _networkMode.value == NetworkMode.LAN && _serverRunning.value -> {
                title = getString(R.string.notification_title_server)
                text = getString(R.string.notification_text_server, url)
            }
            state is WifiDirectState.Active && _serverRunning.value -> {
                title = getString(R.string.notification_title_sharing)
                text = getString(R.string.notification_text_sharing, state.ssid, url)
            }
            state is WifiDirectState.Active -> {
                title = getString(R.string.notification_title_sharing)
                text = getString(R.string.notification_text_group_no_server, state.ssid)
            }
            _serverRunning.value -> {
                title = getString(R.string.notification_title_server)
                text = getString(R.string.notification_text_server, url)
            }
            else -> {
                title = getString(R.string.notification_title_starting)
                text = getString(R.string.notification_text_starting)
            }
        }
        val pendingRequests = auth.state.value.pendingCount
        val notificationTitle = if (pendingRequests > 0) {
            getString(R.string.notification_title_approval)
        } else {
            title
        }
        val notificationText = if (pendingRequests > 0) {
            resources.getQuantityString(
                R.plurals.notification_pending_requests,
                pendingRequests,
                pendingRequests,
            ) + " • " + text
        } else {
            text
        }
        val stopIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            commandIntent(this, ACTION_STOP_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val contentIntent = PendingIntent.getActivity(
            this,
            REQUEST_OPEN,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(notificationTitle)
            .setContentText(notificationText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notificationText))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun stopEverything() {
        serverManuallyStarted = false
        serverDisabledByUser = false
        wifi.stopGroup()
        stopServerInternal()
        _discoveryEnabled.value = false
        releaseLocks()
        if (foregroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        stopSelf()
    }

    private fun refreshFiles() {
        _files.value = store.list()
    }

    private fun deviceName(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        return when {
            model.isEmpty() -> "LibreShare"
            manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
    }

    override fun onDestroy() {
        store.onChange = null
        store.onTextChange = null
        scope.cancel()
        if (foregroundStarted) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            foregroundStarted = false
        }
        runCatching { wifi.release() }
        runCatching { nsd.release() }
        runCatching { server.stop() }
        releaseLocks()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "libreshare_sharing"
        private const val NOTIFICATION_ID = 1001
        private const val REQUEST_OPEN = 10
        private const val REQUEST_STOP = 11
        private const val WAKE_LOCK_TAG = "LibreShare:share"
        private const val WIFI_LOCK_TAG = "LibreShare:wifi"

        private const val ACTION_START_GROUP = "com.m5devs.libreshare.action.START_GROUP"
        private const val ACTION_STOP_GROUP = "com.m5devs.libreshare.action.STOP_GROUP"
        private const val ACTION_START_SERVER = "com.m5devs.libreshare.action.START_SERVER"
        private const val ACTION_STOP_SERVER = "com.m5devs.libreshare.action.STOP_SERVER"
        private const val ACTION_STOP_ALL = "com.m5devs.libreshare.action.STOP_ALL"

        fun startGroup(context: Context) {
            ContextCompat.startForegroundService(context, commandIntent(context, ACTION_START_GROUP))
        }

        fun stopGroup(context: Context) {
            context.startService(commandIntent(context, ACTION_STOP_GROUP))
        }

        fun startServer(context: Context) {
            ContextCompat.startForegroundService(context, commandIntent(context, ACTION_START_SERVER))
        }

        fun stopServer(context: Context) {
            context.startService(commandIntent(context, ACTION_STOP_SERVER))
        }

        fun stopAll(context: Context) {
            context.startService(commandIntent(context, ACTION_STOP_ALL))
        }

        private fun commandIntent(context: Context, action: String): Intent =
            Intent(context, ShareForegroundService::class.java).setAction(action)
    }
}
