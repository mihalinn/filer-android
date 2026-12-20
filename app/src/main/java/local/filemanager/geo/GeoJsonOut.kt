package local.filemanager

/** GeoDoc を、地図の画面(MapLibre)に渡す GeoJSON の文字にする。色は各 Feature の `_c` に入れる。 */
object GeoJsonOut {
    /** 色の決まっていない線・面に順に使う色(明るい地図でも暗い地図でも見える、はっきりした色) */
    val PALETTE = listOf("#e53935", "#1e88e5", "#43a047", "#fb8c00", "#8e24aa", "#00acc1", "#d81b60", "#6d4c41", "#7cb342", "#3949ab")

    /** 各 Feature の色(決まっていない線・面には、順にパレットの色)。write と同じ決め方。 */
    private fun colorsOf(doc: GeoDoc): List<String> {
        var colorIndex = 0
        return doc.features.map { f ->
            f.color ?: when (f.kind) {
                GeoKind.WAYPOINT -> "#e53935"
                else -> PALETTE[colorIndex++ % PALETTE.size]
            }
        }
    }

    /** 点として描かれるものの色の一覧(点の印の絵を、色ごとに用意するため)。 */
    fun pointColors(doc: GeoDoc): Set<String> {
        val colors = colorsOf(doc)
        val out = LinkedHashSet<String>()
        for ((i, f) in doc.features.withIndex()) if (f.geoms.any { it is GeoShape.Point }) out.add(colors[i])
        return out
    }

    fun write(doc: GeoDoc, out: Appendable) {
        out.append("{\"type\":\"FeatureCollection\",\"features\":[")
        var first = true
        val colors = colorsOf(doc)
        for ((fi, f) in doc.features.withIndex()) {
            val color = colors[fi]
            for (g in f.geoms) {
                if (!first) out.append(',')
                first = false
                out.append("{\"type\":\"Feature\",\"properties\":{")
                prop(out, "_c", color, true)
                prop(out, "_k", f.kind.name.lowercase(), false)
                f.name?.takeIf { it.isNotBlank() }?.let { prop(out, "name", it, false) }
                f.desc?.takeIf { it.isNotBlank() }?.let { prop(out, "desc", it.take(2000), false) }
                f.folder?.takeIf { it.isNotBlank() }?.let { prop(out, "folder", it, false) }
                for ((k, v) in f.props) if (k.isNotBlank()) prop(out, "p_$k", v.take(500), false)
                out.append("},\"geometry\":")
                geometry(out, g)
                out.append('}')
            }
        }
        out.append("]}")
    }

    fun toString(doc: GeoDoc): String = StringBuilder().also { write(doc, it) }.toString()

    private fun prop(out: Appendable, k: String, v: String, firstProp: Boolean) {
        if (!firstProp) out.append(',')
        string(out, k)
        out.append(':')
        string(out, v)
    }

    private fun geometry(out: Appendable, g: GeoShape) {
        when (g) {
            is GeoShape.Point -> {
                out.append("{\"type\":\"Point\",\"coordinates\":[")
                num(out, g.lon); out.append(','); num(out, g.lat)
                out.append("]}")
            }
            is GeoShape.Line -> {
                out.append("{\"type\":\"LineString\",\"coordinates\":")
                ring(out, g.coords)
                out.append('}')
            }
            is GeoShape.Polygon -> {
                out.append("{\"type\":\"Polygon\",\"coordinates\":[")
                for ((i, r) in g.rings.withIndex()) {
                    if (i > 0) out.append(',')
                    ring(out, r)
                }
                out.append("]}")
            }
        }
    }

    private fun ring(out: Appendable, c: Coords) {
        out.append('[')
        for (i in 0 until c.size) {
            if (i > 0) out.append(',')
            out.append('[')
            num(out, c.lon(i)); out.append(','); num(out, c.lat(i))
            out.append(']')
        }
        out.append(']')
    }

    /** 小数 7 桁(約 1cm)まで。指数表記にならないよう自前で書く。 */
    fun num(out: Appendable, v: Double) {
        if (v.isNaN() || v.isInfinite()) { out.append('0'); return }
        var r = Math.round(Math.abs(v) * 1e7)
        if (v < 0 && r != 0L) out.append('-')
        val whole = r / 10_000_000
        var frac = r % 10_000_000
        out.append(whole.toString())
        if (frac != 0L) {
            var digits = 7
            while (frac % 10 == 0L) { frac /= 10; digits-- }
            out.append('.')
            val s = frac.toString()
            for (i in 0 until digits - s.length) out.append('0')
            out.append(s)
        }
    }

    fun string(out: Appendable, s: String) {
        out.append('"')
        for (ch in s) {
            when {
                ch == '"' -> out.append("\\\"")
                ch == '\\' -> out.append("\\\\")
                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\t' -> out.append("\\t")
                ch < ' ' -> out.append(String.format("\\u%04x", ch.code))
                else -> out.append(ch)
            }
        }
        out.append('"')
    }
}
