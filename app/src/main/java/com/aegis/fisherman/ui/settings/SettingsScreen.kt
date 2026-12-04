package com.aegis.fisherman.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aegis.fisherman.ui.components.GlassCard

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = viewModel()) {
    val prefs by viewModel.prefs.collectAsState()
    val current = prefs

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineMedium, color = Color.White)

        if (current == null) {
            Text("Loading preferences…", color = Color.White.copy(alpha = 0.6f))
        } else {
            HomeFishingGroundCard(
                label = current.homeFishingGroundLabel,
                lat = current.homeFishingGroundLat,
                lng = current.homeFishingGroundLng,
                onSave = viewModel::updateHomeFishingGround
            )

            CountryCodeCard(
                current = current.countryCode,
                onSave = viewModel::updateCountryCode
            )

            // Future-tense sections stay, but honest about their TODO state.
            OutlinedButton(
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                enabled = false
            ) {
                Text("Units (nautical miles toggle) — coming soon")
            }
            OutlinedButton(
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                enabled = false
            ) {
                Text("Language (Tamil / regional) — coming soon")
            }
        }
    }
}

@Composable
private fun HomeFishingGroundCard(
    label: String,
    lat: Double,
    lng: Double,
    onSave: (String, Double, Double) -> Unit
) {
    var editing by remember { mutableStateOf(false) }
    var labelField by remember { mutableStateOf(label) }
    var latField by remember { mutableStateOf(lat.toString()) }
    var lngField by remember { mutableStateOf(lng.toString()) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Home fishing ground", style = MaterialTheme.typography.titleLarge, color = Color.White)
            IconButton(onClick = { editing = !editing }) {
                Icon(
                    imageVector = if (editing) Icons.Default.Check else Icons.Default.Edit,
                    contentDescription = if (editing) "Save" else "Edit",
                    tint = Color.White.copy(alpha = 0.8f)
                )
            }
        }
        Text(
            text = "Used by SyncScreen (sync coords) and WeatherViewModel (cache key).",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.6f)
        )

        if (editing) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = labelField,
                onValueChange = { labelField = it },
                label = { Text("Label") },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row {
                OutlinedTextField(
                    value = latField,
                    onValueChange = { latField = it },
                    label = { Text("Latitude") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = lngField,
                    onValueChange = { lngField = it },
                    label = { Text("Longitude") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    val parsedLat = latField.toDoubleOrNull()
                    val parsedLng = lngField.toDoubleOrNull()
                    if (parsedLat != null && parsedLng != null && labelField.isNotBlank()) {
                        onSave(labelField.trim(), parsedLat, parsedLng)
                        editing = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Save")
            }
        } else {
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge, color = Color.White)
            Text(
                text = "%.4f, %.4f".format(lat, lng),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.7f)
            )
        }
    }
}

@Composable
private fun CountryCodeCard(current: String, onSave: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(current) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Country code", style = MaterialTheme.typography.titleLarge, color = Color.White)
            IconButton(onClick = {
                if (editing && field.isNotBlank()) {
                    onSave(field.trim())
                }
                editing = !editing
            }) {
                Icon(
                    imageVector = if (editing) Icons.Default.Check else Icons.Default.Edit,
                    contentDescription = if (editing) "Save" else "Edit",
                    tint = Color.White.copy(alpha = 0.8f)
                )
            }
        }
        Text(
            text = "Prepended to SOS numbers on the Guide tab when dialling.",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.6f)
        )
        if (editing) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                label = { Text("Country code") },
                placeholder = { Text("+91") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Spacer(Modifier.height(4.dp))
            Text(current, style = MaterialTheme.typography.bodyLarge, color = Color.White)
        }
    }
}
