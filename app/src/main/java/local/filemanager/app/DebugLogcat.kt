package local.filemanager

import java.util.concurrent.atomic.AtomicInteger

/**
 * デバッグモード中だけ、このアプリのプロセスが Android のログ(logcat)に出した警告・エラーを、同じ記録に取り込む。
 * アプリが使っている部品(動画・地図・WebView・Android 本体など)が出す異常は、アプリ自身の記録には現れないため。
 * 自分のプロセスの分だけを読むので、特別な許可は要らない。
 */
internal object DebugLogcat {
    @Volatile
    private var proc: Process? = null

    @Volatile
    private var thread: Thread? = null

    fun start() {
        if (proc != null) return
        val p = runCatching {
            ProcessBuilder("logcat", "--pid=${android.os.Process.myPid()}", "-v", "threadtime", "-T", "1", "*:W")
                .redirectErrorStream(true).start()
        }.getOrElse {
            DebugMode.warn("logcat", "取り込みを始められなかった", it)
            return
        }
        proc = p
        thread = Thread({
            val perSecond = AtomicInteger()
            var second = 0L
            var dropped = 0
            try {
                p.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) {
                        if (!DebugMode.enabled) break
                        val now = System.currentTimeMillis() / 1000
                        if (now != second) {
                            if (dropped > 0) DebugMode.warn("logcat", "出すぎたので $dropped 行を省いた")
                            second = now; perSecond.set(0); dropped = 0
                        }
                        if (perSecond.incrementAndGet() > 40) { dropped++; continue }
                        handle(l)
                    }
                }
            } catch (_: Exception) {
            }
        }, "filer-logcat").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    /** threadtime の 1 行: `12-17 20:31:50.123  1234  1250 E Tag     : message` */
    internal fun parse(line: String): Triple<Char, String, String>? {
        val m = LINE.matchEntire(line) ?: return null
        return Triple(m.groupValues[1][0], m.groupValues[2].trim(), m.groupValues[3])
    }

    private val LINE = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d\.\d+\s+\d+\s+\d+\s+([VDIWEF])\s+(.*?)\s*:\s(.*)$""")

    private fun handle(line: String) {
        val (lv, tag, msg) = parse(line) ?: return
        // 地図の部品(Mbgl)は、別の経路で記録しているので重ねない
        if (tag.startsWith("Mbgl") || tag.startsWith("MapLibre")) return
        when (lv) {
            'E', 'F' -> DebugMode.err("logcat", "$lv/$tag: $msg")
            else -> DebugMode.warn("logcat", "$lv/$tag: $msg")
        }
    }

    fun stop() {
        runCatching { proc?.destroy() }
        proc = null
        thread = null
    }
}
