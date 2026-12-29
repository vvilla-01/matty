package ceo.villa.matty.data.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest

/**
 * Mattermost's system-wide notification: a line of the admin's across the top of every page, for
 * everybody on the server (System Console › Site Configuration › System-wide Notifications; its keys
 * still say "banner", which is what it was called). Not to be mistaken for the Matty Plugin's
 * announcements, which are posts.
 */
data class SystemWideNotification(
    /** The admin's words, exactly as the server has them: any length, line breaks and all. */
    val text: String,
    /** The colours as the admin wrote them: Mattermost passes on whatever is there (see ui.barColors). */
    val color: String = DEFAULT_COLOR,
    val textColor: String = DEFAULT_TEXT_COLOR,
    /** Whether a person may put it away ([SystemWideKeeper.dismiss]). */
    val dismissible: Boolean = false,
) {
    companion object {
        const val DEFAULT_COLOR = "#f2a93b"
        const val DEFAULT_TEXT_COLOR = "#333333"

        private const val ON = "EnableBanner"
        private const val TEXT = "BannerText"

        /**
         * Whether [config] says anything of it. Mattermost leaves the keys out for somebody who isn't
         * signed in, and answers a session that has just ended the same way: that is no word that the
         * notification is gone.
         */
        fun isToldBy(config: Map<String, String>): Boolean = ON in config && (TEXT in config || !config.isOn(ON))

        /** The notification [config] states, null when it is switched off or has no words. */
        fun of(config: Map<String, String>): SystemWideNotification? {
            val text = config[TEXT].orEmpty()
            if (!config.isOn(ON) || text.isBlank()) return null
            return SystemWideNotification(
                text, config["BannerColor"].orEmpty(), config["BannerTextColor"].orEmpty(), config.isOn("AllowBannerDismissal"),
            )
        }

        /** What is kept of a text that was dismissed: enough to know it again, and not what it says. */
        fun markOf(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        private fun Map<String, String>.isOn(key: String) = this[key]?.trim().equals("true", ignoreCase = true)
    }
}

/**
 * The system-wide notification of one server, as it was last heard, and whether this person has
 * dismissed it. The server's newest word counts: Mattermost pushes its whole config when an admin
 * changes anything, and it is read at the start, after a reconnect and with a new licence. An answer
 * that was overtaken, by a newer read or by a push, is out of date and changes nothing, and neither
 * does one that says nothing of it ([SystemWideNotification.isToldBy]) or a read that fails.
 *
 * A dismissal is for one exact text. It is forgotten once the server has another one, or was seen
 * with the notification switched off, so an admin who switches it off and on shows it to everybody
 * again, as in Mattermost. It counts only while dismissing is allowed.
 */
class SystemWideKeeper(
    /** The text this person last dismissed here, as [SystemWideNotification.markOf] keeps it; null for none. */
    private var dismissed: String?,
    private val remember: (dismissed: String?) -> Unit = {},
) {
    /** What the server has, dismissed or not. */
    private var heard: SystemWideNotification? = null

    private val _showing = MutableStateFlow<SystemWideNotification?>(null)

    /** The notification to show, null for none. */
    val showing: StateFlow<SystemWideNotification?> = _showing

    /** How many config reads were started; each one's ticket is its number. */
    private var asked = 0L
    /** The newest read that is no newer than what is held. */
    private var settled = 0L

    /** A config read is about to start: the ticket to hand back with its answer. */
    @Synchronized
    fun asking(): Long = ++asked

    /** The server answered the read with [ticket] (successfully: a failed read is never reported). */
    @Synchronized
    fun answered(ticket: Long, config: Map<String, String>) {
        if (ticket <= settled || !SystemWideNotification.isToldBy(config)) return
        settled = ticket
        hear(SystemWideNotification.of(config))
    }

    /** The server pushed its config (Mattermost's config_changed): newer than any read under way. */
    @Synchronized
    fun pushed(config: Map<String, String>) {
        if (!SystemWideNotification.isToldBy(config)) return
        settled = asked
        hear(SystemWideNotification.of(config))
    }

    /** The person puts [seen] away: only what they saw, not a text that took its place just then. */
    @Synchronized
    fun dismiss(seen: SystemWideNotification) {
        val now = heard ?: return
        if (!now.dismissible || now.text != seen.text) return
        keep(SystemWideNotification.markOf(now.text))
        show()
    }

    private fun hear(now: SystemWideNotification?) {
        heard = now
        if (dismissed != null && (now == null || SystemWideNotification.markOf(now.text) != dismissed)) keep(null)
        show()
    }

    private fun keep(mark: String?) {
        dismissed = mark
        remember(mark)
    }

    private fun show() {
        // A mark still held is this very text's: hear has dropped any other.
        _showing.value = heard?.takeUnless { it.dismissible && dismissed != null }
    }
}
