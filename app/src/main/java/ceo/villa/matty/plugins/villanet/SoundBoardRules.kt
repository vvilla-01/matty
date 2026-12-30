package ceo.villa.matty.plugins.villanet

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

// What the soundboard says and decides, without anything drawn. The rules are the web panel's
// (its soundLogic.ts): the server decides what plays, and the two clients of one server agree on
// what a sound's tile looks like meanwhile and on how a sound may be trimmed.

/** The shortest sound the server takes. */
internal const val SOUND_MIN_MS = 250L
/** The longest, unless the server says otherwise. */
internal const val SOUND_MAX_MS = 6_000L
/** How many sounds one person may have, unless the server says otherwise. */
internal const val SOUNDS_EACH = 16
/** The most characters of a sound's name, unless the server says otherwise. */
internal const val SOUND_NAME_MOST = 16
/** The wait after the reader's own sound, while the server hasn't said how long it is. */
internal const val SOUND_COOLDOWN_MS = 10_000L

/** A new sound's emoji until another one is picked. */
internal val DEFAULT_SOUND_EMOJI = VnSoundEmoji(kind = "system", name = "loud_sound")

// ---- what the board is doing -------------------------------------------------------------------

// The server tells every time by its own clock, and a phone's can be seconds from it: read as it
// stands, a wait of a second would last as long as the two differ. So the server says what time it
// has with everything it tells. That time is what the phone's clock is held against ([clockAhead]);
// the times themselves are kept as they were told, and no word is made into another one.

/**
 * How far the server's clock is ahead of this phone's, after a word that came at [at] and said
 * [now] of it, 0 for one that doesn't tell. What a word took to get here can't be known, only that
 * it took something: so what it says is the least the server can be [ahead], and the highest such
 * word is the nearest. An answer gives a most as well, by when it was asked for ([askedAt]); a word
 * above that is stale (one of the clocks was set) and goes. Told low, a tile is never ready before
 * the server is.
 */
internal fun clockAhead(ahead: Long?, now: Long, at: Long, askedAt: Long? = null): Long? = when {
    now <= 0 -> ahead
    ahead == null || askedAt != null && ahead > now - askedAt -> now - at
    else -> max(ahead, now - at)
}

/** The sound the reader started, as the server answered it. */
internal data class OwnPlay(val id: String, val startedAt: Long, val endsAt: Long, val cooldownUntil: Long)

/** Until when the reader waits, whichever device their sound came from, by a word that was [said] then. */
internal data class WaitTold(val until: Long = 0, val said: Long = 0)

/** Until when anybody's sound plays, with the quiet after it, by a word that was [said] then; its bar runs from [from], when this phone first heard of that sound. */
internal data class BusyTold(val until: Long = 0, val from: Long = 0, val said: Long = 0)

/**
 * What the server has told of who may play when, every time by its clock. Of two words on the same
 * thing the one it said later counts, whichever got here last.
 */
internal data class Waits(val own: OwnPlay? = null, val wait: WaitTold = WaitTold(), val busy: BusyTold = BusyTold())

/** The quiet after every sound, which is part of what the plugin tells. */
internal const val SOUND_GAP_MS = 250L

/**
 * How early what is taken for the time of an event can be, when the plugin (up to 4.12.0) doesn't say
 * it: less than the shortest sound there is, whose start would read as an end otherwise.
 */
private const val SAID_EARLY_MS = 240L

/**
 * The reader's own sound, over sooner than its start said: the server stops it when they mute, leave
 * or move while it plays, and the wait counts from there. The word that anybody's sound has ended is
 * one on theirs when it ended in the middle of it; the last tenth of a second is the packets', not a
 * sound cut short.
 */
private fun cutShort(waits: Waits): Waits {
    val own = waits.own ?: return waits
    val busy = waits.busy
    val ended = busy.until - SOUND_GAP_MS
    if (ended > busy.said + SAID_EARLY_MS || ended <= own.startedAt || ended > own.endsAt - 100) return waits
    val cooldownUntil = own.cooldownUntil - (own.endsAt - ended)
    return waits.copy(
        own = own.copy(endsAt = ended, cooldownUntil = cooldownUntil),
        wait = if (waits.wait.said > busy.said) waits.wait else WaitTold(cooldownUntil, busy.said),
    )
}

/**
 * That a sound plays until [until], or has ended: from the plugin's event, or the board. A later word
 * on the sound known of (it has ended, or was stopped early) leaves where its bar runs from, so the
 * bar runs on and doesn't fill up again; another sound can't start before the quiet after that one is over.
 */
internal fun toldBusy(waits: Waits, until: Long, said: Long): Waits {
    val before = waits.busy
    if (said < before.said) return waits
    return cutShort(waits.copy(busy = BusyTold(until, if (before.until > said) before.from else said, said)))
}

/**
 * Until when the reader waits, 0 for not at all: from the board, the event, or a refused press. Sooner
 * than their own sound's wait would end, that sound was stopped early. Said after that wait, it is about
 * another sound, which they started on another device, and theirs goes: the wait is not its tile's.
 */
internal fun toldWait(waits: Waits, until: Long, said: Long): Waits {
    if (said < waits.wait.said) return waits
    val own = waits.own?.takeIf { said < it.cooldownUntil }
    val early = if (own == null) 0 else own.cooldownUntil - max(until, said)
    return waits.copy(
        own = if (own != null && early > 100) own.copy(endsAt = own.endsAt - early, cooldownUntil = own.cooldownUntil - early) else own,
        wait = WaitTold(until, said),
    )
}

/** The reader's own sound has started. What the server has said since of the wait, or of its having ended, may have got here first. */
internal fun toldPlay(waits: Waits, own: OwnPlay, said: Long): Waits {
    val since = waits.wait
    val started = cutShort(waits.copy(own = own, wait = WaitTold(own.cooldownUntil, said)))
    return if (since.said > said) toldWait(started, since.until, since.said) else started
}

/** What every tile is doing now. Shares run from 0 to 1: [Playing.done] of the reader's own sound, `left` of a wait. */
internal sealed interface BoardPhase {
    data object Ready : BoardPhase
    data class Playing(val id: String, val done: Float) : BoardPhase
    data class Cooldown(val id: String, val left: Float, val seconds: Int) : BoardPhase
    data class Busy(val left: Float) : BoardPhase
    /** Nothing can be played: the server's word for why ([soundWhyWords]). */
    data class Off(val why: String) : BoardPhase
}

private fun share(value: Double): Float = value.coerceIn(0.0, 1.0).toFloat()

/**
 * In order: an admin's word about the reader, which nothing in voice undoes; then what voice says
 * (muted, gone, the plugin unable to play), because nothing can play; then the reader's own sound
 * while it plays; then their wait; then somebody else's sound. [now] is the server's clock.
 */
internal fun boardPhase(board: VnSoundBoard?, waits: Waits, now: Long): BoardPhase {
    if (board == null) return BoardPhase.Ready
    if (board.blocked) return BoardPhase.Off(WHY_BLOCKED)
    if (board.voice.why.isNotEmpty()) return BoardPhase.Off(board.voice.why)
    if (!board.voice.`in`) return BoardPhase.Off(WHY_NOT_IN_VOICE)
    if (!board.bot.ok) return BoardPhase.Off(WHY_BOT_CANNOT)
    val (own, wait, busy) = waits
    if (own != null && now < own.endsAt) {
        val length = max(1L, own.endsAt - own.startedAt)
        return BoardPhase.Playing(own.id, share((now - own.startedAt) / length.toDouble()))
    }
    if (now < wait.until) {
        val whole = if (own != null && own.cooldownUntil >= wait.until) own.cooldownUntil - own.endsAt
        else board.limits?.cooldownMs?.takeIf { it > 0 } ?: SOUND_COOLDOWN_MS
        val left = wait.until - now
        return BoardPhase.Cooldown(own?.id.orEmpty(), share(left / max(1L, whole).toDouble()), ceil(left / 1000.0).toInt())
    }
    if (now < busy.until) return BoardPhase.Busy(share((busy.until - now) / max(1L, busy.until - busy.from).toDouble()))
    return BoardPhase.Ready
}

/**
 * When what [boardPhase] says next becomes something else by itself, or null when it only does with
 * news from the server: at the end of a sound or a wait, and as each second of a wait goes by. How
 * far a bar has run is no such change: it moves on every frame.
 */
internal fun nextChangeAt(waits: Waits, now: Long): Long? {
    val (own, wait, busy) = waits
    val second = if (wait.until > now && now >= (own?.endsAt ?: 0)) wait.until - (wait.until - now - 1) / 1000 * 1000 else null
    return listOfNotNull(own?.endsAt, second, wait.until, busy.until).filter { it > now }.minOrNull()
}

/**
 * How full the bar on the reader's own sound is. The one bar says both how far the sound is and how
 * long they wait after it: it fills while the sound plays, is full as it ends, and empties the way it
 * came until they may play again.
 */
internal fun barOf(phase: BoardPhase): Float = when (phase) {
    is BoardPhase.Playing -> phase.done
    is BoardPhase.Cooldown -> phase.left
    else -> 0f
}

/** How much is left of somebody else's sound, which is on no tile. */
internal fun othersLeft(phase: BoardPhase): Float = (phase as? BoardPhase.Busy)?.left ?: 0f

internal const val WHY_BLOCKED = "blocked"
internal const val WHY_NOT_IN_VOICE = "not_in_voice"
internal const val WHY_BOT_CANNOT = "bot_cannot"
internal const val WHY_BOT_OFFLINE = "bot_offline"
internal const val WHY_MUTED = "muted"
internal const val WHY_DEAFENED = "deafened"

/** Why nothing can be played, with what to do about it. [name] is what the plugin is called here. */
internal fun soundWhyWords(why: String, name: String, channel: String): String = when (why) {
    WHY_MUTED -> "You're muted. Unmute to play sounds."
    WHY_DEAFENED -> "You're deafened. Undeafen to play sounds."
    "suppressed" -> "You may not speak in this channel, so you can't play sounds in it."
    "not_registered" -> "Only registered Mumble names can play sounds. Register yours on the Mumble server to use them."
    "two_sessions" -> "You're in voice twice. Leave one of them to play sounds."
    WHY_NOT_IN_VOICE -> "Join a voice channel to see and play its sounds."
    WHY_BOT_OFFLINE -> "$name can't reach voice just now."
    WHY_BOT_CANNOT -> "$name can't play in ${channel.ifBlank { "your channel" }}. An admin needs to check its Mumble permissions."
    WHY_BLOCKED -> "An admin has turned the soundboard off for you."
    else -> "Sounds can't be played just now."
}

private fun seconds(n: Int): String = if (n == 1) "1 second" else "$n seconds"

/** The line under the title while tiles can be pressed or only wait; "" while they are off, which has its own words. */
internal fun boardNote(phase: BoardPhase, channel: String): String = when (phase) {
    is BoardPhase.Cooldown -> "Ready again in ${seconds(phase.seconds)}"
    is BoardPhase.Busy -> "Another sound is playing"
    is BoardPhase.Off -> ""
    else -> if (channel.isBlank()) "" else "Plays in $channel"
}

/** What a press the server refused is answered with where the wait is known better than the server's sentence says it; else null. */
internal fun soundWaitWords(code: String, retryAfterMs: Long): String? = when (code) {
    "cooldown" -> "Ready again in ${seconds(secondsLeft(retryAfterMs))}."
    "too_many" -> "That's a lot of sounds this minute. Try again in ${seconds(secondsLeft(retryAfterMs))}."
    else -> null
}

private fun secondsLeft(ms: Long): Int = max(1, ceil(ms / 1000.0).toInt())

// ---- adding ------------------------------------------------------------------------------------

/**
 * Whether the reader may add a sound just now, or why not: null when they may. Somebody muted or
 * deafened may (it makes no sound), and so may somebody whose sounds the plugin can't play.
 */
internal fun addTrouble(board: VnSoundBoard?, name: String): String? {
    if (board == null) return "The soundboard hasn't loaded yet."
    if (board.blocked) return soundWhyWords(WHY_BLOCKED, name, "")
    if (board.voice.why == WHY_BOT_OFFLINE) return soundWhyWords(WHY_BOT_OFFLINE, name, "")
    if (!board.voice.`in` || board.voice.why == WHY_NOT_IN_VOICE) return "Join a voice channel to add sounds."
    val limits = board.limits ?: return null
    val sounds = board.sounds.orEmpty()
    return when {
        limits.perPerson > 0 && sounds.count { it.mine } >= limits.perPerson -> "You have ${limits.perPerson} sounds, the most. Delete one to add another."
        // Of what is left, the server counts the board's places as well as the reader's own.
        limits.total > 0 && sounds.size >= limits.total -> "The board is full. Ask an admin to make room."
        limits.left <= 0 -> UNREADABLE_BOARD
        else -> null
    }
}

/** What a server that can't read its own list is answered with: it hands out an empty board with no room on it. */
internal const val UNREADABLE_BOARD = "The server can't read its sounds just now, so none can be played or added. Ask an admin to look at the soundboard."

/** Whether [board] is empty because the server can't read it, not because nobody has added a sound. */
internal fun unreadable(board: VnSoundBoard): Boolean = board.sounds?.isEmpty() == true && board.limits.let { it != null && it.left <= 0 }

/**
 * Whether the board shown (the last one loaded) lets the reader change their own sounds: the server
 * wants them in voice, in any state, and lets somebody it takes no new sounds from change those they have.
 */
internal fun mayChangeOwn(board: VnSoundBoard?): Boolean = board != null && board.voice.`in`

// ---- the list ----------------------------------------------------------------------------------

/** From this many rows on, a list has a search field: the board, and the system admins' lists. */
internal const val SEARCH_FROM = 9

/** [sounds] with [query] in their name, their emoji's name or the name of whoever added them; those whose name starts with it first. */
internal fun soundsFound(sounds: List<VnSound>, query: String): List<VnSound> {
    val q = query.trim().trim(':').lowercase()
    if (q.isEmpty()) return sounds
    val emoji = q.replace(' ', '_')
    val (first, rest) = sounds
        .filter { q in it.name.lowercase() || emoji in it.emoji.name.lowercase() || q in it.owner.lowercase() }
        .partition { it.name.lowercase().startsWith(q) }
    return first + rest
}

/** A sound's length, "2.4 s". */
internal fun soundSeconds(ms: Long): String {
    val tenths = (ms.coerceAtLeast(0) / 100.0).roundToLong()
    return "${tenths / 10}.${tenths % 10} s"
}

/** What a screen reader hears of a tile. */
internal fun soundTileWords(s: VnSound): String =
    "${s.name}, ${soundSeconds(s.ms).replace(" s", " seconds")}, " + if (s.mine) "yours" else "added by ${s.owner}"

/** Who has how many, for a sentence: "1 sound", "4 sounds". */
internal fun soundCount(n: Int): String = if (n == 1) "1 sound" else "$n sounds"

// ---- a sound's name ----------------------------------------------------------------------------

private fun String.points(): Int = codePointCount(0, length)

/** What of [typed] may stand in the field: on one line and without control characters, [most] characters at most. */
internal fun soundNameTyped(typed: String, most: Int = SOUND_NAME_MOST): String {
    val clean = typed.filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }
    // Cut by characters as the server counts them, never through the middle of one.
    return if (clean.points() <= most) clean else clean.substring(0, clean.offsetByCodePoints(0, most))
}

/** Whether [typed] is a name the server takes. */
internal fun soundNameOk(typed: String, most: Int = SOUND_NAME_MOST): Boolean = typed.trim().let { it.isNotEmpty() && it.points() <= most }

/** A name to start from: [fileName] without its ending, cut to what fits. */
internal fun soundNameOf(fileName: String, most: Int = SOUND_NAME_MOST): String {
    val bare = fileName.substringAfterLast('/').let { if (it.lastIndexOf('.') > 0) it.substringBeforeLast('.') else it }
    return soundNameTyped(bare.replace('_', ' ').trim(), most).trim()
}

// ---- the part of a file that becomes the sound -------------------------------------------------

/** The part kept, in ms, of a source [durationMs] long; [most] is the longest a sound may be here. */
internal data class SoundTrim(val inMs: Long, val outMs: Long, val durationMs: Long, val most: Long = SOUND_MAX_MS) {
    val ms: Long get() = outMs - inMs
    fun withStart(ms: Long): SoundTrim = clampSound(ms, outMs, movedStart = true)
    fun withEnd(ms: Long): SoundTrim = clampSound(inMs, ms, movedStart = false)
    /** The whole part moved so that it starts at [ms]. */
    fun movedTo(ms: Long): SoundTrim {
        val start = ms.coerceIn(0, (durationMs - this.ms).coerceAtLeast(0))
        return copy(inMs = start, outMs = start + this.ms)
    }

    /**
     * Moving one end further from the other than a sound may be long brings the other along, so
     * that the part slides rather than the handle stopping. The end moved gives way to keep the
     * shortest length, unless it is against the source's own start or end: then the other does. A
     * source shorter than the shortest sound is all of it.
     */
    private fun clampSound(inAt: Long, outAt: Long, movedStart: Boolean): SoundTrim {
        val shortest = min(SOUND_MIN_MS, durationMs)
        if (movedStart) {
            val wanted = max(0, min(inAt, outAt - shortest))
            val end = min(durationMs, max(outAt, wanted + shortest))
            val start = max(0, min(wanted, end - shortest))
            return copy(inMs = start, outMs = if (end - start > most) start + most else end)
        }
        val end = min(durationMs, max(outAt, max(0, inAt) + shortest))
        val start = max(0, min(inAt, end - shortest))
        return copy(inMs = if (end - start > most) end - most else start, outMs = end)
    }
}

/** One of the bars of a waveform stands for this long. */
internal const val PEAK_MS = 50L

/** The part to start with: from just before the first loud moment of [peaks] (each of [PEAK_MS], the loudest 1), as long as may be. */
internal fun firstTrim(peaks: FloatArray, durationMs: Long, most: Long = SOUND_MAX_MS): SoundTrim {
    val all = SoundTrim(0, durationMs, durationMs, most)
    if (durationMs <= most) return all
    val loud = peaks.indexOfFirst { it > 0.5f }.coerceAtLeast(0)
    return all.copy(outMs = most).movedTo((loud - 1).coerceAtLeast(0) * PEAK_MS)
}

/** Of a longer source, this much is shown at once for the handles to work on. */
internal const val TRIM_VIEW_MS = 20_000L

/** Where a view of [TRIM_VIEW_MS] over the source starts so that all of [trim] is in it, moved from [viewStart] no further than it must. */
internal fun viewStartFor(trim: SoundTrim, viewStart: Long): Long {
    if (trim.durationMs <= TRIM_VIEW_MS) return 0
    // A little room beside the part, so that a handle can always be pulled further.
    val room = 1_000L
    val from = when {
        trim.inMs - room < viewStart -> trim.inMs - room
        trim.outMs + room > viewStart + TRIM_VIEW_MS -> trim.outMs + room - TRIM_VIEW_MS
        else -> viewStart
    }
    return from.coerceIn(0, trim.durationMs - TRIM_VIEW_MS)
}

/** [count] bars for the stretch from [fromMs] to [toMs] of [peaks]: each the loudest it covers. */
internal fun soundBars(peaks: FloatArray, durationMs: Long, fromMs: Long, toMs: Long, count: Int): FloatArray {
    val out = FloatArray(count)
    if (peaks.isEmpty() || durationMs <= 0 || toMs <= fromMs) return out
    val perMs = peaks.size / durationMs.toDouble()
    for (i in 0 until count) {
        val a = ((fromMs + (toMs - fromMs) * i / count.toDouble()) * perMs).toInt().coerceIn(0, peaks.size - 1)
        val b = ceil((fromMs + (toMs - fromMs) * (i + 1) / count.toDouble()) * perMs).toInt().coerceIn(a + 1, peaks.size)
        var most = 0f
        for (at in a until b) if (peaks[at] > most) most = peaks[at]
        out[i] = most
    }
    return out
}

// ---- when the board is offered -----------------------------------------------------------------

/**
 * Whether the reader has the soundboard just now: a linked stream, a server whose board is on, and
 * a place in voice, from this phone or from any other client that voice knows them by.
 */
internal fun soundboardOffered(access: VnAccess?, snapshot: VnSnapshot?, myId: String, inCallHere: Boolean): Boolean =
    access?.linked == true && snapshot?.soundboard != null && (inCallHere || inVoice(snapshot, myId))

/** Whether voice knows [userId] by their account. */
internal fun inVoice(snapshot: VnSnapshot?, userId: String): Boolean =
    userId.isNotEmpty() && snapshot?.voice?.people.orEmpty().any { it.userId == userId }

/** What of the reader's own place in voice decides whether they may play: another word means the board is asked again. */
internal fun ownVoiceKey(snapshot: VnSnapshot?, userId: String): String =
    if (userId.isEmpty()) "" else snapshot?.voice?.people.orEmpty().filter { it.userId == userId }
        .joinToString(";") { "${it.channel}|${it.muted}|${it.deaf}" }

/** Whether the emoji called [name] is one of this server's own ([custom]) or one everybody has. */
internal fun soundEmojiOf(name: String, custom: Boolean): VnSoundEmoji = VnSoundEmoji(kind = if (custom) "custom" else "system", name = name.trim().trim(':'))
