package local.filemanager

import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 鎖が輪になった壊れた古い Office のファイルで、固まったりメモリを使い切ったりしないこと(総当たり試験で見つかった不具合の再現)。 */
class Ole2LoopTest {
    private fun res(name: String): ByteArray = object {}.javaClass.getResourceAsStream("/legacy/$name")!!.use { it.readBytes() }

    /** ミニ FAT の最初のセクターの FAT の値を、自分自身にする(= 鎖が輪になる)。 */
    private fun loopMiniFat(src: ByteArray): ByteArray? {
        val d = src.copyOf()
        val bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val ss = 1 shl bb.getShort(30).toInt()
        val miniStart = bb.getInt(60)
        if (miniStart < 0) return null
        val per = ss / 4
        val fatSector = bb.getInt(76 + 4 * (miniStart / per))
        if (fatSector < 0) return null
        val off = (fatSector + 1) * ss + (miniStart % per) * 4
        if (off + 4 > d.size) return null
        bb.putInt(off, miniStart)
        return d
    }

    @Test
    fun ミニFATの鎖が輪でも読み終える() {
        var tried = 0
        for (name in listOf("report.doc", "sales.xls", "plan.ppt", "notice.doc")) {
            val bad = loopMiniFat(res(name)) ?: continue
            tried++
            val t0 = System.currentTimeMillis()
            runCatching { Ole2(bad) } // 読めなくてもよい。固まらず、メモリを使い切らないこと
            assertTrue("$name: 時間がかかりすぎ", System.currentTimeMillis() - t0 < 5_000)
        }
        assertTrue("試験できる見本が無い", tried > 0)
    }

    @Test
    fun ディレクトリの鎖が輪でも読み終える() {
        val d = res("report.doc").copyOf()
        val bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val ss = 1 shl bb.getShort(30).toInt()
        val dirStart = bb.getInt(48)
        val per = ss / 4
        val fatSector = bb.getInt(76 + 4 * (dirStart / per))
        bb.putInt((fatSector + 1) * ss + (dirStart % per) * 4, dirStart)
        val t0 = System.currentTimeMillis()
        runCatching { Ole2(d) }
        assertTrue(System.currentTimeMillis() - t0 < 5_000)
    }
}
