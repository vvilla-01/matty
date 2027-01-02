package ceo.villa.matty.ui.chat

/*
 * How the message parser ([Markdown]) and the message box ([BoxEmoji]) read a line and the pieces in
 * it. Everything here goes over its text once, by hand, so that reading takes time in proportion to the
 * length of the text.
 */

/** The longest text that is read as Markdown: twice Mattermost's 16,383 characters, as an emoji counts as two here. */
internal const val LONGEST_MARKDOWN = 32_766

/**
 * [written] as far as it is read and drawn, with an ellipsis when that is not all of it; never cut inside a character.
 * Without the two marks that turn letters round whatever they are: no language is written with them, and a link's
 * words are judged in the order in which they are written ([linkTextNamesAnotherHost]).
 */
internal fun readable(written: String, longest: Int = LONGEST_MARKDOWN): String {
    val text = if (written.none(::forcesOrder)) written else written.filterNot(::forcesOrder)
    if (text.length <= longest) return text
    val end = if (longest > 0 && text[longest - 1].isHighSurrogate()) longest - 1 else longest
    return text.substring(0, end) + "…"
}

private fun forcesOrder(c: Char) = c == '\u202D' || c == '\u202E'

/**
 * How much of a bare web address is the address: trailing punctuation is almost never part of it, and a
 * closing round bracket only when it has its opening one.
 */
internal fun addressLength(written: CharSequence): Int {
    var end = written.length
    var unopened = written.count { it == ')' } - written.count { it == '(' }
    while (end > 0 && written[end - 1] in ".,;:!?\"')]}") {
        if (written[end - 1] == ')') { if (unopened <= 0) break; unopened-- }
        end--
    }
    return end
}

/**
 * The pieces that end where their own characters do: each is read from the sign it starts with, at a
 * place in the text, and the answer is where it ends, or -1 when none starts there. By hand for one more
 * reason than the rest of this file: Android copies the whole text each time a regular expression is
 * asked about a place in it.
 */
internal object MdPiece {
    private fun isPlain(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
    private fun isEmojiName(c: Char) = isPlain(c) || c == '_' || c == '+' || c == '-'
    private val schemes = arrayOf("https://", "http://", "www.", "mailto:")

    /** "https://…", "www.…", "mailto:…", up to the next space or angle bracket; [addressLength] says how much of it is the address. */
    fun address(text: String, at: Int, to: Int = text.length): Int {
        val scheme = schemes.firstOrNull { at + it.length < to && text.regionMatches(at, it, 0, it.length, ignoreCase = true) } ?: return -1
        val from = at + scheme.length
        var e = from
        while (e < to && !text[e].isWhitespace() && text[e] != '<' && text[e] != '>') e++
        return if (e == from) -1 else e
    }

    /** "@name": letters, digits, ".", "-" and "_", not ending in "." or "-". */
    fun mention(text: String, at: Int, to: Int = text.length): Int {
        if (at + 1 >= to || text[at] != '@' || !isPlain(text[at + 1])) return -1
        var e = at + 2
        while (e < to && (isPlain(text[e]) || text[e] == '.' || text[e] == '_' || text[e] == '-')) e++
        while (text[e - 1] == '.' || text[e - 1] == '-') e--
        return e
    }

    /** "~channel". */
    fun channel(text: String, at: Int, to: Int = text.length): Int {
        fun isName(c: Char) = c in 'a'..'z' || c in '0'..'9'
        if (at + 1 >= to || text[at] != '~' || !isName(text[at + 1])) return -1
        var e = at + 2
        while (e < to && (isName(text[e]) || text[e] == '_' || text[e] == '-')) e++
        return e
    }

    /** ":name:". */
    fun emoji(text: String, at: Int, to: Int = text.length): Int {
        if (at >= to || text[at] != ':') return -1
        var e = at + 1
        while (e < to && isEmojiName(text[e])) e++
        return if (e > at + 1 && e < to && text[e] == ':') e + 1 else -1
    }

    /** The name in each ":name:" of [text]. */
    fun emojiNames(text: String): List<String> {
        val out = ArrayList<String>()
        var at = text.indexOf(':')
        while (at >= 0) {
            val e = emoji(text, at)
            if (e > 0) out += text.substring(at + 1, e - 1)
            at = text.indexOf(':', if (e > 0) e else at + 1)
        }
        return out
    }

    /** "#tag": a letter, then two or more letters, digits, "_", "." and "-", of any alphabet. */
    fun hashtag(text: String, at: Int, to: Int = text.length): Int {
        if (at + 1 >= to || text[at] != '#' || !Character.isLetter(text.codePointAt(at + 1))) return -1
        var e = at + 1 + Character.charCount(text.codePointAt(at + 1))
        var more = 0
        while (e < to) {
            val c = text.codePointAt(e)
            if (!isLetterOrNumber(c) && c != '_'.code && c != '.'.code && c != '-'.code) break
            e += Character.charCount(c)
            more++
        }
        return if (more >= 2) e else -1
    }

    /** A letter or a number of any alphabet, also one of the kinds that are no digit (a Roman number, a half). */
    fun isLetterOrNumber(c: Int): Boolean = Character.isLetterOrDigit(c) ||
        Character.getType(c).toByte().let { it == Character.LETTER_NUMBER || it == Character.OTHER_NUMBER }

    /** Where each word of [line] stands, a word being what is between spaces. */
    fun words(line: String): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < line.length) {
            if (line[i].isWhitespace()) { i++; continue }
            val from = i
            while (i < line.length && !line[i].isWhitespace()) i++
            out += from until i
        }
        return out
    }
}

/** What one line of a message is. */
internal object MdLine {
    class Fence(val marker: String, val lang: String)
    class Heading(val level: Int, val text: String)
    /** A list item's marker: its [number] when the list counts, and the [text] after it. */
    class Item(val number: String?, val text: String)

    /** Where the first character that isn't a space stands, when it is at most three in; else -1. */
    private fun start(line: String): Int {
        var i = 0
        while (i < line.length && line[i].isWhitespace()) { if (++i > 3) return -1 }
        return if (i < line.length) i else -1
    }

    /** "```kotlin", "~~~": the fence that opens or closes a block of code. */
    fun fence(line: String): Fence? {
        val s = start(line)
        if (s < 0) return null
        val marker = if (line.startsWith("```", s)) "```" else if (line.startsWith("~~~", s)) "~~~" else return null
        val lang = line.substring(s + 3).trim()
        return if (lang.codePoints().allMatch { Character.isLetterOrDigit(it) || (it < 128 && it.toChar() in "_+#.-") }) Fence(marker, lang) else null
    }

    /** "## Words ##": the #s after the words go. */
    fun heading(line: String): Heading? {
        val s = start(line)
        if (s < 0 || line[s] != '#') return null
        var from = s
        while (from < line.length && line[from] == '#') from++
        val level = from - s
        if (level > 6 || from >= line.length || !line[from].isWhitespace()) return null
        while (from < line.length && line[from].isWhitespace()) from++
        var to = line.length
        while (to > from && line[to - 1].isWhitespace()) to--
        while (to > from && line[to - 1] == '#') to--
        while (to > from && line[to - 1].isWhitespace()) to--
        return Heading(level, line.substring(from, to))
    }

    /** "---", "* * *": three or more of one of them, and nothing else. */
    fun isRule(line: String): Boolean {
        val s = start(line)
        if (s < 0 || line[s] !in "-*_") return false
        var marks = 0
        for (i in s until line.length) if (line[i] == line[s]) marks++ else if (!line[i].isWhitespace()) return false
        return marks >= 3
    }

    /** "- words", "* words", "+ words". */
    fun bullet(line: String): Item? {
        val s = line.indexOfFirst { !it.isWhitespace() }
        if (s < 0 || line[s] !in "-*+" || s + 1 >= line.length || !line[s + 1].isWhitespace()) return null
        return Item(null, line.substring(s + 1).trimStart())
    }

    /** "1. words", "1) words", with at most nine digits. */
    fun ordered(line: String): Item? {
        val s = line.indexOfFirst { !it.isWhitespace() }
        if (s < 0) return null
        var e = s
        while (e < line.length && e - s < 10 && line[e].isDigit()) e++
        if (e == s || e - s > 9 || e + 1 >= line.length || line[e] !in ".)" || !line[e + 1].isWhitespace()) return null
        return Item(line.substring(s, e), line.substring(e + 1).trimStart())
    }

    /** "[x] words" in a list: whether it is ticked, and its words. */
    fun task(text: String): Pair<Boolean, String>? {
        if (text.length < 4 || text[0] != '[' || text[1] !in " xX" || text[2] != ']' || !text[3].isWhitespace()) return null
        return (text[1] != ' ') to text.substring(3).trimStart()
    }

    /** "|---|:-:|", the line under a table's header. Between bars one dash is enough, as Mattermost takes it; without any it takes two. */
    fun isTableSeparator(line: String): Boolean {
        val least = if ('|' in line) 1 else 2
        var from = 0
        var to = line.length
        while (from < to && line[from].isWhitespace()) from++
        while (to > from && line[to - 1].isWhitespace()) to--
        if (from < to && line[from] == '|') from++
        if (from < to && line[to - 1] == '|') to--
        var i = from
        while (true) {
            while (i < to && line[i].isWhitespace()) i++
            if (i < to && line[i] == ':') i++
            var dashes = 0
            while (i < to && line[i] == '-') { dashes++; i++ }
            if (dashes < least) return false
            if (i < to && line[i] == ':') i++
            while (i < to && line[i].isWhitespace()) i++
            if (i >= to) return true
            if (line[i] != '|') return false
            i++
        }
    }
}

/**
 * Where the pieces of [src] between [from] and [to] end that only end at a sign further on: code,
 * emphasis and a link's words. Each kind is worked out once, when it is first asked about, so a text of
 * nothing but opening signs is as quick to read as any other.
 */
internal class MdMarks(private val src: String, private val from: Int = 0, private val to: Int = src.length) {
    /** For each "[", where the "]" that closes it is, on the same line; -1 for none. */
    private val brackets: IntArray by lazy(LazyThreadSafetyMode.NONE) {
        val ends = IntArray(to - from) { -1 }
        val open = IntArray(to - from)
        var depth = 0
        for (i in from until to) when (src[i]) {
            '[' -> open[depth++] = i
            ']' -> if (depth > 0) ends[open[--depth] - from] = i
            '\n' -> depth = 0
        }
        ends
    }

    /** For each "(", where the ")" that closes it is, on the same line; -1 for none. */
    private val rounds: IntArray by lazy(LazyThreadSafetyMode.NONE) {
        val ends = IntArray(to - from) { -1 }
        val open = IntArray(to - from)
        var depth = 0
        for (i in from until to) when (src[i]) {
            '(' -> open[depth++] = i
            ')' -> if (depth > 0) ends[open[--depth] - from] = i
            '\n' -> depth = 0
        }
        ends
    }

    /** For each place, where the first space or line break from it on is; [to] for none. */
    private val gaps: IntArray by lazy(LazyThreadSafetyMode.NONE) {
        val at = IntArray(to - from)
        var next = to
        for (i in to - 1 downTo from) { if (src[i].isWhitespace()) next = i; at[i - from] = next }
        at
    }

    private val lastRound by lazy(LazyThreadSafetyMode.NONE) { (to - 1 downTo from).firstOrNull { src[it] == ')' } ?: -1 }
    private val lastAngle by lazy(LazyThreadSafetyMode.NONE) { (to - 1 downTo from).firstOrNull { src[it] == '>' } ?: -1 }

    /** Where the web address in angle brackets that starts at [at] has its ">", or -1. */
    fun angled(at: Int): Int = if (src[at] != '<' || lastAngle < at || MdPiece.address(src, at + 1, to) < 0) -1 else src.indexOf('>', at)

    /** [size]: how large a picture is to be drawn, where its address says so ("cat.gif =200x100"). */
    class Link(val textEnd: Int, val url: String, val end: Int, val size: MdSize? = null)

    /** The Markdown link `[words](address)` that starts at [at], or null. */
    fun link(at: Int): Link? {
        if (at !in from until to || src[at] != '[') return null
        val j = brackets[at - from]
        if (j < 0 || j + 1 >= to || src[j + 1] != '(' || lastRound < j + 2) return null
        // An address may have round brackets of its own ("/Cat_(1).gif"), and the title after it any at all.
        val paired = rounds[j + 1 - from]
        val gap = gaps[j + 1 - from]
        val close = if (paired in 0 until gap) paired else titleEnd(gap) ?: src.indexOf(')', j + 2)
        var url = src.substring(j + 2, close).trim()
        val sp = url.indexOf(' ')
        val size = if (sp > 0) sizeSaid(url, sp + 1) else null
        if (sp > 0) url = url.substring(0, sp)
        url = url.removePrefix("<").removeSuffix(">")
        return if (url.isEmpty()) null else Link(j, url, close + 1, size)
    }

    /** The size at [at] in [s], as Mattermost writes one: "=200x100", "=200", "=200x" or "=x100", of four digits at most; null when none is. */
    private fun sizeSaid(s: String, at: Int): MdSize? {
        if (at >= s.length || s[at] != '=') return null
        var i = at + 1
        fun number(): Int {
            val start = i
            while (i < s.length && s[i] in '0'..'9') i++
            return if (i - start in 1..4) s.substring(start, i).toInt() else 0
        }
        val width = number()
        val height = if (i < s.length && s[i] == 'x') { i++; number() } else 0
        return if (i < s.length && s[i] != ' ' || width == 0 && height == 0) null else MdSize(width, height)
    }

    /** Where the link ends whose title, `"words"`, stands after the space at [gap]; null when none does. */
    private fun titleEnd(gap: Int): Int? {
        if (gap + 1 >= to || src[gap + 1] != '"') return null
        val quote = src.indexOf('"', gap + 2)
        return if (quote in 0 until to - 1 && src[quote + 1] == ')') quote + 1 else null
    }

    /** The runs of "`": where each starts, how long it is, and the longest from it on. */
    private class Runs(val starts: IntArray, val lengths: IntArray, val longest: IntArray)
    private val runs: Runs by lazy(LazyThreadSafetyMode.NONE) {
        val starts = ArrayList<Int>()
        val lengths = ArrayList<Int>()
        var i = from
        while (i < to) {
            if (src[i] != '`') { i++; continue }
            var e = i
            while (e < to && src[e] == '`') e++
            starts += i; lengths += e - i
            i = e
        }
        val longest = IntArray(starts.size + 1)
        for (k in starts.indices.reversed()) longest[k] = maxOf(longest[k + 1], lengths[k])
        Runs(starts.toIntArray(), lengths.toIntArray(), longest)
    }
    private var run = 0

    /**
     * The code that the "`"s at [at] open: how many of them it takes, and where the same number closes
     * it. Of more than any later run has, only the last ones open it, and the ones before are
     * [Code.spare], words like any other. Asked about from the start of the text to its end.
     */
    class Code(val spare: Int, val ticks: Int, val close: Int)
    fun code(at: Int): Code {
        val r = runs
        while (run < r.starts.size && r.starts[run] + r.lengths[run] <= at) run++
        val here = r.starts[run] + r.lengths[run] - at
        val ticks = minOf(here, r.longest[run + 1])
        if (ticks == 0) return Code(here, 0, -1)
        var k = run + 1
        while (r.lengths[k] < ticks) k++
        return Code(here - ticks, ticks, r.starts[k])
    }

    /** What [emphasisEnd] found last for each marker: looked for from the first, found at the second. */
    private val found = HashMap<String, IntArray>()

    /** Where [marker] ("*", "__" ...) closes what it opened just before [start]: -1 for nowhere, [start] when it is closed at once. */
    fun emphasisEnd(marker: String, start: Int): Int {
        found[marker]?.let { (asked, end) -> if (start >= asked && (end < 0 || start <= end)) return end }
        val end = findClose(marker, start)
        found[marker] = intArrayOf(start, end)
        return end
    }

    private fun findClose(marker: String, start: Int): Int {
        var j = start
        while (true) {
            val k = src.indexOf(marker, j)
            if (k < 0) return -1
            if (k > 0 && src[k - 1] == '\\') { j = k + 1; continue }
            if (k > start && src[k - 1].isWhitespace()) { j = k + 1; continue }
            // A line under a word's middle ("v1_gifs", in an address say) closes nothing.
            if (marker[0] == '_' && k + marker.length < src.length && src[k + marker.length].isLetterOrDigit()) { j = k + 1; continue }
            // For single markers don't match the first half of a double.
            if (marker.length == 1 && k + 1 < src.length && src[k + 1] == marker[0]) { j = k + 2; continue }
            return k
        }
    }
}
