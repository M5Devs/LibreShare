package com.m5devs.libreshare.ui

import android.text.format.Formatter
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.shara.SharaPreset
import com.m5devs.libreshare.shara.SharaSelfTestResult
import com.m5devs.libreshare.shara.SharaUiState
import kotlin.math.roundToInt

@Composable
fun SharaCard(
    state: SharaUiState,
    selfTestRunning: Boolean,
    selfTestResult: SharaSelfTestResult?,
    selfTestError: String?,
    canSelfTest: Boolean,
    onPresetChange: (SharaPreset) -> Unit,
    onConcurrencyChange: (Int) -> Unit,
    onChunkBytesChange: (Long) -> Unit,
    onVerifyChange: (Boolean) -> Unit,
    onRunSelfTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resolved = state.resolved
    val custom = state.preset == SharaPreset.CUSTOM
    val streams = if (custom) {
        state.customConcurrency
    } else {
        resolved?.concurrency ?: state.customConcurrency
    }
    val chunkBytes = if (custom) {
        state.customChunkBytes
    } else {
        resolved?.chunkSizeBytes ?: state.customChunkBytes
    }
    val bufferBytes = resolved?.bufferSizeBytes ?: state.customBufferBytes
    val chunkMb = (chunkBytes / MIB).coerceIn(1L, 32L).toInt()

    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.shara_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = stringResource(R.string.shara_badge),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.shara_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            Text(
                text = stringResource(
                    R.string.shara_profile,
                    state.deviceProfile.cpuCores,
                    Formatter.formatFileSize(context, state.deviceProfile.totalRamBytes),
                    stringResource(
                        if (state.deviceProfile.is64Bit) R.string.shara_64bit else R.string.shara_32bit,
                    ),
                    state.deviceProfile.apiLevel,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )

            state.error?.let { error ->
                Text(
                    text = stringResource(R.string.shara_core_error, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SharaPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = state.preset == preset,
                        onClick = { onPresetChange(preset) },
                        label = { Text(presetLabel(preset)) },
                    )
                }
            }

            Text(
                text = stringResource(
                    R.string.shara_resolved,
                    streams,
                    Formatter.formatFileSize(context, chunkBytes),
                    Formatter.formatFileSize(context, bufferBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (custom) {
                Text(
                    text = stringResource(R.string.shara_custom_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SliderRow(
                label = stringResource(R.string.shara_streams),
                value = streams.toFloat(),
                valueRange = 1f..16f,
                steps = 14,
                enabled = custom,
                valueText = stringResource(R.string.shara_stream_value, streams),
                onValueChange = { onConcurrencyChange(it.roundToInt()) },
            )
            SliderRow(
                label = stringResource(R.string.shara_chunk),
                value = chunkMb.toFloat(),
                valueRange = 1f..32f,
                steps = 30,
                enabled = custom,
                valueText = stringResource(R.string.shara_chunk_value, chunkMb),
                onValueChange = { onChunkBytesChange(it.roundToInt().toLong() * MIB) },
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.shara_verify),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = state.verifyChecksums,
                    onCheckedChange = onVerifyChange,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            Button(
                onClick = onRunSelfTest,
                enabled = canSelfTest && !selfTestRunning && state.error == null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (selfTestRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    stringResource(
                        if (selfTestRunning) R.string.shara_self_test_running else R.string.shara_self_test,
                    ),
                )
            }
            Text(
                text = stringResource(
                    if (canSelfTest) R.string.shara_self_test_hint else R.string.shara_self_test_requires_server,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )

            selfTestError?.let { error ->
                Text(
                    text = stringResource(R.string.shara_self_test_error, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }

            selfTestResult?.let { result ->
                Text(
                    text = stringResource(
                        R.string.shara_self_test_result,
                        Formatter.formatFileSize(context, result.bytesTransferred),
                        result.streams,
                        result.chunks,
                        formatDuration(result.elapsedMillis),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    text = stringResource(
                        R.string.shara_self_test_speed,
                        Formatter.formatFileSize(context, result.throughputBytesPerSec),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.shara_sha256),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Text(
                    text = result.sha256Hex,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                )
                Row(
                    modifier = Modifier.padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.shara_integrity),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(
                            if (result.integrityPass) {
                                R.string.shara_integrity_pass
                            } else {
                                R.string.shara_integrity_fail
                            },
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (result.integrityPass) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    valueText: String,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            enabled = enabled,
        )
    }
}

@Composable
private fun presetLabel(preset: SharaPreset): String = when (preset) {
    SharaPreset.AUTO -> stringResource(R.string.shara_preset_auto)
    SharaPreset.ECO -> stringResource(R.string.shara_preset_eco)
    SharaPreset.BALANCED -> stringResource(R.string.shara_preset_balanced)
    SharaPreset.TURBO -> stringResource(R.string.shara_preset_turbo)
    SharaPreset.CUSTOM -> stringResource(R.string.shara_preset_custom)
}

private fun formatDuration(millis: Long): String = when {
    millis < 1000L -> "$millis ms"
    else -> String.format(java.util.Locale.US, "%.2f s", millis / 1000.0)
}

private const val MIB = 1024L * 1024L
