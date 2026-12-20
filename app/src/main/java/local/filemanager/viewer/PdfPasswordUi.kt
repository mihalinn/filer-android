package local.filemanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * パスワード付きの PDF を開くときの入力。入れた文字は、画面を閉じたら忘れる(「保存する」を選んだときだけ、暗号化して保存)。
 * reason は、前回うまくいかなかった理由(PW_WRONG など)。onOpen は、入れた文字と「保存する」を渡す。
 */
@Composable
internal fun PdfPasswordDialog(name: String, reason: Int, onOpen: (String, Boolean) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var save by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(PdfPasswordStore.load(ctx).entries) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runLogged("PdfPasswordUi") { focus.requestFocus() } }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(Txt(R.string.pdf_pw_title)) },
        text = {
            Column {
                Text(name, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = pw,
                    onValueChange = { pw = it },
                    label = { Text(Txt(R.string.pdf_pw_label)) },
                    singleLine = true,
                    isError = reason != PW_NEEDED,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (pw.isNotEmpty()) onOpen(pw, save) }),
                    trailingIcon = {
                        IconButton(onClick = { show = !show }) {
                            Icon(if (show) Icons.Default.VisibilityOff else Icons.Default.Visibility, Txt(R.string.pdf_pw_toggle))
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).focusRequester(focus),
                )
                when (reason) {
                    PW_WRONG -> Text(Txt(R.string.pdf_pw_wrong), color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    PW_SAVED_FAILED -> Text(Txt(R.string.pdf_pw_saved_failed), color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                }
                Row(Modifier.fillMaxWidth().clickable { save = !save }.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = save, onCheckedChange = { save = it })
                    Text(Txt(R.string.pdf_pw_save), fontSize = 14.sp)
                }
                if (saved.isNotEmpty()) TextButton(onClick = { picking = true }) { Text(Txt(R.string.pdf_pw_pick)) }
            }
        },
        confirmButton = { TextButton(enabled = pw.isNotEmpty(), onClick = { onOpen(pw, save) }) { Text(Txt(R.string.pdf_pw_open)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(Txt(R.string.dialogs_059)) } },
    )

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(Txt(R.string.pdf_pw_pick_title)) },
            text = {
                LazyColumn {
                    items(saved, key = { it.key }) { e ->
                        Column(
                            Modifier.fillMaxWidth().clickable {
                                scope.launch {
                                    // 暗号を戻す。戻せないもの(鍵が消えたなど)は、一覧から外す
                                    val text = withContext(Dispatchers.IO) { runLogged("PdfPasswordUi") { PdfPasswordStore.password(ctx, e.key) }.getOrNull() }
                                    if (text != null) {
                                        picking = false
                                        onOpen(text, save)
                                    } else {
                                        withContext(Dispatchers.IO) { PdfPasswordStore.remove(ctx, e.key) }
                                        saved = PdfPasswordStore.load(ctx).entries
                                        if (saved.isEmpty()) picking = false
                                    }
                                }
                            }.padding(vertical = 8.dp),
                        ) {
                            Text(e.name.ifEmpty { "PDF" }, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(savedDate(e.savedAt), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text(Txt(R.string.settings_pdfpw_close)) } },
        )
    }
}

internal fun savedDate(ms: Long): String = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(ms))
