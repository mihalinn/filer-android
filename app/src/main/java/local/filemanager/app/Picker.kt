package local.filemanager

import java.util.Locale

/**
 * 他のアプリから「ファイルを選んで」(ACTION_GET_CONTENT)と頼まれたときの依頼。
 * multiple: 複数選んでよいか。mimes: 選べる種類(image の全部、など。空や全部なら何でも)。
 * 頼んだアプリには、選んだファイルを、このアプリの FileProvider の URI で返す(読み取りだけの一時的な許可つき)。
 * folder: ファイルではなく「フォルダ」を選んでもらう頼み(PICK_FOLDER)。選んだフォルダの場所(パスの文字)を返す。
 */
class PickRequest(val multiple: Boolean, val mimes: List<String>, val folder: Boolean = false) {
    /** この名前のファイルは、頼まれた種類に合うか。種類は拡張子から決める。 */
    fun accepts(name: String): Boolean {
        val types = mimes.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        if (types.isEmpty() || types.any { it == ANY || it == "*" }) return true
        val mime = FileOps.mimeOf(name).lowercase(Locale.ROOT)
        return types.any { t -> if (t.endsWith(ALL_OF)) mime.startsWith(t.dropLast(1)) else mime == t }
    }

    companion object {
        private const val ANY = "*" + "/" + "*"
        private const val ALL_OF = "/" + "*"

        /** intent の type(単一)と EXTRA_MIME_TYPES(複数)から作る。後者があれば、そちらを優先する。 */
        fun of(type: String?, extraTypes: Array<String>?, multiple: Boolean): PickRequest {
            val list = extraTypes?.filter { it.isNotBlank() }.orEmpty().ifEmpty { listOfNotNull(type) }
            return PickRequest(multiple, list)
        }

        /** フォルダを選んでもらう頼み。 */
        fun forFolder(): PickRequest = PickRequest(false, emptyList(), folder = true)

        /** 外から渡された「開くフォルダ」の指定。存在するフォルダだけを受け付ける(それ以外は null)。 */
        fun safeDir(path: String?): String? {
            val p = path?.trim().orEmpty()
            if (p.isEmpty() || p.contains("..")) return null
            val f = java.io.File(p)
            if (!f.isAbsolute && !p.startsWith("/")) return null
            return p.takeIf { f.isDirectory }
        }
    }
}
