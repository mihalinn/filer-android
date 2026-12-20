package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoOutTest {
    private fun num(v: Double) = StringBuilder().also { GeoJsonOut.num(it, v) }.toString()

    @Test
    fun 数の書き方は指数にならず余分な0もない() {
        assertEquals("139.6917", num(139.6917))
        assertEquals("0", num(0.0))
        assertEquals("-0.5", num(-0.5))
        assertEquals("35", num(35.0))
        assertEquals("0.0000001", num(0.0000001))
        assertEquals("-122.4194155", num(-122.41941554))
        assertEquals("1", num(0.99999999))
        assertEquals("0", num(Double.NaN))
        assertEquals("0", num(-0.00000001))
    }

    @Test
    fun 文字は引用符と制御文字を逃がす() {
        val sb = StringBuilder()
        GeoJsonOut.string(sb, "a\"b\\c\nd\te\u0001日本")
        assertEquals("\"a\\\"b\\\\c\\nd\\te\\u0001日本\"", sb.toString())
    }

    private fun sample() = GeoDoc(
        "t",
        listOf(
            GeoFeature("駅 \"北口\"", "説明", GeoKind.WAYPOINT, listOf(GeoShape.Point(139.77, 35.68))),
            GeoFeature("道", null, GeoKind.TRACK, listOf(GeoShape.Line(Coords.Builder().also { it.add(139.0, 35.0); it.add(139.1, 35.1) }.build()))),
            GeoFeature("面", null, GeoKind.SHAPE, listOf(GeoShape.Polygon(listOf(Coords.Builder().also { it.add(0.0, 0.0); it.add(1.0, 0.0); it.add(1.0, 1.0); it.add(0.0, 0.0) }.build()))), "#123456", "A / B", mapOf("種別" to "公園")),
            GeoFeature("道2", null, GeoKind.TRACK, listOf(GeoShape.Line(Coords.Builder().also { it.add(1.0, 1.0); it.add(2.0, 2.0) }.build()))),
        ),
    )

    @Test
    fun GeoJSONとして読み返せる() {
        val text = GeoJsonOut.toString(sample())
        val root = Json.parse(text) as Map<*, *>
        assertEquals("FeatureCollection", root["type"])
        val fs = root["features"] as List<*>
        assertEquals(4, fs.size)
        val p0 = (fs[0] as Map<*, *>)["properties"] as Map<*, *>
        assertEquals("駅 \"北口\"", p0["name"])
        assertEquals("waypoint", p0["_k"])
        val g1 = (fs[1] as Map<*, *>)["geometry"] as Map<*, *>
        assertEquals("LineString", g1["type"])
        assertEquals(2, (g1["coordinates"] as List<*>).size)
        val p2 = (fs[2] as Map<*, *>)["properties"] as Map<*, *>
        assertEquals("#123456", p2["_c"])
        assertEquals("A / B", p2["folder"])
        assertEquals("公園", p2["p_種別"])
        assertEquals("Polygon", ((fs[2] as Map<*, *>)["geometry"] as Map<*, *>)["type"])
    }

    @Test
    fun 色の決まっていない線には順に別の色が付く() {
        val fs = (Json.parse(GeoJsonOut.toString(sample())) as Map<*, *>)["features"] as List<*>
        val c1 = ((fs[1] as Map<*, *>)["properties"] as Map<*, *>)["_c"]
        val c3 = ((fs[3] as Map<*, *>)["properties"] as Map<*, *>)["_c"]
        assertTrue(c1 != c3)
        assertEquals(GeoJsonOut.PALETTE[0], c1)
        // 地点は赤
        assertEquals("#e53935", ((fs[0] as Map<*, *>)["properties"] as Map<*, *>)["_c"])
    }

    @Test
    fun 点の印の色は点がある地物の色だけ() {
        val colors = GeoJsonOut.pointColors(sample())
        // 地点(赤)だけ。線と面の色は含めない
        assertEquals(setOf("#e53935"), colors)
        val doc = GeoDoc(null, listOf(
            GeoFeature("a", null, GeoKind.WAYPOINT, listOf(GeoShape.Point(1.0, 2.0)), "#112233"),
            GeoFeature("b", null, GeoKind.SHAPE, listOf(GeoShape.Point(1.0, 2.0))),
        ))
        // 色の決まっていない点以外の地物には、パレットの先頭が付く
        assertEquals(setOf("#112233", GeoJsonOut.PALETTE[0]), GeoJsonOut.pointColors(doc))
    }

    @Test
    fun 空の文書でも正しいJSON() {
        val root = Json.parse(GeoJsonOut.toString(GeoDoc(null, emptyList()))) as Map<*, *>
        assertEquals(0, (root["features"] as List<*>).size)
    }

    @Test
    fun 読んだものを書いて読み直しても同じ() {
        val src = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"name":"n"},"geometry":{"type":"LineString","coordinates":[[139.1234567,35.7654321],[140,36]]}}]}"""
        val again = GeoJsonRead.parse(GeoJsonOut.toString(GeoJsonRead.parse(src)))
        val c = (again.features[0].geoms[0] as GeoShape.Line).coords
        assertEquals(139.1234567, c.lon(0), 1e-9); assertEquals(35.7654321, c.lat(0), 1e-9)
        assertEquals("n", again.features[0].name)
    }
}
