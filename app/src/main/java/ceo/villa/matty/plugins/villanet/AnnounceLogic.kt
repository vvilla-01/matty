package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// Announcements without anything drawn: what can be seen to be wrong before the server is asked, a
// schedule and a copy in words, and the message as people will see it. The rules and most of the
// sentences are the web panel's (its announceLogic.ts), which are the server's own.

internal const val ANNOUNCE_NAME_MOST = 80
internal const val ANNOUNCE_CHANNELS_MOST = 20
internal const val ANNOUNCE_FIELDS_MOST = 25
internal const val ANNOUNCE_MESSAGE_MOST = 16_383
internal const val ANNOUNCE_TEXT_MOST = 4_096
internal const val ANNOUNCE_TITLE_MOST = 256
internal const val ANNOUNCE_FOOTER_MOST = 2_048
internal const val ANNOUNCE_VALUE_MOST = 1_024
internal const val ANNOUNCE_EVERY_MOST = 365

/** The sentences the server refuses with, said before it is asked where that can be told. */
internal object AnnounceWords {
    const val NAME = "Give it a name."
    const val NAME_LONG = "The name is longer than $ANNOUNCE_NAME_MOST characters."
    const val EMPTY = "Write a message or fill in the card."
    const val CHANNELS = "Choose at least one channel to post in."
    const val MANY_CHANNELS = "Choose at most $ANNOUNCE_CHANNELS_MOST channels."
    const val MENTION = "Choose who is notified under Notify rather than typing @here, @channel or @all."
    const val COLOR = "The colour must look like #1c58d9."
    const val TITLE_LINK = "Give the card a title for its link."
    const val AUTHOR_LINK = "Give the card an author name for its link."
    const val CARD_LINK = "The card’s links must start https:// or http://. To open an app, link to an https page that opens it."
    const val PICTURE = "A picture must be an https address or a picture uploaded here."
    const val FIELDS = "A card takes at most $ANNOUNCE_FIELDS_MOST fields."
    const val ZONE = "Choose a time zone, such as Europe/London."
    const val DATE = "Choose the date it starts on."
    const val TIME = "Choose a time of day, such as 09:00."
    const val EVERY = "Every so many days takes a number from 1 to $ANNOUNCE_EVERY_MOST."
    const val WEEKDAYS = "Choose at least one day of the week."
    const val END = "The last day can’t be before the first."
    const val PAST = "That date and time has passed. Choose a time from now on."
    const val NO_TIME_LEFT = "That schedule has no time left to post: its last day has passed."
    const val READY_MADE = "Comes with Matty. Change it, pause it or delete it as you like."
    const val OFF = "Posting announcements is off on this server, so nothing is posted. A test still goes to your own messages."
}

// ---- making one -----------------------------------------------------------------------------------

/** A new one, weekly at 09:00 from [today] on, that weekday, in [zone]. */
internal fun blankAnnouncement(zone: String, today: LocalDate): VnAnnouncement = VnAnnouncement(
    schedule = VnAnnounceSchedule(ANNOUNCE_WEEKLY, zone, today.toString(), "09:00", 7, listOf(weekdayNumber(today.dayOfWeek))),
)

/** All of [a] but who it is and when it was due, as a new one. */
internal fun duplicateOf(a: VnAnnouncement): VnAnnouncement = a.copy(
    id = "", name = cutPoints("${a.name} (copy)", ANNOUNCE_NAME_MOST), paused = false, next = null, finished = false, last = null,
)

/** [text] cut to [most] characters as the server counts them, never in the middle of one. */
internal fun cutPoints(text: String, most: Int): String =
    if (text.codePointCount(0, text.length) <= most) text else text.substring(0, text.offsetByCodePoints(0, most))

internal fun points(text: String): Int = text.codePointCount(0, text.length)

/** Sunday is 0, as the server counts the days of a week. */
internal fun weekdayNumber(d: DayOfWeek): Int = d.value % 7
internal fun weekdayOf(n: Int): DayOfWeek? = if (n in 0..6) DayOfWeek.of(if (n == 0) 7 else n) else null

/** The week's days as the calendar on the wall has them, Monday first. */
internal val WEEK = listOf(1, 2, 3, 4, 5, 6, 0)

private fun String.trimmedEnd() = trimEnd(' ', '\t', '\r', '\n')

/** What the server keeps of what was typed: no space around it, and no empty fields. */
internal fun tidied(a: VnAnnouncement): VnAnnouncement {
    val c = a.card
    return a.copy(
        name = a.name.trim(), message = a.message.trimmedEnd(),
        card = c.copy(
            color = c.color.trim(), pretext = c.pretext.trimmedEnd(), authorName = c.authorName.trim(), authorIcon = c.authorIcon.trim(), authorLink = c.authorLink.trim(),
            title = c.title.trim(), titleLink = c.titleLink.trim(), text = c.text.trimmedEnd(),
            fields = c.fields.map { VnCardField(it.title.trim(), it.value.trimmedEnd(), it.short) }.filter { it.title.isNotEmpty() || it.value.isNotEmpty() },
            image = c.image.trim(), thumb = c.thumb.trim(), footer = c.footer.trim(), footerIcon = c.footerIcon.trim(),
        ),
        schedule = a.schedule.copy(zone = a.schedule.zone.trim(), end = if (a.schedule.kind == ANNOUNCE_ONCE) "" else a.schedule.end.trim()),
    )
}

/** Whether nothing of the card would show: a colour or a link alone is no card. */
internal fun cardEmpty(c: VnCard): Boolean =
    listOf(c.pretext, c.authorName, c.authorIcon, c.title, c.text, c.image, c.thumb, c.footer).all { it.isEmpty() } && c.fields.isEmpty()

// ---- what is wrong with it ------------------------------------------------------------------------

/** Mattermost drops marks such as _ and . off the ends of a word, so only a letter or a digit beside it keeps a mention from being one. */
private val EVERYBODY = Regex("(^|[^\\p{L}\\p{N}])@(here|channel|all)($|[^\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
private val COLOR = Regex("#[0-9a-fA-F]{6}")
private val WEB_LINK = Regex("https?://[^\\s/?#]+.*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val CLOCK = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")

private fun markedTexts(a: VnAnnouncement): List<String> = listOf(a.message, a.card.pretext, a.card.text) + a.card.fields.map { it.value }

/** The first thing that can be seen to be wrong with the message and the card, all a test needs; null when nothing can. The server looks at everything again. */
internal fun contentProblem(typed: VnAnnouncement, origin: String): String? {
    val a = tidied(typed)
    val c = a.card
    return when {
        a.message.isEmpty() && cardEmpty(c) -> AnnounceWords.EMPTY
        c.color.isNotEmpty() && !COLOR.matches(c.color) -> AnnounceWords.COLOR
        c.fields.size > ANNOUNCE_FIELDS_MOST -> AnnounceWords.FIELDS
        markedTexts(a).any { EVERYBODY.containsMatchIn(it) } -> AnnounceWords.MENTION
        c.titleLink.isNotEmpty() && c.title.isEmpty() -> AnnounceWords.TITLE_LINK
        c.authorLink.isNotEmpty() && c.authorName.isEmpty() -> AnnounceWords.AUTHOR_LINK
        listOf(c.titleLink, c.authorLink).any { it.isNotEmpty() && !WEB_LINK.matches(it) } -> AnnounceWords.CARD_LINK
        listOf(c.image, c.thumb, c.authorIcon, c.footerIcon).any { it.isNotEmpty() && !cardPicture(it, origin) } -> AnnounceWords.PICTURE
        else -> null
    }
}

private val HTTPS_PICTURE = Regex("https://[^\\s/?#@]+([/?][^\\s#]*)?", RegexOption.IGNORE_CASE)
private val UPLOADED = Regex(".*/static/announce/[0-9a-f]{16}")

/** Whether a card may show the picture at [address]: an https one, or one uploaded to the server at [origin]. */
internal fun cardPicture(address: String, origin: String): Boolean =
    HTTPS_PICTURE.matches(address) || (origin.isNotEmpty() && address.startsWith("$origin/") && UPLOADED.matches(address))

/** What is wrong with a schedule however late it is; null when nothing is. */
internal fun scheduleProblem(s: VnAnnounceSchedule): String? {
    val first = dayTyped(s.date)
    return when {
        zoneOf(s.zone) == null -> AnnounceWords.ZONE
        first == null -> AnnounceWords.DATE
        !CLOCK.matches(s.time) -> AnnounceWords.TIME
        s.kind == ANNOUNCE_DAYS && s.every !in 1..ANNOUNCE_EVERY_MOST -> AnnounceWords.EVERY
        s.kind == ANNOUNCE_WEEKLY && s.weekdays.isEmpty() -> AnnounceWords.WEEKDAYS
        s.kind != ANNOUNCE_ONCE && s.end.isNotBlank() && dayTyped(s.end).let { it == null || it < first } -> AnnounceWords.END
        else -> null
    }
}

/** Whether every time of the schedule has passed. The server asks this only of a new one and of a schedule that was changed. */
internal fun timeProblem(s: VnAnnounceSchedule, now: Long): String? {
    if (s.kind == ANNOUNCE_ONCE) return AnnounceWords.PAST.takeIf { (zonedMoment(s.date, s.time, s.zone) ?: return null) < now }
    if (s.end.isBlank()) return null
    return AnnounceWords.NO_TIME_LEFT.takeIf { (zonedMoment(s.end.trim(), s.time, s.zone) ?: return null) < now }
}

/** The first thing wrong with [typed], for saving; [was] is what it was before the change, null for a new one. */
internal fun announceProblem(typed: VnAnnouncement, was: VnAnnouncement?, now: Long, origin: String): String? {
    val a = tidied(typed)
    return when {
        a.name.isEmpty() -> AnnounceWords.NAME
        points(a.name) > ANNOUNCE_NAME_MOST -> AnnounceWords.NAME_LONG
        a.channels.isEmpty() -> AnnounceWords.CHANNELS
        a.channels.size > ANNOUNCE_CHANNELS_MOST -> AnnounceWords.MANY_CHANNELS
        else -> contentProblem(a, origin) ?: scheduleProblem(a.schedule)
            ?: if (was == null || was.schedule != a.schedule) timeProblem(a.schedule, now) else null
    }
}

private val SCHEME = Regex("\\]\\(\\s*<?([A-Za-z][A-Za-z0-9+.-]*):|(?:^|[^A-Za-z0-9+.-])([A-Za-z][A-Za-z0-9+.-]*)://")

/** A whole https link. A link inside one, as in the one Obtainium's own site gives, is that page's to open. */
private val WEB_LINK_IN_TEXT = Regex("(^|[^A-Za-z0-9+.-])https?://[^\\s<>()\\[\\]]*", RegexOption.IGNORE_CASE)

/** A sentence for each kind of link in it that most apps won't open, Matty among them. The server warns of the same as it saves. */
internal fun linkWarnings(a: VnAnnouncement): List<String> = markedTexts(a)
    .flatMap { text -> SCHEME.findAll(WEB_LINK_IN_TEXT.replace(text, "$1 ")).map { m -> (m.groupValues[1].ifEmpty { m.groupValues[2] }).lowercase(Locale.ROOT) } }
    .filter { it != "http" && it != "https" && it != "mailto" }.distinct().sorted()
    .map { "Links that start $it:// open only where an app takes them, and Matty opens only https, http and email links. Link to an https page that opens the app instead." }

// ---- days and times -------------------------------------------------------------------------------

internal fun dayTyped(text: String): LocalDate? = if (text.length != 10) null else runCatching { LocalDate.parse(text) }.getOrNull()
internal fun clockTyped(text: String): LocalTime? = if (CLOCK.matches(text)) LocalTime.parse(text) else null
internal fun clockSent(t: LocalTime): String = "%02d:%02d".format(Locale.ROOT, t.hour, t.minute)

/** The zone called [name]; null for none, and for "Local", which would be the server's own. */
internal fun zoneOf(name: String): ZoneId? = name.trim().takeIf { it.isNotEmpty() && !it.equals("local", ignoreCase = true) }?.let { runCatching { ZoneId.of(it) }.getOrNull() }

/**
 * When a day and a time of day are in a zone (ms), as the server takes it: a time the clock skips
 * that day is moved on by the skip, and of a time it passes twice it is the first. Java's own rules.
 */
internal fun zonedMoment(date: String, time: String, zone: String): Long? {
    val day = dayTyped(date) ?: return null
    val clock = clockTyped(time) ?: return null
    return day.atTime(clock).atZone(zoneOf(zone) ?: return null).toInstant().toEpochMilli()
}

/** The zones to choose from that [query] finds, as people know them: a place, and UTC. */
internal fun zoneChoices(query: String, all: Collection<String> = ZoneId.getAvailableZoneIds()): List<String> {
    val q = query.trim().replace(' ', '_')
    return all.filter { (it == "UTC" || '/' in it) && !it.startsWith("Etc/") && !it.startsWith("SystemV/") && it.contains(q, ignoreCase = true) }.sorted()
}

/** [zones] with the one chosen [now] and the phone's [own] at the top, where they are seen before the whole world's. The chosen one is there whatever it is called. */
internal fun likelyFirst(zones: List<String>, now: String, own: String): List<String> =
    (listOfNotNull(now.takeIf { zoneOf(it) != null }, own.takeIf { it in zones }) + zones).distinct()

private fun dayName(n: Int): String? = weekdayOf(n)?.getDisplayName(TextStyle.FULL, Locale.ENGLISH)

/** A zone's name as people read it: "America/New York", "UTC". */
internal fun zoneShown(zone: String): String = zone.trim().removePrefix("Etc/").replace('_', ' ')

/** "2026-10-05" as the phone writes a date; as it is when it is none. */
internal fun dayShown(date: String, locale: Locale = Locale.getDefault()): String =
    dayTyped(date)?.let { DateTimeFormatter.ofPattern("EEE d MMM uuuu", locale).format(it) } ?: date

/** "Every day", "Every 3 days", or, for whole weeks, with the weekday they fall on: "Every 2 weeks on Saturday". */
private fun everyWords(s: VnAnnounceSchedule): String {
    val weekday = dayTyped(s.date)?.dayOfWeek?.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
    return when {
        s.every == 1 -> "Every day"
        weekday == null || s.every <= 0 || s.every % 7 != 0 -> "Every ${s.every} days"
        s.every == 7 -> "Every $weekday"
        else -> "Every ${s.every / 7} weeks on $weekday"
    }
}

/** "Every month on the first Saturday", by which weekday of its month the first day is. The fifth one is the last, which every month has. */
private fun monthWords(s: VnAnnounceSchedule): String {
    val first = dayTyped(s.date) ?: return "Every month"
    val which = listOf("first", "second", "third", "fourth", "last")[(first.dayOfMonth - 1) / 7]
    return "Every month on the $which ${first.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"
}

/** "Every Monday and Thursday at 09:00, Europe/London, until Mon 1 Mar 2027". */
internal fun scheduleWords(s: VnAnnounceSchedule, locale: Locale = Locale.getDefault()): String {
    val until = if (s.kind != ANNOUNCE_ONCE && s.end.isNotBlank()) ", until ${dayShown(s.end, locale)}" else ""
    val where = if (s.zone.isNotBlank()) ", ${zoneShown(s.zone)}" else ""
    return when (s.kind) {
        ANNOUNCE_ONCE -> "Once, on ${dayShown(s.date, locale)} at ${s.time}$where"
        ANNOUNCE_DAYS -> "${everyWords(s)} at ${s.time} from ${dayShown(s.date, locale)}$where$until"
        ANNOUNCE_MONTHLY -> "${monthWords(s)} at ${s.time} from ${dayShown(s.date, locale)}$where$until"
        else -> {
            val days = s.weekdays.distinct().sortedBy { WEEK.indexOf(it) }.mapNotNull(::dayName)
            val named = if (days.size <= 1) days.joinToString("") else days.dropLast(1).joinToString(", ") + " and " + days.last()
            "Every $named at ${s.time}$where$until"
        }
    }
}

/** A moment in the announcement's own zone: "Mon 11 Jan, 09:00", with the year when it is another than now's. */
internal fun whenWords(at: Long, zone: String, now: Long, locale: Locale = Locale.getDefault()): String {
    val where = zoneOf(zone) ?: ZoneId.systemDefault()
    val then = Instant.ofEpochMilli(at).atZone(where)
    val year = if (then.year == Instant.ofEpochMilli(now).atZone(where).year) "" else " uuuu"
    return DateTimeFormatter.ofPattern("EEE d MMM$year, HH:mm", locale).format(then)
}

// ---- what became of it ----------------------------------------------------------------------------

/** Under an announcement in the list: when it is posted next, or why it isn't. */
internal fun stateWords(a: VnAnnouncement, on: Boolean, now: Long, locale: Locale = Locale.getDefault()): String {
    val next = a.next
    return when {
        a.paused -> "Paused"
        a.finished || next == null -> "Finished: it has no time left to post"
        !on -> "Posting is off"
        else -> "Next: ${whenWords(next, a.schedule.zone, now, locale)}"
    }
}

/** Where it is posted: the channels by name, the first few of them. */
internal fun channelsWords(a: VnAnnouncement): String {
    val names = a.channels.map { a.channelNames[it].orEmpty().ifBlank { "a channel that is gone" } }
    return when {
        names.isEmpty() -> "No channels"
        names.size <= 3 -> names.joinToString(", ")
        else -> names.take(2).joinToString(", ") + " and ${names.size - 2} more"
    }
}

/** One line of the history. A note that is a sentence follows it; a short one joins the list after "posted". */
internal fun copyWords(c: VnAnnounceCopy, channel: String, zone: String, now: Long, locale: Locale = Locale.getDefault()): String {
    val where = if (channel.isBlank()) "" else " in $channel"
    val due = whenWords(if (c.`for` > 0) c.`for` else c.at, zone, now, locale)
    val at = whenWords(c.at, zone, now, locale)
    val note = c.note.trim()
    return when (c.state) {
        "missed" -> if (where.isEmpty()) "$due: ${note.ifEmpty { "Missed." }}" else "$due: not posted$where. $note".trim()
        "failed" -> "$at: not posted$where. $note".trim()
        "removed" -> "$at: posted$where, removed when the next copy was posted. $note".trim()
        "claimed" -> "$at: being posted$where."
        else -> {
            val how = when (c.how) { "now" -> " with Post now"; "late" -> " late"; else -> "" }
            val sentence = note.endsWith(".")
            val extra = listOfNotNull("pinned".takeIf { c.pinned }, "edited".takeIf { c.edited > 0 }, note.takeIf { it.isNotEmpty() && !sentence })
            "$at: posted$where$how" + extra.joinToString("") { ", $it" } + "." + if (sentence) " $note" else ""
        }
    }
}

/** What Post now did, from the copies it made: everywhere, in some of the channels, or nowhere, and why. */
internal fun postedNowWords(name: String, copies: List<VnAnnounceCopy>): String {
    val posted = copies.count { it.state == "posted" }
    return when {
        copies.isNotEmpty() && posted == 0 -> copies.firstOrNull { it.note.isNotBlank() }?.let { "Not posted: ${it.note}" } ?: "Not posted."
        posted < copies.size -> "Posted “$name” in $posted of ${copies.size} channels. Its history says why not in the others."
        else -> "Posted “$name”. Its history says where."
    }
}

internal fun pausedWords(a: VnAnnouncement): String = when {
    a.paused -> "Paused “${a.name}”."
    a.finished -> "Resumed “${a.name}”. It has no time left to post."
    else -> "Resumed “${a.name}”. It is posted from its next time on."
}

/** [copies]: the copies already posted were to be changed too. */
internal fun savedWords(s: AnnounceSaved, copies: Boolean = false): String = listOfNotNull(
    "Saved “${s.announcement.view.name}”.",
    if (s.edited > 0) "The last copy was changed in ${if (s.edited == 1) "one channel" else "${s.edited} channels"}."
    else "No copy was changed: none could be found where it was posted.".takeIf { copies },
).plus(s.warnings).joinToString(" ")

internal fun deleteAnnouncementWords(a: VnAnnouncement): AskWords = AskWords(
    "Delete “${a.name}”?",
    "It is posted no more, and its history goes. Copies already posted stay, with their pictures.",
    "Delete",
)

/** Posting at once goes to people's channels and can't be called back, so it asks first. */
internal fun postNowWords(a: VnAnnouncement): AskWords {
    val told = when (a.notify) {
        "here" -> " Everybody online in them is notified."
        "channel" -> " Everybody in them is notified."
        else -> ""
    }
    return AskWords(
        "Post “${a.name}” now?",
        "It is posted in ${channelsWords(a)} at once.$told Its schedule stays as it is.",
        "Post now", destructive = false,
    )
}

internal fun notifyWords(notify: String): String = when (notify) {
    "here" -> "@here: people online in the channel"
    "channel" -> "@channel: everybody in the channel"
    else -> "Nobody"
}

// ---- as people will see it ------------------------------------------------------------------------

/** The message as the bot posts it: who is notified first, then the words. */
internal fun messageShown(typed: VnAnnouncement): String {
    val a = tidied(typed)
    val mention = when (a.notify) { "here" -> "@here"; "channel" -> "@channel"; else -> "" }
    return listOf(mention, a.message).filter { it.isNotEmpty() }.joinToString("\n")
}

/** The post the bot would make, to be drawn as any message is; only pictures a card may show are in it. */
internal fun previewPost(typed: VnAnnouncement, origin: String): Post {
    val a = tidied(typed)
    val c = a.card
    fun picture(address: String) = address.takeIf { cardPicture(it, origin) }.orEmpty()
    val cards: JsonArray = if (cardEmpty(c)) JsonArray(emptyList()) else buildJsonArray {
        add(buildJsonObject {
            put("color", c.color.takeIf { COLOR.matches(it) }.orEmpty()); put("pretext", c.pretext)
            put("author_name", c.authorName); put("author_icon", picture(c.authorIcon)); put("author_link", c.authorLink)
            put("title", c.title); put("title_link", c.titleLink); put("text", c.text)
            put("fields", buildJsonArray { c.fields.forEach { f -> add(buildJsonObject { put("title", f.title); put("value", f.value); put("short", f.short) }) } })
            put("image_url", picture(c.image)); put("thumb_url", picture(c.thumb)); put("footer", c.footer); put("footer_icon", picture(c.footerIcon))
        })
    }
    return MattermostJson.decodeFromJsonElement(Post.serializer(), buildJsonObject {
        put("id", "preview:announcement")
        put("message", messageShown(a))
        put("props", JsonObject(mapOf("attachments" to cards)))
    })
}
