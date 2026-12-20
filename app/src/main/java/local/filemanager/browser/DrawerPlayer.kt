package local.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi

/**
 * 左のメニューの一番下に固定する、小さなプレイヤー。再生していないときも枠だけは残る(操作は効かない)。
 * 再生中は、本体を押すと再生画面へ戻る。再生エンジンは PlaybackHolder のものをそのまま操作する(位置は途切れない)。
 * open: メニューが開いている間だけ、進み具合を 0.5 秒おきに読む(閉じている間は動かさない)。
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun DrawerPlayer(vm: FmViewModel, open: Boolean, close: () -> Unit) {
    val player = PlaybackHolder.active
    if (player == null) {
        PlayerBar(
            active = false, title = Txt(R.string.drawer_player_idle), isVideo = false, playing = false, multi = false,
            position = 0L, duration = 0L, onOpen = {}, onStop = {}, onPrev = {}, onBack = {}, onToggle = {},
            onForward = {}, onNext = {}, onSeek = {},
        )
        return
    }
    var wantPlay by remember(player) { mutableStateOf(player.playWhenReady) }
    var state by remember(player) { mutableStateOf(player.playbackState) }
    var title by remember(player) { mutableStateOf(currentTitle(player)) }
    var multi by remember(player) { mutableStateOf(player.mediaItemCount > 1) }
    var position by remember(player) { mutableLongStateOf(player.currentPosition) }
    var duration by remember(player) { mutableLongStateOf(player.duration.takeIf { it != C.TIME_UNSET } ?: 0L) }
    val isVideo = player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { wantPlay = playWhenReady }
            override fun onPlaybackStateChanged(playbackState: Int) { state = playbackState }
            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) { title = currentTitle(player) }
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) { title = currentTitle(player) }
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) { multi = player.mediaItemCount > 1 }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player, open) {
        while (open) {
            position = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0L
            kotlinx.coroutines.delay(500)
        }
    }

    PlayerBar(
        active = true, title = title, isVideo = isVideo, playing = wantPlay && state != Player.STATE_ENDED, multi = multi,
        position = position, duration = duration,
        onOpen = { vm.showPlayer(); close() },
        onStop = { PlaybackHolder.stop() },
        onPrev = { player.seekToPreviousMediaItem() },
        onBack = { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) },
        onToggle = {
            if (state == Player.STATE_ENDED) {
                player.seekToDefaultPosition(0)
                player.play()
            } else if (wantPlay) player.pause() else player.play()
        },
        onForward = { player.seekTo(player.currentPosition + 10_000) },
        onNext = { player.seekToNextMediaItem() },
        onSeek = { f -> player.seekTo((f * duration).toLong()) },
    )
}

/** 見た目だけの部品(3 段: 題名と停止 / 進み具合 / 操作ボタン)。active=false は「何も再生していない」ときで、操作は効かない。 */
@Composable
private fun PlayerBar(
    active: Boolean, title: String, isVideo: Boolean, playing: Boolean, multi: Boolean,
    position: Long, duration: Long,
    onOpen: () -> Unit, onStop: () -> Unit, onPrev: () -> Unit, onBack: () -> Unit, onToggle: () -> Unit,
    onForward: () -> Unit, onNext: () -> Unit, onSeek: (Float) -> Unit,
) {
    val pal = LocalPal.current
    var seeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }
    val shape = RoundedCornerShape(12.dp)
    val canSeek = active && duration > 0
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(shape).background(pal.tileBg).padding(horizontal = 10.dp, vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp)).clickable(enabled = active, onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (isVideo) Icons.Default.Movie else Icons.Default.MusicNote, null, tint = if (active) pal.accent else pal.subText, modifier = Modifier.size(22.dp))
            Text(
                title, fontSize = 13.sp, color = if (active) pal.text else pal.subText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            IconButton(onClick = onStop, enabled = active, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, Txt(R.string.drawer_player_stop), tint = pal.subText.copy(alpha = if (active) 1f else 0.3f), modifier = Modifier.size(22.dp))
            }
        }
        val fraction = if (seeking) seekFraction else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        Row(Modifier.fillMaxWidth().height(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(formatClock(if (seeking) (seekFraction * duration).toLong() else position), fontSize = 10.sp, color = pal.subText)
            ThinSeekBar(
                fraction = fraction, enabled = canSeek,
                onDrag = { seeking = true; seekFraction = it },
                onDone = { f -> seeking = false; onSeek(f) },
                onCancel = { seeking = false },
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            Text(if (duration > 0) formatClock(duration) else "--:--", fontSize = 10.sp, color = pal.subText)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            val off = 0.3f
            IconButton(onClick = onPrev, enabled = active && multi, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.SkipPrevious, Txt(R.string.player_chrome_003), tint = pal.text.copy(alpha = if (active && multi) 1f else off), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onBack, enabled = active, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Replay10, Txt(R.string.player_chrome_004), tint = pal.text.copy(alpha = if (active) 1f else off), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onToggle, enabled = active, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (playing) Txt(R.string.player_chrome_005) else Txt(R.string.player_chrome_006),
                    tint = pal.accent.copy(alpha = if (active) 1f else off), modifier = Modifier.size(28.dp),
                )
            }
            IconButton(onClick = onForward, enabled = active, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Forward10, Txt(R.string.player_chrome_007), tint = pal.text.copy(alpha = if (active) 1f else off), modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onNext, enabled = active && multi, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.SkipNext, Txt(R.string.player_chrome_008), tint = pal.text.copy(alpha = if (active && multi) 1f else off), modifier = Modifier.size(22.dp))
            }
        }
    }
}

/** 細い進み具合の棒。押した所へ移動、横になぞって動かす(離したときに onDone)。 */
@Composable
private fun ThinSeekBar(
    fraction: Float, enabled: Boolean, onDrag: (Float) -> Unit, onDone: (Float) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier,
) {
    val pal = LocalPal.current
    var last by remember { mutableFloatStateOf(0f) }
    Box(
        modifier.height(20.dp)
            .pointerInput(enabled) {
                if (enabled) detectTapGestures { o -> onDone((o.x / size.width).coerceIn(0f, 1f)) }
            }
            .pointerInput(enabled) {
                if (enabled) detectHorizontalDragGestures(
                    onDragStart = { o -> last = (o.x / size.width).coerceIn(0f, 1f); onDrag(last) },
                    onDragEnd = { onDone(last) },
                    onDragCancel = onCancel,
                    onHorizontalDrag = { change, _ -> last = (change.position.x / size.width).coerceIn(0f, 1f); onDrag(last) },
                )
            }
            .drawBehind {
                val h = 4.dp.toPx()
                val y = (size.height - h) / 2
                val r = CornerRadius(h / 2, h / 2)
                drawRoundRect(pal.divider, Offset(0f, y), Size(size.width, h), r)
                if (enabled) {
                    drawRoundRect(pal.accent, Offset(0f, y), Size(size.width * fraction, h), r)
                    drawCircle(pal.accent, 6.dp.toPx(), Offset(size.width * fraction, size.height / 2))
                }
            },
    )
}

/** 題名。曲のタグにあればそれ、無ければファイル名。 */
@androidx.annotation.OptIn(UnstableApi::class)
private fun currentTitle(p: Player): String =
    (p.mediaMetadata.title ?: p.mediaMetadata.displayTitle ?: p.currentMediaItem?.mediaMetadata?.displayTitle)?.toString().orEmpty()
