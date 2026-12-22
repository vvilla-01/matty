package ceo.villa.matty

import ceo.villa.matty.data.session.OwnTokens
import ceo.villa.matty.service.NoteRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A message with one of this phone's own sign-ins in it goes to nobody. */
class OwnTokensTest {
    private val mine = "a1b2c3d4e5f6g7h8i9j0k1l2m3"
    private val other = "zzzzzzzzzzyyyyyyyyyyxxxxxx"
    private var opened = 0
    private var saved = listOf("s:$mine", "s:$other")
    private val tokens = OwnTokens({ saved }) { opened++; it.removePrefix("s:") }

    @Test fun aTokenIsFoundWhereverItStands() {
        assertTrue(tokens.inside(mine))
        assertTrue(tokens.inside("curl -H 'Authorization: Bearer $mine' https://chat.example"))
        assertTrue(tokens.inside("MMAUTHTOKEN=$other;"))
        assertTrue("written up against other letters", tokens.inside("token$mine"))
    }

    @Test fun otherTextIsNotRefused() {
        assertFalse(tokens.inside("hello"))
        assertFalse("part of one opens nothing", tokens.inside(mine.dropLast(1)))
        assertFalse("a link to a message has an id of the same length", tokens.inside("https://chat.example/crew/pl/abcdefghijklmnopqrstuvwxyz"))
        assertFalse(tokens.inside(mine.uppercase()))
    }

    @Test fun theKeystoreIsAskedOnlyForATextThatCouldHoldOneAndOnce() {
        tokens.inside("just words, and more words, and 12345")
        assertEquals(0, opened)
        repeat(3) { tokens.inside("https://chat.example/crew/pl/abcdefghijklmnopqrstuvwxyz") }
        assertEquals(2, opened)
    }

    @Test fun aServerSignedOutOfIsForgotten() {
        assertTrue(tokens.inside(other))
        saved = listOf("s:$mine")
        assertFalse(tokens.inside(other))
        assertTrue(tokens.inside(mine))
    }

    @Test fun oneThatDoesNotOpenIsNoReasonToRefuse() {
        assertFalse(OwnTokens({ listOf("s") }) { null }.inside(mine))
        assertFalse("too short to tell from a word", OwnTokens({ listOf("s") }) { "" }.inside(mine))
    }

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    @Test fun theMessageBoxAndTheNotificationBothAskFirst() {
        val send = File(main, "ui/chat/Composer.kt").readText().substringAfter("fun send() {").substringBefore("/** A line break at the cursor")
        assertTrue(send.indexOf("ownTokens.inside(text)") in 1 until send.indexOf("repo.editPost(id, text)"))
        assertTrue(send.indexOf("ownTokens.inside(text)") < send.indexOf("repo.sendMessage("))
        val act = File(main, "service/Notifier.kt").readText().substringAfter("private suspend fun act(").substringBefore("private companion object {")
        assertTrue(act.indexOf("holdsSignIn(c, one, text)") in 1 until act.indexOf("NotificationActions.reply("))
        assertTrue(act.contains("c.ownTokens.inside(text)") && act.contains("looksLikeToken(text)"))
    }

    @Test fun whatTheNotificationSaysOfItIsNotCarriedOn() {
        assertTrue(NoteRules.isNotice(NoteRules.HOLDS_SIGN_IN, NoteRules.NOTICE_KEY))
        assertFalse(NoteRules.isNotice(NoteRules.HOLDS_SIGN_IN, "victor-id"))
        assertFalse(NoteRules.isNotice(null, NoteRules.NOTICE_KEY))
    }
}
