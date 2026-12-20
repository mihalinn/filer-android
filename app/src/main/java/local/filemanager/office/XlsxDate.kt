package local.filemanager

import java.time.LocalDate

/**
 * Excel の日付・時刻の表示形式を、シリアル値に当てはめる。
 * 対応: yy yyyy / m mm mmm mmmm mmmmm / d dd ddd dddd / aaa aaaa(曜日) / h hh / m mm(分)/ s ss / .0 .00(秒の小数)/ AM/PM A/P /
 * [h] [m] [s](経過時間)/ ggg gg g e ee(和暦)/ "文字" \文字 _x *x / [色] [$-411] などの指定は読み飛ばす。
 * 読み取れない形のときは null(呼び出し側が、決まった形の日付の表示にする)。Android に依存しない。
 */
internal object XlsxDate {
    private sealed interface Tok
    private class Lit(val s: String) : Tok
    private class Part(val kind: Char, val n: Int) : Tok
    private class Elapsed(val kind: Char, val n: Int) : Tok
    private class Frac(val digits: Int) : Tok
    private class AmPm(val text: String) : Tok

    /** 組み込みの表示形式の番号 → 書式の定義(日付・時刻。日本語の環境での見え方)。 */
    fun builtinCode(id: Int): String? = when (id) {
        14 -> "yyyy/m/d"
        15 -> "d-mmm-yy"
        16 -> "d-mmm"
        17 -> "mmm-yy"
        18 -> "h:mm AM/PM"
        19 -> "h:mm:ss AM/PM"
        20 -> "h:mm"
        21 -> "h:mm:ss"
        22 -> "yyyy/m/d h:mm"
        45 -> "mm:ss"
        46 -> "[h]:mm:ss"
        47 -> "mm:ss.0"
        else -> null
    }

    private val localeTag = Regex("\\[\\$[^\\]]*-([0-9A-Fa-f]{1,8})]")

    private fun tokenize(code: String): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            when {
                c == '"' -> {
                    val j = code.indexOf('"', i + 1).let { if (it < 0) n else it }
                    out.add(Lit(code.substring(i + 1, j)))
                    i = j + 1
                }
                c == '\\' -> { if (i + 1 < n) out.add(Lit(code[i + 1].toString())); i += 2 }
                c == '_' -> { out.add(Lit(" ")); i += 2 }
                c == '*' -> i += 2
                c == '[' -> {
                    val j = code.indexOf(']', i)
                    if (j < 0) { i = n } else {
                        val inner = code.substring(i + 1, j).lowercase()
                        if (inner.isNotEmpty() && inner.all { it == 'h' }) out.add(Elapsed('h', inner.length))
                        else if (inner.isNotEmpty() && inner.all { it == 'm' }) out.add(Elapsed('m', inner.length))
                        else if (inner.isNotEmpty() && inner.all { it == 's' }) out.add(Elapsed('s', inner.length))
                        // 色・条件・[$-411] のような指定は読み飛ばす
                        i = j + 1
                    }
                }
                code.startsWith("AM/PM", i, ignoreCase = true) -> { out.add(AmPm(code.substring(i, i + 5))); i += 5 }
                code.startsWith("A/P", i, ignoreCase = true) -> { out.add(AmPm(code.substring(i, i + 3))); i += 3 }
                c.lowercaseChar() in "ymdhsega" -> {
                    val k = c.lowercaseChar()
                    var j = i
                    while (j < n && code[j].lowercaseChar() == k) j++
                    val run = j - i
                    // 'a' は aaa / aaaa(曜日)だけ。1〜2 個は文字として出す
                    if (k == 'a' && run < 3) out.add(Lit(code.substring(i, j))) else out.add(Part(k, run))
                    i = j
                }
                c == '.' -> {
                    var j = i + 1
                    while (j < n && code[j] == '0') j++
                    val prev = out.lastOrNull { it !is Lit }
                    if (j > i + 1 && (prev is Part && prev.kind == 's' || prev is Elapsed && prev.kind == 's')) {
                        out.add(Frac(j - i - 1))
                        i = j
                    } else {
                        out.add(Lit("."))
                        i++
                    }
                }
                else -> { out.add(Lit(c.toString())); i++ }
            }
        }
        return out
    }

    private class Era(val start: LocalDate, val full: String, val short: String, val letter: String)

    private val eras = listOf(
        Era(LocalDate.of(2019, 5, 1), "令和", "令", "R"),
        Era(LocalDate.of(1989, 1, 8), "平成", "平", "H"),
        Era(LocalDate.of(1926, 12, 25), "昭和", "昭", "S"),
        Era(LocalDate.of(1912, 7, 30), "大正", "大", "T"),
        Era(LocalDate.of(1868, 1, 25), "明治", "明", "M"),
    )

    private val epoch1904 = LocalDate.of(1904, 1, 1)
    private val epoch1900Early = LocalDate.of(1899, 12, 31)
    private val epoch1900 = LocalDate.of(1899, 12, 30)

    private val jaWeek = arrayOf("日", "月", "火", "水", "木", "金", "土")
    private val enWeek = arrayOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    private val enMonth = arrayOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** 書式の定義を 1 度だけ読み取った結果(セルの数だけ呼ばれるので、定義ごとに使い回す)。 */
    private class Compiled(val toks: List<Tok>, val isMinute: BooleanArray, val ampm: Boolean, val fracDigits: Int, val lang: Long?)

    private val none = Compiled(emptyList(), BooleanArray(0), false, 0, null)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Compiled>()

    private fun compile(code: String): Compiled {
        val section = XlsxFormat.splitSections(code).first()
        // [$-409] のような言語の指定があれば、月・曜日の名前はそれに合わせる(409 など英語の下位 10 ビットは 0x09、日本語は 0x11)
        val lang = localeTag.find(section)?.groupValues?.get(1)?.toLongOrNull(16)?.let { it and 0x3FF }
        val toks = tokenize(section)
        val c = if (toks.none { it !is Lit }) none else {
            // 分と月: h の直後、または s の直前の m は「分」
            val sig = toks.withIndex().filter { it.value !is Lit }.map { it.index }
            val isMinute = BooleanArray(toks.size)
            for ((p, idx) in sig.withIndex()) {
                val t = toks[idx]
                if (t is Part && t.kind == 'm') {
                    val prev = sig.getOrNull(p - 1)?.let { toks[it] }
                    val next = sig.getOrNull(p + 1)?.let { toks[it] }
                    val afterHour = prev is Part && prev.kind == 'h' || prev is Elapsed && prev.kind == 'h'
                    val beforeSec = next is Part && next.kind == 's' || next is Elapsed && next.kind == 's'
                    if (afterHour || beforeSec) isMinute[idx] = true
                }
            }
            Compiled(
                toks, isMinute, toks.any { it is AmPm },
                toks.filterIsInstance<Frac>().maxOfOrNull { it.digits }?.coerceAtMost(3) ?: 0, lang,
            )
        }
        if (cache.size > 1000) cache.clear()
        cache[code] = c
        return c
    }

    /** code の最初の部分(正の数の書式)で raw(シリアル値)を整える。 */
    fun format(raw: String, code: String, date1904: Boolean, ja: Boolean = java.util.Locale.getDefault().language == "ja"): String? {
        val serial = raw.toDoubleFast() ?: return null
        if (serial.isNaN() || serial < 0 || serial >= 2_958_466) return null
        val c = cache[code] ?: compile(code)
        if (c === none) return null
        val japanese = when (c.lang) { 0x11L -> true; 0x09L -> false; else -> ja }
        val toks = c.toks
        val isMinute = c.isMinute
        val ampm = c.ampm
        val fracDigits = c.fracDigits

        // 秒の端数は、見せる桁に丸める(丸めた結果が日をまたぐこともある)
        var days = Math.floor(serial).toLong()
        val scale = Math.pow(10.0, fracDigits.toDouble()).toLong()
        var units = Math.round((serial - days) * 86400.0 * scale)
        val perDay = 86400L * scale
        if (units >= perDay) { units -= perDay; days++ }
        val daySecs = units / scale
        val fracPart = units % scale
        val hour = (daySecs / 3600).toInt()
        val minute = (daySecs / 60 % 60).toInt()
        val second = (daySecs % 60).toInt()
        val elapsedSecs = days * 86400 + daySecs

        // 日付(Excel の 1900 年を閏年とする誤りに合わせる)
        var y: Int; var mo: Int; var d: Int; var wd: Int
        var real: LocalDate? = null
        when {
            date1904 -> { real = epoch1904.plusDays(days); y = real.year; mo = real.monthValue; d = real.dayOfMonth; wd = real.dayOfWeek.value % 7 }
            days == 0L -> { y = 1900; mo = 1; d = 0; wd = 6 }
            days == 60L -> { y = 1900; mo = 2; d = 29; wd = 3 }
            days < 60 -> { val x = epoch1900Early.plusDays(days); y = x.year; mo = x.monthValue; d = x.dayOfMonth; wd = ((days + 6) % 7).toInt() }
            else -> { real = epoch1900.plusDays(days); y = real.year; mo = real.monthValue; d = real.dayOfMonth; wd = real.dayOfWeek.value % 7 }
        }
        val era = real?.let { r -> eras.firstOrNull { !r.isBefore(it.start) } }
        val eraYear = if (era != null) y - era.start.year + 1 else y

        val sb = StringBuilder()
        fun pad(v: Long, w: Int) = v.toString().padStart(w, '0')
        for ((idx, t) in toks.withIndex()) {
            when (t) {
                is Lit -> sb.append(t.s)
                is AmPm -> {
                    val pm = hour >= 12
                    val s = if (t.text.length == 5) (if (pm) "PM" else "AM") else (if (pm) "P" else "A")
                    sb.append(if (t.text[0].isLowerCase()) s.lowercase() else s)
                }
                is Frac -> sb.append('.').append(pad(fracPart * Math.pow(10.0, (t.digits - fracDigits).toDouble()).toLong(), t.digits))
                is Elapsed -> when (t.kind) {
                    'h' -> sb.append(pad(elapsedSecs / 3600, t.n))
                    'm' -> sb.append(pad(elapsedSecs / 60, t.n))
                    else -> sb.append(pad(elapsedSecs, t.n))
                }
                is Part -> when (t.kind) {
                    'y' -> if (t.n <= 2) sb.append(pad((y % 100).toLong(), 2)) else sb.append(pad(y.toLong(), 4))
                    'm' -> if (isMinute[idx]) sb.append(pad(minute.toLong(), if (t.n >= 2) 2 else 1))
                    else when (t.n) {
                        1 -> sb.append(mo)
                        2 -> sb.append(pad(mo.toLong(), 2))
                        3 -> sb.append(if (japanese) "${mo}月" else enMonth[mo - 1].take(3))
                        4 -> sb.append(if (japanese) "${mo}月" else enMonth[mo - 1])
                        else -> sb.append(if (japanese) "${mo}月" else enMonth[mo - 1].take(1))
                    }
                    'd' -> when (t.n) {
                        1 -> sb.append(d)
                        2 -> sb.append(pad(d.toLong(), 2))
                        3 -> sb.append(if (japanese) jaWeek[wd] else enWeek[wd].take(3))
                        else -> sb.append(if (japanese) jaWeek[wd] + "曜日" else enWeek[wd])
                    }
                    'a' -> sb.append(if (t.n == 3) jaWeek[wd] else jaWeek[wd] + "曜日")
                    'h' -> {
                        val h = if (ampm) (if (hour % 12 == 0) 12 else hour % 12) else hour
                        sb.append(pad(h.toLong(), if (t.n >= 2) 2 else 1))
                    }
                    's' -> sb.append(pad(second.toLong(), if (t.n >= 2) 2 else 1))
                    'e' -> sb.append(pad(eraYear.toLong(), if (t.n >= 2) 2 else 1))
                    'g' -> sb.append(
                        if (era == null) "" else when (t.n) { 1 -> era.letter; 2 -> era.short; else -> era.full },
                    )
                }
            }
        }
        return sb.toString()
    }
}
