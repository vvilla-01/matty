package ceo.villa.matty.ui.chat

/*
 * A small Mattermost-flavoured Markdown parser. It produces a block tree; inline text is kept
 * as a list of spans the renderer turns into an AnnotatedString. Covers what people actually
 * type in chat: emphasis, code, links, autolinks, @mentions, ~channels, :emoji:, #hashtags,
 * headings, quotes, lists, tables, rules, fenced and indented code, and images (GIFs) as their own blocks,
 * also those that stand among words.
 */

sealed interface MdBlock {
    data class Paragraph(val inlines: List<MdInline>) : MdBlock
    data class Heading(val level: Int, val inlines: List<MdInline>) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<MdBlock>>, val tasks: List<Boolean?>) : MdBlock
    data class Table(val header: List<List<MdInline>>, val rows: List<List<List<MdInline>>>, val align: List<Char>) : MdBlock
    /** [link]: where a tap on it leads, when it stands in a link; [size]: how large its writer wants it drawn. */
    data class Image(val alt: String, val url: String, val link: String? = null, val size: MdSize? = null) : MdBlock
    data object Rule : MdBlock
}

/** How large a picture is to be drawn, in points; 0 for a side that isn't said. */
data class MdSize(val width: Int, val height: Int)

sealed interface MdInline {
    data class Text(val text: String) : MdInline
    data class Bold(val children: List<MdInline>) : MdInline
    data class Italic(val children: List<MdInline>) : MdInline
    data class Strike(val children: List<MdInline>) : MdInline
    data class Code(val code: String) : MdInline
    /**
     * [picture]: written as a picture that stands on its own wherever blocks can be; anywhere else its words link to it.
     * [shows]: the picture's own address, when it stands in a link that leads elsewhere; [size] as in [MdBlock.Image].
     */
    data class Link(val url: String, val children: List<MdInline>, val picture: Boolean = false, val shows: String? = null, val size: MdSize? = null) : MdInline
    data class Mention(val name: String) : MdInline
    data class ChannelLink(val name: String) : MdInline
    data class Emoji(val name: String) : MdInline
    data class Hashtag(val tag: String) : MdInline
    data object LineBreak : MdInline
}

object Markdown {
    private val imageOnly = Regex("^\\s*!\\[([^\\]]*)]\\((\\S+?)(?:\\s+\"[^\"]*\")?\\)\\s*$")

    /** Leading whitespace in columns, a tab reaching the next multiple of four (as CommonMark counts it). */
    private fun indentOf(l: String): Int {
        var c = 0
        for (ch in l) { if (ch == ' ') c++ else if (ch == '\t') c += 4 - c % 4 else break }
        return c
    }

    /** Takes [cols] columns of indent off [l]; a tab only partly taken leaves the rest of it as spaces. */
    private fun dropIndent(l: String, cols: Int): String {
        var c = 0
        var k = 0
        while (k < l.length && c < cols) { val ch = l[k]; if (ch == ' ') c++ else if (ch == '\t') c += 4 - c % 4 else break; k++ }
        return " ".repeat((c - cols).coerceAtLeast(0)) + l.substring(k)
    }

    private fun indentedCode(line: String) = line.isNotBlank() && indentOf(line) >= 4
    private fun unindent(line: String) = dropIndent(line, 4)

    /** How deep quotes and lists go into one another; what is deeper is a paragraph of the deepest one. */
    internal const val DEEPEST_BLOCKS = 10

    /** How deep bold, links and the like go into one another; what is deeper is plain text. */
    internal const val DEEPEST_INLINES = 16

    /** How many blocks, list items and table cells of one message are drawn as such. */
    internal const val MOST_BLOCKS = 1_500

    /** How many columns a table is drawn with; what a wider row holds beyond them stays in its last cell. */
    internal const val MOST_COLUMNS = 30

    /** What a picture takes of that beside its own place: each is asked for and held, so one message has 150 of them. */
    private const val PICTURE_ROOM = 9

    /** How many links, mentions, emoji and words in a style of their own one message is drawn with. */
    internal const val MOST_INLINES = 1_000

    /**
     * What may still be drawn. Somebody else wrote the message, and every piece of it is laid out on
     * the phone of everybody who opens the conversation: past these numbers, far beyond any message
     * written to be read, the rest is plain text.
     */
    private class Room(val apart: (url: String) -> Boolean, var blocks: Int = MOST_BLOCKS, var inlines: Int = MOST_INLINES)

    /**
     * The blocks of [text]. A picture with words beside it on its line is a block of its own, between the
     * words before it and those after it, when [apart] says so of its address; else its words link to it.
     */
    fun parse(text: String, apart: (url: String) -> Boolean = { false }): List<MdBlock> =
        parseBlocks(readable(text).replace("\r\n", "\n").split('\n'), 0, Room(apart))

    /** Which part of all that may be drawn of one message [text] takes, from 0 to 1; [apart] as in [parse]. */
    internal fun shareOf(text: String, apart: (url: String) -> Boolean = { true }): Float {
        val room = Room(apart)
        parseBlocks(readable(text).replace("\r\n", "\n").split('\n'), 0, room)
        return maxOf(1 - room.blocks / MOST_BLOCKS.toFloat(), 1 - room.inlines / MOST_INLINES.toFloat()).coerceIn(0f, 1f)
    }

    private fun parseBlocks(lines: List<String>, depth: Int, room: Room): List<MdBlock> {
        if (depth >= DEEPEST_BLOCKS) return listOf(MdBlock.Paragraph(parseInlines(lines.joinToString("\n"), 0, room)))
        val out = ArrayList<MdBlock>()
        var i = 0
        val para = ArrayList<String>()
        fun put(b: MdBlock) { out += b; room.blocks-- }
        fun putPicture(picture: MdBlock.Image) { put(picture); room.blocks -= PICTURE_ROOM }
        // A paragraph's or a heading's words, and the pictures among them, in the order they are written.
        fun putWords(written: List<MdInline>, block: (List<MdInline>) -> MdBlock) {
            val lifted = liftPictures(written, room)
            if (lifted.none(::isPicture)) { put(block(written)); return }
            var from = 0
            for ((at, el) in lifted.withIndex()) {
                if (!isPicture(el)) continue
                if (room.blocks <= 0) break
                trimmed(lifted.subList(from, at))?.let { put(block(it)) }
                val alt = shownText((el as MdInline.Link).children)
                putPicture(MdBlock.Image(alt, el.shows ?: el.url, link = if (el.shows == null) null else el.url, size = el.size))
                from = at + 1
            }
            trimmed(lifted.subList(from, lifted.size))?.let { put(block(it)) }
        }
        fun flush() {
            if (para.isEmpty()) return
            // Pull standalone images out of the paragraph so they render as media.
            val textLines = ArrayList<String>()
            for ((at, l) in para.withIndex()) {
                // "![a](b)![c](d)" or "![a](b):)" is not one picture with an odd address.
                val m = if (room.blocks > 0) imageOnly.matchEntire(l)?.takeIf { MdMarks(l).link(l.indexOf('['))?.end == l.trimEnd().length } else null
                if (m != null && textLines.isNotEmpty()) { putWords(parseInlines(textLines.joinToString("\n"), 0, room), MdBlock::Paragraph); textLines.clear() }
                if (room.blocks <= 0) { textLines += para.subList(at, para.size); break }
                if (m != null) putPicture(MdBlock.Image(m.groupValues[1], m.groupValues[2])) else textLines += l
            }
            if (textLines.isNotEmpty()) putWords(parseInlines(textLines.joinToString("\n"), 0, room), MdBlock::Paragraph)
            para.clear()
        }
        while (i < lines.size) {
            if (room.blocks <= 0) {
                flush()
                out += MdBlock.Paragraph(listOf(MdInline.Text(lines.subList(i, lines.size).joinToString("\n"))))
                return out
            }
            val line = lines[i]
            val f = MdLine.fence(line)
            if (f != null) {
                flush()
                val marker = f.marker
                val lang = f.lang
                // An indented fence (in a list item, say) takes that much indent off its lines too.
                val indent = line.length - line.trimStart().length
                val body = ArrayList<String>()
                i++
                while (i < lines.size && !lines[i].trimStart().startsWith(marker)) {
                    val l = lines[i]
                    body += l.drop(minOf(indent, l.length - l.trimStart(' ').length))
                    i++
                }
                i++ // closing fence (or end)
                put(MdBlock.Code(lang, body.joinToString("\n")))
                continue
            }
            if (line.isBlank()) { flush(); i++; continue }
            // An indented code block (four spaces or a tab), as /code posts it. It can't break into
            // a paragraph: there, an indented line just carries on the text.
            if (para.isEmpty() && indentedCode(line)) {
                val body = ArrayList<String>()
                while (i < lines.size && (indentedCode(lines[i]) || lines[i].isBlank())) { body += unindent(lines[i]); i++ }
                while (body.isNotEmpty() && body.last().isBlank()) body.removeAt(body.lastIndex)
                put(MdBlock.Code("", body.joinToString("\n")))
                continue
            }
            val h = MdLine.heading(line)
            if (h != null) {
                flush()
                putWords(parseInlines(h.text, 0, room)) { MdBlock.Heading(h.level, it) }
                i++
                continue
            }
            if (para.isEmpty() && MdLine.isRule(line)) { put(MdBlock.Rule); i++; continue }
            if (line.trimStart().startsWith(">")) {
                flush()
                val q = ArrayList<String>()
                var lazy = false
                while (i < lines.size) {
                    val l = lines[i]
                    q += when {
                        l.trimStart().startsWith(">") -> { lazy = false; l.trimStart().removePrefix(">").removePrefix(" ") }
                        // An indented line carrying on the quote's paragraph stays in the quote, as
                        // text: kept indented, so it can't start a heading, list, fence or code there.
                        indentedCode(l) && q.isNotEmpty() && q.last().isNotBlank() && (lazy || !indentedCode(q.last())) -> { lazy = true; l }
                        else -> break
                    }
                    i++
                }
                put(MdBlock.Quote(parseBlocks(q, depth + 1, room)))
                continue
            }
            val firstItem = MdLine.bullet(line) ?: MdLine.ordered(line)
            if (firstItem != null) {
                flush()
                val isOrdered = firstItem.number != null
                val start = firstItem.number?.toIntOrNull() ?: 1
                val baseIndent = indentOf(line)
                val items = ArrayList<ArrayList<String>>()
                // The current item's marker and its space: 2 for "- ", 3 for "1. ", 4 for "10. ".
                var width = 2
                while (i < lines.size) {
                    val l = lines[i]
                    val ind = indentOf(l)
                    val m = MdLine.bullet(l) ?: MdLine.ordered(l)
                    if (m != null && ind <= baseIndent + 1) {
                        // No room for another item: what follows is the plain text of the rest.
                        if (items.isNotEmpty() && room.blocks <= 0) break
                        room.blocks--
                        items += arrayListOf(m.text)
                        width = if (m.number == null) 2 else m.number.length + 2
                        i++
                    } else if (l.isNotBlank() && items.isNotEmpty() && (ind > baseIndent || m == null && !l.trimStart().startsWith(">"))) {
                        // Continuation or nested list: keep it with the current item, de-indented. Text
                        // indented past "1. " but short of code there would read as code once only two
                        // columns came off: the marker's own width comes off instead (spaces only).
                        val cols = if (ind - baseIndent in 6 until width + 4 && ind == l.length - l.trimStart(' ').length) baseIndent + width
                        else minOf(ind, baseIndent + 2)
                        items.last() += if (ind > baseIndent) dropIndent(l, cols) else l.trim()
                        i++
                    } else if (l.isBlank() && items.isNotEmpty()) {
                        // A blank line inside an item: the item carries on when what follows is
                        // indented into it (a nested list, a second paragraph, its own code).
                        var j = i
                        while (j < lines.size && lines[j].isBlank()) j++
                        val next = lines.getOrNull(j)
                        if (next != null && indentOf(next) >= baseIndent + 2) {
                            while (i < j) { items.last() += ""; i++ }
                        } else break
                    } else break
                }
                val tasks = items.map { MdLine.task(it.first()) }
                val parsed = items.mapIndexed { idx, ls ->
                    tasks[idx]?.let { ls[0] = it.second }
                    parseBlocks(ls, depth + 1, room)
                }
                put(MdBlock.ListBlock(isOrdered, start, parsed, tasks.map { it?.first }))
                continue
            }
            if (line.contains('|') && i + 1 < lines.size && MdLine.isTableSeparator(lines[i + 1])) {
                flush()
                val header = splitRow(line)
                val align = splitRow(lines[i + 1]).map { c ->
                    val t = c.trim()
                    when { t.startsWith(":") && t.endsWith(":") -> 'c'; t.endsWith(":") -> 'r'; else -> 'l' }
                }
                i += 2
                val head = header.map { parseInlines(it.trim(), 0, room) }
                val rows = ArrayList<List<List<MdInline>>>()
                // Every row is drawn as wide as the widest, so that is what each of them takes.
                var columns = header.size
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                    val cells = splitRow(lines[i])
                    val widest = maxOf(columns, cells.size)
                    if (widest.toLong() * (rows.size + 2) > room.blocks) break
                    columns = widest
                    rows += cells.map { parseInlines(it.trim(), 0, room) }
                    i++
                }
                room.blocks -= columns * (rows.size + 1)
                out += MdBlock.Table(head, rows, align)
                continue
            }
            para += line
            i++
        }
        flush()
        return out
    }

    private fun isPicture(el: MdInline) = el is MdInline.Link && el.picture

    /**
     * [list] with the pictures inside bold, italics and struck words taken out of them: "**a ![b](c) d**" is
     * bold, the picture, bold. Those that [room] has no place for stay where they are, as links; so do all of
     * a piece that would come apart into more pieces than it has.
     */
    private fun liftPictures(list: List<MdInline>, room: Room): List<MdInline> {
        var places = (room.blocks + PICTURE_ROOM) / (1 + PICTURE_ROOM)
        fun lift(list: List<MdInline>): List<MdInline> = list.flatMap { el ->
            fun around(children: List<MdInline>, styled: (List<MdInline>) -> MdInline): List<MdInline> {
                val before = places
                val out = ArrayList<MdInline>()
                var words = ArrayList<MdInline>()
                var pieces = 0
                fun close() { if (words.isNotEmpty()) { out += styled(words); words = ArrayList(); pieces++ } }
                for (x in lift(children)) if (isPicture(x)) { close(); out += x } else words += x
                if (places == before) return listOf(el)
                close()
                if (pieces - 1 > room.inlines) { places = before; return listOf(el) }
                room.inlines -= pieces - 1
                return out
            }
            when {
                places <= 0 -> listOf(if (el is MdInline.Link && el.picture) MdInline.Link(el.url, el.children) else el)
                el is MdInline.Bold -> around(el.children, MdInline::Bold)
                el is MdInline.Italic -> around(el.children, MdInline::Italic)
                el is MdInline.Strike -> around(el.children, MdInline::Strike)
                else -> { if (isPicture(el)) places--; listOf(el) }
            }
        }
        return lift(list)
    }

    /** The words beside a picture without the spaces and line breaks at their ends; null when they are nothing else. */
    private fun trimmed(words: List<MdInline>): List<MdInline>? = trimmed(words, atEnd = false)?.let { trimmed(it, atEnd = true) }

    private fun trimmed(words: List<MdInline>, atEnd: Boolean): List<MdInline>? {
        var n = words.size
        while (n > 0) {
            val el = words[if (atEnd) n - 1 else words.size - n]
            val rest = when (el) {
                MdInline.LineBreak -> null
                is MdInline.Text -> (if (atEnd) el.text.trimEnd() else el.text.trimStart()).takeIf { it.isNotEmpty() }?.let(MdInline::Text)
                is MdInline.Bold -> trimmed(el.children, atEnd)?.let(MdInline::Bold)
                is MdInline.Italic -> trimmed(el.children, atEnd)?.let(MdInline::Italic)
                is MdInline.Strike -> trimmed(el.children, atEnd)?.let(MdInline::Strike)
                else -> el
            }
            if (rest != null) return if (atEnd) words.subList(0, n - 1) + rest else listOf(rest) + words.subList(words.size - n + 1, words.size)
            n--
        }
        return null
    }

    private val cellEnd = Regex("(?<!\\\\)\\|")

    private fun splitRow(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.drop(1)
        if (t.endsWith("|") && !t.endsWith("\\|")) t = t.dropLast(1)
        val cells = t.split(cellEnd).map { it.replace("\\|", "|") }
        return if (cells.size <= MOST_COLUMNS) cells else cells.take(MOST_COLUMNS - 1) + cells.drop(MOST_COLUMNS - 1).joinToString(" | ")
    }

    // ---- inlines ---------------------------------------------------------------------------

    fun parseInlines(src: String): List<MdInline> = parseInlines(readable(src), 0, Room({ false }))

    private fun parseInlines(src: String, depth: Int, room: Room): List<MdInline> {
        if (src.isEmpty()) return emptyList()
        if (depth >= DEEPEST_INLINES) return listOf(MdInline.Text(src))
        val out = ArrayList<MdInline>()
        val buf = StringBuilder()
        val marks = MdMarks(src)
        fun text() { if (buf.isNotEmpty()) { out += MdInline.Text(buf.toString()); buf.clear() } }
        fun add(el: MdInline) { text(); out += el; room.inlines-- }
        fun inside(from: Int, to: Int) = parseInlines(src.substring(from, to), depth + 1, room)
        // The picture whose "!" is at [at], as a link to it with its words.
        fun pictureAt(at: Int, link: MdMarks.Link, picture: Boolean) =
            MdInline.Link(link.url, listOf(MdInline.Text(src.substring(at + 2, link.textEnd).ifBlank { "image" })), picture, size = link.size.takeIf { picture })
        var i = 0
        // Where the piece at i ends, once one is found there.
        var e = -1
        val n = src.length
        while (i < n) {
            if (room.inlines <= 0) { buf.append(src, i, n); break }
            val c = src[i]
            val prev = if (i > 0) src[i - 1] else ' '
            val boundary = !prev.isLetterOrDigit()
            when {
                c == '\\' && i + 1 < n && "\\`*_{}[]()#+-.!~|>@:".contains(src[i + 1]) -> { buf.append(src[i + 1]); i += 2 }
                c == '\n' -> { text(); out += MdInline.LineBreak; i++ }
                c == '`' -> {
                    val code = marks.code(i)
                    buf.append(src, i, i + code.spare)
                    i += code.spare
                    if (code.ticks > 0) { add(MdInline.Code(src.substring(i + code.ticks, code.close).trim())); i = code.close + code.ticks }
                }
                (c == '*' || c == '_') && i + 1 < n && src[i + 1] == c && (c == '*' || boundary) -> {
                    // "***so***": of the three marks that close both, the first is the italics'.
                    val close = marks.emphasisEnd("$c$c", i + 2).let { if (it > i + 3 && src[i + 2] == c && it + 2 < n && src[it + 2] == c) it + 1 else it }
                    if (close > i + 2) { add(MdInline.Bold(inside(i + 2, close))); i = close + 2 } else { buf.append(c).append(c); i += 2 }
                }
                (c == '*' || c == '_') && (c == '*' || boundary) && i + 1 < n && !src[i + 1].isWhitespace() -> {
                    val close = marks.emphasisEnd(c.toString(), i + 1)
                    val afterOk = close > 0 && (c == '*' || close + 1 >= n || !src[close + 1].isLetterOrDigit())
                    if (close > i + 1 && afterOk) { add(MdInline.Italic(inside(i + 1, close))); i = close + 1 } else { buf.append(c); i++ }
                }
                c == '~' && i + 1 < n && src[i + 1] == '~' -> {
                    val close = src.indexOf("~~", i + 2)
                    if (close > i + 2) { add(MdInline.Strike(inside(i + 2, close))); i = close + 2 } else { buf.append("~~"); i += 2 }
                }
                c == '~' && boundary && MdPiece.channel(src, i).also { e = it } > 0 -> { add(MdInline.ChannelLink(src.substring(i + 1, e))); i = e }
                c == '!' && i + 1 < n && src[i + 1] == '[' -> {
                    val link = marks.link(i + 1)
                    if (link != null) { add(pictureAt(i, link, room.apart(link.url))); i = link.end } else { buf.append(c); i++ }
                }
                c == '[' -> {
                    val link = marks.link(i)
                    // A picture and nothing else in the link is that picture, which leads where the link does.
                    val shown = if (link != null && src[i + 1] == '!') marks.link(i + 2)?.takeIf { it.end == link.textEnd && room.apart(it.url) } else null
                    when {
                        link == null -> { buf.append(c); i++ }
                        shown != null -> { add(pictureAt(i + 1, shown, true).copy(url = link.url, shows = shown.url)); i = link.end }
                        else -> { add(MdInline.Link(link.url, inside(i + 1, link.textEnd))); i = link.end }
                    }
                }
                c == '<' && marks.angled(i).also { e = it } > 0 -> {
                    val url = src.substring(i + 1, e)
                    add(MdInline.Link(url, listOf(MdInline.Text(url)))); i = e + 1
                }
                boundary && (c == 'h' || c == 'H' || c == 'w' || c == 'W' || c == 'm') && MdPiece.address(src, i).also { e = it } > 0 -> {
                    val url = src.substring(i, i + addressLength(src.subSequence(i, e)))
                    add(MdInline.Link(if (url.startsWith("www.", true)) "https://$url" else url, listOf(MdInline.Text(url))))
                    i += url.length
                }
                // "@bob." at a sentence end: the dot belongs to the sentence.
                c == '@' && boundary && MdPiece.mention(src, i).also { e = it } > 0 -> { add(MdInline.Mention(src.substring(i + 1, e))); i = e }
                c == ':' && MdPiece.emoji(src, i).also { e = it } > 0 -> { add(MdInline.Emoji(src.substring(i + 1, e - 1))); i = e }
                c == '#' && boundary && MdPiece.hashtag(src, i).also { e = it } > 0 -> {
                    val tag = src.substring(i + 1, e).trimEnd('.', '-')
                    add(MdInline.Hashtag(tag)); i += 1 + tag.length
                }
                else -> { buf.append(c); i++ }
            }
        }
        text()
        return out
    }

    /**
     * Plain text for previews and notifications. A picture among words is named there, as its words are what there is to read of it.
     * [whole]: with every word of its lists, tables and code, for a place that stands in for the text itself.
     */
    fun plain(text: String, whole: Boolean = false, emojiLookup: (String) -> String?): String = buildString {
        fun walk(list: List<MdInline>) {
            list.forEach { el ->
                when (el) {
                    is MdInline.Text -> append(el.text)
                    is MdInline.Bold -> walk(el.children)
                    is MdInline.Italic -> walk(el.children)
                    is MdInline.Strike -> walk(el.children)
                    is MdInline.Code -> append(el.code)
                    is MdInline.Link -> walk(el.children)
                    is MdInline.Mention -> append('@').append(el.name)
                    is MdInline.ChannelLink -> append('~').append(el.name)
                    is MdInline.Emoji -> append(emojiLookup(el.name) ?: ":${el.name}:")
                    is MdInline.Hashtag -> append('#').append(el.tag)
                    MdInline.LineBreak -> append(' ')
                }
            }
        }
        fun blocks(list: List<MdBlock>) {
            list.forEach { b ->
                if (isNotEmpty() && !endsWith(' ')) append(' ')
                when (b) {
                    is MdBlock.Paragraph -> walk(b.inlines)
                    is MdBlock.Heading -> walk(b.inlines)
                    is MdBlock.Code -> if (whole) append(b.code.trim().replace('\n', ' ')) else append(b.code.lineSequence().firstOrNull().orEmpty())
                    is MdBlock.Quote -> if (whole) blocks(b.blocks) else append("“…”")
                    is MdBlock.ListBlock -> if (whole) b.items.forEachIndexed { i, item ->
                        if (isNotEmpty() && !endsWith(' ')) append(' ')
                        val done = b.tasks.getOrNull(i)
                        // "24. December" is a list to Markdown.
                        append(if (done != null) (if (done) "☑ " else "☐ ") else if (b.ordered) "${b.start + i}. " else "• ")
                        blocks(item)
                    } else append("• …")
                    is MdBlock.Table -> if (whole) (listOf(b.header) + b.rows).flatten().forEachIndexed { i, cell -> if (i > 0) append(" · "); walk(cell) } else append("[table]")
                    is MdBlock.Image -> append("GIF")
                    MdBlock.Rule -> {}
                }
            }
        }
        blocks(parse(text))
    }.trim()
}
