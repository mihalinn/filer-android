package local.filemanager

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/** タイルの種類。 */
enum class TileFormat { VECTOR, PNG, JPEG, WEBP, AVIF, UNKNOWN;

    val isRaster: Boolean get() = this == PNG || this == JPEG || this == WEBP || this == AVIF
}

/** ベクタタイルの作りの種類。描き方の選び方に使う。 */
enum class TileSchema { PROTOMAPS, OPENMAPTILES, GENERIC }

/** PMTiles・MBTiles の中の情報(TileJSON と同じ項目)。 */
class TileInfo(
    val format: TileFormat,
    val minZoom: Int,
    val maxZoom: Int,
    /** 西, 南, 東, 北。分からなければ null */
    val bounds: DoubleArray?,
    /** 経度, 緯度, ズーム。分からなければ null */
    val center: DoubleArray?,
    val name: String?,
    val description: String?,
    val attribution: String?,
    /** ベクタタイルのレイヤー名 */
    val layers: List<String>,
) {
    val schema: TileSchema = when {
        format != TileFormat.VECTOR -> TileSchema.GENERIC
        "earth" in layers && "roads" in layers -> TileSchema.PROTOMAPS
        "transportation" in layers && "water" in layers -> TileSchema.OPENMAPTILES
        else -> TileSchema.GENERIC
    }

    companion object {
        /** TileJSON の形(PMTiles のメタデータ、MBTiles の metadata の項目を並べたもの)から作る。 */
        fun fromJson(m: Map<*, *>, format: TileFormat, minZoom: Int, maxZoom: Int, bounds: DoubleArray?, center: DoubleArray?): TileInfo {
            fun str(k: String) = (m[k] as? String)?.takeIf { it.isNotBlank() }
            val layers = (m["vector_layers"] as? List<*>)?.mapNotNull { ((it as? Map<*, *>)?.get("id") as? String) } ?: emptyList()
            return TileInfo(format, minZoom, maxZoom, bounds, center, str("name"), str("description"), str("attribution"), layers)
        }
    }
}

/** PMTiles(v3)のヘッダーの読み取り。 */
class PmtilesHeader(
    val metadataOffset: Long,
    val metadataLength: Long,
    val internalCompression: Int,
    val tileCompression: Int,
    val tileType: Int,
    val minZoom: Int,
    val maxZoom: Int,
    val minLon: Double,
    val minLat: Double,
    val maxLon: Double,
    val maxLat: Double,
    val centerZoom: Int,
    val centerLon: Double,
    val centerLat: Double,
) {
    val format: TileFormat get() = when (tileType) {
        1 -> TileFormat.VECTOR
        2 -> TileFormat.PNG
        3 -> TileFormat.JPEG
        4 -> TileFormat.WEBP
        5 -> TileFormat.AVIF
        else -> TileFormat.UNKNOWN
    }

    companion object {
        const val SIZE = 127

        fun parse(b: ByteArray): PmtilesHeader {
            if (b.size < SIZE || String(b, 0, 7, Charsets.ISO_8859_1) != "PMTiles") throw OpException(Txt(R.string.geo_not_pmtiles))
            if (b[7].toInt() != 3) throw OpException(Txt(R.string.geo_pmtiles_version, b[7].toInt()))
            fun u64(o: Int): Long {
                var v = 0L
                for (i in 7 downTo 0) v = (v shl 8) or (b[o + i].toLong() and 0xff)
                return v
            }
            fun i32(o: Int): Int = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or ((b[o + 2].toInt() and 0xff) shl 16) or ((b[o + 3].toInt() and 0xff) shl 24)
            fun deg(o: Int) = i32(o) / 1e7
            return PmtilesHeader(
                metadataOffset = u64(24), metadataLength = u64(32),
                internalCompression = b[97].toInt() and 0xff, tileCompression = b[98].toInt() and 0xff, tileType = b[99].toInt() and 0xff,
                minZoom = b[100].toInt() and 0xff, maxZoom = b[101].toInt() and 0xff,
                minLon = deg(102), minLat = deg(106), maxLon = deg(110), maxLat = deg(114),
                centerZoom = b[118].toInt() and 0xff, centerLon = deg(119), centerLat = deg(123),
            )
        }
    }
}

object Pmtiles {
    /** 一度に読むメタデータの上限(これより大きいものは読まない) */
    private const val MAX_METADATA = 4 * 1024 * 1024

    fun info(src: RandomSource): TileInfo {
        val head = ByteArray(PmtilesHeader.SIZE)
        if (readFully(src, 0, head) < PmtilesHeader.SIZE) throw OpException(Txt(R.string.geo_not_pmtiles))
        val h = PmtilesHeader.parse(head)
        var meta: Map<*, *> = emptyMap<String, Any?>()
        if (h.metadataLength in 1..MAX_METADATA) {
            val raw = ByteArray(h.metadataLength.toInt())
            if (readFully(src, h.metadataOffset, raw) == raw.size) {
                val bytes = when (h.internalCompression) {
                    2 -> runLogged("Pmtiles") { GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() } }.getOrNull()
                    0, 1 -> raw
                    else -> null            // brotli・zstd は読まない(メタデータが無いものとして続ける)
                }
                if (bytes != null) meta = runLogged("Pmtiles") { Json.parse(String(bytes, Charsets.UTF_8)) as? Map<*, *> }.getOrNull() ?: emptyMap<String, Any?>()
            }
        }
        val hasBounds = h.maxLon > h.minLon && h.maxLat > h.minLat
        return TileInfo.fromJson(
            meta, h.format, h.minZoom, h.maxZoom,
            if (hasBounds) doubleArrayOf(h.minLon, h.minLat, h.maxLon, h.maxLat) else null,
            if (hasBounds) doubleArrayOf(h.centerLon, h.centerLat, h.centerZoom.toDouble()) else null,
        )
    }

    private fun readFully(src: RandomSource, pos: Long, buf: ByteArray): Int {
        var got = 0
        while (got < buf.size) {
            val n = src.readAt(pos + got, buf, got, buf.size - got)
            if (n <= 0) break
            got += n
        }
        return got
    }
}
