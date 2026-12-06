package local.filemanager

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/** PMX の材質 1 つ分。indexCount は、この材質が使う面の頂点番号の数(3 の倍数)。 */
class PmxMaterial(
    val name: String,
    /** 拡散色 R G B A(0〜1) */
    val diffuse: FloatArray,
    /** textures の番号。無ければ -1 */
    val texture: Int,
    val indexCount: Int,
    val doubleSided: Boolean,
    /** 輪郭線を描く材質か */
    val edge: Boolean = false,
    /** 輪郭線の色 R G B A(0〜1) */
    val edgeColor: FloatArray = floatArrayOf(0f, 0f, 0f, 1f),
    val edgeSize: Float = 1f,
    /** スフィア(光沢の画像)の textures の番号。無ければ -1 */
    val sphere: Int = -1,
    /** 0: なし 1: 掛ける 2: 足す 3: サブテクスチャ */
    val sphereMode: Int = 0,
)

/**
 * PMX(MikuMikuDance のモデル)の、形と材質。骨・モーフ・物理は読まない(初期の姿勢のまま見せるため)。
 * 座標は、左手系(Z が手前向きの逆)のまま。positions/normals は 3 つ組、uvs は 2 つ組。
 */
class PmxModel(
    val name: String,
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    /** 頂点ごとの、輪郭線の太さの倍率 */
    val edgeScales: FloatArray,
    val indices: IntArray,
    val textures: List<String>,
    val materials: List<PmxMaterial>,
    val min: FloatArray,
    val max: FloatArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangles: Int get() = indices.size / 3
}

/** PMX 2.0 / 2.1 の読み取り。Android に依存しない。 */
object Pmx {
    /** ビューアで開くファイルの大きさの上限 */
    const val MAX_BYTES = 200L * 1024 * 1024
    private const val MAX_VERTICES = 3_000_000
    private const val MAX_INDICES = 12_000_000
    private const val MAX_MATERIALS = 4096
    private const val MAX_TEXTURES = 4096

    fun isPmx(head: ByteArray): Boolean =
        head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'M'.code.toByte() && head[2] == 'X'.code.toByte() && head[3] == ' '.code.toByte()

    private class Reader(val b: ByteBuffer) {
        var enc: Charset = Charsets.UTF_16LE
        var addUv = 0
        var vi = 4
        var ti = 1
        var mi = 1
        var bi = 1

        fun need(n: Int) {
            if (n < 0 || b.remaining() < n) throw OpException(Txt(R.string.pmx_001))
        }

        fun u8(): Int { need(1); return b.get().toInt() and 0xFF }
        fun i32(): Int { need(4); return b.getInt() }
        fun f32(): Float { need(4); return b.getFloat() }
        fun skip(n: Int) { need(n); b.position(b.position() + n) }

        /** 符号つきの番号(骨・テクスチャ・材質など)。-1 は「無し」 */
        fun idx(size: Int): Int = when (size) {
            1 -> { need(1); b.get().toInt() }
            2 -> { need(2); b.getShort().toInt() }
            else -> i32()
        }

        /** 符号なしの番号(頂点) */
        fun uidx(size: Int): Int = when (size) {
            1 -> u8()
            2 -> { need(2); b.getShort().toInt() and 0xFFFF }
            else -> i32()
        }

        fun text(): String {
            val n = i32()
            if (n < 0 || n > 1_000_000) throw OpException(Txt(R.string.pmx_001))
            need(n)
            val a = ByteArray(n)
            b.get(a)
            return String(a, enc)
        }
    }

    fun parse(input: InputStream, size: Long): PmxModel {
        if (size > MAX_BYTES) throw OpException(Txt(R.string.pmx_002))
        val bytes = input.readBytes()
        return parse(bytes)
    }

    fun parse(bytes: ByteArray): PmxModel = parseUntil(bytes, wantGeometry = true)

    /** 画像の名前だけ(形は読まない)。画像を先に取り出したいときに使う。 */
    fun textureNames(bytes: ByteArray): List<String> = parseUntil(bytes, wantGeometry = false).textures

    private fun parseUntil(bytes: ByteArray, wantGeometry: Boolean): PmxModel {
        if (!isPmx(bytes)) throw OpException(Txt(R.string.pmx_003))
        val r = Reader(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN))
        r.skip(4)
        val ver = r.f32()
        if (ver < 2.0f || ver > 2.1001f) throw OpException(Txt(R.string.pmx_004, "%.1f".format(ver)))
        val hn = r.u8()
        if (hn < 8) throw OpException(Txt(R.string.pmx_001))
        val h = IntArray(hn) { r.u8() }
        r.enc = if (h[0] == 0) Charsets.UTF_16LE else Charsets.UTF_8
        r.addUv = h[1]
        r.vi = h[2]; r.ti = h[3]; r.mi = h[4]; r.bi = h[5]
        if (r.addUv !in 0..4 || r.vi !in 1..4 || r.vi == 3 || r.ti !in 1..4 || r.ti == 3 || r.bi !in 1..4 || r.bi == 3) throw OpException(Txt(R.string.pmx_001))
        val name = r.text()
        r.text(); r.text(); r.text()

        val vc = r.i32()
        if (vc < 0 || vc > MAX_VERTICES) throw OpException(Txt(R.string.pmx_005))
        val pos = if (wantGeometry) FloatArray(vc * 3) else FloatArray(0)
        val nor = if (wantGeometry) FloatArray(vc * 3) else FloatArray(0)
        val uv = if (wantGeometry) FloatArray(vc * 2) else FloatArray(0)
        val edgeScale = if (wantGeometry) FloatArray(vc) else FloatArray(0)
        val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
        val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (i in 0 until vc) {
            val x = r.f32(); val y = r.f32(); val z = r.f32()
            val nx = r.f32(); val ny = r.f32(); val nz = r.f32()
            val u = r.f32(); val v = r.f32()
            r.skip(r.addUv * 16)
            when (r.u8()) {
                0 -> r.skip(r.bi)
                1 -> r.skip(r.bi * 2 + 4)
                2 -> r.skip(r.bi * 4 + 16)
                3 -> r.skip(r.bi * 2 + 4 + 36)
                4 -> r.skip(r.bi * 4 + 16)
                else -> throw OpException(Txt(R.string.pmx_001))
            }
            val es = r.f32()
            if (wantGeometry) {
                edgeScale[i] = es
                if (x.isNaN() || y.isNaN() || z.isNaN() || x.isInfinite() || y.isInfinite() || z.isInfinite()) throw OpException(Txt(R.string.pmx_001))
                pos[i * 3] = x; pos[i * 3 + 1] = y; pos[i * 3 + 2] = z
                nor[i * 3] = nx; nor[i * 3 + 1] = ny; nor[i * 3 + 2] = nz
                uv[i * 2] = u; uv[i * 2 + 1] = v
                if (x < mn[0]) mn[0] = x
                if (y < mn[1]) mn[1] = y
                if (z < mn[2]) mn[2] = z
                if (x > mx[0]) mx[0] = x
                if (y > mx[1]) mx[1] = y
                if (z > mx[2]) mx[2] = z
            }
        }

        val ic = r.i32()
        if (ic < 0 || ic % 3 != 0 || ic > MAX_INDICES) throw OpException(Txt(R.string.pmx_005))
        val idx = if (wantGeometry) IntArray(ic) else IntArray(0)
        if (wantGeometry) {
            for (i in 0 until ic) {
                val k = r.uidx(r.vi)
                if (k < 0 || k >= vc) throw OpException(Txt(R.string.pmx_001))
                idx[i] = k
            }
        } else {
            r.skip(ic * r.vi)
        }

        val tc = r.i32()
        if (tc < 0 || tc > MAX_TEXTURES) throw OpException(Txt(R.string.pmx_001))
        val tex = ArrayList<String>(tc)
        for (i in 0 until tc) tex.add(r.text())

        val mc = r.i32()
        if (mc < 0 || mc > MAX_MATERIALS) throw OpException(Txt(R.string.pmx_001))
        val mats = ArrayList<PmxMaterial>(mc)
        var used = 0L
        for (i in 0 until mc) {
            val mname = r.text()
            r.text()
            val d = floatArrayOf(r.f32(), r.f32(), r.f32(), r.f32())
            r.skip(12 + 4 + 12) // 反射色・反射の強さ・環境色
            val flags = r.u8()
            val ec = floatArrayOf(r.f32(), r.f32(), r.f32(), r.f32())
            val esize = r.f32()
            val t = r.idx(r.ti)
            val sph = r.idx(r.ti)
            val sphMode = r.u8()
            val shared = r.u8()
            if (shared == 1) r.u8() else r.idx(r.ti)
            r.text()
            val cnt = r.i32()
            if (cnt < 0 || cnt % 3 != 0) throw OpException(Txt(R.string.pmx_001))
            used += cnt
            mats.add(
                PmxMaterial(
                    mname, d, if (t in 0 until tc) t else -1, cnt, (flags and 1) != 0,
                    edge = (flags and 0x10) != 0, edgeColor = ec, edgeSize = esize,
                    sphere = if (sph in 0 until tc) sph else -1, sphereMode = sphMode,
                ),
            )
        }
        if (wantGeometry && used > ic) throw OpException(Txt(R.string.pmx_001))
        if (wantGeometry && vc == 0) throw OpException(Txt(R.string.pmx_001))
        return PmxModel(name, pos, nor, uv, edgeScale, idx, tex, mats, mn, mx)
    }
}
