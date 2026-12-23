package ceo.villa.matty.plugins.villanet

/** How long a stream that dropped is waited for, as the web panel waits. */
internal const val HOLD_MS = 45_000L

/** What to do about the stream being watched: see [StreamHold.look]. */
internal enum class HoldMove {
    /** It is as it should be, or there is nothing to be done about it. */
    None,
    /** It dropped just now: the player rests, and it is waited for. */
    Wait,
    /** Still being waited for. */
    Waiting,
    /** It is there again (or worth another try): play it afresh. */
    PlayAgain,
    /** It plays again. */
    Back,
    /** It has not come back in time and is not listed any more: it ended. */
    Ended,
    /** The server still lists it, and it still can't be played: its error stands, with a way to try again. */
    GiveUp,
}

/**
 * Holds on to the stream being watched when it drops. Streaming software that loses its connection
 * is back within seconds, mostly, and the list loses the stream meanwhile; so does the phone's
 * own connection, mostly. For [holdMs] the stream is waited for, and played again as soon as it can
 * be. Only a stream that was playing is waited for: one that never started says why at once.
 *
 * This decides; [WatchFeature] does it. [look] is given the time of a clock that only goes forward.
 */
internal class StreamHold(private val holdMs: Long = HOLD_MS, private val againMs: Long = AGAIN_MS, private val settledMs: Long = SETTLED_MS) {
    /** When the trouble began; null while there is none. It ends once the stream has played for [settledMs]. */
    private var since: Long? = null
    private var playingSince: Long? = null
    private var triedAt = 0L
    /** Whether it is being waited for: from [HoldMove.Wait] until it plays, ends or is given up. */
    var waiting = false
        private set
    /** Given up on while the server still listed it: its error stands until it is played again. */
    private var gaveUp = false

    /** Whether time passing alone may change the answer. */
    val ticking: Boolean get() = since != null

    /** Another stream is chosen, or none. */
    fun reset() {
        since = null
        playingSince = null
        triedAt = 0L
        waiting = false
        gaveUp = false
    }

    /**
     * What to do at [now] about the chosen stream: whether the server still has it [listed], how
     * its player is doing, and whether it was [silenced] by another app's sound, which is not a
     * drop and has a way back of its own (and nothing to wait for once the stream is gone).
     */
    fun look(listed: Boolean, player: WhepState, silenced: Boolean, now: Long): HoldMove {
        if (silenced) { reset(); return if (listed) HoldMove.None else HoldMove.Ended }
        // All of the waiting was done before it was given up: once it leaves the list too, it has ended.
        if (gaveUp && !listed) { reset(); return HoldMove.Ended }
        if (listed && player == WhepState.Playing) {
            gaveUp = false
            val from = playingSince ?: now.also { playingSince = it }
            if (now - from >= settledMs) since = null
            return if (waiting) { waiting = false; HoldMove.Back } else HoldMove.None
        }
        val wasPlaying = playingSince != null
        playingSince = null
        val began = since
        if (began == null) {
            // Gone from the list is a drop whatever the player says; a player that fails is one only if it played.
            if (listed && !(wasPlaying && player == WhepState.Failed)) return HoldMove.None
            since = now
            triedAt = now
            waiting = true
            return HoldMove.Wait
        }
        // Back on the list, however late, is worth the one try that was waited for.
        if (waiting && listed && player == WhepState.Idle) { triedAt = now; return HoldMove.PlayAgain }
        if (now - began >= holdMs) {
            // A last try on its way decides for itself.
            reset()
            gaveUp = listed
            return if (listed) HoldMove.GiveUp else HoldMove.Ended
        }
        if (!waiting) { waiting = true; triedAt = now; return HoldMove.Wait }
        if (!listed) return HoldMove.Waiting
        if (player != WhepState.Failed || now - triedAt < againMs) return HoldMove.Waiting
        triedAt = now
        return HoldMove.PlayAgain
    }

    internal companion object {
        /** Between two tries at a stream the server lists and that doesn't play. */
        const val AGAIN_MS = 3_000L
        /** A stream that has played this long is back for good: the next drop is a new one. */
        const val SETTLED_MS = 10_000L
    }
}

/** The stream being waited for, as it last was; [gone] while the server doesn't list it, false while only the connection to it is made again. */
internal data class HeldStream(val stream: VnStream, val gone: Boolean)

/** What stands over the picture while a stream is waited for. */
internal fun waitingWords(h: HeldStream): String =
    if (h.gone) "Waiting for ${h.stream.name.ifBlank { "the stream" }}" else "Connecting again"

/** And under that: what is going on, and that nothing need be done. */
internal fun waitingHint(h: HeldStream): String =
    if (h.gone) "The stream dropped. It plays again by itself if it comes back." else "The connection dropped. The stream plays again by itself."

/**
 * The stream the reader is watching, for everything that shows it: as the server lists it, or, while
 * it is [held], as it last was. Null when nothing plays; a Twitch live is watched on its own screen.
 */
internal fun watchedStream(snap: VnSnapshot?, playing: String?, held: HeldStream?): VnStream? {
    if (playing == null) return null
    return (snap?.streams?.firstOrNull { it.handle == playing } ?: held?.stream?.takeIf { it.handle == playing })?.takeIf { !it.isTwitch }
}
