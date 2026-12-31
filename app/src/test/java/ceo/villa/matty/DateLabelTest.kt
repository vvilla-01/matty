package ceo.villa.matty

import ceo.villa.matty.ui.chat.dateLabel
import ceo.villa.matty.ui.chat.sameDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone

class DateLabelTest {
    private fun ms(date: LocalDate) = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun thisYearLeavesTheYearOut() {
        val now = LocalDate.now()
        val earlier = now.withDayOfYear(1).plusDays(((now.dayOfYear - 1) / 2).toLong())
        listOf(true, false).forEach { long ->
            assertFalse(dateLabel(ms(earlier), long).contains(now.year.toString()))
        }
    }

    @Test
    fun otherYearsShowIt() {
        val lastYear = LocalDate.now().minusYears(1).withMonth(3).withDayOfMonth(14)
        listOf(true, false).forEach { long ->
            assertTrue(dateLabel(ms(lastYear), long).contains(lastYear.year.toString()))
        }
        val nextYear = LocalDate.now().plusYears(1).withMonth(2).withDayOfMonth(3)
        assertTrue(dateLabel(ms(nextYear)).contains(nextYear.year.toString()))
    }

    /** The days are the calendar's, also where the clocks change at midnight, by half an hour, or skip a day. */
    @Test
    fun twoTimesAreOfOneDayWhereTheCalendarHasThemSo() {
        val zone = TimeZone.getDefault()
        try {
            val random = java.util.Random(7)
            fun day(ms: Long) = java.time.Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
            for ((name, changed) in listOf(
                "America/Chicago" to "2026-03-08T08:00:00Z", "America/Chicago" to "2026-11-01T07:00:00Z", "Europe/Berlin" to "2026-10-25T01:00:00Z", "Asia/Kolkata" to "2026-01-01T00:00:00Z",
                "Australia/Lord_Howe" to "2026-04-04T15:00:00Z", "America/Santiago" to "2026-09-06T04:00:00Z", "Pacific/Apia" to "2011-12-30T10:00:00Z", "UTC" to "1970-01-01T00:00:00Z",
            )) {
                TimeZone.setDefault(TimeZone.getTimeZone(name))
                val at = java.time.Instant.parse(changed).toEpochMilli()
                repeat(500) {
                    val a = at - 172_800_000 + random.nextInt(345_600_000)
                    val b = a + random.nextInt(172_800_000) - 86_400_000
                    assertEquals("$name: $a and $b", day(a) == day(b), sameDay(a, b))
                }
            }
        } finally { TimeZone.setDefault(zone) }
    }

    @Test
    fun aListOfRowsMakesNoCalendars() {
        val item = java.io.File("src/main/java/ceo/villa/matty/ui/chat/MessageItem.kt").readText()
        assertFalse("Calendar" in item.substringAfter("fun sameDay(").substringBefore("\n}\n"))
    }

    @Test
    fun aPlaceThatKnowsBetterSaysWhetherTheYearIsThere() {
        val nextYear = LocalDate.now().plusYears(1).withMonth(1).withDayOfMonth(3)
        assertFalse(dateLabel(ms(nextYear), year = false).contains(nextYear.year.toString()))
        assertTrue(dateLabel(ms(LocalDate.now()), year = true).contains(LocalDate.now().year.toString()))
    }
}
