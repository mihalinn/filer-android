package local.filemanager

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * 画面ごとの、スクロールの位置の記憶(アプリが動いている間だけ。保存はしない)。
 * フォルダや設定の下の画面へ進んで戻ったとき、一覧が先頭へ戻らず、離れたときの位置に戻るようにする。
 * 値は (何番目の項目か, その項目の上端からのずれ)。縦に送る普通の画面では (位置, 0)。
 */
class ScrollMemory {
    private val map = LinkedHashMap<String, Pair<Int, Int>>()

    operator fun get(key: String): Pair<Int, Int>? = map[key]

    fun put(key: String, index: Int, offset: Int) {
        map.remove(key)
        // 先頭(0, 0)は覚える意味がない。たくさん覚えすぎないよう、古いものから捨てる
        if (index > 0 || offset > 0) map[key] = index to offset
        while (map.size > MAX) map.remove(map.keys.first())
    }

    fun remove(key: String) { map.remove(key) }

    fun clear() = map.clear()

    companion object {
        const val MAX = 200

        fun dirKey(fsId: String, path: String) = "dir:$fsId:" + path.trimEnd('/').ifEmpty { "/" } // 末尾の「/」の有無で別の場所にならないように
        fun settingsKey(page: SettingsPage) = "settings:${page.name}"
    }
}

/**
 * key の画面の一覧(縦)の状態。画面を離れるとき位置を覚え、戻って項目が出そろったら(ready)その位置へ移す。
 * key が null のときは覚えない。save が false のあいだに離れたときも、覚えない(検索結果の位置など)。
 */
@Composable
internal fun rememberKeptListState(mem: ScrollMemory, key: String?, ready: Boolean, save: Boolean = true): LazyListState {
    val state = remember(key) { LazyListState() }
    val restored = remember(key) { BooleanArray(1) }
    val canSave by rememberUpdatedState(save)
    LaunchedEffect(key, ready) {
        if (key != null && ready && !restored[0]) {
            restored[0] = true
            mem[key]?.let { (i, o) -> state.scrollToItem(i, o) }
        }
    }
    DisposableEffect(key) {
        onDispose {
            // 項目が出る前に離れたとき(まだ先頭のまま)は、前に覚えた位置を消さない
            if (key != null && restored[0] && canSave) mem.put(key, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
    }
    return state
}

/** rememberKeptListState の、格子(グリッド)版。 */
@Composable
internal fun rememberKeptGridState(mem: ScrollMemory, key: String?, ready: Boolean, save: Boolean = true): LazyGridState {
    val state = remember(key) { LazyGridState() }
    val restored = remember(key) { BooleanArray(1) }
    val canSave by rememberUpdatedState(save)
    LaunchedEffect(key, ready) {
        if (key != null && ready && !restored[0]) {
            restored[0] = true
            mem[key]?.let { (i, o) -> state.scrollToItem(i, o) }
        }
    }
    DisposableEffect(key) {
        onDispose {
            if (key != null && restored[0] && canSave) mem.put(key, state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset)
        }
    }
    return state
}

/** 縦に送るだけの画面(設定のページなど)の、位置を覚える版。 */
@Composable
internal fun rememberKeptScrollState(mem: ScrollMemory, key: String): ScrollState {
    val state = remember(key) { ScrollState(mem[key]?.first ?: 0) }
    DisposableEffect(key) { onDispose { mem.put(key, state.value, 0) } }
    return state
}
