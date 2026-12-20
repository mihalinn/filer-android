package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GeoReadTest {
    private fun gpx(s: String) = Gpx.parse(s.byteInputStream())
    private fun kml(s: String) = Kml.parse(s.byteInputStream())

    private val gpxSample = """<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="test" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxx="http://www.garmin.com/xmlschemas/GpxExtensions/v3">
  <metadata><name>皇居ラン</name><time>2026-12-01T00:00:00Z</time></metadata>
  <wpt lat="35.6852" lon="139.7528"><ele>12.5</ele><name>桜田門</name><desc>スタート</desc></wpt>
  <trk><name>朝のラン</name><desc>晴れ</desc>
    <extensions><gpxx:TrackExtension><gpxx:DisplayColor>Blue</gpxx:DisplayColor></gpxx:TrackExtension></extensions>
    <trkseg>
      <trkpt lat="35.6852" lon="139.7528"><ele>10.0</ele><time>2026-12-01T00:00:00Z</time></trkpt>
      <trkpt lat="35.6860" lon="139.7528"><ele>14.0</ele><time>2026-12-01T00:01:00Z</time></trkpt>
      <trkpt lat="35.6870" lon="139.7540"><ele>9.0</ele><time>2026-12-01T00:02:00.500Z</time></trkpt>
    </trkseg>
    <trkseg>
      <trkpt lat="35.6880" lon="139.7550"><time>2026-12-01T00:10:00+09:00</time></trkpt>
    </trkseg>
  </trk>
  <rte><name>帰り道</name><rtept lat="35.69" lon="139.76"/><rtept lat="35.70" lon="139.77"/></rte>
</gpx>"""

    @Test
    fun GPXの軌跡_ルート_地点を読む() {
        val d = gpx(gpxSample)
        assertEquals("皇居ラン", d.title)
        assertEquals(3, d.features.size)
        val wpt = d.features.first { it.kind == GeoKind.WAYPOINT }
        assertEquals("桜田門", wpt.name)
        assertEquals("スタート", wpt.desc)
        val p = wpt.geoms[0] as GeoShape.Point
        assertEquals(139.7528, p.lon, 1e-9); assertEquals(35.6852, p.lat, 1e-9); assertEquals(12.5, p.ele, 1e-9)
        val trk = d.features.first { it.kind == GeoKind.TRACK }
        assertEquals("朝のラン", trk.name)
        assertEquals("晴れ", trk.desc)
        assertEquals("#1e88e5", trk.color)
        assertEquals(2, trk.geoms.size)
        val seg = (trk.geoms[0] as GeoShape.Line).coords
        assertEquals(3, seg.size)
        assertEquals(10.0, seg.ele!![0], 1e-9)
        assertEquals(1_796_083_200_000L, seg.time!![0])
        assertEquals(1_796_083_320_500L, seg.time!![2])
        // 2 つめの区間は、標高が無い
        val seg2 = (trk.geoms[1] as GeoShape.Line).coords
        assertNull(seg2.ele)
        assertEquals(1_796_051_400_000L, seg2.time!![0])
        val rte = d.features.first { it.kind == GeoKind.ROUTE }
        assertEquals("帰り道", rte.name)
        assertEquals(2, (rte.geoms[0] as GeoShape.Line).coords.size)
    }

    @Test
    fun GPXの座標が範囲外や欠けている点は飛ばす() {
        val d = gpx("""<gpx><trk><trkseg><trkpt lat="91" lon="0"/><trkpt lat="35" lon="139"/><trkpt lat="x" lon="1"/><trkpt lon="2"/></trkseg></trk><wpt lat="200" lon="0"><name>x</name></wpt></gpx>""")
        assertEquals(1, d.features.size)
        assertEquals(1, (d.features[0].geoms[0] as GeoShape.Line).coords.size)
    }

    @Test
    fun GPXが壊れていたら断る() {
        try { gpx("<gpx><trk>"); fail() } catch (e: OpException) { assertTrue(e.message!!.isNotBlank()) }
        try { gpx("""<!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx>&x;</gpx>"""); fail() } catch (e: OpException) { /* 外部の読み込みは使わない */ }
    }

    @Test
    fun GPXの中身が空でも落ちない() {
        assertEquals(0, gpx("<gpx/>").features.size)
    }

    private val kmlSample = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2" xmlns:gx="http://www.google.com/kml/ext/2.2">
<Document>
  <name>お気に入り</name>
  <Style id="red"><LineStyle><color>ff0000ff</color><width>3</width></LineStyle><PolyStyle><color>7f00ff00</color></PolyStyle></Style>
  <StyleMap id="sm"><Pair><key>normal</key><styleUrl>#red</styleUrl></Pair><Pair><key>highlight</key><styleUrl>#red</styleUrl></Pair></StyleMap>
  <Folder>
    <name>散歩道</name>
    <Placemark><name>川沿い</name><styleUrl>#red</styleUrl><description><![CDATA[<b>きれい</b><br>ベンチあり]]></description>
      <LineString><coordinates>139.70,35.68,10 139.71,35.69,12
        139.72,35.70</coordinates></LineString></Placemark>
    <Placemark><name>カフェ</name><Point><coordinates>139.7,35.6,5</coordinates></Point></Placemark>
  </Folder>
  <Placemark><name>公園</name><styleUrl>#sm</styleUrl>
    <Polygon>
      <outerBoundaryIs><LinearRing><coordinates>139.0,35.0 139.1,35.0 139.1,35.1 139.0,35.1 139.0,35.0</coordinates></LinearRing></outerBoundaryIs>
      <innerBoundaryIs><LinearRing><coordinates>139.02,35.02 139.04,35.02 139.04,35.04 139.02,35.04 139.02,35.02</coordinates></LinearRing></innerBoundaryIs>
    </Polygon></Placemark>
  <Placemark><name>複合</name><MultiGeometry>
    <Point><coordinates>140,36</coordinates></Point>
    <LineString><coordinates>140,36 141,37</coordinates></LineString></MultiGeometry></Placemark>
  <Placemark><name>ログ</name><gx:Track>
    <when>2026-12-01T00:00:00Z</when><when>2026-12-01T00:01:00Z</when>
    <gx:coord>139.5 35.5 20</gx:coord><gx:coord>139.6 35.6 25</gx:coord></gx:Track></Placemark>
  <GroundOverlay><name>地図画像</name></GroundOverlay>
</Document></kml>"""

    @Test
    fun KMLの線_点_面_複合_ログを読む() {
        val d = kml(kmlSample)
        assertEquals("お気に入り", d.title)
        val line = d.features.first { it.name == "川沿い" }
        // 経度, 緯度 の順で、標高は 3 つめ
        val c = (line.geoms[0] as GeoShape.Line).coords
        assertEquals(3, c.size)
        assertEquals(139.70, c.lon(0), 1e-9); assertEquals(35.68, c.lat(0), 1e-9)
        assertEquals(10.0, c.ele!![0], 1e-9)
        assertTrue(c.ele!![2].isNaN())
        assertEquals("#ff0000", line.color)   // aabbggrr の ff0000ff は赤
        assertEquals("散歩道", line.folder)
        assertTrue(line.desc!!.contains("ベンチあり"))
        assertEquals(GeoKind.TRACK, line.kind)
        val cafe = d.features.first { it.name == "カフェ" }
        assertEquals(GeoKind.WAYPOINT, cafe.kind)
        assertEquals("散歩道", cafe.folder)
        val park = d.features.first { it.name == "公園" }
        val poly = park.geoms[0] as GeoShape.Polygon
        assertEquals(2, poly.rings.size)
        assertEquals(5, poly.rings[0].size)
        assertEquals(GeoKind.SHAPE, park.kind)
        assertEquals("#ff0000", park.color)   // StyleMap 経由で見つかる
        val multi = d.features.first { it.name == "複合" }
        assertEquals(2, multi.geoms.size)
        val log = d.features.first { it.name == "ログ" }
        val lc = (log.geoms[0] as GeoShape.Line).coords
        assertEquals(2, lc.size)
        assertEquals(139.5, lc.lon(0), 1e-9)
        assertEquals(25.0, lc.ele!![1], 1e-9)
        assertEquals(1_796_083_260_000L, lc.time!![1])
        // 地図の上の画像には対応していない旨を知らせる
        assertTrue(d.notes.isNotEmpty())
    }

    @Test
    fun KMZはZIPの中のdoc_kmlを読む() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("files/icon.png")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
            z.putNextEntry(ZipEntry("doc.kml")); z.write(kmlSample.toByteArray()); z.closeEntry()
        }
        val d = Kml.parseKmz(bos.toByteArray().inputStream())
        assertEquals("お気に入り", d.title)
        assertNotNull(d.features.firstOrNull { it.name == "カフェ" })
        val empty = ByteArrayOutputStream().also { b -> ZipOutputStream(b).use { it.putNextEntry(ZipEntry("a.txt")); it.write(1); it.closeEntry() } }
        try { Kml.parseKmz(empty.toByteArray().inputStream()); fail() } catch (e: OpException) { /* KML が無い */ }
    }

    @Test
    fun GeoJSONの全部の種類を読む() {
        val d = GeoJsonRead.parse(
            """{"type":"FeatureCollection","features":[
              {"type":"Feature","properties":{"name":"駅","stroke":"#f00","kind":"station"},"geometry":{"type":"Point","coordinates":[139.77,35.68]}},
              {"type":"Feature","properties":{"title":"線"},"geometry":{"type":"LineString","coordinates":[[139,35],[140,36,100]]}},
              {"type":"Feature","properties":{},"geometry":{"type":"MultiLineString","coordinates":[[[0,0],[1,1]],[[2,2],[3,3]]]}},
              {"type":"Feature","properties":{"name":"面"},"geometry":{"type":"Polygon","coordinates":[[[0,0],[1,0],[1,1],[0,0]]]}},
              {"type":"Feature","properties":{},"geometry":{"type":"MultiPolygon","coordinates":[[[[0,0],[1,0],[1,1],[0,0]]],[[[5,5],[6,5],[6,6],[5,5]]]]}},
              {"type":"Feature","properties":{},"geometry":{"type":"GeometryCollection","geometries":[{"type":"Point","coordinates":[1,2]},{"type":"LineString","coordinates":[[1,2],[3,4]]}]}},
              {"type":"Feature","properties":{},"geometry":null}
            ]}""",
        )
        assertEquals(6, d.features.size)
        assertEquals("駅", d.features[0].name)
        assertEquals("#ff0000", d.features[0].color)
        assertEquals("station", d.features[0].props["kind"])
        assertEquals("線", d.features[1].name)
        assertEquals(100.0, ((d.features[1].geoms[0] as GeoShape.Line).coords.ele!![1]), 1e-9)
        assertEquals(2, d.features[2].geoms.size)
        assertEquals(2, d.features[4].geoms.size)
        assertEquals(2, d.features[5].geoms.size)
    }

    @Test
    fun GeoJSONは地物単体や形だけでも読める() {
        assertEquals(1, GeoJsonRead.parse("""{"type":"Point","coordinates":[1,2]}""").features.size)
        assertEquals(1, GeoJsonRead.parse("""{"type":"Feature","properties":{"name":"a"},"geometry":{"type":"LineString","coordinates":[[0,0],[1,1]]}}""").features.size)
    }

    @Test
    fun GeoJSONでないものは断り_座標系が違うときは知らせる() {
        try { GeoJsonRead.parse("""{"hello":1}"""); fail() } catch (e: OpException) { /* 想定どおり */ }
        try { GeoJsonRead.parse("[1,2,3]"); fail() } catch (e: OpException) { /* 想定どおり */ }
        val d = GeoJsonRead.parse("""{"type":"FeatureCollection","crs":{"type":"name","properties":{"name":"urn:ogc:def:crs:EPSG::3857"}},"features":[]}""")
        assertTrue(d.notes.isNotEmpty())
        val ok = GeoJsonRead.parse("""{"type":"FeatureCollection","crs":{"type":"name","properties":{"name":"urn:ogc:def:crs:OGC:1.3:CRS84"}},"features":[]}""")
        assertTrue(ok.notes.isEmpty())
    }

    @Test
    fun TCXの活動とコースを読む() {
        val d = Tcx.parse(
            """<?xml version="1.0"?>
<TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2">
 <Activities><Activity Sport="Running"><Id>2026-12-01T00:00:00Z</Id>
  <Lap StartTime="2026-12-01T00:00:00Z"><Track>
   <Trackpoint><Time>2026-12-01T00:00:00Z</Time><Position><LatitudeDegrees>35.1</LatitudeDegrees><LongitudeDegrees>139.1</LongitudeDegrees></Position><AltitudeMeters>5.0</AltitudeMeters></Trackpoint>
   <Trackpoint><Time>2026-12-01T00:00:10Z</Time><Position><LatitudeDegrees>35.2</LatitudeDegrees><LongitudeDegrees>139.2</LongitudeDegrees></Position><AltitudeMeters>6.0</AltitudeMeters></Trackpoint>
   <Trackpoint><Time>2026-12-01T00:00:20Z</Time></Trackpoint>
  </Track></Lap></Activity></Activities>
 <Courses><Course><Name>坂道コース</Name><Track>
   <Trackpoint><Position><LatitudeDegrees>36.0</LatitudeDegrees><LongitudeDegrees>140.0</LongitudeDegrees></Position></Trackpoint>
   <Trackpoint><Position><LatitudeDegrees>36.1</LatitudeDegrees><LongitudeDegrees>140.1</LongitudeDegrees></Position></Trackpoint></Track>
  <CoursePoint><Name>頂上</Name><Position><LatitudeDegrees>36.1</LatitudeDegrees><LongitudeDegrees>140.1</LongitudeDegrees></Position></CoursePoint>
 </Course></Courses>
</TrainingCenterDatabase>""".byteInputStream(),
        )
        val act = d.features.first { it.name == "Running" }
        val c = (act.geoms[0] as GeoShape.Line).coords
        assertEquals(2, c.size)           // 位置のない点は飛ばす
        assertEquals(139.1, c.lon(0), 1e-9); assertEquals(35.1, c.lat(0), 1e-9)
        assertEquals(1_796_083_210_000L, c.time!![1])
        val course = d.features.first { it.name == "坂道コース" }
        assertEquals(GeoKind.ROUTE, course.kind)
        assertEquals("頂上", d.features.first { it.kind == GeoKind.WAYPOINT }.name)
    }

    @Test
    fun 拡張子で形式を見分ける() {
        assertTrue(GeoRead.isGeoFile("a.GPX")); assertTrue(GeoRead.isGeoFile("a.kmz")); assertFalse(GeoRead.isGeoFile("a.json"))
        assertEquals(PreviewKind.MAP, PreviewKind.of("a.pmtiles")); assertEquals(PreviewKind.MAP, PreviewKind.of("x.mbtiles"))
        assertEquals(PreviewKind.MAP, PreviewKind.of("x.gpx")); assertEquals(PreviewKind.MAP, PreviewKind.of("x.kmz"))
        assertEquals(PreviewKind.MAP, PreviewKind.of("x.geojson")); assertEquals(PreviewKind.MAP, PreviewKind.of("x.tcx"))
        assertEquals(PreviewKind.JSON, PreviewKind.of("x.json"))
        assertTrue(GeoRead.isTextFormat("x.gpx")); assertFalse(GeoRead.isTextFormat("x.kmz")); assertFalse(GeoRead.isTextFormat("x.pmtiles"))
    }

    @Test
    fun 色の書き方をそろえる() {
        assertEquals("#ff0000", GeoRead.kmlColor("ff0000ff"))
        assertEquals("#00ff00", GeoRead.kmlColor("ff00ff00"))
        assertEquals("#0000ff", GeoRead.kmlColor("7fff0000"))
        assertNull(GeoRead.kmlColor("zz"))
        assertEquals("#ff0000", GeoRead.hexColor("#f00"))
        assertEquals("#abcdef", GeoRead.hexColor("ABCDEF"))
        assertNull(GeoRead.hexColor("red"))
    }

    @Test
    fun 日時を読む() {
        assertEquals(1_796_083_200_000L, GeoRead.parseTime("2026-12-01T00:00:00Z"))
        assertEquals(1_796_083_200_000L - 9 * 3600_000, GeoRead.parseTime("2026-12-01T00:00:00+09:00"))
        assertEquals(-1L, GeoRead.parseTime("きのう"))
        assertEquals(-1L, GeoRead.parseTime(null))
    }
}
