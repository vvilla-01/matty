package ceo.villa.matty

import ceo.villa.matty.data.giphy.GifFeed
import ceo.villa.matty.data.giphy.GifView
import ceo.villa.matty.data.giphy.GiphyAnswer
import ceo.villa.matty.data.giphy.GiphyClient
import ceo.villa.matty.data.giphy.GiphyFetcher
import ceo.villa.matty.data.giphy.GiphyLimited
import ceo.villa.matty.data.giphy.OkHttpGiphyFetcher
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.yield
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume

/**
 * The GIF picker asks Giphy as little as it can. Every request is counted by a fake fetcher under
 * a real [GiphyClient], and time is a clock the test moves (the search's wait and the cool-down).
 */
class GifFeedTest {
    /** Time that moves only when the test says so. */
    private class Clock {
        var now = 0L
        private val sleepers = mutableListOf<Pair<Long, CancellableContinuation<Unit>>>()

        suspend fun sleep(ms: Long) = suspendCancellableCoroutine<Unit> { c ->
            val s = (now + ms) to c
            sleepers += s
            c.invokeOnCancellation { sleepers.remove(s) }
        }

        fun advance(ms: Long) {
            now += ms
            val due = sleepers.filter { it.first <= now }
            sleepers.removeAll(due)
            due.forEach { it.second.resume(Unit) }
        }
    }

    /** Giphy as the test wants it: [totals] per search ("" for trending), 10,000 otherwise. */
    private class FakeGiphy {
        val urls = mutableListOf<HttpUrl>()
        val totals = mutableMapOf<String, Int>()
        /** Searches whose every page comes back with this many, whatever the total. */
        val shortPages = mutableMapOf<String, Int>()
        var codeFor: (HttpUrl) -> Int = { 200 }
        /** Holds every call until completed. */
        var hold: CompletableDeferred<Unit>? = null
        /** Holds only the calls for one search ("" for trending) until completed. */
        val holds = mutableMapOf<String, CompletableDeferred<Unit>>()
        var cancelled = 0

        val searches get() = urls.filter { it.encodedPath.endsWith("/search") }
        val trendings get() = urls.filter { it.encodedPath.endsWith("/trending") }

        suspend fun get(url: String): GiphyAnswer {
            val u = url.toHttpUrl()
            urls += u
            val q = u.queryParameter("q") ?: ""
            (holds[q] ?: hold)?.let {
                try { it.await() } catch (e: CancellationException) { cancelled++; throw e }
            }
            val code = codeFor(u)
            if (code != 200) return GiphyAnswer(code, """{"message":"no"}""")
            val total = totals[q] ?: 10_000
            val offset = u.queryParameter("offset")!!.toInt()
            val limit = u.queryParameter("limit")!!.toInt()
            val n = shortPages[q] ?: minOf(limit, maxOf(0, total - offset))
            val data = (0 until n).joinToString(",") { """{"id":"$q-${offset + it}","title":"GIF ${offset + it}"}""" }
            return GiphyAnswer(200, """{"data":[$data],"pagination":{"total_count":$total,"count":$n,"offset":$offset}}""")
        }
    }

    private val clock = Clock()
    private val giphy = FakeGiphy()
    private var typedKey = ""
    private var chat: ceo.villa.matty.data.api.MattermostClient? = null
    private val lines = mutableListOf<String>()
    private val dropped = mutableListOf<String>()
    private val client = GiphyClient(
        GiphyFetcher { giphy.get(it) }, settingsKey = { typedKey }, now = { clock.now },
        log = { lines += it }, decodeOn = EmptyCoroutineContext,
    )

    private fun test(block: suspend CoroutineScope.(sheet: () -> GifFeed) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job())
        try {
            block(scope) { GifFeed(client, { chat }, { "test-key" }, scope, lang = "fr", sleep = { clock.sleep(it) }, onDrop = { dropped += it }) }
        } finally {
            scope.cancel()
        }
    }

    private suspend fun settle() = repeat(50) { yield() }

    private fun HttpUrl.offset() = queryParameter("offset")!!.toInt()

    @Test
    fun openingAsksForTrendingOnce50AtATime() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        assertEquals(1, giphy.urls.size)
        val u = giphy.trendings.single()
        assertEquals("50", u.queryParameter("limit"))
        assertEquals("g", u.queryParameter("rating"))
        assertEquals(0, u.offset())
        assertEquals(50, feed.view.value.gifs!!.size)
    }

    @Test
    fun typingAPhraseAt300MsAKeyMakesOneSearch() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        val phrase = "happy birthday"
        for (i in 1..phrase.length) {
            feed.type(phrase.take(i))
            settle()
            // A word ends with a longer pause, still under the wait.
            clock.advance(if (phrase[i - 1] == ' ') 650 else 300)
            settle()
        }
        assertTrue("nothing searched while typing", giphy.searches.isEmpty())
        clock.advance(GifFeed.DEBOUNCE_MS)
        settle()
        assertEquals(1, giphy.searches.size)
        assertEquals("happy birthday", giphy.searches.single().queryParameter("q"))
        assertEquals("happy birthday", feed.view.value.query)
    }

    @Test
    fun aQueryUnderTwoCharactersIsNeverSearched() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        feed.type("a")
        clock.advance(5_000)
        settle()
        feed.search(" a ")
        settle()
        assertTrue(giphy.searches.isEmpty())
        assertEquals("", feed.view.value.query)
    }

    @Test
    fun clearingTheBoxShowsTrendingAgainWithoutACall() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        assertEquals(2, giphy.urls.size)
        feed.type("")
        settle()
        assertEquals(2, giphy.urls.size)
        assertEquals("", feed.view.value.query)
        assertEquals(50, feed.view.value.gifs!!.size)
    }

    @Test
    fun theSameSearchIsNeverAskedTwice() = test { sheet ->
        val feed = sheet()
        feed.search("Cats")
        settle()
        feed.type("cats ")
        feed.type("  CATS")
        feed.search("cats")
        clock.advance(2_000)
        settle()
        assertEquals(1, giphy.searches.size)
        feed.search("dogs")
        settle()
        feed.type("cats")
        settle()
        assertEquals("an earlier search comes back without a call", 2, giphy.searches.size)
        assertEquals("cats", feed.view.value.query)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
    }

    @Test
    fun theSearchKeySearchesAtOnce() = test { sheet ->
        val feed = sheet()
        feed.type("cats")
        settle()
        assertTrue(giphy.searches.isEmpty())
        feed.search("cats")
        settle()
        assertEquals(1, giphy.searches.size)
        clock.advance(GifFeed.DEBOUNCE_MS)
        settle()
        assertEquals("the waiting search was the same one", 1, giphy.searches.size)
    }

    @Test
    fun aNewerSearchCancelsTheCallInFlight() = test { sheet ->
        val feed = sheet()
        giphy.hold = CompletableDeferred()
        feed.search("cats")
        settle()
        assertEquals(1, giphy.urls.size)
        feed.type("dogs")
        settle()
        assertEquals(1, giphy.cancelled)
        giphy.hold = null
        clock.advance(GifFeed.DEBOUNCE_MS)
        settle()
        assertEquals("dogs", feed.view.value.query)
        assertEquals("dogs-0", feed.view.value.gifs!!.first().id)
    }

    @Test
    fun theSameSearchInFlightIsNotAskedAgain() = test { sheet ->
        val feed = sheet()
        val held = CompletableDeferred<Unit>()
        giphy.hold = held
        feed.search("cats")
        settle()
        feed.type("cats ")
        settle()
        feed.open("cats")
        settle()
        feed.search("Cats")
        settle()
        clock.advance(GifFeed.DEBOUNCE_MS)
        settle()
        held.complete(Unit)
        settle()
        assertEquals(1, giphy.urls.size)
        assertEquals(0, giphy.cancelled)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
    }

    @Test
    fun trendingsFirstPageFinishesWhenASearchStartsBeforeItAnswers() = test { sheet ->
        val feed = sheet()
        val held = CompletableDeferred<Unit>()
        giphy.hold = held
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        assertEquals("trending's call is not cancelled for the search", 0, giphy.cancelled)
        held.complete(Unit)
        settle()
        assertEquals("cats", feed.view.value.query)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
        feed.type("")
        settle()
        assertEquals(listOf("trending", "search"), giphy.urls.map { it.encodedPath.substringAfterLast('/') })
        assertEquals("", feed.view.value.query)
        assertEquals(50, feed.view.value.gifs!!.size)
    }

    @Test
    fun clearingTheBoxWhileTrendingLoadsWaitsForThatCall() = test { sheet ->
        val feed = sheet()
        val held = CompletableDeferred<Unit>()
        giphy.hold = held
        feed.open("")
        settle()
        feed.type("cats")
        settle()
        feed.type("")
        settle()
        assertNull("trending still loading", feed.view.value.gifs)
        held.complete(Unit)
        settle()
        assertEquals(1, giphy.urls.size)
        assertEquals(50, feed.view.value.gifs!!.size)
    }

    @Test
    fun trendingsLateAnswerIsNotShownWhileASearchIsWanted() = test { sheet ->
        val feed = sheet()
        val trending = CompletableDeferred<Unit>()
        giphy.holds[""] = trending
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        assertEquals("cats", feed.view.value.query)
        assertEquals(50, feed.view.value.gifs!!.size)
        giphy.codeFor = { if (it.encodedPath.endsWith("/trending")) 500 else 200 }
        trending.complete(Unit)
        settle()
        assertEquals("the search stays shown", "cats", feed.view.value.query)
        assertEquals(50, feed.view.value.gifs!!.size)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
        assertFalse(feed.view.value.failed)
        assertNull(feed.view.value.error)
        giphy.codeFor = { 200 }
        feed.type("")
        settle()
        assertEquals("trending failed, so clearing the box asks for it again", 2, giphy.trendings.size)
        assertEquals("", feed.view.value.query)
        assertEquals(50, feed.view.value.gifs!!.size)
    }

    @Test
    fun trendingsLateSuccessIsKeptButNotShownWhileASearchIsWanted() = test { sheet ->
        val feed = sheet()
        val trending = CompletableDeferred<Unit>()
        giphy.holds[""] = trending
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        assertEquals("cats", feed.view.value.query)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
        trending.complete(Unit)
        settle()
        assertEquals("the search stays shown", "cats", feed.view.value.query)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
        feed.search("cats")
        settle()
        assertEquals("cats", feed.view.value.query)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
        assertEquals(2, giphy.urls.size)
        feed.type("")
        settle()
        assertEquals("trending was kept, so clearing the box asks nothing", 2, giphy.urls.size)
        assertEquals("", feed.view.value.query)
        assertEquals("-0", feed.view.value.gifs!!.first().id)
    }

    @Test
    fun clearingTheBoxAfterASearchShowsTrendingLoadingUntilItsCallAnswers() = test { sheet ->
        val feed = sheet()
        val trending = CompletableDeferred<Unit>()
        giphy.holds[""] = trending
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        assertEquals("cats", feed.view.value.query)
        assertEquals(50, feed.view.value.gifs!!.size)
        feed.type("")
        settle()
        assertEquals("", feed.view.value.query)
        assertNull("trending still loading, not the search's results", feed.view.value.gifs)
        trending.complete(Unit)
        settle()
        assertEquals(2, giphy.urls.size)
        assertEquals("", feed.view.value.query)
        assertEquals("-0", feed.view.value.gifs!!.first().id)
    }

    @Test
    fun aFailedFirstPageIsAskedAgainByTheSearchKeyNotByShowingTheTab() = test { sheet ->
        val feed = sheet()
        giphy.codeFor = { 500 }
        feed.open("")
        settle()
        assertEquals(GifFeed.FAILED_SENTENCE, feed.view.value.error)
        assertTrue("the failure offers Try again", feed.view.value.failed)
        assertFalse(feed.view.value.limited)
        repeat(3) { feed.open(""); settle() }
        assertEquals("going to Emoji and back asks nothing", 1, giphy.urls.size)
        giphy.codeFor = { 200 }
        feed.search("")
        settle()
        assertEquals(2, giphy.urls.size)
        assertFalse(feed.view.value.failed)
        assertEquals(50, feed.view.value.gifs!!.size)

        giphy.codeFor = { 500 }
        feed.search("cats")
        settle()
        assertTrue(feed.view.value.failed)
        assertFalse(feed.view.value.limited)
        repeat(3) { feed.open("cats"); settle() }
        assertEquals(3, giphy.urls.size)
        giphy.codeFor = { 200 }
        feed.search("cats")
        settle()
        assertEquals(4, giphy.urls.size)
        assertEquals("cats-0", feed.view.value.gifs!!.first().id)
    }

    @Test
    fun trendingAndTheLast12SearchesAreKept() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        for (i in 0..12) {
            feed.search("q$i")
            settle()
        }
        assertEquals(listOf("q0"), dropped)
        val asked = giphy.urls.size
        feed.type("")
        settle()
        for (i in 1..12) {
            feed.search("q$i")
            settle()
        }
        assertEquals("trending and the last 12 come back without a call", asked, giphy.urls.size)
        feed.search("q0")
        settle()
        assertEquals("the oldest search was let go", asked + 1, giphy.urls.size)
        assertEquals(listOf("q0", "q1"), dropped)
    }

    @Test
    fun the45ResultSearchStopsAfterItsFirstPage() = test { sheet ->
        val feed = sheet()
        giphy.totals["party"] = 45
        feed.search("party")
        settle()
        repeat(3) { feed.more(); settle() }
        assertEquals(1, giphy.searches.size)
        assertEquals(45, feed.view.value.gifs!!.size)
    }

    @Test
    fun pagingStopsAtTheTotalAndAtAShortPage() = test { sheet ->
        val feed = sheet()
        giphy.totals["cats"] = 120
        feed.search("cats")
        settle()
        repeat(5) { feed.more(); settle() }
        assertEquals(listOf(0, 50, 100), giphy.searches.map { it.offset() })
        assertEquals(120, feed.view.value.gifs!!.size)

        giphy.shortPages["dogs"] = 30
        feed.search("dogs")
        settle()
        repeat(3) { feed.more(); settle() }
        assertEquals(1, giphy.searches.count { it.queryParameter("q") == "dogs" })
    }

    @Test
    fun pagingStopsAtGiphysTotalOnAFullPage() = test { sheet ->
        val feed = sheet()
        giphy.totals["cats"] = 100
        feed.search("cats")
        settle()
        repeat(5) { feed.more(); settle() }
        assertEquals(listOf(0, 50), giphy.searches.map { it.offset() })
        assertEquals(100, feed.view.value.gifs!!.size)
    }

    @Test
    fun pagingStopsAtGiphysHighestOffsets() = test { sheet ->
        val feed = sheet()
        giphy.totals[""] = 1_000_000
        feed.open("")
        settle()
        repeat(30) { feed.more(); settle() }
        assertEquals((0..450 step 50).toList(), giphy.trendings.map { it.offset() })

        giphy.totals["cats"] = 1_000_000
        feed.search("cats")
        settle()
        repeat(150) { feed.more(); settle() }
        assertEquals((0..4950 step 50).toList(), giphy.searches.map { it.offset() })
    }

    @Test
    fun everyPageOfASearchHasTheSameLanguageAndRating() = test { sheet ->
        val feed = sheet()
        feed.search("cats")
        settle()
        repeat(2) { feed.more(); settle() }
        assertEquals(3, giphy.searches.size)
        giphy.searches.forEach {
            assertEquals("fr", it.queryParameter("lang"))
            assertEquals("g", it.queryParameter("rating"))
            assertEquals("50", it.queryParameter("limit"))
        }
    }

    @Test
    fun aFailedPageIsNotAskedForAgainByScrolling() = test { sheet ->
        val feed = sheet()
        giphy.codeFor = { if (it.offset() == 50) 500 else 200 }
        feed.search("cats")
        settle()
        repeat(4) { feed.more(); settle() }
        assertEquals(listOf(0, 50), giphy.searches.map { it.offset() })
        assertEquals(50, feed.view.value.gifs!!.size)
        assertEquals(GifFeed.FAILED_SENTENCE, feed.view.value.error)
    }

    @Test
    fun aLimitStopsEveryCallWithThatKeyForTheCoolDown() = test { sheet ->
        giphy.codeFor = { 429 }
        val feed = sheet()
        feed.search("cats")
        settle()
        assertEquals(1, giphy.urls.size)
        assertEquals(GifFeed.LIMIT_SENTENCE, feed.view.value.error)
        assertEquals(emptyList<Any>(), feed.view.value.gifs)
        assertTrue("a limited search offers no Try again", feed.view.value.failed && feed.view.value.limited)
        feed.search("dogs")
        settle()
        val again = sheet()
        again.open("")
        settle()
        assertEquals("a new sheet during the cool-down makes no call", 1, giphy.urls.size)
        assertEquals(GifFeed.LIMIT_SENTENCE, again.view.value.error)
        assertTrue("limited trending offers no Try again", again.view.value.failed && again.view.value.limited)

        clock.advance(GiphyClient.FIRST_COOL_MS)
        sheet().open("")
        settle()
        assertEquals(2, giphy.urls.size)
        // Limited again: twice as long.
        clock.advance(GiphyClient.FIRST_COOL_MS)
        sheet().open("")
        settle()
        assertEquals(2, giphy.urls.size)
        clock.advance(GiphyClient.FIRST_COOL_MS)
        giphy.codeFor = { 200 }
        val back = sheet()
        back.open("")
        settle()
        assertEquals(3, giphy.urls.size)
        assertNull(back.view.value.error)
    }

    @Test
    fun theCoolDownDoublesUpTo30MinutesAndAWorkingAnswerResetsIt() = runBlocking {
        giphy.codeFor = { 429 }
        val steps = mutableListOf<Long>()
        repeat(7) {
            try {
                client.page(null, "k", null, 0, "fr")
                fail("limited")
            } catch (e: GiphyLimited) {
                steps += e.msLeft / 60_000
                clock.advance(e.msLeft)
            }
        }
        assertEquals(listOf(2L, 4L, 8L, 16L, 30L, 30L, 30L), steps)
        giphy.codeFor = { 200 }
        client.page(null, "k", null, 0, "fr")
        giphy.codeFor = { 429 }
        try { client.page(null, "k", null, 0, "fr"); fail("limited") } catch (e: GiphyLimited) { assertEquals(2L, e.msLeft / 60_000) }
    }

    @Test
    fun theCoolDownIsPerKeyAndEndsWhenTheKeyInSettingsChanges() = runBlocking {
        giphy.codeFor = { if (it.queryParameter("api_key") == "server-key") 429 else 200 }
        try { client.page(null, "server-key", null, 0, "fr"); fail("limited") } catch (_: GiphyLimited) {}
        assertEquals(1, giphy.urls.size)
        try { client.page(null, "server-key", null, 0, "fr"); fail("cooling") } catch (_: GiphyLimited) {}
        assertEquals("cooling: no call", 1, giphy.urls.size)
        client.page(null, "other-server-key", null, 0, "fr")
        assertEquals("another key is not cooling", 2, giphy.urls.size)
        typedKey = "own-key"
        client.page(null, "own-key", null, 0, "fr")
        assertEquals(3, giphy.urls.size)
        typedKey = ""
        giphy.codeFor = { 200 }
        client.page(null, "server-key", null, 0, "fr")
        assertEquals("the key in Settings changed: the cool-down ended", 4, giphy.urls.size)
    }

    @Test
    fun showingTheTabAgainAsksNothing() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        feed.open("cats")
        settle()
        assertEquals(2, giphy.urls.size)
    }

    @Test
    fun resultsAreKeptOnlyWhileTheSheetIsOpen() = test { sheet ->
        sheet().open("")
        settle()
        sheet().open("")
        settle()
        assertEquals(2, giphy.trendings.size)
    }

    @Test
    fun eachRequestIsCountedInTheLogWithoutTheKeyOrTheSearch() = test { sheet ->
        val feed = sheet()
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        feed.more()
        settle()
        assertEquals(
            listOf("Giphy request 1: trending at offset 0", "Giphy request 2: search at offset 0", "Giphy request 3: search at offset 50"),
            lines,
        )
        assertEquals(3, client.requests)
        assertFalse(lines.any { "test-key" in it || "cats" in it })
    }

    @Test
    fun onceTheServerIsAskedWhatWasFoundGoesAndWhatIsShownIsAskedForAgain() = test { sheet ->
        val feed = sheet()
        feed.serverTookOver()
        settle()
        assertEquals("a sheet whose GIF tab was never open asks for nothing", 0, giphy.urls.size)
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        dropped.clear()
        feed.serverTookOver()
        assertNull("nothing of the old answer is left on screen", feed.view.value.gifs)
        settle()
        assertEquals(50, feed.view.value.gifs!!.size)
        assertEquals(2, giphy.searches.size)
        assertEquals(1, giphy.trendings.size)
        assertEquals(setOf("", "cats"), dropped.toSet())
        feed.open("")
        settle()
        assertEquals("trending isn't shown from before either", 2, giphy.trendings.size)
    }

    @Test
    fun aPageUnderWayWhenTheServerTakesOverShowsNothingOfTheOldAnswer() = test { sheet ->
        val feed = sheet()
        feed.search("cats")
        settle()
        giphy.hold = CompletableDeferred()
        feed.more()
        settle()
        feed.serverTookOver()
        settle()
        assertEquals(1, giphy.cancelled)
        assertNull(feed.view.value.gifs)
        giphy.hold!!.complete(Unit)
        settle()
        assertEquals(50, feed.view.value.gifs!!.size)
        // Trending's first page, which no search ends, is ended too.
        giphy.hold = CompletableDeferred()
        feed.open("")
        settle()
        feed.serverTookOver()
        settle()
        assertEquals(2, giphy.cancelled)
        assertEquals(2, giphy.trendings.size)
    }

    @Test
    fun aServerThatLeavesHasNobodyAskGiphyByThemselves() = test { sheet ->
        val feed = sheet()
        feed.serverLeft()
        feed.open("")
        settle()
        feed.search("cats")
        settle()
        giphy.hold = CompletableDeferred()
        feed.more()
        settle()
        val before = giphy.urls.size
        dropped.clear()
        feed.serverLeft()
        settle()
        assertEquals("the page under way is ended, and shows nothing of the old answer", 1, giphy.cancelled)
        assertEquals(GifView("cats", emptyList(), GifFeed.LEFT_SENTENCE, failed = true), feed.view.value)
        assertEquals("and nothing is asked", before, giphy.urls.size)
        assertEquals(setOf("", "cats"), dropped.toSet())
        giphy.hold = null
        // Trying again asks. So does the server coming back, by itself.
        feed.search("cats")
        settle()
        assertEquals(50, feed.view.value.gifs!!.size)
        feed.serverLeft()
        feed.serverTookOver()
        settle()
        assertEquals(50, feed.view.value.gifs!!.size)
        assertEquals(before + 2, giphy.urls.size)
    }

    @Test
    fun aSearchThatHearsThatTheServerLeftGoesOnByItself() = test { sheet ->
        val feed = sheet()
        for ((text, q) in listOf("" to "", "cats" to "cats")) {
            giphy.hold = CompletableDeferred()
            val before = giphy.urls.size
            feed.search(text)
            settle()
            feed.serverLeft()
            settle()
            assertNull(feed.view.value.gifs)
            giphy.hold!!.complete(Unit)
            settle()
            assertEquals(q, feed.view.value.query)
            assertEquals(50, feed.view.value.gifs!!.size)
            assertEquals("asked once, not again", before + 1, giphy.urls.size)
        }
        assertEquals(0, giphy.cancelled)
    }

    @Test
    fun startingOverWhileTypingStillWaitsForTheTypingToStop() = test { sheet ->
        val feed = sheet()
        feed.type("cats")
        settle()
        feed.serverTookOver()
        settle()
        assertEquals(0, giphy.urls.size)
        clock.advance(700)
        settle()
        assertEquals(1, giphy.searches.size)
    }

    @Test
    fun theRequestLogIsWrittenOnlyInDebugBuilds() {
        val source = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
            .map { java.io.File(it, "app/src/main/java/ceo/villa/matty/data/giphy/GiphyClient.kt") }.first { it.isFile }.readText()
        assertTrue(source.contains("log: (String) -> Unit = { if (BuildConfig.DEBUG) Log.d(\"Matty\", it) }"))
        assertEquals("the only Log call is the guarded one", 1, Regex("""Log\.""").findAll(source).count())
    }

    @Test
    fun theRealCallIsCancelledWithItsCoroutine() = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val asked = CountDownLatch(1)
            val hungUp = CountDownLatch(1)
            thread(isDaemon = true) {
                server.accept().use { s ->
                    val input = s.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) break
                        head.append(b.toChar())
                    }
                    asked.countDown()
                    // Never answers; the client hanging up ends the read.
                    try { while (input.read() >= 0) Unit } catch (_: Exception) {}
                    hungUp.countDown()
                }
            }
            val fetcher = OkHttpGiphyFetcher(OkHttpClient())
            val job = launch(start = CoroutineStart.UNDISPATCHED) { fetcher.get("http://127.0.0.1:${server.localPort}/v1/gifs/trending") }
            assertTrue("the request arrived", asked.await(5, TimeUnit.SECONDS))
            job.cancel()
            assertTrue("the call was cancelled, not left running", hungUp.await(5, TimeUnit.SECONDS))
            job.join()
        }
    }
}
