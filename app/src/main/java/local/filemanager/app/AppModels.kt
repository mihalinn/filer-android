package local.filemanager

import java.io.File

data class Volume(val label: String, val dir: File, val total: Long, val free: Long)

/** コピー・移動の待ち状態。どの場所(fsId)のどのファイルかを覚えておく。 */
data class Clip(val fsId: String, val items: List<FileItem>, val move: Boolean)

/** ブックマークと履歴に使う「場所」。 */
data class Place(val fsId: String, val path: String)

data class Crumb(val label: String, val path: String)

/** 画面の種類。 */
sealed interface Screen {
    data object Home : Screen
    data class Dir(val fsId: String, val path: String) : Screen
    data class Cat(val cat: Category) : Screen
    data object Trash : Screen
    data object Network : Screen

    /** 容量の分析。fsId が null のときは、分析する場所を選ぶ画面。 */
    data class Analyze(val fsId: String?, val path: String?) : Screen

    /** 設定の画面。page はその中の階層。 */
    data class Settings(val page: SettingsPage = SettingsPage.MAIN) : Screen
}

/** 設定の中の画面。最初の画面(MAIN)で分類を選んで中に入る。parent は「戻る」で行く先。 */
enum class SettingsPage(private val up: String = "MAIN") {
    MAIN, LIST, LOOK, VIEWER, BACKUP, UPDATE, HELP, ABOUT,
    LICENSES("ABOUT"), FORMATS("ABOUT");

    val parent: SettingsPage get() = valueOf(up)
}

/** 検索の結果の上限。これに届いたら「続きがあるかも」と知らせる。 */
const val SEARCH_LIMIT = 500

/** ビューアの文字の大きさ(sp)の範囲。ビューアのメニューの文字サイズ欄と同じ。 */
const val VIEWER_FONT_MIN = 9
const val VIEWER_FONT_MAX = 28
