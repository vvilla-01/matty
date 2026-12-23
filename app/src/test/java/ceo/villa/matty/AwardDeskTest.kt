package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.AwardDesk
import ceo.villa.matty.plugins.villanet.AwardSave
import ceo.villa.matty.plugins.villanet.AwardsHeld
import ceo.villa.matty.plugins.villanet.VnAwardHeld
import ceo.villa.matty.plugins.villanet.VnAwardsMine
import ceo.villa.matty.plugins.villanet.VnAwardsShown
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** The reader's own awards while they choose: what is shown, what is saved and when, and what a failure leaves. */
class AwardDeskTest {
    private class Fixture(scope: CoroutineScope, saveMs: Long = 20, open: Int = 0) {
        val state = MutableStateFlow(AwardsHeld())
        var server = VnAwardsMine(show = null, held = listOf("alltime", "month", "past", "clipper", "fan:u-dave").map { VnAwardHeld(id = it, kind = it) })
        var loads = 0
        val stores = ArrayList<List<String>?>()
        val told = ArrayList<String>()
        var seen: Set<String>? = null
        var failLoad: Throwable? = null
        var failStore: Throwable? = null

        /** While set, a save waits for it before it is answered. */
        var gate: CompletableDeferred<Unit>? = null
        var loadGate: CompletableDeferred<Unit>? = null
        val desk = AwardDesk(
            scope = scope, held = state,
            load = { loads++; val answer = server; loadGate?.await(); failLoad?.let { throw it }; answer },
            store = { ids -> stores += ids; gate?.await(); failStore?.let { throw it }; server = server.copy(show = ids); VnAwardsShown(ids) },
            words = { failure, e -> "$failure: ${e.message}" }, seen = { seen }, note = { seen = it }, tell = { told += it }, saveMs = saveMs, open = open,
        )

        suspend fun until(what: (AwardsHeld) -> Boolean) = withTimeout(2_000) { state.first(what) }
        suspend fun open() { desk.opened(); until { it.mine != null } }
    }

    @Test
    fun aChangeShowsAtOnceAndIsSavedOnceAfterTheLastOne() = runBlocking {
        val f = Fixture(this)
        f.open()
        assertNull("Automatic", f.state.value.shown)
        f.desk.choose(listOf("past"))
        f.desk.choose(listOf("past", "month"))
        f.desk.choose(listOf("month", "past"))
        assertEquals("shown before it is saved", listOf("month", "past"), f.state.value.shown)
        assertTrue(f.stores.isEmpty())
        f.until { it.save == AwardSave.Saved }
        assertEquals("one save for three changes", listOf(listOf("month", "past")), f.stores)
        assertNull(f.state.value.choice)
        assertEquals(listOf("month", "past"), f.state.value.shown)
        // Back to Automatic is a choice like any other, and null says it.
        f.desk.choose(null)
        assertNull(f.state.value.shown)
        f.until { it.save == AwardSave.Saved }
        assertEquals(listOf(listOf("month", "past"), null), f.stores)
    }

    @Test
    fun leavingSavesWhatIsWaitingAtOnce() = runBlocking {
        val f = Fixture(this, saveMs = 60_000)
        f.open()
        f.desk.choose(listOf("past"))
        f.desk.closed()
        f.until { it.mine?.show == listOf("past") }
        assertEquals(1, f.stores.size)
        // With nothing waiting, leaving saves nothing.
        f.desk.opened()
        f.desk.closed()
        delay(10)
        assertEquals(1, f.stores.size)
    }

    @Test
    fun aChangeMadeWhileOneIsSavedIsSavedAfterItAndWins() = runBlocking {
        val f = Fixture(this)
        f.open()
        val gate = CompletableDeferred<Unit>()
        f.gate = gate
        f.desk.choose(listOf("past"))
        f.until { it.save == AwardSave.Saving }
        f.desk.choose(listOf("clipper"))
        delay(40)
        assertEquals("one at a time", 1, f.stores.size)
        assertEquals(listOf("clipper"), f.state.value.shown)
        gate.complete(Unit)
        f.gate = null
        f.until { it.save == AwardSave.Saved && it.mine?.show == listOf("clipper") }
        assertEquals(listOf(listOf("past"), listOf("clipper")), f.stores)
    }

    @Test
    fun aSaveThatFailsPutsTheServersBackAndTryAgainAsksForTheSame() = runBlocking {
        val f = Fixture(this)
        f.server = f.server.copy(show = listOf("month"))
        f.open()
        f.failStore = IOException("Too many changes. Wait a moment and try again.")
        f.desk.choose(listOf("past"))
        val failed = f.until { it.save is AwardSave.Failed }.save as AwardSave.Failed
        assertEquals("Couldn't save that: Too many changes. Wait a moment and try again.", failed.words)
        assertEquals("what everybody still sees", listOf("month"), f.state.value.shown)
        assertTrue("said on the page, not twice", f.told.isEmpty())
        f.failStore = null
        f.desk.retry()
        f.until { it.save == AwardSave.Saved }
        assertEquals(listOf("past"), f.state.value.shown)
    }

    @Test
    fun aSaveThatFailsOnceThePageHasGoneIsSaidAnotherWay() = runBlocking {
        val f = Fixture(this, saveMs = 60_000)
        f.open()
        f.failStore = IOException("no")
        f.desk.choose(listOf("past"))
        f.desk.closed()
        withTimeout(2_000) { while (f.told.isEmpty()) delay(2) }
        assertEquals(listOf("Couldn't save that: no"), f.told)
        assertEquals("nothing stale on the page when it is next opened", AwardSave.None, f.state.value.save)
    }

    @Test
    fun aReadNeverTakesAChoiceBack() = runBlocking {
        val f = Fixture(this)
        f.open()
        // The boards move while a choice is being made: what they hold is new, the choice stays.
        f.desk.choose(listOf("past"))
        f.server = f.server.copy(held = f.server.held + VnAwardHeld(id = "ach:streamed", kind = "ach"))
        f.desk.boardsMoved()
        f.until { s -> s.mine?.held.orEmpty().any { it.id == "ach:streamed" } }
        assertEquals(listOf("past"), f.state.value.shown)
        f.until { it.save == AwardSave.Saved }
        // Asked before a save and answered after it: the answer's choice is the one that was replaced.
        val late = CompletableDeferred<Unit>()
        f.loadGate = late
        f.desk.boardsMoved()
        delay(5)
        f.desk.choose(listOf("month"))
        f.until { it.save == AwardSave.Saved && it.mine?.show == listOf("month") }
        late.complete(Unit)
        delay(20)
        assertEquals(listOf("month"), f.state.value.shown)
    }

    @Test
    fun theFirstReadsFailureIsSaidAndTriedAgain() = runBlocking {
        val f = Fixture(this)
        f.failLoad = IOException("no")
        f.desk.opened()
        assertEquals("Couldn't load your awards: no", f.until { it.trouble != null }.trouble)
        f.desk.choose(listOf("past"))
        assertNull("nothing to choose from yet", f.state.value.choice)
        f.failLoad = null
        f.desk.reload()
        f.until { it.mine != null }
        assertNull(f.state.value.trouble)
    }

    @Test
    fun newAwardsAreMarkedForOneOpening() = runBlocking {
        val f = Fixture(this)
        f.open()
        assertEquals("nothing on the first", emptySet<String>(), f.state.value.fresh)
        f.desk.closed()
        f.server = f.server.copy(held = f.server.held + VnAwardHeld(id = "snooper", kind = "snooper"))
        f.desk.opened()
        assertEquals(setOf("snooper"), f.until { it.fresh.isNotEmpty() }.fresh)
        f.desk.closed()
        assertEquals(emptySet<String>(), f.state.value.fresh)
        val before = f.loads
        f.desk.opened()
        withTimeout(2_000) { while (f.loads == before) delay(2) }
        delay(5)
        assertEquals(emptySet<String>(), f.state.value.fresh)
        // The boards moving just as it is opened: the read they start says what is new in its place.
        f.desk.closed()
        f.server = f.server.copy(held = f.server.held + VnAwardHeld(id = "ach:streamed", kind = "ach"))
        f.desk.opened()
        f.desk.boardsMoved()
        assertEquals(setOf("ach:streamed"), f.until { it.fresh.isNotEmpty() }.fresh)
        assertEquals(f.server.held.map { it.id }.toSet(), f.seen)
    }

    @Test
    fun theBoardsAreFollowedOnlyWhileThePageIsOpenAndNothingStaysOnceTheServerIsLeft() = runBlocking {
        val f = Fixture(this, saveMs = 60_000)
        f.desk.boardsMoved()
        delay(5)
        assertEquals(0, f.loads)
        f.open()
        f.desk.closed()
        f.desk.boardsMoved()
        delay(5)
        assertEquals(1, f.loads)
        f.desk.opened()
        f.desk.choose(listOf("past"))
        f.desk.clear()
        f.desk.leaving()
        delay(10)
        assertEquals("a choice for a server that was left goes nowhere", 0, f.stores.size)
        assertEquals(AwardsHeld(), f.state.value)
    }

    @Test
    fun aPageThatStayedOnScreenIsReadAgainOnceTheReaderMayChoose() = runBlocking {
        // The plugin was updated with Matty minimised: another desk, and the page never closed.
        val f = Fixture(this, open = 1)
        f.server = f.server.copy(held = f.server.held + VnAwardHeld(id = "snooper", kind = "snooper"))
        f.seen = setOf("alltime", "month", "past", "clipper", "fan:u-dave")
        f.desk.allowed()
        assertEquals("a page being looked at, so what is new is marked", setOf("snooper"), f.until { it.mine != null }.fresh)
        // Said again each minute while a stream plays: nothing to ask with the awards in hand.
        f.desk.allowed()
        delay(5)
        assertEquals(1, f.loads)
        // Their access gone for a while, on the same desk.
        f.desk.clear()
        f.desk.allowed()
        f.desk.allowed()
        f.until { it.mine != null }
        assertEquals("nor while it is being read", 2, f.loads)
        // A read that failed waits for Try again.
        f.desk.clear()
        f.failLoad = IOException("no")
        f.desk.allowed()
        f.until { it.trouble != null }
        f.desk.allowed()
        delay(5)
        assertEquals(3, f.loads)
        // And with the page gone, nothing is read.
        f.desk.clear()
        f.desk.closed()
        f.desk.allowed()
        delay(5)
        assertEquals(3, f.loads)
        val feature = File("src/main/java/ceo/villa/matty/plugins/villanet/AwardsFeature.kt").readText()
        assertTrue("the new desk knows of the page", feature.contains("open = showing,"))
        val shown = feature.substring(feature.indexOf("override fun accessShown("), feature.indexOf("override fun foreground("))
        assertTrue(shown.contains("desk?.allowed()"))
        assertTrue("how far along they are too", shown.contains("if (showing > 0 && far.rows == null && far.trouble == null && asked?.isActive != true) readProgress()"))
    }
}
