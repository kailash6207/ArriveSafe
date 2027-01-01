package com.example.myapplication

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun PlaceSearchFallback(query: String, onSearchInMaps: () -> Unit) {
    val isPinInput = LocationHelper.isCoordinateOrMapsInput(query)
    Column {
        Text(
            text = if (isPinInput) {
                "No usable pin found. Share a specific place from Maps or paste its coordinates."
            } else {
                "No matching places here. Try adding the city, or find the place in Google Maps and paste its share link here."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!isPinInput) {
            TextButton(onClick = onSearchInMaps) { Text("Search in Google Maps") }
        }
    }
}
