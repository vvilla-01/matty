package ceo.villa.matty

import ceo.villa.matty.ui.components.SheetRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * A sheet stays as high as it is while a finger pulls it down. If it got lower, the place it rests at would
 * move with it, and Material would put it back there under the finger: a tall profile couldn't be pulled
 * down slowly. Counted here as Material 3 1.5.0 lays a sheet out (BottomSheet.kt): the room for the status
 * bar above the content closes as the sheet goes down, and it rests where all of it is in view.
 */
class SheetHeightTest {
    private val bar = 50

    /** The drag handle above the content and the gesture bar's room below it, or the keyboard's. */
    private val around = 72

    /** A phone upright, one lying on its side or half a split screen, and what a keyboard leaves of either. */
    private val screens = listOf(891, 445, 411, 300)

    private fun gap(down: Int) = maxOf(0, bar - down)
    private fun now(screen: Int, down: Int) = screen - gap(down) - around

    /** How high the sheet is when what it holds would like to be [content] high. */
    private fun high(screen: Int, content: Int, down: Int): Int {
        val room = SheetRoom(now(screen, down), bar, down)
        return gap(down) + around + room.high(minOf(content, room.most), fills = true)
    }

    /** How high it is when it takes a [part] of the screen. */
    private fun high(screen: Int, part: Float, down: Int): Int {
        val room = SheetRoom(now(screen, down), bar, down)
        return gap(down) + around + room.high(room.share(part), fills = false)
    }

    /** The same two by Material alone, with fillMaxHeight for the part. */
    private fun material(screen: Int, content: Int, down: Int) = gap(down) + around + minOf(content, now(screen, down))
    private fun material(screen: Int, part: Float, down: Int) = gap(down) + around + (now(screen, down) * part).roundToInt()

    /** Where it comes to rest, sliding up from below the screen. */
    private fun rest(screen: Int, high: (Int) -> Int): Int {
        var at = screen
        repeat(screen) { at = maxOf(0, screen - high(at)) }
        return at
    }

    private fun heights(screen: Int, high: (Int) -> Int) = (rest(screen, high)..screen).map(high).toSet().size

    @Test
    fun theSheetKeepsItsHeightWhereverItIs() {
        for (screen in screens) {
            for (content in 1..screen + 200) assertEquals("$content in $screen", 1, heights(screen) { high(screen, content, it) })
            for (part in listOf(0.82f, 0.9f)) assertEquals("$part of $screen", 1, heights(screen) { high(screen, part, it) })
        }
    }

    /**
     * Without it the sheets that only fill the screen together with the bar's room don't. This is Material's
     * sum written out, not Material itself, so each new version is to be looked at: does the room for the status
     * bar still close as the sheet goes down (ModalBottomSheet.kt, SheetWindowInsets)? If not, MattySheet may not be needed.
     */
    @Test
    fun materialsOwnDoesNot() {
        assertTrue("another Material: look at its sheet, then name it here", "\"androidx.compose.material3:material3:1.5.0\"" in File("build.gradle.kts").readText())
        for (screen in screens) {
            val jump = (1..screen + 200).filter { content -> heights(screen) { material(screen, content, it) } > 1 }
            assertEquals((screen - around - bar + 1 until screen - around).toList(), jump)
        }
        assertEquals(listOf(445, 411, 300), screens.filter { screen -> heights(screen) { material(screen, 0.9f, it) } > 1 })
    }

    /** At rest nothing looks different: as high as before, and as much of the content in view. */
    @Test
    fun itRestsWhereItDid() {
        for (screen in screens) {
            // One that is as high as the room below the bar to the pixel rests at the bar or at the top, with its content in the same place.
            for (content in (1..screen + 200) - (screen - around - bar)) {
                val at = rest(screen) { material(screen, content, it) }
                assertEquals("$content in $screen", at, rest(screen) { high(screen, content, it) })
                assertEquals("$content in $screen", material(screen, content, at), high(screen, content, at))
            }
        }
        for (part in listOf(0.82f, 0.9f)) assertEquals(rest(891) { material(891, part, it) }, rest(891) { high(891, part, it) })
    }

    /** One that takes a part of the screen ends at the status bar at the highest, and gets there without a leap while a keyboard comes. */
    @Test
    fun aShareStopsAtTheBar() {
        for (part in listOf(0.82f, 0.9f)) {
            val rests = (891 downTo 200).map { screen -> rest(screen) { high(screen, part, it) } }
            assertTrue("$part", rests.zipWithNext().all { (before, after) -> before - after in 0..1 })
            assertEquals(bar, rests.last())
        }
    }

    /** Moved by Material while it is measured, its content still stands below the bar in that very frame: the room above is that of the place before. */
    @Test
    fun theContentIsNeverBehindTheBar() {
        for (before in -5..200) for (after in -5..200) {
            val room = SheetRoom(now(891, maxOf(0, before)), bar, before)
            assertEquals("from $before to $after", maxOf(0, after) + gap(maxOf(0, after)), maxOf(0, after) + gap(maxOf(0, before)) + room.opened(after))
        }
    }

    /** What the sheet is given below its content is never seen: the content reaches the screen's edge, or past it. */
    @Test
    fun noGapShowsUnderTheContent() {
        for (screen in screens) for (content in 1..screen + 200) for (down in rest(screen) { high(screen, content, it) }..screen) {
            val shown = minOf(content, SheetRoom(now(screen, down), bar, down).most)
            assertTrue("$content in $screen, down $down", down + gap(down) + around + shown >= screen || high(screen, content, down) == gap(down) + around + shown)
        }
    }

    /** What is in the sheet has the same room wherever the sheet is, so none of it moves. */
    @Test
    fun theContentKeepsItsRoom() {
        for (screen in screens) assertEquals(1, (0..screen).map { SheetRoom(now(screen, it), bar, it).most }.toSet().size)
        assertEquals("a window with no room left", 0, SheetRoom(10, bar, bar).most)
    }

    /** The status bar counts as Material counts it, and a sheet that takes a part of the screen says so to MattySheet. */
    @Test
    fun theSheetsAskForIt() {
        val main = File("src/main/java/ceo/villa/matty")
        val sheet = File(main, "ui/components/MattySheet.kt").readText()
        assertTrue("of the sheet's own window, not of the page behind it", sheet.indexOf("WindowInsets.safeDrawing\n") > sheet.indexOf("    ModalBottomSheet("))
        for (line in listOf(
            "val down = sheet.down()\n",
            "SheetRoom(constraints.maxHeight, insets.getTop(this), down)\n",
            "val fixed = share?.let { room.share(it) }\n",
            "measurable.measure(constraints.copy(minHeight = fixed ?: 0, maxHeight = fixed ?: room.most))\n",
            "layout(inside.width, room.high(inside.height, fills = share == null)) { inside.place(0, room.opened(sheet.down())) }\n",
            "SheetState.down(): Int = try { requireOffset().toInt() } catch",
        )) assertTrue(line, line in sheet)
        assertTrue("sheetGesturesEnabled = gestures, properties = properties" in sheet)
        assertTrue("contentWindowInsets" !in sheet)
        val parts = main.walk().filter { it.extension == "kt" }.associateWith { f -> Regex("MattySheet\\(.*share = 0\\.\\d+f\\)").findAll(f.readText()).count() }.filterValues { it > 0 }
        assertEquals(7, parts.values.sum())
        val inside = Regex("fillMaxHeight\\(0\\.")
        assertEquals(emptyList<String>(), main.walk().filter { it.extension == "kt" && "MattySheet(" in it.readText() && it.name != "MattySheet.kt" && inside.containsMatchIn(it.readText()) }.map { it.name }.toList())
    }
}
