package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The routes for plans, for what is on and for titles, asked of a server that keeps what it was sent. */
class PlanRoutesTest {
    private val id = "00000000000000d4"

    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<T, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runBlocking { work(VillaNetApi(server.client())) } to server.asked.single()
        }

    private fun json(text: String) = Json.parseToJsonElement(text)

    @Test
    fun planningAStreamAnswersWithItsId() {
        val (planned, asked) = asking(200, """{"ok":true,"id":"$id"}""") { it.planStream("Heat", 1_900_000_000_000, "movie", "tmdb:movie:949") }
        assertEquals(id, planned)
        assertEquals("POST" to "/plugins/$VILLANET_ID/api/v1/schedule", asked.method to asked.target)
        assertEquals("Bearer tok-alice", asked.header("authorization"))
        assertEquals(json("""{"title":"Heat","startsAt":1900000000000,"category":"movie","media":"tmdb:movie:949"}"""), json(asked.body))
    }

    @Test
    fun aPlanInOnesOwnWordsNamesNoTitle() {
        val (planned, asked) = asking(200, """{"ok":true}""") { it.planStream("Arma co-op", 5, "", null) }
        assertEquals("an answer without an id", "", planned)
        assertEquals(json("""{"title":"Arma co-op","startsAt":5,"category":""}"""), json(asked.body))
    }

    @Test
    fun aChangeNamesThePlanAndAllOfIt() {
        val (_, asked) = asking(200, """{"ok":true}""") { it.changePlan(id, "Heat", 5, "movie", null) }
        assertEquals("POST" to "/plugins/$VILLANET_ID/api/v1/schedule/edit", asked.method to asked.target)
        assertEquals("left out, the linked title goes", json("""{"id":"$id","title":"Heat","startsAt":5,"category":"movie"}"""), json(asked.body))
    }

    @Test
    fun cancellingNamesThePlanAlone() {
        val (_, asked) = asking(200, """{"ok":true}""") { it.cancelPlan(id) }
        assertEquals("POST" to "/plugins/$VILLANET_ID/api/v1/schedule/remove", asked.method to asked.target)
        assertEquals(json("""{"id":"$id"}"""), json(asked.body))
    }

    @Test
    fun aRefusalKeepsTheServersSentence() {
        FakePluginServer { FakePluginServer.Answer(400, """{"error":"you already have three planned; remove one first"}""") }.use { server ->
            val e = runCatching { runBlocking { VillaNetApi(server.client()).planStream("Heat", 5, "", null) } }.exceptionOrNull() as VillaNetException
            assertEquals("you already have three planned; remove one first", e.serverMessage)
        }
    }

    @Test
    fun whatIsOnIsReadSaidAndTakenDown() {
        val body = """{"nowPlaying":{"category":"game","title":"ELDEN RING","media":{"ref":"steam:1245620","kind":"game","title":"ELDEN RING","year":"2022","overview":"Rise.","facts":"Action RPG","link":"https://store.steampowered.com/app/1245620/","source":"Steam"}}}"""
        val (read, first) = asking(200, body) { it.onNow() }
        assertEquals("GET" to "/plugins/$VILLANET_ID/api/v1/nowplaying", first.method to first.target)
        assertEquals("Action RPG", read?.media?.facts)
        assertEquals("Steam", titleLinkOf(read?.media?.link.orEmpty())?.name)
        assertNull("nothing said", asking(200, """{"nowPlaying":null}""") { it.onNow() }.first)

        val (said, second) = asking(200, body) { it.sayOnNow("game", "ELDEN RING", "steam:1245620") }
        assertEquals("ELDEN RING", said?.title)
        assertEquals("POST", second.method)
        assertEquals(json("""{"category":"game","title":"ELDEN RING","media":"steam:1245620"}"""), json(second.body))

        val (_, third) = asking(200, "{}") { it.takeOnNowDown() }
        assertEquals("DELETE" to "/plugins/$VILLANET_ID/api/v1/nowplaying", third.method to third.target)
    }

    @Test
    fun aSearchSendsTheKindAndTheWordsOnly() {
        val (titles, asked) = asking(200, """{"results":[{"ref":"igdb:119133","kind":"game","title":"Elden Ring","year":"2022","label":"Game"}],"incomplete":"Steam"}""") { it.searchTitles("game", "elden \"ring\"") }
        assertEquals("POST" to "/plugins/$VILLANET_ID/api/v1/media/search", asked.method to asked.target)
        // The route refuses a body with anything else in it.
        assertEquals(json("""{"kind":"game","q":"elden \"ring\""}"""), json(asked.body))
        assertEquals(VnTitles(listOf(VnTitle("igdb:119133", "game", "Elden Ring", "2022", "Game")), incomplete = "Steam"), titles)
        val (off, _) = asking(200, """{"results":[],"unavailable":"Movies cannot be looked up here."}""") { it.searchTitles("movie", "heat") }
        assertEquals("Movies cannot be looked up here.", off.unavailable)
    }

    @Test
    fun aSearchGivenUpDoesNotWaitForItsAnswer() {
        val held = CountDownLatch(1)
        val out = CompletableDeferred<Unit>()
        FakePluginServer { out.complete(Unit); held.await(20, TimeUnit.SECONDS); FakePluginServer.Answer(200, "{}") }.use { server ->
            runBlocking {
                val job = launch(Dispatchers.Default) { VillaNetApi(server.client()).searchTitles("movie", "heat") }
                out.await()
                // The answer is still held back: only a call given up on the wire ends this soon.
                withTimeout(5_000) { job.cancelAndJoin() }
                assertTrue(job.isCancelled)
            }
            held.countDown()
        }
    }

    @Test
    fun aTitlesPictureIsThePluginsOwn() {
        FakePluginServer { FakePluginServer.Answer(404) }.use { server ->
            assertEquals("${server.origin}/plugins/$VILLANET_ID/api/v1/media/image?ref=tmdb%3Amovie%3A949&size=cover", VillaNetApi(server.client()).mediaImageUrl("tmdb:movie:949", "cover"))
        }
    }
}
