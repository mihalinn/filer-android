package local.filemanager

import java.text.Normalizer
import java.util.Calendar
import java.util.Locale

/** 検索の「更新日」の絞り込み。 */
enum class SearchAge(@androidx.annotation.StringRes val labelRes: Int, val days: Int) {
    ANY(R.string.search_any, 0),
    TODAY(R.string.search_age_today, 0),
    WEEK(R.string.search_age_week, 7),
    MONTH(R.string.search_age_month, 30),
    YEAR(R.string.search_age_year, 365);

    /** この時刻より新しいものだけを通す(ANY は null)。TODAY はその日の 0 時から。 */
    fun since(now: Long): Long? = when (this) {
        ANY -> null
        TODAY -> Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        else -> now - days * 86_400_000L
    }
}

/** 検索の「大きさ」の絞り込み。ファイルだけが対象で、フォルダは外れる。 */
enum class SearchSize(@androidx.annotation.StringRes val labelRes: Int, val minBytes: Long) {
    ANY(R.string.search_any, 0),
    MB1(R.string.search_size_1mb, 1L shl 20),
    MB10(R.string.search_size_10mb, 10L shl 20),
    MB100(R.string.search_size_100mb, 100L shl 20),
    GB1(R.string.search_size_1gb, 1L shl 30),
}

/** 名前の比べ方。全角・半角、大文字・小文字、ひらがな・カタカナの違いをならす。 */
object SearchText {
    fun normalize(s: String): String {
        if (s.all { it.code < 128 }) return s.lowercase(Locale.ROOT)
        val n = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val sb = StringBuilder(n.length)
        for (c in n) {
            // ひらがな(ぁ〜ゖ)をカタカナにそろえる
            sb.append(if (c in 'ぁ'..'ゖ') (c.code + 0x60).toChar() else c)
        }
        return sb.toString()
    }

    /** 空白(全角も)で区切る。空なら空のまま。 */
    fun terms(query: String): List<String> =
        normalize(query).split(' ', '\t', '\n', '\r').filter { it.isNotEmpty() }
}

/**
 * 検索の条件ひとまとめ。端末も NAS も、同じ判定を使う。
 * 名前・大きさ・日付だけで決めるので、ファイルの中身は読まない。
 */
class SearchSpec(
    val terms: List<String>,
    val kind: FileKind? = null,
    val age: SearchAge = SearchAge.ANY,
    val size: SearchSize = SearchSize.ANY,
) {
    /** 何も指定がない(=何も探さない)。 */
    val isEmpty: Boolean get() = terms.isEmpty() && kind == null && age == SearchAge.ANY && size == SearchSize.ANY

    /** 名前の文字以外の絞り込みがあるか。 */
    val hasFilter: Boolean get() = kind != null || age != SearchAge.ANY || size != SearchSize.ANY

    fun matches(item: FileItem, now: Long): Boolean {
        if (isEmpty) return false
        if (terms.isNotEmpty()) {
            val name = SearchText.normalize(item.name)
            if (!terms.all { name.contains(it) }) return false
        }
        if (kind != null && item.kind != kind) return false
        if (size != SearchSize.ANY && (item.isDir || item.size < size.minBytes)) return false
        val since = age.since(now)
        if (since != null && item.modified < since) return false
        return true
    }

    companion object {
        fun of(query: String, kind: FileKind? = null, age: SearchAge = SearchAge.ANY, size: SearchSize = SearchSize.ANY) =
            SearchSpec(SearchText.terms(query), kind, age, size)
    }
}
