package com.bikenav.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Looper
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class GpsTracker(context: Context) {
    private val client = LocationServices.getFusedLocationProviderClient(context)
    private val _state = MutableStateFlow(NavState())
    val state: StateFlow<NavState> = _state

    private var destination: Destination? = null
    private val guidance = GuidanceEngine()

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            val speedKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).coerceAtLeast(0f) else 0f
            val heading = if (loc.hasBearing()) loc.bearing else _state.value.headingDeg
            val g = guidance.compute(loc.latitude, loc.longitude, heading, true, destination)
            _state.value = _state.value.copy(
                lat = loc.latitude,
                lon = loc.longitude,
                speedKmh = speedKmh,
                headingDeg = NavMath.normalizeDeg(heading),
                accuracyM = if (loc.hasAccuracy()) loc.accuracy else 0f,
                hasFix = true,
                distanceM = g.distanceM,
                distNextM = g.distNextM,
                bearingDeg = g.bearingDeg,
                arrowDeg = g.arrowDeg,
                turn = g.turn,
                instruction = g.instruction,
                road = g.road,
                hasRoute = g.hasRoute,
                destination = destination
            )
        }
    }

    fun setRoute(route: RouteResult?) {
        guidance.setRoute(route)
        val s = _state.value
        val d = destination
        if (d != null) {
            val g = guidance.compute(s.lat, s.lon, s.headingDeg, s.hasFix, d)
            _state.value = s.copy(distanceM = g.distanceM, distNextM = g.distNextM, bearingDeg = g.bearingDeg, arrowDeg = g.arrowDeg, turn = g.turn, instruction = g.instruction, road = g.road, hasRoute = g.hasRoute)
        }
    }

    fun setDestination(dest: Destination?) {
        destination = dest
        guidance.clear()
        val s = _state.value
        if (dest != null && s.hasFix) {
            val g = guidance.compute(s.lat, s.lon, s.headingDeg, true, dest)
            _state.value = s.copy(destination = dest, distanceM = g.distanceM, distNextM = g.distNextM, bearingDeg = g.bearingDeg, arrowDeg = g.arrowDeg, turn = g.turn, instruction = g.instruction, road = g.road, hasRoute = false)
        } else if (dest != null) {
            _state.value = s.copy(destination = dest, distanceM = 0f, distNextM = 0f, bearingDeg = 0f, arrowDeg = 0f, turn = "head", instruction = "Waiting for GPS...", road = "", hasRoute = false)
        } else {
            _state.value = s.copy(destination = null, distanceM = 0f, distNextM = 0f, bearingDeg = 0f, arrowDeg = 0f, turn = "head", instruction = "Select a destination on map", road = "", hasRoute = false)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
            .setMinUpdateIntervalMillis(500L)
            .setWaitForAccurateLocation(false)
            .build()
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
    }

    fun stop() {
        client.removeLocationUpdates(callback)
    }
}
