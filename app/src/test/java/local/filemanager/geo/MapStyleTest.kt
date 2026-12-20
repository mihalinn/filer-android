package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapStyleTest {
    private fun info(format: TileFormat, layers: List<String>, attribution: String? = null) =
        TileInfo(format, 0, 14, doubleArrayOf(139.0, 35.0, 140.0, 36.0), doubleArrayOf(139.5, 35.5, 10.0), "n", null, attribution, layers)

    private val protomaps = info(TileFormat.VECTOR, listOf("earth", "roads", "water", "places", "buildings", "landuse", "natural", "boundaries"), "© OpenStreetMap")
    private val omt = info(TileFormat.VECTOR, listOf("water", "transportation", "place", "building", "landcover", "landuse", "park", "boundary", "waterway"))
    private val other = info(TileFormat.VECTOR, listOf("lakes", "my \"roads\"", "stops"))
    private val raster = info(TileFormat.PNG, emptyList())

    private fun parse(style: String) = Json.parse(style) as Map<*, *>

    /** 層が使う source・source-layer が、実際にあるかを調べて、層の id の一覧を返す。 */
    private fun check(style: String, baseLayers: List<String>): List<String> {
        val m = parse(style)
        assertEquals(8L, m["version"])
        val sources = m["sources"] as Map<*, *>
        val layers = m["layers"] as List<*>
        val ids = layers.map { (it as Map<*, *>)["id"] as String }
        assertEquals("層の id が重なっている", ids.size, ids.toSet().size)
        for (l in layers) {
            val lm = l as Map<*, *>
            val src = lm["source"] as String?
            if (src != null) {
                assertTrue("source $src がない", sources.containsKey(src))
                val sl = lm["source-layer"] as String?
                if (src == MapStyle.BASE_SOURCE && baseLayers.isNotEmpty() && sl != null) {
                    // 見つからない層を指していても描かれないだけだが、構成が分かっているときは全部あるはず
                    if (sl !in baseLayers) assertTrue("使わない層 $sl を指している(${lm["id"]})", false)
                }
            }
        }
        return ids
    }

    @Test
    fun 背景なしでは背景の色だけ() {
        val ids = check(MapStyle.build(null, null, false), emptyList())
        assertEquals(listOf("bg"), ids)
    }

    @Test
    fun 重ねるものだけでも描ける() {
        val s = MapStyle.build(null, "http://127.0.0.1:1/x/f0.geojson", true)
        val ids = check(s, emptyList())
        assertTrue(ids.containsAll(MapStyle.OVERLAY_LAYERS))
        val src = (parse(s)["sources"] as Map<*, *>)[MapStyle.OVERLAY_SOURCE] as Map<*, *>
        assertEquals("geojson", src["type"]); assertEquals("http://127.0.0.1:1/x/f0.geojson", src["data"])
    }

    @Test
    fun Protomapsの作りの背景() {
        val s = MapStyle.build(BaseMap("pmtiles://http://127.0.0.1:9/t/f1.pmtiles", protomaps), "http://127.0.0.1:9/t/f0.geojson", false)
        val ids = check(s, protomaps.layers)
        assertTrue(ids.any { it.startsWith("pm-road") } && ids.any { it == "pm-water" } && ids.any { it == "pm-place" })
        // 重ねるものは背景より上
        assertTrue(ids.indexOf("ov-line") > ids.indexOf("pm-place"))
        val base = (parse(s)["sources"] as Map<*, *>)[MapStyle.BASE_SOURCE] as Map<*, *>
        assertEquals("vector", base["type"])
        assertEquals("pmtiles://http://127.0.0.1:9/t/f1.pmtiles", base["url"])
        assertEquals("© OpenStreetMap", base["attribution"])
    }

    @Test
    fun OpenMapTilesの作りの背景() {
        val ids = check(MapStyle.build(BaseMap("mbtiles:///data/a.mbtiles", omt), null, true), omt.layers)
        assertTrue(ids.any { it.startsWith("omt-road") } && ids.contains("omt-water") && ids.contains("omt-place"))
    }

    @Test
    fun 構成が分からないベクタは全部の層を描く() {
        val s = MapStyle.build(BaseMap("pmtiles://x", other), null, false)
        val ids = check(s, other.layers)
        // 層ごとに、面・線・点の 3 つ
        assertEquals(1 + other.layers.size * 3, ids.size)
        // 引用符を含む層の名前も、正しい JSON になっている
        val layers = parse(s)["layers"] as List<*>
        assertTrue(layers.any { (it as Map<*, *>)["source-layer"] == "my \"roads\"" })
    }

    @Test
    fun ラスタの背景は画像の層() {
        val s = MapStyle.build(BaseMap("mbtiles:///a.mbtiles", raster), null, false)
        val ids = check(s, emptyList())
        assertEquals(listOf("bg", "base-raster"), ids)
        val base = (parse(s)["sources"] as Map<*, *>)[MapStyle.BASE_SOURCE] as Map<*, *>
        assertEquals("raster", base["type"]); assertEquals(256L, base["tileSize"])
    }

    @Test
    fun 暗い配色と明るい配色で背景色が違う() {
        val light = (parse(MapStyle.build(null, null, false))["layers"] as List<*>)[0] as Map<*, *>
        val dark = (parse(MapStyle.build(null, null, true))["layers"] as List<*>)[0] as Map<*, *>
        assertFalse((light["paint"] as Map<*, *>)["background-color"] == (dark["paint"] as Map<*, *>)["background-color"])
    }

    @Test
    fun 文字の書体と文字データの場所が入っている() {
        val s = MapStyle.build(BaseMap("pmtiles://x", protomaps), "http://x/y.geojson", false)
        assertEquals("asset://glyphs/{fontstack}/{range}.pbf", parse(s)["glyphs"])
        assertTrue(s.contains("\"${MapStyle.FONT}\""))
        // 同梱した文字データのフォルダ名と同じ
        assertTrue(java.io.File("src/main/assets/glyphs/${MapStyle.FONT}/0-255.pbf").isFile)
    }

    @Test
    fun パスは日本語や空白を直す() {
        assertEquals("/storage/emulated/0/%E5%9C%B0%E5%9B%B3/a%20b.mbtiles", MapStyle.encodePath("/storage/emulated/0/地図/a b.mbtiles"))
        assertEquals("/a/b-c_d.e~f", MapStyle.encodePath("/a/b-c_d.e~f"))
        assertEquals("%25", MapStyle.encodePath("%"))
    }

    @Test
    fun 層の色が全部正しい色の書き方() {
        val s = MapStyle.build(BaseMap("pmtiles://x", other), "http://x/y", true)
        val re = Regex("\"#[0-9a-f]{6}\"")
        val bad = Regex("\"#[0-9a-fA-F]*\"").findAll(s).map { it.value }.filter { !re.matches(it) }.toList()
        assertTrue("色の書き方が不正: $bad", bad.isEmpty())
    }
}
