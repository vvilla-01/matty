package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.TitleLookup
import ceo.villa.matty.plugins.villanet.TitleSearch
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnTitle
import ceo.villa.matty.plugins.villanet.VnTitles
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The title box's searches: what is asked, how often, and what is shown of it. The clock is the test's own. */
class TitleSearchTest {
    private var now = 0L
    private val asked = mutableListOf<Pair<String, Long>>()
    private val shown = mutableListOf<TitleLookup>()
    private val busy = mutableListOf<Boolean>()
    private var answer: suspend (kind: String, query: String) -> VnTitles = { _, q -> VnTitles(listOf(VnTitle("tmdb:movie:1", "movie", q))) }

    private val search = TitleSearch(
        ask = { kind, query -> asked += "$kind|$query" to now; answer(kind, query) },
        words = { "Couldn't look that up" }, clock = { now }, wait = { now += it },
    )

    private fun look(query: String, kind: String = "movie") = runBlocking { search.look(kind, query, { busy += it }) { shown += it } }

    @Test
    fun aSearchWaitsForTheTypingToRest() {
        look("heat")
        assertEquals(listOf("movie|heat" to TitleSearch.REST_MS), asked)
        assertEquals("heat", (shown.single() as TitleLookup.Found).titles.results.single().title)
        assertEquals("busy only while it is asked, and never left so", listOf(true, false), busy)
    }

    @Test
    fun anAnswerInHandIsNotAskedForAgain() {
        look("heat")
        look("Heat")
        assertEquals(1, asked.size)
        assertEquals(2, shown.size)
        look("heat", "game")
        assertEquals("another kind is another question", 2, asked.size)
    }

    @Test
    fun wordsThatChangeWhileTheAnswerIsOutAreNotAnswered() = runBlocking {
        val out = CompletableDeferred<Unit>()
        answer = { _, _ -> out.complete(Unit); awaitCancellation() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { search.look("movie", "hea", { busy += it }) { shown += it } }
        out.await()
        job.cancelAndJoin()
        assertTrue(shown.isEmpty())
        assertFalse(busy.last())
        answer = { _, _ -> VnTitles() }
        look("hea")
        assertEquals("the one given up is not an answer", 2, asked.size)
    }

    @Test
    fun aSourceThatWasTooSlowIsAskedOnceMore() {
        var n = 0
        answer = { _, _ -> if (n++ == 0) VnTitles(incomplete = "IGDB") else VnTitles(listOf(VnTitle("igdb:1", "game", "Heat"))) }
        look("heat", "game")
        assertEquals(2, asked.size)
        assertEquals(TitleSearch.INCOMPLETE_AGAIN_MS, asked[1].second - asked[0].second)
        assertEquals(listOf(0, 1), shown.map { (it as TitleLookup.Found).titles.results.size })
        // Once, and what is still incomplete is not kept.
        answer = { _, _ -> VnTitles(incomplete = "IGDB") }
        look("cold", "game")
        assertEquals(4, asked.size)
        look("cold", "game")
        assertEquals(6, asked.size)
    }

    @Test
    fun aKindTheServerCannotLookUpIsLeftAloneForAWhile() {
        answer = { _, _ -> VnTitles(unavailable = "Movies cannot be looked up on this server.") }
        look("heat")
        look("heat 2")
        assertEquals(1, asked.size)
        assertEquals(List(2) { TitleLookup.Off("Movies cannot be looked up on this server.") }, shown)
        now += TitleSearch.OFF_MS
        look("heat 2")
        assertEquals(2, asked.size)
    }

    @Test
    fun aFailureIsSaidAndNotKept() {
        answer = { _, _ -> throw VillaNetException("", "x", 502, "TMDB is not answering.") }
        look("heat")
        assertEquals(TitleLookup.Failed("Couldn't look that up"), shown.single())
        assertEquals(1, asked.size)
        assertFalse(busy.last())
        look("heat")
        assertEquals(2, asked.size)
    }

    @Test
    fun aPauseThePluginAsksForIsKept() {
        var n = 0
        answer = { _, _ -> if (n++ == 0) throw VillaNetException("rate_limited", "x", 429, "Slow down.", 12_000) else VnTitles(listOf(VnTitle("a", "movie", "Heat"))) }
        look("heat")
        assertEquals(2, asked.size)
        assertEquals("then, and not before, the same words are looked up", 12_000, asked[1].second - asked[0].second)
        assertTrue(shown.first() is TitleLookup.Failed && shown.last() is TitleLookup.Found)
        // One that says no time is still given one.
        n = 0
        answer = { _, _ -> if (n++ == 0) throw VillaNetException("rate_limited", "x", 429) else VnTitles() }
        look("cold")
        assertEquals(TitleSearch.LEAST_REST_MS, asked[3].second - asked[2].second)
    }

    @Test
    fun neverMoreThanThirtyInAMinute() {
        repeat(75) { look("title $it") }
        val times = asked.map { it.second }
        assertEquals(75, times.size)
        times.forEachIndexed { i, t -> assertTrue("$i", times.count { it in t until t + TitleSearch.WINDOW_MS } <= TitleSearch.MOST_A_MINUTE) }
    }

    @Test
    fun nothingOfAServerLeftIsKept() {
        look("heat")
        search.clear()
        look("heat")
        assertEquals(2, asked.size)
    }
}
