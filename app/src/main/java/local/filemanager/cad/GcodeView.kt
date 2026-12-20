package local.filemanager

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * G-code の立体表示の、向き・大きさの計算と、描くためのデータ。Android に依存しない。
 * 1 本の線を「幅はファイルに書かれた線の幅、高さは層の厚み」の細長い箱にして描く(同じ箱を、線の数だけ並べる)。
 * 向きは、pitch = 90 で真上(画面の上が奥)、pitch = 0 で横(画面の上が高さ)。yaw は縦軸まわりの回転。
 */
object GcodeView {
    const val FLOATS_PER_LINE = 9 // x0, y0, x1, y1, 上の面の高さ, 厚み, 種類, 層の番号, 幅

    /** 3x3 の回転(行の順)。1 行目が画面の右、2 行目が画面の上、3 行目が手前。 */
    fun rotation(yawDeg: Float, pitchDeg: Float): FloatArray {
        val a = Math.toRadians(yawDeg.toDouble())
        val t = Math.toRadians((pitchDeg - 90f).toDouble())
        val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
        val ct = cos(t).toFloat(); val st = sin(t).toFloat()
        return floatArrayOf(
            ca, -sa, 0f,
            ct * sa, ct * ca, -st,
            st * sa, st * ca, ct,
        )
    }

    private fun height(path: Toolpath): Float = path.layers.last().z.coerceAtLeast(0.2f)

    fun center(path: Toolpath): FloatArray = floatArrayOf((path.minX + path.maxX) / 2, (path.minY + path.maxY) / 2, height(path) / 2)

    /** 全体が画面に収まる大きさ(1mm が何ピクセルか)。 */
    fun fit(path: Toolpath, yawDeg: Float, pitchDeg: Float, w: Float, h: Float): Float {
        val r = rotation(yawDeg, pitchDeg)
        val dx = (path.maxX - path.minX) / 2 + Gcode.DEFAULT_WIDTH
        val dy = (path.maxY - path.minY) / 2 + Gcode.DEFAULT_WIDTH
        val dz = height(path) / 2
        var mx = 1e-3f; var my = 1e-3f
        for (sx in listOf(-1f, 1f)) for (sy in listOf(-1f, 1f)) for (sz in listOf(-1f, 1f)) {
            val x = r[0] * dx * sx + r[1] * dy * sy + r[2] * dz * sz
            val y = r[3] * dx * sx + r[4] * dy * sy + r[5] * dz * sz
            if (x > mx) mx = x
            if (y > my) my = y
        }
        return minOf(w / (2 * mx), h / (2 * my)) * 0.92f
    }

    /** 遠近の無い(大きさがゆがまない)投影の行列。OpenGL の並び(列の順)。pan はピクセル(下が正)。 */
    fun matrix(path: Toolpath, yawDeg: Float, pitchDeg: Float, pxPerMm: Float, panX: Float, panY: Float, w: Float, h: Float): FloatArray {
        val r = rotation(yawDeg, pitchDeg)
        val c = center(path)
        val dx = path.maxX - path.minX; val dy = path.maxY - path.minY; val dz = height(path)
        val depth = sqrt(dx * dx + dy * dy + dz * dz) + 10f // 手前・奥の範囲(どの向きでも収まる)
        val kx = 2f * pxPerMm / w.coerceAtLeast(1f)
        val ky = 2f * pxPerMm / h.coerceAtLeast(1f)
        val kz = -1f / depth
        fun dot(row: Int) = r[row * 3] * c[0] + r[row * 3 + 1] * c[1] + r[row * 3 + 2] * c[2]
        return floatArrayOf(
            kx * r[0], ky * r[3], kz * r[6], 0f,
            kx * r[1], ky * r[4], kz * r[7], 0f,
            kx * r[2], ky * r[5], kz * r[8], 0f,
            2f * panX / w.coerceAtLeast(1f) - kx * dot(0), -2f * panY / h.coerceAtLeast(1f) - ky * dot(1), -kz * dot(2), 1f,
        )
    }

    /** 線ごとのデータ。線の順番(= 層の順番)のまま並べる。 */
    fun instances(path: Toolpath): FloatArray {
        val count = path.layers.last().end
        val out = FloatArray(count * FLOATS_PER_LINE)
        var below = 0f
        for ((li, l) in path.layers.withIndex()) {
            val thick = (l.z - below).let { if (it > 0.001f && it < 2f) it else 0.2f }
            below = l.z
            for (i in l.start until l.end) {
                val o = i * FLOATS_PER_LINE
                out[o] = path.xy[i * 4]; out[o + 1] = path.xy[i * 4 + 1]; out[o + 2] = path.xy[i * 4 + 2]; out[o + 3] = path.xy[i * 4 + 3]
                out[o + 4] = l.z; out[o + 5] = thick; out[o + 6] = path.types[i].toFloat(); out[o + 7] = li.toFloat()
                out[o + 8] = (path.widths[i].toInt() and 0xFF) / 100f
            }
        }
        return out
    }

    /**
     * instances と同じ並びを、直接バッファに書く(FloatArray を作らないので、線が数百万本あってもメモリを倍使わない)。
     * out には、線の数 × FLOATS_PER_LINE 個の float を入れられる空きが要る。
     */
    fun fill(path: Toolpath, out: java.nio.FloatBuffer) {
        val tmp = FloatArray(FILL_BATCH * FLOATS_PER_LINE)
        var below = 0f
        for ((li, l) in path.layers.withIndex()) {
            val thick = (l.z - below).let { if (it > 0.001f && it < 2f) it else 0.2f }
            below = l.z
            var i = l.start
            while (i < l.end) {
                val n = minOf(FILL_BATCH, l.end - i)
                for (k in 0 until n) {
                    val s = i + k
                    val o = k * FLOATS_PER_LINE
                    tmp[o] = path.xy[s * 4]; tmp[o + 1] = path.xy[s * 4 + 1]; tmp[o + 2] = path.xy[s * 4 + 2]; tmp[o + 3] = path.xy[s * 4 + 3]
                    tmp[o + 4] = l.z; tmp[o + 5] = thick; tmp[o + 6] = path.types[s].toFloat(); tmp[o + 7] = li.toFloat()
                    tmp[o + 8] = (path.widths[s].toInt() and 0xFF) / 100f
                }
                out.put(tmp, 0, n * FLOATS_PER_LINE)
                i += n
            }
        }
    }

    private const val FILL_BATCH = 4096

    /** 箱 1 個分の頂点(位置 3 + 面の向き 3)。位置は(線に沿う 0..1、横 -0.5..0.5、高さ -1..0)。底は描かない。 */
    val box: FloatArray = run {
        val out = ArrayList<Float>()
        fun face(n: FloatArray, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray) {
            for (p in listOf(a, b, c, a, c, d)) { p.forEach { out.add(it) }; n.forEach { out.add(it) } }
        }
        fun v(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
        face(v(0f, 0f, 1f), v(0f, -0.5f, 0f), v(1f, -0.5f, 0f), v(1f, 0.5f, 0f), v(0f, 0.5f, 0f)) // 上
        face(v(0f, -1f, 0f), v(0f, -0.5f, -1f), v(1f, -0.5f, -1f), v(1f, -0.5f, 0f), v(0f, -0.5f, 0f)) // 横
        face(v(0f, 1f, 0f), v(0f, 0.5f, 0f), v(1f, 0.5f, 0f), v(1f, 0.5f, -1f), v(0f, 0.5f, -1f)) // 反対の横
        face(v(-1f, 0f, 0f), v(0f, -0.5f, -1f), v(0f, -0.5f, 0f), v(0f, 0.5f, 0f), v(0f, 0.5f, -1f)) // 始まりの端
        face(v(1f, 0f, 0f), v(1f, -0.5f, 0f), v(1f, -0.5f, -1f), v(1f, 0.5f, -1f), v(1f, 0.5f, 0f)) // 終わりの端
        out.toFloatArray()
    }

    const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aLine;
layout(location = 3) in vec4 aInfo;
layout(location = 4) in float aWidth;
uniform mat4 uMvp;
uniform mat3 uRot;
uniform vec3 uColors[6];
uniform vec3 uBack;
uniform float uCurrent;
uniform float uFade;
uniform float uPx; // 1mm が何ピクセルか
out vec3 vColor;
// 同じ高さで重なる線は、どちらが手前か決まらずに、まだら模様になる。種類ごとに、ごくわずかに高さを変えて順番を決める
// (外壁、内壁、中の詰め物、上下の面、サポート、その他 の順)
const float LIFT[6] = float[6](0.0060, 0.0048, 0.0012, 0.0024, 0.0036, 0.0);
void main() {
    vec2 d = aLine.zw - aLine.xy;
    float len = length(d);
    vec2 dir = len > 0.00001 ? d / len : vec2(1.0, 0.0);
    vec2 side = vec2(-dir.y, dir.x);
    float along = aPos.x * len + (aPos.x * 2.0 - 1.0) * aWidth * 0.3;
    vec2 p = aLine.xy + dir * along + side * aPos.y * aWidth;
    float z = aInfo.x + aPos.z * aInfo.y + LIFT[int(aInfo.z + 0.5)];
    vec3 n = uRot * vec3(dir * aNormal.x + side * aNormal.y, aNormal.z);
    float light = 0.52 + 0.48 * max(dot(normalize(n), normalize(vec3(0.35, 0.45, 0.82))), 0.0);
    // 横の面の下側を少し暗くして、層の境目が見えるようにする。1 層が数ピクセルより細いと、縞やちらつきになるので付けない
    light *= 1.0 + 0.16 * clamp((uPx * aInfo.y - 3.0) / 3.0, 0.0, 1.0) * aPos.z;
    vec3 color = uColors[int(aInfo.z + 0.5)] * light;
    if (aInfo.w < uCurrent - 0.5) color = mix(color, uBack, uFade);
    vColor = color;
    gl_Position = uMvp * vec4(p, z, 1.0);
}
"""

    const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec3 vColor;
out vec4 outColor;
void main() {
    outColor = vec4(vColor, 1.0);
}
"""
}
