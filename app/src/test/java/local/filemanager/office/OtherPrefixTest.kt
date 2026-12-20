package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 接頭辞が w: などと違う(ns0: や、接頭辞なし)Office 文書でも読めること。 */
class OtherPrefixTest {
    private fun zipOf(vararg parts: Pair<String, String>): (String) -> ByteArray? {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> for ((n, t) in parts) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        val f = File.createTempFile("office", ".zip")
        f.writeBytes(bos.toByteArray())
        f.deleteOnExit()
        val zf = ZipFile(f)
        return { name -> zf.getEntry(name)?.let { e -> zf.getInputStream(e).readBytes() } }
    }

    private val wml = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val sml = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    @Test fun 接頭辞の判定() {
        assertFalse(OfficeXml.usesOtherPrefix("""<w:document xmlns:w="$wml"/>""".toByteArray()))
        assertFalse(OfficeXml.usesOtherPrefix("""<workbook xmlns="$sml" xmlns:r="$rel"/>""".toByteArray()))
        assertTrue(OfficeXml.usesOtherPrefix("""<ns0:document xmlns:ns0="$wml"/>""".toByteArray()))
        assertTrue(OfficeXml.usesOtherPrefix("""<document xmlns="$wml"/>""".toByteArray()))
        assertTrue(OfficeXml.usesOtherPrefix("""<x:workbook xmlns:x="$sml"/>""".toByteArray()))
        // 知らない名前空間は、どの接頭辞でもよい
        assertFalse(OfficeXml.usesOtherPrefix("""<a:b xmlns:a="urn:other"/>""".toByteArray()))
    }

    @Test fun Wordの接頭辞がns0でも読める() {
        val doc = Docx.parse(zipOf("word/document.xml" to
            """<ns0:document xmlns:ns0="$wml"><ns0:body><ns0:p><ns0:pPr><ns0:jc ns0:val="center"/></ns0:pPr><ns0:r><ns0:rPr><ns0:b/></ns0:rPr><ns0:t>太字の文書</ns0:t></ns0:r></ns0:p></ns0:body></ns0:document>"""))
        val p = doc.blocks.single() as DocBlock.Para
        assertEquals("太字の文書", p.text)
    }

    @Test fun Wordが接頭辞なしの名前空間でも読める() {
        val doc = Docx.parse(zipOf("word/document.xml" to
            """<document xmlns="$wml"><body><p><r><t>既定の名前空間</t></r></p><p><r><t>二段落目</t></r></p></body></document>"""))
        assertEquals(listOf("既定の名前空間", "二段落目"), doc.blocks.filterIsInstance<DocBlock.Para>().map { it.text })
    }

    @Test fun Excelの接頭辞がx_でも読める() {
        val f = XlsxFile(zipOf(
            "xl/workbook.xml" to """<x:workbook xmlns:x="$sml" xmlns:r="$rel"><x:sheets><x:sheet name="シート" sheetId="1" r:id="rId1"/></x:sheets></x:workbook>""",
            "xl/_rels/workbook.xml.rels" to """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
            "xl/worksheets/sheet1.xml" to """<x:worksheet xmlns:x="$sml"><x:sheetData><x:row r="1"><x:c r="A1" t="inlineStr"><x:is><x:t>こんにちは</x:t></x:is></x:c><x:c r="B1"><x:v>42</x:v></x:c></x:row></x:sheetData></x:worksheet>""",
        ))
        assertEquals(listOf("シート"), f.sheets.map { it.name })
        assertEquals(listOf("こんにちは", "42"), f.load(0).rows[0])
    }
}
