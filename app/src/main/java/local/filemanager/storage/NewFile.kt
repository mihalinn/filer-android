package local.filemanager

/** 「新しいファイル」で選べる種類。ひな形は、作った直後に編集画面で開く最低限の中身。 */
enum class NewFileKind(@androidx.annotation.StringRes val labelRes: Int, val ext: String, val template: String) {
    TEXT(R.string.new_file_kind_text, "txt", ""),
    MARKDOWN(R.string.new_file_kind_markdown, "md", "# "),
    CSV(R.string.new_file_kind_csv, "csv", ""),
    JSON(R.string.new_file_kind_json, "json", "{}\n"),
    HTML(R.string.new_file_kind_html, "html", "<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"utf-8\">\n<title></title>\n</head>\n<body>\n\n</body>\n</html>\n"),
    XML(R.string.new_file_kind_xml, "xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<root>\n</root>\n"),
    /** 中身は空。拡張子は名前に自分で付ける(付けなければ拡張子なしのファイル)。 */
    EMPTY(R.string.new_file_kind_empty, "", "");
}

/** ファイルを新しく作る・名前を変える処理。端末も NAS も同じ Fs の操作だけで行う。 */
object NewFiles {
    /** 初めに入れておく名前(「新しいファイル.txt」など)。 */
    fun defaultName(kind: NewFileKind): String =
        Txt(R.string.new_file_default_name) + if (kind.ext.isEmpty()) "" else "." + kind.ext

    /** 入力された名前に拡張子が無ければ、種類の拡張子を付ける(自分で付けた拡張子はそのまま)。 */
    fun withExtension(input: String, kind: NewFileKind): String {
        val n = input.trim()
        if (n.isEmpty() || kind.ext.isEmpty() || FileOps.extensionOf(n).isNotEmpty() || n.endsWith(".")) return n
        // 「.gitignore」のように、点で始まる名前だけのものは、そのまま
        if (n.startsWith(".") && n.indexOf('.', 1) < 0) return n
        return n + "." + kind.ext
    }

    /** 作る先の名前を調べて、パスを返す。使えない名前・同じ名前があるときは OpException。 */
    fun targetPath(fs: Fs, dir: String, name: String): String {
        FileOps.validateName(name)?.let { throw OpException(it) }
        val p = fs.child(dir, name)
        if (fs.exists(p)) throw OpException(Txt(R.string.fm_view_model_029))
        return p
    }

    /** 新しいファイルを作る(中身は種類のひな形。文字コードは UTF-8、改行は LF)。作ったファイルを返す。 */
    fun create(fs: Fs, dir: String, input: String, kind: NewFileKind): FileItem {
        val name = withExtension(input, kind)
        val path = targetPath(fs, dir, name)
        fs.create(path).use { it.write(kind.template.toByteArray(Charsets.UTF_8)) }
        return fs.stat(path) ?: FileItem(path, name, false, kind.template.toByteArray(Charsets.UTF_8).size.toLong(), System.currentTimeMillis())
    }

    /** 同じフォルダの中で名前だけ変える。変えたあとのファイルを返す。 */
    fun renamed(fs: Fs, item: FileItem, newName: String): FileItem {
        val name = newName.trim()
        if (name == item.name) return item
        if (name.equals(item.name, ignoreCase = true)) {
            // 大文字小文字だけの変更(NAS は区別しないので、自分自身を「同じ名前」とは見ない)
            FileOps.validateName(name)?.let { throw OpException(it) }
        } else {
            targetPath(fs, item.path.substringBeforeLast('/'), name)
        }
        val path = fs.rename(item.path, name)
        return fs.stat(path) ?: item.copy(path = path, name = name)
    }
}
