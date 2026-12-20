package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Calendar

class SearchSpecTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private fun f(name: String, size: Long = 10, modified: Long = now, dir: Boolean = false) =
        FileItem("/x/$name", name, dir, size, modified)

    private fun hit(spec: SearchSpec, item: FileItem) = spec.matches(item, now)

    @Test
    fun 大文字小文字を区別しない() {
        assertTrue(hit(SearchSpec.of("report"), f("Report.TXT")))
    }

    @Test
    fun 全角と半角の違いをならす() {
        assertTrue(hit(SearchSpec.of("ﾌｧｲﾗｰ"), f("ファイラー.txt")))
        assertTrue(hit(SearchSpec.of("ファイラー"), f("ﾌｧｲﾗｰ.txt")))
        assertTrue(hit(SearchSpec.of("ＡＢＣ１２３"), f("abc123.txt")))
        assertTrue(hit(SearchSpec.of("abc123"), f("ＡＢＣ１２３.txt")))
    }

    @Test
    fun ひらがなとカタカナの違いをならす() {
        assertTrue(hit(SearchSpec.of("ふぁいらー"), f("ファイラー.txt")))
        assertTrue(hit(SearchSpec.of("ファイラー"), f("ふぁいらー.txt")))
        assertTrue(hit(SearchSpec.of("がぞう"), f("ガゾウ.png")))
    }

    @Test
    fun 濁点が別の文字になっている名前も探せる() {
        val decomposed = "がぞう.png" // 「か」+ 結合用の濁点(古い形式の名前)
        assertTrue(hit(SearchSpec.of("がぞう"), f(decomposed)))
    }

    @Test
    fun 漢字は区別したまま() {
        assertFalse(hit(SearchSpec.of("旅行"), f("旅館.txt")))
        assertTrue(hit(SearchSpec.of("旅行"), f("旅行2024.txt")))
    }

    @Test
    fun 空白で区切ると全部入ったものだけ() {
        val spec = SearchSpec.of("旅行 2024")
        assertTrue(hit(spec, f("2024年の旅行.jpg")))
        assertFalse(hit(spec, f("旅行2023.jpg")))
        assertEquals(listOf("旅行", "2024"), SearchText.terms("  旅行　2024 "))
    }

    @Test
    fun 条件が何もなければ何も探さない() {
        assertTrue(SearchSpec.of("").isEmpty)
        assertTrue(SearchSpec.of("  　 ").isEmpty)
        assertFalse(hit(SearchSpec.of(""), f("a.txt")))
    }

    @Test
    fun 絞り込みだけでも探せる() {
        val spec = SearchSpec.of("", kind = FileKind.IMAGE)
        assertFalse(spec.isEmpty)
        assertTrue(spec.hasFilter)
        assertTrue(hit(spec, f("a.jpg")))
        assertFalse(hit(spec, f("a.txt")))
    }

    @Test
    fun 種類の絞り込み() {
        assertTrue(hit(SearchSpec.of("a", kind = FileKind.FOLDER), f("abc", dir = true)))
        assertFalse(hit(SearchSpec.of("a", kind = FileKind.FOLDER), f("a.txt")))
        assertFalse(hit(SearchSpec.of("a", kind = FileKind.IMAGE), f("a", dir = true)))
        assertTrue(hit(SearchSpec.of("a", kind = FileKind.VIDEO), f("a.mp4")))
        assertTrue(hit(SearchSpec.of("a", kind = FileKind.ARCHIVE), f("a.zip")))
        assertTrue(hit(SearchSpec.of("a", kind = FileKind.APK), f("a.apk")))
    }

    @Test
    fun 更新日の絞り込み() {
        val week = SearchSpec.of("a", age = SearchAge.WEEK)
        assertTrue(hit(week, f("a", modified = now - 6 * day)))
        assertFalse(hit(week, f("a", modified = now - 8 * day)))
        val month = SearchSpec.of("a", age = SearchAge.MONTH)
        assertTrue(hit(month, f("a", modified = now - 29 * day)))
        assertFalse(hit(month, f("a", modified = now - 31 * day)))
        val year = SearchSpec.of("a", age = SearchAge.YEAR)
        assertTrue(hit(year, f("a", modified = now - 364 * day)))
        assertFalse(hit(year, f("a", modified = now - 366 * day)))
    }

    @Test
    fun 今日はその日の0時から() {
        val midnight = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val spec = SearchSpec.of("a", age = SearchAge.TODAY)
        assertTrue(hit(spec, f("a", modified = midnight)))
        assertFalse(hit(spec, f("a", modified = midnight - 1)))
        assertEquals(midnight, SearchAge.TODAY.since(now))
        assertEquals(null, SearchAge.ANY.since(now))
    }

    @Test
    fun 更新日が分からないものは日付の絞り込みで外れる() {
        assertFalse(hit(SearchSpec.of("a", age = SearchAge.YEAR), f("a", modified = 0)))
        assertTrue(hit(SearchSpec.of("a"), f("a", modified = 0)))
    }

    @Test
    fun 大きさの絞り込みはフォルダを外す() {
        val mb10 = SearchSpec.of("a", size = SearchSize.MB10)
        assertTrue(hit(mb10, f("a", size = 10L shl 20)))
        assertFalse(hit(mb10, f("a", size = (10L shl 20) - 1)))
        assertFalse(hit(mb10, f("a", size = 99L shl 20, dir = true)))
        assertTrue(hit(SearchSpec.of("a", size = SearchSize.GB1), f("a", size = 1L shl 30)))
        assertFalse(hit(SearchSpec.of("a", size = SearchSize.MB100), f("a", size = 99L shl 20)))
        assertTrue(hit(SearchSpec.of("a", size = SearchSize.MB1), f("a", size = 1L shl 20)))
    }

    @Test
    fun 条件はすべて満たしたものだけ() {
        val spec = SearchSpec.of("旅行", FileKind.IMAGE, SearchAge.WEEK, SearchSize.MB1)
        assertTrue(hit(spec, f("旅行.jpg", size = 2L shl 20, modified = now - day)))
        assertFalse(hit(spec, f("旅行.mp4", size = 2L shl 20, modified = now - day)))
        assertFalse(hit(spec, f("旅行.jpg", size = 100, modified = now - day)))
        assertFalse(hit(spec, f("旅行.jpg", size = 2L shl 20, modified = now - 9 * day)))
        assertFalse(hit(spec, f("花.jpg", size = 2L shl 20, modified = now - day)))
    }

    // ---- フォルダを歩く検索(Transfer.search。端末も NAS も同じ処理) ----

    private fun file(d: File, rel: String, text: String = "x", modified: Long? = null) {
        val x = File(d, rel); x.parentFile!!.mkdirs(); x.writeText(text)
        if (modified != null) x.setLastModified(modified)
    }

    @Test
    fun 端末のフォルダを部分一致で探す() {
        val d = tmp.newFolder()
        file(d, "a/Report.TXT"); file(d, "b/c/report2.md"); file(d, "other.txt")
        val hits = Transfer.search(LocalFs, d.path, "report", true, 100).map { it.name }.toSet()
        assertEquals(setOf("Report.TXT", "report2.md"), hits)
        assertEquals(1, Transfer.search(LocalFs, d.path, "report", true, 1).size)
        assertTrue(Transfer.search(LocalFs, d.path, "  ", true, 10).isEmpty())
    }

    @Test
    fun 絞り込みだけで下のフォルダまで探す() {
        val d = tmp.newFolder()
        file(d, "a/small.txt", "x"); file(d, "a/b/big.bin", "x".repeat(2048)); file(d, "c.jpg", "x")
        val spec = SearchSpec.of("", size = SearchSize.ANY, kind = FileKind.IMAGE)
        assertEquals(listOf("c.jpg"), Transfer.search(LocalFs, d.path, spec, true, 100).map { it.name })
    }

    @Test
    fun 上限で打ち切る() {
        val d = tmp.newFolder()
        repeat(10) { file(d, "n$it.txt") }
        assertEquals(3, Transfer.search(LocalFs, d.path, SearchSpec.of("n"), true, 3).size)
    }

    @Test
    fun 隠しファイルは設定どおり() {
        val d = tmp.newFolder()
        file(d, ".hidden-note.txt"); file(d, "note.txt")
        assertEquals(setOf("note.txt"), Transfer.search(LocalFs, d.path, "note", false, 10).map { it.name }.toSet())
        assertEquals(2, Transfer.search(LocalFs, d.path, "note", true, 10).size)
    }

    @Test
    fun 更新日で絞ると古いファイルは出ない() {
        val d = tmp.newFolder()
        val n = System.currentTimeMillis()
        file(d, "new.txt", modified = n - day); file(d, "old.txt", modified = n - 40 * day)
        val spec = SearchSpec.of("txt", age = SearchAge.MONTH)
        assertEquals(listOf("new.txt"), Transfer.search(LocalFs, d.path, spec, true, 10, now = n).map { it.name })
    }
}
