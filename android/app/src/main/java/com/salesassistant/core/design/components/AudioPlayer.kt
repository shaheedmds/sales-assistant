package com.salesassistant.core.design.components

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.salesassistant.core.common.Formatters
import com.salesassistant.core.design.AppTheme
import kotlinx.coroutines.delay

/** Shared playback state so the transcript can highlight the active segment and seek the audio. */
@Stable
class PlayerController internal constructor(private val player: ExoPlayer) {
    var positionMs by mutableLongStateOf(0L); internal set
    var durationMs by mutableLongStateOf(0L); internal set
    var isPlaying by mutableStateOf(false); internal set
    var error by mutableStateOf<String?>(null); internal set

    fun toggle() { if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() } }
    fun seekTo(ms: Long) { player.seekTo(ms.coerceAtLeast(0)); positionMs = ms }
    fun seekBy(deltaMs: Long) = seekTo((player.currentPosition + deltaMs).coerceIn(0, durationMs.coerceAtLeast(0)))
    fun playFrom(seconds: Double) { seekTo((seconds * 1000).toLong()); player.play() }
}

@Composable
fun rememberPlayerController(uri: String?): PlayerController? {
    if (uri == null) return null
    val context = LocalContext.current
    val player = remember(uri) {
        ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(Uri.parse(uri))); prepare() }
    }
    val controller = remember(player) { PlayerController(player) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { controller.isPlaying = isPlaying }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) controller.durationMs = player.duration.coerceAtLeast(0)
            }
            override fun onPlayerError(error: PlaybackException) { controller.error = "This recording can't be played (${error.errorCodeName})" }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    LaunchedEffect(player) {
        while (true) { controller.positionMs = player.currentPosition; delay(250) }
    }
    return controller
}

@Composable
fun AudioPlayerBar(controller: PlayerController, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        controller.error?.let { ErrorBanner(it) }
        val dur = controller.durationMs.coerceAtLeast(1)
        Slider(
            value = (controller.positionMs.toFloat() / dur).coerceIn(0f, 1f),
            onValueChange = { controller.seekTo((it * dur).toLong()) },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(Formatters.durationMs(controller.positionMs), style = MaterialTheme.typography.labelMedium, color = AppTheme.ext.muted, modifier = Modifier.weight(1f))
            IconButton(onClick = { controller.seekBy(-10_000) }) { Icon(Icons.Outlined.Replay10, "Back 10 seconds") }
            FilledIconButton(onClick = controller::toggle) {
                Icon(if (controller.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (controller.isPlaying) "Pause" else "Play")
            }
            IconButton(onClick = { controller.seekBy(10_000) }) { Icon(Icons.Outlined.Forward10, "Forward 10 seconds") }
            Text(Formatters.durationMs(controller.durationMs), style = MaterialTheme.typography.labelMedium, color = AppTheme.ext.muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        }
    }
}
