package com.m5devs.libreshare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.storage.StorageFormat
import com.m5devs.libreshare.storage.StorageInfo
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.GradientProgressBar
import com.m5devs.libreshare.ui.theme.CardHeading
import com.m5devs.libreshare.ui.theme.SurfaceCard

@Composable
fun StorageCard(info: StorageInfo, modifier: Modifier = Modifier) {
    SurfaceCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            CardHeading(
                title = stringResource(R.string.storage_title),
                icon = Icons.Outlined.Storage,
                accent = LibreShareColors.Accent,
            )
            if (info.totalBytes <= 0L) {
                Text(
                    text = stringResource(R.string.storage_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextMuted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            } else {
                GradientProgressBar(
                    progress = info.usedFraction,
                    low = info.usedFraction > 0.9f,
                    modifier = Modifier.padding(top = 14.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            R.string.storage_summary,
                            StorageFormat.bytes(info.usedBytes),
                            StorageFormat.bytes(info.totalBytes),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LibreShareColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(
                            R.string.storage_available,
                            StorageFormat.bytes(info.availableBytes),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = LibreShareColors.TextSecondary,
                    )
                }
            }
        }
    }
}
