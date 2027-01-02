package ceo.villa.matty

import androidx.compose.runtime.MonotonicFrameClock
import ceo.villa.matty.ui.home.PanelValue
import ceo.villa.matty.ui.home.PanelsState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * On a phone, a swipe to the left on the open channel list (and the server rail) brings the chat
 * back, snapping as the chat's own drag does, and never goes on to the members. A swipe to the
 * right on the open member list does the same from the other side, and never goes on to the list.
 */
class PanelsSwipeTest {
    /** A frame every 16 ms, as fast as the test can take them. */
    private object Frames : MonotonicFrameClock {
        private var t = 0L
        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            t += 16_000_000L
            return onFrame(t)
        }
    }

    private fun opened(): PanelsState = PanelsState(PanelValue.Start).apply {
        startPx = 1000f
        endPx = 360f
        runBlocking { place() }
    }

    private fun PanelsState.swipe(vararg deltas: Float, velocity: Float = 0f) = runBlocking(Frames) {
        withContext(Frames) {
            for (d in deltas) dragList(d)
            settle(velocity, endEnabled = false)
        }
    }

    private fun membersOpen(): PanelsState = PanelsState(PanelValue.End).apply {
        startPx = 1000f
        endPx = 360f
        runBlocking { place() }
    }

    private fun PanelsState.swipeMembers(vararg deltas: Float, velocity: Float = 0f, endEnabled: Boolean = true) = runBlocking(Frames) {
        withContext(Frames) {
            for (d in deltas) dragMembers(d)
            settle(velocity, endEnabled, startEnabled = false)
        }
    }

    @Test
    fun pastHalfwayTheChatComesBackAndShortOfItTheListStays() {
        val a = opened()
        a.swipe(-300f)
        assertEquals(PanelValue.Start, a.target)
        assertEquals(1000f, a.offset.value)
        val b = opened()
        b.swipe(-300f, -300f)
        assertEquals(PanelValue.Center, b.target)
        assertEquals(0f, b.offset.value)
    }

    @Test
    fun aQuickFlickToTheLeftIsEnough() {
        val a = opened()
        a.swipe(-60f, velocity = -1500f)
        assertEquals(PanelValue.Center, a.target)
    }

    @Test
    fun itNeverGoesOnToTheMembersNorFurtherRight() {
        val a = opened()
        runBlocking { a.dragList(-5000f) }
        assertEquals("stops at the chat", 0f, a.offset.value)
        a.swipe(-100f, velocity = -3000f)
        assertEquals(PanelValue.Center, a.target)
        assertEquals(0f, a.offset.value)
        val b = opened()
        runBlocking { b.dragList(400f) }
        assertEquals("the list is as open as it goes", 1000f, b.offset.value)
    }

    @Test
    fun theMembersGoPastHalfwayAndStayShortOfIt() {
        val a = membersOpen()
        assertEquals(-360f, a.offset.value)
        a.swipeMembers(100f)
        assertEquals(PanelValue.End, a.target)
        assertEquals(-360f, a.offset.value)
        val b = membersOpen()
        b.swipeMembers(100f, 100f)
        assertEquals(PanelValue.Center, b.target)
        assertEquals(0f, b.offset.value)
    }

    @Test
    fun aFlickToTheRightOnTheMembersBringsTheChatNeverTheList() {
        val a = membersOpen()
        a.swipeMembers(30f, velocity = 1500f)
        assertEquals(PanelValue.Center, a.target)
        assertEquals(0f, a.offset.value)
        // Almost at the chat already: a flick there is still the chat, not the channel list.
        val b = membersOpen()
        b.swipeMembers(355f, velocity = 3000f)
        assertEquals(PanelValue.Center, b.target)
        assertEquals(0f, b.offset.value)
        val c = membersOpen()
        c.swipeMembers(5000f, velocity = 3000f)
        assertEquals(PanelValue.Center, c.target)
        assertEquals(0f, c.offset.value)
    }

    @Test
    fun theMembersStopAtTheChatAndGoNoFurtherLeft() {
        val a = membersOpen()
        runBlocking { a.dragMembers(5000f) }
        assertEquals("stops at the chat", 0f, a.offset.value)
        val b = membersOpen()
        runBlocking { b.dragMembers(-400f) }
        assertEquals("the members are as open as they go", -360f, b.offset.value)
    }

    @Test
    fun membersShownWhereTheyAreNoLongerWantedEndAtTheChat() {
        // The channel became a direct one, or a rail page opened, while the members showed.
        val a = membersOpen()
        a.swipeMembers(10f, endEnabled = false)
        assertEquals(PanelValue.Center, a.target)
        assertEquals(0f, a.offset.value)
    }

    @Test
    fun theChatsOwnDragStillOpensTheListWithAFlickToTheRight() {
        val a = PanelsState(PanelValue.Center).apply { startPx = 1000f; endPx = 360f }
        runBlocking(Frames) { withContext(Frames) { a.settle(1500f, endEnabled = true) } }
        assertEquals(PanelValue.Start, a.target)
    }

    /** Every place [panels] are in on their way, while [move] slides them. */
    private fun way(panels: PanelsState, move: suspend (PanelsState) -> Unit): List<Float> {
        val seen = mutableListOf<Float>()
        val watched = object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
                seen += panels.offset.value
                yield()
                return Frames.withFrameNanos(onFrame)
            }
        }
        runBlocking(watched) { move(panels) }
        return seen + panels.offset.value
    }

    @Test
    fun theWayBackToTheChatNeverShowsTheOtherSide() {
        val fromTheList = way(opened()) { it.open(PanelValue.Center) }
        assertTrue("${fromTheList.size} frames", fromTheList.size > 10)
        assertEquals(0f, fromTheList.last())
        assertTrue("past the chat: ${fromTheList.min()}", fromTheList.all { it >= 0f })
        val fromTheMembers = way(membersOpen()) { it.open(PanelValue.Center) }
        assertEquals(0f, fromTheMembers.last())
        assertTrue("past the chat: ${fromTheMembers.max()}", fromTheMembers.all { it <= 0f })
        // Turned round while it was still opening, at the speed it had.
        for (frames in listOf(3, 8, 14)) {
            val turned = way(PanelsState(PanelValue.Center).apply { startPx = 1000f; endPx = 360f }) { p ->
                coroutineScope {
                    val opening = launch { p.open(PanelValue.Start) }
                    repeat(frames) { yield() }
                    assertTrue("on its way", p.offset.value > 0f && opening.isActive)
                    p.open(PanelValue.Center)
                }
            }
            assertEquals(0f, turned.last())
            assertTrue("turned after $frames: ${turned.min()}", turned.all { it >= 0f })
        }
    }

    @Test
    fun aPanelStillOpensWithALittleBounce() {
        assertTrue(way(PanelsState(PanelValue.Center).apply { startPx = 1000f; endPx = 360f }) { it.open(PanelValue.Start) }.max() > 1000f)
    }

    @Test
    fun theListAndTheRailCarryTheDragAndTheWideLayoutDoesNot() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val panels = File(main, "ui/home/Panels.kt").readText()
        val overlapping = panels.substringAfter("fun OverlappingPanels(").substringBefore("fun SideBySidePanels(")
        // The start panel's own box (the rail and the list) is draggable, horizontally only, with its own state.
        assertTrue("val listDrag = rememberDraggableState { delta -> scope.launch { state.dragList(delta) } }" in overlapping)
        // Each panel's drag is live only while that panel is the one open: the scaled chat leaves
        // strips beside it where a touch reaches the panel underneath.
        assertTrue(".draggable(listDrag, Orientation.Horizontal, enabled = state.target == PanelValue.Start, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled = false) } })" in overlapping)
        // The member list's own box carries a drag of its own that stops at the chat.
        assertTrue("val membersDrag = rememberDraggableState { delta -> scope.launch { state.dragMembers(delta) } }" in overlapping)
        assertTrue(".draggable(membersDrag, Orientation.Horizontal, enabled = state.target == PanelValue.End, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled, startEnabled = false) } })" in overlapping)
        val endBox = overlapping.substringAfter("Box(\n            Modifier.fillMaxHeight().width(endW)").substringBefore("val moved")
        assertTrue("on the End box, which outlives the member list", ".draggable(membersDrag" in endBox)
        val side = panels.substringAfter("fun SideBySidePanels(")
        assertTrue("draggable" !in side)
    }
}
