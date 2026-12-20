package local.filemanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface Pending {
    data class Delete(val count: Int, val toTrash: Boolean) : Pending
    data class Rename(val item: FileItem) : Pending
    data object NewFolder : Pending
    /** 新しいファイル: 名前を入れる(kind=TEXT は「新しいテキストファイル」)。 */
    data class NewFile(val kind: NewFileKind) : Pending
    /** 新しいファイル: 種類を選ぶ。 */
    data object NewFileKinds : Pending
    data object Display : Pending
    data object EmptyTrash : Pending
    data class Zip(val suggested: String) : Pending
    data class Details(val items: List<FileItem>) : Pending
    data class EditRemote(val existing: RemoteConfig?) : Pending
    data class DeleteRemote(val remote: RemoteConfig) : Pending
}

@Composable
internal fun PendingDialogs(p: Pending?, vm: FmViewModel, next: (Pending) -> Unit = {}, dismiss: () -> Unit) {
    when (p) {
        null -> {}
        is Pending.Delete -> ConfirmDialog(
            title = if (p.toTrash) Txt(R.string.dialogs_001) else Txt(R.string.dialogs_002),
            text = if (p.toTrash) Txt.n(R.plurals.confirm_trash_text, p.count)
            else Txt.n(R.plurals.confirm_delete_text, p.count),
            okLabel = if (p.toTrash) Txt(R.string.dialogs_003) else Txt(R.string.dialogs_004),
            dismiss = dismiss,
        ) { vm.deleteSelected() }
        is Pending.Rename -> TextInputDialog(Txt(R.string.dialogs_005), p.item.name, Txt(R.string.dialogs_006), dismiss) { vm.renameSelected(it) }
        Pending.NewFolder -> TextInputDialog(Txt(R.string.dialogs_007), "", Txt(R.string.dialogs_008), dismiss) { vm.newFolder(it) }
        is Pending.NewFile -> TextInputDialog(Txt(R.string.new_file_title, Txt(p.kind.labelRes)), NewFiles.defaultName(p.kind), Txt(R.string.dialogs_008), dismiss) { vm.newFile(it, p.kind) }
        Pending.NewFileKinds -> NewFileKindDialog(dismiss) { next(Pending.NewFile(it)) }
        is Pending.Zip -> TextInputDialog(Txt(R.string.dialogs_009), p.suggested, Txt(R.string.dialogs_010), dismiss) { vm.zipSelected(it) }
        Pending.Display -> DisplayDialog(vm, dismiss)
        Pending.EmptyTrash -> ConfirmDialog(Txt(R.string.dialogs_011), Txt(R.string.dialogs_012), Txt(R.string.dialogs_013), dismiss) { vm.emptyTrash() }
        is Pending.Details -> DetailsDialog(vm, p.items, dismiss)
        is Pending.EditRemote -> RemoteEditDialog(vm, p.existing, dismiss)
        is Pending.DeleteRemote -> ConfirmDialog(
            Txt(R.string.dialogs_014), Txt(R.string.confirm_remote_text, p.remote.name), Txt(R.string.dialogs_015), dismiss,
        ) { vm.deleteRemote(p.remote.id) }
    }
}

/** 貼り付け先に同じ名前があるとき。上書き / スキップ / 両方残す を選ぶ。 */
@Composable
internal fun ConflictDialog(vm: FmViewModel, p: FmViewModel.ConflictPrompt) {
    val c = p.conflicts.first()
    var all by remember(p.conflicts.size) { mutableStateOf(false) }
    fun describe(i: FileItem) = (if (i.isDir) Txt(R.string.dialogs_016) else FileOps.formatSize(i.size)) + Txt(R.string.sep_dot) + FileOps.formatDate(i.modified)
    AlertDialog(
        onDismissRequest = vm::cancelConflict,
        title = { Text(Txt(R.string.dialogs_017)) },
        text = {
            Column {
                Text(Txt(R.string.conflict_exists, c.src.name))
                Spacer(Modifier.height(10.dp))
                Text(Txt(R.string.conflict_src, describe(c.src)), style = MaterialTheme.typography.bodySmall)
                Text(Txt(R.string.conflict_existing, describe(c.existing)), style = MaterialTheme.typography.bodySmall)
                if (c.src.isDir && c.existing.isDir) {
                    Spacer(Modifier.height(6.dp))
                    Text(Txt(R.string.dialogs_018), style = MaterialTheme.typography.bodySmall)
                }
                if (p.conflicts.size > 1) {
                    Row(
                        Modifier.fillMaxWidth().clickable { all = !all }.padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.Checkbox(checked = all, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(Txt.n(R.plurals.conflict_apply_all, p.conflicts.size))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                    TextButton(onClick = { vm.answerConflict(ConflictAction.OVERWRITE, all) }) { Text(Txt(R.string.dialogs_019)) }
                    TextButton(onClick = { vm.answerConflict(ConflictAction.SKIP, all) }) { Text(Txt(R.string.dialogs_020)) }
                    TextButton(onClick = { vm.answerConflict(ConflictAction.KEEP_BOTH, all) }) { Text(Txt(R.string.dialogs_021)) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
                    TextButton(onClick = vm::cancelConflict) { Text(Txt(R.string.dialogs_022)) }
                }
            }
        },
        // ボタンは本文の中に並べたので、ここは空(空の行ぶんの余白ができないようにする)
        confirmButton = {},
    )
}

/** 「新しいファイル…」で、種類を選ぶ窓。 */
@Composable
private fun NewFileKindDialog(dismiss: () -> Unit, onPick: (NewFileKind) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(Txt(R.string.new_file_other)) },
        text = {
            Column {
                NewFileKind.entries.filter { it != NewFileKind.TEXT }.forEach { k ->
                    Text(
                        Txt(k.labelRes) + if (k.ext.isEmpty()) "" else "  (.${k.ext})",
                        Modifier.fillMaxWidth().clickable { onPick(k) }.padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = dismiss) { Text(Txt(R.string.dialogs_024)) } },
    )
}

@Composable
private fun ConfirmDialog(title: String, text: String, okLabel: String, dismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = { dismiss(); onOk() }) { Text(okLabel) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(Txt(R.string.dialogs_023)) } },
    )
}

@Composable
internal fun TextInputDialog(title: String, initial: String, okLabel: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember {
        mutableStateOf(TextFieldValue(initial, TextRange(0, initial.substringBeforeLast('.', initial).length)))
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runLogged("Dialogs") { focus.requestFocus() } }
    val error = if (text.text.isEmpty()) null else FileOps.validateName(text.text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onOk(text.text); onDismiss() },
                enabled = text.text.isNotBlank() && error == null,
            ) { Text(okLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(Txt(R.string.dialogs_024)) } },
    )
}

@Composable
private fun OptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(label)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, Modifier.padding(top = 10.dp, bottom = 2.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun DisplayDialog(vm: FmViewModel, dismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(Txt(R.string.dialogs_025)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SectionLabel(Txt(R.string.dialogs_026))
                // 分類(画像・音声・動画など)の一覧では、並び順は分類用のものを変える
                SortKey.entries.forEach { k -> OptionRow(k.label, vm.shownSortKey == k) { vm.setSort(k, vm.shownSortAsc) } }
                Row {
                    Column(Modifier.weight(1f)) { OptionRow(Txt(R.string.dialogs_027), vm.shownSortAsc) { vm.setSort(vm.shownSortKey, true) } }
                    Column(Modifier.weight(1f)) { OptionRow(Txt(R.string.dialogs_028), !vm.shownSortAsc) { vm.setSort(vm.shownSortKey, false) } }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                // 隠しファイルと NAS のサムネイルは、フォルダの一覧だけの設定(分類の一覧では出さない)
                if (vm.screen !is Screen.Cat) {
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.toggleHidden() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(Txt(R.string.dialogs_029), Modifier.weight(1f))
                        Switch(checked = vm.showHidden, onCheckedChange = { vm.toggleHidden() })
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.toggleNasThumbs() },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(Txt(R.string.dialogs_030), Modifier.weight(1f))
                        Switch(checked = vm.nasThumbs, onCheckedChange = { vm.toggleNasThumbs() })
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { vm.toggleListTime() },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(Txt(R.string.settings_list_time), Modifier.weight(1f))
                    Switch(checked = vm.listTime, onCheckedChange = { vm.toggleListTime() })
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                SectionLabel(Txt(R.string.dialogs_031))
                OptionRow(Txt(R.string.dialogs_032), vm.themeMode == "light") { vm.changeTheme("light") }
                OptionRow(Txt(R.string.dialogs_033), vm.themeMode == "dark") { vm.changeTheme("dark") }
                OptionRow(Txt(R.string.dialogs_034), vm.themeMode == "system") { vm.changeTheme("system") }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                // ビューアの配色・マンガの向き・ライセンスなどは、別画面の「設定」にある
                TextButton(onClick = { dismiss(); vm.openSettings() }) { Text(Txt(R.string.dialogs_035)) }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(Txt(R.string.dialogs_036)) } },
    )
}

@Composable
private fun DetailsDialog(vm: FmViewModel, items: List<FileItem>, dismiss: () -> Unit) {
    val stats by produceState<Stats?>(null, items) {
        value = withContext(Dispatchers.IO) { runLogged("Dialogs") { vm.statsOf(items) }.getOrNull() }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(Txt(R.string.dialogs_037)) },
        text = {
            Column {
                if (items.size == 1) {
                    val f = items[0]
                    DetailLine(Txt(R.string.dialogs_038), f.name)
                    DetailLine(Txt(R.string.dialogs_039), f.path.substringBeforeLast('/').ifEmpty { "/" })
                    DetailLine(Txt(R.string.dialogs_040), FileOps.formatDate(f.modified))
                } else {
                    DetailLine(Txt(R.string.dialogs_041), Txt.n(R.plurals.detail_count, items.size))
                }
                val s = stats
                if (s == null) {
                    DetailLine(Txt(R.string.dialogs_042), Txt(R.string.dialogs_043))
                } else {
                    DetailLine(Txt(R.string.dialogs_044), "${FileOps.formatSize(s.bytes)}(${s.bytes} B)")
                    if (s.folders > 0) DetailLine(Txt(R.string.dialogs_045), Txt(R.string.detail_contents, s.folders, s.files))
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(Txt(R.string.dialogs_046)) } },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** NAS(SMB共有)の接続先の追加・編集。 */
@Composable
private fun RemoteEditDialog(vm: FmViewModel, existing: RemoteConfig?, dismiss: () -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "NAS") }
    var host by remember { mutableStateOf(existing?.host ?: "") }
    var share by remember { mutableStateOf(existing?.share ?: "") }
    var start by remember { mutableStateOf(existing?.startPath ?: "") }
    var user by remember { mutableStateOf(existing?.user ?: "") }
    var password by remember { mutableStateOf(existing?.password ?: "") }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun build() = RemoteConfig(
        id = existing?.id ?: vm.newRemoteId(),
        name = name.trim(), host = host.trim(), share = share.trim().trim('/', '\\'),
        startPath = start.trim(), user = user.trim(), password = password,
    )

    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (existing == null) Txt(R.string.dialogs_047) else Txt(R.string.dialogs_048)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Field(Txt(R.string.dialogs_049), name) { name = it; status = null }
                Field(Txt(R.string.dialogs_050), host, KeyboardType.Uri) { host = it; status = null }
                Field(Txt(R.string.dialogs_051), share) { share = it; status = null }
                Field(Txt(R.string.dialogs_052), start) { start = it }
                Field(Txt(R.string.dialogs_053), user) { user = it; status = null }
                Field(Txt(R.string.dialogs_054), password, KeyboardType.Password, secret = true) { password = it; status = null }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    enabled = !testing && host.isNotBlank() && share.isNotBlank(),
                    onClick = {
                        testing = true
                        status = Txt(R.string.dialogs_055)
                        val cfg = build()
                        scope.launch {
                            status = withContext(Dispatchers.IO) {
                                try {
                                    Txt.n(R.plurals.remote_test_ok, vm.testRemote(cfg))
                                } catch (e: Exception) {
                                    e.message ?: Txt(R.string.dialogs_056)
                                }
                            }
                            testing = false
                        }
                    },
                ) { Text(Txt(R.string.dialogs_057)) }
                status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && host.isNotBlank() && share.isNotBlank(),
                onClick = { vm.saveRemote(build()); dismiss() },
            ) { Text(Txt(R.string.dialogs_058)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(Txt(R.string.dialogs_059)) } },
    )
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, secret: Boolean = false, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type),
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
    )
}
