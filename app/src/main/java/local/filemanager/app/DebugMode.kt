package local.filemanager

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * デバッグモード。設定でオンにしている間だけ、アプリの動き(ファイルの読み書き・画面の移動・操作・通信・地図・エラーなど)を
 * 細かく記録し、画面に重ねて常に見せる。記録は「動作の記録」と同じファイルに残る(コピーして送れる)。
 * オフの間は、何も記録しない(各所の呼び出しは、すぐ戻る)。
 */
/** 読み込みの失敗の結果(各ビューアの Fail)。段階の記録が、失敗かどうかを見分けるのに使う。 */
interface LoadFailure {
    val message: String
}

/** 開いたままの NAS の読み書きの口の数(全接続の合計)。閉じ忘れの検出に使う。 */
internal val smbOpenHandles = AtomicInteger()

object DebugMode {
    private const val KEY = "debugMode"
    private const val RING = 1500

    /** オンか。画面が見ているので、変わると画面が更新される。 */
    var enabled by mutableStateOf(false)
        private set

    /** 画面に重ねたログを出すか(一時的に隠せる。アプリを開き直すと戻る) */
    var overlayShown by mutableStateOf(true)

    /** ログの画面(画面いっぱいに重ねる。設定へ飛ばない)を開いているか。 */
    var viewerOpen by mutableStateOf(false)

    /** ログの画面で最初に開くタブ(0=動作の記録 1=異常終了)。 */
    var viewerTab by mutableIntStateOf(0)

    fun openViewer(tab: Int = 0) {
        viewerTab = tab
        viewerOpen = true
        markSeen()
    }

    /** 丸いボタンの位置(画面の右下からの距離。dp)。ドラッグで動かすと覚える。 */
    var bubbleRight by mutableFloatStateOf(12f)
        private set
    var bubbleBottom by mutableFloatStateOf(120f)
        private set

    /** これまでに記録したエラー・警告の数と、「見た」時点の数(差が、丸いボタンの印)。 */
    @Volatile
    private var errCount = 0

    @Volatile
    private var warnCount = 0
    private var seenErr = 0
    private var seenWarn = 0
    fun unseenErrors(): Int = errCount - seenErr
    fun unseenWarnings(): Int = warnCount - seenWarn
    fun markSeen() {
        seenErr = errCount
        seenWarn = warnCount
    }

    fun setBubble(right: Float, bottom: Float) {
        bubbleRight = right
        bubbleBottom = bottom
        prefs?.edit()?.putFloat("debugBubbleR", right)?.putFloat("debugBubbleB", bottom)?.apply()
    }

    /** 行が増えるたびに(間引いて)増える数。画面がこれを読んで、更新する。 */
    var tick by mutableIntStateOf(0)
        private set

    private val ring = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.JAPAN)
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "filer-debuglog").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var tickPending = false
    private var prefs: android.content.SharedPreferences? = null

    /** アプリの起動時に 1 度だけ呼ぶ。 */
    fun start(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.getSharedPreferences("fm", Context.MODE_PRIVATE)
        enabled = prefs?.getBoolean(KEY, false) == true
        bubbleRight = prefs?.getFloat("debugBubbleR", 12f) ?: 12f
        bubbleBottom = prefs?.getFloat("debugBubbleB", 120f) ?: 120f
        if (enabled) {
            log("起動", header(ctx))
            DebugWatch.start()
            DebugEvents.start(ctx)
            DebugLogcat.start()
        }
    }

    fun set(ctx: Context, on: Boolean) {
        if (enabled == on) return
        if (on) {
            enabled = true
            log("デバッグモード", "オンにしました\n" + header(ctx))
            DebugWatch.start()
            DebugEvents.start(ctx)
            DebugLogcat.start()
        } else {
            log("デバッグモード", "オフにしました")
            enabled = false
            DebugWatch.stop()
            DebugEvents.stop()
            DebugLogcat.stop()
        }
        prefs?.edit()?.putBoolean(KEY, on)?.apply()
        PerfLog.setForced(on)
        overlayShown = true
    }

    /** 不具合を知らせるときに添える、端末とアプリの情報。 */
    fun header(ctx: Context): String {
        val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        return "ファイラー $v / Android ${android.os.Build.VERSION.RELEASE}(API ${android.os.Build.VERSION.SDK_INT}) / ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
    }

    /** 1 件を記録する。オフなら何もしない。 */
    fun log(tag: String, msg: String) = emit("", tag, msg)

    /** 警告(失敗ではないが、おかしい・遅い・捨てた失敗など)。 */
    fun warn(tag: String, msg: String) = emit(DebugLines.WARN, tag, msg)

    /** エラー(例外がないとき用)。 */
    fun err(tag: String, msg: String) = emit(DebugLines.ERR, tag, msg)

    private fun emit(mark: String, tag: String, msg: String) {
        if (!enabled) return
        synchronized(ring) {
            if (ring.size >= RING) ring.removeFirst()
            ring.addLast("${fmt.format(Date())} $mark[$tag] $msg")
        }
        if (mark == DebugLines.ERR) errCount++ else if (mark == DebugLines.WARN) warnCount++
        // ファイルへは別のスレッドで書く(画面の動きを止めない)
        // 記録の不具合で、アプリが落ちることがないように(この待ち行列のスレッドの例外は、落ちる扱いになってしまう)
        io.execute { runCatching { PerfLog.event("$mark[$tag] $msg") } }
        postTick()
    }

    /** 文を作るのも、オンのときだけ。 */
    inline fun d(tag: String, msg: () -> String) {
        if (enabled) log(tag, msg())
    }

    // 同じ失敗が続けざまに出たときに、記録があふれないようにする(場所と種類が同じなら、1.5 秒は 1 件にまとめる)
    private class Seen(var at: Long, var skipped: Int)
    private val seen = HashMap<String, Seen>()

    /** 例外を、クラスと文と先頭の数行のスタックつきで記録する(エラー)。 */
    fun error(tag: String, msg: String, e: Throwable?) = report(DebugLines.ERR, tag, msg, e)

    /** 失敗だが処理は続けた、というときの記録(警告)。 */
    fun warn(tag: String, msg: String, e: Throwable?) = report(DebugLines.WARN, tag, msg, e)

    private fun report(mark: String, tag: String, msg: String, e: Throwable?) {
        if (!enabled) return
        var skipped = 0
        val key = tag + "|" + msg + "|" + (e?.javaClass?.name ?: "") + "|" + (e?.stackTrace?.firstOrNull()?.toString() ?: "")
        val now = SystemClock.elapsedRealtime()
        synchronized(seen) {
            if (seen.size > 300) seen.clear()
            val o = seen[key]
            // 続けて出る同じ失敗は、1.5 秒ごとに「N 回」とまとめて 1 件出す(出し続けている間ずっと黙ることがないように)
            if (o != null && now - o.at < 1500) { o.skipped++; return }
            skipped = o?.skipped ?: 0
            seen[key] = Seen(now, 0)
        }
        val sb = StringBuilder()
        if (skipped > 0) sb.append("(直前に同じものが ").append(skipped).append(" 回) ")
        sb.append(msg)
        if (e != null) {
            sb.append(" ← ").append(e.javaClass.simpleName).append(": ").append(e.message ?: "")
            for (f in e.stackTrace.take(6)) sb.append("\n    at ").append(f)
            // 原因は何段でもたどる(包まれた例外の、本当の原因と場所を見られるように)
            var c = e.cause
            var depth = 0
            while (c != null && depth < 5) {
                sb.append("\n    原因: ").append(c.javaClass.name).append(": ").append(c.message ?: "")
                for (f in c.stackTrace.take(5)) sb.append("\n        at ").append(f)
                c = c.cause
                depth++
            }
        }
        emit(mark, tag, sb.toString())
    }

    // ---- 1 つの操作(ファイルを開く、など)を、番号をつけて始めから終わりまで追う
    private class OpInfo(val kind: String, val name: String, val t0: Long, val fd: Int, val heapMb: Long, val smb: Int)
    private val ops = ConcurrentHashMap<Int, OpInfo>()
    private val seq = AtomicInteger()

    /** いま追っている操作の番号(なければ 0)。読み込みの段階の記録(step)に付く。 */
    @Volatile
    var cur = 0
        private set

    private fun fdCount(): Int {
        // この記録のための読み取りが、StrictMode の警告にならないよう、許可して読む
        val old = android.os.StrictMode.allowThreadDiskReads()
        return try { File("/proc/self/fd").list()?.size ?: -1 } finally { android.os.StrictMode.setThreadPolicy(old) }
    }
    private fun heapMb(): Long = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)

    /** 操作の始まり。返す番号を end / fail に渡す。オフなら 0 を返して何もしない。 */
    fun begin(kind: String, name: String): Int {
        if (!enabled) return 0
        val id = seq.incrementAndGet()
        cur = id
        ops[id] = OpInfo(kind, name, SystemClock.elapsedRealtime(), fdCount(), heapMb(), smbOpenHandles.get())
        log(kind, "#$id 開始 $name")
        return id
    }

    /** いま追っている操作の途中経過(読み込みの段階など)。 */
    fun step(stage: String, msg: String) = log("読込", "#$cur $stage $msg")

    inline fun s(stage: String, msg: () -> String) {
        if (enabled) step(stage, msg())
    }

    /** 操作の終わり。かかった時間と、開いているファイル数・メモリの増減も残す(増えっぱなしなら警告)。 */
    fun end(id: Int, result: String = "終了") {
        if (id == 0 || !enabled) { ops.remove(id); return }
        val o = ops.remove(id) ?: return
        if (cur == id) cur = 0
        val ms = SystemClock.elapsedRealtime() - o.t0
        val fd = fdCount()
        val h = heapMb()
        log(o.kind, "#$id $result ${o.name} (${ms}ms) FD ${o.fd}→$fd Java ${o.heapMb}→${h}MB")
        // WebView(HTML)・地図は、初めて使うときに部品が大量にファイルを開き、そのまま持ち続ける。閉じ忘れではないので除く
        val fdNoisy = o.name.contains("kind=HTML") || o.name.contains("kind=WEBARCHIVE") || o.name.contains("kind=MAP")
        if (!fdNoisy && o.fd >= 0 && fd - o.fd >= 8) warn(o.kind, "#$id 終わったのに開いたファイルが ${fd - o.fd} 個増えたまま(閉じ忘れの疑い)")
        // 「ビューア」は開いて閉じるまでの時間(見ていた時間)なので、遅さの警告にしない。遅さは、段階(stage)ごとに見る
        if (ms >= 3000 && o.kind != "ビューア") warn(o.kind, "#$id 時間がかかった ${ms}ms ${o.name}")
        // NAS の読み書きの口が、閉じたあとも残っていないか(少し待ってから見る。画面の後始末は、閉じたあとに走るため)
        val smb0 = o.smb
        if (smbOpenHandles.get() > smb0) {
            main.postDelayed({
                val now = smbOpenHandles.get()
                if (enabled && now > smb0) warn(o.kind, "#$id 終わったのに NAS の読み書きが ${now - smb0} 個、開いたまま(閉じ忘れの疑い) ${o.name}")
            }, 2500)
        }
    }

    /** いま追っている操作の、ファイルの情報(失敗の記録に付ける)。 */
    fun context(): String {
        val o = ops[cur] ?: return "Java ${heapMb()}MB / 最大 ${Runtime.getRuntime().maxMemory() / (1024 * 1024)}MB"
        return "${o.name} / Java ${heapMb()}MB / 最大 ${Runtime.getRuntime().maxMemory() / (1024 * 1024)}MB / FD ${fdCount()}"
    }

    /** 読み込みの 1 段階の始まり(stage が使う)。 */
    fun stageStart(what: String): Long {
        step("開始", what)
        return SystemClock.elapsedRealtime()
    }

    /** 段階が終わった。結果が LoadFailure なら失敗として、ファイルの情報つきで残す。 */
    fun stageDone(what: String, t0: Long, r: Any?) {
        val ms = SystemClock.elapsedRealtime() - t0
        if (r is LoadFailure) error("読込", "#$cur 失敗 $what: ${r.message} (${ms}ms) ${context()}", null)
        else step("完了", "$what (${ms}ms)")
        if (ms >= 3000) warn("読込", "#$cur 遅い $what ${ms}ms ${context()}")
    }

    /** 段階が例外で終わった(取り消しは失敗にしない)。 */
    fun stageThrew(what: String, t0: Long, e: Throwable) {
        val ms = SystemClock.elapsedRealtime() - t0
        if (e is kotlinx.coroutines.CancellationException) step("中断", "$what (${ms}ms)")
        else error("読込", "#$cur 例外 $what (${ms}ms) ${context()}", e)
    }

    /**
     * 読み込みの 1 段階(判定・解析・変換・描画の準備など)を、かかった時間つきで記録する。
     * 結果が LoadFailure なら失敗、例外なら例外として、ファイル名・大きさ・メモリと一緒に残す。オフのときは、そのまま実行するだけ。
     */
    inline fun <T> stage(what: String, block: () -> T): T {
        if (!enabled) return block()
        val t0 = stageStart(what)
        try {
            val r = block()
            stageDone(what, t0, r)
            return r
        } catch (e: Throwable) {
            stageThrew(what, t0, e)
            throw e
        }
    }

    /** 操作の失敗(例外つき)。 */
    fun fail(id: Int, e: Throwable?) {
        if (!enabled) return
        val o = ops[id]
        error(o?.kind ?: "操作", "#$id 失敗 ${o?.name ?: ""}", e)
        end(id, "失敗で終了")
    }

    /** 異常終了の直前。別スレッドを待たず、その場でファイルに書く。 */
    fun crash(thread: String, e: Throwable) {
        if (!enabled) return
        // 落ちる直前までの行が、別スレッドの待ち行列に残っていることがある。先にそれを書き終えさせてから、最後の行を書く
        runCatching { io.submit {}.get(800, java.util.concurrent.TimeUnit.MILLISECONDS) }
        runCatching {
            PerfLog.event("${DebugLines.ERR}[異常終了] スレッド $thread: ${e.javaClass.name}: ${e.message}\n" + e.stackTrace.take(12).joinToString("\n") { "    at $it" })
        }
    }

    /** かかった時間を測って、結果も一緒に記録する。オフなら、そのまま実行するだけ。 */
    inline fun <T> timed(tag: String, what: () -> String, describe: (T) -> String = { "" }, block: () -> T): T {
        if (!enabled) return block()
        val t0 = SystemClock.elapsedRealtime()
        try {
            val r = block()
            val ms = SystemClock.elapsedRealtime() - t0
            log(tag, "${what()} → 成功 ${describe(r)} (${ms}ms)".replace("  ", " "))
            return r
        } catch (e: Throwable) {
            val ms = SystemClock.elapsedRealtime() - t0
            error(tag, "${what()} → 失敗 (${ms}ms)", e)
            throw e
        }
    }

    /** 画面に重ねて見せる、新しい行(古い順に、最大 n 行)。 */
    fun recent(n: Int): List<String> = synchronized(ring) {
        // 画面に触れた・キーを押した、の行は数が多く、下の重ね表示では大事な行を押し流すので出さない(全文には残る)
        ring.filter { !it.contains("[操作] 触れ") && !it.contains("[操作] 離し") && !it.contains("[操作] 指が") && !it.contains("[操作] キー") }.takeLast(n)
    }

    fun clearMemory() {
        synchronized(ring) { ring.clear() }
        postTick()
    }

    private fun postTick() {
        if (tickPending) return
        tickPending = true
        main.postDelayed({ tickPending = false; tick++ }, 150)
    }
}

/**
 * runCatching と同じ(失敗しても止めずに Result で返す)だが、デバッグモード中は、握りつぶした失敗を警告として記録する。
 * 「失敗しても続ける」場所の失敗が、あとから分かるようにするためのもの。オフのときは runCatching と同じ速さ。
 */
inline fun <T> runLogged(tag: String, block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (e: Throwable) {
        if (e !is java.util.concurrent.CancellationException) DebugMode.warn(tag, "失敗したが続けた", e)
        Result.failure(e)
    }
}
