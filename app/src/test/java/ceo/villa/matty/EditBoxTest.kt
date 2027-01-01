package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * An edit in the message box: when it's over the box goes back to what was being written before it.
 * The second tap of a double tap on Send mustn't send that, and an edit that was only opened mustn't
 * put old words over what the message says by now.
 */
class EditBoxTest {
    private val composer = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui/chat/Composer.kt") }.first { it.isFile }.readText()

    private fun body(signature: String): List<String> {
        val start = composer.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = composer.indexOf("{\n", start)
        var depth = 0
        for (i in open until composer.length) {
            when (composer[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return composer.substring(open + 1, i).lines().map { it.trim() }.filterNot { it.isEmpty() || it.startsWith("//") }
            }
        }
        error("unbalanced $signature")
    }

    @Test
    fun theSecondTapOfADoubleTapIsNotForTheWordsThatAreBack() {
        assertEquals(
            "if (android.os.SystemClock.uptimeMillis() - gaveBackAt < android.view.ViewConfiguration.getDoubleTapTimeout()) return",
            body("fun send() {").first(),
        )
        val close = body("fun closeEdit() {")
        assertTrue(close.indexOf("restoreDraft()") in 0 until close.indexOf("gaveBackAt = android.os.SystemClock.uptimeMillis()"))
    }

    @Test
    fun anEditThatWasOnlyOpenedSavesNothing() {
        val send = body("fun send() {")
        val same = send.indexOf("if (text == editing.second && !editSent) {")
        assertEquals(listOf("closeEdit()", "} else {"), send.subList(same + 1, same + 3))
        // Once something of it went out, the first words are a change like any other.
        assertTrue(send.indexOf("editSent = true") in same + 1 until send.indexOf("scope.launch {"))
        assertEquals(1, send.count { it.endsWith("value.text == text) closeEdit()") })
    }
}
