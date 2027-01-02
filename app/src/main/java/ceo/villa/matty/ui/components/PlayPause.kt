package ceo.villa.matty.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import kotlinx.coroutines.delay

/** What a [VideoPlayer] offers to control it. */
enum class VideoControls {
    /** media3's own controller: play and pause, seeking, the time bar, the settings. */
    Full,

    /**
     * One round play-and-pause button in the middle and nothing else. At the end the video waits,
     * paused, and the button plays it again from where it started.
     */
    PlayPause,
}

/** How long the play-and-pause button stays after a tap while the video plays. */
internal const val PLAY_PAUSE_SHOWN_MS = 2_000L

/**
 * Whether the play-and-pause button shows: always while the video is paused or waits at its
 * end, and for [PLAY_PAUSE_SHOWN_MS] after a tap ([tappedAt], null for none) while it plays.
 */
internal fun playPauseShown(playing: Boolean, tappedAt: Long?, now: Long): Boolean =
    !playing || (tappedAt != null && now - tappedAt in 0 until PLAY_PAUSE_SHOWN_MS)

/** What the button does next, as TalkBack says it of the video: "Pause" while it plays, "Play" otherwise. */
internal fun playPauseLabel(playing: Boolean): String = if (playing) "Pause" else "Play"

/** Whether [player] means to play: told to, and not at its end. Buffering counts (its ring shows). */
internal fun meansToPlay(player: Player) = player.playWhenReady && player.playbackState != Player.STATE_ENDED

/**
 * What the button does to [player]: pauses it while it plays and plays it otherwise, once it has
 * ended from [start] again. It goes back there only now, not at the end: a player loads the place
 * it goes to at once, which would be for nothing when the video is closed instead.
 */
internal fun playOrPause(player: Player, start: Long) {
    if (meansToPlay(player)) { player.pause(); return }
    if (player.playbackState == Player.STATE_ENDED) player.seekTo(start)
    player.play()
}

/**
 * What [PlayPauseOverlay] hears of [player]: at the end it pauses, so the button shows there; and
 * every change tells [onPlaying] whether it now means to play.
 */
internal fun playPauseListener(player: Player, onPlaying: (Boolean) -> Unit) = object : Player.Listener {
    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_ENDED) player.playWhenReady = false
        onPlaying(meansToPlay(player))
    }
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { onPlaying(meansToPlay(player)) }
}

/**
 * [VideoControls.PlayPause] over a video: a tap on the video shows the button, a tap on the button
 * plays or pauses. TalkBack's click on the video plays or pauses at once, so it never needs the
 * button that fades.
 */
@Composable
internal fun BoxScope.PlayPauseOverlay(player: Player, startMs: Long) {
    var playing by remember(player) { mutableStateOf(meansToPlay(player)) }
    var tappedAt by remember(player) { mutableStateOf<Long?>(null) }
    var now by remember(player) { mutableLongStateOf(SystemClock.uptimeMillis()) }
    DisposableEffect(player) {
        val heard = playPauseListener(player) { playing = it }
        player.addListener(heard)
        onDispose { player.removeListener(heard) }
    }
    // While it plays, the button goes once its time after the last tap is up.
    LaunchedEffect(tappedAt, playing) {
        val at = tappedAt ?: return@LaunchedEffect
        if (!playing) return@LaunchedEffect
        delay((at + PLAY_PAUSE_SHOWN_MS - SystemClock.uptimeMillis()).coerceAtLeast(0))
        now = SystemClock.uptimeMillis()
    }
    val tap = {
        val t = SystemClock.uptimeMillis()
        now = t
        tappedAt = t
    }
    val toggle = {
        playOrPause(player, startMs)
        tap()
    }
    Box(
        Modifier.matchParentSize()
            .pointerInput(player) { detectTapGestures { tap() } }
            .semantics {
                contentDescription = "Video"
                role = Role.Button
                onClick(label = playPauseLabel(playing)) { toggle(); true }
            },
    )
    AnimatedVisibility(
        playPauseShown(playing, tappedAt, now), modifier = Modifier.align(Alignment.Center),
        enter = fadeIn(), exit = fadeOut(),
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(Color(0x99000000))
                // TalkBack has the same action on the video, which is always there. Before the click, or it would still find a button here, without a name.
                .clearAndSetSemantics {}
                .clickable(onClick = toggle),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(36.dp))
        }
    }
}
