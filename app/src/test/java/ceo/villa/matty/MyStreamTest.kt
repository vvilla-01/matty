package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.HeldEnd
import ceo.villa.matty.plugins.villanet.STREAM_TITLE_MAX
import ceo.villa.matty.plugins.villanet.StreamInfo
import ceo.villa.matty.plugins.villanet.TOKEN_SHOWN_MS
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.VnClipTail
import ceo.villa.matty.plugins.villanet.VnClipsInfo
import ceo.villa.matty.plugins.villanet.VnClipsStreamer
import ceo.villa.matty.plugins.villanet.VnMe
import ceo.villa.matty.plugins.villanet.VnMeAccount
import ceo.villa.matty.plugins.villanet.VnMeTwitch
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnStream
import ceo.villa.matty.plugins.villanet.VnStreamProfile
import ceo.villa.matty.plugins.villanet.allowClipsOfMyStream
import ceo.villa.matty.plugins.villanet.allowDownloadsOfMyClips
import ceo.villa.matty.plugins.villanet.clipTime
import ceo.villa.matty.plugins.villanet.clipsDisagree
import ceo.villa.matty.plugins.villanet.guessedStream
import ceo.villa.matty.plugins.villanet.heldEnd
import ceo.villa.matty.plugins.villanet.keptNotice
import ceo.villa.matty.plugins.villanet.listed
import ceo.villa.matty.plugins.villanet.ofMyStreamLine
import ceo.villa.matty.plugins.villanet.ownClips
import ceo.villa.matty.plugins.villanet.ownStream
import ceo.villa.matty.plugins.villanet.saveStreamTitle
import ceo.villa.matty.plugins.villanet.streamProfile
import ceo.villa.matty.plugins.villanet.titleLength
import ceo.villa.matty.plugins.villanet.titleTyped
import ceo.villa.matty.plugins.villanet.unlinkWords
import ceo.villa.matty.plugins.villanet.wipeHeldStream
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The reader's own stream: which one it is, what is kept of it, and what unlinking takes with it. */
class MyStreamTest {
    private val me = "me"
    private val clips = VnClipsInfo(enabled = true, lengthSeconds = 120)
    private val own = VnStream(handle = "s1", userId = me, linkSource = "manual", clip = "ready")
    private val now = 1_790_000_000_000L
    private val linked = VnAccess(access = "linked", version = "4.11.0")
    private val letIn = VnAccess(access = "letIn", version = "4.11.0")

    @Test
    fun aTitleIsOneLineAndNoLongerThanTheServerTakes() {
        assertEquals("a b", titleTyped("a\nb"))
        assertEquals("a b", titleTyped("a\r\n\r\nb"))
        assertEquals(STREAM_TITLE_MAX, titleLength(titleTyped("x".repeat(300))))
        // Counted as the server counts: a face is one, though it is two in memory, and is never cut in half.
        val faces = "\uD83D\uDE00".repeat(250)
        assertEquals("\uD83D\uDE00".repeat(200), titleTyped(faces))
        assertEquals("nothing to cut", titleTyped("nothing to cut"))
        assertEquals("", titleTyped(""))
    }

    @Test
    fun onlyAStreamLinkedByHandIsTheReadersOwn() {
        val guessed = own.copy(handle = "s2", linkSource = "username")
        val twitch = own.copy(handle = "s3", linkSource = "twitch", source = "twitch")
        assertEquals("s1", ownStream(VnSnapshot(streams = listOf(guessed, twitch, own)), me)?.handle)
        assertNull(ownStream(VnSnapshot(streams = listOf(guessed, twitch, own.copy(alwaysOn = true), own.copy(userId = "x"))), me))
        assertNull(ownStream(null, me))
        assertEquals("s2", guessedStream(VnSnapshot(streams = listOf(own, guessed)), me)?.handle)
        // Streams nobody is behind have no id either.
        assertNull("nobody signed in", ownStream(VnSnapshot(streams = listOf(own.copy(userId = ""))), ""))
        assertNull(guessedStream(VnSnapshot(streams = listOf(guessed.copy(userId = ""))), ""))
    }

    @Test
    fun theHeldEndIsTheReadersOwnAndLetsGoInTime() {
        val tail = VnClipTail(handle = "s1", userId = me, until = now + 60_000, heldMs = 90_000)
        // Live again: the end of the run before, as the stream itself says.
        val again = own.copy(clipTail = now + 30_000)
        assertEquals(HeldEnd("s1", now + 30_000, 90_000), heldEnd(VnSnapshot(streams = listOf(again), clipTails = listOf(tail)), me, again, "s1", now))
        assertNull(heldEnd(VnSnapshot(streams = listOf(again)), me, again, "s1", now + 30_000))
        // Off the air: under the name it had, or the only one that is theirs.
        val off = VnSnapshot(clipTails = listOf(tail, tail.copy(handle = "s9", userId = "other")))
        assertEquals("s1", heldEnd(off, me, null, "s1", now)?.handle)
        assertEquals("s1", heldEnd(off, me, null, null, now)?.handle)
        assertNull("somebody else's under the same name", heldEnd(VnSnapshot(clipTails = listOf(tail.copy(userId = "other"))), me, null, "s1", now))
        assertNull("let go", heldEnd(off, me, null, "s1", now + 60_000))
        assertNull("which of two is not guessed", heldEnd(VnSnapshot(clipTails = listOf(tail, tail.copy(handle = "s2"))), me, null, null, now))
    }

    @Test
    fun whatIsKeptIsSaidAsItStands() {
        val said = VnClipsStreamer(allowed = true, downloads = true)
        fun of(stream: VnStream?, end: HeldEnd? = null, just: Boolean = false, s: VnClipsStreamer? = said, c: VnClipsInfo? = clips) = ownClips(s, c, stream, end, just, now)
        val live = of(own)!!
        assertEquals("Clips are on: the last 2:00 of your stream is kept on this server so viewers can clip it.", live.line)
        assertEquals("s1", live.wipe)
        assertEquals("2:00", live.wipeTime)
        // Just back after a drop: about to be kept, and nothing to wipe yet.
        assertEquals(live.line, of(own.copy(clip = "starting"))!!.line)
        assertNull(of(own.copy(clip = "starting"))!!.wipe)
        // Switched on a moment ago, the stream still says off.
        assertEquals(live.line, of(own.copy(clip = "off"), just = true)!!.line)
        for (state in listOf("off", "failed", "unsupported", "full", "queued")) {
            val not = of(own.copy(clip = state))!!
            assertEquals(state, "Clips are on, but your stream can't be kept for clipping just now.", not.line)
            assertNull(state, not.wipe)
        }
        assertEquals("When you're live, the last 2:00 of your stream is kept on this server so viewers can clip it.", of(null)!!.line)
        // Off the air, its end held.
        val ended = of(null, HeldEnd("s1", now + 125_000, 45_000))!!
        assertEquals("Your stream has stopped. Its last 0:45 is held here for 3 more minutes, so viewers who were watching can clip it.", ended.line)
        assertEquals("s1", ended.wipe)
        assertEquals("0:45", ended.wipeTime)
        assertTrue(of(null, HeldEnd("s1", now + 1))!!.line.contains("Its last 2:00 is held here for 1 more minute,"))
        assertNull("let go meanwhile", of(null, HeldEnd("s1", now))!!.wipe)
        // Live and failing now, with the end of the run before held: that can still be wiped.
        assertEquals("s1", of(own.copy(clip = "failed"), HeldEnd("s1", now + 60_000))!!.wipe)
        // Off: nothing kept, nothing to wipe, and downloads still theirs to decide.
        val off = of(own, HeldEnd("s1", now + 60_000), s = VnClipsStreamer(allowed = false, downloads = false))!!
        assertEquals(false, off.allowed)
        assertNull(off.wipe)
        assertEquals(false, off.downloads)
        // Clips off on the server: only downloads are left to decide, and only while the admin allows any.
        for (none in listOf(null, clips.copy(enabled = false))) {
            assertEquals(true, of(own, c = none)!!.downloads)
            assertNull(of(own, c = none)!!.allowed)
            assertEquals("Clips are off on this server, so nothing of your stream is kept.", of(own, c = none)!!.line)
            assertNull(of(own, s = VnClipsStreamer(allowed = true), c = none))
        }
        assertNull("not known", of(own, s = null))
    }

    @Test
    fun theFeedSaysWhileTheLastMinutesAreKept() {
        val snap = VnSnapshot(clips = clips, streams = listOf(own))
        val yes = VnClipsStreamer(allowed = true)
        val live = keptNotice(linked, yes, snap, me, null, now)!!
        assertEquals("Clips are on: the last 2:00 of your stream is kept on this server so viewers can clip it.", live.words)
        assertFalse(live.linkToStop)
        // A plugin that can't be asked for the switch still says what is kept, on the stream.
        assertEquals(live, keptNotice(linked, null, snap, me, null, now))
        for (state in listOf("off", "failed", "")) assertNull(state, keptNotice(linked, yes, snap.copy(streams = listOf(own.copy(clip = state))), me, null, now))
        assertNull("just switched off", keptNotice(linked, VnClipsStreamer(allowed = false), snap, me, null, now))
        assertNull("clips off here", keptNotice(linked, yes, snap.copy(clips = clips.copy(enabled = false)), me, null, now))
        // Off the air, the end held; then nothing.
        val off = VnSnapshot(clips = clips, clipTails = listOf(VnClipTail(handle = "s1", userId = me, until = now + 60_000)))
        assertTrue(keptNotice(linked, yes, off, me, "s1", now)!!.words.startsWith("Your stream has stopped."))
        assertNull(keptNotice(linked, yes, off, me, "s1", now + 60_000))
        // Let in, with a stream that only carries their username.
        val guessed = snap.copy(streams = listOf(own.copy(linkSource = "username")))
        val theirs = keptNotice(letIn, null, guessed, me, null, now)!!
        assertEquals("Your stream is being kept for clipping. Link it to switch that off.", theirs.words)
        assertTrue(theirs.linkToStop)
        assertNull(keptNotice(letIn, null, snap.copy(streams = listOf(own.copy(linkSource = "username", clip = "off"))), me, null, now))
        assertNull("locked readers are shown nothing", keptNotice(VnAccess(access = "locked"), null, guessed, me, null, now))
        assertNull(keptNotice(null, yes, snap, me, null, now))
    }

    @Test
    fun aSwitchThatDisagreesWithTheStreamIsReadAgain() {
        assertNull(clipsDisagree(own, true))
        assertNull(clipsDisagree(own.copy(clip = "off"), false))
        assertNotNull("switched off elsewhere", clipsDisagree(own.copy(clip = "off"), true))
        assertNotNull("switched on elsewhere", clipsDisagree(own, false))
        assertNull(clipsDisagree(own.copy(clip = ""), true))
        assertNull(clipsDisagree(own, null))
        assertNull(clipsDisagree(null, true))
    }

    @Test
    fun unlinkingSaysWhatTheReaderCanStillDoAndWhatGoesAndStays() {
        val locks = unlinkWords("VillaNET", VnMe(alsoLetIn = false))
        assertEquals("VillaNET locks for you until you enter your bearer token again.", locks.after)
        assertTrue(locks.goes.any { "upvotes" in it })
        assertTrue(locks.stays.none { "disconnect" in it })
        assertEquals("You will only be able to watch, until you enter your bearer token again.", unlinkWords("VillaNET", VnMe(alsoLetIn = true)).after)
        val member = unlinkWords("VillaNET", VnMe(alsoLetIn = true, alsoMember = true))
        assertTrue(member.after.startsWith("You stay a member"))
        assertTrue("a member's votes go on counting", member.goes.none { "upvotes" in it })
        // Not known: neither is promised.
        assertTrue(unlinkWords("VillaNET", null).after.startsWith("Unless you are let in"))
        // Accounts stay connected.
        val two = unlinkWords("VillaNET", VnMe(alsoLetIn = false, twitch = VnMeTwitch(login = "alice_live"), steam = VnMeAccount(connected = true, name = "Alice")))
        assertTrue(two.stays.contains("Your Twitch and Steam accounts. You can still disconnect them"))
        assertTrue(unlinkWords("VillaNET", VnMe(steam = VnMeAccount(connected = true, name = "Alice"))).stays.contains("Your Steam account. You can still disconnect it"))
        assertEquals("a, b and c", listed(listOf("a", "b", "c")))
        assertEquals("a", listed(listOf("a")))
    }

    @Test
    fun clipsOfTheirStreamAreCounted() {
        val mine = VnClip(id = "1", ofMyStream = true)
        assertEquals("", ofMyStreamLine(null))
        assertEquals("", ofMyStreamLine(listOf(VnClip(id = "2", mine = true))))
        assertEquals("1 clip of your stream. You can delete it from Clips.", ofMyStreamLine(listOf(mine)))
        assertEquals("2 clips of your stream. You can delete them from Clips.", ofMyStreamLine(listOf(mine, mine.copy(id = "3"))))
        assertEquals("0:45", clipTime(45_000))
        assertEquals("2:00", clipTime(119_800))
    }

    // ---- what is asked of the server ----

    private val sent = mutableListOf<String>()

    /** A server that answers [body] to everything, and what it was asked, in [sent]. */
    private fun api(body: String): VillaNetApi {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val r = chain.request()
            sent += "${r.method} ${r.url.encodedPath.substringAfter("/api/v1")}${r.url.encodedQuery?.let { "?$it" }.orEmpty()} ${r.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()}".trim()
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        return VillaNetApi(MattermostClient("https://chat.example.test", "token", http))
    }

    @Test
    fun theRoutesAreAskedAsTheServerTakesThem() = runBlocking {
        assertEquals(VnStreamProfile(available = true, motd = "Hytale", isPublic = false), api("""{"available":true,"motd":"Hytale","isPublic":false}""").streamProfile())
        api("""{"available":true,"motd":"","isPublic":true}""").saveStreamTitle("")
        assertEquals(false, api("""{"allowed":false}""").allowClipsOfMyStream(false).allowed)
        assertEquals(true, api("""{"downloads":true}""").allowDownloadsOfMyClips(true).downloads)
        assertEquals(2, api("""{"ok":true,"draftsRemoved":2}""").wipeHeldStream("a b").draftsRemoved)
        assertEquals(
            listOf(
                "GET /me/profile",
                """POST /me/profile {"motd":"","isPublic":true}""",
                """PUT /clips/streamer {"allow":false}""",
                """PUT /clips/streamer {"downloads":true}""",
                "POST /clips/wipe?handle=a+b {}",
            ), sent,
        )
    }

    @Test
    fun aStreamIsOnlyHiddenWhenTheServerSaysSo() {
        assertFalse("nothing read yet", StreamInfo().hidden)
        // It can't be had: the answer says why, and nothing of the list.
        val not = MattermostJson.decodeFromString(VnStreamProfile.serializer(), """{"available":false,"motd":"","isPublic":false,"message":"Link your stream first."}""")
        assertFalse(not.available)
        assertEquals("Link your stream first.", not.message)
        assertTrue(StreamInfo(held = VnStreamProfile(available = true, isPublic = false)).hidden)
    }

    // ---- the token's field ----

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }

    /** The token can be read for fifteen seconds after a tap, kept out of screenshots, and never once it is sent or Matty has left the front. */
    @Test
    fun theTokenIsShownForAShortTimeOnly() {
        assertEquals(15_000L, TOKEN_SHOWN_MS)
        val ui = File(main, "MyStreamUi.kt").readText()
        val field = ui.substring(ui.indexOf("internal fun TokenField("), ui.indexOf("\n}\n", ui.indexOf("internal fun TokenField(")))
        assertTrue("dots to begin with, and never kept", field.contains("var shown by remember { mutableStateOf(false) }"))
        assertTrue(field.contains("LaunchedEffect(shown) { if (shown) { delay(TOKEN_SHOWN_MS); shown = false } }"))
        assertTrue(field.contains("LaunchedEffect(sending) { if (sending) shown = false }"))
        assertTrue(field.contains("LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { shown = false }"))
        assertTrue(field.contains("visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation()"))
        assertTrue(field.contains("SecureWindow.hold(activity)") && field.contains("SecureWindow.release(activity)"))
        // The field is mostly in a dialog, whose LocalContext is a wrapper: cast to an activity it is null, and nothing would be held.
        assertTrue(field.contains("val activity = LocalActivity.current"))
        assertFalse(ui.contains("LocalContext.current as"))
        // The one form for a token uses it, and the token itself is never kept over a rebuild.
        val form = File(main, "VillaNetUi.kt").readText().let { it.substring(it.indexOf("internal fun LinkForm("), it.indexOf("\n}\n", it.indexOf("internal fun LinkForm("))) }
        assertTrue(form.contains("TokenField(token, sending = busy, onSend = send) { token = it; status = null }"))
        assertTrue(form.contains("var token by remember { mutableStateOf(\"\") }"))
        // Closed before the server has answered, the form still has what was known of the stream before dropped.
        assertTrue(form.contains("status = plugin.myStream.link(token)"))
        assertTrue(File(main, "MyStreamFeature.kt").readText().contains("r.scope.async { plugin.link(token).also { if (it == null) relinked() } }.await()"))
    }
}
