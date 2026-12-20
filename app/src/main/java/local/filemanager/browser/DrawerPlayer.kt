package local.filemanager

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
 * 左のメニューの一番上に出す、小さなプレイヤー。動画・音声が再生中(一時停止中も)のときだけ出る。
 * 本体を押すと再生画面へ戻る。再生エンジンは PlaybackHolder のものをそのまま操作する(位置は途切れない)。
 * open: メニューが開いている間だけ、進み具合を 0.5 秒おきに読む(閉じている間は動かさない)。
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun DrawerPlayer(vm: FmViewModel, open: Boolean, close: () -> Unit) {
    val player = PlaybackHolder.active ?: return
    val pal = LocalPal.current
    var wantPlay by remember(player) { mutableStateOf(player.playWhenReady) }
    var state by remember(player) { mutableStateOf(player.playbackState) }
    var title by remember(player) { mutableStateOf(currentTitle(player)) }
    var multi by remember(player) { mutableStateOf(player.mediaItemCount > 1) }
    var position by remember(player) { mutableLongStateOf(player.currentPosition) }
    var duration by remember(player) { mutableLongStateOf(player.duration.takeIf { it != C.TIME_UNSET } ?: 0L) }
    var seeking by remember { mutableStateOf(false) }
    var seekFraction by remember { mutableFloatStateOf(0f) }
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

    val playing = wantPlay && state != Player.STATE_ENDED
    val shape = RoundedCornerShape(12.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).clip(shape).background(pal.tileBg).padding(horizontal = 10.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { vm.showPlayer(); close() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (isVideo) Icons.Default.Movie else Icons.Default.MusicNote, null, tint = pal.accent, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(Txt(R.string.drawer_player_now), fontSize = 11.sp, color = pal.subText)
                Text(title, fontSize = 14.sp, color = pal.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { PlaybackHolder.stop() }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, Txt(R.string.drawer_player_stop), tint = pal.subText, modifier = Modifier.size(20.dp))
            }
        }
        val fraction = if (seeking) seekFraction else if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatClock(if (seeking) (seekFraction * duration).toLong() else position), fontSize = 11.sp, color = pal.subText)
            Slider(
                value = fraction,
                onValueChange = { seeking = true; seekFraction = it },
                onValueChangeFinished = {
                    player.seekTo((seekFraction * duration).toLong())
                    seeking = false
                },
                enabled = duration > 0,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                colors = SliderDefaults.colors(thumbColor = pal.accent, activeTrackColor = pal.accent, inactiveTrackColor = pal.divider),
            )
            Text(if (duration > 0) formatClock(duration) else "--:--", fontSize = 11.sp, color = pal.subText)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { player.seekToPreviousMediaItem() }, enabled = multi) {
                Icon(Icons.Default.SkipPrevious, Txt(R.string.player_chrome_003), tint = pal.text.copy(alpha = if (multi) 1f else 0.3f))
            }
            IconButton(onClick = { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }) {
                Icon(Icons.Default.Replay10, Txt(R.string.player_chrome_004), tint = pal.text)
            }
            IconButton(onClick = {
                if (state == Player.STATE_ENDED) {
                    player.seekToDefaultPosition(0)
                    player.play()
                } else if (wantPlay) player.pause() else player.play()
            }) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (playing) Txt(R.string.player_chrome_005) else Txt(R.string.player_chrome_006), tint = pal.accent, modifier = Modifier.size(34.dp),
                )
            }
            IconButton(onClick = { player.seekTo(player.currentPosition + 10_000) }) {
                Icon(Icons.Default.Forward10, Txt(R.string.player_chrome_007), tint = pal.text)
            }
            IconButton(onClick = { player.seekToNextMediaItem() }, enabled = multi) {
                Icon(Icons.Default.SkipNext, Txt(R.string.player_chrome_008), tint = pal.text.copy(alpha = if (multi) 1f else 0.3f))
            }
        }
    }
}

/** 題名。曲のタグにあればそれ、無ければファイル名。 */
@androidx.annotation.OptIn(UnstableApi::class)
private fun currentTitle(p: Player): String =
    (p.mediaMetadata.title ?: p.mediaMetadata.displayTitle ?: p.currentMediaItem?.mediaMetadata?.displayTitle)?.toString().orEmpty()
