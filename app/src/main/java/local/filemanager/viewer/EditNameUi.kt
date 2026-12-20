package local.filemanager

import androidx.compose.runtime.Composable

/** 編集画面のメニューにある、名前に関する 2 つの操作。 */
internal enum class NameAction { SAVE_AS, RENAME }

/** 「別名で保存」「名前を変更」で名前を入れる窓。入れたあとの処理は、呼ぶ側(編集画面)が行う。 */
@Composable
internal fun NameActionDialog(action: NameAction, current: String, dismiss: () -> Unit, onOk: (String) -> Unit) {
    val title = if (action == NameAction.SAVE_AS) Txt(R.string.edit_name_save_as) else Txt(R.string.edit_name_rename)
    val ok = if (action == NameAction.SAVE_AS) Txt(R.string.edit_name_save_as_ok) else Txt(R.string.dialogs_006)
    TextInputDialog(title, current, ok, dismiss, onOk)
}
