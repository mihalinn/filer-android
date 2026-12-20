package local.filemanager

/**
 * OS が記録した「ネイティブのクラッシュ」(tombstone)を、読める文字にする。
 * Android 12 以降は、この記録が文字ではなく protobuf(バイナリ)で渡される。文字として読むと文字化けするので、必要な所だけ取り出す。
 * 形は AOSP の system/core/debuggerd/proto/tombstone.proto による(使うのは下の番号だけ)。
 *   Tombstone: 2 端末の識別 / 4 時刻 / 5 pid / 6 tid / 9 起動コマンド / 10 信号 / 14 中断メッセージ / 15 原因 / 16 スレッド(番号 → Thread) / 20 動いていた秒数
 *   Signal   : 1 番号 / 2 名前 / 3 コード / 4 コード名 / 5 送り元あり / 6 送り元 uid / 7 送り元 pid / 8 番地あり / 9 番地
 *   Thread   : 1 id / 2 名前 / 4 呼び出しの並び / 7 注記
 *   Frame    : 4 関数 / 5 関数の中の位置 / 6 ファイル
 */
internal object TombstoneText {
    private const val MAX_FRAMES = 40
    private const val MAX_MAIN_FRAMES = 15
    private const val MAX_LINE = 200

    /** 読めたら読める文字を、形が違うなどで読めなければ null。 */
    fun decode(bytes: ByteArray): String? = try {
        val t = parseTombstone(bytes)
        if (t.isEmpty) null else t.render()
    } catch (e: Exception) {
        null
    }

    /** 読めなかったとき用: バイナリの中の、文字として読める並びだけを拾う。 */
    fun printableRuns(bytes: ByteArray, limit: Int = 1500): String {
        val out = StringBuilder()
        val run = StringBuilder()
        fun flush() {
            if (run.length >= 6) { if (out.isNotEmpty()) out.append('\n'); out.append(run) }
            run.setLength(0)
        }
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            if (c in 0x20..0x7E) run.append(c.toChar()) else flush()
            if (out.length >= limit) break
        }
        flush()
        return out.toString().take(limit)
    }

    // ---- protobuf の読み取り(必要な型だけ)

    private class Reader(val b: ByteArray, var pos: Int, val end: Int) {
        fun more() = pos < end

        fun varint(): Long {
            var shift = 0
            var v = 0L
            while (true) {
                if (pos >= end || shift > 63) throw IllegalStateException("varint")
                val c = b[pos++].toInt() and 0xFF
                v = v or ((c and 0x7F).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }

        /** 長さつきの部分。(始まり, 終わり) */
        fun bytes(): Pair<Int, Int> {
            val n = varint()
            if (n < 0 || n > end - pos) throw IllegalStateException("length")
            val s = pos
            pos += n.toInt()
            return s to pos
        }

        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> { if (end - pos < 8) throw IllegalStateException("fixed64"); pos += 8 }
                2 -> bytes()
                5 -> { if (end - pos < 4) throw IllegalStateException("fixed32"); pos += 4 }
                else -> throw IllegalStateException("wire $wire")
            }
        }

        fun string(): String {
            val (s, e) = bytes()
            return String(b, s, e - s, Charsets.UTF_8)
        }
    }

    /** 1 つのメッセージの中身を、(番号, 種類)ごとに渡す。f が true を返したら、その項目は読み終えている。 */
    private inline fun fields(r: Reader, f: (Int, Int) -> Boolean) {
        while (r.more()) {
            val tag = r.varint()
            val num = (tag ushr 3).toInt()
            val wire = (tag and 7).toInt()
            if (!f(num, wire)) r.skip(wire)
        }
    }

    private class Frame(var function: String = "", var offset: Long = 0, var file: String = "")

    private class TThread(var id: Long = 0, var name: String = "") {
        val frames = ArrayList<Frame>()
        val notes = ArrayList<String>()
    }

    private class Sig(
        var number: Long = 0, var name: String = "", var code: Long = 0, var codeName: String = "",
        var hasSender: Boolean = false, var senderUid: Long = 0, var senderPid: Long = 0,
        var hasAddress: Boolean = false, var address: Long = 0,
    )

    private class Tomb {
        var fingerprint = ""
        var time = ""
        var pid = 0L
        var tid = 0L
        var uid = 0L
        var uptime = -1L
        val command = ArrayList<String>()
        var signal: Sig? = null
        var abort = ""
        val causes = ArrayList<String>()
        val threads = ArrayList<TThread>()

        val isEmpty get() = fingerprint.isEmpty() && time.isEmpty() && signal == null && threads.isEmpty() && abort.isEmpty()

        fun render(): String {
            val o = StringBuilder()
            if (fingerprint.isNotEmpty()) o.append("端末: ").append(fingerprint.cut()).append('\n')
            if (time.isNotEmpty()) o.append("時刻: ").append(time.cut()).append('\n')
            val proc = command.joinToString(" ").ifBlank { "" }
            o.append("プロセス: ").append(if (proc.isNotEmpty()) proc.cut() else "(不明)").append("  pid=").append(pid).append(" tid=").append(tid).append(" uid=").append(uid)
            if (uptime >= 0) o.append("  起動から ").append(uptime).append(" 秒")
            o.append('\n')
            signal?.let { s ->
                o.append("信号: ").append(s.name.ifBlank { "番号 ${s.number}" })
                if (s.codeName.isNotBlank()) o.append(" (").append(s.codeName).append(')') else if (s.code != 0L) o.append(" (code=").append(s.code).append(')')
                o.append('\n')
                if (s.hasSender) {
                    o.append("送り元: pid=").append(s.senderPid).append(" uid=").append(s.senderUid)
                    if (s.senderPid != pid || s.senderUid != uid) o.append("  (他のプロセスから送られた信号)")
                    o.append('\n')
                }
                if (s.hasAddress) o.append("番地: 0x").append(java.lang.Long.toHexString(s.address)).append('\n')
            }
            if (abort.isNotBlank()) o.append("中断のメッセージ: ").append(abort.trim().cut()).append('\n')
            for (c in causes) if (c.isNotBlank()) o.append("原因: ").append(c.trim().cut()).append('\n')
            val crashed = threads.firstOrNull { it.id == tid }
            val main = threads.firstOrNull { it.id == pid }
            if (crashed != null) thread(o, "落ちたスレッド", crashed, MAX_FRAMES)
            if (main != null && main !== crashed) thread(o, "メインスレッド", main, MAX_MAIN_FRAMES)
            if (crashed == null && main == null) o.append("(スレッドの呼び出しは記録されていません)\n")
            return o.toString().trimEnd()
        }

        private fun thread(o: StringBuilder, label: String, t: TThread, max: Int) {
            o.append('\n').append(label).append(": ").append(t.name.ifBlank { "(名前なし)" }).append("  tid=").append(t.id).append('\n')
            for (n in t.notes) o.append("  注記: ").append(n.cut()).append('\n')
            if (t.frames.isEmpty()) o.append("  (呼び出しの記録なし)\n")
            t.frames.take(max).forEachIndexed { i, f ->
                o.append("  #").append(i.toString().padStart(2, '0')).append(' ')
                    .append(f.function.ifBlank { "(関数名なし)" })
                if (f.function.isNotBlank() && f.offset > 0) o.append('+').append(f.offset)
                if (f.file.isNotBlank()) o.append("  ").append(f.file.substringAfterLast('/'))
                o.append('\n')
            }
            if (t.frames.size > max) o.append("  … ほか ").append(t.frames.size - max).append(" 件\n")
        }

        private fun String.cut() = if (length > MAX_LINE) take(MAX_LINE) + "…" else this
    }

    private fun parseTombstone(b: ByteArray): Tomb {
        val t = Tomb()
        val r = Reader(b, 0, b.size)
        fields(r) { num, wire ->
            when {
                num == 2 && wire == 2 -> { t.fingerprint = r.string(); true }
                num == 4 && wire == 2 -> { t.time = r.string(); true }
                num == 5 && wire == 0 -> { t.pid = r.varint(); true }
                num == 6 && wire == 0 -> { t.tid = r.varint(); true }
                num == 7 && wire == 0 -> { t.uid = r.varint(); true }
                num == 9 && wire == 2 -> { t.command.add(r.string()); true }
                num == 10 && wire == 2 -> { val (s, e) = r.bytes(); t.signal = parseSignal(Reader(b, s, e)); true }
                num == 14 && wire == 2 -> { t.abort = r.string(); true }
                num == 15 && wire == 2 -> { val (s, e) = r.bytes(); parseCause(Reader(b, s, e))?.let { t.causes.add(it) }; true }
                num == 16 && wire == 2 -> { val (s, e) = r.bytes(); parseThreadEntry(Reader(b, s, e))?.let { t.threads.add(it) }; true }
                num == 20 && wire == 0 -> { t.uptime = r.varint(); true }
                else -> false
            }
        }
        return t
    }

    private fun parseSignal(r: Reader): Sig {
        val s = Sig()
        fields(r) { num, wire ->
            when {
                num == 1 && wire == 0 -> { s.number = r.varint(); true }
                num == 2 && wire == 2 -> { s.name = r.string(); true }
                num == 3 && wire == 0 -> { s.code = r.varint(); true }
                num == 4 && wire == 2 -> { s.codeName = r.string(); true }
                num == 5 && wire == 0 -> { s.hasSender = r.varint() != 0L; true }
                num == 6 && wire == 0 -> { s.senderUid = r.varint(); true }
                num == 7 && wire == 0 -> { s.senderPid = r.varint(); true }
                num == 8 && wire == 0 -> { s.hasAddress = r.varint() != 0L; true }
                num == 9 && wire == 0 -> { s.address = r.varint(); true }
                else -> false
            }
        }
        return s
    }

    private fun parseCause(r: Reader): String? {
        var text: String? = null
        fields(r) { num, wire -> if (num == 1 && wire == 2) { text = r.string(); true } else false }
        return text
    }

    /** threads は「番号 → Thread」の対応(1: 番号、2: Thread)。 */
    private fun parseThreadEntry(r: Reader): TThread? {
        var key = -1L
        var th: TThread? = null
        fields(r) { num, wire ->
            when {
                num == 1 && wire == 0 -> { key = r.varint(); true }
                num == 2 && wire == 2 -> { val (s, e) = r.bytes(); th = parseThread(Reader(r.b, s, e)); true }
                else -> false
            }
        }
        return th?.also { if (it.id == 0L && key >= 0) it.id = key }
    }

    private fun parseThread(r: Reader): TThread {
        val t = TThread()
        fields(r) { num, wire ->
            when {
                num == 1 && wire == 0 -> { t.id = r.varint(); true }
                num == 2 && wire == 2 -> { t.name = r.string(); true }
                num == 4 && wire == 2 -> { val (s, e) = r.bytes(); t.frames.add(parseFrame(Reader(r.b, s, e))); true }
                num == 7 && wire == 2 -> { t.notes.add(r.string()); true }
                else -> false
            }
        }
        return t
    }

    private fun parseFrame(r: Reader): Frame {
        val f = Frame()
        fields(r) { num, wire ->
            when {
                num == 4 && wire == 2 -> { f.function = r.string(); true }
                num == 5 && wire == 0 -> { f.offset = r.varint(); true }
                num == 6 && wire == 2 -> { f.file = r.string(); true }
                else -> false
            }
        }
        return f
    }
}
