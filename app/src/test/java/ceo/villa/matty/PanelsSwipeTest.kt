package ceo.villa.matty

import androidx.compose.runtime.MonotonicFrameClock
import ceo.villa.matty.ui.home.PanelValue
import ceo.villa.matty.ui.home.PanelsState
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * On a phone, a swipe to the left on the open channel list (and the server rail) brings the chat
 * back, snapping as the chat's own drag does, and never goes on to the members.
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
    fun theListAndTheRailCarryTheDragAndTheWideLayoutDoesNot() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val panels = File(main, "ui/home/Panels.kt").readText()
        val overlapping = panels.substringAfter("fun OverlappingPanels(").substringBefore("fun SideBySidePanels(")
        // The start panel's own box (the rail and the list) is draggable, horizontally only, with its own state.
        assertTrue("val listDrag = rememberDraggableState { delta -> scope.launch { state.dragList(delta) } }" in overlapping)
        assertTrue(".draggable(listDrag, Orientation.Horizontal, onDragStopped = { v -> scope.launch { state.settle(v, endEnabled = false) } })" in overlapping)
        val side = panels.substringAfter("fun SideBySidePanels(")
        assertTrue("draggable" !in side)
    }
}
