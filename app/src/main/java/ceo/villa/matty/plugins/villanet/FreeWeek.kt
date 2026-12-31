package ceo.villa.matty.plugins.villanet

import java.time.LocalTime

/*
 * The week somebody is usually free in, as Your free times shows it (the plugin's contract, "Asking
 * when somebody is free"): three parts of every day to press, or exact times. The server keeps the
 * other side of it, the hours somebody is not free, so all of this goes from those and back to
 * them, and an older app still reads what it finds. The contract's free-weeks.json holds every rule
 * here with its cases, and FreeWeekTest goes through all of them.
 */

private const val HOUR_MINUTES = 60
private const val DAY_MINUTES = 24 * HOUR_MINUTES
private const val WEEK_MINUTES = 7 * DAY_MINUTES

/** A day begins at two in the morning: what somebody does after midnight is the end of their evening. Between then and six nobody is asked. */
private const val DAY_STARTS = 2 * HOUR_MINUTES
private const val MORNING = 6 * HOUR_MINUTES

/** A part of a day to press, [from] and [to] in minutes after the midnight it begins with. */
internal enum class DayPart(val from: Int, val to: Int) {
    Morning(MORNING, 12 * HOUR_MINUTES),
    Afternoon(12 * HOUR_MINUTES, 18 * HOUR_MINUTES),
    Evening(18 * HOUR_MINUTES, DAY_MINUTES + DAY_STARTS),
}

/** One part of one day, 0 for Sunday. */
internal data class WeekPart(val day: Int, val part: DayPart)

/** What is saved of somebody who is free at no time at all, which is where somebody who has said nothing starts. */
internal val NEVER_FREE = listOf(VnShift((0..6).toList(), timeAt(DAY_STARTS), timeAt(DAY_STARTS)))

private fun timeAt(minute: Int): String = minute.mod(DAY_MINUTES).let { clockSent(LocalTime.of(it / HOUR_MINUTES, it % HOUR_MINUTES)) }
private fun dayAt(minute: Int): Int = minute.mod(WEEK_MINUTES) / DAY_MINUTES

/** A stretch of a week in minutes after the Sunday it begins with; its end may be in the week after. */
private data class Stretch(val from: Int, val to: Int) {
    val atMidnight: Boolean get() = from % DAY_MINUTES == 0 || to % DAY_MINUTES == 0

    /**
     * Whether it is what somebody typed, night and all: one that begins or ends at midnight, as a whole
     * day does, or is shorter than half a day. One from two in the morning is what is left of a day
     * taken back, and any other through a night is an evening and the morning after it.
     */
    val asTyped: Boolean get() = atMidnight || (to - from < DAY_MINUTES / 2 && from.mod(DAY_MINUTES) != DAY_STARTS)

    /** Cut where a day has gone by, or at every midnight. */
    fun cut(): List<Stretch> = generateSequence(piece(from)) { if (it.to < to) piece(it.to) else null }.toList()
    private fun piece(at: Int) = Stretch(at, minOf(to, if (atMidnight) (at / DAY_MINUTES + 1) * DAY_MINUTES else at + DAY_MINUTES))
}

/** A week by the minute, true where somebody is free. */
internal class FreeWeek private constructor(private val free: BooleanArray) {
    override fun equals(other: Any?): Boolean = other is FreeWeek && free.contentEquals(other.free)
    override fun hashCode(): Int = free.contentHashCode()

    private fun filled(stretches: List<Stretch>, value: Boolean): FreeWeek =
        FreeWeek(free.copyOf().also { next -> stretches.forEach { (from, to) -> for (minute in from until to) next[minute.mod(WEEK_MINUTES)] = value } })

    /** The stretches between two minutes in which it is all [value], none of them past the two. */
    private fun stretches(value: Boolean, from: Int, to: Int): List<Stretch> = buildList {
        var start = from
        for (minute in from..to) if (minute == to || free[minute.mod(WEEK_MINUTES)] != value) {
            if (minute > start) add(Stretch(start, minute))
            start = minute + 1
        }
    }

    /** As the server keeps it: when they are not free, on the day each stretch of it starts on. */
    fun shifts(): List<VnShift> = rows(WEEK.flatMap { day -> stretches(false, day * DAY_MINUTES + DAY_STARTS, (day + 1) * DAY_MINUTES + DAY_STARTS) })

    /** Every stretch somebody is free in, whole: they are counted from a minute that isn't free. None of a week without one, which nobody typed. */
    private fun whole(): List<Stretch> = free.indexOf(false).let { if (it < 0) emptyList() else stretches(true, it, it + WEEK_MINUTES) }

    /** As exact times: when they are free. The hours of the night, which nobody was asked about, are left out of a stretch that nobody typed. */
    fun times(): List<VnShift> {
        val nights = WEEK.map { Stretch(it * DAY_MINUTES + DAY_STARTS, it * DAY_MINUTES + MORNING) }.filter { (from, to) -> stretches(false, from, to).isEmpty() }
        val said = filled(nights, false).filled(whole().filter { it.asTyped }, true)
        return rows(said.whole().flatMap { it.cut() }.sortedWith(compareBy({ WEEK.indexOf(dayAt(it.from)) }, { it.from.mod(WEEK_MINUTES) })))
    }

    /** How free a part of a day is. */
    fun part(at: WeekPart): PartFree {
        val from = at.day * DAY_MINUTES + at.part.from
        val length = at.part.to - at.part.from
        val found = stretches(true, from, from + length)
        val one = found.singleOrNull()
        return PartFree(
            found.map { (it.from - from).toFloat() / length to (it.to - from).toFloat() / length },
            since = one?.takeIf { it.from > from && it.to == from + length }?.let { timeAt(it.from) },
            until = one?.takeIf { it.from == from && it.to < from + length }?.let { timeAt(it.to) },
        )
    }

    /** With [parts] pressed: free for all of each, or for none of them when they all are already. */
    fun pressed(parts: List<WeekPart>): FreeWeek =
        filled(parts.map { (day, part) -> Stretch(day * DAY_MINUTES + part.from, day * DAY_MINUTES + part.to) }, !parts.all { part(it).all })

    /** Whether they are free at any time that they are asked about. */
    val ever: Boolean get() = WEEK.any { day -> DayPart.entries.any { !part(WeekPart(day, it)).none } }

    companion object {
        private fun week(inside: Boolean, hours: List<VnShift>): FreeWeek = FreeWeek(BooleanArray(WEEK_MINUTES) { !inside }).filled(hours.flatMap(::stretchesOf), inside)

        /** The week of somebody who isn't free in [shifts], as the server keeps them. */
        fun without(shifts: List<VnShift>): FreeWeek = week(inside = false, shifts)

        /** The week of somebody who is free in [times] and at no other time. */
        fun of(times: List<VnShift>): FreeWeek = week(inside = true, times)
    }
}

/** The stretches of a row of hours, one for each of its days; none of a row that makes no sense. */
private fun stretchesOf(row: VnShift): List<Stretch> {
    val from = clockTyped(row.from)?.let { it.hour * HOUR_MINUTES + it.minute } ?: return emptyList()
    val to = clockTyped(row.to)?.let { it.hour * HOUR_MINUTES + it.minute } ?: return emptyList()
    return row.days.filter { it in 0..6 }.map { Stretch(it * DAY_MINUTES + from, it * DAY_MINUTES + to + if (to <= from) DAY_MINUTES else 0) }
}

/** Stretches as rows of hours: those of different days with the same two times are one. */
private fun rows(found: List<Stretch>): List<VnShift> = found.groupBy { timeAt(it.from) to timeAt(it.to) }
    .map { (times, those) -> VnShift(those.map { dayAt(it.from) }.sorted(), times.first, times.second) }

/** How much of a part of a day somebody is free for: the [spans] of it, as shares of the whole, and for one that reaches to an end of the part [since] or [until] when. */
internal data class PartFree(val spans: List<Pair<Float, Float>>, val since: String? = null, val until: String? = null) {
    val none: Boolean get() = spans.isEmpty()
    val all: Boolean get() = spans.singleOrNull() == 0f to 1f
}
