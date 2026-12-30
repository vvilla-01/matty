package ceo.villa.matty

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import ceo.villa.matty.ui.components.TAP_ZOOM
import ceo.villa.matty.ui.components.Zoom
import ceo.villa.matty.ui.components.ZoomBounce
import ceo.villa.matty.ui.components.around
import ceo.villa.matty.ui.components.within
import ceo.villa.matty.ui.components.zoomBetween
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A double tap zooms a full-screen picture in and out in one movement that goes a little too far and comes back. */
class PictureZoomTest {
    private val page = Size(400f, 800f)

    /** Where what lies at [point] of the page unzoomed is seen. */
    private fun Zoom.seen(point: Offset): Offset = page.center + (point - page.center) * scale + offset

    private fun assertNear(expected: Offset, actual: Offset) {
        assertEquals("$expected $actual", expected.x, actual.x, 0.05f)
        assertEquals("$expected $actual", expected.y, actual.y, 0.05f)
    }

    @Test fun aDoubleTapZoomsInOnTheSpotTapped() {
        for (at in listOf(page.center, Offset(100f, 300f), Offset(0f, 0f), Offset(399f, 799f))) {
            val zoomed = Zoom().around(at, TAP_ZOOM, page)
            assertEquals(TAP_ZOOM, zoomed.scale)
            assertNear(at, zoomed.seen(at))
        }
    }

    @Test fun halfwayOutItZoomsInOnWhatIsUnderTheFingerThen() {
        val half = Zoom(1.6f, Offset(60f, -90f))
        val at = Offset(150f, 420f)
        val under = page.center + (at - page.center - half.offset) / half.scale
        assertNear(at, half.seen(under))
        assertNear(at, half.around(at, TAP_ZOOM, page).seen(under))
    }

    @Test fun nothingBeyondThePagesEdgesIsShown() {
        assertEquals(Zoom(2f, Offset(200f, -400f)), Zoom(2f, Offset(999f, -999f)).within(page))
        assertEquals(Zoom(2f, Offset(20f, 30f)), Zoom(2f, Offset(20f, 30f)).within(page))
        assertEquals("fitting the page there is nowhere to move", Zoom(), Zoom(1f, Offset(5f, 5f)).within(page))
        assertEquals("nor smaller, in the bounce", Offset.Zero, Zoom(0.95f, Offset(5f, 5f)).within(page).offset)
    }

    @Test fun theSpotTappedStaysUnderTheFingerAllTheWay() {
        val at = Offset(90f, 610f)
        val zoomed = Zoom().around(at, TAP_ZOOM, page)
        for (t in listOf(0f, 0.1f, 0.5f, 0.9f, 1f, 1.05f, 0.99f)) {
            assertNear(at, zoomBetween(Zoom(), zoomed, t).seen(at))
            assertNear(at, zoomBetween(zoomed, Zoom(), t).seen(at))
        }
        assertEquals(Zoom(), zoomBetween(Zoom(), zoomed, 0f))
    }

    @Test fun theBounceIsTheSameInAsOut() {
        val zoomed = Zoom().around(page.center, TAP_ZOOM, page)
        val over = zoomBetween(Zoom(), zoomed, 1.05f).scale / TAP_ZOOM
        val under = zoomBetween(zoomed, Zoom(), 1.05f).scale
        assertTrue("$over", over > 1.02f && over < 1.08f)
        assertEquals("as much smaller as it was larger", 1f / over, under, 0.001f)
    }

    /** Not stiff, not wobbly: past the end once by a few hundredths, and still within half a second. */
    @Test fun itIsASubtleBounceAndOverQuickly() {
        val spring = ZoomBounce.vectorize(object : TwoWayConverter<Float, AnimationVector1D> by Float.VectorConverter {})
        fun at(ms: Long) = spring.getValueFromNanos(ms * 1_000_000, AnimationVector1D(0f), AnimationVector1D(1f), AnimationVector1D(0f)).value
        val most = (0L..1000L step 4).maxOf(::at)
        assertTrue("$most", most > 1.02f && most < 1.07f)
        assertTrue("there in a quarter of a second", (0L..250L step 4).any { at(it) >= 1f })
        assertTrue("and at rest within half of one", (460L..1000L step 4).all { kotlin.math.abs(at(it) - 1f) < 0.005f })
    }

    @Test fun movedAsideWithoutZoomingItGoesStraight() {
        assertEquals(Zoom(2f, Offset(50f, 0f)), zoomBetween(Zoom(2f), Zoom(2f, Offset(100f, 0f)), 0.5f))
    }

    // ---- put together

    private val viewer = File("src/main/java/ceo/villa/matty/ui/components/MediaViewer.kt").readText()

    @Test fun aPageOnItsWayOutCanBeSwipedOnAndOneOnItsWayInCannot() {
        // Not by the size it has at the moment: the bounce goes through 1 more than once.
        assertTrue(viewer.contains("val near: Boolean get() = (goal ?: zoom).scale > 1f"))
        assertTrue(viewer.contains("if (pinched || view.near) {"))
        assertTrue("it ends where it was going, to the digit", viewer.contains("zoom = goal ?: to\n            goal = null"))
        assertTrue("turned away from, it fits the page again at once", viewer.contains("if (!onScreen) view.lay(Zoom())"))
    }

    @Test fun aTapAloneNeverEndsTheMovement() {
        assertTrue(viewer.contains("if (pinched && view.zoom.scale < 1.1f) view.lay(Zoom())"))
        assertFalse(viewer.contains("                    if (view.zoom.scale < 1.1f)"))
    }
}
