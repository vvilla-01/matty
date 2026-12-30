package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import ceo.villa.matty.ui.components.TabPages
import kotlin.math.roundToInt
import kotlin.reflect.KProperty

/** The header's last tab, after Live, Clips and Plans. */
internal const val BOARDS = 3

/**
 * The panel's pages from left to right, for a swipe to go through: Live, Clips, Plans, and then
 * each board as a page of its own, all of which are the header's Boards. So a swipe on from Plans
 * comes to the first board, one more to the next, and back again past the first board to Plans.
 * Until the boards are read one page stands for them, and says so.
 *
 * Read and set as the number of the header's tab (`var tab by pages`). Boards opens the board
 * [last] gives of those there are: the one last looked at.
 */
@Stable
internal class PanelPages(tab: Int, boards: List<BoardTab>, private val last: (List<BoardTab>) -> BoardTab) {
    /** The boards that are pages now; none until they are read. */
    var boards by mutableStateOf(boards)
        private set

    val strip = TabPages(if (tab >= BOARDS && boards.isNotEmpty()) pageOf(last(boards)) else tab.coerceIn(0, BOARDS), BOARDS + boards.size.coerceAtLeast(1))

    /** The header's tab that is open. */
    val tab: Int get() = strip.open.coerceAtMost(BOARDS)

    /** The board that is open, or null on another tab and until the boards are read. */
    val board: BoardTab? get() = boardAt(strip.open)

    /** The board of the page that fills most of the window: its chip lights up. */
    val nearest: BoardTab? by derivedStateOf { boardAt(strip.at.roundToInt().coerceAtLeast(BOARDS)) }

    /** Where the header's bubble is while a swipe is on its way: at Boards from one board to another. */
    val between: Float? get() = strip.between?.coerceAtMost(BOARDS.toFloat())

    /** Anything of the boards is on screen. */
    val boardsShow: Boolean by derivedStateOf { strip.shown.last >= BOARDS }

    operator fun getValue(owner: Any?, property: KProperty<*>): Int = tab
    operator fun setValue(owner: Any?, property: KProperty<*>, tab: Int) =
        strip.goTo(if (tab >= BOARDS && boards.isNotEmpty()) pageOf(last(boards)) else tab.coerceAtMost(BOARDS))

    /** The board on page [page], or null when it isn't a board's. */
    fun boardAt(page: Int): BoardTab? = boards.getOrNull(page - BOARDS)

    /** What page [page] is known by, wherever it stands: a board can come or go before it. */
    fun idOf(page: Int): Any = boardAt(page)?.name ?: page

    fun goTo(board: BoardTab) { if (board in boards) strip.goTo(pageOf(board)) }

    /** The board the header's Boards opens. */
    fun byButton(): BoardTab? = boards.takeIf { it.isNotEmpty() }?.let(last)

    /**
     * [now] are the boards there are. The open one stays open wherever it now stands. One that is
     * gone, or was waited for, gives way to the one Boards opens; but who swiped here from Plans,
     * or is about to swipe back there, is at the first.
     */
    fun have(now: List<BoardTab>) {
        if (now == boards) return
        val was = board
        val waited = boards.isEmpty()
        boards = now
        val open = when {
            strip.open < BOARDS || now.isEmpty() -> strip.open.coerceAtMost(BOARDS)
            was != null && was in now -> pageOf(was)
            waited && (strip.swipedTo || strip.between != null) -> BOARDS
            else -> pageOf(last(now))
        }
        strip.lay(BOARDS + now.size.coerceAtLeast(1), open)
    }

    private fun pageOf(board: BoardTab) = BOARDS + boards.indexOf(board).coerceAtLeast(0)
}

/** [PanelPages] at [tab] to begin with, for the [boards] there are; the open page outlives a rotation. */
@Composable
internal fun rememberPanelPages(tab: Int, boards: List<BoardTab>, last: (List<BoardTab>) -> BoardTab): PanelPages {
    // The board needn't be kept: Boards opens the one last looked at.
    val pages = rememberSaveable(saver = Saver(save = { it.tab }, restore = { PanelPages(it, boards, last) })) { PanelPages(tab, boards, last) }
    SideEffect { pages.have(boards) }
    return pages
}
