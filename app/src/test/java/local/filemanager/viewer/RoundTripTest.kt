package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

/** 作って→読み直して同じになるか(性質の試験)。乱数の種は固定。 */
class RoundTripTest {
    private val alphabet = listOf("a", "b", " ", ",", ";", "\t", "|", "\"", "\n", "\r", "\r\n", "日", "本", "😀", "'", "\\", "é", "0", "=", "-")

    private fun cell(r: Random): String {
        val n = r.nextInt(6)
        val sb = StringBuilder()
        repeat(n) { sb.append(alphabet[r.nextInt(alphabet.size)]) }
        return sb.toString()
    }

    @Test fun csvの書き出しと読み込みが元に戻る() {
        val r = Random(20261218)
        for (trial in 0 until 4000) {
            val delimiter = charArrayOf(',', '\t', ';', '|')[r.nextInt(4)]
            val rows = List(1 + r.nextInt(6)) { List(1 + r.nextInt(5)) { cell(r) } }
            val text = Csv.write(rows, delimiter)
            val back = Csv.parse(text, delimiter).rows
            // 書き出しは行ごとの列数をそのまま保つ。読み込みで「改行だけの行」が消えることは無い(1 列の空は "" で書く)
            // ただし CR だけ・CRLF は、セルの中では引用符の中なので保たれる
            assertEquals("trial $trial delim=${delimiter.code} rows=$rows text=${text.replace("\n", "\\n").replace("\r", "\\r")}", rows, back)
        }
    }

    // ---- JSON ----

    private fun value(r: Random, depth: Int): Any? = when (r.nextInt(if (depth > 3) 6 else 8)) {
        0 -> null
        1 -> r.nextBoolean()
        2 -> r.nextInt(2000000) - 1000000L
        3 -> (r.nextInt(100000) - 50000) / 8.0 + 0.5
        4, 5 -> cell(r) + if (r.nextInt(5) == 0) "\u0001\u001F" else ""
        6 -> List(r.nextInt(4)) { value(r, depth + 1) }
        else -> LinkedHashMap<String, Any?>().also { m -> repeat(r.nextInt(4)) { m["k" + cell(r) + it] = value(r, depth + 1) } }
    }

    private fun quote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) when {
            c == '"' -> sb.append("\\\""); c == '\\' -> sb.append("\\\\"); c == '\n' -> sb.append("\\n"); c == '\r' -> sb.append("\\r"); c == '\t' -> sb.append("\\t")
            c.code < 0x20 || c.code in 0xD800..0xDFFF -> sb.append("\\u%04x".format(c.code))
            else -> sb.append(c)
        }
        return sb.append('"').toString()
    }

    private fun write(v: Any?, sb: StringBuilder, pretty: Boolean, depth: Int) {
        val nl = if (pretty) "\n" + "  ".repeat(depth + 1) else ""
        val nlEnd = if (pretty) "\n" + "  ".repeat(depth) else ""
        when (v) {
            null -> sb.append("null")
            is Boolean, is Long -> sb.append(v)
            is Double -> sb.append(v)
            is String -> sb.append(quote(v))
            is List<*> -> {
                if (v.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                v.forEachIndexed { i, x -> if (i > 0) sb.append(','); sb.append(nl); write(x, sb, pretty, depth + 1) }
                sb.append(nlEnd).append(']')
            }
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var i = 0
                for ((k, x) in v) { if (i++ > 0) sb.append(','); sb.append(nl).append(quote(k as String)).append(if (pretty) ": " else ":"); write(x, sb, pretty, depth + 1) }
                sb.append(nlEnd).append('}')
            }
        }
    }

    @Test fun jsonの書き出しと読み込みが元に戻り_整形しても中身は同じ() {
        val r = Random(7)
        for (trial in 0 until 3000) {
            val v = value(r, 0)
            val min = StringBuilder().also { write(v, it, false, 0) }.toString()
            val pre = StringBuilder().also { write(v, it, true, 0) }.toString()
            assertEquals("trial $trial min=$min", v, Json.parse(min))
            assertEquals("trial $trial pre", v, Json.parse(pre))
            val p = Pretty.json(min)
            if (p != null) {
                assertEquals("trial $trial pretty of $min => $p", v, Json.parse(p))
                assertEquals("trial $trial idempotent", p, Pretty.json(p))
            }
        }
    }
}
