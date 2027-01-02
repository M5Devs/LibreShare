package com.m5devs.libreshare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.server.FileOrigin
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.server.TextMessage
import com.m5devs.libreshare.server.TextSource
import com.m5devs.libreshare.storage.StorageFormat
import com.m5devs.libreshare.transfer.ActiveTransfer
import com.m5devs.libreshare.transfer.TransferDirection
import com.m5devs.libreshare.transfer.TransferStatus
import java.util.Locale
import com.m5devs.libreshare.ui.theme.SectionHeading
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.GradientProgressBar
import com.m5devs.libreshare.ui.theme.LibreFilterChip
import com.m5devs.libreshare.ui.theme.StatusPill
import com.m5devs.libreshare.ui.theme.IconBadge
import com.m5devs.libreshare.ui.theme.SurfaceCard
import com.m5devs.libreshare.ui.theme.libreTextFieldColors

private enum class FileFilter {
    ALL,
    RECEIVED,
    SHARED,
}

@Composable
fun RoomScreen(
    transfers: List<ActiveTransfer>,
    messages: List<TextMessage>,
    files: List<SharedFile>,
    onSendText: (String) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenFile: (SharedFile) -> Unit,
    onDeleteFile: (SharedFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    var filterIndex by rememberSaveable { mutableIntStateOf(FileFilter.ALL.ordinal) }
    var pendingDelete by remember { mutableStateOf<SharedFile?>(null) }
    val filter = FileFilter.entries[filterIndex]
    val filteredFiles = files.filter { file ->
        when (filter) {
            FileFilter.ALL -> true
            FileFilter.RECEIVED -> file.origin == FileOrigin.RECEIVED
            FileFilter.SHARED -> file.origin == FileOrigin.SHARED
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { SectionHeader(stringResource(R.string.room_transfers_title)) }
            if (transfers.isEmpty()) {
                item { EmptyHint(stringResource(R.string.room_transfers_empty)) }
            } else {
                items(transfers, key = { "transfer-${it.id}" }) { transfer ->
                    TransferCard(transfer)
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                SectionHeader(stringResource(R.string.room_messages_title))
            }
            if (messages.isEmpty()) {
                item { EmptyHint(stringResource(R.string.room_messages_empty)) }
            } else {
                items(messages, key = { "message-${it.id}" }) { message ->
                    MessageCard(message, onCopyText)
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                SectionHeader(
                    title = stringResource(R.string.room_files_title),
                    trailing = pluralStringResource(R.plurals.files_count, files.size, files.size) +
                        " · " + StorageFormat.bytes(files.sumOf { it.size }),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LibreFilterChip(
                        selected = filter == FileFilter.ALL,
                        onClick = { filterIndex = FileFilter.ALL.ordinal },
                        label = { Text(stringResource(R.string.room_filter_all)) },
                    )
                    LibreFilterChip(
                        selected = filter == FileFilter.RECEIVED,
                        onClick = { filterIndex = FileFilter.RECEIVED.ordinal },
                        label = { Text(stringResource(R.string.room_filter_received)) },
                    )
                    LibreFilterChip(
                        selected = filter == FileFilter.SHARED,
                        onClick = { filterIndex = FileFilter.SHARED.ordinal },
                        label = { Text(stringResource(R.string.room_filter_shared)) },
                    )
                }
            }
            if (filteredFiles.isEmpty()) {
                item { EmptyHint(stringResource(R.string.room_files_empty)) }
            } else {
                items(filteredFiles, key = { "file-${it.id}" }) { file ->
                    FileHistoryCard(
                        file = file,
                        onOpen = { onOpenFile(file) },
                        onDelete = { pendingDelete = file },
                    )
                }
            }
        }
        MessageComposer(onSendText)
    }

    pendingDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_file_title)) },
            text = { Text(stringResource(R.string.delete_file_message, file.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDelete = null
                        onDeleteFile(file)
                    },
                ) {
                    Text(stringResource(R.string.action_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String, trailing: String? = null) {
    SectionHeading(
        title = title,
        trailing = trailing?.let {
            {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = LibreShareColors.TextSecondary,
                )
            }
        },
    )
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = LibreShareColors.TextSecondary,
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun TransferCard(transfer: ActiveTransfer) {
    val statusColor = when (transfer.status) {
        TransferStatus.ACTIVE -> MaterialTheme.colorScheme.primary
        TransferStatus.COMPLETED -> LibreShareColors.Success
        TransferStatus.FAILED -> LibreShareColors.Danger
    }
    val directionColor = if (transfer.direction == TransferDirection.INCOMING) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondary
    }
    SurfaceCard {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = transfer.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                StatusBadge(
                    text = stringResource(
                        when (transfer.direction) {
                            TransferDirection.INCOMING -> R.string.transfer_incoming
                            TransferDirection.OUTGOING -> R.string.transfer_outgoing
                        },
                    ),
                    color = directionColor,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusLabel(transfer.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = statusColor,
                )
                Text(
                    text = "${(transfer.fraction * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = LibreShareColors.TextSecondary,
                )
            }
            if (transfer.status == TransferStatus.ACTIVE) {
                GradientProgressBar(
                    progress = transfer.fraction,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            Text(
                text = stringResource(
                    R.string.transfer_metrics,
                    StorageFormat.bytes(transfer.bytesTransferred),
                    StorageFormat.bytes(transfer.totalBytes),
                    StorageFormat.bytes(transfer.speedBytesPerSec),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = LibreShareColors.TextSecondary,
                modifier = Modifier.padding(top = 6.dp),
            )
            if (transfer.status == TransferStatus.ACTIVE && transfer.etaSeconds > 0L) {
                Text(
                    text = stringResource(R.string.transfer_eta, formatDuration(transfer.etaSeconds)),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                )
            }
            val crcLabel = when {
                transfer.crcVerified -> R.string.transfer_crc_ok
                transfer.status == TransferStatus.FAILED -> R.string.transfer_crc_failed
                else -> R.string.transfer_crc_pending
            }
            Text(
                text = stringResource(crcLabel),
                style = MaterialTheme.typography.labelSmall,
                color = if (transfer.crcVerified) {
                    LibreShareColors.Success
                } else {
                    LibreShareColors.TextSecondary
                },
                modifier = Modifier.padding(top = 2.dp),
            )
            transfer.error?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.Danger,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    StatusPill(label = text, color = color)
}

@Composable
private fun MessageCard(message: TextMessage, onCopyText: (String) -> Unit) {
    SurfaceCard {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (message.source == TextSource.APP) {
                            R.string.message_source_app
                        } else {
                            R.string.message_source_browser
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            IconButton(onClick = { onCopyText(message.text) }) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.action_copy),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun FileHistoryCard(
    file: SharedFile,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    SurfaceCard {
        Row(
            modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(
                icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
                tint = LibreShareColors.Primary,
                size = 38.dp,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${StorageFormat.bytes(file.size)} · ${originLabel(file.origin)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(onClick = onOpen) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_open))
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.action_delete),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun MessageComposer(onSendText: (String) -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    SurfaceCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        contentPadding = PaddingValues(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.room_message_hint)) },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                colors = libreTextFieldColors(),
            )
            Button(
                onClick = {
                    val text = draft.trim()
                    if (text.isNotEmpty()) {
                        onSendText(text)
                        draft = ""
                    }
                },
                enabled = draft.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(stringResource(R.string.room_send))
            }
        }
    }
}

@Composable
private fun statusLabel(status: TransferStatus): String = stringResource(
    when (status) {
        TransferStatus.ACTIVE -> R.string.transfer_active
        TransferStatus.COMPLETED -> R.string.transfer_completed
        TransferStatus.FAILED -> R.string.transfer_failed
    },
)

@Composable
private fun originLabel(origin: FileOrigin): String = stringResource(
    if (origin == FileOrigin.RECEIVED) R.string.origin_received else R.string.origin_shared,
)

private fun formatDuration(seconds: Long): String {
    if (seconds <= 0L) return "0s"
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return when {
        hours > 0 -> String.format(Locale.US, "%dh %02dm", hours, minutes)
        minutes > 0 -> String.format(Locale.US, "%dm %02ds", minutes, secs)
        else -> "${secs}s"
    }
}
