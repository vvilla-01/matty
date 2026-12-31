package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.MicPermission
import ceo.villa.matty.plugins.villanet.VnVoiceJoined
import ceo.villa.matty.plugins.villanet.VoiceCore
import ceo.villa.matty.plugins.villanet.VoiceJoin
import ceo.villa.matty.plugins.villanet.VoiceLink
import ceo.villa.matty.plugins.villanet.VoiceMessage
import ceo.villa.matty.plugins.villanet.VoicePort
import ceo.villa.matty.plugins.villanet.VoiceRefusal
import ceo.villa.matty.plugins.villanet.VoiceRetry
import ceo.villa.matty.plugins.villanet.VoiceSeat
import ceo.villa.matty.plugins.villanet.VoiceSound
import ceo.villa.matty.plugins.villanet.VoiceStateSender
import ceo.villa.matty.plugins.villanet.VoiceStatus
import ceo.villa.matty.plugins.villanet.VOICE_LEAVE_RETRY_MS
import ceo.villa.matty.plugins.villanet.unreachableSentence
import ceo.villa.matty.plugins.villanet.voiceLeaveTries
import ceo.villa.matty.plugins.villanet.voiceMessageOf
import ceo.villa.matty.plugins.villanet.voiceRefusalOf
import ceo.villa.matty.plugins.villanet.voiceShown
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The longest a test waits on the fake clock for something to happen before it fails. */
private const val LONGEST_WAIT_MS = 600_000L

/** The voice session's state machine, driven by a fake signalling side and a fake clock. */
class VoiceCoreTest {
    /** Records what the core asks, and runs its timers when the clock is moved on. */
    private class FakePort : VoicePort {
        var clock = 0L
        private val timers = mutableListOf<Pair<Long, () -> Unit>>()
        val calls = mutableListOf<String>()
        val joins = mutableListOf<Pair<Int, VoiceJoin>>()
        val states = mutableListOf<Pair<Boolean, Boolean>>()
        val moves = mutableListOf<Pair<Int, Int>>()
        val notices = mutableListOf<String>()
        var recording: Boolean? = null
        var speakerMuted: Boolean? = null
        var online = true
        /** How many of the next state sends the server answers with [stateRefusal] (reported back to [core]). */
        var failStates = 0
        var stateRefusal = VoiceRefusal(VoiceRetry.Wait, "Matty is not answering. Try again in a moment.")
        var core: VoiceCore? = null

        override fun now() = clock
        override fun wall() = 1_700_000_000_000L + clock
        override fun later(ms: Long, what: () -> Unit): () -> Unit {
            val t = (clock + ms) to what
            timers += t
            return { timers.remove(t) }
        }
        override fun begin() { calls += "begin" }
        override fun connect(attempt: Int, join: VoiceJoin) { joins += attempt to join; calls += "connect" }
        override fun disconnect() { calls += "disconnect" }
        /** The sounds asked for, in order; the leaving sound is the one [end] plays for a session that was up. */
        val sounds = mutableListOf<VoiceSound>()
        override fun end(tell: Boolean, wasUp: Boolean) {
            calls += if (tell) "end+leave" else "end"
            if (wasUp) sounds += VoiceSound.Left
        }
        override fun sound(kind: VoiceSound) { sounds += kind }
        override fun recording(on: Boolean) { recording = on }
        override fun speakerMuted(on: Boolean) { speakerMuted = on }
        override fun sendState(attempt: Int, muted: Boolean, deafened: Boolean) {
            states += muted to deafened
            if (failStates > 0) { failStates--; core?.stateUnsent(attempt, stateRefusal) } else core?.stateSent(attempt)
        }
        override fun sendMove(attempt: Int, channel: Int) { moves += attempt to channel }
        override fun online() = online
        override fun micGranted() { calls += "micGranted" }
        override fun notice(text: String) { notices += text }
        /** What was kept of a refusal for good, in order. */
        val refusals = mutableListOf<Boolean>()
        override fun rememberRefusal(forGood: Boolean) { refusals += forGood }
        override fun serverName() = "Example Chat"
        /** Why the voice port isn't reached, when it isn't only the network. */
        var reason: String? = null
        override fun unreachableWords() = reason ?: super.unreachableWords()

        /** Moves the clock on by [ms], running every timer that falls due, in order. */
        fun advance(ms: Long) {
            val until = clock + ms
            while (true) {
                val next = timers.filter { it.first <= until }.minByOrNull { it.first } ?: break
                timers.remove(next)
                clock = next.first
                next.second()
            }
            clock = until
        }

        val lastAttempt get() = joins.last().first

        /** Moves the clock on 100 ms at a time until [done]; fails rather than wait past [LONGEST_WAIT_MS] for it. */
        fun advanceUntil(what: String, done: () -> Boolean) {
            val start = clock
            while (!done()) {
                assertTrue("$what: still waiting after ten minutes", clock - start < LONGEST_WAIT_MS)
                advance(100)
            }
        }
    }

    private val joined = VnVoiceJoined(sdp = "v=0", session = 12, channel = 1, name = "dave (Matty)")

    private fun connected(port: FakePort = FakePort(), mic: Boolean = true, muted: Boolean = false): Pair<VoiceCore, FakePort> {
        val core = VoiceCore(port)
        port.core = core
        core.micChecked(mic)
        core.join(1, muted, "u-dave")
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        return core to port
    }

    @Test
    fun aJoinConnectsAndIsConnectedOnceAnsweredAndLinked() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, muted = false, userId = "u-dave")
        assertEquals(VoiceStatus.Connecting, core.status.value)
        assertEquals(listOf("begin", "connect"), port.calls)
        assertEquals(VoiceJoin(channel = 1, muted = false, deafened = false, record = true), port.joins.single().second)
        assertEquals(true, port.recording)

        core.answered(port.lastAttempt, joined)
        assertEquals("answered is not yet heard", VoiceStatus.Connecting, core.status.value)
        assertEquals(VoiceSeat(12, "dave (Matty)", 1, "u-dave"), core.seat.value)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertEquals(port.wall(), core.since.value)
        assertTrue("nothing changed while joining: nothing more to tell", port.states.isEmpty())
    }

    @Test
    fun aJoinWithoutTheMicrophoneIsMutedAndAsksForIt() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.join(1, muted = false, userId = "u-dave")
        assertTrue(core.micWanted.value)
        assertTrue("muted until the microphone is allowed", core.muted.value)
        assertFalse(port.joins.single().second.record)
        assertTrue(port.joins.single().second.muted)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)

        core.micAnswered(true, forGood = false)
        assertFalse(core.micWanted.value)
        assertEquals(MicPermission.Granted, core.mic.value)
        assertTrue("the service takes the microphone", "micGranted" in port.calls)
        assertFalse(core.muted.value)
        assertEquals(true, port.recording)
        assertEquals(false to false, port.states.last())
    }

    @Test
    fun aRefusedMicrophoneLeavesThePersonInListening() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.join(1, muted = false, userId = "u-dave")
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        core.micAnswered(false, forGood = true)
        assertEquals(MicPermission.Refused, core.mic.value)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertTrue(core.muted.value && core.selfMuted.value)
        assertEquals(false, port.recording)
        // Unmuting again asks again.
        core.setMuted(false)
        assertTrue(core.micWanted.value)
        assertTrue(core.muted.value)
    }

    @Test
    fun aJoinMutedNeverOpensTheMicrophone() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, muted = true, userId = "u-dave")
        assertFalse(core.micWanted.value)
        assertEquals(VoiceJoin(1, muted = true, deafened = false, record = false), port.joins.single().second)
        assertEquals(false, port.recording)
    }

    @Test
    fun muteAndDeafenStopTheMicrophoneAndTheSoundAndTellTheServer() {
        val (core, port) = connected()
        core.setMuted(true)
        assertEquals(false, port.recording)
        assertEquals(true to false, port.states.last())

        core.setDeafened(true)
        assertEquals(true, port.speakerMuted)
        assertTrue(core.muted.value && core.deafened.value)
        assertEquals(true to true, port.states.last())

        // Undeafened, the mute chosen before stands.
        core.setDeafened(false)
        assertEquals(false, port.speakerMuted)
        assertTrue(core.muted.value)
        assertEquals(true to false, port.states.last())

        // Unmuting while deafened undeafens too.
        core.setDeafened(true)
        core.setMuted(false)
        assertFalse(core.deafened.value || core.muted.value)
        assertEquals(true, port.recording)
        assertEquals(false to false, port.states.last())
    }

    @Test
    fun aChangeWhileTheJoinIsOnItsWayIsToldOnceAnswered() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, muted = false, userId = "u-dave")
        core.setMuted(true)
        assertTrue("no session to tell yet", port.states.isEmpty())
        core.answered(port.lastAttempt, joined)
        assertEquals(true to false, port.states.single())
    }

    @Test
    fun aPhoneCallDeafensAndMutesUntilItEnds() {
        val (core, port) = connected()
        core.held(true)
        assertTrue(core.deafened.value && core.muted.value)
        assertFalse("the person's own choices stand", core.selfMuted.value || core.selfDeafened.value)
        assertEquals(false, port.recording)
        assertEquals(true, port.speakerMuted)
        assertEquals(true to true, port.states.last())
        core.held(false)
        assertFalse(core.deafened.value || core.muted.value)
        assertEquals(true, port.recording)
        assertEquals(false to false, port.states.last())
    }

    @Test
    fun theServersWordOnTheDataChannel() {
        val (core, port) = connected()
        val a = port.lastAttempt
        core.message(a, VoiceMessage.Talking(setOf(12L, 15L)))
        assertEquals(setOf(12L, 15L), core.talking.value)

        // An admin moved and muted the person.
        core.message(a, VoiceMessage.Self(channel = 2, muted = true, suppressed = false))
        assertEquals(2, core.channel.value)
        assertEquals(2, core.seat.value?.channel)
        assertTrue(core.serverMuted.value)
        assertEquals("muted by the server, the microphone is let go", false, port.recording)
        core.message(a, VoiceMessage.Self(channel = 2, muted = false, suppressed = true))
        assertTrue(core.suppressed.value)
        assertEquals(false, port.recording)
        core.message(a, VoiceMessage.Self(channel = 2, muted = false, suppressed = false))
        assertEquals(true, port.recording)

        core.message(a, VoiceMessage.End("kicked", "You were kicked by an admin."))
        assertEquals(VoiceStatus.Failed("You were kicked by an admin."), core.status.value)
        assertEquals("end", port.calls.last())
        assertTrue(core.talking.value.isEmpty())
        assertNull(core.seat.value)

        // Leaving from Failed only forgets it: everything was taken down already.
        core.leave()
        assertEquals(VoiceStatus.Idle, core.status.value)
        assertEquals("end", port.calls.last())
    }

    @Test
    fun mutedByTheVoiceServerIsSeenMutedAndATapStillChangesTheOwnMute() {
        val (core, port) = connected()
        val a = port.lastAttempt
        core.message(a, VoiceMessage.Talking(setOf(12L, 15L)))
        assertFalse(core.seenMuted.value)

        // An admin of the voice server mutes the person: shown muted, as everybody else hears them.
        core.message(a, VoiceMessage.Self(channel = 1, muted = true, suppressed = false))
        assertTrue(core.seenMuted.value)
        assertFalse("the person's own mute is as it was", core.shownMuted.value)
        assertEquals("no ring of their own", setOf(15L), core.talking.value)

        // A tap changes the person's own mute, and the server mute still holds.
        core.setMuted(!core.shownMuted.value)
        assertTrue(core.selfMuted.value)
        assertEquals(true to false, port.states.last())
        assertTrue(core.seenMuted.value)
        core.setMuted(!core.shownMuted.value)
        assertFalse(core.selfMuted.value)
        assertEquals(false to false, port.states.last())
        assertTrue(core.seenMuted.value)

        // Suppressed likewise; let go, the person is heard as they asked.
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = true))
        assertTrue(core.seenMuted.value)
        assertEquals(setOf(15L), core.talking.value)
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = false))
        assertFalse(core.seenMuted.value)
        assertEquals(setOf(12L, 15L), core.talking.value)
        core.setMuted(true)
        assertTrue("muted by the person", core.seenMuted.value)
        core.setMuted(false)

        // The server's hold goes with the session.
        core.message(a, VoiceMessage.Self(channel = 1, muted = true, suppressed = false))
        assertTrue(core.seenMuted.value)
        core.leave()
        assertFalse(core.seenMuted.value)
    }

    @Test
    fun anEndWithNoSentenceIsGivenOne() {
        val (core, port) = connected()
        core.message(port.lastAttempt, VoiceMessage.End("replaced", ""))
        assertEquals(VoiceStatus.Failed("You joined voice from somewhere else."), core.status.value)
    }

    @Test
    fun theVoiceServerGoingIsTriedAgainAsALostConnectionIs() {
        val (core, port) = connected()
        core.message(port.lastAttempt, VoiceMessage.End("mumble", "The voice server went away."))
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertEquals("disconnect", port.calls.last())
        port.advance(1_000)
        assertEquals(2, port.joins.size)
    }

    @Test
    fun aLostConnectionIsTriedAgainOnTheSchedule() {
        val (core, port) = connected()
        val at = mutableListOf<Long>()
        core.link(port.lastAttempt, VoiceLink.Failed)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        repeat(6) {
            val before = port.joins.size
            val start = port.clock
            while (port.joins.size == before) port.advance(100)
            at += port.clock - start
            // Each try fails before it connects.
            core.link(port.lastAttempt, VoiceLink.Failed)
        }
        assertEquals(listOf(1_000L, 2_000L, 5_000L, 10_000L, 15_000L, 15_000L), at)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
    }

    @Test
    fun aConnectedLinkPutsTheScheduleBackToTheStart() {
        val (core, port) = connected()
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(1_000)
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(2_000)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        val joins = port.joins.size
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(1_000)
        assertEquals(joins + 1, port.joins.size)
    }

    @Test
    fun aRejoinCarriesTheMuteAsItIsNow() {
        val (core, port) = connected()
        core.setDeafened(true)
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(1_000)
        assertEquals(VoiceJoin(1, muted = true, deafened = true, record = false), port.joins.last().second)
    }

    @Test
    fun disconnectedForFiveSecondsIsLostAndLessIsNot() {
        val (core, port) = connected()
        core.link(port.lastAttempt, VoiceLink.Disconnected)
        port.advance(4_000)
        core.link(port.lastAttempt, VoiceLink.Connected)
        port.advance(10_000)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertEquals(1, port.joins.size)

        core.link(port.lastAttempt, VoiceLink.Disconnected)
        port.advance(5_000)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
    }

    @Test
    fun theDataChannelClosingWithoutAnEndIsALostConnection() {
        val (core, port) = connected()
        core.dataClosed(port.lastAttempt)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
    }

    /**
     * The link has [VoiceCore.CONNECT_MS] from the join's answer, not from the join: a server
     * still making the join is not given up on. Until the answer, [VoiceCore.JOIN_MS] at most.
     */
    @Test
    fun aJoinThatNeverConnectsIsTriedAgainCountingFromItsAnswer() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, false, "u-dave")
        port.advance(VoiceCore.CONNECT_MS + 5_000)
        assertEquals("the server is still making the join", VoiceStatus.Connecting, core.status.value)
        assertEquals(1, port.joins.size)
        core.answered(port.lastAttempt, joined)
        port.advance(VoiceCore.CONNECT_MS - 1)
        assertEquals(VoiceStatus.Connecting, core.status.value)
        port.advance(1)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)

        // A join nothing ever answers is given up at JOIN_MS, later than the HTTP join's own limit.
        val port2 = FakePort()
        val never = VoiceCore(port2)
        never.micChecked(true)
        never.join(1, false, "u-dave")
        assertTrue(VoiceCore.JOIN_MS > 30_000L + 4_000L)
        port2.advance(VoiceCore.JOIN_MS - 1)
        assertEquals(VoiceStatus.Connecting, never.status.value)
        port2.advance(1)
        assertEquals(VoiceStatus.Reconnecting, never.status.value)

        // Connected in time after the answer: nothing more is tried.
        val port3 = FakePort()
        val fine = VoiceCore(port3)
        fine.micChecked(true)
        fine.join(1, false, "u-dave")
        port3.advance(20_000)
        fine.answered(port3.lastAttempt, joined)
        port3.advance(20_000)
        fine.link(port3.lastAttempt, VoiceLink.Connected)
        port3.advance(60_000)
        assertEquals(VoiceStatus.Connected, fine.status.value)
        assertEquals(1, port3.joins.size)
    }

    /** Answers each join at once and never connects, until the core stops trying; the times the joins went. */
    private fun neverConnecting(core: VoiceCore, port: FakePort, words: MutableList<String?> = mutableListOf()): List<Long> {
        val at = mutableListOf<Long>()
        val start = port.clock
        while (core.active) {
            assertTrue("voice still trying after ten minutes", port.clock - start < LONGEST_WAIT_MS)
            val before = port.joins.size
            at += port.clock
            core.answered(port.lastAttempt, joined)
            port.advance(VoiceCore.CONNECT_MS)
            words += core.waitWords.value
            port.advanceUntil("the next join") {
                val waiting = core.active && port.joins.size == before
                if (waiting) assertEquals("the same words while the try waits", words.last(), core.waitWords.value)
                !waiting
            }
            if (core.active) assertEquals("and while the next one is made", words.last(), core.waitWords.value)
        }
        return at
    }

    /**
     * Two attempts in a row whose join was answered and whose link never came up: the voice port
     * can't be reached, and the sentence says so beside Reconnecting; the tries go on, and voice
     * fails with it after about two minutes: here, where every join is answered at once, rather
     * than start a try whose time to connect would end past two minutes from the first answer.
     */
    @Test
    fun aVoicePortThatIsNeverReachedIsSaidAndGivenUpAfterAboutTwoMinutes() {
        val port = FakePort()
        val core = VoiceCore(port)
        port.core = core
        core.micChecked(true)
        core.join(1, false, "u-dave")
        val words = mutableListOf<String?>()
        val at = neverConnecting(core, port, words)
        val sentence = "Can't reach the voice port of Example Chat. The network may block it."
        assertEquals(sentence, unreachableSentence("Example Chat"))
        assertEquals("one is not enough; from the second on, the sentence", listOf(null, sentence, sentence, sentence), words)
        assertEquals("the tries went on, on the schedule", listOf(0L, 26_000L, 53_000L, 83_000L), at)
        assertEquals("the next try (at 118 s) could run past two minutes", 118_000L, port.clock)
        assertEquals(VoiceStatus.Failed(sentence), core.status.value)
        assertEquals("the server is told the phone left", "end+leave", port.calls.last())
        assertNull(core.waitWords.value)
        assertTrue(port.clock <= VoiceCore.UNREACHABLE_MS)
    }

    /** Allowed the local network while its sentence shows, a join waiting for its turn goes at once, and the count starts again. */
    @Test
    fun onceThePortMayBeReachedTheNextTryGoesAtOnceAndTheCountStartsAgain() {
        val port = FakePort()
        val core = VoiceCore(port)
        port.core = core
        port.reason = "Allow it."
        core.micChecked(true)
        core.join(1, false, "u-dave")
        fun neverUp() { core.answered(port.lastAttempt, joined); port.advance(VoiceCore.CONNECT_MS) }
        fun nextJoin() { val n = port.joins.size; port.advanceUntil("the next join") { port.joins.size != n } }
        neverUp(); nextJoin(); neverUp(); nextJoin(); neverUp(); nextJoin(); neverUp()
        assertEquals("Allow it.", core.waitWords.value)
        val before = port.joins.size
        port.reason = null
        core.mayReach()
        assertNull("what was said is over, whatever the reason would be now", core.waitWords.value)
        assertEquals("tried at once", before + 1, port.joins.size)
        // Close to two minutes since the first try, and voice doesn't fail: these tries count from here.
        neverUp()
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        nextJoin()
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        val joins = port.joins.size
        core.mayReach()
        assertEquals("connected: nothing to do", joins, port.joins.size)
    }

    /** A wait the server asked for is kept, whatever this phone may reach by then. */
    @Test
    fun aWaitTheServerAskedForIsNotCutShort() {
        val port = FakePort()
        val core = VoiceCore(port)
        port.core = core
        core.micChecked(true)
        core.join(1, false, "u-dave")
        fun neverUp() { core.answered(port.lastAttempt, joined); port.advance(VoiceCore.CONNECT_MS) }
        fun nextJoin() { val n = port.joins.size; port.advanceUntil("the next join") { port.joins.size != n } }
        neverUp(); nextJoin(); neverUp(); nextJoin()
        core.refused(port.lastAttempt, voiceRefusalOf(503, "The voice server did not answer.", 20_000, "Matty"))
        val before = port.joins.size
        core.mayReach()
        assertEquals("The voice server did not answer.", core.waitWords.value)
        assertEquals(before, port.joins.size)
        // Nor one it gave no sentence with, while the app's own shows.
        nextJoin(); neverUp(); nextJoin(); neverUp(); nextJoin()
        core.refused(port.lastAttempt, voiceRefusalOf(429, null, 30_000, "Matty"))
        assertEquals(unreachableSentence("Example Chat"), core.waitWords.value)
        val then = port.joins.size
        core.mayReach()
        port.advance(29_000)
        assertEquals(then, port.joins.size)
        port.advance(1_000)
        assertEquals(then + 1, port.joins.size)
    }

    /** Why the port isn't reached can change with the network: what was said goes all the same. */
    @Test
    fun anotherNetworkTakesTheSentenceBackThoughItsReasonIsAnotherOne() {
        val port = FakePort()
        val core = VoiceCore(port)
        port.core = core
        port.reason = "Allow it."
        core.micChecked(true)
        core.join(1, false, "u-dave")
        core.network(true, 100)
        core.answered(port.lastAttempt, joined); port.advance(VoiceCore.CONNECT_MS)
        val n = port.joins.size; port.advanceUntil("the next join") { port.joins.size != n }
        core.answered(port.lastAttempt, joined); port.advance(VoiceCore.CONNECT_MS)
        assertEquals("Allow it.", core.waitWords.value)
        port.reason = null
        core.network(true, 101)
        assertNull(core.waitWords.value)
    }

    /**
     * The count is of attempts in a row: a connection, another default network and a new join
     * start it again; a refusal waited out (its own sentence shows meanwhile), no answer, and a
     * loss of every network neither count nor end it.
     */
    @Test
    fun theUnreachableCountStartsAgainOnAConnectionAnotherNetworkOrAJoin() {
        val sentence = unreachableSentence("Example Chat")
        fun neverUp(core: VoiceCore, port: FakePort) {
            core.answered(port.lastAttempt, joined)
            port.advance(VoiceCore.CONNECT_MS)
        }
        fun nextJoin(port: FakePort) { val n = port.joins.size; port.advanceUntil("the next join") { port.joins.size != n } }

        val port = FakePort()
        val core = VoiceCore(port)
        port.core = core
        core.micChecked(true)
        core.join(1, false, "u-dave")
        core.network(true, 100)
        neverUp(core, port)
        nextJoin(port)
        // A connection in between: one again is not two in a row.
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        core.link(port.lastAttempt, VoiceLink.Failed)
        nextJoin(port)
        neverUp(core, port)
        assertNull(core.waitWords.value)
        nextJoin(port)
        neverUp(core, port)
        assertEquals(sentence, core.waitWords.value)

        // A refusal to wait out shows its own sentence, then this one again; it does not count.
        nextJoin(port)
        core.refused(port.lastAttempt, voiceRefusalOf(503, "The voice server did not answer.", 2_000, "Matty"))
        assertEquals("The voice server did not answer.", core.waitWords.value)
        nextJoin(port)
        assertEquals(sentence, core.waitWords.value)
        // Nor does a join nothing answered, nor a loss of every network.
        core.refused(port.lastAttempt, voiceRefusalOf(null, null, 0, "Matty"))
        assertEquals(sentence, core.waitWords.value)
        nextJoin(port)
        core.answered(port.lastAttempt, joined)
        port.online = false
        core.network(false)
        assertEquals(sentence, core.waitWords.value)
        port.online = true
        // Another default network may reach the port: the count starts again.
        core.network(true, 101)
        assertNull(core.waitWords.value)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        nextJoin(port)
        neverUp(core, port)
        assertNull("one on the new network is not two in a row", core.waitWords.value)
        nextJoin(port)
        neverUp(core, port)
        assertEquals(sentence, core.waitWords.value)

        // Leaving and joining again starts it again too.
        core.leave()
        core.join(1, false, "u-dave")
        neverUp(core, port)
        assertNull(core.waitWords.value)
        // And connecting clears it at once.
        nextJoin(port)
        neverUp(core, port)
        assertEquals(sentence, core.waitWords.value)
        nextJoin(port)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertNull(core.waitWords.value)
        assertEquals(VoiceStatus.Connected, core.status.value)
    }

    /**
     * A loss of every network neither counts towards the unreachable port nor starts the count
     * again: back on the same network, one more attempt that never connects makes two in a row.
     */
    @Test
    fun aLossOfEveryNetworkNeitherCountsNorStartsTheCountAgain() {
        val sentence = unreachableSentence("Example Chat")
        val port = FakePort()
        val core = VoiceCore(port)
        port.core = core
        core.micChecked(true)
        core.join(1, false, "u-dave")
        core.network(true, 100)
        core.answered(port.lastAttempt, joined)
        port.advance(VoiceCore.CONNECT_MS)
        val n = port.joins.size
        port.advanceUntil("the next join") { port.joins.size != n }
        core.answered(port.lastAttempt, joined)
        port.online = false
        core.network(false)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertNull("an attempt cut off with every network is not counted", core.waitWords.value)

        // No join while there is no network; the same one comes back: the count goes on from one.
        val m = port.joins.size
        port.advance(60_000)
        assertEquals(m, port.joins.size)
        port.online = true
        core.network(true, 100)
        assertEquals("joined again as the network came", m + 1, port.joins.size)
        assertNull(core.waitWords.value)
        core.answered(port.lastAttempt, joined)
        port.advance(VoiceCore.CONNECT_MS)
        assertEquals("the one before the loss and this one are two in a row", sentence, core.waitWords.value)
    }

    /** Moves the clock on by [ms], with every join in that time answered by nothing. */
    private fun unanswered(core: VoiceCore, port: FakePort, ms: Long) {
        val until = port.clock + ms
        while (port.clock < until) {
            val joins = port.joins.size
            port.advance(minOf(100, until - port.clock))
            if (port.joins.size != joins) core.refused(port.lastAttempt, voiceRefusalOf(null, null, 0, "Matty"))
        }
    }

    /**
     * Half an hour in a row without a connection, though every try had its turn: voice fails and
     * says so, the server is told, and no sound plays.
     */
    @Test
    fun aConnectionAwayForHalfAnHourIsGivenUp() {
        val (core, port) = connected()
        // However long the connection was there, the time runs from its loss.
        port.advance(3_600_000)
        core.link(port.lastAttempt, VoiceLink.Failed)
        unanswered(core, port, 1_799_900)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertTrue("the tries went on all the time", port.joins.size > 100)
        unanswered(core, port, 100)
        assertEquals(VoiceStatus.Failed("No connection for 30 minutes, so Matty stopped trying."), core.status.value)
        assertEquals("the server is told the phone left", "end+leave", port.calls.last())
        assertEquals("the channel to join again", 1, core.lastChannel.value)
        assertEquals("no leaving sound", listOf(VoiceSound.Joined), port.sounds)
        val joins = port.joins.size
        port.advance(3_600_000)
        assertEquals("nothing more is tried", joins, port.joins.size)
        assertEquals(1, port.calls.count { it.startsWith("end") })
    }

    /** Waiting for a network, or for a server that asks for a wait, is time without a connection as well. */
    @Test
    fun aWaitForANetworkOrForTheServerIsGivenUpAfterHalfAnHourToo() {
        val (core, port) = connected()
        port.online = false
        core.network(false)
        port.advance(1_799_999)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        port.advance(1)
        assertTrue(core.status.value is VoiceStatus.Failed)
        port.online = true
        core.network(true, 101)
        assertEquals("a network that comes later joins nothing", 1, port.joins.size)

        // A first join that never connects, refused again and again with a wait of ten minutes.
        val port2 = FakePort()
        val joining = VoiceCore(port2)
        joining.join(1, muted = true, userId = "u-dave")
        val busy = voiceRefusalOf(503, "Talk is off.", 600_000, "Matty")
        joining.refused(port2.lastAttempt, busy)
        repeat(2) { port2.advance(600_000); joining.refused(port2.lastAttempt, busy) }
        port2.advance(599_999)
        assertEquals(VoiceStatus.Reconnecting, joining.status.value)
        port2.advance(1)
        assertTrue(joining.status.value is VoiceStatus.Failed)
        assertTrue(port2.sounds.isEmpty())
    }

    /** The half hour is one in a row: a connection ends it, and so does leaving. */
    @Test
    fun aConnectionOrALeaveStartsTheHalfHourAgain() {
        val (core, port) = connected()
        core.link(port.lastAttempt, VoiceLink.Failed)
        unanswered(core, port, 1_780_000)
        val joins = port.joins.size
        port.advanceUntil("the next join") { port.joins.size != joins }
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        port.advance(1_800_000)
        assertEquals("connected in time, it stays", VoiceStatus.Connected, core.status.value)
        core.link(port.lastAttempt, VoiceLink.Failed)
        unanswered(core, port, 1_780_000)
        assertEquals("counted from the new loss", VoiceStatus.Reconnecting, core.status.value)

        core.leave()
        core.join(1, muted = true, userId = "u-dave")
        core.refused(port.lastAttempt, voiceRefusalOf(null, null, 0, "Matty"))
        unanswered(core, port, 1_780_000)
        assertEquals("counted from the new join", VoiceStatus.Reconnecting, core.status.value)
    }

    /**
     * A move the voice server didn't answer during a join comes back as 503 "The voice server did
     * not answer." with retryAfterMs: waited out as the server asks, with its sentence, and tried again.
     */
    @Test
    fun aJoinWhoseMoveTimedOutIsWaitedOutAsTheServerAsks() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, false, "u-dave")
        val r = voiceRefusalOf(503, "The voice server did not answer.", 2_000, "Matty", code = "unavailable")
        assertEquals(VoiceRefusal(VoiceRetry.Wait, "The voice server did not answer.", 2_000, serverSaid = true), r)
        core.refused(port.lastAttempt, r)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertEquals("The voice server did not answer.", core.waitWords.value)
        port.advance(1_999)
        assertEquals("not before the server's 2 s", 1, port.joins.size)
        port.advance(1)
        assertEquals(2, port.joins.size)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
    }

    /** The leave: sent again after 1, 2 and 4 s while nothing answers or the server asks to wait; any other answer ends it. */
    @Test
    fun aLeaveIsTriedAgainThreeTimesOnlyWhileATryCouldStillLand() {
        fun run(answers: List<VoiceRefusal?>): Pair<Int, List<Long>> {
            val waits = mutableListOf<Long>()
            var i = 0
            val sent = runBlocking { voiceLeaveTries(post = { answers.getOrNull(i++) }, wait = { waits += it }) }
            return sent to waits
        }
        val none = voiceRefusalOf(null, null, 0, "Matty")
        assertEquals(listOf(1_000L, 2_000L, 4_000L), VOICE_LEAVE_RETRY_MS)
        assertEquals("taken at once", 1 to emptyList<Long>(), run(listOf(null)))
        assertEquals("nothing ever answers: three more, after 1, 2 and 4 s", 4 to listOf(1_000L, 2_000L, 4_000L), run(listOf(none, none, none, none, null)))
        assertEquals(2 to listOf(1_000L), run(listOf(voiceRefusalOf(503, "Busy.", 0, "Matty"), null)))
        assertEquals("the plugin restarting", 3 to listOf(1_000L, 2_000L), run(listOf(voiceRefusalOf(404, null, 0, "Matty"), none, null)))
        assertEquals("a refusal a try can't change: no more", 1 to emptyList<Long>(), run(listOf(voiceRefusalOf(403, "Unlock Matty to join voice.", 0, "Matty"))))
        assertEquals(1 to emptyList<Long>(), run(listOf(voiceRefusalOf(401, null, 0, "Matty"))))
    }

    /** A leave's tries given up (a join again on that server) send nothing more. */
    @Test
    fun aLeaveGivenUpSendsNothingMore() {
        var sent = 0
        val gate = CompletableDeferred<Unit>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val job = scope.launch { voiceLeaveTries(post = { sent++; voiceRefusalOf(null, null, 0, "Matty") }, wait = { gate.await() }) }
        assertEquals(1, sent)
        job.cancel()
        gate.complete(Unit)
        assertEquals(1, sent)
        assertTrue(job.isCancelled)
    }

    @Test
    fun refusalsThatAreAboutTimeWaitAndTheRestStop() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, false, "u-dave")
        // The plugin's budget of connections to the voice server is used up for 40 s.
        core.refused(port.lastAttempt, voiceRefusalOf(503, "Too many people joined voice just now.", 40_000, "Matty"))
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        port.advance(39_000)
        assertEquals("never sooner than the server asked", 1, port.joins.size)
        port.advance(1_000)
        assertEquals(2, port.joins.size)

        core.refused(port.lastAttempt, voiceRefusalOf(429, "Too many tries.", 0, "Matty"))
        assertEquals(VoiceStatus.Reconnecting, core.status.value)

        port.advance(2_000)
        core.refused(port.lastAttempt, voiceRefusalOf(403, "That channel is full.", 0, "Matty"))
        assertEquals(VoiceStatus.Failed("That channel is full."), core.status.value)
        assertEquals("end", port.calls.last())
        port.advance(60_000)
        assertEquals("nothing more is tried", 3, port.joins.size)
    }

    /**
     * A join the server refused with its own sentence: the sentence is there for as long as the
     * wait lasts, and the retries, their times and the status are those of a refusal without one.
     */
    @Test
    fun theServersSentenceIsThereWhileItsRefusalIsWaitedOutAndNothingElseChanges() {
        val busy = "Too many new connections to voice just now. Try again in a minute."
        fun run(said: Boolean): Pair<List<Long>, List<String?>> {
            val port = FakePort()
            val core = VoiceCore(port)
            port.core = core
            core.micChecked(true)
            core.join(1, false, "u-dave")
            val at = mutableListOf<Long>()
            val words = mutableListOf<String?>()
            val refusals = listOf(
                voiceRefusalOf(429, if (said) busy else null, 81_000, "Matty"),
                voiceRefusalOf(503, if (said) "Talk is off." else null, 0, "Matty"),
                voiceRefusalOf(null, null, 0, "Matty"),
            )
            for (r in refusals) {
                val before = port.joins.size
                core.refused(port.lastAttempt, r)
                assertEquals(VoiceStatus.Reconnecting, core.status.value)
                words += core.waitWords.value
                val start = port.clock
                while (port.joins.size == before) {
                    port.advance(100)
                    if (port.joins.size == before) assertEquals("for as long as the wait lasts", words.last(), core.waitWords.value)
                }
                at += port.clock - start
                assertNull("gone when the join is tried again", core.waitWords.value)
            }
            core.refused(port.lastAttempt, voiceRefusalOf(429, if (said) busy else null, 0, "Matty"))
            words += core.waitWords.value
            port.advance(10_000)
            core.answered(port.lastAttempt, joined)
            core.link(port.lastAttempt, VoiceLink.Connected)
            assertEquals(VoiceStatus.Connected, core.status.value)
            assertNull("gone once voice connects", core.waitWords.value)
            core.link(port.lastAttempt, VoiceLink.Failed)
            port.advance(1_000)
            core.refused(port.lastAttempt, voiceRefusalOf(429, if (said) busy else null, 0, "Matty"))
            words += core.waitWords.value
            core.leave()
            assertNull("gone on leaving", core.waitWords.value)
            return at to words
        }
        val (withWords, shown) = run(said = true)
        val (without, none) = run(said = false)
        assertEquals("the same retries at the same times", without, withWords)
        assertEquals(listOf(81_000L, 2_000L, 5_000L), withWords)
        assertEquals(listOf(busy, "Talk is off.", null, busy, busy), shown)
        assertEquals("a refusal with no sentence of the server's shows nothing", listOf<String?>(null, null, null, null, null), none)
    }

    @Test
    fun withoutANetworkTheTryWaitsForOne() {
        val (core, port) = connected()
        port.online = false
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(60_000)
        assertEquals(1, port.joins.size)
        port.online = true
        core.network(true)
        assertEquals(2, port.joins.size)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
    }

    /**
     * The phone has no network at all: a connected or connecting voice is lost at once, with
     * nobody shown talking, and joins again when a network comes. A loss while another network
     * has taken over already is not a loss.
     */
    @Test
    fun withNoNetworkAtAllTheConnectionIsLostAtOnceAndJoinsWhenOneComes() {
        val (core, port) = connected()
        core.message(port.lastAttempt, VoiceMessage.Talking(setOf(12L, 15L)))
        core.network(false)
        assertEquals("another network has taken over: nothing", VoiceStatus.Connected, core.status.value)
        assertEquals(setOf(12L, 15L), core.talking.value)
        assertEquals(1, port.joins.size)

        port.online = false
        core.network(false)
        assertEquals("at once", VoiceStatus.Reconnecting, core.status.value)
        assertTrue("nobody is shown talking", core.talking.value.isEmpty())
        assertEquals("disconnect", port.calls.last())
        port.advance(60_000)
        assertEquals("no join without a network", 1, port.joins.size)
        port.online = true
        core.network(true, 101)
        assertEquals("the join goes when a network comes", 2, port.joins.size)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)

        // Connecting counts as well.
        val port2 = FakePort()
        val joining = VoiceCore(port2)
        port2.core = joining
        joining.micChecked(true)
        joining.join(1, false, "u-dave")
        port2.online = false
        joining.network(false)
        assertEquals(VoiceStatus.Reconnecting, joining.status.value)
        port2.advance(60_000)
        assertEquals(1, port2.joins.size)
        port2.online = true
        joining.network(true, 101)
        assertEquals(2, port2.joins.size)

        // Reconnecting already, or not in voice: as before.
        val (again, port3) = connected()
        again.link(port3.lastAttempt, VoiceLink.Failed)
        port3.online = false
        again.network(false)
        port3.online = true
        port3.advance(1_000)
        assertEquals("the try goes on its schedule", 2, port3.joins.size)
        val idle = VoiceCore(FakePort().apply { online = false })
        idle.network(false)
        assertEquals(VoiceStatus.Idle, idle.status.value)
    }

    /**
     * A join again that is on its way when the network goes is lost at once too, and joins when
     * a network comes; one that waits for its turn, or for a network, is left to its wait.
     */
    @Test
    fun aJoinAgainOnItsWayIsLostAtOnceWhenTheNetworkGoes() {
        val (core, port) = connected()
        port.online = false
        core.network(false)
        port.advance(60_000)
        port.online = true
        core.network(true, 101)
        assertEquals("the join again is on its way", 2, port.joins.size)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)

        port.online = false
        core.network(false)
        val calls = port.calls.size
        assertEquals("lost at once: the attempt is given up", "disconnect", port.calls.last())
        port.advance(60_000)
        assertEquals("no join without a network", 2, port.joins.size)
        // Waiting for a network now: another loss changes nothing.
        core.network(false)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        port.online = true
        core.network(true, 102)
        assertEquals("the join goes when a network comes", 3, port.joins.size)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertTrue(port.calls.size > calls)
    }

    /**
     * While the link is disconnected and [VoiceCore.DROP_MS] runs, the screen is told the link is
     * down and nobody is shown talking, this phone's own session included; the status and every
     * timer are as they are without it.
     */
    @Test
    fun aLinkThatIsDownShowsNobodyTalkingUntilItIsBackOrLost() {
        val (core, port) = connected()
        val a = port.lastAttempt
        core.message(a, VoiceMessage.Talking(setOf(12L, 15L)))
        assertFalse(core.linkDown.value)

        core.link(a, VoiceLink.Disconnected)
        assertTrue(core.linkDown.value)
        assertEquals("the status is as it was", VoiceStatus.Connected, core.status.value)
        assertTrue("nobody is shown talking, the person included", core.talking.value.isEmpty())
        port.advance(4_000)
        assertTrue(core.linkDown.value)
        assertTrue(core.talking.value.isEmpty())

        core.link(a, VoiceLink.Connected)
        assertFalse("back: connected again", core.linkDown.value)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertEquals("who the server last named is shown again: it names them only when that changes", setOf(12L, 15L), core.talking.value)
        core.message(a, VoiceMessage.Talking(setOf(15L)))
        assertEquals(setOf(15L), core.talking.value)
        port.advance(10_000)
        assertEquals(1, port.joins.size)

        core.link(a, VoiceLink.Disconnected)
        assertTrue(core.linkDown.value)
        // A word heard while the link is down shows once it is back.
        core.message(a, VoiceMessage.Talking(setOf(12L)))
        assertTrue(core.talking.value.isEmpty())
        port.advance(VoiceCore.DROP_MS)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertFalse("lost: the status says it now", core.linkDown.value)
        assertTrue(core.talking.value.isEmpty())
        assertEquals(1, port.joins.size)
        port.advance(1_000)
        assertEquals("the retry is where it always was", 2, port.joins.size)
        assertFalse(core.linkDown.value)

        // Gone on leaving, and on a renew.
        val (other, port2) = connected()
        other.link(port2.lastAttempt, VoiceLink.Disconnected)
        other.renew()
        assertFalse(other.linkDown.value)
        other.answered(port2.lastAttempt, joined)
        other.link(port2.lastAttempt, VoiceLink.Connected)
        other.link(port2.lastAttempt, VoiceLink.Disconnected)
        other.leave()
        assertFalse(other.linkDown.value)
    }

    /**
     * The default network becomes another one while voice is connected: the core joins again at
     * once. The first network after the watch is registered, and the same one again, are no change;
     * while joining, trying again or waiting for a network, the rules are as they are.
     */
    @Test
    fun anotherDefaultNetworkWhileConnectedJoinsAgainAtOnce() {
        val (core, port) = connected()
        core.network(true, 100)
        assertEquals("the first network is no change", 1, port.joins.size)
        core.network(true, 100)
        core.network(true)
        assertEquals("the same network again is no change", 1, port.joins.size)
        assertEquals(VoiceStatus.Connected, core.status.value)

        core.message(port.lastAttempt, VoiceMessage.Talking(setOf(12L, 15L)))
        core.network(true, 101)
        assertEquals("joined again at once", 2, port.joins.size)
        assertEquals("disconnect", port.calls[port.calls.size - 2])
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertTrue(core.talking.value.isEmpty())
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        core.network(true, 101)
        assertEquals(2, port.joins.size)
        core.network(true, 100)
        assertEquals("and back again", 3, port.joins.size)

        // While joining, a new network only counts as the one in use.
        val port2 = FakePort()
        val joining = VoiceCore(port2)
        port2.core = joining
        joining.micChecked(true)
        joining.join(1, false, "u-dave")
        joining.network(true, 100)
        joining.network(true, 101)
        assertEquals(1, port2.joins.size)
        assertEquals(VoiceStatus.Connecting, joining.status.value)
        joining.answered(port2.lastAttempt, joined)
        joining.link(port2.lastAttempt, VoiceLink.Connected)
        joining.network(true, 101)
        assertEquals("the one it joined on is no change", 1, port2.joins.size)

        // While trying again, the try keeps its time.
        joining.link(port2.lastAttempt, VoiceLink.Failed)
        joining.network(true, 102)
        assertEquals(1, port2.joins.size)
        port2.advance(1_000)
        assertEquals(2, port2.joins.size)

        // A new session's first network is no change, whatever the last one was.
        joining.leave()
        joining.join(1, false, "u-dave")
        joining.answered(port2.lastAttempt, joined)
        joining.link(port2.lastAttempt, VoiceLink.Connected)
        joining.network(true, 200)
        assertEquals(3, port2.joins.size)
        assertEquals(VoiceStatus.Connected, joining.status.value)
    }

    @Test
    fun leavingTellsTheServerAndIgnoresWhatComesAfter() {
        val (core, port) = connected()
        val a = port.lastAttempt
        core.leave()
        assertEquals(VoiceStatus.Idle, core.status.value)
        assertEquals("end+leave", port.calls.last())
        assertNull(core.channel.value)
        // Late answers of the session that was left change nothing.
        core.link(a, VoiceLink.Failed)
        core.message(a, VoiceMessage.Talking(setOf(3L)))
        port.advance(60_000)
        assertEquals(VoiceStatus.Idle, core.status.value)
        assertTrue(core.talking.value.isEmpty())
        assertEquals(1, port.joins.size)
    }

    @Test
    fun movingWhileConnectedAndWhileJoining() {
        val (core, port) = connected()
        core.move(2)
        assertEquals(2, core.moving.value)
        assertEquals(port.lastAttempt to 2, port.moves.single())
        core.moved(port.lastAttempt, 2)
        assertNull(core.moving.value)
        assertEquals(2, core.channel.value)

        // A refused move says why, and the person stays where they were.
        core.move(4)
        core.moveRefused(port.lastAttempt, "That channel is full.")
        assertEquals(2, core.channel.value)
        assertEquals(listOf("That channel is full."), port.notices)

        // Joining another channel while in one is a move.
        core.join(3, false, "u-dave")
        assertEquals(3, port.moves.last().second)
        assertEquals(1, port.joins.size)
    }

    @Test
    fun aMoveAskedWhileTheJoinIsAnsweredFollowsItOnceConnected() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micChecked(true)
        core.join(1, false, "u-dave")
        core.move(2)
        assertTrue(port.moves.isEmpty())
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(2, port.moves.single().second)
    }

    @Test
    fun aStreamOnTheSpeakerMutesTheMicrophone() {
        val (core, port) = connected()
        core.streamStarted(privateOutput = true)
        assertFalse(core.muted.value)
        core.streamStarted(privateOutput = false)
        assertTrue(core.muted.value)
        assertEquals(false, port.recording)
    }

    @Test
    fun aMicrophoneRefusedOnceIsAskedForAgainAndSaidApart() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.join(1, muted = false, userId = "u-dave")
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        core.micAnswered(false, forGood = false)
        assertEquals("refused once: Android asks again", MicPermission.Declined, core.mic.value)
        assertTrue(core.muted.value)
        core.setMuted(false)
        assertTrue(core.micWanted.value)
        // Allowed in Android's settings meanwhile, and read again when Matty is back or a sheet opens.
        core.micChecked(true)
        assertEquals(MicPermission.Granted, core.mic.value)
        // Read again with no call on, too.
        core.leave()
        core.micChecked(false)
        assertEquals(MicPermission.NotAsked, core.mic.value)
        core.micChecked(true)
        assertEquals(MicPermission.Granted, core.mic.value)
    }

    @Test
    fun aStateTheServerDidNotTakeIsSentAgainOnTheRetrySteps() {
        val (core, port) = connected()
        port.failStates = 1
        core.setMuted(true)
        assertEquals(listOf(true to false), port.states)
        port.advance(999)
        assertEquals("not before the first step", 1, port.states.size)
        port.advance(1)
        assertEquals("sent again", listOf(true to false, true to false), port.states)
        port.advance(60_000)
        assertEquals("taken: nothing more", 2, port.states.size)

        // Failing again and again: 1, 2 and 5 s, and never sooner than the server asked.
        port.failStates = 3
        port.stateRefusal = voiceRefusalOf(429, "Too many tries.", 3_000, "Matty")
        core.setMuted(false)
        val at = mutableListOf<Long>()
        val start = port.clock
        while (port.states.size < 6) { port.advance(100); if (port.states.size > 3 + at.size) at += port.clock - start }
        assertEquals(listOf(3_000L, 6_000L, 11_000L), at)
        assertEquals("the newest state each time", false to false, port.states.last())
    }

    @Test
    fun aStateChangedWhileItWaitsGoesAtOnceAndOnlyTheNewestIsSentAgain() {
        val (core, port) = connected()
        port.failStates = 1
        core.setMuted(true)
        core.setMuted(false)
        assertEquals(listOf(true to false, false to false), port.states)
        port.advance(60_000)
        assertEquals("the change went, and was taken: the wait is over", 2, port.states.size)
    }

    @Test
    fun aStateRefusedForAnotherReasonIsLeftToTheRejoin() {
        val (core, port) = connected()
        port.failStates = 1
        port.stateRefusal = voiceRefusalOf(403, "Unlock Matty to join voice.", 0, "Matty")
        core.setMuted(true)
        port.advance(60_000)
        assertEquals(1, port.states.size)

        // A wait that outlives its connection sends nothing: the rejoin carries the state.
        port.failStates = 1
        port.stateRefusal = voiceRefusalOf(503, null, 0, "Matty")
        core.setMuted(false)
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(1_000)
        assertEquals(VoiceJoin(1, muted = false, deafened = false, record = true), port.joins.last().second)
        port.advance(60_000)
        assertEquals(2, port.states.size)
    }

    @Test
    fun theChannelOfAFailedSessionIsKeptUntilAJoinOrALeave() {
        val (core, port) = connected()
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 2, muted = false, suppressed = false))
        core.message(port.lastAttempt, VoiceMessage.End("kicked", ""))
        assertNull(core.channel.value)
        assertEquals(2, core.lastChannel.value)
        core.leave()
        assertNull(core.lastChannel.value)

        val (again, port2) = connected()
        again.refused(port2.lastAttempt, voiceRefusalOf(404, null, 0, "Matty", code = "not_found"))
        assertEquals(1, again.lastChannel.value)
        again.join(4, false, "u-dave")
        assertNull("a join clears it", again.lastChannel.value)
        assertEquals(4, again.channel.value)
        assertNull("connected: no last channel", connected().first.lastChannel.value)
    }

    @Test
    fun theServerRestartingIsReconnectingNotAFailure() {
        val (core, port) = connected()
        val end = voiceMessageOf("""{"end":"mumble","reason":"Voice is restarting on this server."}""")
        assertEquals(VoiceMessage.End("mumble", "Voice is restarting on this server."), end)
        core.message(port.lastAttempt, end!!)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertNull(core.lastChannel.value)
        assertEquals(1, core.channel.value)
        port.advance(1_000)
        assertEquals(2, port.joins.size)
        assertEquals(1, port.joins.last().second.channel)

        // The try lands while the plugin is not running: Mattermost's own 404, which is waited out.
        core.refused(port.lastAttempt, voiceRefusalOf(404, null, 0, "Matty", code = ""))
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertNull(core.lastChannel.value)
        port.advance(2_000)
        assertEquals(3, port.joins.size)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
    }

    @Test
    fun theMicrophoneAllowedDuringTheCallRenewsTheConnection() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.join(1, muted = false, userId = "u-dave")
        assertFalse("made without the permission: nothing records", port.joins.single().second.record)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        core.move(2)
        core.micAnswered(true, forGood = false)

        core.renew()
        assertEquals("the old connection goes", "disconnect", port.calls[port.calls.size - 2])
        assertEquals(2, port.joins.size)
        assertEquals("the new one records from the start", VoiceJoin(2, muted = false, deafened = false, record = true), port.joins.last().second)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        assertNull("the move goes with the new join", core.moving.value)
        // The old connection's late word changes nothing.
        core.link(port.joins.first().first, VoiceLink.Failed)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        core.answered(port.lastAttempt, joined.copy(channel = 2))
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertEquals(2, core.channel.value)
        port.advance(60_000)
        assertEquals("nothing more is tried", 2, port.joins.size)

        // While joining it is made again at once too; while trying again, the next try is new anyway.
        val port2 = FakePort()
        val joining = VoiceCore(port2)
        joining.join(1, muted = false, userId = "u-dave")
        joining.micAnswered(true, forGood = false)
        joining.renew()
        assertEquals(VoiceStatus.Connecting, joining.status.value)
        assertEquals(VoiceJoin(1, muted = false, deafened = false, record = true), port2.joins.last().second)
        joining.link(port2.lastAttempt, VoiceLink.Failed)
        joining.renew()
        assertEquals(2, port2.joins.size)
        port2.advance(1_000)
        assertEquals(3, port2.joins.size)
        assertNull("idle: nothing", VoiceCore(FakePort()).apply { renew() }.channel.value)
    }

    @Test
    fun aRefusalForGoodIsKeptOverARestartUntilTheMicrophoneIsFoundGranted() {
        val port = FakePort()
        val core = VoiceCore(port)
        core.micAnswered(false, forGood = false)
        assertTrue("refused once is not kept", port.refusals.isEmpty())
        core.micAnswered(false, forGood = true)
        assertEquals(listOf(true), port.refusals)

        // Matty starts again: refused for good from the start, and read again it stays so.
        val after = VoiceCore(FakePort(), refusedForGood = true)
        assertEquals(MicPermission.Refused, after.mic.value)
        after.micChecked(false)
        assertEquals(MicPermission.Refused, after.mic.value)

        // Allowed in Settings: found granted, and forgotten.
        val port3 = FakePort()
        val allowed = VoiceCore(port3, refusedForGood = true)
        allowed.micChecked(true)
        assertEquals(MicPermission.Granted, allowed.mic.value)
        assertEquals(listOf(false), port3.refusals)
        allowed.micChecked(true)
        assertEquals("forgotten once", listOf(false), port3.refusals)
        val port4 = FakePort()
        VoiceCore(port4, refusedForGood = true).micAnswered(true, forGood = false)
        assertEquals(listOf(false), port4.refusals)
    }

    @Test
    fun aStateSendStillOutFromAnEarlierConnectionNeverSwallowsTheNewest() {
        val posts = mutableListOf<Pair<Pair<Boolean, Boolean>, CompletableDeferred<VoiceRefusal?>>>()
        val heard = mutableListOf<Pair<Int, VoiceRefusal?>>()
        val sender = VoiceStateSender(
            CoroutineScope(Dispatchers.Unconfined),
            post = { m, d -> CompletableDeferred<VoiceRefusal?>().also { posts += (m to d) to it }.await() },
            done = { on, r -> heard += on to r },
        )
        // Unmuted on the first connection; the request hangs as the connection goes.
        sender.send(1, muted = false, deafened = false)
        assertEquals(1, posts.size)
        // The same state is sent on the second connection while that request is still out.
        sender.send(2, muted = false, deafened = false)
        assertEquals("one request at a time", 1, posts.size)
        posts[0].second.complete(voiceRefusalOf(null, null, 0, "Matty"))
        assertTrue("the old request's answer is not heard", heard.isEmpty())
        assertEquals("sent again, on the new connection", 2, posts.size)
        assertEquals(false to false, posts[1].first)
        posts[1].second.complete(null)
        assertEquals(listOf(2 to null), heard)

        // A newer state waiting goes next, and only its answer is heard.
        sender.send(2, muted = true, deafened = false)
        sender.send(2, muted = false, deafened = false)
        posts[2].second.complete(null)
        assertEquals(false to false, posts[3].first)
        posts[3].second.complete(null)
        assertEquals(listOf(2 to null, 2 to null), heard)

        // Stopped: what was out says nothing.
        sender.send(3, muted = true, deafened = false)
        sender.stop()
        assertEquals(5, posts.size)
        assertEquals(2, heard.size)
    }

    @Test
    fun shownMutedIsWhatIsWantedOrTheServersWordOnceItHasHadTwoSeconds() {
        assertTrue(voiceShown(wanted = true, serverSays = false, sinceChangeMs = 0))
        assertFalse("a tap shows at once", voiceShown(wanted = false, serverSays = true, sinceChangeMs = 0))
        assertFalse(voiceShown(wanted = false, serverSays = true, sinceChangeMs = VoiceCore.SERVER_WORD_MS - 1))
        assertTrue(voiceShown(wanted = false, serverSays = true, sinceChangeMs = VoiceCore.SERVER_WORD_MS))
        assertFalse(voiceShown(wanted = false, serverSays = false, sinceChangeMs = 60_000))
    }

    @Test
    fun aMuteTheVoiceServerHoldsIsShownAfterTwoSecondsAndATapAsksAgain() {
        val (core, port) = connected()
        val a = port.lastAttempt
        // Joined unmuted; the voice server holds the session self muted (it dropped the unmute).
        core.message(a, VoiceMessage.Talking(setOf(12L, 15L)))
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        assertFalse("the join was just answered", core.shownMuted.value)
        assertFalse(core.muted.value)
        assertEquals(setOf(12L, 15L), core.talking.value)
        port.advance(VoiceCore.SERVER_WORD_MS - 1)
        assertFalse(core.shownMuted.value)
        port.advance(1)
        assertTrue("the server's word, after two seconds", core.shownMuted.value)
        assertFalse("what the person wants is unchanged", core.muted.value)
        assertFalse(core.shownDeafened.value)
        assertEquals("no ring for this phone while shown muted", setOf(15L), core.talking.value)
        assertEquals("the microphone still records: it is the server that holds it", true, port.recording)

        // The tap acts on what is shown: unmute, sent again although it is what was asked already.
        val sent = port.states.size
        core.setMuted(!core.shownMuted.value)
        assertEquals(sent + 1, port.states.size)
        assertEquals(false to false, port.states.last())
        assertFalse("shown at once", core.shownMuted.value)
        assertEquals(setOf(12L, 15L), core.talking.value)

        // The server's word doesn't follow: muted again two seconds after the tap.
        port.advance(VoiceCore.SERVER_WORD_MS)
        assertTrue(core.shownMuted.value)
        // It follows: shown unmuted, and it stays so.
        core.setMuted(false)
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = false))
        port.advance(60_000)
        assertFalse(core.shownMuted.value)
        assertEquals(setOf(12L, 15L), core.talking.value)
    }

    @Test
    fun aTapShowsAtOnceAndTheServersOlderWordWaitsItsTwoSeconds() {
        val (core, port) = connected(muted = true)
        val a = port.lastAttempt
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        port.advance(5_000)
        assertTrue(core.shownMuted.value)
        core.setMuted(false)
        assertFalse("the tap shows at once, before the server's word follows", core.shownMuted.value)
        assertEquals(false to false, port.states.last())
        port.advance(1_000)
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = false))
        port.advance(5_000)
        assertFalse(core.shownMuted.value)

        // Muting needs no server word: shown at once, and the server saying unmuted changes nothing.
        core.setMuted(true)
        assertTrue(core.shownMuted.value)
        port.advance(5_000)
        assertTrue(core.shownMuted.value)
    }

    @Test
    fun aDeafenTheVoiceServerHoldsIsShownLikewise() {
        val (core, port) = connected()
        val a = port.lastAttempt
        core.message(a, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true, selfDeafened = true))
        port.advance(VoiceCore.SERVER_WORD_MS)
        assertTrue(core.shownDeafened.value)
        assertTrue("deafened is muted too", core.shownMuted.value)
        assertFalse(core.deafened.value)
        val sent = port.states.size
        // Shown deafened: the headphones' tap undeafens, and is sent although nothing that holds changes.
        core.setDeafened(!core.shownDeafened.value)
        assertEquals(sent + 1, port.states.size)
        assertEquals(false to false, port.states.last())
        assertFalse(core.shownDeafened.value)
        assertFalse(core.shownMuted.value)
    }

    @Test
    fun aPluginThatDoesNotSayTheSelfStateShowsWhatIsWanted() {
        val (core, port) = connected()
        val a = port.lastAttempt
        val m = voiceMessageOf("""{"self":{"channel":1,"muted":false,"suppressed":false}}""")!!
        core.message(a, m)
        core.message(a, VoiceMessage.Talking(setOf(12L)))
        port.advance(60_000)
        assertFalse(core.shownMuted.value)
        assertFalse(core.shownDeafened.value)
        assertEquals(setOf(12L), core.talking.value)
    }

    @Test
    fun theServersWordIsOnlyShownForTheConnectionThatWasAnswered() {
        val (core, port) = connected()
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        port.advance(VoiceCore.SERVER_WORD_MS)
        assertTrue(core.shownMuted.value)
        // The connection goes: until the next join is answered, what is wanted is shown.
        val joins = port.joins.size
        core.link(port.lastAttempt, VoiceLink.Failed)
        assertFalse(core.shownMuted.value)
        port.advance(1_000)
        assertEquals("joined again", joins + 1, port.joins.size)
        assertFalse(core.shownMuted.value)
        val old = port.joins[port.joins.size - 2].first
        core.answered(port.lastAttempt, joined)
        port.advance(VoiceCore.SERVER_WORD_MS * 5)
        assertFalse("the closed connection's word is not shown on the new one", core.shownMuted.value)
        core.message(old, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        assertFalse("nor a word heard late on it", core.shownMuted.value)
        // The new connection's own word: the two seconds since the answer have passed.
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        assertTrue(core.shownMuted.value)
        core.leave()
        assertFalse(core.shownMuted.value)
    }

    @Test
    fun theNewConnectionsWordWaitsTwoSecondsFromItsAnswer() {
        val (core, port) = connected()
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        port.advance(VoiceCore.SERVER_WORD_MS)
        assertTrue(core.shownMuted.value)
        core.renew()
        assertFalse(core.shownMuted.value)
        core.answered(port.lastAttempt, joined)
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 1, muted = false, suppressed = false, selfMuted = true))
        port.advance(VoiceCore.SERVER_WORD_MS - 1)
        assertFalse(core.shownMuted.value)
        port.advance(1)
        assertTrue(core.shownMuted.value)
    }

    @Test
    fun aTapThatChangesNothingShownIsNotSentAgain() {
        // A plugin that does not say the self state (4.3.0): what is shown is what holds, and a
        // tap that changes nothing that holds asks the server for nothing.
        val (core, port) = connected(mic = false)
        assertTrue("muted for want of the microphone", core.shownMuted.value)
        val sent = port.states.size
        core.setMuted(!core.shownMuted.value)
        assertTrue("still muted until it is allowed", core.shownMuted.value)
        assertEquals("nothing sent", sent, port.states.size)
        core.streamStarted(privateOutput = false)
        assertEquals("a stream starting while muted sends nothing", sent, port.states.size)

        val (held, heldPort) = connected()
        held.held(true)
        assertEquals("a phone call takes the voice: sent once", true to true, heldPort.states.last())
        val once = heldPort.states.size
        held.setMuted(!held.shownMuted.value)
        held.setDeafened(!held.shownDeafened.value)
        assertTrue(held.shownMuted.value && held.shownDeafened.value)
        assertEquals("taps during the call send nothing", once, heldPort.states.size)
    }

    @Test
    fun aStateRequestOfAnEarlierConnectionIsAnsweredBeforeTheNextJoinGoes() {
        val posts = mutableListOf<Pair<Pair<Boolean, Boolean>, CompletableDeferred<VoiceRefusal?>>>()
        val heard = mutableListOf<Pair<Int, VoiceRefusal?>>()
        val order = mutableListOf<String>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val sender = VoiceStateSender(
            scope,
            post = { m, d -> CompletableDeferred<VoiceRefusal?>().also { posts += (m to d) to it }.await().also { order += "state $m" } },
            done = { on, r -> heard += on to r },
        )
        // Muted on the first connection, and a newer unmute waiting behind it; the connection goes.
        sender.send(1, muted = true, deafened = false)
        sender.send(1, muted = false, deafened = false)
        // The renewed connection's join waits for the request out.
        scope.launch { sender.settle(); order += "join" }
        assertEquals("not before the request out is answered", emptyList<String>(), order)
        posts[0].second.complete(null)
        assertEquals(listOf("state true", "join"), order)
        assertEquals("what waited behind it is not sent: the join carries the newest", 1, posts.size)
        assertTrue("nothing of the earlier connection is heard", heard.isEmpty())

        // Nothing out: the join goes at once.
        scope.launch { sender.settle(); order += "join again" }
        assertEquals("join again", order.last())

        // A request that never comes back holds the join no longer than its limit.
        sender.send(2, muted = true, deafened = false)
        runBlocking { sender.settle(limitMs = 1) }
        assertEquals(2, posts.size)
        sender.stop()
    }

    @Test
    fun aStateRequestStillOutAtTheLimitIsGivenUpAndTheNewConnectionsGoesAtOnce() {
        assertEquals("a state request answers in moments: two seconds is plenty", 2_000L, VoiceStateSender.SETTLE_MS)
        val posts = mutableListOf<Pair<Pair<Boolean, Boolean>, CompletableDeferred<VoiceRefusal?>>>()
        val heard = mutableListOf<Pair<Int, VoiceRefusal?>>()
        val sender = VoiceStateSender(
            CoroutineScope(Dispatchers.Unconfined),
            post = { m, d -> CompletableDeferred<VoiceRefusal?>().also { posts += (m to d) to it }.await() },
            done = { on, r -> heard += on to r },
        )
        sender.send(1, muted = true, deafened = false)
        runBlocking { sender.settle(limitMs = 1) }
        // The new connection's state does not queue behind the request given up.
        sender.send(2, muted = false, deafened = false)
        assertEquals(2, posts.size)
        assertEquals(false to false, posts[1].first)
        posts[0].second.complete(null)
        posts[1].second.complete(null)
        assertEquals("only the new connection's is heard", listOf(2 to null), heard)
    }

    @Test
    fun theSameStateSentAgainWhileARequestIsOutGoesAgainAfterIt() {
        val posts = mutableListOf<Pair<Pair<Boolean, Boolean>, CompletableDeferred<VoiceRefusal?>>>()
        val heard = mutableListOf<Pair<Int, VoiceRefusal?>>()
        val sender = VoiceStateSender(
            CoroutineScope(Dispatchers.Unconfined),
            post = { m, d -> CompletableDeferred<VoiceRefusal?>().also { posts += (m to d) to it }.await() },
            done = { on, r -> heard += on to r },
        )
        sender.send(1, muted = false, deafened = false)
        sender.send(1, muted = false, deafened = false)
        posts[0].second.complete(null)
        assertEquals("a tap asks again", 2, posts.size)
        assertTrue(heard.isEmpty())
        posts[1].second.complete(null)
        assertEquals(listOf(1 to null), heard)
    }

    @Test
    fun aRefusalClassifiedForRetrying() {
        assertEquals(VoiceRetry.Wait, voiceRefusalOf(null, null, 0, "Matty").retry)
        assertEquals("Matty is not answering. Try again in a moment.", voiceRefusalOf(null, null, 0, "Matty").sentence)
        assertEquals(VoiceRefusal(VoiceRetry.Wait, "Talk is off.", 5_000, serverSaid = true), voiceRefusalOf(503, "Talk is off.", 5_000, "Matty"))
        assertEquals(VoiceRefusal(VoiceRetry.Wait, "Too many tries.", 0, serverSaid = true), voiceRefusalOf(429, "Too many tries.", 0, "Matty"))
        assertFalse("the app's own sentence is not the server's", voiceRefusalOf(503, null, 0, "Matty").serverSaid)
        assertFalse(voiceRefusalOf(502, "Bad gateway", 0, "Matty").serverSaid)
        assertEquals(VoiceRetry.Wait, voiceRefusalOf(502, null, 0, "Matty").retry)
        for (status in listOf(400, 401, 403, 409)) assertEquals(VoiceRetry.Stop, voiceRefusalOf(status, "No.", 0, "Matty").retry)
        assertEquals(VoiceRetry.Stop, voiceRefusalOf(404, "No.", 0, "Matty", code = "not_found").retry)
        assertEquals("Couldn't join voice (404).", voiceRefusalOf(404, null, 0, "Matty", code = "not_found").sentence)
    }

    @Test
    fun theJoiningSoundPlaysOnTheFirstConnectionOnlyNeverOnAReconnect() {
        val (core, port) = connected()
        assertEquals(listOf(VoiceSound.Joined), port.sounds)
        core.link(port.lastAttempt, VoiceLink.Failed)
        assertEquals(VoiceStatus.Reconnecting, core.status.value)
        port.advance(60_000)
        core.answered(port.lastAttempt, joined)
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertEquals("a reconnect is silent", listOf(VoiceSound.Joined), port.sounds)
    }

    @Test
    fun yourOwnMoveToAnotherChannelPlaysTheJoiningSoundAndTheServersMoveDoesNot() {
        val (core, port) = connected()
        port.sounds.clear()
        core.move(2)
        core.moved(port.lastAttempt, 2)
        assertEquals(listOf(VoiceSound.Joined), port.sounds)
        // A move answered with the channel it was already in: nothing.
        core.move(3)
        core.moved(port.lastAttempt, 2)
        assertEquals(listOf(VoiceSound.Joined), port.sounds)
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 4, muted = false, suppressed = false))
        assertEquals("moved by the server: no sound", listOf(VoiceSound.Joined), port.sounds)
    }

    @Test
    fun yourOwnMoveSoundsWhenTheServersSelfLandsBeforeItsAnswer() {
        val (core, port) = connected()
        port.sounds.clear()
        // The data channel's self comes before the move's answer, as on a phone.
        core.move(2)
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 2, muted = false, suppressed = false))
        assertEquals("self alone makes no sound", emptyList<VoiceSound>(), port.sounds)
        core.moved(port.lastAttempt, 2)
        assertEquals(listOf(VoiceSound.Joined), port.sounds)

        // A refused move forgets where it was asked from.
        core.move(3)
        core.moveRefused(port.lastAttempt, "That channel is full.")
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 3, muted = false, suppressed = false))
        assertEquals("moved by the server: no sound", listOf(VoiceSound.Joined), port.sounds)
        core.move(2)
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 2, muted = false, suppressed = false))
        core.moved(port.lastAttempt, 2)
        assertEquals(listOf(VoiceSound.Joined, VoiceSound.Joined), port.sounds)

        // A move that a reconnect cut short is forgotten too: the join carries it, silently.
        core.move(4)
        core.link(port.lastAttempt, VoiceLink.Failed)
        port.advance(60_000)
        core.answered(port.lastAttempt, joined.copy(channel = 4))
        core.link(port.lastAttempt, VoiceLink.Connected)
        assertEquals(VoiceStatus.Connected, core.status.value)
        assertEquals(listOf(VoiceSound.Joined, VoiceSound.Joined), port.sounds)
        core.move(2)
        core.message(port.lastAttempt, VoiceMessage.Self(channel = 2, muted = false, suppressed = false))
        core.moved(port.lastAttempt, 2)
        assertEquals(listOf(VoiceSound.Joined, VoiceSound.Joined, VoiceSound.Joined), port.sounds)
    }

    @Test
    fun theLeavingSoundPlaysWhenYouLeaveOrVoiceEndsButNotOnAFailureToConnect() {
        val (core, port) = connected()
        core.leave()
        assertEquals(listOf(VoiceSound.Joined, VoiceSound.Left), port.sounds)

        // Ended by the server after it was up.
        val (core2, port2) = connected()
        core2.message(port2.lastAttempt, VoiceMessage.End("kicked", "You were kicked by an admin."))
        assertEquals(listOf(VoiceSound.Joined, VoiceSound.Left), port2.sounds)

        // Refused before the first connection: no sound at all.
        val port3 = FakePort()
        val core3 = VoiceCore(port3)
        core3.micChecked(true)
        core3.join(1, muted = false, userId = "u-dave")
        core3.refused(port3.lastAttempt, VoiceRefusal(VoiceRetry.Stop, "No."))
        assertTrue(core3.status.value is VoiceStatus.Failed)
        assertEquals(listOf("begin", "connect", "end"), port3.calls)
        assertTrue(port3.sounds.isEmpty())

        // Left while still joining the first time: never in, so no leaving sound.
        val port4 = FakePort()
        val core4 = VoiceCore(port4)
        core4.join(1, muted = true, userId = "u-dave")
        core4.leave()
        assertTrue(port4.sounds.isEmpty())

        // Ended for good while trying again after being in: that is voice ending for you.
        val (core5, port5) = connected()
        core5.link(port5.lastAttempt, VoiceLink.Failed)
        port5.advance(60_000)
        core5.refused(port5.lastAttempt, VoiceRefusal(VoiceRetry.Stop, "No."))
        assertEquals(listOf(VoiceSound.Joined, VoiceSound.Left), port5.sounds)
    }
}
