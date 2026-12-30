package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.giphy.GifFeed
import ceo.villa.matty.data.giphy.GifsRefused
import ceo.villa.matty.data.giphy.GiphyAnswer
import ceo.villa.matty.data.giphy.GiphyClient
import ceo.villa.matty.data.giphy.GiphyFetcher
import ceo.villa.matty.data.giphy.GiphyLimited
import ceo.villa.matty.data.giphy.GiphyPage
import ceo.villa.matty.data.giphy.PreviewsApart
import ceo.villa.matty.data.giphy.ServerGifs
import ceo.villa.matty.plugins.villanet.gifRoute
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The GIF picker while the server asks Giphy in this phone's place: who is asked what, and what is shown of the answer. */
class ServerGifsTest {
    private val site = "https://chat.example.com/mm"
    private val route = "$site/plugins/ceo.villa.matty/api/v1/gifs"
    private fun fixture(name: String) = checkNotNull(javaClass.getResourceAsStream("/villanet/$name")).bufferedReader().use { it.readText() }

    /** What the server answers; null for no connection. */
    private var server: Pair<Int, String>? = 200 to fixture("gifs-search.json")
    private val asked: MutableList<Request> = Collections.synchronizedList(ArrayList())
    private val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        asked += chain.request()
        val (code, body) = server ?: throw IOException("gone")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("-")
            .apply { if (code == 307) header("Location", "https://api.giphy.com/v1/gifs/search?api_key=k&q=cat") }
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }).build()
    private val chat = MattermostClient(site, "token", http)
    private var current: MattermostClient? = chat

    /** Giphy itself, asked from this phone. */
    private val direct = mutableListOf<HttpUrl>()
    private var now = 0L
    private val giphy = GiphyClient(
        GiphyFetcher { direct += it.toHttpUrl(); GiphyAnswer(200, GIPHYS_OWN) }, now = { now }, log = {},
    )

    private fun search(q: String? = "Tired cat"): GiphyPage = runBlocking { giphy.page(current, "the-key", q, 0, "fr") }
    private fun offered() = chat.gifs.offered(gifRoute(chat))

    private fun refusal(): Exception = try {
        search()
        error("an answer")
    } catch (e: IOException) {
        e
    }

    @Test
    fun theServerIsAskedInGiphysPlace() {
        offered()
        val page = search()
        val one = asked.single()
        assertEquals("$route/search?api_key=the-key&q=Tired+cat&limit=50&offset=0&rating=g&lang=fr", one.url.toString())
        assertEquals("Bearer token", one.header("Authorization"))
        assertTrue("Giphy hears nothing from this phone", direct.isEmpty())
        assertEquals(500, page.total)
        assertEquals(1, giphy.requests)

        search(null)
        assertEquals("$route/trending?api_key=the-key&limit=50&offset=0&rating=g", asked.last().url.toString())
        assertTrue(direct.isEmpty())
    }

    /** The server has a key for everybody else, which it says to nobody. */
    @Test
    fun aKeyOfOnesOwnIsSaidToBeThat() {
        var typed = "my-key"
        val mine = GiphyClient(GiphyFetcher { direct += it.toHttpUrl(); GiphyAnswer(200, GIPHYS_OWN) }, settingsKey = { typed }, now = { now }, log = {})
        fun ask(key: String) = runBlocking { mine.page(current, key, "cat", 0, "fr") }
        offered()
        ask("my-key")
        assertEquals("$route/search?api_key=my-key&q=cat&limit=50&offset=0&rating=g&lang=fr&own=1", asked.last().url.toString())
        typed = ""
        ask("the-key")
        assertNull(asked.last().url.queryParameter("own"))

        // It is the server's to know, not Giphy's.
        chat.gifs.withdrawn()
        typed = "my-key"
        ask("my-key")
        assertEquals("https://api.giphy.com/v1/gifs/search?api_key=my-key&q=cat&limit=50&offset=0&rating=g&lang=fr", direct.single().toString())
    }

    /** A GIF that is left out would otherwise look like the end of the list. */
    @Test
    fun aPageWithGapsIsNotTheLast() {
        offered()
        server = 200 to """{"data":[{"id":"a"},{"id":"b"}],"pagination":{"count":50,"offset":0}}"""
        val page = search()
        assertEquals(50, page.count)
        assertNull("the server doesn't know how many there are", page.total)
    }

    @Test
    fun itsPreviewsAreTheServersAndWhatIsPostedIsGiphys() {
        offered()
        val gif = search().gifs.single()
        assertEquals(
            "$route/picture?url=https%3A%2F%2Fmedia2.giphy.com%2Fmedia%2Fv1.Y2lkPTc5%2FJIX9t2j0ZTN9S%2F100w.webp%3Frid%3D100w.webp",
            gif.preview.address,
        )
        assertTrue(chat.gifs.isPreview(gif.preview.address.toHttpUrl()))
        assertEquals("360", gif.preview.width)
        assertEquals("![Cat Working GIF](https://media2.giphy.com/media/v1.Y2lkPTc5/JIX9t2j0ZTN9S/200.gif?rid=200.gif)", GiphyClient.markdownFor(gif))
        // It is no picture of another site's to ask the copies for, so none is made of it.
        assertNull(chat.behindProxy(gif.preview.address))
        assertFalse("nor one of the server's own", chat.isOwnPicture(gif.preview.address))
    }

    @Test
    fun nothingIsLoadedFromElsewhereWhateverTheAnswerSays() {
        offered()
        fun shownOf(vararg images: Pair<String, String>): String {
            server = 200 to """{"data":[{"id":"a","images":{${images.joinToString(",") { (size, rest) -> "\"$size\":{\"width\":\"3\",\"height\":\"2\",$rest}" }}}}]}"""
            return search().gifs.single().preview.address
        }
        val ours = "/mm/plugins/ceo.villa.matty/api/v1/gifs/picture?url=x"
        assertEquals("$route/picture?url=x", shownOf("fixed_width_small" to "\"webp\":\"\",\"url\":\"$ours\""))
        assertEquals("$route/picture?url=x", shownOf("fixed_height_small" to "\"webp\":\"$ours\",\"url\":\"\""))
        assertEquals("$route/picture?url=x", shownOf("fixed_height" to "\"webp\":\"$ours\",\"url\":\"https://media0.giphy.com/a.gif\""))
        // The picture to post is there, and stays unloaded.
        assertEquals("", shownOf("fixed_height" to "\"url\":\"https://media0.giphy.com/a.gif\""))
        for (address in listOf("https://media0.giphy.com/a.webp", "//evil.example.com$ours", "https://evil.example.com$ours", "/api/v4/users/me", "/mm/plugins/ceo.villa.matty/api/v1/gifs/picture/../../../x?url=x", "mm/plugins")) {
            assertEquals(address, "", shownOf("fixed_width_small" to "\"webp\":\"$address\",\"url\":\"$address\""))
        }
        assertTrue(direct.isEmpty())
    }

    @Test
    fun aRefusalOfTheServersIsNoReasonToAskGiphy() {
        offered()
        for ((answer, sentence) in listOf(
            (502 to fixture("refusal-gifs-unreachable.json")) to "This server can't reach GIPHY.",
            (503 to """{"error":"Too many GIFs are being loaded right now. Try again in a moment.","code":"unavailable"}""") to "Too many GIFs are being loaded right now. Try again in a moment.",
            (403 to """{"error":"Update Matty.","code":"app_outdated"}""") to "Update Matty.",
            (502 to "<html>Bad Gateway</html>") to GifFeed.SERVER_SENTENCE,
            (400 to "") to GifFeed.SERVER_SENTENCE,
            null to GifFeed.SERVER_SENTENCE,
        )) {
            server = answer
            val e = refusal()
            assertTrue("$answer", e is GifsRefused)
            assertEquals(sentence, GifFeed.sentenceFor(e))
        }
        assertTrue(direct.isEmpty())
        assertTrue(chat.gifs.on)
        // And it is no limit: the next search asks at once.
        server = 200 to fixture("gifs-search.json")
        assertEquals(1, search().gifs.size)
    }

    @Test
    fun giphysLimitCountsByWayOfTheServerToo() {
        offered()
        server = 429 to fixture("refusal-gifs-limited.json")
        assertTrue(refusal() is GiphyLimited)
        assertEquals(1, asked.size)
        assertEquals(GifFeed.LIMIT_SENTENCE, GifFeed.sentenceFor(refusal()))
        assertEquals("asked nobody while the key cools down", 1, asked.size)
        // The key is the same one at Giphy's, so switching this off doesn't end it.
        chat.gifs.withdrawn()
        assertTrue(refusal() is GiphyLimited)
        assertTrue(direct.isEmpty())
        now += GiphyClient.FIRST_COOL_MS
        assertEquals("direct", search().gifs.single().id)
    }

    @Test
    fun aServerThatNoLongerDoesItLeavesItToThisPhone() {
        // Switched off a moment ago; no such plugin or route any more; no plugins at all; an older
        // plugin, to somebody who hasn't linked a stream.
        for ((code, body) in listOf(
            307 to "", 404 to "404 page not found", 501 to """{"id":"app.plugin.disabled.app_error","message":"Plugins have been disabled."}""",
            403 to """{"error":"Link your stream.","code":"locked"}""", 403 to """{"error":"You are let in to watch only.","code":"watch_only"}""",
        )) {
            asked.clear(); direct.clear()
            var remembered: Boolean? = null
            chat.gifs.remember = { remembered = it }
            offered()
            assertEquals(true, remembered)
            server = code to body
            val page = search()
            assertEquals("direct", page.gifs.single().id)
            assertEquals("https://media0.giphy.com/s.webp", page.gifs.single().preview.address)
            assertEquals("the redirect is not followed with the session", 1, asked.size)
            assertEquals("https://api.giphy.com/v1/gifs/search?api_key=the-key&q=Tired+cat&limit=50&offset=0&rating=g&lang=fr", direct.single().toString())
            assertEquals(false, remembered)
            search()
            assertEquals("it is not asked again", 1, asked.size)
        }
    }

    @Test
    fun withoutTheServersWordNothingChanges() {
        val gif = search().gifs.single()
        assertEquals("https://media0.giphy.com/s.webp", gif.preview.address)
        assertEquals("100", gif.preview.width)
        assertTrue(asked.isEmpty())
        // Nor with nobody signed in, or another server on screen that doesn't do it.
        offered()
        current = null
        search()
        current = MattermostClient("https://other.example.com", "other", http)
        search()
        assertEquals(3, direct.size)
        assertTrue(asked.isEmpty())
    }

    @Test
    fun anOpenPickerHearsWhenSomebodyElseIsAsked() = runBlocking {
        val heard = ArrayList<HttpUrl?>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { chat.gifs.route.drop(1).collect { heard += it } }
        offered(); yield()
        offered(); yield()
        chat.gifs.recalled(gifRoute(chat)); yield()
        assertEquals("saying it again is no change", listOf(route), heard.map { it.toString() })
        chat.gifs.withdrawn(); yield()
        assertEquals(2, heard.size)
        assertNull(heard.last())
        listening.cancel()
    }

    @Test
    fun theServersPreviewsQueueByThemselves() {
        val apart = PreviewsApart(http) { current }
        val preview = Request.Builder().url("$route/picture?url=x").build()
        apart.newCall(preview).execute().close()
        assertEquals(ServerGifs.PREVIEWS_AT_ONCE, apart.previews.dispatcher.maxRequestsPerHost)
        assertTrue(apart.previews.dispatcher !== http.dispatcher)
        fun queueOf(url: String): Dispatcher {
            val hold = CountDownLatch(1); val there = CountDownLatch(1)
            val slow = OkHttpClient.Builder().addInterceptor { there.countDown(); hold.await(); throw IOException("enough") }.build()
            val calls = PreviewsApart(slow) { current }
            calls.newCall(Request.Builder().url(url).build()).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            })
            assertTrue(there.await(5, TimeUnit.SECONDS))
            return listOf(slow.dispatcher, calls.previews.dispatcher).single { it.runningCallsCount() == 1 }.also { hold.countDown() }
        }
        assertEquals(ServerGifs.PREVIEWS_AT_ONCE, queueOf("$route/picture?url=x").maxRequestsPerHost)
        for (other in listOf("$site/api/v4/users/me/image", "https://media0.giphy.com/s.webp", "https://other.example.com/mm/plugins/ceo.villa.matty/api/v1/gifs/picture?url=x")) {
            assertEquals(other, Dispatcher().maxRequestsPerHost, queueOf(other).maxRequestsPerHost)
        }
    }

    @Test
    fun whatItSaidLastTimeHoldsUntilItSpeaksAgain() {
        chat.gifs.remember = { fail("it said nothing yet") }
        chat.gifs.recalled(gifRoute(chat))
        assertTrue(chat.gifs.on)
        search()
        assertEquals(1, asked.size)
        assertTrue(direct.isEmpty())
    }

    private companion object {
        const val GIPHYS_OWN = """{"data":[{"id":"direct","title":"D","images":{
            "fixed_height":{"url":"https://media0.giphy.com/200.gif","width":"300","height":"200"},
            "fixed_width_small":{"url":"https://media0.giphy.com/s.gif","webp":"https://media0.giphy.com/s.webp","width":"100","height":"70"}}}],
            "pagination":{"total_count":1,"count":1,"offset":0}}"""
    }
}
