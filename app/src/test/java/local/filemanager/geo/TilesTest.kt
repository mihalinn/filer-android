package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPOutputStream

class TilesTest {
    private fun header(
        version: Int = 3, metaOffset: Long = 127, metaLen: Long = 0, internalComp: Int = 2, tileType: Int = 1,
        minZ: Int = 0, maxZ: Int = 14, bounds: DoubleArray = doubleArrayOf(139.0, 35.0, 140.0, 36.0), centerZ: Int = 10,
    ): ByteArray {
        val b = ByteBuffer.allocate(127).order(ByteOrder.LITTLE_ENDIAN)
        b.put("PMTiles".toByteArray(Charsets.ISO_8859_1)); b.put(version.toByte())
        b.position(24); b.putLong(metaOffset); b.putLong(metaLen)
        b.position(97); b.put(internalComp.toByte()); b.put(1); b.put(tileType.toByte()); b.put(minZ.toByte()); b.put(maxZ.toByte())
        b.putInt((bounds[0] * 1e7).toInt()); b.putInt((bounds[1] * 1e7).toInt()); b.putInt((bounds[2] * 1e7).toInt()); b.putInt((bounds[3] * 1e7).toInt())
        b.put(centerZ.toByte()); b.putInt(((bounds[0] + bounds[2]) / 2 * 1e7).toInt()); b.putInt(((bounds[1] + bounds[3]) / 2 * 1e7).toInt())
        return b.array()
    }

    private fun gz(s: String): ByteArray = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(s.toByteArray()) } }.toByteArray()

    private class Mem(val bytes: ByteArray) : RandomSource {
        override val size: Long = bytes.size.toLong()
        override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (pos >= size) return -1
            val n = minOf(len.toLong(), size - pos).toInt()
            System.arraycopy(bytes, pos.toInt(), buf, off, n)
            return n
        }
        override fun close() {}
    }

    @Test
    fun PMTilesのヘッダーを読む() {
        val h = PmtilesHeader.parse(header(metaOffset = 127, metaLen = 55, minZ = 2, maxZ = 15, bounds = doubleArrayOf(-122.5, 37.7, -122.3, 37.9)))
        assertEquals(127L, h.metadataOffset); assertEquals(55L, h.metadataLength)
        assertEquals(2, h.internalCompression); assertEquals(TileFormat.VECTOR, h.format)
        assertEquals(2, h.minZoom); assertEquals(15, h.maxZoom)
        assertEquals(-122.5, h.minLon, 1e-6); assertEquals(37.9, h.maxLat, 1e-6)
        assertEquals(10, h.centerZoom)
        assertEquals(TileFormat.PNG, PmtilesHeader.parse(header(tileType = 2)).format)
        assertEquals(TileFormat.WEBP, PmtilesHeader.parse(header(tileType = 4)).format)
        assertEquals(TileFormat.UNKNOWN, PmtilesHeader.parse(header(tileType = 0)).format)
    }

    @Test
    fun PMTilesでないものやバージョン違いは断る() {
        try { PmtilesHeader.parse(ByteArray(127)); fail() } catch (e: OpException) { }
        try { PmtilesHeader.parse(ByteArray(10)); fail() } catch (e: OpException) { }
        try { PmtilesHeader.parse(header(version = 2)); fail() } catch (e: OpException) { assertTrue(e.message!!.contains("2")) }
    }

    @Test
    fun PMTilesのメタデータからレイヤーと出典を読む() {
        val meta = gz("""{"name":"Protomaps Basemap","attribution":"© OpenStreetMap","vector_layers":[{"id":"earth"},{"id":"roads"},{"id":"water"},{"id":"places"}]}""")
        val file = header(metaOffset = 127, metaLen = meta.size.toLong()) + meta
        val info = Pmtiles.info(Mem(file))
        assertEquals(TileFormat.VECTOR, info.format)
        assertEquals(listOf("earth", "roads", "water", "places"), info.layers)
        assertEquals("© OpenStreetMap", info.attribution)
        assertEquals(TileSchema.PROTOMAPS, info.schema)
        assertEquals(139.0, info.bounds!![0], 1e-6)
        assertEquals(10.0, info.center!![2], 1e-9)
        assertEquals(14, info.maxZoom)
    }

    @Test
    fun メタデータが無くても開ける() {
        val info = Pmtiles.info(Mem(header(metaLen = 0)))
        assertTrue(info.layers.isEmpty())
        assertEquals(TileSchema.GENERIC, info.schema)
        assertNull(info.attribution)
    }

    @Test
    fun 圧縮なしのメタデータも読め_壊れていても落ちない() {
        val plain = """{"vector_layers":[{"id":"transportation"},{"id":"water"}]}""".toByteArray()
        val i1 = Pmtiles.info(Mem(header(metaLen = plain.size.toLong(), internalComp = 1) + plain))
        assertEquals(TileSchema.OPENMAPTILES, i1.schema)
        val bad = byteArrayOf(1, 2, 3, 4)
        val i2 = Pmtiles.info(Mem(header(metaLen = 4, internalComp = 2) + bad))
        assertTrue(i2.layers.isEmpty())
        // brotli・zstd は読まない
        val i3 = Pmtiles.info(Mem(header(metaLen = 4, internalComp = 3) + bad))
        assertTrue(i3.layers.isEmpty())
    }

    @Test
    fun 範囲が無いヘッダーは境界なしにする() {
        val info = Pmtiles.info(Mem(header(bounds = doubleArrayOf(0.0, 0.0, 0.0, 0.0))))
        assertNull(info.bounds); assertNull(info.center)
    }

    @Test
    fun ラスタのタイルは背景の描き方が要らない() {
        val info = Pmtiles.info(Mem(header(tileType = 2)))
        assertTrue(info.format.isRaster)
        assertEquals(TileSchema.GENERIC, info.schema)
    }

    @Test
    fun MBTilesのメタデータを読む() {
        val info = Mbtiles.info(
            mapOf(
                "name" to "tokyo", "format" to "pbf", "minzoom" to "0", "maxzoom" to "13",
                "bounds" to "139.5,35.5,140,36", "center" to "139.75,35.75,10", "attribution" to "© OSM",
                "json" to """{"vector_layers":[{"id":"water"},{"id":"transportation"},{"id":"place"}]}""",
            ),
            null, null,
        )
        assertEquals(TileFormat.VECTOR, info.format)
        assertEquals(TileSchema.OPENMAPTILES, info.schema)
        assertEquals(13, info.maxZoom)
        assertEquals(139.5, info.bounds!![0], 1e-9)
        assertEquals(10.0, info.center!![2], 1e-9)
        assertEquals("tokyo", info.name)
    }

    @Test
    fun MBTilesの形式と欠けた項目() {
        assertEquals(TileFormat.PNG, Mbtiles.info(mapOf("format" to "png"), 3, 9).format)
        assertEquals(TileFormat.JPEG, Mbtiles.info(mapOf("format" to "JPG"), null, null).format)
        val i = Mbtiles.info(mapOf("format" to "webp"), 3, 9)
        assertEquals(3, i.minZoom); assertEquals(9, i.maxZoom)
        assertNull(i.bounds)
        assertEquals(TileFormat.UNKNOWN, Mbtiles.info(emptyMap(), null, null).format)
        // 範囲が逆のものは使わない
        assertNull(Mbtiles.info(mapOf("bounds" to "140,36,139,35"), null, null).bounds)
    }

    @Test
    fun ファイルを位置指定で読む() {
        val f = java.io.File.createTempFile("frs", ".bin")
        try {
            f.writeBytes(ByteArray(1000) { (it % 251).toByte() })
            val src = FileRandomSource(f)
            assertEquals(1000L, src.size)
            val buf = ByteArray(10)
            assertEquals(10, src.readAt(500, buf, 0, 10))
            assertEquals((500 % 251).toByte(), buf[0])
            assertEquals(-1, src.readAt(1000, buf, 0, 10))
            assertEquals(5, src.readAt(995, buf, 0, 10))
            src.close()
        } finally { f.delete() }
    }
}
