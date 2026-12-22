package ceo.villa.matty.plugins.villanet

/*
 * What the reader's own stream looks like from the snapshot and from [VnMe], and the words for it.
 * Nothing here asks anybody anything.
 */

/** The longest title the server takes, counted in characters as a person counts them (code points). */
internal const val STREAM_TITLE_MAX = 200

/** The length of a clip where the server doesn't say, as the plugin starts out with. */
private const val CLIP_SECONDS = 120

private const val MINUTE_MS = 60_000L

/**
 * How long after clips were switched on the stream may still say "off": the server starts
 * keeping it again at its next look, which is up to five minutes away.
 */
internal const val JUST_ALLOWED_MS = 330_000L

/** What was typed as a title: on one line, and no longer than the server takes. */
internal fun titleTyped(text: String): String {
    val line = text.replace(Regex("[\\r\\n]+"), " ")
    val most = line.offsetOf(STREAM_TITLE_MAX) ?: return line
    return line.substring(0, most)
}

/** Where the character after the first [n] begins; null when there are no more than [n]. */
private fun String.offsetOf(n: Int): Int? = if (codePointCount(0, length) <= n) null else offsetByCodePoints(0, n)

/** How many characters of a title's room are used. */
internal fun titleLength(text: String): Int = text.codePointCount(0, text.length)

/** The stream the reader linked, while it is on the air: not one only matched to them by their username. */
internal fun ownStream(snap: VnSnapshot?, myId: String): VnStream? =
    if (myId.isEmpty()) null else snap?.streams?.firstOrNull { it.userId == myId && it.linkSource == "manual" && !it.alwaysOn }

/** The stream on the air that carries the reader's username, for a reader who has linked none. */
internal fun guessedStream(snap: VnSnapshot?, myId: String): VnStream? =
    if (myId.isEmpty()) null else snap?.streams?.firstOrNull { it.userId == myId && it.linkSource == "username" && !it.alwaysOn }

/** The end of the reader's stream while the server still holds it: under which name, until when (ms), and how much (ms, 0 for not said). */
internal data class HeldEnd(val handle: String, val until: Long, val heldMs: Long = 0)

/**
 * The end the server holds of the reader's stream at [now]: of an earlier run of [own], or of the
 * stream they had on the air under [handle] (null when this app never saw it on the air), or the
 * only one held that carries their name.
 */
internal fun heldEnd(snap: VnSnapshot?, myId: String, own: VnStream?, handle: String?, now: Long): HeldEnd? {
    if (snap == null || myId.isEmpty()) return null
    if (own != null && own.clipTail > now) {
        val told = snap.clipTails.firstOrNull { it.handle == own.handle }
        return HeldEnd(own.handle, own.clipTail, told?.heldMs ?: 0)
    }
    val held = snap.clipTails.filter { it.until > now }
    val mine = (own?.handle ?: handle)?.let { h -> held.firstOrNull { it.handle == h && (it.userId.isEmpty() || it.userId == myId) } }
        ?: if (own != null) null else held.filter { t -> t.userId == myId && snap.streams.none { it.handle == t.handle } }.singleOrNull()
    return mine?.let { HeldEnd(it.handle, it.until, it.heldMs) }
}

/** A length of video as the web panel writes it: "2:00", "0:45". */
internal fun clipTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0) + 500) / 1000
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

private fun count(n: Long, one: String, more: String = one + "s") = "$n ${if (n == 1L) one else more}"

private fun lengthMs(clips: VnClipsInfo?): Long = (clips?.lengthSeconds?.takeIf { it > 0 } ?: CLIP_SECONDS) * 1000L

/** What is held of a stream that has stopped, never more than a clip's length. */
private fun HeldEnd.shown(clips: VnClipsInfo?): String = clipTime(if (heldMs > 0) minOf(heldMs, lengthMs(clips)) else lengthMs(clips))

/**
 * What the stream itself says of clips when that isn't what the switch as last read ([allowed])
 * says, as when it was switched on another device: something to read the switch again for, once
 * for each. Null while they agree, or while the stream says nothing of it.
 */
internal fun clipsDisagree(own: VnStream?, allowed: Boolean?): String? {
    if (own == null || own.clip.isEmpty() || allowed == null) return null
    val off = own.clip == "off"
    return if (off == allowed) "${own.handle} ${if (off) "off" else "on"}" else null
}

/** The stream is being kept, or is about to be: it has just come back after a drop. */
internal fun beingKept(clip: String): Boolean = clip == "ready" || clip == "starting"

/** What the reader decides about clips of their stream, and what is kept of it just now. */
internal data class OwnClips(
    /** Whether clips may be made of it; null while clips are off on this server, and there is nothing to decide. */
    val allowed: Boolean?,
    /** Whether clips of it may be downloaded; null while the server's admin allows no downloads. */
    val downloads: Boolean?,
    /** What is kept, in words. */
    val line: String,
    /** The name of what can be dropped now; null for nothing. */
    val wipe: String?,
    /** How much of it that is ("2:00"). */
    val wipeTime: String = "",
)

internal const val CLIPS_OFF = "Clips are off on this server, so nothing of your stream is kept."

/** @param justAllowed clips were switched on here a moment ago ([JUST_ALLOWED_MS]). */
internal fun ownClips(
    said: VnClipsStreamer?, clips: VnClipsInfo?, own: VnStream?, end: HeldEnd?, justAllowed: Boolean, now: Long,
): OwnClips? {
    if (said == null) return null
    if (clips?.enabled != true) return said.downloads?.let { OwnClips(allowed = null, downloads = it, line = CLIPS_OFF, wipe = null) }
    val whole = clipTime(lengthMs(clips))
    if (!said.allowed) return OwnClips(false, said.downloads, "Clips of your stream are off. Nothing of it is kept.", wipe = null)
    val held = end?.takeIf { it.until > now }
    val clip = own?.clip.orEmpty()
    val line = when {
        own != null && (beingKept(clip) || (clip == "off" && justAllowed)) -> keptWords(clips)
        own != null -> "Clips are on, but your stream can't be kept for clipping just now."
        held != null -> heldWords(held, clips, now)
        else -> "When you're live, the last $whole of your stream is kept on this server so viewers can clip it."
    }
    val wipe = if (clip == "ready") own?.handle else held?.handle
    return OwnClips(true, said.downloads, line, wipe, if (own == null && held != null) held.shown(clips) else whole)
}

private fun keptWords(clips: VnClipsInfo?): String =
    "Clips are on: the last ${clipTime(lengthMs(clips))} of your stream is kept on this server so viewers can clip it."

private fun heldWords(end: HeldEnd, clips: VnClipsInfo?, now: Long): String {
    val minutes = ((end.until - now + MINUTE_MS - 1) / MINUTE_MS).coerceAtLeast(1)
    return "Your stream has stopped. Its last ${end.shown(clips)} is held here for ${count(minutes, "more minute")}, so viewers who were watching can clip it."
}

/**
 * The live feed's word that the last minutes of the reader's stream are being kept: of the one
 * they linked while it is on the air or its end is held, or of the one that carries their username
 * ([linkToStop]: only linking it lets them switch that off). Null while nothing is kept.
 */
internal data class KeptNotice(val words: String, val linkToStop: Boolean)

internal fun keptNotice(access: VnAccess?, said: VnClipsStreamer?, snap: VnSnapshot?, myId: String, handle: String?, now: Long): KeptNotice? {
    if (snap?.clips?.enabled != true || access == null) return null
    if (access.access == "letIn") return guessedStream(snap, myId)?.takeIf { beingKept(it.clip) }
        ?.let { KeptNotice("Your stream is being kept for clipping. Link it to switch that off.", linkToStop = true) }
    if (!access.linked || said?.allowed == false) return null
    val own = ownStream(snap, myId)
    if (own != null) return if (beingKept(own.clip)) KeptNotice(keptWords(snap.clips), linkToStop = false) else null
    return heldEnd(snap, myId, null, handle, now)?.let { KeptNotice(heldWords(it, snap.clips, now), linkToStop = false) }
}

/** What becomes of the reader's stream at the clips' end after a change, for a notice. */
internal fun clipsAllowedDone(on: Boolean): String =
    if (on) "Clips are on. Your stream is kept for clipping again while you're live."
    else "Clips are off. What was held is gone, and so are the drafts made from it."

internal fun downloadsAllowedDone(on: Boolean): String =
    if (on) "Clips of your stream can be downloaded again." else "Clips of your stream can no longer be downloaded."

internal fun downloadsHint(on: Boolean): String =
    if (on) "People who have linked their stream can download clips of yours."
    else "Nobody can download clips of your stream, those already made or any to come."

internal const val WIPED = "What was held is gone, and so are the drafts made from it. Clips already shared stay. Delete those from Clips."

/** "3 clips of your stream"; "" for none. */
internal fun ofMyStreamLine(clips: List<VnClip>?): String {
    val n = clips.orEmpty().count { it.ofMyStream }
    return if (n == 0) "" else "${count(n.toLong(), "clip")} of your stream. You can delete ${if (n == 1) "it" else "them"} from Clips."
}

/** What unlinking does: what the reader can still do, what goes, and what stays. */
internal data class UnlinkWords(val after: String, val goes: List<String>, val stays: List<String>)

/** [me] is null when it isn't known (an older plugin, or no answer yet): then nothing is promised about still being let in. */
internal fun unlinkWords(name: String, me: VnMe?): UnlinkWords {
    val after = when {
        me?.alsoMember == true -> "You stay a member: you can still watch, upvote clips and join plans."
        me?.alsoLetIn == true -> "You will only be able to watch, until you enter your bearer token again."
        me?.alsoLetIn == false -> "$name locks for you until you enter your bearer token again."
        else -> "Unless you are let in without a stream, $name locks for you until you enter your bearer token again."
    }
    val goes = buildList {
        add("The link between your stream and this account, and what you said is on")
        add("Deciding about clips of your stream")
        if (me?.alsoMember != true) add("Your upvotes on clips, which don't count until you link again")
        add("Clips you haven't shared yet. Link again within two hours of making them and they are back")
    }
    val accounts = SignInService.entries.filter { connectedAs(me, it) != null }.map { it.title }
    val stays = buildList {
        add("Your stream on Broadcast Box, with its title")
        add("Your choice about clips. It stays with the stream")
        add("Clips already shared")
        add("Plans you made. You can still cancel them")
        if (accounts.isNotEmpty()) add("Your ${listed(accounts)} ${if (accounts.size == 1) "account" else "accounts"}. You can still disconnect ${if (accounts.size == 1) "it" else "them"}")
    }
    return UnlinkWords(after, goes, stays)
}

/** "Twitch", "Twitch and Steam", "Twitch, Steam and Hytale". */
internal fun listed(words: List<String>): String =
    if (words.size < 2) words.joinToString("") else words.dropLast(1).joinToString(", ") + " and " + words.last()
