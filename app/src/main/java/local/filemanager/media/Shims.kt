package local.filemanager

import java.io.IOException

/** 再生エンジンが直接は読めない形式を、読める形に「見せかけて」渡すための部品。Android に依存しない。 */
interface ShimReader {
    /** 読めたバイト数。終わりなら -1。 */
    fun read(out: ByteArray, off: Int, len: Int): Int
}

interface Shim {
    /** 見せかけの形でのファイルの大きさ */
    val size: Long
    fun reader(start: Long, length: Long): ShimReader
}

object Shims {
    private val bdavExt = setOf("m2ts", "mts")
    private val tsExt = setOf("ts")
    private val aiffExt = setOf("aif", "aiff", "aifc")
    private val cafExt = setOf("caf")

    /** 変換が要りそうな名前か(開いて中を見る前の、名前だけでの判断)。 */
    fun needed(name: String): Boolean = FileOps.extensionOf(name).let { it in bdavExt || it in tsExt || it in aiffExt || it in cafExt }

    fun detect(name: String, src: RandomSource): Shim? = when (FileOps.extensionOf(name)) {
        // 録画の TS は、時刻(PCR)の間隔が長いと再生エンジンが長さを読めず、シークもできなくなる。読む範囲を整えて渡す(TsWindow)
        in bdavExt -> (Bdav.detect(src) ?: PlainTs.detect(src))?.let { TsWindow.wrap("$name|${it.size}", it) }
        in tsExt -> PlainTs.detect(src)?.let { TsWindow.wrap("$name|${it.size}", it) }
        in aiffExt -> AiffWav.detect(src)
        in cafExt -> Caf.detect(src)
        else -> null
    }

    internal fun readFully(src: RandomSource, pos: Long, out: ByteArray, len: Int): Int {
        var got = 0
        while (got < len) {
            val n = src.readAt(pos + got, out, got, len - got)
            if (n <= 0) break
            got += n
        }
        return got
    }
}

/**
 * BDAV 形式(.m2ts / .mts)は、188 バイトの TS パケットの前に 4 バイトの時刻がついた 192 バイト単位。
 * 再生エンジンは 188 バイトの普通の TS しか読めないので、4 バイトを取り除いて見せる。
 */
class Bdav private constructor(private val src: RandomSource) : Shim {
    override val size: Long = (src.size / 192) * 188

    override fun reader(start: Long, length: Long): ShimReader = object : ShimReader {
        private var pos = start
        private var remaining = minOf(length, size - start).coerceAtLeast(0L)
        private val tmp = ByteArray(PACKETS * 192)
        private val out = ByteArray(PACKETS * 188)
        private var oPos = 0
        private var oLen = 0

        private fun fill(): Boolean {
            if (remaining <= 0) return false
            val k = pos / 188
            val off = (pos % 188).toInt()
            val want = minOf(tmp.size.toLong(), src.size - k * 192).toInt()
            if (want < 192) return false
            val got = Shims.readFully(src, k * 192, tmp, want)
            val packets = got / 192
            if (packets == 0) throw IOException(Txt(R.string.shims_001))
            for (i in 0 until packets) System.arraycopy(tmp, i * 192 + 4, out, i * 188, 188)
            oPos = off
            oLen = packets * 188
            return oPos < oLen
        }

        override fun read(out2: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (remaining <= 0) return -1
            if (oPos >= oLen && !fill()) return -1
            val n = minOf(len.toLong(), (oLen - oPos).toLong(), remaining).toInt()
            System.arraycopy(out, oPos, out2, off, n)
            oPos += n
            pos += n
            remaining -= n
            return n
        }
    }

    companion object {
        private const val PACKETS = 2048

        /** 先頭の 3 パケットを見て、BDAV(4 バイト目から 192 バイトおきに 0x47)か判断する。普通の TS(0 バイト目から 188 バイトおき)は対象外。 */
        fun detect(src: RandomSource): Bdav? {
            if (src.size < 192 * 3) return null
            val b = ByteArray(192 * 2 + 5)
            if (Shims.readFully(src, 0, b, b.size) < b.size) return null
            val bdav = b[4] == 0x47.toByte() && b[196] == 0x47.toByte() && b[388] == 0x47.toByte()
            val plain = b[0] == 0x47.toByte() && b[188] == 0x47.toByte()
            return if (bdav && !plain) Bdav(src) else null
        }
    }
}

/** 188 バイト単位の普通の TS(そのまま読める)。端の半端な分は切り捨てる。 */
class PlainTs private constructor(private val src: RandomSource) : Shim {
    override val size: Long = src.size / 188 * 188

    override fun reader(start: Long, length: Long): ShimReader = ChunkedReader(src, start, minOf(length, size - start).coerceAtLeast(0L))

    companion object {
        /** 先頭から 188 バイトおきに 0x47 が 3 つ続けば TS とみなす。 */
        fun detect(src: RandomSource): PlainTs? {
            if (src.size < 188 * 3) return null
            val b = ByteArray(188 * 2 + 1)
            if (Shims.readFully(src, 0, b, b.size) < b.size) return null
            return if (b[0] == 0x47.toByte() && b[188] == 0x47.toByte() && b[376] == 0x47.toByte()) PlainTs(src) else null
        }
    }
}

/**
 * 再生エンジン(media3)は、TS の長さを「先頭と末尾それぞれ 600 パケット(約 110KB)の中の PCR(時刻)」から求める。
 * 高いビットレートの放送録画は PCR の間隔が 150KB 以上あり、末尾にひとつも入らないことがある。
 * すると長さが分からず、シークも 10 秒送りもできない。そこで、最後の PCR の直後までを「ファイルの終わり」として見せる
 * (失うのは最後の 0.1 秒ほど)。先頭も同じで、最初の PCR が遠いときは手前を読み飛ばす。
 * 判断に使う PCR の PID は、PAT → PMT をたどって求める。分からなければ何もしない。
 */
class TsWindow private constructor(private val base: Shim, private val startPkt: Long, private val endPkt: Long) : Shim {
    override val size: Long = (endPkt - startPkt) * PKT

    override fun reader(start: Long, length: Long): ShimReader =
        base.reader(startPkt * PKT + start, minOf(length, size - start).coerceAtLeast(0L))

    companion object {
        private const val PKT = 188

        /** 再生エンジンが見る範囲(600 パケット = 112,800 バイト)に収めたい距離。余裕を見て短くしておく。 */
        const val SAFE_BYTES = 100_000

        private const val HEAD_PACKETS = 5000
        private const val TAIL_PACKETS = 22000

        /** 名前と大きさ → [始まりのパケット番号, 終わりのパケット番号(含まない)]。一度調べたら覚えておく(シークのたびに開き直すため)。 */
        private val cache = object : LinkedHashMap<String, LongArray>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LongArray>?): Boolean = size > 32
        }

        fun wrap(key: String, base: Shim): Shim {
            val r = synchronized(cache) { cache[key] } ?: runCatching { compute(base) }.getOrDefault(longArrayOf(0, base.size / PKT))
                .also { synchronized(cache) { cache[key] = it } }
            return if (r[0] == 0L && r[1] == base.size / PKT) base else TsWindow(base, r[0], r[1])
        }

        private fun Shim.readRange(pos: Long, len: Int): ByteArray {
            val out = ByteArray(len)
            val r = reader(pos, len.toLong())
            var got = 0
            while (got < len) {
                val n = r.read(out, got, len - got)
                if (n <= 0) break
                got += n
            }
            return if (got == len) out else out.copyOf(got)
        }

        private fun pid(d: ByteArray, o: Int) = ((d[o + 1].toInt() and 0x1F) shl 8) or (d[o + 2].toInt() and 0xFF)

        private fun hasPcr(d: ByteArray, o: Int): Boolean {
            val afc = (d[o + 3].toInt() shr 4) and 3
            return afc and 2 != 0 && (d[o + 4].toInt() and 0xFF) >= 7 && (d[o + 5].toInt() and 0x10) != 0
        }

        /** パケットの中身(ペイロード)の始まり。無ければ -1。 */
        private fun payload(d: ByteArray, o: Int): Int {
            val afc = (d[o + 3].toInt() shr 4) and 3
            if (afc and 1 == 0) return -1
            val p = if (afc and 2 != 0) o + 5 + (d[o + 4].toInt() and 0xFF) else o + 4
            return if (p < o + PKT) p else -1
        }

        /** 先頭付近の PAT → PMT から、PCR を運ぶ PID を求める。 */
        private fun findPcrPid(d: ByteArray, n: Int): Int {
            var pmtPid = -1
            for (k in 0 until n) {
                val o = k * PKT
                if (d[o].toInt() != 0x47) return -1
                val usable = d[o + 1].toInt() and 0x40 != 0
                if (!usable) continue
                val id = pid(d, o)
                val p = payload(d, o)
                if (p < 0 || p >= o + PKT) continue
                val s = p + 1 + (d[p].toInt() and 0xFF)
                if (s + 12 > o + PKT) continue
                if (id == 0 && pmtPid < 0) {
                    if (d[s].toInt() != 0) continue
                    val end = minOf(s + 3 + (((d[s + 1].toInt() and 0x0F) shl 8) or (d[s + 2].toInt() and 0xFF)) - 4, o + PKT - 3)
                    var i = s + 8
                    while (i + 4 <= end) {
                        val prog = ((d[i].toInt() and 0xFF) shl 8) or (d[i + 1].toInt() and 0xFF)
                        if (prog != 0) { pmtPid = ((d[i + 2].toInt() and 0x1F) shl 8) or (d[i + 3].toInt() and 0xFF); break }
                        i += 4
                    }
                } else if (pmtPid >= 0 && id == pmtPid && d[s].toInt() == 2) {
                    return ((d[s + 8].toInt() and 0x1F) shl 8) or (d[s + 9].toInt() and 0xFF)
                }
            }
            return -1
        }

        internal fun compute(base: Shim): LongArray {
            val total = base.size / PKT
            val whole = longArrayOf(0, total)
            if (total < 2000) return whole
            val headN = minOf(total, HEAD_PACKETS.toLong()).toInt()
            val head = base.readRange(0, headN * PKT)
            if (head.size < headN * PKT) return whole
            val pcrPid = findPcrPid(head, headN)
            if (pcrPid < 0) return whole
            var first = -1L
            for (k in 0 until headN) {
                val o = k * PKT
                if (pid(head, o) == pcrPid && hasPcr(head, o)) { first = k.toLong(); break }
            }
            val tailN = minOf(total, TAIL_PACKETS.toLong()).toInt()
            val tailFrom = total - tailN
            val tail = base.readRange(tailFrom * PKT, tailN * PKT)
            if (tail.size < tailN * PKT) return whole
            var last = -1L
            for (k in tailN - 1 downTo 0) {
                val o = k * PKT
                if (tail[o].toInt() != 0x47) return whole
                if (pid(tail, o) == pcrPid && hasPcr(tail, o)) { last = tailFrom + k; break }
            }
            var start = 0L
            var end = total
            if (first >= 0 && first * PKT > SAFE_BYTES) start = maxOf(0L, first - 4)
            if (last >= 0 && (total - (last + 1)) * PKT > SAFE_BYTES) end = last + 1
            if (end - start < 1000 || (first >= 0 && last >= 0 && last <= first)) return whole
            return longArrayOf(start, end)
        }
    }
}

/**
 * AIFF(Mac の音声)は、数を「上の桁から」並べる(ビッグエンディアン)形で、再生エンジンが読めない。
 * 中身(PCM)の並びを入れ替えて、WAV のように見せる。AIFC の 'sowt'(並びが逆)も読む。圧縮されたものは対象外。
 */
class AiffWav private constructor(
    private val src: RandomSource,
    private val channels: Int,
    private val bits: Int,
    private val rate: Int,
    private val dataStart: Long,
    private val dataLen: Long,
    private val bigEndian: Boolean,
    private val float: Boolean = false,
) : Shim {
    private val bps = bits / 8
    private val header: ByteArray = ByteArray(44).also { h ->
        fun put(o: Int, s: String) = s.forEachIndexed { i, c -> h[o + i] = c.code.toByte() }
        fun le32(o: Int, v: Long) { for (i in 0 until 4) h[o + i] = (v shr (8 * i)).toByte() }
        fun le16(o: Int, v: Int) { h[o] = v.toByte(); h[o + 1] = (v shr 8).toByte() }
        put(0, "RIFF"); le32(4, 36 + dataLen); put(8, "WAVE"); put(12, "fmt "); le32(16, 16)
        le16(20, if (float) 3 else 1); le16(22, channels); le32(24, rate.toLong()); le32(28, rate.toLong() * channels * bps)
        le16(32, channels * bps); le16(34, bits); put(36, "data"); le32(40, dataLen)
    }
    override val size: Long = 44 + dataLen

    override fun reader(start: Long, length: Long): ShimReader = object : ShimReader {
        private var pos = start
        private var remaining = minOf(length, size - start).coerceAtLeast(0L)
        private val buf = ByteArray(256 * 1024 / 12 * 12)
        private var bPos = 0
        private var bLen = 0

        private fun fill(): Boolean {
            if (remaining <= 0) return false
            if (pos < 44) {
                val n = minOf(44 - pos, remaining).toInt()
                System.arraycopy(header, pos.toInt(), buf, 0, n)
                bPos = 0
                bLen = n
            } else {
                val p = pos - 44
                val a = p - p % bps
                val need = minOf(buf.size.toLong(), dataLen - a).toInt()
                if (need <= 0) return false
                val got = Shims.readFully(src, dataStart + a, buf, need)
                if (got <= 0) throw IOException(Txt(R.string.shims_002))
                val usable = got - got % bps
                convert(buf, usable)
                bPos = (p - a).toInt()
                bLen = minOf(usable.toLong(), bPos + remaining).toInt()
                if (bPos >= bLen) return false
            }
            val n = bLen - bPos
            pos += n
            remaining -= n
            return true
        }

        override fun read(out: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (bPos >= bLen && !fill()) return -1
            val n = minOf(len, bLen - bPos)
            System.arraycopy(buf, bPos, out, off, n)
            bPos += n
            return n
        }
    }

    /** 上の桁から並んだ数を、下の桁から並んだ数(WAV)にする。8 ビットは、符号つき → 符号なし。 */
    private fun convert(b: ByteArray, n: Int) {
        when (bps) {
            1 -> for (i in 0 until n) b[i] = (b[i].toInt() xor 0x80).toByte()
            2 -> if (bigEndian) { var i = 0; while (i + 1 < n) { val t = b[i]; b[i] = b[i + 1]; b[i + 1] = t; i += 2 } }
            3 -> if (bigEndian) { var i = 0; while (i + 2 < n) { val t = b[i]; b[i] = b[i + 2]; b[i + 2] = t; i += 3 } }
            4 -> if (bigEndian) { var i = 0; while (i + 3 < n) { val t0 = b[i]; val t1 = b[i + 1]; b[i] = b[i + 3]; b[i + 1] = b[i + 2]; b[i + 2] = t1; b[i + 3] = t0; i += 4 } }
        }
    }

    companion object {
        /** CAF のリニア PCM など、並びと位置が分かっているものを WAV に見せる。 */
        fun forPcm(src: RandomSource, channels: Int, bits: Int, rate: Int, dataStart: Long, dataLen: Long, bigEndian: Boolean, float: Boolean): AiffWav =
            AiffWav(src, channels, bits, rate, dataStart, dataLen, bigEndian, float)

        private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
        private fun u32(b: ByteArray, o: Int) = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()

        fun detect(src: RandomSource): AiffWav? {
            if (src.size < 12 + 8) return null
            val head = ByteArray(12)
            if (Shims.readFully(src, 0, head, 12) < 12) return null
            val form = String(head, 0, 4, Charsets.ISO_8859_1)
            val kind = String(head, 8, 4, Charsets.ISO_8859_1)
            if (form != "FORM" || (kind != "AIFF" && kind != "AIFC")) return null
            var channels = 0
            var frames = 0L
            var bits = 0
            var rate = 0
            var big = true
            var comm = false
            var dataStart = -1L
            var ssndLen = 0L
            var p = 12L
            var guard = 0
            while (p + 8 <= src.size && guard++ < 200) {
                val ch = ByteArray(8)
                if (Shims.readFully(src, p, ch, 8) < 8) break
                val id = String(ch, 0, 4, Charsets.ISO_8859_1)
                val len = u32(ch, 4)
                if (id == "COMM") {
                    val c = ByteArray(minOf(len, 38L).toInt().coerceAtLeast(18))
                    if (Shims.readFully(src, p + 8, c, c.size) < 18) return null
                    channels = u16(c, 0)
                    frames = u32(c, 2)
                    bits = u16(c, 6)
                    val exp = u16(c, 8) and 0x7FFF
                    var mant = 0.0
                    for (i in 0 until 8) mant = mant * 256.0 + (c[10 + i].toInt() and 0xFF)
                    rate = (mant * Math.pow(2.0, (exp - 16383 - 63).toDouble())).toInt()
                    if (kind == "AIFC") {
                        if (c.size < 22) return null
                        when (String(c, 18, 4, Charsets.ISO_8859_1)) {
                            "NONE", "twos" -> big = true
                            "sowt" -> big = false
                            else -> return null
                        }
                    }
                    comm = true
                } else if (id == "SSND") {
                    val o = ByteArray(8)
                    if (Shims.readFully(src, p + 8, o, 8) < 8) return null
                    val skip = u32(o, 0)
                    dataStart = p + 16 + skip
                    ssndLen = (len - 8 - skip).coerceAtLeast(0L)
                    if (comm) break
                }
                if (comm && dataStart >= 0) break
                p += 8 + len + (len and 1L)
            }
            if (!comm || dataStart < 0 || channels !in 1..8 || bits !in intArrayOf(8, 16, 24, 32) || rate <= 0) return null
            val frame = channels * (bits / 8)
            var dataLen = minOf(ssndLen, frames * frame, (src.size - dataStart).coerceAtLeast(0L))
            dataLen -= dataLen % frame
            if (dataLen <= 0) return null
            return AiffWav(src, channels, bits, rate, dataStart, dataLen, big)
        }
    }
}
