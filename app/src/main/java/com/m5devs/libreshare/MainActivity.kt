package com.m5devs.libreshare

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.m5devs.libreshare.export.FileOpener
import com.m5devs.libreshare.media.MediaCategory
import com.m5devs.libreshare.network.NetworkMode
import com.m5devs.libreshare.network.PeerPinger
import com.m5devs.libreshare.qr.QrPayload
import com.m5devs.libreshare.qr.QrPayloadParser
import com.m5devs.libreshare.qr.WifiQr
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.transfer.TransferStatus
import com.m5devs.libreshare.ui.HomeScreen
import com.m5devs.libreshare.ui.HomeTopBar
import com.m5devs.libreshare.ui.QrScannerDialog
import com.m5devs.libreshare.ui.ReceiveScreen
import com.m5devs.libreshare.ui.RoomScreen
import com.m5devs.libreshare.ui.SendCategory
import com.m5devs.libreshare.ui.SendPickerScreen
import com.m5devs.libreshare.ui.SettingsScreen
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.LibreShareTheme
import com.m5devs.libreshare.wifi.WifiDirectState
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var permissionGuidance by mutableStateOf<PermissionGuidance?>(null)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (!SharePermissions.hasWifi(this)) {
            if (SharePermissions.permanentlyDenied(this, SharePermissions.wifi())) {
                permissionGuidance = PermissionGuidance.WIFI
            } else {
                Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
            }
            return@registerForActivityResult
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            grants[Manifest.permission.POST_NOTIFICATIONS] == false
        ) {
            Toast.makeText(this, R.string.notification_permission_denied, Toast.LENGTH_LONG).show()
        }
        if (!SharePermissions.hasLegacyStorage(this)) {
            Toast.makeText(this, R.string.storage_permission_denied, Toast.LENGTH_LONG).show()
        }
        viewModel.startGroup()
    }

    private val filePicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> -> viewModel.addFiles(uris) }

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val category = viewModel.mediaCategory.value
        if (SharePermissions.hasMedia(this, category)) {
            viewModel.loadMedia(category, force = true)
        } else {
            if (SharePermissions.permanentlyDenied(this, SharePermissions.mediaFor(category))) {
                permissionGuidance = PermissionGuidance.MEDIA
            }
            viewModel.onMediaPermissionDenied()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LibreShareTheme {
                LibreShareApp(
                    viewModel = viewModel,
                    onStartSharing = ::requestPermissionsAndStart,
                    onAddFiles = { filePicker.launch(arrayOf("*/*")) },
                    onEnsureMediaPermission = ::ensureMediaPermission,
                    onOpenSystemPicker = { filePicker.launch(arrayOf("*/*")) },
                    permissionGuidance = permissionGuidance,
                    onDismissPermissionGuidance = { permissionGuidance = null },
                    onOpenSettings = ::openAppSettings,
                    onPermissionGuidance = { permissionGuidance = it },
                )
            }
        }
    }

    private fun requestPermissionsAndStart() {
        if (viewModel.networkMode.value == NetworkMode.LAN) {
            viewModel.startGroup()
            return
        }
        val missing = SharePermissions.missing(this)
        if (missing.isEmpty()) {
            viewModel.startGroup()
        } else {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun ensureMediaPermission(category: MediaCategory) {
        if (SharePermissions.hasMedia(this, category)) {
            viewModel.loadMedia(category, force = true)
        } else {
            mediaPermissionLauncher.launch(SharePermissions.mediaFor(category))
        }
    }

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        runCatching { startActivity(intent) }
            .onFailure { Toast.makeText(this, R.string.permission_settings_failed, Toast.LENGTH_LONG).show() }
    }
}

private enum class PermissionGuidance {
    WIFI,
    MEDIA,
    CAMERA,
}

private enum class Destination {
    HOME,
    ROOM,
    LIBRARY,
    RECEIVE,
    SETTINGS,
}

@Composable
private fun PermissionGuidanceDialog(
    kind: PermissionGuidance,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val body = when (kind) {
        PermissionGuidance.WIFI -> R.string.permission_settings_wifi_body
        PermissionGuidance.MEDIA -> R.string.permission_settings_media_body
        PermissionGuidance.CAMERA -> R.string.permission_settings_camera_body
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.permission_settings_title)) },
        text = { Text(stringResource(body)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onOpenSettings()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.permission_settings_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.permission_settings_not_now))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibreShareApp(
    viewModel: MainViewModel,
    onStartSharing: () -> Unit,
    onAddFiles: () -> Unit,
    onEnsureMediaPermission: (MediaCategory) -> Unit,
    onOpenSystemPicker: () -> Unit,
    permissionGuidance: PermissionGuidance?,
    onDismissPermissionGuidance: () -> Unit,
    onOpenSettings: () -> Unit,
    onPermissionGuidance: (PermissionGuidance) -> Unit,
) {
    val wifiState by viewModel.wifiState.collectAsStateWithLifecycle()
    val networkMode by viewModel.networkMode.collectAsStateWithLifecycle()
    val lanIp by viewModel.lanIp.collectAsStateWithLifecycle()
    val pairingToken by viewModel.pairingToken.collectAsStateWithLifecycle()
    val discoveryEnabled by viewModel.discoveryEnabled.collectAsStateWithLifecycle()
    val nearbyPeers by viewModel.nearbyPeers.collectAsStateWithLifecycle()
    val serverRunning by viewModel.serverRunning.collectAsStateWithLifecycle()
    val serverPort by viewModel.serverPort.collectAsStateWithLifecycle()
    val serverError by viewModel.serverError.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val unreadMessages by viewModel.unreadMessages.collectAsStateWithLifecycle()
    val storageInfo by viewModel.storageInfo.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val sharaState by viewModel.sharaUiState.collectAsStateWithLifecycle()
    val sharaSelfTestRunning by viewModel.sharaSelfTestRunning.collectAsStateWithLifecycle()
    val sharaSelfTestResult by viewModel.sharaSelfTestResult.collectAsStateWithLifecycle()
    val sharaSelfTestError by viewModel.sharaSelfTestError.collectAsStateWithLifecycle()
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val appsLoading by viewModel.appsLoading.collectAsStateWithLifecycle()
    val includeSystem by viewModel.includeSystemApps.collectAsStateWithLifecycle()
    val mediaCategory by viewModel.mediaCategory.collectAsStateWithLifecycle()
    val mediaItems by viewModel.mediaItems.collectAsStateWithLifecycle()
    val mediaLoading by viewModel.mediaLoading.collectAsStateWithLifecycle()
    val mediaPermissionDenied by viewModel.mediaPermissionDenied.collectAsStateWithLifecycle()

    var destinationIndex by rememberSaveable { mutableIntStateOf(Destination.HOME.ordinal) }
    var sendCategoryIndex by rememberSaveable { mutableIntStateOf(SendCategory.APPS.ordinal) }
    var scannerOpen by rememberSaveable { mutableStateOf(false) }
    var wifiQr by remember { mutableStateOf<QrPayload.Wifi?>(null) }
    val destination = Destination.entries[destinationIndex]
    val sendCategory = SendCategory.entries[sendCategoryIndex]
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val copiedMessage = stringResource(R.string.copied)
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }
    val copy: (String) -> Unit = { value ->
        clipboard.setText(AnnotatedString(value))
        showMessage(copiedMessage)
    }
    val isLan = networkMode == NetworkMode.LAN
    val sharingActive = if (isLan) {
        serverRunning && lanIp != null
    } else {
        wifiState is WifiDirectState.Active
    }
    val activeTransfers = transfers.count { it.status == TransferStatus.ACTIVE }
    val roomBadge = activeTransfers + unreadMessages
    val showStorageHint = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
        !SharePermissions.hasLegacyStorage(context)
    val openUrl: (String) -> Unit = { url ->
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { showMessage(context.getString(R.string.connect_failed, url)) }
    }
    val connectPayload: (String) -> Unit = { raw ->
        when (val payload = QrPayloadParser.parse(raw)) {
            null -> showMessage(context.getString(R.string.connect_invalid))
            is QrPayload.Wifi -> wifiQr = payload
            is QrPayload.Pairing -> scope.launch {
                if (PeerPinger.ping(payload.url)) openUrl(payload.url)
                else showMessage(context.getString(R.string.connect_failed, payload.url))
            }
            is QrPayload.ServerUrl -> scope.launch {
                if (PeerPinger.ping(payload.url)) openUrl(payload.url)
                else showMessage(context.getString(R.string.connect_failed, payload.url))
            }
        }
    }
    val connectPeer: (com.m5devs.libreshare.discovery.NearbyPeer) -> Unit = { peer ->
        scope.launch {
            if (PeerPinger.ping(peer.url)) openUrl(peer.url)
            else showMessage(context.getString(R.string.nearby_connect_failed, peer.url))
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scannerOpen = true
        } else {
            val activity = context as? Activity
            if (activity != null &&
                SharePermissions.permanentlyDenied(activity, arrayOf(Manifest.permission.CAMERA))
            ) {
                onPermissionGuidance(PermissionGuidance.CAMERA)
            } else {
                showMessage(context.getString(R.string.camera_permission_denied))
            }
        }
    }
    val scanQr: () -> Unit = {
        if (SharePermissions.hasCamera(context)) scannerOpen = true
        else cameraLauncher.launch(Manifest.permission.CAMERA)
    }

    LaunchedEffect(destinationIndex, sendCategoryIndex) {
        if (destination == Destination.LIBRARY) {
            when (sendCategory) {
                SendCategory.APPS -> viewModel.loadApps()
                SendCategory.PHOTOS -> {
                    viewModel.selectMediaCategory(MediaCategory.IMAGES)
                    onEnsureMediaPermission(MediaCategory.IMAGES)
                }
                SendCategory.VIDEOS -> {
                    viewModel.selectMediaCategory(MediaCategory.VIDEOS)
                    onEnsureMediaPermission(MediaCategory.VIDEOS)
                }
                SendCategory.AUDIO -> {
                    viewModel.selectMediaCategory(MediaCategory.AUDIO)
                    onEnsureMediaPermission(MediaCategory.AUDIO)
                }
                SendCategory.FILES -> Unit
            }
        }
    }
    BackHandler(enabled = destination != Destination.HOME) {
        destinationIndex = Destination.HOME.ordinal
    }
    val navColors = NavigationBarItemDefaults.colors(
        selectedIconColor = LibreShareColors.PrimaryBright,
        selectedTextColor = LibreShareColors.PrimaryBright,
        indicatorColor = LibreShareColors.Primary.copy(alpha = 0.18f),
        unselectedIconColor = LibreShareColors.TextMuted,
        unselectedTextColor = LibreShareColors.TextMuted,
    )

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(LibreShareColors.Background, LibreShareColors.BackgroundDeep),
                ),
            ),
        containerColor = Color.Transparent,
        topBar = {
            when (destination) {
                Destination.HOME -> HomeTopBar(
                    onScanQr = scanQr,
                    onOpenSettings = { destinationIndex = Destination.SETTINGS.ordinal },
                )
                Destination.ROOM -> SimpleTopBar(stringResource(R.string.room_title))
                Destination.LIBRARY -> SimpleTopBar(stringResource(R.string.send_title))
                Destination.RECEIVE -> BackTopBar(
                    title = stringResource(R.string.receive_title),
                    onBack = { destinationIndex = Destination.HOME.ordinal },
                )
                Destination.SETTINGS -> BackTopBar(
                    title = stringResource(R.string.settings_title),
                    onBack = { destinationIndex = Destination.HOME.ordinal },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (destination == Destination.HOME ||
                destination == Destination.ROOM ||
                destination == Destination.LIBRARY
            ) {
                NavigationBar(
                    containerColor = Color(0xFF0D182A),
                    tonalElevation = 0.dp,
                ) {
                    NavigationBarItem(
                        selected = destination == Destination.HOME,
                        onClick = { destinationIndex = Destination.HOME.ordinal },
                        icon = { Icon(Icons.Outlined.Home, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_home)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = destination == Destination.ROOM,
                        onClick = { destinationIndex = Destination.ROOM.ordinal },
                        icon = {
                            if (roomBadge > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge {
                                            Text(roomBadge.coerceAtMost(99).toString())
                                        }
                                    },
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null)
                                }
                            } else {
                                Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null)
                            }
                        },
                        label = { Text(stringResource(R.string.tab_room)) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = destination == Destination.LIBRARY,
                        onClick = { destinationIndex = Destination.LIBRARY.ordinal },
                        icon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_library)) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { padding ->
        when (destination) {
            Destination.HOME -> HomeScreen(
                sharingActive = sharingActive,
                files = files,
                activeTransfers = activeTransfers,
                unreadMessages = unreadMessages,
                storageInfo = storageInfo,
                onSend = {
                    sendCategoryIndex = SendCategory.APPS.ordinal
                    destinationIndex = Destination.LIBRARY.ordinal
                },
                onReceive = { destinationIndex = Destination.RECEIVE.ordinal },
                onQuickCategory = { category ->
                    if (category == SendCategory.FILES) {
                        onAddFiles()
                    } else {
                        sendCategoryIndex = category.ordinal
                        destinationIndex = Destination.LIBRARY.ordinal
                    }
                },
                onConnectPc = { destinationIndex = Destination.RECEIVE.ordinal },
                onOpenRoom = { destinationIndex = Destination.ROOM.ordinal },
                onOpenFile = { file -> openSharedFile(context, file, showMessage) },
                modifier = Modifier.padding(padding),
            )
            Destination.ROOM -> RoomDestination(
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
                onMessage = showMessage,
            )
            Destination.LIBRARY -> SendPickerScreen(
                category = sendCategory,
                onCategorySelected = { sendCategoryIndex = it.ordinal },
                apps = apps,
                appsLoading = appsLoading,
                includeSystem = includeSystem,
                onIncludeSystemChange = viewModel::setIncludeSystemApps,
                mediaCategory = mediaCategory,
                mediaItems = mediaItems,
                mediaLoading = mediaLoading,
                mediaPermissionDenied = mediaPermissionDenied,
                onRetryMedia = { onEnsureMediaPermission(mediaCategory) },
                onOpenPicker = onOpenSystemPicker,
                onSendApps = { entries ->
                    entries.forEach(viewModel::shareApp)
                    showMessage(context.getString(R.string.send_apps_added, entries.size))
                },
                onSendMedia = { items ->
                    viewModel.shareMedia(items)
                    showMessage(
                        context.resources.getQuantityString(
                            R.plurals.media_shared,
                            items.size,
                            items.size,
                        ),
                    )
                },
                modifier = Modifier.padding(padding),
            )
            Destination.RECEIVE -> ReceiveScreen(
                state = wifiState,
                mode = networkMode,
                lanIp = lanIp,
                pairingToken = pairingToken,
                serverRunning = serverRunning,
                serverPort = serverPort,
                serverError = serverError,
                discoveryEnabled = discoveryEnabled,
                peers = nearbyPeers,
                authState = authState,
                onModeChange = viewModel::setNetworkMode,
                onStart = onStartSharing,
                onStop = { viewModel.stopEverything() },
                onToggleDiscovery = viewModel::setDiscoveryEnabled,
                onCopy = copy,
                onOpenPeer = connectPeer,
                onScanQr = scanQr,
                onConnectAddress = connectPayload,
                onRefreshPairing = viewModel::refreshPairingToken,
                onManageSecurity = { destinationIndex = Destination.SETTINGS.ordinal },
                modifier = Modifier.padding(padding),
            )
            Destination.SETTINGS -> SettingsScreen(
                authState = authState,
                onAuthModeChange = viewModel::setAuthMode,
                onCopyPin = { copy(authState.pin) },
                onRegeneratePin = viewModel::regeneratePin,
                onApprove = viewModel::approveRequest,
                onDeny = viewModel::denyRequest,
                onRevokeSession = viewModel::revokeSession,
                onRevokeAll = viewModel::revokeAllSessions,
                sharaState = sharaState,
                sharaSelfTestRunning = sharaSelfTestRunning,
                sharaSelfTestResult = sharaSelfTestResult,
                sharaSelfTestError = sharaSelfTestError,
                canSelfTest = serverRunning,
                onSharaPresetChange = viewModel::setSharaPreset,
                onSharaConcurrencyChange = viewModel::setSharaConcurrency,
                onSharaChunkBytesChange = viewModel::setSharaChunkBytes,
                onSharaVerifyChange = viewModel::setSharaVerifyChecksums,
                onRunSharaSelfTest = viewModel::runSharaSelfTest,
                networkMode = networkMode,
                onNetworkModeChange = viewModel::setNetworkMode,
                serverRunning = serverRunning,
                serverPort = serverPort,
                serverError = serverError,
                onServerToggle = viewModel::setServerEnabled,
                storageInfo = storageInfo,
                showStorageHint = showStorageHint,
                modifier = Modifier.padding(padding),
            )
        }
    }

    wifiQr?.let { network ->
        WifiQrDialog(
            network = network,
            onCopy = copy,
            onDismiss = { wifiQr = null },
        )
    }
    if (scannerOpen) {
        QrScannerDialog(
            onDismiss = { scannerOpen = false },
            onScan = { result ->
                scannerOpen = false
                connectPayload(result)
            },
        )
    }
    permissionGuidance?.let { kind ->
        PermissionGuidanceDialog(
            kind = kind,
            onDismiss = onDismissPermissionGuidance,
            onOpenSettings = onOpenSettings,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleTopBar(title: String) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                ),
                color = LibreShareColors.TextPrimary,
                modifier = Modifier.padding(start = 8.dp),
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = LibreShareColors.TextPrimary,
                )
            }
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.3).sp,
                ),
                color = LibreShareColors.TextPrimary,
            )
        },
    )
}

@Composable
private fun RoomDestination(
    viewModel: MainViewModel,
    modifier: Modifier,
    onMessage: (String) -> Unit,
) {
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    LaunchedEffect(messages.size) {
        viewModel.markMessagesSeen()
    }

    RoomScreen(
        transfers = transfers,
        messages = messages,
        files = files,
        onSendText = viewModel::sendText,
        onCopyText = { value ->
            clipboard.setText(AnnotatedString(value))
            onMessage(context.getString(R.string.copied))
        },
        onOpenFile = { file -> openSharedFile(context, file, onMessage) },
        onDeleteFile = { file ->
            viewModel.deleteFile(file.id)
            onMessage(context.getString(R.string.file_deleted, file.name))
        },
        modifier = modifier,
    )
}

@Composable
private fun WifiQrDialog(
    network: QrPayload.Wifi,
    onCopy: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wifi_qr_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.wifi_qr_ssid) + ": " + network.ssid,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LibreShareColors.TextPrimary,
                )
                Text(
                    text = stringResource(R.string.wifi_qr_password) + ": " +
                        network.passphrase.ifEmpty { "Open network" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = LibreShareColors.TextSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onCopy(network.ssid) }) {
                Text(stringResource(R.string.action_copy))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

private fun openSharedFile(
    context: android.content.Context,
    file: SharedFile,
    onMessage: (String) -> Unit,
) {
    if (!FileOpener.open(context, file)) {
        onMessage(context.getString(R.string.file_open_failed))
    }
}
