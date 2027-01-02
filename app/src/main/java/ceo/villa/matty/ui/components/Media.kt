package ceo.villa.matty.ui.components

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import ceo.villa.matty.container
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

/**
 * What the player of a short clip holds in memory: the last minute of what it has played too, so
 * that it starts again at once, without being loaded again. Only for a clip that fits in whole: of
 * any other the start has gone by its end all the same, and what is kept takes the room of what
 * would be loaded ahead.
 */
@OptIn(UnstableApi::class)
internal fun clipLoadControl(): LoadControl = DefaultLoadControl.Builder().setBackBuffer(60_000, true).build()

/**
 * ExoPlayer in Compose, fetching through Matty's hardened OkHttp client (TLS-only, no
 * http<->https redirects, credentials dropped on cross-origin redirects).
 *
 * [headers] carry the Mattermost session for server-hosted files and plugin media; they are
 * applied only when [url] is on the signed-in server's exact origin, whoever the caller is.
 */
@OptIn(UnstableApi::class)
@Composable
fun VideoPlayer(
    url: String,
    headers: Map<String, String>,
    modifier: Modifier = Modifier,
    startMs: Long = 0,
    autoPlay: Boolean = true,
    loop: Boolean = false,
    /** Follows the player's own controls, so a viewer can show and hide its chrome with them. */
    onControlsVisible: ((Boolean) -> Unit)? = null,
    /** The player gave up (the file refused or missing, the connection gone): the caller can say why. */
    onError: ((androidx.media3.common.PlaybackException) -> Unit)? = null,
    /** What the player offers to control it: media3's own controller, or only [VideoControls.PlayPause]. */
    controls: VideoControls = VideoControls.Full,
    /** It keeps what it has played ([clipLoadControl]), for a clip that is short and small enough to start again from memory. */
    keepsPlayed: Boolean = false,
    /**
     * Drawn through a TextureView, so a clip or rounded shape round the player rounds the video
     * too. A SurfaceView, the default, is drawn apart from the window and ignores Compose clipping.
     */
    clippable: Boolean = false,
    /** Who may take the player along when this leaves the screen ([VideoDock]); null for a player that ends with it. */
    hold: PlayerHold? = null,
    /** The video's thumbnail, anything the image loader shows: what is on screen once it has ended ([showEndStill]). */
    poster: Any? = null,
) {
    val context = LocalContext.current
    val container = context.container
    val player = remember(url) {
        // One that went on in the small player comes back as it is, at its place.
        hold?.comesBack(url)?.let { return@remember it }
        val sameOrigin = container.sessions.current.value?.client?.isSameOrigin(url) == true
        val http = OkHttpDataSource.Factory(container.baseHttp)
            .setDefaultRequestProperties(if (sameOrigin) headers else emptyMap())
        // The app's own context: a player taken along outlives the screen it began on.
        ExoPlayer.Builder(context.applicationContext, renderersFor(context.applicationContext) { container.settings.value.evenVolume })
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(http))
            // Media, not a call: speaker/headphones, with audio focus handled like any video app.
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                    .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .apply { if (keepsPlayed) setLoadControl(clipLoadControl()) }
            .build().apply {
                setMediaItem(MediaItem.fromUri(url))
                repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                prepare()
                if (startMs > 0) seekTo(startMs)
                playWhenReady = autoPlay
            }
    }
    val errorTo = androidx.compose.runtime.rememberUpdatedState(onError)
    DisposableEffect(player) {
        val heard = object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { hold?.shows = true; errorTo.value?.invoke(error) }
            override fun onRenderedFirstFrame() { hold?.shows = true }
            // Only sound to play: no frame will ever come.
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && !player.currentTracks.isTypeSelected(androidx.media3.common.C.TRACK_TYPE_VIDEO)) hold?.shows = true
            }
        }
        player.addListener(heard)
        hold?.player = player
        onDispose { player.removeListener(heard); if (hold?.given != true) player.release() }
    }
    val ended by waitsAtEnd(player, backToStart = controls == VideoControls.PlayPause)
    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                (if (clippable) android.view.LayoutInflater.from(ctx).inflate(ceo.villa.matty.R.layout.texture_player_view, null) as PlayerView else PlayerView(ctx)).apply {
                    this.player = player
                    useController = controls == VideoControls.Full
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    if (onControlsVisible != null) setControllerVisibilityListener(
                        PlayerView.ControllerVisibilityListener { v -> onControlsVisible(v == android.view.View.VISIBLE) }
                    )
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { it.showEndStill(poster, ended) },
            // A player that goes on elsewhere mustn't keep this view.
            onRelease = { if (hold?.given == true) it.player = null },
        )
        // As in the small player: nothing outside Matty could stop it, so it doesn't play on unseen.
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
        if (controls == VideoControls.PlayPause) PlayPauseOverlay(player, startMs)
    }
}
