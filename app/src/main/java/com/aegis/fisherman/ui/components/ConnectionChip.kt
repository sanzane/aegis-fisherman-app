package com.aegis.fisherman.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aegis.fisherman.ble.BleUuids
import com.aegis.fisherman.data.model.BleConnectionState
import com.aegis.fisherman.ui.theme.AegisColors

/**
 * Pill that surfaces the current BLE state on every screen. Tap to open a sheet with
 * the device name, signal strength, and Connect/Disconnect controls. Demo-mode toggle
 * is intentionally NOT in the sheet — it stays on the Dashboard to keep a single source
 * of truth.
 *
 * Renders with [bleStateColor] as a tinted background so the operator can read the
 * status from across a wheelhouse.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionChip(
    connectionState: BleConnectionState,
    rssi: Int?,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    connectAttempts: Int = 0,
    modifier: Modifier = Modifier
) {
    var sheetOpen by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val interactionSource = remember { MutableInteractionSource() }

    val tint = bleStateColor(connectionState)
    val label = bleStateLabel(connectionState, demoMode = false)

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(tint.copy(alpha = 0.2f))
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { sheetOpen = true }
            )
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(tint, CircleShape)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
            if (connectAttempts > 1) {
                Text(
                    text = "(#$connectAttempts)",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f)
                )
            }
        }
    }

    if (sheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { sheetOpen = false },
            sheetState = sheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Boat unit",
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White
                )
                Text(
                    text = "Looking for devices named ${BleUuids.DEVICE_NAME_PREFIX}*",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.7f)
                )

                RssiRow(rssi = rssi)

                Spacer(Modifier.height(8.dp))

                when (connectionState) {
                    BleConnectionState.CONNECTED ->
                        Button(
                            onClick = {
                                onDisconnect()
                                sheetOpen = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AegisColors.ZoneDanger.copy(alpha = 0.4f)
                            )
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = Color.White)
                            Spacer(Modifier.width(8.dp))
                            Text("Disconnect", color = Color.White)
                        }
                    else ->
                        Button(
                            onClick = { onConnect() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when (connectionState) {
                                    BleConnectionState.SCANNING,
                                    BleConnectionState.CONNECTING -> "Connecting..."
                                    BleConnectionState.FAILED -> "Retry"
                                    else -> "Connect"
                                }
                            )
                        }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun RssiRow(rssi: Int?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.SignalCellularAlt,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = "Signal",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.7f)
        )
        Text(
            text = when (rssi) {
                null -> "--"
                else -> "$rssi dBm (${rssi.signalQualityLabel()})"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White
        )
    }
}

/** Rough RSSI-to-label mapping. dBm is negative (closer to 0 = stronger). */
private fun Int.signalQualityLabel(): String = when (this) {
    in Int.MIN_VALUE..-85 -> "weak"
    in -84..-75 -> "fair"
    in -74..-60 -> "good"
    else -> "excellent"
}
