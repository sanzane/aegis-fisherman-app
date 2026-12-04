package com.aegis.fisherman.data.model

/**
 * Mirrors the ESP32's own four-state classification (AEGIS doc, Section 4):
 *  - NO_FIX  : GPS has no valid fix yet (the firmware sends "NOFIX" / zoneShort NO_FIX)
 *  - SAFE    : well inside the boundary
 *  - WARNING : close to the boundary
 *  - DANGER  : at or past the boundary
 *  - UNKNOWN : default for nulls / unrecognised strings (e.g. the BLE link is down)
 *
 * The boat unit transmits the *short* codes ("NOFIX", "SAFE", "WARN", "DANG") over BLE
 * (see transmitter_v3.ino :: zoneShort()), so fromString() has to accept both the short
 * and the long form for backwards compatibility.
 */
enum class ZoneStatus {
    NO_FIX, SAFE, WARNING, DANGER, UNKNOWN;

    companion object {
        fun fromString(value: String?): ZoneStatus = when (value?.uppercase()) {
            // Long form (matches the enum names / app doc)
            "SAFE" -> SAFE
            "WARNING" -> WARNING
            "DANGER" -> DANGER
            "NO_FIX" -> NO_FIX

            // Short form (matches ESP32 firmware's zoneShort() output in transmitter_v3.ino)
            "NOFIX" -> NO_FIX
            "WARN" -> WARNING
            "DANG" -> DANGER

            else -> UNKNOWN
        }

        /**
         * Tolerant matcher for partially-recovered zone strings. The firmware truncates
         * each notify at BLE_NOTIFY_MAX_PACKET=64 bytes, so the "zone" field often
         * arrives as e.g. "WAR" (truncated from "WARN") or "NOF" (truncated from
         * "NOFIX"). We match a prefix of any length ≥ 2 against the known short codes
         * so the UI shows the right banner colour instead of falling back to UNKNOWN.
         *
         * Returns null only if the prefix doesn't uniquely identify a single zone.
         */
        fun fromTruncatedString(value: String?): ZoneStatus? {
            if (value.isNullOrEmpty()) return null
            val upper = value.uppercase()
            // Try exact match first (handles closed strings).
            fromString(upper).takeIf { it != UNKNOWN }?.let { return it }
            // Prefix-match against known short codes.
            val candidates = listOf("SAFE", "WARN", "DANG", "NOFIX")
                .filter { it.startsWith(upper) && upper.length >= 2 }
            return when (candidates.size) {
                1 -> fromString(candidates.single())
                else -> null
            }
        }
    }
}

/** A single live reading received over BLE from the boat unit. */
data class BoatPosition(
    val latitude: Double,
    val longitude: Double,
    val zone: ZoneStatus,
    val distanceToBoundaryMeters: Double?,
    val speedKnots: Double?,
    val timestampEpochSec: Long
)

enum class BleConnectionState {
    DISCONNECTED, SCANNING, CONNECTING, CONNECTED, FAILED
}

/** One row of the on-phone trip log, built from every BLE reading received during a trip. */
data class TripLogEntry(
    val id: Long = 0,
    val tripId: String,
    val latitude: Double,
    val longitude: Double,
    val zone: ZoneStatus,
    val distanceToBoundaryMeters: Double?,
    val speedKnots: Double?,
    val timestampEpochSec: Long
)

/** Cached weather forecast, downloaded on shore before departure. */
data class WeatherSnapshot(
    val fetchedAtEpochSec: Long,
    val validForDate: String,          // e.g. "2026-08-01"
    val locationLabel: String,         // e.g. "Chennai Coast"
    val windSpeedKmh: Double,
    val windDirectionDeg: Int,
    val rainChancePercent: Int,
    val rainfallMm: Double,
    val temperatureC: Double,
    val seaSurfaceTempC: Double?,
    val waveHeightM: Double?,
    val advisory: String?              // e.g. "Small craft advisory" if issued
)

/** Bundled/downloadable species reference so fishermen can identify a legal, in-season catch. */
data class FishSpecies(
    val id: String,
    val commonName: String,
    val localName: String?,            // e.g. Tamil name
    val scientificName: String,
    val typicalDepthRangeM: String,    // e.g. "10-40 m"
    val season: String,                // e.g. "Nov - Feb"
    val notes: String?,
    val isRestrictedOrBanned: Boolean
)

/** A restricted or bordering maritime zone shown on the map and in the guide list. */
data class RestrictedZone(
    val id: String,
    val name: String,
    val type: RestrictedZoneType,
    val description: String,
    val boundaryPolygon: List<Pair<Double, Double>> // lat, lng vertices
)

enum class RestrictedZoneType {
    INTERNATIONAL_BOUNDARY, MARINE_PROTECTED_AREA, FISHING_BAN_SEASONAL, NAVAL_EXERCISE_AREA
}

/** Cached tide state from a future marine provider; the widget renders a placeholder until wired. */
data class TideSnapshot(
    val state: String,                  // e.g. "HIGH", "RISING", "FALLING", "LOW"
    val heightM: Double?,
    val nextEventEpochSec: Long?        // epoch seconds for the next high/low
)

/** SOS / helpline contact surfaced on the Guide tab. Country-code prefix is applied at dial time. */
data class EmergencyContact(
    val name: String,
    val number: String,                 // digits only, no "+" — country code is prepended when dialling
    val description: String
)
