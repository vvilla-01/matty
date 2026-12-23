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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * [detectHorizontalDragGestures] for a handle on a page that scrolls: while it is held, every move is the
 * handle's. The library's own leaves one straight up or down to the page, which then takes the drag over
 * and jumps by all the finger drifted since it went down.
 */
internal suspend fun PointerInputScope.detectHandleDrags(
    onDragStart: (Offset) -> Unit, onDragEnd: () -> Unit = {}, onDragCancel: () -> Unit = {},
    onDrag: (change: PointerInputChange, by: Float) -> Unit,
) = coroutineScope {
    var held = false
    // The one that listens first hears of each move last: what gets here, the handle had no use for.
    launch(start = CoroutineStart.UNDISPATCHED) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent().let { event -> if (held) event.changes.forEach { it.consume() } }
        }
    }
    detectHorizontalDragGestures(
        onDragStart = { held = true; onDragStart(it) },
        onDragEnd = { held = false; onDragEnd() }, onDragCancel = { held = false; onDragCancel() },
        onHorizontalDrag = onDrag,
    )
}

/** What of the trimmer a finger holds. */
internal enum class TrimPart { Start, Position, End }

/** Room beside the track for the handles, which stand outside the part they mark: they never cover each other or it. */
private val TRACK_INSET = 40.dp
/** How much of a handle's 48dp reaches into the part. */
private val HANDLE_INSIDE = 8.dp
private val HANDLE_WIDTH = 48.dp
private val HANDLE_BAR = 14.dp
private val TRACK_HEIGHT = 56.dp

/** A slider's range for TalkBack, in seconds, whose steps are a second: up and down moves by one. */
internal fun secondsRange(nowMs: Long, fromMs: Long, toMs: Long): ProgressBarRangeInfo {
    val from = fromMs / 1000f
    val to = (toMs / 1000f).coerceAtLeast(from + 0.1f)
    return ProgressBarRangeInfo((nowMs / 1000f).coerceIn(from, to), from..to, steps = ((to - from).toInt() - 1).coerceAtLeast(0))
}

/**
 * The track of a draft with a handle at each end of the part that becomes the clip ([trim]) and
 * the playhead at [position]. A handle is dragged, moved a second at a time by TalkBack's up and
 * down or by the arrow keys (ten with Shift); a tap or a drag on the track moves the playhead.
 * [onGrab] and [onLetGo] go round a drag. Time runs from left to right in every language, as in
 * every player.
 */
@Composable
internal fun ClipTrimmer(
    trim: Trim,
    position: () -> Long,
    enabled: Boolean,
    onStart: (Long) -> Unit,
    onEnd: (Long) -> Unit,
    onSeek: (Long) -> Unit,
    onGrab: (TrimPart) -> Unit,
    onLetGo: (TrimPart) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Matty.colors
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(
            modifier.fillMaxWidth().height(TRACK_HEIGHT).alpha(if (enabled) 1f else 0.5f)
                // The start handle stands at the edge of the screen, where a swipe would go back.
                .systemGestureExclusion(),
        ) {
            val density = LocalDensity.current
            val inset = with(density) { TRACK_INSET.toPx() }
            val track = (constraints.maxWidth - 2 * inset).coerceAtLeast(1f)
            val duration = trim.durationMs.coerceAtLeast(1)
            fun x(ms: Long): Float = inset + track * (ms.toFloat() / duration)
            val msPerPx = duration / track.toDouble()
            val now by rememberUpdatedState(trim)
            val at by rememberUpdatedState(position)
            val start by rememberUpdatedState(onStart)
            val end by rememberUpdatedState(onEnd)
            val seek by rememberUpdatedState(onSeek)
            val grab by rememberUpdatedState(onGrab)
            val letGo by rememberUpdatedState(onLetGo)

            // Read by the second, not by the frame: a screen reader needs no more.
            val second by remember { derivedStateOf { at() / 1000 } }
            Canvas(
                Modifier.fillMaxSize()
                    .then(if (!enabled) Modifier else Modifier
                        .pointerInput(duration, track) { detectTapGestures { seek(((it.x - inset) * msPerPx).roundToLong()) } }
                        .pointerInput(duration, track) {
                            detectHandleDrags(
                                onDragStart = { grab(TrimPart.Position); seek(((it.x - inset) * msPerPx).roundToLong()) },
                                onDragEnd = { letGo(TrimPart.Position) }, onDragCancel = { letGo(TrimPart.Position) },
                            ) { change, _ -> seek(((change.position.x - inset) * msPerPx).roundToLong()) }
                        })
                    .semantics {
                        contentDescription = "Where the draft is playing"
                        stateDescription = clipClock(second * 1000)
                        progressBarRangeInfo = secondsRange(second * 1000, 0, now.durationMs)
                        if (enabled) setProgress { to -> seek((to * 1000).roundToLong()); true } else disabled()
                    },
            ) {
                val r = CornerRadius(8.dp.toPx())
                val from = x(trim.inMs)
                val to = x(trim.outMs)
                val top = 8.dp.toPx()
                val h = size.height - 2 * top
                drawRoundRect(c.selected, Offset(inset, top), Size(track, h), r)
                drawRect(c.accent.copy(alpha = 0.28f), Offset(from, top), Size(to - from, h))
                val line = 3.dp.toPx()
                drawRect(c.accent, Offset(from, top), Size(to - from, line))
                drawRect(c.accent, Offset(from, size.height - top - line), Size(to - from, line))
                val head = x(at().coerceIn(0, duration))
                drawRoundRect(c.title, Offset(head - 1.5.dp.toPx(), 2.dp.toPx()), Size(3.dp.toPx(), size.height - 4.dp.toPx()), CornerRadius(1.5.dp.toPx()))
            }

            TrimHandle(
                TrimPart.Start, "Start of the clip", trimStartWords(trim), enabled, msPerPx,
                offsetPx = { x(now.inMs) - with(density) { (HANDLE_WIDTH - HANDLE_INSIDE).toPx() } },
                value = { now.inMs }, fromMs = 0, toMs = trim.lastIn, onMove = { start(it) }, onGrab = { grab(it) }, onLetGo = { letGo(it) },
            )
            TrimHandle(
                TrimPart.End, "End of the clip", trimEndWords(trim), enabled, msPerPx,
                offsetPx = { x(now.outMs) - with(density) { HANDLE_INSIDE.toPx() } },
                value = { now.outMs }, fromMs = trim.firstOut, toMs = trim.durationMs, onMove = { end(it) }, onGrab = { grab(it) }, onLetGo = { letGo(it) },
            )
        }
    }
}

@Composable
private fun TrimHandle(
    part: TrimPart, name: String, words: String, enabled: Boolean, msPerPx: Double,
    offsetPx: () -> Float, value: () -> Long, fromMs: Long, toMs: Long,
    onMove: (Long) -> Unit, onGrab: (TrimPart) -> Unit, onLetGo: (TrimPart) -> Unit,
) {
    val c = Matty.colors
    val start = part == TrimPart.Start
    val current by rememberUpdatedState(value)
    // Moved by a key or by TalkBack: the preview shows it as it does after a drag.
    fun nudge(to: Long) { onMove(to); onLetGo(part) }
    Box(
        Modifier.offset { IntOffset(offsetPx().roundToInt(), 0) }.width(HANDLE_WIDTH).fillMaxHeight()
            .then(if (!enabled) Modifier else Modifier.pointerInput(part, msPerPx) {
                // Counted from where the handle stood: rounding to steps never adds up.
                var from = 0L
                var moved = 0f
                detectHandleDrags(
                    onDragStart = { from = current(); moved = 0f; onGrab(part) },
                    onDragEnd = { onLetGo(part) }, onDragCancel = { onLetGo(part) },
                ) { _, by ->
                    moved += by
                    onMove(from + (moved * msPerPx).roundToLong())
                }
            })
            .onKeyEvent { e ->
                if (!enabled || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = if (e.isShiftPressed) 10_000 else 1_000
                when (e.key) {
                    Key.DirectionLeft -> nudge(current() - step)
                    Key.DirectionRight -> nudge(current() + step)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable(enabled)
            .semantics {
                contentDescription = name
                stateDescription = words
                progressBarRangeInfo = secondsRange(value(), fromMs, toMs)
                if (enabled) setProgress { to -> nudge((to * 1000).roundToLong()); true } else disabled()
            },
    ) {
        Box(
            Modifier.align(if (start) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(start = if (start) 0.dp else HANDLE_INSIDE, end = if (start) HANDLE_INSIDE else 0.dp)
                .width(HANDLE_BAR).height(TRACK_HEIGHT - 8.dp)
                .clip(if (start) RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp) else RoundedCornerShape(topEnd = 8.dp, bottomEnd = 8.dp))
                .background(c.accent),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(1.5.dp)).background(Color.White.copy(alpha = 0.9f))) }
    }
}
