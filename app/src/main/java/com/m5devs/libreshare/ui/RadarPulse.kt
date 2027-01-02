package com.m5devs.libreshare.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.ui.theme.LibreShareColors
import kotlin.math.min

/**
 * Radar from lib/features/common/radar_widget.dart @ 1344484: three expanding
 * violet rings around a violet-to-cyan orb with primary/cyan glow.
 */
@Composable
fun RadarPulse(
    active: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LibreShareColors.Primary,
    size: Dp = 96.dp,
) {
    val transition = rememberInfiniteTransition(label = "radar-pulse")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "radar-progress",
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val diameter = min(this.size.width, this.size.height)
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val unit = diameter / 260f
            val stroke = (1.6f * unit).coerceAtLeast(1f)

            // Old widget's (baseRadius, ringStart, ringEnd) triples.
            val rings = listOf(
                Triple(45f, 0f, 0.7f),
                Triple(75f, 0.15f, 0.85f),
                Triple(105f, 0.3f, 1f),
            )
            rings.forEach { (base, start, end) ->
                val local = ((progress - start) / (end - start)).coerceIn(0f, 1f)
                val opacity = (1f - local) * if (active) 0.55f else 0.30f
                val radius = (base + local * 55f) * unit
                if (radius > 0f && opacity > 0f) {
                    drawCircle(
                        color = color.copy(alpha = opacity),
                        radius = radius,
                        center = center,
                        style = Stroke(width = stroke),
                    )
                }
            }

            val coreRadius = 86f * unit * 0.5f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(LibreShareColors.GlowPrimary, Color.Transparent),
                    center = center,
                    radius = coreRadius * 2.2f,
                ),
                radius = coreRadius * 2.2f,
                center = center,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(LibreShareColors.GlowAccent, Color.Transparent),
                    center = center,
                    radius = coreRadius * 1.6f,
                ),
                radius = coreRadius * 1.6f,
                center = center,
            )
        }

        Box(
            modifier = Modifier
                .size(size * 0.33f)
                .shadow(12.dp, CircleShape)
                .clip(CircleShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(color, LibreShareColors.Accent),
                    ),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Outlined.WifiTethering,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.16f),
            )
        }
    }
}
