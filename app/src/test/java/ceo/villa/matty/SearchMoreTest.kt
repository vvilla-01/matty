package ceo.villa.matty

import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.repo.SearchPage
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.chat.MorePosts
import ceo.villa.matty.ui.chat.SearchKept
import ceo.villa.matty.ui.chat.stillThere
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** A search goes on page after page until the server has none left, of the same words in the same place. */
class SearchMoreTest {
    private fun posts(vararg ids: String) = ids.map { Post(id = it) }
    private fun page(vararg ids: String) = SearchPage(posts(*ids), last = ids.isEmpty())
    private val why: (Throwable) -> String = { "Couldn't load more: ${it.message}" }
    private fun List<Post>?.ids() = this?.map { it.id }

    @Test fun theNextPageComesBehindWhatIsHeld() = runBlocking {
        val more = MorePosts()
        assertTrue("nothing was searched yet", more.ended)
        more.after(posts("a", "b"))
        assertFalse(more.ended)
        val asked = ArrayList<Int>()
        val next = more.load(posts("a", "b"), why) { asked += it; page("b", "c") }
        assertEquals("a message already there isn't shown twice", listOf("a", "b", "c"), next.ids())
        more.load(next!!, why) { asked += it; page("d") }
        assertEquals(listOf(1, 2), asked)
    }

    @Test fun onlyAnEmptyPageIsTheEnd() = runBlocking {
        val more = MorePosts()
        more.after(posts("a"))
        assertEquals("fewer than were asked for", listOf("a", "b"), more.load(posts("a"), why) { page("b") }.ids())
        assertFalse(more.ended)
        assertNull(more.load(posts("a", "b"), why) { page() })
        assertTrue(more.ended)
        assertNull(more.load(posts("a", "b"), why) { error("not asked again") })
        assertNull(more.failed)
        more.after(emptyList())
        assertTrue("nothing found at all", more.ended)
    }

    @Test fun aPageOfOnlyKnownMessagesIsFollowedByTheNextOne() = runBlocking {
        val more = MorePosts()
        more.after(posts("a"))
        var asked = 0
        assertEquals(listOf("a", "z"), more.load(posts("a"), why) { asked++; if (it < 3) page("a") else page("z") }.ids())
        assertEquals(3, asked)
        asked = 0
        assertNull(more.load(posts("a"), why) { asked++; page("a") })
        assertTrue("but not for ever", asked in 2..10)
        assertFalse(more.loading)
    }

    @Test fun aFailureKeepsTheListAndCanBeTriedAgain() = runBlocking {
        val more = MorePosts()
        more.after(posts("a"))
        assertNull(more.load(posts("a"), why) { throw IOException("offline") })
        assertEquals("Couldn't load more: offline", more.failed)
        assertFalse(more.loading || more.ended)
        var asked = 0
        assertEquals(listOf("a", "b"), more.load(posts("a"), why) { asked = it; page("b") }.ids())
        assertEquals("the same page", 1, asked)
        assertNull(more.failed)
    }

    @Test fun aPageOfAnOlderSearchIsDropped() = runBlocking {
        val more = MorePosts()
        more.after(posts("a"))
        val gate = CompletableDeferred<SearchPage>()
        var got: List<Post>? = posts("untouched")
        val job = launch(start = CoroutineStart.UNDISPATCHED) { got = more.load(posts("a"), why) { gate.await() } }
        assertTrue(more.loading)
        assertNull("one at a time", more.load(posts("a"), why) { error("not asked") })
        more.after(posts("n"))
        gate.complete(page("b"))
        job.join()
        assertNull(got)
        assertFalse(more.ended)
        assertEquals("the new search starts at its own second page", listOf("n", "1"), more.load(posts("n"), why) { page("$it") }.ids())
    }

    @Test fun thePagesAreOfWhatWasSearchedNotOfWhatWasTypedSince() = runBlocking {
        val p = SearchKept.Page("", "c1")
        p.query = "marmalade"
        p.search("marmalade", why) { posts("a") }
        p.query = "marmalade and"
        p.channelId = null
        val asked = ArrayList<String>()
        p.loadMore(why) { words, n, channel -> asked += "$words $n $channel"; page("b") }
        assertEquals(listOf("marmalade 1 c1"), asked)
        assertEquals(listOf("a", "b"), p.results.ids())
        p.search("tea", why) { posts("t") }
        p.loadMore(why) { words, n, channel -> asked += "$words $n $channel"; page("u") }
        assertEquals("tea 1 null", asked.last())
        p.search("tea", why) { throw IOException("offline") }
        p.loadMore(why) { _, _, _ -> error("nothing to go on from") }
        assertNull(p.results)
    }

    @Test fun thePlaceIsPartOfTheRoute() {
        val kept = SearchKept()
        val here = Route.Search(channelId = "c1")
        val page = kept.page(here, listOf(here))
        assertEquals("c1", page.channelId)
        assertEquals("", page.query)
        assertEquals("nobody sees a channel's inner name", SearchKept.OnShow.Type, page.onShow())
        val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        assertFalse("Route.Search(\"in:" in File(main, "ui/home/ChannelScreens.kt").readText())
    }

    @Test fun whatIsGoneLeavesTheList() {
        val found = listOf(Post(id = "a", isPinned = true), Post(id = "b", isPinned = true), Post(id = "c", isPinned = true))
        // Deleted or unpinned from the list's own menu, or by somebody else: the list was read before that.
        // What is deleted is no longer held (the lists are of messages held a moment ago).
        val held = mapOf("a" to Post(id = "a", message = "edited", isPinned = true), "c" to Post(id = "c"))
        assertEquals(listOf("a", "c"), stillThere(found, held).ids())
        assertEquals("and as it is now", "found", stillThere(found, held).first().message.ifEmpty { "found" })
        assertEquals(listOf("a"), stillThere(found, held) { it.isPinned }.ids())
    }
}
