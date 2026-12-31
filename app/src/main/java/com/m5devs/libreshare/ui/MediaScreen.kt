package com.m5devs.libreshare.ui

import android.text.format.DateUtils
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.media.MediaCategory
import com.m5devs.libreshare.media.MediaItem
import com.m5devs.libreshare.storage.StorageFormat

@Composable
fun MediaScreen(
    category: MediaCategory,
    items: List<MediaItem>,
    loading: Boolean,
    permissionDenied: Boolean,
    onCategorySelected: (MediaCategory) -> Unit,
    onRetry: () -> Unit,
    onOpenPicker: () -> Unit,
    onShare: (List<MediaItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedIds by remember(category) { mutableStateOf(emptySet<Long>()) }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MediaCategory.entries.forEach { entry ->
                FilterChip(
                    selected = entry == category,
                    onClick = { onCategorySelected(entry) },
                    label = { Text(mediaLabel(entry)) },
                )
            }
        }

        when {
            permissionDenied -> PermissionDeniedCard(onRetry = onRetry, onOpenPicker = onOpenPicker)
            loading -> {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                )
                Text(
                    text = stringResource(R.string.media_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            items.isEmpty() -> Text(
                text = stringResource(R.string.media_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(items, key = { it.id }) { item ->
                        val checked = item.id in selectedIds
                        MediaRow(
                            item = item,
                            checked = checked,
                            onToggle = {
                                selectedIds = if (checked) {
                                    selectedIds - item.id
                                } else {
                                    selectedIds + item.id
                                }
                            },
                        )
                        HorizontalDivider()
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (selectedIds.isEmpty()) {
                            stringResource(R.string.media_selected_none)
                        } else {
                            stringResource(R.string.media_share_selected, selectedIds.size)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.size(8.dp))
                    Button(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = {
                            onShare(items.filter { it.id in selectedIds })
                            selectedIds = emptySet()
                        },
                    ) {
                        Text(stringResource(R.string.media_share_selected, selectedIds.size))
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaRow(item: MediaItem, checked: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val date = DateUtils.formatDateTime(
        context,
        item.dateAdded * 1000L,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        leadingContent = {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = when (item.category) {
                        MediaCategory.IMAGES -> Icons.Outlined.Image
                        MediaCategory.VIDEOS -> Icons.Outlined.Movie
                        MediaCategory.AUDIO -> Icons.Outlined.MusicNote
                    },
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
        headlineContent = {
            Text(
                text = item.displayName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = {
            Text(
                text = stringResource(
                    R.string.media_item_meta,
                    StorageFormat.bytes(item.sizeBytes),
                    date,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
        },
    )
}

@Composable
private fun PermissionDeniedCard(onRetry: () -> Unit, onOpenPicker: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.media_permission_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = stringResource(R.string.media_permission_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                modifier = Modifier.padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onRetry) {
                    Text(stringResource(R.string.media_retry))
                }
                OutlinedButton(onClick = onOpenPicker) {
                    Text(stringResource(R.string.media_open_picker))
                }
            }
        }
    }
}

@Composable
private fun mediaLabel(category: MediaCategory): String = when (category) {
    MediaCategory.IMAGES -> stringResource(R.string.media_images)
    MediaCategory.VIDEOS -> stringResource(R.string.media_videos)
    MediaCategory.AUDIO -> stringResource(R.string.media_audio)
}
