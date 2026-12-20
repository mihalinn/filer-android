package local.filemanager

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 解析部の総当たり試験(ファジング)。本物の見本ファイルを少し壊して(切り詰め・バイトの書き換え・長さの値の書き換えなど)、
 * 各形式の解析部に食わせ、「固まる」「スタックがあふれる」「メモリを食いつぶす」ものを探す。
 * 環境変数 FILER_FUZZ_DIR(見本の置き場)があるときだけ動く。結果は FILER_FUZZ_OUT のファイルに書く。
 * 例外(RuntimeException)は画面側が受けるので、ここでは Error と時間切れだけを不具合とする。
 */
class FuzzParsersTest {
    private class Finding(val kind: String, val parser: String, val file: String, val seed: Long, val detail: String)

    private val findings = ArrayList<Finding>()
    private val exceptions = HashMap<String, Int>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "fuzz").apply { isDaemon = true } }

    @Test
    fun fuzz() {
        val dir = System.getenv("FILER_FUZZ_DIR")
        assumeTrue(dir != null)
        val out = File(System.getenv("FILER_FUZZ_OUT") ?: "fuzz_report.txt")
        val perFile = (System.getenv("FILER_FUZZ_N") ?: "30").toInt()
        val timeoutMs = (System.getenv("FILER_FUZZ_TIMEOUT") ?: "6000").toLong()
        val only = System.getenv("FILER_FUZZ_ONLY")
        val files = File(dir!!).walkTopDown().filter { it.isFile && it.length() in 1..(4L * 1024 * 1024) }.sortedBy { it.path }.toList()
        var trials = 0
        var hangs = 0
        val t0 = System.currentTimeMillis()
        for (f in files) {
            val ext = f.extension.lowercase()
            if (only != null && ext != only) continue
            val runner = runnerFor(ext) ?: continue
            val original = f.readBytes()
            // 壊す前のものも 1 回通す(これが失敗しても、壊した結果とは別に数える)
            val seeds = (0 until perFile).map { it.toLong() + 1 }
            for (seed in listOf(0L) + seeds) {
                val data = if (seed == 0L) original else mutate(original, Random(seed * 7919 + f.name.hashCode()), ext)
                trials++
                val r = runWithTimeout(timeoutMs) { runner(data, seed) }
                when (r) {
                    is TimedOut -> { hangs++; findings.add(Finding("固まった", ext, f.name, seed, r.stack)) }
                    is Failed -> {
                        val t = r.error
                        if (t is Error) findings.add(Finding(t.javaClass.simpleName, ext, f.name, seed, t.stackTrace.take(6).joinToString("\n    ") + ((t.message)?.let { "\n    msg=${it.take(100)}" } ?: "")))
                        else exceptions.merge("$ext ${t.javaClass.simpleName} @ ${t.stackTrace.firstOrNull { it.className.startsWith("local.filemanager") } ?: t.stackTrace.firstOrNull()}", 1, Int::plus)
                    }
                    else -> {}
                }
                if (hangs > 40) break
            }
            if (hangs > 40) break
        }
        val sb = StringBuilder()
        sb.append("試行 $trials 回 / ${(System.currentTimeMillis() - t0) / 1000} 秒 / 不具合 ${findings.size} 件\n\n")
        val grouped = findings.groupBy { it.kind + " " + it.parser + " " + it.detail.lineSequence().drop(0).take(3).joinToString("|") }
        for ((k, v) in grouped) {
            sb.append("■ ${v.first().kind} [${v.first().parser}] ×${v.size}  例: ${v.first().file} seed=${v.first().seed}\n    ${v.first().detail}\n\n")
        }
        sb.append("---- 例外(画面側で受けるもの。種類の集計) ----\n")
        // 想定内の失敗(OpException など)は上位だけ、それ以外(NullPointer・範囲外など)は全部出す
        val (plain, odd) = exceptions.entries.sortedByDescending { it.value }.partition { it.key.contains("OpException") || it.key.contains("ZipException") || it.key.contains("EOFException") }
        for ((k, n) in odd) sb.append("$n  $k\n")
        sb.append("---- 想定内の失敗 ----\n")
        for ((k, n) in plain.take(15)) sb.append("$n  $k\n")
        out.writeText(sb.toString())
    }

    private sealed interface Result
    private object Done : Result
    private class Failed(val error: Throwable) : Result
    private class TimedOut(val stack: String) : Result

    private fun runWithTimeout(ms: Long, block: () -> Unit): Result {
        var thread: Thread? = null
        val fut = pool.submit<Result> {
            thread = Thread.currentThread()
            try { block(); Done } catch (t: Throwable) { Failed(t) }
        }
        return try {
            fut.get(ms, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            val st = thread?.stackTrace?.take(8)?.joinToString("\n    ") ?: "?"
            fut.cancel(true)
            @Suppress("DEPRECATION")
            runCatching { thread?.stop() }
            TimedOut(st)
        }
    }

    // ---- 壊し方 ----

    private fun mutate(src: ByteArray, r: Random, ext: String): ByteArray {
        var b = src.copyOf()
        val rounds = 1 + r.nextInt(3)
        repeat(rounds) {
            if (b.isEmpty()) return b
            when (r.nextInt(6)) {
                0 -> { // バイトの書き換え
                    repeat(1 + r.nextInt(20)) { b[r.nextInt(b.size)] = r.nextInt(256).toByte() }
                }
                1 -> b = b.copyOf(r.nextInt(b.size)) // 途中で切る
                2 -> { // 一部を削る
                    val a = r.nextInt(b.size)
                    val len = minOf(b.size - a, 1 + r.nextInt(maxOf(1, b.size / 4)))
                    b = b.copyOfRange(0, a) + b.copyOfRange(a + len, b.size)
                }
                3 -> { // 一部を重ねて入れる
                    val a = r.nextInt(b.size)
                    val len = minOf(b.size - a, 1 + r.nextInt(maxOf(1, b.size / 8)))
                    b = b.copyOfRange(0, a) + b.copyOfRange(a, a + len) + b.copyOfRange(a, b.size)
                }
                4 -> { // 長さ・個数のような値を、極端な値にする
                    val a = r.nextInt(maxOf(1, b.size - 4))
                    val v = intArrayOf(0, -1, 0x7FFFFFFF, 0x10000, 0x01000000, 1, 0x7FFF)[r.nextInt(7)]
                    for (i in 0 until 4) if (a + i < b.size) b[a + i] = (v ushr (8 * i)).toByte()
                }
                else -> { // 文字として壊す(文書系)
                    if (b.size > 8) {
                        val a = r.nextInt(b.size - 4)
                        val junk = listOf("<", ">", "&", "\"", "\u0000", "99999999999", "-1", "\\", "}", "{", "]")[r.nextInt(11)].toByteArray()
                        b = b.copyOfRange(0, a) + junk + b.copyOfRange(a, b.size)
                    }
                }
            }
        }
        return b
    }

    // ---- 形式ごとの入口 ----

    /** ZIP の中身を名前→バイト列にして、1 つの項目だけ壊し、読み出しの関数にする。 */
    private fun zipMap(data: ByteArray): Map<String, ByteArray>? = runCatching {
        val tmp = File.createTempFile("fz", ".zip")
        try {
            tmp.writeBytes(data)
            ZipFile(tmp).use { z -> z.entries().asSequence().filter { !it.isDirectory && it.size in 0..(8L shl 20) }.associate { it.name to z.getInputStream(it).readBytes() } }
        } finally {
            tmp.delete()
        }
    }.getOrNull()

    /** seed==0 は壊さない。ZIP の形式は、ZIP そのものを壊す代わりに、中の 1 項目の中身を壊す(壊れた ZIP は書庫の試験で見る)。 */
    private fun zipRunner(use: (read: (String) -> ByteArray?, names: Set<String>) -> Unit): (ByteArray, Long) -> Unit = { data, seed ->
        val m = zipMap(data)
        if (m != null) {
            val map = m.toMutableMap()
            if (seed != 0L && map.isNotEmpty()) {
                val r = Random(seed)
                val keys = map.keys.filter { it.endsWith(".xml") || it.endsWith(".rels") || it.endsWith(".json") || it.endsWith(".plist") || it.endsWith(".opf") || it.endsWith(".html") }.ifEmpty { map.keys.toList() }
                val k = keys[r.nextInt(keys.size)]
                map[k] = mutate(map[k]!!, r, "xml")
            }
            use({ map[it] }, map.keys)
        } else {
            // 壊れた ZIP は、書庫として読む試験に回す
            archiveTest(data)
        }
    }

    private fun archiveTest(data: ByteArray, name: String = "x.zip") {
        val dir = File.createTempFile("fzd", "").also { it.delete(); it.mkdirs() }
        try {
            val f = File(dir, name)
            f.writeBytes(data)
            val item = FileItem(f.path, f.name, false, f.length(), 0L)
            ArchiveOpener.open(LocalFs, item, dir).use { h ->
                for (e in h.source.entries.take(30)) {
                    if (e.isDir) continue
                    runCatching { h.source.open(e).use { s -> val buf = ByteArray(8192); var left = 2_000_000; while (left > 0) { val n = s.read(buf); if (n < 0) break; left -= n } } }
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun sheetTest(book: SheetBook) {
        val n = runCatching { book.sheetNames.size }.getOrDefault(1).coerceAtMost(3)
        for (i in 0 until n) runCatching { book.load(i) }
    }

    /** 再生用の見せかけ(CAF/AIFF/BDAV)。見つけたら、頭から最後まで・飛ばして、読んでみる。 */
    private fun shimTest(d: ByteArray, ext: String, seed: Long) {
        val src = object : RandomSource {
            override val size = d.size.toLong()
            override fun readAt(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
                if (pos >= d.size) return -1
                val n = minOf(len.toLong(), d.size - pos).toInt()
                System.arraycopy(d, pos.toInt(), buf, off, n)
                return n
            }
            override fun close() {}
        }
        val shim = Shims.detect("a.$ext", src) ?: return
        val buf = ByteArray(64 * 1024)
        val total = minOf(shim.size, 64L * 1024 * 1024)
        val r = shim.reader(0, total)
        var got = 0L
        while (got < total) { val n = r.read(buf, 0, buf.size); if (n <= 0) break; got += n }
        val rnd = java.util.Random(seed)
        repeat(4) {
            val st = if (shim.size > 0) (rnd.nextLong() and Long.MAX_VALUE) % shim.size else 0L
            val rr = shim.reader(st, minOf(shim.size - st, 100_000L))
            rr.read(buf, 0, buf.size)
        }
    }

    private fun textTest(d: ByteArray, ext: String) {
        Sniff.detect(d)
        val text = TextDecode.decode(d).text
        Highlight.langFor(ext)?.let { l -> Highlight.splitLines(text, Highlight.spans(text, l)) }
        Highlight.plainLines(text)
        Pretty.xml(text)
        Pretty.json(text)
        Markdown.parse(text)
        TextSearch.ranges(text, "a")
    }

    private fun runnerFor(ext: String): ((ByteArray, Long) -> Unit)? = when (ext) {
        "dxf" -> { d, _ -> Dxf.parse(d) }
        "jww" -> { d, _ -> Jww.parse(d) }
        "jwc" -> { d, _ -> Jwc.parse(d) }
        "pmx" -> { d, _ -> Pmx.parse(d) }
        "stl", "obj", "ply", "off", "3mf" -> { d, _ -> MeshFormats.parse(ext, ByteArrayInputStream(d), d.size.toLong()) }
        "gcode" -> { d, _ -> Gcode.parse(ByteArrayInputStream(d)) }
        "docx" -> zipRunner { read, _ -> Docx.parse(read) }
        "pptx" -> zipRunner { read, _ -> SlideDeckParser.parse(read) }
        "xlsx" -> zipRunner { read, _ -> sheetTest(XlsxFile(read)) }
        "odt" -> zipRunner { read, _ -> Odt.parse(read) }
        "odp" -> zipRunner { read, _ -> Odp.parse(read) }
        "ods" -> zipRunner { read, _ -> sheetTest(OdsBook(read)) }
        "epub" -> zipRunner { read, _ -> Epub.parse(read) }
        "pkpass" -> zipRunner { read, names -> Pkpass.parse(names, read) }
        "pages", "numbers", "key" -> zipRunner { read, names -> Iwork.parse("a.$ext", names, read) }
        "xls" -> { d, _ -> sheetTest(XlsBook.open(d)) }
        "doc" -> { d, _ -> Doc.parse(d) }
        "ppt" -> { d, _ -> Ppt.parse(d); PptDeck.parse(d) }
        "rtf" -> { d, _ -> Rtf.parse(d) }
        "plist", "mobileconfig", "mobileprovision" -> { d, _ -> Plist.parse(d) }
        "webarchive" -> { d, _ -> Plist.webArchive(d) }
        "mhtml", "mht" -> { d, _ -> Mhtml.parse(d) }
        "ttf", "otf" -> { d, _ -> FontInfo.parse(d) }
        "gpx", "kml", "kmz", "geojson", "tcx" -> { d, _ -> GeoRead.read("a.$ext", { ByteArrayInputStream(d) }, d.size.toLong()) }
        "csv" -> { d, _ -> Csv.parse(String(d, Charsets.UTF_8), ',') }
        "json" -> { d, _ -> Json.parse(String(d, Charsets.UTF_8)) }
        "md" -> { d, _ -> Markdown.parse(String(d, Charsets.UTF_8)) }
        "vcf" -> { d, _ -> Vcard.parse(String(d, Charsets.UTF_8)) }
        "drawio" -> { d, _ -> Drawio.parse(String(d, Charsets.UTF_8)) }
        "txt", "xml", "html", "htm", "js", "py", "css", "sql", "kt", "java", "c", "h", "cpp", "sh", "yaml", "yml", "ini", "toml", "srt", "vtt", "ass", "log", "tsv", "jsonl" -> { d, _ -> textTest(d, ext) }
        "caf", "aiff", "aif", "aifc", "m2ts", "mts" -> { d, seed -> shimTest(d, ext, seed) }
        "zip", "jar", "cbz", "ipa" -> { d, _ -> archiveTest(d, "x.zip") }
        "7z" -> { d, _ -> archiveTest(d, "x.7z") }
        "lzh", "lha" -> { d, _ -> archiveTest(d, "x.lzh") }
        "tar" -> { d, _ -> archiveTest(d, "x.tar") }
        "rar", "cbr" -> { d, _ -> archiveTest(d, "x.rar") }
        "gz", "xz", "bz2" -> { d, _ -> archiveTest(d, "x.tar.$ext") }
        "config" -> { d, _ -> PrintInfo.parse(d) }
        else -> null
    }
}
