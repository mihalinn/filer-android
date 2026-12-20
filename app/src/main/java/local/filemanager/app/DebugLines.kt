package local.filemanager

/**
 * デバッグモードの記録の行を、見やすくする部品(画面の外でも使える。単体テストもある)。
 * 1 件の記録は、1 行目(時刻つき)と、そのあとに続く「    at …」などの行からなる。
 * 重要度は、行の中の印で分ける: エラーは「✖[」、警告は「▲[」、それ以外は普通の記録。
 */
internal object DebugLines {
    const val ERR = "✖"
    const val WARN = "▲"

    /** 0=普通 1=警告 2=エラー */
    fun level(record: String): Int {
        val head = record.substringBefore('\n')
        return when {
            head.contains("$ERR[") -> 2
            head.contains("$WARN[") -> 1
            else -> 0
        }
    }

    /**
     * ファイルに書いてある行(古い順)から、1 件ずつの記録にまとめる。新しい順で返す。
     * 空白で始まる行(スタックなど)は、直前の記録の続きとして、同じ並びのまま付ける。
     */
    fun records(chronological: List<String>): List<String> {
        val out = ArrayList<String>()
        var cur: StringBuilder? = null
        for (l in chronological) {
            if (l.isEmpty()) continue
            val cont = l.startsWith(" ") || l.startsWith("\t")
            if (cont && cur != null) {
                cur.append('\n').append(l)
            } else {
                cur?.let { out.add(it.toString()) }
                cur = StringBuilder(l)
            }
        }
        cur?.let { out.add(it.toString()) }
        out.reverse()
        return out
    }

    /** 1 件を、画面で見やすい部品に分けたもの。time は「時:分:秒」(日付・ミリ秒は省く)。category は [] の中(無ければ空)。 */
    data class Entry(val time: String, val category: String, val level: Int, val body: String, val stack: String)

    private val timeRe = Regex("^(?:\\d{2}-\\d{2} )?(\\d{2}:\\d{2}:\\d{2})(?:\\.\\d+)?\\s*")

    /** 1 件(先頭の行 + スタックなどの続き)を、時刻・カテゴリ・本文・続きに分ける。 */
    fun parse(record: String): Entry {
        val head = record.substringBefore('\n')
        val stack = if (record.contains('\n')) record.substringAfter('\n').trimEnd() else ""
        var rest = head
        var time = ""
        timeRe.find(rest)?.let { time = it.groupValues[1]; rest = rest.substring(it.range.last + 1) }
        rest = rest.trimStart().removePrefix("▶").trimStart()
        var level = 0
        if (rest.startsWith(ERR)) { level = 2; rest = rest.removePrefix(ERR).trimStart() } else if (rest.startsWith(WARN)) { level = 1; rest = rest.removePrefix(WARN).trimStart() }
        var cat = ""
        if (rest.startsWith("[")) {
            val e = rest.indexOf(']')
            if (e > 0) { cat = rest.substring(1, e); rest = rest.substring(e + 1).trimStart() }
        }
        return Entry(time, cat, level, rest, stack)
    }

    /** 記録の カテゴリ([NAS] など)。無ければ空。 */
    fun categoryOf(record: String): String = parse(record).category

    /** カテゴリごとの件数。多い順(同数なら名前順)。カテゴリの無い記録は数えない。 */
    fun categories(records: List<String>): List<Pair<String, Int>> {
        val m = HashMap<String, Int>()
        for (r in records) {
            val c = categoryOf(r)
            if (c.isNotEmpty()) m[c] = (m[c] ?: 0) + 1
        }
        return m.entries.map { it.key to it.value }.sortedWith(compareBy({ -it.second }, { it.first }))
    }

    /** 重要度が minLevel 以上で、検索語(空なら全部。大文字小文字は区別しない)を含み、cats が空でなければそのカテゴリのものだけ。 */
    fun filter(records: List<String>, minLevel: Int, query: String, cats: Set<String> = emptySet()): List<String> {
        val q = query.trim()
        if (minLevel <= 0 && q.isEmpty() && cats.isEmpty()) return records
        return records.filter { r ->
            level(r) >= minLevel && (cats.isEmpty() || categoryOf(r) in cats) && (q.isEmpty() || r.contains(q, ignoreCase = true))
        }
    }
}
