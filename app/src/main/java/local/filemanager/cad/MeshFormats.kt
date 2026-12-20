package local.filemanager

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.StringTokenizer
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** 色が無い頂点の目印 */
internal const val NO_COLOR = 0

/**
 * 数字を読む(読めなければ null)。結果は String.toFloatOrNull と同じ。
 * Kotlin の toFloatOrNull は、呼ぶたびに正規表現の照合(Android では ICU のネイティブ領域)を作る。
 * 頂点が何百万もある 3D の読み込みで、ネイティブのメモリを使い切って落ちた(2026-12-16)ので、こちらを使う。
 */
internal fun parseFloatOrNull(s: String?): Float? {
    if (s == null) return null
    return try { java.lang.Float.parseFloat(s) } catch (e: NumberFormatException) { null }
}

/** parseFloatOrNull の Double 版(String.toDoubleOrNull と同じ結果)。 */
internal fun parseDoubleOrNull(s: String?): Double? {
    if (s == null) return null
    return try { java.lang.Double.parseDouble(s) } catch (e: NumberFormatException) { null }
}

/** 三角形(または点)を集めて Mesh にする。座標は Z が上。Y が上の形式(OBJ)は yUp = true で起こし直す。 */
internal class MeshBuilder(private val yUp: Boolean = false, private val maxVertices: Int = MAX_VERTICES) {
    private var pos = FloatArray(3 * 3 * 4096)
    private var col = FloatArray(0)
    private var n = 0
    private var colored = false
    private val min = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
    private val max = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)

    val vertexCount: Int get() = n

    /** color: 0xAARRGGBB(NO_COLOR = 色なし) */
    fun vertex(x0: Float, y0: Float, z0: Float, color: Int = NO_COLOR) {
        if (x0.isNaN() || y0.isNaN() || z0.isNaN() || x0.isInfinite() || y0.isInfinite() || z0.isInfinite()) throw BadVertex
        if (n >= maxVertices) throw OpException(Txt(R.string.mesh_formats_001))
        val x = x0
        val y = if (yUp) -z0 else y0
        val z = if (yUp) y0 else z0
        if (n * 3 + 3 > pos.size) pos = pos.copyOf(pos.size * 2)
        pos[n * 3] = x; pos[n * 3 + 1] = y; pos[n * 3 + 2] = z
        if (x < min[0]) min[0] = x
        if (y < min[1]) min[1] = y
        if (z < min[2]) min[2] = z
        if (x > max[0]) max[0] = x
        if (y > max[1]) max[1] = y
        if (z > max[2]) max[2] = z
        if (color != NO_COLOR) {
            if (!colored) {
                colored = true
                col = FloatArray(maxOf(pos.size, 3 * (n + 1))) { UNSET }
            }
        }
        if (colored) {
            if (n * 3 + 3 > col.size) col = col.copyOf(maxOf(pos.size, col.size * 2)).also { java.util.Arrays.fill(it, col.size, it.size, UNSET) }
            if (color != NO_COLOR) {
                col[n * 3] = ((color shr 16) and 0xFF) / 255f
                col[n * 3 + 1] = ((color shr 8) and 0xFF) / 255f
                col[n * 3 + 2] = (color and 0xFF) / 255f
            }
        }
        n++
    }

    /** 途中まで入れた三角形を取り消す(mark: 入れ始める前の vertexCount) */
    fun rollbackTo(mark: Int) {
        if (mark in 0..n) n = mark
    }

    /** NaN や無限大の座標。その三角形は捨てる */
    object BadVertex : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    fun build(points: Boolean = false): Mesh {
        val count = if (points) n else n - n % 3
        if (count == 0) throw OpException(if (points) Txt(R.string.mesh_formats_002) else Txt(R.string.mesh_formats_003))
        val buf = ByteBuffer.allocateDirect(count * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(pos, 0, count * 3)
        buf.flip()
        var cbuf: java.nio.FloatBuffer? = null
        if (colored) {
            cbuf = ByteBuffer.allocateDirect(count * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (i in 0 until count * 3) cbuf.put(if (i < col.size && col[i] != UNSET) col[i] else 0.8f)
            cbuf.flip()
        }
        return Mesh(buf, count, min, max, cbuf, points)
    }

    companion object {
        const val MAX_VERTICES = 6_000_000
        private const val UNSET = -1f
    }
}

internal fun rgb(r: Float, g: Float, b: Float): Int {
    fun c(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
}

/** OBJ・PLY・OFF・3MF の読み込み。Android に依存しない。 */
object MeshFormats {
    const val MAX_TEXT_BYTES = 60L * 1024 * 1024
    const val MAX_BINARY_BYTES = 120L * 1024 * 1024

    private val names = setOf("obj", "ply", "off", "3mf", "stl")

    fun supports(ext: String): Boolean = ext in names

    /** 拡張子で読み分ける(STL も含む)。 */
    fun parse(ext: String, input: InputStream, size: Long): Mesh = when (ext) {
        "stl" -> Stl.parse(input, size)
        "obj" -> { limit(size, MAX_TEXT_BYTES); parseObj(input) }
        "ply" -> { limit(size, MAX_BINARY_BYTES); parsePly(input) }
        "off" -> { limit(size, MAX_TEXT_BYTES); parseOff(input) }
        "3mf" -> { limit(size, MAX_TEXT_BYTES); parse3mf(input) }
        else -> throw OpException(Txt(R.string.mesh_formats_004))
    }

    /** 画面で 3MF を開くとき。大きさの上限は parse と同じ。 */
    fun open3mf(input: InputStream, size: Long): ThreeMf {
        limit(size, MAX_TEXT_BYTES)
        return load3mf(input)
    }

    private fun limit(size: Long, max: Long) {
        if (size > max) throw OpException(Txt(R.string.mesh_formats_005, max / 1024 / 1024))
    }

    // ---------------------------------------------------------------- OBJ

    /** 頂点(v)と面(f)だけを読む。頂点の後ろに r g b が付く拡張があれば色にする。材質(.mtl)は読まない。 */
    fun parseObj(input: InputStream): Mesh {
        var xs = FloatArray(3 * 4096)
        var cs = IntArray(4096)
        var vn = 0
        var anyColor = false
        val b = MeshBuilder(yUp = true)
        val reader = BufferedReader(InputStreamReader(input, Charsets.ISO_8859_1), 1 shl 16)
        val idx = IntArray(64)
        var faces = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.length < 3) continue
            val c0 = line[0]
            if (c0 == 'v' && line[1] == ' ') {
                val st = StringTokenizer(line, " \t", false)
                st.nextToken()
                if (st.countTokens() < 3) continue
                val x = parseFloatOrNull(st.nextToken()) ?: Float.NaN
                val y = parseFloatOrNull(st.nextToken()) ?: Float.NaN
                val z = parseFloatOrNull(st.nextToken()) ?: Float.NaN
                var color = NO_COLOR
                if (st.countTokens() >= 3) {
                    val r = parseFloatOrNull(st.nextToken())
                    val g = parseFloatOrNull(st.nextToken())
                    val bl = parseFloatOrNull(st.nextToken())
                    if (r != null && g != null && bl != null) {
                        color = if (r > 1f || g > 1f || bl > 1f) rgb(r / 255f, g / 255f, bl / 255f) else rgb(r, g, bl)
                        anyColor = true
                    }
                }
                if (vn * 3 + 3 > xs.size) xs = xs.copyOf(xs.size * 2)
                if (vn >= cs.size) cs = cs.copyOf(cs.size * 2)
                xs[vn * 3] = x; xs[vn * 3 + 1] = y; xs[vn * 3 + 2] = z
                cs[vn] = color
                vn++
            } else if (c0 == 'f' && (line[1] == ' ' || line[1] == '\t')) {
                val st = StringTokenizer(line, " \t", false)
                st.nextToken()
                var k = 0
                var bad = false
                while (st.hasMoreTokens() && k < idx.size) {
                    val t = st.nextToken()
                    val slash = t.indexOf('/')
                    val v = (if (slash < 0) t else t.substring(0, slash)).toIntOrNull()
                    if (v == null || v == 0) { bad = true; break }
                    val i = if (v > 0) v - 1 else vn + v
                    if (i < 0 || i >= vn) { bad = true; break }
                    idx[k++] = i
                }
                if (bad || k < 3) continue
                // 多角形は、最初の頂点から扇形に三角形へ分ける
                for (t in 1 until k - 1) {
                    val ia = idx[0]; val ib = idx[t]; val ic = idx[t + 1]
                    val mark = b.vertexCount
                    try {
                        b.vertex(xs[ia * 3], xs[ia * 3 + 1], xs[ia * 3 + 2], if (anyColor) cs[ia] else NO_COLOR)
                        b.vertex(xs[ib * 3], xs[ib * 3 + 1], xs[ib * 3 + 2], if (anyColor) cs[ib] else NO_COLOR)
                        b.vertex(xs[ic * 3], xs[ic * 3 + 1], xs[ic * 3 + 2], if (anyColor) cs[ic] else NO_COLOR)
                        faces++
                    } catch (e: MeshBuilder.BadVertex) {
                        // 座標が読めない三角形は飛ばす(builder 側で途中まで入った頂点を戻せないので、3 つの検査を先に済ませる)
                        b.rollbackTo(mark)
                    }
                }
            }
        }
        if (faces == 0) throw OpException(Txt(R.string.mesh_formats_006))
        return b.build()
    }

    // ---------------------------------------------------------------- OFF

    fun parseOff(input: InputStream): Mesh {
        val reader = BufferedReader(InputStreamReader(input, Charsets.ISO_8859_1), 1 shl 16)
        fun next(): String? {
            while (true) {
                val l = reader.readLine() ?: return null
                val h = l.indexOf('#')
                val s = (if (h >= 0) l.substring(0, h) else l).trim()
                if (s.isNotEmpty()) return s
            }
        }
        val head = next() ?: throw OpException(Txt(R.string.mesh_formats_007))
        if (!head.uppercase().contains("OFF")) throw OpException(Txt(R.string.mesh_formats_008))
        val hasColor = head.uppercase().startsWith("C")
        var counts = head.substring(head.uppercase().indexOf("OFF") + 3).trim()
        if (counts.isEmpty()) counts = next() ?: throw OpException(Txt(R.string.mesh_formats_009))
        val ct = StringTokenizer(counts)
        if (ct.countTokens() < 2) throw OpException(Txt(R.string.mesh_formats_010))
        val nv = ct.nextToken().toIntOrNull() ?: throw OpException(Txt(R.string.mesh_formats_011))
        val nf = ct.nextToken().toIntOrNull() ?: throw OpException(Txt(R.string.mesh_formats_012))
        if (nv <= 0 || nv > MeshBuilder.MAX_VERTICES) throw OpException(Txt(R.string.mesh_formats_013))
        val xs = FloatArray(nv * 3)
        val cs = IntArray(nv)
        var anyColor = false
        for (i in 0 until nv) {
            val l = next() ?: throw OpException(Txt(R.string.mesh_formats_014))
            val st = StringTokenizer(l)
            if (st.countTokens() < 3) throw OpException(Txt(R.string.mesh_formats_015))
            xs[i * 3] = parseFloatOrNull(st.nextToken()) ?: Float.NaN
            xs[i * 3 + 1] = parseFloatOrNull(st.nextToken()) ?: Float.NaN
            xs[i * 3 + 2] = parseFloatOrNull(st.nextToken()) ?: Float.NaN
            if (hasColor && st.countTokens() >= 3) {
                cs[i] = offColor(st)
                anyColor = true
            }
        }
        val b = MeshBuilder()
        val idx = IntArray(64)
        var faces = 0
        for (f in 0 until nf) {
            val l = next() ?: break
            val st = StringTokenizer(l)
            val k = st.nextToken().toIntOrNull() ?: continue
            if (k < 3 || k > idx.size || st.countTokens() < k) continue
            var bad = false
            for (j in 0 until k) {
                val v = st.nextToken().toIntOrNull()
                if (v == null || v < 0 || v >= nv) { bad = true; break }
                idx[j] = v
            }
            if (bad) continue
            val fc = if (st.countTokens() >= 3) offColor(st) else NO_COLOR
            for (t in 1 until k - 1) {
                val tri = intArrayOf(idx[0], idx[t], idx[t + 1])
                val mark = b.vertexCount
                try {
                    for (v in tri) b.vertex(xs[v * 3], xs[v * 3 + 1], xs[v * 3 + 2], if (fc != NO_COLOR) fc else if (anyColor) cs[v] else NO_COLOR)
                    faces++
                } catch (e: MeshBuilder.BadVertex) {
                    b.rollbackTo(mark)
                }
            }
        }
        if (faces == 0) throw OpException(Txt(R.string.mesh_formats_016))
        return b.build()
    }

    /** 3 つ(または 4 つ)の数を色にする。すべて 1 以下の小数なら 0〜1、そうでなければ 0〜255 とみなす。 */
    private fun offColor(st: StringTokenizer): Int {
        val v = FloatArray(3) { parseFloatOrNull(st.nextToken()) ?: 0f }
        val unit = v.all { it <= 1f } && v.any { it.toString().contains('.') }
        return if (unit) rgb(v[0], v[1], v[2]) else rgb(v[0] / 255f, v[1] / 255f, v[2] / 255f)
    }

    // ---------------------------------------------------------------- PLY

    private class PlyProp(val name: String, val type: Int, val countType: Int, val isList: Boolean)
    private class PlyElement(val name: String, val count: Long, val props: ArrayList<PlyProp> = ArrayList())

    private val plyTypes = mapOf(
        "char" to 0, "int8" to 0, "uchar" to 1, "uint8" to 1, "short" to 2, "int16" to 2, "ushort" to 3, "uint16" to 3,
        "int" to 4, "int32" to 4, "uint" to 5, "uint32" to 5, "float" to 6, "float32" to 6, "double" to 7, "float64" to 7,
    )
    private val plySize = intArrayOf(1, 1, 2, 2, 4, 4, 4, 8)

    /** 値を 1 つずつ返す入力。ascii は空白区切り、binary は型の大きさで読む。 */
    private class PlyIn(private val input: InputStream, val ascii: Boolean, order: ByteOrder) {
        private val bb = ByteBuffer.allocate(8).order(order)
        private val sb = StringBuilder()

        fun value(type: Int): Double {
            if (ascii) {
                sb.setLength(0)
                var c = input.read()
                while (c >= 0 && c <= 32) c = input.read()
                if (c < 0) throw OpException(Txt(R.string.mesh_formats_017))
                while (c > 32) { sb.append(c.toChar()); c = input.read() }
                return parseDoubleOrNull(sb.toString()) ?: Double.NaN
            }
            val n = plySize[type]
            bb.clear()
            var got = 0
            while (got < n) {
                val r = input.read(bb.array(), got, n - got)
                if (r < 0) throw OpException(Txt(R.string.mesh_formats_018))
                got += r
            }
            return when (type) {
                0 -> bb.get(0).toDouble()
                1 -> (bb.get(0).toInt() and 0xFF).toDouble()
                2 -> bb.getShort(0).toDouble()
                3 -> (bb.getShort(0).toInt() and 0xFFFF).toDouble()
                4 -> bb.getInt(0).toDouble()
                5 -> (bb.getInt(0).toLong() and 0xFFFFFFFFL).toDouble()
                6 -> bb.getFloat(0).toDouble()
                else -> bb.getDouble(0)
            }
        }
    }

    fun parsePly(input0: InputStream): Mesh {
        val input = BufferedInputStream(input0, 1 shl 16)
        fun headerLine(): String? {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (sb.isEmpty()) null else sb.toString()
                if (c == '\n'.code) return sb.toString().trimEnd('\r')
                if (sb.length > 4096) throw OpException(Txt(R.string.mesh_formats_019))
                sb.append(c.toChar())
            }
        }
        if (headerLine()?.trim() != "ply") throw OpException(Txt(R.string.mesh_formats_020))
        var format = ""
        val elements = ArrayList<PlyElement>()
        while (true) {
            val l = headerLine() ?: throw OpException(Txt(R.string.mesh_formats_021))
            val t = l.trim().split(Regex("\\s+"))
            when (t[0]) {
                "format" -> format = t.getOrElse(1) { "" }
                "element" -> elements.add(PlyElement(t.getOrElse(1) { "" }, t.getOrElse(2) { "0" }.toLongOrNull() ?: 0L))
                "property" -> {
                    val el = elements.lastOrNull() ?: continue
                    if (t.getOrNull(1) == "list") {
                        val ct = plyTypes[t.getOrNull(2)] ?: throw OpException(Txt(R.string.mesh_formats_022))
                        val it = plyTypes[t.getOrNull(3)] ?: throw OpException(Txt(R.string.mesh_formats_023))
                        el.props.add(PlyProp(t.getOrElse(4) { "" }, it, ct, true))
                    } else {
                        val ty = plyTypes[t.getOrNull(1)] ?: throw OpException(Txt(R.string.mesh_formats_024))
                        el.props.add(PlyProp(t.getOrElse(2) { "" }, ty, 0, false))
                    }
                }
                "end_header" -> break
            }
        }
        val rd = when (format) {
            "ascii" -> PlyIn(input, true, ByteOrder.LITTLE_ENDIAN)
            "binary_little_endian" -> PlyIn(input, false, ByteOrder.LITTLE_ENDIAN)
            "binary_big_endian" -> PlyIn(input, false, ByteOrder.BIG_ENDIAN)
            else -> throw OpException(Txt(R.string.mesh_formats_025, format))
        }
        var xs = FloatArray(0)
        var cs = IntArray(0)
        var vn = 0
        var anyColor = false
        val b = MeshBuilder()
        var faces = 0
        for (el in elements) {
            if (el.count < 0 || el.count > MeshBuilder.MAX_VERTICES.toLong() * 2) throw OpException(Txt(R.string.mesh_formats_026))
            val isVertex = el.name == "vertex"
            val isFace = el.name == "face"
            if (isVertex) {
                xs = FloatArray((el.count * 3).toInt())
                cs = IntArray(el.count.toInt())
            }
            val ix = el.props.indexOfFirst { !it.isList && it.name == "x" }
            val iy = el.props.indexOfFirst { !it.isList && it.name == "y" }
            val iz = el.props.indexOfFirst { !it.isList && it.name == "z" }
            fun colorIndex(vararg n: String) = el.props.indexOfFirst { !it.isList && it.name in n }
            val ir = colorIndex("red", "r", "diffuse_red")
            val ig = colorIndex("green", "g", "diffuse_green")
            val ib = colorIndex("blue", "b", "diffuse_blue")
            val il = el.props.indexOfFirst { it.isList && (it.name == "vertex_indices" || it.name == "vertex_index") }
            val vals = DoubleArray(el.props.size)
            var list = IntArray(256)
            val isStrip = el.name == "tristrips"
            for (r in 0 until el.count.toInt()) {
                var listLen = 0
                for ((pi, p) in el.props.withIndex()) {
                    if (p.isList) {
                        val cnt = rd.value(p.countType).toInt()
                        if (cnt < 0 || cnt > 20_000_000) throw OpException(Txt(R.string.mesh_formats_027))
                        if (pi == il && cnt > list.size) list = IntArray(cnt)
                        for (j in 0 until cnt) {
                            val v = rd.value(p.type)
                            if (pi == il) list[j] = v.toInt()
                        }
                        if (pi == il) listLen = cnt
                    } else {
                        vals[pi] = rd.value(p.type)
                    }
                }
                fun channel(i: Int): Float {
                    val v = vals[i]
                    val ty = el.props[i].type
                    return (if (ty >= 6) v else v / 255.0).toFloat()
                }
                val color = if (ir >= 0 && ig >= 0 && ib >= 0) rgb(channel(ir), channel(ig), channel(ib)) else NO_COLOR
                if (isVertex) {
                    if (ix < 0 || iy < 0 || iz < 0) throw OpException(Txt(R.string.mesh_formats_028))
                    xs[r * 3] = vals[ix].toFloat(); xs[r * 3 + 1] = vals[iy].toFloat(); xs[r * 3 + 2] = vals[iz].toFloat()
                    cs[r] = color
                    if (color != NO_COLOR) anyColor = true
                    vn = r + 1
                } else if (isStrip && il >= 0 && listLen >= 3) {
                    // 三角形の帯(-1 で区切られる): 1 つずつずらして、向きを交互に反転する
                    var start = 0
                    for (k in 0..listLen) {
                        if (k < listLen && list[k] >= 0) continue
                        for (t in start + 2 until k) {
                            val a = list[t - 2]; val bb = list[t - 1]; val c = list[t]
                            val flip = (t - start) % 2 == 1
                            val tri = if (flip) intArrayOf(bb, a, c) else intArrayOf(a, bb, c)
                            if (tri.any { it !in 0 until vn } || a == bb || bb == c || a == c) continue
                            val mark = b.vertexCount
                            try {
                                for (v in tri) b.vertex(xs[v * 3], xs[v * 3 + 1], xs[v * 3 + 2], if (anyColor) cs[v] else NO_COLOR)
                                faces++
                            } catch (e: MeshBuilder.BadVertex) {
                                b.rollbackTo(mark)
                            }
                        }
                        start = k + 1
                    }
                } else if (isFace && il >= 0 && listLen >= 3) {
                    var ok = true
                    for (j in 0 until listLen) if (list[j] < 0 || list[j] >= vn) ok = false
                    if (!ok) continue
                    for (t in 1 until listLen - 1) {
                        val tri = intArrayOf(list[0], list[t], list[t + 1])
                        val mark = b.vertexCount
                        try {
                            for (v in tri) b.vertex(xs[v * 3], xs[v * 3 + 1], xs[v * 3 + 2], if (color != NO_COLOR) color else if (anyColor) cs[v] else NO_COLOR)
                            faces++
                        } catch (e: MeshBuilder.BadVertex) {
                            b.rollbackTo(mark)
                        }
                    }
                }
            }
        }
        if (vn == 0) throw OpException(Txt(R.string.mesh_formats_029))
        if (faces > 0) return b.build()
        // 面が無ければ点群として見せる
        val p = MeshBuilder(maxVertices = MeshBuilder.MAX_VERTICES)
        for (i in 0 until vn) {
            try { p.vertex(xs[i * 3], xs[i * 3 + 1], xs[i * 3 + 2], if (anyColor) cs[i] else NO_COLOR) } catch (e: MeshBuilder.BadVertex) { /* 飛ばす */ }
        }
        return p.build(points = true)
    }

    // ---------------------------------------------------------------- 3MF

    private class Affine3(val m: DoubleArray) {
        fun x(x: Double, y: Double, z: Double) = x * m[0] + y * m[3] + z * m[6] + m[9]
        fun y(x: Double, y: Double, z: Double) = x * m[1] + y * m[4] + z * m[7] + m[10]
        fun z(x: Double, y: Double, z: Double) = x * m[2] + y * m[5] + z * m[8] + m[11]

        /** this を先に、o を後に当てる合成 */
        fun then(o: Affine3): Affine3 {
            val r = DoubleArray(12)
            for (c in 0 until 3) {
                for (row in 0 until 3) {
                    r[row * 3 + c] = m[row * 3] * o.m[c] + m[row * 3 + 1] * o.m[3 + c] + m[row * 3 + 2] * o.m[6 + c]
                }
                r[9 + c] = m[9] * o.m[c] + m[10] * o.m[3 + c] + m[11] * o.m[6 + c] + o.m[9 + c]
            }
            return Affine3(r)
        }

        companion object {
            val IDENTITY get() = Affine3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0))
            fun parse(s: String?): Affine3 {
                if (s == null) return IDENTITY
                // 数が多い 3MF では何万回も呼ばれるので、正規表現は使わない(parseFloatOrNull と同じ理由)
                val v = DoubleArray(12)
                var n = 0
                val st = java.util.StringTokenizer(s)
                while (st.hasMoreTokens()) {
                    val d = try { java.lang.Double.parseDouble(st.nextToken()) } catch (e: NumberFormatException) { continue }
                    if (n < 12) v[n] = d
                    n++
                }
                return if (n == 12) Affine3(v) else IDENTITY
            }
        }
    }

    /** 3MF の「どのファイルの、どの番号の部品を、どう置くか」。番号はファイルごとに別 */
    private class Ref3(val file: String, val id: String, val t: Affine3)

    /** 3MF の中のパス(「/3D/Objects/a.model」)を、zip の項目名と比べる形にする */
    private fun partName(s: String) = s.trim().removePrefix("/").lowercase()

    /** p:path(部品が別のファイルにあるときの指定)。前置きの文字は決まっていないので、後ろの名前で探す */
    private fun Attributes.partPath(): String? =
        (0 until length).firstOrNull { getQName(it).substringAfter(':') == "path" }?.let { getValue(it) }

    private class Obj3(val id: String) {
        var xyz = FloatArray(0)
        var nv = 0
        var tris = IntArray(0)
        var tcol = IntArray(0) // 三角形ごとの色 3 つ(頂点ごと)
        var nt = 0
        val comps = ArrayList<Ref3>()
        var pid: String? = null
        var pindex = 0
    }

    private fun parseHex(s: String?): Int {
        if (s == null) return NO_COLOR
        val h = s.trim().removePrefix("#")
        if (h.length < 6) return NO_COLOR
        val v = h.substring(0, 6).toIntOrNull(16) ?: return NO_COLOR
        return (0xFF shl 24) or v
    }

    fun parse3mf(input: InputStream): Mesh = load3mf(input).let { it.mesh ?: throw it.error!! }

    /** 3MF の中身。形が読めないときは mesh が null で、error に理由。 */
    class ThreeMf(val mesh: Mesh?, val error: OpException?, val print: PrintInfo?, val picture: ByteArray?, val gcodes: List<String> = emptyList())

    private val plateGcode = Regex("metadata/plate_(\\d{1,3})\\.gcode")

    private const val MAX_PICTURE = 4 * 1024 * 1024
    private const val MAX_SLICE_INFO = 1024 * 1024

    /** 保存されている絵の候補。前にあるものほど優先する */
    private val pictures = listOf("metadata/plate_1.png", "metadata/thumbnail.png")

    /** preferPicture が true なら、絵が入っているときは形を組み立てない(一覧の絵を作るとき用)。 */
    fun load3mf(input: InputStream, preferPicture: Boolean = false): ThreeMf {
        val zip = ZipInputStream(BufferedInputStream(input, 1 shl 16))
        // 形が 3d/3dmodel.model の外(3D/Objects/*.model)に分かれていることがある(Bambu Studio など)
        val models = LinkedHashMap<String, ByteArray>()
        var print: PrintInfo? = null
        var picture: ByteArray? = null
        var rank = pictures.size
        val plates = java.util.TreeMap<Int, String>() // プレート番号 → zip の中の名前
        while (true) {
            val e = zip.nextEntry ?: break
            val n = e.name.lowercase()
            if (e.isDirectory) continue
            if (n.endsWith(".model")) models[n] = zip.readBytes()
            else if (n == "metadata/slice_info.config") print = readUpTo(zip, MAX_SLICE_INFO)?.let { PrintInfo.parse(it) }
            else if (plateGcode.matches(n)) plates[plateGcode.find(n)!!.groupValues[1].toInt()] = e.name
            else {
                val i = pictures.indexOf(n)
                if (i in 0 until rank) readUpTo(zip, MAX_PICTURE)?.let { picture = it; rank = i }
            }
        }
        if (preferPicture && picture != null) return ThreeMf(null, null, print, picture)
        val gcodes = plates.values.toList()
        return try {
            ThreeMf(mesh3mf(models), null, print, picture, gcodes)
        } catch (e: OpException) {
            ThreeMf(null, e, print, picture, gcodes)
        }
    }

    /** max バイトを超える項目は読まない(null)。 */
    private fun readUpTo(input: InputStream, max: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
    }

    private fun mesh3mf(models: LinkedHashMap<String, ByteArray>): Mesh {
        val root = if ("3d/3dmodel.model" in models) "3d/3dmodel.model"
        else models.keys.firstOrNull() ?: throw OpException(Txt(R.string.mesh_formats_030))
        val objs = HashMap<Pair<String, String>, Obj3>() // (ファイル, id) → 部品
        val build = ArrayList<Ref3>()
        val wanted = ArrayList<String>() // 読むファイル。指定されたものだけを順に足す
        wanted.add(root)
        fun handler(file: String) = object : DefaultHandler() {
            val palettes = HashMap<String, IntArray>() // basematerials / colorgroup の id → 色
            fun ref(a: Attributes): Ref3 {
                val to = a.partPath()?.let { partName(it) } ?: file
                if (to !in wanted) wanted.add(to)
                return Ref3(to, a.getValue("objectid") ?: "", Affine3.parse(a.getValue("transform")))
            }
            var cur: Obj3? = null
            var pal: ArrayList<Int>? = null
            var palId: String? = null
            var inBuild = false

            override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                val name = qName.substringAfter(':')
                when (name) {
                    "object" -> cur = Obj3(a.getValue("id") ?: "").also {
                        it.pid = a.getValue("pid"); it.pindex = a.getValue("pindex")?.toIntOrNull() ?: 0
                        objs[file to it.id] = it
                    }
                    "vertex" -> cur?.let { o ->
                        if (o.nv * 3 + 3 > o.xyz.size) o.xyz = o.xyz.copyOf(maxOf(o.xyz.size * 2, 3 * 1024))
                        o.xyz[o.nv * 3] = parseFloatOrNull(a.getValue("x")) ?: 0f
                        o.xyz[o.nv * 3 + 1] = parseFloatOrNull(a.getValue("y")) ?: 0f
                        o.xyz[o.nv * 3 + 2] = parseFloatOrNull(a.getValue("z")) ?: 0f
                        o.nv++
                    }
                    "triangle" -> cur?.let { o ->
                        if (o.nt * 3 + 3 > o.tris.size) {
                            o.tris = o.tris.copyOf(maxOf(o.tris.size * 2, 3 * 1024))
                            o.tcol = o.tcol.copyOf(o.tris.size)
                        }
                        val k = o.nt * 3
                        o.tris[k] = a.getValue("v1")?.toIntOrNull() ?: -1
                        o.tris[k + 1] = a.getValue("v2")?.toIntOrNull() ?: -1
                        o.tris[k + 2] = a.getValue("v3")?.toIntOrNull() ?: -1
                        val pid = a.getValue("pid") ?: o.pid
                        val p = palettes[pid]
                        if (p != null) {
                            val p1 = a.getValue("p1")?.toIntOrNull() ?: o.pindex
                            val p2 = a.getValue("p2")?.toIntOrNull() ?: p1
                            val p3 = a.getValue("p3")?.toIntOrNull() ?: p1
                            o.tcol[k] = p.getOrElse(p1) { NO_COLOR }
                            o.tcol[k + 1] = p.getOrElse(p2) { NO_COLOR }
                            o.tcol[k + 2] = p.getOrElse(p3) { NO_COLOR }
                        } else {
                            o.tcol[k] = NO_COLOR; o.tcol[k + 1] = NO_COLOR; o.tcol[k + 2] = NO_COLOR
                        }
                        o.nt++
                    }
                    "component" -> cur?.comps?.add(ref(a))
                    "basematerials", "colorgroup" -> { pal = ArrayList(); palId = a.getValue("id") }
                    "base" -> pal?.add(parseHex(a.getValue("displaycolor")))
                    "color" -> pal?.add(parseHex(a.getValue("color")))
                    "build" -> inBuild = true
                    "item" -> if (inBuild && file == root) build.add(ref(a))
                }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                when (qName.substringAfter(':')) {
                    "object" -> cur = null
                    "basematerials", "colorgroup" -> { palId?.let { palettes[it] = pal!!.toIntArray() }; pal = null; palId = null }
                    "build" -> inBuild = false
                }
            }
        }
        try {
            val f = SAXParserFactory.newInstance()
            f.isNamespaceAware = false
            var i = 0
            while (i < wanted.size) {
                val file = wanted[i++]
                val bytes = models.remove(file) ?: continue
                f.newSAXParser().parse(ByteArrayInputStream(bytes), handler(file))
            }
        } catch (e: OpException) {
            throw e
        } catch (e: Exception) {
            throw OpException(Txt(R.string.mesh_formats_031))
        }
        val b = MeshBuilder()
        var tris = 0
        fun emit(o: Obj3, t: Affine3, depth: Int) {
            for (i in 0 until o.nt) {
                val v = intArrayOf(o.tris[i * 3], o.tris[i * 3 + 1], o.tris[i * 3 + 2])
                if (v.any { it < 0 || it >= o.nv }) continue
                val mark = b.vertexCount
                try {
                    for (k in 0 until 3) {
                        val x = o.xyz[v[k] * 3].toDouble(); val y = o.xyz[v[k] * 3 + 1].toDouble(); val z = o.xyz[v[k] * 3 + 2].toDouble()
                        b.vertex(t.x(x, y, z).toFloat(), t.y(x, y, z).toFloat(), t.z(x, y, z).toFloat(), o.tcol[i * 3 + k])
                    }
                    tris++
                } catch (e: MeshBuilder.BadVertex) {
                    b.rollbackTo(mark)
                }
            }
            if (depth < 8) for (c in o.comps) objs[c.file to c.id]?.let { emit(it, c.t.then(t), depth + 1) }
        }
        if (build.isEmpty()) objs.forEach { (key, o) -> if (key.first == root) emit(o, Affine3.IDENTITY, 0) }
        else for (r in build) objs[r.file to r.id]?.let { emit(it, r.t, 0) }
        if (tris == 0) throw OpException(Txt(R.string.mesh_formats_032))
        return b.build()
    }
}
