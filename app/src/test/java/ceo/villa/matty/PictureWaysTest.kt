package ceo.villa.matty

import android.content.ContextWrapper
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.net.CopiesFirst
import ceo.villa.matty.data.net.PictureWay
import ceo.villa.matty.data.net.PictureWays
import ceo.villa.matty.data.net.PicturesOnly
import ceo.villa.matty.ui.components.markPlace
import coil3.annotation.ExperimentalCoilApi
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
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

/** The mark on a picture says who handed it out: the server, or another site that saw this phone. */
@OptIn(ExperimentalCoilApi::class)
class PictureWaysTest {
    private val site = "https://chat.example.test"
    private val chat = MattermostClient(site, "token", OkHttpClient())
    private val ways = PictureWays()
    private val gif = "https://i.example.com/a/cat.gif?t=a%20b"
    private val proxied = "$site/api/v4/image?url=https%3A%2F%2Fi.example.com%2Fcat.gif"

    /** Whether the server has a copy, and where it sends a request on to. */
    private var copy = true
    private var sentOn: String? = null

    /** Where another site sends whoever asks it. */
    private var sentHere: String? = null
    private var code = 200
    private val spoof = mapOf("X-Matty-Came-From" to site, "X-Matty-Picture" to "copy")

    /** The image loader's client as the app puts it together, and the network after it. */
    private val images = OkHttpClient.Builder()
        .addInterceptor(CopiesFirst { chat })
        .apply { interceptors().add(0, ways.notes) }
        .addInterceptor { chain ->
            val asked = chain.request()
            val isCopy = asked.url.encodedPath.endsWith("/picture")
            val elsewhere = if (asked.url.host == "chat.example.test") sentOn else sentHere
            val answers = elsewhere?.let { asked.newBuilder().url(it).build() } ?: asked
            Response.Builder().request(answers).protocol(Protocol.HTTP_1_1).message("-")
                .apply { if (elsewhere != null) priorResponse(Response.Builder().request(asked).protocol(Protocol.HTTP_1_1).message("-").code(302).build()) }
                .code(if (isCopy && !copy) 404 else code)
                .apply { if (isCopy && copy) header("X-Matty-Picture", "copy") }
                // Another site may write what it likes.
                .apply { if (asked.url.host == "i.example.com") spoof.forEach { (name, value) -> header(name, value) } }
                .body("x".toResponseBody("image/gif".toMediaType())).build()
        }
        .build()

    private fun load(url: String): NetworkHeaders = images.newCall(Request.Builder().url(url).build()).execute().use { answer ->
        NetworkHeaders.Builder().apply { answer.headers.forEach { (name, value) -> add(name, value) } }.build()
    }

    /** [url] in a message: loaded as the app loads it, and which way it says it came. */
    private fun shown(url: String): PictureWay? = chat.proxiedImage(url, false)!!.let { load(it); ways.of(it, chat.origin) }

    @Test fun `what the server hands out has the shield`() {
        assertEquals(PictureWay.Server, shown("$site/api/v4/files/abc/preview"))
        assertEquals(PictureWay.Server, shown(proxied))
        chat.copies.offered("$site/plugins/ceo.villa.matty/api/v1/picture".toHttpUrl(), listOf("giphy.com"))
        assertEquals("its copy", PictureWay.Server, shown(gif))
        assertEquals(PictureWay.Server, shown(proxied))
    }

    @Test fun `what comes from its site has the warning`() {
        assertEquals(PictureWay.Site, shown(gif))
        chat.copies.offered("$site/plugins/ceo.villa.matty/api/v1/picture".toHttpUrl(), listOf("giphy.com"))
        assertEquals("left alone", PictureWay.Site, shown("https://media.giphy.com/a.gif"))
        copy = false
        assertEquals("no copy of it", PictureWay.Site, shown(gif))
        // The same server at another port, or without https, is not it.
        for (other in listOf("$site:8443/a.gif", "https://chat.example.test.example.com/a.gif")) assertEquals(other, PictureWay.Site, shown(other))
    }

    @Test fun `one the server sends elsewhere comes from there`() {
        val preview = "$site/plugins/ceo.villa.matty/api/v1/gifs/picture?url=https%3A%2F%2Fmedia1.giphy.com%2Fa.gif"
        assertEquals(PictureWay.Server, shown(preview))
        sentOn = "https://media1.giphy.com/a.gif"
        assertEquals(PictureWay.Site, shown(preview))
        // Marked only once a picture came: a refusal says nothing.
        code = 503
        sentOn = null
        assertEquals(PictureWay.Site, shown(preview))
    }

    @Test fun `one that another site sends to the server has shown that site this phone`() {
        sentHere = "$site/static/images/favicon/a.png"
        assertEquals(PictureWay.Site, shown(gif))
        assertEquals("from the disk too", PictureWay.Site, again(gif, load(gif)))
        // The server's own way to a picture of its own, as its image proxy answers for one.
        sentHere = null
        sentOn = "$site/static/images/favicon/a.png"
        assertEquals(PictureWay.Server, shown(proxied))
        assertEquals(PictureWay.Server, again(proxied, load(proxied)))
    }

    /** Which way [url] says it came once only the disk knows, where it was kept with [headers]. */
    private fun again(url: String, headers: NetworkHeaders): PictureWay? {
        ways.forget()
        val before = NetworkResponse(code = 200, headers = headers)
        val read = runBlocking { ways.over(PicturesOnly).read(before, NetworkRequest(url), Options(ContextWrapper(null))) }
        assertEquals("it answers from the disk as before", before, read.response)
        return ways.of(url, chat.origin)
    }

    @Test fun `it is kept with the picture on the disk`() {
        chat.copies.offered("$site/plugins/ceo.villa.matty/api/v1/picture".toHttpUrl(), emptyList())
        val marked = chat.proxiedImage(gif, false)!!
        assertEquals(PictureWay.Server, again(marked, load(marked)))
        copy = false
        assertEquals("whatever the site wrote there", PictureWay.Site, again(marked, load(marked)))
        // The picture that is kept is still the right one, says its site.
        code = 304
        copy = true
        assertEquals(PictureWay.Site, again(marked, load(marked)))

        // Kept by a version that didn't write it down.
        val old = NetworkHeaders.Builder().set("Content-Type", "image/gif").build()
        assertEquals(PictureWay.Server, again(marked, old.newBuilder().set("X-Matty-Picture", "copy").build()))
        assertEquals(PictureWay.Site, again(marked, old))
        assertEquals(PictureWay.Server, again(proxied, old.newBuilder().set("X-Matty-Picture", "copy").build()))
        assertEquals(PictureWay.Server, again(proxied, old))
        assertEquals(PictureWay.Site, again(gif, old))
    }

    @Test fun `without a word of who answered it goes by the address, and says nothing where that could be wrong`() {
        chat.copies.offered("$site/plugins/ceo.villa.matty/api/v1/picture".toHttpUrl(), emptyList())
        val marked = chat.proxiedImage(gif, false)!!
        assertNull(ways.of(marked, chat.origin))
        assertEquals(PictureWay.Site, ways.of(gif, chat.origin))
        assertEquals(PictureWay.Server, ways.of(proxied, chat.origin))
        assertNull(ways.of("", chat.origin))
        assertNull(ways.of("content://media/1", chat.origin))
        load(marked)
        assertEquals(PictureWay.Server, ways.of(marked, chat.origin))
        ways.forget()
        assertNull(ways.of(marked, chat.origin))
    }

    @Test fun `another server's own pictures are not this one's`() {
        shown("$site/api/v4/files/abc/preview")
        assertEquals(PictureWay.Site, ways.of("$site/api/v4/files/abc/preview", "https://other.example/".toHttpUrl()))
    }

    @Test fun `only the latest are remembered, a picture on screen among them`() {
        copy = false
        chat.copies.offered("$site/plugins/ceo.villa.matty/api/v1/picture".toHttpUrl(), emptyList())
        val all = (0..2_000).map { chat.proxiedImage("https://i.example.com/$it.gif", false)!! }
        for (one in all) {
            load(one)
            assertEquals(PictureWay.Site, ways.of(all[0], chat.origin))
        }
        assertNull(ways.of(all[1], chat.origin))
        assertEquals(PictureWay.Site, ways.of(all.last(), chat.origin))
    }

    @Test fun `it stands in the corner of the picture itself, and nowhere on one it would cover`() {
        val least = 36f
        fun at(width: Int, height: Int, shape: Float?) = markPlace(IntSize(width, height), shape, 18, 5, least)
        assertEquals("one that fills its box", IntOffset(5, 77), at(300, 100, null))
        assertEquals("in its own shape", IntOffset(5, 177), at(300, 200, 1.5f))
        assertEquals("with bars left and right", IntOffset(105, 177), at(400, 200, 1f))
        assertEquals("with bars above and below", IntOffset(5, 102), at(300, 150, 3f))
        assertNull("a button in a message", at(100, 20, 5f))
        assertNull("a banner far wider than its box", at(300, 100, 12f))
        assertNull(at(35, 200, null))
        assertEquals(IntOffset(5, 13), at(36, 36, null))
    }

    @Test fun `every picture of a message and of the GIF picker has the mark, and no GIF says so any more`() {
        fun source(path: String) = File("src/main/java/ceo/villa/matty/$path").readText()
        val app = source("MattyApp.kt")
        assertTrue("the copies' answer is heard", app.indexOf("add(0, pictureWays.notes)") > app.indexOf("add(0, ceo.villa.matty.data.net.CopiesFirst"))
        assertTrue("pictureWays.forget()" in app.substringAfter("fun wipeSessionData()").substringBefore("\n    }\n"))
        val parts = source("ui/chat/MessageParts.kt")
        val picture = parts.substringAfter("fun PostMediaImage(").substringBefore("/** How wide a picture is for its height")
        assertTrue("WayMark(way, shape = " in picture)
        assertFalse("\"GIF\"" in parts)
        assertTrue("WayMark(PictureWay.Server, shape = shape)" in parts.substringAfter("fun MediaTile(").substringBefore("fun FileCard("))
        assertTrue("MarkedImage(thumb" in parts)
        assertEquals(2, Regex("""MarkedImage\(src""").findAll(source("ui/chat/MediaCards.kt")).count())
        assertTrue("MarkedImage(g.preview.address, g.title)" in source("ui/picker/ExpressionPicker.kt"))
        assertTrue("MarkedImage(plugin.api?.clipPicture(id, card.thumb))" in source("plugins/villanet/VillaNetClipsUi.kt").substringAfter("fun ClipPostCard("))
        assertTrue("inChat = true" in source("plugins/villanet/VillaNetPlansUi.kt").substringAfter("fun PlanPostCard("))
    }
}
