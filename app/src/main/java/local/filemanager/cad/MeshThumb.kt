package local.filemanager

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 一覧に出す 3D モデルの絵を描く。画面の OpenGL は使わない(Android に依存しないので、PC の試験で絵を確かめられる)。
 * 向きと光の当て方は、開いたときの画面(ModelUi)と同じ。背景は透明で、どの配色でも使える。
 */
object MeshThumb {
    private const val SS = 2 // 縦横 2 倍で描いて縮め、縁のギザギザを抑える
    private const val EYE = 3.4f

    /** side × side の絵(0xAARRGGBB)。 */
    fun render(mesh: Mesh, side: Int): IntArray {
        val w = side * SS
        val v = mesh.vertices
        val cols = mesh.colors
        val cx = (mesh.min[0] + mesh.max[0]) / 2
        val cy = (mesh.min[1] + mesh.max[1]) / 2
        val cz = (mesh.min[2] + mesh.max[2]) / 2
        val radius = (sqrt(mesh.sizeX * mesh.sizeX + mesh.sizeY * mesh.sizeY + mesh.sizeZ * mesh.sizeZ) / 2f).coerceAtLeast(1e-6f)
        val yaw = Math.toRadians(35.0)
        val tilt = Math.toRadians(25.0 - 90.0)
        val ca = cos(yaw).toFloat(); val sa = sin(yaw).toFloat()
        val cb = cos(tilt).toFloat(); val sb = sin(tilt).toFloat()

        // 頂点を、視点から見た座標にする(p: x, y, z, 画面の x, y, 手前ほど大きい値)
        fun project(i: Int, p: FloatArray) {
            val x0 = (v.get(i * 3) - cx) / radius
            val y0 = (v.get(i * 3 + 1) - cy) / radius
            val z0 = (v.get(i * 3 + 2) - cz) / radius
            val x = x0 * ca - y0 * sa
            val y1 = x0 * sa + y0 * ca
            val y = y1 * cb - z0 * sb
            val z = y1 * sb + z0 * cb
            val q = 1f / (EYE - z)
            p[0] = x; p[1] = y; p[2] = z; p[3] = x * q; p[4] = y * q; p[5] = q
        }

        val a = FloatArray(6)
        val b = FloatArray(6)
        val c = FloatArray(6)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until mesh.vertexCount) {
            project(i, a)
            if (a[3] < minX) minX = a[3]
            if (a[3] > maxX) maxX = a[3]
            if (a[4] < minY) minY = a[4]
            if (a[4] > maxY) maxY = a[4]
        }
        // 絵いっぱいに収める
        val scale = w * 0.92f / maxOf(maxX - minX, maxY - minY, 1e-6f)
        val midX = (minX + maxX) / 2
        val midY = (minY + maxY) / 2
        fun sx(p: FloatArray) = (p[3] - midX) * scale + w / 2f
        fun sy(p: FloatArray) = w / 2f - (p[4] - midY) * scale

        val pix = IntArray(w * w)
        val depth = FloatArray(w * w)

        fun channel(i: Int, k: Int, fallback: Float) = cols?.get(i * 3 + k) ?: fallback

        if (mesh.points) {
            for (i in 0 until mesh.vertexCount) {
                project(i, a)
                val px = sx(a).toInt()
                val py = sy(a).toInt()
                val color = rgb(channel(i, 0, 0.40f), channel(i, 1, 0.62f), channel(i, 2, 0.86f))
                for (y in py until py + SS) for (x in px until px + SS) {
                    if (x in 0 until w && y in 0 until w && a[5] > depth[y * w + x]) { depth[y * w + x] = a[5]; pix[y * w + x] = color }
                }
            }
        } else {
            val l1 = norm(0.35f, 0.55f, 1f)
            val l2 = norm(-0.7f, -0.25f, 0.4f)
            var t = 0
            while (t + 2 < mesh.vertexCount) {
                val i = t
                t += 3
                project(i, a); project(i + 1, b); project(i + 2, c)
                val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
                val wx = c[0] - a[0]; val wy = c[1] - a[1]; val wz = c[2] - a[2]
                val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len <= 0f) continue
                val key = abs(nx * l1[0] + ny * l1[1] + nz * l1[2]) / len
                val fill = abs(nx * l2[0] + ny * l2[1] + nz * l2[2]) / len * 0.3f
                val light = 0.22f + 0.68f * key + fill
                val color = rgb(channel(i, 0, 0.40f) * light, channel(i, 1, 0.62f) * light, channel(i, 2, 0.86f) * light)

                val x0 = sx(a); val y0 = sy(a); val x1 = sx(b); val y1 = sy(b); val x2 = sx(c); val y2 = sy(c)
                val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
                if (area == 0f) continue
                val left = maxOf(0, floor(minOf(x0, x1, x2)).toInt())
                val right = minOf(w - 1, ceil(maxOf(x0, x1, x2)).toInt())
                val top = maxOf(0, floor(minOf(y0, y1, y2)).toInt())
                val bottom = minOf(w - 1, ceil(maxOf(y0, y1, y2)).toInt())
                for (py in top..bottom) {
                    val fy = py + 0.5f
                    for (px in left..right) {
                        val fx = px + 0.5f
                        val e0 = ((x2 - x1) * (fy - y1) - (y2 - y1) * (fx - x1)) / area
                        val e1 = ((x0 - x2) * (fy - y2) - (y0 - y2) * (fx - x2)) / area
                        val e2 = 1f - e0 - e1
                        if (e0 < -1e-4f || e1 < -1e-4f || e2 < -1e-4f) continue
                        val q = e0 * a[5] + e1 * b[5] + e2 * c[5]
                        val at = py * w + px
                        if (q > depth[at]) { depth[at] = q; pix[at] = color }
                    }
                }
            }
        }

        val result = IntArray(side * side)
        for (y in 0 until side) for (x in 0 until side) {
            var n = 0; var r = 0; var g = 0; var bl = 0
            for (dy in 0 until SS) for (dx in 0 until SS) {
                val p = pix[(y * SS + dy) * w + x * SS + dx]
                if (p == 0) continue
                n++; r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; bl += p and 0xFF
            }
            if (n > 0) result[y * side + x] = ((255 * n / (SS * SS)) shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (bl / n)
        }
        return result
    }

    private fun norm(x: Float, y: Float, z: Float): FloatArray {
        val l = sqrt(x * x + y * y + z * z)
        return floatArrayOf(x / l, y / l, z / l)
    }
}
