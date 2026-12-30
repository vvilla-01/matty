package ceo.villa.matty.ui.components

import androidx.compose.animation.core.spring
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.lerp
import kotlin.math.pow

/** How far a double tap zooms a full-screen picture in, and the most a pinch does. */
internal const val TAP_ZOOM = 2.5f
internal const val MOST_ZOOM = 6f

/** A double tap's way between two [Zoom]s: quick, a little past the end, and back to it. */
internal val ZoomBounce = spring(dampingRatio = 0.7f, stiffness = 300f, visibilityThreshold = 0.0005f)

/** How a picture lies on its page: [scale] times as large as it fits there, round the page's middle, then moved by [offset]. */
internal data class Zoom(val scale: Float = 1f, val offset: Offset = Offset.Zero)

/** Moved by no more than what the zoomed page has past the edges of the [page]. */
internal fun Zoom.within(page: Size): Zoom {
    val x = (scale - 1f).coerceAtLeast(0f) * page.width / 2f
    val y = (scale - 1f).coerceAtLeast(0f) * page.height / 2f
    return Zoom(scale, Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y)))
}

/** Zoomed to [scale] instead, what lies under [at] staying where it is as far as the [page]'s edges allow. */
internal fun Zoom.around(at: Offset, scale: Float, page: Size): Zoom {
    val spot = at - page.center
    return Zoom(scale, spot - (spot - offset) * (scale / this.scale)).within(page)
}

/**
 * How the picture lies [t] of the way from one to the other. [t] may go past 1, as a bounce does: the
 * picture is then a little larger (or smaller) than where it ends. The size changes by the same factor
 * in the same time, so in and out look alike, and the spot that both have in one place never leaves it.
 */
internal fun zoomBetween(from: Zoom, to: Zoom, t: Float): Zoom {
    if (from.scale == to.scale) return Zoom(to.scale, lerp(from.offset, to.offset, t))
    val scale = from.scale * (to.scale / from.scale).pow(t)
    return Zoom(scale, lerp(from.offset, to.offset, (scale - from.scale) / (to.scale - from.scale)))
}
