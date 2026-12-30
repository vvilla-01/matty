package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone

/** The reader's own hours and holidays, as their page has them. */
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
    fun somebodyNewStartsWithAWorkingWeekWhereThePhoneIs() {
        val d = HoursDraft(VnHours(), "Europe/London")
        assertEquals(VnHours(zone = "Europe/London", shifts = listOf(week)), d.now)
        assertTrue("it can be saved as it is", d.savable)
        assertFalse("and left without a question", d.changed)
        d.change { it.copy(shifts = emptyList()) }
        assertTrue("no fixed hours is something to save as well", d.savable && d.changed)
    }

    @Test
    fun savedHoursAreSavedAgainOnlyWhenTheyDiffer() {
        val d = HoursDraft(saved, "Europe/London")
        assertEquals("not where the phone is", "America/Chicago", d.now.zone)
        assertFalse(d.savable || d.changed)
        d.shift(0) { it.copy(from = "10:00") }
        assertTrue(d.savable && d.changed)
        d.shift(0) { it.copy(from = "09:00", days = listOf(5, 4, 3, 2, 1)) }
        assertFalse("put back, whatever the order of the days", d.savable || d.changed)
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
    fun hoursOnNoDayWait() {
        val d = HoursDraft(saved, "Europe/London")
        d.shift(0) { it.copy(days = emptyList()) }
        assertTrue(d.changed)
        assertFalse(d.savable)
    }

    @Test
    fun nothingChangesWhileItIsOnItsWay() {
        val d = HoursDraft(saved, "Europe/London")
        d.trouble = "No."
        d.busy = HoursDraft.SAVING
        d.change { it.copy(zone = "Asia/Tokyo") }
        assertEquals("America/Chicago", d.now.zone)
        d.busy = null
        d.change { it.copy(zone = "Asia/Tokyo") }
        assertEquals("Asia/Tokyo" to null, d.now.zone to d.trouble)
    }

    // ---- the hours ----

    @Test
    fun otherHoursAreForTheDaysThatHaveNone() {
        assertEquals("the first again", week, anotherShift(emptyList()))
        assertEquals(VnShift(listOf(0, 6), "09:00", "17:00"), anotherShift(listOf(week)))
        assertEquals("every day has some: they are chosen by hand", emptyList<Int>(), anotherShift(listOf(week, VnShift(listOf(0, 6)))).days)
    }

    @Test
    fun hoursThatEndNoLaterThanTheyStartEndTheDayAfter() {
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
    fun aDayHasItsLetterAndItsName() {
        val week = weekButtons(Locale.UK)
        assertEquals("M T W T F S S", week.joinToString(" ") { it.letter })
        assertEquals(WeekDay(0, "S", "Sunday"), week.last())
    }

    // ---- the holidays ----

    @Test
    fun aNewHolidayIsTomorrowAndFree() = assertEquals(VnDaysOff("2027-01-02", "2027-01-02", away = false, zone = ""), anotherHoliday(today))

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
