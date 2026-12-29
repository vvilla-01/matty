package ceo.villa.matty.ui.chat

import ceo.villa.matty.data.net.LONGEST_SITE
import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.ui.ChatActions
import okhttp3.HttpUrl

/**
 * Whether [name] looks like a domain: labels of letters, digits and hyphens, ending in a name of letters
 * (or an IDN's xn--). Read by hand, label by label, so it takes no longer than the name is long.
 */
private fun looksLikeDomain(name: String): Boolean {
    val labels = name.removeSuffix(".").split('.')
    fun isMark(c: Int) = Character.getType(c).toByte().let { it == Character.NON_SPACING_MARK || it == Character.COMBINING_SPACING_MARK }
    fun isLabel(l: String) = l.isNotEmpty() && l.first() != '-' && l.last() != '-' &&
        l.codePoints().allMatch { it == '-'.code || MdPiece.isLetterOrNumber(it) || isMark(it) }
    if (labels.size < 2 || !labels.all(::isLabel)) return false
    val last = labels.last()
    return last.startsWith("xn--", ignoreCase = true) || last.codePointCount(0, last.length) >= 2 && last.codePoints().allMatch { Character.isLetter(it) || isMark(it) }
}

private val ipv4 = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

/** [text] as it reads on screen: without the characters that draw nothing. */
private fun asRead(text: String): String = buildString(text.length) {
    var i = 0
    while (i < text.length) {
        val c = text.codePointAt(i)
        if (!drawsNothing(c)) appendCodePoint(c)
        i += Character.charCount(c)
    }
}

private fun drawsNothing(c: Int): Boolean {
    val kind = Character.getType(c).toByte()
    return kind == Character.FORMAT || kind == Character.CONTROL && !c.toChar().isWhitespace() || DRAWN_AS_NOTHING.any { c in it }
}

/**
 * What is drawn as nothing, or as an empty place, though its kind doesn't say so: Unicode's list of
 * what may be left out of a drawn text (Default_Ignorable_Code_Point: fillers, joiners, variation
 * selectors, tags, and the places kept for more of them), and the empty Braille pattern.
 */
private val DRAWN_AS_NOTHING = listOf(
    0x034F..0x034F, 0x115F..0x1160, 0x17B4..0x17B5, 0x180B..0x180F, 0x2060..0x206F, 0x2800..0x2800, 0x3164..0x3164, 0xFE00..0xFE0F,
    0xFFA0..0xFFA0, 0xFFF0..0xFFF8, 0x1BCA0..0x1BCA3, 0x1D159..0x1D159, 0x1D173..0x1D17A, 0xE0000..0xE0FFF,
)

/** The host [text] names when it is itself an address ("https://chat.example.com/x", "example.com", an IP), or null when it is words. */
internal fun hostNamedBy(text: String): String? {
    val t = asRead(text).trim()
    if (t.isEmpty() || t.any { it.isWhitespace() }) return null
    if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(t)) return t.toWebUrlOrNull()?.host
    val head = t.substringBefore('/').substringBefore('?').substringBefore('#')
    // A port is no part of the name: "example.com:8443".
    val name = head.substringBeforeLast(':').takeIf { head.count { it == ':' } == 1 } ?: head
    if (name.length > LONGEST_SITE || !ipv4.matches(name) && !looksLikeDomain(name)) return null
    return "https://$t".toWebUrlOrNull()?.host
}

private val schemeAtStart = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*:")
private val webScheme = Regex("^https?:", RegexOption.IGNORE_CASE)

/**
 * A link's target as it is opened: one written with no scheme is https ("example.com/x",
 * "//example.com"). The one reading of it, for the browser and for [linkTextNamesAnotherHost].
 */
internal fun asOpened(target: String): String {
    val t = target.trim()
    return when {
        schemeAtStart.containsMatchIn(t) -> t
        t.startsWith("//") -> "https:$t"
        else -> "https://$t"
    }
}

/**
 * The web address [url] opens, read as a browser reads it (any run of slashes or backslashes
 * after the scheme, none at all), or null when it leads nowhere on the web: a path into this
 * server ("/team/pl/…"), mail, a phone number, another scheme.
 */
internal fun webAddressOf(url: String): HttpUrl? {
    val t = url.trim()
    if (t.isEmpty() || (t.startsWith("/") && !t.startsWith("//"))) return null
    return asOpened(t).takeIf { webScheme.containsMatchIn(it) }?.toWebUrlOrNull()
}

/**
 * The site [url] goes to, as a browser names it (another alphabet's look-alike as its xn-- name);
 * null when it leads nowhere on the web. An address this can't read is still opened, and a browser
 * may make more of it (a label that only pretends to be another alphabet's, a tab inside a name):
 * its site is then what stands in the site's place, as written.
 */
internal fun siteOf(url: String): String? {
    webAddressOf(url)?.let { return it.host }
    val t = url.trim()
    if (t.isEmpty() || (t.startsWith("/") && !t.startsWith("//"))) return null
    val written = asOpened(t).takeIf { webScheme.containsMatchIn(it) }?.replaceFirst(webScheme, "") ?: return null
    return written.trimStart('/', '\\').takeWhile { it !in "/\\?#" }.substringAfterLast('@').filterNot { it.isISOControl() }.ifBlank { t }
}

/**
 * When a link's shown [text] is itself an address naming another host than the one [url] goes
 * to, that real host (in the form the browser will show it, so a look-alike written in other
 * letters comes out as its xn-- name); otherwise null and the link opens as it always did. The
 * same host, or one under the other (example.com shown, www.example.com reached), is the same
 * site. Words that aren't an address, and links that aren't to the web, are never asked about.
 */
internal fun linkTextNamesAnotherHost(text: String, url: String): String? {
    val shown = hostNamedBy(text)?.lowercase()?.trimEnd('.') ?: return null
    val real = siteOf(url)?.lowercase()?.trimEnd('.') ?: return null
    if (shown == real) return null
    val ip = ipv4.matches(shown) || ipv4.matches(real) || shown.contains(':') || real.contains(':')
    if (!ip && (real.endsWith(".$shown") || shown.endsWith(".$real"))) return null
    return real
}

/**
 * A tap on [text] that leads to [url], outside Markdown (an attachment's title, its author):
 * asked about first when the words are an address naming another host, like a link in a message.
 */
internal fun ChatActions.openShown(text: String, url: String) {
    val elsewhere = linkTextNamesAnotherHost(text, url)
    if (elsewhere != null) confirmUrl(url, elsewhere) else openUrl(url)
}

/**
 * The words a link shows, as plain text, for [linkTextNamesAnotherHost]; and those of a whole line, for
 * a screen reader, with [emoji] naming what stands for one.
 */
internal fun shownText(children: List<MdInline>, emoji: (name: String) -> String = { ":$it:" }): String = buildString {
    fun walk(list: List<MdInline>) {
        for (el in list) when (el) {
            is MdInline.Text -> append(el.text)
            is MdInline.Code -> append(el.code)
            is MdInline.Bold -> walk(el.children)
            is MdInline.Italic -> walk(el.children)
            is MdInline.Strike -> walk(el.children)
            is MdInline.Link -> walk(el.children)
            is MdInline.Mention -> append('@').append(el.name)
            is MdInline.ChannelLink -> append('~').append(el.name)
            is MdInline.Hashtag -> append('#').append(el.tag)
            is MdInline.Emoji -> append(emoji(el.name))
            MdInline.LineBreak -> append(' ')
        }
    }
    walk(children)
}
