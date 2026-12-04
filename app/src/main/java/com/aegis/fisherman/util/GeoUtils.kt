package com.aegis.fisherman.util

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object GeoUtils {
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val METERS_PER_SEC_TO_KNOTS = 1.9438445

    /** Great-circle distance between two points, in metres. */
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lng2 - lng1)

        val a = sin(dPhi / 2) * sin(dPhi / 2) +
            cos(phi1) * cos(phi2) * sin(dLambda / 2) * sin(dLambda / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_M * c
    }

    /**
     * Fallback speed estimate from two consecutive GPS fixes, used only when the ESP32 packet
     * doesn't include "speedKn" directly (see BleUuids.kt payload spec).
     *
     * Returns null for any input that doesn't look like a real vessel motion:
     *  - non-positive time delta (out-of-order or duplicate timestamps)
     *  - absurdly short deltas (≤ 250 ms — almost always a re-emitted packet, not a real fix)
     *  - absurdly long deltas (> 5 min — the boat unit likely rebooted between fixes, the
     *    computed number is meaningless)
     *  - result above [MAX_PLAUSIBLE_SPEED_KNOTS] (50 kn = ~25.7 m/s, comfortably faster than
     *    any fishing boat). The AEGIS firmware's DEMO_PROFILE advances the simulated GPS
     *    position every 100 ms, which without this cap produces readings like 7 700–20 000 kn.
     */
    fun speedKnotsBetween(
        lat1: Double, lng1: Double, tsSec1: Long,
        lat2: Double, lng2: Double, tsSec2: Long
    ): Double? {
        val dtSec = tsSec2 - tsSec1
        if (dtSec < MIN_SPEED_DT_SEC || dtSec > MAX_SPEED_DT_SEC) return null
        val distance = distanceMeters(lat1, lng1, lat2, lng2)
        val speedKnots = (distance / dtSec) * METERS_PER_SEC_TO_KNOTS
        return if (speedKnots > MAX_PLAUSIBLE_SPEED_KNOTS) null else speedKnots
    }

    /** Below 250 ms the result is dominated by BLE re-emission jitter, not real motion. */
    private const val MIN_SPEED_DT_SEC = 0.25
    /** Above 5 minutes we assume the boat rebooted and the number is meaningless. */
    private const val MAX_SPEED_DT_SEC = 300.0
    /** 50 kn is faster than any small-craft fishing vessel; anything beyond is treated as artifact. */
    private const val MAX_PLAUSIBLE_SPEED_KNOTS = 50.0

    /**
     * Initial compass bearing in degrees [0, 360) from point 1 to point 2, on the WGS84 sphere.
     * Used to derive the vessel's heading from consecutive fixes when the ESP32 doesn't send it.
     */
    fun bearingDegreesBetween(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lng2 - lng1)

        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        val bearing = Math.toDegrees(atan2(y, x))
        return (bearing + 360.0) % 360.0
    }

    /** Great-circle distance from a point to a closed/open polyline, in metres. */
    fun distanceToPolylineMeters(
        pointLat: Double, pointLng: Double,
        polyline: List<Pair<Double, Double>>
    ): Double {
        if (polyline.size < 2) return Double.POSITIVE_INFINITY
        var minDist = Double.POSITIVE_INFINITY
        for (i in 0 until polyline.size - 1) {
            val (lat1, lng1) = polyline[i]
            val (lat2, lng2) = polyline[i + 1]
            val dist = distanceToSegmentMeters(pointLat, pointLng, lat1, lng1, lat2, lng2)
            if (dist < minDist) minDist = dist
        }
        return minDist
    }

    /** Nearest point (lat, lng) on a polyline to the given point, or null if polyline is too short. */
    fun nearestPointOnPolyline(
        pointLat: Double, pointLng: Double,
        polyline: List<Pair<Double, Double>>
    ): Pair<Double, Double>? {
        if (polyline.size < 2) return null
        var bestDist = Double.POSITIVE_INFINITY
        var bestLat = polyline.first().first
        var bestLng = polyline.first().second
        for (i in 0 until polyline.size - 1) {
            val (lat1, lng1) = polyline[i]
            val (lat2, lng2) = polyline[i + 1]
            val (projLat, projLng) = nearestPointOnSegment(
                pointLat, pointLng, lat1, lng1, lat2, lng2
            )
            val dist = distanceMeters(pointLat, pointLng, projLat, projLng)
            if (dist < bestDist) {
                bestDist = dist
                bestLat = projLat
                bestLng = projLng
            }
        }
        return bestLat to bestLng
    }

    /** Project a point onto a great-circle segment using the spherical linear interpolation formula. */
    private fun nearestPointOnSegment(
        plat: Double, plng: Double,
        alat: Double, alng: Double,
        blat: Double, blng: Double
    ): Pair<Double, Double> {
        // Convert to 3D unit vectors and project onto the segment plane.
        val p = latLngToVector(plat, plng)
        val a = latLngToVector(alat, alng)
        val b = latLngToVector(blat, blng)
        val ab = b - a
        val ap = p - a
        val t = (ap dot ab) / (ab dot ab)
        val tc = t.coerceIn(0.0, 1.0)
        val proj = a + ab * tc
        proj.normalize()
        return vectorToLatLng(proj)
    }

    /** Distance from a point to a great-circle segment, in metres. */
    private fun distanceToSegmentMeters(
        plat: Double, plng: Double,
        alat: Double, alng: Double,
        blat: Double, blng: Double
    ): Double {
        val (projLat, projLng) = nearestPointOnSegment(plat, plng, alat, alng, blat, blng)
        return distanceMeters(plat, plng, projLat, projLng)
    }

    // Minimal 3D vector helpers for the great-circle projection math above.

    private data class Vec3(val x: Double, val y: Double, val z: Double) {
        operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
        operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
        infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
        fun normalize(): Vec3 {
            val len = sqrt(x * x + y * y + z * z)
            return if (len == 0.0) this else Vec3(x / len, y / len, z / len)
        }
    }

    private fun latLngToVector(lat: Double, lng: Double): Vec3 {
        val phi = Math.toRadians(lat)
        val lambda = Math.toRadians(lng)
        return Vec3(
            cos(phi) * cos(lambda),
            cos(phi) * sin(lambda),
            sin(phi)
        )
    }

    private fun vectorToLatLng(v: Vec3): Pair<Double, Double> {
        val lat = Math.toDegrees(asin_safe(v.z))
        val lng = Math.toDegrees(atan2(v.y, v.x))
        return lat to lng
    }

    private fun asin_safe(x: Double): Double {
        // Guard against floating-point values slightly outside [-1, 1]
        return asin(x.coerceIn(-1.0, 1.0))
    }

    /** Serialize a lat/lng polygon (as used by RestrictedZone) to a compact JSON string for Room. */
    fun polygonToJson(points: List<Pair<Double, Double>>): String =
        Gson().toJson(points.map { listOf(it.first, it.second) })

    fun polygonFromJson(json: String): List<Pair<Double, Double>> {
        val type = object : TypeToken<List<List<Double>>>() {}.type
        val raw: List<List<Double>> = try {
            Gson().fromJson(json, type)
        } catch (_: Exception) {
            // Fallback for the broken [{"first":..., "second":...}] format from previous versions
            val legacyType = object : TypeToken<List<Map<String, Double>>>() {}.type
            val legacyRaw: List<Map<String, Double>>? = try {
                Gson().fromJson(json, legacyType)
            } catch (_: Exception) {
                null
            }
            legacyRaw?.map { listOf(it["first"] ?: 0.0, it["second"] ?: 0.0) } ?: emptyList()
        } ?: emptyList()

        return raw.map { it[0] to it[1] }
    }
}
