package com.aegis.fisherman.ui.dashboard

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.model.BleConnectionState
import com.aegis.fisherman.data.model.ZoneStatus
import com.aegis.fisherman.ui.components.CompassRose
import com.aegis.fisherman.ui.components.GlassCard
import com.aegis.fisherman.ui.components.SpeedometerGauge
import com.aegis.fisherman.ui.components.StatTile
import com.aegis.fisherman.ui.components.TideWidget
import com.aegis.fisherman.ui.components.ZoneStatusBanner
import com.aegis.fisherman.ui.components.formatRelativeOrAbsolute

@Composable
fun DashboardScreen(viewModel: DashboardViewModel = viewModel()) {
    val connectionState by viewModel.connectionState.collectAsState()
    val position by viewModel.latestPosition.collectAsState()
    val derivedHeading by viewModel.derivedHeading.collectAsState()
    val demoMode by viewModel.demoMode.collectAsState()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    // Bind the HapticFeedback handle to the ViewModel while this screen is on screen. The
    // ViewModel owns the zone-change side-effect (and cancels it in onCleared / bind(null)),
    // so any delayed haptic from a DANGER transition is dropped if we navigate away or the
    // process tears down — the previous LaunchedEffect path crashed because the haptic ran
    // on a leaked MainScope() after the Compose hierarchy was already detached.
    DisposableEffect(haptic) {
        viewModel.bind(haptic)
        onDispose { viewModel.bind(null) }
    }

    // Permission flow: when the Dashboard mounts, if the user has already granted the
    // BLE permissions (e.g. on a relaunch) we kick off the scan immediately. If they
    // haven't, we auto-launch the permission request on first mount — otherwise the
    // operator would have to discover the "Connect" button to see any data at all,
    // which was the symptom before this fix.
    var permissionsGranted by remember { mutableStateOf(areBlePermissionsGranted(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        permissionsGranted = granted
        if (granted) viewModel.connectToBoatUnit()
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (permissionsGranted) {
            viewModel.connectToBoatUnit()
        } else {
            permissionLauncher.launch(requiredBlePermissions())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("DASHBOARD", style = MaterialTheme.typography.titleLarge, color = Color.White)
            // Demo-mode toggle stays on the Dashboard as the single source of truth.
            // The global connection chip (Sprint 3) handles BLE state, not demo state.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("DEMO", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.5f))
                Switch(
                    checked = demoMode,
                    onCheckedChange = { viewModel.toggleDemoMode(it) },
                    modifier = Modifier.scale(0.7f)
                )
            }
        }

        // Zone banner: show the real zone if we have a position, otherwise distinguish
        // "haven't heard from the boat yet" (UNCONNECTED / CONNECTING) from "connected but
        // no data yet" — otherwise the operator sees "NO SIGNAL FROM BOAT UNIT" even when
        // the BLE link is up, which is misleading. We use UNKNOWN for the truly idle case
        // and a small banner below it to clarify when the connection is live.
        //
        // When we DO have a position but the parser couldn't recover the zone field (the
        // BLE firmware truncates the JSON at 64 bytes so the zone is often missing), we
        // override the banner label so the user doesn't see the red "NO SIGNAL" message
        // for what is actually a successful but partial packet.
        val zone = position?.zone ?: ZoneStatus.UNKNOWN
        val awaitingFirstPacket = position == null && (
            connectionState == com.aegis.fisherman.data.model.BleConnectionState.CONNECTED ||
            connectionState == com.aegis.fisherman.data.model.BleConnectionState.CONNECTING
        )
        val bannerLabelOverride: String? = when {
            position != null && zone == ZoneStatus.UNKNOWN -> "POSITION RECEIVED — ZONE PENDING"
            else -> null
        }
        ZoneStatusBanner(zone = zone, overrideLabel = bannerLabelOverride)

        if (position == null) {
            Text(
                text = when {
                    awaitingFirstPacket -> "Connected to boat unit — awaiting first packet…"
                    connectionState == com.aegis.fisherman.data.model.BleConnectionState.SCANNING ->
                        "Scanning for AEGIS-BOAT-* on Bluetooth…"
                    connectionState == com.aegis.fisherman.data.model.BleConnectionState.FAILED ->
                        "BLE link failed — check boat unit is powered on and in range"
                    else -> "Not connected to boat unit"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 4.dp)
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            SpeedometerGauge(
                speedKnots = position?.speedKnots,
                modifier = Modifier.weight(1.2f)
            )
            CompassRose(
                heading = derivedHeading,
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            StatTile(
                label = "Boundary Dist",
                value = position?.distanceToBoundaryMeters?.let { formatDistance(it) } ?: "--",
                icon = Icons.Default.LocationOn,
                modifier = Modifier.weight(1f)
            )
            // TideRepository is wired but currently returns null (stub). The widget renders
            // an empty-state cleanly until a real marine provider is added.
            TideWidget(
                snapshot = AegisServices.tideRepository.snapshot.collectAsState().value,
                modifier = Modifier.weight(1f)
            )
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Update,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.6f),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "LAST UPDATE",
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.6f)
                )
            }
            Text(
                text = formatRelativeOrAbsolute(position?.timestampEpochSec),
                style = MaterialTheme.typography.headlineMedium,
                color = if (position == null) Color.White.copy(alpha = 0.5f) else Color.White
            )
        }

        // Connection CTA card stays on the Dashboard — the global chip is an indicator, not
        // a place for destructive actions. The actual scan is started on first mount via
        // LaunchedEffect (see top of the composable), so this card is a status indicator +
        // a manual retry / disconnect control only.
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            alpha = 0.1f
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = connectionStatusLabel(connectionState),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White
                )

                when (connectionState) {
                    BleConnectionState.DISCONNECTED, BleConnectionState.FAILED ->
                        Button(
                            onClick = {
                                // If we lost permissions while disconnected (rare), re-request.
                                if (areBlePermissionsGranted(context)) {
                                    viewModel.connectToBoatUnit()
                                } else {
                                    permissionLauncher.launch(requiredBlePermissions())
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                containerColor = Color.White.copy(alpha = 0.2f),
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("CONNECT TO BOAT UNIT")
                        }
                    BleConnectionState.SCANNING, BleConnectionState.CONNECTING ->
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = com.aegis.fisherman.ui.theme.AegisColors.ZoneSafe,
                            trackColor = Color.White.copy(alpha = 0.1f)
                        )
                    BleConnectionState.CONNECTED ->
                        OutlinedButton(
                            onClick = { viewModel.disconnectFromBoatUnit() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.3f))
                        ) {
                            Text("DISCONNECT", color = Color.White)
                        }
                }
            }
        }
    }
}

private fun connectionStatusLabel(state: BleConnectionState) = when (state) {
    BleConnectionState.DISCONNECTED -> "Not connected to boat unit"
    BleConnectionState.SCANNING -> "Searching for boat unit..."
    BleConnectionState.CONNECTING -> "Connecting..."
    BleConnectionState.CONNECTED -> "Connected to boat unit"
    BleConnectionState.FAILED -> "Couldn't connect - check the boat unit is powered on and in range"
}

private fun formatDistance(meters: Double): String =
    if (meters >= 1000) "%.2f km".format(meters / 1000) else "%.0f m".format(meters)

private fun requiredBlePermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }

private fun areBlePermissionsGranted(context: android.content.Context): Boolean {
    val perms = requiredBlePermissions()
    return perms.all { perm ->
        ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }
}