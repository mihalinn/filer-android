package local.filemanager

import android.os.Environment
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ログの画面(画面いっぱいに重ねる。設定には飛ばない。閉じると、開く前の画面にそのまま戻る)。
 * 上のタブで 動作の記録 / 異常終了。右上の歯車は、小窓・記録の続け方・デバッグモードの入り切り。
 * 丸いボタン(DebugOverlay)・設定の「ログ」から開く。
 */
@Composable
internal fun LogViewerOverlay(vm: FmViewModel) {
    if (!DebugMode.viewerOpen) return
    val pal = LocalPal.current
    val ctx = LocalContext.current
    BackHandler { DebugMode.viewerOpen = false; DebugMode.markSeen() }
    var tab by remember { mutableIntStateOf(DebugMode.viewerTab) }
    var gear by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(pal.background)
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding().navigationBarsPadding(),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.IconButton(onClick = { DebugMode.viewerOpen = false; DebugMode.markSeen() }) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowBack, Txt(R.string.player_chrome_001), tint = pal.text)
            }
            Pill(Txt(R.string.log_tab_perf), tab == 0, big = true) { tab = 0 }
            Spacer(Modifier.width(8.dp))
            Pill(Txt(R.string.log_tab_crash), tab == 1, big = true) { tab = 1 }
            Spacer(Modifier.weight(1f))
            Box {
                androidx.compose.material3.IconButton(onClick = { gear = true }) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Settings, Txt(R.string.log_tab_settings), tint = pal.text)
                }
                DropdownMenu(expanded = gear, onDismissRequest = { gear = false }) {
                    DropdownMenuItem(
                        text = { Text((if (DebugMode.overlayShown) "✓ " else "") + Txt(R.string.log_overlay_title)) },
                        onClick = { gear = false; DebugMode.overlayShown = !DebugMode.overlayShown },
                    )
                    DropdownMenuItem(
                        text = { Text((if (vm.perfLogOn) "✓ " else "") + Txt(R.string.log_keep_title)) },
                        onClick = { gear = false; vm.setPerfLog(!vm.perfLogOn) },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(Txt(R.string.log_debug_off), color = Color(0xFFD32F2F)) },
                        onClick = { gear = false; DebugMode.set(ctx, false); DebugMode.viewerOpen = false },
                    )
                }
            }
        }
        if (tab == 0) PerfLogView() else CrashLogView()
    }
}

private val stampFmt get() = SimpleDateFormat("MM/dd HH:mm:ss", Locale.JAPAN)

private fun runLabel(i: Int, f: File): String {
    val name = when (i) {
        0 -> Txt(R.string.perf_log_slot_now)
        1 -> Txt(R.string.perf_log_slot_prev1)
        else -> Txt(R.string.log_run_n, i)
    }
    val kb = (f.length() + 1023) / 1024
    return "$name  ${stampFmt.format(Date(f.lastModified()))}  ${kb}KB"
}

@Composable
private fun PerfLogView() {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var stamp by remember { mutableIntStateOf(0) }
    // ファイルの一覧・大きさ・日時の読み取りは、画面のスレッドで行わない(実機の記録で、ディスク読み取りの警告が出ていた)
    val runs by produceState(emptyList<File>(), stamp) { value = withContext(Dispatchers.IO) { PerfLog.runs() } }
    val labels by produceState(emptyList<String>(), runs) { value = withContext(Dispatchers.IO) { runs.mapIndexed { i, f -> runLabel(i, f) } } }
    var runIdx by remember { mutableIntStateOf(0) }
    var minLevel by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var cats by remember { mutableStateOf(emptySet<String>()) }
    var newestFirst by remember { mutableStateOf(true) }
    var runMenu by remember { mutableStateOf(false) }
    var moreMenu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val file = runs.getOrNull(runIdx.coerceIn(0, (runs.size - 1).coerceAtLeast(0)))
    val loaded by produceState<List<String>?>(null, file, stamp) {
        value = null
        value = withContext(Dispatchers.IO) { file?.let { PerfLog.records(it) }.orEmpty() }
    }
    val all = loaded
    // カテゴリの一覧(件数つき)。起動を替えたら、選んでいたカテゴリは外す
    val catList by produceState(emptyList<Pair<String, Int>>(), all) { value = if (all == null) emptyList() else withContext(Dispatchers.Default) { DebugLines.categories(all) } }
    LaunchedEffect(file) { cats = emptySet() }
    // 10000 行ぶんの絞り込みは、画面を止めないよう裏で行う
    val shown by produceState<List<String>?>(null, all, minLevel, query, newestFirst, cats) {
        value = if (all == null) null else withContext(Dispatchers.Default) {
            val f = DebugLines.filter(all, minLevel, query, cats)
            if (newestFirst) f else f.asReversed()
        }
    }
    val list = shown
    val listState = rememberLazyListState()
    var expanded by remember { mutableStateOf(setOf<Int>()) }
    LaunchedEffect(file, minLevel, query, newestFirst, stamp, cats) {
        expanded = emptySet()
        runCatching { listState.scrollToItem(0) }
    }
    val enabled = !list.isNullOrEmpty()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 10.dp)) {
            // 見る起動(今回・前回・…)と、右端の「︙」(更新・コピー・保存・共有・消去)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Text(
                        if (file == null) Txt(R.string.perf_log_ui_004) else (labels.getOrNull(runIdx.coerceIn(0, (runs.size - 1).coerceAtLeast(0))) ?: "") + "  ▾",
                        fontSize = 13.sp, color = pal.text, maxLines = 1,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(pal.surface).border(1.dp, pal.divider, RoundedCornerShape(8.dp))
                            .clickable(enabled = runs.isNotEmpty()) { runMenu = true }.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                    DropdownMenu(expanded = runMenu, onDismissRequest = { runMenu = false }) {
                        runs.forEachIndexed { i, _ ->
                            DropdownMenuItem(text = { Text(labels.getOrNull(i) ?: "", fontSize = 13.sp) }, onClick = { runIdx = i; runMenu = false })
                        }
                    }
                }
                Box {
                    androidx.compose.material3.IconButton(onClick = { moreMenu = true }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.MoreVert, Txt(R.string.player_chrome_002), tint = pal.text)
                    }
                    DropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        DropdownMenuItem(text = { Text(Txt(R.string.perf_log_ui_006)) }, onClick = { moreMenu = false; stamp++ })
                        DropdownMenuItem(enabled = enabled, text = { Text(Txt(R.string.perf_log_ui_007)) }, onClick = {
                            moreMenu = false
                            clip.setText(AnnotatedString(copyText(ctx, list.orEmpty(), newestFirst)))
                            Toast.makeText(ctx, Txt(R.string.log_copied), Toast.LENGTH_SHORT).show()
                        })
                        DropdownMenuItem(enabled = enabled, text = { Text(Txt(R.string.log_share)) }, onClick = {
                            moreMenu = false
                            shareText(ctx, copyText(ctx, list.orEmpty(), newestFirst, limit = SHARE_LIMIT))
                        })
                        DropdownMenuItem(enabled = enabled, text = { Text(Txt(R.string.log_save)) }, onClick = {
                            moreMenu = false
                            Toast.makeText(ctx, saveToDownloads(ctx, list.orEmpty(), newestFirst), Toast.LENGTH_LONG).show()
                        })
                        DropdownMenuItem(enabled = runs.isNotEmpty(), text = { Text(Txt(R.string.perf_log_ui_008), color = Color(0xFFD32F2F)) }, onClick = { moreMenu = false; confirm = true })
                    }
                }
            }
            // 検索(右の × で消す)
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text(Txt(R.string.perf_log_f_search), fontSize = 13.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp),
                trailingIcon = if (query.isEmpty()) null else ({
                    androidx.compose.material3.IconButton(onClick = { query = "" }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.Close, null, tint = pal.subText)
                    }
                }),
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
            Spacer(Modifier.height(6.dp))
            // 重要度と並び順
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Pill(Txt(R.string.perf_log_f_all), minLevel == 0) { minLevel = 0 }
                Pill(Txt(R.string.perf_log_f_warn), minLevel == 1) { minLevel = 1 }
                Pill(Txt(R.string.perf_log_f_err), minLevel == 2) { minLevel = 2 }
                Pill(Txt(if (newestFirst) R.string.log_order_new else R.string.log_order_old), false) { newestFirst = !newestFirst }
            }
            // カテゴリ(複数選べる。何も選ばなければ全部)
            if (catList.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(Txt(R.string.log_cat_all), cats.isEmpty()) { cats = emptySet() }
                    for ((c, n) in catList) {
                        Pill("$c $n", c in cats) { cats = if (c in cats) cats - c else cats + c }
                    }
                }
            }
            Text(
                if (list == null) Txt(R.string.log_loading) else Txt(R.string.perf_log_count, list.size, all?.size ?: 0),
                fontSize = 11.sp, color = pal.subText, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
        }
        // 全文(画面の残りいっぱい)。1 件を押すと広がって、続き・この行をコピー・このカテゴリだけ、が出る
        when {
            list == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = pal.accent) }
            list.isEmpty() -> Text(Txt(R.string.perf_log_ui_004), fontSize = 14.sp, color = pal.subText, modifier = Modifier.padding(16.dp))
            else -> Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().background(pal.surface), state = listState, contentPadding = PaddingValues(vertical = 4.dp)) {
                    items(list.size, key = { it }) { i ->
                        val rec = list[i]
                        LogEntryRow(
                            record = rec, query = query, expanded = i in expanded,
                            onToggle = { expanded = if (i in expanded) expanded - i else expanded + i },
                            onCopy = {
                                clip.setText(AnnotatedString(rec))
                                Toast.makeText(ctx, Txt(R.string.log_copied_one), Toast.LENGTH_SHORT).show()
                            },
                            onOnlyCategory = { c -> cats = setOf(c) },
                        )
                        androidx.compose.material3.HorizontalDivider(color = pal.divider.copy(alpha = 0.4f))
                    }
                }
                // 先頭・末尾へ
                Column(Modifier.align(Alignment.BottomEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScrollButton(androidx.compose.material.icons.Icons.Default.KeyboardArrowUp, Txt(R.string.log_scroll_top)) { scope.launch { listState.scrollToItem(0) } }
                    ScrollButton(androidx.compose.material.icons.Icons.Default.KeyboardArrowDown, Txt(R.string.log_scroll_bottom)) { scope.launch { listState.scrollToItem(list.size - 1) } }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(Txt(R.string.perf_log_ui_009)) },
            text = { Text(Txt(R.string.perf_log_ui_010)) },
            confirmButton = { TextButton(onClick = { PerfLog.clear(); stamp++; runIdx = 0; confirm = false }) { Text(Txt(R.string.perf_log_ui_011)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(Txt(R.string.perf_log_ui_012)) } },
        )
    }
}

@Composable
private fun ScrollButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val pal = LocalPal.current
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(pal.accent.copy(alpha = 0.9f)),
    ) { androidx.compose.material3.Icon(icon, description, tint = pal.onAccent) }
}

/** 共有で渡せる文字の上限(Intent で渡せる大きさに限りがあるため、新しい側の約 150KB まで)。 */
private const val SHARE_LIMIT = 150_000

private fun shareText(ctx: android.content.Context, text: String) {
    runCatching {
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
        ctx.startActivity(android.content.Intent.createChooser(i, Txt(R.string.log_share)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** クリップボードは大きすぎると渡せないので、上限(約 600KB)まででコピーする。 */
private fun copyText(ctx: android.content.Context, list: List<String>, newestFirst: Boolean, limit: Int = 600_000): String {
    val sb = StringBuilder(DebugMode.header(ctx)).append("\n")
    val cut = if (newestFirst) list else list.asReversed()
    var used = 0
    val picked = ArrayList<String>()
    for (r in cut) {
        used += r.length + 1
        if (used > limit) break
        picked.add(r)
    }
    sb.append(if (newestFirst) picked.joinToString("\n") else picked.asReversed().joinToString("\n"))
    return sb.toString()
}

/** 表示している分を、ダウンロードのフォルダに文字のファイルとして書き出す(全部、大きさの上限なし)。 */
private fun saveToDownloads(ctx: android.content.Context, list: List<String>, newestFirst: Boolean): String = runCatching {
    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    dir.mkdirs()
    val name = "filer_log_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".txt"
    val f = File(dir, name)
    f.bufferedWriter().use { w ->
        w.write(DebugMode.header(ctx)); w.write("\n")
        // 画面に出ている並びのまま書く
        for (r in list) { w.write(r); w.write("\n") }
    }
    Txt(R.string.log_saved, f.absolutePath)
}.getOrElse { Txt(R.string.log_save_failed, it.message ?: "") }

@Composable
private fun CrashLogView() {
    val ctx = LocalContext.current
    val pal = LocalPal.current
    val clip = LocalClipboardManager.current
    var stamp by remember { mutableIntStateOf(0) }
    // OS への問い合わせと大きな記録の読み取りを含むので、画面のスレッドでは読まない
    val loadedEntries by produceState<List<CrashLog.Entry>?>(null, stamp) { value = withContext(Dispatchers.IO) { CrashLog.entries(ctx) } }
    val entries = loadedEntries ?: emptyList()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { CrashLog.markSeen(ctx) } }
    val full = remember(entries) { entries.joinToString("\n\n") { "【${CrashLog.stamp(it.time)}  ${it.kind}】\n${it.body}".trimEnd() } }
    var confirm by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(8.dp)
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 10.dp)) {
            Text(Txt(R.string.about_ui_036), fontSize = 12.sp, color = pal.subText)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(enabled = entries.isNotEmpty(), onClick = {
                    clip.setText(AnnotatedString(full))
                    Toast.makeText(ctx, Txt(R.string.log_copied), Toast.LENGTH_SHORT).show()
                }) { Text(Txt(R.string.about_ui_038)) }
                TextButton(enabled = entries.isNotEmpty(), onClick = { confirm = true }) { Text(Txt(R.string.about_ui_039)) }
            }
        }
        if (loadedEntries == null) {
            Unit
        } else if (entries.isEmpty()) {
            Text(Txt(R.string.about_ui_035), fontSize = 14.sp, color = pal.subText, modifier = Modifier.padding(16.dp))
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(entries) { e ->
                    Column(Modifier.fillMaxWidth().clip(shape).background(pal.surface).border(1.dp, pal.divider, shape).padding(10.dp)) {
                        Text(e.kind, fontSize = 14.sp, color = pal.text, fontWeight = FontWeight.Bold)
                        Text(CrashLog.stamp(e.time), fontSize = 12.sp, color = pal.subText)
                        if (e.body.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(e.body.trim(), fontSize = 10.sp, lineHeight = 13.sp, fontFamily = FontFamily.Monospace, color = pal.text)
                        }
                    }
                }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(Txt(R.string.about_ui_040)) },
            text = { Text(Txt(R.string.about_ui_041)) },
            confirmButton = { TextButton(onClick = { CrashLog.clear(ctx); stamp++; confirm = false }) { Text(Txt(R.string.about_ui_042)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(Txt(R.string.about_ui_043)) } },
        )
    }
}

@Composable
private fun Pill(text: String, selected: Boolean, big: Boolean = false, onClick: () -> Unit) {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(if (big) 10.dp else 12.dp)
    Text(
        text, fontSize = if (big) 14.sp else 12.sp, color = if (selected) pal.onAccent else pal.text,
        modifier = Modifier.clip(shape).background(if (selected) pal.accent else pal.surface)
            .border(1.dp, pal.divider, shape).clickable(onClick = onClick).padding(horizontal = if (big) 16.dp else 10.dp, vertical = if (big) 8.dp else 5.dp),
    )
}
