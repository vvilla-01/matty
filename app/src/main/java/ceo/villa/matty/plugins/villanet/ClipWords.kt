package ceo.villa.matty.plugins.villanet

import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

// What the clips' screens say and decide, without anything drawn. The rules are the web panel's
// (its clipLogic.ts): the two clients of one server agree on what can be clipped, on what a
// handle may do, and on when a clip has gone.

/** The shortest clip the server takes. */
internal const val CLIP_MIN_MS = 5_000L

/** The handles move in steps of this. */
internal const val TRIM_STEP_MS = 100L

/** The most characters of a clip's name: the server cuts what is past them. */
internal const val CLIP_TITLE_MAX = 80

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

// ---- times and names -----------------------------------------------------------------------

private fun minutesAndSeconds(total: Long): String = "%d:%02d".format(total / 60, total % 60)

/**
 * How long something is, "0:45": to the nearest second, so two minutes cut at a keyframe a few
 * milliseconds short still says 2:00.
 */
internal fun clipTime(ms: Long): String = minutesAndSeconds((ms.coerceAtLeast(0) / 1000.0).roundToLong())

/** A point in a clip, "0:12": rounded down, as a player's clock is. */
internal fun clipClock(ms: Long): String = minutesAndSeconds(ms.coerceAtLeast(0) / 1000)

/** A length as a sentence says it: "45 seconds", "2 minutes", "2 minutes 30 seconds". */
internal fun lengthWords(seconds: Long): String {
    val whole = seconds.coerceAtLeast(0)
    if (whole < 120 && whole % 60 != 0L || whole == 0L) return counted(whole, "second")
    val rest = whole % 60
    return counted(whole / 60, "minute") + if (rest == 0L) "" else " " + counted(rest, "second")
}

/** Whose stream it is. One nobody has linked is known by its own title, which already reads as a stream. */
internal fun streamOf(userId: String, name: String): String = if (userId.isNotEmpty()) "$name's stream" else name.ifBlank { "a stream" }

/** How long ago [at] was: "just now", "2 min ago", "5 hours ago", "3 days ago". */
internal fun agoWords(at: Long, now: Long): String {
    val since = (now - at).coerceAtLeast(0)
    return when {
        since < MINUTE -> "just now"
        since < HOUR -> "${since / MINUTE} min ago"
        since < DAY -> counted(since / HOUR, "hour") + " ago"
        else -> counted(since / DAY, "day") + " ago"
    }
}

/**
 * When something goes: "goes in 52 min", "goes in 5 hours", "goes today", "goes tomorrow", "goes in 27
 * days", the days counted as the reader's calendar has them. Null for a clip the server keeps
 * ([at] 0), which doesn't go by age: its badge says why.
 */
internal fun goesWords(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String? {
    if (at <= 0) return null
    val left = at - now
    if (left <= MINUTE) return "goes in a moment"
    if (left < HOUR) return "goes in ${ceil(left / MINUTE.toDouble()).toLong()} min"
    if (left < 12 * HOUR) return "goes in " + counted((left / HOUR.toDouble()).roundToLong(), "hour")
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    return when (val days = ChronoUnit.DAYS.between(day(now), day(at))) {
        0L -> "goes today"
        1L -> "goes tomorrow"
        else -> "goes in $days days"
    }
}

/** On a clip's picture once it has three days or less: "Goes in 2 days", "Goes in 5 hours". Null before that, and for a kept one. */
internal fun lastDaysWords(at: Long, now: Long): String? {
    if (at <= 0) return null
    val left = (at - now).coerceAtLeast(0)
    if (left > 3 * DAY) return null
    return "Goes in " + if (left < 20 * HOUR) counted((left / HOUR.toDouble()).roundToLong().coerceAtLeast(1), "hour")
    else counted((left / DAY.toDouble()).roundToLong().coerceAtLeast(1), "day")
}

/** A file's size, "38 MB", "1.8 GB"; null when the server didn't say. */
internal fun sizeWords(bytes: Long): String? {
    if (bytes <= 0) return null
    val kb = bytes / 1024.0
    val mb = kb / 1024
    val gb = mb / 1024
    return when {
        gb >= 1 -> (if (gb < 10) "%.1f".format(java.util.Locale.ROOT, gb).removeSuffix(".0") else gb.roundToInt().toString()) + " GB"
        mb >= 1 -> "${mb.roundToInt()} MB"
        else -> "${kb.roundToInt().coerceAtLeast(1)} KB"
    }
}

/** Under a clip's name in the viewer: "Alice · clipped by Bob"; "Clipped by Alice" for somebody's clip of their own stream. */
internal fun clipByLine(clip: VnClip): String {
    val whose = clip.streamer.name.ifBlank { clip.streamer.displayName }
    val by = clip.clipper.name.ifBlank { clip.clipper.displayName }
    return when {
        by.isBlank() -> whose
        whose.isBlank() || (clip.clipper.userId.isNotEmpty() && clip.clipper.userId == clip.streamer.userId) -> "Clipped by $by"
        else -> "$whose · clipped by $by"
    }
}

/** How long a clip is, how old, and until when it is there: "0:45 · 3 days ago · goes in 27 days". */
internal fun clipFactsLine(clip: VnClip, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    listOfNotNull(clipTime(clip.durationMs), agoWords(clip.createdAt, now), goesWords(clip.expiresAt, now, zone)).joinToString(" · ")

/** All there is to know about a clip, behind the viewer's dots, a line each: its facts, what was on, and what the stream was called. */
internal fun clipDetails(clip: VnClip, now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    listOfNotNull(clipFactsLine(clip, now, zone), tagLine(clip.tag), clip.streamNote.trim().ifEmpty { null }?.let { "“$it”" }).joinToString("\n")

/** On a clip's tile: "3 days ago · 38 MB". */
internal fun clipTileLine(clip: VnClip, now: Long): String = listOfNotNull(agoWords(clip.createdAt, now), sizeWords(clip.bytes)).joinToString(" · ")

/** What kind of thing the stream was tagged with, in a word; "" when nobody said. */
private fun tagKind(tag: VnTag): String = when (tag.media?.kind) {
    "tv" -> "TV series"
    "movie" -> "Movie"
    "game" -> "Game"
    else -> when (tag.category) { "movie" -> "Movie"; "game" -> "Game"; else -> "" }
}

/** What was on, for the viewer: "Hytale · Game · 2026"; null for a clip whose stream named nothing. */
internal fun tagLine(tag: VnTag?): String? {
    val title = tag?.title?.trim().orEmpty()
    if (tag == null || title.isEmpty()) return null
    return listOf(title, tagKind(tag), tag.media?.year?.trim().orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** A clip as a sentence names it: its name in quotes, or whose stream it is from. */
internal fun clipNamed(clip: VnClip): String = when {
    clip.title.isNotBlank() -> "“${clip.title}”"
    clip.streamer.userId.isNotEmpty() -> "${clip.streamer.name}'s clip"
    else -> "This clip"
}

/** What a screen reader hears of a clip's tile, in a sentence. Its "Top 1" badge says that itself. */
internal fun clipTileWords(clip: VnClip, now: Long, isNew: Boolean): String = listOfNotNull(
    clip.title.ifBlank { "Untitled clip" },
    "new".takeIf { isNew },
    "clipped by ${clip.clipper.name}".takeIf { clip.clipper.name.isNotBlank() },
    "from ${streamOf(clip.streamer.userId, clip.streamer.name.ifBlank { clip.streamer.displayName })}",
    lengthWords((clip.durationMs / 1000.0).roundToLong()),
    agoWords(clip.createdAt, now),
    counted(clip.upvotes.toLong(), "upvote"),
    lastDaysWords(clip.expiresAt, now)?.lowercase(),
).joinToString(", ")

// ---- the scissors ----------------------------------------------------------------------------

/** What the scissors on a stream would cut ([source], null while they can't), and in words what they do, or why they don't. */
internal data class Scissors(val source: String?, val label: String)

/** Only somebody who linked their stream clips, and only while the server lets clips be made. */
internal fun mayClip(access: VnAccess?, clips: VnClipsInfo?): Boolean = access?.linked == true && clips?.enabled == true

/** How long a press takes, in seconds: the server's figure, and its usual one if it sent none. */
internal fun clipLength(clips: VnClipsInfo?): Long = clips?.lengthSeconds?.toLong()?.takeIf { it > 0 } ?: 120

/** The held end of stream [handle], while it is held. */
internal fun tailOf(tails: List<VnClipTail>, handle: String, now: Long): VnClipTail? = tails.firstOrNull { it.handle == handle && it.until > now }

/** How much a press on [tail] takes: all that is held, up to what a press takes. */
private fun tailTime(tail: VnClipTail?, length: Long): String = clipTime((tail?.heldMs?.takeIf { it > 0 } ?: Long.MAX_VALUE).coerceAtMost(length * 1000))

/**
 * The scissors on stream [s], or null where there are none: for a reader who can't clip, a 24/7
 * channel, a Twitch live, a server that says nothing of clipping it. [live]: it is still in the
 * list; one that has ended has only the end the server holds for a while ([tails]). [now] is the
 * server's clock.
 */
internal fun scissorsOn(s: VnStream, live: Boolean, tails: List<VnClipTail>, clips: VnClipsInfo?, access: VnAccess?, now: Long): Scissors? {
    if (!mayClip(access, clips) || s.alwaysOn || s.isTwitch) return null
    val length = clipLength(clips)
    val tail = tailOf(tails, s.handle, now)
    if (!live) return tail?.let {
        if (it.reason == "dropped") Scissors(DRAFT_TAIL, "Clip the last ${tailTime(it, length)} before the stream dropped")
        else Scissors(DRAFT_TAIL, "Clip the last ${tailTime(it, length)} before ${s.name} went off")
    }
    val held = s.clipTail > now
    if (s.clip.isEmpty() && !held) return null
    val recorded = if (s.clip == "ready" && s.clipFrom > 0) (now - s.clipFrom) / 1000 else -1
    if (recorded >= length) return Scissors(DRAFT_LIVE, "Clip the last ${lengthWords(length)}")
    if (recorded * 1000 >= CLIP_MIN_MS) return Scissors(DRAFT_LIVE, "Clip the last ${lengthWords(recorded)}, all that is recorded so far")
    if (held) return Scissors(DRAFT_TAIL, "Clip the last ${tailTime(tail, length)} before the stream dropped")
    val why = when (s.clip) {
        "starting", "ready" -> "Clipping starts in a few seconds"
        "failed" -> "Clipping isn't working on this stream just now"
        "full" -> "The server is out of room for clipping just now"
        "queued" -> "Clipping is busy with other streams right now"
        "off" -> "${s.name} has switched clipping off"
        "unsupported" -> "This stream's video format can't be clipped yet"
        // A state from a newer server: nothing, rather than a guess.
        else -> return null
    }
    return Scissors(null, why)
}

/** When [scissorsOn] may say something else with nothing new from the server: each second until a full length is recorded, or as a held end goes. */
internal fun scissorsChangeIn(s: VnStream, live: Boolean, tails: List<VnClipTail>, clips: VnClipsInfo?, now: Long): Long? {
    if (live && s.clip == "ready" && s.clipFrom > 0 && now - s.clipFrom < clipLength(clips) * 1000) return 1_000
    val ends = listOfNotNull(s.clipTail.takeIf { live && it > now }, tailOf(tails, s.handle, now)?.until)
    return ends.minOrNull()?.let { it - now }
}

/** The ends of streams that can still be clipped: held, and of streams that are not live again (whose own scissors offer it). */
internal fun heldTails(snap: VnSnapshot?, access: VnAccess?, now: Long): List<VnClipTail> {
    if (snap == null || !mayClip(access, snap.clips)) return emptyList()
    val live = snap.streams.mapTo(HashSet()) { it.handle }
    return snap.clipTails.filter { it.until > now && it.handle !in live }
}

/** A held end in the list: what happened, what is held and for how long, and the button's name for a screen reader. */
internal data class TailWords(val title: String, val body: String, val label: String)

internal fun tailWords(tail: VnClipTail, clips: VnClipsInfo?, now: Long): TailWords {
    val whose = streamOf(tail.userId, tail.title)
    val dropped = tail.reason == "dropped"
    val left = ceil((tail.until - now) / MINUTE.toDouble()).toLong().coerceAtLeast(1)
    return TailWords(
        if (dropped) "$whose dropped ${agoWords(tail.endedAt, now)}" else "${tail.title} went off ${agoWords(tail.endedAt, now)}",
        "The last ${tailTime(tail, clipLength(clips))} is held for ${counted(left, "more minute")}.",
        if (dropped) "Clip $whose before the drop" else "Clip the end of $whose",
    )
}

// ---- the trimmer --------------------------------------------------------------------------------

/** The part of a draft that becomes the clip. It only ever shrinks the draft, and never below [CLIP_MIN_MS]. */
internal data class Trim(val inMs: Long, val outMs: Long, val durationMs: Long) {
    val lengthMs: Long get() = outMs - inMs
    val whole: Boolean get() = inMs == 0L && outMs == durationMs

    /** The furthest the start can go, and the least the end can. */
    val lastIn: Long get() = (outMs - CLIP_MIN_MS).coerceAtLeast(0)
    val firstOut: Long get() = (inMs + CLIP_MIN_MS).coerceAtMost(durationMs)

    fun startAt(ms: Long): Trim = copy(inMs = snapped(ms).coerceIn(0, lastIn))

    /** The end goes to the very end of the draft, even when that is not on a step. */
    fun endAt(ms: Long): Trim = copy(outMs = (if (ms >= durationMs) durationMs else snapped(ms)).coerceAtMost(durationMs).coerceAtLeast(firstOut))

    private fun snapped(ms: Long): Long = (ms / TRIM_STEP_MS.toDouble()).roundToLong() * TRIM_STEP_MS

    companion object {
        /** Where the trimmer starts: all of a draft [durationMs] long. */
        fun of(durationMs: Long): Trim = durationMs.coerceAtLeast(0).let { Trim(0, it, it) }
    }
}

/** What a screen reader hears of the start handle: "0:38 of 2:00". */
internal fun trimStartWords(t: Trim): String = "${clipTime(t.inMs)} of ${clipTime(t.durationMs)}"

/** …and of the end one: "0:52, the clip is 45 seconds". */
internal fun trimEndWords(t: Trim): String = "${clipTime(t.outMs)}, the clip is ${lengthWords((t.lengthMs / 1000.0).roundToLong())}"

/** Under the track: how much of the draft is chosen, "0:45 of 2:00". */
internal fun trimReadout(t: Trim): String = "${clipTime(t.lengthMs)} of ${clipTime(t.durationMs)}"

/** On the picture: where it is in the chosen part, "0:12 / 0:45". */
internal fun trimClock(t: Trim, positionMs: Long): String = "${clipClock((positionMs - t.inMs).coerceIn(0, t.lengthMs.coerceAtLeast(0)))} / ${clipTime(t.lengthMs)}"

/** Where the preview must jump to from [positionMs] to stay in the chosen part, round and round; null while it is in it. */
internal fun previewJump(t: Trim, positionMs: Long): Long? = if (positionMs < t.inMs || positionMs >= t.outMs) t.inMs else null

/** Where the preview goes when a handle is let go: the start handle plays from the start, the end one the last two seconds. */
internal fun previewAfter(start: Boolean, t: Trim): Long = if (start) t.inMs else (t.outMs - 2_000).coerceAtLeast(t.inMs)

/**
 * The frames a clip's picture may be taken from, in the order they are tried: half a second in,
 * and, for a clip that opens on black, a quarter, half and three quarters of the way through.
 */
internal fun pictureTimes(inMs: Long, outMs: Long): List<Long> {
    val length = (outMs - inMs).coerceAtLeast(0)
    val first = minOf(500, length / 2)
    return (listOf(first) + listOf(length / 4, length / 2, length * 3 / 4).filter { it > first }).map { inMs + it }
}

/** Typed or pasted into the name: one line, and no longer than the server keeps, never half a character. */
internal fun clipTitleTyped(text: String): String {
    val line = text.replace(Regex("[\\r\\n\\t]+"), " ")
    return if (line.codePointCount(0, line.length) <= CLIP_TITLE_MAX) line else line.substring(0, line.offsetByCodePoints(0, CLIP_TITLE_MAX))
}

// ---- the editor -----------------------------------------------------------------------------------

/** While the server cuts: "Cutting the last 2 minutes of Dave's stream". */
internal fun cuttingWords(lengthSeconds: Long, whose: String): String = "Cutting the last ${lengthWords(lengthSeconds)} of $whose"

/** What a draft says when it is less than a press asks for. */
internal fun draftNotes(d: VnDraft): List<String> = listOfNotNull(
    "Only ${clipTime(d.durationMs)} was recorded. Recording starts when the stream does.".takeIf { d.partial },
    "Only ${clipTime(d.durationMs)} fitted. This stream's quality is higher than clips have room for.".takeIf { d.truncated },
)

/** Where a draft is from: "Dave's stream · Hytale · “ops night” · 21:02 to 21:04 · before it went off". [clock] words a time of day. */
internal fun draftFromLine(d: VnDraft, clock: (Long) -> String): String = listOfNotNull(
    streamOf(d.streamer.userId, d.streamer.name),
    d.tag?.title?.trim()?.ifEmpty { null },
    d.streamNote.trim().ifEmpty { null }?.let { "“$it”" },
    if (d.startAt > 0) clock(d.startAt).let { from -> clock(d.startAt + d.durationMs).let { to -> if (from == to) from else "$from to $to" } } else null,
    when {
        d.source != DRAFT_TAIL -> null
        d.tailReason == "ended" -> "before it went off"
        d.tailReason == "dropped" -> "before it dropped"
        else -> "from the end of the stream"
    },
).joinToString(" · ")

/** A draft in the list: "1:58 · goes in 52 min", or that it is being published. */
internal fun draftLine(d: VnDraft, now: Long): String =
    if (d.state == DRAFT_PUBLISHING) "Publishing" else listOfNotNull(clipTime(d.durationMs), goesWords(d.expiresAt, now)).joinToString(" · ")

/** The drafts shown as waiting: not one that is a clip already, nor one whose time is up. */
internal fun waitingDrafts(drafts: List<VnDraft>, now: Long): List<VnDraft> =
    drafts.filter { it.state != DRAFT_PUBLISHED && (it.state == DRAFT_PUBLISHING || it.expiresAt == 0L || it.expiresAt > now) }

/** In the editor, while the server shares new clips by itself ([VnClipsInfo.shareNew]). */
internal const val SHARES_NEW_CLIP = "Publishing it also shares it in the main chat, as you."

/**
 * After publishing: "“that jump” is in Clips until 31 Oct." [until] is null for a clip that doesn't
 * say when it goes. Where the server shared it by itself is said too, ", and shared in Town Square.",
 * and so is that it couldn't, which the editor had said it would.
 */
internal fun publishedWords(clip: VnClip, until: String?): String = buildString {
    append(clipNamed(clip)).append(" is in Clips")
    if (until != null) append(" until ").append(until)
    clip.sharedTo?.let { to ->
        append(", and shared in ").append(to.channelName.ifBlank { "the main chat" })
        if (to.teamName.isNotBlank()) append(" (").append(to.teamName).append(")")
    }
    append(".")
    if (clip.notShared) append(" It couldn't be shared in the main chat.")
}

// ---- the list ---------------------------------------------------------------------------------------

/** Yours: the clips the reader made, and the ones of their stream. */
internal fun yourClips(clips: List<VnClip>): List<VnClip> = clips.filter { it.mine || it.ofMyStream }

/** Whether there are clips newer than the newest the reader has [seen] here (0 when they have never looked; null when that isn't known). */
internal fun clipsUnseen(info: VnClipsInfo?, seen: Long?): Boolean = info != null && seen != null && info.count > 0 && info.newest > seen

/** Whether a tile is marked new: made since the reader last looked ([before], 0 when they never have, which marks nothing), and not by them. */
internal fun clipIsNew(clip: VnClip, before: Long?): Boolean = before != null && before > 0 && clip.createdAt > before && !clip.mine

/** What the dot on the Clips tab is read as: "Clips, 2 drafts, new clips"; null while there is no dot. */
internal fun clipsTabWords(drafts: Int, unseen: Boolean): String? =
    listOfNotNull("Clips", counted(drafts.toLong(), "draft").takeIf { drafts > 0 }, "new clips".takeIf { unseen }).takeIf { it.size > 1 }?.joinToString(", ")

// ---- deleting -----------------------------------------------------------------------------------------

/**
 * Whether Delete is offered: the clip says the reader may (it is theirs, or of their stream), or
 * they are a system admin, who may take any clip down whether or not they linked a stream.
 */
internal fun clipDeleteShown(clip: VnClip?, access: VnAccess?, admin: Boolean): Boolean =
    clip != null && access != null && access.canWatch && (admin || (clip.canDelete && access.linked))

/** Whether it goes through the admins' route: the other one is for people who linked a stream only. */
internal fun clipDeletedAsAdmin(clip: VnClip, access: VnAccess?, admin: Boolean): Boolean = admin && !(clip.canDelete && access?.linked == true)

/** What deleting does, asked before it is done. A streamer's delete leaves the clipper the upvotes; anybody else's takes them back. */
internal fun clipDeleteWords(clip: VnClip, admin: Boolean): String {
    val what = "${clipNamed(clip)} will be gone for everybody"
    return when {
        clip.upvotes <= 0 -> "$what."
        !clip.mine && !admin && clip.ofMyStream -> "$what. ${clip.clipper.name.ifBlank { "Its clipper" }} keeps its upvotes."
        clip.upvotes == 1 -> "$what, and its 1 upvote stops counting."
        else -> "$what, and its ${clip.upvotes} upvotes stop counting."
    } + " This can't be undone."
}

// ---- a clip shared into a chat ----------------------------------------------------------------------------

/** What became of the clip a card is for; [words] says it. */
internal enum class CardGone(val words: String) {
    Expired("This clip has expired."),
    Deleted("This clip was deleted."),
    Gone("This clip is gone. It expired or somebody deleted it."),
}

/** On a card whose clip the server couldn't be asked about. */
internal const val CARD_UNCHECKED = "Couldn't check this clip just now."

/**
 * Whether the clip a card is for has gone, and how. [mark] is the server's on the post ("" or
 * none while it stands). A reader who may watch ([mayWatch]) is given cards: [card] is the one in
 * hand, [answered] whether the server has said anything (nothing for a clip that has gone).
 * A reader with no card has it worked out from when the clip was made, as a post in an archived
 * channel can't be marked; not while the server keeps the most upvoted ([VnClipsInfo.keepTop]),
 * when a clip's age says nothing.
 */
internal fun cardGone(
    mark: String?, card: VnClipCard?, answered: Boolean, mayWatch: Boolean, createdAt: Long, clips: VnClipsInfo?, now: Long,
): CardGone? {
    val held = card.takeIf { mayWatch }
    when (mark.orEmpty()) {
        "" -> {}
        "expired" -> return CardGone.Expired
        "deleted" -> return CardGone.Deleted
        else -> return CardGone.Gone
    }
    if (held != null) return CardGone.Expired.takeIf { cardExpired(held, now) }
    if (mayWatch && answered) return CardGone.Gone
    val days = clips?.retentionDays ?: 0
    return CardGone.Expired.takeIf { days > 0 && createdAt > 0 && !clips!!.keepTop && createdAt + days * DAY <= now }
}

/** Under a shared clip's name: "Hytale · clipped by Bob"; null when neither is known. */
internal fun cardByLine(tag: String, clipper: String): String? {
    val what = tag.trim()
    val who = clipper.trim()
    return when {
        who.isEmpty() -> what.ifEmpty { null }
        what.isEmpty() -> "Clipped by $who"
        else -> "$what · clipped by $who"
    }
}
