package com.m5devs.libreshare.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.server.SharedFile
import com.m5devs.libreshare.storage.StorageFormat
import com.m5devs.libreshare.storage.StorageInfo
import com.m5devs.libreshare.ui.theme.IconBadge
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.StatusPill
import com.m5devs.libreshare.ui.theme.SurfaceCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeTopBar(
    onScanQr: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Color.Transparent,
        ),
        navigationIcon = {
            Row(
                modifier = Modifier.padding(start = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(LibreShareColors.Primary, LibreShareColors.Accent),
                            ),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        title = {
            Column(modifier = Modifier.padding(start = 10.dp)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.4).sp,
                    ),
                    color = LibreShareColors.TextPrimary,
                )
                Text(
                    text = stringResource(R.string.home_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = LibreShareColors.TextMuted,
                )
            }
        },
        actions = {
            TopBarAction(
                icon = Icons.Outlined.QrCode,
                contentDescription = stringResource(R.string.action_scan_qr),
                onClick = onScanQr,
            )
            TopBarAction(
                icon = Icons.Outlined.Settings,
                contentDescription = stringResource(R.string.action_open_settings),
                onClick = onOpenSettings,
            )
            Spacer(Modifier.width(10.dp))
        },
    )
}

@Composable
private fun TopBarAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(LibreShareColors.SurfaceHigh.copy(alpha = 0.82f))
                .border(1.dp, LibreShareColors.Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = LibreShareColors.TextSecondary,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

@Composable
fun HomeScreen(
    sharingActive: Boolean,
    files: List<SharedFile>,
    activeTransfers: Int,
    unreadMessages: Int,
    storageInfo: StorageInfo,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onQuickCategory: (SendCategory) -> Unit,
    onConnectPc: () -> Unit,
    onOpenRoom: () -> Unit,
    onOpenFile: (SharedFile) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeroActionCard(
                title = stringResource(R.string.home_send),
                subtitle = stringResource(R.string.home_send_subtitle),
                icon = Icons.Outlined.ArrowUpward,
                colors = listOf(LibreShareColors.SendStart, LibreShareColors.SendEnd),
                onClick = onSend,
                modifier = Modifier.weight(1f),
            )
            HeroActionCard(
                title = stringResource(R.string.home_receive),
                subtitle = stringResource(
                    if (sharingActive) R.string.home_receive_active else R.string.home_receive_subtitle,
                ),
                icon = Icons.Outlined.WifiTethering,
                colors = listOf(LibreShareColors.ReceiveStart, LibreShareColors.ReceiveEnd),
                onClick = onReceive,
                modifier = Modifier.weight(1f),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.home_quick_share),
                style = MaterialTheme.typography.titleSmall,
                color = LibreShareColors.TextSecondary,
                fontWeight = FontWeight.SemiBold,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                QuickCategory.entries.forEach { category ->
                    QuickCategoryTile(
                        category = category,
                        onClick = { onQuickCategory(category.sendCategory) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SecondaryActionCard(
                title = stringResource(R.string.home_connect_pc),
                subtitle = stringResource(R.string.home_connect_pc_subtitle),
                icon = Icons.Outlined.Devices,
                accent = LibreShareColors.Accent,
                onClick = onConnectPc,
                modifier = Modifier.weight(1f),
            )
            SecondaryActionCard(
                title = stringResource(R.string.home_room),
                subtitle = stringResource(R.string.home_room_subtitle),
                icon = Icons.AutoMirrored.Outlined.Chat,
                accent = LibreShareColors.Primary,
                badge = activeTransfers + unreadMessages,
                onClick = onOpenRoom,
                modifier = Modifier.weight(1f),
            )
        }

        RecentActivityCard(
            files = files,
            storageInfo = storageInfo,
            onOpenFile = onOpenFile,
            onOpenRoom = onOpenRoom,
        )
    }
}

@Composable
private fun HeroActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    colors: List<Color>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.975f else 1f,
        label = "hero-scale",
    )
    Box(
        modifier = modifier
            .height(174.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .shadow(14.dp, shape)
            .clip(shape)
            .background(Brush.linearGradient(colors), shape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(16.dp),
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(92.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f)),
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(27.dp),
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.4).sp,
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White.copy(alpha = 0.84f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private enum class QuickCategory(val sendCategory: SendCategory) {
    APPS(SendCategory.APPS),
    PHOTOS(SendCategory.PHOTOS),
    VIDEOS(SendCategory.VIDEOS),
    AUDIO(SendCategory.AUDIO),
    FILES(SendCategory.FILES),
}

@Composable
private fun QuickCategoryTile(
    category: QuickCategory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val send = category.sendCategory
    val color = sendCategoryColor(send)
    val icon = sendCategoryIcon(send)
    val label = stringResource(sendCategoryLabel(send))
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(color.copy(alpha = 0.16f))
                .border(1.dp, color.copy(alpha = 0.38f), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = color,
                modifier = Modifier.size(25.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            color = LibreShareColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 5.dp),
        )
    }
}

@Composable
private fun SecondaryActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: Int = 0,
) {
    SurfaceCard(
        modifier = modifier,
        onClick = onClick,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            IconBadge(icon = icon, tint = accent, size = 38.dp)
            Spacer(Modifier.weight(1f))
            if (badge > 0) {
                StatusPill(label = badge.coerceAtMost(99).toString(), color = accent)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = LibreShareColors.TextPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = LibreShareColors.TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun RecentActivityCard(
    files: List<SharedFile>,
    storageInfo: StorageInfo,
    onOpenFile: (SharedFile) -> Unit,
    onOpenRoom: () -> Unit,
) {
    SurfaceCard(contentPadding = PaddingValues(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(icon = Icons.Outlined.History, tint = LibreShareColors.Accent, size = 36.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.home_recent_title),
                style = MaterialTheme.typography.titleMedium,
                color = LibreShareColors.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = stringResource(R.string.home_open_room),
                style = MaterialTheme.typography.labelSmall,
                color = LibreShareColors.PrimaryBright,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenRoom)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            )
        }
        if (files.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconBadge(
                    icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
                    tint = LibreShareColors.TextMuted,
                    size = 44.dp,
                )
                Text(
                    text = stringResource(R.string.home_recent_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    text = stringResource(R.string.home_recent_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = LibreShareColors.TextMuted,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        } else {
            files.take(3).forEach { file ->
                RecentFileRow(file = file, onClick = { onOpenFile(file) })
            }
        }
        Spacer(Modifier.height(14.dp))
        StoragePill(storageInfo)
    }
}

@Composable
private fun RecentFileRow(file: SharedFile, onClick: () -> Unit) {
    val accent = fileAccent(file.name)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        IconBadge(
            icon = Icons.AutoMirrored.Outlined.InsertDriveFile,
            tint = accent,
            size = 34.dp,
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
                text = StorageFormat.bytes(file.size),
                style = MaterialTheme.typography.labelSmall,
                color = LibreShareColors.TextMuted,
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = LibreShareColors.TextMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun StoragePill(storageInfo: StorageInfo) {
    val text = if (storageInfo.totalBytes <= 0L) {
        stringResource(R.string.storage_unavailable)
    } else {
        stringResource(
            R.string.home_storage_summary,
            StorageFormat.bytes(storageInfo.usedBytes),
            StorageFormat.bytes(storageInfo.availableBytes),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(LibreShareColors.SurfaceHigh.copy(alpha = 0.62f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Outlined.Storage,
            contentDescription = null,
            tint = LibreShareColors.Accent,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = LibreShareColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun fileAccent(name: String): Color {
    val lower = name.lowercase()
    return when {
        lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
            lower.endsWith(".webp") || lower.endsWith(".gif") -> LibreShareColors.PhotosTile
        lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".mov") ||
            lower.endsWith(".webm") -> LibreShareColors.VideosTile
        lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".wav") ||
            lower.endsWith(".flac") -> LibreShareColors.AudioTile
        else -> LibreShareColors.FilesTile
    }
}
