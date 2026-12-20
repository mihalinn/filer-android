package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugLogcatTest {
    @Test
    fun `threadtime の 1 行から重要度・タグ・本文を取り出す`() {
        val r = DebugLogcat.parse("12-17 20:31:50.123  1234  1250 E MediaCodec: codec died: err=-38")
        assertEquals(Triple('E', "MediaCodec", "codec died: err=-38"), r)
    }

    @Test
    fun `タグに空白や記号があっても読める`() {
        val r = DebugLogcat.parse("12-17 20:31:50.123  1234  1250 W chromium  : [WARNING:x.cc(1)] something: else")
        assertEquals('W', r!!.first)
        assertEquals("chromium", r.second)
        assertEquals("[WARNING:x.cc(1)] something: else", r.third)
    }

    @Test
    fun `形式の違う行は無視する`() {
        assertNull(DebugLogcat.parse("--------- beginning of main"))
    }
}
