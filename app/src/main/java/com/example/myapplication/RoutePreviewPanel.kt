package com.example.myapplication

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun RoutePreviewPanel(
    mode: RouteMode,
    preview: RoutePreview?,
    destinationName: String,
    onModeSelected: (RouteMode) -> Unit,
    onRetry: () -> Unit
) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(
            "To ${destinationName.ifBlank { "pinned location" }}",
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RouteMode.entries.forEach { option ->
                FilterChip(
                    selected = option == mode,
                    onClick = { onModeSelected(option) },
                    label = { Text(option.label) }
                )
            }
        }
        when (preview) {
            null -> {
                Text("Finding a route from your current location…", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            is RoutePreview.Found -> {
                val route = preview.route
                val minutes = (route.durationSeconds / 60).roundToInt().coerceAtLeast(1)
                val time = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
                Text(
                    "${LocationHelper.formatDistance(route.distanceMeters.toFloat())} · about $time",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text("Route estimate from current location · no live traffic", style = MaterialTheme.typography.bodySmall)
            }
            is RoutePreview.Unavailable -> {
                Text(preview.message, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onRetry) { Text("Retry route") }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Routing: OSRM",
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall
            )
            TextButton(onClick = { runCatching { uriHandler.openUri("https://www.openstreetmap.org/copyright") } }) {
                Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = { runCatching { uriHandler.openUri("https://www.openstreetmap.org/fixthemap") } }) {
                Text("Fix map")
            }
        }
    }
}
