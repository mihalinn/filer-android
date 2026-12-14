package local.filemanager

import java.io.ByteArrayInputStream
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * スライス済みの 3MF(Bambu Studio など)に入っている、印刷の見込み。プレートが複数あるときは合計。
 * seconds は時間の見込み、grams はフィラメントの重さ、types は材料の種類(PLA など)。
 */
data class PrintInfo(val seconds: Int, val grams: Float, val types: List<String>, val plates: Int) {
    companion object {
        /** Metadata/slice_info.config を読む。スライスしていない(見込みが無い)・読めないときは null。 */
        fun parse(xml: ByteArray): PrintInfo? {
            var seconds = 0L
            var grams = 0f
            var plates = 0
            val types = LinkedHashSet<String>()
            val h = object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String, a: Attributes) {
                    when (qName) {
                        "metadata" -> when (a.getValue("key")) {
                            "prediction" -> a.getValue("value")?.toIntOrNull()?.takeIf { it > 0 }?.let { seconds += it; plates++ }
                            "weight" -> a.getValue("value")?.toFloatOrNull()?.takeIf { it > 0f && it.isFinite() }?.let { grams += it }
                        }
                        "filament" -> a.getValue("type")?.takeIf { it.isNotBlank() }?.let { types.add(it.take(20)) }
                    }
                }
            }
            try {
                SAXParserFactory.newInstance().newSAXParser().parse(ByteArrayInputStream(xml), h)
            } catch (e: Exception) {
                return null
            }
            if (plates == 0) return null
            return PrintInfo(seconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), grams, types.toList(), plates)
        }
    }
}
