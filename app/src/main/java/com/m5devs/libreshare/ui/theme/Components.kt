package com.m5devs.libreshare.ui.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.network.NetworkMode

/** Rounded 18 dp surface with the hairline border and raised slate fill. */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    containerColor: Color = LibreShareColors.Surface,
    borderColor: Color = LibreShareColors.Border,
    brush: Brush? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val background = if (brush != null) {
        Modifier.background(brush = brush, shape = shape)
    } else {
        Modifier.background(color = containerColor, shape = shape)
    }
    val base = modifier
        .fillMaxWidth()
        .clip(shape)
        .then(background)
        .border(1.dp, borderColor, shape)
    val interactive = if (onClick != null) {
        base.clickable(role = Role.Button, onClick = onClick)
    } else {
        base
    }
    Column(
        modifier = interactive.padding(contentPadding),
        content = content,
    )
}

@Composable
fun IconBadge(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = LibreShareColors.Primary,
    size: Dp = 40.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.3f))
            .background(tint.copy(alpha = 0.15f))
            .border(1.dp, tint.copy(alpha = 0.32f), RoundedCornerShape(size * 0.3f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

@Composable
fun StatusPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = color.copy(alpha = 0.15f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
            }
            Text(
                text = label,
                color = color,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun CardHeading(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accent: Color = LibreShareColors.Primary,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            IconBadge(icon = icon, tint = accent)
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = LibreShareColors.TextPrimary,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
fun SectionHeading(
    title: String,
    modifier: Modifier = Modifier,
    overline: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (overline != null) {
            Text(
                text = overline.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = MaterialTheme.typography.labelSmall.letterSpacing,
                color = LibreShareColors.PrimaryBright,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = LibreShareColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) trailing()
        }
    }
}

/** Violet-to-cyan progress bar matching the Flutter accent gradient. */
@Composable
fun GradientProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    low: Boolean = false,
) {
    Canvas(modifier = modifier.fillMaxWidth().height(8.dp)) {
        val radius = size.height / 2f
        drawRoundRect(
            color = LibreShareColors.SurfaceHigh,
            cornerRadius = CornerRadius(radius, radius),
        )
        val fraction = progress.coerceIn(0f, 1f)
        if (fraction > 0f) {
            val colors = if (low) {
                listOf(LibreShareColors.Warning, LibreShareColors.Danger)
            } else {
                listOf(LibreShareColors.Primary, LibreShareColors.Accent)
            }
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = colors,
                    startX = 0f,
                    endX = size.width,
                ),
                size = Size(width = size.width * fraction, height = size.height),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}

/** Pill-shaped chip with the violet selected state used throughout the old app. */
@Composable
fun LibreFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier,
        enabled = enabled,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = LibreShareColors.SurfaceHigh.copy(alpha = 0.65f),
            labelColor = LibreShareColors.TextSecondary,
            selectedContainerColor = LibreShareColors.Primary.copy(alpha = 0.18f),
            selectedLabelColor = LibreShareColors.PrimaryBright,
        ),
    )
}

/** Small tinted icon tile used beside list rows and hero actions. */
@Composable
fun GradientDot(color: Color, size: Dp = 8.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(SolidColor(color)),
    )
}

/** Bold gradient button with a subtle press scale. */
@Composable
fun GradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: List<Color> = listOf(LibreShareColors.Primary, LibreShareColors.Accent),
    icon: ImageVector? = null,
    contentColor: Color = Color.White,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.97f else 1f,
        label = "gradient-button-scale",
    )
    val fill = if (enabled) colors else listOf(LibreShareColors.SurfaceHigh, LibreShareColors.SurfaceHigh)
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(fill), RoundedCornerShape(18.dp))
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) contentColor else LibreShareColors.TextMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            color = if (enabled) contentColor else LibreShareColors.TextMuted,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Two-segment Wi-Fi Direct / LAN control used on Receive and Settings. */
@Composable
fun NetworkModePill(
    mode: NetworkMode,
    onModeChange: (NetworkMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(LibreShareColors.SurfaceHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        NetworkModeSegment(
            selected = mode == NetworkMode.WIFI_DIRECT,
            label = stringResource(R.string.mode_wifi_direct),
            icon = Icons.Outlined.Wifi,
            modifier = Modifier.weight(1f),
            onClick = { onModeChange(NetworkMode.WIFI_DIRECT) },
        )
        NetworkModeSegment(
            selected = mode == NetworkMode.LAN,
            label = stringResource(R.string.mode_lan),
            icon = Icons.Outlined.Lan,
            modifier = Modifier.weight(1f),
            onClick = { onModeChange(NetworkMode.LAN) },
        )
    }
}

@Composable
private fun NetworkModeSegment(
    selected: Boolean,
    label: String,
    icon: ImageVector,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val fill = if (selected) {
        Modifier.background(
            Brush.linearGradient(listOf(LibreShareColors.Primary, LibreShareColors.Accent)),
            CircleShape,
        )
    } else {
        Modifier
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .then(fill)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) Color.White else LibreShareColors.TextMuted,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = if (selected) Color.White else LibreShareColors.TextSecondary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Filled 14 dp field with the old theme's transparent resting border. */
@Composable
fun libreTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedContainerColor = LibreShareColors.SurfaceHigh,
    unfocusedContainerColor = LibreShareColors.SurfaceHigh,
    focusedBorderColor = LibreShareColors.Primary,
    unfocusedBorderColor = Color.Transparent,
    cursorColor = LibreShareColors.Primary,
    focusedTextColor = LibreShareColors.TextPrimary,
    unfocusedTextColor = LibreShareColors.TextPrimary,
    focusedLabelColor = LibreShareColors.PrimaryBright,
    unfocusedLabelColor = LibreShareColors.TextMuted,
    focusedPlaceholderColor = LibreShareColors.TextMuted,
    unfocusedPlaceholderColor = LibreShareColors.TextMuted,
)
