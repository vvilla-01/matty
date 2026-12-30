package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

/** Announcements without anything drawn: the server's own rules, a schedule in words, and what is sent. */
class AnnounceLogicTest {
    private val origin = "https://chat.example.test"
    private val uk = Locale.UK
    /** Monday 5 October 2026, 08:00 in London (07:00 UTC). */
    private val now = 1_791_183_600_000
    private val monday = LocalDate.of(2026, 10, 5)

    private val good = blankAnnouncement("Europe/London", monday).copy(name = "Movie night", message = "Tonight at eight", channels = listOf("ch1"), channelNames = mapOf("ch1" to "Den / Town Square"))
    private fun card(c: VnCard) = good.copy(card = c)

    // ---- making one

    @Test
    fun aNewOneIsWeeklyFromToday() {
        val s = blankAnnouncement("Europe/London", monday).schedule
        assertEquals(VnAnnounceSchedule(ANNOUNCE_WEEKLY, "Europe/London", "2026-10-05", "09:00", 7, listOf(1)), s)
        assertNull(announceProblem(good, null, now, origin))
    }

    @Test
    fun aCopyIsANewOneWithoutAPast() {
        val copy = duplicateOf(good.copy(id = "a1", name = "é".repeat(80), paused = true, next = 5, finished = true, last = VnAnnounceCopy(at = 1)))
        assertEquals("", copy.id)
        assertEquals(80, points(copy.name))
        assertFalse(copy.paused || copy.finished)
        assertNull(copy.next)
        assertNull(copy.last)
        assertEquals("Movie night (copy)", duplicateOf(good).name)
    }

    @Test
    fun charactersAreCountedAsTheServerCountsThem() {
        assertEquals(2, points("👋a"))
        assertEquals("👋", cutPoints("👋👋", 1))
        assertEquals("abc", cutPoints("abc", 3))
    }

    @Test
    fun theWeekStartsOnSundayForTheServerAndOnMondayForPeople() {
        assertEquals(0, weekdayNumber(DayOfWeek.SUNDAY))
        assertEquals(6, weekdayNumber(DayOfWeek.SATURDAY))
        assertEquals(DayOfWeek.entries, WEEK.map(::weekdayOf))
        assertNull(weekdayOf(7))
    }

    // ---- what is wrong

    @Test
    fun theFirstThingWrongIsSaid() {
        assertEquals(AnnounceWords.NAME, announceProblem(good.copy(name = "  "), null, now, origin))
        assertEquals(AnnounceWords.NAME_LONG, announceProblem(good.copy(name = "x".repeat(81)), null, now, origin))
        assertEquals(AnnounceWords.CHANNELS, announceProblem(good.copy(channels = emptyList()), null, now, origin))
        assertEquals(AnnounceWords.MANY_CHANNELS, announceProblem(good.copy(channels = List(21) { "c$it" }), null, now, origin))
        assertEquals(AnnounceWords.EMPTY, announceProblem(good.copy(message = " \n"), null, now, origin))
        assertEquals(AnnounceWords.EMPTY, contentProblem(good.copy(message = "", card = VnCard(color = "#1c58d9")), origin))
        assertNull(contentProblem(good.copy(message = "", card = VnCard(title = "Tonight")), origin))
    }

    @Test
    fun aMentionOfEverybodyIsChosenNotTyped() {
        listOf("@here come", "hey @Channel!", "(@all)", "_@here_", "x.@all").forEach { assertEquals(it, AnnounceWords.MENTION, contentProblem(good.copy(message = it), origin)) }
        listOf("me@here.com", "@hereford", "@channel9", "here").forEach { assertNull(it, contentProblem(good.copy(message = it), origin)) }
        assertEquals(AnnounceWords.MENTION, contentProblem(card(VnCard(fields = listOf(VnCardField("Who", "@all")))), origin))
    }

    @Test
    fun aCardIsLookedOverAsTheServerDoes() {
        assertEquals(AnnounceWords.COLOR, contentProblem(card(VnCard(color = "blue", title = "T")), origin))
        assertEquals(AnnounceWords.TITLE_LINK, contentProblem(card(VnCard(titleLink = "https://a.test")), origin))
        assertEquals(AnnounceWords.AUTHOR_LINK, contentProblem(card(VnCard(title = "T", authorLink = "https://a.test")), origin))
        assertEquals(AnnounceWords.CARD_LINK, contentProblem(card(VnCard(title = "T", titleLink = "steam://run/1")), origin))
        assertEquals(AnnounceWords.PICTURE, contentProblem(card(VnCard(image = "http://a.test/a.png")), origin))
        assertEquals("empty fields don't count", null, contentProblem(card(VnCard(title = "T", fields = List(30) { VnCardField() })), origin))
        assertEquals(AnnounceWords.FIELDS, contentProblem(card(VnCard(title = "T", fields = List(26) { VnCardField("a", "b") })), origin))
    }

    @Test
    fun aCardShowsHttpsPicturesAndThoseUploadedHere() {
        assertTrue(cardPicture("https://a.test/a.png?x=1", origin))
        listOf("http://a.test/a.png", "https://", "https://me@a.test/a.png", "https://a.test/a.png#x", "data:image/png;base64,AA", "file:///sdcard/a.png", "javascript:alert(1)")
            .forEach { assertFalse(it, cardPicture(it, origin)) }
        val here = "http://10.0.0.2:8065"
        assertTrue(cardPicture("$here/plugins/$VILLANET_ID/static/announce/0123456789abcdef", here))
        assertFalse(cardPicture("$here/files/x", here))
        assertFalse("no server in hand", cardPicture("/static/announce/0123456789abcdef", ""))
    }

    @Test
    fun aScheduleThatCanNotBeIsSaid() {
        val s = good.schedule
        assertEquals(AnnounceWords.ZONE, scheduleProblem(s.copy(zone = "Local")))
        assertEquals(AnnounceWords.ZONE, scheduleProblem(s.copy(zone = "Mars/Olympus")))
        assertEquals(AnnounceWords.DATE, scheduleProblem(s.copy(date = "2026-02-30")))
        assertEquals(AnnounceWords.TIME, scheduleProblem(s.copy(time = "24:00")))
        assertEquals(AnnounceWords.WEEKDAYS, scheduleProblem(s.copy(weekdays = emptyList())))
        assertEquals(AnnounceWords.EVERY, scheduleProblem(s.copy(kind = ANNOUNCE_DAYS, every = 0)))
        assertEquals(AnnounceWords.END, scheduleProblem(s.copy(end = "2026-10-04")))
        assertNull(scheduleProblem(s.copy(end = "2026-10-05")))
        assertNull("a last day means nothing for one time", scheduleProblem(s.copy(kind = ANNOUNCE_ONCE, end = "2020-01-01")))
    }

    @Test
    fun aTimeGoneByMattersForANewOrChangedScheduleAlone() {
        val past = good.copy(schedule = good.schedule.copy(kind = ANNOUNCE_ONCE, date = "2026-10-04"))
        assertEquals(AnnounceWords.PAST, announceProblem(past, null, now, origin))
        assertNull("its words may still be changed", announceProblem(past.copy(message = "Other words"), past, now, origin))
        assertEquals(AnnounceWords.PAST, announceProblem(past, good, now, origin))
        assertEquals(AnnounceWords.NO_TIME_LEFT, timeProblem(good.schedule.copy(date = "2026-09-01", end = "2026-10-04"), now))
        assertNull(timeProblem(good.schedule, now))
    }

    // ---- days and times

    @Test
    fun aTimeIsInTheAnnouncementsOwnZone() {
        assertEquals(now + 3_600_000, zonedMoment("2026-10-05", "09:00", "Europe/London"))
        assertEquals("thirteen hours ahead", now - 3 * 3_600_000, zonedMoment("2026-10-05", "17:00", "Pacific/Auckland"))
        assertNull(zonedMoment("2026-10-05", "9:00", "Europe/London"))
        // 28 March 2027: the clocks skip 01:00 to 02:00, so half past one is half past two.
        assertEquals(zonedMoment("2027-03-28", "02:30", "Europe/London"), zonedMoment("2027-03-28", "01:30", "Europe/London"))
        // 25 October 2026: half past one comes twice, and it is the first of them.
        assertEquals(zonedMoment("2026-10-25", "00:30", "Europe/London")!! + 3_600_000, zonedMoment("2026-10-25", "01:30", "Europe/London"))
    }

    @Test
    fun zonesAreFoundByTheirPlace() {
        val all = listOf("Europe/London", "America/New_York", "UTC", "GMT0", "Etc/GMT+1", "EST5EDT")
        assertEquals(listOf("America/New_York", "Europe/London", "UTC"), zoneChoices("", all))
        assertEquals(listOf("America/New_York"), zoneChoices("new york", all))
        assertTrue("the phone knows some", "Europe/London" in zoneChoices("lond"))
        assertEquals("America/New York", zoneShown("America/New_York"))
        val zones = listOf("America/New_York", "Asia/Tokyo", "Europe/London", "UTC")
        assertEquals(listOf("Europe/London", "Asia/Tokyo", "America/New_York", "UTC"), likelyFirst(zones, "Europe/London", "Asia/Tokyo"))
        assertEquals("the phone's own is the one chosen", listOf("UTC", "America/New_York", "Asia/Tokyo", "Europe/London"), likelyFirst(zones, "UTC", "UTC"))
        assertEquals("a chosen one the list leaves out", listOf("GMT") + zones, likelyFirst(zones, "GMT", "GMT+01:00"))
        assertEquals("none is chosen", zones, likelyFirst(zones, "", "nowhere"))
        assertEquals("UTC", zoneShown("Etc/UTC"))
    }

    @Test
    fun aScheduleReadsAsASentence() {
        val s = good.schedule
        assertEquals("Every Monday at 09:00, Europe/London", scheduleWords(s, uk))
        assertEquals("Every Monday, Thursday and Sunday at 09:00, America/New York, until Mon 1 Mar 2027", scheduleWords(s.copy(weekdays = listOf(0, 1, 4), zone = "America/New_York", end = "2027-03-01"), uk))
        assertEquals("Every 3 days at 09:00 from Mon 5 Oct 2026, Europe/London", scheduleWords(s.copy(kind = ANNOUNCE_DAYS, every = 3), uk))
        assertEquals("Every day at 09:00 from Mon 5 Oct 2026, Europe/London", scheduleWords(s.copy(kind = ANNOUNCE_DAYS, every = 1), uk))
        val weeks = s.copy(kind = ANNOUNCE_DAYS, every = 14)
        assertEquals("Every 2 weeks on Monday at 09:00 from Mon 5 Oct 2026, Europe/London", scheduleWords(weeks, uk))
        assertEquals("Every Monday at 09:00 from Mon 5 Oct 2026, Europe/London", scheduleWords(weeks.copy(every = 7), uk))
        assertEquals("a day not chosen yet names no weekday", "Every 14 days at 09:00 from , Europe/London", scheduleWords(weeks.copy(date = ""), uk))
        val month = s.copy(kind = ANNOUNCE_MONTHLY)
        assertEquals("Every month on the first Monday at 09:00 from Mon 5 Oct 2026, Europe/London", scheduleWords(month, uk))
        assertEquals("Every month on the second Monday at 09:00 from Mon 12 Oct 2026, Europe/London, until Mon 1 Mar 2027", scheduleWords(month.copy(date = "2026-10-12", end = "2027-03-01"), uk))
        assertEquals("a fifth one is the last", "Every month on the last Friday at 09:00 from Fri 30 Oct 2026, Europe/London", scheduleWords(month.copy(date = "2026-10-30"), uk))
        assertEquals("a day not chosen yet names no weekday", "Every month at 09:00 from , Europe/London", scheduleWords(month.copy(date = ""), uk))
        assertEquals("Once, on Mon 5 Oct 2026 at 09:00, Europe/London", scheduleWords(s.copy(kind = ANNOUNCE_ONCE, end = "2026-11-01"), uk))
    }

    // ---- in the list and its history

    @Test
    fun theListSaysWhenItIsPostedNextOrWhyNot() {
        val a = good.copy(next = now + 3_600_000)
        assertEquals("Next: Mon 5 Oct, 09:00", stateWords(a, on = true, now = now, locale = uk))
        assertEquals("Posting is off", stateWords(a, on = false, now = now, locale = uk))
        assertEquals("Paused", stateWords(a.copy(paused = true), on = true, now = now, locale = uk))
        assertEquals("Finished: it has no time left to post", stateWords(a.copy(next = null, finished = true), on = true, now = now, locale = uk))
        assertEquals("another year is said", "Tue 5 Jan 2027, 08:00", whenWords(now + 92 * 86_400_000L + 3_600_000, "Europe/London", now, uk))
    }

    @Test
    fun channelsAreNamedAsFarAsTheyFit() {
        val names = (1..5).associate { "c$it" to "Den / $it" }
        assertEquals("Den / Town Square", channelsWords(good))
        assertEquals("Den / 1, Den / 2 and 3 more", channelsWords(good.copy(channels = names.keys.toList(), channelNames = names)))
        assertEquals("a channel that is gone", channelsWords(good.copy(channels = listOf("x"))))
    }

    @Test
    fun aCopySaysWhatBecameOfIt() {
        val zone = "Europe/London"
        fun words(c: VnAnnounceCopy) = copyWords(c, "Den", zone, now, uk)
        val at = now + 3_600_000
        assertEquals("Mon 5 Oct, 09:00: posted in Den.", words(VnAnnounceCopy(at = at, state = "posted", how = "scheduled")))
        assertEquals("Mon 5 Oct, 09:00: posted in Den with Post now, pinned, edited, kept: it has replies.", words(VnAnnounceCopy(at = at, state = "posted", how = "now", pinned = true, edited = 5, note = "kept: it has replies")))
        assertEquals("Mon 5 Oct, 09:00: posted in Den late. Posted, but the bot could not join the channel.", words(VnAnnounceCopy(at = at, state = "posted", how = "late", note = "Posted, but the bot could not join the channel.")))
        assertEquals("Mon 5 Oct, 09:00: not posted in Den. The channel is archived.", words(VnAnnounceCopy(at = at, state = "failed", note = "The channel is archived.")))
        assertEquals("said of the time it was due", "Mon 5 Oct, 08:00: Missed: the server was down.", copyWords(VnAnnounceCopy(at = at, `for` = now, state = "missed", note = "Missed: the server was down."), "", zone, now, uk))
    }

    @Test
    fun postingNowSaysHowManyChannelsItReached() {
        val posted = VnAnnounceCopy(state = "posted")
        val failed = VnAnnounceCopy(state = "failed", note = "The channel is archived.")
        assertEquals("Posted “A”. Its history says where.", postedNowWords("A", listOf(posted)))
        assertEquals("Posted “A” in 1 of 2 channels. Its history says why not in the others.", postedNowWords("A", listOf(posted, failed)))
        assertEquals("Not posted: The channel is archived.", postedNowWords("A", listOf(failed)))
        assertTrue(postNowWords(good.copy(notify = "channel")).body.contains("Everybody in them is notified."))
        assertFalse(postNowWords(good).body.contains("notified"))
    }

    @Test
    fun aSaveSaysWhatElseItDid() {
        val a = Announcement(good, JsonObject(emptyMap()))
        assertEquals("Saved “Movie night”.", savedWords(AnnounceSaved(a, emptyList(), 0)))
        assertEquals("Saved “Movie night”. The last copy was changed in 2 channels. Careful.", savedWords(AnnounceSaved(a, listOf("Careful."), 2)))
        assertEquals("Saved “Movie night”. The last copy was changed in one channel.", savedWords(AnnounceSaved(a, emptyList(), 1), copies = true))
        assertEquals("what was asked for and not done is said", "Saved “Movie night”. No copy was changed: none could be found where it was posted.", savedWords(AnnounceSaved(a, emptyList(), 0), copies = true))
    }

    @Test
    fun linksOnlySomeAppsOpenAreWarnedOf() {
        assertEquals(emptyList<String>(), linkWarnings(good.copy(message = "[a](https://a.test) [b](mailto:a@b.test) at 10:30")))
        val warned = linkWarnings(good.copy(message = "[join](steam://run/1) or mumble://den, [again](Steam://x)"))
        assertEquals(2, warned.size)
        assertTrue(warned[0].startsWith("Links that start mumble:// open only"))
        // A link inside an https link is that page's to open.
        fun kinds(text: String) = linkWarnings(good.copy(message = text)).size
        assertEquals(0, kinds("[Add it](https://apps.example.com/redirect.html?r=obtainium://add/https://example.com/molly)"))
        assertEquals(1, kinds("https://example.com/?r=fdroid://repo obtainium://add/example.com"))
        assertEquals("one whose words are a web link", 1, kinds("[https://example.com](tel:+1234)"))
    }

    // ---- as people will see it

    @Test
    fun thePreviewIsThePostTheBotWouldMake() {
        val post = previewPost(good.copy(notify = "here", card = VnCard(color = "nope", title = "Tonight", image = "http://a.test/a.png", thumb = "https://a.test/t.png", fields = listOf(VnCardField("When", "Eight", true), VnCardField()))), origin)
        assertEquals("@here\nTonight at eight", post.message)
        val card = post.attachments.single()
        assertEquals("Tonight", card.title)
        assertEquals("", card.color)
        assertEquals("a picture no card may show isn't fetched", "", card.imageUrl)
        assertEquals("https://a.test/t.png", card.thumbUrl)
        assertEquals("When", card.fields!!.single().title)
        assertTrue("a colour alone is no card", previewPost(good.copy(card = VnCard(color = "#1c58d9")), origin).attachments.isEmpty())
    }

    @Test
    fun aPhotoIsMadeToFitWithoutBeingStretched() {
        assertEquals(2048 to 1536, sizeWithin(4096, 3072, 2048))
        assertEquals(1536 to 2048, sizeWithin(3072, 4096, 2048))
        assertEquals("never larger", 800 to 600, sizeWithin(800, 600, 2048))
        assertEquals("a strip keeps a side", 720 to 1, sizeWithin(100_000, 5, 720))
    }

    @Test
    fun aPhotoMadeToFitIsAWebpAndSaysSo() {
        val desk = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet/AnnounceDesk.kt") }.first { it.isFile }.readText()
        assertTrue("private const val FIT_TYPE = \"image/webp\"" in desk)
        assertTrue("drawn.compress(Bitmap.CompressFormat.WEBP_LOSSY, FIT_QUALITY, it)" in desk)
        assertTrue("api.uploadAnnouncePicture(bytes, if (fits) made.mime else FIT_TYPE)" in desk)
        // A WebP somebody picked may move: that one isn't made a still of.
        assertTrue("if (info.isAnimated) throw java.io.IOException(" in desk)
    }

    // ---- what is sent

    @Test
    fun whatThisAppDoesNotKnowGoesBackAsItCame() {
        val raw = Json.parseToJsonElement(
            """{"id":"a1","name":"Old","paused":true,"channels":["ch1"],"message":"Hi","card":{"title":"T","sparkle":{"n":1}},"notify":"","schedule":{"kind":"weekly","zone":"UTC","date":"2026-10-05","time":"09:00","weekdays":[1],"skip":["2026-12-25"]},
                "removePrevious":false,"pinNewest":false,"mood":"calm","dueFrom":5,"madeBy":"u1","madeAt":5,"changedBy":"u1","changedAt":6,"next":7,"finished":false,"readyMade":true,"last":{"at":5,"state":"posted"},"channelNames":{"ch1":"Den"}}""",
        ).jsonObject
        val sent = announcementSent(good.copy(id = "a1", name = "New", card = VnCard(title = "T2")), raw)
        assertEquals("New", sent["name"]!!.jsonPrimitive.content)
        assertEquals("calm", sent["mood"]!!.jsonPrimitive.content)
        assertEquals("T2", sent["card"]!!.jsonObject["title"]!!.jsonPrimitive.content)
        assertEquals(raw["card"]!!.jsonObject["sparkle"], sent["card"]!!.jsonObject["sparkle"])
        assertEquals(raw["schedule"]!!.jsonObject["skip"], sent["schedule"]!!.jsonObject["skip"])
        listOf("dueFrom", "madeBy", "madeAt", "changedBy", "changedAt", "next", "finished", "last", "readyMade", "channelNames").forEach { assertFalse(it, it in sent) }
        assertFalse("nothing is made up for a new one", "mood" in announcementSent(good, null))
    }

    @Test
    fun aDraftKnowsWhetherAnythingWasTyped() {
        val draft = AnnounceDraft(good, null)
        assertFalse(draft.changed)
        draft.trouble = "No"
        draft.change { it.copy(message = it.message + "  ") }
        assertFalse("a space at the end is no change", draft.changed)
        assertNull(draft.trouble)
        draft.card { it.copy(title = "T") }
        assertTrue(draft.changed)
        assertFalse(draft.hasCopy)
        assertTrue(AnnounceDraft(good, Announcement(good.copy(last = VnAnnounceCopy(state = "posted")), JsonObject(emptyMap()))).hasCopy)
        assertTrue("one channel failed, and the copies in the others stand", AnnounceDraft(good, Announcement(good.copy(last = VnAnnounceCopy(state = "failed")), JsonObject(emptyMap()))).hasCopy)
    }
}
