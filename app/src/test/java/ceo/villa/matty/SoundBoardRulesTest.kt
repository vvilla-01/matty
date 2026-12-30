package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** What the soundboard shows and decides, by the same rules as the web panel. */
class SoundBoardRulesTest {
    private val now = 1_790_000_000_000L
    private val ready = VnSoundBoard(
        voice = VnSoundVoice(`in` = true, channel = "Lounge", can = true), bot = VnSoundBot(ok = true), v = "a",
        sounds = listOf(VnSound("1", "Doorbell", ms = 260, owner = "Dave", mine = true)), limits = VnSoundLimits(left = 15, total = 120),
    )
    private fun off(why: String) = ready.copy(voice = ready.voice.copy(can = false, why = why))
    private val mine = OwnPlay("1", now, now + 2_000, now + 12_000)
    private val nothing = Waits()
    /** The reader's own sound, as its answer told it. */
    private val pressed = toldPlay(nothing, mine, now)
    private fun BoardPhase.isAt(board: VnSoundBoard?, waits: Waits, at: Long, why: String = "") = assertEquals(why, this, boardPhase(board, waits, at))

    @Test
    fun theWaysTheBoardStandsComeInOrder() {
        BoardPhase.Ready.isAt(null, nothing, now, "not loaded")
        BoardPhase.Ready.isAt(ready, nothing, now)
        BoardPhase.Off("blocked").isAt(off("muted").copy(blocked = true), pressed, now, "an admin's word comes before voice's")
        BoardPhase.Off("muted").isAt(off("muted"), pressed, now, "muted halfway through")
        BoardPhase.Off("bot_cannot").isAt(ready.copy(bot = VnSoundBot()), nothing, now)
        BoardPhase.Off("not_in_voice").isAt(VnSoundBoard(), nothing, now, "a board that says no more than that")
        BoardPhase.Playing("1", 0.5f).isAt(ready, toldBusy(pressed, now + 2_250, now), now + 1_000)
        BoardPhase.Cooldown("1", 1f, 10).isAt(ready, pressed, now + 2_000)
        BoardPhase.Cooldown("1", 0.05f, 1).isAt(ready, pressed, now + 11_500)
        val another = toldBusy(pressed, now + 13_000, now + 12_000)
        BoardPhase.Busy(0.5f).isAt(ready, another, now + 12_500, "then somebody else's")
        BoardPhase.Ready.isAt(ready, another, now + 13_000)
    }

    @Test
    fun aWaitFromAnotherDeviceIsKnownFromTheBoardAlone() {
        val waiting = toldWait(nothing, now + 4_000, now)
        BoardPhase.Cooldown("", 0.4f, 4).isAt(ready, waiting, now)
        BoardPhase.Cooldown("", 0.4f, 4).isAt(ready.copy(limits = null), waiting, now, "a wait whose length nobody said")
        BoardPhase.Busy(1f).isAt(ready, toldBusy(nothing, now + 3_000, now), now, "a sound already playing as the sheet opened")
        BoardPhase.Cooldown("1", 1f, 16).isAt(ready, toldWait(pressed, now + 18_000, now + 2_000), now + 2_000, "the longer of the two")
    }

    @Test
    fun theClockRunsOnlyWhileSomethingRunsOut() {
        assertNull(nextChangeAt(nothing, now))
        assertEquals(now + 2_000, nextChangeAt(toldBusy(pressed, now + 2_250, now), now))
        assertEquals("each second of the wait", now + 3_000, nextChangeAt(pressed, now + 2_000))
        assertEquals(now + 3_000, nextChangeAt(pressed, now + 2_001))
        assertEquals("the end of it", now + 12_000, nextChangeAt(pressed, now + 11_000))
        assertEquals("or somebody's sound before that", now + 2_250, nextChangeAt(toldBusy(pressed, now + 2_250, now), now + 2_000))
        assertEquals("a wait only the board knows of", now + 500, nextChangeAt(toldWait(nothing, now + 3_500, now), now))
        assertNull("all of it over", nextChangeAt(pressed, now + 12_000))
    }

    /** The words are made again as often as they change, and no word is on screen for longer than it is true. */
    @Test
    fun everySecondOfAWaitIsShownOnce() {
        val seen = ArrayList<Int>()
        var at = now + 2_000
        while (true) {
            (boardPhase(ready, pressed, at) as? BoardPhase.Cooldown)?.let { seen += it.seconds }
            at = nextChangeAt(pressed, at) ?: break
        }
        assertEquals((10 downTo 1).toList(), seen)
        BoardPhase.Ready.isAt(ready, pressed, at)
    }

    // The phone's clock counts from when it was started, and is nowhere near the server's.
    private val here = 90_000L

    @Test
    fun theServersClockIsKnownAsWellAsTheNearestWordOfIt() {
        val ahead = now - here
        assertNull("it hasn't told", clockAhead(null, 0, here))
        assertEquals(ahead - 40, clockAhead(null, now, here + 40))
        assertEquals("a word that took less", ahead - 5, clockAhead(ahead - 40, now, here + 5))
        assertEquals("a late one moves nothing", ahead - 5, clockAhead(ahead - 5, now, here + 800))
        assertEquals("nor does one that doesn't tell", ahead - 5, clockAhead(ahead - 5, 0, here))
        assertEquals("nor an answer that was as quick", ahead - 5, clockAhead(ahead - 5, now, here + 60, askedAt = here - 60))
        assertEquals("the server's clock was set back an hour: known by the next answer", ahead - 3_600_020, clockAhead(ahead - 5, now - 3_600_000, here + 20, askedAt = here - 20))
        assertEquals("and set forward, by the next word", ahead + 3_600_000 - 20, clockAhead(ahead - 5, now + 3_600_000, here + 20))
    }

    @Test
    fun aWaitOfASecondLastsASecond() {
        val own = toldPlay(nothing, OwnPlay("1", now, now + 2_000, now + 3_000), now)
        val board = ready.copy(limits = ready.limits?.copy(cooldownMs = 1_000))
        BoardPhase.Playing("1", 0.9995f).isAt(board, own, now + 1_999)
        BoardPhase.Cooldown("1", 1f, 1).isAt(board, own, now + 2_000)
        BoardPhase.Cooldown("1", 0.001f, 1).isAt(board, own, now + 2_999)
        BoardPhase.Ready.isAt(board, own, now + 3_000)
    }

    @Test
    fun aSoundStoppedEarlyIsOverThenAndTheWaitRunsFromThere() {
        val stopped = toldBusy(pressed, now + 750, now + 500)
        assertEquals(mine.copy(endsAt = now + 500, cooldownUntil = now + 10_500), stopped.own)
        assertEquals(WaitTold(now + 10_500, now + 500), stopped.wait)
        assertEquals("as it said when it began", mine, toldBusy(pressed, now + 2_250, now).own)
        assertEquals("a moment sooner", mine, toldBusy(pressed, now + 2_160, now + 1_910).own)
        assertEquals("somebody's sound after it", mine, toldBusy(pressed, now + 15_000, now + 12_100).own)
        assertEquals("one that was over before it", mine, toldBusy(pressed, now, now + 1).own)
        assertEquals("told that nothing plays", mine, toldBusy(pressed, 0, now + 1).own)
        assertEquals("somebody else's, as it began: it ends in the middle of this one, but hasn't yet", mine, toldBusy(pressed, now + 1_250, now + 1).own)
        // From the board, on another device or after a word that never came.
        val sooner = toldWait(pressed, now + 10_500, now + 700)
        assertEquals(mine.copy(endsAt = now + 500, cooldownUntil = now + 10_500), sooner.own)
        assertEquals("the board says the same as the answer did", mine, toldWait(pressed, now + 12_000, now + 700).own)
        // Up to 4.12.0 the event doesn't say when it was said, and that is taken for a little earlier than it was.
        assertEquals(stopped.own, toldBusy(pressed, now + 750, now + 480).own)
        assertEquals("the start of the shortest sound there is", mine, toldBusy(pressed, now + 1_000 + 260 + 250, now + 1_000).own)
    }

    @Test
    fun aWaitForASoundFromAnotherDeviceIsOnNoTile() {
        val later = toldWait(pressed, now + 69_000, now + 60_000)
        assertNull(later.own)
        val board = ready.copy(limits = ready.limits?.copy(cooldownMs = 1_000))
        BoardPhase.Cooldown("", 1f, 9).isAt(board, later, now + 60_000)
        BoardPhase.Cooldown("", 0.5f, 1).isAt(board, later, now + 68_500)
        assertEquals("theirs, up to the end of its wait", mine, toldWait(pressed, now + 12_000, now + 11_999).own)
    }

    /** What is said of a sound can overtake what was said of it before: a word counts by when it was said. */
    @Test
    fun theLaterOfTwoWordsCountsWhicheverCameLast() {
        // A press's answer behind the word that the sound was stopped, and behind a board read since.
        assertEquals(toldBusy(pressed, now + 750, now + 500), toldPlay(toldBusy(nothing, now + 750, now + 500), mine, now))
        val behind = toldPlay(toldWait(nothing, now + 10_500, now + 700), mine, now)
        assertEquals(now + 500 to now + 10_500, behind.own!!.endsAt to behind.wait.until)
        // The end of the sound before this one, come late.
        val began = toldBusy(pressed, now + 2_250, now)
        assertTrue("told already", toldBusy(began, now - 3_000, now - 3_250) === began)
        // A board asked for before a sound began, come after the word of it.
        val board = toldWait(toldBusy(began, 0, now - 20), 0, now - 20)
        assertEquals(began, board)
        assertEquals("nor does it take a wait away", BoardPhase.Playing("1", 0.05f), boardPhase(ready, board, now + 100))
    }

    @Test
    fun aBarRunsOnWhenItsSoundIsHeardOfAgain() {
        val first = toldBusy(nothing, now + 3_250, now)
        assertEquals(BusyTold(now + 3_250, now, now), first.busy)
        assertEquals("it has ended, and the quiet runs", BusyTold(now + 3_255, now, now + 3_005), toldBusy(first, now + 3_255, now + 3_005).busy)
        assertEquals("stopped early", BusyTold(now + 1_250, now, now + 1_000), toldBusy(first, now + 1_250, now + 1_000).busy)
        assertEquals("and one much later", BusyTold(now + 9_000, now + 8_000, now + 8_000), toldBusy(first, now + 9_000, now + 8_000).busy)
        BoardPhase.Ready.isAt(ready, toldBusy(first, 0, now + 1_000), now + 1_000)
    }

    @Test
    fun oneBarFillsWithTheSoundAndEmptiesThroughTheWait() {
        val waits = Waits(own = OwnPlay("1", now, now + 2_000, now + 7_000), wait = WaitTold(now + 7_000, now))
        fun at(ms: Long) = barOf(boardPhase(ready, waits, now + ms))
        assertEquals(listOf(0f, 0.5f, 1f, 0.5f, 0f), listOf(0L, 1_000L, 2_000L, 4_500L, 7_000L).map(::at))
        for (ms in 16L..7_000L step 16) {
            val step = at(ms) - at(ms - 16)
            assertTrue("$ms: only up while it plays, only down after", if (ms <= 2_000) step >= 0 else step <= 0)
            assertTrue("$ms: and never in a jump", abs(step) < 0.01f)
        }
        assertEquals("somebody else's sound is on no tile", 0f, barOf(BoardPhase.Busy(0.3f)), 0f)
        assertEquals("and theirs is on the line under the title", 0.3f, othersLeft(BoardPhase.Busy(0.3f)), 0f)
        assertEquals("where the reader's own wait is not", 0f, othersLeft(BoardPhase.Cooldown("1", 0.9f, 1)), 0f)
    }

    /** A player that tells its place every 40 ms, drawn at 60 frames a second. */
    @Test
    fun thePlayheadMovesOnEveryFrame() {
        val place = SoundPlace()
        assertEquals("not begun yet", 0.0, place.at(0.0, 0), 0.0)
        var before = 0.0
        val steps = ArrayList<Double>()
        for (frame in 1..120) {
            val ms = frame * 1000.0 / 60
            val told = (ms / 40).toInt() * 40.0
            val at = place.at(told, (ms * 1e6).toLong())
            assertTrue("$ms: $at with the player at $told", at >= before && kotlin.math.abs(at - told) <= 60)
            if (frame > 30) steps += at - before
            before = at
        }
        assertTrue("never still and never a jump: ${steps.min()} to ${steps.max()}", steps.min() > 13 && steps.max() < 20)
        // One that has stopped is not run away from.
        var at = before
        for (frame in 121..240) at = place.at(2_000.0, (frame * 1e9 / 60).toLong())
        assertTrue("$at", at in 2_000.0..2_060.0)
    }

    @Test
    fun theLineUnderTheTitle() {
        assertEquals("Plays in Lounge", boardNote(BoardPhase.Ready, "Lounge"))
        assertEquals("Plays in Lounge", boardNote(BoardPhase.Playing("1", 0.2f), "Lounge"))
        assertEquals("", boardNote(BoardPhase.Ready, ""))
        assertEquals("Ready again in 7 seconds", boardNote(BoardPhase.Cooldown("1", 0.7f, 7), "Lounge"))
        assertEquals("Ready again in 1 second", boardNote(BoardPhase.Cooldown("1", 0.1f, 1), "Lounge"))
        assertEquals("Another sound is playing", boardNote(BoardPhase.Busy(0.5f), "Lounge"))
        assertEquals("said in full in its place", "", boardNote(BoardPhase.Off("muted"), "Lounge"))
    }

    @Test
    fun everyReasonHasItsWords() {
        val codes = listOf("muted", "deafened", "suppressed", "not_registered", "two_sessions", "not_in_voice", "bot_offline", "bot_cannot", "blocked")
        val words = codes.map { soundWhyWords(it, "Movie Night", "Lounge") }
        assertEquals("each its own", codes.size, words.toSet().size)
        words.forEach { assertTrue(it, it.endsWith(".") && '\u2014' !in it && '!' !in it) }
        assertEquals("Movie Night can't play in Lounge. An admin needs to check its Mumble permissions.", soundWhyWords("bot_cannot", "Movie Night", "Lounge"))
        assertEquals("Movie Night can't play in your channel. An admin needs to check its Mumble permissions.", soundWhyWords("bot_cannot", "Movie Night", ""))
        assertEquals("a reason of a newer server", "Sounds can't be played just now.", soundWhyWords("on_holiday", "Matty", ""))
        assertEquals("Ready again in 3 seconds.", soundWaitWords("cooldown", 2_100))
        assertEquals("That's a lot of sounds this minute. Try again in 1 second.", soundWaitWords("too_many", 400))
        assertNull(soundWaitWords("busy", 400))
    }

    @Test
    fun whoMayAdd() {
        for (why in listOf("", "muted", "deafened", "suppressed", "not_registered", "two_sessions", "bot_cannot")) assertNull(why, addTrouble(off(why), "Matty"))
        for (why in listOf("bot_offline", "not_in_voice")) assertTrue(why, addTrouble(off(why), "Matty") != null)
        assertEquals("Join a voice channel to add sounds.", addTrouble(VnSoundBoard(), "Matty"))
        assertEquals("An admin has turned the soundboard off for you.", addTrouble(ready.copy(blocked = true), "Matty"))
        val sixteen = List(16) { VnSound("$it", "Mine", mine = true) }
        val others = List(104) { VnSound("o$it", "Theirs", owner = "Ana") }
        assertEquals("You have 16 sounds, the most. Delete one to add another.", addTrouble(ready.copy(sounds = sixteen, limits = VnSoundLimits(left = 0, total = 120)), "Matty"))
        assertEquals("their own come first: that is what they can do something about", "You have 16 sounds, the most. Delete one to add another.",
            addTrouble(ready.copy(sounds = sixteen + others, limits = VnSoundLimits(left = 0, total = 120)), "Matty"))
        // The server counts the board's places in what is left, for somebody with one sound as well.
        assertEquals("The board is full. Ask an admin to make room.", addTrouble(ready.copy(sounds = sixteen.take(1) + others + others.take(15), limits = VnSoundLimits(left = 0, total = 120)), "Matty"))
        assertEquals("The board is full. Ask an admin to make room.", addTrouble(ready.copy(limits = VnSoundLimits(left = 3, total = 1)), "Matty"))
        assertTrue(addTrouble(null, "Matty") != null)
        assertTrue(mayChangeOwn(off("muted")))
        assertFalse(mayChangeOwn(VnSoundBoard()))
        assertTrue("the server takes a new name from somebody it takes no new sounds from", mayChangeOwn(ready.copy(blocked = true)))
        assertFalse(mayChangeOwn(null))
    }

    /** The server answers with an empty board and no room on it while it can't read its own list. */
    @Test
    fun aBoardThatCannotBeReadIsNotAnEmptyOne() {
        val gone = ready.copy(sounds = emptyList(), limits = VnSoundLimits(left = 0, total = 120))
        assertTrue(unreadable(gone))
        assertEquals(UNREADABLE_BOARD, addTrouble(gone, "Matty"))
        assertFalse("nobody has added one yet", unreadable(gone.copy(limits = VnSoundLimits(left = 16, total = 120))))
        assertFalse("not in voice", unreadable(VnSoundBoard()))
        assertFalse(unreadable(ready.copy(limits = VnSoundLimits(left = 0, total = 120))))
    }

    @Test
    fun soundsAreFoundByNameEmojiAndWhoAddedThem() {
        val bell = VnSound("1", "Doorbell", VnSoundEmoji("system", "bell"), owner = "Dave")
        val horn = VnSound("2", "Bellow", VnSoundEmoji("system", "loud_sound"), owner = "Ana")
        val sad = VnSound("3", "Sad trombone", VnSoundEmoji("custom", "trombone"), owner = "Bob")
        val all = listOf(bell, horn, sad)
        assertEquals(all, soundsFound(all, "  "))
        assertEquals("whose name starts with it comes first", listOf(horn, bell), soundsFound(all, "bell"))
        assertEquals(listOf(horn), soundsFound(all, ":loud sound:"))
        assertEquals(listOf(sad), soundsFound(all, "BOB"))
        assertEquals(emptyList<VnSound>(), soundsFound(all, "cat"))
        val admin = listOf(VnAdminSound("1", "Doorbell", owner = "Dave"), VnAdminSound("2", "Horn", owner = "Ana"))
        assertEquals(listOf("1"), adminSoundsFound(admin, "dave").map { it.id })
        assertEquals(listOf("2"), adminSoundsFound(admin, "HORN").map { it.id })
    }

    @Test
    fun lengthsAndCounts() {
        assertEquals("0.3 s", soundSeconds(260))
        assertEquals("6.0 s", soundSeconds(6_000))
        assertEquals("2.4 s", soundSeconds(2_449))
        assertEquals("0.0 s", soundSeconds(-5))
        assertEquals("Doorbell, 0.3 seconds, yours", soundTileWords(ready.sounds!![0]))
        assertEquals("Horn, 2.0 seconds, added by Ana", soundTileWords(VnSound("2", "Horn", ms = 2_000, owner = "Ana")))
        assertEquals("You have 1 sound here, of 16 at most.", yoursLine(1, VnSoundLimits()))
        assertEquals("You have 3 sounds here.", yoursLine(3, null))
        assertEquals("12 sounds from 1 person", adminSoundTotals(VnAdminSounds.Totals(12, 0, 1)))
        assertEquals("1 sound from 1 person", adminSoundTotals(VnAdminSounds.Totals(1, 0, 1)))
        assertEquals("No sounds", adminSoundTotals(VnAdminSounds.Totals()))
    }

    @Test
    fun aNameIsCountedAsTheServerCountsIt() {
        assertEquals("sixteen characters", "1234567890123456", soundNameTyped("12345678901234567"))
        val party = "\uD83C\uDF89"
        assertEquals("one character each, whatever they take", party.repeat(16), soundNameTyped(party.repeat(17)))
        assertEquals("a line", soundNameTyped("a\n li\tne\u0000"))
        assertTrue(soundNameOk(" x "))
        assertFalse(soundNameOk("   "))
        assertFalse(soundNameOk("12345678901234567"))
        assertEquals("air horn", soundNameOf("air_horn.mp3"))
        assertEquals("a very long name", soundNameOf("a very long name indeed.wav"))
        assertEquals("", soundNameOf(""))
        assertEquals(".hidden", soundNameOf(".hidden"))
    }

    // ---- the part that is kept: the web panel's own cases ----

    private fun trimmed(inMs: Long, outMs: Long, duration: Long, start: Boolean): Pair<Long, Long> {
        val t = SoundTrim(if (start) 0 else inMs, if (start) outMs else 0, duration).let { if (start) it.copy(outMs = outMs).withStart(inMs) else it.withEnd(outMs) }
        return t.inMs to t.outMs
    }

    @Test
    fun aHandleSlidesThePartRatherThanStopping() {
        assertEquals(0L to 6_000L, trimmed(0, 6_000, 20_000, start = false))
        assertEquals("the start comes along", 3_000L to 9_000L, trimmed(0, 9_000, 20_000, start = false))
        assertEquals("the end comes along", 1_000L to 7_000L, trimmed(1_000, 9_000, 20_000, start = true))
        assertEquals("a quarter of a second at least", 5_000L to 5_250L, trimmed(5_000, 5_100, 20_000, start = false))
        assertEquals(4_850L to 5_100L, trimmed(5_000, 5_100, 20_000, start = true))
        assertEquals(0L to 3_000L, trimmed(-50, 3_000, 20_000, start = true))
        assertEquals("never past the end", 0L to 2_000L, trimmed(0, 3_000, 2_000, start = false))
        assertEquals("shorter than the shortest is all of it", 0L to 150L, trimmed(0, 100, 150, start = false))
        assertEquals("against the end", 1_250L to 1_500L, trimmed(1_475, 2_975, 1_500, start = false))
        assertEquals(1_250L to 1_500L, trimmed(1_490, 1_500, 1_500, start = true))
        assertEquals("against the start", 0L to 250L, trimmed(0, 100, 20_000, start = true))
        assertEquals(0L to 250L, trimmed(-40, 60, 20_000, start = false))
        val short = SoundTrim(0, 3_000, 20_000, most = 3_000)
        assertEquals("a server whose sounds are shorter", 2_000L to 5_000L, short.withEnd(5_000).let { it.inMs to it.outMs })
    }

    @Test
    fun thePartMovesWhole() {
        val t = SoundTrim(1_000, 3_000, 10_000)
        assertEquals(t.copy(inMs = 5_000, outMs = 7_000), t.movedTo(5_000))
        assertEquals(t.copy(inMs = 8_000, outMs = 10_000), t.movedTo(9_500))
        assertEquals(t.copy(inMs = 0, outMs = 2_000), t.movedTo(-3))
        val whole = SoundTrim(0, 100, 100)
        assertEquals(whole, whole.movedTo(50))
    }

    @Test
    fun itStartsWhereTheSoundDoes() {
        val peaks = FloatArray(400) { if (it >= 100) 1f else 0.1f }
        assertEquals("just before the first loud moment, at 5 s", SoundTrim(4_950, 10_950, 20_000), firstTrim(peaks, 20_000))
        assertEquals("near the end, as long as may be", SoundTrim(14_000, 20_000, 20_000), firstTrim(FloatArray(400) { if (it == 390) 1f else 0f }, 20_000))
        assertEquals("a short one is all of it", SoundTrim(0, 2_000, 2_000), firstTrim(FloatArray(40) { 0.2f }, 2_000))
        assertEquals("silence", SoundTrim(0, 6_000, 20_000), firstTrim(FloatArray(400), 20_000))
    }

    @Test
    fun theViewFollowsThePart() {
        val t = SoundTrim(30_000, 36_000, 60_000)
        assertEquals("the part is in view already", 25_000, viewStartFor(t, 25_000))
        assertEquals("to the left of it", 29_000, viewStartFor(t, 40_000))
        assertEquals("to the right of it", 17_000, viewStartFor(t, 0))
        assertEquals("never past the end", 40_000, viewStartFor(SoundTrim(55_000, 60_000, 60_000), 0))
        assertEquals("a short source is all in view", 0, viewStartFor(SoundTrim(0, 6_000, 20_000), 5_000))
    }

    @Test
    fun aBarIsTheLoudestOfWhatItCovers() {
        val peaks = floatArrayOf(0.1f, 0.9f, 0.2f, 0.3f)
        assertEquals(listOf(0.9f, 0.3f), soundBars(peaks, 200, 0, 200, 2).toList())
        assertEquals("a stretch of it", listOf(0.2f, 0.3f), soundBars(peaks, 200, 100, 200, 2).toList())
        assertEquals("more bars than peaks", 8, soundBars(peaks, 200, 0, 200, 8).count { it > 0 })
        assertEquals(listOf(0f, 0f), soundBars(FloatArray(0), 0, 0, 0, 2).toList())
    }

    // ---- who has it ----

    @Test
    fun theBoardIsOfferedToSomebodyInVoiceOnAServerThatHasOne() {
        val linked = VnAccess(access = "linked")
        val here = VnSnapshot(soundboard = VnSoundboardRef("a"), voice = VnVoice(true, people = listOf(VnVoicePerson("Me", "me", channel = 3), VnVoicePerson("Guest"))))
        assertTrue(soundboardOffered(linked, here, "me", inCallHere = false))
        assertFalse("not in voice", soundboardOffered(linked, here, "you", inCallHere = false))
        assertTrue("in voice from this phone, which the snapshot doesn't say yet", soundboardOffered(linked, here, "you", inCallHere = true))
        assertFalse("somebody nobody knows", soundboardOffered(linked, here, "", inCallHere = false))
        assertFalse("no stream linked", soundboardOffered(VnAccess(access = "letIn"), here, "me", inCallHere = true))
        assertFalse("switched off", soundboardOffered(linked, here.copy(soundboard = null), "me", inCallHere = true))
        assertFalse(soundboardOffered(null, here, "me", inCallHere = true))
        assertFalse(soundboardOffered(linked, null, "me", inCallHere = true))
    }

    @Test
    fun onlyTheReadersOwnPlaceInVoiceAsksForTheBoardAgain() {
        val me = VnVoicePerson("Me", "me", channel = 3, session = 9)
        val other = VnVoicePerson("Other", "other", channel = 3)
        fun key(vararg p: VnVoicePerson) = ownVoiceKey(VnSnapshot(voice = VnVoice(true, people = p.toList())), "me")
        assertEquals(key(me), key(me, other))
        assertEquals("a new session in the same place", key(me), key(me.copy(session = 10)))
        assertTrue(key(me) != key(me.copy(muted = true)))
        assertTrue(key(me) != key(me.copy(channel = 4)))
        assertTrue("there twice", key(me) != key(me, me.copy(session = 11)))
        assertEquals("", key(other))
        assertEquals("", ownVoiceKey(null, "me"))
        assertEquals("", ownVoiceKey(VnSnapshot(voice = VnVoice(true, people = listOf(VnVoicePerson("Guest")))), ""))
    }

    @Test
    fun theEventSaysUntilWhen() {
        fun news(json: String) = soundNews(Json.parseToJsonElement(json).jsonObject)
        assertEquals(SoundNews(5, 3), news("""{"busyUntil":5,"now":3}"""))
        assertEquals("and until when the reader waits", SoundNews(5, 3, wait = 9), news("""{"busyUntil":5,"cooldownUntil":9,"now":3}"""))
        assertEquals("who doesn't", SoundNews(5, 3, wait = 0), news("""{"busyUntil":5,"cooldownUntil":0,"now":3}"""))
        assertEquals("up to 4.12.0", SoundNews(5), news("""{"busyUntil":5}"""))
        assertEquals(SoundNews(0), news("""{"busyUntil":0}"""))
        assertEquals(SoundNews(7, 6), news("""{"payload":"{\"busyUntil\":7,\"now\":6}"}"""))
        assertNull(news("""{}"""))
        assertNull(news("""{"payload":"no json"}"""))
        assertNull(news("""{"busyUntil":null}"""))
    }
}
