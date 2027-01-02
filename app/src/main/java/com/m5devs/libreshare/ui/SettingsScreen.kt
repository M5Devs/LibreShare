package com.m5devs.libreshare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.auth.AuthSnapshot
import com.m5devs.libreshare.network.NetworkMode
import com.m5devs.libreshare.shara.SharaPreset
import com.m5devs.libreshare.shara.SharaSelfTestResult
import com.m5devs.libreshare.shara.SharaUiState
import com.m5devs.libreshare.storage.StorageInfo
import com.m5devs.libreshare.ui.theme.CardHeading
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.NetworkModePill
import com.m5devs.libreshare.ui.theme.SectionHeading
import com.m5devs.libreshare.ui.theme.SurfaceCard

@Composable
fun SettingsScreen(
    authState: AuthSnapshot,
    onAuthModeChange: (AuthMode) -> Unit,
    onCopyPin: () -> Unit,
    onRegeneratePin: () -> Unit,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onRevokeSession: (String) -> Unit,
    onRevokeAll: () -> Unit,
    sharaState: SharaUiState,
    sharaSelfTestRunning: Boolean,
    sharaSelfTestResult: SharaSelfTestResult?,
    sharaSelfTestError: String?,
    canSelfTest: Boolean,
    onSharaPresetChange: (SharaPreset) -> Unit,
    onSharaConcurrencyChange: (Int) -> Unit,
    onSharaChunkBytesChange: (Long) -> Unit,
    onSharaVerifyChange: (Boolean) -> Unit,
    onRunSharaSelfTest: () -> Unit,
    networkMode: NetworkMode,
    onNetworkModeChange: (NetworkMode) -> Unit,
    serverRunning: Boolean,
    serverPort: Int,
    serverError: String?,
    onServerToggle: (Boolean) -> Unit,
    storageInfo: StorageInfo,
    showStorageHint: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SectionHeading(
            title = stringResource(R.string.settings_security_section),
            overline = stringResource(R.string.settings_overline_access),
        )
        SecurityCard(
            state = authState,
            onModeChange = onAuthModeChange,
            onCopyPin = onCopyPin,
            onRegeneratePin = onRegeneratePin,
            onApprove = onApprove,
            onDeny = onDeny,
            onRevokeSession = onRevokeSession,
            onRevokeAll = onRevokeAll,
        )

        SectionHeading(
            title = stringResource(R.string.settings_shara_section),
            overline = stringResource(R.string.settings_overline_engine),
        )
        SharaCard(
            state = sharaState,
            selfTestRunning = sharaSelfTestRunning,
            selfTestResult = sharaSelfTestResult,
            selfTestError = sharaSelfTestError,
            canSelfTest = canSelfTest,
            onPresetChange = onSharaPresetChange,
            onConcurrencyChange = onSharaConcurrencyChange,
            onChunkBytesChange = onSharaChunkBytesChange,
            onVerifyChange = onSharaVerifyChange,
            onRunSelfTest = onRunSharaSelfTest,
        )

        SectionHeading(
            title = stringResource(R.string.settings_network_section),
            overline = stringResource(R.string.settings_overline_connection),
        )
        NetworkSettingsCard(
            mode = networkMode,
            onModeChange = onNetworkModeChange,
            serverRunning = serverRunning,
            serverPort = serverPort,
            serverError = serverError,
            onServerToggle = onServerToggle,
        )

        SectionHeading(
            title = stringResource(R.string.settings_storage_section),
            overline = stringResource(R.string.settings_overline_storage),
        )
        StorageCard(storageInfo)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(
                    if (showStorageHint) R.string.export_storage_hint
                    else R.string.settings_storage_location,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (showStorageHint) {
                    LibreShareColors.Danger
                } else {
                    LibreShareColors.TextMuted
                },
            )
        }
    }
}

@Composable
private fun NetworkSettingsCard(
    mode: NetworkMode,
    onModeChange: (NetworkMode) -> Unit,
    serverRunning: Boolean,
    serverPort: Int,
    serverError: String?,
    onServerToggle: (Boolean) -> Unit,
) {
    SurfaceCard(contentPadding = PaddingValues(16.dp)) {
        CardHeading(
            title = stringResource(R.string.settings_network_section),
            subtitle = stringResource(R.string.settings_network_hint),
            icon = Icons.Outlined.Wifi,
            accent = LibreShareColors.Accent,
        )
        NetworkModePill(
            mode = mode,
            onModeChange = onModeChange,
            modifier = Modifier.padding(top = 14.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.server_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = LibreShareColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (serverRunning) {
                        stringResource(R.string.server_running, serverPort)
                    } else {
                        stringResource(R.string.server_stopped)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = LibreShareColors.TextMuted,
                )
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked = serverRunning, onCheckedChange = onServerToggle)
        }
        Text(
            text = stringResource(R.string.settings_server_hint),
            style = MaterialTheme.typography.labelSmall,
            color = LibreShareColors.TextMuted,
            modifier = Modifier.padding(top = 6.dp),
        )
        if (serverError != null) {
            Text(
                text = serverError,
                style = MaterialTheme.typography.bodySmall,
                color = LibreShareColors.Danger,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
