package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `起動ごとに別のファイルになり新しい順に並ぶ`() {
        val s = LogStore(tmp.newFolder("a"), maxRuns = 50)
        val f1 = s.begin(1_000_000_000_000L)
        s.append("one")
        val f2 = s.begin(1_000_000_100_000L)
        s.append("two")
        assertEquals(listOf(f2, f1), s.runs())
        assertEquals(listOf("one"), f1.readLines())
        assertEquals(listOf("two"), f2.readLines())
    }

    @Test
    fun `同じ秒に始めても別のファイルになる`() {
        val s = LogStore(tmp.newFolder("b"))
        val a = s.begin(1_000_000_000_000L)
        val b = s.begin(1_000_000_000_000L)
        assertTrue(a != b)
        assertEquals(2, s.runs().size)
    }

    @Test
    fun `50 回を超えたら古いものから消える`() {
        val s = LogStore(tmp.newFolder("c"), maxRuns = 50)
        val files = (0 until 60).map { s.begin(1_000_000_000_000L + it * 1000L).also { _ -> s.append("r$it") } }
        val left = s.runs()
        assertEquals(50, left.size)
        assertEquals(files.last(), left.first())
        assertTrue(files.first().exists().not())
        assertTrue(files[10].exists())
    }

    @Test
    fun `1 万行を超えたら古い行から捨てて新しい 1 万行を残す`() {
        val s = LogStore(tmp.newFolder("d"), maxLines = 10_000)
        val f = s.begin()
        repeat(12_500) { s.append("line$it") }
        val lines = f.readLines()
        assertTrue(lines.size in 10_000..11_000)
        assertEquals("line12499", lines.last())
        assertTrue(lines.first() != "line0")
    }

    @Test
    fun `改行を含む 1 件も行数に数える`() {
        val s = LogStore(tmp.newFolder("e"), maxLines = 100)
        val f = s.begin()
        repeat(60) { s.append("head$it\n  at a\n  at b") }
        // 180 行 > 110 行なので切り詰められている
        assertTrue(f.readLines().size <= 110)
        assertEquals("  at b", f.readLines().last())
    }

    @Test
    fun `全部消しても今のファイルは使い続けられる`() {
        val s = LogStore(tmp.newFolder("f"))
        s.begin(1_000_000_000_000L); s.append("old")
        val cur = s.begin(1_000_000_100_000L); s.append("mid")
        s.clearAll()
        assertEquals(listOf(cur), s.runs())
        s.append("after")
        assertEquals(listOf("after"), cur.readLines())
    }
}
