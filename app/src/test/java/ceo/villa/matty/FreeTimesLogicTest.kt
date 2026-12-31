package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

/** What Plans says of when everybody is free: the words of the plugin's contract, the same in every client. */
class FreeTimesLogicTest {
    private val before = Locale.getDefault() to TimeZone.getDefault()
    private val zone = ZoneId.of("Europe/London")
    private val me = "uid-me"
    private val people = listOf("alice" to "Alice", "bob" to "Bob", "carol" to "Carol", "dave" to "Dave", "erin" to "Erin").map { (id, who) -> VnFreePerson("uid-$id", who) } + VnFreePerson(me, "Victor")

    @Before
    fun inLondon() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
    }

    @After
    fun asBefore() {
        Locale.setDefault(before.first)
        TimeZone.setDefault(before.second)
    }

    // 2027-01-01 is a Friday, and winter: London's clock is UTC's.
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2027, 1, d, h, m, 0, 0, zone).toInstant().toEpochMilli()
    private fun ids(vararg who: String) = who.map { "uid-$it" }
    private fun clocks(vararg of: Pair<String, Int>) = of.map { (who, offset) -> VnFreeClock("uid-$who", offset) }
    private fun best(d: Int, h: Int = 20, out: List<String> = emptyList()) = VnFreeStart(at(d, h), at(d, h - 3), at(d, h + 2), out)
    private fun days(vararg best: VnFreeStart?) = best.mapIndexed { i, b -> VnFreeDay(LocalDate.of(2027, 1, 1).plusDays(i.toLong()).toString(), b) }

    // ---- the words ----

    @Test
    fun aSuggestedTimeSaysWhoItSuits() {
        assertEquals("Everyone’s free", suitsWords(emptyList(), people, me))
        assertEquals("All but Bob", suitsWords(ids("bob"), people, me))
        assertEquals("All but Bob and Erin", suitsWords(ids("bob", "erin"), people, me))
        assertEquals("the reader is last", "All but Bob and you", suitsWords(ids("me", "bob"), people, me))
        assertEquals("All but you", suitsWords(ids("me"), people, me))
        assertEquals("3 of 6 free", suitsWords(ids("bob", "erin", "me"), people, me))
    }

    @Test
    fun aChosenTimeSaysWhoIsNotFree() {
        assertEquals("Everyone’s free then", askedWords(emptyList(), people, me))
        assertEquals("Bob isn’t free then", askedWords(ids("bob"), people, me))
        assertEquals("You aren’t free then", askedWords(ids("me"), people, me))
        assertEquals("Bob and you aren’t free then", askedWords(ids("me", "bob"), people, me))
        assertEquals("Bob and Erin aren’t free then", askedWords(ids("bob", "erin"), people, me))
        assertEquals("3 of 6 aren’t free then", askedWords(ids("bob", "erin", "me"), people, me))
        assertEquals("Nobody’s free then", askedWords(people.map { it.userId }, people, me))
        assertEquals("two of two are all of them", "Nobody’s free then", askedWords(ids("alice", "bob"), people.take(2), me))
    }

    @Test
    fun whoIsCountedIsSaidOnceThereAreTwo() {
        fun of(vararg who: String, days: List<VnFreeDay> = days(best(1))) = countingWords(VnFreeTimes(who.map { id -> people.first { it.userId == "uid-$id" } }, days), me)
        assertEquals("", of())
        assertEquals("", of("bob"))
        assertEquals("the reader is last", "The best time each day for Bob and you", of("me", "bob"))
        assertEquals("The best time each day for Bob, Carol and you", of("bob", "carol", "me"))
        assertEquals("a reader who isn't counted", "The best time each day for Alice, Bob and Carol", of("alice", "bob", "carol"))
        assertEquals("The best time each day for 4 people", of("alice", "bob", "carol", "me"))
        assertEquals("no day has a time", "Added so far: Bob and Carol", of("bob", "carol", days = days(null, null)))
        assertEquals("Added so far: 4 people", of("alice", "bob", "carol", "me", days = days(null)))
    }

    @Test
    fun aReaderWhoIsNotCountedIsToldSo() {
        val none = days(null, null)
        assertEquals("You’re not counted yet.", notCountedWords(VnFreeTimes(people.take(2), days(best(1))), me))
        assertEquals("also with no time to show", "You’re not counted yet.", notCountedWords(VnFreeTimes(people.take(2), none), me))
        assertEquals("Nobody has added their free times yet.", notCountedWords(VnFreeTimes(days = none), me))
        assertEquals("Only Bob has added free times so far.", notCountedWords(VnFreeTimes(listOf(VnFreePerson("uid-bob", "Bob")), none), me))
    }

    @Test
    fun aNameIsWrittenAsItIs() {
        val lower = listOf(VnFreePerson("uid-bob", "bob"), VnFreePerson("uid-x", ""), VnFreePerson(me, "victor"))
        assertEquals("bob isn’t free then", askedWords(ids("bob"), lower, me))
        assertEquals("somebody without a name", "All but Somebody", suitsWords(ids("x"), lower, me))
        assertEquals("somebody the answer leaves out", "All but Somebody", suitsWords(ids("gone"), lower, me))
    }

    @Test
    fun holidaysAreNamedUpToTwo() {
        assertEquals("", holidayWords(emptyList(), people, me))
        assertEquals("Bob is on holiday", holidayWords(ids("bob"), people, me))
        assertEquals("You’re on holiday", holidayWords(ids("me"), people, me))
        assertEquals("Bob and Erin are on holiday", holidayWords(ids("bob", "erin"), people, me))
        assertEquals("Bob and you are on holiday", holidayWords(ids("me", "bob"), people, me))
        assertEquals("3 people are on holiday", holidayWords(ids("bob", "erin", "me"), people, me))
    }

    @Test
    fun otherClocksAreSaidEarliestFirstWithTheDayWhereItIsAnother() {
        assertEquals("", clocksWords(at(1, 20), emptyList(), people, me, zone))
        assertEquals("15:00 for Erin · 21:00 for Bob and Carol", clocksWords(at(1, 20), clocks("bob" to 60, "erin" to -300, "carol" to 60), people, me, zone))
        assertEquals("the day after there", "05:00 Sat for Dave", clocksWords(at(1, 20), clocks("dave" to 540), people, me, zone))
        assertEquals("the day before there", "20:30 Thu for Erin", clocksWords(at(1, 1), clocks("erin" to -270), people, me, zone))
        assertEquals("by what they read, not by the hour", "20:00 Thu for Erin · 02:00 for Bob", clocksWords(at(1, 1), clocks("bob" to 60, "erin" to -300), people, me, zone))
    }

    @Test
    fun threeClocksAreSaidAndTheRestAreCounted() {
        val five = clocks("alice" to -300, "bob" to 60, "carol" to 120, "dave" to 540, "erin" to 600)
        assertEquals("15:00 for Alice · 21:00 for Bob · 22:00 for Carol · and 2 more", clocksWords(at(1, 20), five, people, me, zone))
        assertEquals("15:00 for Alice · 21:00 for Bob · 22:00 for Carol", clocksWords(at(1, 20), five.take(3), people, me, zone))
        assertEquals("three on one clock too", "21:00 for 3 people", clocksWords(at(1, 20), clocks("bob" to 60, "carol" to 60, "erin" to 60), people, me, zone))
    }

    @Test
    fun aClockThatCannotBeIsLeftOut() {
        assertEquals("02:00 for Erin · 14:00 Sat for Bob", clocksWords(at(1, 20), clocks("bob" to 1080, "carol" to 1081, "dave" to 40_000_000, "erin" to -1080, "alice" to -1081), people, me, zone))
    }

    @Test
    fun aHolidayThatIsAllThereIsToSayIsSaidOnce() {
        fun line(out: List<String>, holiday: List<String>, of: List<VnFreePerson> = people) =
            askedLine(VnFreeTimes(of, asked = VnFreeAsked(at(1, 20), out, holiday, clocks("dave" to 60))), me, zone)
        assertEquals(AskedLine("Bob is on holiday then", "21:00 for Dave"), line(ids("bob"), ids("bob")))
        assertEquals(AskedLine("You’re on holiday then", "21:00 for Dave"), line(ids("me"), ids("me")))
        assertEquals(AskedLine("Bob and you are on holiday then", "21:00 for Dave"), line(ids("bob", "me"), ids("bob", "me")))
        assertEquals(AskedLine("Bob and Erin aren’t free then", "Bob is on holiday · 21:00 for Dave"), line(ids("bob", "erin"), ids("bob")))
        assertEquals(AskedLine("3 of 6 aren’t free then", "3 people are on holiday · 21:00 for Dave"), line(ids("bob", "erin", "me"), ids("bob", "erin", "me")))
        assertEquals(AskedLine("Nobody’s free then", "Alice and Bob are on holiday · 21:00 for Somebody"), line(ids("alice", "bob"), ids("alice", "bob"), people.take(2)))
    }

    @Test
    fun theQuietLineHoldsTheHolidayAndThenTheClocks() {
        assertEquals("Bob is on holiday · 21:00 for Erin", asideWords(at(1, 20), ids("bob"), clocks("erin" to 60), people, me, zone))
        assertEquals("Bob is on holiday", asideWords(at(1, 20), ids("bob"), emptyList(), people, me, zone))
        assertEquals("", asideWords(at(1, 20), emptyList(), emptyList(), people, me, zone))
    }

    @Test
    fun withoutDaysToShowThereIsOneSentence() {
        val none = days(null, null)
        assertEquals("Nobody has added their free times yet.", insteadOfDays(VnFreeTimes(days = none), me))
        assertEquals("Only you have added your free times so far.", insteadOfDays(VnFreeTimes(listOf(VnFreePerson(me, "Victor")), none), me))
        assertEquals("Only Bob has added free times so far.", insteadOfDays(VnFreeTimes(listOf(VnFreePerson("uid-bob", "Bob")), none), me))
        assertEquals("No time in the next two weeks suits enough people.", insteadOfDays(VnFreeTimes(people, none), me))
        assertNull(insteadOfDays(VnFreeTimes(people, days(null, best(2))), me))
    }

    // ---- the plan editor ----

    @Test
    fun theChosenTimeHasItsLineOnceThereIsSomebodyToCompareWith() {
        val asked = VnFreeAsked(at(1, 20), ids("bob"), clocks = clocks("bob" to 60))
        assertEquals(AskedLine("Bob isn’t free then", "21:00 for Bob"), askedLine(VnFreeTimes(people, asked = asked), me, zone))
        assertNull("one alone", askedLine(VnFreeTimes(people.take(1), asked = asked), me, zone))
        assertNull("too far ahead for an answer", askedLine(VnFreeTimes(people), me, zone))
    }

    @Test
    fun aBetterTimeSaysItsDayAsTheAppDoes() {
        val now = at(1, 12)
        assertEquals("Today 20:00 · Everyone’s free", betterWords(best(1), people, me, now, zone))
        assertEquals("Tomorrow 20:00 · All but Bob", betterWords(best(2, out = ids("bob")), people, me, now, zone))
        assertEquals("Sun 19:00 · 3 of 6 free", betterWords(best(3, 19, ids("bob", "erin", "me")), people, me, now, zone))
    }

    @Test
    fun takingTheBetterTimeSaysWhatIsAlreadyKnownOfIt() {
        val better = VnFreeStart(at(2, 20), at(2, 18), at(3, 0), ids("bob"), ids("bob"), clocks("bob" to 60))
        val free = taken(VnFreeTimes(people, asked = VnFreeAsked(at(1, 20), ids("bob", "erin"), better = better)), better)
        assertEquals(VnFreeAsked(at(2, 20), ids("bob"), ids("bob"), clocks("bob" to 60)), free.asked)
        assertEquals("Bob is on holiday then", askedLine(free, me, zone)?.words)
    }

    // ---- the two weeks ----

    @Test
    fun aDayIsDrawnAndSaidByItsBestTime() {
        val cells = dayCells(VnFreeTimes(people, days(null, best(2), best(3, 19, ids("bob")))), me)
        assertEquals(DayCell("2027-01-01", "1", "", DayLook.None, "Friday January 1, no good time"), cells[0])
        assertEquals(DayCell("2027-01-02", "2", "20:00", DayLook.Everyone, "Saturday January 2, 20:00, everyone’s free"), cells[1])
        assertEquals(DayCell("2027-01-03", "3", "19:00", DayLook.Most, "Sunday January 3, 19:00, all but Bob"), cells[2])
    }

    @Test
    fun thereAreTwoWeeksOfThemHoweverManyWereSent() {
        assertEquals(14, dayCells(VnFreeTimes(people, days(*arrayOfNulls<VnFreeStart>(200))), me).size)
    }

    @Test
    fun theNamesBeginWithToday() {
        val fortnight = days(*arrayOfNulls<VnFreeStart>(14))
        assertEquals(listOf("Fri", "Sat", "Sun", "Mon", "Tue", "Wed", "Thu"), dayNames(VnFreeTimes(days = fortnight), Locale.UK))
    }

    @Test
    fun theDayShownIsTheOneChosenWhileItHasATime() {
        val free = VnFreeTimes(people, days(best(1), null, best(3)), pick = "2027-01-03")
        assertEquals("the server's pick at first", "2027-01-03", dayShownOf(free, null)?.date)
        assertEquals("2027-01-01", dayShownOf(free, "2027-01-01")?.date)
        assertEquals("one that no longer suits", "2027-01-03", dayShownOf(free, "2027-01-02")?.date)
        assertEquals("one that has passed", "2027-01-03", dayShownOf(free, "2026-12-31")?.date)
        assertEquals("no pick", "2027-01-01", dayShownOf(free.copy(pick = ""), null)?.date)
        assertNull(dayShownOf(VnFreeTimes(people, days(null)), null))
    }

    @Test
    fun theChosenDayHasItsTimeAndTheStretchAroundIt() {
        val b = VnFreeStart(at(1, 20), at(1, 17), at(2, 0))
        assertEquals("Fri Jan 1, 20:00", bestWhen(b.start, zone))
        assertEquals("17:00 to 00:00", stretchWords(b))
    }

    @Test
    fun onATwelveHourClockAFullHourIsShort() {
        assertEquals("9 PM", shortClock("9:00 PM"))
        assertEquals("the space the phone writes", "12\u202fAM", shortClock("12:00\u202fAM"))
        assertEquals("9:30 PM", shortClock("9:30 PM"))
        assertEquals("a 24 hour clock stays whole", "20:00", shortClock("20:00"))
        assertEquals("", shortClock(""))
    }

    @Test
    fun whatWasReadPassesWithItsTimesAndItsDay() {
        val free = VnFreeTimes(people, days(best(1), best(2)))
        assertFalse(freeTimesPassed(free, at(1, 19, 59), zone))
        assertTrue("its time has come", freeTimesPassed(free, at(1, 20), zone))
        assertTrue("it is another day", freeTimesPassed(VnFreeTimes(people, days(null, best(2))), at(2, 0), zone))
        assertFalse("nothing to pass", freeTimesPassed(VnFreeTimes(), at(1, 0), zone))
    }

    @Test
    fun theyAreForThoseWhoMayJoinWhereTheServerHasThem() {
        val ref = VnSnapshot(freeTimes = VnFreeTimesRef("0"))
        assertTrue(freeTimesOffered(VnAccess(access = "linked"), ref))
        assertTrue(freeTimesOffered(VnAccess(access = "letIn", can = listOf("watch", "join")), ref))
        assertFalse(freeTimesOffered(VnAccess(access = "letIn", can = listOf("watch")), ref))
        assertFalse(freeTimesOffered(VnAccess(access = "locked"), ref))
        assertFalse(freeTimesOffered(null, ref))
        assertFalse("an older plugin", freeTimesOffered(VnAccess(access = "linked"), VnSnapshot()))
        assertFalse(freeTimesOffered(VnAccess(access = "linked"), null))
    }

    /** The contract's own example, for a reader in Chicago, from its first word to its last. */
    @Test
    fun theContractsExampleReadsAsItShould() {
        val free = Json.decodeFromString(VnFreeTimes.serializer(), checkNotNull(javaClass.getResource("/villanet/free-times.json")).readText())
        val chicago = ZoneId.of("America/Chicago")
        TimeZone.setDefault(TimeZone.getTimeZone(chicago))
        assertNull(insteadOfDays(free, me))
        assertEquals(14, dayCells(free, me).size)
        assertEquals("The best time each day for Bob, Carol and Dave", countingWords(free, me))
        assertEquals("Monday October 5, 17:30, everyone’s free", dayCells(free, me)[0].said)
        assertEquals("Wednesday October 7, 22:00, all but Bob" to DayLook.Most, dayCells(free, me)[2].let { it.said to it.look })
        val pick = checkNotNull(dayShownOf(free, null)?.best)
        assertEquals("Mon Oct 5, 17:30", bestWhen(pick.start, chicago))
        assertEquals("17:00 to 20:30", stretchWords(pick))
        assertEquals("18:30 for Carol · 23:30 for Bob", asideWords(pick.start, pick.holiday, pick.clocks, free.people, me, chicago))
        assertEquals("Carol is on holiday · 23:00 for Bob", free.days[12].best?.let { asideWords(it.start, it.holiday, it.clocks, free.people, me, chicago) })
        assertEquals(AskedLine("Bob and Carol aren’t free then", "21:00 for Carol · 02:00 Thu for Bob"), askedLine(free, me, chicago))
        assertEquals("one of them reading it", "Bob and you aren’t free then", askedLine(free, "uid-carol", chicago)?.words)
        assertEquals("Tue 18:30 · Everyone’s free", betterWords(checkNotNull(free.asked?.better), free.people, me, checkNotNull(free.asked).start - 5 * 86_400_000L, chicago))
    }
}
