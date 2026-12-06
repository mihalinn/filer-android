package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PmxTest {
    private class W(val utf16: Boolean = true, val vi: Int = 1, val ti: Int = 1, val bi: Int = 1) {
        val o = ByteArrayOutputStream()
        fun b(v: Int) = o.write(v)
        fun bytes(a: ByteArray) = o.write(a)
        fun i32(v: Int) = bytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        fun f32(v: Float) = bytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array())
        fun idx(size: Int, v: Int) = when (size) {
            1 -> b(v and 0xFF)
            2 -> bytes(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())
            else -> i32(v)
        }
        fun text(s: String) {
            val a = s.toByteArray(if (utf16) Charsets.UTF_16LE else Charsets.UTF_8)
            i32(a.size); bytes(a)
        }
        fun header(ver: Float = 2.0f) {
            bytes("PMX ".toByteArray()); f32(ver); b(8)
            b(if (utf16) 0 else 1); b(0); b(vi); b(ti); b(1); b(bi); b(1); b(1)
            text("テスト"); text("test"); text("c"); text("c")
        }
        fun vertex(x: Float, y: Float, z: Float, u: Float, v: Float, weight: Int) {
            f32(x); f32(y); f32(z); f32(0f); f32(1f); f32(0f); f32(u); f32(v)
            b(weight)
            when (weight) {
                0 -> idx(bi, 0)
                1 -> { idx(bi, 0); idx(bi, 1); f32(0.5f) }
                2, 4 -> { repeat(4) { idx(bi, 0) }; repeat(4) { f32(0.25f) } }
                3 -> { idx(bi, 0); idx(bi, 1); f32(0.5f); repeat(9) { f32(0f) } }
            }
            f32(1f)
        }
        fun material(name: String, alpha: Float, tex: Int, faces: Int, flags: Int = 0) {
            text(name); text("")
            f32(0.5f); f32(0.5f); f32(0.5f); f32(alpha)
            repeat(3) { f32(0f) }; f32(5f); repeat(3) { f32(0.1f) }
            b(flags); repeat(4) { f32(0f) }; f32(1f)
            idx(ti, tex); idx(ti, -1); b(0); b(1); b(0); text("")
            i32(faces)
        }
    }

    private fun sample(w: W = W()): ByteArray {
        w.header()
        w.i32(4)
        w.vertex(0f, 0f, 0f, 0f, 0f, 0)
        w.vertex(1f, 0f, 0f, 1f, 0f, 1)
        w.vertex(0f, 2f, 0f, 0f, 1f, 2)
        w.vertex(0f, 0f, 3f, 1f, 1f, 3)
        w.i32(6)
        for (k in intArrayOf(0, 1, 2, 1, 3, 2)) w.idx(w.vi, k)
        w.i32(2); w.text("textures\\a.png"); w.text("b.PNG")
        w.i32(2)
        w.material("m0", 1f, 0, 3, flags = 1)
        w.material("m1", 0.5f, -1, 3)
        return w.o.toByteArray()
    }

    @Test fun parsesGeometryAndMaterials() {
        val m = Pmx.parse(sample())
        assertEquals("テスト", m.name)
        assertEquals(4, m.vertexCount)
        assertEquals(2, m.triangles)
        assertEquals(listOf("textures\\a.png", "b.PNG"), m.textures)
        assertEquals(2, m.materials.size)
        assertEquals("m0", m.materials[0].name)
        assertEquals(0, m.materials[0].texture)
        assertTrue(m.materials[0].doubleSided)
        assertEquals(3, m.materials[0].indexCount)
        assertEquals(-1, m.materials[1].texture)
        assertFalse(m.materials[1].doubleSided)
        assertEquals(0.5f, m.materials[1].diffuse[3], 0f)
        assertEquals(3f, m.max[2], 0f)
        assertEquals(2f, m.max[1], 0f)
        assertEquals(1f, m.uvs[2], 0f)
        assertEquals(1, m.indices[3])
        assertEquals(1f, m.edgeScales[0], 0f)
        assertFalse(m.materials[0].edge)
        assertEquals(-1, m.materials[0].sphere)
        assertEquals(1f, m.materials[0].edgeSize, 0f)
    }

    @Test fun utf8AndWideIndices() {
        val m = Pmx.parse(sample(W(utf16 = false, vi = 2, ti = 2, bi = 4)))
        assertEquals("テスト", m.name)
        assertEquals(4, m.vertexCount)
        assertEquals(listOf("textures\\a.png", "b.PNG"), m.textures)
        assertEquals(0, m.materials[0].texture)
    }

    @Test fun textureNamesOnly() {
        assertEquals(listOf("textures\\a.png", "b.PNG"), Pmx.textureNames(sample()))
    }

    @Test fun rejectsBadInput() {
        try { Pmx.parse("PNG....".toByteArray()); fail() } catch (e: OpException) { /* ok */ }
        val bytes = sample()
        try { Pmx.parse(bytes.copyOf(bytes.size - 20)); fail() } catch (e: OpException) { /* ok */ }
        // 頂点番号が範囲の外
        val w = W()
        w.header(); w.i32(1); w.vertex(0f, 0f, 0f, 0f, 0f, 0)
        w.i32(3); w.idx(1, 0); w.idx(1, 0); w.idx(1, 5)
        w.i32(0); w.i32(0)
        try { Pmx.parse(w.o.toByteArray()); fail() } catch (e: OpException) { /* ok */ }
        // 未知の版
        val v = W(); v.header(3.0f)
        try { Pmx.parse(v.o.toByteArray()); fail() } catch (e: OpException) { /* ok */ }
    }

    @Test fun kinds() {
        assertEquals(PreviewKind.PMX, PreviewKind.of("model.PMX"))
        assertEquals(PreviewKind.CODE, PreviewKind.of("Draw.fx"))
        assertEquals(PreviewKind.CODE, PreviewKind.of("AlternativeFull.fxsub"))
        assertNotNull(PreviewKind.of("a.emd"))
        assertNotNull(Highlight.langFor("fx"))
        assertNull(PreviewKind.of("PostAlphaEye.x"))
    }

    /** 本物のモデル(環境変数 FILER_PMX にファイルの場所)。無ければ飛ばす。 */
    @Test fun realModel() {
        val path = System.getenv("FILER_PMX")
        assumeTrue(path != null && File(path).isFile)
        val f = File(path!!)
        val m = Pmx.parse(f.readBytes())
        println("PMX ${m.name}: v=${m.vertexCount} tri=${m.triangles} mats=${m.materials.size} tex=${m.textures.size}")
        assertEquals(101143, m.vertexCount)
        assertEquals(130712, m.triangles)
        assertEquals(13, m.materials.size)
        assertEquals(9, m.textures.size)
        assertEquals(m.indices.size, m.materials.sumOf { it.indexCount })
        for (mat in m.materials) assertTrue(mat.texture in -1 until m.textures.size)
        val dir = f.parentFile
        for (t in m.textures) assertTrue("画像が無い: $t", File(dir, t.replace('\\', '/')).isFile)
        for (mat in m.materials) println("  ${mat.name} tex=${mat.texture} a=${mat.diffuse[3]} faces=${mat.indexCount / 3} ds=${mat.doubleSided}")
    }
}

class MmdFxTest {
    private val emd = "[Info]\r\nVersion = 3\r\n\r\n[Effect]\r\nObj = none\r\nObj[0] = textures\\AlternativeFull\\Face.fx\r\nObj[1] = textures\\AlternativeFull\\Face.fx\r\nObj[2] = textures\\AlternativeFull\\Body.fx\r\nObj[3] = none\r\nObj[4] = ..\\..\\evil.fx\r\n"
    private val face = "//#define TEXTURE_SHADOW \"../Sdw/old.png\"\r\n#define TEXTURE_SHADOW \"../Sdw/Face_Sdw.png\"\r\n"
    private val body = "#define TEXTURE_SHADOW \"../Sdw/Body_Sdw.png\"\n"

    @Test fun fxNames() {
        val n = MmdFx.fxNames(emd)
        assertEquals(mapOf(0 to "textures/AlternativeFull/Face.fx", 1 to "textures/AlternativeFull/Face.fx", 2 to "textures/AlternativeFull/Body.fx"), n)
    }

    @Test fun shadowTextures() {
        val reads = ArrayList<String>()
        val m = MmdFx.shadowTextures(emd) { p ->
            reads.add(p)
            when (p) { "textures/AlternativeFull/Face.fx" -> face; "textures/AlternativeFull/Body.fx" -> body; else -> null }
        }
        assertEquals(mapOf(0 to "textures/Sdw/Face_Sdw.png", 1 to "textures/Sdw/Face_Sdw.png", 2 to "textures/Sdw/Body_Sdw.png"), m)
        assertEquals(2, reads.size) // 同じ fx は 1 回だけ読む
    }

    @Test fun normalizeRejectsEscape() {
        assertNull(MmdFx.normalize("../a.png"))
        assertNull(MmdFx.normalize(""))
        assertEquals("a/c.png", MmdFx.normalize("a\\b\\..\\c.png"))
    }

    /** 本物のモデル(環境変数 FILER_PMX)の、emd と fx。無ければ飛ばす。 */
    @Test fun realEmd() {
        val path = System.getenv("FILER_PMX")
        assumeTrue(path != null && File(path).isFile)
        val pmx = File(path!!)
        val emdFile = File(pmx.parentFile, pmx.nameWithoutExtension + ".emd")
        assumeTrue(emdFile.isFile)
        val m = MmdFx.shadowTextures(emdFile.readText()) { rel -> File(pmx.parentFile, rel).takeIf { it.isFile }?.readText(Charsets.ISO_8859_1) }
        println("影の画像: $m")
        assertEquals(13, m.size)
        for (rel in m.values) assertTrue("画像が無い: $rel", File(pmx.parentFile, rel).isFile)
        val model = Pmx.parse(pmx.readBytes())
        println("輪郭: " + model.materials.joinToString { "${it.name.substringAfterLast('_')}:${it.edge}/${it.edgeSize}" })
        println("スフィア: " + model.materials.filter { it.sphere >= 0 }.joinToString { "${it.name}:${it.sphere}/${it.sphereMode}" })
        assertTrue(model.materials.any { it.edge })
        assertTrue(model.materials.any { it.sphere >= 0 && it.sphereMode == 2 })
        assertEquals(model.vertexCount, model.edgeScales.size)
    }
}