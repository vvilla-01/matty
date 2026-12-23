package ceo.villa.matty.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import ceo.villa.matty.container
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A row as it lies on the screen: its [key], where it starts and how tall it is. */
internal data class RowPlace(val key: String, val top: Int, val size: Int) {
    val middle: Float get() = top + size / 2f
}

/**
 * The row whose place [dragged] takes when its middle has come to [middle]: the furthest one whose
 * own middle it has passed, up or down, never past one of [fixed]. Null while it stays put. Going
 * by the middles, a row that has just changed places with a taller one doesn't change back.
 */
internal fun placeTaken(rows: List<RowPlace>, dragged: String, middle: Float, fixed: Set<String>): String? {
    val at = rows.indexOfFirst { it.key == dragged }
    if (at < 0 || dragged in fixed) return null
    val down = rows.drop(at + 1).takeWhile { it.key !in fixed && middle > it.middle }.lastOrNull()
    val up = rows.take(at).reversed().takeWhile { it.key !in fixed && middle < it.middle }.lastOrNull()
    return (down ?: up)?.key
}

/** [order] with [key] in the place [at] had, the ones between moved up by one. */
internal fun takingPlace(order: List<String>, key: String, at: String): List<String> {
    val to = order.indexOf(at)
    if (to < 0 || key !in order) return order
    return (order - key).toMutableList().apply { add(to, key) }
}

/** [keys] in [order], as far as it still goes: ones gone since are left out, new ones come where they are now. */
internal fun ordered(keys: List<String>, order: List<String>?): List<String> {
    if (order == null) return keys
    val there = keys.toSet()
    val kept = order.filter { it in there }.toMutableList()
    val placed = kept.toHashSet()
    keys.forEachIndexed { i, k -> if (placed.add(k)) kept.add(if (i == 0) 0 else kept.indexOf(keys[i - 1]) + 1, k) }
    return kept
}

/** What a list being reordered by hand holds: the row in the hand and the order it makes. */
@Stable
internal class Reordering(val list: LazyListState, private val scope: CoroutineScope) {
    /** The order as dragged, until what was made of it is there; null: as given. */
    var order by mutableStateOf<List<String>?>(null)
        private set
    var held by mutableStateOf<String?>(null)
        private set
    /** Let go of, and sliding into its place. */
    var landing by mutableStateOf<String?>(null)
        private set
    /** Being told to the server: no other row is taken up meanwhile. */
    var saving by mutableStateOf(false)
        private set
    private var landingY by mutableFloatStateOf(0f)
    /** Where the held row's top would be, on the screen: where it was, and how far the finger has gone. */
    private var top by mutableFloatStateOf(0f)
    private var settling: Job? = null

    var keys: List<String> = emptyList()
    var fixed: Set<String> = emptySet()
    var onMoved: suspend (String, String?) -> Unit = { _, _ -> }
    var onSwap: () -> Unit = {}

    private fun row(key: String?) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** How far [key]'s row is drawn from where it lies. */
    fun shift(key: String): Float = when (key) {
        held -> row(key)?.let { top - it.offset } ?: 0f
        landing -> landingY
        else -> 0f
    }

    fun take(key: String) {
        val row = row(key) ?: return
        if (saving || held != null || key in fixed) return
        settling?.cancel()
        landing = null
        top = row.offset.toFloat()
        order = ordered(keys, order)
        held = key
    }

    fun drag(by: Float) {
        if (held == null) return
        top += by
        settle()
    }

    /** Puts the held row where it is now, once the rows on the screen are the ones of the order it is measured against. */
    fun settle() {
        val key = held ?: return
        val now = ordered(keys, order)
        val row = row(key) ?: return
        val known = now.toHashSet()
        val rows = list.layoutInfo.visibleItemsInfo.mapNotNull { i -> (i.key as? String)?.takeIf { it in known }?.let { RowPlace(it, i.offset, i.size) } }
        val seen = rows.mapTo(HashSet()) { it.key }
        if (rows.map { it.key } != now.filter { it in seen }) return
        val at = placeTaken(rows, key, top + row.size / 2f, fixed) ?: return
        // The list keeps its first row where it is: when that one changes places, it would scroll along with it.
        val first = rows.firstOrNull()?.key
        if (key == first || at == first) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        order = takingPlace(now, key, at)
        onSwap()
    }

    /** Scrolls while the held row is at an end of the screen ([edge] from it), faster the further it is pulled over. */
    suspend fun followEdges(edge: Float) {
        var last = 0L
        while (held != null) {
            val now = withFrameNanos { it }
            val seconds = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.05f)
            last = now
            val row = row(held) ?: continue
            val info = list.layoutInfo
            val over = when {
                top < info.viewportStartOffset + edge -> top - (info.viewportStartOffset + edge)
                top + row.size > info.viewportEndOffset - edge -> top + row.size - (info.viewportEndOffset - edge)
                else -> 0f
            }
            if (over == 0f || seconds == 0f) continue
            // A few rows a second at the edge itself, and never so fast that they can't be read.
            val step = (over * 7.5f).coerceIn(-edge * 30, edge * 30) * seconds
            // Never so far that the row itself leaves the screen: its finger is on it.
            val stays = if (step > 0) row.offset + row.size - step > info.viewportStartOffset + edge else row.offset - step < info.viewportEndOffset - edge
            if (stays && list.scrollBy(step) != 0f) settle()
        }
    }

    fun drop() {
        val key = held ?: return
        val now = ordered(keys, order)
        landingY = shift(key)
        landing = key
        held = null
        settling = scope.launch {
            animate(landingY, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> landingY = v }
            landing = null
        }
        if (now == keys) order = null else tell(key, now.getOrNull(now.indexOf(key) - 1))
    }

    /** One place up or down, without a finger on it. */
    fun step(key: String, after: String?): Boolean {
        if (saving || held != null) return false
        tell(key, after)
        return true
    }

    private fun tell(key: String, after: String?) {
        saving = true
        scope.launch {
            try {
                onMoved(key, after)
                // The new list is on the screen before the order made by hand lets go, or the row would jump back for a moment.
                repeat(2) { withFrameNanos { } }
            } finally {
                saving = false
                order = null
            }
        }
    }

    /** The row in the hand is gone from the list, or the gesture was taken away: as it was. */
    fun letGo() {
        held = null
        if (!saving) order = null
    }
}

/**
 * A list whose rows are put in order by hand: a handle on each to drag it by, and for a screen
 * reader the actions Move up and Move down on the row. [fixed] rows stay, and nothing goes past
 * them. [onMoved] is told the row and the one it now follows (null: it is first), and returns once
 * [items] show it, or the row goes back. [row] draws one, with its handle where it wants it and
 * the two actions on the part a screen reader stops at.
 */
@Composable
fun <T : Any> ReorderList(
    items: List<T>, keyOf: (T) -> String, nameOf: (T) -> String,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    fixed: (T) -> Boolean = { false },
    before: LazyListScope.() -> Unit = {},
    after: LazyListScope.() -> Unit = {},
    onMoved: suspend (key: String, after: String?) -> Unit,
    row: @Composable (item: T, actions: Modifier, handle: @Composable () -> Unit) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val state = remember(list) { Reordering(list, scope) }
    val haptics = LocalHapticFeedback.current
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val byKey = items.associateBy(keyOf)
    val keys = items.map(keyOf)
    state.keys = keys
    state.fixed = items.filter(fixed).mapTo(HashSet()) { keyOf(it) }
    state.onMoved = onMoved
    state.onSwap = { if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }
    LaunchedEffect(keys) { state.held?.let { if (it !in keys) state.letGo() } }
    val edge = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(state.held) { if (state.held != null) state.followEdges(edge) }
    val shown = ordered(keys, state.order)
    // Still while a row is held, or a second finger makes the list jump by all the row was moved. It
    // scrolls at its edges by itself.
    LazyColumn(modifier, state = list, contentPadding = contentPadding, userScrollEnabled = state.held == null) {
        before()
        itemsIndexed(shown, key = { _, k -> k }) { i, k ->
            val item = byKey[k] ?: return@itemsIndexed
            val inHand = state.held == k
            val moving = inHand || state.landing == k
            // Kept while it is held, or the gesture would end with the row when the list scrolls on.
            val pin = LocalPinnableContainer.current
            DisposableEffect(inHand, pin) {
                val kept = if (inHand) pin?.pin() else null
                onDispose { kept?.release() }
            }
            val stays = k in state.fixed
            val canUp = !stays && !state.saving && i > 0 && shown[i - 1] !in state.fixed
            val canDown = !stays && !state.saving && i < shown.lastIndex && shown[i + 1] !in state.fixed
            val actions = Modifier.semantics {
                customActions = listOfNotNull(
                    if (canUp) CustomAccessibilityAction("Move up") { state.step(k, shown.getOrNull(i - 2)) } else null,
                    if (canDown) CustomAccessibilityAction("Move down") { state.step(k, shown[i + 1]) } else null,
                )
            }
            Box(if (moving) Modifier.zIndex(1f).graphicsLayer { translationY = state.shift(k) } else Modifier.animateItem()) {
                row(item, actions) {
                    if (stays) Box(Modifier.size(48.dp))
                    else DragHandle(nameOf(item), enabled = !state.saving, start = {
                        if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                        state.take(k)
                    }, drag = state::drag, end = state::drop, cancel = state::letGo)
                }
            }
        }
        after()
    }
}

/** The mark a row is dragged by. */
@Composable
private fun DragHandle(name: String, enabled: Boolean, start: () -> Unit, drag: (Float) -> Unit, end: () -> Unit, cancel: () -> Unit) {
    val c = Matty.colors
    val began by rememberUpdatedState(start)
    val moved by rememberUpdatedState(drag)
    val ended by rememberUpdatedState(end)
    val gone by rememberUpdatedState(cancel)
    Box(
        Modifier.size(48.dp).alpha(if (enabled) 1f else 0.35f).pointerInput(enabled) {
            if (enabled) detectDragGestures(onDragStart = { began() }, onDragEnd = { ended() }, onDragCancel = { gone() }) { change, by ->
                change.consume()
                moved(by.y)
            }
        },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Outlined.DragHandle, "Drag to move $name", tint = c.textTertiary) }
}
