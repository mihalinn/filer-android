package local.filemanager

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Environment

/**
 * デバッグモード中だけ、アプリの外から来る出来事(画面の出入り・受け取った共有や「このアプリで開く」・許可・つながり方・設定の変更・メモリ不足)を記録する。
 * すべて「記録するだけ」で、アプリの動きは変えない。
 */
internal object DebugEvents {
    private var app: Application? = null
    private var registered = false
    private var prefs: SharedPreferences? = null
    private var cm: ConnectivityManager? = null

    private val lifecycle = object : Application.ActivityLifecycleCallbacks {
        private fun log(a: Activity, what: String) = DebugMode.log("画面", "${a.javaClass.simpleName} $what")
        override fun onActivityCreated(a: Activity, b: Bundle?) = log(a, "作られた" + if (b != null) "(作り直し)" else "")
        override fun onActivityStarted(a: Activity) = log(a, "見えた")
        override fun onActivityResumed(a: Activity) {
            log(a, "前面に出た")
            permissions(a)
        }
        override fun onActivityPaused(a: Activity) = log(a, "前面から外れた")
        override fun onActivityStopped(a: Activity) = log(a, "見えなくなった")
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
        override fun onActivityDestroyed(a: Activity) = log(a, "破棄された" + if (a.isChangingConfigurations) "(回転などの作り直し)" else "")
    }

    private val callbacks = object : android.content.ComponentCallbacks2 {
        override fun onConfigurationChanged(c: android.content.res.Configuration) {
            DebugMode.log("端末", "設定が変わった(回転・言語・文字の大きさ・ダークモードなど) 向き=${c.orientation} 言語=${c.locales.toLanguageTags()} 文字=${c.fontScale}")
        }
        override fun onLowMemory() = DebugMode.warn("メモリ", "端末のメモリが少ない(onLowMemory)")
        override fun onTrimMemory(level: Int) {
            val name = when {
                level >= 80 -> "BACKGROUND以降(強い)"
                level >= 60 -> "MODERATE"
                level >= 40 -> "BACKGROUND"
                level >= 20 -> "UI_HIDDEN"
                level >= 15 -> "RUNNING_CRITICAL"
                level >= 10 -> "RUNNING_LOW"
                level >= 5 -> "RUNNING_MODERATE"
                else -> "$level"
            }
            if (level >= 10) DebugMode.warn("メモリ", "メモリを減らすよう求められた($name, level=$level)")
            else DebugMode.log("メモリ", "メモリの状況 $name (level=$level)")
        }
    }

    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n: Network) = DebugMode.log("通信", "つながった ${describe(n)}")
        override fun onLost(n: Network) = DebugMode.warn("通信", "切れた")
        override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) {
            // 速さの目安は絶えず変わるので、種類・インターネット確認・従量が変わったときだけ記録する
            val key = describe(c).substringBefore(" 下り")
            if (key != lastNet) {
                lastNet = key
                DebugMode.log("通信", "性質が変わった ${describe(c)}")
            }
        }
        override fun onUnavailable() = DebugMode.warn("通信", "つながらない")
    }

    private var lastNet = ""

    private fun describe(n: Network): String = cm?.getNetworkCapabilities(n)?.let { describe(it) } ?: "?"

    private fun describe(c: NetworkCapabilities): String {
        val kind = buildList {
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("モバイル")
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("有線")
            if (c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
        }.joinToString("+").ifEmpty { "不明" }
        val ok = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val metered = !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return "$kind インターネット確認=${if (ok) "済" else "未"} 従量=${if (metered) "はい" else "いいえ"} 下り=${c.linkDownstreamBandwidthKbps}kbps"
    }

    // 値を記録してはいけない名前(念のため)。鍵の名前だけ残す
    private val SECRET = Regex("pass|pw|token|secret|key|cred|auth", RegexOption.IGNORE_CASE)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == null) return@OnSharedPreferenceChangeListener
        val v = if (SECRET.containsMatchIn(key)) "(伏せた)" else p.all[key]?.toString()?.take(120) ?: "(削除)"
        DebugMode.log("設定", "保存 $key = $v")
    }

    /** デバッグモードがオンになったとき(起動時にオンのときも)。 */
    fun start(ctx: Context) {
        val a = ctx.applicationContext as? Application ?: return
        if (registered) return
        registered = true
        app = a
        a.registerActivityLifecycleCallbacks(lifecycle)
        a.registerComponentCallbacks(callbacks)
        prefs = a.getSharedPreferences("fm", Context.MODE_PRIVATE).also { it.registerOnSharedPreferenceChangeListener(prefListener) }
        cm = a.getSystemService(ConnectivityManager::class.java)
        runLogged("DebugEvents") { cm?.registerDefaultNetworkCallback(network) }
        exitHistory(a)
        DebugMode.log("通信", "いまの状態 " + (cm?.let { c -> c.getNetworkCapabilities(c.activeNetwork)?.let { describe(it) } } ?: "つながっていない"))
    }

    fun stop() {
        if (!registered) return
        registered = false
        val a = app ?: return
        a.unregisterActivityLifecycleCallbacks(lifecycle)
        a.unregisterComponentCallbacks(callbacks)
        prefs?.unregisterOnSharedPreferenceChangeListener(prefListener)
        runCatching { cm?.unregisterNetworkCallback(network) }
    }

    /** 前に終わったときの理由を OS が覚えているので、直近の分を記録に書く(落ちた・メモリ不足で消された・ANR など)。 */
    private fun exitHistory(ctx: Context) {
        runLogged("DebugEvents") {
            val am = ctx.getSystemService(android.app.ActivityManager::class.java)
            val fmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.JAPAN)
            for (e in am.getHistoricalProcessExitReasons(ctx.packageName, 0, 8)) {
                val reason = when (e.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH -> "例外で落ちた"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "ネイティブで落ちた"
                    android.app.ApplicationExitInfo.REASON_ANR -> "応答なし(ANR)"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "メモリ不足で消された"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "ユーザーが止めた"
                    android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "設定から強制停止"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "シグナルで終了"
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "資源を使いすぎ"
                    android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "起動に失敗"
                    android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "許可の変更"
                    android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "依存先が終了"
                    android.app.ApplicationExitInfo.REASON_OTHER -> "その他"
                    android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "自分で終了"
                    else -> "理由 ${e.reason}"
                }
                val bad = e.reason in listOf(
                    android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                    android.app.ApplicationExitInfo.REASON_ANR, android.app.ApplicationExitInfo.REASON_LOW_MEMORY,
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
                )
                val text = "前の終了 ${fmt.format(java.util.Date(e.timestamp))} $reason (pid ${e.pid}) 使用メモリ ${e.pss / 1024}MB" + (e.description?.let { " / $it" } ?: "")
                if (bad) DebugMode.warn("終了履歴", text) else DebugMode.log("終了履歴", text)
            }
        }
    }

    private var lastPerm = ""

    /** 許可の状態(変わったときだけ記録する)。 */
    private fun permissions(ctx: Context) {
        val s = "全ファイル=${Environment.isExternalStorageManager()} 通知=" +
            (if (android.os.Build.VERSION.SDK_INT >= 33) ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED else "不要") +
            " インストール=" + ctx.packageManager.canRequestPackageInstalls()
        if (s != lastPerm) {
            DebugMode.log("許可", (if (lastPerm.isEmpty()) "状態 " else "変わった ") + s)
            lastPerm = s
        }
    }

    /** 画面への触れ方(押した・離した)。座標と、押していた時間だけ。 */
    private var downAt = 0L
    fun touch(e: android.view.MotionEvent) {
        if (!DebugMode.enabled) return
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { downAt = e.eventTime; DebugMode.log("操作", "触れた (${e.x.toInt()},${e.y.toInt()})") }
            android.view.MotionEvent.ACTION_UP -> DebugMode.log("操作", "離した (${e.x.toInt()},${e.y.toInt()}) ${e.eventTime - downAt}ms")
            android.view.MotionEvent.ACTION_POINTER_DOWN -> DebugMode.log("操作", "指が増えた ${e.pointerCount}本")
            android.view.MotionEvent.ACTION_CANCEL -> DebugMode.log("操作", "触れたのが取り消された")
        }
    }

    /** 戻る・音量などのキー。 */
    fun key(e: android.view.KeyEvent) {
        if (!DebugMode.enabled || e.action != android.view.KeyEvent.ACTION_DOWN || e.repeatCount != 0) return
        DebugMode.log("操作", "キー ${android.view.KeyEvent.keyCodeToString(e.keyCode)}")
    }

    /** 受け取った Intent(共有・「このアプリで開く」・選ぶ・開き直し)。ファイルの中身ではなく、種類と付属の名前だけを残す。 */
    fun intent(where: String, i: Intent?) {
        if (!DebugMode.enabled || i == null) return
        val extras = runCatching { i.extras?.keySet()?.joinToString(",") }.getOrNull().orEmpty()
        val clip = i.clipData?.itemCount ?: 0
        DebugMode.log("受け取り", "$where action=${i.action} type=${i.type} data=${i.data?.let { "${it.scheme}://${it.authority}" } ?: "-"} clip=$clip extras=[$extras] flags=0x${Integer.toHexString(i.flags)} from=${i.`package` ?: i.component?.packageName ?: "-"}")
    }
}
