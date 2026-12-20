package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoStatsTest {
    @Test
    fun 東京と大阪の距離は約400km() {
        val d = GeoMath.distance(139.6917, 35.6895, 135.5023, 34.6937)
        assertTrue("距離 $d", d in 395_000.0..399_000.0)
        assertEquals(0.0, GeoMath.distance(139.0, 35.0, 139.0, 35.0), 1e-9)
    }

    @Test
    fun 経度1度は赤道でおよそ111km() {
        assertEquals(111_195.0, GeoMath.distance(0.0, 0.0, 1.0, 0.0), 200.0)
    }

    private fun coords(vararg e: Double): Coords {
        val b = Coords.Builder()
        e.forEachIndexed { i, v -> b.add(139.0 + i * 0.0001, 35.0, v) }
        return b.build()
    }

    @Test
    fun 登りと下りは小さな揺れを数えない() {
        // 0→1→2→1→0 は 3m 未満の揺れ。そのあと 0→10(登り)、10→0(下り)
        val c = coords(0.0, 1.0, 2.0, 1.0, 0.0, 10.0, 0.0)
        val (up, down) = GeoMath.climb(c)!!
        assertEquals(10.0, up, 1e-9)
        assertEquals(10.0, down, 1e-9)
        assertNull(GeoMath.climb(Coords.Builder().also { it.add(1.0, 1.0) }.build()))
    }

    @Test
    fun 標高が一部欠けていても数えられる() {
        val c = coords(0.0, Double.NaN, 5.0)
        val (up, _) = GeoMath.climb(c)!!
        assertEquals(5.0, up, 1e-9)
    }

    @Test
    fun 線の数字をまとめる() {
        val b = Coords.Builder()
        b.add(139.0, 35.0, 10.0, 0L)
        b.add(139.0, 35.001, 20.0, 60_000L)           // 約 111m を 60 秒
        b.add(139.0, 35.001, 20.0, 360_000L)          // 止まっている 300 秒(5 分以上の欠測扱い)
        b.add(139.0, 35.002, 5.0, 420_000L)
        val s = GeoStats.of("朝", b.build())
        assertEquals(4, s.points)
        assertEquals(222.4, s.distance, 1.0)
        assertEquals(5.0, s.minEle!!, 1e-9); assertEquals(20.0, s.maxEle!!, 1e-9)
        assertEquals(0L, s.startTime); assertEquals(420_000L, s.endTime)
        assertEquals(420_000L, s.durationMs)
        // 動いていた時間 = 最初の 60 秒 + 最後の 60 秒
        assertEquals(120_000L, s.movingMs)
        assertEquals(4, s.profile.size)
        assertEquals(s.distance, s.profile.last().first, 1e-6)
    }

    @Test
    fun 時刻も標高も無い線でも落ちない() {
        val s = GeoStats.of("x", Coords.Builder().also { it.add(1.0, 1.0); it.add(1.0, 1.01) }.build())
        assertNull(s.startTime); assertNull(s.movingMs); assertNull(s.up); assertTrue(s.profile.isEmpty())
        assertNull(s.durationMs)
    }

    @Test
    fun 標高がどの点も同じなら標高の情報は無いものにする() {
        // KML でよくある「高さ 0」を入れただけの線
        val b = Coords.Builder()
        for (i in 0 until 5) b.add(139.0, 35.0 + i * 0.001, 0.0)
        val s = GeoStats.of("x", b.build())
        assertNull(s.minEle); assertNull(s.maxEle); assertNull(s.up); assertNull(s.down)
        assertTrue(s.profile.isEmpty())
        assertTrue(s.distance > 400)
    }

    @Test
    fun 標高のグラフは点を間引く() {
        val b = Coords.Builder()
        for (i in 0 until 3000) b.add(139.0, 35.0 + i * 1e-5, i % 50.0)
        val s = GeoStats.of("x", b.build())
        assertTrue(s.profile.size in 280..320)
    }

    @Test
    fun 範囲を求める() {
        val doc = GeoDoc(null, listOf(
            GeoFeature("a", null, GeoKind.WAYPOINT, listOf(GeoShape.Point(139.0, 35.0))),
            GeoFeature("b", null, GeoKind.TRACK, listOf(GeoShape.Line(Coords.Builder().also { it.add(140.0, 36.0); it.add(138.5, 34.0) }.build()))),
        ))
        val b = GeoMath.bounds(doc)!!
        assertEquals(138.5, b.west, 1e-9); assertEquals(140.0, b.east, 1e-9)
        assertEquals(34.0, b.south, 1e-9); assertEquals(36.0, b.north, 1e-9)
        assertNull(GeoMath.bounds(GeoDoc(null, emptyList())))
        assertEquals(3, doc.pointCount)
    }

    @Test
    fun 軌跡が複数の区間に分かれていてもつなげて数える() {
        val a = Coords.Builder().also { it.add(139.0, 35.0); it.add(139.0, 35.001) }.build()
        val c = Coords.Builder().also { it.add(139.0, 35.001); it.add(139.0, 35.002) }.build()
        val doc = GeoDoc(null, listOf(GeoFeature("T", null, GeoKind.TRACK, listOf(GeoShape.Line(a), GeoShape.Line(c)))))
        val t = GeoStats.tracks(doc)
        assertEquals(1, t.size)
        assertEquals(4, t[0].points)
        assertNotNull(t[0])
        assertEquals(222.4, t[0].distance, 1.0)
    }

    @Test
    fun 距離の書き方() {
        assertEquals("850 m", GeoMath.formatDistance(850.0))
        assertEquals("12.35 km", GeoMath.formatDistance(12_345.0))
    }
}
