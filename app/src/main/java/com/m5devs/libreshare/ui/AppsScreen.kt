package com.m5devs.libreshare.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.m5devs.libreshare.R
import com.m5devs.libreshare.apps.AppEntry
import com.m5devs.libreshare.storage.StorageFormat
import com.m5devs.libreshare.ui.theme.LibreShareColors
import com.m5devs.libreshare.ui.theme.IconBadge
import com.m5devs.libreshare.ui.theme.SurfaceCard
import com.m5devs.libreshare.ui.theme.libreTextFieldColors

@Composable
fun AppsScreen(
    apps: List<AppEntry>,
    loading: Boolean,
    includeSystem: Boolean,
    onIncludeSystemChange: (Boolean) -> Unit,
    onShare: (AppEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = apps.filter {
        query.isBlank() ||
            it.label.contains(query, ignoreCase = true) ||
            it.packageName.contains(query, ignoreCase = true)
    }

    Column(modifier = modifier.fillMaxSize()) {
        SurfaceCard(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            contentPadding = PaddingValues(14.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = libreTextFieldColors(),
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = null,
                        tint = LibreShareColors.TextSecondary,
                    )
                },
                placeholder = { Text(stringResource(R.string.apps_search_hint)) },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.apps_show_system),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LibreShareColors.TextSecondary,
                )
                Switch(checked = includeSystem, onCheckedChange = onIncludeSystemChange)
            }
            Text(
                text = pluralStringResource(R.plurals.apps_count, filtered.size, filtered.size),
                style = MaterialTheme.typography.labelSmall,
                color = LibreShareColors.TextMuted,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    color = LibreShareColors.Primary,
                    trackColor = LibreShareColors.SurfaceHigh,
                )
            }
        }

        if (!loading && filtered.isEmpty()) {
            Text(
                text = stringResource(R.string.apps_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = LibreShareColors.TextMuted,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filtered, key = { it.packageName }) { entry ->
                    AppRow(entry = entry, onShare = onShare)
                }
            }
        }
    }
}

@Composable
private fun AppRow(entry: AppEntry, onShare: (AppEntry) -> Unit) {
    val systemTag = stringResource(R.string.apps_system_tag)
    val splitTag = stringResource(R.string.apps_split_tag)
    SurfaceCard(onClick = { onShare(entry) }, contentPadding = PaddingValues(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val icon = entry.icon
            if (icon != null) {
                Image(
                    bitmap = icon.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp)),
                )
            } else {
                IconBadge(
                    icon = Icons.Outlined.Android,
                    tint = LibreShareColors.Success,
                    size = 44.dp,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = LibreShareColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(entry.packageName)
                        if (entry.versionName.isNotBlank()) append(" • ").append(entry.versionName)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LibreShareColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(StorageFormat.bytes(entry.apkSizeBytes))
                        if (entry.isSystemApp) append(" • ").append(systemTag)
                        if (entry.splitCount > 0) append(" • ").append(splitTag)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = LibreShareColors.TextMuted,
                )
                if (entry.splitCount > 0) {
                    Text(
                        text = stringResource(R.string.apps_split_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = LibreShareColors.Warning,
                    )
                }
            }
            TextButton(onClick = { onShare(entry) }) {
                Icon(
                    imageVector = Icons.Outlined.Share,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.apps_share),
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}
