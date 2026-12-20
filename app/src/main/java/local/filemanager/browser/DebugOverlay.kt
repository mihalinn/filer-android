package local.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * デバッグモードの間、画面に重ねて出す小さな丸いボタン。押すと、ログの画面(LogViewerOverlay)が画面いっぱいに開く。
 * ドラッグで動かせて、場所を覚える。緑=異常なし、黄=警告、赤=エラー(まだ見ていない数が右上に出る)。
 * ボタン以外のタッチは下のアプリに通る。ログの画面を開いている間は出さない。
 */
@Composable
internal fun DebugOverlay() {
    if (!DebugMode.enabled || !DebugMode.overlayShown || DebugMode.viewerOpen) return
    // 件数は tick(ログが増えるたびに更新される)を読んで追う
    @Suppress("UNUSED_VARIABLE") val tick = DebugMode.tick
    val density = LocalDensity.current.density
    val err = DebugMode.unseenErrors()
    val warn = DebugMode.unseenWarnings()
    val color = when { err > 0 -> Color(0xFFC62828); warn > 0 -> Color(0xFFF9A825); else -> Color(0xFF2E7D32) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxRight = (maxWidth.value - 46f).coerceAtLeast(0f)
        val maxBottom = (maxHeight.value - 46f).coerceAtLeast(0f)
        var right by remember { mutableFloatStateOf(DebugMode.bubbleRight.coerceIn(0f, maxRight)) }
        var bottom by remember { mutableFloatStateOf(DebugMode.bubbleBottom.coerceIn(0f, maxBottom)) }
        Box(
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
                .offset { IntOffset((-right * density).roundToInt(), (-bottom * density).roundToInt()) }
                .size(46.dp)
                .pointerInput(Unit) {
                    detectDragGestures(onDragEnd = { DebugMode.setBubble(right, bottom) }) { change, drag ->
                        change.consume()
                        right = (right - drag.x / density).coerceIn(0f, maxRight)
                        bottom = (bottom - drag.y / density).coerceIn(0f, maxBottom)
                    }
                },
        ) {
            Box(
                Modifier.size(46.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(color.copy(alpha = 0.88f)).clickable { DebugMode.openViewer(0) },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.BugReport, Txt(R.string.settings_log_title), tint = Color.White, modifier = Modifier.size(24.dp)) }
            val n = if (err > 0) err else warn
            if (n > 0) {
                Text(
                    if (n > 99) "99+" else "$n", color = Color.White, fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(8.dp)).background(Color(0xFF212121)).padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}
