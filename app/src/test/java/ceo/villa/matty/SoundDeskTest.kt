package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

/** The soundboard as it is held while its sheet is open, and a sound from where it comes from to the board. */
class SoundDeskTest {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private var clock = 1_790_000_000_000L
    /** How far the server's clock is ahead of this phone's. */
    private var ahead = 0L

    @After fun over() = scope.cancel()

    private fun refused(code: String, words: String = "No: $code.", wait: Long = 0, status: Int = 409) = VillaNetException(code, words, status, words, wait)

    private val bell = VnSound("1", "Doorbell", ms = 260, owner = "Me", mine = true)
    private val horn = VnSound("2", "Horn", ms = 2_000, owner = "Ana")
    private fun boardOf(v: String = "a", why: String = "", sounds: List<VnSound>? = listOf(bell, horn)) = VnSoundBoard(
        voice = VnSoundVoice(`in` = why != "not_in_voice", channel = "Lounge", can = why.isEmpty(), why = why), bot = VnSoundBot(true), v = v,
        sounds = sounds, limits = if (sounds == null) null else VnSoundLimits(total = 120, left = 15),
    )

    private inner class Port : SoundPort {
        val asked = mutableListOf<String>()
        val notices = mutableListOf<String>()
        var onBoard: suspend () -> VnSoundBoard = { boardOf() }
        var onPlay: suspend () -> VnSoundPlay = { VnSoundPlay(clock, clock + 2_000, clock + 12_000, "Lounge") }
        var onChange: suspend () -> Unit = {}
        override fun now() = clock
        override fun serverNow() = clock + ahead
        override suspend fun board(): VnSoundBoard { asked += "board"; return onBoard() }
        override suspend fun play(id: String): VnSoundPlay { asked += "play $id"; return onPlay() }
        override suspend fun rename(id: String, name: String) { asked += "rename $id $name"; onChange() }
        override suspend fun setEmoji(id: String, emoji: VnSoundEmoji) { asked += "emoji $id ${emoji.kind}:${emoji.name}"; onChange() }
        override suspend fun remove(id: String) { asked += "remove $id"; onChange() }
        override suspend fun removeAll(): Int { asked += "remove all"; onChange(); return 1 }
        override fun words(failure: String, e: Throwable) = sentenceOf(e) ?: failure
        override fun notice(text: String) { notices += text }
        fun boards() = asked.count { it == "board" }
    }

    private val port = Port()
    private val desk = SoundDesk(scope, port)
    private val s get() = desk.shown.value
    private fun phase() = s.phaseAt(clock)

    @Test
    fun nothingIsAskedUntilTheSheetOpens() {
        desk.snapshotShown("a", "3|false|false")
        desk.snapshotShown("b", "3|true|false")
        desk.heard(SoundNews(0))
        desk.read()
        assertEquals(emptyList<String>(), port.asked)
        desk.opened()
        desk.opened()
        assertEquals("once, however often it is composed", listOf("board"), port.asked)
        assertEquals(listOf("Doorbell", "Horn"), s.sounds.map { it.name })
        assertFalse(s.loading)
        desk.closed()
        desk.snapshotShown("c", "3|true|false")
        assertEquals(1, port.boards())
    }

    @Test
    fun itFollowsTheSnapshotAndTheReadersPlaceInVoice() {
        desk.snapshotShown("a", "3|false|false")
        desk.opened()
        desk.snapshotShown("a", "3|false|false")
        assertEquals("nothing new", 1, port.boards())
        port.onBoard = { boardOf("b") }
        desk.snapshotShown("b", "3|false|false")
        assertEquals("another list", 2, port.boards())
        port.onBoard = { boardOf("b", why = "muted") }
        desk.snapshotShown("b", "3|true|false")
        assertEquals("the reader was muted", 3, port.boards())
        assertEquals(BoardPhase.Off("muted"), phase())
        // The answer to a change of one's own is the list the snapshot then names.
        port.onBoard = { boardOf("c") }
        desk.read()
        desk.snapshotShown("c", "3|true|false")
        assertEquals(4, port.boards())
    }

    @Test
    fun theListStaysWhenVoiceIsLeft() {
        desk.snapshotShown("a", "3|false|false")
        desk.opened()
        port.onBoard = { boardOf(why = "not_in_voice", sounds = null) }
        desk.snapshotShown("a", "")
        assertEquals(BoardPhase.Off("not_in_voice"), phase())
        assertEquals("shown still, greyed", 2, s.sounds.size)
    }

    @Test
    fun aBoardSwitchedOffIsNotShownAnyLonger() {
        desk.snapshotShown("a", "x")
        desk.opened()
        port.onBoard = { throw refused("off", "The soundboard has been switched off.", status = 404) }
        desk.snapshotShown(null, "x")
        assertNull(s.board)
        assertEquals(0, s.sounds.size)
        assertEquals("The soundboard has been switched off.", s.trouble)
        port.onBoard = { boardOf() }
        desk.read()
        assertNull(s.trouble)
        assertEquals(2, s.sounds.size)
    }

    @Test
    fun aFailedReadKeepsWhatIsThere() {
        desk.opened()
        port.onBoard = { throw IOException("no route") }
        desk.read()
        assertEquals("Couldn't load the soundboard", s.trouble)
        assertEquals(2, s.sounds.size)
        assertFalse(s.loading)
    }

    @Test
    fun whatChangesDuringAReadIsReadOnceMore() {
        val first = CompletableDeferred<VnSoundBoard>()
        port.onBoard = { first.await() }
        desk.snapshotShown("a", "x")
        desk.opened()
        assertTrue(s.loading)
        desk.snapshotShown("b", "x")
        desk.snapshotShown("c", "x")
        assertEquals("one at a time", 1, port.boards())
        port.onBoard = { boardOf("c") }
        first.complete(boardOf("a"))
        assertEquals("and once for both", 2, port.boards())
        assertEquals("c", s.board?.v)
        assertFalse(s.loading)
    }

    @Test
    fun aPressPlaysOnceThenWaits() {
        desk.opened()
        val answer = CompletableDeferred<VnSoundPlay>()
        port.onPlay = { answer.await() }
        desk.play("2")
        desk.play("2")
        desk.play("1")
        assertEquals("one press is out", listOf("board", "play 2"), port.asked)
        assertEquals("2", s.pressed)
        answer.complete(VnSoundPlay(clock, clock + 2_000, clock + 12_000))
        assertNull(s.pressed)
        assertEquals(BoardPhase.Playing("2", 0f), phase())
        desk.play("1")
        clock += 3_000
        desk.play("1")
        assertEquals("not while it plays, nor while the wait lasts", 2, port.asked.size)
        clock += 9_000
        port.onPlay = { VnSoundPlay(clock, clock + 200, clock + 10_200) }
        desk.play("1")
        assertEquals("play 1", port.asked.last())
    }

    @Test
    fun aRefusedPressSaysWhyAndTheBoardIsReadAgain() {
        desk.opened()
        port.onPlay = { throw refused("cooldown", "Wait a moment before your next sound.", wait = 4_200, status = 429) }
        port.onBoard = { boardOf().copy(cooldownUntil = clock + 4_200) }
        desk.play("1")
        assertEquals("Ready again in 5 seconds.", s.said)
        assertEquals(BoardPhase.Cooldown("", 0.42f, 5), phase())
        assertEquals(2, port.boards())
        clock += 5_000
        port.onBoard = { boardOf().copy(busyUntil = clock + 1_000) }
        port.onPlay = { throw refused("busy", "Another sound is playing. Try again in a moment.", wait = 1_000) }
        desk.play("1")
        assertEquals("the server's own sentence", "Another sound is playing. Try again in a moment.", s.said)
        assertEquals(BoardPhase.Busy(1f), phase())
        clock += 1_000
        port.onBoard = { boardOf() }
        port.onPlay = { throw refused("moved", "You moved.") }
        desk.play("1")
        assertEquals("You moved.", s.said)
        assertNull(s.pressed)
    }

    @Test
    fun aRefusedPressWaitsTenMinutesAtMost() {
        desk.opened()
        port.onBoard = { awaitCancellation() }
        port.onPlay = { throw refused("cooldown", wait = Long.MAX_VALUE, status = 429) }
        desk.play("1")
        assertEquals("Ready again in 600 seconds.", s.said)
        assertEquals(600, (phase() as BoardPhase.Cooldown).seconds)
        clock += 600_000
        port.onPlay = { throw refused("busy", wait = Long.MAX_VALUE) }
        desk.play("1")
        assertEquals(BoardPhase.Busy(1f), phase())
        clock += 600_000
        assertEquals(BoardPhase.Ready, phase())
    }

    @Test
    fun somebodyElsesSoundIsHeardOf() {
        desk.opened()
        desk.heard(SoundNews(clock + 3_000))
        assertEquals(BoardPhase.Busy(1f), phase())
        desk.play("1")
        assertEquals("nothing goes out while it plays", listOf("board"), port.asked)
        clock += 1_000
        desk.heard(SoundNews(0))
        assertEquals("cut short: free at once, and the board is asked", BoardPhase.Ready, phase())
        assertEquals(2, port.boards())
        // Read while one was playing, the board says until when; its end is told of with the moment of quiet after it.
        port.onBoard = { boardOf().copy(busyUntil = clock + 6_000) }
        desk.read()
        assertTrue(phase() is BoardPhase.Busy)
        clock += 1_000
        desk.heard(SoundNews(clock + 250))
        clock += 300
        assertEquals("over sooner than the board had said", BoardPhase.Ready, phase())
    }

    /** A clock hours from the server's, with a server that says what time it has and with one that doesn't. */
    @Test
    fun aWaitOfASecondIsASecondWhateverTheClocksSay() {
        for (tells in listOf(true, false)) for (off in listOf(0L, 7_200_000L, -7_200_000L)) {
            ahead = off
            fun theirs() = clock + ahead
            fun told() = if (tells) theirs() else 0L
            port.onBoard = { boardOf().copy(now = told()) }
            port.onPlay = { VnSoundPlay(theirs(), theirs() + 2_000, theirs() + 3_000, now = told()) }
            desk.clear()
            desk.opened()
            desk.play("2")
            assertEquals("$tells $off", BoardPhase.Playing("2", 0f), phase())
            clock += 2_000
            // Its end, told with the quiet after it.
            desk.heard(SoundNews(theirs() + 250, told()))
            assertEquals("$tells $off", BoardPhase.Cooldown("2", 1f, 1), phase())
            clock += 999
            assertTrue("$tells $off", phase() is BoardPhase.Cooldown)
            clock += 1
            assertEquals("$tells $off", BoardPhase.Ready, phase())
            desk.heard(SoundNews(theirs() + 4_000, told()))
            assertEquals("$tells $off", BoardPhase.Busy(1f), phase())
            clock += 1
            port.onBoard = { boardOf().copy(cooldownUntil = theirs() + 5_000, busyUntil = theirs() + 3_000, now = told()) }
            desk.read()
            assertEquals("$tells $off: after a sound from another device", BoardPhase.Cooldown("", 0.5f, 5), phase())
        }
    }

    @Test
    fun theReadersOwnSoundStoppedEarlyIsOverAtOnce() {
        desk.opened()
        desk.play("2")
        desk.heard(SoundNews(clock + 2_250, clock))
        clock += 800
        port.onBoard = { boardOf().copy(cooldownUntil = clock + 10_000, now = clock) }
        desk.heard(SoundNews(clock + 250, clock))
        assertEquals(BoardPhase.Cooldown("2", 1f, 10), phase())
        assertEquals("what the wait is now is the server's to say", 2, port.boards())
    }

    /** The plugin tells the reader their own wait with the event, so nothing has to be asked for. */
    @Test
    fun aSoundFromAnotherDeviceIsAWaitHereToo() {
        port.onBoard = { boardOf().copy(now = clock, limits = VnSoundLimits(total = 120, left = 15, cooldownMs = 1_000)) }
        desk.opened()
        desk.heard(SoundNews(clock + 2_250, clock, wait = clock + 3_000))
        assertEquals("it plays, and their wait is after it", BoardPhase.Cooldown("", 1f, 3), phase())
        clock += 1_000
        // Stopped after a second of it: they moved to another channel.
        desk.heard(SoundNews(clock + 250, clock, wait = clock + 1_000))
        assertEquals(BoardPhase.Cooldown("", 1f, 1), phase())
        clock += 1_000
        assertEquals(BoardPhase.Ready, phase())
        desk.heard(SoundNews(clock + 2_250, clock, wait = 0))
        assertEquals("somebody else's", BoardPhase.Busy(1f), phase())
        assertEquals(1, port.boards())
    }

    @Test
    fun theTilesStayAsTheyAreUntilAPressIsAnswered() {
        desk.opened()
        val answer = CompletableDeferred<VnSoundPlay>()
        port.onPlay = { answer.await() }
        desk.play("2")
        desk.heard(SoundNews(clock + 2_250, clock, wait = clock + 3_000))
        assertEquals("not that something else plays", BoardPhase.Ready, phase())
        answer.complete(VnSoundPlay(clock, clock + 2_000, clock + 3_000, now = clock))
        assertEquals(BoardPhase.Playing("2", 0f), phase())
    }

    /** Up to 4.12.0 only the start of a sound tells the server's clock: until then Mattermost's answers have to do. */
    @Test
    fun aSoundHeardOfBeforeTheFirstBoardIsHereIsKept() {
        for (low in listOf(0L, 900L, 1_250L)) {
            desk.clear()
            ahead = -low
            val first = CompletableDeferred<VnSoundBoard>()
            port.onBoard = { first.await() }
            desk.opened()
            clock += 100
            desk.heard(SoundNews(clock + 6_250))
            clock += 50
            ahead = -low + 300 // Another of Mattermost's answers came meanwhile.
            first.complete(boardOf())
            assertTrue("$low", phase() is BoardPhase.Busy)
        }
    }

    @Test
    fun whatASoundToldOfTheClockIsNotLostToAWorseWord() {
        port.onBoard = { boardOf().copy(cooldownUntil = clock + 2_900, busyUntil = clock + 2_150) }
        port.onPlay = { VnSoundPlay(clock, clock + 2_000, clock + 3_000) }
        ahead = -1_250
        desk.opened()
        clock += 5_000
        desk.play("2")
        clock += 100
        desk.read()
        assertEquals(BoardPhase.Playing("2", 0.05f), phase())
        clock += 2_900
        assertEquals(BoardPhase.Ready, phase())
    }

    @Test
    fun aBarGoesOnWhereItWas() {
        desk.opened()
        desk.heard(SoundNews(clock + 4_000, clock))
        clock += 1_000
        port.onBoard = { boardOf().copy(busyUntil = clock + 3_000, now = clock) }
        desk.read()
        assertEquals("the board was read again meanwhile", BoardPhase.Busy(0.75f), phase())
        desk.clear()
        desk.opened()
        assertEquals("already playing as the sheet opened", BoardPhase.Busy(1f), phase())
        clock += 1_500
        assertEquals("and it runs out all the same", BoardPhase.Busy(0.5f), phase())
    }

    /** The answers and the events come by two ways, and either can be held up. */
    @Test
    fun aWordHeldUpOnItsWayChangesNothing() {
        ahead = 7_200_000L
        fun theirs() = clock + ahead
        var wait = 0L
        port.onBoard = { boardOf().copy(now = theirs(), cooldownUntil = wait) }
        desk.opened()
        // The end of somebody's sound, told 900 ms ago and here only after the reader's own has begun.
        val end = SoundNews(theirs() + 250, theirs())
        clock += 900
        port.onPlay = { VnSoundPlay(theirs(), theirs() + 2_000, theirs() + 3_000, now = theirs()).also { wait = it.cooldownUntil } }
        desk.play("2")
        val began = SoundNews(theirs() + 2_250, theirs())
        clock += 100
        desk.heard(end)
        desk.heard(began)
        assertEquals("not cut short by the one before it", BoardPhase.Playing("2", 0.05f), phase())
        // A slow answer about the board doesn't make the wait longer than it is.
        clock += 1_900
        assertEquals(BoardPhase.Cooldown("2", 1f, 1), phase())
        val said = theirs()
        port.onBoard = { clock += 400; boardOf().copy(now = said, cooldownUntil = wait) }
        desk.read()
        assertEquals(BoardPhase.Cooldown("2", 0.6f, 1), phase())
        clock += 600
        assertEquals(BoardPhase.Ready, phase())
    }

    @Test
    fun aSoundStoppedBeforeItsOwnAnswerIsHereIsOver() {
        val answer = CompletableDeferred<VnSoundPlay>()
        var board = boardOf().copy(now = clock)
        port.onBoard = { board }
        desk.opened()
        port.onPlay = { answer.await() }
        val began = clock + 20
        desk.play("2")
        clock += 300
        // The reader was muted at once: the server stopped the sound, and this got here first.
        board = boardOf().copy(now = clock, cooldownUntil = clock + 1_000)
        desk.heard(SoundNews(clock + 250, clock))
        clock += 50
        answer.complete(VnSoundPlay(began, began + 2_000, began + 3_000, now = began))
        assertEquals(BoardPhase.Cooldown("2", 0.95f, 1), phase())
        clock += 950
        assertEquals(BoardPhase.Ready, phase())
    }

    @Test
    fun aServerWhoseClockIsSetBackIsBelievedAgain() {
        port.onBoard = { boardOf().copy(now = clock + ahead, busyUntil = clock + ahead + 5_000) }
        desk.opened()
        assertTrue(phase() is BoardPhase.Busy)
        ahead = -3_600_000L
        port.onBoard = { boardOf().copy(now = clock + ahead) }
        desk.read()
        assertEquals("what it told before is no word of a later time", BoardPhase.Ready, phase())
        desk.heard(SoundNews(clock + ahead + 2_000, clock + ahead))
        assertEquals(BoardPhase.Busy(1f), phase())
    }

    @Test
    fun theReaderChangesTheirOwn() {
        desk.opened()
        port.onBoard = { boardOf("b", sounds = listOf(bell.copy(name = "Ding"), horn)) }
        assertNull(runBlocking { desk.rename("1", "Ding") })
        assertEquals("Ding", s.sounds[0].name)
        port.onChange = { throw refused("bad_name", "Give it a name of 16 characters at most, on one line.", status = 400) }
        assertEquals("Give it a name of 16 characters at most, on one line.", runBlocking { desk.rename("1", "x") })
        port.onChange = { throw refused("bad_emoji", "That emoji isn't available here any more. Pick another.", status = 400) }
        desk.setEmoji("1", VnSoundEmoji("custom", "gone"))
        assertEquals("That emoji isn't available here any more. Pick another.", s.said)
        assertEquals(emptySet<String>(), s.busy)
    }

    @Test
    fun aDeletedSoundIsGoneAndSoIsOneThatWentBefore() {
        desk.opened()
        port.onBoard = { awaitCancellation() }
        desk.remove("1")
        assertEquals(listOf("2"), s.sounds.map { it.id })
        assertEquals("there is room for another", 16, s.board?.limits?.left)
        port.onChange = { throw refused("gone", "That sound has been deleted.", status = 410) }
        desk.remove("2")
        assertEquals(0, s.sounds.size)
        assertNull(s.said)
    }

    @Test
    fun allOfTheReadersSoundsGoAtOnce() {
        var told = 0
        desk.removeAll { told++ }
        assertEquals("from the reader's own page, with the sheet closed", listOf("Deleted your sound."), port.notices)
        assertEquals(1, told)
        desk.opened()
        port.onBoard = { boardOf("b", sounds = listOf(horn)) }
        desk.removeAll { told++ }
        assertEquals("in the sheet, which covers the notices", "Deleted your sound.", s.said)
        assertEquals(listOf(horn), s.sounds)
        port.onChange = { throw IOException() }
        desk.removeAll { told++ }
        assertEquals("Couldn't delete your sounds", s.said)
        assertEquals("told only when they are gone", 2, told)
    }

    /** Until the board is read again, or when it can't be: with room on it, or it would say that the server can't read its sounds. */
    @Test
    fun aBoardEmptiedByTheReaderHasRoomAgain() {
        port.onBoard = { boardOf(sounds = List(16) { VnSound("$it", "Mine", mine = true) }).let { b -> b.copy(limits = b.limits?.copy(left = 0)) } }
        desk.opened()
        assertEquals("You have 16 sounds, the most. Delete one to add another.", addTrouble(s.board, "Matty"))
        port.onBoard = { throw IOException() }
        desk.removeAll()
        assertEquals(emptyList<VnSound>(), s.sounds)
        assertFalse(unreadable(s.board!!))
        assertNull(addTrouble(s.board, "Matty"))
    }

    @Test
    fun nothingOfAServerIsKeptOnceItIsLeft() {
        desk.opened()
        val late = CompletableDeferred<VnSoundBoard>()
        port.onBoard = { late.await() }
        desk.read()
        desk.clear()
        late.complete(boardOf("late"))
        assertEquals(BoardShown(), s)
        assertFalse(desk.open)
    }

    // ---- making one ----

    private class Pcm(override val samples: Long) : SoundPcm {
        var closed = false
        override fun read(from: Long, count: Int) = ShortArray(count)
        override fun close() { closed = true }
    }

    private inner class Bench : SoundBench {
        val pcm = Pcm(20L * SOUND_RATE)
        val asked = mutableListOf<String>()
        val notices = mutableListOf<String>()
        var able = true
        var onOpen: suspend ((Float) -> Unit) -> SoundSource = { SoundSource(pcm, FloatArray(400) { if (it >= 100) 1f else 0f }) }
        var onRecord: suspend (() -> Boolean) -> SoundSource = { SoundSource(pcm, FloatArray(400)) }
        var onSection: suspend () -> ByteArray = { byteArrayOf(1) }
        var onAdd: suspend () -> Unit = {}
        var known = setOf("1")
        var listed = setOf("1")
        override suspend fun canMake() = able
        override suspend fun open(from: SoundFrom, progress: (Float) -> Unit): SoundSource { asked += "open ${from.label}"; return onOpen(progress) }
        override suspend fun record(most: Long, enough: () -> Boolean, going: (Long, Float) -> Unit): SoundSource { asked += "record $most"; going(100, 0.5f); return onRecord(enough) }
        override suspend fun evened(source: SoundSource, trim: SoundTrim): FloatArray { asked += "even ${trim.inMs}-${trim.outMs}"; return FloatArray(1) }
        override suspend fun section(samples: FloatArray, maxMs: Long): ByteArray { asked += "encode $maxMs"; return onSection() }
        override suspend fun add(name: String, emoji: VnSoundEmoji, section: ByteArray) { asked += "add $name ${emoji.name}"; onAdd() }
        override fun ownKnown() = known
        override suspend fun ownCalled(name: String): Set<String> { asked += "called $name"; return listed }
        override fun words(failure: String, e: Throwable) = sentenceOf(e) ?: failure
        override fun notice(text: String) { notices += text }
        override fun added() { asked += "added" }
    }

    private val bench = Bench()
    private val maker = SoundMaker(scope, bench)
    private val d get() = maker.draft.value!!
    private val file = SoundFrom.Picked("content://x", "air_horn.mp3")

    @Test
    fun aFileBecomesASound() {
        maker.open(6_000, 16)
        assertEquals(true, d.canMake)
        maker.read(file)
        assertEquals(MakingStep.Shape, d.step)
        assertEquals("air horn", d.name)
        assertEquals("from its first loud moment", 4_950L to 10_950L, d.trim!!.inMs to d.trim!!.outMs)
        maker.start(6_000)
        maker.named("Airhorn\n")
        maker.withEmoji(VnSoundEmoji("custom", "horn"))
        assertTrue(d.ready)
        maker.add()
        assertEquals(listOf("open air_horn.mp3", "even 6000-10950", "encode 6000", "add Airhorn horn", "added"), bench.asked)
        assertEquals(listOf("Added “Airhorn”."), bench.notices)
        assertNull("the screen closes", maker.draft.value)
        assertTrue("and the decoded sound goes", bench.pcm.closed)
    }

    @Test
    fun aPhoneThatCannotMakeSoundsSaysSoAtOnce() {
        bench.able = false
        maker.open(6_000, 16)
        assertEquals(false, d.canMake)
    }

    @Test
    fun whatThePhoneMadeWrongIsSaidAndNothingIsSent() {
        maker.open(6_000, 16)
        maker.read(file)
        bench.onSection = { throw SoundUnmakeable(WRONG_ENCODER_WORDS) }
        maker.add()
        assertEquals(WRONG_ENCODER_WORDS, d.trouble)
        assertFalse(d.busy)
        assertFalse(bench.asked.any { it.startsWith("add") })
        assertFalse("it can be tried again", bench.pcm.closed)
    }

    @Test
    fun aFileThatCannotBeReadLeadsBackToTheChoice() {
        maker.open(6_000, 16)
        bench.onOpen = { throw SoundUnmakeable(NO_SOUND_WORDS) }
        maker.read(file)
        assertEquals(MakingStep.Choose to NO_SOUND_WORDS, d.step to d.trouble)
        maker.toClips()
        assertNull(d.trouble)
        maker.read(SoundFrom.OfClip("c", "Goal"))
        assertEquals("and a clip to the clips", MakingStep.Clips, d.step)
        bench.onOpen = { SoundSource(bench.pcm, FloatArray(400)) }
        maker.read(SoundFrom.OfClip("c", "Goal"))
        assertEquals("Goal", d.name)
    }

    @Test
    fun closingStopsTheReadingAndDropsWhatComesOfIt() {
        maker.open(6_000, 16)
        var stopped = false
        bench.onOpen = { progress -> progress(0.4f); try { awaitCancellation() } finally { stopped = true } }
        maker.read(file)
        assertEquals(MakingStep.Open to 0.4f, d.step to d.progress)
        assertTrue(maker.back())
        assertTrue(stopped)
        assertEquals(MakingStep.Choose, d.step)
        assertFalse("nothing further back", maker.back())
        bench.onOpen = { SoundSource(bench.pcm, FloatArray(400)) }
        maker.read(file)
        maker.close()
        assertNull(maker.draft.value)
        assertTrue(bench.pcm.closed)
    }

    @Test
    fun backCallsOffTheMakingButNotTheSending() {
        maker.open(6_000, 16)
        maker.read(file)
        bench.onSection = { awaitCancellation() }
        maker.add()
        assertTrue(d.making)
        maker.start(5_000)
        maker.named("Other")
        assertEquals("nothing changes under it", "air horn" to 4_950L, d.name to d.trim!!.inMs)
        assertTrue(maker.back())
        assertFalse(d.making)
        assertEquals("the sound is still there", MakingStep.Shape, d.step)
        bench.onSection = { byteArrayOf(1) }
        val sent = CompletableDeferred<Unit>()
        bench.onAdd = { sent.await() }
        maker.add()
        maker.add()
        assertTrue(d.sending)
        assertTrue(maker.back())
        assertTrue(d.sending)
        maker.close()
        sent.complete(Unit)
        assertEquals("said once it is there", listOf("Added “air horn”."), bench.notices)
        assertEquals("sent once", 1, bench.asked.count { it.startsWith("add ") })
    }

    @Test
    fun aRefusalIsSaidWhereTheReaderIs() {
        maker.open(6_000, 16)
        maker.read(file)
        bench.onAdd = { throw refused("full", "The board is full. Ask an admin to make room.") }
        maker.add()
        assertEquals("The board is full. Ask an admin to make room.", d.trouble)
        assertFalse(d.busy)
        assertEquals("a no is a no", 0, bench.asked.count { it.startsWith("called") })
        val sent = CompletableDeferred<Unit>()
        bench.onAdd = { sent.await(); throw refused("yours_full", "You have 16 sounds, the most. Delete one to add another.") }
        maker.add()
        maker.close()
        sent.complete(Unit)
        assertEquals(listOf("You have 16 sounds, the most. Delete one to add another."), bench.notices)
    }

    @Test
    fun anAnswerThatGotLostIsLookedForNotAskedForAgain() {
        maker.open(6_000, 16)
        maker.read(file)
        bench.onAdd = { throw IOException("timeout") }
        bench.listed = setOf("1", "7")
        maker.add()
        assertEquals("it is there", listOf("Added “air horn”."), bench.notices)
        assertNull(maker.draft.value)
        maker.open(6_000, 16)
        maker.read(file)
        bench.listed = setOf("1")
        maker.add()
        assertEquals("it isn't", "Couldn't add the sound", d.trouble)
        assertTrue(answerLost(VillaNetException("", "502", 502)))
        assertFalse(answerLost(refused("full")))
        assertFalse(answerLost(SoundUnmakeable("x")))
    }

    @Test
    fun aRecordingIsKeptWhenItIsLongEnough() {
        maker.open(3_000, 16)
        maker.record()
        assertEquals("not before the step for it", emptyList<String>(), bench.asked)
        maker.toRecord()
        val done = CompletableDeferred<Unit>()
        bench.onRecord = { done.await(); assertTrue(it()); SoundSource(Pcm(100L * SOUND_RATE / 1000), FloatArray(2)) }
        maker.record()
        maker.record()
        assertEquals(listOf("record 3000"), bench.asked)
        assertTrue(d.recording)
        assertEquals(100, d.recordedMs)
        maker.stopRecording()
        done.complete(Unit)
        assertEquals("That was too short. Record a little longer.", d.trouble)
        assertEquals(MakingStep.Record, d.step)
        bench.onRecord = { SoundSource(Pcm(2L * SOUND_RATE), FloatArray(40)) }
        maker.record()
        assertEquals(MakingStep.Shape, d.step)
        assertEquals("", d.name)
        assertFalse("a name is needed", d.ready)
        assertEquals(3_000, d.trim!!.most)
    }

    @Test
    fun nothingGoesOnOnceTheServerIsLeft() {
        maker.open(6_000, 16)
        maker.read(file)
        val sent = CompletableDeferred<Unit>()
        bench.onAdd = { sent.await() }
        maker.add()
        maker.clear()
        sent.complete(Unit)
        assertEquals(emptyList<String>(), bench.notices)
        assertNull(maker.draft.value)
    }

    @Test
    fun aRecordingsPartsAreCutFromIt() {
        val pcm = HeldPcm(ShortArray(1_000) { it.toShort() })
        assertArrayEquals(shortArrayOf(998, 999), pcm.read(998, 50))
        assertEquals(0, pcm.read(2_000, 5).size)
        val source = SoundSource(HeldPcm(ShortArray(SOUND_RATE)), FloatArray(20))
        assertEquals(1_000, source.durationMs)
        assertEquals(SOUND_RATE / 4, cutOf(source, SoundTrim(500, 750, 1_000)).size)
        val file = File.createTempFile("sound", ".pcm").apply { writeBytes(byteArrayOf(1, 0, -1, -1, 2, 1)) }
        val kept = FilePcm(file)
        assertEquals(3, kept.samples)
        assertArrayEquals(shortArrayOf(-1, 258), kept.read(1, 9))
        kept.close()
        assertFalse("the file goes with it", file.exists())
    }

    @Test
    fun aCopyStopsWhenItIsCalledOff() {
        val file = File.createTempFile("copy", ".tmp")
        try {
            val seen = mutableListOf<Float>()
            copied(ByteArrayInputStream(ByteArray(100_000)), file, 100_000, {}) { seen += it }
            assertEquals(100_000, file.length())
            assertEquals(1f, seen.last(), 0f)
            assertNotNull(runCatching { copied(ByteArrayInputStream(ByteArray(10)), file, 600L * 1024 * 1024, {}) {} }.exceptionOrNull() as? SoundUnmakeable)
            assertTrue(runCatching { copied(ByteArrayInputStream(ByteArray(10)), file, 10, { throw java.util.concurrent.CancellationException() }) {} }.isFailure)
        } finally {
            file.delete()
        }
    }

    @Test
    fun whatAStoppedMattyLeftBehindIsDeletedAndWhatIsNewIsNot() {
        val cache = java.nio.file.Files.createTempDirectory("cache").toFile()
        try {
            val dir = soundDir(cache)
            dropLeftSounds(dir, 1_000)
            assertFalse("nothing to do where nothing was made", dir.exists())
            dir.mkdirs()
            val old = File(dir, "sound1.pcm").apply { writeBytes(ByteArray(4)); setLastModified(1_000_000) }
            val new = File(dir, "sound2.pcm").apply { writeBytes(ByteArray(4)); setLastModified(3_000_000) }
            dropLeftSounds(dir, 2_000_000)
            assertFalse(old.exists())
            assertTrue(new.exists())
        } finally {
            cache.deleteRecursively()
        }
    }
}
