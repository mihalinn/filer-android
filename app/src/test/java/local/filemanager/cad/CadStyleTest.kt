package local.filemanager

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/** 線種(破線)・線の太さ・バイナリ形式の DXF。 */
class CadStyleTest {
    private fun dxf(vararg groups: String): ByteArray = groups.joinToString("\r\n", postfix = "\r\n").toByteArray(Charsets.UTF_8)

    // ---------------------------------------------------------------- 破線の並び

    @Test fun 破線の定義を_線とすき間の偶数個にする() {
        // CENTER: 長い線・すき間・短い線・すき間
        assertArrayEquals(doubleArrayOf(31.75, 6.35, 6.35, 6.35), DxfLinetype.pattern("CENTER", doubleArrayOf(31.75, -6.35, 6.35, -6.35), 1.0)!!, 1e-9)
        // 倍率
        assertArrayEquals(doubleArrayOf(2.0, 1.0), DxfLinetype.pattern("X", doubleArrayOf(1.0, -0.5), 2.0)!!, 1e-9)
        // すき間で始まる定義は、長さ 0 の線を先頭に足す
        assertArrayEquals(doubleArrayOf(0.0, 1.0, 2.0, 0.0), DxfLinetype.pattern("X", doubleArrayOf(-1.0, 2.0), 1.0)!!, 1e-9)
        // 点(0)は、全体の 10% の短い線: DASHDOT 12.7/6.35/0/6.35 → 合計 25.4、点は 2.54
        val dd = DxfLinetype.pattern("DASHDOT", null, 1.0)!!
        assertEquals(4, dd.size)
        assertEquals(2.54, dd[2], 1e-9)
        // 同じ向きが続けば合算(線 1 + 線 2 = 3)
        assertArrayEquals(doubleArrayOf(3.0, 1.0), DxfLinetype.pattern("X", doubleArrayOf(1.0, 2.0, -1.0), 1.0)!!, 1e-9)
    }

    @Test fun 実線や壊れた定義はnull() {
        assertNull(DxfLinetype.pattern("CONTINUOUS", null, 1.0))
        assertNull(DxfLinetype.pattern("UNKNOWNNAME", null, 1.0))
        assertNull(DxfLinetype.pattern("X", doubleArrayOf(0.0, 0.0), 1.0))
        assertNull(DxfLinetype.pattern("X", doubleArrayOf(5.0), 1.0)) // すき間が無い
        assertNull(DxfLinetype.pattern("X", doubleArrayOf(1.0, -1.0), 0.0))
        assertNull(DxfLinetype.pattern("X", doubleArrayOf(1.0, Double.NaN), 1.0))
    }

    @Test fun 線の太さの倍率() {
        assertEquals(1f, DxfLinetype.widthK(25), 1e-6f)
        assertEquals(2f, DxfLinetype.widthK(50), 1e-6f)
        assertEquals(0.6f, DxfLinetype.widthK(5), 1e-6f)
        assertEquals(8f, DxfLinetype.widthK(500), 1e-6f)
        assertEquals(1f, JwwLinetype.widthK(0), 1e-6f)
        // JWW: 色ごとの点の数(1・2・3・5)→ 1・1.5・2・3。図形ごとの太さは、大きいほど太い
        assertEquals(1.5f, JwwLinetype.widthK(0, 2), 1e-6f)
        assertEquals(3f, JwwLinetype.widthK(0, 5), 1e-6f)
        assertTrue(JwwLinetype.widthK(16) > JwwLinetype.widthK(8) && JwwLinetype.widthK(8) > JwwLinetype.widthK(2))
    }

    @Test fun JWWの線種() {
        assertNull(JwwLinetype.pattern(1, 100.0))
        assertNull(JwwLinetype.pattern(9, 100.0))
        assertArrayEquals(doubleArrayOf(150.0, 100.0), JwwLinetype.pattern(2, 100.0)!!, 1e-9)
        assertEquals(6, JwwLinetype.pattern(7, 1.0)!!.size)
        assertArrayEquals(doubleArrayOf(1.5, 1.0), JwwLinetype.pattern(2, 0.0)!!, 1e-9) // 縮尺が壊れていれば 1 倍
    }

    @Test fun ビルダーの様式は同じ組を同じ番号にする_周期が短すぎれば延ばす() {
        val b = CadBuilder()
        val l = b.layer("0")
        assertEquals(0, b.style(null, 1f))
        val s1 = b.style(doubleArrayOf(2.0, 1.0), 1f)
        assertTrue(s1 > 0)
        assertEquals(s1, b.style(doubleArrayOf(2.0, 1.0), 1f))
        assertTrue(b.style(doubleArrayOf(2.0, 1.0), 2f) != s1)
        assertEquals(0, b.style(doubleArrayOf(1.0), 1f)) // 奇数個は壊れた並び: 実線
        // 全体の幅 100000 に対して周期 0.3 は短すぎる(最小は 100000 / 4000 = 25)→ 延ばして 25
        val s2 = b.style(doubleArrayOf(0.2, 0.1), 1f)
        b.line(l, 0, 0.0, 0.0, 100000.0, 0.0, s2)
        b.line(l, 0, 0.0, 0.0, 10.0, 0.0, 0)
        val d = b.build()
        val st = d.strokes.first { it.dash != null }
        assertEquals(25f, st.dash!!.sum(), 0.01f)
        assertEquals(1, d.strokes.count { it.dash == null })
    }

    @Test
    fun 長すぎる周期は図面の幅の十分の一まで縮める() {
        val b = CadBuilder()
        val l = b.layer("0")
        // 図面の幅 210 に対して周期 250 は長すぎる(最大は 21)→ 形を保ったまま縮める: 150:100 → 12.6:8.4
        val s = b.style(doubleArrayOf(150.0, 100.0), 1f)
        b.line(l, 0, 0.0, 0.0, 210.0, 0.0, s)
        val st = b.build().strokes.first { it.dash != null }
        assertEquals(21f, st.dash!!.sum(), 0.01f)
        assertEquals(0.6f, st.dash!![0] / st.dash!!.sum(), 0.001f)
        // ちょうど良い周期は、そのまま
        val b2 = CadBuilder()
        val l2 = b2.layer("0")
        b2.line(l2, 0, 0.0, 0.0, 10000.0, 0.0, b2.style(doubleArrayOf(150.0, 100.0), 1f))
        assertEquals(250f, b2.build().strokes.first { it.dash != null }.dash!!.sum(), 0.01f)
    }

    // ---------------------------------------------------------------- DXF の線種・線の太さ

    private val head = arrayOf("0", "SECTION", "2", "HEADER", "9", "\$LTSCALE", "40", "2.0", "0", "ENDSEC")
    private val tables = arrayOf(
        "0", "SECTION", "2", "TABLES",
        "0", "TABLE", "2", "LTYPE",
        "0", "LTYPE", "2", "CONTINUOUS", "70", "0", "72", "65", "73", "0", "40", "0.0",
        "0", "LTYPE", "2", "DASHED", "70", "0", "72", "65", "73", "2", "40", "1.5", "49", "1.0", "74", "0", "49", "-0.5", "74", "0",
        "0", "LTYPE", "2", "CENTER", "70", "0", "72", "65", "73", "4", "40", "4.0", "49", "2.0", "74", "0", "49", "-0.5", "74", "0", "49", "0.5", "74", "0", "49", "-0.5", "74", "0",
        "0", "ENDTAB",
        "0", "TABLE", "2", "LAYER",
        "0", "LAYER", "2", "WALL", "70", "0", "62", "7", "6", "DASHED", "370", "50",
        "0", "LAYER", "2", "PLAIN", "70", "0", "62", "7", "6", "CONTINUOUS",
        "0", "ENDTAB", "0", "ENDSEC",
    )

    private fun line(layer: String, y: Int, vararg extra: String) = arrayOf("0", "LINE", "8", layer, "10", "0", "20", "$y", "11", "100", "21", "$y") + extra

    @Test fun 層の線種と太さ_図形ごとの指定_倍率が使われる() {
        val bytes = dxf(
            *head, *tables, "0", "SECTION", "2", "ENTITIES",
            *line("WALL", 0), // 層どおり: DASHED(1, 0.5)×LTSCALE 2 = 2, 1。太さ 50 → 2 倍
            *line("WALL", 10, "6", "CENTER", "370", "25"), // 図形の指定が優先
            *line("PLAIN", 20), // 実線・標準
            *line("WALL", 30, "6", "CONTINUOUS"), // 実線(太さは層の 50)
            *line("WALL", 40, "48", "3.0"), // 図形の倍率 3 → 6, 3
            "0", "ENDSEC", "0", "EOF",
        )
        val d = Dxf.parse(bytes)
        fun g(pred: (CadStrokes) -> Boolean) = d.strokes.first(pred)
        val wall = g { it.dash != null && it.dash!![0] == 2f }
        assertArrayEquals(floatArrayOf(2f, 1f), wall.dash!!, 1e-6f)
        assertEquals(2f, wall.widthK, 1e-6f)
        val center = g { it.dash != null && it.dash!!.size == 4 }
        assertArrayEquals(floatArrayOf(4f, 1f, 1f, 1f), center.dash!!, 1e-6f)
        assertEquals(1f, center.widthK, 1e-6f)
        val plain = g { it.dash == null && it.widthK == 1f }
        assertEquals(1, plain.lens.size)
        val solidWide = g { it.dash == null && it.widthK == 2f }
        assertEquals(1, solidWide.lens.size)
        val scaled = g { it.dash != null && it.dash!![0] == 6f }
        assertArrayEquals(floatArrayOf(6f, 3f), scaled.dash!!, 1e-6f)
    }

    @Test fun ブロックの中のBYBLOCKは_置いた図形の線種になる() {
        val bytes = dxf(
            *head, *tables,
            "0", "SECTION", "2", "BLOCKS",
            "0", "BLOCK", "2", "B1", "70", "0", "10", "0", "20", "0",
            "0", "LINE", "8", "0", "6", "BYBLOCK", "10", "0", "20", "0", "11", "100", "21", "0",
            "0", "ENDBLK",
            "0", "ENDSEC",
            "0", "SECTION", "2", "ENTITIES",
            "0", "INSERT", "8", "PLAIN", "2", "B1", "6", "DASHED", "10", "0", "20", "0",
            "0", "ENDSEC", "0", "EOF",
        )
        val d = Dxf.parse(bytes)
        val st = d.strokes.single()
        assertNotNull(st.dash)
        assertArrayEquals(floatArrayOf(2f, 1f), st.dash!!, 1e-6f)
    }

    @Test fun 線種の定義が無くても_標準の名前なら破線になる() {
        val bytes = dxf("0", "SECTION", "2", "ENTITIES", "0", "LINE", "8", "0", "6", "HIDDEN", "10", "0", "20", "0", "11", "50", "21", "0", "0", "ENDSEC", "0", "EOF")
        val st = Dxf.parse(bytes).strokes.single()
        assertNotNull(st.dash)
    }

    // ---------------------------------------------------------------- バイナリ形式

    private fun binKind(code: Int): Char = when (code) {
        in 0..9, in 100..102, 105, in 300..309, in 320..369, in 390..399, in 410..419, in 430..439, in 470..481, in 999..1009 -> 's'
        in 10..59, in 110..149, in 210..239, in 460..469, in 1010..1059 -> 'd'
        in 60..79, in 170..179, in 270..289, in 370..389, in 400..409, in 1060..1070 -> 'h'
        in 90..99, in 420..429, in 440..459, 1071 -> 'i'
        in 160..169 -> 'l'
        in 290..299 -> 'b'
        else -> 's'
    }

    /** 文字形式の DXF(グループコードの行と値の行)を、バイナリ形式にする。 */
    private fun toBinary(text: ByteArray, wide: Boolean, charset: java.nio.charset.Charset = Charsets.UTF_8): ByteArray {
        val lines = String(text, charset).split("\r\n", "\n").let { if (it.last().isEmpty()) it.dropLast(1) else it }
        val o = ByteArrayOutputStream()
        o.write("AutoCAD Binary DXF\r\n\u001a\u0000".toByteArray(Charsets.ISO_8859_1))
        fun le(v: Long, n: Int) { for (k in 0 until n) o.write(((v shr (8 * k)) and 0xFF).toInt()) }
        var i = 0
        while (i + 1 < lines.size) {
            val code = lines[i].trim().toInt()
            val v = lines[i + 1]
            i += 2
            if (wide) le(code.toLong(), 2) else if (code < 255) o.write(code) else { o.write(255); le(code.toLong(), 2) }
            when (binKind(code)) {
                's' -> { o.write(v.toByteArray(charset)); o.write(0) }
                'd' -> le(java.lang.Double.doubleToLongBits(v.trim().toDouble()), 8)
                'h' -> le(v.trim().toLong(), 2)
                'i' -> le(v.trim().toLong(), 4)
                'l' -> le(v.trim().toLong(), 8)
                'b' -> o.write(v.trim().toInt())
            }
        }
        return o.toByteArray()
    }

    private fun sameDrawing(a: CadDrawing, b: CadDrawing) {
        assertEquals(a.shapeCount, b.shapeCount)
        assertEquals(a.layers.map { it.name }, b.layers.map { it.name })
        assertEquals(a.strokes.size, b.strokes.size)
        for (k in a.strokes.indices) {
            assertArrayEquals(a.strokes[k].xy, b.strokes[k].xy, 1e-3f)
            assertArrayEquals(a.strokes[k].lens, b.strokes[k].lens)
        }
        assertEquals(a.texts.map { it.text }, b.texts.map { it.text })
        assertEquals(a.minX, b.minX, 1e-3f)
        assertEquals(a.maxY, b.maxY, 1e-3f)
    }

    private val sample = dxf(
        "0", "SECTION", "2", "HEADER", "9", "\$ACADVER", "1", "AC1021", "9", "\$LTSCALE", "40", "0.5", "0", "ENDSEC",
        *tables,
        "0", "SECTION", "2", "ENTITIES",
        "0", "LINE", "8", "WALL", "62", "1", "10", "0.1", "20", "0.2", "11", "123.456789012345", "21", "-45.5",
        "0", "CIRCLE", "8", "PLAIN", "10", "50", "20", "50", "40", "25.5",
        "0", "TEXT", "8", "PLAIN", "10", "5", "20", "5", "40", "3", "1", "会議室A（定員12名）",
        "0", "LWPOLYLINE", "8", "PLAIN", "90", "3", "70", "1", "10", "0", "20", "0", "10", "10", "20", "0", "10", "10", "20", "1.0E-5",
        "0", "ENDSEC", "0", "EOF",
    )

    @Test fun バイナリのDXFは_文字形式と同じ図面になる() {
        val text = Dxf.parse(sample)
        for (wide in listOf(true, false)) {
            val bin = toBinary(sample, wide)
            assertTrue(Dxf.isBinary(bin))
            sameDrawing(text, Dxf.parse(bin))
        }
        assertEquals(4, text.shapeCount)
    }

    @Test fun バイナリのShiftJISも読める() {
        val sjis = dxf(
            "0", "SECTION", "2", "HEADER", "9", "\$ACADVER", "1", "AC1015", "9", "\$DWGCODEPAGE", "3", "ANSI_932", "0", "ENDSEC",
            "0", "SECTION", "2", "ENTITIES", "0", "TEXT", "8", "0", "10", "0", "20", "0", "40", "2", "1", "通り芯", "0", "ENDSEC", "0", "EOF",
        ).let { String(it, Charsets.UTF_8).toByteArray(java.nio.charset.Charset.forName("windows-31j")) }
        val bin = toBinary(sjis, true, java.nio.charset.Charset.forName("windows-31j"))
        assertEquals(listOf("通り芯"), Dxf.parse(bin).texts.map { it.text })
    }

    @Test fun 途中で切れたバイナリも_読めた所まで読む() {
        val bin = toBinary(sample, true)
        for (cut in listOf(40, 200, bin.size / 2, bin.size - 3)) {
            try { Dxf.parse(bin.copyOf(cut)) } catch (e: OpException) { /* 図形が無い・読めない案内は許す */ }
        }
        // 壊れた並び(でたらめ)で落ちない
        val r = java.util.Random(7)
        repeat(300) {
            val junk = bin.copyOf()
            repeat(20) { junk[22 + r.nextInt(junk.size - 22)] = r.nextInt(256).toByte() }
            try { Dxf.parse(junk) } catch (e: OpException) { }
        }
    }

    // ---------------------------------------------------------------- 実ファイル(環境変数 FILER_CAD_SAMPLES のフォルダがあるときだけ)

    @Test fun 実ファイルの要約() {
        val dir = System.getenv("FILER_CAD_SAMPLES")?.let { File(it) }
        assumeTrue(dir != null && dir.isDirectory)
        val out = StringBuilder()
        for (f in dir!!.listFiles()!!.sortedBy { it.name }) {
            if (!f.name.endsWith(".dxf") && !f.name.endsWith(".jww")) continue
            val bytes = f.readBytes()
            out.append("== ").append(f.name).append("\n")
            try {
                if (f.name.endsWith(".jww")) out.append("  ").append(Jww.headerSummary(bytes)).append("\n")
                val t0 = System.nanoTime()
                var d = if (f.name.endsWith(".jww")) Jww.parse(bytes) else Dxf.parse(bytes)
                if (bytes.size > 1_000_000) { // 大きい図面は、温まったあとの時間を測る
                    val t1 = System.nanoTime()
                    d = if (f.name.endsWith(".jww")) Jww.parse(bytes) else Dxf.parse(bytes)
                    out.append("  解析 ${(t1 - t0) / 1_000_000}ms → ${(System.nanoTime() - t1) / 1_000_000}ms\n")
                }
                out.append("  範囲 ${d.maxX - d.minX} x ${d.maxY - d.minY}\n")
                out.append("  図形 ${d.shapeCount} 層 ${d.layers.count { it.count > 0 }} 束 ${d.strokes.size}\n")
                for (st in d.strokes) {
                    if (st.dash != null || st.widthK != 1f) out.append("  層${st.layer} 色%08X 破線=${st.dash?.joinToString(",") { "%.1f".format(it) }} 太さ×${st.widthK} 折れ線${st.lens.size}\n".format(st.color))
                }
            } catch (e: Exception) {
                out.append("  失敗: ${e.javaClass.simpleName} ${e.message}\n")
            }
        }
        File(System.getenv("FILER_CAD_OUT") ?: "/tmp/cad_styles.txt").writeText(out.toString())
    }
}
