package local.filemanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

internal fun percent(f: Float) = String.format(Locale.US, "%.2f%%", f * 100)

/** 「4.5 MB/s」。ダウンロードの進捗とビューアの読み込み表示で同じ書き方にする。 */
internal fun speedText(bytesPerSecond: Long) = "${FileOps.formatSize(bytesPerSecond)}/s"

/** 「61.8 MB / 120 MB」。大きさが分からないときは読んだ量だけ。 */
internal fun sizeText(done: Long, total: Long) = if (total > 0) "${FileOps.formatSize(done)} / ${FileOps.formatSize(total)}" else FileOps.formatSize(done)

/**
 * 進捗の中身(見出しと割合・元と先・量と速さ・バー・下の行・ボタン)。ダウンロード・コピーなどの窓と、ビューアの読み込み表示が、これを使って同じ見た目にする。
 * fraction が null のときは、終わりの見えない動きのバー。notes は元と先の下の補足(接続待ちなど)。
 */
@Composable
internal fun ProgressCardBody(
    title: String,
    fraction: Float?,
    lines: List<String>,
    size: String,
    speed: String,
    footerLeft: String,
    footerRight: String,
    notes: List<String> = emptyList(),
    buttons: @Composable RowScope.() -> Unit,
) {
    val pal = LocalPal.current
    Column(Modifier.padding(horizontal = 24.dp, vertical = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 22.sp, color = pal.text, modifier = Modifier.weight(1f))
            fraction?.let { Text(percent(it), fontSize = 18.sp, color = pal.text) }
        }
        Spacer(Modifier.height(14.dp))
        for ((i, l) in lines.withIndex()) {
            if (i > 0) Spacer(Modifier.height(6.dp))
            Text(l, fontSize = 13.sp, color = pal.subText, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        for (n in notes) {
            Spacer(Modifier.height(6.dp))
            Text(n, fontSize = 13.sp, color = pal.subText)
        }
        Spacer(Modifier.height(10.dp))
        Row {
            Text(size, fontSize = 14.sp, color = pal.subText, modifier = Modifier.weight(1f))
            Text(speed, fontSize = 14.sp, color = pal.subText)
        }
        Spacer(Modifier.height(8.dp))
        if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(4.dp), color = pal.accent)
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(4.dp), color = pal.accent)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Text(footerLeft, fontSize = 14.sp, color = pal.subText, modifier = Modifier.weight(1f))
            Text(footerRight, fontSize = 14.sp, color = pal.subText)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, content = buttons)
    }
}

/** ビューアの読み込み表示の外枠。窓(Dialog)と同じ形と色で、画面の中央に置く。後ろの操作(戻る矢印など)はふさがない。 */
@Composable
internal fun ProgressCardFrame(content: @Composable () -> Unit) {
    val pal = LocalPal.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 420.dp).fillMaxWidth(),
            shape = RoundedCornerShape(12.dp), color = pal.surface, tonalElevation = 6.dp, content = content,
        )
    }
}

/** コピー・移動・ダウンロードなどの進捗。割合、元と先、転送した量と速度、経過時間を出す。 */
@Composable
internal fun ProgressDialog(p: ProgressView, onHide: () -> Unit, onCancel: () -> Unit) {
    val pal = LocalPal.current
    Dialog(onDismissRequest = onHide, properties = DialogProperties(dismissOnClickOutside = false)) {
        Surface(shape = RoundedCornerShape(12.dp), color = pal.surface, tonalElevation = 6.dp) {
            ProgressCardBody(
                title = Txt(p.kind.title),
                fraction = p.fraction,
                lines = listOfNotNull(
                    p.from.takeIf { it.isNotEmpty() }?.let { Txt(R.string.progress_label_value, Txt(p.kind.fromLabel), it) },
                    p.to.takeIf { it.isNotEmpty() }?.let { Txt(R.string.progress_label_value, Txt(p.kind.toLabel), it) },
                ),
                size = sizeText(p.doneBytes, p.totalBytes),
                speed = speedText(p.bytesPerSecond),
                footerLeft = Txt(R.string.progress_items, p.itemsDone, p.itemsTotal),
                footerRight = formatElapsed(p.elapsedMs),
            ) {
                TextButton(onClick = onHide) { Text(Txt(R.string.progress_ui_001)) }
                TextButton(onClick = onCancel) { Text(Txt(R.string.progress_ui_002)) }
            }
        }
    }
}

/** 「非表示にする」を押したあと、画面の下に出す小さな進捗。タップで元の窓に戻る。 */
@Composable
internal fun HiddenProgressBar(p: ProgressView, onShow: () -> Unit) {
    val pal = LocalPal.current
    Surface(
        modifier = Modifier.padding(12.dp).clickable(onClick = onShow),
        shape = RoundedCornerShape(8.dp),
        color = pal.actionBar,
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Txt(p.kind.short), color = pal.onBar, fontSize = 14.sp)
                Spacer(Modifier.width(12.dp))
                Text(
                    p.fraction?.let { percent(it) } ?: FileOps.formatSize(p.doneBytes),
                    color = pal.onBar, fontSize = 14.sp,
                )
                Spacer(Modifier.width(12.dp))
                Text(Txt(R.string.progress_ui_003), color = pal.onBar.copy(alpha = 0.7f), fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            val f = p.fraction
            if (f != null) {
                LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().height(3.dp), color = pal.actionAccent)
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(3.dp), color = pal.actionAccent)
            }
        }
    }
}
