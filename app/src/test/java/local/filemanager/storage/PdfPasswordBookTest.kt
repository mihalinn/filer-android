package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPasswordBookTest {
    /** 端末の鍵の代わり。平文がそのまま残らないことだけを確かめる。 */
    private object FakeBox : SecretBox {
        override fun encrypt(plain: String) = "enc:" + plain.reversed()
        override fun decrypt(text: String) = if (text.startsWith("enc:")) text.removePrefix("enc:").reversed() else ""
    }

    private fun book() = PdfPasswordBook(emptyList(), FakeBox)

    @Test
    fun saveAndFind() {
        val b = book()
        b.put("k1", "a.pdf", "secret-1", 100)
        assertEquals("secret-1", b.password("k1"))
        assertNull(b.password("k2"))
        assertEquals(1, b.size)
    }

    @Test
    fun samePlaceReplacesAndNewestFirst() {
        val b = book()
        b.put("k1", "a.pdf", "one", 1)
        b.put("k2", "b.pdf", "two", 2)
        b.put("k1", "a.pdf", "three", 3)
        assertEquals(listOf("k1", "k2"), b.entries.map { it.key })
        assertEquals("three", b.password("k1"))
        assertEquals(2, b.size)
    }

    @Test
    fun emptyPasswordIsNotSaved() {
        val b = book()
        b.put("k1", "a.pdf", "", 1)
        assertEquals(0, b.size)
    }

    @Test
    fun removeAndClear() {
        val b = book()
        b.put("k1", "a.pdf", "x", 1); b.put("k2", "b.pdf", "y", 2)
        assertTrue(b.remove("k1"))
        assertFalse(b.remove("k1"))
        assertNull(b.password("k1"))
        b.clear()
        assertEquals(0, b.size)
    }

    @Test
    fun oldestDroppedWhenTooMany() {
        val b = book()
        for (i in 0 until PdfPasswordBook.MAX + 5) b.put("k$i", "f$i.pdf", "p$i", i.toLong())
        assertEquals(PdfPasswordBook.MAX, b.size)
        assertNull(b.password("k0"))
        assertEquals("p${PdfPasswordBook.MAX + 4}", b.password("k${PdfPasswordBook.MAX + 4}"))
    }

    @Test
    fun textRoundTripKeepsNoPlaintext() {
        val b = book()
        b.put("k1", "名前\tと\n改行 %.pdf", "My-Password-123", 5)
        b.put("k2", "b.pdf", "other", 6)
        val text = b.toText()
        assertFalse(text.contains("My-Password-123"))
        val again = PdfPasswordBook.fromText(text, FakeBox)
        assertEquals(listOf("k2", "k1"), again.entries.map { it.key })
        assertEquals("My-Password-123", again.password("k1"))
        assertEquals("名前\tと\n改行 %.pdf", again.entries.last().name)
        assertEquals(5L, again.entries.last().savedAt)
    }

    @Test
    fun brokenTextGivesEmptyBook() {
        assertEquals(0, PdfPasswordBook.fromText("not a list", FakeBox).size)
        assertEquals(0, PdfPasswordBook.fromText(null, FakeBox).size)
        assertEquals(0, PdfPasswordBook.fromText("\ta\t1\tx\nk\ta\tnot-a-number\tx\nk\ta\t1\t%zz", FakeBox).size)
    }

    @Test
    fun undecryptableIsNull() {
        val b = PdfPasswordBook(listOf(SavedPdfPassword("k", "a.pdf", 1, "garbage")), FakeBox)
        assertNull(b.password("k"))
    }

    @Test
    fun keyChangesWithFileAndHidesPath() {
        val k = PdfPasswordBook.keyOf("fs", "/共有/a.pdf", 100, 5)
        assertEquals(k, PdfPasswordBook.keyOf("fs", "/共有/a.pdf", 100, 5))
        assertNotEquals(k, PdfPasswordBook.keyOf("fs", "/共有/a.pdf", 101, 5))
        assertNotEquals(k, PdfPasswordBook.keyOf("fs", "/共有/a.pdf", 100, 6))
        assertNotEquals(k, PdfPasswordBook.keyOf("fs", "/共有/b.pdf", 100, 5))
        assertNotEquals(k, PdfPasswordBook.keyOf("other", "/共有/a.pdf", 100, 5))
        assertFalse(k.contains("共有"))
        assertEquals(32, k.length)
    }

    @Test
    fun lockedExceptionCarriesNoText() {
        assertEquals("password", PdfLocked(true).message)
        assertTrue(PdfLocked(false) is SecurityException)
    }
}
