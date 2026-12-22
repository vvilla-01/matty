package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.theme.Matty
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Room beside the wave for the handles, which stand outside the part they mark: they never cover each other or it. */
private val WAVE_INSET = 40.dp
/** How much of a handle's 48dp reaches into the part. */
private val GRIP_INSIDE = 8.dp
private val GRIP_WIDTH = 48.dp
private val GRIP_BAR = 14.dp
private val WAVE_HEIGHT = 96.dp
private const val WAVE_BARS = 80
private const val OVERVIEW_BARS = 120

/** A handle's range for TalkBack, in seconds, whose steps are a tenth. */
internal fun tenthsRange(nowMs: Long, fromMs: Long, toMs: Long): ProgressBarRangeInfo {
    val from = fromMs / 1000f
    val to = (toMs / 1000f).coerceAtLeast(from + 0.1f)
    return ProgressBarRangeInfo((nowMs / 1000f).coerceIn(from, to), from..to, steps = (((to - from) * 10).roundToInt() - 1).coerceAtLeast(0))
}

/**
 * The wave of what a sound is cut from, from [viewFrom] to [viewTo], with a handle at each end of the
 * part that is kept. A handle is dragged, or moved a tenth of a second at a time by TalkBack's up and
 * down or the arrow keys (a second with Shift); dragging inside the part moves all of it. [playhead] is
 * where it plays, or null. Time runs from left to right in every language.
 */
@Composable
internal fun SoundTrimmer(
    bars: FloatArray, trim: SoundTrim, viewFrom: Long, viewTo: Long, playhead: () -> Long?, enabled: Boolean,
    onStart: (Long) -> Unit, onEnd: (Long) -> Unit, onMove: (Long) -> Unit, onGrab: () -> Unit, onLetGo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Matty.colors
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier.fillMaxWidth().height(WAVE_HEIGHT).alpha(if (enabled) 1f else 0.5f)
                // The start handle stands at the edge of the screen, where a swipe would go back.
                .systemGestureExclusion(),
        ) {
            val density = LocalDensity.current
            val inset = with(density) { WAVE_INSET.toPx() }
            val track = (constraints.maxWidth - 2 * inset).coerceAtLeast(1f)
            val span = (viewTo - viewFrom).coerceAtLeast(1)
            fun x(ms: Long): Float = inset + track * ((ms - viewFrom).toFloat() / span)
            val msPerPx = span / track.toDouble()
            val now by rememberUpdatedState(trim)
            val move by rememberUpdatedState(onMove)
            val grab by rememberUpdatedState(onGrab)
            val letGo by rememberUpdatedState(onLetGo)
            Canvas(
                Modifier.fillMaxSize().then(if (!enabled) Modifier else Modifier.pointerInput(viewFrom, msPerPx) {
                    var from = 0L
                    var moved = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { from = now.inMs; moved = 0f; grab() },
                        onDragEnd = { letGo() }, onDragCancel = { letGo() },
                    ) { change, by ->
                        change.consume()
                        moved += by
                        move((from + (moved * msPerPx).roundToLong()).coerceIn(viewFrom, (viewTo - now.ms).coerceAtLeast(viewFrom)))
                    }
                }).semantics {
                    contentDescription = "The part that is kept"
                    stateDescription = "From ${soundSeconds(trim.inMs)} to ${soundSeconds(trim.outMs)}"
                    progressBarRangeInfo = tenthsRange(trim.inMs, 0, (trim.durationMs - trim.ms).coerceAtLeast(0))
                    if (enabled) setProgress { to -> move((to * 1000).roundToLong()); letGo(); true } else disabled()
                },
            ) {
                val from = x(trim.inMs)
                val to = x(trim.outMs)
                drawRoundRect(c.accent.copy(alpha = 0.18f), Offset(from, 0f), Size((to - from).coerceAtLeast(1f), size.height), CornerRadius(6.dp.toPx()))
                wave(bars, inset, track, 0.86f) { at -> if (at in from..to) c.accent else c.textTertiary.copy(alpha = 0.6f) }
                playhead()?.let { ms ->
                    drawRoundRect(c.title, Offset(x(ms.coerceIn(trim.inMs, trim.outMs)) - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height), CornerRadius(1.5.dp.toPx()))
                }
            }
            Grip(
                start = true, enabled, msPerPx, trim.inMs, "Start of the sound", 0, (trim.outMs - SOUND_MIN_MS).coerceAtLeast(0),
                offsetPx = { x(now.inMs) - with(density) { (GRIP_WIDTH - GRIP_INSIDE).toPx() } },
                onMove = { onStart(it) }, inView = viewFrom..viewTo, onGrab, onLetGo,
            )
            Grip(
                start = false, enabled, msPerPx, trim.outMs, "End of the sound", (trim.inMs + SOUND_MIN_MS).coerceAtMost(trim.durationMs), trim.durationMs,
                offsetPx = { x(now.outMs) - with(density) { GRIP_INSIDE.toPx() } },
                onMove = { onEnd(it) }, inView = viewFrom..viewTo, onGrab, onLetGo,
            )
        }
    }
}

private fun DrawScope.wave(bars: FloatArray, left: Float, width: Float, share: Float, color: (Float) -> Color) {
    if (bars.isEmpty()) return
    val step = width / bars.size
    val thick = (step * 0.6f).coerceAtLeast(1f)
    val least = 3.dp.toPx()
    for (i in bars.indices) {
        val at = left + (i + 0.5f) * step
        val h = max(least, size.height * share * bars[i])
        drawRoundRect(color(at), Offset(at - thick / 2, (size.height - h) / 2), Size(thick, h), CornerRadius(thick / 2))
    }
}

@Composable
private fun Grip(
    start: Boolean, enabled: Boolean, msPerPx: Double, value: Long, name: String, fromMs: Long, toMs: Long,
    offsetPx: () -> Float, onMove: (Long) -> Unit, inView: LongRange, onGrab: () -> Unit, onLetGo: () -> Unit,
) {
    val c = Matty.colors
    val current by rememberUpdatedState(value)
    val move by rememberUpdatedState(onMove)
    val grab by rememberUpdatedState(onGrab)
    val letGo by rememberUpdatedState(onLetGo)
    val view by rememberUpdatedState(inView)
    fun nudge(to: Long) { grab(); move(to); letGo() }
    Box(
        Modifier.offset { IntOffset(offsetPx().roundToInt(), 0) }.width(GRIP_WIDTH).fillMaxHeight()
            .then(if (!enabled) Modifier else Modifier.pointerInput(start, msPerPx) {
                // Counted from where the handle stood: rounding never adds up.
                var from = 0L
                var moved = 0f
                detectHorizontalDragGestures(
                    onDragStart = { from = current; moved = 0f; grab() },
                    onDragEnd = { letGo() }, onDragCancel = { letGo() },
                ) { change, by ->
                    change.consume()
                    moved += by
                    // No further than what is seen: the view follows once the handle is let go of.
                    move((from + (moved * msPerPx).roundToLong()).coerceIn(view.first, view.last))
                }
            })
            .onKeyEvent { e ->
                if (!enabled || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = if (e.isShiftPressed) 1_000 else 100
                when (e.key) {
                    Key.DirectionLeft -> nudge(current - step)
                    Key.DirectionRight -> nudge(current + step)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(enabled)
            .semantics {
                contentDescription = name
                stateDescription = "At ${soundSeconds(value)}"
                progressBarRangeInfo = tenthsRange(value, fromMs, toMs)
                if (enabled) setProgress { to -> nudge((to * 1000).roundToLong()); true } else disabled()
            },
    ) {
        Box(
            Modifier.align(if (start) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(start = if (start) 0.dp else GRIP_INSIDE, end = if (start) GRIP_INSIDE else 0.dp)
                .width(GRIP_BAR).fillMaxHeight()
                .clip(if (start) RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp) else RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp))
                .background(c.accent),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.width(3.dp).height(24.dp).clip(RoundedCornerShape(1.5.dp)).background(c.onAccent.copy(alpha = 0.9f))) }
    }
}

/** All of a longer source in one strip, with the part that is kept marked in it: a tap or a drag brings the part there. */
@Composable
internal fun SoundOverview(bars: FloatArray, trim: SoundTrim, viewFrom: Long, viewTo: Long, enabled: Boolean, onMove: (Long) -> Unit, onGrab: () -> Unit, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val now by rememberUpdatedState(trim)
    val move by rememberUpdatedState(onMove)
    val grab by rememberUpdatedState(onGrab)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        // As high as a finger, though the strip itself is lower.
        BoxWithConstraints(modifier.fillMaxWidth().height(48.dp).alpha(if (enabled) 1f else 0.5f)) {
            val width = constraints.maxWidth.coerceAtLeast(1).toFloat()
            val duration = trim.durationMs.coerceAtLeast(1)
            // Its middle comes to where the finger is.
            fun to(x: Float) = move((x / width * duration).roundToLong() - now.ms / 2)
            Canvas(
                Modifier.fillMaxSize().padding(vertical = 8.dp).clip(RoundedCornerShape(8.dp)).background(c.selected)
                    .then(if (!enabled) Modifier else Modifier
                        .pointerInput(duration, width) { detectTapGestures { grab(); to(it.x) } }
                        .pointerInput(duration, width) { detectHorizontalDragGestures(onDragStart = { grab(); to(it.x) }) { change, _ -> change.consume(); to(change.position.x) } })
                    .semantics {
                        contentDescription = "Where in the whole file the part is"
                        stateDescription = "At ${clipClock(trim.inMs)} of ${clipClock(trim.durationMs)}"
                        progressBarRangeInfo = secondsRange(trim.inMs, 0, trim.durationMs)
                        if (enabled) setProgress { at -> grab(); move((at * 1000).roundToLong()); true } else disabled()
                    },
            ) {
                fun x(ms: Long) = size.width * (ms.toFloat() / duration)
                drawRect(c.title.copy(alpha = 0.10f), Offset(x(viewFrom), 0f), Size(x(viewTo) - x(viewFrom), size.height))
                wave(bars, 0f, size.width, 0.8f) { c.textSecondary }
                drawRoundRect(c.accent.copy(alpha = 0.55f), Offset(x(trim.inMs), 0f), Size(max(3.dp.toPx(), x(trim.outMs) - x(trim.inMs)), size.height), CornerRadius(3.dp.toPx()))
            }
        }
    }
}

/** The bars [SoundTrimmer] draws for what is in view of [source]. */
internal fun waveBars(source: SoundSource, viewFrom: Long, viewTo: Long): FloatArray = soundBars(source.peaks, source.durationMs, viewFrom, viewTo, WAVE_BARS)

/** The bars [SoundOverview] draws for all of [source]. */
internal fun overviewBars(source: SoundSource): FloatArray = soundBars(source.peaks, source.durationMs, 0, source.durationMs, OVERVIEW_BARS)
