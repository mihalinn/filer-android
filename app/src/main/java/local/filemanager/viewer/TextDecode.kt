package local.filemanager

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** テキストファイルの文字コードを見分けて文字列にする。Android に依存しないので PC 上でテストできる。 */
object TextDecode {
    data class Result(val text: String, val charsetName: String)

    private val utf8 = Charsets.UTF_8
    private val shiftJis: Charset by lazy { Charset.forName("windows-31j") }
    private val eucJp: Charset by lazy { Charset.forName("EUC-JP") }

    /**
     * BOM があればそれに従い、無ければ UTF-8 → Shift_JIS → EUC-JP の順に、エラー無しで読めたものを採用する。
     * truncated=true は、ファイルの途中で切った(末尾の文字が欠けているかもしれない)バイト列。
     */
    fun decode(bytes: ByteArray, truncated: Boolean = false): Result {
        bom(bytes)?.let { (cs, skip) ->
            return Result(String(bytes, skip, bytes.size - skip, cs), cs.name())
        }
        // JIS(ISO-2022-JP)は ESC で文字集合を切り替える 7 ビットの並び。そのままでは UTF-8 としても読めてしまうので、先に見分ける
        if (isIso2022Jp(bytes)) {
            strict(bytes, iso2022Jp, truncated)?.let { return Result(it, iso2022Jp.name()) }
        }
        for (cs in listOf(utf8, shiftJis, eucJp)) {
            strict(bytes, cs, truncated)?.let { return Result(it, cs.name()) }
        }
        // どれでも読めなくて、UTF-8 として正しく読める日本語などが 1 つも無く、制御文字も無ければ、西ヨーロッパの文字コード(Latin-1 系)の文書とみなす
        if (looksLikeWesternText(bytes)) {
            strict(bytes, windows1252, truncated)?.let { return Result(it, windows1252.name()) }
        }
        // それでも読めなければ、読めない文字を「�」にして UTF-8 として見せる
        return Result(String(bytes, utf8), "UTF-8")
    }

    private val iso2022Jp: Charset by lazy { Charset.forName("ISO-2022-JP") }
    private val windows1252: Charset by lazy { Charset.forName("windows-1252") }

    /** すべて 7 ビットで、JIS の文字集合へ切り替える ESC の並び(ESC $ B・ESC $ @・ESC $ ( D)を含む。 */
    internal fun isIso2022Jp(b: ByteArray): Boolean {
        var found = false
        var i = 0
        while (i < b.size) {
            val v = b[i].toInt()
            if (v < 0) return false
            if (v == 0x1B && i + 2 < b.size && b[i + 1] == '$'.code.toByte()) {
                val c = b[i + 2]
                if (c == 'B'.code.toByte() || c == '@'.code.toByte() || (c == '('.code.toByte() && i + 3 < b.size && b[i + 3] == 'D'.code.toByte())) found = true
            }
            i++
        }
        return found
    }

    /** 0x80 以上のバイトが少しあり、UTF-8 の正しい並びではなく、制御文字(改行・タブ以外)も無い。 */
    internal fun looksLikeWesternText(b: ByteArray): Boolean {
        var high = 0
        var i = 0
        val n = b.size
        while (i < n) {
            val v = b[i].toInt() and 0xFF
            when {
                v >= 0x80 -> {
                    high++
                    val len = when { v in 0xC2..0xDF -> 2; v in 0xE0..0xEF -> 3; v in 0xF0..0xF4 -> 4; else -> 1 }
                    if (len > 1 && i + len <= n && (1 until len).all { (b[i + it].toInt() and 0xC0) == 0x80 }) return false // 正しい UTF-8 の並びがある
                }
                v < 0x20 && v != 0x09 && v != 0x0A && v != 0x0D && v != 0x0C -> return false
                v == 0x7F -> return false
            }
            i++
        }
        // 中国語・韓国語・キリル文字などは 0x80 以上のバイトがほとんどを占める。西ヨーロッパの文書は、アクセントのある文字が少しだけ
        return high > 0 && high * 100 <= n * 30
    }

    /** 先頭から最大 max バイトを読む。まだ続きがあれば(切った)true を一緒に返す。 */
    fun readUpTo(input: java.io.InputStream, max: Int): Pair<ByteArray, Boolean> {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (total < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) return out.toByteArray() to false
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray() to (input.read() >= 0)
    }

    private fun bom(b: ByteArray): Pair<Charset, Int>? = when {
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() -> utf8 to 3
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
        else -> null
    }

    private fun strict(bytes: ByteArray, cs: Charset, truncated: Boolean): String? {
        val decoder = cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            // 途中で切ったデータは、末尾の欠けた文字だけがエラーの原因かもしれないので、末尾を落として試す
            if (truncated) lenientTail(bytes, cs) else null
        }
    }

    /** 切れた末尾(最大3バイト)を落としても strict に読めるなら、その結果を使う。 */
    private fun lenientTail(bytes: ByteArray, cs: Charset): String? {
        for (cut in 1..3) {
            if (bytes.size <= cut) break
            val d = cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            try {
                return d.decode(ByteBuffer.wrap(bytes, 0, bytes.size - cut)).toString()
            } catch (e: CharacterCodingException) {
                // もう少し落として試す
            }
        }
        return null
    }
}
