package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 見出し・区切り線・表の区切りを、正規表現から文字を順に見る方式に替えた(長い行で固まる/落ちるため)。古い正規表現と同じ答えを返すことを、短い変な行の総当たりで確かめる。 */
class MarkdownRegexTest {
    private val heading = Regex("""^ {0,3}(#{1,6})\s+(.*?)\s*#*\s*$""")
    private val rule = Regex("""^ {0,3}([-*_])(\s*\1){2,}\s*$""")
    private val tableSep = Regex("""^\s*\|?\s*:?-{1,}:?\s*(\|\s*:?-{1,}:?\s*)*\|?\s*$""")

    private fun lines(): Sequence<String> = sequence {
        val alphabet = charArrayOf(' ', '#', '-', '*', '_', '|', ':', 'a', '\t')
        // 長さ 0〜6 は全部
        var cur = listOf("")
        repeat(7) {
            for (s in cur) yield(s)
            cur = cur.flatMap { s -> alphabet.map { s + it } }
        }
        val r = Random(7)
        repeat(60_000) { yield(String(CharArray(7 + r.nextInt(12)) { alphabet[r.nextInt(alphabet.size)] })) }
    }

    @Test
    fun 区切り線は正規表現と同じ() {
        for (l in lines()) assertEquals("「$l」", rule.matches(l), Markdown.isRule(l))
    }

    @Test
    fun 表の区切りは正規表現と同じ() {
        for (l in lines()) assertEquals("「$l」", tableSep.matches(l), Markdown.isTableSep(l))
    }

    @Test
    fun 見出しは正規表現と同じ_ただし語尾の記号はそのまま() {
        // 意図した違い: 古い正規表現は、「# C#」の最後の # まで飾りとして削っていた(手前が空白のときだけ削るのが正しい)
        val glued = Regex(""".*[^\s#]#+\s*$""")
        for (l in lines()) {
            val old = heading.matchEntire(l)
            val now = Markdown.headingOf(l)
            if (glued.matches(l) && old != null) continue
            if (old == null) assertNull("「$l」", now)
            else {
                assertTrue("「$l」", now != null)
                assertEquals("「$l」", old.groupValues[1].length, now!!.first)
                assertEquals("「$l」", old.groupValues[2], now.second)
            }
        }
        assertEquals(1 to "C#", Markdown.headingOf("# C#"))
        assertEquals(2 to "題名", Markdown.headingOf("## 題名 ##"))
    }

    @Test
    fun 長い行でも一瞬で終わる() {
        val t0 = System.currentTimeMillis()
        val sp = " ".repeat(200_000)
        Markdown.parse("# a" + sp + "x\n\n" + "- ".repeat(100_000) + "x\n\n" + "|-".repeat(100_000) + "x\n|-\n---\n")
        Markdown.parse("|" + "-|".repeat(100_000) + "\n" + "|-".repeat(100_000) + "|\n")
        assertTrue(System.currentTimeMillis() - t0 < 3_000)
    }

    @Test
    fun APKの文字の値は長くても落ちない() {
        val long = "\\a".repeat(200_000)
        assertTrue(ApkBundle.jsonString("{\"k\":\"$long\"}", "k") != null)
        assertNull(ApkBundle.jsonString("{\"k\":\"" + "\\a".repeat(10), "k"))
    }
}
