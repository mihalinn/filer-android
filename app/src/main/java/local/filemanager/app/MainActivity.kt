package local.filemanager

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: FmViewModel by viewModels()
    private var hasAccess by mutableStateOf(false)

    /** 設定で選んだ言語を、画面(Compose の標準の文字も)に反映する */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(Languages.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 落ちたときに、原因(スタックトレース)を次の起動で見られるよう記録する
        CrashLog.install(this)
        PerfLog.start(this)
        DebugMode.start(this)
        BgTasks.attach(this)
        // 上部バーは常に濃い色なので、ステータスバーの文字は常に白にする
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val actions = Actions(openFile = ::openFile, share = ::share, openUrl = ::openUrl, requestNotifications = ::requestNotificationsNow, pickDone = ::finishPick, pickFolderDone = ::finishPickFolder)
        // 画面の回転などで作り直されたときは、同じ共有を二重に受け取らない
        if (savedInstanceState == null) {
            DebugEvents.intent("起動", intent)
            handleSharedIntent(intent)
            handleInstallIntent(intent)
            handlePickIntent(intent)
            handlePlayerIntent(intent)
        }
        setContent {
            FmTheme(vm.themeMode, vm.themeColor) {
                AppRoot(vm, hasAccess, onRequestAccess = ::requestAccess, actions = actions)
                DebugOverlay()
                LogViewerOverlay(vm)
            }
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        DebugEvents.touch(ev)
        return super.dispatchTouchEvent(ev)
    }

    // 画面が受け取らなかったキー(戻るなど)を記録する。dispatchKeyEvent は Android の部品の中だけで使う決まりの口なので、使わない
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        DebugEvents.key(event)
        return super.onKeyDown(keyCode, event)
    }

    // 通知の許可。断られても、コピーなどは動く(進み具合が通知に出ないだけ)
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { DebugMode.log("許可", "通知の許可の結果 許可=$it") }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DebugEvents.intent("新しい Intent", intent)
        handleSharedIntent(intent)
        handleInstallIntent(intent)
        handlePickIntent(intent)
        handlePlayerIntent(intent)
    }

    /** 再生中の通知を押して開かれたら、再生画面に戻す。 */
    private fun handlePlayerIntent(i: Intent?) {
        if (i?.action == PlaybackHolder.ACTION_SHOW_PLAYER) vm.showPlayer()
    }

    /**
     * 他のアプリから「ファイルを選んで」(GET_CONTENT)・「フォルダを選んで」(PICK_FOLDER)と開かれたら、選ぶ状態にする。
     * EXTRA_START_DIR(フォルダのパス)があれば、最初にそのフォルダを開く。
     * 「このフォルダを開いて」(OPEN_FOLDER。EXTRA_PATH)なら、そのフォルダを開く。
     */
    private fun handlePickIntent(i: Intent?) {
        when (i?.action) {
            Intent.ACTION_GET_CONTENT -> {
                val types = runLogged("MainActivity") { i.getStringArrayExtra(Intent.EXTRA_MIME_TYPES) }.getOrNull()
                val start = PickRequest.safeDir(runLogged("MainActivity") { i.getStringExtra(EXTRA_START_DIR) }.getOrNull())
                vm.startPick(PickRequest.of(i.type, types, i.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)), start)
            }
            ACTION_PICK_FOLDER -> {
                val start = PickRequest.safeDir(runLogged("MainActivity") { i.getStringExtra(EXTRA_START_DIR) }.getOrNull())
                vm.startPick(PickRequest.forFolder(), start)
            }
            ACTION_OPEN_FOLDER -> {
                val path = PickRequest.safeDir(runLogged("MainActivity") { i.getStringExtra(EXTRA_PATH) }.getOrNull())
                if (path != null) vm.openFolderFromOutside(path)
                else Toast.makeText(this, Txt(R.string.open_folder_missing), Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** 選んだフォルダのパスを、頼んだアプリへ返して、この画面を閉じる(null はキャンセル)。 */
    private fun finishPickFolder(path: String?) {
        if (path == null) {
            setResult(RESULT_CANCELED)
        } else {
            setResult(RESULT_OK, Intent().putExtra(EXTRA_PATH, path))
        }
        finish()
    }

    /** 選んだファイルを、頼んだアプリへ返して、この画面を閉じる(null はキャンセル)。 */
    private fun finishPick(files: List<File>?) {
        if (files.isNullOrEmpty()) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        val uris = files.map { uriOf(it) }
        val clip = android.content.ClipData.newUri(contentResolver, "files", uris.first())
        uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
        val result = Intent().setData(uris.first())
        result.clipData = clip
        result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        setResult(RESULT_OK, result)
        finish()
    }

    /** 「更新をダウンロードしました」の通知から開かれたら、インストールの画面を開く。 */
    private fun handleInstallIntent(i: Intent?) {
        if (i?.getBooleanExtra(TransferService.EXTRA_INSTALL_UPDATE, false) != true) return
        i.removeExtra(TransferService.EXTRA_INSTALL_UPDATE)
        vm.updater.installPending()
    }

    /** 他のアプリの「共有」で渡されたものを受け取り、保存先を選ぶ状態にする。 */
    private fun handleSharedIntent(i: Intent?) {
        if (i == null || (i.action != Intent.ACTION_SEND && i.action != Intent.ACTION_SEND_MULTIPLE)) return
        // 渡されたデータは相手のアプリ次第で、壊れていると読み取りで例外になる。落とさず「受け取れない」ことにする
        val files = runCatching {
            val uris: List<Uri> = if (Build.VERSION.SDK_INT >= 33) {
                if (i.action == Intent.ACTION_SEND) listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
                else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            } else {
                @Suppress("DEPRECATION")
                if (i.action == Intent.ACTION_SEND) listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
                else i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            }
            // 他のアプリのファイルを file:// で直接渡されても、読めない・危ないので受け付けない(content:// だけ)
            val list = uris.filter { it.scheme == "content" }.map { uri -> describe(uri) }.toMutableList()
            if (list.isEmpty()) {
                val text = i.getStringExtra(Intent.EXTRA_TEXT)
                if (!text.isNullOrBlank()) {
                    val subject = i.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }?.take(60) ?: Txt(R.string.main_activity_001)
                    val name = FileOps.safeFileName(subject, Txt(R.string.main_activity_002)).let { if (it.endsWith(".txt", ignoreCase = true)) it else "$it.txt" }
                    list.add(IncomingFile(name, text.toByteArray().size.toLong(), null, text))
                }
            }
            list
        }.getOrDefault(emptyList())
        if (files.isEmpty()) {
            Toast.makeText(this, Txt(R.string.main_activity_003), Toast.LENGTH_SHORT).show()
            return
        }
        vm.receiveShared(files)
    }

    /** 共有された content:// の名前と大きさを、共有元に尋ねる(答えてくれなければ名前は URI の末尾、大きさは不明)。 */
    private fun describe(uri: Uri): IncomingFile {
        var name: String? = null
        var size = -1L
        runLogged("MainActivity") {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
        }
        return IncomingFile(FileOps.safeFileName(name ?: uri.lastPathSegment), size, uri, null)
    }

    private var stoppedAt = 0L

    // 画面の 1 コマごとの描画時間を、動作の記録に集める(重くなったときの確認用)。受け取りは、画面とは別のスレッドで行う
    private val frameThread by lazy { android.os.HandlerThread("filer-frames").also { it.start() } }
    private val frameListener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        PerfLog.frame(metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION))
    }

    /** メモリが足りなくなったとき、作り直せるキャッシュ(サムネイル・PDF の絵)を手放す。 */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // デバッグモード中は DebugEvents が記録する(同じ行が重ならないように)
        if (!DebugMode.enabled) PerfLog.event("メモリの警告(レベル $level)")
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            trimImageCaches()
            clearPdfBitmaps()
        }
    }

    /** 画面が見えていて、動作の記録がオンのときだけ、描画時間の計測を付ける(オフなら負荷をかけない)。 */
    private fun syncFrameListener() {
        removeFrameListener()
        if (Ops.appVisible && PerfLog.enabled) {
            runLogged("MainActivity") {
                window.addOnFrameMetricsAvailableListener(frameListener, android.os.Handler(frameThread.looper))
                frameListening = true
            }
        }
    }

    /** 付けていないものを外すと IllegalArgumentException になる(実機の記録で、起動のたびに出ていた)ので、付けているときだけ外す。 */
    private var frameListening = false

    private fun removeFrameListener() {
        if (!frameListening) return
        frameListening = false
        runLogged("MainActivity") { window.removeOnFrameMetricsAvailableListener(frameListener) }
    }

    override fun onDestroy() {
        PerfLog.onChange = null
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        Ops.appVisible = true
        PerfLog.onChange = { runOnUiThread { syncFrameListener() } }
        syncFrameListener()
        // しばらく裏にいたあとは NAS との接続が切れていることが多い。切れた接続で待たされないよう、先に捨てる
        if (stoppedAt != 0L && android.os.SystemClock.elapsedRealtime() - stoppedAt > 10_000) vm.recycleConnections()
    }

    override fun onStop() {
        Ops.appVisible = false
        removeFrameListener()
        stoppedAt = android.os.SystemClock.elapsedRealtime()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // 設定画面から戻ったとき・USB 等を抜き差ししたときに状態を取り直す
        hasAccess = Environment.isExternalStorageManager()
        if (hasAccess) {
            // 空き容量の問い合わせ(抜き差し中の SD カードなどで止まりうる)は、画面のスレッドでは行わない
            vm.refreshVolumesInBackground()
            vm.reload()
            askNotificationPermissionOnce()
        }
    }

    /** コピー・移動の進み具合を通知に出すための許可(Android 13 以降)を、最初に1回だけ頼む。 */
    /** 初回設定画面から。許可がまだなら頼む(頼んだことは覚えて、あとで重ねて頼まない)。 */
    private fun requestNotificationsNow() {
        if (Build.VERSION.SDK_INT < 33) return
        getSharedPreferences("fm", MODE_PRIVATE).edit().putBoolean("askedNotification", true).apply()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        if (vm.onboarding) return // 案内の中で頼むので、ここでは頼まない
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("fm", MODE_PRIVATE)
        if (prefs.getBoolean("askedNotification", false)) return
        prefs.edit().putBoolean("askedNotification", true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun requestAccess() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun mimeOf(file: File): String {
        val ext = FileOps.extensionOf(file.name)
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: FileOps.mimeOf(file.name)
    }

    private fun uriOf(file: File): Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)

    private fun openFile(file: File) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uriOf(file), mimeOf(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, Txt(R.string.main_activity_004), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, Txt(R.string.main_activity_005), Toast.LENGTH_SHORT).show()
        }
    }

    private fun share(files: List<File>) {
        val onlyFiles = files.filter { it.isFile }
        if (onlyFiles.isEmpty()) {
            Toast.makeText(this, Txt(R.string.main_activity_006), Toast.LENGTH_SHORT).show()
            return
        }
        val intent = if (onlyFiles.size == 1) {
            Intent(Intent.ACTION_SEND)
                .setType(mimeOf(onlyFiles[0]))
                .putExtra(Intent.EXTRA_STREAM, uriOf(onlyFiles[0]))
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(onlyFiles.map { uriOf(it) }))
        }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, Txt(R.string.main_activity_007)))
    }
}

// 他のアプリ(Converter など)とやりとりするための決まり
/** 「フォルダを選んで」。結果は EXTRA_PATH にフォルダのパス。 */
private const val ACTION_PICK_FOLDER = "local.filemanager.action.PICK_FOLDER"
/** 「このフォルダを開いて」。EXTRA_PATH にフォルダのパス。 */
private const val ACTION_OPEN_FOLDER = "local.filemanager.action.OPEN_FOLDER"
/** 最初に開くフォルダのパス(GET_CONTENT・PICK_FOLDER に添える)。 */
private const val EXTRA_START_DIR = "local.filemanager.extra.START_DIR"
private const val EXTRA_PATH = "local.filemanager.extra.PATH"
