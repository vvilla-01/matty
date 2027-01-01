package ceo.villa.matty

import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.material3.ComposeMaterial3Flags
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.emoji2.text.flatbuffer.MetadataList
import ceo.villa.matty.ui.chat.emojiBefore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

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

    /**
     * What MattyApp switches off is still there to switch off, and Matty still does so: an update that
     * drops a switch, or turns it off by itself, wants a look at what the switch was for.
     */
    @OptIn(ExperimentalComposeUiApi::class, ExperimentalMaterial3Api::class)
    @Test
    fun theLibrariesSwitchesAreAsMattyWantsThem() {
        assertTrue("on by itself: the text menu without Paste for a picture", ComposeFoundationFlags.isNewContextMenuEnabled)
        assertTrue("on by itself: a resting finger as a movement", ComposeUiFlags.isTriggerMoveEventsWhenLocationHasNotChangedEnabled)
        assertTrue("on by itself: AM and PM as two loose buttons", ComposeMaterial3Flags.isUpdatedTimepickerToggleEnabled)
        val start = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText().substringAfter("override fun onCreate() {").substringBefore("container = AppContainer(this)")
        assertTrue("ComposeFoundationFlags.isNewContextMenuEnabled = false" in start)
        assertTrue("ComposeUiFlags.isTriggerMoveEventsWhenLocationHasNotChangedEnabled = false" in start)
        assertTrue("ComposeMaterial3Flags.isUpdatedTimepickerToggleEnabled = false" in start)
    }

    /** Started by itself it does nothing on Android 15 and later, and a second start is ignored. */
    @Test
    fun theEmojiLibraryIsStartedByMatty() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(Regex("""android:name="androidx\.emoji2\.text\.EmojiCompatInitializer"\s+tools:node="remove"""").containsMatchIn(manifest))
        val start = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText().substringAfter("private fun knowEmoji() {")
        assertTrue("setUseAfterUpdatableSystemFonts(true)" in start)
        // The phone draws every emoji: with no font behind the list, one the library replaced would be an empty box.
        assertTrue("setGlyphChecker { _, _, _, _ -> true }" in start)
    }

    /** The list Matty brings for it (tools/emoji) can be read, and has every emoji of Matty's picker. */
    @Test
    fun theEmojiLibraryKnowsEveryEmoji() {
        val file = ByteBuffer.wrap(File("src/main/assets/emoji.list").readBytes())
        val table = 12 + 16
        assertEquals("one table", 1, file.getShort(4).toInt())
        assertEquals("meta", String(ByteArray(4) { file.get(12 + it) }))
        assertEquals(table, file.getInt(12 + 8))
        assertEquals(file.limit() - table, file.getInt(12 + 12))
        assertEquals("one map in it", 1, file.getInt(table + 12))
        assertEquals("Emji", String(ByteArray(4) { file.get(table + 16 + it) }))
        val list = MetadataList.getRootAsMetadataList(file.duplicate().apply { position(table + file.getInt(table + 20)) })

        // Without the mark that asks for the coloured form, which the library leaves out of some.
        val known = (0 until list.listLength()).mapTo(HashSet()) { i ->
            val item = list.list(i)
            (if (item.codepointsLength() == 0) listOf(item.id()) else (0 until item.codepointsLength()).map { item.codepoints(it) }).filter { it != 0xFE0F }
        }
        assertTrue(known.size > 3000)
        val missing = File("src/main/assets/emoji.tsv").readLines().map { it.substringBefore('\t') }
            .filter { line -> line.split('-').map { it.toInt(16) }.filter { it != 0xFE0F } !in known }
        assertEquals(emptyList<String>(), missing)
    }

    /** A list that scrolls while one of its rows is held jumps when a second finger moves on it. */
    @Test
    fun aListBeingRearrangedKeepsStill() {
        assertTrue("userScrollEnabled = state.held == null" in File("src/main/java/ceo/villa/matty/ui/components/ReorderList.kt").readText())
    }

    /** A handle on a page that scrolls holds on to moves the library's own detector lets go of: see detectHandleDrags. */
    @Test
    fun handlesKeepTheirDrags() {
        val uses = File("src/main/java").walk().filter { it.extension == "kt" }.filter { Regex("""detectHorizontalDragGestures\(""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(listOf("ClipTrimmer.kt"), uses)
    }

    /**
     * Material's own sheet jumps under a slow finger when it is about as high as the screen, and given no
     * state it can need two backs to close: every sheet is a [ceo.villa.matty.ui.components.MattySheet],
     * which asks for a state (see ReactionsWhoSheet) and keeps its height (see SheetHeightTest).
     */
    @Test
    fun everySheetIsMattys() {
        fun uses(name: String) = File("src/main/java").walk().filter { it.extension == "kt" }
            .flatMap { f -> Regex("""(?<![A-Za-z.])$name\(""").findAll(f.readText()).map { f.name } }.toList()
        assertEquals(listOf("MattySheet.kt"), uses("ModalBottomSheet"))
        assertTrue(uses("MattySheet").size > 15)
    }
}
