package local.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ログの 1 件の見せ方。ログ全文の画面と、画面に重ねるパネルで共通。

private val CATEGORY_COLORS = listOf(
    Color(0xFF1E88E5), Color(0xFF43A047), Color(0xFF8E24AA), Color(0xFFF4511E),
    Color(0xFF00897B), Color(0xFF6D4C41), Color(0xFF3949AB), Color(0xFFC0A000),
)

/** カテゴリの名前から決める色(同じ名前はいつも同じ色)。 */
internal fun categoryColor(category: String): Color =
    if (category.isEmpty()) Color(0xFF757575) else CATEGORY_COLORS[(category.hashCode() and 0x7FFFFFFF) % CATEGORY_COLORS.size]

/** 検索語に当たる所に色をつける(大文字小文字は区別しない)。 */
internal fun highlight(text: String, query: String, color: Color): AnnotatedString {
    val q = query.trim()
    if (q.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val k = text.indexOf(q, i, ignoreCase = true)
            if (k < 0) { append(text.substring(i)); break }
            append(text.substring(i, k))
            withStyle(SpanStyle(background = color)) { append(text.substring(k, k + q.length)) }
            i = k + q.length
        }
    }
}

/** カテゴリの小さな札。 */
@Composable
internal fun CategoryBadge(category: String, modifier: Modifier = Modifier) {
    if (category.isEmpty()) return
    Text(
        category, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).background(categoryColor(category)).padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * ログ 1 件。時刻(薄く)・カテゴリの札・本文。エラーは左に赤い線、警告は黄色の線。
 * 押すと広がり、続き(スタックなど)と、この行をコピー / このカテゴリだけに絞る、が出る。
 * compact は、画面に重ねる小さなパネル用(文字を小さくして、2 行までに収める)。
 */
@Composable
internal fun LogEntryRow(
    record: String,
    query: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onOnlyCategory: ((String) -> Unit)?,
    compact: Boolean = false,
) {
    val pal = LocalPal.current
    val e = remember(record) { DebugLines.parse(record) }
    val barColor = when (e.level) { 2 -> Color(0xFFD32F2F); 1 -> Color(0xFFF9A825); else -> Color.Transparent }
    val bodyColor = when (e.level) { 2 -> if (compact) Color(0xFFFF9E9E) else Color(0xFFD32F2F); 1 -> if (compact) Color(0xFFFFD27A) else Color(0xFFB26A00); else -> if (compact) Color(0xFFE8E8E8) else pal.text }
    val hl = Color(0x66FFEB3B)
    Column(
        Modifier.fillMaxWidth().drawBehind { drawRect(barColor, Offset.Zero, Size(3.dp.toPx(), size.height)) }
            .clickable(onClick = onToggle).padding(start = 8.dp, end = 4.dp, top = if (compact) 2.dp else 5.dp, bottom = if (compact) 2.dp else 5.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(e.time, fontSize = if (compact) 9.sp else 10.sp, fontFamily = FontFamily.Monospace, color = if (compact) Color(0xFF9E9E9E) else pal.subText, modifier = Modifier.padding(top = 2.dp))
            CategoryBadge(e.category, Modifier.padding(top = 1.dp))
            Text(
                highlight(e.body, query, hl), color = bodyColor, fontSize = if (compact) 11.sp else 13.sp, lineHeight = if (compact) 13.sp else 17.sp,
                maxLines = if (expanded) Int.MAX_VALUE else if (compact) 2 else 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
        }
        if (e.stack.isNotEmpty() && !expanded) {
            Text(
                Txt(R.string.log_stack_hint, e.stack.count { it == '\n' } + 1), fontSize = if (compact) 9.sp else 10.sp,
                color = if (compact) Color(0xFF9E9E9E) else pal.subText, modifier = Modifier.padding(start = 2.dp, top = 1.dp),
            )
        }
        if (expanded) {
            if (e.stack.isNotEmpty()) {
                Text(
                    highlight(e.stack, query, hl), fontSize = 10.sp, lineHeight = 13.sp, fontFamily = FontFamily.Monospace,
                    color = if (compact) Color(0xFFBDBDBD) else pal.subText, modifier = Modifier.padding(top = 3.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCopy) { Text(Txt(R.string.log_copy_line), fontSize = 12.sp, color = if (compact) Color(0xFF9FD4FF) else pal.accent) }
                if (onOnlyCategory != null && e.category.isNotEmpty()) {
                    TextButton(onClick = { onOnlyCategory(e.category) }) {
                        Text(Txt(R.string.log_only_category, e.category), fontSize = 12.sp, color = if (compact) Color(0xFF9FD4FF) else pal.accent)
                    }
                }
            }
        }
    }
}
