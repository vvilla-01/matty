package ceo.villa.matty.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import ceo.villa.matty.ui.theme.Matty

private const val OPEN_MS = 380
private const val CLOSE_MS = 300

/** Slow enough at the button for the eye to see where the page comes from, and settling gently where it ends. */
private val Growing = CubicBezierEasing(0.3f, 0f, 0.1f, 1f)

/** The part of the way in which the button turns into the page's window, and the window back into the button. */
private const val TURNING = 0.05f

/** Up to here the window is all button-coloured; what the page shows has come through by [SHOWN]. */
private const val COVERED = 0.08f
private const val SHOWN = 0.45f

/** How much of the light goes from the screen beneath an open page. */
private const val SHADE = 0.32f

/** What draws the window's edge: a black page over a black conversation has none of its own. It goes as the window reaches the screen's. */
private val Edge = 1.dp
private const val EDGE_GOES = 0.7f

/** A button that a page opens out of, and closes back into. */
class PageButton {
    /** Its place, for as long as it is on a screen. */
    internal var at: LayoutCoordinates? = null
    private var seen: Rect? = null
    /** How wide the pages were then: once the phone is turned, the place says nothing. A share's banner only makes them shorter. */
    private var seenOn = 0

    /**
     * Where a page that is being laid over [stage] sees the button now; out of sight (the conversation
     * was slid away meanwhile), where it was last. Null when that was on a screen of another shape, or never.
     */
    internal fun on(stage: LayoutCoordinates): Rect? {
        val page = stage.size
        val here = at?.takeIf { it.isAttached && it.findRootCoordinates() === stage.findRootCoordinates() }
        if (here != null && stage.localBoundingBoxOf(here).overlaps(Rect(Offset.Zero, page.toSize()))) {
            seen = stage.localBoundingBoxOf(here, clipBounds = false)
            seenOn = page.width
        }
        return seen?.takeIf { seenOn == page.width }
    }
}

/**
 * [route] as it is on the screen, with the [button] it was opened with; none for a page that was opened
 * from somewhere else (a link, the small player). The same page opened the other way is another one:
 * while one slides away, the other can grow out of its button.
 */
data class OpenPage(val route: Route, val button: PageButton?)

/** The buttons pages open out of, and which page came out of which. */
class PageButtons {
    private val buttons = HashMap<String, PageButton>()
    private var opened: Pair<Route, PageButton>? = null

    /** The button of [pluginId]'s panel in the conversation's header. The same one for a header that is made anew, as when the phone is turned. */
    fun of(pluginId: String): PageButton = buttons.getOrPut(pluginId) { PageButton() }

    /** [page], the very entry on the stack, was opened with [button]. */
    fun opened(page: Route, button: PageButton) { opened = page to button }

    /** These, for the next activity. The last one's screen isn't held on to. */
    fun left() = apply { buttons.values.forEach { it.at = null } }

    /** [page] with the button it was opened with. */
    fun with(page: Route) = OpenPage(page, opened?.takeIf { it.first === page }?.second)
}

/** The button that the way between these two pages leads out of or into; null for any other way, such as from one page to another. */
fun buttonBetween(from: OpenPage?, to: OpenPage?): PageButton? = if (from == null) to?.button else if (to == null) from.button else null

/** Whether [page] is on the way to or from its button, or among other pages. */
internal class PageWay(private val page: OpenPage) {
    private var toButton = false

    /** As the way [from] one page [to] another has it. Once others come and go without this one, it stays on the way it was on. */
    fun leadsToButton(from: OpenPage?, to: OpenPage?): Boolean {
        if (from == page || to == page) toButton = buttonBetween(from, to) != null
        return toButton
    }
}

/** A page on its way between its button and the full screen: the part of the screen it has, how round that is, and how the page lies in it. */
internal class PageWindow(val window: Rect, corner: Float, page: Size) {
    /** The page covers its window: as wide and as high as that, at least. */
    val scale = maxOf(window.width / page.width, window.height / page.height)
    /** Where its top left corner lies: at the window's, in the middle when it is wider. */
    val at = Offset(window.center.x - page.width * scale / 2f, window.top)
    /** The window as the page itself has it, before it is made smaller and moved. */
    val cut = RoundRect(Rect((window.topLeft - at) / scale, window.size / scale), CornerRadius(corner / scale))
}

/** The window of a [page] of this size, [t] of the way out of its round [button]. It stays round for most of it. */
internal fun pageWindow(button: Rect, page: Size, t: Float) =
    PageWindow(lerp(button, Rect(Offset.Zero, page), t), minOf(button.width, button.height) / 2f * (1f - t * t * t), page)

/** How much of the window can be seen [t] of the way: it comes up over the button, and goes again to leave it there. */
private fun windowAlpha(t: Float): Float = (t / TURNING).coerceIn(0f, 1f)

/** How much of the button's colour is in the window [t] of the way: at first there is nothing else in it. */
internal fun coverAlpha(t: Float): Float = windowAlpha(t) * (1f - ((t - COVERED) / (SHOWN - COVERED)).coerceIn(0f, 1f))

/** Whether the page can be seen behind that colour, [t] of the way. */
internal fun pageShows(t: Float): Boolean = t > COVERED

/** How much of the window's edge is drawn [t] of the way. */
internal fun edgeAlpha(t: Float): Float = windowAlpha(t) * ((1f - t) / (1f - EDGE_GOES)).coerceIn(0f, 1f)

private class Cut(private val to: RoundRect) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rounded(to)
}

/** Lays the page out in its window, [t] of the way out of [button]; it only comes up when there is none in sight. */
private fun GraphicsLayerScope.inWindow(button: Rect?, t: Float) {
    if (t >= 1f || size.isEmpty()) return
    if (button == null) { alpha = t; return }
    val w = pageWindow(button, size, t)
    transformOrigin = TransformOrigin(0f, 0f)
    scaleX = w.scale
    scaleY = w.scale
    translationX = w.at.x
    translationY = w.at.y
    clip = true
    shape = Cut(w.cut)
}

/** What lies over the page in its window: the button's [colour] until the page has come through it, and the window's [edge]. */
private fun DrawScope.overWindow(button: Rect?, t: Float, colour: Color, edge: Color) {
    if (t >= 1f || button == null || size.isEmpty()) return
    drawRect(colour, alpha = coverAlpha(t))
    val w = pageWindow(button, size, t)
    // Its outer half is cut off with the page.
    drawRoundRect(edge, Offset(w.cut.left, w.cut.top), Size(w.cut.width, w.cut.height), w.cut.topLeftCornerRadius, Stroke(2 * Edge.toPx() / w.scale), edgeAlpha(t))
}

/**
 * For a page that is going back into its button. It takes no more touches: what a finger finds there
 * looks like the button by then, not like whatever the page has in that place. [down] gets where one
 * comes down.
 */
private fun Modifier.leaving(down: (Offset) -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach {
            if (it.changedToDown()) down(it.position)
            it.consume()
        }
    }
}

/**
 * [page] as one of [pages]. Opened with a button, it grows out of that button until it fills the
 * screen, and shrinks back into it when it closes. On the way to and from other pages it stays
 * whole, and moves as those do; so does a page without a button. [again]: the button was pressed
 * while the page was still going back into it.
 *
 * It is drawn smaller, not laid out anew, so it does the same whatever it shows. The page itself goes
 * through no alpha: a stream is shown through a hole in it, and that would show through the window too.
 */
@Composable
internal fun AnimatedVisibilityScope.PageFromButton(pages: Transition<OpenPage?>, page: OpenPage, again: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val toButton = remember { PageWay(page) }.leadsToButton(pages.segment.initialState, pages.segment.targetState)
    // How far it is open. It changes with every frame: read it only to draw.
    val open = transition.animateFloat(
        { tween(if (targetState == EnterExitState.Visible) OPEN_MS else CLOSE_MS, easing = Growing) }, label = "open",
    ) { if (it == EnterExitState.Visible || !toButton) 1f else 0f }
    val moving by remember(open) { derivedStateOf { open.value < 1f } }
    val shows by remember(open) { derivedStateOf { pageShows(open.value) } }
    val stage = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val inside = remember { arrayOfNulls<LayoutCoordinates>(1) }
    fun place(): Rect? = stage[0]?.takeIf { it.isAttached }?.let { page.button?.on(it) }
    fun touched(at: Offset) {
        val on = inside[0]?.takeIf { it.isAttached }?.let { stage[0]?.localPositionOf(it, at) } ?: return
        if (pages.targetState == null && place()?.contains(on) == true) again()
    }
    val leaving = toButton && transition.targetState != EnterExitState.Visible
    val c = Matty.colors
    Box(Modifier.fillMaxSize().onPlaced { stage[0] = it }) {
        if (moving) Box(Modifier.fillMaxSize().graphicsLayer { alpha = SHADE * open.value }.background(Color.Black))
        Box(Modifier.fillMaxSize().graphicsLayer { inWindow(place(), open.value) }.onPlaced { inside[0] = it }.then(if (leaving) Modifier.leaving(::touched) else Modifier)) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (shows || place() == null) 1f else 0f }.background(c.background), content = content)
            // In a layer of its own: the page beneath isn't drawn again for every frame of it.
            if (moving) Box(Modifier.fillMaxSize().graphicsLayer().drawBehind { overWindow(place(), open.value, c.pill, c.rim) })
        }
    }
}
