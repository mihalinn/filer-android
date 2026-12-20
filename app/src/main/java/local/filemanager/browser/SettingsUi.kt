package local.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.Info
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 設定の画面。最初の画面は分類だけを並べ、押すと中に入る(項目が増えても、最初の画面が長くならないように)。
 * 項目を足すときは、合う分類の画面に置く。よく変える設定(並べ替え・隠しファイル・テーマなど)は、一覧の右上の「表示設定」にもある。
 */
@Composable
internal fun SettingsScreen(vm: FmViewModel, s: Screen.Settings) {
    // 下のページへ進んで戻ったとき、最初のページが先頭へ戻らないよう、ページごとに位置を覚える
    val scroll = rememberKeptScrollState(vm.scrollMemory, ScrollMemory.settingsKey(s.page))
    androidx.compose.runtime.CompositionLocalProvider(LocalSettingsScroll provides scroll) { SettingsPageBody(vm, s) }
}

private val LocalSettingsScroll = androidx.compose.runtime.compositionLocalOf<androidx.compose.foundation.ScrollState?> { null }

@Composable
private fun SettingsPageBody(vm: FmViewModel, s: Screen.Settings) {
    when (s.page) {
        SettingsPage.MAIN -> SettingsMain(vm)
        SettingsPage.LIST -> ListPage(vm)
        SettingsPage.LOOK -> LookPage(vm)
        SettingsPage.VIEWER -> ViewerPage(vm)
        SettingsPage.BACKUP -> BackupPage(vm)
        SettingsPage.UPDATE -> UpdatePage(vm)
        SettingsPage.HELP -> HelpPage(vm)
        SettingsPage.ABOUT -> AboutPage(vm)
        SettingsPage.LICENSES -> LicensesPage()
        SettingsPage.FORMATS -> FormatsPage()
    }
}

/** 設定の中の 1 画面の土台(縦に送れる)。 */
@Composable
private fun SettingsColumn(content: @Composable () -> Unit) {
    val pal = LocalPal.current
    // ページの位置の記憶(SettingsScreen が渡す)。無ければ、覚えない普通の状態
    val scroll = LocalSettingsScroll.current ?: rememberScrollState()
    Column(Modifier.fillMaxSize().background(pal.background).verticalScroll(scroll)) {
        content()
        Spacer(Modifier.height(24.dp))
    }
}

/** 最初の画面。分類と、いまの状態を並べる。 */
@Composable
private fun SettingsMain(vm: FmViewModel) {
    val ctx = LocalContext.current
    SettingsColumn {
        Group(Txt(R.string.settings_ui_010)) {
            val order = Txt(if (vm.sortAsc) R.string.settings_ui_013 else R.string.settings_ui_014)
            CategoryRow(Icons.Default.ViewList, Txt(R.string.settings_cat_list), Txt(R.string.settings_sum_2, vm.sortKey.label, order)) { vm.openSettings(SettingsPage.LIST) }

            val theme = Txt(when (vm.themeMode) { "light" -> R.string.settings_ui_018; "dark" -> R.string.settings_ui_019; else -> R.string.settings_ui_020 })
            val saved = Languages.saved(ctx)
            val language = Languages.supported.firstOrNull { it.tag == saved }?.name ?: Txt(R.string.settings_language_system)
            CategoryRow(Icons.Default.Palette, Txt(R.string.settings_cat_look), Txt(R.string.settings_sum_3, theme, ThemeColor.of(vm.themeColor).label, language)) { vm.openSettings(SettingsPage.LOOK) }

            val colors = Txt(when (vm.viewerTheme) { "dark" -> R.string.settings_ui_023; "light" -> R.string.settings_ui_024; else -> R.string.settings_ui_025 })
            CategoryRow(Icons.Default.Image, Txt(R.string.settings_cat_viewer), Txt(R.string.settings_sum_viewer, colors, vm.viewerFontSp)) { vm.openSettings(SettingsPage.VIEWER) }

            CategoryRow(Icons.Default.Home, Txt(R.string.settings_ui_032), Txt(R.string.settings_ui_033), last = true) { vm.goHome(); vm.homeEditing = true }
        }
        Group(Txt(R.string.settings_group_data)) {
            CategoryRow(Icons.Default.Dns, Txt(R.string.settings_ui_035), if (vm.remotes.isEmpty()) Txt(R.string.settings_ui_036) else Txt.n(R.plurals.settings_remotes_count, vm.remotes.size)) { vm.openNetwork() }
            CategoryRow(Icons.Default.Delete, Txt(R.string.settings_ui_037), FileOps.formatSize(vm.trashSize)) { vm.openTrash() }
            CategoryRow(Icons.Default.SettingsBackupRestore, Txt(R.string.settings_backup_group), Txt(R.string.settings_cat_backup_sub), last = true) { vm.openSettings(SettingsPage.BACKUP) }
        }
        Group(Txt(R.string.settings_group_app)) {
            val st = vm.updater.status
            val newer = st is UpdateStatus.Available || st is UpdateStatus.Ready || st is UpdateStatus.Downloading
            CategoryRow(
                Icons.Default.SystemUpdate, Txt(R.string.settings_ui_038),
                if (newer) Txt(R.string.update_ui_022) else Txt(R.string.update_ui_004, vm.updater.currentVersion),
                mark = newer,
            ) { vm.openSettings(SettingsPage.UPDATE) }
            SwitchRow(Txt(R.string.debug_mode_title), DebugMode.enabled, subtitle = Txt(R.string.debug_mode_sub)) { DebugMode.set(ctx, !DebugMode.enabled) }
            HorizontalDivider(color = LocalPal.current.divider)
            // ログの設定・全文・異常終了の記録は、ここ 1 か所にまとめた。デバッグモードがオンの間だけ出す
            if (DebugMode.enabled) {
                // 異常終了の記録は OS への問い合わせと大きな記録の読み取りを含むので、画面のスレッドでは読まない
                val crash by produceState(Triple(emptyList<CrashLog.Entry>(), false, 0)) {
                    value = withContext(Dispatchers.IO) { val e = CrashLog.entries(ctx); Triple(e, CrashLog.hasUnseen(ctx, e), PerfLog.runs().size) }
                }
                val (crashRows, crashUnseen, runs) = crash
                CategoryRow(
                    Icons.Default.BugReport, Txt(R.string.settings_log_title),
                    Txt(R.string.settings_log_sum, runs, crashRows.size),
                    warn = crashUnseen && crashRows.isNotEmpty(),
                ) {
                    // ログの画面は 1 つ(画面いっぱいに重ねる。閉じるとここに戻る)。見ていない異常終了があれば、そのタブから開く
                    DebugMode.openViewer(if (crashUnseen && crashRows.isNotEmpty()) 1 else 0)
                }
            }
            CategoryRow(Icons.Default.Feedback, Txt(R.string.settings_cat_help), Txt(R.string.settings_cat_help_sub)) { vm.openSettings(SettingsPage.HELP) }
            CategoryRow(Icons.Default.Info, Txt(R.string.settings_ui_048), Txt(R.string.settings_app_version, vm.updater.currentVersion), last = true) { vm.openSettings(SettingsPage.ABOUT) }
        }
    }
}

/** ファイルの一覧の並び順と、表示する内容。 */
@Composable
private fun ListPage(vm: FmViewModel) {
    val pal = LocalPal.current
    SettingsColumn {
        Group(Txt(R.string.settings_group_order)) {
            SegmentRow(Txt(R.string.settings_ui_011), SortKey.entries.map { it.label }, SortKey.entries.indexOf(vm.sortKey)) { vm.setSort(SortKey.entries[it], vm.sortAsc) }
            HorizontalDivider(color = pal.divider)
            SegmentRow(Txt(R.string.settings_ui_012), listOf(Txt(R.string.settings_ui_013), Txt(R.string.settings_ui_014)), if (vm.sortAsc) 0 else 1) { vm.setSort(vm.sortKey, it == 0) }
        }
        Group(Txt(R.string.settings_ui_010)) {
            SwitchRow(Txt(R.string.settings_ui_015), vm.showHidden) { vm.toggleHidden() }
            HorizontalDivider(color = pal.divider)
            SwitchRow(Txt(R.string.settings_list_time), vm.listTime) { vm.toggleListTime() }
            HorizontalDivider(color = pal.divider)
            SwitchRow(Txt(R.string.settings_ui_016), vm.nasThumbs) { vm.toggleNasThumbs() }
            HorizontalDivider(color = pal.divider)
            SegmentRow(Txt(R.string.settings_grid_cols), listOf(Txt(R.string.settings_grid_cols_auto), "2", "3", "4", "5", "6"), if (vm.gridCols in 2..6) vm.gridCols - 1 else 0) { vm.changeGridCols(if (it == 0) 0 else it + 1) }
        }
    }
}

/** テーマ・テーマカラー・言語。 */
@Composable
private fun LookPage(vm: FmViewModel) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    SettingsColumn {
        Group(Txt(R.string.settings_group_theme)) {
            val themes = listOf("light", "dark", "system")
            SegmentRow(Txt(R.string.settings_ui_017), listOf(Txt(R.string.settings_ui_018), Txt(R.string.settings_ui_019), Txt(R.string.settings_ui_020)), themes.indexOf(vm.themeMode).coerceAtLeast(0)) { vm.changeTheme(themes[it]) }
            HorizontalDivider(color = pal.divider)
            ThemeColorRow(vm.themeColor) { vm.changeThemeColor(it) }
        }
        Group(Txt(R.string.settings_language)) {
            // 言語は、このアプリの中で選ぶ(選ぶと画面を作り直して、すぐ反映する)。「端末に合わせる」が初期値
            var lang by remember { mutableStateOf(Languages.saved(ctx)) }
            val langs = Languages.supported
            SegmentRow(
                Txt(R.string.settings_language),
                listOf(Txt(R.string.settings_language_system)) + langs.map { it.name },
                if (lang.isEmpty()) 0 else langs.indexOfFirst { it.tag == lang } + 1,
            ) { i ->
                val tag = if (i == 0) "" else langs[i - 1].tag
                if (tag != lang) {
                    lang = tag
                    Languages.change(ctx, tag)
                    ctx.findActivity()?.recreate()
                }
            }
        }
    }
}

/** ファイルを開いた画面の設定。 */
@Composable
private fun ViewerPage(vm: FmViewModel) {
    val pal = LocalPal.current
    SettingsColumn {
        Group(Txt(R.string.settings_ui_021)) {
            val viewerThemes = listOf("dark", "light", "app")
            SegmentRow(Txt(R.string.settings_ui_022), listOf(Txt(R.string.settings_ui_023), Txt(R.string.settings_ui_024), Txt(R.string.settings_ui_025)), viewerThemes.indexOf(vm.viewerTheme).coerceAtLeast(0)) { vm.changeViewerTheme(viewerThemes[it]) }
            HorizontalDivider(color = pal.divider)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Txt(R.string.settings_ui_026), fontSize = 16.sp, color = pal.text)
                    Text(Txt(R.string.settings_ui_027), fontSize = 12.sp, color = pal.subText)
                }
                TextButton(onClick = { vm.changeViewerFontSp(vm.viewerFontSp - 1) }, enabled = vm.viewerFontSp > VIEWER_FONT_MIN) { Text("−", fontSize = 20.sp) }
                Text("${vm.viewerFontSp}", fontSize = 16.sp, color = pal.text)
                TextButton(onClick = { vm.changeViewerFontSp(vm.viewerFontSp + 1) }, enabled = vm.viewerFontSp < VIEWER_FONT_MAX) { Text("+", fontSize = 20.sp) }
            }
            HorizontalDivider(color = pal.divider)
            SegmentRow(Txt(R.string.settings_ui_028), listOf(Txt(R.string.settings_ui_029), Txt(R.string.settings_ui_030)), if (vm.comicRtl) 0 else 1) { if ((it == 0) != vm.comicRtl) vm.toggleComicRtl() }
        }
        PdfPasswordSetting()
    }
}

/** 保存した PDF のパスワードの管理。名前と日付だけを出し、パスワードそのものは画面に出さない。 */
@Composable
private fun PdfPasswordSetting() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val pal = LocalPal.current
    var entries by remember { mutableStateOf(PdfPasswordStore.load(ctx).entries) }
    var open by remember { mutableStateOf(false) }
    Group(Txt(R.string.settings_pdfpw_group)) {
        LinkRow(
            Txt(R.string.settings_pdfpw_title),
            if (entries.isEmpty()) Txt(R.string.settings_pdfpw_none) else Txt(R.string.settings_pdfpw_count, entries.size),
        ) { entries = PdfPasswordStore.load(ctx).entries; open = true }
    }
    if (open) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(Txt(R.string.settings_pdfpw_title)) },
            text = {
                Column {
                    Text(Txt(R.string.settings_pdfpw_note), fontSize = 12.sp, color = pal.subText)
                    if (entries.isEmpty()) {
                        Text(Txt(R.string.settings_pdfpw_none), fontSize = 14.sp, color = pal.text, modifier = Modifier.padding(top = 12.dp))
                    } else {
                        androidx.compose.foundation.lazy.LazyColumn(Modifier.padding(top = 8.dp)) {
                            items(entries.size) { i ->
                                val e = entries[i]
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(e.name.ifEmpty { "PDF" }, fontSize = 15.sp, color = pal.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(savedDate(e.savedAt), fontSize = 12.sp, color = pal.subText)
                                    }
                                    TextButton(onClick = {
                                        PdfPasswordStore.remove(ctx, e.key)
                                        entries = PdfPasswordStore.load(ctx).entries
                                    }) { Text(Txt(R.string.settings_pdfpw_delete)) }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text(Txt(R.string.settings_pdfpw_close)) } },
            dismissButton = {
                if (entries.isNotEmpty()) TextButton(onClick = { PdfPasswordStore.clear(ctx); entries = emptyList() }) { Text(Txt(R.string.settings_pdfpw_clear)) }
            },
        )
    }
}

@Composable
private fun BackupPage(vm: FmViewModel) {
    SettingsColumn {
        Group(null) {
            LinkRow(Txt(R.string.settings_backup_export), Txt(R.string.settings_backup_export_sub)) { vm.backup.startExport() }
            LinkRow(Txt(R.string.settings_backup_import), Txt(R.string.settings_backup_import_sub)) { vm.startBackupImport() }
        }
    }
}

@Composable
private fun UpdatePage(vm: FmViewModel) {
    SettingsColumn { Group(null) { UpdateSettings(vm.updater) } }
}

/** 不具合の報告・要望。 */
@Composable
private fun HelpPage(vm: FmViewModel) {
    var report by remember { mutableStateOf<Boolean?>(null) }
    SettingsColumn {
        Group(null) {
            LinkRow(Txt(R.string.settings_ui_040), Txt(R.string.settings_ui_041)) { report = true }
            LinkRow(Txt(R.string.settings_ui_042), Txt(R.string.settings_ui_043)) { report = false }
            LinkRow(Txt(R.string.settings_ui_044), Txt(R.string.settings_ui_045)) { vm.openUrl("${vm.updater.repoUrl}/issues") }
        }
    }
    report?.let { bug -> ReportDialog(vm, bug) { report = null } }
}

/** バージョン、対応形式、ライセンスなど。 */
@Composable
private fun AboutPage(vm: FmViewModel) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val version = vm.updater.currentVersion
    SettingsColumn {
        Group(null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(Txt(R.string.settings_app_version, version), style = MaterialTheme.typography.titleMedium, color = pal.text)
                Text(Txt(R.string.settings_ui_051), fontSize = 13.sp, color = pal.subText)
                Text(Credits.COPYRIGHT, fontSize = 13.sp, color = pal.subText)
                if (Credits.SOURCE_URL.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(Txt(R.string.settings_source_code, Credits.SOURCE_URL), fontSize = 13.sp, color = pal.text)
                }
            }
            HorizontalDivider(color = pal.divider)
            LinkRow(Txt(R.string.settings_ui_052), Txt(R.string.settings_ui_053)) { vm.openSettings(SettingsPage.FORMATS) }
            LinkRow(Txt(R.string.settings_ui_054), Txt.n(R.plurals.settings_licenses_count, Credits.list.size)) { vm.openSettings(SettingsPage.LICENSES) }
            LinkRow(Txt(R.string.settings_onboarding_again), Txt(R.string.settings_onboarding_again_sub)) { vm.restartOnboarding() }
        }
    }
}

@Composable
private fun LicensesPage() {
    val pal = LocalPal.current
    var shown by remember { mutableStateOf<Credit?>(null) }
    val open = shown
    androidx.activity.compose.BackHandler(enabled = open != null) { shown = null }
    if (open != null) {
        LicenseDetail(open)
        return
    }
    val shape = RoundedCornerShape(10.dp)
    LazyColumn(
        Modifier.fillMaxSize().background(pal.background),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Text(
                Txt(R.string.settings_ui_057),
                Modifier.padding(start = 6.dp, top = 2.dp, bottom = 4.dp), fontSize = 13.sp, color = pal.subText,
            )
        }
        items(Credits.list) { c ->
            Row(
                Modifier.fillMaxWidth().clip(shape).background(pal.surface).border(1.dp, pal.divider, shape)
                    .clickable { shown = c }.padding(start = 12.dp, end = 8.dp, top = 9.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(c.name, fontSize = 15.sp, color = pal.text)
                    Spacer(Modifier.height(4.dp))
                    LicenseTag(c.license)
                }
                Icon(Icons.Default.ChevronRight, null, tint = pal.subText)
            }
        }
    }
}
@Composable
private fun Group(title: String?, content: @Composable () -> Unit) {
    val pal = LocalPal.current
    // 見出しなし(null)は、上のバーの題名だけで中身が分かる画面
    if (title == null) Spacer(Modifier.height(10.dp))
    else Text(title, Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = pal.accent)
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).clip(shape).background(pal.surface).border(1.dp, pal.divider, shape)) { content() }
}

/** 横に並んだ選択肢から 1 つ選ぶ行(ホームの「1行に並べる数」やドロワーの切り替えと同じ見た目)。 */
@Composable
internal fun SegmentRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(title, Modifier.padding(start = 4.dp, bottom = 4.dp), fontSize = 13.sp, color = pal.subText)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(pal.tileBg).padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            options.forEachIndexed { i, label ->
                val on = i == selected
                Box(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (on) pal.accent else Color.Transparent).clickable { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label, fontSize = 13.sp, maxLines = 1,
                        color = if (on) pal.onAccent else pal.text,
                        fontWeight = if (on) FontWeight.Bold else null,
                    )
                }
            }
        }
    }
}
/** テーマカラーを選ぶ行。丸い見本(バーの色と差し色)を並べ、選んでいるものに枠を付ける。 */

@Composable
internal fun ThemeColorRow(selected: String, onSelect: (String) -> Unit) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(Txt(R.string.settings_ui_058), Modifier.padding(start = 4.dp, bottom = 6.dp), fontSize = 13.sp, color = pal.subText)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            ThemeColor.entries.forEach { c ->
                val on = c.id == selected
                // 見本はライトの色で描く(ダークでも、どんな色か分かるように)
                val sample = palOf(c, false)
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { onSelect(c.id) }.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .border(if (on) 3.dp else 1.dp, if (on) pal.accent else pal.divider, androidx.compose.foundation.shape.CircleShape),
                    ) {
                        Box(Modifier.weight(1f).fillMaxSize().background(sample.topBar))
                        Box(Modifier.weight(1f).fillMaxSize().background(sample.accent))
                    }
                    Text(
                        c.label, Modifier.padding(top = 4.dp), fontSize = 12.sp, maxLines = 1,
                        color = if (on) pal.accent else pal.text, fontWeight = if (on) FontWeight.Bold else null,
                    )
                }
            }
        }
    }
}

/** 入り切りの行。 */
@Composable
internal fun SwitchRow(label: String, checked: Boolean, subtitle: String? = null, enabled: Boolean = true, onToggle: () -> Unit) {
    val pal = LocalPal.current
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, onClick = onToggle)
            .padding(start = 16.dp, end = 12.dp, top = if (subtitle == null) 2.dp else 8.dp, bottom = if (subtitle == null) 2.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, fontSize = 16.sp, color = pal.text)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = pal.subText)
        }
        Switch(checked = checked, onCheckedChange = { onToggle() }, enabled = enabled)
    }
}
/** 最初の画面の分類の行。アイコン・名前・いまの状態。mark は右の丸い目印(更新あり)、warn は注意の色。 */
@Composable
private fun CategoryRow(icon: ImageVector, title: String, summary: String, mark: Boolean = false, warn: Boolean = false, last: Boolean = false, onClick: () -> Unit) {
    val pal = LocalPal.current
    val error = MaterialTheme.colorScheme.error
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 14.dp, end = 8.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (warn) error else pal.accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = if (warn) error else pal.text)
            Text(summary, fontSize = 12.sp, color = pal.subText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (mark) Box(Modifier.padding(end = 4.dp).size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(pal.accent))
        Icon(Icons.Default.ChevronRight, null, tint = pal.subText)
    }
    if (!last) HorizontalDivider(Modifier.padding(start = 52.dp), color = pal.divider)
}

/** 押すと別の画面・ダイアログが開く行。warn は注意の色(異常終了の記録)。enabled が false のときは灰色で押せない。 */
@Composable
private fun LinkRow(title: String, subtitle: String? = null, warn: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.4f).clickable(enabled = enabled, onClick = onClick).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, color = if (warn) MaterialTheme.colorScheme.error else pal.text)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = pal.subText)
        }
        Icon(Icons.Default.ChevronRight, null, tint = pal.subText)
    }
    HorizontalDivider(color = pal.divider)
}

