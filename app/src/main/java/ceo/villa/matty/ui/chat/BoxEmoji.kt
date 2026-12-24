package ceo.villa.matty.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.withStyle

/** One `:name:` the message box shows as its emoji: [unicode] for a standard one, null for a server's picture. */
internal data class BoxPiece(val start: Int, val end: Int, val name: String, val unicode: String?)

/** A server's picture in what the box shows: the room it is drawn over, and whose it is. */
internal data class BoxPicture(val at: Int, val name: String)

/**
 * The box's text as it is shown: each piece replaced by its emoji, or by one room for a picture.
 * It maps every place in the text to its place in what is shown and back. A place inside a piece
 * goes to one of its edges, so the cursor is never drawn inside an emoji.
 */
internal class BoxShape(val text: String, val pieces: List<BoxPiece>, val shown: AnnotatedString, val pictures: List<BoxPicture>) : OffsetMapping {
    private val shownStart = IntArray(pieces.size)
    private val shownEnd = IntArray(pieces.size)

    init {
        var shift = 0
        for ((k, p) in pieces.withIndex()) {
            shownStart[k] = p.start + shift
            shift += (p.unicode?.length ?: 1) - (p.end - p.start)
            shownEnd[k] = p.end + shift
        }
    }

    val transformed = TransformedText(shown, this)

    /** How many pieces end at or before [at], in the text or in what is shown. */
    private fun endedBy(at: Int, shownSide: Boolean): Int {
        var lo = 0
        var hi = pieces.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if ((if (shownSide) shownEnd[mid] else pieces[mid].end) <= at) lo = mid + 1 else hi = mid
        }
        return lo
    }

    override fun originalToTransformed(offset: Int): Int {
        val o = offset.coerceIn(0, text.length)
        val k = endedBy(o, shownSide = false)
        if (k < pieces.size && pieces[k].start < o) return shownStart[k]
        return if (k == 0) o else o - pieces[k - 1].end + shownEnd[k - 1]
    }

    override fun transformedToOriginal(offset: Int): Int {
        val t = offset.coerceIn(0, shown.length)
        val k = endedBy(t, shownSide = true)
        if (k < pieces.size && shownStart[k] < t) {
            // Inside a standard emoji's characters: the nearer edge.
            return if ((t - shownStart[k]) * 2 <= shownEnd[k] - shownStart[k]) pieces[k].start else pieces[k].end
        }
        return if (k == 0) t else t - shownEnd[k - 1] + pieces[k - 1].end
    }
}

/**
 * Emoji in the message box. Each `:name:` that names an emoji Matty knows is shown as that emoji,
 * found by the message parser's own rules (see [Markdown]): never in code or a web address, so the
 * box shows emoji where the sent message does. The text itself stays as typed: what is stored, sent
 * and kept as a draft is the `:name:`, and an emoji is one piece of it for the cursor, deleting and
 * selecting.
 */
internal object BoxEmoji {
    /** The room a server's picture is drawn over: a space that never breaks a line, widened by its style. */
    const val Room = '\u00A0'

    /** A picture is as large as in a message: 1.3 em square. */
    const val PictureEm = 1.3f

    /** How much the room is widened when its own width can't be measured (the no-break space of Roboto). */
    private const val UsualScale = 5.25f

    private const val escapable = "\\`*_{}[]()#+-.!~|>@:"

    /** How much the room is widened so it is a picture wide: its own width is [roomWidthPx]. */
    fun roomScale(roomWidthPx: Float, fontPx: Float): Float = if (roomWidthPx > 0f) PictureEm * fontPx / roomWidthPx else UsualScale

    /** Where a picture of [sizePx] goes: centred on its room, from [left] to [right], and on its line. */
    fun pictureAt(left: Float, right: Float, lineTop: Float, lineBottom: Float, sizePx: Float) =
        Offset((left + right - sizePx) / 2f, (lineTop + lineBottom - sizePx) / 2f)

    /**
     * The `:name:`s of [text] shown as emoji, in order, in one pass over it. Code (fenced, indented
     * and inline) and web addresses are passed over as the message parser passes over them.
     */
    fun pieces(text: String, unicode: (String) -> String?, custom: (String) -> Boolean): List<BoxPiece> {
        val out = ArrayList<BoxPiece>()
        var fenceMark: String? = null
        // The paragraph being gathered, from runStart to runEnd; -1 while there is none.
        var runStart = -1
        var runEnd = -1
        var indented = false
        fun flush() {
            if (runStart >= 0) inline(text, runStart, runEnd, unicode, custom, out)
            runStart = -1
        }
        var lineStart = 0
        val n = text.length
        while (true) {
            val nl = text.indexOf('\n', lineStart)
            val lineEnd = if (nl < 0) n else nl
            val line = text.substring(lineStart, lineEnd)
            val open = if (fenceMark == null) MdLine.fence(line) else null
            when {
                fenceMark != null -> if (line.trimStart().startsWith(fenceMark)) fenceMark = null
                open != null -> { flush(); fenceMark = open.marker; indented = false }
                line.isBlank() -> { flush(); indented = false }
                // Indented four columns where no paragraph is going on: a code block.
                (runStart < 0 || indented) && indentOf(line) >= 4 -> { flush(); indented = true }
                MdLine.heading(line) != null -> { flush(); indented = false; inline(text, lineStart, lineEnd, unicode, custom, out) }
                else -> {
                    indented = false
                    if (runStart < 0) runStart = lineStart
                    runEnd = lineEnd
                }
            }
            if (nl < 0) break
            lineStart = nl + 1
        }
        if (fenceMark == null) flush()
        return out
    }

    private fun indentOf(l: String): Int {
        var c = 0
        for (ch in l) { if (ch == ' ') c++ else if (ch == '\t') c += 4 - c % 4 else break }
        return c
    }

    /** The inline part of the parser over [from, to): code spans, links and addresses kept whole. */
    private fun inline(text: String, from: Int, to: Int, unicode: (String) -> String?, custom: (String) -> Boolean, out: MutableList<BoxPiece>, depth: Int = 0) {
        // As deep as the parser goes into links; deeper, it shows the text as it is.
        if (depth >= Markdown.DEEPEST_INLINES) return
        val marks = MdMarks(text, from, to)
        var i = from
        // Where the piece at i ends, once one is found there.
        var e = -1
        while (i < to) {
            val c = text[i]
            val boundary = i == from || !text[i - 1].isLetterOrDigit()
            when {
                c == '\\' && i + 1 < to && text[i + 1] in escapable -> i += 2
                c == '`' -> {
                    val code = marks.code(i)
                    i = if (code.ticks > 0) code.close + code.ticks else i + code.spare
                }
                c == '!' && i + 1 < to && text[i + 1] == '[' -> i = marks.link(i + 1)?.end ?: (i + 1)
                c == '[' -> {
                    val l = marks.link(i)
                    if (l == null) i++ else { inline(text, i + 1, l.textEnd, unicode, custom, out, depth + 1); i = l.end }
                }
                c == '<' && marks.angled(i).also { e = it } > 0 -> i = e + 1
                boundary && (c == 'h' || c == 'H' || c == 'w' || c == 'W' || c == 'm') && MdPiece.address(text, i, to).also { e = it } > 0 ->
                    i += addressLength(text.subSequence(i, e))
                c == ':' && MdPiece.emoji(text, i, to).also { e = it } > 0 -> {
                    val name = text.substring(i + 1, e - 1)
                    val uni = unicode(name)
                    if (uni != null) out += BoxPiece(i, e, name, uni)
                    else if (custom(name)) out += BoxPiece(i, e, name, null)
                    i = e
                }
                else -> i++
            }
        }
    }

    /** What the box shows for [text] with its [pieces]: a picture's room takes [room], which widens it. */
    fun shape(text: String, pieces: List<BoxPiece>, room: SpanStyle): BoxShape {
        val pictures = ArrayList<BoxPicture>()
        val shown = AnnotatedString.Builder(text.length).apply {
            var at = 0
            for (p in pieces) {
                append(text, at, p.start)
                if (p.unicode != null) append(p.unicode)
                else {
                    pictures += BoxPicture(length, p.name)
                    withStyle(room) { append(Room) }
                }
                at = p.end
            }
            append(text, at, text.length)
        }.toAnnotatedString()
        return BoxShape(text, pieces, shown, pictures)
    }

    /**
     * A change to the box, made whole: Backspace or Delete that took part of an emoji takes all of
     * it, a cursor that landed inside one goes to its edge (the one it was moving towards), and a
     * selection over part of one takes all of it. A keyboard's composing region with an edge inside
     * an emoji is let go: the keyboard's cursor updates read the region's characters by where they
     * are shown, and an emoji's places all show at its start. [oldPieces] are those of [old]'s text.
     */
    fun settle(old: TextFieldValue, new: TextFieldValue, oldPieces: List<BoxPiece>, piecesOf: (String) -> List<BoxPiece>): TextFieldValue {
        val taken = wholeRemoval(old, new, oldPieces)
        val v = taken ?: new
        val pieces = if (old.text == v.text) oldPieces else piecesOf(v.text)
        if (pieces.isEmpty()) return v
        val sel = v.selection
        val settled = if (sel.collapsed) {
            val at = sel.start
            val p = pieces.firstOrNull { it.start < at && at < it.end }
            if (p == null) sel
            else {
                val was = if (taken == null && old.selection.collapsed && old.text == v.text) old.selection.start else -1
                TextRange(when {
                    was == p.end -> p.start
                    was == p.start -> p.end
                    at - p.start <= p.end - at -> p.start
                    else -> p.end
                })
            }
        } else {
            var lo = sel.min
            var hi = sel.max
            for (p in pieces) {
                if (p.start < lo && lo < p.end) lo = p.start
                if (p.start < hi && hi < p.end) hi = p.end
            }
            if (sel.reversed) TextRange(hi, lo) else TextRange(lo, hi)
        }
        val composition = v.composition?.takeIf { c -> pieces.none { p -> (p.start < c.min && c.min < p.end) || (p.start < c.max && c.max < p.end) } }
        return if (settled == sel && composition == v.composition) v else v.copy(selection = settled, composition = composition)
    }

    /**
     * The box's [value] against [pieces] that changed without a keystroke (the server's emoji
     * arriving, one added or gone): a cursor, a selection edge or a composing region's edge strictly
     * inside a piece is settled as [settle] settles it. Anything else gives back [value] itself, so a
     * settled value is never written again.
     */
    fun settleOnNewPieces(value: TextFieldValue, pieces: List<BoxPiece>): TextFieldValue = settle(value, value, pieces) { pieces }

    /**
     * Backspace or Delete from a cursor (not a selection, which is taken as typed over) that took
     * part of an emoji: the text with all of it gone and the cursor where it was, or null.
     */
    private fun wholeRemoval(old: TextFieldValue, new: TextFieldValue, oldPieces: List<BoxPiece>): TextFieldValue? {
        val d = old.text.length - new.text.length
        if (d <= 0 || !old.selection.collapsed || !new.selection.collapsed) return null
        // Characters taken out just at the cursor (Backspace before it, Delete after it).
        val c = new.selection.start
        if (!old.text.regionMatches(0, new.text, 0, c) || !old.text.regionMatches(c + d, new.text, c, new.text.length - c)) return null
        var lo = c
        var hi = c + d
        for (p in oldPieces) if (p.start < c + d && p.end > c) { lo = minOf(lo, p.start); hi = maxOf(hi, p.end) }
        return if (lo != c || hi != c + d) TextFieldValue(old.text.removeRange(lo, hi), TextRange(lo)) else null
    }
}

/**
 * The box's shapes, the last two kept: the text before a change and after it are each worked out
 * once, whether the change, the transformation or the pictures ask first.
 */
internal class BoxShapes(private val unicode: (String) -> String?, private val custom: (String) -> Boolean, private val room: SpanStyle) {
    private var last: BoxShape? = null
    private var before: BoxShape? = null

    fun of(text: String): BoxShape {
        last?.let { if (it.text == text) return it }
        before?.let { if (it.text == text) { before = last; last = it; return it } }
        val made = BoxEmoji.shape(text, BoxEmoji.pieces(text, unicode, custom), room)
        before = last
        last = made
        return made
    }

    val transformation = VisualTransformation { of(it.text).transformed }
}
