package local.filemanager

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.Random

/** 一時的な速度の計測(環境変数 FILER_PERF_DIR があるときだけ動く)。結果は FILER_PERF_OUT へ。 */
class PerfProbeTest {
    private val sb = StringBuilder()

    private fun usedMb(): Long { val r = Runtime.getRuntime(); return (r.totalMemory() - r.freeMemory()) shr 20 }

    private fun time(label: String, runs: Int = 3, f: () -> Unit) {
        val ts = ArrayList<Long>()
        var err: String? = null
        for (i in 0 until runs) {
            System.gc()
            val t0 = System.nanoTime()
            try { f() } catch (e: Throwable) { err = e.javaClass.simpleName + ": " + e.message; break }
            ts.add((System.nanoTime() - t0) / 1_000_000)
        }
        val line = "%-46s %s%s".format(label, ts.joinToString(" / ") { "${it}ms" }, if (err != null) "  ERR $err" else "")
        println(line); sb.appendLine(line)
        File(System.getenv("FILER_PERF_OUT") ?: "perf.txt").writeText(sb.toString())
    }

    private fun synthJson(bytes: Int): String {
        val r = Random(1); val b = StringBuilder("[")
        while (b.length < bytes) b.append("{\"id\":").append(r.nextInt(100000)).append(",\"name\":\"item").append(r.nextInt()).append("\",\"tags\":[\"a\",\"b\",\"c\"],\"v\":").append(r.nextDouble()).append(",\"ok\":true,\"n\":null},")
        b.setLength(b.length - 1); b.append("]"); return b.toString()
    }

    private fun synthXml(bytes: Int): String {
        val r = Random(2); val b = StringBuilder("<?xml version=\"1.0\"?><root>")
        while (b.length < bytes) b.append("<item id=\"").append(r.nextInt(100000)).append("\" kind=\"x\"><name>名前").append(r.nextInt()).append("</name><v>").append(r.nextDouble()).append("</v><!-- c --></item>")
        b.append("</root>"); return b.toString()
    }

    private fun synthMd(bytes: Int): String {
        val r = Random(3); val b = StringBuilder()
        var i = 0
        while (b.length < bytes) {
            i++
            b.append("# 見出し $i\n\n本文 **太字** と *斜体* と `code` と [リンク](http://x.y/$i) と ![画像](a$i.png) です。\n\n- 項目 ${r.nextInt()}\n- 項目 b\n  - 入れ子\n\n1. 一\n2. 二\n\n> 引用 $i\n\n| a | b | c |\n|---|---|---|\n| ${r.nextInt()} | y | z |\n\n```kotlin\nfun f() = $i\n```\n\n---\n\n")
        }
        return b.toString()
    }

    private fun synthJs(bytes: Int, oneLine: Boolean): String {
        val r = Random(4); val b = StringBuilder()
        val nl = if (oneLine) " " else "\n"
        while (b.length < bytes) b.append("function f").append(r.nextInt(1000)).append("(a, b) { /* comment */ var s = \"str").append(r.nextInt()).append("\"; if (a > ").append(r.nextInt(99)).append(") { return s + 'x' + 0x1F; } // end").append(nl).append("}").append(nl)
        return b.toString()
    }

    @Test
    fun probe() {
        val dir = System.getenv("FILER_PERF_DIR")
        assumeTrue(dir != null)
        val mb2 = 2 * 1024 * 1024

        // ---- 文字系(読み込みは 2MB まで) ----
        val json = synthJson(mb2); val xml = synthXml(mb2); val md = synthMd(mb2); val js = synthJs(mb2, false); val js1 = synthJs(mb2, true)
        time("json2MB decode") { TextDecode.decode(json.toByteArray()) }
        time("json2MB Pretty.json") { Pretty.json(json) }
        time("json2MB Pretty+highlight") { val p = Pretty.json(json) ?: json; Highlight.langFor("json")?.let { Highlight.splitLines(p, Highlight.spans(p, it)) } }
        time("json2MB Json.parse") { Json.parse(json) }
        time("xml2MB Pretty.xml") { Pretty.xml(xml) }
        time("xml2MB Pretty+highlight") { val p = Pretty.xml(xml) ?: xml; Highlight.langFor("xml")?.let { Highlight.splitLines(p, Highlight.spans(p, it)) } }
        time("md2MB Markdown.parse") { Markdown.parse(md) }
        time("js2MB highlight") { Highlight.langFor("js")?.let { Highlight.splitLines(js, Highlight.spans(js, it)) } }
        time("js2MB 1行 highlight") { Highlight.langFor("js")?.let { Highlight.splitLines(js1, Highlight.spans(js1, it)) } }
        time("js2MB plainLines") { Highlight.plainLines(js) }
        time("js2MB 1行 plainLines") { Highlight.plainLines(js1) }
        time("js2MB TextSearch a") { TextSearch.ranges(js, "a") }
        time("js2MB TextSearch rare") { TextSearch.ranges(js, "zzzqq") }
        time("js2MB Sniff") { Sniff.detect(js.toByteArray()) }
        time("csv synth 8MB parse") {
            val r = Random(5); val b = StringBuilder()
            while (b.length < 8 * 1024 * 1024) b.append(r.nextInt()).append(',').append("名前\"\"x").append(',').append(r.nextDouble()).append(",\"a,b\"\n")
            val t = b.toString(); Csv.parse(t, Csv.detectDelimiter(t, "csv"))
        }

        // ---- 合成した Office 文書(大きめ) ----
        run {
            fun zipOf(vararg parts: Pair<String, String>): (String) -> ByteArray? {
                val m = parts.associate { it.first to it.second.toByteArray() }
                return { m[it] }
            }
            val r = Random(9)
            val sheet = StringBuilder("<worksheet><sheetData>")
            for (row in 1..50000) {
                sheet.append("<row r=\"$row\">")
                for (c in 0 until 20) {
                    val ref = XlsxFormat.columnName(c) + row
                    when (c % 4) {
                        0 -> sheet.append("<c r=\"$ref\" t=\"s\"><v>${r.nextInt(500)}</v></c>")
                        1 -> sheet.append("<c r=\"$ref\" s=\"1\"><v>${r.nextInt(100000) / 7.0}</v></c>")
                        2 -> sheet.append("<c r=\"$ref\" s=\"2\"><v>${40000 + r.nextInt(5000)}</v></c>")
                        else -> sheet.append("<c r=\"$ref\" s=\"3\"><v>${r.nextInt(10000000)}</v></c>")
                    }
                }
                sheet.append("</row>")
            }
            sheet.append("</sheetData></worksheet>")
            val sst = StringBuilder("<sst>"); for (i in 0 until 500) sst.append("<si><t>文字列$i</t></si>"); sst.append("</sst>")
            val styles = """<styleSheet><numFmts><numFmt numFmtId="164" formatCode="yyyy/m/d"/><numFmt numFmtId="165" formatCode="#,##0.00"/></numFmts><cellXfs><xf numFmtId="0"/><xf numFmtId="165"/><xf numFmtId="164"/><xf numFmtId="3"/></cellXfs></styleSheet>"""
            val book = XlsxFile(zipOf(
                "xl/workbook.xml" to """<workbook xmlns:r="x"><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>""",
                "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
                "xl/sharedStrings.xml" to sst.toString(), "xl/styles.xml" to styles, "xl/worksheets/sheet1.xml" to sheet.toString(),
            ))
            time("synthetic xlsx 50k行x20列(100万セル)") { book.load(0) }
            // 内訳: 同じ大きさで、セルの種類を 1 つに絞る
            for ((label, gen) in listOf<Pair<String, (Int) -> String>>(
                "文字列だけ" to { _ -> "t=\"s\"><v>${r.nextInt(500)}</v>" },
                "標準の数だけ" to { _ -> "><v>${r.nextInt(100000) / 7.0}</v>" },
                "桁区切りの数だけ" to { _ -> " s=\"1\"><v>${r.nextInt(100000) / 7.0}</v>" },
                "日付だけ" to { _ -> " s=\"2\"><v>${40000 + r.nextInt(5000)}</v>" },
                "整数(#,##0)だけ" to { _ -> " s=\"3\"><v>${r.nextInt(10000000)}</v>" },
            )) {
                val sh = StringBuilder("<worksheet><sheetData>")
                for (row in 1..50000) {
                    sh.append("<row r=\"$row\">")
                    for (c in 0 until 20) sh.append("<c r=\"${XlsxFormat.columnName(c)}$row\"").append(if (gen(0).startsWith(">") || gen(0).startsWith(" ")) "" else " ").append(gen(0)).append("</c>")
                    sh.append("</row>")
                }
                sh.append("</sheetData></worksheet>")
                val b2 = XlsxFile(zipOf(
                    "xl/workbook.xml" to """<workbook xmlns:r="x"><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>""",
                    "xl/_rels/workbook.xml.rels" to """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/></Relationships>""",
                    "xl/sharedStrings.xml" to sst.toString(), "xl/styles.xml" to styles, "xl/worksheets/sheet1.xml" to sh.toString(),
                ))
                time("  内訳 $label") { b2.load(0) }
            }
            val doc = StringBuilder("<w:document><w:body>")
            for (i in 0 until 30000) doc.append("<w:p><w:pPr><w:jc w:val=\"left\"/></w:pPr><w:r><w:rPr><w:b/></w:rPr><w:t>段落 $i の文章です。</w:t></w:r><w:r><w:t> 続きの文字 ${r.nextInt()}</w:t></w:r></w:p>")
            doc.append("</w:body></w:document>")
            val docRead = zipOf("word/document.xml" to doc.toString())
            time("synthetic docx 3万段落") { Docx.parse(docRead) }
        }

        // ---- 本物のファイル ----
        for (f in File(dir!!).listFiles()!!.sortedBy { it.name }) {
            val ext = f.extension.lowercase()
            val label = "${f.name} (${f.length() shr 20}MB)"
            fun bytes() = f.readBytes()
            fun cap(n: Int): ByteArray = FileInputStream(f).use { it.readNBytes(n) }
            when (ext) {
                "dxf" -> time(label, 2) { Dxf.parse(bytes()) }
                "ply", "obj", "off", "stl", "3mf" -> time(label, 2) { FileInputStream(f).buffered().use { MeshFormats.parse(ext, it, f.length()) } }
                "gcode" -> time(label, 1) { FileInputStream(f).buffered().use { Gcode.parse(it) } }
                "log", "txt" -> {
                    val d = cap(mb2)
                    time("$label decode") { TextDecode.decode(d, true) }
                    val t = TextDecode.decode(d, true).text
                    time("$label plainLines") { Highlight.plainLines(t) }
                    time("$label highlight js") { Highlight.langFor("js")?.let { Highlight.splitLines(t, Highlight.spans(t, it)) } }
                    time("$label search") { TextSearch.ranges(t, "e") }
                }
                "csv" -> {
                    val d = cap(8 * 1024 * 1024)
                    time("$label decode+parse") { val t = TextDecode.decode(d, f.length() > d.size).text; Csv.parse(t, Csv.detectDelimiter(t, ext)) }
                }
                "gpx" -> time(label, 2) { GeoRead.read(f.name, { FileInputStream(f).buffered() }, f.length()) }
                "ttf", "ttc" -> time(label) { FontInfo.parse(bytes()) }
                "mhtml" -> time(label) { Mhtml.parse(bytes()) }
                "zip", "apk", "xapk" -> time(label) { zipList(f) }
                else -> {}
            }
        }
    }

    private fun zipList(f: File) {
        java.util.zip.ZipFile(f).use { z ->
            var n = 0L
            for (e in z.entries()) { if (!e.isDirectory) n += e.size }
        }
    }
}
