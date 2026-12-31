package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/*
 * When people are free, when they are on holiday, and when everybody is free (server/hours.go and
 * free_times.go), from plugin 4.14.0. The server works it out: what it says of others is whether
 * they are free, whether they are away on holiday, and what their clock reads. Nobody's free times
 * but the reader's own ever reach the phone. They are kept as the hours somebody is not free
 * ([VnShift]), which until plugin 4.16.0 the apps asked for as work hours: the page asks when the
 * reader is free, and [FreeWeek] turns that into those.
 */

/** All the snapshot says of the free times: a word that moves whenever anybody's do. A plugin without them sends none. */
@Serializable
data class VnFreeTimesRef(val version: String = "")

/** Hours in which somebody is not free (or, as exact times, in which they are) on some [days] of the week, 0 for Sunday to 6: `HH:MM` on a 24 hour clock, and a [to] at or before [from] is on the day after. */
@Serializable
data class VnShift(val days: List<Int> = emptyList(), val from: String = "", val to: String = "")

/** A holiday, its [first] and [last] day in it (`YYYY-MM-DD`): free all day, or [away] and not free. [zone] is where they are then, "" for that of their free times, and for one who is away. */
@Serializable
data class VnDaysOff(val first: String = "", val last: String = "", val away: Boolean = false, val zone: String = "")

/** `GET /me/hours`: what the reader entered. Without [set] they never have. No [shifts] is free all day, every day. */
@Serializable
data class VnHours(
    val set: Boolean = false,
    val zone: String = "",
    val shifts: List<VnShift> = emptyList(),
    val off: List<VnDaysOff> = emptyList(),
    val savedAt: Long = 0,
)

/** Somebody who added their free times. */
@Serializable
data class VnFreePerson(val userId: String = "", val who: String = "")

/** What somebody's clock reads, in minutes ahead of UTC. */
@Serializable
data class VnFreeClock(val userId: String = "", val offset: Int = 0)

/** A time to start at: the stretch around it ([from], [to]) in which nobody else drops out, who is [out], who of those is on [holiday], and whose clock differs from the reader's. */
@Serializable
data class VnFreeStart(
    val start: Long = 0,
    val from: Long = 0,
    val to: Long = 0,
    val out: List<String> = emptyList(),
    val holiday: List<String> = emptyList(),
    val clocks: List<VnFreeClock> = emptyList(),
)

/** One of the reader's days, and the [best] time on it; null when none suits enough people. */
@Serializable
data class VnFreeDay(val date: String = "", val best: VnFreeStart? = null)

/** The time that was asked about, and a [better] one close to it when there is one. */
@Serializable
data class VnFreeAsked(
    val start: Long = 0,
    val out: List<String> = emptyList(),
    val holiday: List<String> = emptyList(),
    val clocks: List<VnFreeClock> = emptyList(),
    val better: VnFreeStart? = null,
)

/** `GET /free-times`: the two weeks from the reader's today, with the date of the best of them ([pick]). */
@Serializable
data class VnFreeTimes(
    val people: List<VnFreePerson> = emptyList(),
    val days: List<VnFreeDay> = emptyList(),
    val pick: String = "",
    val asked: VnFreeAsked? = null,
)

/** The reader's free times as `PUT /me/hours` takes them: all of them, every time. A holiday in the zone of the rest names none. */
internal fun hoursBody(h: VnHours): JsonObject = buildJsonObject {
    put("zone", h.zone)
    putJsonArray("shifts") {
        h.shifts.forEach { s ->
            add(buildJsonObject {
                putJsonArray("days") { s.days.forEach { add(it) } }
                put("from", s.from)
                put("to", s.to)
            })
        }
    }
    putJsonArray("off") {
        h.off.forEach { o ->
            add(buildJsonObject {
                put("first", o.first)
                put("last", o.last)
                put("away", o.away)
                if (o.zone.isNotEmpty() && o.zone != h.zone) put("zone", o.zone)
            })
        }
    }
}

internal suspend fun VillaNetApi.myHours(): VnHours = get("/me/hours", VnHours.serializer())

internal suspend fun VillaNetApi.saveHours(h: VnHours): VnHours = put("/me/hours", hoursBody(h), VnHours.serializer()) ?: h

internal suspend fun VillaNetApi.removeHours() { delete<Unit>("/me/hours", null) }

/** What a server says when it can't read, save or remove them. Before plugin 4.16.0 it calls them work hours, which people took for the times they are free. */
internal fun freeTimesSaid(words: String): String = words.replace("work hours", "free times")

/**
 * When everybody is free, by the calendar of [zone]; with [at], who is at that time as well, for the
 * plan [plan] when it is that one that would move. Cancelled while it is out (another time was
 * chosen), the request is cancelled on the wire too.
 */
internal suspend fun VillaNetApi.freeTimes(zone: String, at: Long? = null, plan: String? = null): VnFreeTimes {
    val path = "/free-times?zone=${enc(zone)}" + (if (at != null) "&at=$at" else "") + (if (plan != null) "&plan=${enc(plan)}" else "")
    return exchangeAborting(req(path).get().build(), VnFreeTimes.serializer()).second ?: VnFreeTimes()
}
