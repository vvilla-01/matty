package ceo.villa.matty

import ceo.villa.matty.ui.chat.EmojiButton
import ceo.villa.matty.ui.chat.emojiButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The emoji button of the message box: with the server's custom emoji it floats them above the box
 * whether the box is empty or not, without them an empty box opens the full picker, and while the
 * card is open it goes back to the keyboard. Its spoken name says which. The card stays while the
 * box is emptied or filled, and sending closes it by itself.
 */
class EmojiButtonTest {
    private val composer = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui/chat/Composer.kt") }.first { it.isFile }.readText()

    /** The lines of [text] that are code, without the comments. */
    private fun code(text: String): List<String> = text.lines().map { it.trim() }
        .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }
        .map { it.substringBefore("//").trim() }
        .filter { it.isNotEmpty() }

    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf("{\n", start)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    @Test
    fun theServersEmojiOpenTheCardWhetherTheBoxIsEmptyOrNot() {
        assertEquals(EmojiButton.Card, emojiButton(cardOpen = false, serverHasEmoji = true))
        assertEquals("Server emoji", EmojiButton.Card.label)
    }

    @Test
    fun withoutTheServersEmojiTheButtonOpensTheWholePicker() {
        assertEquals(EmojiButton.Picker, emojiButton(cardOpen = false, serverHasEmoji = false))
        assertEquals("Emoji", EmojiButton.Picker.label)
    }

    @Test
    fun whileTheCardIsOpenTheButtonGoesBackToTheKeyboard() {
        assertEquals(EmojiButton.Keyboard, emojiButton(cardOpen = true, serverHasEmoji = true))
        assertEquals(EmojiButton.Keyboard, emojiButton(cardOpen = true, serverHasEmoji = false))
        assertEquals("Back to keyboard", EmojiButton.Keyboard.label)
    }

    @Test
    fun theBoxOpensWhatTheButtonSaysAndKeepsTheCardWhileItEmptiesOrFills() {
        val box = code(body(composer, "fun Composer("))
        val press = box.indexOf("onEmoji = {")
        assertTrue("the button's press is there", press >= 0)
        assertEquals("when (emojiButton(emojiPopup, customs.isNotEmpty())) {", box[press + 1])
        assertEquals("EmojiButton.Keyboard -> closeEmoji(showKeyboard = true)", box[press + 2])
        assertEquals("EmojiButton.Card -> { reopenKeyboard = imeVisible; keyboard?.hide(); emojiPopup = true }", box[press + 3])
        assertEquals("EmojiButton.Picker -> onOpenPicker(PickerMode.Emoji) { insert(it) }", box[press + 4])
        assertFalse("an empty box no longer closes the card", box.any { it.startsWith("LaunchedEffect(canSend") })
        assertTrue("the card goes with the server's emoji", "LaunchedEffect(customs.isEmpty()) { if (customs.isEmpty()) closeEmoji(showKeyboard = false) }" in box)
        // Sending closes it by itself, a new message and a saved edit alike.
        val send = code(body(composer, "fun send() {"))
        assertEquals(2, send.count { it == "closeEmoji(showKeyboard = false)" })
        val cluster = code(body(composer, "private fun SendCluster("))
        assertTrue(cluster.any { "contentDescription = emojiButton(emojiOpen, hasCustomEmoji).label" in it })
    }
}
