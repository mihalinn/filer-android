package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class RcpTest {
    /** 見出し + トラック(各トラック: イベントの並び、リズム、チャンネル)から、RCP を作る。移調は bias */
    private fun rcp(tracks: List<Triple<List<IntArray>, Boolean, Int>>, bias: Int = 0): ByteArray {
        val d = ByteArray(0x586)
        "RCM-PC98V2.0(C)COME ON MUSIC\r\n".toByteArray().copyInto(d)
        d[0x1C0] = 48; d[0x1C1] = 120.toByte(); d[0x1C2] = 4; d[0x1C3] = 4; d[0x1C5] = bias.toByte(); d[0x1E6] = tracks.size.toByte()
        val o = java.io.ByteArrayOutputStream()
        o.write(d)
        for ((ev, rhythm, ch) in tracks) {
            val size = 44 + ev.size * 4
            val h = ByteArray(44)
            h[0] = (size and 0xFF).toByte(); h[1] = (size shr 8).toByte(); h[3] = if (rhythm) 0x80.toByte() else 0; h[4] = ch.toByte()
            o.write(h)
            for (e in ev) for (b in e) o.write(b)
        }
        return o.toByteArray()
    }

    private class Played(val tick: Long, val ch: Int, val key: Int, val vel: Int)

    private fun vlq(d: ByteArray, p0: Int): Pair<Long, Int> {
        var p = p0; var v = 0L
        while (true) { val b = d[p++].toInt() and 0xFF; v = (v shl 7) or (b and 0x7F).toLong(); if (b < 0x80) return v to p }
    }

    /** SMF の各トラックから、鳴らし始める音(時刻・チャンネル・高さ・強さ)を取り出す */
    private fun notesOf(smf: ByteArray): List<List<Played>> {
        assertEquals("MThd", String(smf, 0, 4))
        val n = ((smf[10].toInt() and 0xFF) shl 8) or (smf[11].toInt() and 0xFF)
        var p = 14
        val res = ArrayList<List<Played>>()
        repeat(n) {
            assertEquals("MTrk", String(smf, p, 4))
            val len = ((smf[p + 4].toInt() and 0xFF) shl 24) or ((smf[p + 5].toInt() and 0xFF) shl 16) or ((smf[p + 6].toInt() and 0xFF) shl 8) or (smf[p + 7].toInt() and 0xFF)
            var q = p + 8; val end = q + len; var t = 0L; val list = ArrayList<Played>()
            while (q < end) {
                val (dt, q1) = vlq(smf, q); t += dt; q = q1
                val b = smf[q].toInt() and 0xFF
                if (b == 0xFF) { val (l, q2) = vlq(smf, q + 2); q = q2 + l.toInt() }
                else if (b == 0xF0) { val (l, q2) = vlq(smf, q + 1); q = q2 + l.toInt() }
                else {
                    val two = (b and 0xF0) != 0xC0 && (b and 0xF0) != 0xD0
                    if ((b and 0xF0) == 0x90 && (smf[q + 2].toInt() and 0xFF) > 0) list.add(Played(t, b and 0xF, smf[q + 1].toInt() and 0xFF, smf[q + 2].toInt() and 0xFF))
                    q += if (two) 3 else 2
                }
            }
            res.add(list); p = end
        }
        return res
    }

    private fun note(key: Int, step: Int, gate: Int, vel: Int = 100) = intArrayOf(key, step, gate, vel)
    private val measureEnd = intArrayOf(0xFD, 0xFD, 0xFD, 0xFD)
    private val trackEnd = intArrayOf(0xFE, 0xFE, 0xFE, 0xFE)
    private fun sameMeasure(eventIndex: Int, no: Int = 0) = intArrayOf(0xFC, no, (44 + eventIndex * 4) and 0xFF, (44 + eventIndex * 4) shr 8)

    @Test
    fun 音の時刻と高さと強さが出る() {
        val smf = Rcp.toSmf(rcp(listOf(Triple(listOf(intArrayOf(0xE6, 0, 3, 0), note(60, 48, 24, 90), note(64, 48, 24, 80), trackEnd), false, 0))))
        val ns = notesOf(smf)[1]
        assertEquals(listOf(0L to 60, 48L to 64), ns.map { it.tick to it.key })
        assertEquals(listOf(2, 2), ns.map { it.ch }) // E6 の 3 は、3 番目のチャンネル(番号は 2)
        assertEquals(listOf(90, 80), ns.map { it.vel })
    }

    @Test
    fun 長さか強さが0の音は休み() {
        val ns = notesOf(Rcp.toSmf(rcp(listOf(Triple(listOf(note(60, 48, 0), note(62, 48, 24, 0), note(64, 48, 24), trackEnd), false, 0)))))[1]
        assertEquals(listOf(96L to 64), ns.map { it.tick to it.key })
    }

    @Test
    fun 同じ小節の指示は_その小節をもう一度鳴らす() {
        // 小節 0(音 1 つ + 小節の終わり)を、「同じ小節」で 2 回呼ぶ。続く 1 小節は呼ばれた先に含まれない
        val ev = listOf(note(60, 48, 48), measureEnd, sameMeasure(0), sameMeasure(0), note(72, 48, 48), measureEnd, trackEnd)
        val ns = notesOf(Rcp.toSmf(rcp(listOf(Triple(ev, false, 0)))))[1]
        assertEquals(listOf(0L to 60, 48L to 60, 96L to 60, 144L to 72), ns.map { it.tick to it.key })
    }

    @Test
    fun 呼ばれた小節は_次の同じ小節の手前で終わる() {
        // イベント 0〜1 が 1 小節(終わりの印なし)。そのあと「同じ小節」が続く。イベント 1 を呼んでも、続く「同じ小節」までは読まない
        val ev = listOf(note(60, 24, 24), note(62, 24, 24), sameMeasure(0), trackEnd)
        val ns = notesOf(Rcp.toSmf(rcp(listOf(Triple(ev, false, 0)))))[1]
        assertEquals(listOf(0L to 60, 24L to 62, 48L to 60, 72L to 62), ns.map { it.tick to it.key })
    }

    @Test
    fun 同じ小節がお互いを呼び合っても止まる() {
        val ev = listOf(sameMeasure(1), sameMeasure(0), note(60, 48, 48), trackEnd)
        Rcp.toSmf(rcp(listOf(Triple(ev, false, 0)))) // 終わること(落ちない・固まらない)
    }

    @Test
    fun 鳴っている最中の同じ高さの音は_つなぐ() {
        // 60 を 0 から 48 まで鳴らす最中の 24 に、また 60(長さ 48)。つないで 1 回だけ鳴らし、72 で終わる
        val smf = Rcp.toSmf(rcp(listOf(Triple(listOf(note(60, 24, 48), note(60, 24, 48), trackEnd), false, 0))))
        assertEquals(listOf(0L), notesOf(smf)[1].map { it.tick })
        // ちょうど終わる時刻に同じ高さが来たら、鳴らし直す
        val smf2 = Rcp.toSmf(rcp(listOf(Triple(listOf(note(60, 24, 24), note(60, 24, 24), trackEnd), false, 0))))
        assertEquals(listOf(0L, 24L), notesOf(smf2)[1].map { it.tick })
    }

    @Test
    fun 曲全体の移調は_リズムのトラックには掛けない() {
        val tr = listOf(note(60, 48, 24), trackEnd)
        val ns = notesOf(Rcp.toSmf(rcp(listOf(Triple(tr, false, 0), Triple(tr, true, 9)), bias = -2)))
        assertEquals(58, ns[1][0].key)
        assertEquals(60, ns[2][0].key)
    }

    @Test
    fun RCPでないものは分かりやすく断る() {
        try { Rcp.toSmf(ByteArray(2000)); fail() } catch (e: OpException) { assertTrue(e.message!!.isNotEmpty()) }
        try { Rcp.toSmf(ByteArray(0)); fail() } catch (e: OpException) { assertTrue(e.message!!.isNotEmpty()) }
    }

    @Test
    fun 壊れた入力で落ちない() {
        val base = rcp(listOf(Triple(listOf(note(60, 48, 24), sameMeasure(0), trackEnd), false, 0)))
        val rnd = java.util.Random(7)
        repeat(300) {
            val d = base.copyOf()
            repeat(1 + rnd.nextInt(8)) { d[0x180 + rnd.nextInt(d.size - 0x180)] = rnd.nextInt(256).toByte() }
            val cut = if (rnd.nextBoolean()) d else d.copyOf(0x586 + rnd.nextInt(d.size - 0x586))
            try { Rcp.toSmf(cut) } catch (e: OpException) { /* 断るのは良い */ }
        }
    }

    private fun division(smf: ByteArray) = ((smf[12].toInt() and 0xFF) shl 8) or (smf[13].toInt() and 0xFF)

    /**
     * 実ファイル(FILER_RCP_SAMPLES の中の .rcp と、同じ曲を .mid に書き出したもの)と、鳴らす音がそろうこと。
     * 書き出した .mid は、トラックのまとめ方や時間の細かさ(分割数)が違うことがあるので、全部の音を、
     * 時刻を 1 拍あたりの細かさでそろえて、(時刻・チャンネル・高さ・強さ)の集まりとして比べる。
     */
    @Test
    fun 実ファイルは_レコンポーザー自身が書き出したMIDIと音がそろう() {
        val dir = System.getenv("FILER_RCP_SAMPLES")
        assumeTrue("FILER_RCP_SAMPLES が無い", dir != null)
        val rcps = File(dir).listFiles { f -> f.name.endsWith(".rcp") && File(dir, f.nameWithoutExtension + ".mid").isFile }.orEmpty()
        assertTrue("見本が無い", rcps.isNotEmpty())
        for (f in rcps) {
            val smf = Rcp.toSmf(f.readBytes())
            val refBytes = File(dir, f.nameWithoutExtension + ".mid").readBytes()
            fun all(b: ByteArray, div: Int) = notesOf(b).flatten()
                .map { listOf(Math.round(it.tick * 48.0 / div), it.ch.toLong(), it.key.toLong(), it.vel.toLong()) }
                .groupingBy { it }.eachCount()
            val mine = all(smf, division(smf))
            val ref = all(refBytes, division(refBytes))
            assertTrue("${f.name} に音が無い", mine.isNotEmpty())
            assertEquals("${f.name} の音", ref, mine)
        }
    }
}
