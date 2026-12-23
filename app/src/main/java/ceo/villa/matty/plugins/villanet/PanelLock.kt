package ceo.villa.matty.plugins.villanet

// The panel's own lock: why it closed for this reader, and what they were about to watch, so that
// it plays once the lock is open again. Kept in memory only, and only the last thing asked for.

/** Why the lock came back. */
internal enum class LockCause {
    /** The reader's own Unlink, on this phone, a moment ago. */
    OwnUnlink,
    /** Their link went any other way. */
    Unlinked,
    /** An admin no longer lets them in. */
    LetOut,
}

/** Why the lock closed for somebody whose access was [before]; null when it never was open to them, as far as the app saw. */
internal fun lockCauseOf(before: VnAccess?, ownUnlink: Boolean): LockCause? = when (before?.access) {
    "letIn" -> LockCause.LetOut
    "linked" -> if (ownUnlink) LockCause.OwnUnlink else LockCause.Unlinked
    else -> null
}

/**
 * A stream that waits for the lock to open: asked for while it was shut, or [goOn], being watched
 * when it closed. [at] is when, by a clock that only goes forward.
 */
internal data class AskedStream(val handle: String, val name: String, val at: Long, val goOn: Boolean)

/** An unlock long after doesn't start a stream nobody is thinking of any more. */
internal const val ASKED_MS = 10 * 60_000L

/** The reader's own Unlink explains a lock that closes within this long of it. */
internal const val OWN_UNLINK_MS = 30_000L

internal fun within(at: Long, now: Long, ms: Long): Boolean = now >= at && now - at < ms

internal fun AskedStream?.stillWanted(now: Long): AskedStream? = this?.takeIf { within(it.at, now, ASKED_MS) }

internal fun causeWords(cause: LockCause): String = when (cause) {
    LockCause.OwnUnlink -> "You unlinked your stream."
    LockCause.Unlinked -> "Your stream was unlinked here, by an admin or because another account linked it."
    LockCause.LetOut -> "You are no longer let in."
}

/**
 * What the lock says under its name: why it closed, then what opening it leads to: the stream
 * [asked] for (already checked for [stillWanted]), or [clip], one that was opened from a chat. It
 * says nothing of how else a person may be let in, or whom to ask. [name] is the server's for the plugin.
 */
internal fun lockLines(name: String, cause: LockCause?, asked: AskedStream?, clip: Boolean): List<String> {
    val who = asked?.name?.trim()?.ifEmpty { null } ?: "this stream"
    return listOfNotNull(
        cause?.let(::causeWords),
        when {
            asked != null && asked.goOn -> "Unlock $name to go on watching $who."
            asked != null -> "Unlock $name to watch $who."
            clip -> "Unlock $name to watch this clip."
            else -> null
        },
    )
}
