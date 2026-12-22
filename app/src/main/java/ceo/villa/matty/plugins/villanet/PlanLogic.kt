package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.ui.chat.dateLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * What the screens say of planned streams and of the titles they are about, worked out from the
 * snapshot, a clock and the phone's time zone alone. The limits are the plugin's own
 * (server/community.go, server/media.go); it judges every change again and its word stands.
 */

/** How long after its start a plan stays listed: that is when people look for it. */
internal const val PLAN_LISTED_MS = 3 * 3_600_000L

/** How far ahead a stream may be planned. */
internal const val PLAN_AHEAD_MS = 90 * 24 * 3_600_000L

/** A time chosen now and saved in a moment must still be ahead when the server looks at it. */
internal const val PLAN_SLACK_MS = 60_000L

/** The longest a plan's title, or what is on, may be, in characters. */
internal const val PLAN_TITLE_MAX = 80

/** The shortest words the plugin looks up. The longest are [PLAN_TITLE_MAX]. */
internal const val TITLE_QUERY_MIN = 2

internal const val KIND_MOVIE = "movie"
internal const val KIND_GAME = "game"

private val PLAN_ID = Regex("^[0-9a-f]{16}$")

/** Whether [id] can be a plan's: a post of the plan type made by hand can carry anything. */
internal fun isPlanId(id: String): Boolean = PLAN_ID.matches(id)

// ---- which plans ---------------------------------------------------------------------------------

/** The plans still listed at [now], soonest first, in the server's own order. */
internal fun plansListed(schedule: List<VnPlan>, now: Long): List<VnPlan> =
    schedule.filter { it.startsAt + PLAN_LISTED_MS > now }.sortedWith(compareBy({ it.startsAt }, { it.id }))

/** The streams [userId] has planned, for their profile. */
internal fun plansOf(schedule: List<VnPlan>, userId: String, now: Long): List<VnPlan> =
    if (userId.isEmpty()) emptyList() else plansListed(schedule, now).filter { it.userId == userId }

// ---- how a plan stands ---------------------------------------------------------------------------

/** Somebody of a plan who is on the air: their stream's [handle], and [who] they are. */
internal data class PlanWatch(val handle: String, val who: String)

/**
 * Whose stream a plan leads to at [now]: once its time has come, its host's, or else the first of
 * those in on it who is on the air. Being on the air says nothing of a plan for later: somebody
 * streaming tonight hasn't started tomorrow's.
 */
internal fun planWatchOf(p: VnPlan, people: Map<String, VnPersonFacts>, now: Long): PlanWatch? {
    if (p.startsAt > now) return null
    return (listOf(VnWatcher(p.userId, p.who)) + p.joined.orEmpty()).firstNotNullOfOrNull { w ->
        people[w.userId]?.live?.takeIf { w.userId.isNotEmpty() && it.isNotEmpty() }?.let { PlanWatch(it, w.who) }
    }
}

/** How a plan posted in a chat stands. */
internal enum class PlanState { Waiting, Upcoming, Due, Live, Ended, Cancelled }

/** The card of a plan posted in a chat: [plan] while it is listed, and [startsAt] as it now is. */
internal data class PlanCard(val state: PlanState, val plan: VnPlan?, val startsAt: Long, val watch: PlanWatch? = null)

/**
 * The card of plan [id], whose post says it starts at [postStartsAt]. The post carries nothing
 * else, so before the first snapshot there is only the time, and once the plan is off the list
 * nothing of it is shown but whether its time had passed.
 */
internal fun planCardOf(id: String, postStartsAt: Long, snap: VnSnapshot?, now: Long): PlanCard {
    if (snap == null) return PlanCard(PlanState.Waiting, null, postStartsAt)
    val p = snap.schedule.firstOrNull { it.id == id }
        ?: return PlanCard(if (now >= postStartsAt + PLAN_LISTED_MS) PlanState.Ended else PlanState.Cancelled, null, postStartsAt)
    val watch = planWatchOf(p, snap.people, now)
    val state = when {
        watch != null -> PlanState.Live
        p.startsAt <= now -> PlanState.Due
        else -> PlanState.Upcoming
    }
    return PlanCard(state, p, p.startsAt, watch)
}

/** The one sentence of a card with no plan to show; null for one that has. */
internal fun planCardSentence(state: PlanState): String? = when (state) {
    PlanState.Waiting -> "Loading…"
    PlanState.Ended -> "This stream has been and gone."
    PlanState.Cancelled -> "This plan was cancelled."
    else -> null
}

/** What the reader may do with a plan besides joining it, as the server decides it. */
internal data class PlanTools(val change: Boolean, val cancel: Boolean, val share: Boolean) {
    val any: Boolean get() = change || cancel || share
}

/**
 * Changing a plan is for whoever made it, while linked. Cancelling it needs no link, so that a plan
 * can't outlive its owner's link, and a system admin may cancel anybody's. Any plan can be shared
 * by a linked reader.
 */
internal fun planToolsOf(mine: Boolean, admin: Boolean, linked: Boolean) =
    PlanTools(change = mine && linked, cancel = mine || admin, share = linked)

// ---- words ---------------------------------------------------------------------------------------

private fun minutesTo(at: Long, now: Long): Long = Math.round((at - now) / 60_000.0)

/**
 * The first word on a plan: how soon while that is something to act on (under four hours), the
 * day after that, and once its time has come whether it is on.
 */
internal fun planLead(startsAt: Long, now: Long, zone: ZoneId, live: Boolean = false): String {
    if (live) return "Live now"
    if (startsAt <= now) return "Due now"
    val minutes = minutesTo(startsAt, now)
    return when {
        minutes < 1 -> "Starting now"
        minutes < 60 -> "In $minutes min"
        minutes < 240 -> Math.round(minutes / 60.0).let { if (it == 1L) "In 1 hour" else "In $it hours" }
        else -> planDay(startsAt, now, zone)
    }
}

/** The date of a plan with its weekday, by the calendar where the phone is: "Fri Oct 17". */
internal fun planDate(at: Long): String =
    dayOf(at, ZoneId.systemDefault()).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + dateLabel(at)

/** How far off a plan is, after its date: "in 40 min", "in 3 hours", "tomorrow", "in 3 days". */
internal fun planAway(startsAt: Long, now: Long, zone: ZoneId): String {
    val minutes = minutesTo(startsAt, now)
    if (startsAt <= now || minutes < 1) return "due now"
    if (minutes < 60) return "in $minutes min"
    val days = ChronoUnit.DAYS.between(dayOf(now, zone), dayOf(startsAt, zone))
    if (days == 0L || minutes < 240) return Math.round(minutes / 60.0).let { if (it == 1L) "in 1 hour" else "in $it hours" }
    return if (days == 1L) "tomorrow" else "in $days days"
}

/** Who is in beside the host: "with Bob", "with Bob and Erin", "with Bob and 3 others"; "" for nobody. */
internal fun planCompany(joined: List<VnWatcher>): String = when (joined.size) {
    0 -> ""
    1 -> "with ${joined[0].who}"
    2 -> "with ${joined[0].who} and ${joined[1].who}"
    else -> "with ${joined[0].who} and ${joined.size - 1} others"
}

/** What cancelling a plan asks first: whose it is when it isn't the reader's, and who else it lets down. */
internal fun cancelPlanWords(p: VnPlan, whenWords: String, mine: Boolean): String {
    val whose = if (mine) "" else " ${p.who.ifBlank { "Somebody" }} planned it."
    val joined = p.joined.orEmpty()
    val others = when (joined.size) {
        0 -> ""
        1 -> " ${joined[0].who} has joined it."
        2 -> " ${joined[0].who} and ${joined[1].who} have joined it."
        else -> " ${joined[0].who} and ${joined.size - 1} others have joined it."
    }
    return "“${p.title}” ($whenWords) goes from the list for everybody.$whose$others"
}

/** What sharing a plan into [channel] says afterwards; [stillThere] is whether the earlier post still is, for a repeat. */
internal fun planSharedWords(channel: String, repeat: Boolean, stillThere: Boolean): String = when {
    !repeat -> "Shared to $channel"
    stillThere -> "Already shared to $channel a moment ago"
    // The plugin answers a repeat within a minute with the earlier post, even a deleted one.
    else -> "You shared this plan to $channel less than a minute ago. You can share it again in a minute."
}

// ---- when ----------------------------------------------------------------------------------------

internal fun dayOf(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
internal fun timeOf(at: Long, zone: ZoneId): LocalTime = Instant.ofEpochMilli(at).atZone(zone).toLocalTime()

/**
 * The instant [day] and [time] mean in [zone]. Read from the calendar, not added up from midnight:
 * a day on which the clocks change is 23 or 25 hours long. A time the clocks skip is the next one
 * there is, which is what the editor then shows.
 */
internal fun instantOf(day: LocalDate, time: LocalTime, zone: ZoneId): Long = day.atTime(time).atZone(zone).toInstant().toEpochMilli()

/** Where a new plan starts out: an hour from now, up to the next half hour. */
internal fun defaultStart(now: Long, zone: ZoneId): Long {
    val soon = Instant.ofEpochMilli(now).atZone(zone).plusHours(1).truncatedTo(ChronoUnit.MINUTES)
    val up = (30 - soon.minute % 30) % 30
    return soon.plusMinutes(up.toLong()).toInstant().toEpochMilli()
}

/**
 * What is wrong with a start at [startsAt], or null. A plan being changed keeps the time it had
 * ([was]) even once that has passed: mending its title must not move it.
 */
internal fun startTrouble(startsAt: Long, was: Long?, now: Long): String? = when {
    startsAt == was -> null
    startsAt < now + PLAN_SLACK_MS -> "That time has passed. Pick a later one."
    startsAt > now + PLAN_AHEAD_MS -> "A stream can be planned up to 90 days ahead."
    else -> null
}

/** The days a stream may be planned on: today up to the last one within the plugin's reach. */
internal fun planDays(now: Long, zone: ZoneId): ClosedRange<LocalDate> = dayOf(now, zone)..dayOf(now + PLAN_AHEAD_MS, zone)

/** The date picker counts days as midnights in UTC, wherever the phone is. */
internal fun pickerMillis(day: LocalDate): Long = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
internal fun pickerDay(utcMillis: Long): LocalDate = dayOf(utcMillis, ZoneOffset.UTC)

// ---- titles --------------------------------------------------------------------------------------

/** [text] as a title may be: on one line, and no longer than the plugin keeps, never cut inside a character. */
internal fun cutTitle(text: String): String {
    val line = text.replace('\n', ' ').replace('\r', ' ')
    return if (line.codePointCount(0, line.length) <= PLAN_TITLE_MAX) line else line.substring(0, line.offsetByCodePoints(0, PLAN_TITLE_MAX))
}

/** The words to look up for [title], as the plugin reads them (one space for a run of them); null while there are too few. */
internal fun titleQuery(title: String): String? {
    val q = title.trim().replace(Regex("\\s+"), " ")
    return q.takeIf { it.codePointCount(0, it.length) in TITLE_QUERY_MIN..PLAN_TITLE_MAX }
}

/** Whether a title of [mediaKind] goes with a plan of [category]: a series is watched together as a movie is. */
internal fun titleFits(mediaKind: String, category: String): Boolean = when (mediaKind) {
    "game" -> category == KIND_GAME
    "movie", "tv" -> category == KIND_MOVIE
    else -> false
}

/**
 * What the title box looks up for a stream of [category]: null for neither kind, and while this
 * server is known not to look that kind up. [lookups] is null with a plugin that doesn't say:
 * then it is asked, and answers with a sentence when it can't.
 */
internal fun lookupKind(category: String, lookups: VnLookups?): String? = when (category) {
    KIND_MOVIE -> category.takeIf { lookups?.movies != false }
    KIND_GAME -> category.takeIf { lookups?.games != false }
    else -> null
}

/** "Movie", "TV series" or "Game": the title's own kind, else the plan's; "" when nobody said. */
internal fun titleKindWords(kind: String, category: String = ""): String = when (kind.ifEmpty { category }) {
    "movie" -> "Movie"
    "tv" -> "TV series"
    "game" -> "Game"
    else -> ""
}

/** "Heat · 1995 · Movie": which title it is, in one line. */
internal fun titleLine(m: VnMedia): String = listOf(m.title, m.year, titleKindWords(m.kind)).filter { it.isNotBlank() }.joinToString(" · ")

/** The line under a title a search found. IGDB asks to be named where its titles are listed. */
internal fun foundLine(t: VnTitle): String = listOf(
    t.label.ifBlank { titleKindWords(t.kind) }, t.year, if (t.ref.startsWith("igdb:")) "IGDB" else "",
).filter { it.isNotBlank() }.joinToString(" · ")

/** What is on a stream, in one line: "Playing ELDEN RING", "Watching Heat". */
internal fun onNowWords(np: VnNowPlaying): String = (if (np.category == KIND_GAME) "Playing " else "Watching ") + np.title

/** Whether the smallest picture of [ref] is a wide one: Steam's is, posters and box art are tall. */
internal fun wideArt(ref: String): Boolean = ref.startsWith("steam:")

/** Which of the plugin's sizes draws [ref] tall and small: a game's box art, or a poster's smallest. */
internal fun tallSize(ref: String): String = if (ref.startsWith("steam:") || ref.startsWith("igdb:")) "cover" else "thumb"

/**
 * What the start in the plan editor means, under its date and time: how far off it is, by which
 * clock, and that nobody has to work out the difference.
 */
internal fun startNote(startsAt: Long, now: Long, zone: ZoneId): String {
    val away = planAway(startsAt, now, zone)
    return (if (away == "due now") "Its time has come." else "Starts $away, by this phone's clock.") + " Everybody sees it in their own time."
}

/** Where a title can be read about: the page's [name] and its address. */
internal data class TitleLink(val name: String, val url: String)

/** The pages a title's link may lead to: the plugin's own list. */
private val TITLE_PAGES = listOf(
    "https://www.imdb.com/title/" to "IMDb",
    "https://www.themoviedb.org/movie/" to "TMDB",
    "https://www.themoviedb.org/tv/" to "TMDB",
    "https://store.steampowered.com/app/" to "Steam",
    "https://www.igdb.com/games/" to "IGDB",
)

/** [link] when it leads to one of those pages, whatever the server sent; null otherwise, and no link is drawn. */
internal fun titleLinkOf(link: String): TitleLink? =
    TITLE_PAGES.firstOrNull { (start, _) -> link.startsWith(start) && link.length > start.length && link.none { it.isWhitespace() || it.isISOControl() } }
        ?.let { (_, name) -> TitleLink(name, link) }

/** What the details sheet says of a plan's title, or of what is on a stream. */
internal data class TitleDetails(
    val headline: String,
    /** "Movie · 1995". */
    val kind: String,
    /** The title it is linked to, when the headline is somebody's own words. */
    val about: String,
    val facts: String,
    val overview: String,
    val link: TitleLink?,
    val source: String,
    val ref: String,
    val category: String,
)

internal fun titleDetails(title: String, category: String, media: VnMedia?): TitleDetails = TitleDetails(
    headline = title.ifBlank { media?.title.orEmpty() },
    kind = listOf(titleKindWords(media?.kind.orEmpty(), category), media?.year.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
    about = media?.title.orEmpty().takeUnless { it.trim().equals(title.trim(), ignoreCase = true) }.orEmpty(),
    facts = media?.facts.orEmpty(), overview = media?.overview.orEmpty(),
    link = media?.let { titleLinkOf(it.link) }, source = media?.source.orEmpty(), ref = media?.ref.orEmpty(), category = category,
)

/** What the row about the reader's own stream says: [title], a [hint] under it, and whether a tap reads again instead of opening the editor. */
internal data class OnNowWords(val title: String, val hint: String, val retry: Boolean = false)

/**
 * That row: what the reader said is on ([read]), or, with nothing said, what their card shows by
 * itself ([onCard], the title of a plan of theirs that has started). [live]: their stream is on.
 */
internal fun onNowRowWords(read: OnNowRead, onCard: VnNowPlaying?, live: Boolean): OnNowWords = when {
    read.said != null -> OnNowWords(onNowWords(read.said), if (live) "On your stream. Tap to change it." else "Shows once you are live. Tap to change it.")
    !read.known && read.trouble != null -> OnNowWords("What's on", "${read.trouble.trimEnd('.')}. Tap to try again.", retry = true)
    onCard != null -> OnNowWords(onNowWords(onCard), "From your plan. Tap to say something else.")
    !read.known -> OnNowWords("What's on", "Loading…", retry = true)
    else -> OnNowWords("Say what's on", "A movie, a show or a game, shown with your stream.")
}

// ---- the title box -------------------------------------------------------------------------------

/** What a list of matches is headed with: where they come from, as far as the server said ([lookups]). */
internal fun titlesHead(kind: String, lookups: VnLookups?): String = when {
    kind == KIND_MOVIE -> "Movies and shows on TMDB"
    lookups == null -> "Games"
    lookups.igdb -> "Games on Steam and IGDB"
    else -> "Games on Steam"
}

/** What to say under the matches for [query]: that there are none, or that one of the two sources didn't answer; null for nothing. */
internal fun titlesNote(kind: String, query: String, found: VnTitles, lookups: VnLookups?): String? {
    val missing = found.incomplete
    val other = if (missing == "Steam") "IGDB" else "Steam"
    val asked = when {
        kind == KIND_MOVIE -> "TMDB"
        lookups?.igdb == true -> "Steam or IGDB"
        else -> "Steam"
    }
    return when {
        found.results.isEmpty() && missing.isNotEmpty() -> "Nothing on $other called “$query”, and $missing did not answer just now."
        found.results.isEmpty() -> "Nothing on $asked called “$query”."
        missing.isNotEmpty() -> "$missing did not answer just now, so these are from $other alone."
        else -> null
    }
}

/** Where [query] is in [title], to show why it matched; null when it isn't, as typed. */
internal fun matchIn(title: String, query: String): IntRange? {
    val at = if (query.isBlank()) -1 else title.indexOf(query, ignoreCase = true)
    return if (at < 0) null else at until (at + query.length)
}
