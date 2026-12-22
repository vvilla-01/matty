package ceo.villa.matty

import ceo.villa.matty.ui.components.RowPlace
import ceo.villa.matty.ui.components.ordered
import ceo.villa.matty.ui.components.placeTaken
import ceo.villa.matty.ui.components.takingPlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Putting rows in order with a finger: which place the row in the hand takes, and what the order is then. */
class ReorderTest {
    /** a, b and d are 60 tall; c is 200. */
    private val rows = listOf(RowPlace("a", 0, 60), RowPlace("b", 60, 60), RowPlace("c", 120, 200), RowPlace("d", 320, 60))

    @Test fun aRowTakesThePlaceOfTheLastOneWhoseMiddleItPassed() {
        assertNull("not far enough", placeTaken(rows, "a", 89f, emptySet()))
        assertEquals("b", placeTaken(rows, "a", 91f, emptySet()))
        assertEquals("b", placeTaken(rows, "a", 219f, emptySet()))
        assertEquals("past two at once", "c", placeTaken(rows, "a", 221f, emptySet()))
        assertEquals("up", "c", placeTaken(rows, "d", 100f, emptySet()))
        assertEquals("a", placeTaken(rows, "d", 10f, emptySet()))
        assertNull(placeTaken(rows, "gone", 10f, emptySet()))
    }

    @Test fun changingPlacesWithATallerRowDoesNotFlicker() {
        // b passed the middle of c (220) and took its place: c now starts where b did.
        val after = listOf(RowPlace("a", 0, 60), RowPlace("c", 60, 200), RowPlace("b", 260, 60), RowPlace("d", 320, 60))
        assertNull(placeTaken(after, "b", 221f, emptySet()))
        assertEquals("only back past the middle", "c", placeTaken(after, "b", 159f, emptySet()))
    }

    @Test fun nothingPassesARowThatStays() {
        assertEquals("up to it", "b", placeTaken(rows, "a", 500f, setOf("c")))
        assertNull(placeTaken(rows, "d", 0f, setOf("c")))
        assertNull("nor does it move itself", placeTaken(rows, "c", 0f, setOf("c")))
    }

    @Test fun theOnesBetweenMoveUp() {
        val ids = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), takingPlace(ids, "a", "c"))
        assertEquals(listOf("d", "a", "b", "c"), takingPlace(ids, "d", "a"))
        assertEquals(ids, takingPlace(ids, "a", "gone"))
    }

    @Test fun aListThatChangesUnderTheFingerKeepsTheOrder() {
        assertEquals(listOf("a", "b"), ordered(listOf("a", "b"), null))
        assertEquals("one deleted", listOf("c", "a"), ordered(listOf("a", "c"), listOf("c", "b", "a")))
        assertEquals("one made", listOf("c", "a", "new"), ordered(listOf("a", "new", "c"), listOf("c", "a")))
        assertEquals(listOf("new", "b", "a"), ordered(listOf("new", "a", "b"), listOf("b", "a")))
    }
}
