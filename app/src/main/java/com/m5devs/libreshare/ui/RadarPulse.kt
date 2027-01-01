package com.m5devs.libreshare.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** Calm static ring when idle; two pulsing rings only while sharing is active. */
@Composable
fun RadarPulse(
    active: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    if (active) {
        ActiveRadar(modifier = modifier, color = color)
    } else {
        IdleRadar(modifier = modifier, color = color)
    }
}

@Composable
private fun ActiveRadar(modifier: Modifier, color: Color) {
    val transition = rememberInfiniteTransition(label = "radar-pulse")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "radar-progress",
    )
    Canvas(modifier = modifier.size(24.dp)) {
        val radius = min(size.width, size.height) / 2f
        for (offset in 0..1) {
            val phase = (progress + offset * 0.5f) % 1f
            drawCircle(
                color = color.copy(alpha = (1f - phase) * 0.28f),
                radius = radius * (0.35f + phase * 0.65f),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
        drawCircle(color = color, radius = radius * 0.16f)
    }
}

@Composable
private fun IdleRadar(modifier: Modifier, color: Color) {
    Canvas(modifier = modifier.size(24.dp)) {
        val radius = min(size.width, size.height) / 2f
        drawCircle(
            color = color.copy(alpha = 0.25f),
            radius = radius * 0.78f,
            style = Stroke(width = 1.dp.toPx()),
        )
        drawCircle(color = color, radius = radius * 0.16f)
    }
}
