package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.net.NetErrors
import ceo.villa.matty.plugins.VoiceState
import java.time.OffsetDateTime

// What is said of a stream besides its picture: how long it has been on, whether its streamer is on
// Twitch too, who is watching, and whether its streamer is in voice. All of it comes with the
// stream in the snapshot; nothing here is worked out but the words.

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR
/** Before this no stream began: a date the server never set (Go's year 1) reads as none. */
private const val FIRST_POSSIBLE = 946_684_800_000L

/** When [s] went live (ms); null for a 24/7 channel, which is simply always on, and when it isn't known. */
internal fun liveSince(s: VnStream): Long? {
    if (s.alwaysOn || s.streamStart.isBlank()) return null
    return runCatching { OffsetDateTime.parse(s.streamStart).toInstant().toEpochMilli() }.getOrNull()?.takeIf { it >= FIRST_POSSIBLE }
}

/** How long it has been, short: "2d 3h", "1h 20m", "7m". */
internal fun lastedShort(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val days = t / DAY
    val hours = t % DAY / HOUR
    val minutes = t % HOUR / MINUTE
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}

/** The same in whole words, for a screen reader: "2 days 3 hours", "1 hour 20 minutes", "7 minutes". */
internal fun lastedWords(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val days = t / DAY
    val hours = t % DAY / HOUR
    val minutes = t % HOUR / MINUTE
    fun many(n: Long, one: String) = if (n == 1L) "1 $one" else "$n ${one}s"
    fun and(big: String, n: Long, small: String) = if (n == 0L) big else "$big ${many(n, small)}"
    return when {
        days > 0 -> and(many(days, "day"), hours, "hour")
        hours > 0 -> and(many(hours, "hour"), minutes, "minute")
        else -> many(minutes, "minute")
    }
}

/** How long [s] has been live at [now], short; null when that isn't said of it. */
internal fun uptimeOf(s: VnStream, now: Long): String? = liveSince(s)?.let { lastedShort(now - it) }

/** "Live for 1 hour 20 minutes", or null. */
internal fun liveForWords(s: VnStream, now: Long): String? = liveSince(s)?.let { "Live for ${lastedWords(now - it)}" }

/**
 * The page of the same stream on Twitch, while its streamer is live there as well; null when they
 * aren't. Never for a Twitch card, which is that stream already.
 */
internal fun alsoTwitchUrl(s: VnStream): String? = if (s.isTwitch) null else twitchChannelUrl(s.alsoTwitch)

internal const val ALSO_ON_TWITCH = "Also on Twitch"

/**
 * How many watch [s]: the people, where the server says who they are, so that no two numbers beside
 * the same stream differ (its own count is of players open, and somebody may have two); else that count.
 */
internal fun watchingCount(s: VnStream): Int =
    if (s.viewers <= 0) 0 else watchersShown(s)?.takeIf { it.isNotEmpty() }?.let { it.size + s.others.coerceAtLeast(0) } ?: s.viewers

/** "12 watching", "3 watching on Twitch"; null for nobody. */
internal fun watchingWords(s: VnStream): String? =
    watchingCount(s).takeIf { it > 0 }?.let { "$it watching" + if (s.isTwitch) " on Twitch" else "" }

/**
 * How many of a line's parts, each this [wide], stand in [room]: the first in any case, then as many
 * as fit whole, so that nothing after it is cut in the middle.
 */
internal fun partsThatFit(wide: List<Int>, room: Int): Int {
    var used = 0
    return wide.takeWhile { w -> used += w; used <= room }.size.coerceAtLeast(minOf(1, wide.size))
}

/** Why a stream didn't start, for the person: the server's sentence or the app's own, never an exception's internals. */
internal fun playTroubleWords(t: Throwable): String = when {
    t is VillaNetException -> t.message
    NetErrors.isUntrustedCert(t) -> NetErrors.UNTRUSTED_CERT
    NetErrors.isUnreachable(t) -> "Couldn't reach the server. Check your connection, then try again."
    else -> null
} ?: "Couldn't play this stream."

/**
 * Who is watching [s], for the list of them: null when the server doesn't say who (its admin has it
 * off, or this reader may not know), and always for a Twitch card, whose viewers are Twitch's.
 */
internal fun watchersShown(s: VnStream): List<VnWatcher>? = s.watchers.takeIf { !s.isTwitch }

/** The people watching whom the server doesn't name, as the last line of the list; null for none. */
internal fun othersWords(s: VnStream): String? = when {
    watchersShown(s) == null || s.others <= 0 -> null
    s.watchers.isNullOrEmpty() -> if (s.others == 1) "1 person" else "${s.others} people"
    else -> if (s.others == 1) "and 1 more person" else "and ${s.others} more people"
}

/** Where somebody is in voice: how they are heard, and their channel's name ("" when the server doesn't give it) and id. */
internal data class VoiceHere(val state: VoiceState, val channelName: String, val channel: Int?)

/**
 * Whether [userId] is in voice, as the server's index of people says, and where, as its roster does
 * (channels came with 4.3.0). Null when they aren't, or the voice server isn't answering the plugin.
 */
internal fun voiceHere(snap: VnSnapshot?, userId: String): VoiceHere? {
    val voice = snap?.voice?.takeIf { it.connected } ?: return null
    val state = when (snap.people[userId]?.voice) {
        VOICE_OPEN -> VoiceState.Open
        VOICE_MUTED -> VoiceState.Muted
        else -> return null
    }
    val seats = voice.people.filter { it.userId == userId }
    // Somebody in twice is where they can be heard.
    val seat = seats.firstOrNull { !it.muted && !it.deaf } ?: seats.firstOrNull()
    val channel = seat?.let { p -> voice.channels.firstOrNull { it.id == p.channel } }
    return VoiceHere(if (seats.isNotEmpty() && seats.all { it.deaf }) VoiceState.Deafened else state, channel?.name?.trim().orEmpty(), channel?.id)
}

/** "In voice", "In voice, muted", "In voice, deafened". */
internal fun voiceWords(v: VoiceHere): String = when (v.state) {
    VoiceState.Open -> "In voice"
    VoiceState.Muted -> "In voice, muted"
    VoiceState.Deafened -> "In voice, deafened"
}

/**
 * The second line about somebody in voice: their channel, and what they are playing while the
 * reader may know that ("Lounge · Playing Factorio"); "" when neither is known.
 */
internal fun voiceDetail(v: VoiceHere, playing: String?): String =
    listOfNotNull(v.channelName.ifEmpty { null }, playing?.let { if (it.isEmpty()) "In a game" else "Playing $it" }).joinToString(" · ")
