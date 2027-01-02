package ceo.villa.matty

import android.graphics.ImageDecoder
import ceo.villa.matty.data.net.NoStill
import ceo.villa.matty.data.net.PictureLimits
import ceo.villa.matty.ui.chat.PictureTries
import coil3.network.HttpException
import coil3.network.NetworkResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.UnknownHostException

/** A picture of a message that didn't come is asked for again when the connection is back, once for each time it comes up. */
class PictureTriesTest {
    private val cameUp = MutableStateFlow(0)
    private val offline = UnknownHostException("chat.example.test")

    /** Whether [tries] asks again by now, without waiting for more. */
    private fun asksAgain(tries: PictureTries) = runBlocking { withTimeoutOrNull(100) { tries.again() } } != null

    @Test fun onceWhenTheConnectionIsBack() {
        val tries = PictureTries(cameUp)
        assertFalse(tries.failed || tries.waits)
        tries.failed(offline)
        assertTrue(tries.failed && tries.waits)
        assertFalse("not while there is no connection", asksAgain(tries))
        assertEquals(0, tries.round)
        cameUp.value++
        assertTrue(asksAgain(tries))
        assertEquals(1, tries.round)
        assertFalse("it is awaited again", tries.failed || tries.waits)
        // That one failed too: no more of it over this connection.
        tries.failed(offline)
        assertFalse(asksAgain(tries))
        cameUp.value += 3
        assertTrue(asksAgain(tries))
        assertEquals(2, tries.round)
        tries.failed(offline)
        assertFalse(asksAgain(tries))
    }

    @Test fun atOnceWhenTheConnectionCameBackBeforeItFailed() {
        cameUp.value = 4
        val tries = PictureTries(cameUp)
        // Asked for over the network that was left: that runs out after the new connection is up.
        cameUp.value = 5
        tries.failed(IOException("timeout"))
        assertTrue(asksAgain(tries))
        tries.failed(IOException("timeout"))
        assertFalse(asksAgain(tries))
    }

    @Test fun onlyWhatMayComeAnotherTime() {
        fun answered(code: Int) = HttpException(NetworkResponse(code = code))
        for (why in listOf(offline, IOException("unexpected end of stream"), answered(500), answered(503))) assertTrue("$why", PictureTries.mayComeYet(why))
        // A broken GIF or moving WebP: Android's decoder for these has a failure of its own, which only it can make.
        val broken = Class.forName("sun.misc.Unsafe").let { c ->
            c.getMethod("allocateInstance", Class::class.java).invoke(c.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null), ImageDecoder.DecodeException::class.java) as IOException
        }
        for (why in listOf(answered(403), answered(404), answered(429), PictureLimits.TooLarge(1), NoStill(), broken, IllegalStateException("no picture"))) {
            assertFalse("$why", PictureTries.mayComeYet(why))
            val tries = PictureTries(cameUp).apply { failed(why) }
            assertTrue("its words are shown all the same", tries.failed)
            assertFalse(tries.waits)
        }
    }

    @Test fun thePicturesAndTheFilesOfAMessageAreDrawnAnew() {
        val parts = File("src/main/java/ceo/villa/matty/ui/chat/MessageParts.kt").readText()
        for ((name, of) in listOf("fun PostMediaImage(" to "url", "private fun MediaTile(" to "f.id")) {
            val body = parts.substringAfter(name).substringBefore("\n}\n")
            assertTrue(name, "val tries = rememberPictureTries($of)" in body)
            assertTrue(name, "key(tries.round) { AsyncImage(" in body)
            assertTrue(name, "tries.failed(it.result.throwable)" in body)
        }
        // A picture that came, or can't, listens to nothing: one message may hold 150 of them.
        val source = File("src/main/java/ceo/villa/matty/ui/chat/PictureTries.kt").readText()
        assertTrue("if (tries.waits) LaunchedEffect(tries, tries.round) { tries.again() }" in source)
        assertFalse("collectAsState" in source)
    }
}
