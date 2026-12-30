package ceo.villa.matty

import ceo.villa.matty.data.media.pictureMime
import ceo.villa.matty.data.net.MediaNames
import ceo.villa.matty.ui.chat.looksGif
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What stands over a full-screen picture: no words, dots for where you are, and a pill only when it has a button. */
class MediaViewerTest {
    private fun source(name: String) = File("src/main/java/ceo/villa/matty/$name").readText()
    private val viewer = source("ui/components/MediaViewer.kt")
    private val bar = viewer.substringAfter("FloatingTopBar(").substringBefore("if (items.size > 1) {")

    @Test
    fun theDotsAloneSayWhereYouAre() {
        assertTrue("no count and no file name beside Back", bar.startsWith("\"\", onBack = ::leave, overPicture = true) {"))
        assertFalse(viewer.contains("viewerTitle"))
        assertFalse(bar.contains("subtitle"))
        // For those who can't see them, too, and over a video, which had only the words.
        assertTrue(viewer.contains("contentDescription = \"\${current + 1} of \$count\""))
        assertTrue(viewer.contains("AnimatedVisibility(dots, modifier = Modifier.align(Alignment.BottomCenter)"))
    }

    /** The player hides its controls before anybody listens, so nothing says that they aren't up as it starts. */
    @Test
    fun theDotsDoNotStayOnAPlayingVideo() {
        assertTrue(viewer.contains("val dots = chrome && (!current.video || (controlsUp || arriving) && roomForDotsOverVideo())"))
        assertTrue(viewer.contains("{ arriving = true; delay(DOTS_MS); arriving = false }"))
        assertTrue(viewer.contains("if (onScreen) { chrome = it; controlsUp = it }"))
        assertTrue("a player takes its controls along", viewer.contains("else if (playerHold === h) { playerHold = null; controlsUp = false }"))
    }

    @Test
    fun aFailedDownloadNamesTheSiteItCameFrom() {
        val why = source("ui/Navigator.kt").substringAfter("private fun pictureFailure(").substringBefore("override fun search(")
        val own = why.indexOf("repo.client.isSameOrigin(address) -> repo.failureText(failure, e)")
        assertTrue("the server's words only for what comes from it", own > 0 && own < why.indexOf("NetErrors.isUnreachable(e)"))
        assertTrue(why.contains("address.toWebUrlOrNull()?.host"))
        assertTrue("and one of a kind that isn't saved says so", why.indexOf("NotSavable -> \"Matty can't save this kind of picture\"") in 1 until own)
    }

    @Test
    fun theFileNameStillSavesAndDescribes() {
        assertTrue(bar.contains("nav.downloadAttachment(fileId, current.title.ifBlank { \"matty-file\" }, current.mime)"))
        assertEquals(2, Regex("contentDescription = item\\.title").findAll(viewer).count())
    }

    /**
     * A GIF that came through the server's image proxy had neither button: it is no attachment, and its
     * address is the server's own. What was left was the pill alone, 4 dp wide, like a short scroll bar.
     */
    @Test
    fun aPillWithoutAButtonIsNotDrawn() {
        val pill = bar.substringAfter("if (hold != null || fileId != null || shownFrom != null || elsewhere) Pill {")
        assertEquals("one pill, and only on that condition", 1, Regex("\\bPill \\{").findAll(bar).count())
        for (button in listOf("if (hold != null) PillIconButton(", "if (fileId != null) PillIconButton(", "else if (shownFrom != null) PillIconButton(", "if (elsewhere) PillIconButton(")) assertTrue(button, pill.contains(button))
        assertEquals(4, Regex("PillIconButton\\(").findAll(pill).count())
    }

    @Test
    fun aGifIsSavedAsItIsShown() {
        // The address the page loads it from, so what is on the phone already is what is saved.
        assertTrue(bar.contains("repo.client.proxiedImage(current.url, repo.imageProxyEnabled)"))
        assertTrue(viewer.contains("model = repo.client.proxiedImage(item.url, repo.imageProxyEnabled)"))
        assertTrue(bar.contains("nav.downloadPicture(shownFrom)"))
        assertTrue(source("ui/Navigator.kt").contains("c.downloader.savePicture(c.imageLoader, address)"))
        val saving = source("data/net/Downloader.kt").substringAfter("suspend fun savePicture(").substringBefore("private fun toDownloads(")
        assertTrue("the picture loader's own way there, no other request", saving.contains("images.components.newFetcher(address.toUri(), Options(context), images)"))
        assertFalse(saving.contains("Request.Builder"))
        assertTrue("under a random name", saving.contains("toDownloads(MediaNames.random(type, \"\"), type, bytes.inputStream())"))
    }

    @Test
    fun onlyAPictureIsSavedAndUnderItsOwnType() {
        fun of(vararg parts: Any) = parts.fold(ByteArray(0)) { a, p -> a + if (p is String) p.toByteArray(Charsets.ISO_8859_1) else ByteArray(1) { (p as Int).toByte() } } + ByteArray(40)
        assertEquals("image/gif", pictureMime(of("GIF89a")))
        // What the server keeps of a GIF from GIPHY, whatever its address ends in.
        assertEquals("image/webp", pictureMime(of("RIFF", 9, 0, 0, 0, "WEBPVP8X")))
        assertEquals("image/png", pictureMime(of(0x89, "PNG\r\n", 0x1A, "\n")))
        assertEquals("image/jpeg", pictureMime(of(0xFF, 0xD8, 0xFF, 0xE0)))
        assertEquals("image/avif", pictureMime(of(0, 0, 0, 24, "ftypavif", 0, 0, 0, 0, "mif1avif")))
        assertEquals("image/heic", pictureMime(of(0, 0, 0, 24, "ftypheic", 0, 0, 0, 0, "mif1heic")))
        // A post can name any address of the server: its answers in JSON, a page or a video are not saved as pictures.
        for (other in listOf(of("{\"id\":\"x\"}"), of("<!DOCTYPE html>"), of("<svg xmlns="), of(0, 0, 0, 24, "ftypisom", 0, 0, 0, 0, "isommp42"), of("%PDF-1.7"), ByteArray(0))) assertNull(pictureMime(other))
    }

    @Test
    fun itsNameIsRandomWithTheRightEnding() {
        assertEquals("webp", MediaNames.extension("image/webp", "", null))
        assertEquals("gif", MediaNames.extension("image/gif", "", "gif"))
        assertEquals("jpg", MediaNames.extension("image/jpeg", "", "jpeg"))
        assertEquals("avif", MediaNames.extension("image/avif", "", null))
    }

    @Test
    fun aGifIsCalledOneThroughTheProxyToo() {
        for (gif in listOf(
            "https://media.giphy.com/media/x/giphy.gif", "https://i.example.com/CAT.GIF?a=1",
            "https://chat.example.test/api/v4/image?url=https%3A%2F%2Fmedia.giphy.com%2Fmedia%2Fx%2Fgiphy.gif",
        )) assertTrue(gif, looksGif(gif))
        assertFalse(looksGif("https://i.example.com/cat.png"))
    }
}
