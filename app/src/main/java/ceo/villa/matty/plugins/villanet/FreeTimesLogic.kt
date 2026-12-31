package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.ui.chat.dateLabel
import ceo.villa.matty.ui.chat.timeLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

/*
 * What Plans says of when everybody is free, worked out from the server's answer, a clock and the
 * phone's time zone alone. The words are those of the plugin's contract ("Work hours and free
 * times"), the same in every client.
 */

/** Whether this server has free times, and they are for this reader: a linked one, or a member who may join plans. */
internal fun freeTimesOffered(access: VnAccess?, snap: VnSnapshot?): Boolean = snap?.freeTimes != null && mayDo(access, CAN_JOIN)

/** Fewer than this many people with free times is nothing to compare. */
private const val FREE_PEOPLE_LEAST = 2

/** How many who are counted are named; more are only a number. */
private const val COUNTED_NAMED_MOST = 3

/** How many clocks are told apart before the rest are only counted. */
private const val CLOCKS_MOST = 3

/** What a clock can read ahead of UTC or behind it, in minutes. */
private val CLOCK_OFFSETS = -18 * 60..18 * 60

/** How many days there are to choose from. */
private const val DAYS_MOST = 14

// ---- names ---------------------------------------------------------------------------------------

/** The people called [ids] by their names as they are, in the server's order, and the reader ([me]) as "you", last. */
private fun named(ids: List<String>, people: List<VnFreePerson>, me: String): List<String> =
    ids.filter { it != me }.map { id -> people.firstOrNull { it.userId == id }?.who.orEmpty().ifBlank { "Somebody" } } + ids.filter { it == me }.map { "you" }

// ---- the words -----------------------------------------------------------------------------------

/**
 * What the times on the days are, and who “everyone” is, as the others entered nothing: "The best time
 * each day for Bob, Carol and you", "The best time each day for 8 people", and with no such time
 * "Added so far: Bob and you"; "" for too few to compare.
 */
internal fun countingWords(free: VnFreeTimes, me: String): String {
    val people = free.people
    if (people.size < FREE_PEOPLE_LEAST) return ""
    val who = if (people.size > COUNTED_NAMED_MOST) "${people.size} people" else listed(named(people.map { it.userId }, people, me))
    return if (free.days.any { it.best != null }) "The best time each day for $who" else "Added so far: $who"
}

/** Who of [people] a suggested time suits: "Everyone’s free", "All but Bob", "5 of 8 free". */
internal fun suitsWords(out: List<String>, people: List<VnFreePerson>, me: String): String = when (out.size) {
    0 -> "Everyone’s free"
    1, 2 -> "All but ${listed(named(out, people, me))}"
    else -> "${people.size - out.size} of ${people.size} free"
}

/** Whether the one or two who aren’t free are all away on [holiday]: then that is what is said of them, and once. */
private fun onlyAway(out: List<String>, holiday: List<String>, people: List<VnFreePerson>): Boolean =
    out.size in 1..2 && out.size < people.size && holiday.size == out.size

/** Who isn’t free at the time somebody is choosing, or who is on [holiday] then where that is all of them. */
internal fun askedWords(out: List<String>, people: List<VnFreePerson>, me: String, holiday: List<String> = emptyList()): String = when {
    out.isEmpty() -> "Everyone’s free then"
    out.size >= people.size -> "Nobody’s free then"
    onlyAway(out, holiday, people) -> holidayWords(out, people, me) + " then"
    out.size > 2 -> "${out.size} of ${people.size} aren’t free then"
    out == listOf(me) -> "You aren’t free then"
    else -> listed(named(out, people, me)) + (if (out.size == 1) " isn’t" else " aren’t") + " free then"
}

/** Who of those is away on holiday; "" for nobody. */
internal fun holidayWords(holiday: List<String>, people: List<VnFreePerson>, me: String): String = when {
    holiday.isEmpty() -> ""
    holiday.size > 2 -> "${holiday.size} people are on holiday"
    holiday == listOf(me) -> "You’re on holiday"
    else -> listed(named(holiday, people, me)) + (if (holiday.size == 1) " is" else " are") + " on holiday"
}

/** What the clocks of people elsewhere read at [start]: "02:00 for Erin · 11:00 for Bob and Carol · 13:00 for 3 people", with the weekday when it is another day there than in [zone]. */
internal fun clocksWords(start: Long, clocks: List<VnFreeClock>, people: List<VnFreePerson>, me: String, zone: ZoneId, locale: Locale = Locale.getDefault()): String {
    val here = dayOf(start, zone)
    val groups = clocks.filter { it.offset in CLOCK_OFFSETS }.groupBy { it.offset }.toSortedMap().map { (offset, those) ->
        val there = Instant.ofEpochMilli(start).atOffset(ZoneOffset.ofTotalSeconds(offset * 60))
        val day = if (there.toLocalDate() == here) "" else " " + there.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
        val whose = if (those.size > 2) "${those.size} people" else listed(named(those.map { it.userId }, people, me))
        clockLabel(there.toLocalTime()) + day + " for " + whose
    }
    val more = groups.size - CLOCKS_MOST
    return (groups.take(CLOCKS_MOST) + if (more > 0) listOf("and $more more") else emptyList()).joinToString(" · ")
}

/** The quiet line under a time: who is on holiday then, and what other clocks read; "" when there is nothing to say. */
internal fun asideWords(start: Long, holiday: List<String>, clocks: List<VnFreeClock>, people: List<VnFreePerson>, me: String, zone: ZoneId): String =
    listOf(holidayWords(holiday, people, me), clocksWords(start, clocks, people, me, zone)).filter { it.isNotEmpty() }.joinToString(" · ")

/** What there is to say in place of the two weeks: too few people have added their free times, or no day suits enough of them; null when there are days to show. */
internal fun insteadOfDays(free: VnFreeTimes, me: String): String? {
    val one = free.people.singleOrNull()
    return when {
        free.people.isEmpty() -> "Nobody has added their free times yet."
        one != null -> if (one.userId == me) "Only you have added your free times so far." else "Only ${named(listOf(one.userId), free.people, me)[0]} has added free times so far."
        free.days.none { it.best != null } -> "No time in the next two weeks suits enough people."
        else -> null
    }
}

/** Over the button that asks a reader who isn’t counted for theirs: that they aren’t, or, with too few people to compare, who is. */
internal fun notCountedWords(free: VnFreeTimes, me: String): String =
    insteadOfDays(free, me)?.takeIf { free.people.size < FREE_PEOPLE_LEAST } ?: "You’re not counted yet."

/** The line in the plan editor: who isn’t free, and the quieter rest of it, "" for none. */
internal data class AskedLine(val words: String, val aside: String)

/** What the plan editor says of the time that [free] was asked about; null when there are too few people to say anything. */
internal fun askedLine(free: VnFreeTimes, me: String, zone: ZoneId): AskedLine? {
    val asked = free.asked?.takeIf { free.people.size >= FREE_PEOPLE_LEAST } ?: return null
    val away = if (onlyAway(asked.out, asked.holiday, free.people)) emptyList() else asked.holiday
    return AskedLine(askedWords(asked.out, free.people, me, asked.holiday), asideWords(asked.start, away, asked.clocks, free.people, me, zone))
}

/** The better time, on its chip: "Fri 20:00 · Everyone’s free", "Tomorrow 20:00 · All but Bob". It is within days of the one chosen, so its weekday says which day it is. */
internal fun betterWords(better: VnFreeStart, people: List<VnFreePerson>, me: String, now: Long, zone: ZoneId): String {
    val day = dayOf(better.start, zone)
    val today = dayOf(now, zone)
    val lead = when (day) {
        today, today.plusDays(1) -> planDay(better.start, now, zone)
        else -> day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }
    return "$lead ${timeLabel(better.start)} · ${suitsWords(better.out, people, me)}"
}

/** [better] taken: what the server said of it, until it is asked about that time itself. */
internal fun taken(free: VnFreeTimes, better: VnFreeStart): VnFreeTimes =
    free.copy(asked = VnFreeAsked(better.start, better.out, better.holiday, better.clocks))

// ---- the two weeks -------------------------------------------------------------------------------

/** How a day looks: everybody is free at its best time, most are, or no time suits enough people. */
internal enum class DayLook { Everyone, Most, None }

/** One of the fourteen days: the day of the month, when to start ("" for no good time), and all of it [said] by a screen reader. */
internal data class DayCell(val date: String, val day: String, val time: String, val look: DayLook, val said: String)

internal fun dayCells(free: VnFreeTimes, me: String): List<DayCell> = free.days.take(DAYS_MOST).mapNotNull { d ->
    val date = dayTyped(d.date) ?: return@mapNotNull null
    val best = d.best
    val named = "${date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${dateShown(date, long = true)}"
    DayCell(
        d.date, date.dayOfMonth.toString(), if (best == null) "" else timeLabel(best.start),
        if (best == null) DayLook.None else if (best.out.isEmpty()) DayLook.Everyone else DayLook.Most,
        if (best == null) "$named, no good time" else "$named, ${timeLabel(best.start)}, ${suitsWords(best.out, free.people, me).replaceFirstChar { it.lowercase() }}",
    )
}

/** The names over the first seven days: they begin with today, whatever the weekday. */
internal fun dayNames(free: VnFreeTimes, locale: Locale = Locale.getDefault()): List<String> =
    shortDays(locale).let { short -> free.days.take(7).map { day -> dayTyped(day.date)?.let { short[weekdayNumber(it.dayOfWeek)] }.orEmpty() } }

/** The day the line under the days is about: the one [chosen] while it has a good time, else the server's pick, else the first that has one. */
internal fun dayShownOf(free: VnFreeTimes, chosen: String?): VnFreeDay? {
    val good = free.days.filter { it.best != null }
    return good.firstOrNull { it.date == chosen } ?: good.firstOrNull { it.date == free.pick } ?: good.firstOrNull()
}

/** The chosen day and time: "Fri Oct 9, 17:30". Two weeks need no year. */
internal fun bestWhen(start: Long, zone: ZoneId): String {
    val day = dayOf(start, zone)
    return "${day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${dateShown(day)}, ${timeLabel(start)}"
}

/** The stretch in which it stays so: "17:00 to 00:00". */
internal fun stretchWords(best: VnFreeStart): String = "${timeLabel(best.from)} to ${timeLabel(best.to)}"

/** Whether what was read is of the past at [now]: the first of its days is no longer today, or the time it says for one has come. */
internal fun freeTimesPassed(free: VnFreeTimes, now: Long, zone: ZoneId): Boolean =
    free.days.firstOrNull()?.date.let { it != null && it != dayOf(now, zone).toString() } || free.days.any { d -> d.best.let { it != null && it.start <= now } }

// ---- clocks and dates ----------------------------------------------------------------------------

/** A time of day as this phone writes one, whatever the day: "17:00", "5:00 PM". */
internal fun clockLabel(time: LocalTime): String = timeLabel(instantOf(CLOCK_DAY, time, ZoneId.systemDefault()))

/** [time], as the phone writes one, without the minutes of a full hour where AM or PM says that it is a time: "9:00 PM" is "9 PM". */
internal fun shortClock(time: String): String = Regex("^(\\d{1,2})[:.]00(?=[\\s\u202f\u00a0]\\p{L})").replace(time, "$1")

/** A day on which no clock is changed anywhere. */
private val CLOCK_DAY = LocalDate.of(2026, 1, 15)

/** [date] as this phone writes one, without the year unless [year]. */
internal fun dateShown(date: LocalDate, long: Boolean = false, year: Boolean = false): String =
    dateLabel(instantOf(date, LocalTime.NOON, ZoneId.systemDefault()), long, year)
