package com.aegis.fisherman.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.tooling.preview.Preview
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.ui.components.formatRelativeOrAbsolute
import com.aegis.fisherman.ui.theme.AegisColors
import com.aegis.fisherman.ui.theme.AegisTheme

@Composable
fun SyncScreen(viewModel: SyncViewModel = viewModel()) {
    val state by viewModel.state.collectAsState()

    // "Last synced" is now read from the actual weather cache timestamp for the user's
    // configured home fishing ground, instead of the previous hard-coded "Just now"/"IDLE".
    val prefs by AegisServices.userPreferencesRepository.flow.collectAsState(
        initial = com.aegis.fisherman.data.preferences.UserPrefs(
            homeFishingGroundLabel = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_HOME_LABEL,
            homeFishingGroundLat = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_HOME_LAT,
            homeFishingGroundLng = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_HOME_LNG,
            countryCode = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_COUNTRY_CODE
        )
    )
    val cachedWeather by AegisServices.weatherRepository.observeCached(prefs.homeFishingGroundLabel)
        .collectAsState(initial = null)

    SyncScreenContent(
        state = state,
        lastSyncedEpochSec = cachedWeather?.fetchedAtEpochSec,
        onSyncClick = { viewModel.runSync() }
    )
}

@Composable
fun SyncScreenContent(
    state: SyncUiState,
    lastSyncedEpochSec: Long?,
    onSyncClick: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        item {
            HeaderSection()
        }

        item {
            MainSyncCard(
                state = state,
                lastSyncedEpochSec = lastSyncedEpochSec,
                onSyncClick = onSyncClick
            )
        }

        item {
            Text(
                text = "OFFLINE DATA PACKS",
                style = MaterialTheme.typography.labelLarge,
                color = AegisColors.Foam.copy(alpha = 0.6f)
            )
        }

        items(syncItems) { item ->
            SyncItemRow(item = item, globalState = state)
        }

        item {
            Spacer(modifier = Modifier.height(8.dp))
            InfoNote()
        }
    }
}

@Preview(showBackground = true)
@Composable
fun SyncScreenPreview() {
    AegisTheme {
        SyncScreenContent(
            state = SyncUiState.IDLE,
            lastSyncedEpochSec = null,
            onSyncClick = {}
        )
    }
}

@Composable
private fun HeaderSection() {
    Column {
        Text(
            text = "Before You Sail",
            style = MaterialTheme.typography.headlineMedium,
            color = AegisColors.Foam
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Download everything you need for zero-connectivity operation at sea.",
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Normal,
                lineHeight = 20.sp
            ),
            color = AegisColors.Foam.copy(alpha = 0.7f)
        )
    }
}

@Composable
private fun MainSyncCard(state: SyncUiState, lastSyncedEpochSec: Long?, onSyncClick: () -> Unit) {
    val isRunning = state == SyncUiState.RUNNING

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, AegisColors.GlassBorder, RoundedCornerShape(24.dp)),
        colors = CardDefaults.cardColors(containerColor = AegisColors.GlassWhite),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(80.dp),
                        color = AegisColors.ZoneSafe,
                        strokeWidth = 2.dp
                    )
                }
                
                Icon(
                    imageVector = if (state == SyncUiState.SUCCESS) Icons.Default.CheckCircle else Icons.Outlined.CloudDownload,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = if (state == SyncUiState.SUCCESS) AegisColors.ZoneSafe else AegisColors.Foam
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = when (state) {
                    SyncUiState.IDLE -> "Ready to Sync"
                    SyncUiState.RUNNING -> "Syncing Data..."
                    SyncUiState.SUCCESS -> "All Data Current"
                    SyncUiState.FAILED -> "Sync Failed"
                },
                style = MaterialTheme.typography.titleLarge,
                color = AegisColors.Foam
            )

            Text(
                text = "Last synced: " + formatRelativeOrAbsolute(lastSyncedEpochSec),
                style = MaterialTheme.typography.bodyMedium,
                color = AegisColors.Foam.copy(alpha = 0.6f)
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = onSyncClick,
                enabled = !isRunning,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AegisColors.ZoneSafe,
                    contentColor = AegisColors.DeepOcean
                ),
                shape = RoundedCornerShape(16.dp)
            ) {
                if (isRunning) {
                    Text("WORKING...", style = MaterialTheme.typography.labelLarge)
                } else {
                    Icon(Icons.Default.Sync, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("START SYNC", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun SyncItemRow(item: SyncItem, globalState: SyncUiState) {
    val isSyncing = globalState == SyncUiState.RUNNING
    
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AegisColors.GlassWhite.copy(alpha = 0.1f))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = item.icon,
            contentDescription = null,
            tint = AegisColors.Foam.copy(alpha = 0.8f),
            modifier = Modifier.size(24.dp)
        )
        
        Spacer(modifier = Modifier.width(16.dp))
        
        Column(modifier = Modifier.weight(1.0f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = AegisColors.Foam
            )
            Text(
                text = item.description,
                style = MaterialTheme.typography.labelMedium,
                color = AegisColors.Foam.copy(alpha = 0.5f)
            )
        }

        if (isSyncing) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = AegisColors.ZoneSafe
            )
        } else if (globalState == SyncUiState.SUCCESS) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = "Synced",
                tint = AegisColors.ZoneSafe.copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun InfoNote() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.2f))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = AegisColors.ZoneWarning,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "Map tiles and guides are currently simulated. Weather sync is fully operational.",
            style = MaterialTheme.typography.labelMedium,
            color = AegisColors.Foam.copy(alpha = 0.6f),
            textAlign = TextAlign.Start
        )
    }
}

data class SyncItem(
    val title: String,
    val description: String,
    val icon: ImageVector
)

val syncItems = listOf(
    SyncItem("Weather Forecast", "Open-Meteo high-res marine data", Icons.Outlined.WbSunny),
    SyncItem("Map Tile Pack", "Offline bathymetry & chart tiles", Icons.Outlined.Map),
    SyncItem("Reference Guide", "Fish species & restricted zones", Icons.AutoMirrored.Outlined.MenuBook)
)
