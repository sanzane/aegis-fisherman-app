package com.aegis.fisherman.ui.weather

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.model.WeatherSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

class WeatherViewModel : ViewModel() {
    private val weatherRepository = AegisServices.weatherRepository
    private val userPreferencesRepository = AegisServices.userPreferencesRepository

    /**
     * The weather cache is keyed on the user-configurable "Home Fishing Ground" label
     * (DataStore-backed, see UserPreferencesRepository). If the user renames the location,
     * the cached row from before the rename is no longer reachable — the screen falls back
     * to a "Run sync on shore" empty state, which is the right behaviour.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val cachedWeather: StateFlow<WeatherSnapshot?> =
        userPreferencesRepository.flow
            .flatMapLatest { prefs -> weatherRepository.observeCached(prefs.homeFishingGroundLabel) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
}