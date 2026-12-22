package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.TeamInvite
import ceo.villa.matty.data.api.User
import ceo.villa.matty.ui.components.PagedLoad
import ceo.villa.matty.ui.home.ChannelPerson
import ceo.villa.matty.ui.home.PastedInvite
import ceo.villa.matty.ui.home.browseMatches
import ceo.villa.matty.ui.home.browseTerm
import ceo.villa.matty.ui.home.browsed
import ceo.villa.matty.ui.home.firstLine
import ceo.villa.matty.ui.home.inviteInLink
import ceo.villa.matty.ui.home.pastedInvite
import ceo.villa.matty.ui.home.placeWords
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Finding a channel or a team to join, and invitations: only ones of this server. */
class BrowseAndInviteTest {
    private val site = "https://chat.example.test".toHttpUrl()
    private val code = "abcdefghijklmnopqrstuvwxyz"

    private fun ch(id: String, name: String, type: String = "O", team: String = "t", purpose: String = "", deleted: Long = 0) =
        Channel(id = id, teamId = team, type = type, name = id, displayName = name, purpose = purpose, deleteAt = deleted)

    @Test fun aSearchFindsNameAddressAndPurpose() {
        assertEquals("general", browseTerm(" ~general "))
        assertEquals("general", browseTerm("#general"))
        val c = ch("off-topic", "Small talk", purpose = "Anything goes")
        for (t in listOf("small", "TOPIC", "goes", "")) assertTrue(t, browseMatches(c, t))
        assertFalse(browseMatches(c, "plans"))
    }

    @Test fun ownPrivateChannelsAreFoundAndArchivedOnesAreNot() {
        val found = listOf(ch("b", "My plans"), ch("a", "Plans"), ch("old", "Plans before", deleted = 9))
        val mine = listOf(ch("a", "Plans"), ch("p", "Plans for us", "P"), ch("x", "Plans elsewhere", "P", team = "u"), ch("dm", "Plans", "D"), ch("q", "Quiet", "P"))
        assertEquals("the ones that start with it first", listOf("a", "p", "b"), browsed(found, mine, "t", "plans").map { it.id })
    }

    @Test fun anInvitationIsThisServersOwn() {
        assertEquals(TeamInvite.Id(code), inviteInLink("https://chat.example.test/signup_user_complete/?id=$code", site))
        assertEquals(TeamInvite.Id(code), inviteInLink("https://chat.example.test/signup_user_complete?id=$code&sbr=x", site))
        assertEquals(TeamInvite.Token("tok"), inviteInLink("https://chat.example.test/signup_user_complete/?d=%7B%7D&t=tok", site))
        for (no in listOf(
            "http://chat.example.test/signup_user_complete/?id=$code", "https://chat.example.test:8443/signup_user_complete/?id=$code",
            "https://evil.example/signup_user_complete/?id=$code", "https://chat.example.test@evil.example/signup_user_complete/?id=$code",
            "https://chat.example.test/team/signup_user_complete/?id=$code", "https://chat.example.test/signup_user_complete/?id=../x", "https://chat.example.test/signup_user_complete/", "not a link",
        )) assertNull(no, inviteInLink(no, site))
        assertEquals("a server that lives under a path", TeamInvite.Id(code), inviteInLink("https://x.test/chat/signup_user_complete/?id=$code", "https://x.test/chat/".toHttpUrl()))
    }

    @Test fun whatIsPastedIsReadOrSaidToBeWrong() {
        assertEquals(PastedInvite.Fits(TeamInvite.Id(code)), pastedInvite(" $code ", site))
        assertEquals("without its https", PastedInvite.Fits(TeamInvite.Id(code)), pastedInvite("chat.example.test/signup_user_complete/?id=$code", site))
        assertTrue((pastedInvite("https://other.test/signup_user_complete/?id=$code", site) as PastedInvite.Wrong).why.contains("other.test"))
        assertTrue(pastedInvite("hello", site) is PastedInvite.Wrong)
        assertTrue(pastedInvite("javascript:alert(1)", site) is PastedInvite.Wrong)
    }

    @Test fun whatSomebodyIsInAChannel() {
        val bob = User(id = "b")
        assertNull(placeWords(ChannelPerson(bob, ChannelMember(channelId = "c", schemeUser = true, schemeAdmin = false)), "me"))
        assertEquals("You, Channel admin", placeWords(ChannelPerson(bob, ChannelMember(channelId = "c", schemeAdmin = true)), "b"))
        assertEquals("Guest", placeWords(ChannelPerson(bob.copy(roles = "system_guest"), null), "me"))
    }

    @Test fun aLongTextIsNamedByItsFirstLine() {
        assertEquals("None yet", firstLine(" \n "))
        assertEquals("One", firstLine("\n One \nTwo"))
        assertEquals(91, firstLine("a".repeat(200)).length)
    }

    // ---- pages

    private val why: (Throwable) -> String = { "No: ${it.message}" }

    @Test fun pagesFollowUntilOneIsNotFull() = runBlocking {
        val all = (0 until 25).map { "i$it" }
        val list = PagedLoad<String>(10) { it }
        val load: suspend (Int) -> List<String> = { p -> all.drop(p * 10).take(10) }
        list.first(why, load = load)
        assertTrue(list.more)
        list.next(why, load); list.next(why, load)
        assertEquals(all, list.items)
        assertFalse(list.more)
        list.next(why) { error("nothing more is asked for") }
        assertNull(list.moreFailed)
    }

    @Test fun aPageThatDoesNotComeLeavesTheRest() = runBlocking {
        val list = PagedLoad<Int>(2) { "$it" }
        list.first(why) { listOf(1, 2) }
        list.next(why) { throw IOException("offline") }
        assertEquals(listOf(1, 2), list.items)
        assertEquals("No: offline", list.moreFailed)
        list.next(why) { listOf(2, 3) }
        assertEquals("one that moved a page isn't there twice", listOf(1, 2, 3), list.items)
        assertNull(list.moreFailed)
        list.first(why) { throw IOException("offline") }
        assertNull("a failure is never an empty list", list.items)
        assertEquals("No: offline", list.failed)
    }

    @Test fun aPageAskedForBeforeANewSearchIsDropped() = runBlocking {
        val list = PagedLoad<Int>(2) { "$it" }
        list.first(why) { listOf(1, 2) }
        val late = CompletableDeferred<List<Int>>()
        val old = launch(start = CoroutineStart.UNDISPATCHED) { list.next(why) { late.await() } }
        list.first(why, paged = false) { listOf(7, 8) }
        late.complete(listOf(3, 4))
        old.join()
        assertEquals(listOf(7, 8), list.items)
        assertFalse("a search is all there is", list.more)
    }
}
