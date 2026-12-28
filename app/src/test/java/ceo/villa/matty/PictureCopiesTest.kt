package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.net.CopiesFirst
import ceo.villa.matty.data.net.TransportPolicy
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
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.Collections

/** Pictures from other sites, asked for at the server's own copies first: what is asked where, and with whose sign-in. */
class PictureCopiesTest {
    private val site = "https://chat.example.test"
    private val route = "$site/plugins/ceo.villa.matty/api/v1/picture"
    private val gif = "https://i.example.com/a/cat.gif?size=2&t=a%20b"
    private val proxied = "$site/api/v4/image?url=https%3A%2F%2Fi.example.com%2Fcat.gif"

    /** What the plugin answers for a copy; null for no connection. */
    private var copy: Triple<Int, String?, String>? = Triple(200, "copy", "the copy")
    private val asked: MutableList<Request> = Collections.synchronizedList(ArrayList())
    private val web = Interceptor { chain ->
        val request = chain.request()
        asked += request
        val (code, mark, body) = if (request.url.encodedPath == route.toHttpUrl().encodedPath) copy ?: throw IOException("gone")
        else Triple(200, null, "from ${request.url.host}")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("-")
            .apply { mark?.let { header("X-Matty-Picture", it) } }
            .body(body.toResponseBody("image/gif".toMediaType())).build()
    }
    private val chat = MattermostClient(site, "token", OkHttpClient())
    private var current: MattermostClient? = chat

    /** The image loader's client as the app puts it together: the copies, the session's token, then the network. */
    private val images = OkHttpClient.Builder()
        .addInterceptor(CopiesFirst { current })
        .addInterceptor { chain ->
            val request = chain.request()
            val headers = if (request.header("Authorization") != null) emptyMap() else TransportPolicy.mediaHeaders(request.url, chat.origin, chat.token)
            chain.proceed(request.newBuilder().apply { headers.forEach { (n, v) -> header(n, v) } }.build())
        }
        .addInterceptor(web)
        .build()

    private fun load(url: String, headers: Map<String, String> = emptyMap()): String {
        asked.clear()
        val request = Request.Builder().url(url).apply { headers.forEach { (n, v) -> header(n, v) } }.build()
        return images.newCall(request).execute().use { it.body!!.string() }
    }

    private fun offered(vararg except: String) = chat.copies.offered(route.toHttpUrl(), except.toList())

    /** A picture in a message, loaded as the app loads it. */
    private fun shown(url: String): String = load(chat.proxiedImage(url, false)!!)

    @Test
    fun aPictureOfAMessageComesFromTheCopy() {
        offered("giphy.com")
        assertEquals("the copy", shown(gif))
        val one = asked.single()
        assertEquals("the very address, whatever is in it", gif, one.url.queryParameter("url"))
        assertEquals(route, one.url.newBuilder().query(null).build().toString())
        assertEquals("as any picture of the server's", "Bearer token", one.header("Authorization"))
        assertNull("and never as a request the app decided to make", one.header("X-Requested-With"))
    }

    @Test
    fun onePutThroughMattermostsProxyComesFromTheCopyToo() {
        offered()
        assertEquals("the copy", load(chat.proxiedImage(proxied, true)!!))
        assertEquals("https://i.example.com/cat.gif", asked.single().url.queryParameter("url"))
        // As the app itself writes such an address, for a message that came without.
        assertEquals("the copy", load("$site/api/v4/image?url=https%3A%2F%2Fi.example.com%2Fcat.gif%3Fa%3D1%26b%3D2"))
        assertEquals("https://i.example.com/cat.gif?a=1&b=2", asked.single().url.queryParameter("url"))
    }

    @Test
    fun withoutACopyThePictureLoadsAsBefore() {
        offered()
        for (none in listOf(
            Triple(404, null, "none"), Triple(503, null, "busy"), Triple(403, null, """{"code":"app_unverified"}"""), Triple(500, null, ""),
            // A sign-in page some proxy answers with, and an answer that isn't the picture.
            Triple(200, null, "<html>"), Triple(204, "copy", ""), Triple(304, "copy", ""), null,
        )) {
            copy = none
            assertEquals("$none", "from i.example.com", shown(gif))
            assertEquals(listOf("chat.example.test", "i.example.com"), asked.map { it.url.host })
            assertNull("the site is never sent the sign-in", asked.last().header("Authorization"))
            // As it goes over the network: the path and the query, and nothing after a "#".
            assertEquals(gif, "https://${asked.last().url.host}${asked.last().url.encodedPath}?${asked.last().url.encodedQuery}")
            assertEquals("$none", "from chat.example.test", load(proxied))
            assertEquals(proxied, asked.last().url.toString())
        }
    }

    @Test
    fun theSitesLeftAloneAreNotAskedAbout() {
        offered("giphy.com", " Example.COM. ", "")
        for (url in listOf("https://media1.giphy.com/media/x/200.gif", "https://giphy.com/x.gif", gif, "https://media.giphy.com./x.gif")) {
            assertEquals("from ${url.toHttpUrl().host}", shown(url))
            assertEquals(1, asked.size)
        }
        // A name that only ends the same is another site's.
        assertEquals("the copy", shown("https://notgiphy.com/x.gif"))
        assertEquals("the copy", shown("https://giphy.com.example.net/x.gif"))
    }

    @Test
    fun onlyAPictureOfAMessageIsAskedAbout() {
        offered()
        // Loaded for another reason: the GIF search's own pictures, another signed-in server's faces.
        assertEquals("from media2.giphy.com", load("https://media2.giphy.com/media/x/100w.webp"))
        assertEquals("from other.example.org", load("https://other.example.org/api/v4/users/u1/image?_=0", mapOf("Authorization" to "Bearer other")))
        assertEquals("Bearer other", asked.single().header("Authorization"))
        // The server's own pictures.
        assertEquals("from chat.example.test", load(chat.proxiedImage("$site/api/v4/files/f1/preview", true)!!))
        assertEquals(1, asked.size)
        // Even a posted one, once it is asked for with a sign-in of its own.
        assertEquals("from i.example.com", load(chat.proxiedImage(gif, false)!!, mapOf("Authorization" to "Bearer other")))
        assertEquals(1, asked.size)
        // And what somebody writes after the "#" marks nothing.
        chat.copies.withdrawn()
        val marked = "$gif#matty-copy=$site/"
        assertEquals("from i.example.com", shown(marked))
        assertEquals(1, asked.size)
    }

    @Test
    fun whatOneServerSaysAPictureIsStaysWithIt() {
        offered()
        val here = chat.proxiedImage(gif, false)!!
        val there = MattermostClient("https://other.example.org", "token", OkHttpClient())
        there.copies.offered("https://other.example.org/plugins/ceo.villa.matty/api/v1/picture".toHttpUrl(), emptyList())
        // The app's caches go by the address: these are three pictures to them, and one to its site.
        val addresses = setOf(here, there.proxiedImage(gif, false)!!, gif)
        assertEquals(3, addresses.size)
        assertEquals(setOf(gif), addresses.mapTo(HashSet()) { it.substringBefore('#') })
        // Still waiting when the other server is in front, or none is: nobody is asked.
        for (next in listOf(there, null)) {
            current = next
            assertTrue(runCatching { load(here) }.exceptionOrNull() is IOException)
            assertEquals(0, asked.size)
        }
        // A mark in the message itself is replaced.
        assertEquals(here, chat.proxiedImage("$gif#matty-copy=https://other.example.org/", false))
        // One left alone, and one of the server's own, keep the address they had.
        offered("example.com")
        assertEquals(gif, chat.proxiedImage(gif, false))
        assertEquals("$site/api/v4/files/f1", chat.proxiedImage("$site/api/v4/files/f1", false))
        assertEquals(proxied, chat.proxiedImage(proxied, true))
    }

    @Test
    fun theNextStartKnowsWhatTheServerLastSaid() {
        val kept = ArrayList<List<String>?>()
        chat.copies.remember = { kept += it }
        // Before the server has been asked again: as remembered, and nothing to remember.
        chat.copies.recalled(route.toHttpUrl(), listOf("giphy.com"))
        assertEquals("the copy", shown(gif))
        assertEquals("from giphy.com", shown("https://giphy.com/x.gif"))
        assertEquals(emptyList<List<String>?>(), kept)
        offered("tenor.com")
        chat.copies.withdrawn()
        assertEquals(listOf(listOf("tenor.com"), null), kept)
        assertEquals("from i.example.com", shown(gif))
    }

    @Test
    fun whatIsNoWebAddressIsNotAskedAbout() {
        offered()
        for (url in listOf("file%3A%2F%2F%2Fetc%2Fpasswd", "", "nonsense", "data%3Aimage%2Fpng%3Bbase64%2CAAAA")) {
            assertEquals("from chat.example.test", load("$site/api/v4/image?url=$url"))
            assertEquals(1, asked.size)
        }
    }

    @Test
    fun aServerWithoutCopiesIsAskedForNone() {
        assertEquals("from i.example.com", shown(gif))
        assertEquals(1, asked.size)
        offered()
        assertEquals("the copy", shown(gif))
        chat.copies.withdrawn()
        assertEquals("from i.example.com", shown(gif))
        assertEquals(1, asked.size)
        // It has stopped keeping them since the message was drawn: the mark is still its own.
        offered()
        val before = chat.proxiedImage(gif, false)!!
        chat.copies.withdrawn()
        assertEquals("from i.example.com", load(before))
        assertEquals(1, asked.size)
    }

    @Test
    fun whatAMessageMarksItselfIsNoMark() {
        val posted = "$gif#matty-copy=https://other.example.org/"
        assertEquals("no copies here", gif, chat.proxiedImage(posted, false))
        offered("example.com")
        assertEquals("left alone", gif, chat.proxiedImage(posted, false))
        assertEquals("from i.example.com", shown(posted))
        assertEquals("nothing else about it changes", "https://I.example.com:443/%7ea|b", chat.proxiedImage("https://I.example.com:443/%7ea|b#x", false))
    }

    @Test
    fun anAddressNobodyTakesIsNotAskedFor() {
        offered()
        fun long(length: Int) = "https://i.example.com/".let { it + "a".repeat(length - it.length) }
        assertEquals("the copy", shown(long(4096)))
        assertEquals("from i.example.com", shown(long(4097)))
        assertEquals("longer once it is written into another", "from i.example.com", shown("https://i.example.com/?" + "&".repeat(4070)))
        assertEquals(1, asked.size)
        // One that long can cost the connection to the server.
        for (proxy in listOf(true, false)) for (path in listOf("a".repeat(8_000), "{".repeat(2_700), "\u5b57".repeat(900))) assertNull(chat.proxiedImage("$site/api/v4/files/$path", proxy))
        assertEquals("from chat.example.test", shown("$site/api/v4/files/" + "a".repeat(7_900)))
        assertEquals("to its own site it is that site's matter", "from i.example.com", shown(long(12_001)))
    }

    @Test
    fun whatOnlyEndsAsTheProxysAddressHasNoCopy() {
        offered()
        val query = "?url=" + URLEncoder.encode(gif, "UTF-8")
        for (place in listOf("static", "files", "api/v4/files", "api/v4/users/x/image", "api/v4/brand/image", "plugins/x/public", "plugins/ceo.villa.matty/static", "x")) {
            for (end in listOf("api/v4/image", "plugins/ceo.villa.matty/api/v1/picture")) {
                assertEquals("$place/$end", "from chat.example.test", shown("$site/$place/$end$query"))
                assertEquals("/$place/$end", asked.single().url.encodedPath)
            }
        }
        assertEquals("the copy", shown("$site/api/v4/image$query"))
        assertEquals("one of two addresses is not chosen here", "from chat.example.test", shown("$site/api/v4/image$query&url=x"))
    }

    @Test
    fun aLoadThatWasCalledOffAsksNobodyElse() {
        offered()
        val url = chat.proxiedImage(gif, false)!!
        lateinit var call: okhttp3.Call
        val network = images.newBuilder().apply {
            interceptors().removeLast()
            addInterceptor { chain -> asked += chain.request(); call.cancel(); throw IOException("Canceled") }
        }.build()
        call = network.newCall(Request.Builder().url(url).build())
        assertTrue(runCatching { call.execute() }.exceptionOrNull() is IOException)
        assertEquals("chat.example.test", asked.single().url.host)
    }

    @Test
    fun theAppAsksForCopiesBeforeItAddsTheSession() {
        val src = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val app = File(src, "MattyApp.kt").readText()
        assertTrue("interceptors().add(0, ceo.villa.matty.data.net.CopiesFirst { sessions.current.value?.client })" in app)
        assertFalse("only the plugin's own answer offers them", "copies.offered(" in app)
        // What a server last said is in place before its messages are drawn.
        val start = app.substringAfter("fun activate(").substringBefore("private fun teardown(")
        assertTrue(start.indexOf("client.copies.recalled(") in 1..<start.indexOf("repo.start()"))
        val plugin = File(src, "plugins/villanet/VillaNetPlugin.kt").readText()
        assertTrue("offerCopies(next)" in plugin.substringAfter("private fun took(").substringBefore("\n    }\n"))
        // A server that no longer runs the plugin has no copies.
        val list = File(src, "data/repo/ChatRepository.kt").readText().substringAfter("fun refreshPlugins()").substringBefore("\n    }\n")
        assertTrue("client.copies.withdrawn()" in list)
    }
}
