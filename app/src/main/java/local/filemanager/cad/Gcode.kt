package local.filemanager

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** 線の種類。画面の色分けに使う。 */
enum class GType { OUTER, INNER, INFILL, SOLID, SUPPORT, OTHER }

/** 1 層。線の番号 [start, end) が、この層の線。 */
class GcodeLayer(val z: Float, val start: Int, val end: Int)

/** 材料を出しながら動いた線の集まり。xy は 1 本につき x0, y0, x1, y1(mm)。widths は線の幅(0.01mm 単位)。 */
class Toolpath(
    val xy: FloatArray,
    val types: ByteArray,
    val widths: ByteArray,
    val layers: List<GcodeLayer>,
    val minX: Float,
    val minY: Float,
    val maxX: Float,
    val maxY: Float,
) {
    /** 線の座標(xy)を手放した写し。座標を表示用の領域に移したあと、メモリを空けるために使う(層・種類・範囲はそのまま)。 */
    fun withoutGeometry() = Toolpath(FloatArray(0), types, widths, layers, minX, minY, maxX, maxY)
}

/**
 * G-code を読んで、層ごとの線にする。Android に依存しない。
 * Bambu Studio の書き方を基本に、OrcaSlicer・PrusaSlicer・Cura の層と種類の目印も読む。目印が無ければ、高さで層を分ける。
 */
object Gcode {
    const val MAX_SEGMENTS = 4_000_000
    private const val MAX_LAYERS = 100_000
    private const val ARC_STEP_MM = 0.6

    /** 幅が書かれていないファイル(Cura など)で使う幅(mm)。0.4mm ノズルの普通の値。 */
    const val DEFAULT_WIDTH = 0.42f

    /** 3MF の中の plate_N.gcode を読む。 */
    fun parseEntry(input: InputStream, entry: String, check: () -> Unit = {}): Toolpath {
        val zip = ZipInputStream(input)
        while (true) {
            val e = zip.nextEntry ?: throw OpException(Txt(R.string.gcode_no_layers))
            if (e.name == entry) return parse(zip, check)
        }
    }

    fun typeOf(name: String): GType {
        val n = name.trim().lowercase()
        return when {
            "support" in n -> GType.SUPPORT
            n == "outer wall" || n == "external perimeter" || n == "wall-outer" || n.startsWith("overhang") -> GType.OUTER
            n == "inner wall" || n == "perimeter" || n == "wall-inner" -> GType.INNER
            n == "sparse infill" || n == "internal infill" || n == "fill" -> GType.INFILL
            "solid" in n || "surface" in n || "bridge" in n || n == "skin" || n == "ironing" || n.startsWith("gap") || n == "floating vertical shell" -> GType.SOLID
            else -> GType.OTHER
        }
    }

    fun parse(input: InputStream, check: () -> Unit = {}): Toolpath {
        val reader = BufferedReader(InputStreamReader(input, Charsets.ISO_8859_1), 1 shl 16)
        var xy = FloatArray(4 * 4096)
        var types = ByteArray(4096)
        var widths = ByteArray(4096)
        var width = (DEFAULT_WIDTH * 100).toInt()
        var n = 0
        val starts = ArrayList<Int>()
        val zs = ArrayList<Float>()
        var marked = false // 層の目印があるファイル
        var type = GType.OTHER
        var x = 0.0; var y = 0.0; var z = 0.0; var e = 0.0
        var absPos = true
        var absE = true
        var eFixed = false // M82 / M83 で指定されたら、G90 / G91 では変えない

        fun newLayer(height: Float) {
            if (starts.size >= MAX_LAYERS) throw OpException(Txt(R.string.gcode_too_big))
            starts.add(n); zs.add(height)
        }

        fun add(x0: Double, y0: Double, x1: Double, y1: Double) {
            if (marked) {
                if (zs.isNotEmpty() && zs.last().isNaN()) zs[zs.lastIndex] = z.toFloat()
            } else if (zs.isEmpty() || abs(z - zs.last()) > 1e-3) {
                newLayer(z.toFloat())
            }
            if (n >= MAX_SEGMENTS) throw OpException(Txt(R.string.gcode_too_big))
            if (n >= types.size) {
                types = types.copyOf(minOf(types.size * 2, MAX_SEGMENTS))
                widths = widths.copyOf(types.size)
                xy = xy.copyOf(types.size * 4)
            }
            xy[n * 4] = x0.toFloat(); xy[n * 4 + 1] = y0.toFloat(); xy[n * 4 + 2] = x1.toFloat(); xy[n * 4 + 3] = y1.toFloat()
            types[n] = type.ordinal.toByte()
            widths[n] = width.toByte()
            n++
        }

        fun marker() {
            // 最初の目印より前(印刷前の準備の線)は捨てる
            if (!marked) { n = 0; starts.clear(); zs.clear(); marked = true }
            newLayer(Float.NaN)
        }

        var lines = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (++lines % 20_000 == 0) check()
            if (line.isEmpty()) continue
            if (line[0] == ';') {
                val c = line.substring(1).trim()
                when {
                    c == "CHANGE_LAYER" || c == "LAYER_CHANGE" || c.startsWith("LAYER:") -> marker()
                    c.startsWith("FEATURE:") -> type = typeOf(c.substring(8))
                    c.startsWith("TYPE:") -> type = typeOf(c.substring(5))
                    // Bambu は LINE_WIDTH、Orca・Prusa は WIDTH。ノズルが細いと、幅も細い
                    c.startsWith("LINE_WIDTH:") || c.startsWith("WIDTH:") ->
                        parseFloatOrNull(c.substringAfter(':').trim())?.let { if (it > 0f) width = (it * 100 + 0.5f).toInt().coerceIn(5, 255) }
                    c.startsWith("Z_HEIGHT:") || c.startsWith("Z:") ->
                        if (marked && zs.isNotEmpty()) parseFloatOrNull(c.substringAfter(':').trim())?.let { zs[zs.lastIndex] = it }
                }
                continue
            }
            val first = line[0]
            if (first != 'G' && first != 'M') continue
            var i = 1
            var code = 0
            while (i < line.length && line[i] in '0'..'9' && code < 100_000) code = code * 10 + (line[i++] - '0')
            if (first == 'M') {
                if (code == 82) { absE = true; eFixed = true } else if (code == 83) { absE = false; eFixed = true }
                continue
            }
            if (code == 90) { absPos = true; if (!eFixed) absE = true; continue }
            if (code == 91) { absPos = false; if (!eFixed) absE = false; continue }
            if (code > 3 && code != 92) continue

            var px: Double? = null; var py: Double? = null; var pz: Double? = null; var pe: Double? = null
            var pi = 0.0; var pj = 0.0; var arc = false
            while (i < line.length) {
                val k = line[i++]
                if (k == ';') break
                if (k !in 'A'..'Z') continue
                val from = i
                while (i < line.length && (line[i] in '0'..'9' || line[i] == '.' || line[i] == '-' || line[i] == '+')) i++
                val v = parseDoubleOrNull(line.substring(from, i)) ?: continue
                if (!v.isFinite() || abs(v) > 1e6) continue
                when (k) {
                    'X' -> px = v
                    'Y' -> py = v
                    'Z' -> pz = v
                    'E' -> pe = v
                    'I' -> { pi = v; arc = true }
                    'J' -> { pj = v; arc = true }
                }
            }
            if (code == 92) {
                px?.let { x = it }; py?.let { y = it }; pz?.let { z = it }; pe?.let { e = it }
                continue
            }
            val nx = px?.let { if (absPos) it else x + it } ?: x
            val ny = py?.let { if (absPos) it else y + it } ?: y
            pz?.let { z = if (absPos) it else z + it }
            var de = 0.0
            pe?.let { if (absE) { de = it - e; e = it } else { de = it; e += it } }
            if (de > 0) {
                if (code >= 2 && arc) {
                    // 円弧(G2 は時計回り、G3 は反時計回り)を、短い直線に分ける
                    val cx = x + pi
                    val cy = y + pj
                    val r = hypot(pi, pj)
                    val a0 = atan2(y - cy, x - cx)
                    var sweep = atan2(ny - cy, nx - cx) - a0
                    if (code == 2 && sweep >= -1e-9) sweep -= 2 * PI
                    if (code == 3 && sweep <= 1e-9) sweep += 2 * PI
                    val steps = ceil(r * abs(sweep) / ARC_STEP_MM).toInt().coerceIn(1, 360)
                    var lx = x; var ly = y
                    for (s in 1..steps) {
                        val tx = if (s == steps) nx else cx + r * cos(a0 + sweep * s / steps)
                        val ty = if (s == steps) ny else cy + r * sin(a0 + sweep * s / steps)
                        add(lx, ly, tx, ty)
                        lx = tx; ly = ty
                    }
                } else if (nx != x || ny != y) {
                    add(x, y, nx, ny)
                }
            }
            x = nx; y = ny
        }

        val layers = ArrayList<GcodeLayer>()
        for (i in starts.indices) {
            val end = if (i + 1 < starts.size) starts[i + 1] else n
            if (end > starts[i]) layers.add(GcodeLayer(zs[i], starts[i], end))
        }
        if (layers.isEmpty()) throw OpException(Txt(R.string.gcode_no_layers))

        // 表示の範囲は、部品とサポートの線から決める(端の準備の線で小さくならないように)
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        fun include(i: Int) {
            for (p in 0 until 2) {
                val a = xy[i * 4 + p * 2]; val b = xy[i * 4 + p * 2 + 1]
                if (a < minX) minX = a
                if (a > maxX) maxX = a
                if (b < minY) minY = b
                if (b > maxY) maxY = b
            }
        }
        val from = layers.first().start
        for (i in from until n) if (types[i].toInt() != GType.OTHER.ordinal) include(i)
        if (minX > maxX) for (i in from until n) include(i)
        return Toolpath(xy, types, widths, layers, minX, minY, maxX, maxY)
    }
}
