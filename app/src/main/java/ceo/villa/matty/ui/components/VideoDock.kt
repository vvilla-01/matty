package ceo.villa.matty.ui.components

import android.view.LayoutInflater
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import ceo.villa.matty.R
import ceo.villa.matty.ui.MediaItem
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay

/**
 * A chat's video that goes on in a small player above the bottom pills while you read on: the very
 * player of the full-screen view, handed over with its place, so nothing loads again. One at a
 * time. It ends with the session it was opened in: on another server, behind the lock and with
 * the app closed there is none ([DockEndsHere]). In the background it pauses.
 */
object VideoDock {
    class Playing internal constructor(val serverId: String, val items: List<MediaItem>, val index: Int, internal val player: ExoPlayer) {
        val url: String get() = items[index].url
    }

    var playing by mutableStateOf<Playing?>(null)
        private set

    /** Takes [hold]'s player along: true when there was one, and its screen may go. */
    fun take(serverId: String, items: List<MediaItem>, index: Int, hold: PlayerHold): Boolean {
        val player = hold.player
        if (player == null || hold.given || index !in items.indices) return false
        close()
        hold.given = true
        playing = Playing(serverId, items, index, player)
        return true
    }

    /** The player of [url], for the full-screen view it goes back to; null when it isn't here, or gave up (a new one tries again). */
    internal fun takeBack(serverId: String, url: String): ExoPlayer? {
        val p = playing?.takeIf { it.serverId == serverId && it.url == url } ?: return null
        playing = null
        if (p.player.playerError == null) return p.player
        p.player.release()
        return null
    }

    fun close() {
        val p = playing ?: return
        playing = null
        p.player.release()
    }
}

/**
 * Whose the player of one full-screen page is. The page lets it go when it leaves the screen,
 * unless the small player has taken it ([given]) meanwhile.
 */
class PlayerHold(private val serverId: String) {
    internal var player: ExoPlayer? = null
    internal var given = false
    /** The player shows something of its own; until then its page keeps the video's still over it. */
    internal var shows by mutableStateOf(false)
    internal fun comesBack(url: String): ExoPlayer? = VideoDock.takeBack(serverId, url)?.also { shows = true }
}

/**
 * Ends the small player when the screen it belongs to goes: another server, the lock, the app
 * closed. And pauses it when Matty is left, also while its pill isn't there to do it (Settings is
 * open, or something is being typed): no notification keeps a video going, so it doesn't play on unseen.
 */
@Composable
fun DockEndsHere() {
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { VideoDock.playing?.player?.playWhenReady = false }
    DisposableEffect(Unit) { onDispose { VideoDock.close() } }
}

/** "0:42", "1:02:07": a place in a video. */
internal fun videoClock(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** The small player's second line. [lengthMs] is 0 when the video doesn't say how long it is. */
internal fun dockLine(failed: Boolean, loading: Boolean, playing: Boolean, atMs: Long, lengthMs: Long): String = when {
    failed -> "Couldn't play. Tap to try again."
    loading -> "Loading…"
    else -> (if (playing) "" else "Paused · ") + videoClock(atMs) + if (lengthMs > 0) " of ${videoClock(lengthMs)}" else ""
}

/** The video in one pill, like a stream's: its picture, where it stands, play or pause, and stop; a tap opens it full screen again. */
@Composable
fun VideoDockPill(now: VideoDock.Playing, onOpen: () -> Unit, modifier: Modifier = Modifier) = key(now) {
    val c = Matty.colors
    val player = now.player
    var state by remember { mutableStateOf(player.playbackState) }
    var means by remember { mutableStateOf(meansToPlay(player)) }
    var failed by remember { mutableStateOf(player.playerError != null) }
    var at by remember { mutableLongStateOf(player.currentPosition) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onEvents(p: Player, events: Player.Events) {
                state = p.playbackState
                means = meansToPlay(p)
                failed = p.playerError != null
                at = p.currentPosition
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player, means) {
        while (means) { at = player.currentPosition; delay(500) }
    }
    val ended by waitsAtEnd(player, backToStart = false)
    val length = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
    Row(
        modifier.heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(c.pill)
            .clickable(onClickLabel = "Open the video", onClick = onOpen).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black).clearAndSetSemantics {}) {
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx).inflate(R.layout.texture_player_view, null) as PlayerView).apply {
                        useController = false
                        this.player = player
                        // Touches are the pill's: a tap on the picture opens the video too.
                        isClickable = false
                        isFocusable = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
                update = { it.showEndStill(now.items[now.index].poster, ended) },
                onRelease = { it.player = null },
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Video", color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                dockLine(failed, loading = state == Player.STATE_BUFFERING && means, playing = means, atMs = at, lengthMs = length),
                color = c.textSecondary, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!failed) PillIconButton(if (means) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, if (means) "Pause" else "Play") {
            if (means) player.playWhenReady = false
            else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.playWhenReady = true
            }
        }
        PillIconButton(Icons.Outlined.Close, "Stop the video") { VideoDock.close() }
    }
}
