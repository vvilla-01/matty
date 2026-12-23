package ceo.villa.matty

import ceo.villa.matty.data.net.Downloader
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.clipDownloadNext
import ceo.villa.matty.plugins.villanet.clipDownloadShown
import ceo.villa.matty.plugins.villanet.CLIP_NAME_MAX_BYTES
import ceo.villa.matty.plugins.villanet.clipFileName
import ceo.villa.matty.plugins.villanet.DOWNLOAD_RESERVED
import ceo.villa.matty.plugins.villanet.downloadWords
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A clip downloaded from the clip viewer: the ticket, then the app itself following `?t=` to `?d=`
 * (the redirect resolved against the answer that carried it, and refused anywhere else), the file
 * named as the server says, and the copy that reports how far it got. Held against a server on
 * 127.0.0.1 answering in the plugin's shapes.
 */
class ClipDownloadTest {
    private val clipId = "0123456789abcdef"
    private val ticket = "a".repeat(64)
    private val video = ByteArray(200_000) { (it % 251).toByte() }
    private val disposition = "attachment; filename=\"Alice - Big jump - 2026-11-30 1405.mp4\"; filename*=UTF-8''Alice%20-%20Big%20jump%20-%202026-11-30%201405.mp4"

    /** The plugin's three steps, under [prefix] (a Mattermost on a subpath has one). */
    private fun plugin(prefix: String = "", location: String = "download?d=$clipId.1790000000000.sig") = FakePluginServer { q ->
        val api = "$prefix/plugins/ceo.villa.matty/api/v1"
        when {
            q.method == "POST" && q.target == "$api/clips/download-ticket" ->
                FakePluginServer.Answer(200, """{"url":"/plugins/ceo.villa.matty/api/v1/clips/download?t=$ticket"}""")
            q.method == "GET" && q.target == "$api/clips/download?t=$ticket" ->
                FakePluginServer.Answer(303, ByteArray(0), mapOf("Location" to location, "Cache-Control" to "no-store"))
            q.method == "GET" && q.target == "$api/clips/download?d=$clipId.1790000000000.sig" ->
                FakePluginServer.Answer(200, video, mapOf("Content-Type" to "video/mp4", "Content-Disposition" to disposition))
            else -> FakePluginServer.Answer(404, "not here", mapOf("Content-Type" to "text/plain; charset=utf-8"))
        }
    }

    private class Saved(val name: String, val length: Long, val bytes: ByteArray)

    private fun download(api: VillaNetApi): Saved = runBlocking {
        api.downloadClip(clipId) { name, length, body -> Saved(name, length, body.readBytes()) }
    }

    @Test
    fun theTicketIsSpentByTheAppAndTheFileComesWhole() {
        plugin().use { server ->
            val saved = download(VillaNetApi(server.client()))
            assertArrayEquals(video, saved.bytes)
            assertEquals(video.size.toLong(), saved.length)
            assertEquals("Alice - Big jump - 2026-11-30 1405.mp4", saved.name)
            val (post, spend, file) = server.asked.toList()
            assertEquals("""{"id":"$clipId"}""", post.body)
            assertEquals("the ticket is a request the app decided to make", "XMLHttpRequest", post.header("X-Requested-With"))
            for (load in listOf(spend, file)) {
                assertEquals("Bearer tok-alice", load.header("Authorization"))
                assertNull("a download is a load: ${load.target}", load.header("X-Requested-With"))
            }
            assertEquals(3, server.asked.size)
        }
    }

    @Test
    fun aSubpathIsKeptAtEveryStep() {
        plugin(prefix = "/chat").use { server ->
            val saved = download(VillaNetApi(server.client("/chat")))
            assertArrayEquals(video, saved.bytes)
            assertTrue(server.asked.all { it.path.startsWith("/chat/plugins/ceo.villa.matty/api/v1/clips/download") })
        }
    }

    @Test
    fun aRedirectAnywhereElseIsNeverFollowed() {
        for (elsewhere in listOf(
            "https://evil.example/plugins/ceo.villa.matty/api/v1/clips/download?d=x",
            "//evil.example/download?d=x",
            "/download?d=x",
            "../other?d=x",
            "upload?d=x",
            "",
        )) {
            plugin(location = elsewhere).use { server ->
                val e = runCatching { download(VillaNetApi(server.client())) }.exceptionOrNull()
                assertTrue("$elsewhere: refused", e != null)
                assertEquals("$elsewhere: nothing asked after the redirect", 2, server.asked.size)
            }
        }
    }

    @Test
    fun theNextAddressIsResolvedAgainstTheAnswerThatCarriedIt() {
        val base = "https://chat.example.test/chat/plugins/ceo.villa.matty".toHttpUrl()
        val from = "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/clips/download?t=$ticket".toHttpUrl()
        assertEquals(
            "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/clips/download?d=x.1.s",
            clipDownloadNext(base, from, "download?d=x.1.s").toString(),
        )
        assertEquals(
            "an absolute one on the same origin and path",
            "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/clips/download?d=x.1.s",
            clipDownloadNext(base, from, "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/clips/download?d=x.1.s").toString(),
        )
        assertNull("another port", clipDownloadNext(base, from, "https://chat.example.test:8443/chat/plugins/ceo.villa.matty/api/v1/clips/download?d=x"))
        assertNull("plain http", clipDownloadNext(base, from, "http://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/clips/download?d=x"))
        assertNull("the subpath dropped", clipDownloadNext(base, from, "/plugins/ceo.villa.matty/api/v1/clips/download?d=x"))
        assertNull("no address", clipDownloadNext(base, from, "download?t=$ticket"))
        assertNull("none at all", clipDownloadNext(base, from, null))
    }

    @Test
    fun theServersSentenceIsWhatARefusalSays() {
        // The ticket's refusal is the usual body; a spent ticket is a plain page.
        FakePluginServer { q ->
            if (q.method == "POST") FakePluginServer.Answer(403, """{"error":"Downloads are off on this server.","code":"downloads_off"}""")
            else FakePluginServer.Answer(410, "gone")
        }.use { server ->
            val e = runCatching { download(VillaNetApi(server.client())) }.exceptionOrNull() as VillaNetException
            assertEquals("Downloads are off on this server.", e.serverMessage)
            assertEquals(1, server.asked.size)
        }
        FakePluginServer { q ->
            if (q.method == "POST") FakePluginServer.Answer(200, """{"url":"/plugins/ceo.villa.matty/api/v1/clips/download?t=$ticket"}""")
            else FakePluginServer.Answer(410, "This download link has run out or was already used. Press Download in Matty again.\n", mapOf("Content-Type" to "text/plain; charset=utf-8"))
        }.use { server ->
            val e = runCatching { download(VillaNetApi(server.client())) }.exceptionOrNull() as VillaNetException
            assertEquals("This download link has run out or was already used. Press Download in Matty again.", e.serverMessage)
        }
    }

    @Test
    fun theFileIsNamedAsTheServerSaysAndNothingElse() {
        assertEquals("Alice - Big jump - 2026-11-30 1405.mp4", clipFileName(disposition, clipId))
        // The UTF-8 name wins over the plain one, which has stand-ins for what ASCII can't say.
        assertEquals("Zoë - clip.mp4", clipFileName("attachment; filename=\"Zo_ - clip.mp4\"; filename*=UTF-8''Zo%C3%AB%20-%20clip.mp4", clipId))
        assertEquals("Erin - clip.mp4", clipFileName("attachment; filename=\"Erin - clip.mp4\"", clipId))
        // Sanitised: no folders, no direction tricks, no leading dots; always an .mp4.
        assertEquals("passwd.mp4", clipFileName("attachment; filename*=UTF-8''..%2F..%2Fetc%2Fpasswd", clipId))
        assertEquals("invoicefdp.mp4", clipFileName("attachment; filename*=UTF-8''invoice%E2%80%AEfdp.mp4", clipId))
        assertEquals("clip-$clipId.mp4", clipFileName(null, clipId))
        assertEquals("clip-$clipId.mp4", clipFileName("attachment", clipId))
        val long = clipFileName("attachment; filename=\"${"x".repeat(300)}.mp4\"", clipId)
        assertTrue(long.endsWith(".mp4") && long.toByteArray().size <= CLIP_NAME_MAX_BYTES)
    }

    /** The server's own name for a clip, as its Content-Disposition carries it. */
    private fun named(name: String) =
        "attachment; filename=\"x.mp4\"; filename*=UTF-8''" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    @Test
    fun aLongNameLosesPartOfItsTitleNeverWhenTheClipWasMade() {
        assertTrue("under the file system's 255 bytes", CLIP_NAME_MAX_BYTES < 255)
        // The server's longest: a streamer of 40 and a title of 80 characters.
        val streamer = "Alice in Wonderland 2"
        val title = "Speedrun of the whole base, from the first belt to the rocket, in one go, live"
        val saved = clipFileName(named("$streamer - $title - 2026-11-30 1405.mp4"), clipId)
        assertTrue(saved, saved.endsWith(" - 2026-11-30 1405.mp4"))
        assertTrue(saved, saved.startsWith("$streamer - Speedrun"))
        // Two clips with the same long title still differ by when they were made.
        assertTrue(clipFileName(named("$streamer - $title - 2026-11-30 1406.mp4"), clipId) != saved)
        // Measured in UTF-8 bytes, cut between characters, never inside one.
        for (one in listOf("😀", "é", "日", "x")) {
            val wide = clipFileName(named("${one.repeat(40)} - a${one.repeat(80)} - 2026-11-30 1405.mp4"), clipId)
            assertTrue(wide, wide.endsWith(" - 2026-11-30 1405.mp4"))
            assertTrue(wide, wide.toByteArray().size <= CLIP_NAME_MAX_BYTES)
            // A lone half of a character would come back from UTF-8 as "?".
            assertEquals("whole characters only", wide, String(wide.toByteArray(), Charsets.UTF_8))
            assertTrue(wide, wide.startsWith(one))
        }
        // A name without the time keeps its end too, as short as it must be.
        val bare = clipFileName(named("😀".repeat(100) + ".mp4"), clipId)
        assertTrue(bare, bare.toByteArray().size <= CLIP_NAME_MAX_BYTES && bare.endsWith("😀.mp4"))
        assertEquals(bare, String(bare.toByteArray(), Charsets.UTF_8))
    }

    @Test
    fun aTitleCutInsideACharacterLosesTheWholeCharacter() {
        // A bare name is cut at 120 characters; here that falls between the two halves of the emoji.
        val cut = clipFileName(named("a".repeat(119) + "😀" + " - 2026-11-30 1405.mp4"), clipId)
        assertEquals("a".repeat(119) + " - 2026-11-30 1405.mp4", cut)
        assertEquals("whole characters only", cut, String(cut.toByteArray(), Charsets.UTF_8))
        // One character earlier, the emoji fits whole and stays.
        val whole = clipFileName(named("a".repeat(118) + "😀" + " - 2026-11-30 1405.mp4"), clipId)
        assertEquals("a".repeat(118) + "😀 - 2026-11-30 1405.mp4", whole)
    }

    @Test
    fun theCopySaysHowFarItGotAndStopsWhenNotWanted() {
        val out = ByteArrayOutputStream()
        val said = mutableListOf<Int>()
        val n = Downloader.copyCounting(ByteArrayInputStream(video), out, video.size.toLong(), { said += it }) { true }
        assertEquals(video.size.toLong(), n)
        assertArrayEquals(video, out.toByteArray())
        assertEquals(100, said.last())
        assertEquals("each percentage once, rising", said.distinct().sorted(), said)
        // Of unknown length: no percentage.
        val unknown = mutableListOf<Int>()
        Downloader.copyCounting(ByteArrayInputStream(video), ByteArrayOutputStream(), -1, { unknown += it }) { true }
        assertTrue(unknown.isEmpty())
        // Given up: it stops.
        val e = runCatching { Downloader.copyCounting(ByteArrayInputStream(video), ByteArrayOutputStream(), video.size.toLong(), {}) { false } }.exceptionOrNull()
        assertTrue(e is java.util.concurrent.CancellationException)
    }

    @Test
    fun theButtonIsThereForALinkedReaderOfAClipThatMayBeDownloaded() {
        val clip = VnClip(id = clipId, canDownload = true)
        val linked = VnAccess(access = "linked", configured = true)
        assertTrue(clipDownloadShown(clip, linked))
        assertFalse("the admin's switch is off, or the streamer's", clipDownloadShown(clip.copy(canDownload = false), linked))
        assertFalse("let in", clipDownloadShown(clip, linked.copy(access = "letIn")))
        assertFalse("locked", clipDownloadShown(clip, linked.copy(access = "locked")))
        assertFalse(clipDownloadShown(null, linked))
        assertFalse(clipDownloadShown(clip, null))
        assertEquals("Download", downloadWords(null))
        assertEquals("0%", downloadWords(0))
        assertEquals("37%", downloadWords(37))
    }

    @Test
    fun theButtonKeepsItsWidthWhileItCounts() {
        // The widest words it can show reserve its width: the idle word and the last percentage.
        assertEquals(listOf(downloadWords(null), downloadWords(100)), DOWNLOAD_RESERVED)
        val ui = panelSource()
        val at = ui.indexOf("private fun ClipDownloadButton(").also { assertTrue(it >= 0) }
        val button = ui.substring(at, ui.indexOf("\n}\n", at))
        // Each reserved word is laid out unseen and unread, in the same style as the words shown,
        // whose figures are all one width, so the pill and the thumbs up beside it never move.
        val words = button.indexOf("fontFeatureSettings = \"tnum\"")
        val reserved = button.indexOf("for (widest in if (short) DOWNLOAD_RESERVED.takeLast(1) else DOWNLOAD_RESERVED) Text(widest, style = words, maxLines = 1, modifier = Modifier.alpha(0f).clearAndSetSemantics {})")
        val shown = button.indexOf("Text(downloadWords(percent), color = c.title, style = words, maxLines = 1)")
        assertTrue(button, words >= 0 && reserved > words && shown > reserved)
    }

    /**
     * On a small phone on its side the card is lower than two buttons and a name: Download is its icon
     * there, so that it stays beside the thumbs up, and the name, Share and Report keep their room.
     */
    @Test
    fun onASmallPhoneOnItsSideDownloadIsItsIconAndStillSaysItsName() {
        val ui = panelSource()
        val viewer = ui.substring(ui.indexOf("internal fun ClipViewer("))
        assertTrue(viewer.contains("{ thumbs(tall < 240.dp) }"))
        assertTrue("under the video there is room for the word", viewer.contains("{ thumbs(false) }"))
        val at = ui.indexOf("private fun ClipDownloadButton(").also { assertTrue(it >= 0) }
        val button = ui.substring(at, ui.indexOf("\n}\n", at))
        assertTrue(button.contains("if (short && percent == null) return@Row"))
        // Without its word on screen it is named for a screen reader all the same, and says how far it is only once it is.
        assertTrue(button.contains("if (percent == null && !short) Modifier else Modifier.semantics(mergeDescendants = true) {"))
        assertTrue(button.contains("if (percent != null) stateDescription = downloadWords(percent)"))
    }

    @Test
    fun theClipGoesToMoviesMattyPendingUntilWholeWithNoNewPermission() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main") }.first { it.isDirectory }
        val saver = File(main, "java/ceo/villa/matty/data/net/Downloader.kt").readText()
        val clip = saver.substring(saver.indexOf("fun saveClip("))
        assertTrue(clip.contains("MediaStore.Video.Media.EXTERNAL_CONTENT_URI"))
        assertTrue(clip.contains("Environment.DIRECTORY_MOVIES + \"/Matty\""))
        assertTrue(clip.contains("put(MediaStore.Video.Media.IS_PENDING, 1)"))
        assertTrue(clip.contains("put(MediaStore.Video.Media.IS_PENDING, 0)"))
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertFalse(manifest.contains("WRITE_EXTERNAL_STORAGE") || manifest.contains("READ_MEDIA_VIDEO"))
    }
}
