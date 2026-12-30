package ceo.villa.matty.ui

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.graphics.drawable.AnimatedVectorDrawable
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import android.window.SplashScreenView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseInOutSine
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.animation.doOnEnd
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ceo.villa.matty.R
import ceo.villa.matty.data.session.ThemeMode
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.currentCoroutineContext
import kotlin.math.min

// Matty Plasma's start, value for value (LaunchSplash.qml): the logo's own turn is in drawable/spinning_mark.

/** The whole of drawable/spinning_mark, in which the logo is 112 dp wide. */
private const val MARK_CANVAS = 288
/** The glow is four times as wide as the logo. */
private const val GLOW = 4 * 112
/** One breath in or out of the glow. */
private const val BREATH_MS = 690
/** The cover going, once there is something to see. */
internal const val LEAVE_MS = 270
/** The most that one frame takes from [LEAVE_MS], in nanoseconds: two frames at 60 a second. */
internal const val SLOW_FRAME = 33_400_000L
/** How long Android waits for its start window to be taken over (ActivityRecord's TRANSFER_SPLASH_SCREEN_TIMEOUT). */
private const val ANDROID_WAITS_MS = 2000
/** How much larger the logo has become when it is gone. */
private const val GROWS = 0.1f

/** Android's own start window (the logo spinning since the tap on Matty's icon), taken over by [StartCover]. */
class StartWindow {
    /** The start window whose logo spins over the cover: while it is there, Matty draws none of its own. */
    var logo by mutableStateOf<SplashScreenView?>(null)
        private set
    /** How much of the cover is there: 1 while Matty has nothing else to show, 0 without a cover. */
    private var left = 0f
    /** When there came to be nothing to show but the logo: before Matty's first frame, at its start. */
    private var since = 0L

    /**
     * Android's start window, handed to Matty with Matty's first frame beneath it. It goes at once when
     * there is no cover, or one that is going already. Otherwise only its ground goes, so that the glow of
     * the cover comes up round the logo, which stays where it is: Android draws it in a process of its own,
     * so nothing Matty is busy with can make it stutter. Handed over too late, the window is empty: then
     * Matty draws the logo itself.
     */
    fun handOver(window: SplashScreenView) {
        if (left > 0f && SystemClock.uptimeMillis() - since >= ANDROID_WAITS_MS) return window.remove()
        val alone = left < 1f || window.iconView == null
        if (!alone) logo = window
        val ground = window.background?.alpha ?: 0
        ValueAnimator.ofFloat(1f, 0f).apply {
            duration = LEAVE_MS.toLong()
            interpolator = TimeInterpolator(LeaveEasing::transform)
            addUpdateListener {
                val share = it.animatedValue as Float
                window.background?.alpha = (share * ground).toInt()
                if (alone) window.iconView?.shows(share)
            }
            if (alone) doOnEnd { window.remove() }
            start()
        }
    }

    /** Matty has nothing to show: at its start, or again later, when it draws the logo itself. */
    fun waits() {
        drop()
        left = 1f
        since = SystemClock.uptimeMillis()
    }

    /** There is something to see: the cover goes, and the logo with it. */
    fun goes(left: Float) {
        this.left = left
        if (left == 0f) logo?.remove() else logo?.iconView?.shows(left)
    }

    /** The cover is gone, or Matty is off the screen and draws the logo itself from now on. */
    fun drop() {
        logo?.remove()
        logo = null
    }
}

/** It lies on a surface of its own, which the alpha of what it is in doesn't reach. */
private fun View.shows(left: Float) {
    alpha = left
    scaleX = grown(left)
    scaleY = grown(left)
}

/** Qt's InOutQuad, for Compose and for the start window alike. */
private val LeaveEasing = CubicBezierEasing(0.455f, 0.03f, 0.515f, 0.955f)

private fun grown(left: Float) = 1f + GROWS * (1f - left)

/**
 * Tells how much is [left] of the cover, frame by frame, down to 0. The first frames of the chats take a
 * phone a while, and by the clock the cover would be gone after one or two of them: so none counts for
 * more than [SLOW_FRAME].
 */
internal suspend fun leaving(left: (Float) -> Unit) {
    val pace = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    val whole = (LEAVE_MS * 1_000_000L * pace).toLong()
    if (whole == 0L) return left(0f)
    var gone = 0L
    var last = withFrameNanos { it }
    while (gone < whole) withFrameNanos { now ->
        gone = min(whole, gone + min(now - last, SLOW_FRAME))
        last = now
        left(1f - LeaveEasing.transform(gone.toFloat() / whole))
    }
}

/**
 * What lies over Matty while it starts and has nothing else to show: its logo spinning in a glow of the
 * accent colour, as when Matty Plasma's Bigscreen starts. It fades away over the first page there is.
 */
@Composable
fun StartCover(window: StartWindow, waiting: Boolean) {
    var left by remember { mutableFloatStateOf(if (waiting) 1f else 0f) }
    DisposableEffect(window, waiting) {
        if (waiting) { window.waits(); left = 1f }
        onDispose {}
    }
    LaunchedEffect(window, waiting) { if (!waiting && left > 0f) leaving { left = it; window.goes(it) } }
    DisposableEffect(window) { onDispose { window.goes(0f); window.drop() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { window.drop() }
    val there by remember { derivedStateOf { left > 0f } }
    if (!waiting && !there) return
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = if (waiting) 1f else left }.background(Matty.colors.background).clearAndSetSemantics {
            if (waiting) {
                contentDescription = "Opening Matty"
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.graphicsLayer { scaleX = grown(if (waiting) 1f else left); scaleY = scaleX }, contentAlignment = Alignment.Center) {
            Glow()
            if (window.logo == null) SpinningMark()
        }
    }
}

/** Matty's logo, spinning. The turn runs on Android's render thread, so it goes on while Matty is busy putting its first page together. */
@Composable
private fun SpinningMark() {
    AndroidView(
        factory = { ctx ->
            ImageView(ctx).apply {
                setImageResource(R.drawable.spinning_mark)
                // With animations switched off in Android's settings it stands still.
                if (ValueAnimator.areAnimatorsEnabled()) (drawable as AnimatedVectorDrawable).start()
            }
        },
        modifier = Modifier.requiredSize(MARK_CANVAS.dp),
    )
}

@Composable
private fun Glow() {
    val accent = Matty.colors.accent
    val light = remember(accent) { glowOf(accent) }
    val breath by rememberInfiniteTransition(label = "glow").animateFloat(
        0.62f, 1f, infiniteRepeatable(tween(BREATH_MS, easing = EaseInOutSine), RepeatMode.Reverse), label = "breath",
    )
    // It comes up round the logo; under Android's start window, as that window's ground goes.
    val up = remember { Animatable(0f) }
    LaunchedEffect(Unit) { up.animateTo(1f, tween(LEAVE_MS, easing = LeaveEasing)) }
    Box(
        Modifier.requiredSize(GLOW.dp)
            .graphicsLayer { alpha = breath * up.value; compositingStrategy = CompositingStrategy.ModulateAlpha }
            .background(light),
    )
}

private fun glowOf(accent: Color) = Brush.radialGradient(
    0f to accent.copy(alpha = 0.49f), 0.27f to accent.copy(alpha = 0.26f), 0.58f to accent.copy(alpha = 0.075f), 1f to accent.copy(alpha = 0f),
)

/**
 * The theme of Android's start window for Matty's [theme], in the same background: Android draws that
 * window before Matty runs, and only the theme it was told last. OLED black is the manifest's own (0).
 */
fun startTheme(theme: ThemeMode, systemDim: Boolean): Int = when (theme) {
    ThemeMode.Oled -> 0
    ThemeMode.Dim -> R.style.Theme_Matty_Start_Dim
    ThemeMode.Light -> R.style.Theme_Matty_Start_Light
    ThemeMode.System -> if (systemDim) R.style.Theme_Matty_Start_SystemDim else R.style.Theme_Matty_Start_System
}
