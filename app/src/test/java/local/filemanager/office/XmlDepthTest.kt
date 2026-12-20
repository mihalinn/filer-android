package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class XmlDepthTest {
    private fun nested(n: Int) = ("<a>".repeat(n) + "x" + "</a>".repeat(n)).toByteArray()

    @Test
    fun ふつうの深さは読める() {
        var node = XmlTree.parse(nested(200))
        var d = 1
        while (node.kids.isNotEmpty()) { node = node.kids[0]; d++ }
        assertEquals(200, d)
    }

    @Test
    fun 深すぎる入れ子は失敗として返す() {
        val t0 = System.currentTimeMillis()
        try {
            XmlTree.parse(nested(100_000))
            fail("読めてしまった")
        } catch (e: OpException) {
            // 想定どおり
        }
        assertTrue(System.currentTimeMillis() - t0 < 5_000)
    }
}
