package ceo.villa.matty

import androidx.compose.foundation.MutatePriority
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import ceo.villa.matty.ui.components.TabPages
import ceo.villa.matty.ui.components.startsBack
import ceo.villa.matty.ui.components.tabReached
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The plugin's panel: a swipe across the page turns to the one beside it, and a row on the page
 * that scrolls sideways itself keeps its own swipes. Which pages there are: [PanelPagesTest].
 */
class SwipedTabsTest {
    /** A frame every 16 ms, as fast as the test can take them. */
    private object Frames : MonotonicFrameClock {
        private var t = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            yield() // As between two frames on a phone: others get their turn.
            t += 16_000_000L
            return onFrame(t)
        }
    }

    private val flick = 800f

    /** Four pages of 1000 pixels, open at [tab]. */
    private fun pages(tab: Int) = TabPages(tab, 4).apply { width = 1000f }

    /** One finger's swipe on the page: down, its moves (toward the next tab when positive), and up at [velocity]. */
    private fun TabPages.swipe(vararg moves: Float, velocity: Float = 0f) = runBlocking(Frames) {
        withContext(Frames) {
            touched()
            for (px in moves) drag(px)
            released()
            letGo(velocity, flick)
        }
    }

    /** What is under the finger scrolls sideways itself: [took] of [dx], and the rest is offered to the pages. Returns what they took. */
    private fun TabPages.Rows.moved(dx: Float, took: Float = 0f): Float {
        val first = onPreScroll(Offset(dx, 0f), NestedScrollSource.UserInput).x
        return first + onPostScroll(Offset(took, 0f), Offset(dx - first - took, 0f), NestedScrollSource.UserInput).x
    }

    private fun TabPages.up(velocity: Float = 0f) = runBlocking(Frames) { withContext(Frames) { released(); letGo(velocity, flick) } }

    // ---- the pages under a finger ----

    @Test
    fun pastHalfwayItIsTheNextTabAndShortOfItTheSameOne() {
        val a = pages(0)
        a.swipe(300f, 100f)
        assertEquals(0, a.open)
        assertNull("at rest", a.between)
        val b = pages(0)
        b.swipe(300f, 300f)
        assertEquals(1, b.open)
        assertNull(b.between)
        val c = pages(2)
        c.swipe(-600f)
        assertEquals("the other way too", 1, c.open)
    }

    @Test
    fun aQuickFlickIsEnough() {
        val a = pages(1)
        a.swipe(60f, velocity = 1500f)
        assertEquals(2, a.open)
        val b = pages(1)
        b.swipe(-60f, velocity = -1500f)
        assertEquals(0, b.open)
        val c = pages(1)
        c.swipe(700f, velocity = -1500f)
        assertEquals("flicked back again", 1, c.open)
        assertEquals("slower than a flick goes by the place", 1, tabReached(1.4f, 700f, flick))
    }

    @Test
    fun oneSwipeIsOneTabAndTheEndsAreEnds() {
        val a = pages(0)
        a.swipe(5000f, velocity = 9000f)
        assertEquals(1, a.open)
        val first = pages(0)
        first.touched()
        assertEquals("nothing before the first", 0f, first.drag(-200f))
        assertNull(first.between)
        val last = pages(3)
        last.swipe(200f, velocity = 3000f)
        assertEquals("nor after the last", 3, last.open)
    }

    @Test
    fun theTabIsStillTheOldOneUntilThePagesRest() {
        val a = pages(0)
        a.touched()
        a.drag(800f)
        assertEquals(0, a.open)
        assertEquals(0.8f, a.between!!, 0.0001f)
        assertEquals("both show", 0..1, a.shown)
        a.up()
        assertEquals(1, a.open)
        assertEquals("the old one is gone", 1..1, a.shown)
    }

    @Test
    fun aSecondFlickWhileTheFirstGlidesGoesOnFromThere() {
        val a = pages(0)
        a.touched()
        a.drag(700f)
        // The finger is down again before the first page came to rest: from the nearer page.
        a.swipe(200f, velocity = 2000f)
        assertEquals(1, a.open)
        val b = pages(0)
        b.touched()
        b.drag(900f)
        b.swipe(200f, velocity = 2000f)
        assertEquals(2, b.open)
    }

    @Test
    fun aTabChosenMeanwhileWins() {
        val a = pages(0)
        runBlocking(Frames) {
            withContext(Frames) {
                a.touched()
                a.drag(700f)
                a.released()
                val glide = launch { a.letGo(0f, flick) }
                repeat(5) { yield() }
                assertTrue("it is on its way: ${a.at}", a.at > 0.7f && a.at < 1f)
                a.goTo(3)
                glide.join()
            }
        }
        assertEquals(3, a.open)
        assertNull("and the glide leaves it alone", a.between)
    }

    @Test
    fun pagesThatComeOrGoLeaveASwipeItsWayUnlessItsOwnMove() {
        val a = pages(1)
        a.touched()
        a.drag(400f)
        a.lay(count = 6, open = 1)
        assertEquals("more after it: nothing moves", 1.4f, a.between!!, 0.0001f)
        a.lay(count = 6, open = 2)
        assertNull("the open one stands elsewhere now", a.between)
        assertEquals(2, a.open)
        a.drag(400f)
        a.lay(count = 3, open = 2)
        assertNull("the one it was going to is gone", a.between)
        assertEquals(0f, a.drag(400f))
    }

    @Test
    fun aPageKnowsWhetherItWasSwipedTo() {
        val a = pages(1)
        a.swipe(600f)
        assertTrue(a.swipedTo)
        a.swipe(100f)
        assertTrue("let go before it turned: still", a.swipedTo)
        a.lay(count = 5, open = 4)
        assertTrue("it only stands elsewhere", a.swipedTo)
        a.goTo(1)
        assertFalse(a.swipedTo)
        a.swipe(100f)
        assertFalse(a.swipedTo)
    }

    @Test
    fun beforeItIsLaidOutNothingMoves() {
        val a = TabPages(1, 4)
        a.touched()
        assertEquals(0f, a.drag(300f))
        a.up(3000f)
        assertEquals(1, a.open)
    }

    @Test
    fun aSwipeFromTheEdgeIsAndroidsBackAndMovesNothing() {
        // 24 dp on both sides of a phone with gestures, nothing on one with buttons.
        assertTrue(startsBack(0f, 1080, 63, 63))
        assertTrue(startsBack(62f, 1080, 63, 63))
        assertFalse(startsBack(63f, 1080, 63, 63))
        assertFalse(startsBack(1016f, 1080, 63, 63))
        assertTrue(startsBack(1017f, 1080, 63, 63))
        assertFalse(startsBack(0f, 1080, 0, 0))
        assertFalse(startsBack(1079f, 1080, 0, 0))

        val a = pages(1)
        a.touched(forBack = true)
        assertEquals(0f, a.drag(-300f))
        assertEquals("nor by a row under it", 0f, a.Rows(rtl = false, flick).moved(300f))
        assertNull(a.between)
        a.touched(forBack = true)
        // Nothing left over of it either: that would stretch the page, as at the end of a list.
        runBlocking(Frames) { a.scroll.scroll(MutatePriority.UserInput) { assertEquals(-300f, scrollBy(-300f)) } }
        assertNull(a.between)
        assertEquals(0f, a.up(-3000f))
        assertEquals(1, a.open)
        a.swipe(-600f)
        assertEquals("the next finger moves them again", 0, a.open)

        // On pages still on their way it lets them come to rest, at the nearer one.
        val b = pages(1)
        b.touched()
        b.drag(300f)
        b.touched(forBack = true)
        b.up(3000f)
        assertEquals(1, b.open)
        assertNull(b.between)
    }

    // ---- rows that scroll sideways themselves ----

    @Test
    fun aRowThatMovedKeepsTheSwipe() {
        val a = pages(0)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        assertEquals("the row takes it all", 0f, rows.moved(-200f, took = -200f))
        assertEquals("it came to its end: the tab stays", 0f, rows.moved(-200f, took = -50f))
        assertEquals(0f, rows.moved(-300f))
        assertNull(a.between)
        assertEquals("the speed is left for the row's own bounce", 2000f, a.up(2000f))
        assertEquals(0, a.open)
    }

    @Test
    fun aRowWithNothingMoreToShowLetsTheTabTurn() {
        val a = pages(0)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        assertEquals(-200f, rows.moved(-200f), 0.01f)
        assertEquals(0.2f, a.between!!, 0.0001f)
        a.up(2000f)
        assertEquals("a flick there too", 1, a.open)
    }

    @Test
    fun turningRoundThePagesGoBackBeforeTheRowDoes() {
        val a = pages(0)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        rows.moved(-200f)
        assertEquals("only as far as they had come", 200f, rows.onPreScroll(Offset(350f, 0f), NestedScrollSource.UserInput).x, 0.01f)
        assertNull(a.between)
        assertEquals("the rest is the row's", 0f, rows.onPostScroll(Offset(150f, 0f), Offset.Zero, NestedScrollSource.UserInput).x)
        assertEquals("and so is the swipe from then on", 0f, rows.moved(-100f, took = -20f))
        assertNull(a.between)
    }

    @Test
    fun aFlickBackBegunOnARowIsThePagesAndNotTheRows() {
        val a = pages(0)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        rows.moved(-800f)
        a.released()
        assertEquals("the last move, heard of just after the finger left", 100f, rows.moved(100f), 0.01f)
        // To the right, back to where it came from: the row could go that way too.
        assertEquals("all of it", 2000f, runBlocking(Frames) { rows.onPreFling(Velocity(2000f, 0f)) }.x, 0f)
        assertEquals("though it was past halfway", 0, a.open)
        assertNull(a.between)
        a.touched()
        rows.moved(-200f, took = -200f)
        a.released()
        assertEquals("with the pages at rest it is the row's", Velocity.Zero, runBlocking(Frames) { rows.onPreFling(Velocity(-2000f, 0f)) })
    }

    @Test
    fun aRowThatGoesUnderTheFingerTakesTheSwipeWithIt() {
        // Compose hands the finger to the pages then, with all of the way it has come so far.
        val a = pages(0)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        rows.moved(-300f)
        runBlocking(Frames) { a.scroll.scroll(MutatePriority.UserInput) { scrollBy(300f) } }
        assertEquals("not twice", 0.3f, a.between!!, 0.0001f)
        a.up()
        assertEquals(0, a.open)
        a.touched()
        runBlocking(Frames) { a.scroll.scroll(MutatePriority.UserInput) { scrollBy(300f) } }
        assertEquals("the next finger moves them again", 0.3f, a.between!!, 0.0001f)
    }

    @Test
    fun aRowsOwnGlideNeverTurnsTheTab() {
        val a = pages(0)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        a.released()
        assertEquals(Offset.Zero, rows.onPostScroll(Offset.Zero, Offset(-400f, 0f), NestedScrollSource.SideEffect))
        assertEquals(0f, a.scroll.dispatchRawDelta(400f))
        assertNull(a.between)
        // Brought into view, or scrolled by TalkBack or a key: that comes as UserInput, without a finger.
        assertEquals(0f, rows.moved(-400f))
        assertNull(a.between)
        // Nor does a list that scrolls up and down.
        a.touched()
        assertEquals(Offset.Zero, rows.onPostScroll(Offset(0f, -40f), Offset(0f, -40f), NestedScrollSource.UserInput))
        assertNull(a.between)
    }

    @Test
    fun aRowThatMovesByItselfUnderASwipeIsNotTheFingers() {
        // The boards' chips bring the chosen one into view as the page comes in under the finger.
        val a = pages(2)
        val rows = a.Rows(rtl = false, flick)
        a.touched()
        runBlocking(Frames) {
            a.scroll.scroll(MutatePriority.UserInput) {
                scrollBy(200f)
                assertEquals(0f, rows.moved(48f))
                assertEquals(0f, rows.moved(-80f, took = -80f))
            }
        }
        assertEquals("the pages stay under the finger", 2.2f, a.between!!, 0.0001f)
        a.up(2000f)
        assertEquals("and the flick counts", 3, a.open)
    }

    @Test
    fun writtenFromRightToLeftTheRowsHandOverTheOtherWay() {
        val a = pages(0)
        val rows = a.Rows(rtl = true, flick)
        a.touched()
        assertEquals(200f, rows.moved(200f), 0.01f)
        assertEquals(0.2f, a.between!!, 0.0001f)
        assertEquals(-200f, rows.onPreScroll(Offset(-300f, 0f), NestedScrollSource.UserInput).x, 0.01f)
        assertNull(a.between)
    }

    // ---- where it is used ----

    @Test
    fun thePanelsTabsAreTurnedByASwipeAndByTheirButtons() {
        val panel = panelSource()
        assertTrue("var tab by pages" in panel)
        assertTrue("PanelPage.Tabs -> SwipedTabs(pages.strip, id = pages::idOf, over = {" in panel)
        assertTrue("the bubble goes with the finger", "onTab = { tab = it }, between = { pages.between }" in panel)
        // Only a page that shows is there: the stream's picture and what is seen of the clips depend on it.
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val swiped = File(main, "ui/components/SwipedTabs.kt").readText()
        assertTrue("for (tab in shown) key(id(tab)) {" in swiped)
        assertTrue("Pager(" !in swiped)
    }

    @Test
    fun clipsOnlySeenInPassingStayNew() {
        val panel = panelSource()
        assertTrue("1 -> ClipsTab(plugin, host, open = tab == 1," in panel)
        assertTrue("if (open && newest > 0) plugin.clipMaking.sawClips(newest)" in panel)
        // And what the dot is about is in view when the tab comes back, however it was left.
        assertTrue("if (news) { yoursAlone = false; topVoted = false; place.requestScrollToItem(0) }" in panel)
    }
}
