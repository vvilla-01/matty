package ceo.villa.matty.plugins.villanet

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One piece of a stream's title: [text] as it was typed, and what a tap on it does. A title is
 * whatever the streamer wrote, and everybody sees it, so a piece is only made into something to
 * tap by the rules of the web panel (its titleParts.ts), and is plain words otherwise.
 */
internal sealed interface TitlePart {
    val text: String

    data class Words(override val text: String) : TitlePart

    /** An address: http or https only, written with its scheme or starting "www.". */
    data class Link(override val text: String, val url: String) : TitlePart

    /** A hashtag; [tag] is without its #. */
    data class Tag(override val text: String, val tag: String) : TitlePart

    /** A name, "@" and all; [username] is it in lower case, for looking the person up. Whether there is such a person is not known here. */
    data class Name(override val text: String, val username: String) : TitlePart
}

/** The shortest hashtag Mattermost files, counted without its #, unless its admin set another ([hashtagLeast]). */
internal const val HASHTAG_LEAST = 3

/** The server's own shortest hashtag, from its config. */
internal fun hashtagLeast(config: Map<String, String>): Int =
    config["MinimumHashtagLength"]?.trim()?.toIntOrNull()?.takeIf { it >= 1 } ?: HASHTAG_LEAST

/** Only this much of a title is looked through: no title is meant to be longer, and the rest is still shown. */
private const val LOOKED_THROUGH = 2_000

private val ADDRESS = Regex("(?<![A-Za-z0-9_])(?:https?://|www\\.)[^\\s<>\"']+", RegexOption.IGNORE_CASE)
/** Given back to the sentence. */
private val AFTER_ADDRESS = Regex("[.,;:!?)\\]}'\"]+\\z")

// A hashtag by the rule the server files them by (its ParseHashtags), since one only finds what
// was filed under it: the words between spaces, punctuation trimmed off both ends, a run of #
// counted as one; then a letter, then letters, digits, - _ or ., ending in a letter or a digit.
// Written out, as Android's own idea of a digit and a space is wider than the server's.
private const val SPACES = "\\t\\n\\u000B\\f\\r \\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000"
private val HASHTAG = Regex(
    "(\\A|[$SPACES])([^\\p{L}0-9$SPACES#]*)(#+)(\\p{L}[\\p{L}0-9_.\\-]*[\\p{L}0-9])(?=[^\\p{L}0-9$SPACES]*(?:[$SPACES]|\\z))",
)

// A name by Mattermost's own rule for mentions. The @ starts a word or follows underscores.
private val AT_NAME = Regex("@([A-Za-z0-9.\\-_]+(?::[A-Za-z0-9.\\-_]+)?)")
private val EVERYBODY = setOf("all", "channel", "here")
private const val USERNAME_MOST = 64

private class Found(val start: Int, val end: Int, val part: TitlePart)

private fun addresses(text: String): List<Found> = ADDRESS.findAll(text).mapNotNull { m ->
    var found = m.value
    val after = AFTER_ADDRESS.find(found)?.value.orEmpty()
    if (after.isNotEmpty()) {
        found = found.dropLast(after.length)
        // A bracket the address itself opened is its own, as in Wikipedia's.
        if (after.startsWith(")") && found.count { it == '(' } > found.count { it == ')' }) found += ")"
    }
    val url = (if (found.startsWith("www.", ignoreCase = true)) "https://$found" else found).toHttpUrlOrNull() ?: return@mapNotNull null
    Found(m.range.first, m.range.first + found.length, TitlePart.Link(found, url.toString()))
}.toList()

private fun hashtags(text: String, least: Int): List<Found> = HASHTAG.findAll(text).mapNotNull { m ->
    val (space, before, marks, tag) = m.destructured
    if (tag.length < least) return@mapNotNull null
    // From the last # of a run.
    val start = m.range.first + space.length + before.length + marks.length - 1
    Found(start, start + 1 + tag.length, TitlePart.Tag("#$tag", tag))
}.toList()

private fun names(text: String): List<Found> = AT_NAME.findAll(text).mapNotNull { m ->
    // Not in the middle of a word: "user@host" is nobody.
    var before = m.range.first
    while (before > 0 && text[before - 1] == '_') before--
    if (before > 0 && text[before - 1].let { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return@mapNotNull null
    val raw = m.groupValues[1]
    // Somebody of another server's, in a shared channel, means nothing here.
    if (':' in raw) return@mapNotNull null
    val typed = raw.trimEnd('.', '-', '_')
    val username = typed.lowercase(java.util.Locale.ROOT)
    if (username.isEmpty() || username.length > USERNAME_MOST || username in EVERYBODY) return@mapNotNull null
    Found(m.range.first, m.range.first + 1 + typed.length, TitlePart.Name("@$typed", username))
}.toList()

/**
 * [title] cut into its pieces, in order. An address wins over a # or an @ inside it, and a hashtag
 * over a name. [least] is the server's shortest hashtag. [withNames] is false for a Twitch stream,
 * whose title means people on Twitch by its @names: an account here with the same name would be
 * somebody else.
 */
internal fun titleParts(title: String, least: Int = HASHTAG_LEAST, withNames: Boolean = true): List<TitlePart> {
    if (title.isEmpty()) return emptyList()
    val text = title.take(LOOKED_THROUGH)
    fun Found.over(o: Found) = start < o.end && o.start < end
    val links = addresses(text)
    val tags = hashtags(text, least).filter { t -> links.none { t.over(it) } }
    val people = if (withNames) names(text).filter { n -> links.none { n.over(it) } && tags.none { n.over(it) } } else emptyList()
    val out = mutableListOf<TitlePart>()
    var at = 0
    for (f in (links + tags + people).sortedBy { it.start }) {
        if (f.start > at) out += TitlePart.Words(text.substring(at, f.start))
        out += f.part
        at = f.end
    }
    if (at < title.length) out += TitlePart.Words(title.substring(at))
    return out
}
