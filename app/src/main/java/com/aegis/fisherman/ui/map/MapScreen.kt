package com.aegis.fisherman.ui.map

import android.util.Log
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocation
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aegis.fisherman.data.model.RestrictedZone
import com.aegis.fisherman.data.model.ZoneStatus
import com.aegis.fisherman.data.repository.BathymetryRepository
import com.aegis.fisherman.ui.components.zoneColor
import com.aegis.fisherman.ui.theme.AegisColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.osmdroid.tileprovider.MapTileProviderArray
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.MBTilesFileArchive
import org.osmdroid.tileprovider.modules.MapTileFileArchiveProvider
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay

/**
 * Marker tag used to identify the danger-radius overlay so we can clear/replace it on
 * state changes without disturbing other Polygon overlays (the restricted-zone polygons).
 */
private const val HAZARD_RADIUS_TAG = "hazard_radius"

/**
 * Map screen: full-screen osmdroid Surface with frosted-glass chrome (top-right
 * control cluster, top-left demo toggle, right-side zoom pills, bottom status strip).
 * Restricted zones render as tinted glass fills; breadcrumbs as glowing polylines;
 * the hazard circle pulses when the vessel approaches a boundary.
 */
@Composable
fun MapScreen(viewModel: MapViewModel = viewModel()) {
    val position by viewModel.latestPosition.collectAsState()
    val restrictedZones by viewModel.restrictedZones.collectAsState()
    val satelliteEnabled by viewModel.satelliteEnabled.collectAsState()
    val bathymetryEnabled by viewModel.bathymetryEnabled.collectAsState()
    val zonesEnabled by viewModel.zonesEnabled.collectAsState()
    val demoMode by viewModel.demoMode.collectAsState()
    val trail by viewModel.breadcrumbTrail.collectAsState()
    val savedSpots by viewModel.savedSpots.collectAsState()
    val derivedBearing by viewModel.derivedBearing.collectAsState()
    val nearestBoundaryPoint by viewModel.nearestBoundaryPoint.collectAsState()
    val spotMarkedAt by viewModel.spotMarkedAt.collectAsState()

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var layersPanelOpen by remember { mutableStateOf(value = false) }
    var bathymetryOverlayRef by remember { mutableStateOf<TilesOverlay?>(null) }
    var lastSpotCount by remember { mutableStateOf(0) }

    val mapView = remember {
        MapView(context).apply {
            // High-contrast, dark-tile basemap — stays readable under our glass UI.
            setTileSource(TileSourceFactory.HIKEBIKEMAP)
            setMultiTouchControls(true)
            controller.setZoom(9.0)
            controller.setCenter(GeoPoint(9.0, 79.5))

            // Crisp rendering: hardware layer + tile-DPI scaling for non-fuzzy tiles.
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isFlingEnabled = true
            isTilesScaledToDpi = true

            // Hide the giant built-in zoom widget — pinch-to-zoom stays enabled via
            // setMultiTouchControls(true) and our layers menu panel can host any zoom UI we add.
            setBuiltInZoomControls(false)

            // Match loading gaps to the surrounding ocean so tile fetches don't flash white.
            setBackgroundColor(AegisColors.DeepOcean.toArgb())
        }
    }

    val boatMarker = remember {
        Marker(mapView).apply {
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            title = "Your boat"
        }
    }
    val breadcrumbSegments = remember { mutableStateOf<List<Polyline>>(emptyList()) }

    // Satellite layer (NASA GIBS Blue Marble) — high-res cloud-free imagery.
    val satelliteOverlay = remember {
        val satelliteSource = object : XYTileSource(
            "NasaGibsSatellite",
            1, 8, 256, ".jpg",
            arrayOf("https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/"),
        ) {
            override fun getTileURLString(pMapTileIndex: Long): String {
                return getBaseUrl() +
                    "BlueMarble_NextGeneration/default/GoogleMapsCompatible_Level8/" +
                    MapTileIndex.getZoom(pMapTileIndex) + "/" +
                    MapTileIndex.getY(pMapTileIndex) + "/" +
                    MapTileIndex.getX(pMapTileIndex) + mImageFilenameEnding
            }
        }
        TilesOverlay(MapTileProviderBasic(context, satelliteSource), context).apply {
            loadingBackgroundColor = android.graphics.Color.TRANSPARENT
            loadingLineColor = android.graphics.Color.TRANSPARENT
        }
    }

    // High-resolution reference labels (Carto "light-only labels") for crisp place names.
    val labelsOverlay = remember {
        val labelSource = XYTileSource(
            "CartoLabels",
            1, 20, 256, ".png",
            arrayOf(
                "https://a.basemaps.cartocdn.com/light_only_labels/",
                "https://b.basemaps.cartocdn.com/light_only_labels/",
                "https://c.basemaps.cartocdn.com/light_only_labels/",
            ),
        )
        TilesOverlay(MapTileProviderBasic(context, labelSource), context).apply {
            loadingBackgroundColor = android.graphics.Color.TRANSPARENT
            loadingLineColor = android.graphics.Color.TRANSPARENT
        }
    }

    LaunchedEffect(satelliteEnabled) {
        runMapEffect("satellite") {
            mapView.overlays.remove(satelliteOverlay)
            if (satelliteEnabled) mapView.overlays.add(0, satelliteOverlay)
            mapView.invalidate()
        }
    }

    LaunchedEffect(Unit) {
        runMapEffect("bathymetryInit") {
            val archiveFile = withContext(Dispatchers.IO) { viewModel.ensureBathymetryArchive() }
            val archive = MBTilesFileArchive.getDatabaseFileArchive(archiveFile)
            val bathymetryTileSource = XYTileSource(
                "AegisBathymetry",
                BathymetryRepository.MIN_ZOOM,
                BathymetryRepository.MAX_ZOOM,
                256,
                ".png",
                arrayOf(),
            )
            val archiveProvider = MapTileFileArchiveProvider(
                SimpleRegisterReceiver(context),
                bathymetryTileSource,
                arrayOf(archive),
            )
            val bathymetryTileProvider =
                MapTileProviderArray(bathymetryTileSource, null, arrayOf(archiveProvider))

            val bathymetryOverlay = TilesOverlay(bathymetryTileProvider, context).apply {
                loadingBackgroundColor = android.graphics.Color.TRANSPARENT
                loadingLineColor = android.graphics.Color.TRANSPARENT
                isEnabled = bathymetryEnabled
            }
            bathymetryOverlayRef = bathymetryOverlay

            // Layer order: Satellite (0) < Bathymetry (1) < Labels (2) < Polygons/Markers.
            mapView.overlays.add(bathymetryOverlay)
            mapView.overlays.remove(labelsOverlay)
            mapView.overlays.add(labelsOverlay)

            mapView.invalidate()
        }
    }

    LaunchedEffect(bathymetryEnabled) {
        runMapEffect("bathymetryToggle") {
            bathymetryOverlayRef?.isEnabled = bathymetryEnabled
            mapView.invalidate()
        }
    }

    LaunchedEffect(restrictedZones, zonesEnabled) {
        runMapEffect("restrictedZones") {
            // Always strip the zone polygons first so toggling off actually clears them.
            mapView.overlays.removeAll { it is Polygon && it.title != HAZARD_RADIUS_TAG }
            if (zonesEnabled) {
                restrictedZones.forEach { zone -> mapView.overlays.add(zone.toGlassPolygon(mapView)) }
            }
            mapView.invalidate()
        }
    }

    LaunchedEffect(savedSpots) {
        runMapEffect("savedSpots") {
            val safeOverlays = mapView.overlays.filterNot {
                it is Marker && it.title != null && it.title != "Your boat"
            }
            mapView.overlays.clear()
            mapView.overlays.addAll(safeOverlays)

            savedSpots.forEach { spot ->
                val marker = PulsingMarker(mapView, spot.id, spotMarkedAt[spot.id] ?: 0L)
                marker.position = GeoPoint(spot.latitude, spot.longitude)
                marker.title = spot.name
                marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                mapView.overlays.add(marker)
            }
            if (savedSpots.size > lastSpotCount) {
                viewModel.markLatestSpotPulse(System.currentTimeMillis())
            }
            lastSpotCount = savedSpots.size
            mapView.invalidate()
        }
    }

    // Breadcrumb segments with wide translucent "halo" strokes so the trail glows.
    LaunchedEffect(trail) {
        runMapEffect("breadcrumb") {
            // Synchronize on the overlay list so a concurrent zone-change recomposition (which
            // can also be mutating overlays via the hazard-radius effect) can't race with this
            // effect and throw ConcurrentModificationException during the SAFE→WARNING tick.
            synchronized(mapView.overlays) {
                breadcrumbSegments.value.forEach { mapView.overlays.remove(it) }
                val newSegments = mutableListOf<Polyline>()
                if (trail.size >= 2) {
                    for (i in 0 until trail.size - 1) {
                        val a = trail[i]
                        val b = trail[i + 1]
                        val segment = Polyline().apply {
                            setPoints(
                                listOf(
                                    GeoPoint(a.latitude, a.longitude),
                                    GeoPoint(b.latitude, b.longitude),
                                )
                            )
                            outlinePaint.strokeWidth = 9f
                            outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
                            val tinted = zoneColor(b.zone)
                            outlinePaint.color = android.graphics.Color.argb(
                                80,
                                (tinted.red * 255).toInt(),
                                (tinted.green * 255).toInt(),
                                (tinted.blue * 255).toInt(),
                            )
                        }
                        mapView.overlays.add(segment)
                        newSegments.add(segment)
                    }
                }
                breadcrumbSegments.value = newSegments
            }
            mapView.invalidate()
        }
    }

    // Hazard radius: translucent circle at the boundary point, tinted to zone status.
    LaunchedEffect(position, nearestBoundaryPoint) {
        runMapEffect("hazard") {
            // Share the same overlay lock as the breadcrumb effect so a SAFE→WARNING tick
            // doesn't trigger a ConcurrentModificationException when both effects land in the
            // same frame.
            synchronized(mapView.overlays) {
                mapView.overlays.removeAll { it is Polygon && it.title == HAZARD_RADIUS_TAG }
                val pos = position
                val boundary = nearestBoundaryPoint
                if (pos != null && boundary != null && pos.zone in listOf(ZoneStatus.WARNING, ZoneStatus.DANGER)) {
                    val radius = (pos.distanceToBoundaryMeters ?: 0.0).coerceAtLeast(50.0)
                    val tinted = zoneColor(pos.zone)
                    val fillColor = android.graphics.Color.argb(
                        56,
                        (tinted.red * 255).toInt(),
                        (tinted.green * 255).toInt(),
                        (tinted.blue * 255).toInt(),
                    )
                    val strokeColorArgb = android.graphics.Color.argb(
                        170,
                        (tinted.red * 255).toInt(),
                        (tinted.green * 255).toInt(),
                        (tinted.blue * 255).toInt(),
                    )
                    val hazardCircle = Polygon().apply {
                        points = Polygon.pointsAsCircle(boundary, radius)
                        fillPaint.color = fillColor
                        strokeColor = strokeColorArgb
                        strokeWidth = 3f
                        title = HAZARD_RADIUS_TAG
                    }
                    mapView.overlays.add(hazardCircle)
                }
            }
            mapView.invalidate()
        }
    }

    // Boat marker: anchored centre, rotated by derived heading, recentred smoothly.
    LaunchedEffect(position, derivedBearing) {
        runMapEffect("boatMarker") {
            val pos = position ?: return@runMapEffect
            val point = GeoPoint(pos.latitude, pos.longitude)
            boatMarker.position = point
            boatMarker.title = "Your boat"
            if (!mapView.overlays.contains(boatMarker)) mapView.overlays.add(boatMarker)
            derivedBearing?.let { boatMarker.rotation = it }
            mapView.controller.animateTo(point)
            mapView.invalidate()
        }
    }

    // Pause/resume the osmdroid render thread in step with the host Activity's lifecycle.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        // (No vignette — the ocean background plus glass chrome is enough.)

        // Top-right cluster: Drop Pin + Layers menu
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassActionButton(
                icon = Icons.Default.AddLocation,
                label = "DROP PIN",
                onClick = { viewModel.saveCurrentSpot("Spot ${savedSpots.size + 1}") },
                enabled = position != null,
            )

            Box {
                GlassActionButton(
                    icon = Icons.Default.Layers,
                    label = "LAYERS",
                    onClick = { layersPanelOpen = !layersPanelOpen },
                )

                if (layersPanelOpen) {
                    GlassLayersPanel(
                        satelliteEnabled = satelliteEnabled,
                        bathymetryEnabled = bathymetryEnabled,
                        zonesEnabled = zonesEnabled,
                        onSatelliteToggle = { viewModel.toggleSatellite(it) },
                        onBathymetryToggle = { viewModel.toggleBathymetry(it) },
                        onZonesToggle = { viewModel.toggleZones(it) },
                        onDismiss = { layersPanelOpen = false },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 56.dp, end = 4.dp),
                    )
                }
            }
        }

        // Top-left demo toggle
        GlassDemoButton(
            demoMode = demoMode,
            onClick = { viewModel.toggleDemoMode(!demoMode) },
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(16.dp),
        )

        // Bottom status strip (zone + layers + bearing)
        MapStatusStrip(
            zone = position?.zone ?: ZoneStatus.UNKNOWN,
            demoMode = demoMode,
            satelliteEnabled = satelliteEnabled,
            bathymetryEnabled = bathymetryEnabled,
            bearingDegrees = derivedBearing,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.systemBars)
                .padding(bottom = 96.dp, start = 16.dp, end = 16.dp)
                .fillMaxWidth(),
        )
    }
}

/**
 * Defensive wrapper around the body of every MapScreen LaunchedEffect. Without this guard,
 * any osmdroid / Compose / repository exception inside an effect would propagate up the
 * coroutine scope and crash the process — which is what was happening when the zone changed
 * (boundary value first → second): an exception in the hazard-radius or breadcrumb effect
 * killed the app roughly 2 seconds after the first distance-to-boundary update rendered.
 *
 * We log the throwable (the app's crash handler also writes it to aegis_last_crash.txt for
 * offline analysis), then return cleanly so the screen stays up. The ZoneStatusBanner
 * already had a similar comment about GPU-driver kills tripping this same path on some devices.
 */
private suspend inline fun runMapEffect(name: String, block: () -> Unit) {
    try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e // structured concurrency — let cancellation propagate
    } catch (t: Throwable) {
        Log.e("MapScreen", "Effect '$name' failed (swallowed): ${t.message}", t)
    }
}

// ─── Reusable glass-styled primitives ────────────────────────────────────────────────────

/**
 * Frosted-glass pill button used in the top-right cluster. Honours M3 styling but layers a
 * hairline gradient border and a soft glow that matches the rest of the app's chrome.
 */
@Composable
private fun GlassActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val targetBg = if (enabled) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f)
    val bg by animateColorAsState(targetBg, label = "glass_btn_bg", animationSpec = tween(180))

    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = 0.55f),
                    1.0f to Color.White.copy(alpha = 0.05f),
                ),
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
                color = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
            )
        }
    }
}

/** Compact glass toggle for demo mode. Active state glows red. */
@Composable
private fun GlassDemoButton(
    demoMode: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor by animateColorAsState(
        targetValue = if (demoMode) AegisColors.ZoneDanger.copy(alpha = 0.85f)
        else Color.White.copy(alpha = 0.18f),
        animationSpec = tween(220),
        label = "demo_color",
    )
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(containerColor)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = 0.6f),
                    1.0f to Color.White.copy(alpha = 0.05f),
                ),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (demoMode) Icons.Default.Stop else Icons.Default.PlayArrow,
            contentDescription = "Toggle demo mode",
            tint = Color.White,
            modifier = Modifier.size(22.dp),
        )
    }
}

/**
 * Pop-over panel containing the satellite/bathymetry toggles. Mimics the look of
 * DropdownMenu but uses our own glass container so it can carry a glow border.
 */
@Composable
private fun BoxScope.GlassLayersPanel(
    satelliteEnabled: Boolean,
    bathymetryEnabled: Boolean,
    zonesEnabled: Boolean,
    onSatelliteToggle: (Boolean) -> Unit,
    onBathymetryToggle: (Boolean) -> Unit,
    onZonesToggle: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .width(220.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = 0.55f),
                    1.0f to Color.White.copy(alpha = 0.08f),
                ),
                shape = RoundedCornerShape(20.dp),
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "MAP LAYERS",
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 11.sp),
            color = Color.White.copy(alpha = 0.7f),
        )
        LayerToggleRow("Satellite Imagery", satelliteEnabled, onSatelliteToggle)
        LayerToggleRow("Depth Shading", bathymetryEnabled, onBathymetryToggle)
        LayerToggleRow("Restricted Zones", zonesEnabled, onZonesToggle)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .clickable(onClick = onDismiss)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "DONE",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 10.sp),
                color = Color.White.copy(alpha = 0.6f),
            )
        }
    }
}

@Composable
private fun LayerToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AegisColors.ZoneSafe,
                checkedTrackColor = AegisColors.ZoneSafe.copy(alpha = 0.4f),
                uncheckedThumbColor = Color.White.copy(alpha = 0.6f),
                uncheckedTrackColor = Color.White.copy(alpha = 0.15f),
            ),
            modifier = Modifier.scale(0.78f),
        )
    }
}

/**
 * Bottom status strip: shows active zone (with matching glow), currently-on layers,
 * and current heading. The translucent strip floats above the bottom nav and is
 * tinted toward the active-zone colour so a glance at the strip conveys state.
 */
@Composable
private fun MapStatusStrip(
    zone: ZoneStatus,
    demoMode: Boolean,
    satelliteEnabled: Boolean,
    bathymetryEnabled: Boolean,
    bearingDegrees: Float?,
    modifier: Modifier = Modifier,
) {
    val accent = zoneColor(zone)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    0.0f to Color.White.copy(alpha = 0.55f),
                    1.0f to Color.White.copy(alpha = 0.05f),
                ),
                shape = RoundedCornerShape(22.dp),
            )
            .drawBehind {
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(accent.copy(alpha = 0.18f), Color.Transparent),
                    )
                )
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZoneIndicator(zone = zone)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = zoneHeadline(zone, demoMode),
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = zoneSubtitle(zone, satelliteEnabled, bathymetryEnabled),
                color = Color.White.copy(alpha = 0.7f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        CompassDial(degrees = bearingDegrees)
    }
}

@Composable
private fun ZoneIndicator(zone: ZoneStatus) {
    val color = zoneColor(zone)
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.25f))
            .border(1.5.dp, color, CircleShape)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(color.copy(alpha = 0.55f), Color.Transparent),
                        center = Offset(size.width / 2, size.height / 2),
                        radius = size.maxDimension * 0.6f,
                    )
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Warning,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun CompassDial(degrees: Float?) {
    val infiniteTransition = rememberInfiniteTransition(label = "compass_pulse")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "compass_pulse_value",
    )
    Box(
        modifier = Modifier.size(52.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            drawCircle(
                color = Color.White.copy(alpha = 0.25f),
                style = Stroke(width = 1.5.dp.toPx()),
                radius = r,
            )
            val cardinal = listOf(0f, 90f, 180f, 270f)
            cardinal.forEach { deg ->
                val rad = Math.toRadians((deg - 90).toDouble())
                val inner = r * 0.78f
                val outer = r * 0.96f
                drawLine(
                    color = Color.White.copy(alpha = 0.55f),
                    start = Offset(
                        center.x + (inner * kotlin.math.cos(rad)).toFloat(),
                        center.y + (inner * kotlin.math.sin(rad)).toFloat(),
                    ),
                    end = Offset(
                        center.x + (outer * kotlin.math.cos(rad)).toFloat(),
                        center.y + (outer * kotlin.math.sin(rad)).toFloat(),
                    ),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            if (degrees != null) {
                val needleLen = r * 0.85f
                val rad = Math.toRadians((degrees - 90).toDouble())
                val tip = Offset(
                    center.x + (needleLen * kotlin.math.cos(rad)).toFloat(),
                    center.y + (needleLen * kotlin.math.sin(rad)).toFloat(),
                )
                drawLine(
                    color = AegisColors.ZoneDanger,
                    start = center,
                    end = tip,
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(20.dp)
                .scale(pulse)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.18f)),
        )
        Text(
            text = degrees?.toInt()?.let { "${it}°" } ?: "--",
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

private fun zoneHeadline(zone: ZoneStatus, demoMode: Boolean): String = when {
    demoMode -> "DEMO MODE"
    zone == ZoneStatus.SAFE -> "ALL CLEAR"
    zone == ZoneStatus.WARNING -> "APPROACHING BOUNDARY"
    zone == ZoneStatus.DANGER -> "AT BOUNDARY"
    zone == ZoneStatus.NO_FIX -> "AWAITING GPS FIX"
    else -> "NO SIGNAL"
}

private fun zoneSubtitle(zone: ZoneStatus, satellite: Boolean, bathy: Boolean): String {
    val layers = buildList {
        if (satellite) add("Sat")
        if (bathy) add("Depth")
        if (isEmpty()) add("Standard base map")
    }.joinToString(" · ")
    val zoneName = when (zone) {
        ZoneStatus.SAFE -> "Safe zone"
        ZoneStatus.WARNING -> "Warning zone"
        ZoneStatus.DANGER -> "Danger zone"
        ZoneStatus.NO_FIX -> "Awaiting GPS fix"
        ZoneStatus.UNKNOWN -> "Awaiting position fix"
    }
    return "$zoneName · $layers"
}

// ─── Restricted-zone rendering ───────────────────────────────────────────────────────────

/**
 * Builds a Polygon overlay for a restricted zone. Glass-tinted fill + glow stroke whose
 * colour reflects the zone's threat severity (classified from the zone name).
 */
private fun RestrictedZone.toGlassPolygon(mapView: MapView): Polygon {
    val status = classifyZone(name)
    val tint = zoneColor(status)
    val strokeArgb = android.graphics.Color.argb(
        220,
        (tint.red * 255).toInt(),
        (tint.green * 255).toInt(),
        (tint.blue * 255).toInt(),
    )
    val fillArgb = android.graphics.Color.argb(
        70,
        (tint.red * 255).toInt(),
        (tint.green * 255).toInt(),
        (tint.blue * 255).toInt(),
    )
    return Polygon(mapView).apply {
        points = boundaryPolygon.map { (lat, lng) -> GeoPoint(lat, lng) }
        title = name
        fillPaint.color = fillArgb
        outlinePaint.color = strokeArgb
        outlinePaint.strokeWidth = 4f
        outlinePaint.strokeCap = android.graphics.Paint.Cap.ROUND
    }
}

private fun classifyZone(name: String): ZoneStatus {
    val n = name.lowercase()
    return when {
        "danger" in n || "no-fish" in n || "no_fish" in n -> ZoneStatus.DANGER
        "warning" in n || "caution" in n -> ZoneStatus.WARNING
        else -> ZoneStatus.SAFE
    }
}

private fun androidx.compose.ui.graphics.Color.toArgb(): Int =
    android.graphics.Color.argb(
        (alpha * 255).toInt(),
        (red * 255).toInt(),
        (green * 255).toInt(),
        (blue * 255).toInt(),
    )

// ─── Save-spot pulse marker ──────────────────────────────────────────────────────────────

/**
 * Marker that pulses (scales 1.0 -> 1.4 -> 1.0 over 2 seconds) right after the spot is saved.
 * After 2 s the marker returns to its normal scale, so this is a transient effect.
 */
private class PulsingMarker(
    private val mapView: MapView,
    private val spotId: Long,
    private val markedAtEpochMs: Long,
) : Marker(mapView) {
    override fun draw(canvas: android.graphics.Canvas, projection: org.osmdroid.views.Projection) {
        val now = System.currentTimeMillis()
        val elapsedMs = now - markedAtEpochMs
        val pulseDuration = 2000L
        if (markedAtEpochMs > 0 && elapsedMs in 0..pulseDuration) {
            val t = elapsedMs.toFloat() / pulseDuration
            val raw = if (t < 0.5f) t * 2 else (1f - t) * 2
            val scale = 1f + 0.4f * raw
            val pos = projection.toPixels(this.position, null)
            val saveCount = canvas.save()
            canvas.scale(scale, scale, pos.x.toFloat(), pos.y.toFloat())
            try {
                super.draw(canvas, projection)
            } finally {
                canvas.restoreToCount(saveCount)
            }
            if (elapsedMs < pulseDuration) mapView.postInvalidateOnAnimation()
        } else {
            super.draw(canvas, projection)
        }
    }
}
