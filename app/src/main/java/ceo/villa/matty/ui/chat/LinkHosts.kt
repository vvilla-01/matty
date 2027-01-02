package ceo.villa.matty.ui.chat

import ceo.villa.matty.data.net.LONGEST_SITE
import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.ui.ChatActions
import okhttp3.HttpUrl
import java.util.Locale

/**
 * Whether [name] looks like a domain: labels of letters, digits and hyphens, ending in a name of letters
 * (or an IDN's xn--). Read by hand, label by label, so it takes no longer than the name is long.
 */
private fun looksLikeDomain(name: String): Boolean {
    val labels = name.removeSuffix(".").split('.')
    fun isLabel(l: String) = l.isNotEmpty() && l.first() != '-' && l.last() != '-' &&
        l.codePoints().allMatch { it == '-'.code || MdPiece.isLetterOrNumber(it) || isMark(it) }
    if (labels.size < 2 || !labels.all(::isLabel)) return false
    val last = labels.last()
    return last.startsWith("xn--", ignoreCase = true) || last.codePointCount(0, last.length) >= 2 && last.codePoints().allMatch { Character.isLetter(it) || isMark(it) }
}

/** A mark that belongs to the letter in front of it. */
private fun isMark(c: Int) = Character.getType(c).toByte().let { it == Character.NON_SPACING_MARK || it == Character.COMBINING_SPACING_MARK }

private val ipv4 = Regex("^\\d{1,3}(?:\\.\\d{1,3}){3}$")

/** [text] as it reads on screen: without the characters that draw nothing, and with a full stop for whatever looks like one. */
private fun asRead(text: String): String = buildString(text.length) {
    var i = 0
    while (i < text.length) {
        val c = text.codePointAt(i)
        if (!drawsNothing(c) && c != HAIR_SPACE) {
            if (isNotEmpty() && isWideStop(last()) && isLatinOrDigit(c)) setCharAt(lastIndex, '.')
            if (isStop(c)) append('.') else appendCodePoint(c)
        }
        i += Character.charCount(c)
    }
}

/** The narrowest of the spaces: inside a word it isn't seen. */
private const val HAIR_SPACE = 0x200A

/** What is drawn as a full stop, or almost: one dot leader, the small full stop, a letter of Lisu. */
private fun isStop(c: Int) = when (c) { 0x2024, 0xFE52, 0xA4F8 -> true; else -> false }

/** The full stops of Chinese and Japanese, which a browser takes for a dot too. They end a sentence there, so they are one only in front of a Latin letter or a digit. */
private fun isWideStop(c: Char) = when (c) { '\u3002', '\uFF0E', '\uFF61' -> true; else -> false }

private fun isLatinOrDigit(c: Int) = Character.isDigit(c) || Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN

/**
 * Whether [text] is drawn in another order than it is written, as far as that can be told, and has an address in it
 * perhaps: a mark that turns the order of what stands beside it, and a dot inside a word. U+200E is none: no Latin letter turns round for it.
 */
private fun mayReadOtherwise(text: String): Boolean {
    if (text.none { it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' || it == '\u200F' || it == '\u061C' }) return false
    val read = asRead(text)
    return (1 until read.length - 1).any { read[it] == '.' && !read[it - 1].isWhitespace() && !read[it + 1].isWhitespace() }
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
    if (webAtStart.containsMatchIn(t)) return t.toWebUrlOrNull()?.host
    val head = beforePath(t)
    // A port is no part of the name: "example.com:8443".
    val name = head.substringBeforeLast(':').takeIf { head.count { it == ':' } == 1 } ?: head
    if (name.length > LONGEST_SITE || !ipv4.matches(name) && !looksLikeDomain(name)) return null
    return "https://$t".toWebUrlOrNull()?.host
}

private val webAtStart = Regex("^https?://", RegexOption.IGNORE_CASE)

/** What begins an address's path, or what stands in its place. A browser reads a backslash as a slash. */
private val PATH_STARTS = "/\\?#".toCharArray()

private fun beforePath(t: String): String = t.indexOfAny(PATH_STARTS).let { if (it < 0) t else t.substring(0, it) }

/**
 * The hosts of the addresses that stand among the words of [text] ("Sign in at example.com",
 * "https://example.com/x - news"), one after another. The text is cut wherever something stands
 * that is in no address, so it makes no difference what is around one: a bracket, a quote, an emoji.
 */
private fun hostsAmong(text: String): Sequence<String> = sequence {
    val read = asRead(text)
    // Whether an address stands in front whose path may go on here: "example.com/a_(b.com)".
    var inPath = false
    var i = 0
    while (i < read.length) {
        val from = i
        while (i < read.length && isOfAddress(read.codePointAt(i))) i += Character.charCount(read.codePointAt(i))
        if (i > from) {
            // What is left of a scheme in front of a name is no path: "//example.com".
            val part = read.substring(from, i).let { if (inPath) it else it.trimStart(*AFTER_A_SCHEME) }
            // A colon stands between a name and its port, or behind a word or an emoji's name.
            val site = beforePath(part)
            val named = if (inPath) emptyList() else site.split(':').mapNotNull { hostAmong(it.trim(*AT_ITS_ENDS)) }
            yieldAll(named)
            // One with its scheme counts wherever it begins, but for inside another's path ("example.com/2020/https://example.org").
            val slashes = part.indexOf("://")
            val web = slashes >= 0 && if (inPath) webAtStart.containsMatchIn(part) else named.isEmpty() || site.length > slashes
            // One that is the whole text has been read already ([hostNamedBy]), and has no host.
            if (web) withScheme(part, slashes)?.takeIf { it != text }?.toWebUrlOrNull()?.let { yield(it.host) }
            if (web || named.isNotEmpty()) inPath = part.indexOfAny(PATH_STARTS, if (web) slashes + 3 else 0) >= 0
        }
        if (i < read.length) {
            val c = read.codePointAt(i)
            if (c >= 0x80 || c.toChar() !in ALSO_IN_A_PATH) inPath = false
            i += Character.charCount(c)
        }
    }
}

/** Whether [c] can stand in an address, wherever in it. */
private fun isOfAddress(c: Int) = if (c < 0x80) c.toChar().let { it.isLetterOrDigit() || it in ".-:/?#@~%&=+_\\" } else MdPiece.isLetterOrNumber(c) || isMark(c)

/** What can stand in an address's path, but mostly stands around an address or between two. */
private const val ALSO_IN_A_PATH = "!'()*,;[]\$"

/** What is no part of an address where it begins or ends: a full stop behind it, the lines of "_example.com_". */
private val AT_ITS_ENDS = ".:?_=&+%-~".toCharArray()

/** What stands between a scheme and the name behind it, or is read as that. */
private val AFTER_A_SCHEME = ":/\\".toCharArray()

/** The web address in [part] whose "://" is at [slashes], without what stands in front of it. */
private fun withScheme(part: String, slashes: Int): String? {
    val scheme = listOf("https", "http").firstOrNull { part.regionMatches(slashes - it.length, it, 0, it.length, ignoreCase = true) } ?: return null
    return part.substring(slashes - scheme.length).trimEnd(*AT_ITS_ENDS)
}

/**
 * The host that [name], one of several words, is when it has no scheme in front of it. Fewer count
 * than where the words are nothing else ([hostNamedBy]), since names with a dot are common among
 * others: a file ("node.js"), a version ("1.2.3.4"), a person ("anna.smith"), something in code
 * ("user.name"). With "www." in front every one counts.
 */
private fun hostAmong(name: String): String? {
    if (name.length > LONGEST_SITE || !looksLikeDomain(name)) return null
    if (!name.startsWith("www.", ignoreCase = true) && !isSiteEnding(name.trimEnd('.').substringAfterLast('.'))) return null
    return "https://$name".toWebUrlOrNull()?.host
}

/** Whether [ending] is what sites' names end in: a country's two letters, one of the common ones, or one of another alphabet. */
private fun isSiteEnding(ending: String): Boolean {
    val lower = ending.lowercase()
    // More likely a sentence that begins without its space: "here.It works".
    if (ending.first().isUpperCase() && ending.drop(1) == lower.drop(1) && lower !in WRITTEN_LARGE) return false
    return lower in SITE_ENDINGS || lower in COUNTRIES || lower.startsWith("xn--") || Character.UnicodeScript.of(ending.codePointAt(0)) != Character.UnicodeScript.LATIN
}

/** What sites' names commonly end in, beside the [COUNTRIES]; the last ones in a home's own network, and in examples. */
private val SITE_ENDINGS =
    "com net org edu gov mil info biz app dev page shop store online site website cloud blog news live tech bank social xyz ceo home lan example".split(' ').toHashSet()

/** Those that are also written with a large first letter, as in "Example.Com". */
private val WRITTEN_LARGE = setOf("com", "net", "org")

/** The countries' endings, but for those that files and names in code have as often: "build.sh", "README.md", "user.id". */
private val COUNTRIES = Locale.getISOCountries().mapTo(HashSet()) { it.lowercase() } + setOf("eu", "uk") - "cc id md mk ps py rs sh so".split(' ').toSet()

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
 * to, or has such an address among its words, that real host (in the form the browser will show
 * it, so a look-alike written in other letters comes out as its xn-- name); otherwise null and the
 * link opens as it always did. The same host, or one under the other (example.com shown,
 * www.example.com reached), is the same site. Words with no address in them, and links that aren't
 * to the web, are never asked about. Words that may read otherwise than they are written always are,
 * when one of them has a dot inside.
 */
internal fun linkTextNamesAnotherHost(text: String, url: String): String? {
    if (mayReadOtherwise(text)) return siteOf(url)?.lowercase()?.trimEnd('.')
    val shown = hostNamedBy(text)?.let { sequenceOf(it) } ?: hostsAmong(text)
    var real: String? = null
    for (host in shown) {
        val goes = real ?: siteOf(url)?.lowercase()?.trimEnd('.') ?: return null
        real = goes
        if (!sameSite(host.lowercase().trimEnd('.'), goes)) return goes
    }
    return null
}

private fun sameSite(shown: String, real: String): Boolean {
    if (shown == real) return true
    val ip = ipv4.matches(shown) || ipv4.matches(real) || shown.contains(':') || real.contains(':')
    return !ip && (real.endsWith(".$shown") || shown.endsWith(".$real"))
}

/**
 * A tap on [text] that leads to [url], outside Markdown (an attachment's title, its author):
 * asked about first when the words show another site's address, like a link in a message.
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
