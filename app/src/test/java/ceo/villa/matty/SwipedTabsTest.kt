package ceo.villa.matty

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import ceo.villa.matty.ui.components.TabPages
import ceo.villa.matty.ui.components.tabReached
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The plugin's panel: a swipe across the page turns to the tab beside it (Live, Clips, Plans,
 * Boards), and a row on the page that scrolls sideways itself keeps its own swipes.
 */
class SwipedTabsTest {
    /** A frame every 16 ms, as fast as the test can take them. */
    private object Frames : MonotonicFrameClock {
        private var t = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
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
                a.goTo(3)
                glide.join()
            }
        }
        assertEquals(3, a.open)
        assertNull("and the glide leaves it alone", a.between)
    }

    @Test
    fun beforeItIsLaidOutNothingMoves() {
        val a = TabPages(1, 4)
        a.touched()
        assertEquals(0f, a.drag(300f))
        a.up(3000f)
        assertEquals(1, a.open)
    }

    // ---- rows that scroll sideways themselves ----

    @Test
    fun aRowThatMovedKeepsTheSwipe() {
        val a = pages(0)
        val rows = a.Rows(rtl = false)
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
        val rows = a.Rows(rtl = false)
        a.touched()
        assertEquals(-200f, rows.moved(-200f), 0.01f)
        assertEquals(0.2f, a.between!!, 0.0001f)
        a.up(2000f)
        assertEquals("a flick there too", 1, a.open)
    }

    @Test
    fun turningRoundThePagesGoBackBeforeTheRowDoes() {
        val a = pages(0)
        val rows = a.Rows(rtl = false)
        a.touched()
        rows.moved(-200f)
        assertEquals("only as far as they had come", 200f, rows.onPreScroll(Offset(350f, 0f), NestedScrollSource.UserInput).x, 0.01f)
        assertNull(a.between)
        assertEquals("the rest is the row's", 0f, rows.onPostScroll(Offset(150f, 0f), Offset.Zero, NestedScrollSource.UserInput).x)
        assertEquals("and so is the swipe from then on", 0f, rows.moved(-100f, took = -20f))
        assertNull(a.between)
    }

    @Test
    fun aRowsOwnGlideNeverTurnsTheTab() {
        val a = pages(0)
        val rows = a.Rows(rtl = false)
        a.touched()
        a.released()
        assertEquals(Offset.Zero, rows.onPostScroll(Offset.Zero, Offset(-400f, 0f), NestedScrollSource.SideEffect))
        assertEquals(0f, a.scroll.dispatchRawDelta(400f))
        assertNull(a.between)
        // Nor does a list that scrolls up and down.
        assertEquals(Offset.Zero, rows.onPostScroll(Offset(0f, -40f), Offset(0f, -40f), NestedScrollSource.UserInput))
        assertNull(a.between)
    }

    @Test
    fun writtenFromRightToLeftTheRowsHandOverTheOtherWay() {
        val a = pages(0)
        val rows = a.Rows(rtl = true)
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
        assertTrue("PanelPage.Tabs -> SwipedTabs(pages) { page ->" in panel)
        assertTrue("the bubble goes with the finger", "onTab = { tab = it }, between = { pages.between }" in panel)
        // Only a page that shows is there: the stream's picture and what is seen of the clips depend on it.
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val swiped = File(main, "ui/components/SwipedTabs.kt").readText()
        assertTrue("for (tab in shown) key(tab) {" in swiped)
        assertTrue("Pager(" !in swiped)
    }

    @Test
    fun clipsOnlySeenInPassingStayNew() {
        val panel = panelSource()
        assertTrue("1 -> ClipsTab(plugin, host, open = tab == 1," in panel)
        assertTrue("if (open && newest > 0) plugin.clipMaking.sawClips(newest)" in panel)
    }
}
