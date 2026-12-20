package local.filemanager

/** 背景の地図(タイル)。url は MapLibre に渡す文字(「pmtiles://http://…」「mbtiles://…」)。 */
class BaseMap(val url: String, val info: TileInfo)

/**
 * MapLibre に渡す「描き方」(style JSON)を作る。背景のタイルと、重ねる線・点(GeoJSON)を 1 つにまとめる。
 * 文字列だけで作るので、Android がなくても試験できる。
 */
object MapStyle {
    const val OVERLAY_SOURCE = "ov"
    const val BASE_SOURCE = "base"

    /** 点の印の絵の名前の頭(「pt-#e53935」のように、色を後ろに付ける) */
    const val POINT_ICON_PREFIX = "pt-"

    /** タップで調べる、重ねたものの層の名前 */
    val OVERLAY_LAYERS = listOf("ov-point", "ov-line", "ov-fill")

    /** 文字の書体(アプリに同梱した Noto Sans の文字データの名前) */
    const val FONT = "NotoSans-Regular"

    class Palette(val dark: Boolean) {
        val background = if (dark) "#1b1f23" else "#f2efe9"
        val earth = if (dark) "#23282d" else "#ece8df"
        val water = if (dark) "#16324a" else "#a8d4f0"
        val green = if (dark) "#25392b" else "#cfe6c4"
        val urban = if (dark) "#2b3036" else "#e1ddd2"
        val building = if (dark) "#3a4048" else "#d8d2c6"
        val roadMajor = if (dark) "#8a8f96" else "#ffffff"
        val roadMinor = if (dark) "#5d6269" else "#fbfaf7"
        val roadCasing = if (dark) "#14171a" else "#bdb7aa"
        val path = if (dark) "#6d6a5f" else "#c9b99a"
        val rail = if (dark) "#777c83" else "#9e9a92"
        val boundary = if (dark) "#8b6fb0" else "#9a7bb8"
        val text = if (dark) "#e6e8ea" else "#2b2f33"
        val halo = if (dark) "#14171a" else "#ffffff"
    }

    fun build(base: BaseMap?, overlayUrl: String?, dark: Boolean, glyphsUrl: String = "asset://glyphs/{fontstack}/{range}.pbf"): String {
        val p = Palette(dark)
        val sb = StringBuilder()
        sb.append("{\"version\":8,\"name\":\"filer\",\"glyphs\":")
        GeoJsonOut.string(sb, glyphsUrl)
        sb.append(",\"sources\":{")
        var firstSource = true
        if (base != null) {
            firstSource = false
            sb.append("\"$BASE_SOURCE\":{\"type\":\"")
            sb.append(if (base.info.format == TileFormat.VECTOR) "vector" else "raster")
            sb.append("\",\"url\":")
            GeoJsonOut.string(sb, base.url)
            if (base.info.format != TileFormat.VECTOR) sb.append(",\"tileSize\":256")
            base.info.attribution?.let { sb.append(",\"attribution\":"); GeoJsonOut.string(sb, it) }
            sb.append('}')
        }
        if (overlayUrl != null) {
            if (!firstSource) sb.append(',')
            sb.append("\"$OVERLAY_SOURCE\":{\"type\":\"geojson\",\"data\":")
            GeoJsonOut.string(sb, overlayUrl)
            sb.append('}')
        }
        sb.append("},\"layers\":[")
        val layers = ArrayList<String>()
        layers.add("{\"id\":\"bg\",\"type\":\"background\",\"paint\":{\"background-color\":\"${p.background}\"}}")
        if (base != null) {
            when {
                base.info.format != TileFormat.VECTOR -> layers.add("{\"id\":\"base-raster\",\"type\":\"raster\",\"source\":\"$BASE_SOURCE\"}")
                base.info.schema == TileSchema.PROTOMAPS -> layers.addAll(protomaps(p))
                base.info.schema == TileSchema.OPENMAPTILES -> layers.addAll(openMapTiles(p))
                else -> layers.addAll(generic(base.info.layers, dark))
            }
        }
        if (overlayUrl != null) layers.addAll(overlay(p))
        sb.append(layers.joinToString(","))
        sb.append("]}")
        return sb.toString()
    }

    // ------------------------------------------------------------ 重ねるもの

    private fun overlay(p: Palette): List<String> {
        val src = "\"source\":\"$OVERLAY_SOURCE\""
        return listOf(
            "{\"id\":\"ov-fill\",\"type\":\"fill\",$src,\"filter\":[\"==\",[\"geometry-type\"],\"Polygon\"],\"paint\":{\"fill-color\":[\"get\",\"_c\"],\"fill-opacity\":0.28}}",
            "{\"id\":\"ov-fill-line\",\"type\":\"line\",$src,\"filter\":[\"==\",[\"geometry-type\"],\"Polygon\"],\"paint\":{\"line-color\":[\"get\",\"_c\"],\"line-width\":2}}",
            "{\"id\":\"ov-line-casing\",\"type\":\"line\",$src,\"filter\":[\"==\",[\"geometry-type\"],\"LineString\"],\"layout\":{\"line-join\":\"round\",\"line-cap\":\"round\"},\"paint\":{\"line-color\":\"${p.halo}\",\"line-width\":7,\"line-opacity\":0.8}}",
            "{\"id\":\"ov-line\",\"type\":\"line\",$src,\"filter\":[\"==\",[\"geometry-type\"],\"LineString\"],\"layout\":{\"line-join\":\"round\",\"line-cap\":\"round\"},\"paint\":{\"line-color\":[\"get\",\"_c\"],\"line-width\":4}}",
            // 点は「印の絵(色ごとに用意)+名前」の 1 つの層にする。絵も名前も、重なったら名前のほうを隠す
            "{\"id\":\"ov-point\",\"type\":\"symbol\",$src,\"filter\":[\"==\",[\"geometry-type\"],\"Point\"],\"layout\":{\"icon-image\":[\"concat\",\"$POINT_ICON_PREFIX\",[\"get\",\"_c\"]],\"icon-allow-overlap\":true,\"text-field\":[\"coalesce\",[\"get\",\"name\"],\"\"],\"text-font\":[\"$FONT\"],\"text-size\":13,\"text-variable-anchor\":[\"top\",\"bottom\",\"right\",\"left\"],\"text-radial-offset\":1.1,\"text-justify\":\"auto\",\"text-optional\":true,\"text-padding\":4},\"paint\":{\"text-color\":\"${p.text}\",\"text-halo-color\":\"${p.halo}\",\"text-halo-width\":1.6}}",
        )
    }

    // ------------------------------------------------------------ Protomaps の作り

    private fun src(layer: String) = "\"source\":\"$BASE_SOURCE\",\"source-layer\":\"$layer\""

    private fun protomaps(p: Palette): List<String> {
        val name = "[\"coalesce\",[\"get\",\"name:ja\"],[\"get\",\"name\"]]"
        return listOf(
            "{\"id\":\"pm-earth\",\"type\":\"fill\",${src("earth")},\"paint\":{\"fill-color\":\"${p.earth}\"}}",
            "{\"id\":\"pm-landuse-green\",\"type\":\"fill\",${src("landuse")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"park\",\"nature_reserve\",\"forest\",\"wood\",\"grass\",\"garden\",\"farmland\",\"national_park\",\"golf_course\",\"recreation_ground\",\"playground\",\"pitch\",\"cemetery\"]]],\"paint\":{\"fill-color\":\"${p.green}\"}}",
            "{\"id\":\"pm-landuse-urban\",\"type\":\"fill\",${src("landuse")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"urban_area\",\"industrial\",\"hospital\",\"school\",\"university\",\"commercial\",\"residential\",\"railway\",\"aerodrome\",\"runway\",\"zoo\"]]],\"paint\":{\"fill-color\":\"${p.urban}\"}}",
            "{\"id\":\"pm-natural-green\",\"type\":\"fill\",${src("natural")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"wood\",\"forest\",\"scrub\",\"grassland\",\"wetland\"]]],\"paint\":{\"fill-color\":\"${p.green}\"}}",
            "{\"id\":\"pm-water\",\"type\":\"fill\",${src("water")},\"filter\":[\"==\",[\"geometry-type\"],\"Polygon\"],\"paint\":{\"fill-color\":\"${p.water}\"}}",
            "{\"id\":\"pm-water-line\",\"type\":\"line\",${src("water")},\"filter\":[\"==\",[\"geometry-type\"],\"LineString\"],\"paint\":{\"line-color\":\"${p.water}\",\"line-width\":[\"interpolate\",[\"linear\"],[\"zoom\"],8,0.6,14,2.5]}}",
            "{\"id\":\"pm-buildings\",\"type\":\"fill\",${src("buildings")},\"minzoom\":14,\"paint\":{\"fill-color\":\"${p.building}\"}}",
            "{\"id\":\"pm-rail\",\"type\":\"line\",${src("roads")},\"filter\":[\"==\",[\"get\",\"kind\"],\"rail\"],\"minzoom\":9,\"paint\":{\"line-color\":\"${p.rail}\",\"line-width\":1,\"line-dasharray\":[3,2]}}",
            "{\"id\":\"pm-path\",\"type\":\"line\",${src("roads")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"path\",\"other\"]]],\"minzoom\":14,\"paint\":{\"line-color\":\"${p.path}\",\"line-width\":1,\"line-dasharray\":[2,1.5]}}",
            "{\"id\":\"pm-road-minor-casing\",\"type\":\"line\",${src("roads")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"minor_road\",\"medium_road\"]]],\"minzoom\":12,\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadCasing}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],12,1,18,14]}}",
            "{\"id\":\"pm-road-minor\",\"type\":\"line\",${src("roads")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"minor_road\",\"medium_road\"]]],\"minzoom\":12,\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadMinor}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],12,0.6,18,11]}}",
            "{\"id\":\"pm-road-major-casing\",\"type\":\"line\",${src("roads")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"highway\",\"major_road\"]]],\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadCasing}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],5,0.8,18,22]}}",
            "{\"id\":\"pm-road-major\",\"type\":\"line\",${src("roads")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"highway\",\"major_road\"]]],\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadMajor}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],5,0.4,18,18]}}",
            "{\"id\":\"pm-boundary\",\"type\":\"line\",${src("boundaries")},\"paint\":{\"line-color\":\"${p.boundary}\",\"line-width\":1,\"line-dasharray\":[4,2]}}",
            "{\"id\":\"pm-place\",\"type\":\"symbol\",${src("places")},\"filter\":[\"in\",[\"get\",\"kind\"],[\"literal\",[\"locality\",\"region\",\"country\",\"neighbourhood\",\"macrohood\"]]],\"layout\":{\"text-field\":$name,\"text-font\":[\"$FONT\"],\"text-size\":[\"interpolate\",[\"linear\"],[\"zoom\"],4,11,14,16],\"text-max-width\":8},\"paint\":{\"text-color\":\"${p.text}\",\"text-halo-color\":\"${p.halo}\",\"text-halo-width\":1.4}}",
        )
    }

    // ------------------------------------------------------------ OpenMapTiles の作り

    private fun openMapTiles(p: Palette): List<String> {
        val name = "[\"coalesce\",[\"get\",\"name:ja\"],[\"get\",\"name\"]]"
        return listOf(
            "{\"id\":\"omt-landcover\",\"type\":\"fill\",${src("landcover")},\"filter\":[\"in\",[\"get\",\"class\"],[\"literal\",[\"grass\",\"wood\",\"forest\",\"farmland\",\"wetland\"]]],\"paint\":{\"fill-color\":\"${p.green}\"}}",
            "{\"id\":\"omt-landuse\",\"type\":\"fill\",${src("landuse")},\"paint\":{\"fill-color\":\"${p.urban}\"}}",
            "{\"id\":\"omt-park\",\"type\":\"fill\",${src("park")},\"paint\":{\"fill-color\":\"${p.green}\"}}",
            "{\"id\":\"omt-water\",\"type\":\"fill\",${src("water")},\"paint\":{\"fill-color\":\"${p.water}\"}}",
            "{\"id\":\"omt-waterway\",\"type\":\"line\",${src("waterway")},\"paint\":{\"line-color\":\"${p.water}\",\"line-width\":[\"interpolate\",[\"linear\"],[\"zoom\"],8,0.6,14,2.5]}}",
            "{\"id\":\"omt-building\",\"type\":\"fill\",${src("building")},\"minzoom\":14,\"paint\":{\"fill-color\":\"${p.building}\"}}",
            "{\"id\":\"omt-rail\",\"type\":\"line\",${src("transportation")},\"filter\":[\"==\",[\"get\",\"class\"],\"rail\"],\"minzoom\":9,\"paint\":{\"line-color\":\"${p.rail}\",\"line-width\":1,\"line-dasharray\":[3,2]}}",
            "{\"id\":\"omt-path\",\"type\":\"line\",${src("transportation")},\"filter\":[\"in\",[\"get\",\"class\"],[\"literal\",[\"path\",\"track\"]]],\"minzoom\":14,\"paint\":{\"line-color\":\"${p.path}\",\"line-width\":1,\"line-dasharray\":[2,1.5]}}",
            "{\"id\":\"omt-road-minor-casing\",\"type\":\"line\",${src("transportation")},\"filter\":[\"in\",[\"get\",\"class\"],[\"literal\",[\"minor\",\"service\",\"tertiary\"]]],\"minzoom\":12,\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadCasing}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],12,1,18,14]}}",
            "{\"id\":\"omt-road-minor\",\"type\":\"line\",${src("transportation")},\"filter\":[\"in\",[\"get\",\"class\"],[\"literal\",[\"minor\",\"service\",\"tertiary\"]]],\"minzoom\":12,\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadMinor}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],12,0.6,18,11]}}",
            "{\"id\":\"omt-road-major-casing\",\"type\":\"line\",${src("transportation")},\"filter\":[\"in\",[\"get\",\"class\"],[\"literal\",[\"motorway\",\"trunk\",\"primary\",\"secondary\"]]],\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadCasing}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],5,0.8,18,22]}}",
            "{\"id\":\"omt-road-major\",\"type\":\"line\",${src("transportation")},\"filter\":[\"in\",[\"get\",\"class\"],[\"literal\",[\"motorway\",\"trunk\",\"primary\",\"secondary\"]]],\"layout\":{\"line-cap\":\"round\",\"line-join\":\"round\"},\"paint\":{\"line-color\":\"${p.roadMajor}\",\"line-width\":[\"interpolate\",[\"exponential\",1.6],[\"zoom\"],5,0.4,18,18]}}",
            "{\"id\":\"omt-boundary\",\"type\":\"line\",${src("boundary")},\"paint\":{\"line-color\":\"${p.boundary}\",\"line-width\":1,\"line-dasharray\":[4,2]}}",
            "{\"id\":\"omt-place\",\"type\":\"symbol\",${src("place")},\"layout\":{\"text-field\":$name,\"text-font\":[\"$FONT\"],\"text-size\":[\"interpolate\",[\"linear\"],[\"zoom\"],4,11,14,16],\"text-max-width\":8},\"paint\":{\"text-color\":\"${p.text}\",\"text-halo-color\":\"${p.halo}\",\"text-halo-width\":1.4}}",
        )
    }

    // ------------------------------------------------------------ 構成が分からないベクタタイル

    /** レイヤーの名前から色を決めて、面・線・点を全部描く。 */
    private fun generic(layers: List<String>, dark: Boolean): List<String> {
        val out = ArrayList<String>()
        for ((i, id) in layers.withIndex()) {
            val hue = (i * 47) % 360
            val color = hsl(hue, if (dark) 0.35 else 0.45, if (dark) 0.35 else 0.72)
            val line = hsl(hue, 0.5, if (dark) 0.6 else 0.4)
            val s = "\"source\":\"$BASE_SOURCE\",\"source-layer\":"
            val q = StringBuilder().also { GeoJsonOut.string(it, id) }
            out.add("{\"id\":\"g-fill-$i\",\"type\":\"fill\",$s$q,\"filter\":[\"==\",[\"geometry-type\"],\"Polygon\"],\"paint\":{\"fill-color\":\"$color\",\"fill-opacity\":0.6,\"fill-outline-color\":\"$line\"}}")
            out.add("{\"id\":\"g-line-$i\",\"type\":\"line\",$s$q,\"filter\":[\"==\",[\"geometry-type\"],\"LineString\"],\"paint\":{\"line-color\":\"$line\",\"line-width\":1.2}}")
            out.add("{\"id\":\"g-point-$i\",\"type\":\"circle\",$s$q,\"filter\":[\"==\",[\"geometry-type\"],\"Point\"],\"paint\":{\"circle-radius\":3,\"circle-color\":\"$line\"}}")
        }
        return out
    }

    private fun hsl(h: Int, s: Double, l: Double): String {
        val c = (1 - Math.abs(2 * l - 1)) * s
        val x = c * (1 - Math.abs((h / 60.0) % 2 - 1))
        val m = l - c / 2
        val (r, g, b) = when (h / 60) {
            0 -> Triple(c, x, 0.0); 1 -> Triple(x, c, 0.0); 2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c); 4 -> Triple(x, 0.0, c); else -> Triple(c, 0.0, x)
        }
        fun h2(v: Double) = Math.round((v + m) * 255).toInt().coerceIn(0, 255).toString(16).padStart(2, '0')
        return "#" + h2(r) + h2(g) + h2(b)
    }

    // ------------------------------------------------------------ URL

    /** パスの URL 用の書き方(UTF-8 の文字は %XX、「/」はそのまま)。 */
    fun encodePath(path: String): String {
        val sb = StringBuilder()
        for (b in path.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xff
            if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code || c == '/'.code) {
                sb.append(c.toChar())
            } else {
                sb.append('%').append("0123456789ABCDEF"[c shr 4]).append("0123456789ABCDEF"[c and 15])
            }
        }
        return sb.toString()
    }
}
