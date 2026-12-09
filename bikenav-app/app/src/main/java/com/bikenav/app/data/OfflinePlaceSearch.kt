package com.bikenav.app.data

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.Locale

class OfflinePlaceSearch {
    fun search(dbFile: File?, query: String, limit: Int = 8): List<PlaceResult> {
        if (dbFile == null || !dbFile.exists() || query.isBlank()) return emptyList()
        val q = query.trim().lowercase(Locale.US)
        val out = mutableListOf<PlaceResult>()
        var db: SQLiteDatabase? = null
        try {
            db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
            // try FTS table first
            out += queryFts(db, q, limit)
            if (out.isEmpty()) out += queryLike(db, q, limit)
        } catch (_: Exception) {
        } finally {
            try { db?.close() } catch (_: Exception) {}
        }
        // dedupe
        val seen = HashSet<String>()
        return out.filter {
            val k = String.format(Locale.US, "%.5f,%.5f,%s", it.lat, it.lon, it.name.lowercase(Locale.US))
            if (seen.contains(k)) false else { seen.add(k); true }
        }.take(limit)
    }

    private fun queryFts(db: SQLiteDatabase, q: String, limit: Int): List<PlaceResult> {
        val out = mutableListOf<PlaceResult>()
        val tables = listOf("places_fts", "places")
        for (t in tables) {
            try {
                val safe = q.replace("\"", "").replace("'", "")
                val sql = "SELECT name, lat, lon, display_name FROM $t WHERE $t MATCH ? LIMIT $limit"
                // FTS5/4 match syntax; if not fts this will throw and we fallback
                val c = db.rawQuery(sql, arrayOf("$safe*"))
                c.use {
                    while (it.moveToNext()) {
                        val name = it.getString(0) ?: "Place"
                        val lat = it.getDouble(1)
                        val lon = it.getDouble(2)
                        val dn = if (it.columnCount > 3) (it.getString(3) ?: name) else name
                        out.add(PlaceResult(name = name, displayName = dn, lat = lat, lon = lon))
                    }
                }
                if (out.isNotEmpty()) return out
            } catch (_: Exception) { }
        }
        return out
    }

    private fun queryLike(db: SQLiteDatabase, q: String, limit: Int): List<PlaceResult> {
        val out = mutableListOf<PlaceResult>()
        val candidates = listOf(
            "SELECT name, lat, lon, COALESCE(display_name,name) FROM places WHERE lower(name) LIKE ? OR lower(display_name) LIKE ? LIMIT $limit",
            "SELECT name, lat, lon, name FROM places WHERE lower(name) LIKE ? LIMIT $limit"
        )
        for (sql in candidates) {
            try {
                val args = if (sql.count { it == '?' } == 2) arrayOf("%$q%", "%$q%") else arrayOf("%$q%")
                val c = db.rawQuery(sql, args)
                c.use {
                    while (it.moveToNext()) {
                        val name = it.getString(0) ?: "Place"
                        val lat = it.getDouble(1)
                        val lon = it.getDouble(2)
                        val dn = it.getString(3) ?: name
                        out.add(PlaceResult(name = name, displayName = dn, lat = lat, lon = lon))
                    }
                }
                if (out.isNotEmpty()) return out
            } catch (_: Exception) {}
        }
        return out
    }
}
