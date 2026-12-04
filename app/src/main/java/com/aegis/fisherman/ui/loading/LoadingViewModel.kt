package com.aegis.fisherman.ui.loading

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.fisherman.AegisServices
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Tracks the readiness of the four startup subsystems and surfaces a single
 * [LoadingStage] enum that the splash screen can render.
 *
 * Stages advance greedily: as soon as one finishes the next begins, even if the user
 * backgrounds the app. After 5 seconds the user can tap "Continue anyway" so a stuck
 * bathymetry copy never blocks a real trip.
 */
enum class LoadingStage {
    BLE_INIT, DB_SEED, BATHYMETRY, PREFERENCES, READY
}

class LoadingViewModel : ViewModel() {

    private val _stage = MutableStateFlow(LoadingStage.BLE_INIT)
    val stage: StateFlow<LoadingStage> = _stage.asStateFlow()

    init {
        viewModelScope.launch {
            // BLE: BoatRepository exists and its connectionState flow is initialised.
            // The first() call resolves immediately because connectionState starts at DISCONNECTED.
            AegisServices.boatRepository.connectionState.first()
            _stage.value = LoadingStage.DB_SEED

            // DB seed (assets -> Room).
            try {
                AegisServices.offlineDataRepository.seedIfEmpty()
            } catch (_: Exception) { /* swallow; splash continues regardless */ }
            _stage.value = LoadingStage.BATHYMETRY

            // Bathymetry install (assets/bathymetry/*.mbtiles -> filesDir/bathymetry/).
            try {
                AegisServices.bathymetryRepository.ensureInstalled()
            } catch (_: Exception) { /* same as above */ }
            _stage.value = LoadingStage.PREFERENCES

            // First user-preference read primes DataStore and proves persistence works.
            AegisServices.userPreferencesRepository.flow.first()
            _stage.value = LoadingStage.READY
        }
    }

    /** User-initiated skip — used when bathymetry install is slow / hung. */
    fun skipToReady() {
        viewModelScope.launch {
            _stage.value = LoadingStage.READY
        }
    }
}