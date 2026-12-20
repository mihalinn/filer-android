package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class CadIndexTest {
    /** n 本の短い折れ線(2〜5 点)をでたらめに散らす。big 本は図面いっぱいの長い線。 */
    private fun strokes(n: Int, big: Int, seed: Long = 1): CadStrokes {
        val r = Random(seed)
        val xy = ArrayList<Float>()
        val lens = IntArray(n)
        for (i in 0 until n) {
            val cx = r.nextFloat() * 1000f; val cy = r.nextFloat() * 1000f
            val len = if (i < big) 2 else 2 + r.nextInt(4)
            lens[i] = len
            for (j in 0 until len) {
                if (i < big) { xy.add(j * 1000f); xy.add(r.nextFloat() * 1000f) }
                else { xy.add(cx + r.nextFloat() * 5f); xy.add(cy + r.nextFloat() * 5f) }
            }
        }
        return CadStrokes(0, 0, xy.toFloatArray(), lens, BooleanArray(n))
    }

    private fun pointsOf(g: CadStrokes, i: Int): List<Pair<Float, Float>> {
        var o = 0
        for (k in 0 until i) o += g.lens[k]
        return (0 until g.lens[i]).map { g.xy[(o + it) * 2] to g.xy[(o + it) * 2 + 1] }
    }

    @Test fun 少ない折れ線は分けない() {
        val g = strokes(CadIndex.SMALL, 0)
        val cells = CadIndex.strokeCells(g, 0f, 0f, 1000f, 1000f)
        assertEquals(1, cells.size)
        assertEquals(CadIndex.SMALL, cells[0].polys.size)
        assertTrue(CadIndex.strokeCells(CadStrokes(0, 0, FloatArray(0), IntArray(0), BooleanArray(0)), 0f, 0f, 1f, 1f).isEmpty())
    }

    @Test fun 多い折れ線は升目に分かれ_すべて1度ずつ入り_外枠が中身を含む() {
        val g = strokes(200_000, 30)
        val cells = CadIndex.strokeCells(g, 0f, 0f, 1000f, 1000f)
        assertTrue("升目の数 ${cells.size}", cells.size > 50)
        val seen = BooleanArray(200_000)
        for (c in cells) {
            for (i in c.polys) {
                assertFalse("重複 $i", seen[i]); seen[i] = true
                for ((x, y) in pointsOf(g, i)) assertTrue(x >= c.minX && x <= c.maxX && y >= c.minY && y <= c.maxY)
            }
        }
        assertTrue(seen.all { it })
        // 大きな線は、小さな線の升目を広げないよう、別の升目にまとまっている
        val small = cells.filter { c -> c.polys.none { it < 30 } }
        assertTrue(small.isNotEmpty())
        assertTrue("小さな升目の外枠が大きすぎる", small.all { it.maxX - it.minX < 300f && it.maxY - it.minY < 300f })
        assertEquals(1, cells.count { c -> c.polys.any { it < 30 } })
    }

    @Test fun 見える升目だけを選べる() {
        val g = strokes(200_000, 0)
        val cells = CadIndex.strokeCells(g, 0f, 0f, 1000f, 1000f)
        // 左下の 100x100 だけが見える(倍率 1、原点は画面の左下)
        val scale = 1f; val ox = 0f; val oy = 100f; val w = 100f; val h = 100f
        val shown = cells.filter { CadIndex.visible(it.minX, it.minY, it.maxX, it.maxY, scale, ox, oy, w, h, 0f) }
        assertTrue("選んだ ${shown.size} / ${cells.size}", shown.size < cells.size / 10)
        // 見える範囲の中に点を持つ折れ線は、かならず選んだ升目に入っている
        val inShown = HashSet<Int>().also { s -> shown.forEach { c -> c.polys.forEach { s.add(it) } } }
        for (i in 0 until 200_000) {
            if (pointsOf(g, i).any { (x, y) -> x in 0f..100f && y in 0f..100f }) assertTrue("見える折れ線 $i が漏れた", i in inShown)
        }
    }

    @Test fun 範囲の判定() {
        // 倍率 2、原点 (10, 500)。図面の (0,0)-(10,10) は、画面の x 10..30、y 480..500
        assertTrue(CadIndex.visible(0f, 0f, 10f, 10f, 2f, 10f, 500f, 100f, 600f, 0f))
        assertFalse(CadIndex.visible(0f, 0f, 10f, 10f, 2f, 10f, 500f, 100f, 400f, 0f)) // 画面の高さが 400 しかなく、y 480 以降は外
        assertFalse(CadIndex.visible(100f, 0f, 110f, 10f, 2f, 10f, 500f, 100f, 600f, 0f)) // x 210 以降は幅 100 の外
        assertTrue(CadIndex.visible(100f, 0f, 110f, 10f, 2f, 10f, 500f, 100f, 600f, 150f)) // 余白 150 で入る
    }

    @Test fun 塗りつぶしの外枠() {
        val f = CadFill(0, 0, floatArrayOf(1f, 2f, 5f, -3f, 4f, 9f), intArrayOf(3))
        assertEquals(listOf(1f, -3f, 5f, 9f), CadIndex.fillBounds(f).toList())
    }
}
