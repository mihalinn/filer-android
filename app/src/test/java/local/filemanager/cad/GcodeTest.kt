package local.filemanager

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class GcodeTest {
    private fun parse(s: String) = Gcode.parse(s.trimIndent().byteInputStream())
    private fun Toolpath.count(l: Int) = layers[l].end - layers[l].start
    private fun Toolpath.type(i: Int) = GType.entries[types[i].toInt()]

    @Test
    fun bambuの書き方は目印で層を分け準備の線は捨てる() {
        val p = parse(
            """
            M83
            G90
            G1 X0 Y0 Z0.8 F6000
            G1 X100 Y0 E5
            ; CHANGE_LAYER
            ; Z_HEIGHT: 0.2
            G1 X10 Y10 Z.2
            ; FEATURE: Outer wall
            G1 X20 Y10 E.5
            G1 E-.8
            G1 X30 Y30
            G1 E.8
            ; FEATURE: Support
            G1 X30 Y40 E.3
            ; CHANGE_LAYER
            ; Z_HEIGHT: 0.32
            G1 Z.6
            G1 X10 Y10
            G1 Z.32
            G91
            G90
            ; FEATURE: Sparse infill
            G1 X20 Y20 E.2
            """,
        )
        assertEquals(2, p.layers.size)
        assertEquals(2, p.count(0))
        assertEquals(1, p.count(1))
        assertEquals(0.2f, p.layers[0].z, 1e-4f)
        assertEquals(0.32f, p.layers[1].z, 1e-4f)
        assertEquals(GType.OUTER, p.type(p.layers[0].start))
        assertEquals(GType.SUPPORT, p.type(p.layers[0].start + 1))
        assertEquals(GType.INFILL, p.type(p.layers[1].start))
        assertEquals(10f, p.minX, 1e-4f)
        assertEquals(30f, p.maxX, 1e-4f)
    }

    @Test
    fun 円弧は短い直線に分ける() {
        // (10,0) から反時計回りに (-10,0) まで。上側の半円
        val p = parse("M83\nG1 X10 Y0 Z0.2\nG3 X-10 Y0 I-10 J0 E1")
        assertEquals(10f, p.maxX, 1e-3f)
        assertEquals(10f, p.maxY, 0.05f)
        assertEquals(0f, p.minY, 1e-3f)
        assert(p.count(0) > 20)
    }

    @Test
    fun curaの絶対指定とG92も読める() {
        val p = parse(
            """
            M82
            ;LAYER:0
            ;TYPE:WALL-OUTER
            G0 X0 Y0 Z0.3
            G1 X10 Y0 E1
            G92 E0
            G1 X10 Y10 E1
            G1 X0 Y10 E1
            ;LAYER:1
            G0 Z0.5
            G1 X0 Y0 E2
            """,
        )
        assertEquals(2, p.layers.size)
        assertEquals(2, p.count(0)) // 3 本目は材料が増えていないので、移動だけ
        assertEquals(GType.OUTER, p.type(0))
        assertEquals(0.5f, p.layers[1].z, 1e-4f)
    }

    @Test
    fun 目印が無ければ高さで分ける() {
        val p = parse("M83\nG1 Z0.2\nG1 X5 E1\nG1 Z0.4\nG1 Y5 E1\nG1 X0 E1")
        assertEquals(2, p.layers.size)
        assertEquals(2, p.count(1))
    }

    @Test
    fun 線の幅はファイルの値を使い_無ければ普通の幅にする() {
        val p = parse("M83\nG1 Z0.2\nG1 X5 E1\n; LINE_WIDTH: 0.219996\nG1 X10 E1\n;WIDTH:0.5\nG1 X15 E1")
        val d = GcodeView.instances(p)
        assertEquals(0.42f, d[8], 1e-5f)
        assertEquals(0.22f, d[GcodeView.FLOATS_PER_LINE + 8], 1e-5f)
        assertEquals(0.5f, d[2 * GcodeView.FLOATS_PER_LINE + 8], 1e-5f)
    }

    @Test
    fun 表示用のバッファへの書き出しは_instancesと同じ() {
        // 1 回に書く数(4096)をまたぐ層と、小さな層を混ぜる
        val g = StringBuilder("M83\n; CHANGE_LAYER\nG1 Z0.2\n")
        for (i in 1..9000) g.append("G1 X${i % 90} Y${i / 90} E0.1\n")
        g.append("; CHANGE_LAYER\nG1 Z0.4\n")
        for (i in 1..5) g.append("G1 X${i} Y${i} E0.1\n")
        val p = parse(g.toString())
        val expected = GcodeView.instances(p)
        val buf = java.nio.ByteBuffer.allocateDirect(expected.size * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        GcodeView.fill(p, buf)
        assertEquals(expected.size, buf.position())
        buf.flip()
        val got = FloatArray(expected.size)
        buf.get(got)
        assertTrue(expected.contentEquals(got))
        // 座標を手放した写しでも、層・種類・範囲は同じ
        val slim = p.withoutGeometry()
        assertEquals(p.layers.size, slim.layers.size)
        assertEquals(p.maxX, slim.maxX, 0f)
        assertEquals(0, slim.xy.size)
    }

    @Test
    fun 線が無いものは知らせる() {
        assertThrows(OpException::class.java) { parse("G28\nG1 X10 Y10") }
    }

    @Test
    fun 真上では奥が画面の上で横からは高さが画面の上() {
        fun screenUp(r: FloatArray, x: Float, y: Float, z: Float) = r[3] * x + r[4] * y + r[5] * z
        fun toward(r: FloatArray, x: Float, y: Float, z: Float) = r[6] * x + r[7] * y + r[8] * z
        val top = GcodeView.rotation(0f, 90f)
        assertEquals(1f, screenUp(top, 0f, 1f, 0f), 1e-5f)
        assertEquals(1f, toward(top, 0f, 0f, 1f), 1e-5f)
        val side = GcodeView.rotation(0f, 0f)
        assertEquals(1f, screenUp(side, 0f, 0f, 1f), 1e-5f)
        assertEquals(1f, toward(side, 0f, -1f, 0f), 1e-5f)
    }

    @Test
    fun 線ごとのデータは層の厚みと番号を持つ() {
        val p = parse("M83\n; CHANGE_LAYER\nG1 Z0.2\nG1 X5 E1\n; CHANGE_LAYER\nG1 Z0.32\nG1 Y5 E1")
        val d = GcodeView.instances(p)
        assertEquals(2 * GcodeView.FLOATS_PER_LINE, d.size)
        assertEquals(0.2f, d[5], 1e-5f)
        assertEquals(0.12f, d[GcodeView.FLOATS_PER_LINE + 5], 1e-5f)
        assertEquals(1f, d[GcodeView.FLOATS_PER_LINE + 7], 0f)
    }

    private fun floats(f: File, a: FloatArray) {
        val b = java.nio.ByteBuffer.allocate(a.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.asFloatBuffer().put(a)
        f.writeBytes(b.array())
    }

    /** OpenGL の描画を PC で確かめるためのデータ(画面の大きさ 700x900) */
    private fun dumpForRender(out: File, name: String, p: Toolpath) {
        floats(File(out, "$name.lines"), GcodeView.instances(p))
        floats(File(out, "box.bin"), GcodeView.box)
        val long = if (p.maxY - p.minY > p.maxX - p.minX) 90f else 0f
        for ((view, yaw, pitch) in listOf(Triple("top", long, 90f), Triple("diagonal", long - 30f, 35f), Triple("side", long, 0f))) {
            val s = GcodeView.fit(p, yaw, pitch, 700f, 900f)
            floats(File(out, "$name.$view.mat"), GcodeView.matrix(p, yaw, pitch, s, 0f, 0f, 700f, 900f) + GcodeView.rotation(yaw, pitch) + floatArrayOf(p.layers.size.toFloat(), s))
        }
        File(out, "vertex.glsl").writeText(GcodeView.VERTEX_SHADER)
        File(out, "fragment.glsl").writeText(GcodeView.FRAGMENT_SHADER)
    }

    /** 実物(FILER_MESH_SAMPLES の 3MF)の層を絵にして、目で確かめる */
    @Test
    fun 実物の層を書き出す() {
        val dir = System.getenv("FILER_MESH_SAMPLES")?.let { File(it) }?.takeIf { it.isDirectory }
        assumeTrue(dir != null)
        val out = File(dir, "layers").apply { mkdirs() }
        val report = StringBuilder()
        for (f in dir!!.listFiles { x -> x.name.endsWith(".gcode.3mf") }!!.sortedBy { it.name }) {
            val entry = f.inputStream().use { MeshFormats.load3mf(it) }.gcodes.single()
            val p = f.inputStream().use { Gcode.parseEntry(it, entry) }
            val used = p.types.take(p.layers.last().end).drop(p.layers.first().start).groupingBy { GType.entries[it.toInt()] }.eachCount()
            report.append("${f.name}: layers=${p.layers.size} z=${p.layers.first().z}..${p.layers.last().z} size=${p.maxX - p.minX}x${p.maxY - p.minY} $used\n")
            dumpForRender(out, f.name, p)
            val w = 700
            val s = (w - 20f) / maxOf(p.maxX - p.minX, p.maxY - p.minY)
            for (k in listOf(0, p.layers.size / 2)) {
                val px = IntArray(w * w) { 0xFF14181C.toInt() }
                val l = p.layers[k]
                for (i in l.start until l.end) {
                    val x0 = 10 + (p.xy[i * 4] - p.minX) * s; val y0 = w - 10 - (p.xy[i * 4 + 1] - p.minY) * s
                    val x1 = 10 + (p.xy[i * 4 + 2] - p.minX) * s; val y1 = w - 10 - (p.xy[i * 4 + 3] - p.minY) * s
                    val steps = maxOf(Math.abs(x1 - x0), Math.abs(y1 - y0)).toInt() + 1
                    val color = intArrayOf(0xFFFF7D38.toInt(), 0xFFE0B000.toInt(), 0xFFC0392B.toInt(), 0xFF9B6DD6.toInt(), 0xFF00B858.toInt(), 0xFF8AA0AA.toInt())[p.types[i].toInt()]
                    for (t in 0..steps) {
                        val x = (x0 + (x1 - x0) * t / steps).toInt(); val y = (y0 + (y1 - y0) * t / steps).toInt()
                        if (x in 0 until w && y in 0 until w) px[y * w + x] = color
                    }
                }
                CadPng.writePng(File(out, "${f.name}_$k.png"), px, w, w)
            }
        }
        File(out, "report.txt").writeText(report.toString())
    }
}
