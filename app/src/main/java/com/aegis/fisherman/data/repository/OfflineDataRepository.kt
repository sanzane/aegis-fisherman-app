package com.aegis.fisherman.data.repository

import android.content.Context
import com.aegis.fisherman.data.db.AegisDatabase
import com.aegis.fisherman.data.db.FishSpeciesEntity
import com.aegis.fisherman.data.db.RestrictedZoneEntity
import com.aegis.fisherman.data.model.FishSpecies
import com.aegis.fisherman.data.model.RestrictedZone
import com.aegis.fisherman.data.model.RestrictedZoneType
import com.aegis.fisherman.util.GeoUtils
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Fish species and restricted-zone reference data. Ships with a small bundled seed (assets/)
 * so the guide isn't empty on first install, and can be refreshed from a backend during the
 * "Before You Sail" sync once your team has a real data source (fisheries department feed, etc).
 */
class OfflineDataRepository(
    private val context: Context,
    private val db: AegisDatabase
) {
    private val gson = Gson()

    fun observeFishSpecies(): Flow<List<FishSpecies>> =
        db.fishSpeciesDao().getAll().map { list -> list.map { it.toModel() } }

    suspend fun getFishSpeciesCatalogue(): List<FishSpecies> = withContext(Dispatchers.IO) {
        if (db.fishSpeciesDao().count() == 0) {
            seedIfEmpty()
        }
        db.fishSpeciesDao().getAll().first().map { it.toModel() }
    }

    fun observeRestrictedZones(): Flow<List<RestrictedZone>> =
        db.restrictedZoneDao().getAll().map { list -> list.map { it.toModel() } }

    fun observeSavedSpots(): Flow<List<com.aegis.fisherman.data.db.SavedSpotEntity>> =
        db.savedSpotDao().getAll()

    suspend fun saveSpot(name: String, lat: Double, lng: Double, depth: Double?) = withContext(Dispatchers.IO) {
        db.savedSpotDao().insert(
            com.aegis.fisherman.data.db.SavedSpotEntity(
                name = name,
                latitude = lat,
                longitude = lng,
                depthMeters = depth,
                timestampEpochSec = java.time.Instant.now().epochSecond
            )
        )
    }

    suspend fun deleteSpot(id: Long) = withContext(Dispatchers.IO) {
        db.savedSpotDao().delete(id)
    }

    /** Updates the local DB from bundled assets. Call on every launch to sync with latest APK data. */
    suspend fun seedIfEmpty() = withContext(Dispatchers.IO) {
        // Always refresh from assets in this version to ensure the SIH dataset is loaded
        val fishJson = context.assets.open("fish_species_seed.json").bufferedReader().use { it.readText() }
        val fishType = object : TypeToken<List<FishSpeciesSeed>>() {}.type
        val fishSeed: List<FishSpeciesSeed> = gson.fromJson(fishJson, fishType)
        db.fishSpeciesDao().upsertAll(fishSeed.map { it.toEntity() })

        val zoneJson = context.assets.open("restricted_zones_seed.json").bufferedReader().use { it.readText() }
        val zoneType = object : TypeToken<List<RestrictedZoneSeed>>() {}.type
        val zoneSeed: List<RestrictedZoneSeed> = gson.fromJson(zoneJson, zoneType)
        db.restrictedZoneDao().upsertAll(zoneSeed.map { it.toEntity() })
    }

    // --- seed JSON shapes (kept separate from the DB entities so the bundled file format can
    // evolve independently of the schema) ---

    private data class FishSpeciesSeed(
        val id: String,
        val commonName: String,
        val localName: String?,
        val scientificName: String,
        val typicalDepthRangeM: String,
        val season: String,
        val notes: String?,
        val isRestrictedOrBanned: Boolean
    ) {
        fun toEntity() = FishSpeciesEntity(
            id, commonName, localName, scientificName, typicalDepthRangeM, season, notes, isRestrictedOrBanned
        )
    }

    private data class RestrictedZoneSeed(
        val id: String,
        val name: String,
        val type: String,
        val description: String,
        val boundaryPolygon: List<List<Double>>
    ) {
        fun toEntity() = RestrictedZoneEntity(
            id, name, type, description, GeoUtils.polygonToJson(boundaryPolygon.map { it[0] to it[1] })
        )
    }

    private fun FishSpeciesEntity.toModel() = FishSpecies(
        id, commonName, localName, scientificName, typicalDepthRangeM, season, notes, isRestrictedOrBanned
    )

    private fun RestrictedZoneEntity.toModel() = RestrictedZone(
        id, name,
        RestrictedZoneType.entries.find { it.name == type } ?: RestrictedZoneType.INTERNATIONAL_BOUNDARY,
        description,
        GeoUtils.polygonFromJson(polygonJson)
    )
}
