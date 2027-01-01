package ceo.villa.matty

import ceo.villa.matty.ui.components.steadyHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A sheet stays as high as it is while a finger pulls it down. If it got lower, the place it rests at would
 * move with it, and Material would put it back there under the finger: a tall profile couldn't be pulled
 * down slowly. Counted here as Material 3 1.5.0 lays a sheet out (BottomSheet.kt): the room for the status
 * bar above the content closes as the sheet goes down, and it rests where all of it is in view.
 */
class SheetHeightTest {
    private val screen = 891
    private val bar = 50

    /** The drag handle above the content, or the gesture bar's room below it. */
    private val around = 24

    private fun gap(down: Int) = maxOf(0, bar - down)
    private fun room(down: Int) = screen - gap(down) - around

    /** How high the sheet is when what it holds would like to be [content] high. */
    private fun high(content: Int, down: Int, steady: Boolean = true): Int {
        val shown = minOf(content, room(down))
        return gap(down) + around + if (steady) steadyHeight(shown, room(down), bar, down) else shown
    }

    /** Where it comes to rest, sliding up from below the screen. */
    private fun rest(content: Int, steady: Boolean = true): Int {
        var at = screen
        repeat(screen) { at = screen - high(content, at, steady) }
        return at
    }

    @Test
    fun theSheetKeepsItsHeightWhereverItIs() {
        for (content in 1..screen + 200) {
            val heights = (rest(content)..screen).map { high(content, it) }.toSet()
            assertEquals("content of $content", 1, heights.size)
        }
    }

    /** Without it the sheets that only fill the screen together with the bar's room don't. Should this fail after an update, Material may have mended it. */
    @Test
    fun materialsOwnDoesNot() {
        val jump = (1..screen + 200).filter { content -> (rest(content, false)..screen).map { high(content, it, false) }.toSet().size > 1 }
        assertEquals((screen - around - bar + 1 until screen - around).toList(), jump)
    }

    /** At rest nothing looks different: as high as before, and as much of the content in view. */
    @Test
    fun itRestsWhereItDid() {
        for (content in 1..screen + 200) {
            val at = rest(content, false)
            assertEquals("content of $content", at, rest(content))
            assertEquals("content of $content", high(content, at, false), high(content, at))
        }
    }

    /** What the sheet is given below its content is never seen: the content reaches the screen's edge, or past it. */
    @Test
    fun noGapShowsUnderTheContent() {
        for (content in 1..screen + 200) for (down in rest(content)..screen) {
            val end = down + gap(down) + around + minOf(content, room(down))
            assertTrue("content of $content, down $down", end >= screen || high(content, down) == gap(down) + around + content)
        }
    }

    /** The status bar counts as Material counts it: nothing else would fit the room it gives back. */
    @Test
    fun theSheetAsksForTheSameBar() {
        val sheet = File("src/main/java/ceo/villa/matty/ui/components/MattySheet.kt").readText()
        assertTrue("of the sheet's own window, not of the page behind it", sheet.indexOf("WindowInsets.safeDrawing\n") > sheet.indexOf("    ModalBottomSheet("))
        assertTrue("steadyHeight(inside.height, constraints.maxHeight, insets.getTop(this), sheet.down())" in sheet)
        assertTrue("contentWindowInsets" !in sheet)
    }
}
