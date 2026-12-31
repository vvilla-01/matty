package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

/** The reader's own free times and holidays, as their page has them. The week itself is [FreeWeekTest]'s. */
class HoursLogicTest {
    private val before = Locale.getDefault() to TimeZone.getDefault()

    @Before
    fun inLondon() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"))
    }

    @After
    fun asBefore() {
        Locale.setDefault(before.first)
        TimeZone.setDefault(before.second)
    }

    private val week = VnShift(listOf(1, 2, 3, 4, 5), "09:00", "17:00")
    private val saved = VnHours(set = true, zone = "America/Chicago", shifts = listOf(week), off = listOf(VnDaysOff("2027-01-04", "2027-01-08")), savedAt = 5)
    private val today = LocalDate.of(2027, 1, 1)

    // ---- the page ----

    @Test
    fun somebodyNewStartsWithNothingChosenWhereThePhoneIs() {
        val d = HoursDraft(VnHours(), "Europe/London")
        assertEquals(VnHours(zone = "Europe/London", shifts = NEVER_FREE), d.now)
        assertEquals("nothing is saved for them that they haven't said", "Pick at least one time you’re free.", d.needs)
        assertFalse(d.savable)
        assertFalse("and it is left without a question", d.changed)
        d.press(listOf(WeekPart(5, DayPart.Evening)))
        assertTrue(d.savable && d.changed)
        assertNull(d.needs)
        d.press(listOf(WeekPart(5, DayPart.Evening)))
        assertFalse("taken back", d.savable || d.changed)
    }

    @Test
    fun hoursSavedAsWorkHoursAreTheTimesInBetween() {
        val d = HoursDraft(saved, "Europe/London")
        assertNull("they are something already", d.needs)
        d.press(DayPart.entries.map { WeekPart(1, it) })
        assertEquals("one day of them all free", listOf(VnShift(listOf(2, 3, 4, 5), "09:00", "17:00")), d.now.shifts)
        d.press(DayPart.entries.map { WeekPart(1, it) })
        assertEquals("and not at all", listOf(VnShift(listOf(1), "06:00", "02:00"), VnShift(listOf(2, 3, 4, 5), "09:00", "17:00")), d.now.shifts)
    }

    @Test
    fun exactTimesStandInForTheWeekAndGoBackToIt() {
        val d = HoursDraft(VnHours(), "Europe/London")
        d.press(listOf(WeekPart(1, DayPart.Evening), WeekPart(3, DayPart.Evening)))
        val pressed = d.now
        d.openExact()
        assertEquals(listOf(VnShift(listOf(1, 3), "18:00", "02:00")), d.exact)
        assertEquals("opening them changes nothing", pressed, d.now)
        d.times { it.changedAt(0) { row -> row.copy(from = "17:30", to = "23:00") } }
        assertEquals("from 17:30", partWords(FreeWeek.without(d.now.shifts).part(WeekPart(3, DayPart.Afternoon))))
        d.times { it + anotherTime() }
        assertEquals("a new row is on no day yet", NEEDS_DAYS, d.needs)
        assertFalse(d.savable)
        d.times { it.changedAt(1) { null } }
        assertTrue(d.savable)
        d.closeExact()
        assertNull(d.exact)
        assertEquals("until 23:00", partWords(FreeWeek.without(d.now.shifts).part(WeekPart(1, DayPart.Evening))))
    }

    @Test
    fun exactTimesOfNothingBeginWithARowToFillIn() {
        val d = HoursDraft(VnHours(), "Europe/London")
        d.openExact()
        assertEquals(listOf(VnShift(emptyList(), "18:00", "23:00")), d.exact)
        assertEquals(NEEDS_DAYS, d.needs)
        assertFalse("nothing is lost with it", d.changed)
        d.closeExact()
        assertEquals("back at a week with nothing in it", NEEDS_TIMES, d.needs)
        d.openExact()
        d.times { it.changedAt(0) { row -> row.copy(from = "20:00") } }
        assertTrue("times that only want a day are not left without a word", d.changed)
        assertFalse(d.savable)
    }

    @Test
    fun aDayTakenBackLeavesNoNightInTheExactTimes() {
        // Nobody typed the hours from two to six, which are all that is left of it, and nobody was asked about them.
        val d = HoursDraft(saved, "Europe/London")
        d.press(DayPart.entries.map { WeekPart(0, it) })
        d.openExact()
        assertEquals(listOf(VnShift(listOf(1, 2, 3, 4, 5), "06:00", "09:00"), VnShift(listOf(1, 2, 3, 4, 5), "17:00", "02:00"), VnShift(listOf(6), "06:00", "02:00")), d.exact)
        d.closeExact()
        // Every day of it: once to make it all free, and once more to take that back.
        val all = (0..6).flatMap { day -> DayPart.entries.map { WeekPart(day, it) } }
        repeat(2) { d.press(all) }
        d.openExact()
        assertEquals("a row to begin with", listOf(anotherTime()), d.exact)
        assertEquals(NEEDS_DAYS, d.needs)
        assertFalse(d.savable)
    }

    @Test
    fun moreDifferentTimesThanTheServerTakesAreSaidBeforeItHasTo() {
        val d = HoursDraft(VnHours(), "Europe/London")
        d.openExact()
        // Two different times on every day leave three stretches between them that no other day has.
        d.times { (0..6).flatMap { n -> listOf(VnShift(listOf(n), "0${n + 2}:10", "0${n + 2}:20"), VnShift(listOf(n), "1${n}:10", "1${n}:20")) } }
        assertTrue(d.now.shifts.size > SHIFTS_MOST)
        assertEquals("That’s more different times than there’s room for. Use the same times on more days.", d.needs)
        assertFalse(d.savable)
        assertEquals("a row without a day comes first", NEEDS_DAYS, hoursNeed(d.now, listOf(anotherTime())))
    }

    @Test
    fun savedHoursAreSavedAgainOnlyWhenTheyDiffer() {
        val d = HoursDraft(saved, "Europe/London")
        assertEquals("not where the phone is", "America/Chicago", d.now.zone)
        assertFalse(d.savable || d.changed)
        d.change { it.copy(shifts = listOf(week.copy(from = "10:00"))) }
        assertTrue(d.savable && d.changed)
        d.change { it.copy(shifts = listOf(VnShift(listOf(5, 4, 3, 2), "09:00", "17:00"), VnShift(listOf(1), "09:00", "12:00"), VnShift(listOf(1), "12:00", "17:00"))) }
        assertFalse("the same times are free, however they are written", d.savable || d.changed)
        d.off(0) { it.copy(zone = "America/Chicago") }
        assertFalse("a holiday where they live anyway", d.savable)
        d.off(0) { it.copy(zone = "Asia/Tokyo") }
        assertTrue(d.savable)
        d.off(0) { null }
        assertEquals(emptyList<VnDaysOff>(), d.now.off)
    }

    @Test
    fun aHolidayAwayHasNoTimeZone() {
        val d = HoursDraft(saved, "Europe/London")
        d.off(0) { it.copy(zone = "Asia/Tokyo") }
        d.off(0) { it.copy(away = true) }
        assertEquals("none is sent", VnDaysOff("2027-01-04", "2027-01-08", away = true), tidiedHours(d.now).off.single())
        d.off(0) { it.copy(away = false) }
        assertEquals("free again, it is where it was", "Asia/Tokyo", tidiedHours(d.now).off.single().zone)
        val away = HoursDraft(saved.copy(off = listOf(VnDaysOff("2027-01-04", "2027-01-08", away = true))), "Europe/London")
        away.off(0) { it.copy(away = false) }
        away.off(0) { it.copy(zone = "Asia/Tokyo") }
        assertTrue(away.savable)
        away.off(0) { it.copy(away = true) }
        assertFalse("what would be sent is what is saved", away.savable || away.changed)
    }

    @Test
    fun timesOnNoDayWait() {
        val d = HoursDraft(saved, "Europe/London")
        d.openExact()
        d.times { it.changedAt(0) { row -> row.copy(days = emptyList()) } }
        assertTrue(d.changed)
        assertFalse(d.savable)
        assertEquals("Choose at least one day for each of your times.", d.needs)
    }

    @Test
    fun nothingChangesWhileItIsOnItsWay() {
        val d = HoursDraft(saved, "Europe/London")
        d.trouble = "No."
        d.busy = HoursDraft.SAVING
        d.change { it.copy(zone = "Asia/Tokyo") }
        d.press(listOf(WeekPart(1, DayPart.Morning)))
        d.openExact()
        assertEquals("America/Chicago" to listOf(week), d.now.zone to d.now.shifts)
        assertNull(d.exact)
        d.busy = null
        d.change { it.copy(zone = "Asia/Tokyo") }
        assertEquals("Asia/Tokyo" to null, d.now.zone to d.trouble)
    }

    // ---- the days ----

    @Test
    fun timesThatEndNoLaterThanTheyStartEndTheDayAfter() {
        assertFalse(endsNextDay(week))
        assertTrue(endsNextDay(VnShift(listOf(6), "22:00", "06:00")))
        assertTrue("a whole day round", endsNextDay(VnShift(listOf(6), "09:00", "09:00")))
        assertFalse("midnight begins the day", endsNextDay(VnShift(listOf(6), "00:00", "06:00")))
    }

    @Test
    fun theWeekBeginsWhereTheReaderBeginsIt() {
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 0), weekFrom(Locale.UK))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), weekFrom(Locale.US))
        assertEquals(listOf(6, 0, 1, 2, 3, 4, 5), weekFrom(Locale.Builder().setLanguage("ar").setRegion("EG").build()))
    }

    @Test
    fun aDayHasItsShortNameAndItsWholeOne() {
        val week = weekDays(Locale.UK)
        assertEquals("Mon Tue Wed Thu Fri Sat Sun", week.joinToString(" ") { it.short })
        assertEquals(WeekDay(0, "Sun", "Sunday"), week.last())
        assertEquals("So Mo Di Mi Do Fr Sa", shortDays(Locale.GERMAN).joinToString(" ") { it.removeSuffix(".") })
        // Where the short name is the whole word, seven of them are too wide for a phone.
        assertEquals("dom seg ter qua qui sex sáb", shortDays(Locale.forLanguageTag("pt-PT")).joinToString(" ") { it.removeSuffix(".") })
        for (language in listOf("ar", "th", "pl", "hi", "vi", "sw", "he", "ja", "el")) {
            assertTrue(language, shortDays(Locale.forLanguageTag(language)).let { names -> names.size == 7 && names.all { it.length in 1..5 } })
        }
    }

    // ---- the holidays ----

    @Test
    fun aNewHolidayIsTomorrowAndAway() = assertEquals(VnDaysOff("2027-01-02", "2027-01-02", away = true, zone = ""), anotherHoliday(today))

    @Test
    fun aHolidayMovesWithItsFirstDay() {
        val o = VnDaysOff("2027-01-04", "2027-01-08", away = true)
        assertEquals(o.copy(first = "2027-02-01", last = "2027-02-05"), startingOn(o, LocalDate.of(2027, 2, 1)))
        assertEquals("one day stays one", VnDaysOff("2027-02-01", "2027-02-01"), startingOn(VnDaysOff("2027-01-04", "2027-01-04"), LocalDate.of(2027, 2, 1)))
    }

    @Test
    fun aHolidayIsNoLongerAndNoFurtherAheadThanTheServerTakes() {
        assertEquals(today..today.plusDays(732), firstDays(today))
        assertEquals(today..today.plusDays(365), lastDays(today, today))
        val late = today.plusDays(700)
        assertEquals(late..today.plusDays(732), lastDays(late, today))
        val past = today.plusDays(800)
        assertEquals("one the server took before stays as it is", past..past, lastDays(past, today))
    }

    @Test
    fun aHolidaySaysItsDays() {
        assertEquals("Jan 2", offWords(VnDaysOff("2027-01-02", "2027-01-02"), today))
        assertEquals("Mar 30 – Apr 2", offWords(VnDaysOff("2027-03-30", "2027-04-02"), today))
        assertEquals("the year once the month alone would be this one's", "Nov 30 – Jan 2, 2028", offWords(VnDaysOff("2027-11-30", "2028-01-02"), today))
        assertEquals("nonsense as it is", "soon", offWords(VnDaysOff("soon", "later"), today))
    }

    @Test
    fun todayIsThatOfThePlace() {
        val now = ZonedDateTime.of(2027, 1, 1, 20, 0, 0, 0, ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2027, 1, 2), todayIn("Asia/Tokyo", now))
        assertEquals("no such place: the phone's", today, todayIn("", now))
    }

    // ---- what is sent ----

    @Test
    fun whatIsKeptIsInOrder() {
        val h = VnHours(set = true, zone = "Europe/London", shifts = listOf(VnShift(listOf(5, 1, 5), "09:00", "17:00")), off = listOf(VnDaysOff("2027-02-01", "2027-02-02", zone = "Europe/London"), VnDaysOff("2027-01-02", "2027-01-02", zone = "Asia/Tokyo")), savedAt = 9)
        assertEquals(
            VnHours(zone = "Europe/London", shifts = listOf(VnShift(listOf(1, 5), "09:00", "17:00")), off = listOf(VnDaysOff("2027-01-02", "2027-01-02", zone = "Asia/Tokyo"), VnDaysOff("2027-02-01", "2027-02-02"))),
            tidiedHours(h),
        )
    }

    // ---- time zones ----

    @Test
    fun aZoneIsAPlaceAndWhereThatIs() {
        assertEquals(ZoneName("Chicago", "America"), zoneName("America/Chicago"))
        assertEquals(ZoneName("New York", "America"), zoneName("America/New_York"))
        assertEquals(ZoneName("Buenos Aires", "America, Argentina"), zoneName("America/Argentina/Buenos_Aires"))
        assertEquals(ZoneName("UTC", ""), zoneName("UTC"))
        assertEquals("some phones say it so", ZoneName("UTC", ""), zoneName("Etc/UTC"))
    }

    @Test
    fun aSearchFindsPlacesByTheirBeginningFirst() {
        val all = listOf("Asia/Vladivostok", "Asia/Tokyo", "America/New_York", "America/Sao_Paulo", "Europe/London", "UTC", "Etc/GMT+5", "EST", "US/Central")
        fun found(query: String, here: String = "Europe/London", now: String = "Asia/Tokyo") = placesFound(query, here, now, all)
        assertEquals("by place, with the phone's and the chosen one on top", listOf("Europe/London", "Asia/Tokyo", "America/New_York", "America/Sao_Paulo", "UTC", "Asia/Vladivostok"), found(""))
        assertEquals(listOf("Asia/Tokyo", "Asia/Vladivostok"), found("tok"))
        assertEquals(listOf("America/New_York"), found(" new york "))
        assertEquals("as it is written there", listOf("America/Sao_Paulo"), found("São"))
        assertEquals("by the region", listOf("America/New_York", "America/Sao_Paulo"), found("america"))
        assertEquals("each word by itself", listOf("America/New_York"), found("york america"))
        assertEquals(emptyList<String>(), found("york asia"))
        assertEquals(emptyList<String>(), found("nowhere"))
        assertEquals("one place once, by the name chosen", "UTC", found("", here = "Etc/UTC", now = "UTC").first())
        assertEquals("one chosen by an older name", listOf("Europe/London", "US/Central"), found("", now = "US/Central").take(2))
        assertEquals("which nobody is offered", emptyList<String>(), found("central"))
        assertEquals("nothing chosen", "Europe/London", found("", now = "").first())
        val australia = listOf("Australia/ACT", "Australia/Perth", "Australia/Queensland")
        assertEquals("a state only once it is searched for", listOf("Australia/Perth"), placesFound("", "Australia/Perth", "", australia))
        assertEquals(listOf("Australia/Queensland"), placesFound("queens", "Australia/Perth", "", australia))
    }

    @Test
    fun oneZoneMayHaveTwoNames() {
        assertTrue(sameZone("Asia/Kolkata", "Asia/Calcutta"))
        assertTrue(sameZone("Etc/UTC", "UTC"))
        assertFalse("the same time now, not all year", sameZone("Europe/London", "UTC"))
        assertFalse(sameZone("", "Europe/London"))
        assertTrue("one this phone doesn't know", sameZone("Mars/Base", "Mars/Base"))
    }

    @Test
    fun aClockThereReadsAsThePhoneWritesTimes() {
        val now = ZonedDateTime.of(2027, 1, 1, 20, 0, 0, 0, ZoneId.of("Europe/London")).toInstant().toEpochMilli()
        assertEquals("14:00", clockIn("America/Chicago", now))
        assertEquals("", clockIn("Mars/Base", now))
    }
}
