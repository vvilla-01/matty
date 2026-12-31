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
    return "Your stream has stopped. Its last ${end.shown(clips)} is held here for ${counted(minutes, "more minute")}, so viewers who were watching can clip it."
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
    return if (n == 0) "" else "${counted(n.toLong(), "clip")} of your stream. You can delete ${if (n == 1) "it" else "them"} from Clips."
}

// ---- a bearer token the server makes ----

/** The button that has the server make the reader a bearer token, and what it says while it does. */
internal const val SET_UP = "Set up streaming"
internal const val SETTING_UP = "Setting up…"

/** Streaming is set up, and nothing of the plugin's is on screen that could show the token. */
internal const val SET_UP_DONE = "Streaming is set up. Your bearer token is under $YOU_TITLE."

/** Over that button, beside the token form of a reader who is let in. [name]: what this server calls the plugin. */
internal fun setUpLine(name: String): String =
    "No bearer token yet? $name can make one for you, for OBS or anything else that streams with WHIP."

/** Under the token: where it goes. [address]: the address to stream to stands beside it, as the server's admin has set one. */
internal fun tokenHint(address: Boolean): String =
    "In OBS, under Settings → Stream: choose WHIP, then enter ${if (address) "the address and this token" else "this token"}."

internal const val NEW_TOKEN_TITLE = "Make a new token?"
internal const val NEW_TOKEN_BODY = "The old one stops working, so put the new one into OBS before you stream again."
internal const val NEW_TOKEN = "Make a new one"

/** The reader had a new token made, and hasn't seen it yet: until then OBS has one that is worth nothing. */
internal const val NEW_TOKEN_MADE = "You have a new bearer token. The old one no longer works, so put the new one into OBS."

/** They asked for one, and no answer came: the server may have made it all the same. Beside the token, and on the Live tab with the way there. */
internal const val NEW_TOKEN_UNSURE = "Your bearer token may have been replaced. Check that OBS has the one you have now."

/** That there is a new one, as a notice elsewhere in Matty: the page it was asked from has been left. */
internal const val NEW_TOKEN_READY = "Your old bearer token no longer works. The new one is under $YOU_TITLE."

/**
 * The server replaced the token without being asked, and the reader hasn't seen the new one yet. Why it
 * did, the server doesn't say: a new password, an account that was switched off for a while, or an
 * admin who unlinked the stream and let it be set up again.
 */
internal const val TOKEN_REPLACED = "$NEW_TOKEN_MADE This happens when your password or your account changes, or when an admin resets it."

/** The token came while nobody could read it here, and was put away again. */
internal const val TOKEN_MISSED = "Press Show to see your token."

/** What unlinking does: what the reader can still do, what goes, and what stays. */
internal data class UnlinkWords(val after: String, val goes: List<String>, val stays: List<String>)

/**
 * [me] is null when it isn't known (an older plugin, or no answer yet): then nothing is promised about still being let in.
 * [made]: the server made the reader's bearer token, so one press sets their stream up again.
 */
internal fun unlinkWords(name: String, me: VnMe?, made: Boolean = false): UnlinkWords {
    val after = when {
        me?.alsoMember == true -> "You stay a member: you can still watch, upvote clips and join plans."
        made && me?.alsoLetIn == true -> "You will be able to watch only, until you set up streaming again or enter a bearer token."
        made && me?.alsoLetIn == false -> "$name locks for you until you set up streaming again or enter a bearer token."
        made -> "Unless you are let in without a stream, $name locks for you until you set up streaming again or enter a bearer token."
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
