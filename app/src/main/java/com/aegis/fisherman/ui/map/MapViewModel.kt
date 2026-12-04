package com.aegis.fisherman.ui.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.model.BoatPosition
import com.aegis.fisherman.data.model.RestrictedZone
import com.aegis.fisherman.util.GeoUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.osmdroid.util.GeoPoint
import java.io.File

class MapViewModel : ViewModel() {
    private val boatRepository = AegisServices.boatRepository
    private val offlineDataRepository = AegisServices.offlineDataRepository
    private val bathymetryRepository = AegisServices.bathymetryRepository

    val latestPosition: StateFlow<BoatPosition?> = boatRepository.latestPosition
    val demoMode: StateFlow<Boolean> = boatRepository.demoMode

    val restrictedZones: StateFlow<List<RestrictedZone>> =
        offlineDataRepository.observeRestrictedZones()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val savedSpots: StateFlow<List<com.aegis.fisherman.data.db.SavedSpotEntity>> =
        offlineDataRepository.observeSavedSpots()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _breadcrumbTrail = kotlinx.coroutines.flow.MutableStateFlow<List<BoatPosition>>(emptyList())
    val breadcrumbTrail: StateFlow<List<BoatPosition>> = _breadcrumbTrail

    /**
     * Bearing in degrees, derived from the motion vector between the previous and the current
     * GPS fix. Null until we have at least two fixes — the map falls back to a "no heading"
     * rendering in that window. The MapScreen drives vessel-rotation off this flow.
     */
    private val _derivedBearing = MutableStateFlow<Float?>(null)
    val derivedBearing: StateFlow<Float?> = _derivedBearing.asStateFlow()

    private var previousPosition: BoatPosition? = null

    /**
     * Nearest point (lat, lng) on any restricted-zone polygon to the current boat position.
     * Null when there are no zones or no position. Drives the danger-radius circle overlay.
     */
    val nearestBoundaryPoint: StateFlow<GeoPoint?> = combine(
        latestPosition,
        restrictedZones
    ) { position, zones ->
        if (position == null || zones.isEmpty()) null
        else nearestPointAcrossZones(position, zones)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        viewModelScope.launch {
            try {
                latestPosition.collect { position ->
                    if (position != null) {
                        val currentTrail = _breadcrumbTrail.value.toMutableList()
                        currentTrail.add(position)
                        if (currentTrail.size > 200) currentTrail.removeAt(0) // limit trail length
                        _breadcrumbTrail.value = currentTrail

                        // Update bearing from motion vector when the fix moves us onto a new point.
                        val previous = previousPosition
                        if (previous != null && position.timestampEpochSec > previous.timestampEpochSec) {
                            val bearing = GeoUtils.bearingDegreesBetween(
                                previous.latitude, previous.longitude,
                                position.latitude, position.longitude
                            )
                            _derivedBearing.value = bearing.toFloat()
                        }
                    }
                    previousPosition = position
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                android.util.Log.e(
                    "MapViewModel",
                    "latestPosition collector crashed (swallowed) — bad lat/lng can hit bearing math",
                    t
                )
            }
        }
    }

    /** Spot marked-time map used to drive the saved-spot pulse animation (transient; not persisted). */
    private val _spotMarkedAt = MutableStateFlow<Map<Long, Long>>(emptyMap())
    val spotMarkedAt: StateFlow<Map<Long, Long>> = _spotMarkedAt

    private val _satelliteEnabled = kotlinx.coroutines.flow.MutableStateFlow(false)
    val satelliteEnabled: StateFlow<Boolean> = _satelliteEnabled

    private val _bathymetryEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val bathymetryEnabled: StateFlow<Boolean> = _bathymetryEnabled

    /** When false, restricted-zone polygons are not added to the map overlay. */
    private val _zonesEnabled = kotlinx.coroutines.flow.MutableStateFlow(true)
    val zonesEnabled: StateFlow<Boolean> = _zonesEnabled

    fun toggleSatellite(enabled: Boolean) {
        _satelliteEnabled.value = enabled
    }

    fun toggleBathymetry(enabled: Boolean) {
        _bathymetryEnabled.value = enabled
    }

    fun toggleZones(enabled: Boolean) {
        _zonesEnabled.value = enabled
    }

    fun toggleDemoMode(enabled: Boolean) {
        boatRepository.toggleDemoMode(enabled)
        if (!enabled) _breadcrumbTrail.value = emptyList()
    }

    fun saveCurrentSpot(name: String) {
        val pos = latestPosition.value ?: return
        viewModelScope.launch {
            offlineDataRepository.saveSpot(name, pos.latitude, pos.longitude, null)
            // The MapScreen re-keys via savedSpots.size and calls markLatestSpotPulse below.
            _spotMarkedAt.value = _spotMarkedAt.value + (-1L to System.currentTimeMillis())
        }
    }

    /**
     * Called by MapScreen after a new SavedSpotEntity appears in [savedSpots]. Records the
     * pulse trigger keyed by spot id so PulsingMarker.draw() can scale the icon for 2 s.
     */
    fun markLatestSpotPulse(nowMs: Long) {
        val latestId = savedSpots.value.maxByOrNull { it.id }?.id ?: return
        _spotMarkedAt.value = _spotMarkedAt.value + (latestId to nowMs)
    }

    /** Copies the bundled GEBCO bathymetry MBTiles archive to app storage (first call only). */
    suspend fun ensureBathymetryArchive(): File = bathymetryRepository.ensureInstalled()

    private fun nearestPointAcrossZones(
        position: BoatPosition,
        zones: List<RestrictedZone>
    ): GeoPoint? {
        var best: Pair<Double, Pair<Double, Double>>? = null
        for (zone in zones) {
            val candidates = zone.boundaryPolygon
            if (candidates.size < 2) continue
            val np = GeoUtils.nearestPointOnPolyline(
                position.latitude, position.longitude, candidates
            ) ?: continue
            val dist = GeoUtils.distanceMeters(
                position.latitude, position.longitude, np.first, np.second
            )
            if (best == null || dist < best!!.first) {
                best = dist to np
            }
        }
        return best?.second?.let { GeoPoint(it.first, it.second) }
    }
}
