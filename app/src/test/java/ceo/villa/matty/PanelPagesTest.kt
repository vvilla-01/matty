package ceo.villa.matty

import androidx.compose.runtime.MonotonicFrameClock
import ceo.villa.matty.plugins.villanet.BOARDS
import ceo.villa.matty.plugins.villanet.BoardTab
import ceo.villa.matty.plugins.villanet.BoardTab.Achievements
import ceo.villa.matty.plugins.villanet.BoardTab.Chat
import ceo.villa.matty.plugins.villanet.BoardTab.Clippers
import ceo.villa.matty.plugins.villanet.BoardTab.Snoopers
import ceo.villa.matty.plugins.villanet.BoardTab.Streamers
import ceo.villa.matty.plugins.villanet.BoardTab.You
import ceo.villa.matty.plugins.villanet.PanelPages
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnClipsInfo
import ceo.villa.matty.plugins.villanet.VnLevelsRef
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.boardsNow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The panel's pages in one line: Live, Clips, Plans, then every board. A swipe goes on from Plans
 * through the boards, and back past the first of them to Plans; the header has one tab for them all.
 */
class PanelPagesTest {
    private object Frames : MonotonicFrameClock {
        private var t = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            yield()
            t += 16_000_000L
            return onFrame(t)
        }
    }

    private val all = BoardTab.entries.toList()

    /** The board last looked at, as the device has it noted. */
    private var noted: BoardTab? = null

    private fun pages(tab: Int, boards: List<BoardTab> = all) =
        PanelPages(tab, boards) { there -> noted?.takeIf { it in there } ?: there.first() }.apply { strip.width = 1000f }

    /** A flick to the next page ([by] 1) or the one before (-1). */
    private fun PanelPages.flick(by: Int) = runBlocking(Frames) {
        withContext(Frames) {
            strip.touched(); strip.drag(by * 200f); strip.released()
            strip.letGo(by * 3000f, 800f)
        }
    }

    private fun PanelPages.where(): Any = board ?: tab

    // ---- one line of pages ----

    @Test
    fun swipingOnGoesFromPlansThroughEveryBoardAndBackAgain() {
        val p = pages(0)
        val way = mutableListOf(p.where())
        repeat(9) { p.flick(1); way += p.where() }
        assertEquals(listOf(0, 1, 2, Streamers, Snoopers, Clippers, Chat, Achievements, You, You), way)
        assertEquals("the header stays on Boards", BOARDS, p.tab)
        way.clear()
        repeat(9) { p.flick(-1); way += p.where() }
        assertEquals("past Streamers comes Plans, then Clips", listOf(Achievements, Chat, Clippers, Snoopers, Streamers, 2, 1, 0, 0), way)
    }

    @Test
    fun aSwipeFromPlansComesToTheFirstBoardWhicheverWasLookedAtLast() {
        noted = Chat
        val p = pages(2)
        p.flick(1)
        assertEquals(Streamers, p.board)
        p.flick(-1)
        assertEquals("and one back is Plans again", 2, p.tab)
    }

    @Test
    fun theHeadersButtonOpensTheBoardLastLookedAt() {
        noted = Chat
        val p = pages(0)
        var tab by p
        tab = BOARDS
        assertEquals(Chat, p.board)
        assertEquals(BOARDS, tab)
        p.flick(-1)
        assertEquals("the one before it, not Plans", Clippers, p.board)
        tab = 1
        assertEquals(1, p.tab)
        assertNull(p.board)
        assertEquals("opened there from the start", Chat, pages(BOARDS).board)
        assertEquals(Chat, pages(BOARDS).byButton())
    }

    @Test
    fun aChipOpensItsBoardAtOnce() {
        val p = pages(BOARDS)
        p.goTo(Achievements)
        assertEquals(Achievements, p.board)
        assertNull(p.between)
        val few = pages(BOARDS, listOf(Streamers, Snoopers))
        few.goTo(Chat)
        assertEquals("one that isn't there", Streamers, few.board)
    }

    // ---- while a swipe is on its way ----

    @Test
    fun theHeadersBubbleRestsOnBoardsWhileTheBoardsMove() {
        val p = pages(2)
        p.strip.touched(); p.strip.drag(400f)
        assertEquals("from Plans to Boards it goes with the finger", 2.4f, p.between!!, 0.001f)
        assertEquals("the first board's chip is lit as it comes in", Streamers, p.nearest)
        assertTrue(p.boardsShow)
        val b = pages(BOARDS)
        b.strip.touched(); b.strip.drag(400f)
        assertEquals(3f, b.between!!, 0f)
        assertEquals(Streamers, b.nearest)
        assertEquals("open is still the one it began on", Streamers, b.board)
        b.strip.drag(200f)
        assertEquals("past halfway the next chip lights up", Snoopers, b.nearest)
        assertFalse(pages(2).boardsShow)
    }

    // ---- boards that come and go ----

    @Test
    fun untilTheBoardsAreReadOnePageStandsForThem() {
        noted = Clippers
        val p = pages(2, emptyList())
        p.flick(1)
        assertEquals(BOARDS, p.tab)
        assertNull(p.board)
        p.flick(1)
        assertEquals("nothing after it", BOARDS, p.strip.open)
        p.have(all)
        assertEquals("swiped to from Plans: the first", Streamers, p.board)

        val b = pages(0, emptyList())
        var tab by b
        tab = BOARDS
        b.have(all)
        assertEquals("by its button: the one last looked at", Clippers, b.board)
        assertEquals(BOARDS, tab)
        val c = pages(1, emptyList())
        c.have(all)
        assertEquals("on another tab nothing moves", 1, c.strip.open)
        assertEquals(9, c.strip.count)
    }

    @Test
    fun readInTheMiddleOfASwipeTheBoardsDontMoveThePages() {
        noted = You
        val p = pages(BOARDS, emptyList())
        p.strip.touched(); p.strip.drag(-300f)
        p.have(all)
        assertEquals("on the way back to Plans", 2.7f, p.between!!, 0.001f)
        assertEquals(Streamers, p.board)
        val q = pages(2, emptyList())
        q.strip.touched(); q.strip.drag(300f)
        q.have(all)
        assertEquals(2.3f, q.between!!, 0.001f)
    }

    @Test
    fun theOpenBoardStaysOpenWhenOthersComeAndGo() {
        val p = pages(BOARDS, listOf(Streamers, Clippers, Chat))
        p.goTo(Chat)
        assertEquals(5, p.strip.open)
        p.have(all)
        assertEquals(Chat, p.board)
        assertEquals(6, p.strip.open)
        assertEquals("known by its name, wherever it stands", "Chat", p.idOf(6))
        assertEquals(2, p.idOf(2))
        noted = Snoopers
        p.have(all - Chat)
        assertEquals("switched off: the one Boards opens", Snoopers, p.board)
        p.have(emptyList())
        assertEquals("gone, they are waited for again", BOARDS, p.strip.open)
        assertEquals(BOARDS, p.idOf(BOARDS))
        p.have(all)
        assertEquals("and the same one is back", Snoopers, p.board)
    }

    @Test
    fun aSwipeToABoardThatGoesEndsWhereItBegan() {
        val p = pages(BOARDS, listOf(Streamers, Snoopers))
        p.strip.touched(); p.strip.drag(600f)
        p.have(listOf(Streamers))
        assertNull(p.between)
        assertEquals(Streamers, p.board)
        assertEquals(0f, p.strip.drag(300f))
    }

    @Test
    fun whichBoardsThereAreIsKnownOnceBothAreRead() {
        val linked = VnAccess(access = "linked", version = "4.13.0")
        assertEquals(emptyList<BoardTab>(), boardsNow(null, VnBoards(), linked))
        assertEquals(emptyList<BoardTab>(), boardsNow(VnSnapshot(), null, linked))
        assertEquals(listOf(Streamers, Clippers, Chat, You), boardsNow(VnSnapshot(clips = VnClipsInfo(enabled = true), levels = VnLevelsRef()), VnBoards(), linked))
        assertEquals("levels off, clips off, and only let in", listOf(Streamers), boardsNow(VnSnapshot(), VnBoards(), VnAccess(access = "letIn", version = "4.13.0")))
        assertEquals("a plugin from before levels", listOf(Streamers, You), boardsNow(VnSnapshot(levels = VnLevelsRef()), VnBoards(), linked.copy(version = "4.7.0")))
    }

    // ---- how the panel shows them ----

    @Test
    fun theBoardsChipsStayWhileTheBoardsMoveUnderThem() {
        val ui = panelSource()
        // Over the pages, one row for them all: pressing one keeps its focus and shows the press.
        assertEquals("called in one place", 2, Regex("\\bBoardChips\\(").findAll(ui).count())
        assertTrue("item(key = \"chips\") { Spacer(Modifier.height(CHIPS_HEIGHT)) }" in ui)
        // It scrolls with the open board, a finger on it too.
        assertTrue(".scrollable(scrolled, Orientation.Vertical, reverseDirection = true)" in ui)
        // One that a swipe came to is the one Boards opens next time.
        assertTrue("if (board != null && board != pages.byButton()) plugin.awards.notes.board = board.name" in ui)
        // What is new on the You board is marked once it is looked at, not when it only passes by.
        assertTrue("YouAwardsSection(plugin, host, open = pages.board == board)" in ui)
    }
}
