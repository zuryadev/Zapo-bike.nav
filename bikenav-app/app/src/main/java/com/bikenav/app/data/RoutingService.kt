package com.bikenav.app.data

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

data class RouteResult(
    val distanceM: Float,
    val durationS: Float,
    val steps: List<RouteStep>,
    val geometry: List<Pair<Double, Double>> // lat,lon
)

class RoutingService(private val context: Context? = null) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()
    private val prefs by lazy { context?.getSharedPreferences("bikenav_routes", Context.MODE_PRIVATE) }
    private val offlineEngine = OfflineRoutingEngine()
    @Volatile var offlineOnly: Boolean = false
    @Volatile var offlineGraphDir: java.io.File? = null

    fun loadOfflineGraph(dir: java.io.File?) {
        offlineGraphDir = dir
        if (dir != null) offlineEngine.load(dir)
    }

    suspend fun getRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? = withContext(Dispatchers.IO) {
        val cached = loadCached(fromLat, fromLon, toLat, toLon)
        // 1) Offline GraphHopper (if pack graph present)
        val gDir = offlineGraphDir
        val offlineRoutes = if (gDir != null) {
            try { if (!offlineEngine.isReady()) offlineEngine.load(gDir); offlineEngine.getRoutes(fromLat, fromLon, toLat, toLon) } catch (_: Exception) { emptyList() }
        } else emptyList()
        if (offlineRoutes.isNotEmpty()) {
            saveCached(fromLat, fromLon, toLat, toLon, offlineRoutes.first())
            return@withContext offlineRoutes.first()
        }

        // 2) Online OSRM if allowed
        val online = if (offlineOnly) null else try {
            val url = "https://router.project-osrm.org/route/v1/driving/$fromLon,$fromLat;$toLon,$toLat?overview=full&geometries=geojson&steps=true"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "BikeNavApp/1.0 (personal navigation display)")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null
                else {
                    val body = resp.body?.string()
                    if (body == null) null else parseOsrm(body)
                }
            }
        } catch (_: Exception) { null }

        val result = online ?: cached ?: buildOfflineRoute(fromLat, fromLon, toLat, toLon)
        if (online != null) saveCached(fromLat, fromLon, toLat, toLon, online)
        result
    }

    suspend fun getRouteOptions(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): List<RouteResult> = withContext(Dispatchers.IO) {
        val gDir = offlineGraphDir
        val offlineRoutes = if (gDir != null) {
            try { if (!offlineEngine.isReady()) offlineEngine.load(gDir); offlineEngine.getRoutes(fromLat, fromLon, toLat, toLon) } catch (_: Exception) { emptyList() }
        } else emptyList()
        if (offlineRoutes.isNotEmpty()) return@withContext offlineRoutes

        val primary = getRoute(fromLat, fromLon, toLat, toLon)
        if (primary != null) listOf(primary) else emptyList()
    }

    private fun cacheKey(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): String {
        fun q(v: Double) = String.format(Locale.US, "%.3f", v)
        return "${q(fromLat)},${q(fromLon)}->${q(toLat)},${q(toLon)}"
    }

    private fun loadCached(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult? {
        val p = prefs ?: return null
        val json = p.getString(cacheKey(fromLat, fromLon, toLat, toLon), null) ?: return null
        return try { gson.fromJson(json, RouteResult::class.java) } catch (_: Exception) { null }
    }

    private fun saveCached(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double, route: RouteResult) {
        val p = prefs ?: return
        try { p.edit().putString(cacheKey(fromLat, fromLon, toLat, toLon), gson.toJson(route)).apply() } catch (_: Exception) {}
    }

    private fun buildOfflineRoute(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): RouteResult {
        val dist = NavMath.distanceMeters(fromLat, fromLon, toLat, toLon)
        val bearing = NavMath.bearingDeg(fromLat, fromLon, toLat, toLon)
        val dir = NavMath.cardinal(bearing)
        val steps = listOf(
            RouteStep(
                instruction = "Head $dir toward destination",
                turn = "head",
                distanceM = dist,
                lat = fromLat, lon = fromLon,
                road = ""
            ),
            RouteStep(
                instruction = "Arrive at destination",
                turn = "arrive",
                distanceM = 0f,
                lat = toLat, lon = toLon,
                road = ""
            )
        )
        // simple straight geometry with intermediate points for map display
        val pts = ArrayList<Pair<Double, Double>>()
        val n = 20
        for (i in 0..n) {
            val t = i / n.toDouble()
            pts.add((fromLat + (toLat - fromLat) * t) to (fromLon + (toLon - fromLon) * t))
        }
        val duration = (dist / 8.33f) // ~30km/h rough
        return RouteResult(distanceM = dist, durationS = duration, steps = steps, geometry = pts)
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
        if (steps.isEmpty()) return null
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
