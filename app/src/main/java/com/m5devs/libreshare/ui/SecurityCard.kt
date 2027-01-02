package com.m5devs.libreshare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.auth.AuthMode
import com.m5devs.libreshare.auth.AuthSnapshot
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.LibreFilterChip
import com.m5devs.libreshare.ui.theme.CardHeading
import com.m5devs.libreshare.ui.theme.SurfaceCard

@Composable
fun SecurityCard(
    state: AuthSnapshot,
    onModeChange: (AuthMode) -> Unit,
    onCopyPin: () -> Unit,
    onRegeneratePin: () -> Unit,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
    onRevokeSession: (String) -> Unit,
    onRevokeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SurfaceCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.security_title),
                icon = Icons.Outlined.Security,
            )
            Row(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AuthMode.values().forEach { mode ->
                    LibreFilterChip(
                        selected = state.mode == mode,
                        onClick = { onModeChange(mode) },
                        label = { Text(modeLabel(mode)) },
                    )
                }
            }

            when (state.mode) {
                AuthMode.PIN -> PinSection(
                    pin = state.pin,
                    onCopy = onCopyPin,
                    onRegenerate = onRegeneratePin,
                )
                AuthMode.APPROVAL -> ApprovalSection(
                    state = state,
                    onApprove = onApprove,
                    onDeny = onDeny,
                )
                AuthMode.OPEN -> Text(
                    text = stringResource(R.string.security_open_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.Danger,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            SessionsSection(
                state = state,
                onRevokeSession = onRevokeSession,
                onRevokeAll = onRevokeAll,
            )
        }
    }
}

@Composable
private fun PinSection(pin: String, onCopy: () -> Unit, onRegenerate: () -> Unit) {
    Text(
        text = stringResource(R.string.security_pin_label),
        style = MaterialTheme.typography.labelMedium,
        color = LibreShareColors.TextSecondary,
        modifier = Modifier.padding(top = 12.dp),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pin.ifEmpty { "—" },
            style = MaterialTheme.typography.headlineMedium,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 4.sp,
            color = LibreShareColors.PrimaryBright,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCopy, enabled = pin.isNotEmpty()) {
            Text(stringResource(R.string.action_copy))
        }
        TextButton(onClick = onRegenerate) {
            Text(stringResource(R.string.security_pin_regenerate))
        }
    }
    Text(
        text = stringResource(R.string.security_pin_hint),
        style = MaterialTheme.typography.bodySmall,
        color = LibreShareColors.TextSecondary,
    )
}

@Composable
private fun ApprovalSection(
    state: AuthSnapshot,
    onApprove: (String) -> Unit,
    onDeny: (String) -> Unit,
) {
    Text(
        text = stringResource(R.string.security_approval_hint),
        style = MaterialTheme.typography.bodySmall,
        color = LibreShareColors.TextSecondary,
        modifier = Modifier.padding(top = 8.dp),
    )
    Text(
        text = stringResource(R.string.security_approval_title),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(top = 12.dp),
    )
    if (state.pendingRequests.isEmpty()) {
        Text(
            text = stringResource(R.string.security_no_pending),
            style = MaterialTheme.typography.bodySmall,
            color = LibreShareColors.TextSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
    } else {
        state.pendingRequests.forEach { request ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = request.deviceLabel,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = request.clientIp,
                        style = MaterialTheme.typography.labelSmall,
                        color = LibreShareColors.TextSecondary,
                    )
                }
                TextButton(onClick = { onApprove(request.id) }) {
                    Text(stringResource(R.string.security_approve))
                }
                TextButton(onClick = { onDeny(request.id) }) {
                    Text(stringResource(R.string.security_deny))
                }
            }
        }
    }
}

@Composable
private fun SessionsSection(
    state: AuthSnapshot,
    onRevokeSession: (String) -> Unit,
    onRevokeAll: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.security_sessions_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.security_sessions_count,
                    state.sessions.size,
                    state.sessions.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = LibreShareColors.TextSecondary,
            )
        }
        TextButton(
            onClick = onRevokeAll,
            enabled = state.sessions.isNotEmpty(),
        ) {
            Text(stringResource(R.string.security_disconnect_all))
        }
    }
    if (state.sessions.isEmpty()) {
        Text(
            text = stringResource(R.string.security_no_sessions),
            style = MaterialTheme.typography.bodySmall,
            color = LibreShareColors.TextSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
    } else {
        state.sessions.forEach { session ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.clientLabel,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = session.clientIp,
                        style = MaterialTheme.typography.labelSmall,
                        color = LibreShareColors.TextSecondary,
                    )
                }
                TextButton(onClick = { onRevokeSession(session.token) }) {
                    Text(stringResource(R.string.security_disconnect))
                }
            }
        }
    }
}

@Composable
private fun modeLabel(mode: AuthMode): String = when (mode) {
    AuthMode.PIN -> stringResource(R.string.security_mode_pin)
    AuthMode.APPROVAL -> stringResource(R.string.security_mode_approval)
    AuthMode.OPEN -> stringResource(R.string.security_mode_open)
}
