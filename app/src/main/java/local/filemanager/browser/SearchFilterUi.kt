package local.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 検索の「種類」の選択肢(null=すべて)。「その他」は絞り込みに出さない。 */
private val SEARCH_KINDS: List<FileKind?> = listOf(
    null, FileKind.FOLDER, FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO, FileKind.DOCUMENT, FileKind.ARCHIVE, FileKind.APK,
)

private fun kindLabel(k: FileKind?): String = Txt(
    when (k) {
        null -> R.string.search_kind_all
        FileKind.FOLDER -> R.string.search_kind_folder
        FileKind.IMAGE -> R.string.search_kind_image
        FileKind.VIDEO -> R.string.search_kind_video
        FileKind.AUDIO -> R.string.search_kind_audio
        FileKind.DOCUMENT -> R.string.search_kind_document
        FileKind.ARCHIVE -> R.string.search_kind_archive
        FileKind.APK -> R.string.search_kind_apk
        FileKind.OTHER -> R.string.search_kind_all
    },
)

/** 検索バーの下に出す、種類・更新日・大きさの絞り込みと、結果の件数。 */
@Composable
internal fun SearchFilterBar(vm: FmViewModel, showKind: Boolean = true) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().background(pal.surface)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 分類の一覧(すでに種類で分かれている)では、種類の絞り込みは出さない
            if (showKind) FilterMenu(
                title = Txt(R.string.search_kind_title),
                active = vm.searchKind != null,
                current = kindLabel(vm.searchKind),
                options = SEARCH_KINDS.map { kindLabel(it) },
                selected = SEARCH_KINDS.indexOf(vm.searchKind),
                onSelect = { vm.changeSearchKind(SEARCH_KINDS[it]) },
            )
            FilterMenu(
                title = Txt(R.string.search_age_title),
                active = vm.searchAge != SearchAge.ANY,
                current = Txt(vm.searchAge.labelRes),
                options = SearchAge.entries.map { Txt(it.labelRes) },
                selected = vm.searchAge.ordinal,
                onSelect = { vm.changeSearchAge(SearchAge.entries[it]) },
            )
            FilterMenu(
                title = Txt(R.string.search_size_title),
                active = vm.searchSize != SearchSize.ANY,
                current = Txt(vm.searchSize.labelRes),
                options = SearchSize.entries.map { Txt(it.labelRes) },
                selected = vm.searchSize.ordinal,
                onSelect = { vm.changeSearchSize(SearchSize.entries[it]) },
            )
        }
        if (vm.results.isNotEmpty()) {
            Text(
                Txt.n(R.plurals.search_result_count, vm.results.size),
                Modifier.padding(horizontal = 14.dp).padding(bottom = if (vm.searchTruncated) 0.dp else 6.dp),
                fontSize = 12.sp, color = pal.subText,
            )
            if (vm.searchTruncated) {
                Text(
                    Txt(R.string.search_limit_note, SEARCH_LIMIT),
                    Modifier.padding(horizontal = 14.dp).padding(bottom = 6.dp), fontSize = 12.sp, color = pal.subText,
                )
            }
        }
    }
}

/** 押すと選択肢が開く小さなボタン。選んでいるときは色が付き、「種類: 画像」のように値も出る。 */
@Composable
private fun FilterMenu(title: String, active: Boolean, current: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val pal = LocalPal.current
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(16.dp))
                .background(if (active) pal.accent else pal.tileBg)
                .clickable { open = true }
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (active) "$title: $current" else title,
                fontSize = 13.sp, maxLines = 1,
                color = if (active) pal.onAccent else pal.text,
                fontWeight = if (active) FontWeight.Bold else null,
            )
            Icon(Icons.Default.ArrowDropDown, null, tint = if (active) pal.onAccent else pal.subText)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, label ->
                DropdownMenuItem(
                    text = { Text(label, fontWeight = if (i == selected) FontWeight.Bold else null) },
                    trailingIcon = { if (i == selected) Icon(Icons.Default.Check, null) },
                    onClick = { open = false; onSelect(i) },
                )
            }
        }
    }
}
