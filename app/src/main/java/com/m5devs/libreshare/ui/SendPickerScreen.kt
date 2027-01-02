package com.m5devs.libreshare.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.apps.AppEntry
import com.m5devs.libreshare.media.MediaCategory
import com.m5devs.libreshare.media.MediaItem
import com.m5devs.libreshare.storage.StorageFormat
import com.m5devs.libreshare.ui.theme.GradientButton
import com.m5devs.libreshare.ui.theme.IconBadge
import com.m5devs.libreshare.ui.theme.LibreFilterChip
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.SurfaceCard

enum class SendCategory {
    APPS,
    PHOTOS,
    VIDEOS,
    AUDIO,
    FILES,
}

fun sendCategoryLabel(category: SendCategory): Int = when (category) {
    SendCategory.APPS -> R.string.category_apps
    SendCategory.PHOTOS -> R.string.category_photos
    SendCategory.VIDEOS -> R.string.category_videos
    SendCategory.AUDIO -> R.string.category_audio
    SendCategory.FILES -> R.string.category_files
}

fun sendCategoryIcon(category: SendCategory): ImageVector = when (category) {
    SendCategory.APPS -> Icons.Outlined.Apps
    SendCategory.PHOTOS -> Icons.Outlined.Image
    SendCategory.VIDEOS -> Icons.Outlined.Movie
    SendCategory.AUDIO -> Icons.Outlined.MusicNote
    SendCategory.FILES -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

fun sendCategoryColor(category: SendCategory): Color = when (category) {
    SendCategory.APPS -> LibreShareColors.AppsTile
    SendCategory.PHOTOS -> LibreShareColors.PhotosTile
    SendCategory.VIDEOS -> LibreShareColors.VideosTile
    SendCategory.AUDIO -> LibreShareColors.AudioTile
    SendCategory.FILES -> LibreShareColors.FilesTile
}

@Composable
fun SendPickerScreen(
    category: SendCategory,
    onCategorySelected: (SendCategory) -> Unit,
    apps: List<AppEntry>,
    appsLoading: Boolean,
    includeSystem: Boolean,
    onIncludeSystemChange: (Boolean) -> Unit,
    mediaCategory: MediaCategory,
    mediaItems: List<MediaItem>,
    mediaLoading: Boolean,
    mediaPermissionDenied: Boolean,
    onRetryMedia: () -> Unit,
    onOpenPicker: () -> Unit,
    onSendApps: (List<AppEntry>) -> Unit,
    onSendMedia: (List<MediaItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedApps by remember { mutableStateOf(emptySet<String>()) }
    var selectedMedia by remember { mutableStateOf(emptySet<Long>()) }

    val selectedCount = when (category) {
        SendCategory.APPS -> selectedApps.size
        SendCategory.PHOTOS, SendCategory.VIDEOS, SendCategory.AUDIO -> selectedMedia.size
        SendCategory.FILES -> 0
    }
    val selectedSize = when (category) {
        SendCategory.APPS -> apps.filter { it.packageName in selectedApps }.sumOf { it.apkSizeBytes }
        SendCategory.PHOTOS, SendCategory.VIDEOS, SendCategory.AUDIO ->
            mediaItems.filter { it.id in selectedMedia }.sumOf { it.sizeBytes }
        SendCategory.FILES -> 0L
    }

    Column(modifier = modifier.fillMaxSize()) {
        SurfaceCard(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SendCategory.entries.forEach { entry ->
                    LibreFilterChip(
                        selected = entry == category,
                        onClick = {
                            selectedApps = emptySet()
                            selectedMedia = emptySet()
                            onCategorySelected(entry)
                        },
                        label = { Text(stringResource(sendCategoryLabel(entry))) },
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            when (category) {
                SendCategory.APPS -> AppsScreen(
                    apps = apps,
                    loading = appsLoading,
                    includeSystem = includeSystem,
                    onIncludeSystemChange = onIncludeSystemChange,
                    selectedPackages = selectedApps,
                    onToggle = { entry ->
                        selectedApps = selectedApps.toggle(entry.packageName)
                    },
                )
                SendCategory.PHOTOS -> MediaScreen(
                    category = MediaCategory.IMAGES,
                    items = mediaItems,
                    loading = mediaLoading,
                    permissionDenied = mediaPermissionDenied,
                    onRetry = onRetryMedia,
                    onOpenPicker = onOpenPicker,
                    selectedIds = selectedMedia,
                    onToggle = { item -> selectedMedia = selectedMedia.toggle(item.id) },
                )
                SendCategory.VIDEOS -> MediaScreen(
                    category = MediaCategory.VIDEOS,
                    items = mediaItems,
                    loading = mediaLoading,
                    permissionDenied = mediaPermissionDenied,
                    onRetry = onRetryMedia,
                    onOpenPicker = onOpenPicker,
                    selectedIds = selectedMedia,
                    onToggle = { item -> selectedMedia = selectedMedia.toggle(item.id) },
                )
                SendCategory.AUDIO -> MediaScreen(
                    category = MediaCategory.AUDIO,
                    items = mediaItems,
                    loading = mediaLoading,
                    permissionDenied = mediaPermissionDenied,
                    onRetry = onRetryMedia,
                    onOpenPicker = onOpenPicker,
                    selectedIds = selectedMedia,
                    onToggle = { item -> selectedMedia = selectedMedia.toggle(item.id) },
                )
                SendCategory.FILES -> FilesPickerEmpty(onOpenPicker = onOpenPicker)
            }
        }

        if (selectedCount > 0) {
            SelectionBar(
                count = selectedCount,
                size = selectedSize,
                onSend = {
                    when (category) {
                        SendCategory.APPS -> onSendApps(apps.filter { it.packageName in selectedApps })
                        SendCategory.PHOTOS, SendCategory.VIDEOS, SendCategory.AUDIO ->
                            onSendMedia(mediaItems.filter { it.id in selectedMedia })
                        SendCategory.FILES -> Unit
                    }
                    selectedApps = emptySet()
                    selectedMedia = emptySet()
                },
            )
        }
    }
}

private fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

@Composable
private fun SelectionBar(
    count: Int,
    size: Long,
    onSend: () -> Unit,
) {
    SurfaceCard(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        brush = Brush.horizontalGradient(
            listOf(LibreShareColors.Primary, LibreShareColors.Accent),
        ),
        borderColor = Color.Transparent,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.send_selected, count),
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.send_total_size, StorageFormat.bytes(size)),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.82f),
                )
            }
            Spacer(Modifier.width(10.dp))
            Button(
                onClick = onSend,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = LibreShareColors.Primary,
                ),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = null,
                    modifier = Modifier.width(17.dp),
                )
                Text(
                    text = stringResource(R.string.send_action, count),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun FilesPickerEmpty(onOpenPicker: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        SurfaceCard(contentPadding = PaddingValues(24.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconBadge(
                    icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
                    tint = LibreShareColors.FilesTile,
                    size = 58.dp,
                )
                Text(
                    text = stringResource(R.string.send_files_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = LibreShareColors.TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 14.dp),
                )
                Text(
                    text = stringResource(R.string.send_files_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                GradientButton(
                    text = stringResource(R.string.send_files_action),
                    onClick = onOpenPicker,
                    icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
                    colors = listOf(LibreShareColors.SendStart, LibreShareColors.SendEnd),
                    modifier = Modifier.padding(top = 18.dp),
                )
            }
        }
    }
}
