package ceo.villa.matty.plugins.villanet

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

/*
 * The reader's own work hours without anything drawn. The limits are the plugin's own
 * (server/hours.go); it looks at everything again and its word stands.
 */

internal const val SHIFTS_MOST = 14
internal const val DAYS_OFF_MOST = 20

/** The longest a holiday may be, from its first day to its last, and how far ahead it may end. */
private const val OFF_LENGTH_MOST = 365L
private const val OFF_AHEAD_MOST = 2 * 366L

private val WORKDAYS = listOf(1, 2, 3, 4, 5)

/** The server's own sentence for hours on no day, said before it has to. */
internal const val HOURS_DAYS = "Choose at least one day of the week for each of your hours."

/** What somebody who never entered any starts from: nine to five on weekdays, where the phone is. */
internal fun firstHours(zone: String): VnHours = VnHours(zone = zone, shifts = listOf(VnShift(WORKDAYS, "09:00", "17:00")))

/** Other hours beside [shifts]: on the days that have none yet. */
internal fun anotherShift(shifts: List<VnShift>): VnShift {
    val used = shifts.flatMap { it.days }.toSet()
    return VnShift(if (used.isEmpty()) WORKDAYS else (0..6).filter { it !in used }, "09:00", "17:00")
}

/** Whether [s] ends on the day after it starts. */
internal fun endsNextDay(s: VnShift): Boolean = s.to <= s.from

/** A new holiday: tomorrow, off work and free. */
internal fun anotherHoliday(today: LocalDate): VnDaysOff = today.plusDays(1).toString().let { VnDaysOff(it, it) }

/** [o] from [first] on, as long as it was. */
internal fun startingOn(o: VnDaysOff, first: LocalDate): VnDaysOff {
    val days = dayTyped(o.first)?.let { was -> dayTyped(o.last)?.let { ChronoUnit.DAYS.between(was, it) } } ?: 0
    return o.copy(first = first.toString(), last = first.plusDays(days).toString())
}

/** The days a holiday may begin on, and, once it begins on [first], end on. */
internal fun firstDays(today: LocalDate): ClosedRange<LocalDate> = today..today.plusDays(OFF_AHEAD_MOST)
internal fun lastDays(first: LocalDate, today: LocalDate): ClosedRange<LocalDate> =
    first..maxOf(first, minOf(first.plusDays(OFF_LENGTH_MOST), today.plusDays(OFF_AHEAD_MOST)))

/** "Dec 24 – Jan 2", or "Dec 24" for one day; with the year once that isn't plain. */
internal fun offWords(o: VnDaysOff, today: LocalDate): String {
    val first = dayTyped(o.first) ?: return o.first
    val last = dayTyped(o.last) ?: first
    fun shown(day: LocalDate) = dateShown(day, year = day > today.plusMonths(11))
    return if (last == first) shown(first) else "${shown(first)} – ${shown(last)}"
}

/** [h] as it is sent and kept: days and holidays in order, and no zone for a holiday away, or one in that of the hours. */
internal fun tidiedHours(h: VnHours): VnHours = VnHours(
    zone = h.zone,
    shifts = h.shifts.map { it.copy(days = it.days.distinct().sorted()) },
    off = h.off.map { if (it.away || it.zone == h.zone) it.copy(zone = "") else it }.sortedBy { it.first },
)

/** Whether [a] and [b] say the same, whenever they were saved. */
internal fun sameHours(a: VnHours, b: VnHours): Boolean = tidiedHours(a) == tidiedHours(b)

// ---- the week, and time zones --------------------------------------------------------------------

/** The days of a week, 0 for Sunday, from the day it begins on for the reader. */
internal fun weekFrom(locale: Locale = Locale.getDefault()): List<Int> {
    val first = weekdayNumber(WeekFields.of(locale).firstDayOfWeek)
    return (0..6).map { (first + it) % 7 }
}

/** A day of the week, 0 for Sunday: the [letter] on its button and its [name] in full. */
internal data class WeekDay(val number: Int, val letter: String, val name: String)

/** The buttons of a week, from the day it begins on for the reader. */
internal fun weekButtons(locale: Locale = Locale.getDefault()): List<WeekDay> = weekFrom(locale).mapNotNull { n ->
    weekdayOf(n)?.let { WeekDay(n, it.getDisplayName(TextStyle.NARROW_STANDALONE, locale), it.getDisplayName(TextStyle.FULL, locale)) }
}

/** A time zone as people say it: the [place] ("Chicago"), and the [region] it is in ("America"), "" for none. */
internal data class ZoneName(val place: String, val region: String)

internal fun zoneName(zone: String): ZoneName = zone.trim().removePrefix("Etc/").replace('_', ' ')
    .let { ZoneName(it.substringAfterLast('/'), it.substringBeforeLast('/', "").replace("/", ", ")) }

/** Older names for zones that have a city's name as well ("US/Central"): in a list of cities they are only in the way. */
private val COUNTRIES = listOf("Brazil/", "Canada/", "Chile/", "Mexico/", "US/")

/** Those of Australia’s states, which stand among its cities: only somebody who searches for one sees it. */
private val STATES = listOf("ACT", "LHI", "NSW", "North", "Queensland", "South", "Tasmania", "Victoria", "West", "Yancowinna").map { "Australia/$it" }

/**
 * The zones that [query] finds, each word of it by itself, by place, and first those whose place begins
 * with it. Before anything is searched for, the phone's own ([here]) and the one chosen [now] stand on top.
 */
internal fun placesFound(query: String, here: String, now: String, all: Collection<String> = ZoneId.getAvailableZoneIds()): List<String> {
    val typed = Normalizer.normalize(query.trim(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
    val words = typed.split(' ')
    val found = zoneChoices("", all).filter { z -> words.all { z.contains(it, ignoreCase = true) } && COUNTRIES.none(z::startsWith) && (typed.isNotEmpty() || z !in STATES) }.sortedWith(compareBy({ zoneName(it).place.lowercase() }, { it }))
    return if (typed.isEmpty()) likelyFirst(if (zoneOf(now) != null) found + now else found, if (sameZone(here, now)) now else here, now).distinctBy(::zoneName)
    else found.partition { zoneName(it).place.startsWith(typed, ignoreCase = true) }.let { (begins, holds) -> begins + holds }
}

/** What a clock in [zone] reads at [now]; "" for no zone. */
internal fun clockIn(zone: String, now: Long): String = zoneOf(zone)?.let { clockLabel(timeOf(now, it)) }.orEmpty()

/** Whether two names mean one time zone: many have an older name, which some phones still give. */
internal fun sameZone(a: String, b: String): Boolean = a == b || zoneOf(a).let { it != null && it.rules == zoneOf(b)?.rules }

/** Today's date in [zone], or where the phone is when there is no such zone. */
internal fun todayIn(zone: String, now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(zoneOf(zone) ?: ZoneId.systemDefault()).toLocalDate()
