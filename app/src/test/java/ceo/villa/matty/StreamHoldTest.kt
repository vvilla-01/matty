package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.HOLD_MS
import ceo.villa.matty.plugins.villanet.HeldStream
import ceo.villa.matty.plugins.villanet.HoldMove
import ceo.villa.matty.plugins.villanet.StreamHold
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnStream
import ceo.villa.matty.plugins.villanet.WhepState
import ceo.villa.matty.plugins.villanet.waitingHint
import ceo.villa.matty.plugins.villanet.waitingWords
import ceo.villa.matty.plugins.villanet.watchedStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A stream that drops is held on to for 45 seconds, and played again by itself: see [StreamHold]. */
class StreamHoldTest {
    private val hold = StreamHold()
    private var now = 1_000_000L

    private fun look(listed: Boolean, player: WhepState, silenced: Boolean = false, after: Long = 0): HoldMove {
        now += after
        return hold.look(listed, player, silenced, now)
    }

    private fun playing() {
        assertEquals(HoldMove.None, look(true, WhepState.Connecting))
        assertEquals(HoldMove.None, look(true, WhepState.Playing, after = 1_000))
    }

    @Test
    fun aStreamThatLeavesTheListIsWaitedForAndPlayedAfreshWhenItIsBack() {
        playing()
        assertEquals("dropped", HoldMove.Wait, look(false, WhepState.Playing, after = 60_000))
        assertTrue(hold.waiting)
        assertEquals("the player rests now", HoldMove.Waiting, look(false, WhepState.Idle, after = 1_000))
        assertEquals(HoldMove.Waiting, look(false, WhepState.Idle, after = 40_000))
        assertEquals("on the list again", HoldMove.PlayAgain, look(true, WhepState.Idle, after = 1_000))
        assertEquals("still said while it connects", HoldMove.Waiting, look(true, WhepState.Connecting))
        assertEquals(HoldMove.Back, look(true, WhepState.Playing, after = 1_000))
        assertFalse(hold.waiting)
        assertEquals(HoldMove.None, look(true, WhepState.Playing, after = 1_000))
    }

    @Test
    fun oneThatDoesNotComeBackInTimeHasEnded() {
        playing()
        assertEquals(HoldMove.Wait, look(false, WhepState.Playing))
        assertEquals("one more second to come", HoldMove.Waiting, look(false, WhepState.Idle, after = HOLD_MS - 1))
        assertEquals(HoldMove.Ended, look(false, WhepState.Idle, after = 1))
        assertFalse(hold.ticking)
        assertFalse(hold.waiting)
    }

    @Test
    fun aLostConnectionIsMadeAgainAFewSecondsApartAndThenGivenUp() {
        playing()
        assertEquals(HoldMove.Wait, look(true, WhepState.Failed, after = 60_000))
        assertEquals("not at once", HoldMove.Waiting, look(true, WhepState.Failed, after = 1_000))
        assertEquals(HoldMove.PlayAgain, look(true, WhepState.Failed, after = 2_000))
        assertEquals(HoldMove.Waiting, look(true, WhepState.Connecting, after = 1_000))
        assertEquals("the next try is counted from the last", HoldMove.Waiting, look(true, WhepState.Failed, after = 1_000))
        assertEquals(HoldMove.PlayAgain, look(true, WhepState.Failed, after = 1_000))
        var tries = 0
        repeat(60) { if (look(true, WhepState.Failed, after = 1_000).also { m -> if (m == HoldMove.GiveUp) return@repeat } == HoldMove.PlayAgain) tries++ }
        assertTrue("$tries tries, never one a second", tries in 5..14)
        assertFalse("its error stands, with a way to try again", hold.waiting)
        assertEquals("and nothing more is tried by itself", HoldMove.None, look(true, WhepState.Failed, after = 60_000))
    }

    @Test
    fun aConnectionThatKeepsBreakingIsNotTriedForEver() {
        playing()
        look(true, WhepState.Failed, after = 60_000)
        var end: HoldMove? = null
        for (i in 1..30) {
            // It connects, plays two seconds, and breaks again.
            look(true, WhepState.Failed, after = 3_000).let { if (it == HoldMove.GiveUp) end = it }
            if (end != null) break
            look(true, WhepState.Playing, after = 500)
            look(true, WhepState.Playing, after = 2_000)
        }
        assertEquals(HoldMove.GiveUp, end)
        assertFalse(hold.ticking)
    }

    @Test
    fun aStreamThatPlayedOnForAWhileStartsAnew() {
        playing()
        assertEquals(HoldMove.Wait, look(false, WhepState.Playing, after = 30_000))
        assertEquals(HoldMove.PlayAgain, look(true, WhepState.Idle, after = 40_000))
        assertEquals(HoldMove.Back, look(true, WhepState.Playing, after = 1_000))
        assertTrue("the time still runs for a moment", hold.ticking)
        assertEquals(HoldMove.None, look(true, WhepState.Playing, after = StreamHold.SETTLED_MS))
        assertFalse(hold.ticking)
        assertEquals("a new drop, with all of its time", HoldMove.Wait, look(false, WhepState.Playing, after = 5_000))
        assertEquals(HoldMove.Waiting, look(false, WhepState.Idle, after = HOLD_MS - 1))
    }

    @Test
    fun backAtTheLastMomentIsStillTriedOnce() {
        playing()
        look(false, WhepState.Playing)
        assertEquals(HoldMove.PlayAgain, look(true, WhepState.Idle, after = HOLD_MS + 500))
        assertEquals("the try goes on by itself", HoldMove.GiveUp, look(true, WhepState.Connecting, after = 100))
        assertEquals(HoldMove.None, look(true, WhepState.Playing, after = 500))
    }

    /** Its time to come back ran while it was tried: it isn't waited for twice. */
    @Test
    fun oneThatWasGivenUpAndThenLeavesTheListHasEnded() {
        playing()
        look(true, WhepState.Failed, after = 60_000)
        assertEquals(HoldMove.GiveUp, look(true, WhepState.Failed, after = HOLD_MS))
        assertEquals("its error stands, with a way to try again", HoldMove.None, look(true, WhepState.Failed, after = 60_000))
        assertEquals(HoldMove.Ended, look(false, WhepState.Failed, after = 1_000))
        assertFalse(hold.waiting || hold.ticking)
    }

    @Test
    fun oneThatWasGivenUpAndPlaysAgainIsWaitedForAnew() {
        playing()
        look(true, WhepState.Failed, after = 60_000)
        assertEquals(HoldMove.GiveUp, look(true, WhepState.Connecting, after = HOLD_MS))
        assertEquals("the last try worked", HoldMove.None, look(true, WhepState.Playing, after = 1_000))
        assertEquals(HoldMove.Wait, look(false, WhepState.Playing, after = 1_000))
        // And one that is chosen again starts from nothing.
        hold.reset()
        assertEquals(HoldMove.Wait, look(false, WhepState.Connecting))
    }

    @Test
    fun whatNeverPlayedSaysWhyAtOnce() {
        assertEquals(HoldMove.None, look(true, WhepState.Connecting))
        assertEquals(HoldMove.None, look(true, WhepState.Failed, after = 5_000))
        assertFalse(hold.waiting)
    }

    @Test
    fun anotherAppsSoundIsNoDrop() {
        playing()
        assertEquals("Resume is the person's", HoldMove.None, look(true, WhepState.Failed, silenced = true, after = 5_000))
        assertEquals(HoldMove.None, look(true, WhepState.Failed, silenced = true, after = 60_000))
        assertEquals("nothing left to resume", HoldMove.Ended, look(false, WhepState.Failed, silenced = true, after = 1_000))
    }

    @Test
    fun whatIsSaidMeanwhile() {
        val s = VnStream(handle = "a", title = "Dave", username = "dave", displayName = "Dave")
        assertEquals("Waiting for Dave", waitingWords(HeldStream(s, gone = true)))
        assertEquals("Connecting again", waitingWords(HeldStream(s, gone = false)))
        for (h in listOf(HeldStream(s, true), HeldStream(s, false))) assertTrue(waitingHint(h).endsWith("by itself if it comes back.") || waitingHint(h).endsWith("by itself."))
    }

    @Test
    fun theStreamBeingWatchedIsTheListsOrTheOneHeldOnTo() {
        val s = VnStream(handle = "a", title = "old")
        val listed = s.copy(title = "new")
        assertEquals(listed, watchedStream(VnSnapshot(streams = listOf(listed)), "a", HeldStream(s, false)))
        assertEquals(s, watchedStream(VnSnapshot(), "a", HeldStream(s, true)))
        assertNull("another one was chosen", watchedStream(VnSnapshot(), "b", HeldStream(s, true)))
        assertNull(watchedStream(VnSnapshot(streams = listOf(listed)), null, null))
        assertNull(watchedStream(VnSnapshot(streams = listOf(s.copy(source = "twitch", twitchLogin = "a"))), "a", null))
    }

    // ---- wiring ----

    private fun source(name: String): String {
        val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
        return File(dir, name).readText()
    }

    private fun part(text: String, from: String, to: String): String {
        val a = text.indexOf(from).also { assertTrue("$from is there", it >= 0) }
        return text.substring(a, text.indexOf(to, a + from.length).also { assertTrue("$to is there", it >= 0) })
    }

    @Test
    fun aChoiceOrAStopLetsGoOfIt() {
        val plugin = source("VillaNetPlugin.kt")
        val play = part(plugin, "fun play(handle: String) {", "\n    }")
        assertTrue("before the player, whose state would be looked at for the old one", play.indexOf("watching.started(handle)") in 0 until play.indexOf("player?.play(handle)"))
        assertTrue("watching.stopped()" in part(plugin, "\n    fun stop() {", "\n    }"))
        val feature = source("WatchFeature.kt")
        assertTrue("hold.reset()" in part(feature, "private fun letGo() {", "\n    }"))
        val forget = part(feature, "override fun forget() {", "\n    }")
        listOf("stopped()", "_ended.value = null", "_cause.value = null", "_asked.value = null", "place = null", "_about.value = null").forEach { assertTrue(it, it in forget) }
        // The player tells of itself in a turn of its own, never in the middle of what changed it.
        assertTrue("repo.scope.launch(Dispatchers.Main) { watching.follow(p) }" in plugin)
        assertTrue("watching.closeAbout()" in part(plugin, "override fun closeOverlays() {", "\n    }"))
    }

    @Test
    fun theNotificationStaysWhileItIsWaitedFor() {
        val service = source("StreamService.kt")
        assertTrue("if (held == null && state != WhepState.Connecting && state != WhepState.Playing) return null" in service)
        assertTrue("plugin.watching.held" in part(service, "combine(player.state", "describe(plugin) }"))
        // Held is said before the player rests: the notification never finds neither.
        val look = part(source("WatchFeature.kt"), "HoldMove.Wait -> {", "HoldMove.Waiting ->")
        assertTrue(look.indexOf("_held.value = HeldStream(s, gone)") in 0 until look.indexOf("player.stop()"))
        assertTrue("headphones pulled out meanwhile", look.indexOf("player.aboutToPlayAgain()") > look.indexOf("player.stop()"))
    }
}
