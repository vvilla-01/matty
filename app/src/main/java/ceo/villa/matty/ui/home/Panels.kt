package ceo.villa.matty.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

enum class PanelValue { Start, Center, End }

@Stable
class PanelsState(initial: PanelValue) {
    internal val offset = Animatable(0f)
    internal var startPx by mutableFloatStateOf(1f)
    internal var endPx by mutableFloatStateOf(1f)
    var target by mutableStateOf(initial)
        private set

    private fun positionOf(value: PanelValue) = when (value) { PanelValue.Start -> startPx; PanelValue.Center -> 0f; PanelValue.End -> -endPx }

    val progressStart: Float get() = (offset.value / startPx).coerceIn(0f, 1f)
    val progressEnd: Float get() = (-offset.value / endPx).coerceIn(0f, 1f)

    /** Slides to [value]. [target] changes before the first suspension, so a caller that starts
     *  this undispatched has the new target in the same frame. A panel opens with a little bounce.
     *  The chat comes to rest without one: a few pixels past it is the panel on the other side,
     *  which would be built, list and all, for those pixels. */
    suspend fun open(value: PanelValue) {
        target = value
        offset.animateTo(positionOf(value), spring(dampingRatio = if (value == PanelValue.Center) 1f else 0.86f, stiffness = 520f))
    }

    /** Jumps straight to [value], for when the panels weren't on screen to watch them move. */
    suspend fun snap(value: PanelValue) {
        target = value
        offset.snapTo(positionOf(value))
    }

    /** Lines the offset up with [target] (the panels just appeared, or their widths changed). */
    internal suspend fun place() = offset.snapTo(positionOf(target))

    /** A drag on the open channel list: only back toward the chat, never on past it to the members. */
    internal suspend fun dragList(delta: Float) = offset.snapTo((offset.value + delta).coerceIn(0f, startPx))

    /** A drag on the open member list: only back toward the chat, never on past it to the channel list. */
    internal suspend fun dragMembers(delta: Float) = offset.snapTo((offset.value + delta).coerceIn(-endPx, 0f))

    /**
     * Where a drag that just ended goes. With [startEnabled] false (a drag on the member list) a
     * flick to the right ends at the chat, never at the channel list.
     */
    internal suspend fun settle(velocity: Float, endEnabled: Boolean, startEnabled: Boolean = true) {
        val x = offset.value
        val next = when {
            velocity > 900f -> if (x < -8f) PanelValue.Center else if (startEnabled) PanelValue.Start else PanelValue.Center
            velocity < -900f -> if (x > 8f) PanelValue.Center else if (endEnabled) PanelValue.End else PanelValue.Center
            x > startPx / 2 -> PanelValue.Start
            x < -endPx / 2 && endEnabled -> PanelValue.End
            else -> PanelValue.Center
        }
        open(next)
    }
}

@Composable
fun rememberPanelsState(initial: PanelValue = PanelValue.Center) = remember { PanelsState(initial) }

/**
 * Whether the channel list this is read in can be seen: false while a phone's chat covers it,
 * where the list stays built (see [OverlappingPanels]).
 */
internal val LocalListInSight = compositionLocalOf { true }

/** Calls [gone] once the channel list has slid out of sight: for what must not be met again with it, such as an open menu. */
@Composable
internal fun WhenListLeaves(gone: () -> Unit) {
    val inSight = LocalListInSight.current
    LaunchedEffect(inSight) { if (!inSight) gone() }
}

/**
 * Discord's mobile layout: the chat sits on top and slides right to reveal the team rail and
 * channel list, or left to reveal the member list. A strip of chat stays peeking so a tap
 * brings it back, and so does a swipe to the left anywhere on the rail or the list, or to the
 * right anywhere on the member list (snapping as the chat's own drag does, and stopping at the
 * chat). Their vertical scrolling stays theirs: a drag is horizontal only once it has gone
 * sideways first.
 *
 * Where the panels stand is read only as they are laid out and drawn, so a slide composes nothing.
 * The rail and the list are built the first time they show and then stay, for the next swipe finds
 * them ready in its first frame: while the chat covers them they are measured but not placed, so
 * they are not drawn, touched or read aloud.
 */
@Composable
fun OverlappingPanels(
    state: PanelsState,
    endEnabled: Boolean,
    start: @Composable () -> Unit,
    center: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier.fillMaxSize().background(Matty.colors.background)) {
        val density = LocalDensity.current
        val peek = 64.dp
        val startW = maxWidth - peek
        val endW = (maxWidth - peek).coerceAtMost(360.dp)
        with(density) {
            state.startPx = startW.toPx()
            state.endPx = endW.toPx()
        }
        // Each time the panels appear (first launch, or the window narrowing again after the
        // side-by-side layout), and whenever their widths change, they go where they're meant
        // to be now: the target may have changed while they weren't on screen.
        LaunchedEffect(state.startPx, state.endPx) { state.place() }
        val drag = rememberDraggableState { delta ->
            val min = if (endEnabled) -state.endPx else 0f
            scope.launch { state.offset.snapTo((state.offset.value + delta).coerceIn(min, state.startPx)) }
        }
        // The rail and the list, and the member list, carry their own drag: on their box, not
        // inside the list, so it lasts the whole swipe while the list itself comes and goes. Each
        // is live only while its panel is the one open: the scaled chat leaves strips beside it
        // where a touch reaches the panel underneath.
        val listDrag = rememberDraggableState { delta -> scope.launch { state.dragList(delta) } }
        val membersDrag = rememberDraggableState { delta -> scope.launch { state.dragMembers(delta) } }
        val listInSight by remember(state) { derivedStateOf { state.offset.value > 0.5f || state.target == PanelValue.Start } }
        val membersInSight by remember(state) { derivedStateOf { state.offset.value < -0.5f || state.target == PanelValue.End } }
        val onListSide by remember(state) { derivedStateOf { state.offset.value >= 0f } }
        var listBuilt by remember { mutableStateOf(false) }
        if (listInSight) listBuilt = true
        // A physical keyboard's focus leaves with the list: its next Enter isn't for a row nobody sees.
        val focus = LocalFocusManager.current
        var focusInList by remember { mutableStateOf(false) }
        LaunchedEffect(listInSight) { if (!listInSight && focusInList) focus.clearFocus() }
        Box(
            Modifier.fillMaxHeight().width(startW).zIndex(if (onListSide) 1f else 0f)
                .layout { list, room -> list.measure(room).let { layout(it.width, it.height) { if (listInSight) it.place(0, 0) } } }
                .onFocusChanged { focusInList = it.hasFocus }
                .draggable(listDrag, Orientation.Horizontal, enabled = state.target == PanelValue.Start, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled = false) } }),
        ) { if (listBuilt) CompositionLocalProvider(LocalListInSight provides listInSight, content = start) }
        Box(
            Modifier.fillMaxHeight().width(endW).align(Alignment.TopEnd).zIndex(if (onListSide) 0f else 1f)
                .draggable(membersDrag, Orientation.Horizontal, enabled = state.target == PanelValue.End, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled, startEnabled = false) } }),
        ) { if (membersInSight) end() }
        val moved by remember(state) { derivedStateOf { abs(state.offset.value) > 0.5f } }
        val wellAway by remember(state) { derivedStateOf { abs(state.offset.value) > 40f } }
        val corner = if (moved) 24.dp else 0.dp
        Box(
            Modifier.fillMaxSize().zIndex(2f)
                .offset { IntOffset(state.offset.value.roundToInt(), 0) }
                .graphicsLayer {
                    val p = maxOf(state.progressStart, state.progressEnd)
                    val s = 1f - 0.04f * p
                    scaleX = s; scaleY = s
                }
                .clip(RoundedCornerShape(corner))
                .background(Matty.colors.background)
                .draggable(drag, Orientation.Horizontal, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled) } }),
        ) {
            center()
            if (moved && (state.target != PanelValue.Center || wellAway)) {
                // The peeking strip: tap to close.
                val shade = Matty.colors.background
                Box(
                    Modifier.fillMaxSize().drawBehind { drawRect(shade.copy(alpha = 0.25f * maxOf(state.progressStart, state.progressEnd))) }
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            scope.launch { state.open(PanelValue.Center) }
                        }
                        .draggable(drag, Orientation.Horizontal, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled) } })
                )
            }
        }
    }
}

/** The channel column's width in the wide (tablet, foldable, landscape) layout. */
val WideStartWidth = 360.dp

/** Tablets and foldables: everything side by side, no sliding. */
@Composable
fun SideBySidePanels(
    start: @Composable () -> Unit,
    center: @Composable () -> Unit,
    end: (@Composable () -> Unit)?,
    showEnd: Boolean,
) {
    Row(Modifier.fillMaxSize().background(Matty.colors.background)) {
        Box(Modifier.width(WideStartWidth).fillMaxHeight()) { start() }
        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp)).background(Matty.colors.background)) { center() }
        if (end != null && showEnd) Box(Modifier.width(300.dp).fillMaxHeight()) { end() }
    }
}
