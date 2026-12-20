package local.filemanager

import android.os.Handler
import android.os.Looper
import android.os.StrictMode
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * デバッグモードの間だけ働く、見張り番。気づきにくい不具合を、警告として記録に残す。
 *  - 画面(メインスレッド)が止まった(1.5 秒以上)とき: そのとき何をしていたか(スタック)つきで
 *  - メモリが 80% を超えたとき、スレッドが多すぎるとき、開いているファイルの数が増え続けているとき
 *  - StrictMode: 画面のスレッドでのディスク・通信、閉じ忘れたファイルなど(同じ場所は 1 度だけ)
 * オフになると、全部止まる。
 */
internal object DebugWatch {
    @Volatile
    private var running = false
    private var thread: Thread? = null
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val seenViolations = HashSet<String>()
    private val strictPool by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "filer-strict").apply { isDaemon = true } } }

    @Synchronized
    fun start() {
        if (running) return
        running = true
        enableStrict(true)
        thread = Thread({ loop() }, "filer-debugwatch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    @Synchronized
    fun stop() {
        running = false
        thread?.interrupt()
        thread = null
        enableStrict(false)
    }

    private fun enableStrict(on: Boolean) {
        // StrictMode は、呼んだスレッドに対する設定なので、画面のスレッドで切り替える
        main.post {
            runCatching {
                if (on) {
                    StrictMode.setThreadPolicy(
                        StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().detectNetwork()
                            .penaltyListener(strictPool) { v -> report(v) }.build(),
                    )
                    StrictMode.setVmPolicy(
                        StrictMode.VmPolicy.Builder().detectLeakedClosableObjects().detectLeakedSqlLiteObjects().detectActivityLeaks()
                            .penaltyListener(strictPool) { v -> report(v) }.build(),
                    )
                } else {
                    StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.LAX)
                    StrictMode.setVmPolicy(StrictMode.VmPolicy.LAX)
                }
            }
        }
    }

    private fun report(v: Throwable) {
        if (!DebugMode.enabled) return
        val frames = v.stackTrace
        val mine = frames.firstOrNull { it.className.startsWith("local.filemanager") } ?: frames.firstOrNull()
        // 記録の仕組み自身(ログファイルへの書き込みなど)は、警告にしない。書き込みの口は LogStore → PerfLog と深いので、上の数段のどこかにあれば除く
        val own = listOf("local.filemanager.PerfLog", "local.filemanager.LogStore", "local.filemanager.DebugMode", "local.filemanager.DebugWatch", "local.filemanager.DebugEvents", "local.filemanager.DebugLogcat")
        if (frames.take(12).any { f -> own.any { f.className.startsWith(it) } }) return
        val key = v.javaClass.simpleName + "|" + mine
        synchronized(seenViolations) {
            if (seenViolations.size > 200 || !seenViolations.add(key)) return
        }
        val sb = StringBuilder("StrictMode ${v.javaClass.simpleName}")
        if (mine != null) sb.append(" @ ").append(mine)
        for (f in frames.take(6)) sb.append("\n    at ").append(f)
        // 上の数段が Android 内部だけのときは、このアプリの呼び出し元も添える(原因の場所が分かるように)
        val appFrames = frames.filter { it.className.startsWith("local.filemanager") }.take(4)
        if (appFrames.isNotEmpty() && frames.take(6).none { it.className.startsWith("local.filemanager") }) {
            sb.append("\n  このアプリの呼び出し元:")
            for (f in appFrames) sb.append("\n    at ").append(f)
        }
        DebugMode.warn("見張り", sb.toString())
    }

    /** 開いているファイルの種類ごとの数(多い順)。閉じ忘れが何なのか(通信・一時ファイル・画像の領域など)を見分ける手がかり。 */
    private fun fdBreakdown(): String = runCatching {
        val counts = HashMap<String, Int>()
        for (f in File("/proc/self/fd").listFiles().orEmpty()) {
            val target = runCatching { java.nio.file.Files.readSymbolicLink(f.toPath()).toString() }.getOrDefault("?")
            counts.merge(fdKind(target), 1, Int::plus)
        }
        counts.entries.sortedByDescending { it.value }.take(8).joinToString(" / ") { "${it.key} ${it.value}" }
    }.getOrDefault("調べられなかった")

    private fun fdKind(t: String): String = when {
        t.startsWith("socket:") -> "通信"
        t.startsWith("pipe:") -> "パイプ"
        t.startsWith("anon_inode:") -> t.removePrefix("anon_inode:").trim('[', ']').ifEmpty { "anon_inode" }
        t.startsWith("/dev/") -> t.replace(Regex("\\d+"), "N").take(30)
        t.startsWith("/proc/") || t.startsWith("/sys/") -> "システム"
        t.contains("/cache/") -> "キャッシュ内のファイル"
        t.contains("/files/") -> "アプリのファイル"
        t.endsWith(".apk") || t.endsWith(".dex") || t.endsWith(".odex") || t.endsWith(".vdex") || t.endsWith(".oat") || t.endsWith(".art") -> "アプリ本体"
        t.endsWith(".so") || t.contains(".so.") -> "ライブラリ"
        t.endsWith(".ttf") || t.endsWith(".otf") || t.endsWith(".ttc") -> "フォント"
        t.startsWith("/storage/") || t.startsWith("/sdcard/") -> "端末内のファイル"
        else -> "その他"
    }

    private fun loop() {
        var round = 0
        val fds = ArrayDeque<Int>()
        var lastHeapWarn = 0L
        while (running) {
            // 画面のスレッドに「届いたら印をつける」仕事を頼み、1.5 秒たっても届かなければ止まっていると見る
            val acked = AtomicBoolean(false)
            val posted = SystemClock.elapsedRealtime()
            main.post { acked.set(true) }
            try { Thread.sleep(1500) } catch (_: InterruptedException) { return }
            if (!running) return
            if (!acked.get()) {
                val st = Looper.getMainLooper().thread.stackTrace
                val sb = StringBuilder("画面が止まっている(1.5 秒以上)。そのときの処理:")
                for (f in st.take(14)) sb.append("\n    at ").append(f)
                DebugMode.warn("見張り", sb.toString())
                while (running && !acked.get() && SystemClock.elapsedRealtime() - posted < 60_000) {
                    try { Thread.sleep(100) } catch (_: InterruptedException) { return }
                }
                DebugMode.warn("見張り", "画面が動き出した(止まっていたのは約 ${SystemClock.elapsedRealtime() - posted}ms)")
            }
            round++
            if (round % 7 == 0) {
                val rt = Runtime.getRuntime()
                val used = rt.totalMemory() - rt.freeMemory()
                val now = SystemClock.elapsedRealtime()
                if (used > rt.maxMemory() * 0.8 && now - lastHeapWarn > 60_000) {
                    lastHeapWarn = now
                    DebugMode.warn("見張り", "メモリが多い Java ${used / 1048576}MB / 上限 ${rt.maxMemory() / 1048576}MB")
                }
                val threads = File("/proc/self/status").runCatching { readLines().firstOrNull { it.startsWith("Threads:") }?.substringAfter(':')?.trim()?.toInt() }.getOrNull() ?: -1
                if (threads > 200) DebugMode.warn("見張り", "スレッドが多い $threads 本")
                val fd = File("/proc/self/fd").list()?.size ?: -1
                if (fd >= 0) {
                    fds.addLast(fd)
                    if (fds.size > 4) fds.removeFirst()
                    // 4 回(約 40 秒)続けて増え、合計で 30 個以上増えたら、閉じ忘れを疑う
                    if (fds.size == 4 && fds.zipWithNext().all { (a, b) -> b > a } && fds.last() - fds.first() >= 30) {
                        DebugMode.warn("見張り", "開いているファイルが増え続けている ${fds.joinToString("→")}(閉じ忘れの疑い)\n    中身: ${fdBreakdown()}")
                    }
                }
            }
        }
    }
}
