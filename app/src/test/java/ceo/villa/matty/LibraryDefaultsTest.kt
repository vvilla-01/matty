package ceo.villa.matty

import ceo.villa.matty.ui.chat.emojiBefore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What Matty does itself because a library's own way is not what it wants. */
class LibraryDefaultsTest {
    @Test
    fun backspaceTakesAWholeEmoji() {
        val emoji = listOf(
            "\uD83D\uDC4D\uD83C\uDFFD", // a thumb with a skin tone
            "\uD83C\uDDF8\uD83C\uDDEA", // a flag of two letters
            "\u2764\uFE0F", // a red heart
            "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67", // a family
            "1\uFE0F\u20E3", // a key
        )
        for (e in emoji) {
            assertEquals(e, 3, emojiBefore("ok $e", 3 + e.length))
            // Only the one before the cursor, whatever stands around it.
            assertEquals(e, 3 + e.length, emojiBefore("ok $e$e!", 3 + 2 * e.length))
        }
    }

    @Test
    fun whatTheBoxTakesWholeIsLeftToIt() {
        assertNull(emojiBefore("", 0))
        assertNull(emojiBefore("\u2764\uFE0F", 0))
        assertNull(emojiBefore("word", 4))
        assertNull(emojiBefore(":+1:", 4))
        // One character of two halves.
        assertNull(emojiBefore("\uD83D\uDE00", 2))
        // A letter and its accent: Backspace takes the accent, as everywhere on Android.
        assertNull(emojiBefore("e\u0301", 2))
    }

    /** A sheet given none can need two backs to close: see ReactionsWhoSheet. */
    @Test
    fun everySheetHasAStateOfItsOwn() {
        val sheet = Regex("""(?<![A-Za-z.])ModalBottomSheet\(""")
        val calls = File("src/main/java").walk().filter { it.extension == "kt" }.flatMap { f ->
            val text = f.readText()
            sheet.findAll(text).map { f.name to text.substring(it.range.last, minOf(text.length, it.range.last + 300)) }
        }.toList()
        assertTrue(calls.size > 10)
        assertEquals(emptyList<String>(), calls.filter { "sheetState = " !in it.second }.map { it.first })
    }
}
