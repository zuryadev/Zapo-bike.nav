package com.bikenav.app.data

import android.database.sqlite.SQLiteDatabase
import org.osmdroid.tileprovider.modules.IArchiveFile
import org.osmdroid.tileprovider.tilesource.ITileSource
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

/**
 * Minimal MBTiles reader for osmdroid.
 * MBTiles schema: tiles(zoom_level,tile_column,tile_row,tile_data) where tile_row is TMS.
 */
class MBTilesArchive : IArchiveFile {
    private var db: SQLiteDatabase? = null

    override fun init(pFile: File) {
        try { db = SQLiteDatabase.openDatabase(pFile.path, null, SQLiteDatabase.OPEN_READONLY) } catch (_: Exception) { db = null }
    }

    override fun getInputStream(pTileSource: ITileSource?, pTile: Long): InputStream? {
        val database = db ?: return null
        val z = org.osmdroid.util.MapTileIndex.getZoom(pTile)
        val x = org.osmdroid.util.MapTileIndex.getX(pTile)
        val y = org.osmdroid.util.MapTileIndex.getY(pTile)
        val tmsY = (1 shl z) - 1 - y
        return try {
            val c = database.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? LIMIT 1",
                arrayOf(z.toString(), x.toString(), tmsY.toString())
            )
            c.use { if (it.moveToFirst()) ByteArrayInputStream(it.getBlob(0)) else null }
        } catch (_: Exception) { null }
    }

    override fun close() { try { db?.close() } catch (_: Exception) {}; db = null }
    override fun getTileSources(): MutableSet<String> = mutableSetOf("mbtiles")
    override fun setIgnoreTileSource(pIgnoreTileSource: Boolean) {}
}
