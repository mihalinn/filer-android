package local.filemanager

import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

/** 表示形式の定義と値を、でたらめに組み合わせても、例外で止まらないこと(止まると、シート全体が読めなくなる)。 */
class FormatFuzzTest {
    private val pieces = listOf(
        "0", "#", "?", ".", ",", "%", "E+", "E-", "e+", "0.00", "#,##0", "yyyy", "yy", "m", "mm", "mmm", "mmmm", "mmmmm", "d", "dd", "ddd", "dddd",
        "h", "hh", "s", "ss", "AM/PM", "A/P", "am/pm", "[h]", "[mm]", "[ss]", "[Red]", "[\$-411]", "[\$-409]", "[\$¥-411]", "[>=100]", "[<0]", "ggge", "gge", "ge", "e", "ee", "aaa", "aaaa",
        "\"文字\"", "\"", "\\", "\\0", "_", "_)", "*", "* ", "@", ";", ";", "/", "-", ":", " ", "General", "G/標準", "(", ")", "¥", "\$", "年", "月", "日", ".0", ".00", ".000", "[", "]", "?/?", "# ??/??",
    )

    private fun code(r: Random): String {
        val sb = StringBuilder()
        repeat(1 + r.nextInt(8)) { sb.append(pieces[r.nextInt(pieces.size)]) }
        return sb.toString()
    }

    private val values = listOf(
        "0", "1", "-1", "0.5", "-0.5", "46319", "46319.5", "0.99999999999999", "60", "61", "1e308", "-1e308", "1E-300", "123456789012345678901234567890",
        "0.000001", "2958465.99999", "2958466", "-0.0", "9.99999999999999e14", "1.5", "2.5", "1234567.891", "NaN", "Infinity", "abc", "", "1e", "0x10",
    )

    @Test fun でたらめな書式と値でも例外にならない() {
        val r = Random(20261218)
        val t0 = System.currentTimeMillis()
        for (trial in 0 until 60000) {
            val c = code(r)
            val v = if (r.nextInt(4) == 0) (r.nextDouble() * Math.pow(10.0, (r.nextInt(30) - 10).toDouble())).toString() else values[r.nextInt(values.size)]
            try {
                XlsxFormat.formatNumber(v, c)
                XlsxFormat.isDateFormat(r.nextInt(60), c)
                XlsxFormat.dateTextFor(v, r.nextInt(60), c, r.nextBoolean())
                XlsxDate.format(v, c, r.nextBoolean(), r.nextBoolean())
            } catch (e: Throwable) {
                fail("code=[$c] value=[$v] -> $e\n" + e.stackTrace.take(4).joinToString("\n"))
            }
        }
        println("format fuzz: ${System.currentTimeMillis() - t0} ms")
    }
}
