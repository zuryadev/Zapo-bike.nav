package com.bikenav.app.data

import java.io.File

/**
 * Offline GraphHopper routing hook.
 * Real on-device GH routing requires a per-region graph built with matching GH version.
 * This class safely reports unavailable when no compatible graph runtime/graph is present,
 * so the app falls back to straight-line offline guidance and cached routes.
 *
 * TODO: enable full GraphHopper graph loading once pack graph build pipeline is published.
 */
class OfflineRoutingEngine {
    @Volatile private var ready = false
    @Volatile private var loadedPath: String? = null

    fun isReady(): Boolean = ready

    @Synchronized
    fun load(graphDir: File): Boolean {
        if (!graphDir.exists()) { ready = false; loadedPath = null; return false }
        val ok = File(graphDir, "properties").exists() || File(graphDir, "nodes").exists() || graphDir.listFiles()?.isNotEmpty() == true
        // Graph not wired in this build (dependency/graph-version packaging pending).
        ready = false
        loadedPath = if (ok) graphDir.absolutePath else null
        return false
    }

    fun getRoutes(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): List<RouteResult> {
        return emptyList()
    }
}
