package ceo.villa.matty.service

/**
 * What the chat socket does while Matty is in the background. Mattermost shows a person as Away,
 * never Offline, while any connection of theirs answers its pings, so Matty lets go of its own
 * unless something needs it: the background connection ([ConnectionService]), a stream playing on
 * (StreamService) or a voice call (VoiceService). While one of those runs, the socket and its
 * reconnect loop are left as they are.
 */
object BackgroundSocket {
    /** How long a socket stays up after Matty leaves the screen, for a quick trip to a picker or another app. */
    const val CLOSE_AFTER_MS = 15_000L

    sealed interface Plan {
        /** As it is: the socket stays, a drop is retried, and a held socket is let go again. */
        data object Keep : Plan

        /** Held: a drop is not retried; nothing is open to close. */
        data object Hold : Plan

        /** Held at once, and closed after [ms] unless the plan changes meanwhile. */
        data class CloseAfter(val ms: Long) : Plan
    }

    /**
     * The plan for Matty in front ([foreground]) or not, with each of the three services running
     * or not, and the socket open or trying to open ([open]) or not.
     */
    fun plan(foreground: Boolean, connection: Boolean, stream: Boolean, voice: Boolean, open: Boolean): Plan = when {
        foreground || connection || stream || voice -> Plan.Keep
        !open -> Plan.Hold
        else -> Plan.CloseAfter(CLOSE_AFTER_MS)
    }

    /** How often a touch tells Mattermost the person is using Matty, at most. */
    const val ACTIVE_GAP_MS = 60_000L

    /**
     * When Matty tells Mattermost the person is active: on coming to the front over a connection
     * that stayed up, and on a touch or key while Matty is in front, at most once every [gapMs].
     * Never from a notification, a push or the background. Times are from one monotonic clock.
     */
    class Activity(private val gapMs: Long = ACTIVE_GAP_MS) {
        private var lastAt: Long? = null

        /** Matty came to the front: tell it at once when the connection is up ([live]). */
        fun cameToFront(now: Long, live: Boolean): Boolean {
            if (!live) return false
            lastAt = now
            return true
        }

        /** A touch or key ([foreground] while Matty is in front) over a live connection, once every [gapMs]. */
        fun interaction(now: Long, foreground: Boolean, live: Boolean): Boolean {
            if (!foreground || !live) return false
            val last = lastAt
            if (last != null && now - last < gapMs) return false
            lastAt = now
            return true
        }
    }
}
