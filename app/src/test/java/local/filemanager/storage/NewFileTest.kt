package local.filemanager

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NewFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun refused(block: () -> Unit) {
        try { block(); fail("拒否されるはず") } catch (e: OpException) { assertTrue(e.message!!.isNotBlank()) }
    }

    @Test
    fun 拡張子が無いときだけ種類の拡張子を付ける() {
        assertEquals("メモ.txt", NewFiles.withExtension("メモ", NewFileKind.TEXT))
        assertEquals("メモ.md", NewFiles.withExtension("メモ.md", NewFileKind.TEXT))
        assertEquals("readme.md", NewFiles.withExtension("  readme ", NewFileKind.MARKDOWN))
        assertEquals("a.tar.gz", NewFiles.withExtension("a.tar.gz", NewFileKind.CSV))
        assertEquals("data", NewFiles.withExtension("data", NewFileKind.EMPTY))
        assertEquals("data.bin", NewFiles.withExtension("data.bin", NewFileKind.EMPTY))
    }

    @Test
    fun 点で始まる名前と点で終わる名前はそのまま() {
        assertEquals(".gitignore", NewFiles.withExtension(".gitignore", NewFileKind.TEXT))
        assertEquals("memo.", NewFiles.withExtension("memo.", NewFileKind.TEXT))
        assertEquals(".env.json", NewFiles.withExtension(".env.json", NewFileKind.JSON))
    }

    @Test
    fun 初めの名前は種類の拡張子つき() {
        assertTrue(NewFiles.defaultName(NewFileKind.TEXT).endsWith(".txt"))
        assertTrue(NewFiles.defaultName(NewFileKind.JSON).endsWith(".json"))
        assertFalse(NewFiles.defaultName(NewFileKind.EMPTY).contains('.'))
    }

    @Test
    fun ひな形の中身が入る() {
        val d = tmp.newFolder()
        val md = NewFiles.create(LocalFs, d.path, "メモ", NewFileKind.MARKDOWN)
        assertEquals("メモ.md", md.name)
        assertEquals("# ", File(md.path).readText())
        val js = NewFiles.create(LocalFs, d.path, "a", NewFileKind.JSON)
        assertEquals("{}\n", File(js.path).readText())
        assertEquals(3L, js.size)
        val html = File(NewFiles.create(LocalFs, d.path, "p", NewFileKind.HTML).path).readText()
        assertTrue(html.contains("<html>") && html.contains("charset=\"utf-8\""))
        assertTrue(File(NewFiles.create(LocalFs, d.path, "x", NewFileKind.XML).path).readText().startsWith("<?xml"))
    }

    @Test
    fun 空のファイルも作れる() {
        val d = tmp.newFolder()
        for (k in listOf(NewFileKind.TEXT, NewFileKind.CSV, NewFileKind.EMPTY)) {
            val f = NewFiles.create(LocalFs, d.path, "e-${k.name}", k)
            assertEquals(0L, File(f.path).length())
            assertFalse(f.isDir)
        }
        assertTrue(File(d, "e-EMPTY").exists())
    }

    @Test
    fun 同じ名前や使えない名前は断る() {
        val d = tmp.newFolder()
        NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        refused { NewFiles.create(LocalFs, d.path, "a.txt", NewFileKind.TEXT) }
        refused { NewFiles.create(LocalFs, d.path, "a/b", NewFileKind.TEXT) }
        refused { NewFiles.create(LocalFs, d.path, "   ", NewFileKind.TEXT) }
        refused { NewFiles.create(LocalFs, d.path, "x".repeat(300), NewFileKind.EMPTY) }
        // 断ったときは何も増えない
        assertEquals(listOf("a.txt"), d.list()!!.toList())
    }

    @Test
    fun 作ったばかりの空のファイルを編集画面で読める() {
        val d = tmp.newFolder()
        val item = NewFiles.create(LocalFs, d.path, "n", NewFileKind.TEXT)
        val l = loadForEdit(LocalFs, item)
        assertTrue(l is EditLoad.Ok)
        assertEquals("", (l as EditLoad.Ok).doc.text)
        val csv = NewFiles.create(LocalFs, d.path, "t", NewFileKind.CSV)
        val c = loadForEdit(LocalFs, csv) as EditLoad.Ok
        assertEquals(1, Csv.parse(c.doc.text, ',').rows.let { maxOf(1, it.size) })
        // ひな形を書き戻して読み直しても同じ
        val html = NewFiles.create(LocalFs, d.path, "h", NewFileKind.HTML)
        assertEquals(NewFileKind.HTML.template, (loadForEdit(LocalFs, html) as EditLoad.Ok).doc.text)
    }

    @Test
    fun 名前を変えると元の名前は無くなる() {
        val d = tmp.newFolder()
        val a = NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        File(a.path).writeText("中身")
        val b = NewFiles.renamed(LocalFs, LocalFs.stat(a.path)!!, "b.md")
        assertEquals("b.md", b.name)
        assertEquals(File(d, "b.md").path, b.path)
        assertFalse(File(d, "a.txt").exists())
        assertEquals("中身", File(d, "b.md").readText())
    }

    @Test
    fun 名前変更は同じ名前や同じ名前への変更を扱える() {
        val d = tmp.newFolder()
        val a = NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        NewFiles.create(LocalFs, d.path, "b", NewFileKind.TEXT)
        refused { NewFiles.renamed(LocalFs, a, "b.txt") }
        refused { NewFiles.renamed(LocalFs, a, "") }
        refused { NewFiles.renamed(LocalFs, a, "x/y") }
        assertEquals(a, NewFiles.renamed(LocalFs, a, "a.txt"))
        assertEquals("A.txt", NewFiles.renamed(LocalFs, a, "A.txt").name)
        assertTrue(File(d, "A.txt").exists())
    }

    @Test
    fun 別名で保存すると元のファイルは変わらない() {
        val d = tmp.newFolder()
        val a = NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        File(a.path).writeText("元の中身")
        val (saved, res) = saveAsText(LocalFs, LocalFs.stat(a.path)!!, "b.txt", "新しい中身\n二行目", TextEnc.UTF8, Eol.LF)
        assertEquals("b.txt", saved.name)
        assertEquals("新しい中身\n二行目", File(d, "b.txt").readText())
        assertEquals("元の中身", File(d, "a.txt").readText())
        assertNotNull(res.stamp)
        assertEquals(saved.size, res.stamp!!.first)
    }

    @Test
    fun 別名で保存は文字コードと改行を守る() {
        val d = tmp.newFolder()
        val a = NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        saveAsText(LocalFs, a, "sjis.txt", "あ\nい", TextEnc.SJIS, Eol.CRLF)
        assertArrayEquals(
            "あ\r\nい".toByteArray(TextEnc.SJIS.charset),
            File(d, "sjis.txt").readBytes(),
        )
    }

    @Test
    fun 別名で保存は同じ名前を上書きしない() {
        val d = tmp.newFolder()
        val a = NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        val b = NewFiles.create(LocalFs, d.path, "b", NewFileKind.TEXT)
        File(b.path).writeText("残る")
        refused { saveAsText(LocalFs, a, "b.txt", "上書き", TextEnc.UTF8, Eol.LF) }
        assertEquals("残る", File(d, "b.txt").readText())
        refused { saveAsText(LocalFs, a, "a/b", "x", TextEnc.UTF8, Eol.LF) }
        assertEquals(setOf("a.txt", "b.txt"), d.list()!!.toSet())
    }

    @Test
    fun 名前を変えたあとの保存は新しい名前に書く() {
        val d = tmp.newFolder()
        val a = NewFiles.create(LocalFs, d.path, "a", NewFileKind.TEXT)
        val r = NewFiles.renamed(LocalFs, a, "z.txt")
        val stamp = stampOf(LocalFs, r.path)
        val res = writeBack(LocalFs, r, "編集した", TextEnc.UTF8, Eol.LF, stamp, force = false)
        assertTrue(res is SaveResult.Saved)
        assertEquals("編集した", File(d, "z.txt").readText())
        assertFalse(File(d, "a.txt").exists())
    }

    @Test
    fun 種類の一覧は拡張子が重ならない() {
        val exts = NewFileKind.entries.map { it.ext }.filter { it.isNotEmpty() }
        assertEquals(exts.size, exts.toSet().size)
        assertTrue(NewFileKind.entries.any { it.ext.isEmpty() })
    }
}
