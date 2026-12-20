package local.filemanager

/** MBTiles の metadata 表の中身から、TileInfo を作る(SQLite を開く部分は MapLoad にある)。 */
object Mbtiles {
    fun info(meta: Map<String, String>, tileMinZoom: Int?, tileMaxZoom: Int?): TileInfo {
        val format = when (meta["format"]?.lowercase()) {
            "pbf", "mvt" -> TileFormat.VECTOR
            "png" -> TileFormat.PNG
            "jpg", "jpeg" -> TileFormat.JPEG
            "webp" -> TileFormat.WEBP
            "avif" -> TileFormat.AVIF
            else -> TileFormat.UNKNOWN
        }
        // 「json」の項目に、レイヤーの一覧(vector_layers)が入っている
        val json = meta["json"]?.let { runLogged("Mbtiles") { Json.parse(it) as? Map<*, *> }.getOrNull() } ?: emptyMap<String, Any?>()
        val merged = LinkedHashMap<String, Any?>()
        for ((k, v) in json) if (k is String) merged[k] = v
        for ((k, v) in meta) if (k != "json") merged[k] = v
        fun nums(s: String?, n: Int): DoubleArray? {
            val p = s?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() } ?: return null
            return if (p.size >= n) p.toDoubleArray() else null
        }
        val bounds = nums(meta["bounds"], 4)?.takeIf { it[2] > it[0] && it[3] > it[1] }
        val center = nums(meta["center"], 3)
        val minZ = meta["minzoom"]?.trim()?.toIntOrNull() ?: tileMinZoom ?: 0
        val maxZ = meta["maxzoom"]?.trim()?.toIntOrNull() ?: tileMaxZoom ?: 14
        return TileInfo.fromJson(merged, format, minZ, maxZ, bounds, center)
    }
}
