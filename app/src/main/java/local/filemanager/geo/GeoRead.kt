package local.filemanager

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory

/** 地図のファイルを読む入口。拡張子で形式を決める。読めなければ OpException。 */
object GeoRead {
    /** 点の数の上限。これを超えるときは、続きを読まず、その旨を知らせる。 */
    const val MAX_POINTS = 1_500_000
    const val MAX_JSON_BYTES = 40L * 1024 * 1024

    fun isTextFormat(name: String): Boolean = FileOps.extensionOf(name) in setOf("gpx", "kml", "tcx", "geojson")

    fun isGeoFile(name: String): Boolean = FileOps.extensionOf(name) in setOf("gpx", "kml", "kmz", "geojson", "tcx")

    fun read(name: String, open: () -> InputStream, size: Long = -1L): GeoDoc = when (FileOps.extensionOf(name)) {
        "gpx" -> open().use { Gpx.parse(it) }
        "kml" -> open().use { Kml.parse(it) }
        "kmz" -> open().use { Kml.parseKmz(it) }
        "tcx" -> open().use { Tcx.parse(it) }
        "geojson" -> {
            if (size > MAX_JSON_BYTES) throw OpException(Txt(R.string.geo_too_big))
            open().use { GeoJsonRead.parse(String(it.readBytes(), Charsets.UTF_8)) }
        }
        else -> throw OpException(Txt(R.string.geo_unknown_format))
    }

    // ---- 共通の小道具 ----

    /** 外部の読み込みを使わない SAX で読む(DOCTYPE も拒否)。 */
    fun sax(input: InputStream, handler: DefaultHandler) {
        val f = SAXParserFactory.newInstance()
        f.isNamespaceAware = false
        for ((k, v) in listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false,
        )) {
            runCatching { f.setFeature(k, v) } // Android の解析器は、一部の設定を持たない(失敗が普通)
        }
        try {
            f.newSAXParser().parse(InputSource(input), handler)
        } catch (e: StopReading) {
            // 上限に達したので、そこまでで終わり
        } catch (e: org.xml.sax.SAXException) {
            if (e.exception is StopReading) return
            throw OpException(Txt(R.string.geo_bad_xml, e.message ?: ""))
        }
    }

    class StopReading : RuntimeException(null, null, false, false)

    /** 「ns:name」の ns を取り除いた名前(gpxx:DisplayColor → DisplayColor)。 */
    fun local(qName: String): String = qName.substringAfter(':')

    /** ISO 8601 の日時をミリ秒に。読めなければ -1。 */
    fun parseTime(s: String?): Long {
        val t = s?.trim()
        if (t.isNullOrEmpty()) return -1L
        return try {
            Instant.parse(t).toEpochMilli()
        } catch (_: Exception) {
            try { OffsetDateTime.parse(t).toInstant().toEpochMilli() } catch (_: Exception) { -1L }
        }
    }

    fun parseDouble(s: String?): Double = s?.trim()?.toDoubleOrNull() ?: Double.NaN

    fun validLonLat(lon: Double, lat: Double) = !lon.isNaN() && !lat.isNaN() && lon in -180.0..180.0 && lat in -90.0..90.0

    /** KML の色(aabbggrr)や、そのほかの「#rrggbb」を、「#rrggbb」にそろえる。分からなければ null。 */
    fun hexColor(s: String?): String? {
        val t = s?.trim()?.removePrefix("#") ?: return null
        if (t.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F') }) return null
        return when (t.length) {
            6 -> "#" + t.lowercase(Locale.ROOT)
            3 -> "#" + t.map { "$it$it" }.joinToString("").lowercase(Locale.ROOT)
            else -> null
        }
    }

    fun kmlColor(s: String?): String? {
        val t = s?.trim() ?: return null
        if (t.length != 8) return null
        val bb = t.substring(2, 4)
        val gg = t.substring(4, 6)
        val rr = t.substring(6, 8)
        return hexColor(rr + gg + bb)
    }

    /** 「A, B, C」のように文字をまとめて持つとき用の小さな入れ物(SAX の characters 用)。 */
    class Text {
        private val sb = StringBuilder()
        fun clear() = sb.setLength(0)
        fun add(ch: CharArray, start: Int, len: Int) { if (sb.length < 4_000_000) sb.append(ch, start, len) }
        override fun toString() = sb.toString().trim()
    }
}

// ============================================================ GPX

object Gpx {
    fun parse(input: InputStream): GeoDoc {
        val features = ArrayList<GeoFeature>()
        val notes = ArrayList<String>()
        var title: String? = null
        var total = 0
        val text = GeoRead.Text()

        class H : DefaultHandler() {
            val path = ArrayList<String>()
            var cur: Coords.Builder? = null           // いま読んでいる trkseg / rte
            var segs = ArrayList<Coords>()
            var name: String? = null
            var desc: String? = null
            var wptLon = Double.NaN
            var wptLat = Double.NaN
            var wptEle = Double.NaN
            var wptName: String? = null
            var wptDesc: String? = null
            var color: String? = null

            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                val n = GeoRead.local(qName)
                text.clear()
                when (n) {
                    "trk", "rte" -> { segs = ArrayList(); name = null; desc = null; color = null }
                    "trkseg" -> cur = Coords.Builder()
                    "wpt" -> {
                        wptLon = GeoRead.parseDouble(a.getValue("lon")); wptLat = GeoRead.parseDouble(a.getValue("lat"))
                        wptEle = Double.NaN; wptName = null; wptDesc = null
                    }
                    "trkpt", "rtept" -> {
                        if (n == "rtept" && cur == null) cur = Coords.Builder()
                        val lon = GeoRead.parseDouble(a.getValue("lon"))
                        val lat = GeoRead.parseDouble(a.getValue("lat"))
                        if (GeoRead.validLonLat(lon, lat)) {
                            cur?.add(lon, lat)
                            total++
                            if (total >= GeoRead.MAX_POINTS) {
                                notes.add(Txt(R.string.geo_truncated, GeoRead.MAX_POINTS))
                                finishSeg(); finishTrack(path.contains("rte"))
                                throw GeoRead.StopReading()
                            }
                        }
                    }
                }
                path.add(n)
            }

            override fun characters(ch: CharArray, start: Int, length: Int) = text.add(ch, start, length)

            private fun finishSeg() {
                cur?.let { if (it.size > 0) segs.add(it.build()) }
                cur = null
            }

            private fun finishTrack(route: Boolean) {
                if (segs.isEmpty()) return
                features.add(
                    GeoFeature(
                        name, desc, if (route) GeoKind.ROUTE else GeoKind.TRACK,
                        segs.map { GeoShape.Line(it) }, color,
                    ),
                )
                segs = ArrayList()
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val n = GeoRead.local(qName)
                if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                val parent = path.lastOrNull()
                val v = text.toString()
                when (n) {
                    "ele" -> if (parent == "wpt") wptEle = GeoRead.parseDouble(v) else cur?.setLastEle(GeoRead.parseDouble(v))
                    "time" -> if (parent == "trkpt" || parent == "rtept") cur?.setLastTime(GeoRead.parseTime(v))
                    "name" -> when (parent) {
                        "wpt" -> wptName = v
                        "trk", "rte" -> name = v
                        "metadata" -> title = v.ifBlank { title }
                    }
                    "desc", "cmt" -> when (parent) {
                        "wpt" -> if (wptDesc == null || n == "desc") wptDesc = v
                        "trk", "rte" -> if (desc == null || n == "desc") desc = v
                    }
                    "DisplayColor" -> color = displayColor(v)
                    "trkseg" -> finishSeg()
                    "trk" -> finishTrack(false)
                    "rte" -> { finishSeg(); finishTrack(true) }
                    "wpt" -> if (GeoRead.validLonLat(wptLon, wptLat)) {
                        features.add(GeoFeature(wptName, wptDesc, GeoKind.WAYPOINT, listOf(GeoShape.Point(wptLon, wptLat, wptEle))))
                        total++
                    }
                }
            }
        }
        GeoRead.sax(input, H())
        return GeoDoc(title, features, notes)
    }

    /** Garmin の色の名前を「#rrggbb」に。 */
    private fun displayColor(v: String): String? = when (v.lowercase(Locale.ROOT)) {
        "black" -> "#212121"; "darkred" -> "#b71c1c"; "darkgreen" -> "#1b5e20"; "darkyellow" -> "#f9a825"
        "darkblue" -> "#0d47a1"; "darkmagenta" -> "#880e4f"; "darkcyan" -> "#006064"; "lightgray" -> "#bdbdbd"
        "darkgray" -> "#616161"; "red" -> "#e53935"; "green" -> "#43a047"; "yellow" -> "#fdd835"
        "blue" -> "#1e88e5"; "magenta" -> "#d81b60"; "cyan" -> "#00acc1"; "white" -> "#fafafa"
        else -> null
    }
}

// ============================================================ TCX

object Tcx {
    fun parse(input: InputStream): GeoDoc {
        val features = ArrayList<GeoFeature>()
        val notes = ArrayList<String>()
        val text = GeoRead.Text()
        var total = 0

        class H : DefaultHandler() {
            val path = ArrayList<String>()
            var b: Coords.Builder? = null
            var activityName: String? = null
            var sport: String? = null
            var courseName: String? = null
            var lat = Double.NaN
            var lon = Double.NaN
            var ele = Double.NaN
            var time = -1L
            var cpName: String? = null
            var cpLat = Double.NaN
            var cpLon = Double.NaN
            var inCoursePoint = false
            var idText: String? = null

            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                val n = GeoRead.local(qName)
                text.clear()
                when (n) {
                    "Activity" -> { sport = a.getValue("Sport"); b = Coords.Builder(); activityName = null; idText = null }
                    "Course" -> { b = Coords.Builder(); courseName = null }
                    "Trackpoint" -> { lat = Double.NaN; lon = Double.NaN; ele = Double.NaN; time = -1L }
                    "CoursePoint" -> { inCoursePoint = true; cpName = null; cpLat = Double.NaN; cpLon = Double.NaN }
                }
                path.add(n)
            }

            override fun characters(ch: CharArray, start: Int, length: Int) = text.add(ch, start, length)

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val n = GeoRead.local(qName)
                if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                val parent = path.lastOrNull()
                val v = text.toString()
                when (n) {
                    "LatitudeDegrees" -> if (inCoursePoint) cpLat = GeoRead.parseDouble(v) else lat = GeoRead.parseDouble(v)
                    "LongitudeDegrees" -> if (inCoursePoint) cpLon = GeoRead.parseDouble(v) else lon = GeoRead.parseDouble(v)
                    "AltitudeMeters" -> ele = GeoRead.parseDouble(v)
                    "Time" -> if (parent == "Trackpoint") time = GeoRead.parseTime(v)
                    "Id" -> if (parent == "Activity") idText = v
                    "Name" -> when (parent) {
                        "Course" -> courseName = v
                        "CoursePoint" -> cpName = v
                    }
                    "Trackpoint" -> if (GeoRead.validLonLat(lon, lat)) {
                        b?.add(lon, lat, ele, time)
                        total++
                        if (total >= GeoRead.MAX_POINTS) {
                            notes.add(Txt(R.string.geo_truncated, GeoRead.MAX_POINTS))
                            flush(true)
                            throw GeoRead.StopReading()
                        }
                    }
                    "CoursePoint" -> {
                        inCoursePoint = false
                        if (GeoRead.validLonLat(cpLon, cpLat)) features.add(GeoFeature(cpName, null, GeoKind.WAYPOINT, listOf(GeoShape.Point(cpLon, cpLat))))
                    }
                    "Activity" -> flush(false)
                    "Course" -> flush(false)
                }
            }

            fun flush(activity: Boolean) {
                val c = b?.takeIf { it.size > 0 }?.build() ?: return
                val isCourse = courseName != null
                features.add(GeoFeature(courseName ?: sport ?: activityName, idText, if (isCourse) GeoKind.ROUTE else GeoKind.TRACK, listOf(GeoShape.Line(c))))
                b = null
            }
        }
        GeoRead.sax(input, H())
        return GeoDoc(null, features, notes)
    }
}

// ============================================================ KML / KMZ

object Kml {
    fun parseKmz(input: InputStream): GeoDoc {
        ZipInputStream(input).use { z ->
            var chosen: ByteArray? = null
            var e = z.nextEntry
            while (e != null) {
                val n = e.name.lowercase(Locale.ROOT)
                if (!e.isDirectory && n.endsWith(".kml")) {
                    // 「doc.kml」を優先。なければ最初の .kml
                    if (chosen == null || n == "doc.kml") chosen = z.readBytes()
                    if (n == "doc.kml") break
                }
                e = z.nextEntry
            }
            val bytes = chosen ?: throw OpException(Txt(R.string.geo_kmz_no_kml))
            return parse(bytes.inputStream())
        }
    }

    private class Style(var line: String? = null, var fill: String? = null)

    fun parse(input: InputStream): GeoDoc {
        val styles = HashMap<String, Style>()
        val styleMaps = HashMap<String, String>()      // StyleMap id → normal の styleUrl
        val features = ArrayList<GeoFeature>()
        val notes = ArrayList<String>()
        val text = GeoRead.Text()
        var total = 0
        var docName: String? = null

        class H : DefaultHandler() {
            val path = ArrayList<String>()
            val folders = ArrayList<String>()
            var styleId: String? = null
            var curStyle: Style? = null
            var inLineStyle = false
            var inPolyStyle = false
            var mapId: String? = null
            var mapKeyNormal = false
            var pmName: String? = null
            var pmDesc: String? = null
            var pmStyleUrl: String? = null
            var pmStyle: Style? = null
            var geoms = ArrayList<GeoShape>()
            var inPlacemark = false
            var ringTarget = 0                    // 0=外側 1=穴
            var rings = ArrayList<Coords>()
            var track: Coords.Builder? = null
            var trackTimes = ArrayList<Long>()
            var data = LinkedHashMap<String, String>()
            var dataName: String? = null
            var overlayWarned = false

            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                val n = GeoRead.local(qName)
                text.clear()
                val parent = path.lastOrNull()
                when (n) {
                    "Style" -> { styleId = a.getValue("id"); curStyle = Style(); if (inPlacemark) pmStyle = curStyle }
                    "StyleMap" -> mapId = a.getValue("id")
                    "Pair" -> mapKeyNormal = false
                    "LineStyle" -> inLineStyle = true
                    "PolyStyle" -> inPolyStyle = true
                    "Placemark" -> {
                        inPlacemark = true
                        pmName = null; pmDesc = null; pmStyleUrl = null; pmStyle = null
                        geoms = ArrayList(); data = LinkedHashMap()
                    }
                    "Polygon" -> rings = ArrayList()
                    "gx:Track", "Track" -> { track = Coords.Builder(); trackTimes = ArrayList() }
                    "Data" -> dataName = a.getValue("name")
                    "GroundOverlay", "ScreenOverlay", "PhotoOverlay", "NetworkLink" -> if (!overlayWarned) {
                        overlayWarned = true
                        notes.add(Txt(R.string.geo_kml_unsupported))
                    }
                }
                if (n == "Folder" || n == "Document") folders.add("")
                path.add(n)
            }

            override fun characters(ch: CharArray, start: Int, length: Int) = text.add(ch, start, length)

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val n = GeoRead.local(qName)
                if (path.isNotEmpty()) path.removeAt(path.lastIndex)
                val parent = path.lastOrNull()
                val v = text.toString()
                when (n) {
                    "name" -> when {
                        inPlacemark && (parent == "Placemark") -> pmName = v
                        parent == "Folder" || parent == "Document" -> {
                            if (folders.isNotEmpty()) folders[folders.lastIndex] = v
                            if (parent == "Document" && docName == null) docName = v.ifBlank { null }
                        }
                    }
                    "description" -> if (inPlacemark && parent == "Placemark") pmDesc = v
                    "styleUrl" -> if (inPlacemark) pmStyleUrl = v.removePrefix("#") else if (mapId != null) { if (mapKeyNormal) styleMaps[mapId!!] = v.removePrefix("#") }
                    "key" -> if (mapId != null) mapKeyNormal = (v == "normal")
                    "color" -> {
                        val c = GeoRead.kmlColor(v)
                        if (inLineStyle) curStyle?.line = c else if (inPolyStyle) curStyle?.fill = c
                    }
                    "LineStyle" -> inLineStyle = false
                    "PolyStyle" -> inPolyStyle = false
                    "Style" -> {
                        val id = styleId
                        if (id != null && !inPlacemark) curStyle?.let { styles[id] = it }
                        styleId = null; curStyle = null
                    }
                    "StyleMap" -> mapId = null
                    "Data" -> dataName = null
                    "value" -> dataName?.let { if (v.isNotBlank()) data[it] = v }
                    "coordinates" -> coordinates(v, parent)
                    "gx:coord", "coord" -> {
                        val p = v.split(' ').filter { it.isNotEmpty() }
                        if (p.size >= 2) {
                            val lon = GeoRead.parseDouble(p[0]); val lat = GeoRead.parseDouble(p[1])
                            if (GeoRead.validLonLat(lon, lat)) track?.add(lon, lat, if (p.size > 2) GeoRead.parseDouble(p[2]) else Double.NaN)
                        }
                    }
                    "when" -> if (track != null) trackTimes.add(GeoRead.parseTime(v))
                    "gx:Track", "Track" -> {
                        val tb = track
                        if (tb != null && tb.size > 0) {
                            val c = tb.build()
                            val t = c.time
                            // 「when」は、座標と同じ数のときだけ時刻として使う
                            val withTime = if (trackTimes.size == c.size) Coords(c.xy, c.ele, LongArray(c.size) { trackTimes[it] }) else c
                            geoms.add(GeoShape.Line(withTime))
                        }
                        track = null
                    }
                    "outerBoundaryIs" -> ringTarget = 0
                    "Polygon" -> if (rings.isNotEmpty()) { geoms.add(GeoShape.Polygon(rings.toList())); rings = ArrayList() }
                    "Placemark" -> {
                        inPlacemark = false
                        if (geoms.isNotEmpty()) {
                            val style = pmStyle ?: pmStyleUrl?.let { u -> styles[u] ?: styleMaps[u]?.let { styles[it] } }
                            val hasLine = geoms.any { it is GeoShape.Line }
                            val hasPoly = geoms.any { it is GeoShape.Polygon }
                            val color = (if (hasLine) style?.line else null) ?: (if (hasPoly) style?.line ?: style?.fill else null)
                            val kind = when {
                                geoms.all { it is GeoShape.Point } -> GeoKind.WAYPOINT
                                hasLine -> GeoKind.TRACK
                                else -> GeoKind.SHAPE
                            }
                            features.add(
                                GeoFeature(
                                    pmName, pmDesc, kind, geoms.toList(), color,
                                    folders.filter { it.isNotBlank() }.drop(if (docName != null) 1 else 0).joinToString(" / ").ifBlank { null },
                                    data.toMap(),
                                ),
                            )
                        }
                        geoms = ArrayList()
                    }
                    "Folder", "Document" -> if (folders.isNotEmpty()) folders.removeAt(folders.lastIndex)
                }
            }

            private fun coordinates(v: String, parent: String?) {
                val b = Coords.Builder()
                for (tuple in v.split(' ', '\n', '\r', '\t')) {
                    if (tuple.isEmpty()) continue
                    val p = tuple.split(',')
                    if (p.size < 2) continue
                    val lon = GeoRead.parseDouble(p[0]); val lat = GeoRead.parseDouble(p[1])
                    if (!GeoRead.validLonLat(lon, lat)) continue
                    b.add(lon, lat, if (p.size > 2) GeoRead.parseDouble(p[2]) else Double.NaN)
                    total++
                    if (total >= GeoRead.MAX_POINTS) {
                        notes.add(Txt(R.string.geo_truncated, GeoRead.MAX_POINTS))
                        throw GeoRead.StopReading()
                    }
                }
                if (b.size == 0) return
                when (parent) {
                    "Point" -> { val c = b.build(); geoms.add(GeoShape.Point(c.lon(0), c.lat(0), c.ele?.get(0) ?: Double.NaN)) }
                    "LineString" -> geoms.add(GeoShape.Line(b.build()))
                    "LinearRing" -> rings.add(b.build())
                }
            }
        }
        GeoRead.sax(input, H())
        return GeoDoc(docName, features, notes)
    }
}

// ============================================================ GeoJSON

object GeoJsonRead {
    fun parse(text: String): GeoDoc {
        val root = Json.parse(text)
        val features = ArrayList<GeoFeature>()
        val notes = ArrayList<String>()
        var total = 0

        fun num(v: Any?): Double = when (v) {
            is Long -> v.toDouble()
            is Double -> v
            else -> Double.NaN
        }

        fun coordsOf(v: Any?): Coords? {
            val arr = v as? List<*> ?: return null
            val b = Coords.Builder()
            for (p in arr) {
                val t = p as? List<*> ?: continue
                if (t.size < 2) continue
                val lon = num(t[0]); val lat = num(t[1])
                if (!GeoRead.validLonLat(lon, lat)) continue
                b.add(lon, lat, if (t.size > 2) num(t[2]) else Double.NaN)
                total++
            }
            return if (b.size > 0) b.build() else null
        }

        fun geoms(g: Any?, out: MutableList<GeoShape>) {
            val m = g as? Map<*, *> ?: return
            if (total >= GeoRead.MAX_POINTS) return
            val c = m["coordinates"]
            when (m["type"]) {
                "Point" -> (c as? List<*>)?.let { t ->
                    if (t.size >= 2) {
                        val lon = num(t[0]); val lat = num(t[1])
                        if (GeoRead.validLonLat(lon, lat)) { out.add(GeoShape.Point(lon, lat, if (t.size > 2) num(t[2]) else Double.NaN)); total++ }
                    }
                }
                "MultiPoint" -> (c as? List<*>)?.forEach { geoms(mapOf("type" to "Point", "coordinates" to it), out) }
                "LineString" -> coordsOf(c)?.let { out.add(GeoShape.Line(it)) }
                "MultiLineString" -> (c as? List<*>)?.forEach { coordsOf(it)?.let { cc -> out.add(GeoShape.Line(cc)) } }
                "Polygon" -> (c as? List<*>)?.let { rs -> val rings = rs.mapNotNull { coordsOf(it) }; if (rings.isNotEmpty()) out.add(GeoShape.Polygon(rings)) }
                "MultiPolygon" -> (c as? List<*>)?.forEach { geoms(mapOf("type" to "Polygon", "coordinates" to it), out) }
                "GeometryCollection" -> (m["geometries"] as? List<*>)?.forEach { geoms(it, out) }
            }
        }

        fun kindOf(gs: List<GeoShape>) = when {
            gs.all { it is GeoShape.Point } -> GeoKind.WAYPOINT
            gs.any { it is GeoShape.Line } -> GeoKind.TRACK
            else -> GeoKind.SHAPE
        }

        fun feature(f: Map<*, *>) {
            val props = f["properties"] as? Map<*, *>
            val gs = ArrayList<GeoShape>()
            geoms(f["geometry"], gs)
            if (gs.isEmpty()) return
            fun s(vararg keys: String): String? {
                for (k in keys) (props?.get(k) as? String)?.takeIf { it.isNotBlank() }?.let { return it }
                return null
            }
            val extra = LinkedHashMap<String, String>()
            props?.forEach { (k, v) ->
                val key = k as? String ?: return@forEach
                if (key in setOf("name", "Name", "title", "label", "description", "desc", "stroke", "fill", "marker-color")) return@forEach
                val sv = when (v) { is String -> v; is Long -> v.toString(); is Double -> v.toString(); is Boolean -> v.toString(); else -> null }
                if (sv != null && sv.isNotBlank() && extra.size < 12) extra[key] = sv
            }
            features.add(
                GeoFeature(
                    s("name", "Name", "title", "label"), s("description", "desc"), kindOf(gs), gs,
                    GeoRead.hexColor(s("stroke", "marker-color", "fill")), null, extra,
                ),
            )
        }

        fun walk(v: Any?) {
            val m = v as? Map<*, *> ?: return
            when (m["type"]) {
                "FeatureCollection" -> (m["features"] as? List<*>)?.forEach { walk(it) }
                "Feature" -> feature(m)
                "Point", "MultiPoint", "LineString", "MultiLineString", "Polygon", "MultiPolygon", "GeometryCollection" ->
                    feature(mapOf("geometry" to m))
                else -> throw OpException(Txt(R.string.geo_not_geojson))
            }
        }
        if (root !is Map<*, *>) throw OpException(Txt(R.string.geo_not_geojson))
        val crs = ((root["crs"] as? Map<*, *>)?.get("properties") as? Map<*, *>)?.get("name") as? String
        if (crs != null && !(crs.contains("CRS84") || crs.endsWith("4326"))) notes.add(Txt(R.string.geo_crs_warn, crs))
        walk(root)
        if (total >= GeoRead.MAX_POINTS) notes.add(Txt(R.string.geo_truncated, GeoRead.MAX_POINTS))
        return GeoDoc(null, features, notes)
    }
}
