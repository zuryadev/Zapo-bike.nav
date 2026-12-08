package com.bikenav.app.data

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class Destination(
    val name: String,
    val lat: Double,
    val lon: Double
)

data class RouteStep(
    val instruction: String,
    val turn: String,      // straight|slight_left|left|sharp_left|slight_right|right|sharp_right|uturn|arrive|head
    val distanceM: Float,
    val lat: Double,
    val lon: Double,
    val road: String = ""
)

data class NavState(
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val speedKmh: Float = 0f,
    val headingDeg: Float = 0f,
    val accuracyM: Float = 0f,
    val hasFix: Boolean = false,
    val distanceM: Float = 0f,
    val distNextM: Float = 0f,
    val arrowDeg: Float = 0f,
    val bearingDeg: Float = 0f,
    val destination: Destination? = null,
    val turn: String = "head",
    val instruction: String = "Set a destination",
    val road: String = "",
    val hasRoute: Boolean = false
)

enum class LinkStatus { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class DisplayPayload(
    val lat: Double,
    val lon: Double,
    val spdKmh: Int,
    val hdg: Int,
    val distM: Int,
    val distNextM: Int,
    val arrowDeg: Int,
    val hasDest: Int,
    val fix: Int,
    val turn: String,
    val instr: String,
    val road: String,
    val ts: Long
)

object NavMath {
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2.0)
        return (2 * r * atan2(sqrt(a), sqrt(1 - a))).toFloat()
    }

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(Math.toRadians(lat2))
        val x = cos(Math.toRadians(lat1)) * sin(Math.toRadians(lat2)) -
            sin(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * cos(dLon)
        val brng = Math.toDegrees(atan2(y, x))
        return ((brng + 360) % 360).toFloat()
    }

    fun normalizeDeg(deg: Float): Float = ((deg % 360) + 360) % 360

    fun arrowToDestination(headingDeg: Float, bearing: Float): Float =
        normalizeDeg(bearing - headingDeg)

    fun formatDistance(meters: Float): String {
        return if (meters < 1000f) "${meters.roundToInt()} m" else String.format("%.2f km", meters / 1000f)
    }

    fun cardinal(deg: Float): String {
        val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return dirs[((normalizeDeg(deg) + 22.5f) / 45f).toInt() % 8]
    }

    fun turnFromModifier(modifier: String?, type: String?): String {
        val m = (modifier ?: "").lowercase()
        val t = (type ?: "").lowercase()
        return when {
            t == "arrive" -> "arrive"
            t == "depart" -> "head"
            m.contains("sharp left") -> "sharp_left"
            m.contains("sharp right") -> "sharp_right"
            m.contains("slight left") -> "slight_left"
            m.contains("slight right") -> "slight_right"
            m.contains("left") -> "left"
            m.contains("right") -> "right"
            m.contains("uturn") || m.contains("u-turn") -> "uturn"
            m.contains("straight") || t == "continue" || t == "new name" -> "straight"
            else -> "straight"
        }
    }

    fun turnLabel(turn: String): String = when (turn) {
        "left" -> "Turn left"
        "right" -> "Turn right"
        "slight_left" -> "Slight left"
        "slight_right" -> "Slight right"
        "sharp_left" -> "Sharp left"
        "sharp_right" -> "Sharp right"
        "uturn" -> "U-turn"
        "arrive" -> "Arrive"
        "head" -> "Head"
        else -> "Go straight"
    }
}
