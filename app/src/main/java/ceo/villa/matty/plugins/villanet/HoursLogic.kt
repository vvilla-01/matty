package ceo.villa.matty.plugins.villanet

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

/*
 * When the reader is free, as they say it themselves, without anything drawn; the week itself is
 * FreeWeek's. The limits are the plugin's own (server/hours.go); it looks at everything again and
 * its word stands.
 */

internal const val SHIFTS_MOST = 14
internal const val DAYS_OFF_MOST = 20

/** The longest a holiday may be, from its first day to its last, and how far ahead it may end. */
private const val OFF_LENGTH_MOST = 365L
private const val OFF_AHEAD_MOST = 2 * 366L

/** What a save waits for, in the contract's words. */
internal const val NEEDS_TIMES = "Pick at least one time you’re free."
internal const val NEEDS_DAYS = "Choose at least one day for each of your times."
internal const val TOO_MANY_TIMES = "That’s more different times than there’s room for. Use the same times on more days."

/** What [h] can't be saved without, with the exact times in place of the week when there are any ([exact]); null for nothing. */
internal fun hoursNeed(h: VnHours, exact: List<VnShift>?): String? = when {
    exact.orEmpty().any { it.days.isEmpty() } -> NEEDS_DAYS
    h.shifts.size > SHIFTS_MOST -> TOO_MANY_TIMES
    !FreeWeek.without(h.shifts).ever -> NEEDS_TIMES
    else -> null
}

/** Another row of exact times: an evening, on no day until one is chosen. */
internal fun anotherTime(): VnShift = VnShift(emptyList(), "18:00", "23:00")

/** Whether [s] ends on the day after it starts. */
internal fun endsNextDay(s: VnShift): Boolean = s.to <= s.from

/** A new holiday: tomorrow, and away. */
internal fun anotherHoliday(today: LocalDate): VnDaysOff = today.plusDays(1).toString().let { VnDaysOff(it, it, away = true) }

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

/** Whether [a] and [b] say the same, whenever they were saved, and however the hours of a week are written that leaves the same times free. */
internal fun sameHours(a: VnHours, b: VnHours): Boolean =
    tidiedHours(a).copy(shifts = emptyList()) == tidiedHours(b).copy(shifts = emptyList()) && FreeWeek.without(a.shifts) == FreeWeek.without(b.shifts)

// ---- the week, and time zones --------------------------------------------------------------------

/** The days of a week, 0 for Sunday, from the day it begins on for the reader. */
internal fun weekFrom(locale: Locale = Locale.getDefault()): List<Int> {
    val first = weekdayNumber(WeekFields.of(locale).firstDayOfWeek)
    return (0..6).map { (first + it) % 7 }
}

/** A day of the week, 0 for Sunday: its [short] name as it is shown, and its [name] in full. */
internal data class WeekDay(val number: Int, val short: String, val name: String)

/** The days of a week, from the one it begins on for the reader. */
internal fun weekDays(locale: Locale = Locale.getDefault()): List<WeekDay> {
    val short = shortDays(locale)
    return weekFrom(locale).mapNotNull { n -> weekdayOf(n)?.let { WeekDay(n, short[n], it.getDisplayName(TextStyle.FULL, locale)) } }
}

/**
 * The names of the days, Sunday first, short enough to stand seven in a row on a phone. In some languages
 * the short name is the whole word: in Latin letters its first three do (seg, ter and qua in Portuguese),
 * and any other script has one letter for each.
 */
internal fun shortDays(locale: Locale = Locale.getDefault()): List<String> {
    fun names(style: TextStyle) = (0..6).map { weekdayOf(it)?.getDisplayName(style, locale).orEmpty() }
    val short = names(TextStyle.SHORT)
    if (short.all { it.length <= SHORT_DAY_MOST }) return short
    val cut = short.map { it.take(3) }
    val latin = cut.all { name -> name.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN } }
    return if (latin && cut.distinct().size == 7) cut else names(TextStyle.NARROW)
}

private const val SHORT_DAY_MOST = 5

/** When a part of a day is, over its column: "6:00–12:00", or "6 AM–12 PM" on such a phone. An evening ends when people go to bed, which isn't said. */
internal fun partTimes(part: DayPart): String {
    fun at(minute: Int) = shortClock(clockLabel(LocalTime.of(minute / 60, 0))).removePrefix("0")
    return if (part == DayPart.Evening) "from ${at(part.from)}" else "${at(part.from)}–${at(part.to)}"
}

/** A time that is sent as "17:00", as the week and the exact times write it: "17:00", or "5 PM" on such a phone. */
internal fun timeWords(time: String): String = clockTyped(time)?.let { shortClock(clockLabel(it)) } ?: time

/** What a part of a day says of itself: "Free", "" where they aren't, and for some of it "until 09:00", "from 17:00" or "Partly". */
internal fun partWords(p: PartFree): String = when {
    p.none -> ""
    p.all -> "Free"
    p.since != null -> "from ${timeWords(p.since)}"
    p.until != null -> "until ${timeWords(p.until)}"
    else -> "Partly"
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
