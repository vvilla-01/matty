package ceo.villa.matty

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.chat.RoomBelow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The room a conversation keeps clear of its message box follows the box's height, which changes in
 * every frame while the keyboard comes up or the box grows. It is read where the list is laid out:
 * the chat, the thread and the box itself aren't composed again for it, held here by their source.
 */
class RoomBelowTest {
    @Test
    fun theHeightIsReadOnlyWhenTheRoomIsAskedFor() {
        val height = mutableStateOf(100.dp)
        var reads = 0
        fun <T> counted(block: () -> T): T = Snapshot.observe(readObserver = { if (it === height) reads++ }, block = block)
        val room = counted { RoomBelow(height, more = 8.dp, top = 40.dp) }
        counted { assertEquals(40.dp, room.calculateTopPadding()) }
        // A list given the same room again is not composed again, whatever became of the height.
        height.value = 130.dp
        counted {
            assertEquals(room, RoomBelow(height, more = 8.dp, top = 40.dp))
            assertNotEquals(room, RoomBelow(height, more = 64.dp, top = 40.dp))
        }
        assertEquals(0, reads)
        assertEquals(138.dp, counted { room.calculateBottomPadding() })
        assertEquals(1, reads)
    }

    @Test
    fun itIsTheRoomThatPlainPaddingGives() {
        val room: PaddingValues = RoomBelow(mutableStateOf(100.dp), more = 8.dp, top = 40.dp)
        val plain = PaddingValues(top = 40.dp, bottom = 108.dp)
        for (way in LayoutDirection.entries) {
            assertEquals(plain.calculateLeftPadding(way), room.calculateLeftPadding(way))
            assertEquals(plain.calculateRightPadding(way), room.calculateRightPadding(way))
        }
        assertEquals(plain.calculateTopPadding(), room.calculateTopPadding())
        assertEquals(plain.calculateBottomPadding(), room.calculateBottomPadding())
    }

    private val chat = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui/chat") }.first { it.isDirectory }

    private fun function(file: String, signature: String): String =
        File(chat, file).readText().substringAfter(signature, "").substringBefore("\n}\n").also { assertTrue("$signature in $file", it.isNotEmpty()) }

    @Test
    fun theScreensDoNotReadTheBoxsHeight() {
        for (screen in listOf(function("ChatScreen.kt", "fun ChatScreen("), function("ThreadScreen.kt", "fun ThreadScreen("))) {
            val lines = screen.lines().map { it.trim() }.filter { !it.startsWith("//") && Regex("""\bdock\b""").containsMatchIn(it) }
            assertEquals(
                listOf(
                    "var dock by dockHeight",
                    "onHeight = { dock = it }",
                    // Only while the box is away: how far down the pill over it goes.
                    "if (scrollAway.hidden) (dock - navBottom).coerceAtLeast(0.dp) else 0.dp,",
                ),
                lines.map { if ("onHeight = { dock = it }" in it) "onHeight = { dock = it }" else it },
            )
            assertFalse("dockHeight.value" in screen)
        }
    }

    @Test
    fun theBoxReadsTheKeyboardsHeightOnlyForTheOpenEmojiCard() {
        val box = function("Composer.kt", "fun Composer(")
        assertEquals(1, Regex("""WindowInsets\.ime\.getBottom""").findAll(box).count())
        val card = box.substringAfter("AnimatedVisibility(\n            emojiPopup,").substringAfter(") {\n").substringBefore("\n        }\n")
        assertTrue("WindowInsets.ime.getBottom" in card && "maxHeight = (roomDp * 0.45f).coerceIn(160.dp, 440.dp)" in card)
        assertTrue(".padding(RoomBelow(gap))" in box)
        assertFalse("val gap by " in box)
    }
}
