package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class TextDecodeMoreTest {
    private val jis = Charset.forName("ISO-2022-JP")
    private val w1252 = Charset.forName("windows-1252")

    @Test fun jisは文字化けせずに読める() {
        val text = "日本語のテキストです。\nJIS で書かれた古いファイル。"
        val r = TextDecode.decode(text.toByteArray(jis))
        assertEquals(text, r.text)
        assertEquals("ISO-2022-JP", r.charsetName)
    }

    @Test fun jisは編集でも同じ文字コードで書き戻せる() {
        val text = "ひらがな\nカタカナ\n漢字"
        val e = TextFile.parse(text.toByteArray(jis))
        assertEquals(TextEnc.JIS, e.enc)
        assertEquals(text, e.text)
        assertEquals(text, String(TextFile.encode(e.text, e.enc, e.eol), jis))
    }

    @Test fun ラテン1の文書はウィンドウズ1252として読む() {
        val text = "Café résumé naïve — “quoted” €5\nzażółć"
        // zażółć の ż ó ł ć は 1252 に無いので、1252 で表せる範囲だけにする
        val t = "Café résumé naïve — “quoted” €5\nNiño señor Müller"
        val r = TextDecode.decode(t.toByteArray(w1252))
        assertEquals(t, r.text)
        assertEquals("windows-1252", r.charsetName)
        assertTrue(text.isNotEmpty())
    }

    @Test fun ラテン1の文書も編集で書き戻せる() {
        val t = "Café au lait\nNiño"
        val bytes = t.toByteArray(w1252)
        val e = TextFile.parse(bytes)
        assertEquals(TextEnc.WIN1252, e.enc)
        assertEquals(t, e.text)
        assertTrue(TextFile.encode(e.text, e.enc, e.eol).contentEquals(bytes))
    }

    @Test fun UTF8の日本語に壊れた1バイトが混ざっても_UTF8のまま() {
        val b = "日本語のテキスト".toByteArray() + byteArrayOf(0xFF.toByte()) + "続き".toByteArray()
        val r = TextDecode.decode(b)
        assertEquals("UTF-8", r.charsetName)
        assertTrue(r.text.startsWith("日本語のテキスト"))
        assertTrue(r.text.endsWith("続き"))
    }

    @Test fun 普通のUTF8_ASCII_制御文字入りは変えない() {
        assertEquals("UTF-8", TextDecode.decode("plain ascii".toByteArray()).charsetName)
        assertEquals("UTF-8", TextDecode.decode("é".toByteArray()).charsetName)
        // 制御文字(バイナリ)が混ざるものは西ヨーロッパの文書とはみなさない
        assertFalse(TextDecode.looksLikeWesternText(byteArrayOf(0x00, 0xE9.toByte(), 0x41)))
        assertFalse(TextDecode.looksLikeWesternText("abc".toByteArray()))
        assertTrue(TextDecode.looksLikeWesternText("caf".toByteArray() + byteArrayOf(0xE9.toByte()) + " au lait, tres bien".toByteArray()))
        // 高いバイトばかり(GBK・Big5・キリル文字など)は、西ヨーロッパの文書とはみなさない
        assertFalse(TextDecode.looksLikeWesternText(byteArrayOf(0xC4.toByte(), 0xE3.toByte(), 0xBA.toByte(), 0xC3.toByte(), 0x41)))
    }

    @Test fun ESCを含むだけの文字ログはJISとみなさない() {
        val log = "\u001B[31mred\u001B[0m normal".toByteArray()
        assertFalse(TextDecode.isIso2022Jp(log))
        assertEquals("UTF-8", TextDecode.decode(log).charsetName)
    }
}
