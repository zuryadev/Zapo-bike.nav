package com.bikenav.app.data

import android.content.Context
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class PlaceResult(
    val name: String,
    val displayName: String,
    val lat: Double,
    val lon: Double
)

class PlaceSearch(private val context: Context? = null) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()
    private val prefs by lazy { context?.getSharedPreferences("bikenav_places", Context.MODE_PRIVATE) }
    private val offline = OfflinePlaceSearch()
    var offlineDbFile: java.io.File? = null
    var offlineOnly: Boolean = false

    private data class NominatimItem(
        @SerializedName("display_name") val displayName: String?,
        @SerializedName("lat") val lat: String?,
        @SerializedName("lon") val lon: String?,
        @SerializedName("name") val name: String?
    )

    suspend fun search(query: String, limit: Int = 5): List<PlaceResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val coord = parseCoord(query)
        val local = searchLocal(query, limit)
        val pack = try { offline.search(offlineDbFile, query, limit) } catch (_: Exception) { emptyList() }
        val online = if (offlineOnly) emptyList() else try { searchOnline(query, limit) } catch (_: Exception) { emptyList() }
        val merged = LinkedHashMap<String, PlaceResult>()
        (listOfNotNull(coord) + local + pack + online).forEach { p ->
            val k = String.format(Locale.US, "%.5f,%.5f,%s", p.lat, p.lon, p.name.lowercase(Locale.US))
            if (!merged.containsKey(k)) merged[k] = p
        }
        val out = merged.values.toList().take(limit)
        if (online.isNotEmpty()) cacheResults(query, online)
        if (pack.isNotEmpty()) cacheResults(query, pack)
        out
    }

    private fun parseCoord(q: String): PlaceResult? {
        val m = Regex("(-?\\d{1,2}(?:\\.\\d+)?)\\s*[ ,]\\s*(-?\\d{1,3}(?:\\.\\d+)?)").find(q.trim()) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val name = String.format(Locale.US, "%.5f, %.5f", lat, lon)
        return PlaceResult(name = "Coordinates", displayName = name, lat = lat, lon = lon)
    }

    private fun searchOnline(query: String, limit: Int): List<PlaceResult> {
        val q = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&q=$q&limit=$limit"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "BikeNavApp/1.0 (personal navigation display)")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val body = resp.body?.string() ?: return emptyList()
            val items = gson.fromJson(body, Array<NominatimItem>::class.java)?.toList().orEmpty()
            return items.mapNotNull {
                val lat = it.lat?.toDoubleOrNull() ?: return@mapNotNull null
                val lon = it.lon?.toDoubleOrNull() ?: return@mapNotNull null
                val name = it.name?.takeIf { n -> n.isNotBlank() }
                    ?: it.displayName?.substringBefore(",")?.take(40)
                    ?: "Place"
                PlaceResult(name = name, displayName = it.displayName ?: name, lat = lat, lon = lon)
            }
        }
    }

    fun rememberPlace(p: PlaceResult) { cacheResults(p.name, listOf(p)) }
    fun hasOfflineData(): Boolean = (offlineDbFile?.exists() == true) || loadCache().isNotEmpty()

    private fun cacheResults(query: String, results: List<PlaceResult>) {
        val p = prefs ?: return
        val all = loadCache().toMutableList()
        for (r in results) {
            all.removeAll { it.lat == r.lat && it.lon == r.lon && it.name.equals(r.name, true) }
            all.add(0, r)
        }
        // keep bounded
        val trimmed = all.take(80)
        try {
            p.edit().putString("places", gson.toJson(trimmed)).apply()
            // also store query->name hint for offline lookup
            val key = "q_" + query.trim().lowercase(Locale.US).take(40)
            p.edit().putString(key, gson.toJson(results.take(5))).apply()
        } catch (_: Exception) {}
    }

    private fun loadCache(): List<PlaceResult> {
        val p = prefs ?: return emptyList()
        val json = p.getString("places", null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<PlaceResult>>() {}.type
            gson.fromJson<List<PlaceResult>>(json, type) ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    private fun searchLocal(query: String, limit: Int): List<PlaceResult> {
        val p = prefs ?: return emptyList()
        val q = query.trim().lowercase(Locale.US)
        // exact query cache first
        val qJson = p.getString("q_" + q.take(40), null)
        if (qJson != null) {
            try {
                val type = object : TypeToken<List<PlaceResult>>() {}.type
                val exact = gson.fromJson<List<PlaceResult>>(qJson, type) ?: emptyList()
                if (exact.isNotEmpty()) return exact.take(limit)
            } catch (_: Exception) {}
        }
        // fuzzy over cached/saved places
        val all = loadCache()
        return all.filter {
            it.name.lowercase(Locale.US).contains(q) || it.displayName.lowercase(Locale.US).contains(q)
        }.take(limit)
    }
}
