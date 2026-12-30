package ceo.villa.matty.ui.chat

import androidx.compose.runtime.Immutable
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.emoji.EmojiStore

/*
 * Which message a reply quotes. Mattermost does not record it: its Quote button and Matty's on every
 * platform write the text into the message box with "> " before each line, and the person answers below
 * it. So the words are looked for in the reply's thread. As everything that reads a message, by hand and
 * once over (see MarkdownScan.kt). Matty Plasma goes by the same rules (matty/quotes.py).
 */

/** One way to read a reply's first quote: the [words] quoted, and those [below] it, null when other words come first. */
data class QuoteRead(val words: String, val below: String?)

/**
 * What stands above a reply that quotes: the [words], the [post] they are from, null when it is not
 * found, and whether its writer can be named ([certain]): not when somebody else in the thread wrote
 * the same, nor when the words are not quite the post's own. [below]: the reply without
 * its quote, null when the whole of it is to be drawn. [whole]: all of the thread was looked at.
 */
@Immutable
data class QuotedIn(val post: Post?, val certain: Boolean = false, val words: String = "", val below: String? = null, val whole: Boolean = true)

/** What [line] quotes: the words after its "> ", or null when it is no line of a quote. */
private fun quotedOf(line: String): String? {
    var i = 0
    while (i < line.length && line[i] == ' ') if (++i > 3) return null
    if (i >= line.length || line[i] != '>') return null
    return line.substring(if (i + 1 < line.length && line[i + 1] == ' ') i + 2 else i + 1)
}

/** The lines of [message], each with what it quotes, or null. A ">" in a block of code quotes nothing. */
private fun linesOf(message: String): List<Pair<String, String?>> {
    var fence: String? = null
    return message.replace("\r\n", "\n").replace('\r', '\n').split('\n').map { line ->
        val open = fence
        val mark = MdLine.fence(line)
        when {
            open != null -> { if (mark != null && mark.marker == open && mark.lang.isEmpty()) fence = null; line to null }
            mark != null -> { fence = mark.marker; line to null }
            else -> line to quotedOf(line)
        }
    }
}

/** The own words of [message], and those it quotes. */
internal fun ownAndQuoted(message: String): Pair<String, String> {
    if ('>' !in message) return message to ""
    val lines = linesOf(message)
    return lines.filter { it.second == null }.joinToString("\n") { it.first } to lines.mapNotNull { it.second }.joinToString("\n")
}

/** The words of [message] without what it quotes itself, or that when it has no others. */
internal fun shownOf(message: String): String = ownAndQuoted(message).let { (own, quoted) -> own.ifBlank { quoted } }

/** A letter, a digit or an emoji: what a quote has and a face made of signs (">:(") has not. */
private fun tells(text: String): Boolean = text.codePoints().anyMatch { MdPiece.isLetterOrNumber(it) || it >= 0x2190 }

/**
 * The ways to read the first quote of [message]; none when it quotes nothing. For Markdown the lines
 * right below a quote belong to it, and people paste several lines behind one ">". But Matty Plasma
 * before 0.45 put the answer there. So both, the longer quote first. A block of code ends the quote,
 * and so does a line that has no words to look for.
 */
fun readQuote(message: String): List<QuoteRead> {
    if ('>' !in message) return emptyList()
    val lines = linesOf(message)
    val start = lines.indexOfFirst { it.second != null }
    if (start < 0) return emptyList()
    var end = start
    while (end < lines.size && lines[end].second != null) end++
    val quote = lines.subList(start, end).map { it.second!! }
    // "> ???" with an answer below a blank line is no face.
    val answered = lines.getOrNull(end)?.first?.isBlank() == true && lines.subList(end, lines.size).any { it.first.isNotBlank() }
    if (!tells(quote.joinToString("")) && !(answered && lines[start].first.trimStart().startsWith("> ") && quote.any { it.isNotBlank() })) return emptyList()
    val led = lines.subList(0, start).any { it.first.isNotBlank() }
    var more = end
    while (more < lines.size && lines[more].second == null && MdLine.fence(lines[more].first) == null && quoteKey(lines[more].first).isNotBlank()) more++
    return listOf(more, end).distinct().map { stop ->
        QuoteRead(
            (quote + lines.subList(end, stop).map { it.first }).joinToString("\n").trim('\n'),
            if (led) null else lines.subList(stop, lines.size).joinToString("\n") { it.first }.trim('\n'),
        )
    }
}

/** Written between words, or around them, and left out: "Quote selection" writes its own Markdown, `_so_` for `*so*`. */
private fun isMark(c: Int): Boolean =
    c < 128 && c.toChar() in "_*~`\\|[]" || c == 0x200D || c == 0xFE0F || Character.isWhitespace(c) || Character.isSpaceChar(c)

/** Of a script with spaces between its words. Of the others each character counts for itself. */
private fun isSpaced(c: Int): Boolean = (c < 0x900 || c in 0x1E00..0x1FFF) && MdPiece.isLetterOrNumber(c)

/** Where the words of [line] start, behind the marks of a quote, a list or a heading; its end when it is a rule or the line under a table's header. */
private fun wordsFrom(line: String): Int {
    var i = 0
    while (i < line.length && (line[i] == ' ' || line[i] == '\t' || line[i] == '>')) i++
    if (i >= line.length) return line.length
    if ((i until line.length).all { line[it] in "-+*|:=_ \t" }) return line.length
    if (line.startsWith("```", i) && line.lastIndexOf('`') == i + 2) return line.length
    if (line[i] in "-+*" && i + 1 < line.length && line[i + 1].isWhitespace()) return i + 2
    var words = i
    while (words < line.length && line[words] == '#') words++
    return if (words - i in 1..6 && words < line.length && line[words].isWhitespace()) words else i
}

/** The end of the address in `<https://…>` or `<ana@example.org>` when [line] has one at [at], or -1: Mattermost shows it without its "<" and ">", so they are no signs. */
private fun addressEnd(line: String, at: Int): Int {
    var e = at + 1
    while (e < line.length && line[e] != '>') if (line[e] in " \t<") return -1 else e++
    if (e >= line.length) return -1
    // Something has to stand before what tells an address, and behind it.
    if ((at + 2 until e - 1).any { line[it] == '@' || line[it] == ':' && line[it + 1] == '/' && it + 2 < e }) return e
    if (!line.startsWith("www", at + 1)) return -1
    var dot = at + 4
    while (dot < at + 7 && line[dot] in '0'..'9') dot++
    return if (line[dot] == '.' && dot + 1 < e) e else -1
}

/** A key ([signedKey]) without the signs that tell "x > 5" from "x < 5". */
private fun withoutSigns(key: String): String = if ('<' in key || '>' in key) key.replace("< ", "").replace("> ", "") else key

/** What two ways to write the same words have in common, with a space around each word. */
internal fun quoteKey(text: String, emoji: (String) -> String? = EmojiStore::unicode): String = withoutSigns(signedKey(text, emoji))

/** [quoteKey] with every < and > as a word of its own, but for the marks of quotes. */
internal fun signedKey(text: String, emoji: (String) -> String? = EmojiStore::unicode): String = buildString(text.length + 2) {
    append(' ')
    val shown = StringBuilder()
    for (line in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
        shown.setLength(0)
        var i = wordsFrom(line)
        var from = i
        // Where the "[" of a link lands in what is shown; -1: nowhere, or before a picture's words, whose address counts.
        var link = -1
        var address = -1
        while (i < line.length) {
            val named = if (line[i] == ':') MdPiece.emoji(line, i) else -1
            val unicode = if (named > 0) emoji(line.substring(i + 1, named - 1)) else null
            when {
                unicode != null -> { shown.append(line, from, i).append(unicode); i = named; from = i; continue }
                line[i] == '<' -> { address = addressEnd(line, i); if (address > 0) { shown.append(line, from, i); from = i + 1 } }
                i == address -> { shown.append(line, from, i); from = i + 1 }
                line[i] == '[' -> link = if (i > 0 && line[i - 1] == '!') -1 else shown.length + i - from
                line[i] == ']' -> {
                    var e = i + 2
                    if (link >= 0 && i + 1 < line.length && line[i + 1] == '(') {
                        while (e < line.length && line[e] != ')' && line[e] != '(' && !line[e].isWhitespace()) e++
                        if (e < line.length && line[e] == ')') { shown.append(line, from, i).deleteCharAt(link); i = e + 1; from = i; link = -1; continue }
                    }
                    link = -1
                }
            }
            i++
        }
        shown.append(line, from, line.length)
        i = 0
        while (i < shown.length) {
            val c = Character.codePointAt(shown, i)
            val start = i
            i += Character.charCount(c)
            if (isMark(c)) continue
            if (isSpaced(c)) while (i < shown.length) { val next = Character.codePointAt(shown, i); if (!isSpaced(next)) break; i += Character.charCount(next) }
            append(shown, start, i).append(' ')
        }
    }
}

/** Looks for [wanted] in other texts, going over each once: also where the two are long and nearly alike all the way. */
private class Finder(private val wanted: String) {
    /** For each character, where in [wanted] to go on when the next one is another. */
    private val back = IntArray(wanted.length)

    init {
        var k = 0
        for (i in 1 until wanted.length) {
            while (k > 0 && wanted[i] != wanted[k]) k = back[k - 1]
            if (wanted[i] == wanted[k]) k++
            back[i] = k
        }
    }

    /** [joined]: as if [text] had no spaces. */
    fun isIn(text: String, joined: Boolean = false): Boolean {
        if (wanted.isEmpty()) return true
        if (wanted.length > text.length) return false
        var k = 0
        for (c in text) {
            if (joined && c == ' ') continue
            while (k > 0 && c != wanted[k]) k = back[k - 1]
            if (c == wanted[k] && ++k == wanted.length) return true
        }
        return false
    }
}

/** Fewer letters than this turn up inside other words; from this many on a part may start or end in the middle of one, as people select it. */
private const val PART_OF_WORDS = 12

/** How many characters of the messages before a reply are searched for a part of one, from the newest back: a thread can be full of long ones. */
private const val SEARCHED = 200_000

/** Of a thread that has all of its messages there: nothing was missed since. */
const val UP_TO_NOW = Long.MAX_VALUE

/** The threads that a conversation's posts are in, to look quotes up in. What is found is kept until something before the reply changes. */
class Quotes {
    /** The keys of a message, of its own words alone and of what it quotes. */
    private class Words(val whole: String, val own: String, val quoted: String)

    /** A message as written and with its own words alone, and its keys with and without < and >. */
    private class Keys(val text: String, val ownText: String, val signed: Words) {
        val plain = if ('<' in signed.whole || '>' in signed.whole) Words(withoutSigns(signed.whole), withoutSigns(signed.own), withoutSigns(signed.quoted)) else signed
    }
    private data class Said(val at: Long, val id: String, val writer: String, val message: String)
    private class Line(val said: Said, val keys: Keys)
    private class Found(val at: Long, val postId: String? = null, val certain: Boolean = false, val read: QuoteRead? = null, val quotes: Boolean = true)

    /** The messages of a thread, oldest first, and [found], what its replies quote. */
    private class Thread(val said: List<Said>, val keys: Map<String, Keys>, val found: HashMap<Pair<String, String>, Found>) {
        // Somebody who only quoted wrote none of it.
        val lines = said.map { Line(it, keys.getValue(it.message)) }.filter { it.keys.ownText.isNotEmpty() }
        val byText = HashMap<String, ArrayList<Line>>()
        val byKey = HashMap<String, ArrayList<Line>>()
        val byPlain = HashMap<String, ArrayList<Line>>()

        init {
            for (line in lines) {
                for (text in setOf(line.keys.text, line.keys.ownText)) byText.getOrPut(text) { ArrayList() } += line
                // Only signs besides the quote: its words are the quote's.
                fun add(words: Words, to: HashMap<String, ArrayList<Line>>) {
                    for (key in setOf(words.own, if (line.keys.plain.own.isBlank()) "" else words.whole)) to.getOrPut(key) { ArrayList() } += line
                }
                add(line.keys.signed, byKey)
                add(line.keys.plain, byPlain)
            }
        }
    }

    private val threads = HashMap<String, Thread>()
    private var posts: Map<String, List<Post>> = emptyMap()
    private var whole: Map<String, Long> = emptyMap()
    private var checked = HashSet<String>()

    /** Takes [all] posts as they are now, of which it looks at the threads of [roots] only. [whole]: up to when each has all of its posts there. */
    fun read(all: Collection<Post>, roots: Set<String>, whole: Map<String, Long>) {
        checked = HashSet()
        this.whole = whole
        posts = if (roots.isEmpty()) emptyMap()
            else all.filter { it.deleteAt == 0L && it.rootId.ifEmpty { it.id } in roots }.groupBy { it.rootId.ifEmpty { it.id } }
    }

    private fun thread(rootId: String): Thread {
        val held = threads[rootId]
        if (held != null && !checked.add(rootId)) return held
        checked += rootId
        // A webhook's posts can stand under several names.
        val said = posts[rootId].orEmpty().map { Said(it.createAt, it.id, it.userId + " " + it.overrideUsername(true).orEmpty(), it.message) }
            .sortedWith(compareBy({ it.at }, { it.id }))
        if (held != null && held.said == said) return held
        val found = HashMap<Pair<String, String>, Found>()
        if (held != null) {
            val (was, now) = held.said.toSet() to said.toSet()
            val changed = ((was - now) + (now - was)).minOfOrNull { it.at } ?: Long.MAX_VALUE
            held.found.filterTo(found) { it.value.at <= changed }
        }
        return Thread(said, said.mapTo(HashSet()) { it.message }.associateWith { held?.keys?.get(it) ?: keysOf(it) }, found).also { threads[rootId] = it }
    }

    private fun keysOf(message: String): Keys {
        val text = message.replace("\r\n", "\n").replace('\r', '\n')
        val (own, quoted) = ownAndQuoted(text)
        val whole = signedKey(text)
        return Keys(text.trim(), own.trim(), if (quoted.isBlank()) Words(whole, whole, "") else Words(whole, signedKey(own), signedKey(quoted)))
    }

    /** What [reply] quotes; null when it quotes nothing. */
    fun of(reply: Post): QuotedIn? {
        if (reply.rootId.isEmpty() || '>' !in reply.message) return null
        val thread = thread(reply.rootId)
        val found = thread.found.getOrPut(reply.id to reply.message) { find(reply, thread) }
        if (!found.quotes) return null
        val whole = reply.createAt <= (whole[reply.rootId] ?: 0L)
        val post = found.postId?.let { id -> posts[reply.rootId]?.firstOrNull { it.id == id } }
        if (post == null || found.read == null) return QuotedIn(null, whole = whole)
        // Somebody in the part that isn't here may have written the same.
        return QuotedIn(post, found.certain && whole, found.read.words, found.read.below, whole)
    }

    private fun find(reply: Post, thread: Thread): Found {
        val reads = readQuote(reply.message)
        if (reads.isEmpty()) return Found(reply.createAt, quotes = false)
        for (read in reads) {
            val key = signedKey(read.words)
            fun before(lines: List<Line>?) = lines.orEmpty().filter { it.said.at < reply.createAt }
            // For "*so*" and "_so_" it can be either.
            fun found(from: List<Line>, alike: List<Line> = from, certain: Boolean = true) =
                Found(reply.createAt, from.last().said.id, certain && alike.distinctBy { it.said.writer }.size == 1 && wrote(from.last().keys, read.words, key), read)
            val plain = withoutSigns(key)
            val exact = before(thread.byText[read.words.trim()])
            val same = if (plain.isBlank()) emptyList() else before(thread.byKey[key])
            if (exact.isNotEmpty()) return found(exact, exact + same)
            if (same.isNotEmpty()) return found(same)
            if (plain.isBlank()) continue
            // A "?" stands in many messages.
            val part = if (tells(read.words)) Part(plain, reply.createAt, thread.lines) else null
            part?.of(key) { it.signed }?.let { return found(it, certain = part.searched) }
            // Whoever wrote "x > 5" is not named for "x < 5".
            before(thread.byPlain[plain]).ifEmpty { part?.of(plain) { it.plain } }?.let { return found(it, certain = false) }
        }
        return Found(reply.createAt)
    }

    /**
     * Whether what stands above the reply, of a quote with the [words] and their [key], are the message's own words. They need not be: a quote
     * can run into what the message quotes itself, and letters are also looked for without their spaces, of which one more or
     * less can turn the sense around. The first and the last word can be the rest of a longer one.
     */
    private fun wrote(message: Keys, words: String, key: String): Boolean {
        val shown = shownOf(words)
        return Finder((if (shown == words) key else signedKey(shown)).trim(' ')).isIn(message.signed.own)
    }

    /** Looks for the messages of [lines] before the time [at] that a part with the words of [plain] was selected from. */
    private class Part(plain: String, at: Long, lines: List<Line>) {
        private val letters = plain.replace(" ", "")
        /** Those with these letters in a row. */
        private val near = ArrayDeque<Line>()
        /** Whether all of them were searched. */
        val searched: Boolean

        init {
            val part = Finder(letters)
            var left = SEARCHED
            for (line in lines.asReversed()) {
                if (line.said.at >= at) continue
                if (left <= 0) break
                left -= line.keys.signed.own.length + line.keys.signed.quoted.length
                val words = line.keys.plain
                if (part.isIn(words.own, joined = true) || words.quoted.isNotEmpty() && part.isIn(words.whole, joined = true)) near.addFirst(line)
            }
            searched = left > 0
        }

        fun of(key: String, words: (Keys) -> Words): List<Line>? {
            val part = Finder(key)
            val ways = buildList<(Words) -> Boolean> {
                add { part.isIn(it.own) }
                // Whoever quoted that part before did not write it.
                add { it.quoted.isNotEmpty() && part.isIn(it.whole) && !part.isIn(it.quoted) }
                if (letters.length >= PART_OF_WORDS && !letters.first().isDigit() && !letters.last().isDigit()) {
                    val joined = Finder(key.replace(" ", ""))
                    add { joined.isIn(it.own, joined = true) }
                }
            }
            return ways.firstNotNullOfOrNull { fits -> near.filter { fits(words(it.keys)) }.ifEmpty { null } }
        }
    }
}

/** The post as it is drawn below its quote: only its own words, [below], without the pictures and cards of what stands in the quote alone. */
fun Post.belowQuote(below: String?): Post = if (below == null) this else copy(
    message = below,
    metadata = metadata.copy(embeds = metadata.embeds?.filterNot { it.url.isNotEmpty() && it.url in message && it.url !in below }),
)
