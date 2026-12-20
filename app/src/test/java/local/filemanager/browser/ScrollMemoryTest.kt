package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScrollMemoryTest {
    @Test fun 覚えて_先頭に戻ったら忘れる() {
        val m = ScrollMemory()
        m.put("a", 12, 30)
        assertEquals(12 to 30, m["a"])
        m.put("a", 0, 0) // 先頭に戻って離れた: 古い位置を残さない
        assertNull(m["a"])
        m.put("b", 0, 5)
        assertEquals(0 to 5, m["b"]) // 先頭の項目の途中までは、覚える
    }

    @Test fun 消せる_古いものから捨てる() {
        val m = ScrollMemory()
        for (i in 0 until ScrollMemory.MAX + 20) m.put("k$i", i + 1, 0)
        assertNull(m["k0"])
        assertEquals(ScrollMemory.MAX + 20 to 0, m["k${ScrollMemory.MAX + 19}"])
        m.remove("k100")
        assertNull(m["k100"])
        m.clear()
        assertNull(m["k150"])
    }

    @Test fun フォルダの鍵は末尾のスラッシュを区別しない() {
        assertEquals(ScrollMemory.dirKey("smb:1", "/share/dir"), ScrollMemory.dirKey("smb:1", "/share/dir/"))
        assertEquals("dir:smb:1:/", ScrollMemory.dirKey("smb:1", "/"))
        assertEquals(false, ScrollMemory.dirKey("local", "/a") == ScrollMemory.dirKey("smb:1", "/a"))
    }
}
