package local.filemanager

import android.content.Context
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/** 暗号化と復号。本番は端末の Keystore の鍵(Secrets)、テストでは差し替える。 */
internal interface SecretBox {
    fun encrypt(plain: String): String
    fun decrypt(text: String): String
}

internal object KeystoreBox : SecretBox {
    override fun encrypt(plain: String) = Secrets.encrypt(plain)
    override fun decrypt(text: String) = Secrets.decrypt(text)
}

/** 保存した PDF のパスワード 1 件。表に出すのは名前と日付だけで、パスワードそのものは暗号化したまま持つ。 */
internal class SavedPdfPassword(val key: String, val name: String, val savedAt: Long, val secret: String)

/**
 * 保存した PDF のパスワードの一覧(新しいものが先頭)。中身の出し入れだけを受け持ち、保存先は [PdfPasswordStore]。
 * 目印(key)は、ファイルの場所・大きさ・更新日時から作る。差し替えられたファイルには使わない。
 */
internal class PdfPasswordBook(entries: List<SavedPdfPassword> = emptyList(), private val box: SecretBox = KeystoreBox) {
    private val list = entries.toMutableList()
    val entries: List<SavedPdfPassword> get() = list.toList()
    val size: Int get() = list.size

    /** 保存する。同じ目印があれば置き換える。多すぎるときは古いものから捨てる。 */
    fun put(key: String, name: String, password: String, now: Long) {
        if (password.isEmpty()) return
        list.removeAll { it.key == key }
        list.add(0, SavedPdfPassword(key, name, now, box.encrypt(password)))
        while (list.size > MAX) list.removeAt(list.lastIndex)
    }

    /** 保存したパスワード。無い・復号できないときは null。 */
    fun password(key: String): String? {
        val e = list.firstOrNull { it.key == key } ?: return null
        return box.decrypt(e.secret).takeIf { it.isNotEmpty() }
    }

    fun remove(key: String): Boolean = list.removeAll { it.key == key }
    fun clear() = list.clear()

    /** 1 行が 1 件。項目はタブで区切り、それぞれ URL の書き方で包む(名前にタブや改行があっても崩れない)。 */
    fun toText(): String = list.joinToString("\n") { e -> listOf(e.key, e.name, e.savedAt.toString(), e.secret).joinToString("\t") { enc(it) } }

    companion object {
        const val MAX = 200

        /** ファイルの場所・大きさ・更新日時から目印を作る(パスはそのまま残さない)。 */
        fun keyOf(fsId: String, path: String, size: Long, modified: Long): String {
            val d = MessageDigest.getInstance("SHA-256").digest("$fsId|$path|$size|$modified".toByteArray())
            return d.joinToString("") { "%02x".format(it) }.take(32)
        }

        fun fromText(text: String?, box: SecretBox = KeystoreBox): PdfPasswordBook {
            if (text.isNullOrEmpty()) return PdfPasswordBook(emptyList(), box)
            val list = text.split('\n').mapNotNull { line ->
                val f = line.split('\t')
                if (f.size != 4) return@mapNotNull null
                runCatching {
                    val k = dec(f[0]); val secret = dec(f[3])
                    if (k.isEmpty() || secret.isEmpty()) null else SavedPdfPassword(k, dec(f[1]), dec(f[2]).toLong(), secret)
                }.getOrNull()
            }.take(MAX)
            return PdfPasswordBook(list, box)
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")
    }
}

/** 保存先。アプリの中だけの設定ファイル(fm_pdfpw)。バックアップには入れない。 */
internal object PdfPasswordStore {
    private const val PREFS = "fm_pdfpw"
    private const val KEY = "list"

    fun load(ctx: Context): PdfPasswordBook =
        PdfPasswordBook.fromText(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    private fun write(ctx: Context, book: PdfPasswordBook) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, book.toText()).apply()
    }

    fun keyOf(fsId: String, item: FileItem) = PdfPasswordBook.keyOf(fsId, item.path, item.size, item.modified)

    fun password(ctx: Context, key: String): String? = load(ctx).password(key)

    fun save(ctx: Context, key: String, name: String, password: String) {
        val b = load(ctx); b.put(key, name, password, System.currentTimeMillis()); write(ctx, b)
    }

    fun remove(ctx: Context, key: String) {
        val b = load(ctx); if (b.remove(key)) write(ctx, b)
    }

    fun clear(ctx: Context) = write(ctx, PdfPasswordBook())
}
