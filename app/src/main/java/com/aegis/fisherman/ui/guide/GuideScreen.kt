package com.aegis.fisherman.ui.guide

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.NearbyError
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SetMeal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Water
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.model.EmergencyContact
import com.aegis.fisherman.data.model.FishSpecies
import com.aegis.fisherman.data.model.RestrictedZone
import com.aegis.fisherman.ml.FishClassifier
import com.aegis.fisherman.ml.FishImageDecoder
import com.aegis.fisherman.ml.PredictionStatus
import com.aegis.fisherman.ui.components.GlassCard
import com.aegis.fisherman.ui.theme.AegisColors
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun GuideScreen(viewModel: GuideViewModel = viewModel()) {
    val fishSpecies by viewModel.fishSpecies.collectAsState()
    val restrictedZones by viewModel.restrictedZones.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val identificationState by viewModel.identificationState.collectAsState()
    var selectedTab by remember { mutableIntStateOf(0) }

    val context = LocalContext.current
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCaptureFile
        val uri = pendingCaptureUri
        pendingCaptureFile = null
        pendingCaptureUri = null
        if (success && uri != null) {
            viewModel.identifyFishFromUri(uri, tempFileToDelete = file)
        } else {
            file?.let { runCatching { it.delete() } }
        }
    }

    val pickVisualMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.identifyFishFromUri(uri)
        }
    }

    val onCameraClick: () -> Unit = {
        try {
            val file = FishImageDecoder.createTempCaptureFile(context)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            pendingCaptureFile = file
            pendingCaptureUri = uri
            takePictureLauncher.launch(uri)
        } catch (_: ActivityNotFoundException) {
            pendingCaptureFile?.let { runCatching { it.delete() } }
            pendingCaptureFile = null
            pendingCaptureUri = null
            viewModel.reportIdentificationError("No camera app available on this device.")
        } catch (e: Exception) {
            pendingCaptureFile?.let { runCatching { it.delete() } }
            pendingCaptureFile = null
            pendingCaptureUri = null
            viewModel.reportIdentificationError(
                e.localizedMessage ?: "Unable to start camera."
            )
        }
    }

    val onGalleryClick: () -> Unit = {
        try {
            pickVisualMediaLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        } catch (e: Exception) {
            viewModel.reportIdentificationError(
                e.localizedMessage ?: "Unable to open photo picker."
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            contentColor = Color.White,
            indicator = { tabPositions ->
                TabRowDefaults.SecondaryIndicator(
                    Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                    color = AegisColors.ZoneSafe
                )
            }
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Species") },
                icon = { Icon(Icons.Default.SetMeal, contentDescription = null) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Zones") },
                icon = { Icon(Icons.Default.NearbyError, contentDescription = null) }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("SOS") },
                icon = { Icon(Icons.Default.MedicalServices, contentDescription = null) }
            )
        }

        if (selectedTab < 2) {
            SearchBar(
                query = searchQuery,
                onQueryChange = viewModel::onSearchQueryChanged,
                modifier = Modifier.padding(16.dp)
            )
        }

        when (selectedTab) {
            0 -> FishSpeciesList(
                species = fishSpecies,
                identificationState = identificationState,
                onCameraClick = onCameraClick,
                onGalleryClick = onGalleryClick,
                onClearIdentification = viewModel::clearIdentification
            )
            1 -> RestrictedZonesList(restrictedZones)
            2 -> EmergencyList()
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = { Text("Search by name...", color = Color.White.copy(alpha = 0.5f)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = Color.White.copy(alpha = 0.7f)) },
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            focusedBorderColor = AegisColors.ZoneSafe,
            unfocusedBorderColor = Color.White.copy(alpha = 0.3f),
            cursorColor = AegisColors.ZoneSafe
        ),
        shape = MaterialTheme.shapes.medium
    )
}

@Composable
private fun FishSpeciesList(
    species: List<FishSpecies>,
    identificationState: FishIdentificationState,
    onCameraClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onClearIdentification: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "identify_catch_card") {
            IdentifyCatchCard(
                state = identificationState,
                onCameraClick = onCameraClick,
                onGalleryClick = onGalleryClick,
                onClear = onClearIdentification
            )
        }

        items(species, key = { it.id }) { fish ->
            val cardGlow = if (fish.isRestrictedOrBanned) AegisColors.ZoneDanger else Color.Transparent

            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                glowColor = cardGlow
            ) {
                // Local Name as primary headline for fishermen
                Text(
                    text = fish.localName ?: fish.commonName,
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold),
                    color = if (fish.isRestrictedOrBanned) AegisColors.ZoneDanger else Color.White
                )

                if (fish.localName != null) {
                    Text(
                        text = fish.commonName,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.7f)
                    )
                }

                Text(
                    text = fish.scientificName,
                    style = MaterialTheme.typography.bodySmall,
                    fontStyle = FontStyle.Italic,
                    color = Color.White.copy(alpha = 0.5f)
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), thickness = 0.5.dp, color = Color.White.copy(alpha = 0.1f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Water, contentDescription = null, tint = AegisColors.ZoneSafe, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("DEPTH", style = MaterialTheme.typography.labelSmall, color = AegisColors.ZoneSafe)
                        }
                        Text(fish.typicalDepthRangeM, style = MaterialTheme.typography.bodyLarge, color = Color.White)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = AegisColors.ZoneSafe, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("SEASON", style = MaterialTheme.typography.labelSmall, color = AegisColors.ZoneSafe)
                        }
                        Text(fish.season, style = MaterialTheme.typography.bodyLarge, color = Color.White)
                    }
                }

                if (fish.isRestrictedOrBanned) {
                    Surface(
                        color = AegisColors.ZoneDanger.copy(alpha = 0.15f),
                        shape = MaterialTheme.shapes.small,
                        border = androidx.compose.foundation.BorderStroke(1.dp, AegisColors.ZoneDanger.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = AegisColors.ZoneDanger, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(
                                "PROHIBITED / PROTECTED SPECIES",
                                color = AegisColors.ZoneDanger,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                fish.notes?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.8f),
                        lineHeight = 20.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun IdentifyCatchCard(
    state: FishIdentificationState,
    onCameraClick: () -> Unit,
    onGalleryClick: () -> Unit,
    onClear: () -> Unit
) {
    val glowColor = when (state) {
        is FishIdentificationState.Success -> when (state.outcome.classification.status) {
            PredictionStatus.REJECTED_NON_FISH -> AegisColors.ZoneDanger
            PredictionStatus.UNCERTAIN -> AegisColors.ZoneWarning
            PredictionStatus.ACCEPTED_FISH ->
                if (state.outcome.matchedSpecies?.isRestrictedOrBanned == true) {
                    AegisColors.ZoneDanger
                } else {
                    AegisColors.ZoneSafe
                }
        }
        is FishIdentificationState.Error -> AegisColors.ZoneDanger
        else -> Color.Transparent
    }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        glowColor = glowColor
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PhotoCamera,
                    contentDescription = null,
                    tint = AegisColors.ZoneSafe,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "IDENTIFY CATCH (OFFLINE)",
                    style = MaterialTheme.typography.labelLarge,
                    color = AegisColors.ZoneSafe
                )
            }

            if (state != FishIdentificationState.Idle && state != FishIdentificationState.Analyzing) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear result",
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onCameraClick,
                enabled = state != FishIdentificationState.Analyzing,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AegisColors.ZoneSafe,
                    contentColor = AegisColors.DeepOcean
                ),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Camera", style = MaterialTheme.typography.labelLarge)
            }

            OutlinedButton(
                onClick = onGalleryClick,
                enabled = state != FishIdentificationState.Analyzing,
                modifier = Modifier.weight(1f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Gallery", color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
        }

        when (state) {
            FishIdentificationState.Idle -> {
                Text(
                    text = "Take a photo or choose one from your gallery to identify species offline.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.7f)
                )
            }

            FishIdentificationState.Analyzing -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = AegisColors.ZoneSafe,
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = "Analyzing photo offline…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }

            is FishIdentificationState.Error -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = AegisColors.ZoneDanger)
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AegisColors.ZoneDanger
                    )
                }
            }

            is FishIdentificationState.Success -> {
                val result = state.outcome.classification
                val matched = state.outcome.matchedSpecies
                val imageBitmap = remember(state.previewBitmap) { state.previewBitmap.asImageBitmap() }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = "Captured fish",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(84.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        when (result.status) {
                            PredictionStatus.REJECTED_NON_FISH -> {
                                Text(
                                    text = FishClassifier.NOT_A_FISH_TITLE,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = AegisColors.ZoneDanger,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = FishClassifier.NOT_A_FISH_MESSAGE,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }

                            PredictionStatus.UNCERTAIN -> {
                                Text(
                                    text = FishClassifier.UNCERTAIN_TITLE,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = AegisColors.ZoneWarning,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = FishClassifier.UNCERTAIN_MESSAGE,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }

                            PredictionStatus.ACCEPTED_FISH -> {
                                Text(
                                    text = state.outcome.englishName ?: result.displayLabel,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (matched?.isRestrictedOrBanned == true) {
                                        AegisColors.ZoneDanger
                                    } else {
                                        AegisColors.ZoneSafe
                                    },
                                    fontWeight = FontWeight.ExtraBold
                                )
                                result.confidence?.let { conf ->
                                    Text(
                                        text = "Confidence: ${(conf * 100).toInt()}%",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White.copy(alpha = 0.85f)
                                    )
                                }
                            }
                        }
                    }
                }

                if (result.status == PredictionStatus.ACCEPTED_FISH) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 2.dp),
                        thickness = 0.5.dp,
                        color = Color.White.copy(alpha = 0.12f)
                    )
                    Text(
                        text = "Tamil Name: ${state.outcome.tamilName ?: "Not available in local catalogue"}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "English Name: ${state.outcome.englishName ?: result.displayLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                    matched?.let { speciesInfo ->
                        Text(
                            text = "${speciesInfo.scientificName} • ${speciesInfo.typicalDepthRangeM} • ${speciesInfo.season}",
                            style = MaterialTheme.typography.bodySmall,
                            fontStyle = FontStyle.Italic,
                            color = Color.White.copy(alpha = 0.65f)
                        )
                    }
                    if (result.top3.isNotEmpty()) {
                        val summary = result.top3.joinToString(" · ") {
                            "${it.displayLabel} ${(it.confidence * 100).toInt()}%"
                        }
                        Text(
                            text = "Top candidates: $summary",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.6f)
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onCameraClick,
                        modifier = Modifier.fillMaxWidth(),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Capture Again", color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
private fun RestrictedZonesList(zones: List<RestrictedZone>) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp, start = 16.dp, end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(zones) { zone ->
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (zone.type.name.contains("DANGER")) Icons.Default.Warning else Icons.Default.Info,
                        contentDescription = null,
                        tint = if (zone.type.name.contains("DANGER")) AegisColors.ZoneDanger else AegisColors.ZoneSafe
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = zone.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = Color.White
                    )
                }
                Text(
                    zone.type.name.replace('_', ' '),
                    style = MaterialTheme.typography.labelLarge,
                    color = AegisColors.ZoneWarning,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = zone.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    lineHeight = 22.sp
                )
            }
        }
    }
}

@Composable
private fun EmergencyList() {
    val contacts = listOf(
        EmergencyContact("Coast Guard", "1554", "For rescue and maritime emergencies"),
        EmergencyContact("Fisheries Helpline", "1800-425-1660", "Reporting issues or seeking guidance"),
        EmergencyContact("Medical Emergency", "108", "Immediate medical assistance"),
        EmergencyContact("Weather Dept", "044-25330835", "Cyclone and storm updates (Chennai)")
    )

    val context = LocalContext.current
    val prefs by AegisServices.userPreferencesRepository.flow.collectAsState(
        initial = com.aegis.fisherman.data.preferences.UserPrefs(
            homeFishingGroundLabel = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_HOME_LABEL,
            homeFishingGroundLat = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_HOME_LAT,
            homeFishingGroundLng = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_HOME_LNG,
            countryCode = com.aegis.fisherman.data.preferences.UserPreferencesRepository.DEFAULT_COUNTRY_CODE
        )
    )
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValuesAll16,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    "EMERGENCY CONTACTS",
                    style = MaterialTheme.typography.labelLarge,
                    color = AegisColors.ZoneWarning,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            items(contacts) { contact ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = contact.name,
                                style = MaterialTheme.typography.titleLarge,
                                color = Color.White
                            )
                            Text(
                                text = contact.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = contact.number,
                                style = MaterialTheme.typography.displaySmall.copy(fontSize = 28.sp),
                                color = AegisColors.ZoneSafe,
                                fontWeight = FontWeight.Black
                            )
                        }
                        Surface(
                            onClick = {
                                val dialNumber = formatEmergencyNumber(contact.number, prefs.countryCode)
                                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$dialNumber"))
                                try {
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("No dialer available on this device")
                                    }
                                }
                            },
                            color = AegisColors.ZoneSafe.copy(alpha = 0.2f),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.size(60.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Default.Call,
                                    contentDescription = "Call",
                                    tint = AegisColors.ZoneSafe,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                    }
                }
            }

            item {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    glowColor = AegisColors.ZoneDanger
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = AegisColors.ZoneDanger)
                        Spacer(Modifier.width(12.dp))
                        Text("DISTRESS SIGNAL", style = MaterialTheme.typography.titleMedium, color = AegisColors.ZoneDanger)
                    }
                    Text(
                        "Long press the hardware SOS button on your Aegis unit if you are in immediate danger. It will broadcast your GPS coordinates to all nearby vessels.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)
        ) { data ->
            Snackbar(snackbarData = data)
        }
    }
}

/**
 * Prepend the country code only if the contact number isn't already prefixed with "+"
 * (e.g. "+91-1554" stored explicitly). For numbers like "1554" or "1800-..." we add the
 * configured country code so the dialer gets an internationally diallable string.
 */
private fun formatEmergencyNumber(rawNumber: String, countryCode: String): String {
    val trimmed = rawNumber.trim()
    if (trimmed.startsWith("+")) return trimmed
    return countryCode + trimmed
}

private val PaddingValuesAll16 = PaddingValues(16.dp)
