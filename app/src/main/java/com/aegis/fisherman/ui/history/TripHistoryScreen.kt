package com.aegis.fisherman.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aegis.fisherman.ui.components.GlassCard
import com.aegis.fisherman.ui.components.zoneColor
import com.aegis.fisherman.data.model.ZoneStatus

@Composable
fun TripHistoryScreen(viewModel: TripHistoryViewModel = viewModel()) {
    val tripIds by viewModel.tripIds.collectAsState()
    val selectedTripId by viewModel.selectedTripId.collectAsState()
    val entries by viewModel.selectedTripEntries.collectAsState()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // When a trip is selected we lose the bottom-nav back affordance (overflow menu
        // sits in the top app bar, but the bottom nav selection highlight doesn't change).
        // Show an inline back row so users can return to the trip list with one tap.
        if (selectedTripId != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { viewModel.selectTrip(null) }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to trips",
                        tint = Color.White
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "Selected: $selectedTripId",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }
        } else {
            Text("TRIP LOG", style = MaterialTheme.typography.titleLarge, color = Color.White)
            Text(
                "On-phone record of every reading from the boat unit.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.6f)
            )
        }

        if (selectedTripId == null) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(tripIds) { tripId ->
                    GlassCard(
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.selectTrip(tripId) }
                    ) {
                        Text(
                            text = "Trip: $tripId",
                            modifier = Modifier.padding(8.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(entries) { entry ->
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        alpha = 0.15f
                    ) {
                        Column(modifier = Modifier.padding(4.dp)) {
                            Text(
                                text = "${entry.latitude}, ${entry.longitude}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White
                            )
                            Text(
                                text = entry.zone,
                                style = MaterialTheme.typography.labelLarge,
                                color = zoneColor(ZoneStatus.fromString(entry.zone))
                            )
                            Text(
                                text = "dist: ${entry.distanceToBoundaryMeters ?: "--"} m  ·  " +
                                    "speed: ${entry.speedKnots ?: "--"} kn",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f)
                            )
                        }
                    }
                }
            }
        }
    }
}
