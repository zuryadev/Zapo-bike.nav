package com.bikenav.app.data

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class OfflinePackManager(private val context: Context) {
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
    private val prefs = context.getSharedPreferences("bikenav", Context.MODE_PRIVATE)
    private val root = File(context.filesDir, "offline").also { it.mkdirs() }

    private val _manifest = MutableStateFlow(PackManifest())
    val manifest: StateFlow<PackManifest> = _manifest

    private val _statuses = MutableStateFlow<Map<String, PackStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, PackStatus>> = _statuses

    var manifestUrl: String =
        prefs.getString("manifest_url", DEFAULT_MANIFEST_URL) ?: DEFAULT_MANIFEST_URL

    fun getActivePackId(): String? = prefs.getString("active_pack", null)
    fun setActivePackId(id: String?) { prefs.edit().putString("active_pack", id).apply() }

    fun packDir(id: String): File = File(root, id)
    fun mbtilesFile(id: String): File = File(packDir(id), "$id.mbtiles")
    fun placesFile(id: String): File = File(packDir(id), "$id-places.db")
    fun graphDir(id: String): File = File(packDir(id), "graph")

    fun isDownloaded(id: String): Boolean {
        val d = packDir(id)
        if (!d.exists()) return false
        return mbtilesFile(id).exists() || placesFile(id).exists() || graphDir(id).exists()
    }

    fun activeMbtiles(): File? = getActivePackId()?.let { mbtilesFile(it) }?.takeIf { it.exists() }
    fun activePlacesDb(): File? = getActivePackId()?.let { placesFile(it) }?.takeIf { it.exists() }
    fun activeGraphDir(): File? = getActivePackId()?.let { graphDir(it) }?.takeIf { it.exists() }

    fun refreshStatuses() {
        val m = _manifest.value
        val map = m.packs.associate { p ->
            val state = when {
                _statuses.value[p.id]?.state == PackState.DOWNLOADING -> PackState.DOWNLOADING
                isDownloaded(p.id) -> PackState.DOWNLOADED
                else -> PackState.NOT_DOWNLOADED
            }
            p.id to (_statuses.value[p.id]?.copy(state = state) ?: PackStatus(p.id, state))
        }
        _statuses.value = map
    }

    suspend fun loadManifest(force: Boolean = false): PackManifest = withContext(Dispatchers.IO) {
        val cache = File(root, "manifest.json")
        if (cache.exists()) {
            try {
                val m = gson.fromJson(cache.readText(), PackManifest::class.java)
                if (m != null && m.packs.isNotEmpty()) {
                    _manifest.value = m
                    refreshStatuses()
                    if (!force) return@withContext m
                }
            } catch (_: Exception) {}
        }
        if (!force) {
            // Offline-first: don't hit network on startup; use built-in manifest.
            val builtIn = builtInManifest()
            _manifest.value = builtIn
            refreshStatuses()
            return@withContext builtIn
        }
        try {
            val req = Request.Builder().url(manifestUrl)
                .header("User-Agent", "BikeNavApp/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val body = resp.body?.string() ?: throw IllegalStateException("Empty manifest")
                cache.writeText(body)
                val m = gson.fromJson(body, PackManifest::class.java) ?: PackManifest()
                _manifest.value = m
                refreshStatuses()
                return@withContext m
            }
        } catch (_: Exception) {
            if (_manifest.value.packs.isEmpty()) {
                val builtIn = builtInManifest()
                _manifest.value = builtIn
            }
            refreshStatuses()
            return@withContext _manifest.value
        }
    }

    fun builtInManifest(): PackManifest = PackManifest(
        version = 1,
        packs = listOf(
            OfflinePack(
                id = "kerala", name = "Kerala (State)", country = "India", type = "state", sizeMB = 850,
                description = "Offline map + routing + places for Kerala",
                bbox = listOf(74.85, 8.18, 77.42, 12.80),
                files = PackFiles(
                    mbtiles = "https://github.com/zuryadev/Zapo-bike.nav/releases/download/offline-packs/kerala.mbtiles",
                    graph = "https://github.com/zuryadev/Zapo-bike.nav/releases/download/offline-packs/kerala-graph.zip",
                    places = "https://github.com/zuryadev/Zapo-bike.nav/releases/download/offline-packs/kerala-places.db"
                )
            ),
            OfflinePack(
                id = "alappuzha", name = "Alappuzha (District)", country = "India", type = "district", sizeMB = 180,
                description = "Offline map + routing + places for Alappuzha district",
                bbox = listOf(76.20, 9.05, 76.70, 9.90),
                files = PackFiles(
                    mbtiles = "https://github.com/zuryadev/Zapo-bike.nav/releases/download/offline-packs/alappuzha.mbtiles",
                    graph = "https://github.com/zuryadev/Zapo-bike.nav/releases/download/offline-packs/alappuzha-graph.zip",
                    places = "https://github.com/zuryadev/Zapo-bike.nav/releases/download/offline-packs/alappuzha-places.db"
                )
            )
        )
    )

    suspend fun downloadPack(pack: OfflinePack, onProgress: (Float, String) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        val dir = packDir(pack.id).also { it.mkdirs() }
        updateStatus(pack.id, PackState.DOWNLOADING, 0f, "Starting...")
        try {
            val tasks = mutableListOf<Pair<String, File>>()
            if (pack.files.mbtiles.isNotBlank()) tasks += pack.files.mbtiles to mbtilesFile(pack.id)
            if (pack.files.places.isNotBlank()) tasks += pack.files.places to placesFile(pack.id)
            if (pack.files.graph.isNotBlank()) tasks += pack.files.graph to File(dir, "${pack.id}-graph.zip")

            val total = tasks.size.coerceAtLeast(1)
            tasks.forEachIndexed { idx, (url, dest) ->
                val label = when {
                    dest.name.endsWith(".mbtiles") -> "Downloading map..."
                    dest.name.endsWith(".db") -> "Downloading places..."
                    else -> "Downloading routing..."
                }
                updateStatus(pack.id, PackState.DOWNLOADING, idx.toFloat() / total, label)
                onProgress(idx.toFloat() / total, label)
                downloadFile(url, dest) { p ->
                    val overall = (idx + p) / total
                    updateStatus(pack.id, PackState.DOWNLOADING, overall, label)
                    onProgress(overall, label)
                }
            }
            val graphZip = File(dir, "${pack.id}-graph.zip")
            if (graphZip.exists()) {
                updateStatus(pack.id, PackState.DOWNLOADING, 0.95f, "Extracting routing...")
                unzip(graphZip, graphDir(pack.id))
                graphZip.delete()
            }
            updateStatus(pack.id, PackState.DOWNLOADED, 1f, "Ready offline")
            if (getActivePackId() == null) setActivePackId(pack.id)
        } catch (e: Exception) {
            updateStatus(pack.id, PackState.ERROR, 0f, e.message ?: "Download failed")
            throw e
        }
    }

    private fun updateStatus(id: String, state: PackState, progress: Float, msg: String) {
        val m = _statuses.value.toMutableMap()
        m[id] = PackStatus(id, state, progress, msg)
        _statuses.value = m
    }

    private fun downloadFile(url: String, dest: File, onProgress: (Float) -> Unit) {
        val req = Request.Builder().url(url).header("User-Agent", "BikeNavApp/1.0").build()
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} for ${dest.name}. Pack asset not published at: ${url}")
                val body = resp.body ?: throw IllegalStateException("Empty body for ${dest.name}")
                val total = body.contentLength().coerceAtLeast(1L)
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(8192)
                        var read: Int
                        var done = 0L
                        var last = 0L
                        while (input.read(buf).also { read = it } != -1) {
                            out.write(buf, 0, read)
                            done += read
                            val now = System.currentTimeMillis()
                            if (now - last > 400) { onProgress(done.toFloat() / total.toFloat()); last = now }
                        }
                    }
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            onProgress(1f)
        } catch (e: Exception) {
            tmp.delete()
            throw IllegalStateException("${e.message ?: "Download failed"} (${dest.name})", e)
        }
    }

    private fun unzip(zipFile: File, targetDir: File) {
        if (!targetDir.exists()) targetDir.mkdirs()
        java.util.zip.ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            val buf = ByteArray(8192)
            while (entry != null) {
                val outFile = File(targetDir, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        var n: Int
                        while (zis.read(buf).also { n = it } > 0) out.write(buf, 0, n)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    fun deletePack(id: String) {
        packDir(id).deleteRecursively()
        if (getActivePackId() == id) setActivePackId(null)
        refreshStatuses()
    }

    companion object {
        const val DEFAULT_MANIFEST_URL =
            "https://raw.githubusercontent.com/zuryadev/Zapo-bike.nav/main/offline-packs/manifest.json"
    }
}
