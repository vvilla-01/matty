package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.SessionStore
import ceo.villa.matty.data.session.SystemWideKeeper
import ceo.villa.matty.data.session.SystemWideNotification
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The admin's system-wide notification: what the server's config says of it, how long a dismissal holds, and what has it read again. */
class SystemWideNotificationTest {
    /** The keys as Mattermost 12.2.1 sends them to somebody signed in. */
    private fun told(text: String, on: String = "true", dismissible: String = "true", color: String = "#f2a93b", textColor: String = "#333333") =
        mapOf("EnableBanner" to on, "BannerText" to text, "BannerColor" to color, "BannerTextColor" to textColor, "AllowBannerDismissal" to dismissible)

    private val off = told("", on = "false", dismissible = "false")

    // ---- what the config says ----------------------------------------------------------------------

    @Test fun readFromMattermostsOwnKeys() {
        assertEquals(
            SystemWideNotification("Down **tonight**\nat 22:00", "#112233", "red", dismissible = true),
            SystemWideNotification.of(told("Down **tonight**\nat 22:00", color = "#112233", textColor = "red")),
        )
        assertEquals(false, SystemWideNotification.of(told("x", dismissible = "false"))?.dismissible)
        assertEquals("said nothing of dismissing: not allowed", false, SystemWideNotification.of(told("x") - "AllowBannerDismissal")?.dismissible)
        // "true" in any case is on; anything else is off, as with the other requirements of a server.
        assertNotNull(SystemWideNotification.of(told("x", on = " True ")))
        for (no in listOf("false", "", "1", "yes", "truee")) assertNull(no, SystemWideNotification.of(told("x", on = no)))
        // On without words is nothing to show, as in Mattermost.
        for (blank in listOf("", " ", "\n \t", "\u00a0")) assertNull(SystemWideNotification.of(told(blank)))
        // Team Edition answers all of the keys, switched off and empty.
        assertNull(SystemWideNotification.of(mapOf("EnableBanner" to "false", "BannerText" to "", "BannerColor" to "", "BannerTextColor" to "", "AllowBannerDismissal" to "false")))
    }

    @Test fun aConfigWithoutTheKeysSaysNothingOfIt() {
        // The answer to somebody who isn't signed in, or whose session has just ended.
        assertFalse(SystemWideNotification.isToldBy(mapOf("SiteName" to "Chat")))
        assertFalse(SystemWideNotification.isToldBy(emptyMap()))
        assertFalse("on, but not with what", SystemWideNotification.isToldBy(mapOf("EnableBanner" to "true")))
        assertTrue(SystemWideNotification.isToldBy(mapOf("EnableBanner" to "false")))
        assertTrue(SystemWideNotification.isToldBy(off))
        assertTrue(SystemWideNotification.isToldBy(told("")))
    }

    // ---- what is held of it ------------------------------------------------------------------------

    /** What was kept for the next start, in order. */
    private val kept = mutableListOf<String?>()
    private fun keeper(dismissed: String? = null) = SystemWideKeeper(dismissed) { kept += it }
    private fun SystemWideKeeper.read(config: Map<String, String>) = answered(asking(), config)
    private val SystemWideKeeper.text: String? get() = showing.value?.text
    private fun SystemWideKeeper.dismissShown() = dismiss(showing.value!!)
    private fun mark(text: String) = SystemWideNotification.markOf(text)

    @Test fun nothingShowsUntilTheServerWasHeardAndThenWhatItLastSaid() {
        val k = keeper()
        assertNull(k.text)
        k.read(told("one"))
        assertEquals("one", k.text)
        k.pushed(told("two"))
        assertEquals("two", k.text)
        k.pushed(told("two", color = "blue"))
        assertEquals("blue", k.showing.value?.color)
        k.read(off)
        assertNull(k.text)
        assertEquals("nothing was dismissed: nothing to keep", emptyList<String?>(), kept)
    }

    @Test fun aDismissalIsKeptForTheNextStartAndTheSameTextStaysAway() {
        val k = keeper()
        k.read(told("Down tonight"))
        k.dismissShown()
        assertNull(k.text)
        assertEquals(listOf<String?>(mark("Down tonight")), kept)
        // Read again, pushed again, in other colours: still the text that was put away.
        k.read(told("Down tonight"))
        k.pushed(told("Down tonight", color = "red"))
        assertNull(k.text)
        // And at the next start, which has only what was kept.
        val next = keeper(kept.single())
        next.read(told("Down tonight"))
        assertNull(next.text)
        assertEquals("kept once, and not written again", 1, kept.size)
    }

    @Test fun whatIsKeptTellsTheTextApartAndDoesNotSayIt() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", mark("abc"))
        assertFalse("Down" in mark("Down tonight"))
        // The exact text: a space more, a capital or a line break is another one.
        for (other in listOf("Down tonight ", "down tonight", "Down\ntonight")) assertNotEquals(other, mark("Down tonight"), mark(other))
        // Any text has one, half of a character too.
        assertEquals(64, mark("\ud83c").length)
        assertEquals(64, mark("x".repeat(3_000_000)).length)
    }

    @Test fun anotherTextShowsAndTheOldOneIsNoLongerDismissedAfterIt() {
        val k = keeper(mark("one"))
        k.read(told("one"))
        assertNull(k.text)
        k.pushed(told("two"))
        assertEquals("two", k.text)
        assertEquals(listOf<String?>(null), kept)
        // As in Mattermost, which remembers the last one only.
        k.pushed(told("one"))
        assertEquals("one", k.text)
    }

    @Test fun switchedOffAndOnAgainItShowsToEverybodyAgain() {
        val k = keeper(mark("one"))
        k.pushed(told("one", on = "false"))
        assertNull(k.text)
        assertEquals(listOf<String?>(null), kept)
        k.pushed(told("one"))
        assertEquals("one", k.text)
        // Seen without words is switched off as well.
        k.dismissShown()
        k.read(told(""))
        k.read(told("one"))
        assertEquals("one", k.text)
    }

    @Test fun aDismissalCountsOnlyWhileDismissingIsAllowed() {
        val k = keeper(mark("one"))
        k.read(told("one", dismissible = "false"))
        assertEquals("forbidden meanwhile: it is there again", "one", k.text)
        k.dismissShown()
        assertEquals("and can't be put away", "one", k.text)
        k.pushed(told("one", dismissible = "true"))
        assertNull("allowed again: this person has seen it", k.text)
        assertEquals(emptyList<String?>(), kept)
    }

    @Test fun onlyWhatThePersonSawIsDismissed() {
        val k = keeper()
        k.read(told("one"))
        val seen = k.showing.value!!
        // The admin's new text came in the moment before the tap.
        k.pushed(told("two"))
        k.dismiss(seen)
        assertEquals("two", k.text)
        k.pushed(off)
        k.dismiss(seen)
        assertEquals(emptyList<String?>(), kept)
        // Another colour is the same words.
        k.pushed(told("one", color = "red"))
        k.dismiss(seen)
        assertNull(k.text)
    }

    @Test fun anAnswerWithoutTheKeysOrNoneAtAllChangesNothing() {
        val k = keeper(mark("one"))
        k.read(told("one"))
        k.read(mapOf("SiteName" to "Chat"))
        k.pushed(emptyMap())
        k.asking() // fails: never answered
        assertNull(k.text)
        assertEquals("the dismissal still holds", emptyList<String?>(), kept)
        k.pushed(told("two"))
        k.read(emptyMap())
        k.read(mapOf("EnableBanner" to "true"))
        assertEquals("two", k.text)
    }

    @Test fun anOvertakenAnswerDoesNotBringTheOldTextBack() {
        val k = keeper()
        val before = k.asking()
        k.pushed(told("new"))
        // Asked before the admin saved, answered after.
        k.answered(before, told("old"))
        assertEquals("new", k.text)
        // Of two reads the later one counts, in whichever order they come back.
        val older = k.asking()
        val newer = k.asking()
        k.answered(newer, off)
        k.answered(older, told("old"))
        assertNull(k.text)
        // One that says nothing overtakes nobody.
        val first = k.asking()
        k.answered(k.asking(), mapOf("SiteName" to "Chat"))
        k.answered(first, told("newest"))
        assertEquals("newest", k.text)
        // And a push without the keys leaves a read under way what it was.
        val under = k.asking()
        k.pushed(mapOf("SiteName" to "Chat"))
        k.answered(under, off)
        assertNull(k.text)
    }

    @Test fun anOvertakenAnswerDoesNotForgetADismissal() {
        val k = keeper()
        val before = k.asking()
        k.pushed(told("new"))
        k.dismissShown()
        k.answered(before, told("old"))
        assertNull(k.text)
        assertEquals(listOf<String?>(mark("new")), kept)
    }

    // ---- what is kept of it with the saved server --------------------------------------------------

    private val prefs = MemoryPrefs()
    private fun store() = SessionStore(object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    })
    private fun saved(id: String) = SavedServer(id = id, url = "https://$id.example.test", name = id, userId = "u", username = "victor", sealedToken = "x")
    private fun SessionStore.dismissed(id: String) = servers.value.first { it.id == id }.dismissedNotification

    @Test fun eachServerKeepsItsOwnUntilSignOut() {
        val store = store()
        store.upsert(saved("a"))
        store.upsert(saved("b"))
        store.rememberDismissed("a", mark("one"))
        assertEquals(mark("one"), store.dismissed("a"))
        assertNull(store.dismissed("b"))
        assertEquals("a new process finds it", mark("one"), store().dismissed("a"))
        store.rememberDismissed("gone", mark("one"))
        assertEquals(2, store.servers.value.size)
        // Signed out and in again: nothing is left of it.
        store.remove("a")
        store.upsert(saved("a"))
        assertNull(store().dismissed("a"))
        store.rememberDismissed("b", mark("two"))
        store.rememberDismissed("b", null)
        assertNull(store().dismissed("b"))
    }

    @Test fun aServerSavedByAnOlderMattyHasNoneDismissed() {
        val old = """{"id":"s","url":"https://s.example.test","name":"s","userId":"u","username":"victor","sealedToken":"x"}"""
        assertNull(MattermostJson.decodeFromString(SavedServer.serializer(), old).dismissedNotification)
    }

    // ---- the repository: what has it read again ----------------------------------------------------

    /** The config the server has now. */
    @Volatile private var config: Map<String, String> = off
    /** While set, a read of the config has its answer already, and waits with it. */
    @Volatile private var hold: CountDownLatch? = null
    @Volatile private var holding = CountDownLatch(1)
    @Volatile private var refusing = 0
    private val waits = java.util.Collections.synchronizedList(ArrayList<Long>())
    private var waited: suspend (Long) -> Unit = {}

    private val server = FakeMattermost(startWait = { ms -> waits += ms; waited(ms) }) { a ->
        if (a.path != "/config/client") null
        else if (refusing > 0) { refusing--; refused(503, "Not yet") }
        else {
            val now = JsonObject(config.mapValues { JsonPrimitive(it.value) }).toString()
            hold?.let { latch -> hold = null; holding.countDown(); latch.await(10, TimeUnit.SECONDS) }
            ok(now)
        }
    }
    private val repo = server.repo
    private val shown: String? get() = repo.systemWide.showing.value?.text

    @After fun stop() = server.close()

    private fun waitFor(what: String, test: () -> Boolean) = runBlocking {
        assertNotNull(what, withTimeoutOrNull(5_000) { while (!test()) delay(10); true })
    }

    private fun changed(config: Map<String, String>) =
        WsEvent("config_changed", JsonObject(mapOf("config" to JsonObject(config.mapValues { JsonPrimitive(it.value) }))), JsonObject(emptyMap()), 1)

    @Test fun aChangeByTheAdminShowsAtOnce() {
        // The read that follows a push never comes back here: the push alone is enough.
        val latch = CountDownLatch(1)
        hold = latch
        repo.handle(changed(told("Down tonight")))
        assertEquals("Down tonight", shown)
        repo.handle(changed(off))
        assertNull(shown)
        latch.countDown()
    }

    @Test fun aNewLicenceReadsItAgain() {
        config = told("Down tonight")
        repo.handle(WsEvent("license_changed", JsonObject(emptyMap()), JsonObject(emptyMap()), 1))
        waitFor("read again after a licence change") { shown == "Down tonight" }
    }

    @Test fun aNewConnectionReadsItAgain() = runBlocking {
        // Known from a read that is over: a push has the config read once more, and that read could
        // bring the news in place of the reconnect's.
        config = told("Down tonight")
        repo.handle(WsEvent("license_changed", JsonObject(emptyMap()), JsonObject(emptyMap()), 1))
        waitFor("there before the connection goes") { shown == "Down tonight" }
        // Changed while the socket was down: its config_changed is never replayed.
        config = off
        repo.resync()
        waitFor("read again after a reconnect") { shown == null }
    }

    @Test fun aNewConnectionsReadThatFailsIsTriedAgain() = runBlocking {
        config = told("Down tonight")
        refusing = 2
        repo.resync()
        waitFor("read once the server answers") { shown == "Down tonight" }
        assertTrue("$waits", waits.containsAll(listOf(2_000L, 10_000L)))
    }

    @Test fun aReadThatStartedBeforeTheChangeDoesNotUndoIt() {
        config = told("old")
        val latch = CountDownLatch(1)
        hold = latch
        repo.handle(WsEvent("license_changed", JsonObject(emptyMap()), JsonObject(emptyMap()), 1))
        assertTrue(holding.await(5, TimeUnit.SECONDS))
        // Its answer is on its way, and the admin saves another text.
        config = told("new")
        repo.handle(changed(told("new")))
        val reads = { server.asked.toList().count { it.path == "/config/client" } }
        waitFor("the push's own read") { reads() == 2 }
        val seen = java.util.Collections.synchronizedList(ArrayList<String?>())
        latch.countDown()
        runBlocking { withTimeoutOrNull(400) { repo.systemWide.showing.collect { seen += it?.text } } }
        assertEquals(listOf<String?>("new"), seen.toList())
    }
}
