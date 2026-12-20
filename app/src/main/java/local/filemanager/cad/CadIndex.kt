package local.filemanager

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** 同じ場所にある折れ線のまとまり(polys は CadStrokes の中の折れ線の番号)と、その外枠。画面の外のまとまりは描かない。 */
internal class CadCell(val polys: IntArray, val minX: Float, val minY: Float, val maxX: Float, val maxY: Float)

/**
 * 図面を描くための、場所ごとの分け方。Android に依存しない(PC の試験でも動く)。
 * 大きな図面は、線の束を 1 つの Path にすると、拡大して大半が画面の外でも毎回全部を描くことになり、止まる。
 * そこで、折れ線を格子の升目に分けておき、見えている升目だけを描く。
 */
internal object CadIndex {
    /** これ以下の折れ線の数なら、分けない(分けるほうが遅くなる) */
    const val SMALL = 3000
    /** 1 つの升目に入れる折れ線の目安 */
    const val PER_CELL = 1500
    const val MAX_GRID = 48
    /** 図面の幅(または高さ)のこの割合より大きい折れ線は、どの升目にも入れず、別の 1 つにまとめる(升目の外枠が広がって、省けなくなるのを防ぐ) */
    private const val BIG = 0.3f

    fun strokeCells(g: CadStrokes, minX: Float, minY: Float, maxX: Float, maxY: Float): List<CadCell> {
        val n = g.lens.size
        if (n == 0) return emptyList()
        val bb = FloatArray(n * 4)
        var off = 0
        for (i in 0 until n) {
            var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            val len = g.lens[i]
            for (j in 0 until len) {
                val x = g.xy[(off + j) * 2]; val y = g.xy[(off + j) * 2 + 1]
                if (x < x0) x0 = x; if (x > x1) x1 = x
                if (y < y0) y0 = y; if (y > y1) y1 = y
            }
            bb[i * 4] = x0; bb[i * 4 + 1] = y0; bb[i * 4 + 2] = x1; bb[i * 4 + 3] = y1
            off += len
        }
        if (n <= SMALL) return listOf(cellOf(IntArray(n) { it }, bb))

        val w = max(maxX - minX, 1e-6f)
        val h = max(maxY - minY, 1e-6f)
        val grid = ceil(sqrt(n.toDouble() / PER_CELL)).toInt().coerceIn(1, MAX_GRID)
        val big = grid * grid // 大きな折れ線の升目の番号(最後)
        val slot = IntArray(n)
        val counts = IntArray(big + 1)
        for (i in 0 until n) {
            val x0 = bb[i * 4]; val y0 = bb[i * 4 + 1]; val x1 = bb[i * 4 + 2]; val y1 = bb[i * 4 + 3]
            val s = if (x1 - x0 > w * BIG || y1 - y0 > h * BIG) big else {
                val ix = (((x0 + x1) / 2 - minX) / w * grid).toInt().coerceIn(0, grid - 1)
                val iy = (((y0 + y1) / 2 - minY) / h * grid).toInt().coerceIn(0, grid - 1)
                iy * grid + ix
            }
            slot[i] = s
            counts[s]++
        }
        val members = Array(big + 1) { if (counts[it] == 0) IntArray(0) else IntArray(counts[it]) }
        val fill = IntArray(big + 1)
        for (i in 0 until n) { val s = slot[i]; members[s][fill[s]++] = i }
        val out = ArrayList<CadCell>()
        for (s in 0..big) if (members[s].isNotEmpty()) out.add(cellOf(members[s], bb))
        return out
    }

    private fun cellOf(polys: IntArray, bb: FloatArray): CadCell {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in polys) {
            if (bb[i * 4] < x0) x0 = bb[i * 4]
            if (bb[i * 4 + 1] < y0) y0 = bb[i * 4 + 1]
            if (bb[i * 4 + 2] > x1) x1 = bb[i * 4 + 2]
            if (bb[i * 4 + 3] > y1) y1 = bb[i * 4 + 3]
        }
        return CadCell(polys, x0, y0, x1, y1)
    }

    /** 塗りつぶしの外枠 [minX, minY, maxX, maxY] */
    fun fillBounds(f: CadFill): FloatArray {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        var i = 0
        while (i + 1 < f.xy.size) {
            val x = f.xy[i]; val y = f.xy[i + 1]
            if (x < x0) x0 = x; if (x > x1) x1 = x
            if (y < y0) y0 = y; if (y > y1) y1 = y
            i += 2
        }
        return floatArrayOf(x0, y0, x1, y1)
    }

    /** 外枠 (x0..x1, y0..y1)(図面の座標)が、画面 (0..w, 0..h) に少しでもかかるか。margin は線の太さなどの余白(画面の点)。 */
    fun visible(x0: Float, y0: Float, x1: Float, y1: Float, scale: Float, ox: Float, oy: Float, w: Float, h: Float, margin: Float): Boolean {
        // 画面の座標は x = ox + scale * X、y = oy - scale * Y
        val sx0 = ox + scale * x0; val sx1 = ox + scale * x1
        val sy0 = oy - scale * y1; val sy1 = oy - scale * y0
        return sx1 >= -margin && sx0 <= w + margin && sy1 >= -margin && sy0 <= h + margin
    }
}
