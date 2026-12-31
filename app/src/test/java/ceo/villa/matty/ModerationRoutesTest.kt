package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What a system admin's pages about people ask and send, against the answers the server's handlers write. */
class ModerationRoutesTest {
    private val base = "/plugins/$VILLANET_ID/api/v1/admin"

    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<T, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runBlocking { work(VillaNetApi(server.client())) } to server.asked.single()
        }

    private fun refused(status: Int, body: String, work: suspend (VillaNetApi) -> Unit): VillaNetException =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runCatching { runBlocking { work(VillaNetApi(server.client())) } }.exceptionOrNull() as VillaNetException
        }

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun FakePluginServer.Asked.was(method: String, target: String, body: String? = null) {
        assertEquals(method to base + target, this.method to this.target)
        assertEquals("Bearer tok-alice", header("authorization"))
        assertEquals("the server refuses a change without it", "XMLHttpRequest", header("x-requested-with"))
        if (body != null) assertEquals(json(body), json(this.body))
    }

    // ---- who may watch

    @Test
    fun theLetInList() {
        val (list, asked) = asking(200, """{"people":[{"userId":"u1","username":"ann","name":"Ann Lee","at":5,"byUsername":"root","state":"deactivated"}],"count":1,"max":500,"problem":"","readOnly":true}""") { it.letInList() }
        asked.was("GET", "/let-in")
        assertEquals(VnLetInPerson("u1", "ann", "Ann Lee", 5, "root", LET_IN_DEACTIVATED), list.people.single())
        assertTrue(list.readOnly)
        assertEquals(500, list.max)
    }

    @Test
    fun lettingInTakesAUsernameAndTakingOffAnId() {
        val (added, asked) = asking(200, """{"added":true,"linked":true}""") { it.letIn("ann") }
        asked.was("POST", "/let-in", """{"username":"ann"}""")
        assertEquals(VnLetInAdded(added = true, linked = true), added)
        asking(200, """{"removed":false}""") { it.takeOffLetIn("u 1") }.second.was("DELETE", "/let-in?userId=u+1")
    }

    @Test
    fun aFullListIsRefusedInTheServersWords() {
        val e = refused(409, """{"error":"The list is full.","code":"list_full"}""") { it.letIn("ann") }
        assertEquals("The list is full.", e.serverMessage)
    }

    @Test
    fun unlinkingSaysWhatIsLeft() {
        val (answer, asked) = asking(200, """{"ok":true,"wasLinked":true,"letIn":true,"member":false}""") { it.unlinkPerson("ann") }
        asked.was("POST", "/unlink", """{"username":"ann"}""")
        assertEquals(VnUnlinkedPerson(wasLinked = true, letIn = true, member = false), answer)
    }

    @Test
    fun unlinkingSaysWhatBecameOfABearerTokenMadeHere() {
        val (answer, _) = asking(200, """{"ok":true,"wasLinked":true,"letIn":false,"member":false,"blocked":true,"made":true,"replaced":true}""") { it.unlinkPerson("ann") }
        assertEquals(VnUnlinkedPerson(wasLinked = true, blocked = true, made = true, replaced = true), answer)
    }

    /** The server may have Broadcast Box replace a token before it answers. The usual client would have given up, and said that it couldn't be done. */
    @Test
    fun unlinkingWaitsForBroadcastBoxLongerThanOtherCalls() {
        FakePluginServer { Thread.sleep(700); FakePluginServer.Answer(200, """{"ok":true,"wasLinked":true,"blocked":true,"made":true,"replaced":true}""") }.use { server ->
            val hasty = VillaNetApi(MattermostClient(server.origin, "tok-alice", OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()))
            assertTrue(runCatching { runBlocking { hasty.letIn("ann") } }.exceptionOrNull() is IOException)
            assertTrue(runBlocking { hasty.unlinkPerson("ann") }.replaced)
            server.asked.last().was("POST", "/unlink", """{"username":"ann"}""")
        }
    }

    @Test
    fun whoCantSetUpStreamingIsReadAndLetAgain() {
        val body = """{"on":true,"made":3,"blocked":[{"userId":"u1","username":"ann","name":"Ann Lee","at":5,"byUsername":"root","state":"active"}]}"""
        val (keys, asked) = asking(200, body) { it.publishKeys() }
        asked.was("GET", "/publish-keys")
        assertTrue(keys.on)
        assertEquals(VnLetInPerson("u1", "ann", "Ann Lee", 5, "root", LET_IN_ACTIVE), keys.blocked.single())
        asking(200, """{"ok":true,"allowed":true}""") { it.allowSetUp("u 1") }.second.was("DELETE", "/publish-keys?userId=u+1")
        asking(200, """{"ok":true,"allowed":false}""") { it.allowSetUp("u1") }
        // An older plugin has no such route, and nothing is shown of it. Any other failure is one.
        assertEquals(VnPublishKeys(), asking(404, """{"error":"Unknown endpoint.","code":"not_found"}""") { it.publishKeys() }.first)
        assertEquals("Try later.", refused(503, """{"error":"Try later.","code":"store"}""") { it.publishKeys() }.serverMessage)
    }

    @Test
    fun aStreamIsTakenOverOrAllOfThemAndATokenReset() {
        val done = """{"ok":true,"taken":1,"failed":[{"userId":"u2","username":"bob","error":"No."}]}"""
        val (one, asked) = asking(200, done) { it.takeStreamsOver("u1") }
        asked.was("POST", "/publish-keys/take-over", """{"userId":"u1"}""")
        assertEquals(VnTakenStreams(1, listOf(VnNotTaken("u2", "bob", "No."))), one)
        asking(200, """{"ok":true,"taken":7,"failed":[]}""") { it.takeStreamsOver(null) }.second.was("POST", "/publish-keys/take-over", """{"all":true}""")
        val (told, reset) = asking(200, """{"ok":true,"told":true}""") { it.resetToken("u1") }
        reset.was("POST", "/publish-keys/reset", """{"userId":"u1"}""")
        assertTrue(told.told)
        assertFalse(asking(200, """{"ok":true,"told":false}""") { it.resetToken("u1") }.first.told)
        val refused = refused(409, """{"error":"Take the stream over first.","code":"not_made"}""") { it.resetToken("u1") }
        assertEquals("not_made", refused.code)
        assertEquals("Take the stream over first.", refused.serverMessage)
    }

    @Test
    fun letEverybodyInIsOneSettingOfTheForm() {
        val form = """{"revision":"r7","sections":[{"id":"x","settings":[{"key":"Other","value":"on"}]},{"id":"access","settings":[{"key":"LetEverybodyIn","value":false}]}]}"""
        val (now, asked) = asking(200, form) { it.letEverybodyIn() }
        asked.was("GET", "/settings/form")
        assertEquals(LetEverybodyIn(false, "r7"), now)

        val (saved, sent) = asking(200, """{"warning":"Look out.","form":{"revision":"r8","sections":[{"settings":[{"key":"LetEverybodyIn","value":true}]}]}}""") { it.setLetEverybodyIn(now!!, true) }
        sent.was("PUT", "/settings/form", """{"revision":"r7","changes":{"LetEverybodyIn":true},"confirm":false}""")
        assertEquals(LetEverybodyIn(true, "r8", "Look out."), saved)
        assertNull("a server without it", asking(200, """{"revision":"r7","sections":[]}""") { it.letEverybodyIn() }.first)
    }

    // ---- points

    @Test
    fun pointsAreReadSetAndTakenAway() {
        val body = """{"enabled":true,"people":2,"xp":900,"messages":40,"top":[{"rank":1,"userId":"u1","username":"ann","title":"Ann Lee","seconds":600,"xp":600,"level":4}],"message":"ann now has 600 XP."}"""
        val (read, first) = asking(200, body) { it.levelsAdmin() }
        first.was("GET", "/levels")
        assertEquals(600L, read.top.single().xp)
        val (set, second) = asking(200, body) { it.setXp("ann", 600) }
        second.was("POST", "/levels", """{"action":"set","username":"ann","xp":600}""")
        assertEquals("ann now has 600 XP.", set.message)
        asking(200, body) { it.resetXp("ann") }.second.was("POST", "/levels", """{"action":"reset","username":"ann"}""")
        assertEquals("Nobody has that username.", refused(404, """{"error":"Nobody has that username."}""") { it.setXp("nobody", 1) }.serverMessage)
    }

    // ---- clips

    @Test
    fun theClipsWithTheirReportsPeopleAndRecordings() {
        val body = """{"clips":[{"id":"c1","title":"Goal","reports":2,"bytes":1000,"clipper":{"userId":"u1","username":"ann"}},{"id":"c2"}],
            "people":[{"userId":"u1","username":"ann","displayName":"Ann","clips":1,"bytes":1000,"upvotes":3}],
            "blocked":[{"userId":"u2","username":"bob","displayName":"Bob","blockedAt":5}],
            "recorders":[{"handle":"h1","title":"Den","state":"ready","heldSeconds":90.5}],
            "problem":"","halted":"","usedBytes":1000,"limitBytes":2000,"somethingNew":[1]}"""
        val (d, asked) = asking(200, body) { it.clipsAdmin() }
        asked.was("GET", "/clips")
        assertEquals(listOf("c1"), reportedClips(d.clips).map { it.id })
        assertEquals(3, d.people.single().upvotes)
        assertEquals(5L, d.blocked.single().blockedAt)
        assertEquals(90.5, d.recorders.single().heldSeconds, 0.0)
    }

    @Test
    fun whatIsDoneAboutAClipAndItsClipper() {
        asking(200, """{"ok":true}""") { it.dismissClipReports("c1") }.second.was("DELETE", "/clips/reports?id=c1")
        asking(200, """{"ok":true}""") { it.removeClipPicture("c1") }.second.was("DELETE", "/clips/thumb?id=c1")
        val (gone, blocked) = asking(200, """{"ok":true,"draftsRemoved":2}""") { it.blockClipping("u1") }
        blocked.was("POST", "/clips/block", """{"userId":"u1"}""")
        assertEquals(2, gone)
        asking(200, """{"ok":true}""") { it.unblockClipping("u1") }.second.was("DELETE", "/clips/block?userId=u1")
        asking(200, """{"ok":true}""") { it.resetClipScore("u1") }.second.was("POST", "/clips/reset-score", """{"userId":"u1"}""")
        val (drafts, wiped) = asking(200, """{"ok":true,"draftsRemoved":1}""") { it.wipeRecording("h 1") }
        wiped.was("POST", "/clips/wipe?handle=h+1")
        assertEquals(1, drafts)
    }

    @Test
    fun anAdminWatchesAClipFromTheAdminsOwnAddress() = FakePluginServer { FakePluginServer.Answer(200, "") }.use { server ->
        val api = VillaNetApi(server.client())
        assertEquals("${server.origin}$base/clips/video?id=c1", api.adminClipVideoUrl("c1"))
        assertEquals("${server.origin}$base/clips/thumb?id=c1&v=9", api.adminClipThumbUrl("c1", "9"))
    }

    // ---- preview pictures

    @Test
    fun previewPicturesAreSeenTakenDownAndStopped() {
        val body = """{"stills":[{"handle":"h1","title":"Den","version":"v1","at":"2026-10-05T09:00:00Z","byUserId":"u1","byUsername":"ann","byDisplayName":"Ann"}],"blocked":[{"userId":"u2","username":"bob","displayName":"","blockedAt":"2026-10-05T09:00:00Z"}]}"""
        val (d, asked) = asking(200, body) { it.stillsAdmin() }
        asked.was("GET", "/stills")
        assertEquals("Ann", stillSharer(d.stills.single()))
        assertEquals("u2", d.blocked.single().userId)
        asking(200, """{"ok":true}""") { it.removeStill("h1") }.second.was("DELETE", "/stills?handle=h1")
        asking(200, """{"ok":true}""") { it.blockStills("u1") }.second.was("POST", "/stills/block", """{"userId":"u1"}""")
        asking(200, """{"ok":true}""") { it.unblockStills("u1") }.second.was("DELETE", "/stills/block?userId=u1")
    }

    @Test
    fun aPictureThatWentAlreadyIsDoneAndAnyOtherRefusalIsNot() {
        asking(404, """{"error":"That stream has no preview picture."}""") { it.removeStill("h1") }
        assertEquals("Try again.", refused(500, """{"error":"Try again."}""") { it.removeStill("h1") }.serverMessage)
    }

    // ---- connected accounts

    @Test
    fun theThreeServicesAreAskedTheSameWay() {
        val twitch = """{"enabled":true,"problem":"","people":[{"userId":"u1","login":"annie","twitchName":"Annie","name":"Ann Lee","since":5,"live":true,"allDay":false}],"blocked":[{"userId":"u2","name":"Bob","since":6}]}"""
        val (d, asked) = asking(200, twitch) { it.connections(SignInService.Twitch) }
        asked.was("GET", "/twitch")
        assertTrue(d.people.single().live)
        assertTrue("Twitch says nothing of the account, which is no reason to call it gone", d.people.single().active)
        assertFalse(d.people.single().deleted)
        assertEquals(VnConnectBlocked("u2", "Bob", 6), d.blocked.single())

        asking(200, """{"enabled":false}""") { it.connections(SignInService.Hytale) }.second.was("GET", "/hytale")
        asking(200, """{"ok":true}""") { it.disconnectPerson(SignInService.Steam, "u1", block = false) }.second.was("DELETE", "/steam?user=u1")
        asking(200, """{"ok":true}""") { it.disconnectPerson(SignInService.Steam, "u1", block = true) }.second.was("DELETE", "/steam?user=u1&block=1")
        asking(200, """{"ok":true}""") { it.blockConnecting(SignInService.Hytale, "u1", false) }.second.was("POST", "/hytale/block", """{"userId":"u1","blocked":false}""")
        asking(200, """{"ok":true}""") { it.markAllDay("u1", true) }.second.was("POST", "/twitch/allday", """{"userId":"u1","allDay":true}""")
    }

    // ---- what a page holds

    @Test
    fun aFailureLeavesWhatWasReadAndSaysWhy() = runBlocking {
        val read = PageRead<String>()
        read.read({ "why" }) { throw java.io.IOException() }
        assertNull(read.value)
        assertEquals("why", read.failed)
        read.read({ "why" }) { "one" }
        assertEquals("one", read.value)
        assertNull(read.failed)
        read.read({ "again" }) { throw java.io.IOException() }
        assertEquals("one", read.value)
        assertEquals("again", read.failed)
    }

    @Test
    fun anOlderAnswerNeverLandsOnWhatAChangeSaid() = runBlocking {
        val read = PageRead<String>()
        // The change is made while the list is still on its way.
        read.read({ "why" }) { read.took("changed"); "as it was before" }
        assertEquals("changed", read.value)
        read.read({ "why" }) { read.took("changed twice"); throw java.io.IOException() }
        assertEquals("changed twice", read.value)
        assertNull(read.failed)
    }
}
