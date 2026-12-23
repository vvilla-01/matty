package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the screens say of planned streams and of the titles they are about. */
class PlanLogicTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    // 2026-11-16 is a Monday.
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 11, d, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private val now = at(16, 20)

    private fun plan(id: String, startsAt: Long, userId: String = "alice", joined: List<VnWatcher> = emptyList()) =
        VnPlan(id = id, title = "Heat", startsAt = startsAt, category = "movie", userId = userId, who = userId, joined = joined)

    private fun live(vararg who: String) = who.associateWith { VnPersonFacts(live = "h-$it") } + ("quiet" to VnPersonFacts())

    // ---- which plans ----

    @Test
    fun aPlanStaysListedForThreeHoursAfterItsStart() {
        val started = plan("b", now - 2 * hour - 59 * minute)
        val gone = plan("c", now - 3 * hour)
        val later = plan("a", now + hour)
        val same = plan("z", now + hour)
        assertEquals("soonest first, then by id, as the server lists them", listOf("b", "a", "z"), plansListed(listOf(same, later, gone, started), now).map { it.id })
    }

    @Test
    fun aProfileShowsThatPersonsPlansOnly() {
        val all = listOf(plan("2", now + 2 * hour), plan("1", now + hour), plan("3", now + hour, "bob"), plan("4", now - 4 * hour))
        assertEquals(listOf("1", "2"), plansOf(all, "alice", now).map { it.id })
        assertEquals(emptyList<VnPlan>(), plansOf(all + plan("5", now + hour, ""), "", now))
    }

    // ---- how a plan stands ----

    @Test
    fun aStreamIsOfAPlanOnlyOnceItsTimeHasCome() {
        val people = live("alice", "bob")
        assertNull("on the air tonight says nothing of tomorrow's", planWatchOf(plan("p", now + 1), people, now))
        assertEquals(PlanWatch("h-alice", "alice"), planWatchOf(plan("p", now), people, now))
    }

    @Test
    fun theHostsStreamComesFirstThenWhoeverIsInAndOn() {
        val joined = listOf(VnWatcher("quiet", "quiet"), VnWatcher("bob", "Bob"), VnWatcher("cat", "Cat"))
        assertEquals("alice", planWatchOf(plan("p", now, joined = joined), live("alice", "bob"), now)?.who)
        assertEquals(PlanWatch("h-bob", "Bob"), planWatchOf(plan("p", now, joined = joined), live("bob", "cat"), now))
        assertNull(planWatchOf(plan("p", now, joined = joined), live(), now))
        assertNull("nobody is found by an empty id", planWatchOf(plan("p", now, ""), mapOf("" to VnPersonFacts(live = "x")), now))
        assertNull(planWatchOf(plan("p", now).copy(joined = null), live("bob"), now))
    }

    @Test
    fun aPostedPlanSaysHowItStands() {
        val id = "00000000000000d4"
        fun card(startsAt: Long, snap: VnSnapshot?) = planCardOf(id, startsAt, snap, now)
        val upcoming = plan(id, now + hour)
        assertEquals(PlanCard(PlanState.Waiting, null, now), card(now, null))
        // The start as it now is, not as the post has it.
        assertEquals(PlanCard(PlanState.Upcoming, upcoming, now + hour), card(now - 5 * day, VnSnapshot(schedule = listOf(upcoming), people = live("alice"))))
        assertEquals(PlanState.Due, card(now, VnSnapshot(schedule = listOf(plan(id, now - 1)))).state)
        val on = card(now, VnSnapshot(schedule = listOf(plan(id, now - 1)), people = live("alice")))
        assertEquals(PlanState.Live, on.state)
        assertEquals("h-alice", on.watch?.handle)
        // Off the list: past its three hours it has been, before that somebody took it down.
        assertEquals(PlanState.Ended, card(now - 3 * hour, VnSnapshot()).state)
        assertEquals(PlanState.Cancelled, card(now - 3 * hour + 1, VnSnapshot()).state)
        assertEquals("This stream has been and gone.", planCardSentence(PlanState.Ended))
        assertEquals("This plan was cancelled.", planCardSentence(PlanState.Cancelled))
        listOf(PlanState.Upcoming, PlanState.Due, PlanState.Live).forEach { assertNull(planCardSentence(it)) }
    }

    @Test
    fun onlyThePluginsOwnIdsAreLookedFor() {
        assertTrue(isPlanId("00000000000000d4"))
        listOf("", "d4", "00000000000000D4", "00000000000000d4 ", "../../etc/passwd00").forEach { assertFalse(it, isPlanId(it)) }
    }

    @Test
    fun whatMayBeDoneWithAPlan() {
        assertEquals(PlanTools(change = true, cancel = true, share = true), planToolsOf(mine = true, admin = false, linked = true))
        assertEquals("unlinked since: it can still be taken down", PlanTools(change = false, cancel = true, share = false), planToolsOf(mine = true, admin = false, linked = false))
        assertEquals("an admin cancels anybody's and changes nobody's", PlanTools(change = false, cancel = true, share = true), planToolsOf(mine = false, admin = true, linked = true))
        assertEquals(PlanTools(change = false, cancel = false, share = true), planToolsOf(mine = false, admin = false, linked = true))
        assertFalse(planToolsOf(mine = false, admin = false, linked = false).any)
    }

    // ---- words ----

    @Test
    fun aPlanSaysHowSoonItIs() {
        fun lead(startsAt: Long, live: Boolean = false) = planLead(startsAt, now, zone, live)
        assertEquals("Live now", lead(now - hour, live = true))
        assertEquals("Due now", lead(now - hour))
        assertEquals("Due now", lead(now))
        assertEquals("Starting now", lead(now + 20_000))
        assertEquals("In 40 min", lead(now + 40 * minute))
        assertEquals("In 1 hour", lead(now + 60 * minute))
        assertEquals("In 3 hours", lead(now + 3 * hour + 10 * minute))
        assertEquals("after midnight, and still soon enough to be counted in hours", "In 4 hours", lead(now + 239 * minute))
        assertEquals("Tomorrow", lead(now + 240 * minute))
        assertEquals("Tomorrow", lead(at(17, 21)))
    }

    @Test
    fun aDateSaysHowFarOffItIs() {
        fun away(startsAt: Long, from: Long = now) = planAway(startsAt, from, zone)
        assertEquals("due now", away(now - hour))
        assertEquals("due now", away(now + 20_000))
        assertEquals("in 40 min", away(now + 40 * minute))
        assertEquals("in 1 hour", away(now + hour))
        assertEquals("in 11 hours", away(at(16, 20), at(16, 9)))
        assertEquals("tomorrow", away(at(17, 21)))
        assertEquals("in 3 days", away(at(19, 1)))
        assertTrue(startNote(at(19, 1), now, zone).startsWith("Starts in 3 days, by this phone's clock."))
        assertTrue(startNote(now - hour, now, zone).startsWith("Its time has come."))
    }

    @Test
    fun whoIsInBesideTheHost() {
        val people = listOf("Bob", "Erin", "Cat", "Dan").map { VnWatcher(it, it) }
        assertEquals("", planCompany(emptyList()))
        assertEquals("with Bob", planCompany(people.take(1)))
        assertEquals("with Bob and Erin", planCompany(people.take(2)))
        assertEquals("with Bob and 3 others", planCompany(people))
    }

    @Test
    fun cancellingSaysWhomItLetsDown() {
        val p = plan("p", now, joined = listOf(VnWatcher("bob", "Bob")))
        assertEquals("“Heat” (Mon Nov 16, 20:00) goes from the list for everybody. Bob has joined it.", cancelPlanWords(p, "Mon Nov 16, 20:00", mine = true))
        assertEquals("“Heat” (now) goes from the list for everybody. alice planned it.", cancelPlanWords(p.copy(joined = null), "now", mine = false))
        assertTrue(cancelPlanWords(p.copy(joined = List(3) { VnWatcher("$it", "P$it") }), "now", mine = true).endsWith("P0 and 2 others have joined it."))
    }

    @Test
    fun sharingAgainWithinAMinutePostsNothingNew() {
        assertEquals("Shared to Films", planSharedWords("Films", repeat = false, stillThere = true))
        assertEquals("Already shared to Films a moment ago", planSharedWords("Films", repeat = true, stillThere = true))
        assertTrue("the earlier post was deleted", "again in a minute" in planSharedWords("Films", repeat = true, stillThere = false))
    }

    // ---- when ----

    @Test
    fun aNewPlanStartsOutAnHourAheadOnTheHalfHour() {
        assertEquals(at(16, 21), defaultStart(at(16, 20), zone))
        assertEquals(at(16, 21, 30), defaultStart(at(16, 20, 1), zone))
        assertEquals(at(16, 22), defaultStart(at(16, 20, 31), zone))
        assertEquals("into the next day", at(17, 0, 30), defaultStart(at(16, 23, 10), zone))
        assertEquals("seconds don't push it on", at(16, 21), defaultStart(at(16, 20) + 30_000, zone))
        // Half hours are the zone's own: Nepal is 5:45 ahead.
        val nepal = ZoneId.of("Asia/Kathmandu")
        assertEquals(0, timeOf(defaultStart(now, nepal), nepal).minute % 30)
    }

    @Test
    fun theClockOnTheWallIsWhatWasPicked() {
        // 2026-03-29: Madrid's clocks go from 02:00 to 03:00; the day is 23 hours long.
        val spring = LocalDate.of(2026, 3, 29)
        assertEquals(LocalTime.of(20, 0), timeOf(instantOf(spring, LocalTime.of(20, 0), zone), zone))
        assertEquals("a time that was skipped is the next there is", LocalTime.of(3, 30), timeOf(instantOf(spring, LocalTime.of(2, 30), zone), zone))
        // 2026-10-25 has 25 hours.
        val autumn = LocalDate.of(2026, 10, 25)
        assertEquals(LocalTime.of(20, 0), timeOf(instantOf(autumn, LocalTime.of(20, 0), zone), zone))
        assertEquals(autumn, dayOf(instantOf(autumn, LocalTime.of(23, 59), zone), zone))
    }

    @Test
    fun theDatePickersDaysAreTheSameWhereverThePhoneIs() {
        val d = LocalDate.of(2026, 11, 16)
        assertEquals(d, pickerDay(pickerMillis(d)))
        assertEquals(0, pickerMillis(d) % day)
        val days = planDays(now, zone)
        assertEquals(LocalDate.of(2026, 11, 16), days.start)
        assertEquals(LocalDate.of(2027, 2, 14), days.endInclusive)
    }

    @Test
    fun aStartIsAheadAndWithinReach() {
        assertNull(startTrouble(now + hour, null, now))
        assertNotNull("in this very minute", startTrouble(now + 59_000, null, now))
        assertNotNull(startTrouble(now - 1, null, now))
        assertNull(startTrouble(now + 90 * day, null, now))
        assertNotNull(startTrouble(now + 90 * day + 1, null, now))
        // A plan under way keeps its time while its title is put right, and can't be moved to another past one.
        assertNull(startTrouble(now - hour, now - hour, now))
        assertNotNull(startTrouble(now - hour, now - 2 * hour, now))
    }

    // ---- titles ----

    @Test
    fun titlesAreCutAsThePluginCutsThem() {
        assertEquals(80, cutTitle("a".repeat(200)).length)
        // Eighty characters, not eighty halves of one: an emoji is never cut in two.
        val cut = cutTitle("🎬".repeat(90))
        assertEquals(80, cut.codePointCount(0, cut.length))
        assertEquals("one line", cutTitle("one\nline"))
        assertEquals("a space at the end is still being typed", "Heat ", cutTitle("Heat "))
    }

    @Test
    fun onlyWordsWorthLookingUpAreAskedFor() {
        assertNull(titleQuery(""))
        assertNull(titleQuery(" h "))
        assertEquals("he", titleQuery("he"))
        assertEquals("the big sleep", titleQuery("  the  big\tsleep "))
        assertNull("one emoji is one character", titleQuery("🎬"))
    }

    @Test
    fun whatIsLookedUpFollowsTheKindAndTheServer() {
        assertEquals("a plugin that doesn't say is asked", "movie", lookupKind("movie", null))
        assertNull(lookupKind("", null))
        val games = VnLookups(movies = false, games = true)
        assertNull(lookupKind("movie", games))
        assertEquals("game", lookupKind("game", games))
        assertNull(lookupKind("game", VnLookups(movies = true)))
    }

    @Test
    fun aSeriesGoesWithAMovieAndAGameWithAGame() {
        assertTrue(titleFits("movie", "movie") && titleFits("tv", "movie") && titleFits("game", "game"))
        assertFalse(titleFits("tv", "game") || titleFits("game", "movie") || titleFits("movie", "") || titleFits("", "movie"))
    }

    @Test
    fun aTitleInALine() {
        assertEquals("Heat · 1995 · Movie", titleLine(VnMedia(title = "Heat", year = "1995", kind = "movie")))
        assertEquals("Heat", titleLine(VnMedia(title = "Heat")))
        assertEquals("TV series · 2008", foundLine(VnTitle("tmdb:tv:1396", "tv", "Breaking Bad", "2008", "TV series")))
        assertEquals("IGDB asks to be named", "Game · 2026 · IGDB", foundLine(VnTitle("igdb:1", "game", "x", "2026")))
        assertEquals("Playing ELDEN RING", onNowWords(VnNowPlaying("game", "ELDEN RING")))
        assertEquals("Watching Heat", onNowWords(VnNowPlaying("movie", "Heat")))
    }

    @Test
    fun aTitlesLinkLeadsOnlyWhereThePluginsDo() {
        assertEquals(TitleLink("IMDb", "https://www.imdb.com/title/tt0113277/"), titleLinkOf("https://www.imdb.com/title/tt0113277/"))
        assertEquals("TMDB", titleLinkOf("https://www.themoviedb.org/tv/1396")?.name)
        assertEquals("Steam", titleLinkOf("https://store.steampowered.com/app/1245620/")?.name)
        assertEquals("IGDB", titleLinkOf("https://www.igdb.com/games/elden-ring")?.name)
        listOf(
            "", "https://www.imdb.com/title/", "http://www.imdb.com/title/tt1", "https://www.imdb.com.evil.test/title/tt1", "https://evil.test/https://www.imdb.com/title/tt1",
            "javascript:alert(1)", "https://www.imdb.com/title/tt1\nhttps://evil.test", "https://store.steampowered.com/login/",
        ).forEach { assertNull(it, titleLinkOf(it)) }
    }

    @Test
    fun theDetailsNameTheTitleOnlyWhenThePlanIsCalledSomethingElse() {
        val heat = VnMedia(ref = "tmdb:movie:949", kind = "movie", title = "Heat", year = "1995", facts = "2 h 50 min · Crime", overview = "A crew.", link = "https://www.imdb.com/title/tt0113277/", source = "TMDB")
        val same = titleDetails("heat ", "movie", heat)
        assertEquals("", same.about)
        assertEquals("Movie · 1995", same.kind)
        assertEquals("IMDb", same.link?.name)
        val own = titleDetails("Friday film", "movie", heat)
        assertEquals("Friday film" to "Heat", own.headline to own.about)
        val plain = titleDetails("Arma co-op", "game", null)
        assertEquals(TitleDetails("Arma co-op", "Game", "", "", "", null, "", "", "game"), plain)
        assertNull("a link elsewhere is no link", titleDetails("x", "movie", heat.copy(link = "https://evil.test/")).link)
    }

    @Test
    fun whatTheSearchSaysOfItsSources() {
        val none = VnTitles()
        val one = VnTitles(listOf(VnTitle("steam:1", "game", "Heat")))
        val both = VnLookups(movies = true, games = true, igdb = true)
        assertEquals("Movies and shows on TMDB", titlesHead("movie", null))
        assertEquals("Games on Steam and IGDB", titlesHead("game", both))
        assertEquals("Games on Steam", titlesHead("game", both.copy(igdb = false)))
        assertEquals("Games", titlesHead("game", null))
        assertEquals("Nothing on TMDB called “xyz”.", titlesNote("movie", "xyz", none, both))
        assertEquals("Nothing on Steam or IGDB called “xyz”.", titlesNote("game", "xyz", none, both))
        assertEquals("Nothing on Steam called “xyz”, and IGDB did not answer just now.", titlesNote("game", "xyz", none.copy(incomplete = "IGDB"), both))
        assertEquals("Steam did not answer just now, so these are from IGDB alone.", titlesNote("game", "heat", one.copy(incomplete = "Steam"), both))
        assertNull(titlesNote("game", "heat", one, both))
    }

    @Test
    fun theTypedPartOfAMatchIsMarked() {
        assertEquals(4..7, matchIn("The Heat", "heat"))
        assertNull(matchIn("Heat", "cold"))
        assertNull(matchIn("Heat", ""))
    }

    @Test
    fun theRowAboutTheReadersOwnStream() {
        val heat = VnNowPlaying("movie", "Heat")
        assertEquals("Watching Heat", onNowRowWords(OnNowRead(known = true, said = heat), null, live = false).title)
        assertTrue(onNowRowWords(OnNowRead(known = true, said = heat), null, live = false).hint.startsWith("Shows once you are live"))
        assertEquals("a plan of theirs speaks for the stream", "From your plan. Tap to say something else.", onNowRowWords(OnNowRead(known = true), heat, live = true).hint)
        assertEquals("Say what's on", onNowRowWords(OnNowRead(known = true), null, live = true).title)
        val failed = onNowRowWords(OnNowRead(trouble = "Couldn't read what's on. Couldn't reach Acme."), null, live = false)
        assertTrue(failed.retry)
        assertEquals("Couldn't read what's on. Couldn't reach Acme. Tap to try again.", failed.hint)
        // An answer in hand outlives a later read that failed.
        assertFalse(onNowRowWords(OnNowRead(known = true, said = heat, trouble = "x"), null, live = true).retry)
    }

    // ---- the drafts ----

    @Test
    fun aDraftKeepsItsTitleOnlyWhileTheKindFits() {
        val d = PlanDraft(null, now + hour)
        assertFalse(d.changed)
        d.choose("movie")
        d.type("hea")
        d.pick(VnTitle("tmdb:movie:949", "movie", "Heat", "1995"))
        assertEquals("Heat", d.title)
        d.type("Heat, together")
        assertNotNull("the words may be the reader's own beside the title", d.picked)
        d.choose("game")
        assertNull(d.picked)
        assertEquals("Heat, together", d.title)
        d.choose("game")
        assertEquals("pressed again, no kind is said", "", d.category)
        assertTrue(d.changed)
    }

    @Test
    fun aPlanBeingChangedOpensAsItIs() {
        val media = VnMedia(ref = "tmdb:movie:949", kind = "movie", title = "Heat", year = "1995")
        val p = plan("p", now - hour).copy(media = media)
        val d = PlanDraft(p, p.startsAt)
        assertFalse(d.changed)
        assertEquals("tmdb:movie:949", d.picked?.ref)
        assertTrue("nothing is looked up until something is typed", d.ownWords)
        assertNull("its time has passed, and stands", d.missing(now))
        d.startAt(now - 1)
        assertNotNull(d.missing(now))
        d.startAt(now + hour)
        assertTrue(d.changed)
        assertNull(d.missing(now))
        d.type(" ")
        assertEquals("Say what you are streaming first.", d.missing(now))
        d.unlink()
        assertNull(d.picked)
    }

    @Test
    fun whatWasTypedIsThereAgainAfterSomethingElseTookTheScreen() {
        val aside = DraftsAside()
        val new = PlanDraft(null, now + hour)
        aside.put(new)
        assertNull("nothing was typed", aside.plan(null))
        new.type("Heat, together")
        aside.put(new)
        val p = plan("p", now + hour)
        assertNull("another plan is not that one", aside.plan(p))
        assertSame(new, aside.plan(null))
        assertNull("once", aside.plan(null))

        val change = PlanDraft(p, p.startsAt).apply { type("Heat, again") }
        aside.put(change)
        assertNull(aside.plan(null))
        assertSame("the plan as the list has it by now", change, aside.plan(p.copy(joined = emptyList())))

        // One that was on its way when the screen was taken, and got there.
        aside.put(change)
        aside.saved(change)
        assertNull(aside.plan(p))
        new.saved = p
        aside.put(new)
        assertNull("saved, and only sharing it was left", aside.plan(null))

        val heat = VnNowPlaying("movie", "Heat")
        val said = OnNowDraft(heat).apply { type("Heat 2") }
        aside.put(said)
        assertNull("something else was said meanwhile", aside.onNow(null))
        assertSame(said, aside.onNow(heat))
        aside.put(said)
        aside.clear()
        assertNull("another server's by now", aside.onNow(heat))
    }

    @Test
    fun whatIsOnNeedsItsKind() {
        val d = OnNowDraft(null)
        assertEquals("Choose what kind it is first.", d.missing())
        d.choose("game")
        assertEquals("Say what is on first.", d.missing())
        d.type("ELDEN RING")
        assertNull(d.missing())
        assertFalse(d.ownWords)
        d.keepWords()
        assertTrue(d.ownWords)
        d.type("ELDEN RING 2")
        assertFalse("other words are looked up again", d.ownWords)
    }
}
