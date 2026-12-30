package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.CLIP_MIN_MS
import ceo.villa.matty.plugins.villanet.CLIP_TITLE_MAX
import ceo.villa.matty.plugins.villanet.CardGone
import ceo.villa.matty.plugins.villanet.ClipsSeen
import ceo.villa.matty.plugins.villanet.PicturePart
import ceo.villa.matty.plugins.villanet.Scissors
import ceo.villa.matty.plugins.villanet.Trim
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.VnClipCard
import ceo.villa.matty.plugins.villanet.VnClipTail
import ceo.villa.matty.plugins.villanet.VnClipsInfo
import ceo.villa.matty.plugins.villanet.VnDraft
import ceo.villa.matty.plugins.villanet.VnMedia
import ceo.villa.matty.plugins.villanet.VnPerson
import ceo.villa.matty.plugins.villanet.VnSharedTo
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnStream
import ceo.villa.matty.plugins.villanet.VnTag
import ceo.villa.matty.plugins.villanet.agoWords
import ceo.villa.matty.plugins.villanet.allDark
import ceo.villa.matty.plugins.villanet.cardByLine
import ceo.villa.matty.plugins.villanet.cardGone
import ceo.villa.matty.plugins.villanet.clipClock
import ceo.villa.matty.plugins.villanet.clipByLine
import ceo.villa.matty.plugins.villanet.clipDeleteShown
import ceo.villa.matty.plugins.villanet.clipDeleteWords
import ceo.villa.matty.plugins.villanet.clipDeletedAsAdmin
import ceo.villa.matty.plugins.villanet.clipDetails
import ceo.villa.matty.plugins.villanet.clipFactsLine
import ceo.villa.matty.plugins.villanet.clipIsNew
import ceo.villa.matty.plugins.villanet.clipPictureOwed
import ceo.villa.matty.plugins.villanet.clipTileLine
import ceo.villa.matty.plugins.villanet.clipTileWords
import ceo.villa.matty.plugins.villanet.clipTime
import ceo.villa.matty.plugins.villanet.clipTitleTyped
import ceo.villa.matty.plugins.villanet.clipsTabWords
import ceo.villa.matty.plugins.villanet.clipsUnseen
import ceo.villa.matty.plugins.villanet.cuttingWords
import ceo.villa.matty.plugins.villanet.draftFromLine
import ceo.villa.matty.plugins.villanet.draftLine
import ceo.villa.matty.plugins.villanet.draftNotes
import ceo.villa.matty.plugins.villanet.goesWords
import ceo.villa.matty.plugins.villanet.heldTails
import ceo.villa.matty.plugins.villanet.lastDaysWords
import ceo.villa.matty.plugins.villanet.lengthWords
import ceo.villa.matty.plugins.villanet.mayClip
import ceo.villa.matty.plugins.villanet.middlePart
import ceo.villa.matty.plugins.villanet.pictureTimes
import ceo.villa.matty.plugins.villanet.previewAfter
import ceo.villa.matty.plugins.villanet.previewJump
import ceo.villa.matty.plugins.villanet.publishedWords
import ceo.villa.matty.plugins.villanet.scissorsChangeIn
import ceo.villa.matty.plugins.villanet.scissorsOn
import ceo.villa.matty.plugins.villanet.secondsRange
import ceo.villa.matty.plugins.villanet.sizeWords
import ceo.villa.matty.plugins.villanet.tagLine
import ceo.villa.matty.plugins.villanet.tailWords
import ceo.villa.matty.plugins.villanet.trimClock
import ceo.villa.matty.plugins.villanet.trimEndWords
import ceo.villa.matty.plugins.villanet.trimReadout
import ceo.villa.matty.plugins.villanet.trimStartWords
import ceo.villa.matty.plugins.villanet.waitingDrafts
import ceo.villa.matty.plugins.villanet.yourClips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** What the clips' screens say and decide, held to the web panel's rules (its clipLogic.ts). */
class ClipWordsTest {
    private val now = ZonedDateTime.of(2026, 10, 14, 21, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour
    private val linked = VnAccess(access = "linked", configured = true)
    private val letIn = VnAccess(access = "letIn", configured = true)
    private val clips = VnClipsInfo(enabled = true, lengthSeconds = 120, retentionDays = 30, count = 3)
    private val dave = VnPerson(userId = "u-dave", name = "Dave")
    private val bob = VnPerson(userId = "u-bob", name = "Bob")

    // ---- times ----

    @Test
    fun aLengthIsRoundedAndAClockIsNot() {
        assertEquals("2:00", clipTime(119_960))
        assertEquals("0:45", clipTime(45_000))
        assertEquals("0:00", clipTime(-5))
        assertEquals("0:12", clipClock(12_990))
        assertEquals("1:00", clipClock(60_000))
    }

    @Test
    fun lengthsInASentence() {
        assertEquals("1 second", lengthWords(1))
        assertEquals("45 seconds", lengthWords(45))
        assertEquals("1 minute", lengthWords(60))
        assertEquals("90 seconds", lengthWords(90))
        assertEquals("2 minutes", lengthWords(120))
        assertEquals("2 minutes 30 seconds", lengthWords(150))
    }

    @Test
    fun howLongAgoAndWhenItGoes() {
        assertEquals("just now", agoWords(now - 5_000, now))
        assertEquals("just now", agoWords(now + 5_000, now))
        assertEquals("2 min ago", agoWords(now - 2 * minute - 1, now))
        assertEquals("1 hour ago", agoWords(now - hour, now))
        assertEquals("3 days ago", agoWords(now - 3 * day, now))
        assertEquals("goes in a moment", goesWords(now + 20_000, now, ZoneOffset.UTC))
        assertEquals("goes in 52 min", goesWords(now + 52 * minute, now, ZoneOffset.UTC))
        assertEquals("goes in 5 hours", goesWords(now + 5 * hour, now, ZoneOffset.UTC))
        // By the calendar: from nine in the evening, thirteen hours on is tomorrow.
        assertEquals("goes tomorrow", goesWords(now + 13 * hour, now, ZoneOffset.UTC))
        assertEquals("goes in 27 days", goesWords(now + 27 * day, now, ZoneOffset.UTC))
        assertNull("kept, not gone in 1970", goesWords(0, now, ZoneOffset.UTC))
    }

    @Test
    fun theTileSaysWhenAClipHasThreeDaysOrLess() {
        assertNull(lastDaysWords(now + 3 * day + 1, now))
        assertEquals("Goes in 3 days", lastDaysWords(now + 3 * day, now))
        assertEquals("Goes in 2 days", lastDaysWords(now + day + 20 * hour, now))
        assertEquals("Goes in 5 hours", lastDaysWords(now + 5 * hour, now))
        assertEquals("Goes in 1 hour", lastDaysWords(now + minute, now))
        assertNull("a kept clip never goes by age", lastDaysWords(0, now))
    }

    @Test
    fun sizes() {
        assertNull(sizeWords(0))
        assertEquals("1 KB", sizeWords(10))
        assertEquals("38 MB", sizeWords(38L * 1024 * 1024 + 9))
        assertEquals("1.8 GB", sizeWords((1.8 * 1024 * 1024 * 1024).toLong()))
        assertEquals("2 GB", sizeWords(2L * 1024 * 1024 * 1024))
        assertEquals("20 GB", sizeWords(20L * 1024 * 1024 * 1024))
    }

    @Test
    fun whoseAClipIsAndWhoMadeIt() {
        val clip = VnClip(id = "a", clipper = bob, streamer = dave)
        assertEquals("Dave · clipped by Bob", clipByLine(clip))
        assertEquals("said once", "Clipped by Dave", clipByLine(clip.copy(clipper = dave)))
        assertEquals("a stream nobody is linked to", "Stream 3f9a0c · clipped by Bob", clipByLine(clip.copy(streamer = VnPerson(name = "Stream 3f9a0c"))))
        assertEquals("a clipper who has left", "Dave", clipByLine(clip.copy(clipper = VnPerson())))
    }

    @Test
    fun aClipsFacts() {
        val clip = VnClip(
            id = "a", title = "that jump", createdAt = now - 3 * day, expiresAt = now + 27 * day, durationMs = 45_000, clipper = bob, streamer = dave,
            upvotes = 14, bytes = 38L * 1024 * 1024, tag = VnTag("game", "Hytale", VnMedia(kind = "game", title = "Hytale", year = "2026")),
        )
        assertEquals("0:45 · 3 days ago · goes in 27 days", clipFactsLine(clip, now, ZoneOffset.UTC))
        assertEquals("a kept clip's badge says why it stays", "0:45 · 3 days ago", clipFactsLine(clip.copy(expiresAt = 0), now, ZoneOffset.UTC))
        assertEquals("0:45 · 3 days ago · goes in 27 days\nHytale · Game · 2026\n“ops night”", clipDetails(clip.copy(streamNote = " ops night "), now, ZoneOffset.UTC))
        assertEquals("nothing named, no empty line", "0:45 · 3 days ago", clipDetails(clip.copy(expiresAt = 0, tag = null), now, ZoneOffset.UTC))
        assertEquals("3 days ago · 38 MB", clipTileLine(clip, now))
        assertEquals("Hytale · Game · 2026", tagLine(clip.tag))
        assertEquals("Dune · Movie", tagLine(VnTag("movie", " Dune ")))
        assertEquals("Severance · TV series", tagLine(VnTag("movie", "Severance", VnMedia(kind = "tv"))))
        assertNull(tagLine(null))
        assertNull(tagLine(VnTag("game", " ")))
        assertEquals("that jump, new, clipped by Bob, from Dave's stream, 45 seconds, 3 days ago, 14 upvotes", clipTileWords(clip, now, isNew = true))
        assertEquals(
            "Untitled clip, from Stream 3f9a0c, 45 seconds, 3 days ago, 1 upvote, goes in 2 days",
            clipTileWords(clip.copy(title = "", clipper = VnPerson(), streamer = VnPerson(name = "Stream 3f9a0c"), upvotes = 1, expiresAt = now + 2 * day), now, isNew = false),
        )
    }

    // ---- the scissors ----

    private fun stream(clip: String = "ready", from: Long = now - 10 * minute, tail: Long = 0) =
        VnStream(handle = "h", displayName = "Dave", userId = "u-dave", clip = clip, clipFrom = from, clipTail = tail)

    @Test
    fun onlySomebodyWithAStreamClipsAndOnlyWhatCanBe() {
        val s = stream()
        assertEquals(Scissors("live", "Clip the last 2 minutes"), scissorsOn(s, true, emptyList(), clips, linked, now))
        assertNull("let in to watch", scissorsOn(s, true, emptyList(), clips, letIn, now))
        assertNull("not known yet", scissorsOn(s, true, emptyList(), clips, null, now))
        assertNull("clips are off", scissorsOn(s, true, emptyList(), clips.copy(enabled = false), linked, now))
        assertNull("a server with no clips at all", scissorsOn(s, true, emptyList(), null, linked, now))
        assertNull("a channel that is always on", scissorsOn(s.copy(alwaysOn = true), true, emptyList(), clips, linked, now))
        assertNull("a Twitch live", scissorsOn(s.copy(source = "twitch"), true, emptyList(), clips, linked, now))
        assertNull("an older plugin says nothing of clipping it", scissorsOn(s.copy(clip = "", clipFrom = 0), true, emptyList(), clips, linked, now))
        assertNull("a word from a newer server is no guess", scissorsOn(s.copy(clip = "resting"), true, emptyList(), clips, linked, now))
        assertFalse(mayClip(letIn, clips))
    }

    @Test
    fun aFreshStreamGivesWhatThereIsFromFiveSecondsOn() {
        fun after(ms: Long) = scissorsOn(stream(from = now - ms), true, emptyList(), clips, linked, now)
        assertEquals(Scissors(null, "Clipping starts in a few seconds"), after(4_900))
        assertEquals(Scissors("live", "Clip the last 5 seconds, all that is recorded so far"), after(5_000))
        assertEquals(Scissors("live", "Clip the last 45 seconds, all that is recorded so far"), after(45_900))
        assertEquals(Scissors("live", "Clip the last 2 minutes"), after(120_000))
        // The words count on by themselves until then, and are still after.
        assertEquals(1_000L, scissorsChangeIn(stream(from = now - 45_000), true, emptyList(), clips, now))
        assertNull(scissorsChangeIn(stream(), true, emptyList(), clips, now))
    }

    @Test
    fun whyAStreamCantBeClippedJustNow() {
        fun why(clip: String) = scissorsOn(stream(clip = clip, from = 0), true, emptyList(), clips, linked, now)
        assertEquals("Clipping starts in a few seconds", why("starting")!!.label)
        assertEquals("Clipping isn't working on this stream just now", why("failed")!!.label)
        assertEquals("The server is out of room for clipping just now", why("full")!!.label)
        assertEquals("Clipping is busy with other streams right now", why("queued")!!.label)
        assertEquals("Dave has switched clipping off", why("off")!!.label)
        assertEquals("This stream's video format can't be clipped yet", why("unsupported")!!.label)
        for (state in listOf("starting", "failed", "full", "queued", "off", "unsupported")) assertNull("nothing to cut", why(state)!!.source)
    }

    @Test
    fun theEndOfAStreamThatStoppedCanStillBeClipped() {
        val ended = VnClipTail(handle = "h", title = "Dave", userId = "u-dave", reason = "ended", endedAt = now - 2 * minute, until = now + 8 * minute, heldMs = 90_000)
        val dropped = ended.copy(reason = "dropped")
        assertEquals(Scissors("tail", "Clip the last 1:30 before Dave went off"), scissorsOn(stream(), false, listOf(ended), clips, linked, now))
        assertEquals(Scissors("tail", "Clip the last 1:30 before the stream dropped"), scissorsOn(stream(), false, listOf(dropped), clips, linked, now))
        assertNull("no longer held", scissorsOn(stream(), false, listOf(ended.copy(until = now)), clips, linked, now))
        assertNull("another's", scissorsOn(stream(), false, listOf(ended.copy(handle = "x")), clips, linked, now))
        assertEquals("it goes by itself", 8 * minute, scissorsChangeIn(stream(), false, listOf(ended), clips, now))
        // Back on the air a moment ago: the end before the drop, until there is enough of the new run.
        val back = stream(from = now - 2_000, tail = now + 8 * minute)
        assertEquals(Scissors("tail", "Clip the last 1:30 before the stream dropped"), scissorsOn(back, true, listOf(dropped), clips, linked, now))
        assertEquals("live", scissorsOn(back.copy(clipFrom = now - 6_000), true, listOf(dropped), clips, linked, now)!!.source)
    }

    @Test
    fun theHeldEndsInTheList() {
        val gone = VnClipTail(handle = "gone", title = "Dave", userId = "u-dave", reason = "ended", endedAt = now - 3 * minute, until = now + 6 * minute + 1, heldMs = 200_000)
        val late = gone.copy(handle = "late", until = now - 1)
        val back = gone.copy(handle = "h")
        val snap = VnSnapshot(streams = listOf(stream()), clips = clips, clipTails = listOf(gone, late, back))
        assertEquals("held, and not live again", listOf(gone), heldTails(snap, linked, now))
        assertEquals(emptyList<VnClipTail>(), heldTails(snap, letIn, now))
        assertEquals(emptyList<VnClipTail>(), heldTails(snap.copy(clips = clips.copy(enabled = false)), linked, now))
        assertEquals(emptyList<VnClipTail>(), heldTails(null, linked, now))
        val words = tailWords(gone, clips, now)
        assertEquals("Dave went off 3 min ago", words.title)
        assertEquals("no more than a press takes", "The last 2:00 is held for 7 more minutes.", words.body)
        assertEquals("Clip the end of Dave's stream", words.label)
        val drop = tailWords(gone.copy(reason = "dropped", heldMs = 42_000, until = now + 5_000), clips, now)
        assertEquals("Dave's stream dropped 3 min ago", drop.title)
        assertEquals("The last 0:42 is held for 1 more minute.", drop.body)
        assertEquals("Clip Dave's stream before the drop", drop.label)
        assertEquals("nobody's stream has no possessive", "Clip the end of Stream 3f9a0c", tailWords(gone.copy(userId = "", title = "Stream 3f9a0c"), clips, now).label)
    }

    // ---- the trimmer ----

    @Test
    fun theHandlesNeverCrossAndNeverMakeAClipTooShort() {
        val all = Trim.of(118_437)
        assertEquals(Trim(0, 118_437, 118_437), all)
        assertTrue(all.whole)
        assertEquals("in steps of a tenth", 12_300L, all.startAt(12_346).inMs)
        assertEquals(0L, all.startAt(-900).inMs)
        assertEquals("five seconds are left", 118_437 - CLIP_MIN_MS, all.startAt(118_000).inMs)
        val part = all.startAt(30_000)
        assertEquals(35_000L, part.endAt(1_000).outMs)
        assertEquals(60_000L, part.endAt(60_010).outMs)
        assertEquals("the very end, though it is on no step", 118_437L, part.endAt(118_437).outMs)
        assertEquals(118_437L, part.endAt(500_000).outMs)
        assertEquals("just short of it, the step below", 118_400L, part.endAt(118_436).outMs)
        assertEquals("never past it by rounding", 118_480L, Trim.of(118_480).endAt(118_470).outMs)
        assertFalse(part.whole)
    }

    @Test
    fun aDraftOfFiveSecondsOrLessOnlyPublishesWhole() {
        for (length in listOf(5_000L, 4_990L)) {
            val t = Trim.of(length)
            assertEquals(t, t.startAt(3_000))
            assertEquals(t, t.endAt(1_000))
        }
        assertEquals(Trim(0, 0, 0), Trim.of(-1))
    }

    @Test
    fun whatTheTrimmerSays() {
        val t = Trim(38_000, 83_000, 120_000)
        assertEquals("0:38 of 2:00", trimStartWords(t))
        assertEquals("1:23, the clip is 45 seconds", trimEndWords(t))
        assertEquals("0:45 of 2:00", trimReadout(t))
        assertEquals("0:12 / 0:45", trimClock(t, 50_900))
        assertEquals("outside the part it stands at its edges", "0:00 / 0:45", trimClock(t, 1_000))
        assertEquals("0:45 / 0:45", trimClock(t, 119_000))
    }

    @Test
    fun thePreviewGoesRoundTheChosenPart() {
        val t = Trim(38_000, 83_000, 120_000)
        assertNull(previewJump(t, 38_000))
        assertNull(previewJump(t, 82_999))
        assertEquals(38_000L, previewJump(t, 83_000))
        assertEquals("the player went back to the start of the file", 38_000L, previewJump(t, 0))
        assertEquals(38_000L, previewAfter(start = true, t))
        assertEquals("the end is heard coming", 81_000L, previewAfter(start = false, t))
        assertEquals(0L, previewAfter(start = false, Trim(0, 1_500, 1_500)))
    }

    @Test
    fun talkBackMovesAHandleByASecond() {
        val range = secondsRange(38_000, 0, 78_000)
        assertEquals(38f, range.current, 0f)
        assertEquals(0f..78f, range.range)
        // Compose moves by the range over its steps and one more.
        assertEquals(1f, (range.range.endInclusive - range.range.start) / (range.steps + 1), 0.02f)
        val none = secondsRange(0, 0, 0)
        assertTrue("never an empty range", none.range.endInclusive > none.range.start)
        assertEquals(0, none.steps)
    }

    @Test
    fun aNameIsOneLineOfEightyCharacters() {
        assertEquals("that jump", clipTitleTyped("that jump"))
        assertEquals("two lines", clipTitleTyped("two\nlines"))
        val flags = "\uD83C\uDFC1".repeat(CLIP_TITLE_MAX + 3)
        val typed = clipTitleTyped(flags)
        assertEquals("counted as the server counts, and never cut in half", CLIP_TITLE_MAX, typed.codePointCount(0, typed.length))
        assertFalse(Character.isHighSurrogate(typed.last()))
    }

    // ---- drafts ----

    @Test
    fun whatADraftSays() {
        val d = VnDraft(
            id = "d", source = "live", state = "ready", durationMs = 118_000, startAt = now, expiresAt = now + 2 * hour,
            streamer = dave, streamNote = " ops night ", tag = VnTag("game", "Hytale"),
        )
        val clock = { ms: Long -> "%02d:%02d".format((ms - now) / minute + 1, 0) }
        assertEquals("Dave's stream · Hytale · “ops night” · 01:00 to 02:00", draftFromLine(d, clock))
        assertEquals("Dave's stream · 01:00 to 02:00 · before it dropped", draftFromLine(d.copy(tag = null, streamNote = "", source = "tail", tailReason = "dropped"), clock))
        assertEquals("before it went off", draftFromLine(d.copy(source = "tail", tailReason = "ended"), clock).substringAfterLast(" · "))
        assertEquals("from the end of the stream", draftFromLine(d.copy(source = "tail"), clock).substringAfterLast(" · "))
        assertEquals(emptyList<String>(), draftNotes(d))
        assertEquals(listOf("Only 1:58 was recorded. Recording starts when the stream does."), draftNotes(d.copy(partial = true)))
        assertEquals(2, draftNotes(d.copy(partial = true, truncated = true)).size)
        assertEquals("1:58 · goes in 2 hours", draftLine(d, now))
        assertEquals("Publishing", draftLine(d.copy(state = "publishing"), now))
        assertEquals("Cutting the last 2 minutes of Dave's stream", cuttingWords(120, "Dave's stream"))
    }

    @Test
    fun theDraftsThatWait() {
        val ready = VnDraft(id = "r", state = "ready", expiresAt = now + 1)
        val late = VnDraft(id = "l", state = "ready", expiresAt = now)
        val going = VnDraft(id = "p", state = "publishing", expiresAt = now - 5)
        val done = VnDraft(id = "c", state = "published", expiresAt = now + hour)
        assertEquals(listOf(ready, going), waitingDrafts(listOf(ready, late, going, done), now))
    }

    @Test
    fun theClipIsNamedOnceItIsPublished() {
        assertEquals("“that jump” is in Clips until 31 Oct.", publishedWords(VnClip(id = "a", title = "that jump"), "31 Oct"))
        assertEquals("Dave's clip is in Clips.", publishedWords(VnClip(id = "a", streamer = dave), null))
        assertEquals("This clip is in Clips.", publishedWords(VnClip(id = "a"), null))
    }

    @Test
    fun aPublishedClipSaysWhereTheServerSharedIt() {
        val jump = VnClip(id = "a", title = "that jump")
        val town = VnSharedTo(channelName = "Town Square")
        assertEquals("“that jump” is in Clips until 31 Oct, and shared in Town Square.", publishedWords(jump.copy(sharedTo = town), "31 Oct"))
        assertEquals("“that jump” is in Clips, and shared in Town Square (Work).", publishedWords(jump.copy(sharedTo = town.copy(teamName = "Work")), null))
        assertEquals("“that jump” is in Clips until 31 Oct. It couldn't be shared in the main chat.", publishedWords(jump.copy(notShared = true), "31 Oct"))
        // As the server says it.
        val told = MattermostJson.decodeFromString<VnClip>("""{"id":"a","title":"that jump","sharedTo":{"postId":"p","channelId":"c","channelName":"Town Square"}}""")
        assertEquals(town, told.sharedTo)
        assertTrue(MattermostJson.decodeFromString<VnClipsInfo>("""{"enabled":true,"shareNew":true}""").shareNew)
        assertFalse("an older plugin", MattermostJson.decodeFromString<VnClipsInfo>("""{"enabled":true}""").shareNew)
    }

    @Test
    fun onlyAnOlderPluginWaitsForAPictureAndItComesFromTheChosenPart() {
        assertTrue(clipPictureOwed("4.9.0"))
        assertFalse(clipPictureOwed("4.10.0"))
        assertFalse(clipPictureOwed("5.0.0"))
        assertFalse("unknown is not older", clipPictureOwed(""))
        assertFalse(clipPictureOwed(null))
        assertEquals(listOf(10_500L, 15_000L, 20_000L, 25_000L), pictureTimes(10_000, 30_000))
        assertEquals("halfway through a very short one", listOf(400L, 600L), pictureTimes(0, 800))
        assertEquals("a wide frame loses its sides", PicturePart(40, 0, 1960, 1080), middlePart(2000, 1080))
        assertEquals("an upright one its top and bottom", PicturePart(0, 656, 1080, 1263), middlePart(1080, 1920))
        assertEquals(PicturePart(0, 0, 1280, 720), middlePart(1280, 720))
        assertTrue(allDark(IntArray(9) { 0xFF050505.toInt() }))
        assertFalse(allDark(IntArray(9) { if (it == 4) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }))
    }

    // ---- the list ----

    @Test
    fun yoursAreTheOnesYouMadeAndTheOnesOfYourStream() {
        val mine = VnClip(id = "1", mine = true)
        val ofMine = VnClip(id = "2", ofMyStream = true)
        assertEquals(listOf(mine, ofMine), yourClips(listOf(mine, VnClip(id = "3"), ofMine)))
    }

    @Test
    fun newIsWhatWasMadeSinceTheReaderLastLooked() {
        val info = clips.copy(newest = 500)
        assertTrue(clipsUnseen(info, 400))
        assertFalse(clipsUnseen(info, 500))
        assertFalse("the newest was deleted: older than seen is not news", clipsUnseen(info, 600))
        assertTrue("they have never looked", clipsUnseen(info, 0))
        assertFalse("not known yet", clipsUnseen(info, null))
        assertFalse(clipsUnseen(info.copy(count = 0), 0))
        assertFalse(clipsUnseen(null, 0))
        assertTrue(clipIsNew(VnClip(id = "a", createdAt = 401), 400))
        assertFalse(clipIsNew(VnClip(id = "a", createdAt = 400), 400))
        assertFalse("their own is no news", clipIsNew(VnClip(id = "a", createdAt = 401, mine = true), 400))
        assertFalse("somebody who never looked has no since", clipIsNew(VnClip(id = "a", createdAt = 401), 0))
        assertNull(clipsTabWords(0, false))
        assertEquals("Clips, new clips", clipsTabWords(0, true))
        assertEquals("Clips, 1 draft", clipsTabWords(1, false))
        assertEquals("Clips, 2 drafts, new clips", clipsTabWords(2, true))
        assertEquals("matty_clips_seen", ClipsSeen.PREFS)
    }

    // ---- deleting ----

    @Test
    fun whoMayDeleteAndByWhichWay() {
        val clip = VnClip(id = "a", canDelete = true)
        val notTheirs = clip.copy(canDelete = false)
        assertTrue(clipDeleteShown(clip, linked, admin = false))
        assertFalse(clipDeleteShown(notTheirs, linked, admin = false))
        assertFalse("let in to watch", clipDeleteShown(clip, letIn, admin = false))
        assertFalse(clipDeleteShown(null, linked, admin = true))
        assertFalse(clipDeleteShown(clip, null, admin = true))
        assertTrue("an admin with no stream of their own", clipDeleteShown(notTheirs, letIn, admin = true))
        assertFalse("a locked one sees no clips", clipDeleteShown(notTheirs, VnAccess(access = "locked"), admin = true))
        assertFalse("the ordinary way while it is open to them", clipDeletedAsAdmin(clip, linked, admin = true))
        assertTrue(clipDeletedAsAdmin(notTheirs, letIn, admin = true))
        assertTrue(clipDeletedAsAdmin(notTheirs, linked, admin = true))
        assertFalse("never for anybody else", clipDeletedAsAdmin(clip, letIn, admin = false))
    }

    @Test
    fun deletingSaysWhatBecomesOfTheUpvotes() {
        val clip = VnClip(id = "a", title = "that jump", clipper = bob, streamer = dave, upvotes = 4)
        assertEquals("“that jump” will be gone for everybody, and its 4 upvotes stop counting. This can't be undone.", clipDeleteWords(clip.copy(mine = true), admin = false))
        assertEquals("“that jump” will be gone for everybody, and its 1 upvote stops counting. This can't be undone.", clipDeleteWords(clip.copy(mine = true, upvotes = 1), admin = false))
        assertEquals("“that jump” will be gone for everybody. Bob keeps its upvotes. This can't be undone.", clipDeleteWords(clip.copy(ofMyStream = true), admin = false))
        assertEquals("an admin's delete counts as one, even of their own stream", "“that jump” will be gone for everybody, and its 4 upvotes stop counting. This can't be undone.", clipDeleteWords(clip.copy(ofMyStream = true), admin = true))
        assertEquals("“that jump” will be gone for everybody. This can't be undone.", clipDeleteWords(clip.copy(upvotes = 0), admin = false))
    }

    // ---- the card in a chat ----

    @Test
    fun whatBecameOfASharedClip() {
        val card = VnClipCard(id = "a", expiresAt = now + day)
        fun how(
            mark: String? = null, held: VnClipCard? = null, answered: Boolean = held != null, may: Boolean = true,
            created: Long = now - 31 * day, info: VnClipsInfo? = clips,
        ) = cardGone(mark, held, answered, may, created, info, now)
        assertNull(how(held = card))
        assertEquals("the server's marks on the post", CardGone.Expired, how(mark = "expired", held = card))
        assertEquals(CardGone.Deleted, how(mark = "deleted"))
        assertNull("the server says none with an empty word", how(mark = "", held = card))
        assertEquals("a word from a newer server still means gone", CardGone.Gone, how(mark = "wiped"))
        assertEquals("the card's own word", CardGone.Expired, how(held = card.copy(expiresAt = now)))
        assertNull("kept among the most upvoted, however old", how(held = card.copy(expiresAt = 0)))
        assertEquals("asked, and there is no such clip", CardGone.Gone, how(answered = true, created = now))
        // No card in hand: by when it was made.
        assertEquals(CardGone.Expired, how(may = false))
        assertEquals(CardGone.Expired, how(answered = false))
        assertNull(how(may = false, created = now - 29 * day))
        assertNull("age says nothing while the most upvoted are kept", how(may = false, info = clips.copy(keepTop = true)))
        assertNull("the post doesn't say when", how(may = false, created = 0))
        assertNull(how(may = false, info = null))
        assertEquals("This clip has expired.", CardGone.Expired.words)
        assertEquals("This clip was deleted.", CardGone.Deleted.words)
    }

    @Test
    fun whoClippedItAndWhatWasOn() {
        assertEquals("Hytale · clipped by Bob", cardByLine("Hytale", "Bob"))
        assertEquals("Clipped by Bob", cardByLine("", "Bob"))
        assertEquals("a name keeps its own capitals", "iRacing", cardByLine(" iRacing ", ""))
        assertNull(cardByLine("", " "))
    }
}
