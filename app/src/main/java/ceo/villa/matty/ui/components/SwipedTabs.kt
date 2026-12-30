package ceo.villa.matty.ui.components

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.scrollableArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

/** How fast a finger has to leave (in dp a second) for its swipe to turn the tab, however short it was. */
private val FLICK = 400.dp

/**
 * Tabs whose pages lie side by side, for [SwipedTabs]: which one is open, and where the pages are
 * while a finger moves them.
 *
 * Not a HorizontalPager, which composes the page beside the open one ahead of time. The pages here
 * do things by being on screen (play a stream, mark clips as seen), so a page exists only while
 * some of it shows.
 */
@Stable
class TabPages(first: Int, count: Int) {
    /** How many there are. [lay] says when that changes. */
    var count = count
        private set

    /** The open tab. While a swipe is under way, still the one it began on. */
    var open by mutableIntStateOf(first)
        private set

    /** Where the pages are: 1 is the second tab alone, 1.5 halfway from it to the third. */
    internal var at by mutableFloatStateOf(first.toFloat())
        private set

    /** Where the pages are while they are on their way from one tab to another; null at rest. */
    val between: Float? get() = at.takeIf { it != open.toFloat() }

    /** The pages of which anything shows: the open one, or the two a swipe is between. */
    internal val shown: IntRange get() = floor(at).toInt()..ceil(at).toInt()

    /** A page's width in pixels, 0 before the first layout. */
    internal var width = 0f

    /** A finger is on the pages, or on something in them. */
    internal var finger by mutableStateOf(false)
        private set

    /** The page the finger found: one swipe goes to the one beside it and no further. */
    private var from = first

    /** This finger is on a row that scrolls sideways itself, and what the pages move by comes from there. */
    private var onRow = false

    /** That row has moved, so the swipe is its own. */
    private var rowMoved = false

    /** This finger came down where Android's back begins: the pages stay out of its way. */
    private var forBack = false

    /** Whether the open page was swiped to, and not opened by [goTo]. */
    internal var swipedTo = false
        private set

    /** Counts [goTo], for a page still gliding to its place to know it is no longer wanted. */
    private var jumps = 0

    // A row that goes while the finger is on it (its stream ended) leaves the finger to the pages,
    // with all of the way it has come: the swipe is over by then. That and Android's back are
    // swallowed: what is left over would stretch the page, as at the end of a list.
    private val moved = ScrollableState { px -> if (onRow || forBack) px else drag(px) }

    /** The pages under a finger. What a row inside leaves over comes by [Rows] alone, so not by here. */
    internal val scroll: ScrollableState = object : ScrollableState by moved {
        override fun dispatchRawDelta(delta: Float) = 0f
    }

    /** Opens [tab] at once: chosen by its button, or by something that happened. */
    fun goTo(tab: Int) {
        jumps++
        swipedTo = false
        rest(tab.coerceIn(0, count - 1))
    }

    /** There are [count] pages from now on, and the open one is number [open]. A swipe goes on unless its pages have moved or gone. */
    fun lay(count: Int, open: Int) {
        this.count = count
        if (open != this.open || at > count - 1) {
            val swiped = swipedTo
            goTo(open)
            swipedTo = swiped
        }
    }

    private fun rest(tab: Int) {
        from = tab
        at = tab.toFloat()
        open = tab
    }

    /** A finger came down; [forBack] when it did so where a swipe is Android's back. */
    internal fun touched(forBack: Boolean = false) {
        this.forBack = forBack
        from = at.roundToInt()
        onRow = false
        rowMoved = false
        finger = true
    }

    internal fun released() { finger = false }

    /** Moves the pages by [px], toward the next tab when positive. Returns how much of it they took. */
    internal fun drag(px: Float): Float {
        if (width <= 0f || forBack) return 0f
        val before = at
        val wanted = before + px / width
        at = wanted.coerceIn((from - 1).coerceAtLeast(0).toFloat(), (from + 1).coerceAtMost(count - 1).toFloat())
        return if (at == wanted) px else (at - before) * width
    }

    /** The finger left at [velocity] pixels a second: on to the tab beside it, or back. Returns the speed that wasn't used. */
    internal suspend fun letGo(velocity: Float, flick: Float): Float {
        // A row's own fling that ran out isn't a swipe between the tabs.
        val speed = if (rowMoved || forBack) 0f else velocity
        if (between == null) return if (forBack) 0f else velocity
        val start = at
        val to = tabReached(start, speed, flick)
        val jump = jumps
        AnimationState(start, speed / width.coerceAtLeast(1f)).animateTo(
            to.toFloat(), spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 0.5f / width.coerceAtLeast(1f)),
        ) {
            if (jump != jumps) cancelAnimation() else at = value.coerceIn(minOf(start, to.toFloat()), maxOf(start, to.toFloat()))
        }
        if (jump == jumps) {
            if (to != open) swipedTo = true
            rest(to)
        }
        return 0f
    }

    /**
     * Between the pages and the rows inside them that scroll sideways themselves (who is in voice,
     * the 24/7 channels). A swipe that has moved such a row stays the row's until the finger
     * lifts, so that coming to its end doesn't turn the tab. One that finds the row with nothing
     * left to show that way (or a row that fits) moves the pages, a flick too.
     */
    internal inner class Rows(rtl: Boolean, private val flick: Float) : NestedScrollConnection {
        /** From a finger's way across the screen to the pages' way, and back. */
        private val way = if (rtl) 1f else -1f

        /**
         * Whether a finger is moving the row. UserInput alone doesn't say so: a row that brings
         * its chosen chip into view, or that TalkBack or a key scrolls, says it too. And while the
         * finger has the pages themselves, a row that moves does it by itself. A finger's last move
         * can come just after it has left, with the pages still where it brought them.
         */
        private fun byFinger(source: NestedScrollSource) =
            source == NestedScrollSource.UserInput && (finger || (onRow && between != null)) && !scroll.isScrollInProgress

        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            // The finger turned round: the pages it had moved go back before the row does.
            if (!byFinger(source) || between == null) return Offset.Zero
            val px = available.x * way
            val back = (from - at) * width
            if (px == 0f || back == 0f || sign(px) != sign(back)) return Offset.Zero
            if (abs(px) < abs(back)) return Offset(drag(px) * way, 0f)
            at = from.toFloat()
            return Offset(back * way, 0f)
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            // A row that moves by itself ends at its end: only a finger moves the pages.
            if (!byFinger(source) || (consumed.x == 0f && available.x == 0f)) return Offset.Zero
            onRow = true
            if (consumed.x != 0f) rowMoved = true
            return if (rowMoved) Offset.Zero else Offset(drag(available.x * way) * way, 0f)
        }

        /** Let go with the pages on their way, they get all of the speed: a flick back is theirs, not the row's. */
        override suspend fun onPreFling(available: Velocity): Velocity {
            if (between == null || available.x == 0f || !onRow) return Velocity.Zero
            scroll.scroll { letGo(available.x * way, flick) }
            return Velocity(available.x, 0f)
        }
    }
}

/** The tab a swipe comes to that left the pages [at], at [velocity]: a [flick] goes the way it went, anything slower to the nearer one. */
internal fun tabReached(at: Float, velocity: Float, flick: Float): Int = when {
    velocity >= flick -> ceil(at).toInt()
    velocity <= -flick -> floor(at).toInt()
    else -> at.roundToInt()
}

/**
 * Whether a finger that comes down at [x], in a window [width] wide, starts Android's back: within
 * [left] or [right] of the edges, both 0 for someone with buttons for it. Android takes such a
 * swipe for itself, but only once it has begun, and until then the pages would move along.
 */
internal fun startsBack(x: Float, width: Int, left: Int, right: Int): Boolean = x < left || x >= width - right

/**
 * The page of the open tab, which a swipe to the left or the right turns to the tab beside it: the
 * pages follow the finger, and let go they glide to the nearer one, or where they were flicked.
 * What a page keeps with rememberSaveable (how far it is scrolled) is there when it comes back,
 * by its [id], which has to be other than its number where pages can come and go. [over] is drawn
 * over them and doesn't move with them, but a swipe on it is one on the page.
 */
@Composable
fun SwipedTabs(
    pages: TabPages, modifier: Modifier = Modifier, id: (Int) -> Any = { it }, over: @Composable () -> Unit = {}, page: @Composable (Int) -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val rtl = direction == LayoutDirection.Rtl
    val gestures = WindowInsets.systemGestures
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val flick = with(LocalDensity.current) { FLICK.toPx() }
    val letGo = remember(pages, flick) {
        object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float = pages.letGo(initialVelocity, flick)
        }
    }
    val rows = remember(pages, rtl, flick) { pages.Rows(rtl, flick) }
    val kept = rememberSaveableStateHolder()
    val shown by remember(pages) { derivedStateOf { pages.shown } }
    // Never left between two tabs: the pages can leave the screen in the middle of a swipe (the
    // header stays), and the row under the finger can go with the finger still on it (its stream ended).
    DisposableEffect(pages) { onDispose { if (pages.between != null) pages.goTo(pages.open) } }
    LaunchedEffect(pages, flick) {
        snapshotFlow { pages.stray }.collect { stray ->
            if (!stray) return@collect
            // A finger that has only just left has its own say first.
            repeat(2) { withFrameNanos { } }
            // Launched, so that a finger that takes the pages meanwhile ends this glide and not the watching.
            if (pages.stray) launch { pages.scroll.scroll { pages.letGo(0f, flick) } }.join()
        }
    }
    Box(
        modifier.fillMaxSize()
            .onSizeChanged { pages.width = it.width.toFloat() }
            .onPlaced { here[0] = it }
            .pointerInput(pages, gestures, direction) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val box = here[0]?.takeIf { it.isAttached }
                    pages.touched(
                        forBack = box != null && startsBack(
                            box.positionInRoot().x + down.position.x, box.findRootCoordinates().size.width,
                            gestures.getLeft(this, direction), gestures.getRight(this, direction),
                        ),
                    )
                    try {
                        while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) { /* until the last finger lifts */ }
                    } finally {
                        pages.released()
                    }
                }
            }
            .scrollableArea(pages.scroll, Orientation.Horizontal, flingBehavior = letGo, bringIntoViewSpec = StayPut)
            .nestedScroll(rows)
            .semantics { isTraversalGroup = true },
    ) {
        // First, for a keyboard to come to before the page, and drawn on top.
        Box(Modifier.fillMaxSize().zIndex(1f)) { over() }
        for (tab in shown) key(id(tab)) {
            Box(Modifier.fillMaxSize().offset { IntOffset(((tab - pages.at) * pages.width).roundToInt(), 0) }) {
                kept.SaveableStateProvider(id(tab)) { page(tab) }
            }
        }
    }
}

/** Between two tabs with nothing on its way to put that right. */
private val TabPages.stray: Boolean get() = between != null && !finger && !scroll.isScrollInProgress

/** Something in a page that wants to be seen (a chosen chip, what a keyboard's focus is on) never turns the tab. */
private object StayPut : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = 0f
}
