package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Test

class DebugLinesTest {
    private val raw = listOf(
        "12-17 10:00:00  ▶ [移動] フォルダを開く",
        "12-17 10:00:01  ▶ ▲[NAS] 遅い 3000ms",
        "12-17 10:00:02  ▶ ✖[地図] 失敗 ← IOException: x",
        "    at a.b.C(C.kt:1)",
        "    at a.b.D(D.kt:2)",
        "12-17 10:00:03  ▶ [画面] 前面に出た",
    )

    @Test
    fun 続きの行は直前の記録にまとめ_新しい順にする() {
        val r = DebugLines.records(raw)
        assertEquals(4, r.size)
        assertEquals("12-17 10:00:03  ▶ [画面] 前面に出た", r[0])
        assertEquals("12-17 10:00:02  ▶ ✖[地図] 失敗 ← IOException: x\n    at a.b.C(C.kt:1)\n    at a.b.D(D.kt:2)", r[1])
        assertEquals("12-17 10:00:00  ▶ [移動] フォルダを開く", r[3])
    }

    @Test
    fun 重要度は先頭の行の印で決まる() {
        val r = DebugLines.records(raw)
        assertEquals(listOf(0, 2, 1, 0), r.map { DebugLines.level(it) })
        // スタックの中に印のような文字があっても、重要度は変わらない
        assertEquals(0, DebugLines.level("12:00 [x] ok\n    at ✖[y]"))
    }

    @Test
    fun 絞り込み() {
        val r = DebugLines.records(raw)
        assertEquals(4, DebugLines.filter(r, 0, "").size)
        assertEquals(2, DebugLines.filter(r, 1, "").size)
        assertEquals(1, DebugLines.filter(r, 2, "").size)
        assertEquals(1, DebugLines.filter(r, 0, "NAS").size)
        assertEquals(1, DebugLines.filter(r, 0, "ioexception").size)
        assertEquals(0, DebugLines.filter(r, 2, "NAS").size)
    }

    @Test
    fun 空の入力() {
        assertEquals(emptyList<String>(), DebugLines.records(emptyList()))
        assertEquals(emptyList<String>(), DebugLines.filter(emptyList(), 2, "a"))
    }

    @Test
    fun 記録を時刻_カテゴリ_本文_続きに分ける() {
        val r = DebugLines.records(raw)
        val e = DebugLines.parse(r[1])
        assertEquals("10:00:02", e.time)
        assertEquals("地図", e.category)
        assertEquals(2, e.level)
        assertEquals("失敗 ← IOException: x", e.body)
        assertEquals("    at a.b.C(C.kt:1)\n    at a.b.D(D.kt:2)", e.stack)
        // 重ね表示の形(日付なし・ミリ秒つき・▶なし)も同じに読める
        val o = DebugLines.parse("15:44:58.546 ▲[NAS] 遅い")
        assertEquals("15:44:58", o.time)
        assertEquals("NAS", o.category)
        assertEquals(1, o.level)
        assertEquals("遅い", o.body)
        // カテゴリの無い行
        val n = DebugLines.parse("12-19 15:44:48  前面  Java 284/512MB")
        assertEquals("", n.category)
        assertEquals("前面  Java 284/512MB", n.body)
    }

    @Test
    fun カテゴリの件数と絞り込み() {
        val r = DebugLines.records(raw + listOf("12-17 10:00:04  ▶ [NAS] もう1件"))
        assertEquals(listOf("NAS" to 2, "地図" to 1, "画面" to 1, "移動" to 1).sortedWith(compareBy({ -it.second }, { it.first })), DebugLines.categories(r))
        assertEquals(2, DebugLines.filter(r, 0, "", setOf("NAS")).size)
        assertEquals(1, DebugLines.filter(r, 1, "", setOf("NAS")).size)
        assertEquals(3, DebugLines.filter(r, 0, "", setOf("NAS", "地図")).size)
        assertEquals(1, DebugLines.filter(r, 0, "もう", setOf("NAS")).size)
    }
}
