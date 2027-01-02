package com.m5devs.libreshare

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PermMedia
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.m5devs.libreshare.discovery.NearbyPeer
import com.m5devs.libreshare.media.MediaCategory
import com.m5devs.libreshare.network.NetworkMode
import com.m5devs.libreshare.network.PeerPinger
import com.m5devs.libreshare.qr.QrPayload
import com.m5devs.libreshare.qr.QrPayloadParser
import com.m5devs.libreshare.qr.QrCodes
import com.m5devs.libreshare.qr.WifiQr
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.ui.AppsScreen

import com.m5devs.libreshare.ui.MediaScreen
import com.m5devs.libreshare.ui.QrScannerDialog
import com.m5devs.libreshare.ui.RadarPulse
import com.m5devs.libreshare.ui.SecurityCard
import com.m5devs.libreshare.ui.SharaCard
import com.m5devs.libreshare.ui.StorageCard
import com.m5devs.libreshare.ui.theme.CardHeading
import com.m5devs.libreshare.ui.theme.IconBadge
import com.m5devs.libreshare.ui.theme.LibreFilterChip
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.LibreShareTheme
import com.m5devs.libreshare.ui.theme.StatusPill
import com.m5devs.libreshare.ui.theme.SurfaceCard
import com.m5devs.libreshare.wifi.WifiDirectState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.automirrored.outlined.Chat
import com.m5devs.libreshare.export.FileOpener
import com.m5devs.libreshare.ui.RoomScreen
import com.m5devs.libreshare.ui.theme.libreTextFieldColors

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
                LibreShareScreen(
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

private data class StatusAppearance(
    val label: String,
    val detail: String,
    val color: Color,
    val busy: Boolean = false,
    val active: Boolean = false,
)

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
private fun LibreShareScreen(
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
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val headerIcon = when (selectedTab) {
        1 -> Icons.Outlined.Apps
        2 -> Icons.Outlined.PermMedia
        3 -> Icons.AutoMirrored.Outlined.Chat
        else -> Icons.Outlined.Share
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
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                ),
                navigationIcon = {
                    Box(
                        modifier = Modifier
                            .padding(start = 16.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(LibreShareColors.Primary.copy(alpha = 0.15f))
                            .border(
                                1.dp,
                                LibreShareColors.Primary.copy(alpha = 0.40f),
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = headerIcon,
                            contentDescription = null,
                            tint = LibreShareColors.Primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                title = {
                    Text(
                        text = stringResource(
                            when (selectedTab) {
                                1 -> R.string.apps_title
                                2 -> R.string.media_title
                                3 -> R.string.room_title
                                else -> R.string.app_name
                            },
                        ),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 18.sp,
                            letterSpacing = (-0.3).sp,
                        ),
                        color = LibreShareColors.TextPrimary,
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xFF0D182A),
                tonalElevation = 0.dp,
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_share)) },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Outlined.Apps, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_apps)) },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Outlined.PermMedia, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_media)) },
                    colors = navColors,
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_room)) },
                    colors = navColors,
                )
            }
        },
    ) { padding ->
        when (selectedTab) {
            1 -> AppsTab(
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
                onMessage = showMessage,
            )
            2 -> MediaTab(
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
                onEnsureMediaPermission = onEnsureMediaPermission,
                onOpenSystemPicker = onOpenSystemPicker,
                onMessage = showMessage,
            )
            3 -> RoomTab(
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
                onMessage = showMessage,
            )
            else -> ShareTab(
                viewModel = viewModel,
                modifier = Modifier.padding(padding),
                onStartSharing = onStartSharing,
                onAddFiles = onAddFiles,
                onMessage = showMessage,
                onPermissionGuidance = onPermissionGuidance,
            )
        }
    }

    permissionGuidance?.let { kind ->
        PermissionGuidanceDialog(
            kind = kind,
            onDismiss = onDismissPermissionGuidance,
            onOpenSettings = onOpenSettings,
        )
    }
}

@Composable
private fun ShareTab(
    viewModel: MainViewModel,
    modifier: Modifier,
    onStartSharing: () -> Unit,
    onAddFiles: () -> Unit,
    onMessage: (String) -> Unit,
    onPermissionGuidance: (PermissionGuidance) -> Unit,
) {
    val state by viewModel.wifiState.collectAsStateWithLifecycle()
    val networkMode by viewModel.networkMode.collectAsStateWithLifecycle()
    val lanIp by viewModel.lanIp.collectAsStateWithLifecycle()
    val pairingToken by viewModel.pairingToken.collectAsStateWithLifecycle()
    val discoveryEnabled by viewModel.discoveryEnabled.collectAsStateWithLifecycle()
    val nearbyPeers by viewModel.nearbyPeers.collectAsStateWithLifecycle()
    val serverRunning by viewModel.serverRunning.collectAsStateWithLifecycle()
    val serverPort by viewModel.serverPort.collectAsStateWithLifecycle()
    val serverError by viewModel.serverError.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val addingFiles by viewModel.addingFiles.collectAsStateWithLifecycle()
    val storageInfo by viewModel.storageInfo.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val sharaState by viewModel.sharaUiState.collectAsStateWithLifecycle()
    val sharaSelfTestRunning by viewModel.sharaSelfTestRunning.collectAsStateWithLifecycle()
    val sharaSelfTestResult by viewModel.sharaSelfTestResult.collectAsStateWithLifecycle()
    val sharaSelfTestError by viewModel.sharaSelfTestError.collectAsStateWithLifecycle()

    val clipboard = LocalClipboardManager.current
    val copiedMessage = stringResource(R.string.copied)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val showStorageHint = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
        !SharePermissions.hasLegacyStorage(context)
    var scannerOpen by rememberSaveable { mutableStateOf(false) }
    var manualAddress by rememberSaveable { mutableStateOf("") }
    var wifiQr by remember { mutableStateOf<QrPayload.Wifi?>(null) }

    LaunchedEffect(Unit) { viewModel.refreshStorage() }

    val copy: (String) -> Unit = { value ->
        clipboard.setText(AnnotatedString(value))
        onMessage(copiedMessage)
    }
    val openUrl: (String) -> Unit = { url ->
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { onMessage(context.getString(R.string.connect_failed, url)) }
    }
    val connectPayload: (String) -> Unit = { raw ->
        when (val payload = QrPayloadParser.parse(raw)) {
            null -> onMessage(context.getString(R.string.connect_invalid))
            is QrPayload.Wifi -> wifiQr = payload
            is QrPayload.Pairing -> scope.launch {
                if (PeerPinger.ping(payload.url)) {
                    openUrl(payload.url)
                } else {
                    onMessage(context.getString(R.string.connect_failed, payload.url))
                }
            }
            is QrPayload.ServerUrl -> scope.launch {
                if (PeerPinger.ping(payload.url)) {
                    openUrl(payload.url)
                } else {
                    onMessage(context.getString(R.string.connect_failed, payload.url))
                }
            }
        }
    }
    val connectPeer: (NearbyPeer) -> Unit = { peer ->
        scope.launch {
            if (PeerPinger.ping(peer.url)) {
                openUrl(peer.url)
            } else {
                onMessage(context.getString(R.string.nearby_connect_failed, peer.url))
            }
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
                onMessage(context.getString(R.string.camera_permission_denied))
            }
        }
    }
    val scanQr: () -> Unit = {
        if (SharePermissions.hasCamera(context)) {
            scannerOpen = true
        } else {
            cameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val isLan = networkMode == NetworkMode.LAN
    val directState = state as? WifiDirectState.Active
    val directActive = directState != null
    val sharingActive = if (isLan) serverRunning else directActive
    val url = when {
        isLan && lanIp != null -> "http://$lanIp:$serverPort"
        directState != null -> "http://${directState.hostIp}:$serverPort"
        else -> null
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ModeSelector(mode = networkMode, onModeChange = viewModel::setNetworkMode)
        StatusCard(
            state = state,
            mode = networkMode,
            serverRunning = serverRunning,
            lanIp = lanIp,
        )
        StorageCard(storageInfo)
        SecurityCard(
            state = authState,
            onModeChange = viewModel::setAuthMode,
            onCopyPin = { copy(authState.pin) },
            onRegeneratePin = viewModel::regeneratePin,
            onApprove = viewModel::approveRequest,
            onDeny = viewModel::denyRequest,
            onRevokeSession = viewModel::revokeSession,
            onRevokeAll = viewModel::revokeAllSessions,
        )
        SharaCard(
            state = sharaState,
            selfTestRunning = sharaSelfTestRunning,
            selfTestResult = sharaSelfTestResult,
            selfTestError = sharaSelfTestError,
            canSelfTest = serverRunning,
            onPresetChange = viewModel::setSharaPreset,
            onConcurrencyChange = viewModel::setSharaConcurrency,
            onChunkBytesChange = viewModel::setSharaChunkBytes,
            onVerifyChange = viewModel::setSharaVerifyChecksums,
            onRunSelfTest = viewModel::runSharaSelfTest,
        )

        Button(
            onClick = {
                if (sharingActive) viewModel.stopEverything() else onStartSharing()
            },
            enabled = if (isLan) true else state !is WifiDirectState.Starting,
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            shape = RoundedCornerShape(14.dp),
            colors = if (sharingActive) {
                ButtonDefaults.buttonColors(
                    containerColor = LibreShareColors.Danger,
                    contentColor = Color.White,
                )
            } else {
                ButtonDefaults.buttonColors(
                    containerColor = LibreShareColors.Primary,
                    contentColor = Color.White,
                )
            },
        ) {
            Text(
                stringResource(
                    if (sharingActive) R.string.action_stop else R.string.action_start,
                ),
            )
        }

        if (url != null && (sharingActive || directActive)) {
            val active = state as? WifiDirectState.Active
            ConnectionCard(
                mode = networkMode,
                ssid = active?.ssid,
                passphrase = active?.passphrase,
                url = url,
                onCopy = copy,
            )
            QrCodesCard(
                ssid = active?.ssid,
                passphrase = active?.passphrase,
                url = url,
                pairingToken = pairingToken,
                onRegenerate = viewModel::refreshPairingToken,
            )
        }

        NearbyDevicesCard(
            enabled = discoveryEnabled,
            peers = nearbyPeers,
            onToggle = viewModel::setDiscoveryEnabled,
            onOpen = connectPeer,
        )

        ServerCard(
            running = serverRunning,
            port = serverPort,
            error = serverError,
            onToggle = viewModel::setServerEnabled,
        )

        ConnectCard(
            address = manualAddress,
            onAddressChange = { manualAddress = it },
            onScanQr = scanQr,
            onConnect = { connectPayload(manualAddress) },
        )

        FilesCard(
            files = files,
            addingFiles = addingFiles,
            showStorageHint = showStorageHint,
            onAddFiles = onAddFiles,
        )

        Text(
            text = stringResource(R.string.hint_connect),
            style = MaterialTheme.typography.bodySmall,
            color = LibreShareColors.TextMuted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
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
}

@Composable
private fun ModeSelector(mode: NetworkMode, onModeChange: (NetworkMode) -> Unit) {
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.mode_title),
                icon = Icons.Outlined.Wifi,
            )
            Row(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibreFilterChip(
                    selected = mode == NetworkMode.WIFI_DIRECT,
                    onClick = { onModeChange(NetworkMode.WIFI_DIRECT) },
                    label = { Text(stringResource(R.string.mode_wifi_direct)) },
                )
                LibreFilterChip(
                    selected = mode == NetworkMode.LAN,
                    onClick = { onModeChange(NetworkMode.LAN) },
                    label = { Text(stringResource(R.string.mode_lan)) },
                )
            }
            if (mode == NetworkMode.LAN) {
                Text(
                    text = stringResource(R.string.mode_lan_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun NearbyDevicesCard(
    enabled: Boolean,
    peers: List<NearbyPeer>,
    onToggle: (Boolean) -> Unit,
    onOpen: (NearbyPeer) -> Unit,
) {
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.nearby_title),
                subtitle = stringResource(R.string.nearby_hint),
                icon = Icons.Outlined.Devices,
                accent = LibreShareColors.Accent,
                trailing = { Switch(checked = enabled, onCheckedChange = onToggle) },
            )
            when {
                !enabled -> Text(
                    text = stringResource(R.string.nearby_off),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 10.dp),
                )
                peers.isEmpty() -> Text(
                    text = stringResource(R.string.nearby_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 10.dp),
                )
                else -> peers.forEach { peer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(LibreShareColors.SurfaceHigh.copy(alpha = 0.55f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = peer.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = LibreShareColors.TextPrimary,
                            )
                            Text(
                                text = peer.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = LibreShareColors.TextSecondary,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                        TextButton(onClick = { onOpen(peer) }) {
                            Text(stringResource(R.string.nearby_open))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectCard(
    address: String,
    onAddressChange: (String) -> Unit,
    onScanQr: () -> Unit,
    onConnect: () -> Unit,
) {
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.connect_title),
                subtitle = stringResource(R.string.connect_hint),
                icon = Icons.Outlined.Link,
                accent = LibreShareColors.Accent,
            )
            OutlinedTextField(
                value = address,
                onValueChange = onAddressChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                label = { Text(stringResource(R.string.manual_address_label)) },
                placeholder = { Text(stringResource(R.string.manual_address_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = libreTextFieldColors(),
            )
            Row(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onScanQr) {
                    Text(stringResource(R.string.scan_qr))
                }
                Button(onClick = onConnect, enabled = address.isNotBlank()) {
                    Text(stringResource(R.string.connect_action))
                }
            }
        }
    }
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
            Column {
                InfoRow(stringResource(R.string.wifi_qr_ssid), network.ssid, onCopy)
                InfoRow(
                    stringResource(R.string.wifi_qr_password),
                    network.passphrase.ifEmpty { "Open network" },
                    onCopy,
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

@Composable
private fun RoomTab(
    viewModel: MainViewModel,
    modifier: Modifier,
    onMessage: (String) -> Unit,
) {
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    RoomScreen(
        transfers = transfers,
        messages = messages,
        files = files,
        onSendText = viewModel::sendText,
        onCopyText = { value ->
            clipboard.setText(AnnotatedString(value))
            onMessage(context.getString(R.string.copied))
        },
        onOpenFile = { file ->
            if (!FileOpener.open(context, file)) {
                Toast.makeText(context, R.string.file_open_failed, Toast.LENGTH_LONG).show()
            }
        },
        onDeleteFile = { file ->
            viewModel.deleteFile(file.id)
            onMessage(context.getString(R.string.file_deleted, file.name))
        },
        modifier = modifier,
    )
}

@Composable
private fun AppsTab(
    viewModel: MainViewModel,
    modifier: Modifier,
    onMessage: (String) -> Unit,
) {
    val apps by viewModel.apps.collectAsStateWithLifecycle()
    val loading by viewModel.appsLoading.collectAsStateWithLifecycle()
    val includeSystem by viewModel.includeSystemApps.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) { viewModel.loadApps() }

    AppsScreen(
        apps = apps,
        loading = loading,
        includeSystem = includeSystem,
        onIncludeSystemChange = viewModel::setIncludeSystemApps,
        onShare = { entry ->
            viewModel.shareApp(entry)
            onMessage(context.getString(R.string.apps_shared, entry.label))
        },
        modifier = modifier,
    )
}

@Composable
private fun MediaTab(
    viewModel: MainViewModel,
    modifier: Modifier,
    onEnsureMediaPermission: (MediaCategory) -> Unit,
    onOpenSystemPicker: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val category by viewModel.mediaCategory.collectAsStateWithLifecycle()
    val items by viewModel.mediaItems.collectAsStateWithLifecycle()
    val loading by viewModel.mediaLoading.collectAsStateWithLifecycle()
    val permissionDenied by viewModel.mediaPermissionDenied.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        if (!permissionDenied) onEnsureMediaPermission(category)
    }

    MediaScreen(
        category = category,
        items = items,
        loading = loading,
        permissionDenied = permissionDenied,
        onCategorySelected = { selected ->
            viewModel.selectMediaCategory(selected)
            onEnsureMediaPermission(selected)
        },
        onRetry = { onEnsureMediaPermission(category) },
        onOpenPicker = onOpenSystemPicker,
        onShare = { selected ->
            viewModel.shareMedia(selected)
            onMessage(
                context.resources.getQuantityString(
                    R.plurals.media_shared,
                    selected.size,
                    selected.size,
                ),
            )
        },
        modifier = modifier,
    )
}

@Composable
private fun StatusCard(
    state: WifiDirectState,
    mode: NetworkMode,
    serverRunning: Boolean,
    lanIp: String?,
) {
    val appearance = if (mode == NetworkMode.LAN) {
        when {
            serverRunning && lanIp != null -> StatusAppearance(
                label = stringResource(R.string.status_active),
                detail = stringResource(R.string.status_lan_active_detail),
                color = LibreShareColors.Success,
                active = true,
            )
            serverRunning -> StatusAppearance(
                label = stringResource(R.string.status_error),
                detail = stringResource(R.string.lan_no_address),
                color = MaterialTheme.colorScheme.error,
            )
            else -> StatusAppearance(
                label = stringResource(R.string.status_idle),
                detail = stringResource(R.string.mode_lan_detail),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        when (state) {
            WifiDirectState.Idle -> StatusAppearance(
                label = stringResource(R.string.status_idle),
                detail = stringResource(R.string.status_idle_detail),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WifiDirectState.Starting -> StatusAppearance(
                label = stringResource(R.string.status_starting),
                detail = stringResource(R.string.status_starting_detail),
                color = MaterialTheme.colorScheme.secondary,
                busy = true,
            )
            is WifiDirectState.Active -> StatusAppearance(
                label = stringResource(R.string.status_active),
                detail = stringResource(R.string.status_active_detail),
                color = LibreShareColors.Success,
                active = serverRunning,
            )
            is WifiDirectState.Error -> StatusAppearance(
                label = stringResource(R.string.status_error),
                detail = state.message,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    SurfaceCard(
        brush = Brush.linearGradient(
            listOf(
                appearance.color.copy(alpha = 0.17f),
                LibreShareColors.Surface,
                LibreShareColors.Surface.copy(alpha = 0.94f),
            ),
        ),
        borderColor = appearance.color.copy(alpha = 0.34f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (appearance.busy) {
                Box(
                    modifier = Modifier.size(76.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp,
                        color = appearance.color,
                    )
                }
            } else {
                RadarPulse(
                    active = appearance.active,
                    color = appearance.color,
                    size = 104.dp,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = appearance.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = LibreShareColors.TextPrimary,
                )
                Text(
                    text = appearance.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
            StatusPill(
                label = when {
                    appearance.busy -> stringResource(R.string.status_starting)
                    appearance.active -> stringResource(R.string.status_active)
                    else -> stringResource(R.string.status_idle)
                },
                color = appearance.color,
            )
        }
    }
}

@Composable
private fun ConnectionCard(
    mode: NetworkMode,
    ssid: String?,
    passphrase: String?,
    url: String,
    onCopy: (String) -> Unit,
) {
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.connection_title),
                icon = Icons.Outlined.WifiTethering,
            )
            if (mode == NetworkMode.LAN) {
                Text(
                    text = stringResource(R.string.mode_lan_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            } else {
                InfoRow(stringResource(R.string.label_network), ssid.orEmpty(), onCopy)
                InfoRow(
                    label = stringResource(R.string.label_passphrase),
                    value = passphrase.orEmpty().ifEmpty { "Open network" },
                    onCopy = onCopy,
                )
            }
            InfoRow(stringResource(R.string.label_address), url, onCopy)
        }
    }
}

@Composable
private fun QrCodesCard(
    ssid: String?,
    passphrase: String?,
    url: String,
    pairingToken: String?,
    onRegenerate: () -> Unit,
) {
    var showPairing by rememberSaveable { mutableStateOf(false) }
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.qr_title),
                subtitle = stringResource(R.string.qr_hint),
                icon = Icons.Outlined.QrCode,
                accent = LibreShareColors.Accent,
            )
            Spacer(Modifier.height(16.dp))
            if (ssid != null) {
                QrCodeRow(
                    title = stringResource(R.string.qr_join_title),
                    subtitle = stringResource(R.string.qr_join_hint, ssid),
                    content = WifiQr.payload(ssid, passphrase.orEmpty()),
                    contentDescription = stringResource(R.string.qr_join_title),
                )
                HorizontalDivider(Modifier.padding(vertical = 16.dp))
            }
            QrCodeRow(
                title = stringResource(R.string.qr_web_title),
                subtitle = stringResource(R.string.qr_web_hint, url),
                content = url,
                contentDescription = stringResource(R.string.qr_web_title),
            )
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.qr_pairing_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = stringResource(R.string.qr_pairing_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { showPairing = !showPairing }) {
                    Text(
                        stringResource(
                            if (showPairing) R.string.qr_pairing_hide else R.string.qr_pairing_show,
                        ),
                    )
                }
            }
            if (showPairing) {
                when {
                    pairingToken == null -> {
                        Text(
                            text = stringResource(R.string.qr_pairing_unavailable),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        TextButton(onClick = onRegenerate) {
                            Text(stringResource(R.string.qr_pairing_regenerate))
                        }
                    }
                    else -> {
                        QrCodeRow(
                            title = stringResource(R.string.qr_pairing_auto_login),
                            subtitle = stringResource(R.string.qr_pairing_hint),
                            content = "${url.trimEnd('/')}/?t=$pairingToken",
                            contentDescription = stringResource(R.string.qr_pairing_title),
                        )
                        TextButton(onClick = onRegenerate) {
                            Text(stringResource(R.string.qr_pairing_regenerate))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QrCodeRow(
    title: String,
    subtitle: String,
    content: String,
    contentDescription: String,
) {
    val bitmap = rememberQrBitmap(content, sizeDp = 128)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(128.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = contentDescription,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                )
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp,
                    color = Color.Black,
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun rememberQrBitmap(content: String, sizeDp: Int): Bitmap? {
    val density = LocalDensity.current
    val sizePx = with(density) { sizeDp.dp.roundToPx() }.coerceAtLeast(64)
    val bitmap = remember(content, sizePx) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(content, sizePx) {
        bitmap.value = withContext(Dispatchers.Default) { QrCodes.generate(content, sizePx) }
    }
    return bitmap.value
}

@Composable
private fun InfoRow(label: String, value: String, onCopy: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(LibreShareColors.SurfaceHigh.copy(alpha = 0.52f))
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = LibreShareColors.TextMuted,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                color = LibreShareColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
            )
        }
        IconButton(onClick = { onCopy(value) }) {
            Icon(
                Icons.Outlined.ContentCopy,
                contentDescription = stringResource(R.string.action_copy),
                tint = LibreShareColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun ServerCard(
    running: Boolean,
    port: Int,
    error: String?,
    onToggle: (Boolean) -> Unit,
) {
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.server_title),
                subtitle = if (running) {
                    stringResource(R.string.server_running, port)
                } else {
                    stringResource(R.string.server_stopped)
                },
                icon = Icons.Outlined.Dns,
                accent = if (running) LibreShareColors.Success else LibreShareColors.TextMuted,
                trailing = { Switch(checked = running, onCheckedChange = onToggle) },
            )
            if (error != null) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun FilesCard(
    files: List<SharedFile>,
    addingFiles: Boolean,
    showStorageHint: Boolean,
    onAddFiles: () -> Unit,
) {
    SurfaceCard {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.files_title),
                subtitle = pluralStringResource(R.plurals.files_count, files.size, files.size),
                icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
                trailing = {
                    TextButton(onClick = onAddFiles) {
                        Text(stringResource(R.string.action_add_files))
                    }
                },
            )

            if (showStorageHint) {
                Text(
                    text = stringResource(R.string.export_storage_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            if (addingFiles) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                )
            }

            if (files.isEmpty()) {
                Text(
                    text = stringResource(R.string.files_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextMuted,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                files.take(MAX_VISIBLE_FILES).forEach { file -> FileRow(file) }
                if (files.size > MAX_VISIBLE_FILES) {
                    Text(
                        text = "+${files.size - MAX_VISIBLE_FILES} more",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FileRow(file: SharedFile) {
    val context = LocalContext.current
    val exportStatus = when {
        file.exportError != null -> stringResource(R.string.export_failed, file.exportError)
        file.exportedPath != null || file.exportedUri != null -> stringResource(R.string.export_saved)
        else -> null
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IconBadge(
            icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
            tint = LibreShareColors.Primary,
            size = 38.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.bodyMedium,
                color = LibreShareColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = Formatter.formatShortFileSize(context, file.size),
                style = MaterialTheme.typography.bodySmall,
                color = LibreShareColors.TextSecondary,
            )
            if (exportStatus != null) {
                Text(
                    text = exportStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (file.exportError != null) {
                        LibreShareColors.Danger
                    } else {
                        LibreShareColors.Success
                    },
                )
            }
        }
    }
}

private const val MAX_VISIBLE_FILES = 6
