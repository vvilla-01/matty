package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.CAN_JOIN
import ceo.villa.matty.plugins.villanet.CAN_VOTE
import ceo.villa.matty.plugins.villanet.JoinPill
import ceo.villa.matty.plugins.villanet.PanelPage
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.accessAfter
import ceo.villa.matty.plugins.villanet.accessLine
import ceo.villa.matty.plugins.villanet.joinPillOf
import ceo.villa.matty.plugins.villanet.linkOffered
import ceo.villa.matty.plugins.villanet.mayDo
import ceo.villa.matty.plugins.villanet.panelPage
import ceo.villa.matty.plugins.villanet.whipShown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A reader let in because the server lets every member in, and the address streaming software
 * publishes to: what the app makes of `GET /access` from 4.8.0. The answers are written here as
 * the contract gives them, until the plugin's own fixtures for them are copied in.
 */
class VillaNetMemberTest {
    private fun access(json: String): VnAccess = MattermostJson.decodeFromString(VnAccess.serializer(), json)

    private val member = access(
        """{"access":"letIn","configured":true,"contract":4,"version":"4.8.0","name":"Matty","everybody":true,"can":["vote","join"],"whip":"https://tv.example.com/api/whip"}""",
    )
    private val watcher = access("""{"access":"letIn","configured":true,"contract":4,"version":"4.8.0","name":"Matty"}""")
    private val linked = access("""{"access":"linked","configured":true,"contract":4,"version":"4.8.0","whip":"https://tv.example.com/api/whip"}""")
    private val locked = access("""{"access":"locked","configured":true,"contract":4,"version":"4.8.0"}""")

    @Test
    fun theNewFieldsAreReadAsSent() {
        assertEquals("letIn", member.access)
        assertTrue(member.everybody)
        assertEquals(listOf("vote", "join"), member.can)
        assertEquals("https://tv.example.com/api/whip", member.whip)
        // An older plugin sends none of them: nothing is assumed.
        assertFalse(watcher.everybody)
        assertEquals(emptyList<String>(), watcher.can)
        assertEquals("", watcher.whip)
    }

    /** A link's or an unlink's answer names no version, and with it says nothing of what was learnt before: none of that is taken back. */
    @Test
    fun aLinksAnswerTakesNothingBackThatItDoesntSay() {
        val before = member.copy(gifSearch = true)
        val now = accessAfter(before, access("""{"streamKey":"x-y","access":"linked","configured":true}"""))
        assertTrue(now.linked)
        assertEquals("4.8.0" to "Matty", now.version to now.name)
        assertEquals(4, now.contract)
        assertTrue(now.gifSearch)
        assertEquals("the address to stream to stands on", "https://tv.example.com/api/whip", whipShown(now))
        // It is for a reader who may watch, and isn't kept for one who no longer may.
        assertEquals("", accessAfter(before, access("""{"access":"locked","configured":true}""")).whip)
        // An answer that says which plugin it is is the whole of it.
        val without = accessAfter(before, watcher)
        assertEquals("", without.whip)
        assertFalse(without.gifSearch)
        assertEquals("", accessAfter(null, access("""{"access":"linked","configured":true}""")).whip)
    }

    @Test
    fun aMemberLandsOnTheTabsAndIsCalledAMember() {
        assertEquals(PanelPage.Tabs, panelPage(null, member, null))
        assertEquals("Member", accessLine(member, "erin"))
        assertEquals("Watch only", accessLine(watcher, "erin"))
        assertEquals("Logged in as @alice", accessLine(linked, "alice"))
        assertEquals("Linked", accessLine(linked, null))
        assertEquals("Locked", accessLine(locked, "dave"))
        assertEquals("Not connected", accessLine(VnAccess(), "dave"))
    }

    @Test
    fun voteAndJoinFollowTheServersWord() {
        assertTrue(mayDo(member, CAN_VOTE))
        assertTrue(mayDo(member, CAN_JOIN))
        assertTrue(mayDo(member.copy(can = listOf("vote")), CAN_VOTE))
        assertFalse(mayDo(member.copy(can = listOf("vote")), CAN_JOIN))
        // Let in by the list, or by a plugin that doesn't say: watching only.
        assertFalse(mayDo(watcher, CAN_VOTE))
        assertFalse(mayDo(watcher, CAN_JOIN))
        // Linked: everything, whatever `can` says.
        assertTrue(mayDo(linked, CAN_VOTE))
        assertTrue(mayDo(linked, CAN_JOIN))
        // Locked, or not known yet: nothing, even with a `can` it was never meant to have.
        assertFalse(mayDo(locked.copy(can = listOf("vote", "join")), CAN_VOTE))
        assertFalse(mayDo(null, CAN_JOIN))
        // So a member is offered Join, a reader let in to watch is told who's going.
        assertEquals(JoinPill.Join, joinPillOf(mine = false, mayJoin = mayDo(member, CAN_JOIN), full = false, joined = false))
        assertEquals(JoinPill.Going, joinPillOf(mine = false, mayJoin = mayDo(watcher, CAN_JOIN), full = false, joined = false))
    }

    @Test
    fun theVoteJoinAndMenuControlsAskTheServersWord() {
        val ui = panelSource()
        assertTrue(ui.contains("ThumbsUpButton(cl.voted, cl.upvotes, enabled = cl.canVote && mayDo(access, CAN_VOTE), busy = voting)"))
        assertTrue(ui.contains(".clickable(enabled = card.canVote && mayDo(me, CAN_VOTE), onClickLabel = "))
        assertTrue(ui.contains("joinPillOf(mine = mine, mayJoin = mayDo(me, CAN_JOIN), full = p.full, joined = joined)"))
        // And the More menu draws by the rules above.
        val menu = ui.substring(ui.indexOf("private fun PanelMenu("), ui.indexOf("\n}\n", ui.indexOf("private fun PanelMenu(")))
        assertTrue(menu.contains("Text(accessLine(me, self?.username)"))
        assertTrue(menu.contains("whipShown(me)?.let { address ->"))
        assertTrue(menu.contains("clipboard.setText(AnnotatedString(address))"))
        assertTrue(menu.contains("if (linkOffered(me)) DropdownMenuItem("))
        // What the checks found is the small card there, never lines of text.
        assertTrue(menu.contains("MiniVerification(plugin.checks(), "))
        assertTrue(menu.contains("if (verifying) VerificationSheet(plugin.checks(), "))
        assertFalse(menu.contains("line.text"))
        assertTrue(menu.contains("LinkStreamDialog(plugin, \"Link your stream\", null) { linking = false }"))
        val page = java.io.File(generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { java.io.File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }, "MyStreamUi.kt").readText()
        assertTrue(page.substringAfter("internal fun LinkStreamDialog(").substringBefore("\n}\n").contains("LinkForm(plugin, \"Link\", onDismiss)"))
    }

    @Test
    fun aWordMattyHasNoUseForInCanChangesNothing() {
        // From 4.8.0 a member's `can` also says "awards" (which awards show beside their own name), and later plugins may say more.
        val awards = access(
            """{"access":"letIn","configured":true,"contract":4,"version":"4.8.0","name":"Matty","everybody":true,"can":["vote","join","awards","later"],"whip":"https://tv.example.com/api/whip"}""",
        )
        assertEquals(listOf("vote", "join", "awards", "later"), awards.can)
        assertTrue(mayDo(awards, CAN_VOTE))
        assertTrue(mayDo(awards, CAN_JOIN))
        assertEquals(accessLine(member, "erin"), accessLine(awards, "erin"))
        assertEquals(panelPage(null, member, null), panelPage(null, awards, null))
        assertEquals(linkOffered(member), linkOffered(awards))
        assertEquals(whipShown(member), whipShown(awards))
        // Only what it names: "awards" lets nobody vote or join.
        assertFalse(mayDo(member.copy(can = listOf("awards")), CAN_VOTE))
        assertFalse(mayDo(member.copy(can = listOf("awards")), CAN_JOIN))
    }

    @Test
    fun linkMyStreamIsOfferedToEveryReaderLetIn() {
        assertTrue(linkOffered(member))
        assertTrue("let in by the list too", linkOffered(watcher))
        assertFalse("a linked reader has Unlink", linkOffered(linked))
        assertFalse("a locked reader has the lock screen", linkOffered(locked))
        assertFalse(linkOffered(VnAccess()))
        assertFalse(linkOffered(null))
    }

    @Test
    fun theWhipAddressShowsToAReaderWhoMayWatchWhileTheServerSendsOne() {
        assertEquals("https://tv.example.com/api/whip", whipShown(member))
        assertEquals("https://tv.example.com/api/whip", whipShown(linked))
        // None sent: nothing shown.
        assertNull(whipShown(watcher))
        // Never to a reader who may not watch, whatever was sent.
        assertNull(whipShown(locked.copy(whip = "https://tv.example.com/api/whip")))
        assertNull(whipShown(VnAccess(whip = "https://tv.example.com/api/whip")))
        assertNull(whipShown(null))
        // Only an https address with nothing after its path.
        assertNull(whipShown(linked.copy(whip = "http://tv.example.com/api/whip")))
        assertNull(whipShown(linked.copy(whip = "https://user:pass@tv.example.com/api/whip")))
        assertNull(whipShown(linked.copy(whip = "https://tv.example.com/api/whip?token=abc")))
        assertNull(whipShown(linked.copy(whip = "https://tv.example.com/api/whip#abc")))
        assertNull(whipShown(linked.copy(whip = "not an address")))
        assertEquals("https://tv.example.com/api/whip", whipShown(linked.copy(whip = "  https://tv.example.com/api/whip ")))
    }
}
