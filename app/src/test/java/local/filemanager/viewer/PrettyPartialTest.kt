package local.filemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrettyPartialTest {
    @Test fun 途中で切れたJSONも読めた所まで整える() {
        val full = """{"a":[1,2,{"b":"x,y:z{}[]\"q"}],"c":{},"d":[],"e":"tail"}"""
        val cut = full.substring(0, full.indexOf("\"e\"") + 3) // "e" の途中で切れる
        assertNull(Pretty.json(cut))
        val p = Pretty.jsonPartial(cut)!!
        assertTrue(p, p.startsWith("{\n  \"a\": [\n    1,"))
        // 文字列の中の記号は、そのまま
        assertTrue(p, p.contains("\"x,y:z{}[]\\\"q\""))
        assertTrue(p, p.contains("\"c\": {}"))
        assertTrue(p, p.contains("\"d\": []"))
        // 切れていない JSON を同じ関数で整えても、中身(文字を除く記号の並び)は壊れない
        val whole = Pretty.jsonPartial(full)!!
        assertEquals(full.filter { !it.isWhitespace() }.replace(":", ""), whole.filter { !it.isWhitespace() }.replace(":", ""))
    }

    @Test fun JSONでないものは整えない() {
        assertNull(Pretty.jsonPartial("hello"))
        assertNull(Pretty.jsonPartial(""))
        assertNotNull(Pretty.jsonPartial("[1,2"))
    }

    @Test fun 途中で切れたXMLも読めた所まで整える() {
        val cut = "<?xml version=\"1.0\"?><root><a x=\"1\"><b>text</b><c>t2</c></a><d><e>unfinished"
        assertNull(Pretty.xml(cut))
        val p = Pretty.xml(cut, lenient = true)!!
        assertTrue(p, p.contains("<root>"))
        assertTrue(p, p.contains("<b>text</b>"))
        assertTrue(p, p.contains("<e>"))
        assertTrue(p, p.contains("unfinished"))
        // 途中のタグで切れていても落ちない
        assertNotNull(Pretty.xml("<root><a><b attr=\"x", lenient = true))
        // 正しい XML は、これまでと同じ整形
        assertEquals(Pretty.xml("<a><b>1</b></a>"), Pretty.xml("<a><b>1</b></a>", lenient = true))
    }
}
