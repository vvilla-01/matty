package ceo.villa.matty

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntSize
import ceo.villa.matty.ui.OpenPage
import ceo.villa.matty.ui.PageButton
import ceo.villa.matty.ui.PageButtons
import ceo.villa.matty.ui.PageWay
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.buttonBetween
import ceo.villa.matty.ui.coverAlpha
import ceo.villa.matty.ui.edgeAlpha
import ceo.villa.matty.ui.pageShows
import ceo.villa.matty.ui.pageWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The plugin's screen opens out of its button in the conversation's header, and closes back into it. */
class PageFromButtonTest {
    private val button = Rect(700f, 100f, 800f, 200f)
    private val upright = Size(1000f, 2000f)

    private fun assertRect(expected: Rect, actual: Rect) {
        for ((e, a) in listOf(expected.left to actual.left, expected.top to actual.top, expected.right to actual.right, expected.bottom to actual.bottom)) assertEquals("$expected $actual", e, a, 0.05f)
    }

    private fun RoundRect.rect() = Rect(left, top, right, bottom)

    // ---- the window ----

    @Test fun theWindowGoesFromTheButtonToTheWholeScreen() {
        assertRect(button, pageWindow(button, upright, 0f).window)
        assertRect(Rect(350f, 50f, 900f, 1100f), pageWindow(button, upright, 0.5f).window)
        assertRect(Rect(Offset.Zero, upright), pageWindow(button, upright, 1f).window)
        // Whole again, the page lies as if nothing had been done to it.
        val open = pageWindow(button, upright, 1f)
        assertEquals(1f, open.scale, 0f)
        assertEquals(Offset.Zero, open.at)
        assertRect(Rect(Offset.Zero, upright), open.cut.rect())
        assertEquals(0f, open.cut.topLeftCornerRadius.x, 0f)
    }

    /** In a phone held upright and sideways, on a tablet, and with a button at the other side (a language written from right to left). */
    @Test fun thePageAlwaysFillsItsWindow() {
        for (page in listOf(upright, Size(2000f, 1000f), Size(2560f, 1600f), Size(1000f, 1000f))) for (from in listOf(button, Rect(20f, 30f, 164f, 174f))) for (step in 0..20) {
            val w = pageWindow(from, page, step / 20f)
            val shown = Rect(w.at, page * w.scale)
            assertTrue("$page $step: $shown ${w.window}", shown.left <= w.window.left + 0.05f && shown.right >= w.window.right - 0.05f && shown.bottom >= w.window.bottom - 0.05f)
            assertEquals("from its top", w.window.top, shown.top, 0.05f)
            assertEquals("the same is cut off at either side", w.window.left - shown.left, shown.right - w.window.right, 0.1f)
            // What is cut out of the page is, once it is made smaller and moved, the window.
            assertRect(w.window, Rect(w.cut.rect().topLeft * w.scale + w.at, w.cut.rect().size * w.scale))
        }
    }

    @Test fun theWindowIsAsRoundAsTheButtonAndSquareWhenItFillsTheScreen() {
        fun round(t: Float) = pageWindow(button, upright, t).let { it.cut.topLeftCornerRadius.x * it.scale }
        assertEquals("a circle", 50f, round(0f), 0.01f)
        assertTrue("still round halfway", round(0.5f) > 40f)
        assertEquals(0f, round(1f), 0f)
    }

    @Test fun itComesUpOverTheButtonInTheButtonsColour() {
        assertEquals("the button itself is seen until it opens", 0f, coverAlpha(0f), 0f)
        assertEquals("then a window nothing shows through", 1f, coverAlpha(0.05f), 0.001f)
        assertEquals("and then the page, whole", 0f, coverAlpha(0.45f), 0.001f)
        assertEquals("the window's edge comes up with it", 0f, edgeAlpha(0f), 0f)
        assertEquals(1f, edgeAlpha(0.5f), 0f)
        assertEquals("and isn't left round the screen", 0f, edgeAlpha(1f), 0f)
    }

    /** A stream is shown through a hole in the page. It would show through a window that isn't solid as well, whatever colour lies over the page. */
    @Test fun thePageIsOnlyThereWhileTheWindowIsSolid() {
        assertFalse(pageShows(0f))
        assertTrue(pageShows(1f))
        val steps = (0..1000).map { it / 1000f }
        for (t in steps) if (pageShows(t)) assertTrue("$t", t >= 0.05f)
        // It is there from the moment the colour begins to go.
        for (t in steps) if (t > 0.05f && coverAlpha(t) < 0.999f) assertTrue("$t", pageShows(t))
    }

    // ---- which page, and which way ----

    private val out = PageButton()
    private val panel = OpenPage(Route.Plugin("p"), out)
    private val settings = OpenPage(Route.Settings, null)

    @Test fun onlyThePageOpenedWithTheButtonComesOutOfIt() {
        val buttons = PageButtons()
        val pressed = Route.Plugin("p")
        assertNull(buttons.with(pressed).button)
        buttons.opened(pressed, buttons.of("p"))
        assertSame(buttons.of("p"), buttons.with(pressed).button)
        // The same page opened by a link or the small player afterwards is another entry on the stack.
        val linked = Route.Plugin("p")
        assertEquals(pressed, linked)
        assertNull(buttons.with(linked).button)
        assertNull(buttons.with(Route.Settings).button)
        assertFalse("each module has its own", buttons.of("p") === buttons.of("q"))
        buttons.opened(linked, buttons.of("q"))
        assertNull(buttons.with(pressed).button)
    }

    @Test fun pressedAgainWhileItClosesItIsTheSamePage() {
        assertEquals(panel, OpenPage(Route.Plugin("p"), out))
        assertNotEquals("but not one that slides away", panel, OpenPage(Route.Plugin("p"), null))
    }

    @Test fun theButtonIsAtOneEndOnlyWithNoOtherPageAtTheOther() {
        assertSame(out, buttonBetween(null, panel))
        assertSame(out, buttonBetween(panel, null))
        for ((from, to) in listOf(panel to settings, settings to panel, null to settings, settings to null, null to null)) assertNull(buttonBetween(from, to))
    }

    @Test fun aPageKeepsItsWayOnceOthersGoOnWithoutIt() {
        val way = PageWay(panel)
        assertTrue(way.leadsToButton(null, panel))
        assertFalse("another over it: it stays whole", way.leadsToButton(panel, settings))
        assertFalse("both closed at once: it doesn't shrink beneath the other", way.leadsToButton(settings, null))
        assertFalse(way.leadsToButton(settings, panel))
        assertTrue(way.leadsToButton(panel, null))
        assertTrue("another opened meanwhile: it goes on shrinking", way.leadsToButton(null, settings))
    }

    /** Android makes the activity again under the running app (another language), and with it everything that draws. */
    @Test fun thePageIsStillTheButtonsInTheNextActivity() {
        val buttons = PageButtons()
        val pressed = Route.Plugin("p")
        buttons.of("p").at = screen
        buttons.opened(pressed, buttons.of("p"))
        val before = buttons.with(pressed)
        val after = buttons.left().with(pressed)
        // Compose finds what a page saved (its open tab, say) by this number.
        assertEquals(before.hashCode(), after.hashCode())
        assertEquals(before, after)
        assertNull("the last activity's screen isn't held", after.button!!.at)
    }

    // ---- where the button is ----

    /** What is laid out at [at] in [within], and seen no further than [within] reaches. */
    private class Placed(private val at: Rect, private val within: Placed? = null) : LayoutCoordinates {
        override var isAttached = true
        override val size get() = IntSize(at.width.toInt(), at.height.toInt())
        override val providedAlignmentLines = emptySet<AlignmentLine>()
        override val parentLayoutCoordinates get() = within
        override val parentCoordinates get() = within
        private val whole: Rect get() = at.translate(within?.whole?.topLeft ?: Offset.Zero)
        override fun localBoundingBoxOf(sourceCoordinates: LayoutCoordinates, clipBounds: Boolean): Rect {
            val source = sourceCoordinates as Placed
            val seen = source.whole.let { r -> if (!clipBounds) r else r.intersect(source.within!!.whole).takeIf { it.width > 0f && it.height > 0f } ?: return Rect.Zero }
            return seen.translate(-whole.topLeft)
        }
        override fun localPositionOf(sourceCoordinates: LayoutCoordinates, relativeToSource: Offset) = error("not asked")
        override fun localToRoot(relativeToLocal: Offset) = error("not asked")
        override fun localToWindow(relativeToLocal: Offset) = error("not asked")
        override fun windowToLocal(relativeToWindow: Offset) = error("not asked")
        override fun get(alignmentLine: AlignmentLine) = AlignmentLine.Unspecified
    }

    private val screen = Placed(Rect(Offset.Zero, upright))

    @Test fun thePageGoesBackToWhereTheButtonIsNow() {
        // The pages lie lower than the screen's edge while a share's banner is up.
        val stage = Placed(Rect(0f, 40f, 1000f, 2000f), screen)
        val b = PageButton()
        assertNull("never seen", b.on(stage))
        b.at = Placed(Rect(700f, 140f, 800f, 240f), screen)
        assertRect(button, b.on(stage)!!)
        b.at = Placed(Rect(600f, 140f, 700f, 240f), screen)
        assertRect(Rect(600f, 100f, 700f, 200f), b.on(stage)!!)
    }

    @Test fun aButtonOutOfSightIsWhereItWasLast() {
        val b = PageButton()
        b.at = Placed(button, screen)
        assertRect(button, b.on(screen)!!)
        // Half behind the edge it is still there, all of it.
        b.at = Placed(button.translate(250f, 0f), screen)
        assertRect(button.translate(250f, 0f), b.on(screen)!!)
        // The conversation was slid away, then its header went altogether.
        b.at = Placed(button.translate(1000f, 0f), screen)
        assertRect(button.translate(250f, 0f), b.on(screen)!!)
        b.at = Placed(button, screen).apply { isAttached = false }
        assertRect(button.translate(250f, 0f), b.on(screen)!!)
        // A share's banner makes the pages shorter, and changes nothing about where it was in them.
        assertRect(button.translate(250f, 0f), b.on(Placed(Rect(0f, 64f, 1000f, 2000f)))!!)
        // What was true of the phone held upright says nothing once it is turned.
        assertNull(b.on(Placed(Rect(0f, 0f, 2000f, 1000f))))
    }

    @Test fun aButtonInAnotherWindowIsNoPlaceToGoTo() {
        val b = PageButton()
        b.at = Placed(button, Placed(Rect(Offset.Zero, upright)))
        assertNull(b.on(screen))
    }

    // ---- put together ----

    private fun source(name: String) = File("src/main/java/ceo/villa/matty/$name").readText()

    @Test fun theHeadersButtonOpensItsPageOutOfItself() {
        val header = source("ui/chat/ChatScreen.kt").substringAfter("private fun ChatHeader(").substringBefore("\n}\n")
        assertTrue(header.contains("val button = nav.pageButtons.of(p.id)"))
        assertTrue(header.contains("Modifier.onPlaced { button.at = it }"))
        assertTrue(header.contains("nav.pushFrom(button, Route.Plugin(p.id))"))
        // A second tap while it opens is not another opening: the page on the stack is still the first one.
        assertTrue(source("ui/Navigator.kt").contains("fun pushFrom(button: PageButton, r: Route) { push(r); if (top === r) pageButtons.opened(r, button) }"))
    }

    @Test fun aPageOutOfItsButtonDoesItsOwnMoving() {
        val root = source("ui/MattyRoot.kt")
        assertTrue(root.contains("if (buttonBetween(initialState, targetState) != null) EnterTransition.None togetherWith ExitTransition.None using null\n"))
        assertTrue("every other page as before", root.contains("else (fadeIn() + slideInHorizontally { it / 3 }) togetherWith (fadeOut() + slideOutHorizontally { it / 3 })\n"))
        assertTrue(root.contains("if (page != null) PageFromButton(pages, page, again = { page.button?.let { nav.pushFrom(it, page.route) } }) {"))
        val page = source("ui/PageFromButton.kt")
        assertTrue(page.contains("val toButton = remember { PageWay(page) }.leadsToButton(pages.segment.initialState, pages.segment.targetState)\n"))
        assertTrue("nothing of its own for any other page", page.contains("{ if (it == EnterExitState.Visible || !toButton) 1f else 0f }"))
    }

    /** What looks like the button has the page beneath it still, made small: a tap there started the stream that lay in that place. */
    @Test fun aPageGoingBackIntoItsButtonTakesNoTouches() {
        val page = source("ui/PageFromButton.kt")
        assertTrue(page.contains("val leaving = toButton && transition.targetState != EnterExitState.Visible\n"))
        assertTrue(page.contains(".then(if (leaving) Modifier.leaving(::touched) else Modifier)"))
        val leaving = page.substringAfter("private fun Modifier.leaving(").substringBefore("\n}\n")
        assertTrue("before anything in the page gets them", leaving.contains("awaitPointerEvent(PointerEventPass.Initial)") && leaving.contains("it.consume()"))
        // On the button itself it opens the page again, but not over another one that was opened since.
        assertTrue(page.contains("if (pages.targetState == null && place()?.contains(on) == true) again()"))
    }
}
