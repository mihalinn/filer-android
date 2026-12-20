package local.filemanager

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay

/** ビューアを閉じる動き。取り込み中の「キャンセル」で使う(ViewerScreen が渡す)。 */
internal val LocalViewerClose = staticCompositionLocalOf<() -> Unit> { {} }

private class PanelInfo(val read: Long, val total: Long, val bytesPerSec: Double, val stalledMs: Long, val active: Boolean, val elapsedMs: Long)

/**
 * ビューアの読み込み中の表示。ダウンロードの進み具合の窓と同じ見た目で、状態・元・量と速さ・残り時間と経過時間・キャンセルを 1 枚にまとめる。
 * 0.7 秒未満で終わるときは何も出さない。NAS のファイルの取り込み(task)の進み具合を見せる。端末内のファイルは「開いています」だけ。
 * from は元の場所(ファイルの場所)。
 */
@Composable
internal fun LoadingPanel(name: String, task: BgTask, remote: Boolean, from: String = name) {
    val close = LocalViewerClose.current
    var info by remember(task) { mutableStateOf<PanelInfo?>(null) }
    LaunchedEffect(task) {
        val meter = SpeedMeter()
        var lastRead = -1L
        var lastChange = System.currentTimeMillis()
        delay((700 - (System.currentTimeMillis() - task.createdAt)).coerceAtLeast(0))
        while (true) {
            val now = System.currentTimeMillis()
            val read = task.done
            if (read != lastRead) {
                lastRead = read
                lastChange = now
            }
            meter.add(now, read)
            info = PanelInfo(read, task.total, meter.bytesPerSec(), now - lastChange, task.active, now - task.createdAt)
            delay(250)
        }
    }
    val i = info ?: return
    val fetching = remote && i.active
    ProgressCardFrame {
        ProgressCardBody(
            title = if (fetching) Txt(R.string.loading_panel_004) else Txt(R.string.loading_panel_001),
            fraction = if (fetching && i.total > 0 && i.read in 1..i.total) (i.read.toFloat() / i.total).coerceIn(0f, 1f) else null,
            lines = listOf(Txt(R.string.progress_label_value, Txt(R.string.progress_from), from)),
            notes = if (!fetching) emptyList() else listOfNotNull(
                when {
                    i.read == 0L -> Txt(R.string.loading_panel_002)
                    i.stalledMs > 4000 -> Txt(R.string.loading_panel_003)
                    else -> null
                },
                // 通知を出して続けるのは、大きいときだけ
                Txt(R.string.loading_panel_005).takeIf { task.tracked },
            ),
            size = if (fetching) sizeText(i.read, i.total) else "",
            speed = if (fetching) speedText(i.bytesPerSec.toLong()) else "",
            footerLeft = if (fetching) ReadFormat.eta(i.read, i.total, i.bytesPerSec) ?: "" else "",
            footerRight = formatElapsed(i.elapsedMs),
        ) {
            if (fetching) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { task.cancel(); close() }) { Text(Txt(R.string.loading_panel_006)) }
            }
        }
    }
}
