package com.m5devs.libreshare

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PermMedia
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.m5devs.libreshare.media.MediaCategory
import com.m5devs.libreshare.qr.QrCodes
import com.m5devs.libreshare.qr.WifiQr
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.ui.AppsScreen
import com.m5devs.libreshare.ui.LibreShareTheme
import com.m5devs.libreshare.ui.MediaScreen
import com.m5devs.libreshare.ui.SecurityCard
import com.m5devs.libreshare.ui.SharaCard
import com.m5devs.libreshare.ui.StorageCard
import com.m5devs.libreshare.wifi.WifiDirectState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.automirrored.outlined.Chat
import com.m5devs.libreshare.export.FileOpener
import com.m5devs.libreshare.ui.RoomScreen

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        if (!SharePermissions.hasWifi(this)) {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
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
                )
            }
        }
    }

    private fun requestPermissionsAndStart() {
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
}

private data class StatusAppearance(
    val label: String,
    val detail: String,
    val color: Color,
    val busy: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibreShareScreen(
    viewModel: MainViewModel,
    onStartSharing: () -> Unit,
    onAddFiles: () -> Unit,
    onEnsureMediaPermission: (MediaCategory) -> Unit,
    onOpenSystemPicker: () -> Unit,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val showMessage: (String) -> Unit = { message ->
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(
                            when (selectedTab) {
                                1 -> R.string.apps_title
                                2 -> R.string.media_title
                                3 -> R.string.room_title
                                else -> R.string.app_name
                            },
                        ),
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_share)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Outlined.Apps, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_apps)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Outlined.PermMedia, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_media)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_room)) },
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
            )
        }
    }
}

@Composable
private fun ShareTab(
    viewModel: MainViewModel,
    modifier: Modifier,
    onStartSharing: () -> Unit,
    onAddFiles: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val state by viewModel.wifiState.collectAsStateWithLifecycle()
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
    val showStorageHint = Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
        !SharePermissions.hasLegacyStorage(context)

    LaunchedEffect(Unit) { viewModel.refreshStorage() }

    val copy: (String) -> Unit = { value ->
        clipboard.setText(AnnotatedString(value))
        onMessage(copiedMessage)
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusCard(state)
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
                if (state is WifiDirectState.Active) viewModel.stopEverything() else onStartSharing()
            },
            enabled = state !is WifiDirectState.Starting,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            colors = if (state is WifiDirectState.Active) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                )
            } else {
                ButtonDefaults.buttonColors()
            },
        ) {
            Text(
                stringResource(
                    if (state is WifiDirectState.Active) R.string.action_stop else R.string.action_start,
                ),
            )
        }

        if (state is WifiDirectState.Active) {
            val active = state as WifiDirectState.Active
            val url = "http://${active.hostIp}:$serverPort"
            ConnectionCard(
                ssid = active.ssid,
                passphrase = active.passphrase,
                url = url,
                onCopy = copy,
            )
            QrCodesCard(
                ssid = active.ssid,
                passphrase = active.passphrase,
                url = url,
            )
        }

        ServerCard(
            running = serverRunning,
            port = serverPort,
            error = serverError,
            onToggle = viewModel::setServerEnabled,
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
private fun StatusCard(state: WifiDirectState) {
    val appearance = when (state) {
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
            color = Color(0xFF34D399),
        )
        is WifiDirectState.Error -> StatusAppearance(
            label = stringResource(R.string.status_error),
            detail = state.message,
            color = MaterialTheme.colorScheme.error,
        )
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (appearance.busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(appearance.color, CircleShape),
                )
            }
            Column {
                Text(
                    text = appearance.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = appearance.color,
                )
                Text(
                    text = appearance.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    ssid: String,
    passphrase: String,
    url: String,
    onCopy: (String) -> Unit,
) {
    Card {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.connection_title),
                style = MaterialTheme.typography.titleMedium,
            )
            InfoRow(stringResource(R.string.label_network), ssid, onCopy)
            InfoRow(
                label = stringResource(R.string.label_passphrase),
                value = passphrase.ifEmpty { "Open network" },
                onCopy = onCopy,
            )
            InfoRow(stringResource(R.string.label_address), url, onCopy)
        }
    }
}

@Composable
private fun QrCodesCard(ssid: String, passphrase: String, url: String) {
    Card {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.qr_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(R.string.qr_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(16.dp))
            QrCodeRow(
                title = stringResource(R.string.qr_join_title),
                subtitle = stringResource(R.string.qr_join_hint, ssid),
                content = WifiQr.payload(ssid, passphrase),
                contentDescription = stringResource(R.string.qr_join_title),
            )
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            QrCodeRow(
                title = stringResource(R.string.qr_web_title),
                subtitle = stringResource(R.string.qr_web_hint, url),
                content = url,
                contentDescription = stringResource(R.string.qr_web_title),
            )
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
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = FontFamily.Monospace,
            )
        }
        IconButton(onClick = { onCopy(value) }) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.action_copy))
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
    Card {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.server_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = if (running) {
                            stringResource(R.string.server_running, port)
                        } else {
                            stringResource(R.string.server_stopped)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = running, onCheckedChange = onToggle)
            }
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
    Card {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.files_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = pluralStringResource(R.plurals.files_count, files.size, files.size),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onAddFiles) {
                    Text(stringResource(R.string.action_add_files))
                }
            }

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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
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
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.InsertDriveFile,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = Formatter.formatShortFileSize(context, file.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (exportStatus != null) {
                Text(
                    text = exportStatus,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (file.exportError != null) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }
    }
}

private const val MAX_VISIBLE_FILES = 6
