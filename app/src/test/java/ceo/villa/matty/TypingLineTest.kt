package ceo.villa.matty

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The line that says who is typing goes on for as long as they do. Held by the source itself: its dots
 * are only drawn again at each step, and stand still while a page or the channel list covers the chat.
 */
class TypingLineTest {
    private val chat = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui/chat/ChatScreen.kt") }.first { it.isFile }.readText()
    private val line = chat.substringAfter("fun TypingIndicator(").substringBefore("\n}\n")

    @Test
    fun theDotsAreReadAsTheyAreDrawn() {
        assertTrue("val a = t?.animateFloat(" in line)
        assertFalse("read where the line is composed", Regex("""by t\??\.animateFloat""").containsMatchIn(line))
        assertTrue("a.value" in line.substringAfter(".drawBehind {").substringBefore("})"))
        assertFalse("a.value" in line.substringBefore(".drawBehind {"))
    }

    @Test
    fun theyStandStillWhereNobodySeesThem() {
        assertTrue("val t = if (onScreen) rememberInfiniteTransition(label = \"dots\") else null" in line)
        // The line itself stays: the conversation doesn't move under a page, nor on the way back.
        assertTrue("AnimatedVisibility(ids.isNotEmpty() && settings.showTyping)" in line)
        // As the message box is told.
        val screen = chat.substringAfter("fun ChatScreen(").substringBefore("\n}\n")
        assertTrue("TypingIndicator(ch.id, \"\", onScreen = inView && nav.stack.isEmpty())" in screen)
        assertTrue("onScreen = inView && nav.stack.isEmpty()," in screen)
    }
}
