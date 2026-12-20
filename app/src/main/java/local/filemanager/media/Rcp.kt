package local.filemanager

import java.io.ByteArrayOutputStream

/**
 * RCP(レコンポーザーの曲データ。拡張子 .rcp、先頭が「RCM-PC98V2.0」)を、標準 MIDI(SMF)に直す。
 * 直した MIDI は、ほかの MIDI と同じ端末の音源(MediaPlayer)で鳴らす。
 *
 * 作りは、同じ曲の .mid(レコンポーザー自身が書き出したもの)と、音の高さ・長さ・強さ・時刻・音色・ボリュームなどがそろうことを
 * 確かめながら決めた。分かっている決まり:
 *  ・ヘッダー 0x586 バイトのあと、トラックが並ぶ。トラックは 44 バイトの見出し(大きさ・番号・リズム・チャンネル・移調・モード・名前)と、
 *    4 バイトずつのイベント [状態, 次までの時間, 値1, 値2]。
 *  ・状態が 0x80 未満は音(状態=高さ、値1=長さ、値2=強さ。長さか強さが 0 なら休み)。0xE6 チャンネル、0xE7 テンポ、0xEB コントロール、
 *    0xEC 音色、0xEE ピッチベンド、0xEA/0xED アフタータッチ、0x90〜0x97 ユーザーのエクスクルーシブ。
 *  ・0xFD は小節の終わり、0xFE はトラックの終わり、0xFC は「同じ小節」(値1・値2 が、その小節の置き場所)。
 *    0xFC だけで 1 小節になる(続きの 0xFD は無い)。
 *  ・鳴っている最中に同じ高さの音が来たら、鳴らし直さずにつなぐ(タイ)。
 *  ・曲全体の移調(ヘッダー)は、リズムのトラックには掛けない。
 * 分からないもの(ループ・テンポのなめらかな変化・メーカー独自の命令)は、飛ばして時間だけ進める。
 */
object Rcp {
    private const val HEADER = 0x586
    private const val TRACK_HEADER = 44
    private const val MAX_FILE = 4 * 1024 * 1024
    /** 「同じ小節」の展開で、イベントが増えすぎるのを防ぐ上限 */
    private const val MAX_STEPS = 3_000_000
    private const val MAX_DEPTH = 16

    fun isRcp(d: ByteArray): Boolean =
        d.size > HEADER && String(d, 0, 12, Charsets.ISO_8859_1) == "RCM-PC98V2.0"

    private class Ev(val tick: Long, val order: Int, val bytes: ByteArray)

    private class Note(val start: Long, var end: Long, val ch: Int, val key: Int, val vel: Int)

    private fun u8(d: ByteArray, i: Int) = d[i].toInt() and 0xFF

    private fun u16(d: ByteArray, i: Int) = u8(d, i) or (u8(d, i + 1) shl 8)

    /** 曲名(ヘッダーの 64 バイト)。Shift_JIS。 */
    fun title(d: ByteArray): String {
        if (d.size < 0x60) return ""
        var n = 0
        while (n < 64 && d[0x20 + n].toInt() != 0) n++
        return String(d, 0x20, n, charset("Shift_JIS")).trim()
    }

    /** 標準 MIDI にして返す。RCP として読めなければ OpException。 */
    fun toSmf(d: ByteArray): ByteArray {
        if (d.size > MAX_FILE || !isRcp(d)) throw OpException(Txt(R.string.rcp_001))
        val timebase = (u8(d, 0x1C0) or (u8(d, 0x1E7) shl 8)).let { if (it in 24..960) it else 48 }
        val baseTempo = u8(d, 0x1C1).let { if (it in 1..255) it else 120 }
        val beatNum = u8(d, 0x1C2).let { if (it in 1..32) it else 4 }
        val beatDen = u8(d, 0x1C3).let { if (it in intArrayOf(1, 2, 4, 8, 16, 32)) it else 4 }
        val bias = d[0x1C5].toInt() // 曲全体の移調(符号つき)
        val trackCount = u8(d, 0x1E6).let { if (it in 1..36) it else 18 }

        // ユーザーのエクスクルーシブ(0x90〜0x97 で送る。F7 が出るまでが中身。空なら送らない)
        val userSysex = Array(8) { n ->
            val o = 0x406 + n * 48 + 24
            val body = ByteArrayOutputStream()
            var i = 0
            while (i < 24 && u8(d, o + i) != 0xF7) { body.write(u8(d, o + i)); i++ }
            val b = body.toByteArray()
            val start = if (b.isNotEmpty() && u8(b, 0) == 0xF0) 1 else 0
            val data = b.copyOfRange(start, b.size)
            if (data.isEmpty() || data.any { u8(it) >= 0x80 }) null else data
        }

        val tempoEvents = ArrayList<Ev>()
        val outTracks = ArrayList<ByteArray>()
        var p = HEADER
        var steps = 0
        for (ti in 0 until trackCount) {
            if (p + TRACK_HEADER > d.size) break
            val size = u16(d, p)
            if (size < TRACK_HEADER || p + size > d.size) break
            val head = p
            val rhythm = u8(d, head + 3) and 0x80 != 0
            val ch0 = u8(d, head + 4).let { if (it < 16) it else 0 }
            val keyField = u8(d, head + 5)
            val muted = u8(d, head + 7) and 1 != 0
            val comment = d.copyOfRange(head + 8, head + TRACK_HEADER).let { b ->
                var n = b.size
                while (n > 0 && (b[n - 1].toInt() == 0 || b[n - 1].toInt() == 0x20)) n--
                b.copyOf(n)
            }
            val ne = (size - TRACK_HEADER) / 4
            val ev = d.copyOfRange(head + TRACK_HEADER, head + TRACK_HEADER + ne * 4)
            p += size
            if (muted) {
                outTracks.add(trackBytes(comment, emptyList()))
                continue
            }
            // 移調: リズムのトラックには掛けない。トラックごとの移調(7 ビットの符号つき)と、曲全体の移調を足す
            val shift = if (rhythm || keyField and 0x80 != 0) 0 else {
                val k = keyField and 0x7F
                (if (k < 0x40) k else k - 0x80) + bias
            }

            val notes = ArrayList<Note>()
            val others = ArrayList<Ev>()
            var tick = 0L
            var ch = ch0
            fun ch3(status: Int, a: Int, b: Int, two: Boolean) =
                if (two) byteArrayOf((status or ch).toByte(), a.toByte(), b.toByte()) else byteArrayOf((status or ch).toByte(), a.toByte())

            /** 小節 [from, …) を 1 つ鳴らす。FD(小節の終わり)で戻る。FE なら true(曲の終わり) */
            fun play(from: Int, depth: Int): Boolean {
                var i = from
                while (i < ne) {
                    if (++steps > MAX_STEPS) throw OpException(Txt(R.string.rcp_002))
                    val s = u8(ev, i * 4)
                    val st = u8(ev, i * 4 + 1)
                    val a = u8(ev, i * 4 + 2)
                    val b = u8(ev, i * 4 + 3)
                    when {
                        s < 0x80 -> {
                            if (a > 0 && b > 0) {
                                val key = s + shift
                                if (key in 0..127) notes.add(Note(tick, tick + a, ch, key, minOf(b, 127)))
                            }
                            tick += st
                        }
                        s == 0xFD -> if (depth > 0) return false
                        s == 0xFE -> return true
                        s == 0xFC -> {
                            // 呼ばれた小節は、次の「同じ小節」の手前で終わる(呼ばれた先の先頭が「同じ小節」なら、それだけで 1 小節)
                            if (depth > 0 && i != from) return false
                            if (depth < MAX_DEPTH) {
                                val j = ((a or (b shl 8)) - TRACK_HEADER) / 4
                                if (j in 0 until ne && j != i && play(j, depth + 1)) return true
                            }
                            // 「同じ小節」だけで 1 小節。呼ばれた先で、これの続きは読まない
                            if (depth > 0) return false
                        }
                        else -> {
                            when (s) {
                                0xE6 -> if (a in 1..16) ch = a - 1
                                0xE7 -> {
                                    val bpm = baseTempo * a / 64.0
                                    if (bpm >= 1.0) tempoEvents.add(Ev(tick, 0, tempoMeta(bpm)))
                                }
                                0xEB -> others.add(Ev(tick, 2, ch3(0xB0, a and 0x7F, b and 0x7F, true)))
                                0xEC -> others.add(Ev(tick, 2, ch3(0xC0, a and 0x7F, 0, false)))
                                0xEE -> others.add(Ev(tick, 2, ch3(0xE0, a and 0x7F, b and 0x7F, true)))
                                0xEA -> others.add(Ev(tick, 2, ch3(0xD0, a and 0x7F, 0, false)))
                                0xED -> others.add(Ev(tick, 2, ch3(0xA0, a and 0x7F, b and 0x7F, true)))
                                in 0x90..0x97 -> userSysex[s - 0x90]?.let { data ->
                                    others.add(Ev(tick, 2, byteArrayOf(0xF0.toByte()) + data + byteArrayOf(0xF7.toByte())))
                                }
                            }
                            tick += st
                        }
                    }
                    i++
                }
                return false
            }
            play(0, 0)

            // 同じ高さの音が鳴っている最中に、同じ高さの音が来たら、つなぐ
            val open = HashMap<Int, Note>()
            val joined = ArrayList<Note>()
            for (n in notes.sortedBy { it.start }) {
                val k = n.ch * 128 + n.key
                val o = open[k]
                if (o != null && n.start < o.end) {
                    o.end = n.end
                } else {
                    open[k] = n
                    joined.add(n)
                }
            }
            val all = ArrayList<Ev>(others)
            for (n in joined) {
                all.add(Ev(n.start, 3, byteArrayOf((0x90 or n.ch).toByte(), n.key.toByte(), n.vel.toByte())))
                all.add(Ev(n.end, 1, byteArrayOf((0x80 or n.ch).toByte(), n.key.toByte(), 0)))
            }
            outTracks.add(trackBytes(comment, all))
        }
        if (outTracks.isEmpty()) throw OpException(Txt(R.string.rcp_001))

        // 先頭の 1 本は、曲名・拍子・テンポ
        val conductor = ArrayList<Ev>()
        conductor.add(Ev(0, 0, metaBytes(0x03, title(d).toByteArray(charset("Shift_JIS")))))
        conductor.add(Ev(0, 0, tempoMeta(baseTempo.toDouble())))
        var denLog = 0
        while ((1 shl denLog) < beatDen) denLog++
        conductor.add(Ev(0, 0, metaBytes(0x58, byteArrayOf(beatNum.toByte(), denLog.toByte(), 24, 8))))
        conductor.addAll(tempoEvents)
        val out = ByteArrayOutputStream()
        out.write("MThd".toByteArray(Charsets.ISO_8859_1))
        out.write(byteArrayOf(0, 0, 0, 6, 0, 1, ((outTracks.size + 1) shr 8).toByte(), (outTracks.size + 1).toByte(), (timebase shr 8).toByte(), timebase.toByte()))
        out.write(chunk(events(conductor)))
        for (t in outTracks) out.write(t)
        return out.toByteArray()
    }

    private fun u8(b: Byte) = b.toInt() and 0xFF

    private fun tempoMeta(bpm: Double): ByteArray {
        val us = (60_000_000.0 / bpm).toLong().coerceIn(1, 0xFFFFFF)
        return metaBytes(0x51, byteArrayOf((us shr 16).toByte(), (us shr 8).toByte(), us.toByte()))
    }

    private fun metaBytes(type: Int, data: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(0xFF)
        o.write(type)
        vlq(o, data.size.toLong())
        o.write(data)
        return o.toByteArray()
    }

    private fun vlq(o: ByteArrayOutputStream, v: Long) {
        var x = v
        val parts = ArrayList<Int>()
        parts.add((x and 0x7F).toInt())
        x = x shr 7
        while (x > 0) { parts.add(((x and 0x7F) or 0x80).toInt()); x = x shr 7 }
        for (i in parts.indices.reversed()) o.write(parts[i])
    }

    /** 時刻の順(同じ時刻なら、テンポ→音の終わり→コントロール→音の始まり)に、MIDI のイベント列にする。 */
    private fun events(list: List<Ev>): ByteArray {
        val o = ByteArrayOutputStream()
        var last = 0L
        for (e in list.withIndex().sortedWith(compareBy({ it.value.tick }, { it.value.order }, { it.index })).map { it.value }) {
            vlq(o, e.tick - last)
            last = e.tick
            o.write(e.bytes)
        }
        vlq(o, 0)
        o.write(byteArrayOf(0xFF.toByte(), 0x2F, 0))
        return o.toByteArray()
    }

    private fun chunk(body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        o.write("MTrk".toByteArray(Charsets.ISO_8859_1))
        val n = body.size
        o.write(byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte()))
        o.write(body)
        return o.toByteArray()
    }

    private fun trackBytes(name: ByteArray, list: List<Ev>): ByteArray {
        val all = ArrayList<Ev>()
        if (name.isNotEmpty()) all.add(Ev(0, 0, metaBytes(0x03, name)))
        all.addAll(list)
        return chunk(events(all))
    }
}
