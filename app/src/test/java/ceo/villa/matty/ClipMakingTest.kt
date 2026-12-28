package ceo.villa.matty

import androidx.media3.common.Player
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.ClipDesk
import ceo.villa.matty.plugins.villanet.ClipMaker
import ceo.villa.matty.plugins.villanet.ClipOffer
import ceo.villa.matty.plugins.villanet.ClipStep
import ceo.villa.matty.plugins.villanet.ClipTrouble
import ceo.villa.matty.plugins.villanet.Trim
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.VnDraft
import ceo.villa.matty.plugins.villanet.VnDrafts
import ceo.villa.matty.plugins.villanet.VnPerson
import ceo.villa.matty.plugins.villanet.VnSharedTo
import ceo.villa.matty.plugins.villanet.clipOffer
import ceo.villa.matty.plugins.villanet.deleteClip
import ceo.villa.matty.plugins.villanet.deleteClipAsAdmin
import ceo.villa.matty.plugins.villanet.discardDraft
import ceo.villa.matty.plugins.villanet.draftVideoUrl
import ceo.villa.matty.plugins.villanet.drafts
import ceo.villa.matty.plugins.villanet.makeDraft
import ceo.villa.matty.plugins.villanet.onlyOwnIsNew
import ceo.villa.matty.plugins.villanet.publishDraft
import ceo.villa.matty.plugins.villanet.setDraftPicture
import ceo.villa.matty.plugins.villanet.streamStaysQuiet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException

private const val D1 = "d1d1d1d1d1d1d1d1"
private const val D2 = "d2d2d2d2d2d2d2d2"

/** Making a clip: from the scissors to the clip, and everything that can come between. */
class ClipMakingTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private var clock = 1_790_000_000_000L

    @After fun over() = scope.cancel()

    private fun draft(id: String = D1, state: String = "ready", handle: String = "h", source: String = "live", at: Long = clock) = VnDraft(
        id = id, handle = handle, source = source, state = state, createdAt = at, expiresAt = at + 7_200_000, durationMs = 118_000, streamer = VnPerson("u-dave", name = "Dave"),
    )

    private fun refused(code: String, words: String = "No: $code.", status: Int = 409) = VillaNetException(code, words, status, words)

    /** A server that answers as it is told, and remembers what it was asked. */
    private inner class Desk : ClipDesk {
        val asked = mutableListOf<String>()
        val notices = mutableListOf<String>()
        var onMake: suspend () -> VnDraft = { draft() }
        var held: () -> List<VnDraft> = { emptyList() }
        var onDiscard: () -> Unit = {}
        var onPublish: suspend () -> VnClip = { VnClip(id = D1, title = "that jump") }
        var onClip: () -> VnClip = { throw refused(VillaNetApi.CLIP_GONE, status = 410) }
        var tunesIn = false

        override suspend fun make(handle: String, source: String): VnDraft { asked += "make $handle $source"; return onMake() }
        override suspend fun drafts(): List<VnDraft> { asked += "drafts"; return held() }
        override suspend fun discard(id: String) { asked += "discard $id"; onDiscard() }
        override suspend fun picture(draft: VnDraft, trim: Trim) { asked += "picture ${draft.id}" }
        override suspend fun publish(id: String, title: String, trim: Trim): VnClip { asked += "publish $id [$title] ${trim.inMs}-${trim.outMs}"; return onPublish() }
        override suspend fun clip(id: String): VnClip { asked += "clip $id"; return onClip() }
        override suspend fun tuneInAgain(handle: String): Boolean { asked += "tune in $handle"; return tunesIn }
        override fun now(): Long = clock
        override fun words(failure: String, e: Throwable): String = (e as? VillaNetException)?.serverMessage?.let { "$failure: $it" } ?: "$failure."
        override fun notice(text: String) { notices += text }
    }

    private val desk = Desk()
    private val published = mutableListOf<VnClip>()

    /** Waits longer than an hour (a draft's end) never pass by themselves here; every other one is over at once. */
    private val waits = mutableListOf<Long>()
    private val draftEnds = CompletableDeferred<Unit>()
    private val maker = ClipMaker(scope, desk, onPublished = { published += it }) { ms ->
        waits += ms
        if (ms > 3_600_000) draftEnds.await()
    }

    private fun cut() = maker.cut("h", "live", "Dave's stream", 120)

    @Test
    fun aPressCutsADraftThatIsTrimmedNamedAndPublished() {
        val server = CompletableDeferred<VnDraft>()
        desk.onMake = { server.await() }
        cut()
        val e = maker.editing.value!!
        assertEquals("the editor is there while the server cuts", ClipStep.Cutting, e.step)
        assertSame(e, maker.cutting.value)
        // Named already, before there is anything to see.
        e.title = "that jump "
        server.complete(draft())
        assertEquals(ClipStep.Ready, e.step)
        assertNull(maker.cutting.value)
        assertEquals("all of it, to begin with", Trim.of(118_000), e.trim)
        assertEquals(listOf(D1), maker.drafts.value!!.map { it.id })
        e.trim = e.trim.startAt(30_000).endAt(75_000)
        maker.publish(e)
        assertEquals(listOf("make h live", "picture $D1", "publish $D1 [that jump] 30000-75000"), desk.asked)
        assertEquals(ClipStep.Published, e.step)
        assertEquals("that jump", e.clip!!.title)
        assertEquals("it waits no more", emptyList<VnDraft>(), maker.drafts.value)
        assertEquals(1, published.size)
        assertEquals("all of it was seen", emptyList<String>(), desk.notices)
    }

    @Test
    fun oneIsCutAtATimeAndAPressMeanwhileShowsIt() {
        desk.onMake = { CompletableDeferred<VnDraft>().await() }
        cut()
        val e = maker.editing.value!!
        maker.close()
        assertNull(maker.editing.value)
        cut()
        assertSame(e, maker.editing.value)
        assertEquals(1, desk.asked.size)
        maker.close()
        maker.showCutting()
        assertSame(e, maker.editing.value)
    }

    @Test
    fun closedWhileTheServerCutsTheDraftWaits() {
        val server = CompletableDeferred<VnDraft>()
        desk.onMake = { server.await() }
        cut()
        maker.close()
        server.complete(draft())
        assertNull("it doesn't open by itself", maker.editing.value)
        assertEquals(1, desk.notices.size)
        assertTrue(desk.notices.single(), desk.notices.single().startsWith("Your clip from Dave's stream is ready to trim."))
        maker.open(maker.drafts.value!!.single(), 120)
        assertEquals(ClipStep.Ready, maker.editing.value!!.step)
    }

    @Test
    fun aDraftKeepsWhatWasTypedAndChosenForLater() {
        cut()
        val e = maker.editing.value!!
        e.title = "half a name"
        e.trim = e.trim.startAt(20_000)
        maker.close()
        maker.open(draft(), 120)
        assertSame(e, maker.editing.value)
        assertEquals("half a name", maker.editing.value!!.title)
        assertEquals(20_000L, maker.editing.value!!.trim.inMs)
        // One of another session starts afresh.
        maker.open(draft(D2), 120)
        assertEquals("", maker.editing.value!!.title)
        assertEquals("Dave's stream", maker.editing.value!!.whose)
    }

    @Test
    fun aRefusalIsSaidInTheServersWords() {
        desk.onMake = { throw refused("streamer_off", "Dave has switched clipping off.", 403) }
        cut()
        val e = maker.editing.value!!
        assertEquals(ClipStep.Failed, e.step)
        assertEquals(ClipTrouble("Dave has switched clipping off."), e.trouble)
        assertEquals("nothing is asked twice", listOf("make h live"), desk.asked)
        // Three drafts already: they are shown, and once one has gone it can be tried again.
        desk.onMake = { throw refused("draft_cap") }
        maker.cutAgain(e)
        assertEquals(ClipOffer.Drafts, e.trouble!!.offer)
        desk.onMake = { draft() }
        maker.cutAgain(e)
        assertEquals(ClipStep.Ready, e.step)
        assertNull(e.trouble)
        maker.cutAgain(e)
        assertEquals("a cut one isn't cut again", 3, desk.asked.count { it.startsWith("make") })
    }

    @Test
    fun aServerThatForgotWhoWatchesIsToldOnce() {
        var asks = 0
        desk.tunesIn = true
        desk.onMake = { if (asks++ == 0) throw refused("not_watching") else draft() }
        cut()
        assertEquals(listOf("make h live", "tune in h", "make h live"), desk.asked)
        assertEquals(ClipStep.Ready, maker.editing.value!!.step)
        // Still not: that is the answer.
        maker.close()
        desk.asked.clear()
        desk.onMake = { throw refused("not_watching") }
        cut()
        assertEquals(listOf("make h live", "tune in h", "make h live"), desk.asked)
        assertEquals(ClipStep.Failed, maker.editing.value!!.step)
        // The end of a stream can't be tuned in to.
        maker.close()
        desk.asked.clear()
        maker.cut("h", "tail", "Dave's stream", 120)
        assertEquals(listOf("make h tail"), desk.asked)
    }

    @Test
    fun aCutWhoseAnswerIsLostIsLookedForNotAskedAgain() {
        desk.held = { listOf(draft(D2, at = clock - 60_000)) }
        runBlocking { maker.refresh().join() }
        desk.asked.clear()
        var looks = 0
        desk.onMake = { throw SocketTimeoutException("timeout") }
        desk.held = {
            when (++looks) {
                1 -> throw IOException("still no network")
                2 -> listOf(draft(D2, at = clock - 60_000))
                else -> listOf(draft(D1), draft(D2, at = clock - 60_000))
            }
        }
        cut()
        assertEquals(1, desk.asked.count { it.startsWith("make") })
        assertEquals("the one made since, not the one there before", D1, maker.editing.value!!.draft!!.id)
        assertEquals(3, looks)
        assertEquals("each once in the list", listOf(D1, D2), maker.drafts.value!!.map { it.id })
    }

    @Test
    fun aCutThatNeverHappenedIsOfferedAgain() {
        desk.onMake = { throw SocketTimeoutException("timeout") }
        // Another stream's, and an old one: neither is it.
        desk.held = { listOf(draft(D1, handle = "x"), draft(D2, at = clock - 60_000)) }
        cut()
        val e = maker.editing.value!!
        assertEquals(ClipStep.Failed, e.step)
        assertEquals(ClipOffer.Again, e.trouble!!.offer)
        assertEquals(10, desk.asked.count { it == "drafts" })
    }

    @Test
    fun aPublishWhoseAnswerIsLostFindsItsClip() {
        cut()
        val e = maker.editing.value!!
        var looks = 0
        desk.onPublish = { throw SocketTimeoutException("timeout") }
        val town = VnSharedTo(channelName = "Town Square")
        desk.held = { listOf(if (looks < 4) draft(state = "publishing") else draft(state = "published").copy(clipId = D1, sharedTo = town)) }
        desk.onClip = { if (++looks < 4) throw refused(VillaNetApi.CLIP_GONE, status = 410) else VnClip(id = D1, title = "found") }
        maker.publish(e)
        assertEquals(ClipStep.Published, e.step)
        assertEquals("found", e.clip!!.title)
        assertEquals("where it was shared was in the lost answer, and is on the draft", town, e.clip!!.sharedTo)
        assertEquals("published once", 1, desk.asked.count { it.startsWith("publish") })
    }

    @Test
    fun aClipThatIsFoundIsPublishedEvenIfTheDraftsCannotBeRead() {
        cut()
        val e = maker.editing.value!!
        desk.onPublish = { throw SocketTimeoutException("timeout") }
        desk.held = { throw IOException("no connection") }
        desk.onClip = { VnClip(id = D1, title = "found") }
        maker.publish(e)
        assertEquals(ClipStep.Published, e.step)
        assertNull(e.clip!!.sharedTo)
        assertFalse("not known, and so not said", e.clip!!.notShared)
    }

    @Test
    fun aPublishThatNeverReachedTheServerCanBeTriedAgain() {
        cut()
        val e = maker.editing.value!!
        e.title = "that jump"
        e.trim = e.trim.startAt(10_000)
        desk.onPublish = { throw SocketTimeoutException("timeout") }
        desk.held = { listOf(draft()) }
        maker.publish(e)
        assertEquals(ClipStep.Ready, e.step)
        assertNotNull(e.trouble)
        assertEquals("as soon as the server says it still waits, twice", 2, desk.asked.count { it.startsWith("clip ") })
        assertEquals("that jump", e.title)
        assertEquals(10_000L, e.trim.inMs)
        desk.onPublish = { VnClip(id = D1) }
        maker.publish(e)
        assertEquals(ClipStep.Published, e.step)
    }

    @Test
    fun aRefusedPublishKeepsTheDraftAndSaysWhatToDo() {
        cut()
        val e = maker.editing.value!!
        desk.onPublish = { throw refused("user_storage_full", "Delete one of your clips first.") }
        maker.publish(e)
        assertEquals(ClipStep.Ready, e.step)
        assertEquals(ClipTrouble("Delete one of your clips first.", ClipOffer.YourClips), e.trouble)
        assertEquals("nothing was lost, so nothing is looked for", 0, desk.asked.count { it.startsWith("clip ") })
        // Closed before the answer: it comes as a notice, and the draft is still there.
        val server = CompletableDeferred<VnClip>()
        desk.onPublish = { server.await() }
        maker.publish(e)
        assertEquals(ClipStep.Publishing, e.step)
        maker.publish(e)
        maker.close()
        server.completeExceptionally(refused("clip_cap", "There is no room."))
        assertEquals(listOf("Couldn't publish the clip: There is no room."), desk.notices)
        assertEquals("a second tap published nothing more", 2, desk.asked.count { it.startsWith("publish") })
        assertEquals(1, maker.drafts.value!!.size)
    }

    @Test
    fun aDraftThatHasGoneIsSaidToBeAndIsNoLongerListed() {
        cut()
        val e = maker.editing.value!!
        desk.onPublish = { throw refused("draft_wiped", "The streamer wiped this part of their stream.", 410) }
        maker.publish(e)
        assertEquals(ClipStep.Gone, e.step)
        assertEquals("The streamer wiped this part of their stream.", e.trouble!!.words)
        assertEquals(emptyList<VnDraft>(), maker.drafts.value)
    }

    @Test
    fun theEditorSaysWhenItsDraftsTimeIsUp() {
        cut()
        val e = maker.editing.value!!
        assertEquals("a moment after the server's own time", listOf(7_201_000L), waits)
        e.title = "too late"
        draftEnds.complete(Unit)
        assertEquals(ClipStep.Gone, e.step)
        assertEquals(ClipMaker.DRAFT_EXPIRED, e.trouble!!.words)
    }

    @Test
    fun comingBackLooksAtTheDraftAgain() {
        cut()
        val e = maker.editing.value!!
        desk.held = { listOf(draft()) }
        maker.lookedAt()
        assertEquals("still there", ClipStep.Ready, e.step)
        desk.held = { throw IOException("no network") }
        maker.lookedAt()
        assertEquals("not answered says nothing about it", ClipStep.Ready, e.step)
        desk.held = { emptyList() }
        maker.lookedAt()
        assertEquals(ClipStep.Gone, e.step)
    }

    @Test
    fun aDraftPublishedFromElsewhereBecomesItsClip() {
        cut()
        val e = maker.editing.value!!
        desk.held = { listOf(draft(state = "published")) }
        desk.onClip = { VnClip(id = D1, title = "from the web") }
        maker.lookedAt()
        assertEquals(ClipStep.Published, e.step)
        assertEquals("from the web", e.clip!!.title)
    }

    @Test
    fun aDraftCutWhileTheListIsReadStays() {
        val answer = CompletableDeferred<List<VnDraft>>()
        val slow = object : ClipDesk by desk {
            override suspend fun drafts(): List<VnDraft> = answer.await()
        }
        val m = ClipMaker(scope, slow) { ms -> if (ms > 3_600_000) draftEnds.await() }
        m.refresh()
        m.cut("h", "live", "Dave's stream", 120)
        answer.complete(listOf(draft(D2)))
        assertEquals(listOf(D1, D2), m.drafts.value!!.map { it.id })
        assertEquals(ClipStep.Ready, m.editing.value!!.step)
    }

    @Test
    fun discardingClosesTheEditorAndADraftAlreadyGoneIsNoFailure() {
        cut()
        val d = maker.editing.value!!.draft!!
        desk.onDiscard = { throw refused("draft_gone", status = 404) }
        maker.discard(d)
        assertNull(maker.editing.value)
        assertEquals(emptyList<VnDraft>(), maker.drafts.value)
        assertEquals(emptyList<String>(), desk.notices)
        // One the server wouldn't let go stays in the list, and is told of.
        cut()
        desk.onDiscard = { throw refused("rate_limited", "Slow down a little.", 429) }
        maker.discard(maker.drafts.value!!.single())
        assertEquals(1, maker.drafts.value!!.size)
        assertEquals(listOf("Couldn't discard the draft: Slow down a little."), desk.notices)
        assertEquals(emptySet<String>(), maker.discarding.value)
    }

    @Test
    fun nothingIsDiscardedWhileItIsPublished() {
        cut()
        val e = maker.editing.value!!
        desk.onPublish = { CompletableDeferred<VnClip>().await() }
        maker.publish(e)
        assertTrue("after ten seconds it says so", e.slow)
        maker.discard(e.draft!!)
        assertEquals(0, desk.asked.count { it.startsWith("discard") })
    }

    /** Closed while it is published, its draft stands in the list, where a discard would do nothing. */
    @Test
    fun theListSaysWhichDraftIsBeingPublished() {
        cut()
        val e = maker.editing.value!!
        val server = CompletableDeferred<VnClip>()
        desk.onPublish = { server.await() }
        maker.publish(e)
        maker.close()
        assertEquals("publishing", maker.drafts.value!!.single().state)
        // The server may not have been asked yet: its picture is still on the way.
        desk.held = { listOf(draft(), draft(D2)) }
        maker.refresh()
        assertEquals(listOf("publishing", "ready"), maker.drafts.value!!.map { it.state })
        assertEquals("and it goes on", ClipStep.Publishing, e.step)
        server.completeExceptionally(refused("clip_cap", "There is no room."))
        assertEquals("it can be discarded again", listOf("ready", "ready"), maker.drafts.value!!.map { it.state })
        maker.discard(maker.drafts.value!!.first())
        assertEquals(listOf(D2), maker.drafts.value!!.map { it.id })
    }

    @Test
    fun aPublishFollowedFromElsewhereThatFailedThereIsNotSaidToGoOn() {
        cut()
        val e = maker.editing.value!!
        var looks = 0
        // Being published when the list was read, and waiting again ever since.
        desk.held = { listOf(draft(state = if (looks++ == 0) "publishing" else "ready")) }
        maker.lookedAt()
        assertEquals(ClipStep.Ready, e.step)
        assertEquals("This clip isn't in Clips yet. If it doesn't show up there in a moment, publish it again.", e.trouble!!.words)
        assertEquals("ready", maker.drafts.value!!.single().state)
    }

    @Test
    fun theReadersOwnClipIsNoNewsWhicheverIsHeardFirst() {
        // The publish was answered before the server told everybody.
        assertTrue(onlyOwnIsNew(own = 900, newest = 500, before = null, seen = 500))
        assertFalse("one of somebody else's they haven't seen", onlyOwnIsNew(own = 900, newest = 700, before = 500, seen = 500))
        // Everybody was told first: the newest is their own.
        assertTrue(onlyOwnIsNew(own = 900, newest = 900, before = 500, seen = 500))
        assertFalse(onlyOwnIsNew(own = 900, newest = 900, before = 700, seen = 500))
        assertFalse("and another came after it", onlyOwnIsNew(own = 900, newest = 950, before = 900, seen = 500))
        assertTrue("the first clip there is", onlyOwnIsNew(own = 900, newest = 900, before = 0, seen = 0))
        assertFalse("no server in hand", onlyOwnIsNew(own = 900, newest = 900, before = 500, seen = null))
    }

    @Test
    fun theStreamIsNotHeardOverWhatStoppedThePreview() {
        val asked = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
        assertFalse("paused by the reader: the stream is heard again", streamStaysQuiet(asked, Player.PLAYBACK_SUPPRESSION_REASON_NONE))
        assertTrue("a call has the sound", streamStaysQuiet(asked, Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS))
        assertTrue(streamStaysQuiet(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY, Player.PLAYBACK_SUPPRESSION_REASON_NONE))
        assertTrue(streamStaysQuiet(Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS, Player.PLAYBACK_SUPPRESSION_REASON_NONE))
    }

    @Test
    fun leavingTheServerDropsEverythingQuietly() {
        val server = CompletableDeferred<VnDraft>()
        desk.onMake = { server.await() }
        cut()
        val e = maker.editing.value!!
        maker.clear()
        server.complete(draft())
        assertEquals("the late answer lands nowhere", ClipStep.Cutting, e.step)
        assertNull(maker.editing.value)
        assertNull(maker.cutting.value)
        assertNull(maker.drafts.value)
        assertEquals(emptyList<String>(), desk.notices)
    }

    @Test
    fun aReaderWhoseStreamIsUnlinkedIsToldWhyTheEditorClosed() {
        cut()
        maker.shut()
        assertNull(maker.editing.value)
        assertEquals(1, desk.notices.size)
        maker.shut()
        assertEquals("nothing was open", 1, desk.notices.size)
    }

    @Test
    fun whatIsOfferedBesideARefusal() {
        assertEquals(ClipOffer.Again, clipOffer("warming_up", false))
        assertEquals(ClipOffer.Again, clipOffer("", true))
        assertEquals(ClipOffer.Clips, clipOffer("duplicate", false))
        assertEquals(ClipOffer.YourClips, clipOffer("clip_cap", false))
        for (final in listOf("blocked", "clips_off", "tail_gone", "not_live", "locked", "storage_full", "something_new")) assertEquals(final, ClipOffer.None, clipOffer(final, false))
    }

    // ---- the routes ----

    /** As the server's draftView is written (server/clips.go). */
    private val draftJson = """
        {"id":"$D1","handle":"h","source":"tail","state":"ready","createdAt":1790000000000,"expiresAt":1790007200000,
         "startAt":1789999880000,"durationMs":118437,"requestedMs":120000,"partial":true,"truncated":false,"width":1920,"height":1080,
         "codecs":"avc1.64002a,opus","bytes":91234567,"hasThumb":true,"streamer":{"userId":"u-dave","username":"dave","displayName":"Dave","name":"Dave"},
         "streamNote":"ops night","tag":{"category":"game","title":"Hytale"},"tailReason":"dropped"}
    """.trimIndent()

    @Test
    fun aDraftIsReadAsTheServerWritesIt() {
        val d = MattermostJson.decodeFromString(VnDraft.serializer(), draftJson)
        assertEquals(D1, d.id)
        assertEquals("tail", d.source)
        assertEquals(118_437L, d.durationMs)
        assertEquals(1_790_007_200_000L, d.expiresAt)
        assertTrue(d.partial && !d.truncated && d.hasThumb)
        assertEquals("Dave", d.streamer.name)
        assertEquals("Hytale", d.tag!!.title)
        assertEquals("dropped", d.tailReason)
        assertEquals(emptyList<VnDraft>(), MattermostJson.decodeFromString(VnDrafts.serializer(), "{}").drafts)
    }

    @Test
    fun theRoutesAreAskedAsTheServerHasThem() {
        val server = FakePluginServer { q ->
            when {
                q.method == "POST" && q.path.endsWith("/clips/drafts") -> FakePluginServer.Answer(201, draftJson)
                q.method == "GET" && q.path.endsWith("/clips/drafts") -> FakePluginServer.Answer(200, """{"drafts":[$draftJson,{"id":"../../x","state":"ready"}]}""")
                q.path.endsWith("/clips/draft/publish") -> FakePluginServer.Answer(201, """{"id":"$D1","title":"that jump","leadMs":420}""")
                else -> FakePluginServer.Answer(200, """{"ok":true}""")
            }
        }
        server.use {
            val api = VillaNetApi(server.client())
            runBlocking {
                assertEquals(D1, api.makeDraft("h", "tail").id)
                assertEquals("an id that can't be a draft's is never asked about", listOf(D1), api.drafts().map { it.id })
                api.setDraftPicture(D1, byteArrayOf(1, 2, 3))
                assertEquals(420L, api.publishDraft(D1, "that jump", 1_000, 46_000).leadMs)
                api.discardDraft(D1)
                api.deleteClip(D1)
                api.deleteClipAsAdmin(D1)
            }
            val root = "/plugins/ceo.villa.matty/api/v1"
            assertEquals(
                listOf(
                    "POST $root/clips/drafts", "GET $root/clips/drafts", "PUT $root/clips/draft/thumb?id=$D1", "POST $root/clips/draft/publish?id=$D1",
                    "DELETE $root/clips/draft?id=$D1", "DELETE $root/clips/clip?id=$D1", "DELETE $root/admin/clips/clip?id=$D1",
                ),
                server.asked.map { "${it.method} ${it.target}" },
            )
            assertEquals("""{"handle":"h","source":"tail"}""", server.asked[0].body)
            assertTrue(server.asked[2].header("Content-Type")!!.startsWith("image/jpeg"))
            assertEquals("""{"title":"that jump","inMs":1000,"outMs":46000}""", server.asked[3].body)
            assertTrue("as the web's own requests are", server.asked.all { it.header("X-Requested-With") == "XMLHttpRequest" && it.header("Authorization") == "Bearer tok-alice" })
            assertTrue(api.draftVideoUrl(D1).endsWith("$root/clips/draft/video?id=$D1"))
            assertEquals("the video is loaded with the session token only", setOf("Authorization"), api.mediaHeaders(api.draftVideoUrl(D1)).keys)
        }
    }

    @Test
    fun aRefusedCutCarriesTheServersCodeAndWords() {
        FakePluginServer { FakePluginServer.Answer(409, """{"error":"You already have 3 drafts.","code":"draft_cap"}""") }.use { server ->
            val e = runCatching { runBlocking { VillaNetApi(server.client()).makeDraft("h", "live") } }.exceptionOrNull() as VillaNetException
            assertEquals("draft_cap", e.code)
            assertEquals("You already have 3 drafts.", e.serverMessage)
            assertFalse(e.message.isNullOrEmpty())
        }
    }
}
