package com.aegis.fisherman.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * User-tweakable preferences that survive app restarts. Persisted via DataStore Preferences
 * (added in Sprint 1 — see app/build.gradle.kts).
 *
 * What lives here:
 *  - **Home fishing ground** label + lat/lng: drives SyncScreen (sync coords), WeatherViewModel
 *    (cache key), and any future "return to port" navigation CTA.
 *  - **Country code** (default +91 India): prepended to SOS contact numbers when dialling,
 *    so the boat operator can swap countries without editing the contact list.
 */
class UserPreferencesRepository(private val context: Context) {

    val flow: Flow<UserPrefs> = context.dataStore.data.map { prefs ->
        UserPrefs(
            homeFishingGroundLabel = prefs[KEY_HOME_LABEL] ?: DEFAULT_HOME_LABEL,
            homeFishingGroundLat = prefs[KEY_HOME_LAT] ?: DEFAULT_HOME_LAT,
            homeFishingGroundLng = prefs[KEY_HOME_LNG] ?: DEFAULT_HOME_LNG,
            countryCode = prefs[KEY_COUNTRY_CODE] ?: DEFAULT_COUNTRY_CODE
        )
    }

    suspend fun setHomeFishingGround(label: String, lat: Double, lng: Double) {
        context.dataStore.edit { prefs ->
            prefs[KEY_HOME_LABEL] = label
            prefs[KEY_HOME_LAT] = lat
            prefs[KEY_HOME_LNG] = lng
        }
    }

    suspend fun setCountryCode(code: String) {
        context.dataStore.edit { prefs ->
            prefs[KEY_COUNTRY_CODE] = code
        }
    }

    companion object {
        private const val DATASTORE_NAME = "aegis_user_prefs"

        private val KEY_HOME_LABEL = stringPreferencesKey("home_fishing_ground_label")
        private val KEY_HOME_LAT = doublePreferencesKey("home_fishing_ground_lat")
        private val KEY_HOME_LNG = doublePreferencesKey("home_fishing_ground_lng")
        private val KEY_COUNTRY_CODE = stringPreferencesKey("country_code")

        // Defaults match the README's example home port (Chennai Coast). The user can change
        // these from SettingsScreen — they only apply if the user hasn't customised anything.
        const val DEFAULT_HOME_LABEL = "Chennai Coast"
        const val DEFAULT_HOME_LAT = 13.0827
        const val DEFAULT_HOME_LNG = 80.2707
        const val DEFAULT_COUNTRY_CODE = "+91"

        private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(DATASTORE_NAME)
    }
}

data class UserPrefs(
    val homeFishingGroundLabel: String,
    val homeFishingGroundLat: Double,
    val homeFishingGroundLng: Double,
    val countryCode: String
)