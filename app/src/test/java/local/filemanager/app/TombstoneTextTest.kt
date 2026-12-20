package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** OS のクラッシュ記録(protobuf)が、文字化けせずに読める文字になること。 */
class TombstoneTextTest {
    // ---- 見本を作るための protobuf の書き出し
    private class W {
        val o = ByteArrayOutputStream()
        private fun v(x: Long) { var n = x; while (true) { if (n and 0x7F.inv().toLong() == 0L) { o.write(n.toInt()); return }; o.write(((n and 0x7F) or 0x80).toInt()); n = n ushr 7 } }
        fun varint(f: Int, x: Long) = apply { v((f shl 3).toLong()); v(x) }
        fun str(f: Int, s: String) = bytes(f, s.toByteArray(Charsets.UTF_8))
        fun bytes(f: Int, b: ByteArray) = apply { v(((f shl 3) or 2).toLong()); v(b.size.toLong()); o.write(b) }
        fun msg(f: Int, w: W) = bytes(f, w.o.toByteArray())
        fun fixed64(f: Int) = apply { v(((f shl 3) or 1).toLong()); repeat(8) { o.write(0xAA) } }
        fun done() = o.toByteArray()
    }

    private fun frame(fn: String, off: Long, file: String) = W().varint(1, 0x10).varint(2, 0x7000).str(4, fn).varint(5, off).str(6, file).str(8, "ab12")

    private fun thread(id: Long, name: String, vararg frames: W): W {
        val t = W().varint(1, id).str(2, name)
        t.msg(3, W().str(1, "x0").varint(2, 0xDEAD)) // レジスタ(読み飛ばす)
        for (f in frames) t.msg(4, f)
        return t
    }

    private fun sample(): ByteArray {
        val t = W()
        t.varint(1, 1).str(2, "HONOR/PTP-AN20/HNPTP:17/HONORPTP-AN20/11DLDLD125C00E125:user/release-keys")
        t.str(4, "2026-12-16 23:58:07.891365067+0900").varint(5, 21000).varint(6, 21111).varint(7, 10300)
        t.str(8, "u:r:untrusted_app_34:s0:c72,c257,c512,c768").str(9, "local.filemanager")
        t.msg(10, W().varint(1, 6).str(2, "SIGABRT").varint(3, -1).str(4, "SI_QUEUE").varint(5, 1).varint(6, 1000).varint(7, 1500))
        t.str(14, "OutOfMemory abort")
        t.msg(15, W().str(1, "メモリを使い切りました"))
        t.varint(20, 842)
        // threads は「番号 → Thread」の対応
        t.msg(16, W().varint(1, 21111).msg(2, thread(21111, "EventAnalyzed", frame("__epoll_pwait", 8, "/apex/com.android.runtime/lib64/bionic/libc.so"), frame("android::Looper::pollOnce(int, int*, int*, void**)", 40, "/system/lib64/libutils.so"))))
        t.msg(16, W().varint(1, 21000).msg(2, thread(21000, "main", frame("art_jni_trampoline", 0, "/system/framework/arm64/boot-framework.oat"))))
        t.fixed64(99) // 知らない項目は読み飛ばす
        return t.done()
    }

    @Test
    fun 読める文字になる() {
        val s = TombstoneText.decode(sample())
        assertNotNull(s)
        s!!
        assertTrue(s, s.contains("端末: HONOR/PTP-AN20/HNPTP:17/"))
        assertTrue(s, s.contains("時刻: 2026-12-16 23:58:07.891365067+0900"))
        assertTrue(s, s.contains("local.filemanager  pid=21000 tid=21111 uid=10300  起動から 842 秒"))
        assertTrue(s, s.contains("信号: SIGABRT (SI_QUEUE)"))
        assertTrue(s, s.contains("送り元: pid=1500 uid=1000  (他のプロセスから送られた信号)"))
        assertTrue(s, s.contains("中断のメッセージ: OutOfMemory abort"))
        assertTrue(s, s.contains("原因: メモリを使い切りました"))
        assertTrue(s, s.contains("落ちたスレッド: EventAnalyzed  tid=21111"))
        assertTrue(s, s.contains("#00 __epoll_pwait+8  libc.so"))
        assertTrue(s, s.contains("#01 android::Looper::pollOnce(int, int*, int*, void**)+40  libutils.so"))
        assertTrue(s, s.contains("メインスレッド: main  tid=21000"))
        assertTrue(s, s.contains("#00 art_jni_trampoline  boot-framework.oat"))
        // レジスタの名前などは出さない・文字化けも無い
        assertFalse(s, s.contains("x0"))
        assertFalse(s, s.contains('�'))
    }

    @Test
    fun 落ちたのがメインスレッドなら1回だけ出す() {
        val t = W().str(4, "t").varint(5, 7).varint(6, 7).msg(16, W().varint(1, 7).msg(2, thread(7, "main", frame("f", 0, "/a/b.so"))))
        val s = TombstoneText.decode(t.done())!!
        assertEquals(s, 1, Regex("tid=7\n").findAll(s).count())
        assertFalse(s, s.contains("メインスレッド"))
    }

    @Test
    fun 長い呼び出しは件数を付けて切る() {
        val fr = (0 until 55).map { frame("fn$it", 0, "/x/lib.so") }.toTypedArray()
        val t = W().str(4, "t").varint(5, 9).varint(6, 9).msg(16, W().varint(1, 9).msg(2, thread(9, "main", *fr)))
        val s = TombstoneText.decode(t.done())!!
        assertTrue(s, s.contains("#39 fn39"))
        assertFalse(s, s.contains("#40 fn40"))
        assertTrue(s, s.contains("… ほか 15 件"))
    }

    @Test
    fun 壊れた記録でも落ちない() {
        val full = sample()
        // どこで切れても、例外を出さずに「読めない」(null)か、読めた分だけを返す
        for (n in 0 until full.size step 7) TombstoneText.decode(full.copyOf(n))
        assertNull(TombstoneText.decode(ByteArray(0)))
        assertNull(TombstoneText.decode(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())))
        // 長さが残りより大きい
        assertNull(TombstoneText.decode(byteArrayOf(0x12, 0x7F, 0x41)))
        val noise = ByteArray(4000) { ((it * 31 + 7) % 251).toByte() }
        TombstoneText.decode(noise)
    }

    @Test
    fun 読めないときは文字として読める並びだけ拾う() {
        val raw = byteArrayOf(0, 1, 2) + "HONOR/PTP-AN20".toByteArray() + byteArrayOf(0xFF.toByte(), 3) + "abc".toByteArray() + byteArrayOf(0) + "libc.so.6".toByteArray()
        val s = TombstoneText.printableRuns(raw)
        assertEquals("HONOR/PTP-AN20\nlibc.so.6", s)
    }
}
