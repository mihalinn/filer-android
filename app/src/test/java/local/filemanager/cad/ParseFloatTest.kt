package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** parseFloatOrNull が、これまで使っていた toFloatOrNull と同じ結果を返すこと。 */
class ParseFloatTest {
    private val samples = listOf(
        "0", "1", "-1", "+1", "1.5", ".5", "5.", "-.5e3", "1e3", "1E-3", "1e999", "-1e999", "1e-999", "NaN", "-NaN", "Infinity", "-Infinity", "+Infinity",
        "nan", "inf", "abc", "", " ", "  7 ", "1 2", "1,5", "0x10", "0x1.8p1", "1f", "1.5F", "2d", "1_000", "--1", "1e", "e1", "٣", "１２",
        "3.4028236e38", "1.17549435E-38", "123456789.123456789",
    )

    @Test
    fun toFloatOrNullと同じ結果() {
        for (s in samples) {
            val a = s.toFloatOrNull()
            val b = parseFloatOrNull(s)
            assertEquals("「$s」", a?.toRawBits(), b?.toRawBits())
        }
    }

    @Test
    fun toDoubleOrNullと同じ結果() {
        for (s in samples + listOf("1e308", "1e309", "4.9e-324", "2.2250738585072014E-308", "0.1", "123456789012345678901234567890")) {
            val a = s.toDoubleOrNull()
            val b = parseDoubleOrNull(s)
            assertEquals("「$s」", a?.toRawBits(), b?.toRawBits())
        }
    }

    @Test
    fun nullは読めない() {
        assertNull(parseFloatOrNull(null))
        assertNull(parseDoubleOrNull(null))
    }
}
