package local.filemanager

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 開こうとしているものが、いま再生しているものと同じか。ファイルの一覧(場所の並び)と、開くファイルが同じなら同じ。
 * 画面を開くたびに依頼の入れ物は新しく作られるので、入れ物ではなく中身(場所)で比べる。playingId は、いま再生中のファイルの場所。
 */
internal fun sameViewerTarget(o: FmViewModel.ViewerRequest?, req: FmViewModel.ViewerRequest, playingId: String?): Boolean {
    if (o == null || o.fs.id != req.fs.id) return false
    if (o.files.size != req.files.size || o.files.indices.any { o.files[it].path != req.files[it].path }) return false
    return playingId != null && playingId == req.files[req.index.coerceIn(0, req.files.lastIndex)].path
}

/**
 * 動画・音声の再生エンジン(ExoPlayer)の持ち主。画面ではなくここが持つので、画面を消したり別のアプリに切り替えたりしても再生が続く。
 * プレイヤー画面は [acquire] で受け取り、見えている間だけ [attachUi] で自分を知らせる。画面を閉じる(×・戻る)ときは [stop]。
 * すべてメインスレッドで呼ぶ。
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal object PlaybackHolder {
    /** 一時停止のまま、画面も開いていないときに、再生を終えるまでの時間 */
    const val IDLE_STOP_MS = 10 * 60 * 1000L

    var player: ExoPlayer? = null
        private set
    private var owner: FmViewModel.ViewerRequest? = null

    /** 通知を押したときに、再生画面へ戻すための合図(Intent の action)。 */
    const val ACTION_SHOW_PLAYER = "local.filemanager.action.SHOW_PLAYER"

    /** いま再生を持っているプレイヤー(画面から見えるように、Compose の状態にしてある)。無ければ null。左のメニューの小さなプレイヤーが使う。 */
    var active by mutableStateOf<ExoPlayer?>(null)
        private set
    private var appContext: Context? = null
    private var uiAttached = false
    private val handler = Handler(Looper.getMainLooper())
    private val idleStop = Runnable { if (player?.isPlaying != true) stop() }

    @Volatile
    internal var service: PlaybackService? = null

    private val listener = object : Player.Listener {
        // 再生が止まった・始まった理由をデバッグログに残す(「勝手に止まった」ときの手がかり)
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            DebugMode.d("再生") { "再生の希望 ${if (playWhenReady) "再生" else "一時停止"} 理由=" + when (reason) {
                Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "操作"
                Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "他のアプリが音を使った(音声フォーカスを失った)"
                Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "イヤホンが外れた"
                Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "通知・ヘッドセットなど外から"
                Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "最後まで再生した"
                Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "中断が長すぎた"
                else -> "その他($reason)"
            }
            }
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            DebugMode.d("再生") { "再生の保留 理由=$playbackSuppressionReason(0=なし 1=音声フォーカス待ち)" }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            DebugMode.error("再生", "再生エラー ${error.errorCodeName}", error)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            DebugMode.d("再生") { "状態 " + when (playbackState) { Player.STATE_IDLE -> "待機"; Player.STATE_BUFFERING -> "読み込み中"; Player.STATE_READY -> "再生できる"; Player.STATE_ENDED -> "終わり"; else -> "?" } + " 位置=${player?.currentPosition}ms" }
            // 画面が無いまま最後まで再生し終えたら、終える(画面があるときは、もう一度再生できるよう残す)
            if (playbackState == Player.STATE_ENDED && !uiAttached) stop() else refreshIdle()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            refreshIdle()
        }
    }

    /** 戻って開き直すための依頼(いま再生中のファイルを開いた形)。再生が無ければ null。 */
    fun currentRequest(): FmViewModel.ViewerRequest? {
        val o = owner ?: return null
        val p = player ?: return null
        return o.copy(index = p.currentMediaItemIndex.coerceIn(0, o.files.lastIndex))
    }

    /** 同じものなら、いまの再生を引き継ぐ(位置もそのまま)。違えば前の再生を終えて、新しく作る。 */
    fun acquire(ctx: Context, req: FmViewModel.ViewerRequest, subs: List<SideSub>): ExoPlayer {
        val cur = player
        if (cur != null && (owner === req || sameViewerTarget(owner, req, cur.currentMediaItem?.mediaId))) {
            owner = req
            return cur
        }
        release()
        val app = ctx.applicationContext
        appContext = app
        val p = createPlayer(app, req, subs)
        p.addListener(listener)
        player = p
        active = p
        owner = req
        service?.rebind(p)
        return p
    }

    /** プレイヤー画面が見える状態になった。再生サービス(通知・画面オフでも続ける役)を動かす。 */
    fun attachUi() {
        uiAttached = true
        handler.removeCallbacks(idleStop)
        val app = appContext ?: return
        if (player != null && service == null) runLogged("PlaybackService") { app.startService(Intent(app, PlaybackService::class.java)) }
    }

    /** プレイヤー画面が消えた(画面を閉じたのではなく、アプリ側の都合で)。再生は続ける。 */
    fun detachUi() {
        uiAttached = false
        if (player?.playbackState == Player.STATE_ENDED) stop() else refreshIdle()
    }

    /** 再生を終えて、通知も消す。画面を閉じたときに呼ぶ。 */
    fun stop() {
        release()
        service?.stopSelf()
    }

    /** 再生サービスが先に終わったとき(OS に止められたなど)。画面が無ければ再生も終える。 */
    internal fun onServiceGone() {
        service = null
        if (!uiAttached) release()
    }

    private fun release() {
        handler.removeCallbacks(idleStop)
        val p = player ?: return
        // 通知の側(セッション)を先に外してから、再生エンジンを手放す
        service?.dropSession()
        player = null
        active = null
        owner = null
        p.removeListener(listener)
        p.release()
    }

    private fun refreshIdle() {
        handler.removeCallbacks(idleStop)
        val p = player ?: return
        if (!uiAttached && !p.isPlaying) handler.postDelayed(idleStop, IDLE_STOP_MS)
    }
}

/** 通知の見た目。曲のタグに題名が無いときは、ファイル名を題名にする。 */
@androidx.annotation.OptIn(UnstableApi::class)
private class FilerNotificationProvider(ctx: Context) : DefaultMediaNotificationProvider(
    ctx,
    NotificationIdProvider { DEFAULT_NOTIFICATION_ID },
    DEFAULT_CHANNEL_ID,
    R.string.playback_channel_name,
) {
    override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? = metadata.title ?: metadata.displayTitle
}

/**
 * 画面を消しても再生を続ける役(メディア再生のフォアグラウンドサービス)。
 * 通知に、曲名・ジャケット・前へ/再生・一時停止/次へ・シークバーを出し、ロック画面やイヤホンのボタンからも操作できる(Media3 が作る)。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        PlaybackHolder.service = this
        setMediaNotificationProvider(FilerNotificationProvider(this))
        val p = PlaybackHolder.player
        if (p == null) {
            stopSelf()
            return
        }
        bind(p)
    }

    /** 別のファイルの再生に切り替わったとき、通知の持ち主を付け替える。 */
    internal fun rebind(p: Player) {
        dropSession()
        bind(p)
    }

    internal fun dropSession() {
        session?.let {
            removeSession(it)
            it.release()
        }
        session = null
    }

    private fun bind(p: Player) {
        // 通知を押したら、アプリの一覧ではなく、再生画面に戻す
        val launch = Intent(this, MainActivity::class.java).setAction(PlaybackHolder.ACTION_SHOW_PLAYER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val s = MediaSession.Builder(this, p).setSessionActivity(open).build()
        session = s
        addSession(s)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** 最近使ったアプリから消されたとき。流れていなければ終える(流れているあいだは、通知から操作できるまま続ける)。 */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (PlaybackHolder.player?.isPlaying != true) PlaybackHolder.stop()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        PlaybackHolder.onServiceGone()
        super.onDestroy()
    }
}
