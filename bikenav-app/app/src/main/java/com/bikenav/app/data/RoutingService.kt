package com.bikenav.app.data

import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class RouteResult(
    val distanceM: Float,
    val durationS: Float,
    val steps: List<RouteStep>,
    val geometry: List<Pair<Double, Double>> // lat,lon
)

class RoutingService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()

    suspend fun getRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? = withContext(Dispatchers.IO) {
        // OSRM expects lon,lat
        val url = "https://router.project-osrm.org/route/v1/driving/$fromLon,$fromLat;$toLon,$toLat?overview=full&geometries=geojson&steps=true"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "BikeNavApp/1.0 (personal navigation display)")
            .build()
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext null
                val body = resp.body?.string() ?: return@withContext null
                parseOsrm(body)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseOsrm(body: String): RouteResult? {
        val root = gson.fromJson(body, Map::class.java) ?: return null
        if (root["code"] != "Ok") return null
        val routes = root["routes"] as? List<*> ?: return null
        val route = routes.firstOrNull() as? Map<*, *> ?: return null
        val distance = (route["distance"] as? Number)?.toFloat() ?: 0f
        val duration = (route["duration"] as? Number)?.toFloat() ?: 0f
        val geometry = ((route["geometry"] as? Map<*, *>)?.get("coordinates") as? List<*>)?.mapNotNull { p ->
            val pair = p as? List<*> ?: return@mapNotNull null
            val lon = (pair.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
            val lat = (pair.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
            lat to lon
        } ?: emptyList()

        val steps = mutableListOf<RouteStep>()
        val legs = route["legs"] as? List<*> ?: emptyList<Any>()
        for (leg in legs) {
            val legMap = leg as? Map<*, *> ?: continue
            val legSteps = legMap["steps"] as? List<*> ?: continue
            for (s in legSteps) {
                val sm = s as? Map<*, *> ?: continue
                val maneuver = sm["maneuver"] as? Map<*, *>
                val type = maneuver?.get("type") as? String
                val modifier = maneuver?.get("modifier") as? String
                val loc = maneuver?.get("location") as? List<*>
                val mLon = (loc?.getOrNull(0) as? Number)?.toDouble() ?: 0.0
                val mLat = (loc?.getOrNull(1) as? Number)?.toDouble() ?: 0.0
                val name = (sm["name"] as? String).orEmpty()
                val dist = (sm["distance"] as? Number)?.toFloat() ?: 0f
                val turn = NavMath.turnFromModifier(modifier, type)
                val instruction = buildInstruction(type, modifier, name)
                steps.add(RouteStep(instruction = instruction, turn = turn, distanceM = dist, lat = mLat, lon = mLon, road = name))
            }
        }
        return RouteResult(distanceM = distance, durationS = duration, steps = steps, geometry = geometry)
    }

    private fun buildInstruction(type: String?, modifier: String?, name: String?): String {
        val road = name?.takeIf { it.isNotBlank() }
        val t = (type ?: "").lowercase()
        val m = (modifier ?: "").replace("_", " ")
        val base = when {
            t == "arrive" -> "Arrive at destination"
            t == "depart" -> if (m.isNotBlank()) "Head $m" else "Head out"
            m.isNotBlank() && t == "turn" -> "Turn $m"
            m.isNotBlank() && t == "merge" -> "Merge $m"
            m.isNotBlank() && t == "fork" -> "Keep $m"
            m.isNotBlank() && t == "end of road" -> "Turn $m"
            m.isNotBlank() && t == "roundabout" -> "Roundabout $m"
            m.isNotBlank() -> m.replaceFirstChar { it.uppercase() }
            t == "continue" -> "Continue straight"
            t == "new name" -> "Continue"
            else -> "Continue"
        }
        return if (road != null && t != "arrive") "$base onto $road" else base
    }
}
