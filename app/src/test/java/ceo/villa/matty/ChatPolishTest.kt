package ceo.villa.matty

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.chat.HeaderTools
import ceo.villa.matty.ui.chat.headerTools
import ceo.villa.matty.ui.home.unreadSaid
import ceo.villa.matty.ui.profile.signOutWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A conversation's top bar on narrow screens, what the channel list tells a screen reader, and whose drafts a sign-out takes. */
class ChatPolishTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private fun source(path: String) = File(main, path).readText()

    @Test fun theChannelsNameKeepsItsRoomOnANarrowPhone() {
        fun at(width: Dp, menu: Boolean = true, panels: Int = 1, threads: Boolean = true, members: Boolean = true) = headerTools(width, menu, panels, threads, members)
        assertEquals("an ordinary phone shows them all", HeaderTools(true, true), at(411.dp))
        assertEquals("360dp: Threads goes, it is a tab of Activity", HeaderTools(false, true), at(360.dp))
        assertEquals("320dp: only the plugin's button and Search are left", HeaderTools(false, false), at(320.dp))
        assertEquals("beside the list, without its button, there is room for more", HeaderTools(false, true), at(320.dp, menu = false))
        assertEquals("nothing is offered that wasn't", HeaderTools(false, false), at(800.dp, threads = false, members = false))
        assertEquals("a direct message has no members' list", HeaderTools(true, false), at(360.dp, members = false))
        assertEquals("not laid out yet", HeaderTools(true, true), at(Dp.Unspecified))
    }

    @Test fun whatIsNewInAConversationIsSaid() {
        assertNull(unreadSaid(unread = false, count = 0))
        assertEquals("Unread", unreadSaid(unread = true, count = 0))
        assertEquals("Unread, 1 mention", unreadSaid(unread = true, count = 1))
        assertEquals("Unread, 3 mentions", unreadSaid(unread = true, count = 3))
        assertEquals("1 new message", unreadSaid(unread = true, count = 1, direct = true))
        assertEquals("4 new messages", unreadSaid(unread = true, count = 4, direct = true))
    }

    @Test fun signingOutOfOneServerLeavesTheDraftsOfTheOthers() {
        val app = source("MattyApp.kt")
        val wipe = app.substringAfter("fun wipeSessionData()").substringBefore("\n    }")
        // Every draft goes only when nobody is signed in any more; those of the account that went go in any case.
        assertEquals(1, Regex("""Drafts\.clear\(\)""").findAll(app).count())
        assertTrue("if (sessionStore.servers.value.isEmpty()) ceo.villa.matty.ui.chat.Drafts.clear()" in wipe)
        assertTrue("wipeServersGone()" in wipe)
        // The server is out of the store by the time its things are wiped.
        val out = app.substringAfter("fun signOut(").substringBefore("\n    }")
        assertTrue(out, out.indexOf("sessionStore.remove(") in 0 until out.indexOf("wipeSessionData()"))
    }

    @Test fun signingOutAsksFirstAndSaysWhatIsLost() {
        val card = source("ui/profile/ServersCard.kt")
        // The row under the list signed out at one tap; it asks as the one in a server's menu does.
        assertTrue("tint = c.destructive) { leaving = repo.server.id }" in card)
        assertEquals(0, Regex("""sessions\.signOut\(\)""").findAll(card).count())
        assertTrue("Text(signOutWords(unsent.size)" in card)
        assertEquals("Its messages and notifications are removed from this phone.", signOutWords(0))
        assertTrue(signOutWords(1).endsWith(" 1 message that isn't sent yet is lost."))
        assertTrue(signOutWords(3).endsWith(" 3 messages that aren't sent yet are lost."))
    }

    @Test fun whatLeadsToActivityOpensThePageItNames() {
        assertTrue("\"Saved messages\") { nav.openActivity(ceo.villa.matty.ui.activity.ActivityPage.SAVED) }" in source("ui/profile/Profile.kt"))
        for (at in listOf("ui/chat/ChatScreen.kt", "ui/home/Sidebar.kt")) assertTrue(at, "nav.openActivity(ceo.villa.matty.ui.activity.ActivityPage.THREADS)" in source(at))
        assertTrue("LaunchedEffect(nav.activityAsked) { nav.activityAsked?.let { tab = it; nav.activityAsked = null } }" in source("ui/activity/ActivityScreen.kt"))
    }
}
