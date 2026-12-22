package ceo.villa.matty

import ceo.villa.matty.data.api.Post
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.chat.SearchKept
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** A Search page keeps its words and results while a result's thread covers it, and Back finds them. */
class SearchKeptTest {
    private val found = listOf(Post(id = "p1", channelId = "c1", userId = "u-alice", message = "albatross"))

    @Test fun backFromAResultsThreadFindsTheWordsAndResults() {
        val kept = SearchKept()
        val search = Route.Search()
        val stack = mutableListOf<Route>(search)
        val page = kept.page(search, stack)
        page.query = "albatross"
        page.asked = true
        page.results = found
        page.firstItem = 3
        // The reply result opens in its thread over the page, then Back.
        stack += Route.Thread("root")
        kept.keepOnly(stack)
        stack.removeAt(stack.lastIndex)
        kept.keepOnly(stack)
        val again = kept.page(search, stack)
        assertSame(page, again)
        assertEquals("albatross", again.query)
        assertEquals(found, again.results)
        assertEquals(3, again.firstItem)
        assertEquals(SearchKept.OnShow.AsItWas, again.onShow())
    }

    @Test fun aPageOffTheStackLetsItsOwnGo() {
        val kept = SearchKept()
        val first = Route.Search()
        kept.page(first, listOf(first)).results = found
        // Back from Search, then Search opened again: an empty page.
        kept.keepOnly(emptyList())
        val second = Route.Search()
        val page = kept.page(second, listOf(second))
        assertNull(page.results)
        assertEquals("", page.query)
        // The first entry is gone even when asked for by the same words.
        assertNotSame(page, kept.page(first, listOf(second, first)))
    }

    @Test fun twoSearchPagesOnTheStackKeepTheirOwn() {
        val kept = SearchKept()
        val lower = Route.Search("#tag")
        val upper = Route.Search("#tag")
        val stack = listOf(lower, Route.Thread("root"), upper)
        kept.page(lower, stack).results = found
        assertNull(kept.page(upper, stack).results)
        assertEquals(found, kept.page(lower, stack).results)
    }

    @Test fun whatAPageDoesWhenItShows() {
        // Opened with words: it searches; opened empty: the keyboard.
        assertEquals(SearchKept.OnShow.Search, SearchKept.Page("in:town-square ").onShow())
        assertEquals(SearchKept.OnShow.Type, SearchKept.Page("").onShow())
        // Left while its search ran (nothing came back): it searches again.
        val left = SearchKept.Page("")
        left.query = "albatross"
        left.asked = true
        assertEquals(SearchKept.OnShow.Search, left.onShow())
        left.results = emptyList()
        assertEquals(SearchKept.OnShow.AsItWas, left.onShow())
    }

    @Test fun aSearchCalledOffMidwayKeepsNothing() = runBlocking {
        val page = SearchKept.Page("albatross")
        val running = launch(start = CoroutineStart.UNDISPATCHED) { page.search("albatross", { "Couldn't search" }) { awaitCancellation() } }
        // The page is left while the search runs.
        running.cancelAndJoin()
        assertNull(page.results)
        assertEquals(SearchKept.OnShow.Search, page.onShow())
    }

    @Test fun aSearchKeepsWhatItFoundAndAFailureIsNotNoResults() = runBlocking {
        val page = SearchKept.Page("albatross")
        page.search("albatross", { "Couldn't search" }) { found }
        assertEquals(found, page.results)
        page.asked = true
        page.search("albatross", { "Couldn't search: ${it.message}" }) { error("offline") }
        assertNull(page.results)
        assertEquals("Couldn't search: offline", page.failed)
        // Back on the page, it asks again.
        assertEquals(SearchKept.OnShow.Search, page.onShow())
        // An answer of nothing found is an answer, and clears the failure.
        page.search("albatross", { "Couldn't search" }) { emptyList() }
        assertEquals(emptyList<Post>(), page.results)
        assertNull(page.failed)
        assertEquals(SearchKept.OnShow.AsItWas, page.onShow())
    }

    private val screen = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
        .map { java.io.File(it, "app/src/main/java/ceo/villa/matty/ui/chat/ThreadScreen.kt") }.first { it.isFile }.readText()
        .substringAfter("fun SearchScreen(").substringBefore("\nfun SearchResult(")

    // Only the top route is drawn, so what the page holds lives with the navigator.
    @Test fun theSearchPageHoldsNothingOfItsOwn() {
        assertTrue("nav.searchKept.page(route, nav.stack)" in screen)
        assertTrue("page.onShow()" in screen)
        assertTrue("{ page.query = it }" in screen)
        assertTrue("page.search(" in screen)
        assertTrue("mutableStateOf<List<Post>?>" !in screen)
        assertTrue("mutableStateOf(initial)" !in screen)
    }

    // The list's place is kept for Back from a result; a new search would open where the old one was.
    @Test fun aNewSearchShowsItsResultsFromTheTop() {
        val run = screen.substringAfter("fun run() {").substringBefore("LaunchedEffect(Unit)")
        assertTrue("page.search(" in run)
        assertTrue(run.indexOf("list.requestScrollToItem(0)") > run.indexOf("page.search("))
        assertTrue("SearchKept.OnShow.AsItWas -> {}" in screen)
    }
}
