package com.bikenav.app.data

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PlaceResult(
    val name: String,
    val displayName: String,
    val lat: Double,
    val lon: Double
)

class PlaceSearch {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()

    private data class NominatimItem(
        @SerializedName("display_name") val displayName: String?,
        @SerializedName("lat") val lat: String?,
        @SerializedName("lon") val lon: String?,
        @SerializedName("name") val name: String?
    )

    suspend fun search(query: String, limit: Int = 5): List<PlaceResult> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val q = URLEncoder.encode(query, "UTF-8")
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&q=$q&limit=$limit"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "BikeNavApp/1.0 (personal navigation display)")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            val body = resp.body?.string() ?: return@withContext emptyList()
            val items = gson.fromJson(body, Array<NominatimItem>::class.java)?.toList().orEmpty()
            items.mapNotNull {
                val lat = it.lat?.toDoubleOrNull() ?: return@mapNotNull null
                val lon = it.lon?.toDoubleOrNull() ?: return@mapNotNull null
                val name = it.name?.takeIf { n -> n.isNotBlank() }
                    ?: it.displayName?.substringBefore(",")?.take(40)
                    ?: "Place"
                PlaceResult(name = name, displayName = it.displayName ?: name, lat = lat, lon = lon)
            }
        }
    }
}
