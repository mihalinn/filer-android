package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random

/** 速い数値の読み取りが、標準の toDoubleOrNull / toIntOrNull と全く同じ答えを返すこと。 */
class FastNumTest {
    private fun same(s: String) {
        val a = s.toDoubleOrNull()
        val b = s.toDoubleFast()
        if (a == null) assertNull("「$s」", b) else assertEquals("「$s」", java.lang.Double.doubleToLongBits(a), java.lang.Double.doubleToLongBits(b!!))
    }

    @Test
    fun 決まった例() {
        for (s in listOf("", "0", "-0", "+0", "1", "-1", "12.5", "-12.345", ".5", "5.", ".", "-", "+", "1e5", "1E-3", "1.5f", "NaN", "Infinity", "-Infinity", " 1", "1 ", "0x10", "1,5", "--1",
            "0.1", "0.2", "0.3", "123456789012345", "1234567890123456", "0.000000000000001", "0.0000000000000001", "99999999999999.9", "3.141592653589793", "2.718281828459045238",
            "1234567.891", "0.30000000000000004", "4.35", "4.349999999999999", "100.00000000000001", "9007199254740993", "-1234.5678e2")) same(s)
    }

    @Test
    fun 乱数で総当たり() {
        val r = Random(11)
        val alpha = "0123456789..-+eE "
        repeat(300_000) {
            val len = 1 + r.nextInt(20)
            same(String(CharArray(len) { alpha[if (r.nextInt(4) == 0) r.nextInt(alpha.length) else r.nextInt(10)] }))
        }
        // 数としてよくある形(整数部.小数部、15 桁以内)を重点的に
        repeat(300_000) {
            val ip = r.nextLong().let { Math.abs(it % Math.pow(10.0, r.nextInt(12).toDouble()).toLong().coerceAtLeast(1)) }
            val fp = r.nextInt(1_000_000)
            val sign = if (r.nextBoolean()) "-" else ""
            same("$sign$ip.${fp.toString().padStart(1 + r.nextInt(8), '0')}")
        }
    }

    @Test
    fun 整数の範囲読みは標準と同じ() {
        val r = Random(5)
        val alpha = "0123456789-+ \t\r.a"
        repeat(200_000) {
            val len = r.nextInt(14)
            val s = String(CharArray(len) { alpha[if (r.nextInt(3) == 0) r.nextInt(alpha.length) else r.nextInt(10)] })
            assertEquals("「$s」", s.trim().toIntOrNull(), intInRange(s, 0, s.length))
        }
        for (s in listOf("2147483647", "2147483648", "-2147483648", "-2147483649", "  10\r", "+5", "-", "")) assertEquals("「$s」", s.trim().toIntOrNull(), intInRange(s, 0, s.length))
        assertEquals(42, intInRange("xx 42 yy", 2, 6))
    }
}

class ArcPointsTest {
    @Test
    fun 円弧の点は_直接計算した値と一致する() {
        val r = Random(3)
        repeat(2_000) {
            val cx = r.nextDouble() * 2000 - 1000; val cy = r.nextDouble() * 2000 - 1000
            val rad = r.nextDouble() * 5000 + 0.001
            val start = r.nextDouble() * 20 - 10
            val sweep = (r.nextDouble() * 2 - 1) * 2 * Math.PI
            val pts = CadGeo.arc(cx, cy, rad, start, sweep)
            val n = pts.size / 2 - 1
            for (i in 0..n) {
                val a = start + sweep * i / n
                assertEquals(cx + rad * Math.cos(a), pts[i * 2], rad * 1e-11 + 1e-11)
                assertEquals(cy + rad * Math.sin(a), pts[i * 2 + 1], rad * 1e-11 + 1e-11)
            }
        }
    }
}
