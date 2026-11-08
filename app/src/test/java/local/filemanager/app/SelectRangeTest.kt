package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SelectRangeTest {
    private val list = listOf("a", "b", "c", "d", "e")

    @Test
    fun 基準から対象までを両端を含めて返す() {
        assertEquals(listOf("b", "c", "d"), SelectRange.between(list, "b", "d"))
    }

    @Test
    fun 対象が基準より前でも同じ範囲になる() {
        assertEquals(listOf("b", "c", "d"), SelectRange.between(list, "d", "b"))
    }

    @Test
    fun 同じ項目なら1件だけ() {
        assertEquals(listOf("c"), SelectRange.between(list, "c", "c"))
    }

    @Test
    fun 基準がないか一覧にないときは範囲にしない() {
        assertNull(SelectRange.between(list, null, "c"))
        assertNull(SelectRange.between(list, "x", "c"))
        assertNull(SelectRange.between(list, "a", "x"))
    }
}