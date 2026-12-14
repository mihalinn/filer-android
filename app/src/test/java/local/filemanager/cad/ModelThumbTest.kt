package local.filemanager

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ModelThumbTest {
    private val slice = """<config><plate>
  <metadata key="prediction" value="2427"/><metadata key="weight" value="3.52"/>
  <filament id="1" type="PLA"/>
 </plate><plate><metadata key="prediction" value="60"/><metadata key="weight" value="1.0"/><filament id="1" type="PLA"/></plate></config>"""

    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> for ((n, b) in files) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return bos.toByteArray()
    }

    @Test
    fun 印刷の見込みはプレートを合計する() {
        val p = PrintInfo.parse(slice.toByteArray())!!
        assertEquals(2487, p.seconds)
        assertEquals(4.52f, p.grams, 1e-3f)
        assertEquals(listOf("PLA"), p.types)
        assertEquals(2, p.plates)
    }

    @Test
    fun スライスしていないものは見込みなし() {
        assertNull(PrintInfo.parse("<config><header/></config>".toByteArray()))
        assertNull(PrintInfo.parse("こわれた".toByteArray()))
    }

    @Test
    fun 形が無い3MFでも絵と見込みは読める() {
        val main = """<model><resources/><build/></model>"""
        val m = MeshFormats.load3mf(
            zip("3D/3dmodel.model" to main.toByteArray(), "Metadata/plate_1.png" to byteArrayOf(1, 2, 3), "Metadata/slice_info.config" to slice.toByteArray()).inputStream(),
        )
        assertNull(m.mesh)
        assertNotNull(m.error)
        assertEquals(3, m.picture!!.size)
        assertEquals(2, m.print!!.plates)
    }

    @Test
    fun 形から絵を描くと真ん中は塗られ角は透明() {
        val cube = "v -1 -1 -1\nv 1 -1 -1\nv 1 1 -1\nv -1 1 -1\nv -1 -1 1\nv 1 -1 1\nv 1 1 1\nv -1 1 1\n" +
            "f 1 2 3 4\nf 5 6 7 8\nf 1 2 6 5\nf 2 3 7 6\nf 3 4 8 7\nf 4 1 5 8\n"
        val pix = MeshThumb.render(MeshFormats.parseObj(cube.byteInputStream()), 64)
        assertEquals(255, pix[32 * 64 + 32] ushr 24)
        assertEquals(0, pix[0])
        assertEquals(0, pix[64 * 64 - 1])
        assertTrue(pix.count { it != 0 } > 64 * 64 / 3)
    }

    /** 実物(FILER_MESH_SAMPLES)から一覧の絵を書き出して、目で確かめる */
    @Test
    fun 実物から一覧の絵を書き出す() {
        val dir = System.getenv("FILER_MESH_SAMPLES")?.let { File(it) }?.takeIf { it.isDirectory }
        assumeTrue(dir != null)
        val out = File(dir, "thumb").apply { mkdirs() }
        for (f in dir!!.listFiles { x -> x.isFile && MeshFormats.supports(x.extension.lowercase()) }!!) {
            val mesh = f.inputStream().use { MeshFormats.parse(f.extension.lowercase(), it, f.length()) }
            val side = 320
            // 透明な所は、一覧の背景に近い色で塗って書き出す
            val px = MeshThumb.render(mesh, side).map { p ->
                val alpha = p ushr 24
                fun mix(shift: Int) = (((p shr shift) and 0xFF) * alpha + 0xF8 * (255 - alpha)) / 255
                (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
            }.toIntArray()
            CadPng.writePng(File(out, "${f.name}.png"), px, side, side)
        }
    }
}
