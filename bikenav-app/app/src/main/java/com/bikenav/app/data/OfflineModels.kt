package com.bikenav.app.data

data class OfflinePack(
    val id: String = "",
    val name: String = "",
    val country: String = "",
    val type: String = "",
    val sizeMB: Int = 0,
    val description: String = "",
    val bbox: List<Double> = emptyList(),
    val files: PackFiles = PackFiles()
)

data class PackFiles(
    val mbtiles: String = "",
    val graph: String = "",
    val places: String = ""
)

data class PackManifest(
    val version: Int = 1,
    val packs: List<OfflinePack> = emptyList()
)

enum class PackState { NOT_DOWNLOADED, DOWNLOADING, DOWNLOADED, ERROR }

data class PackStatus(
    val id: String,
    val state: PackState,
    val progress: Float = 0f,
    val message: String = ""
)
