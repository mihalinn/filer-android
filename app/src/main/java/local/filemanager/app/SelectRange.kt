package local.filemanager

/** 範囲選択の判断。Android に依存しない。 */
object SelectRange {
    /**
     * 基準の項目から対象の項目までの間(両端を含む)を返す。
     * 基準か対象が一覧にないときは null(範囲選択にしない)。
     */
    fun between(paths: List<String>, anchor: String?, target: String): List<String>? {
        if (anchor == null) return null
        val a = paths.indexOf(anchor)
        val b = paths.indexOf(target)
        if (a < 0 || b < 0) return null
        return paths.subList(minOf(a, b), maxOf(a, b) + 1)
    }
}