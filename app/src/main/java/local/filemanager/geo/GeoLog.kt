package local.filemanager

import android.util.Log
import org.maplibre.android.log.Logger
import org.maplibre.android.log.LoggerDefinition

/**
 * MapLibre(地図の描画部品)が出す警告・エラーの控え。背景の地図が出ないときに、原因を「情報」の窓で見られるようにする。
 * 新しいものから 30 行だけ持つ。
 */
internal object GeoLog : LoggerDefinition {
    private const val MAX = 30
    private val lines = ArrayDeque<String>()
    private var installed = false

    fun install() {
        if (installed) return
        installed = true
        Logger.setLoggerDefinition(this)
    }

    @Synchronized
    fun add(level: String, tag: String, msg: String) {
        if (lines.size >= MAX) lines.removeFirst()
        lines.addLast("$level/$tag: ${msg.take(300)}")
        if (level == "E") DebugMode.err("MapLibre", "E/$tag: ${msg.take(400)}") else DebugMode.warn("MapLibre", "$level/$tag: ${msg.take(400)}")
    }

    @Synchronized
    fun recent(): List<String> = lines.toList().asReversed()

    override fun v(tag: String, msg: String) {}
    override fun v(tag: String, msg: String, tr: Throwable?) {}
    override fun d(tag: String, msg: String) {}
    override fun d(tag: String, msg: String, tr: Throwable?) {}
    override fun i(tag: String, msg: String) { Log.i(tag, msg); DebugMode.d("MapLibre") { "I/$tag: ${msg.take(400)}" } }
    override fun i(tag: String, msg: String, tr: Throwable?) { Log.i(tag, msg, tr); DebugMode.d("MapLibre") { "I/$tag: ${msg.take(400)}" } }
    override fun w(tag: String, msg: String) { Log.w(tag, msg); add("W", tag, msg) }
    override fun w(tag: String, msg: String, tr: Throwable?) { Log.w(tag, msg, tr); add("W", tag, msg + (tr?.let { " " + it.javaClass.simpleName } ?: "")) }
    override fun e(tag: String, msg: String) { Log.e(tag, msg); add("E", tag, msg) }
    override fun e(tag: String, msg: String, tr: Throwable?) { Log.e(tag, msg, tr); add("E", tag, msg + (tr?.let { " " + it.javaClass.simpleName } ?: "")) }
}
