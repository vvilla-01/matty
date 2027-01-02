package ceo.villa.matty.ui.chat

/**
 * Who an "@name" in a message is, and what is drawn for it. A mention of somebody the app knows
 * is drawn with their name as the app shows names everywhere else; the message itself keeps the
 * username, so typing, editing, copying and quoting are untouched.
 */
object Mentions {
    /** Mentions of everybody at once: nobody to name or open. */
    val special = setOf("channel", "here", "all")

    private val separators = charArrayOf('.', '-', '_')

    /** The longest username Mattermost allows. What is longer is nobody's name, only a part of it may be. */
    private const val LONGEST_NAME = 64

    /** How many people are asked after at once ([unknown]): far more than any message names, whatever is written in it. */
    internal const val MOST_ASKED = 500

    /** How many mentions of one message are asked after, so that it leaves room for the others', and how many names they may be. */
    internal const val MOST_ASKED_OF_ONE = 50
    private const val MOST_NAMES_OF_ONE = 3 * MOST_ASKED_OF_ONE

    /**
     * The usernames [name] may be a mention of, longest first: the whole token, then, as Mattermost
     * reads it, each part of it before a ".", "-" or "_" ("dave.thanks" is "dave" saying thanks).
     * None is longer than a username can be.
     */
    fun candidates(name: String): List<String> {
        // One character more, to see whether a name of the full length ends where a part does.
        val lower = name.take(LONGEST_NAME + 1).lowercase()
        val out = ArrayList<String>()
        if (lower.length <= LONGEST_NAME) out += lower
        var end = lower.lastIndexOfAny(separators)
        while (end > 0) {
            out += lower.substring(0, end)
            end = lower.lastIndexOfAny(separators, end - 1)
        }
        return out
    }

    /** The username [name] is a mention of, among the ones [isKnown] knows, or null. */
    fun resolve(name: String, isKnown: (String) -> Boolean): String? = candidates(name).firstOrNull(isKnown)

    /**
     * What is drawn for "@[name]": the person's name with [username] to open, and the [rest] of the
     * token as ordinary text; somebody the app doesn't know stays as typed.
     */
    data class Drawn(val username: String?, val label: String, val rest: String)

    /** [labels] maps each known username, in lower case, to the name the app shows for them. */
    fun drawn(name: String, labels: Map<String, String>): Drawn {
        if (name in special) return Drawn(null, name, "")
        val who = resolve(name) { it in labels } ?: return Drawn(null, name, "")
        return Drawn(who, labels.getValue(who), name.substring(who.length))
    }

    /** Every mention in a paragraph's inlines, at any depth. */
    fun names(inlines: List<MdInline>): Set<String> {
        val out = LinkedHashSet<String>()
        fun walk(list: List<MdInline>) {
            for (el in list) when (el) {
                is MdInline.Mention -> out += el.name
                is MdInline.Bold -> walk(el.children)
                is MdInline.Italic -> walk(el.children)
                is MdInline.Strike -> walk(el.children)
                is MdInline.Link -> walk(el.children)
                else -> {}
            }
        }
        walk(inlines)
        return out
    }

    /** Where the name after the "@" at [at] ends: the same name as the Markdown parser's, not after a letter or digit (an email address). -1: none. */
    private fun end(m: String, at: Int): Int =
        if (at > 0 && (m[at - 1] in 'a'..'z' || m[at - 1] in 'A'..'Z' || m[at - 1] in '0'..'9')) -1 else MdPiece.mention(m, at)

    /** Whether [message] names [username], or everybody at once. */
    fun names(message: String, username: String): Boolean {
        val who = username.lowercase()
        var at = message.indexOf('@')
        while (at >= 0) {
            val end = end(message, at)
            if (end > 0) candidates(message.substring(at + 1, end)).let { if (it.firstOrNull() in special || who in it) return true }
            at = message.indexOf('@', if (end > 0) end else at + 1)
        }
        return false
    }

    /**
     * The usernames to ask the server for so the mentions in [messages] can be named: of each
     * token, every candidate longer than the first one already [isKnown] (so "@dave.thanks" still
     * asks whether "dave.thanks" is somebody before settling on "dave"), but for those already
     * [asked] after. No more than [MOST_ASKED], and of one message those of [MOST_ASKED_OF_ONE] mentions.
     */
    fun unknown(messages: Collection<String>, isKnown: (String) -> Boolean, asked: Set<String> = emptySet()): Set<String> {
        val out = HashSet<String>()
        for (m in messages) {
            var left = MOST_ASKED_OF_ONE
            val full = out.size + MOST_NAMES_OF_ONE
            var at = m.indexOf('@')
            while (at >= 0 && left > 0 && out.size < full) {
                val end = end(m, at)
                val name = if (end > 0) m.substring(at + 1, end) else ""
                if (name.isNotEmpty() && name !in special) {
                    val before = out.size
                    for (c in candidates(name)) {
                        if (isKnown(c)) break
                        if (c in asked || !out.add(c)) continue
                        if (out.size >= MOST_ASKED) return out
                    }
                    if (out.size > before) left--
                }
                at = m.indexOf('@', if (end > 0) end else at + 1)
            }
        }
        return out
    }
}
