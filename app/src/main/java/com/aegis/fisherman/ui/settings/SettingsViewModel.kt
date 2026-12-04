package com.aegis.fisherman.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aegis.fisherman.AegisServices
import com.aegis.fisherman.data.preferences.UserPreferencesRepository
import com.aegis.fisherman.data.preferences.UserPrefs
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Real Settings screen — backed by [UserPreferencesRepository] (DataStore).
 * The screen is read-only until the user taps "Edit" on a row, which flips the row into
 * edit mode without leaving the screen. Saves happen on confirmation so the user can
 * back out without committing changes.
 */
class SettingsViewModel : ViewModel() {

    private val repository = AegisServices.userPreferencesRepository

    val prefs: StateFlow<UserPrefs?> = repository.flow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun updateHomeFishingGround(label: String, lat: Double, lng: Double) {
        viewModelScope.launch {
            repository.setHomeFishingGround(label, lat, lng)
        }
    }

    fun updateCountryCode(code: String) {
        viewModelScope.launch {
            repository.setCountryCode(code)
        }
    }
}
