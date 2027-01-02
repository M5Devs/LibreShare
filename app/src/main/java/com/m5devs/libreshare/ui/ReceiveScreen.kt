package com.m5devs.libreshare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.NotificationImportant
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.auth.AuthSnapshot
import com.m5devs.libreshare.discovery.NearbyPeer
import com.m5devs.libreshare.network.NetworkMode
import com.m5devs.libreshare.qr.WifiQr
import com.m5devs.libreshare.ui.theme.CardHeading
import com.m5devs.libreshare.ui.theme.GradientButton
import com.m5devs.libreshare.ui.theme.IconBadge
import com.m5devs.libreshare.ui.theme.LibreFilterChip
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.NetworkModePill
import com.m5devs.libreshare.ui.theme.StatusPill
import com.m5devs.libreshare.ui.theme.SurfaceCard
import com.m5devs.libreshare.ui.theme.libreTextFieldColors
import com.m5devs.libreshare.wifi.WifiDirectState

private enum class ReceiveQrTab {
    JOIN,
    WEB,
    PAIRING,
}

@Composable
fun ReceiveScreen(
    state: WifiDirectState,
    mode: NetworkMode,
    lanIp: String?,
    pairingToken: String?,
    serverRunning: Boolean,
    serverPort: Int,
    serverError: String?,
    discoveryEnabled: Boolean,
    peers: List<NearbyPeer>,
    authState: AuthSnapshot,
    onModeChange: (NetworkMode) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    onCopy: (String) -> Unit,
    onOpenPeer: (NearbyPeer) -> Unit,
    onScanQr: () -> Unit,
    onConnectAddress: (String) -> Unit,
    onRefreshPairing: () -> Unit,
    onManageSecurity: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val direct = state as? WifiDirectState.Active
    val isLan = mode == NetworkMode.LAN
    val sharingActive = if (isLan) serverRunning && lanIp != null else direct != null
    val url = when {
        isLan && lanIp != null -> "http://$lanIp:$serverPort"
        direct != null -> "http://${direct.hostIp}:$serverPort"
        else -> null
    }
    val starting = state is WifiDirectState.Starting

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (authState.pendingCount > 0) {
            ApprovalBanner(count = authState.pendingCount, onReview = onManageSecurity)
        }
        NetworkModePill(mode = mode, onModeChange = onModeChange)
        RadarHero(
            state = state,
            sharingActive = sharingActive,
            starting = starting,
            mode = mode,
            url = url,
            ssid = direct?.ssid,
            onStart = onStart,
            onStop = onStop,
        )
        if (serverError != null) {
            Text(
                text = serverError,
                style = MaterialTheme.typography.bodySmall,
                color = LibreShareColors.Danger,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (sharingActive && url != null) {
            ReceiveQrCard(
                ssid = direct?.ssid,
                passphrase = direct?.passphrase,
                url = url,
                pairingToken = pairingToken,
                authState = authState,
                onCopy = onCopy,
                onRefreshPairing = onRefreshPairing,
                onManageSecurity = onManageSecurity,
            )
        } else {
            SurfaceCard(contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(
                        icon = Icons.Outlined.QrCode,
                        tint = LibreShareColors.TextMuted,
                        size = 40.dp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(R.string.receive_start_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = LibreShareColors.TextSecondary,
                    )
                }
            }
        }
        if (isLan) {
            NearbyDevicesCard(
                enabled = discoveryEnabled,
                peers = peers,
                onToggle = onToggleDiscovery,
                onOpen = onOpenPeer,
            )
        }
        ConnectToSenderCard(onScanQr = onScanQr, onConnect = onConnectAddress)
    }
}

@Composable
private fun ApprovalBanner(count: Int, onReview: () -> Unit) {
    SurfaceCard(
        containerColor = LibreShareColors.Warning.copy(alpha = 0.12f),
        borderColor = LibreShareColors.Warning.copy(alpha = 0.42f),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(
                icon = Icons.Outlined.NotificationImportant,
                tint = LibreShareColors.Warning,
                size = 38.dp,
            )
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.notification_title_approval),
                    style = MaterialTheme.typography.titleSmall,
                    color = LibreShareColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.receive_approval_banner_body),
                    style = MaterialTheme.typography.labelSmall,
                    color = LibreShareColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onReview) {
                Text(
                    text = stringResource(R.string.receive_review) + " ($count)",
                    color = LibreShareColors.Warning,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
private fun RadarHero(
    state: WifiDirectState,
    sharingActive: Boolean,
    starting: Boolean,
    mode: NetworkMode,
    url: String?,
    ssid: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val color = when {
        state is WifiDirectState.Error -> LibreShareColors.Danger
        sharingActive -> LibreShareColors.Success
        else -> LibreShareColors.Primary
    }
    val label = when {
        starting -> stringResource(R.string.status_starting)
        sharingActive -> stringResource(R.string.status_active)
        state is WifiDirectState.Error -> stringResource(R.string.status_error)
        else -> stringResource(R.string.status_idle)
    }
    val detail = when {
        state is WifiDirectState.Error -> state.message
        sharingActive && mode == NetworkMode.LAN -> stringResource(R.string.status_lan_active_detail)
        sharingActive -> stringResource(R.string.status_active_detail)
        mode == NetworkMode.LAN -> stringResource(R.string.mode_lan_detail)
        else -> stringResource(R.string.receive_radar_hint)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .height(248.dp)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            RadarPulse(
                active = sharingActive,
                color = color,
                size = 220.dp,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { if (sharingActive) onStop() else if (!starting) onStart() },
            )
            if (starting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = LibreShareColors.Primary,
                )
            }
        }
        StatusPill(label = label, color = color)
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = LibreShareColors.TextSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp, start = 20.dp, end = 20.dp),
        )
        if (sharingActive) {
            Text(
                text = ssid ?: url.orEmpty(),
                style = MaterialTheme.typography.labelMedium,
                color = LibreShareColors.TextPrimary,
                fontFamily = if (ssid == null) FontFamily.Monospace else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, start = 20.dp, end = 20.dp),
            )
        }
        GradientButton(
            text = stringResource(
                if (sharingActive) R.string.receive_stop else R.string.receive_start,
            ),
            onClick = { if (sharingActive) onStop() else onStart() },
            enabled = !starting,
            icon = if (sharingActive) Icons.Outlined.Stop else Icons.Outlined.WifiTethering,
            colors = if (sharingActive) {
                listOf(LibreShareColors.Danger, Color(0xFFB91C1C))
            } else {
                listOf(LibreShareColors.ReceiveStart, LibreShareColors.ReceiveEnd)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp, start = 18.dp, end = 18.dp),
        )
    }
}

@Composable
private fun ReceiveQrCard(
    ssid: String?,
    passphrase: String?,
    url: String,
    pairingToken: String?,
    authState: AuthSnapshot,
    onCopy: (String) -> Unit,
    onRefreshPairing: () -> Unit,
    onManageSecurity: () -> Unit,
) {
    val tabs = buildList {
        if (ssid != null) add(ReceiveQrTab.JOIN)
        add(ReceiveQrTab.WEB)
        add(ReceiveQrTab.PAIRING)
    }
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    val tab = tabs.getOrElse(tabIndex) { tabs.first() }
    val pairingUrl = pairingToken?.let { "${url.trimEnd('/')}/?t=$it" }

    SurfaceCard(contentPadding = PaddingValues(16.dp)) {
        CardHeading(
            title = stringResource(R.string.receive_qr_title),
            subtitle = stringResource(R.string.receive_qr_hint),
            icon = Icons.Outlined.QrCode,
            accent = LibreShareColors.Accent,
        )
        Row(
            modifier = Modifier.padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tabs.forEach { entry ->
                LibreFilterChip(
                    selected = tab == entry,
                    onClick = { tabIndex = tabs.indexOf(entry) },
                    label = { Text(receiveQrLabel(entry)) },
                )
            }
        }
        when (tab) {
            ReceiveQrTab.JOIN -> {
                if (ssid != null) {
                    QrBlock(
                        content = WifiQr.payload(ssid, passphrase.orEmpty()),
                        title = stringResource(R.string.qr_join_title),
                        subtitle = stringResource(R.string.qr_join_hint, ssid),
                    )
                }
            }
            ReceiveQrTab.WEB -> QrBlock(
                content = url,
                title = stringResource(R.string.qr_web_title),
                subtitle = stringResource(R.string.qr_web_hint, url),
            )
            ReceiveQrTab.PAIRING -> {
                if (pairingUrl != null) {
                    QrBlock(
                        content = pairingUrl,
                        title = stringResource(R.string.qr_pairing_auto_login),
                        subtitle = stringResource(R.string.qr_pairing_hint),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.receive_pairing_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = LibreShareColors.TextSecondary,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    TextButton(onClick = onRefreshPairing) {
                        Text(stringResource(R.string.qr_pairing_regenerate))
                    }
                }
            }
        }
        if (ssid != null) {
            CopyChip(
                label = stringResource(R.string.label_network),
                value = ssid,
                onCopy = onCopy,
            )
            CopyChip(
                label = stringResource(R.string.label_passphrase),
                value = passphrase.orEmpty().ifEmpty { "Open network" },
                onCopy = onCopy,
            )
        }
        CopyChip(
            label = stringResource(R.string.label_address),
            value = url,
            onCopy = onCopy,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccessPill(authState)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onManageSecurity) {
                Text(stringResource(R.string.receive_manage_security))
            }
        }
    }
}

@Composable
private fun AccessPill(authState: AuthSnapshot) {
    when (authState.mode) {
        AuthMode.PIN -> StatusPill(
            label = if (authState.pin.isNotEmpty()) {
                stringResource(R.string.receive_pin_badge, authState.pin)
            } else {
                stringResource(R.string.security_mode_pin)
            },
            color = LibreShareColors.Primary,
        )
        AuthMode.APPROVAL -> StatusPill(
            label = stringResource(R.string.security_mode_approval),
            color = LibreShareColors.Warning,
        )
        AuthMode.OPEN -> StatusPill(
            label = stringResource(R.string.security_mode_open),
            color = LibreShareColors.TextSecondary,
        )
    }
}

@Composable
private fun QrBlock(content: String, title: String, subtitle: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        QrCodeImage(
            content = content,
            contentDescription = title,
            size = 168.dp,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = LibreShareColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 10.dp),
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = LibreShareColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp, start = 8.dp, end = 8.dp),
        )
    }
}

@Composable
private fun CopyChip(label: String, value: String, onCopy: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(LibreShareColors.SurfaceHigh.copy(alpha = 0.55f))
            .clickable { onCopy(value) }
            .padding(start = 12.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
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
                style = MaterialTheme.typography.bodyMedium,
                color = LibreShareColors.TextPrimary,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { onCopy(value) }) {
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = stringResource(R.string.action_copy),
                tint = LibreShareColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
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
    SurfaceCard(contentPadding = PaddingValues(16.dp)) {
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
                        .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = peer.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = LibreShareColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = peer.url,
                            style = MaterialTheme.typography.labelSmall,
                            color = LibreShareColors.TextSecondary,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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

@Composable
private fun ConnectToSenderCard(
    onScanQr: () -> Unit,
    onConnect: (String) -> Unit,
) {
    var address by rememberSaveable { mutableStateOf("") }
    SurfaceCard(contentPadding = PaddingValues(16.dp)) {
        CardHeading(
            title = stringResource(R.string.receive_connect_title),
            subtitle = stringResource(R.string.receive_connect_hint),
            icon = Icons.Outlined.WifiTethering,
            accent = LibreShareColors.Accent,
        )
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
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
                Icon(
                    imageVector = Icons.Outlined.QrCode,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Text(
                    text = stringResource(R.string.receive_scan_connect),
                    modifier = Modifier.padding(start = 5.dp),
                )
            }
            Button(
                onClick = { onConnect(address) },
                enabled = address.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(stringResource(R.string.connect_action))
            }
        }
    }
}

@Composable
private fun receiveQrLabel(tab: ReceiveQrTab): String = when (tab) {
    ReceiveQrTab.JOIN -> stringResource(R.string.receive_qr_join_tab)
    ReceiveQrTab.WEB -> stringResource(R.string.receive_qr_web_tab)
    ReceiveQrTab.PAIRING -> stringResource(R.string.receive_qr_pairing_tab)
}
