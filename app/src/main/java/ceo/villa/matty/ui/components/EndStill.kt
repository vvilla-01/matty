package ceo.villa.matty.ui.components

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.ImageView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import coil3.load
import coil3.request.crossfade

/**
 * Tells [onEnd] whether a video waits at its end, where its thumbnail shows: from the end until it
 * plays again, or until somebody has moved it to another place. Playing and being ready both mean
 * that the picture from there is on screen, so the last one never shows in between. With
 * [backToStart] playing it again begins at its start ([VideoControls.PlayPause]), and the thumbnail
 * stays until that plays: being ready there isn't enough.
 */
internal fun endListener(backToStart: Boolean, onEnd: (Boolean) -> Unit) = object : Player.Listener {
    override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_ENDED) onEnd(true) else if (state == Player.STATE_READY && !backToStart) onEnd(false)
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) onEnd(false) }
}

/** Whether [player] waits at its end ([endListener]), also when it was handed over there. */
@Composable
internal fun waitsAtEnd(player: Player, backToStart: Boolean): State<Boolean> {
    val waits = remember(player) { mutableStateOf(player.playbackState == Player.STATE_ENDED) }
    DisposableEffect(player, backToStart) {
        val heard = endListener(backToStart) { waits.value = it }
        player.addListener(heard)
        onDispose { player.removeListener(heard) }
    }
    return waits
}

/**
 * Shows [poster], anything the image loader takes, over the last picture of a video that [waits] at
 * its end, which is often black. It lies beneath the player's own loading sign and controls. A
 * video without a poster, or one that doesn't load, keeps its last picture.
 */
@OptIn(UnstableApi::class)
internal fun PlayerView.showEndStill(poster: Any?, waits: Boolean) {
    val sign = findViewById<View>(androidx.media3.ui.R.id.exo_buffering) ?: return
    val frame = sign.parent as? ViewGroup ?: return
    val at = frame.indexOfChild(sign)
    val still = frame.getChildAt(at - 1) as? EndStill ?: EndStill(context).also { frame.addView(it, at, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
    still.show(poster, waits)
}

private class EndStill(context: Context) : ImageView(context) {
    private var poster: Any? = null
    private var waits = false

    init {
        scaleType = ScaleType.FIT_CENTER
        setBackgroundColor(android.graphics.Color.BLACK)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // Laid out all the same, which its picture is measured by.
        visibility = INVISIBLE
    }

    fun show(poster: Any?, waits: Boolean) {
        this.waits = waits
        if (poster != this.poster) {
            this.poster = poster
            // Loaded ahead, so that it is there at the end.
            load(poster) { crossfade(false); listener(onSuccess = { _, _ -> appear() }) }
        }
        appear()
    }

    private fun appear() {
        val up = waits && drawable != null
        if (up == (visibility == VISIBLE)) return
        animate().cancel()
        alpha = 0f
        visibility = if (up) VISIBLE else INVISIBLE
        if (up) animate().alpha(1f).setDuration(200)
    }
}
