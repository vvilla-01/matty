package ceo.villa.matty.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.dp

/** How round a picture's tile in a message is. */
val PictureCorner = 12.dp

/** One picture's place in a message: its tile, and the picture drawn there once it is in. */
class PictureSpot {
    internal var at: LayoutCoordinates? = null
    internal var painter: Painter? = null
    /** The picture fills its tile and loses its edges, instead of being shown whole. */
    internal var cropped = false
}

/**
 * The places of one message's pictures, by address or file id. The full-screen view opens a picture
 * out of its place and closes it back into it; meanwhile the place itself is left empty ([lifted]).
 */
class PictureSpots {
    private val spots = HashMap<String, PictureSpot>()
    private var up by mutableStateOf<Pair<String, State<Boolean>>?>(null)

    internal fun of(key: String): PictureSpot = spots.getOrPut(key) { PictureSpot() }

    /** [key]'s tile is gone. Its place would count as there again once the list uses what it was made of for another message. */
    internal fun gone(key: String) { spots.remove(key) }

    /** The full-screen view draws [key]'s picture for as long as [away] says so. */
    internal fun lift(key: String, away: State<Boolean>) { up = key to away }
    internal fun putDown(away: State<Boolean>) { if (up?.second === away) up = null }
    internal fun lifted(key: String): Boolean = up?.let { (it, away) -> it == key && away.value } == true
}

/** Keeps [key]'s place in [spots] only as long as its tile, which calls this, is there. */
@Composable
fun PlaceWhileHere(spots: PictureSpots, key: String) = DisposableEffect(spots, key) { onDispose { spots.gone(key) } }

/** Marks a tile as [key]'s place in [spots]. Goes before the tile's shape and colour, which leave with the picture. */
fun Modifier.pictureSpot(spots: PictureSpots, key: String, cropped: Boolean = false): Modifier =
    onPlaced { spots.of(key).run { at = it; this.cropped = cropped } }.drawWithContent { if (!spots.lifted(key)) drawContent() }

/** Where a [picture] of this size lies in [box]: whole and in the middle, or [cropped] to fill it. */
internal fun pictureIn(picture: Size, box: Rect, cropped: Boolean = false): Rect {
    val wide = box.width / picture.width
    val high = box.height / picture.height
    val by = if (cropped) maxOf(wide, high) else minOf(wide, high)
    val w = picture.width * by
    val h = picture.height * by
    return Rect(Offset(box.center.x - w / 2f, box.center.y - h / 2f), Size(w, h))
}

/** [rect] as the full-screen view shows it once zoomed by [scale] round the middle of the [page] and moved by [offset]. */
internal fun zoomedIn(rect: Rect, page: Size, scale: Float, offset: Offset): Rect {
    val c = Offset(page.width / 2f, page.height / 2f)
    return Rect(c + (rect.topLeft - c) * scale + offset, rect.size * scale)
}

/** A size a picture can be drawn at: known, and not nothing. */
internal fun drawable(size: Size): Boolean =
    size.isSpecified && size.width.isFinite() && size.height.isFinite() && size.width > 0f && size.height > 0f

/** The picture's tile as the full-screen view [stage] sees it now. */
internal class Landing(
    /** The part of the tile in view. */
    val window: Rect,
    /** Where the picture lies in the tile: larger than [window] when cropped. */
    val picture: Rect,
)

/** This place as [stage] sees it; null while it can't be seen (scrolled away, gone, in another window) or has no picture yet. */
internal fun PictureSpot.landing(stage: LayoutCoordinates): Landing? {
    val size = painter?.intrinsicSize?.takeIf(::drawable) ?: return null
    val tile = at?.takeIf { it.isAttached && stage.isAttached && it.findRootCoordinates() === stage.findRootCoordinates() } ?: return null
    val whole = stage.localBoundingBoxOf(tile, clipBounds = false)
    val seen = stage.localBoundingBoxOf(tile, clipBounds = true).intersect(Rect(Offset.Zero, Size(stage.size.width.toFloat(), stage.size.height.toFloat())))
    if (seen.width < 1f || seen.height < 1f) return null
    return Landing(seen, pictureIn(size, whole, cropped))
}

/** Whether the tile can be seen at all, for a picture to come out of it or go back into it. */
private fun PictureSpot.inView(): Boolean =
    at?.takeIf { it.isAttached }?.boundsInRoot()?.let { it.width >= 1f && it.height >= 1f } == true

/** A picture and the size it is drawn at where it comes from (see [picture]). */
internal class Drawn(val painter: Painter, val at: Size) {
    /** Where it lies on a [page] of its own: whole, in the middle. */
    fun on(page: Size): Rect = pictureIn(painter.intrinsicSize, Rect(Offset.Zero, page))
}

/** The picture as its tile draws it; null until it is in. */
internal fun PictureSpot.drawn(): Drawn? {
    val picture = painter?.takeIf { drawable(it.intrinsicSize) } ?: return null
    val tile = at?.takeIf { it.isAttached }?.size ?: return null
    val size = pictureIn(picture.intrinsicSize, Rect(0f, 0f, tile.width.toFloat(), tile.height.toFloat()), cropped).size
    return if (drawable(size)) Drawn(picture, size) else null
}

/**
 * The picture on its way between its place in the message and the full screen. Drawn here and not by
 * the page it goes to, which stays hidden meanwhile: a page cuts off what a zoomed picture has past
 * its edges, and that comes into view as the picture shrinks.
 */
internal class PictureFlight(
    private val spot: PictureSpot,
    /** What is drawn all the way: the tile's picture, or the full one once that is in. */
    private val drawn: Drawn,
    /** Where the picture lies on the full screen, for a view of this size. */
    private val full: (view: Size) -> Rect,
) {
    private val outline = Path()
    private var last: Landing? = null

    /** Draws the picture [t] of the way to the full screen, over what the [tile]'s colour is. [stage] is the view it is drawn in, [play] a video's sign. */
    fun DrawScope.draw(t: Float, stage: LayoutCoordinates?, tile: Color, play: Painter?) {
        val to = full(size)
        // Where the tile is now: a chat moves when the keyboard goes. One that has gone meanwhile is where it was last.
        val from = stage?.let(spot::landing)?.also { last = it } ?: last
        if (from == null) {
            picture(drawn, to, alpha = t)
            return
        }
        val window = lerp(from.window, to, t)
        outline.rewind()
        outline.addRoundRect(RoundRect(window, CornerRadius(PictureCorner.toPx() * (1f - t))))
        clipPath(outline) {
            drawRect(tile, alpha = 1f - t)
            picture(drawn, lerp(from.picture, to, t))
        }
        if (play != null) {
            drawCircle(PlayDisc, PlayDiscSize.toPx() / 2f, window.center, alpha = 1f - t)
            val arrow = PlayArrowSize.toPx()
            translate(window.center.x - arrow / 2f, window.center.y - arrow / 2f) {
                with(play) { draw(Size(arrow, arrow), 1f - t, ColorFilter.tint(Color.White)) }
            }
        }
    }
}

/** What marks a video's tile, and the video on its way out of it. */
internal val PlayDisc = Color(0x99000000)
internal val PlayDiscSize = 52.dp
internal val PlayArrowSize = 32.dp

/**
 * The way of [key]'s picture between its tile and the full screen; null when there is none to show:
 * the tile is out of sight or has no picture yet. [shown] is the full picture, once it is in.
 */
internal fun PictureSpots.flight(key: String, shown: Drawn?, full: (picture: Rect, view: Size) -> Rect): PictureFlight? {
    val spot = of(key)
    if (!spot.inView()) return null
    val drawn = spot.drawn()?.let { shown ?: it } ?: return null
    return PictureFlight(spot, drawn) { view -> full(drawn.on(view), view) }
}

/**
 * Draws a picture over [into]. The painter is given the size it has where it comes from and the
 * canvas does the scaling: an animated GIF is one drawable with one size, whoever draws it.
 */
internal fun DrawScope.picture(drawn: Drawn, into: Rect, alpha: Float = 1f) = withTransform({
    translate(into.left, into.top)
    scale(into.width / drawn.at.width, into.height / drawn.at.height, Offset.Zero)
}) { with(drawn.painter) { draw(drawn.at, alpha) } }
