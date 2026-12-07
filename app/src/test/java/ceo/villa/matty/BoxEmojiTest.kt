package ceo.villa.matty

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextGeometricTransform
import ceo.villa.matty.ui.chat.BoxEmoji
import ceo.villa.matty.ui.chat.BoxPiece
import ceo.villa.matty.ui.chat.BoxShape
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.MdBlock
import ceo.villa.matty.ui.chat.MdInline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

/**
 * The message box shows each `:name:` Matty knows as its emoji: a standard one as its character, a
 * server's custom one as a room its picture is drawn over. The text itself never changes: what is
 * stored, sent and kept as a draft is the `:name:`. Where a message would not draw an emoji (code,
 * a web address) the box does not either. An emoji is one piece: the cursor goes before or after
 * it, and Backspace or Delete next to it, or a selection over part of it, takes all of it. The
 * mapping between the text and what is shown must be valid for every text and offset, or the box
 * would throw.
 */
class BoxEmojiTest {
    private val standard = mapOf("smile" to "\uD83D\uDE04", "+1" to "\uD83D\uDC4D", "flag-fr" to "\uD83C\uDDEB\uD83C\uDDF7", "heart" to "\u2764\uFE0F")
    private val customs = setOf("pepe-pray", "party_parrot", "smile_big")
    private val room = SpanStyle(textGeometricTransform = TextGeometricTransform(scaleX = 5f))
    private val R = BoxEmoji.Room.toString()

    private fun pieces(text: String) = BoxEmoji.pieces(text, standard::get) { it in customs }
    private fun shape(text: String) = BoxEmoji.shape(text, pieces(text), room)
    private fun shown(text: String) = shape(text).shown.text
    private fun names(text: String) = pieces(text).map { it.name }

    @Test
    fun knownNamesShowAsTheirEmojiAndUnknownOnesStayAsTyped() {
        assertEquals("hi \uD83D\uDE04 and $R :nope:", shown("hi :smile: and :pepe-pray: :nope:"))
        assertEquals(listOf(BoxPiece(3, 10, "smile", "\uD83D\uDE04"), BoxPiece(15, 26, "pepe-pray", null)), pieces("hi :smile: and :pepe-pray: :nope:"))
        // A custom picture's room carries the style that sizes it; a standard emoji is plain text.
        val s = shape("a :pepe-pray: :smile:")
        assertEquals(listOf(AnnotatedRange(2, 3)), s.shown.spanStyles.map { AnnotatedRange(it.start, it.end) })
        assertEquals(room, s.shown.spanStyles.single().item)
        assertEquals(listOf(2), s.pictures.map { it.at })
        assertEquals(listOf("pepe-pray"), s.pictures.map { it.name })
    }

    private data class AnnotatedRange(val start: Int, val end: Int)

    @Test
    fun onlyFromTheClosingColonAndNeverAHalfTypedName() {
        assertEquals(emptyList<String>(), names(":smile"))
        assertEquals(emptyList<String>(), names("smile:"))
        assertEquals(emptyList<String>(), names(": :: ::: a:b"))
        assertEquals(emptyList<String>(), names(":smi le:"))
        assertEquals(listOf("smile"), names(":smile:"))
        assertEquals(listOf("+1", "flag-fr"), names(":+1::flag-fr:"))
        assertEquals(listOf("smile", "smile"), names(":smile::smile:"))
        // Read from the left as the message parser reads it: the first name takes its colons.
        assertEquals(listOf("smile"), names(":smile:smile:"))
        assertEquals(emptyList<String>(), names(":nope:smile:"))
        assertEquals(listOf("smile"), names("::smile::"))
        assertEquals(listOf("smile"), names("x:smile:y"))
        assertEquals(emptyList<String>(), names("\\:smile:"))
    }

    @Test
    fun codeAndWebAddressesKeepTheirNames() {
        assertEquals(listOf("smile"), names("`:smile:` :smile:"))
        assertEquals(listOf("smile"), names("``a ` :smile:`` :smile:"))
        assertEquals(listOf("smile"), names("`unclosed :smile:"))
        assertEquals(listOf("smile"), names("```\n:smile:\n:pepe-pray:\n```\n:smile:"))
        assertEquals(listOf("smile"), names("~~~kotlin\nval a = \":smile:\"\n~~~\nafter :smile:"))
        assertEquals(emptyList<String>(), names("```\nnever closed :smile:"))
        assertEquals(listOf("smile"), names("text\n\n    indented :smile:\n\nback :smile:"))
        assertEquals(listOf("smile"), names("https://example.com/a/:smile:/b :smile:"))
        assertEquals(listOf("smile"), names("see www.example.com/:pepe-pray: and :smile:"))
        assertEquals(listOf("smile"), names("<https://example.com/:smile: x> :smile:"))
        assertEquals(listOf("smile"), names("[look :smile:](https://example.com/:pepe-pray:)"))
        // An address ends where the message's link ends: its last colon is the sentence's.
        assertEquals(emptyList<String>(), names("https://example.com/smile:"))
        assertEquals(listOf("smile"), names("mail mailto:bob@example.com :smile:"))
    }

    @Test
    fun theBoxShowsEmojiWhereTheSentMessageDoes() {
        val rnd = Random(7)
        val parts = listOf(
            ":smile:", ":pepe-pray:", ":nope:", ":+1:", ":", "::", "smile", " ", " ", "\n", "\n\n", "`", "``",
            "```\n", "\n```\n", "https://x.io/", "www.y.org/", "<https://z.net/a:smile:>", "a", "b:", "\\", "\u00E9",
            "\uD83D\uDE00", "e\u0301", "# ", "(", ")", ".", ",", "[x](https://q.io/:smile:)", "@bob", "~town", "#tag",
        )
        repeat(3000) {
            val text = buildString { repeat(rnd.nextInt(1, 16)) { append(parts[rnd.nextInt(parts.size)]) } }
            val drawn = drawnEmoji(Markdown.parse(text)).filter { it in standard || it in customs }
            assertEquals("for \"$text\"", drawn, names(text))
        }
    }

    @Test
    fun listsQuotesAndHeadingsShowTheirEmoji() {
        assertEquals(listOf("smile", "+1"), names("- :smile:\n- `x` :+1:"))
        assertEquals(listOf("smile"), names("> quoted :smile: `:+1:`"))
        assertEquals(listOf("smile", "pepe-pray"), names("# :smile: news\n1. :pepe-pray:"))
    }

    private fun drawnEmoji(blocks: List<MdBlock>): List<String> = buildList {
        fun inlines(list: List<MdInline>) {
            for (el in list) when (el) {
                is MdInline.Emoji -> add(el.name)
                is MdInline.Bold -> inlines(el.children)
                is MdInline.Italic -> inlines(el.children)
                is MdInline.Strike -> inlines(el.children)
                is MdInline.Link -> inlines(el.children)
                else -> {}
            }
        }
        fun blocks(list: List<MdBlock>) {
            for (b in list) when (b) {
                is MdBlock.Paragraph -> inlines(b.inlines)
                is MdBlock.Heading -> inlines(b.inlines)
                is MdBlock.Quote -> blocks(b.blocks)
                is MdBlock.ListBlock -> b.items.forEach { blocks(it) }
                is MdBlock.Table -> { b.header.forEach { inlines(it) }; b.rows.forEach { r -> r.forEach { inlines(it) } } }
                else -> {}
            }
        }
        blocks(blocks)
    }

    @Test
    fun theMappingIsValidForEveryTextAndOffset() {
        val rnd = Random(11)
        val parts = listOf(
            ":smile:", ":pepe-pray:", ":party_parrot:", ":flag-fr:", ":heart:", ":nope:", ":smile", "smile:", ":", "::", "`", "```\n",
            "\uD83D\uDE00", "\uD83C\uDDEB\uD83C\uDDF7", "e\u0301", "a\u0308\u0323", "\uD800", "\uDC00", " ", "\n", "x", "https://a.b/",
        )
        val texts = buildList {
            addAll(listOf("", ":smile:", ":pepe-pray:", "a:smile:", ":smile:a", ":smile::pepe-pray:", ":pepe-pray::pepe-pray:", "`:smile:`", ":smi"))
            repeat(4000) { add(buildString { repeat(rnd.nextInt(0, 12)) { append(parts[rnd.nextInt(parts.size)]) } }) }
        }
        for (text in texts) {
            val s = shape(text)
            val shownLength = s.shown.length
            var last = 0
            for (o in 0..text.length) {
                val t = s.originalToTransformed(o)
                assertTrue("o2t($o) in range for \"$text\"", t in 0..shownLength)
                assertTrue("o2t never goes back for \"$text\"", t >= last)
                last = t
            }
            last = 0
            for (t in 0..shownLength) {
                val o = s.transformedToOriginal(t)
                assertTrue("t2o($t) in range for \"$text\"", o in 0..text.length)
                assertTrue("t2o never goes back for \"$text\"", o >= last)
                last = o
            }
            // Every place outside a piece comes back to itself, and a piece's edges are its edges.
            val inside = s.pieces.flatMap { (it.start + 1 until it.end).toList() }.toSet()
            for (o in 0..text.length) if (o !in inside) assertEquals("round trip at $o for \"$text\"", o, s.transformedToOriginal(s.originalToTransformed(o)))
            assertEquals(text.length, s.transformedToOriginal(shownLength))
            assertEquals(shownLength, s.originalToTransformed(text.length))
        }
    }

    private fun v(text: String, at: Int) = TextFieldValue(text, TextRange(at))
    private fun settle(old: TextFieldValue, new: TextFieldValue) = BoxEmoji.settle(old, new, pieces(old.text)) { pieces(it) }

    @Test
    fun backspaceAfterAnEmojiOrDeleteBeforeItTakesTheWholeName() {
        assertEquals(v("hi ", 3), settle(v("hi :smile:", 10), v("hi :smile", 9)))
        assertEquals(v(" x", 0), settle(v(":smile: x", 0), v("smile: x", 0)))
        assertEquals(v("a  b", 2), settle(v("a :pepe-pray: b", 13), v("a :pepe-pray b", 12)))
        // Side by side, only the one next to the cursor goes.
        assertEquals(v(":smile:", 7), settle(v(":smile::pepe-pray:", 18), v(":smile::pepe-pray", 17)))
        assertEquals(v(":pepe-pray:", 0), settle(v(":smile::pepe-pray:", 7), v(":smile:pepe-pray:", 6)))
        // An unknown name, or plain text, loses just the character.
        assertEquals(v(":nope", 5), settle(v(":nope:", 6), v(":nope", 5)))
        assertEquals(v(":smile: ab", 10), settle(v(":smile: abc", 11), v(":smile: ab", 10)))
        // Gone as a whole already (a selection over it): nothing more goes.
        assertEquals(v("a  b", 2), settle(TextFieldValue("a :smile: b", TextRange(2, 9)), v("a  b", 2)))
    }

    @Test
    fun theCursorGoesBeforeOrAfterAnEmojiNeverInside() {
        val t = "ab :pepe-pray: cd"
        // Moving left from its end lands before it; moving right from its start lands after it.
        assertEquals(TextRange(3), settle(v(t, 14), v(t, 13)).selection)
        assertEquals(TextRange(14), settle(v(t, 3), v(t, 4)).selection)
        // From elsewhere, the nearer edge.
        assertEquals(TextRange(3), settle(v(t, 0), v(t, 5)).selection)
        assertEquals(TextRange(14), settle(v(t, 0), v(t, 12)).selection)
        // Outside one, the cursor is left where it is, and so is the composing region.
        val typing = TextFieldValue(t, TextRange(16), composition = TextRange(15, 16))
        assertEquals(typing, settle(v(t, 15), typing))
    }

    @Test
    fun aSelectionThatTakesPartOfAnEmojiTakesAllOfIt() {
        val t = "ab :pepe-pray: cd :smile: e"
        assertEquals(TextRange(1, 14), settle(v(t, 0), TextFieldValue(t, TextRange(1, 6))).selection)
        assertEquals(TextRange(14, 1), settle(v(t, 0), TextFieldValue(t, TextRange(6, 1))).selection)
        assertEquals(TextRange(3, 25), settle(v(t, 0), TextFieldValue(t, TextRange(10, 20))).selection)
        assertEquals(TextRange(3, 14), settle(v(t, 0), TextFieldValue(t, TextRange(3, 14))).selection)
    }

    @Test
    fun theTextStoredAndSentIsNeverChangedByShowingIt() {
        // Typing, pasting and picking keep their text as it is: only a cut through a piece changes it.
        val typed = settle(v("hi :smile", 9), v("hi :smile:", 10))
        assertEquals(v("hi :smile:", 10), typed)
        val pasted = settle(v("a ", 2), v("a :pepe-pray: :smile: b", 23))
        assertEquals("a :pepe-pray: :smile: b", pasted.text)
        assertEquals("hi \uD83D\uDE04", shown("hi :smile:"))
    }

    @Test
    fun typingOrPastingOverASelectedEmojiKeepsWhatWasTyped() {
        // The selection goes as a whole, and what was typed over it stays: it is no Backspace.
        val selected = TextFieldValue("a :smile: b", TextRange(2, 9))
        assertEquals(v("a : b", 3), settle(selected, v("a : b", 3)))
        assertEquals(v("a :smi b", 6), settle(selected, v("a :smi b", 6)))
        assertEquals(v("a :pepe b", 7), settle(TextFieldValue("a :pepe-pray: b", TextRange(2, 13)), v("a :pepe b", 7)))
    }

    @Test
    fun aBackspaceThatJoinsANewEmojiLeavesTheCursorAtItsEdge() {
        // ":x:" is a server's emoji: Backspace after it takes it whole, and what is left is ":smile:".
        val customX = { name: String -> name == "x" }
        val old = v("::x:smile:", 4)
        val gone = BoxEmoji.settle(old, v("::xsmile:", 3), BoxEmoji.pieces(old.text, standard::get, customX)) { BoxEmoji.pieces(it, standard::get, customX) }
        assertEquals(":smile:", gone.text)
        assertTrue("the cursor at an edge of :smile:, not inside it", gone.selection == TextRange(0) || gone.selection == TextRange(7))
        // The same through Delete just before it.
        val before = v("::x:smile:", 1)
        val deleted = BoxEmoji.settle(before, v(":x:smile:", 1), BoxEmoji.pieces(before.text, standard::get, customX)) { BoxEmoji.pieces(it, standard::get, customX) }
        assertEquals(":smile:", deleted.text)
        assertTrue(deleted.selection == TextRange(0) || deleted.selection == TextRange(7))
    }

    /**
     * What the keyboard's cursor updates do with a composing region: they take room for the shown
     * characters from where its start is shown to where its end is shown, and look up each of its
     * places in the text there. True when every place falls inside that room.
     */
    private fun composingBoundsFit(value: TextFieldValue, s: BoxShape = shape(value.text)): Boolean {
        val c = value.composition ?: return true
        if (c.min < 0 || c.min >= c.max) return true
        val from = s.originalToTransformed(c.min)
        val size = (s.originalToTransformed(c.max) - from) * 4
        for (o in c.min until c.max) {
            val i = 4 * (s.originalToTransformed(o) - from)
            if (i < 0 || i + 3 >= size) return false
        }
        return true
    }

    @Test
    fun aComposingRegionNeverEndsInsideAnEmoji() {
        val t = "hi :pepe-pray: x"
        // The keyboard composing "pray" inside :pepe-pray: : the region is let go.
        val inside = settle(v(t, 14), TextFieldValue(t, TextRange(14), composition = TextRange(9, 13)))
        assertTrue(composingBoundsFit(inside))
        assertEquals(null, inside.composition)
        assertEquals(TextRange(14), inside.selection)
        // A region over whole emoji, or beside them, stays.
        val whole = TextFieldValue(t, TextRange(14), composition = TextRange(3, 14))
        assertEquals(whole, settle(v(t, 14), whole))
        val rnd = Random(23)
        val parts = listOf(":smile:", ":pepe-pray:", ":flag-fr:", ":nope:", ":smile", ":", "::", "pray", "\uD83D\uDE00", "e\u0301", " ", "\n", "x", "`")
        repeat(20000) {
            val oldText = buildString { repeat(rnd.nextInt(0, 8)) { append(parts[rnd.nextInt(parts.size)]) } }
            fun range(len: Int): TextRange { val a = rnd.nextInt(0, len + 1); return if (rnd.nextBoolean()) TextRange(a) else TextRange(a, rnd.nextInt(0, len + 1)) }
            val old = TextFieldValue(oldText, range(oldText.length))
            val newText = when (rnd.nextInt(4)) {
                0 -> oldText
                1 -> if (oldText.isEmpty()) oldText else oldText.removeRange(rnd.nextInt(oldText.length).let { a -> a..minOf(oldText.length - 1, a + rnd.nextInt(3)) })
                2 -> rnd.nextInt(oldText.length + 1).let { a -> oldText.substring(0, a) + parts[rnd.nextInt(parts.size)] + oldText.substring(a) }
                else -> oldText + parts[rnd.nextInt(parts.size)]
            }
            val cursor = range(newText.length)
            val composition = if (rnd.nextInt(4) == 0) null else TextRange(rnd.nextInt(newText.length + 1)).let { a -> TextRange(a.start, rnd.nextInt(a.start, newText.length + 1)) }
            val out = settle(old, TextFieldValue(newText, cursor, composition))
            assertTrue("composing ${out.composition} on \"${out.text}\" from \"$oldText\"", composingBoundsFit(out))
            out.composition?.let { c -> assertTrue(c.max <= out.text.length && pieces(out.text).none { p -> p.start < c.max && c.max < p.end }) }
        }
    }

    private fun within(at: Int, pieces: List<BoxPiece>) = pieces.firstOrNull { it.start < at && at < it.end }

    @Test
    fun emojiArrivingWithoutAKeystrokeSettleTheBoxOnce() {
        // A draft holding :pepe-pray: is back before the server's emoji are, and the keyboard is composing "pray".
        val t = "hi :pepe-pray: x"
        val arrived = pieces(t)
        val composing = TextFieldValue(t, TextRange(14), composition = TextRange(9, 13))
        val settled = BoxEmoji.settleOnNewPieces(composing, arrived)
        assertEquals(TextFieldValue(t, TextRange(14)), settled)
        assertTrue("left as it was, the region would overflow", !composingBoundsFit(composing))
        // A cursor inside goes to the nearer edge, a selection takes the whole piece.
        assertEquals(TextRange(14), BoxEmoji.settleOnNewPieces(v(t, 9), arrived).selection)
        assertEquals(TextRange(3), BoxEmoji.settleOnNewPieces(v(t, 5), arrived).selection)
        assertEquals(TextRange(16, 3), BoxEmoji.settleOnNewPieces(TextFieldValue(t, TextRange(16, 7)), arrived).selection)
        // With nothing around a piece, the value is given back as it is.
        val beside = TextFieldValue(t, TextRange(16), composition = TextRange(15, 16))
        assertSame(beside, BoxEmoji.settleOnNewPieces(beside, arrived))
        assertSame(settled, BoxEmoji.settleOnNewPieces(settled, arrived))

        val rnd = Random(37)
        val parts = listOf(":smile:", ":pepe-pray:", ":party_parrot:", ":smile_big:", ":nope:", ":pepe", "pray:", ":", "::", "`", "\uD83D\uDE00", "e\u0301", " ", "\n", "x")
        val sets = listOf(emptySet(), setOf("pepe-pray"), setOf("party_parrot", "smile_big"), customs)
        fun range(len: Int): TextRange { val a = rnd.nextInt(0, len + 1); return if (rnd.nextBoolean()) TextRange(a) else TextRange(a, rnd.nextInt(0, len + 1)) }
        repeat(20000) {
            val text = buildString { repeat(rnd.nextInt(0, 8)) { append(parts[rnd.nextInt(parts.size)]) } }
            val composition = if (rnd.nextInt(4) == 0) null else rnd.nextInt(text.length + 1).let { a -> TextRange(a, rnd.nextInt(a, text.length + 1)) }
            val value = TextFieldValue(text, range(text.length), composition)
            val now = sets[rnd.nextInt(sets.size)]
            val fresh = BoxEmoji.pieces(text, standard::get) { it in now }
            val shapeNow = BoxEmoji.shape(text, fresh, room)
            val out = BoxEmoji.settleOnNewPieces(value, fresh)
            val about = "$value with $now"
            assertEquals(about, text, out.text)
            assertTrue("composing ${out.composition}, $about", composingBoundsFit(out, shapeNow))
            // Each edge strictly inside a piece goes to an edge of it; every other edge stays put.
            val sel = value.selection
            if (sel.collapsed) {
                val p = within(sel.start, fresh)
                if (p == null) assertEquals(about, sel, out.selection) else assertTrue(about, out.selection == TextRange(p.start) || out.selection == TextRange(p.end))
            } else {
                val lo = within(sel.min, fresh)?.start ?: sel.min
                val hi = within(sel.max, fresh)?.end ?: sel.max
                assertEquals(about, if (sel.reversed) TextRange(hi, lo) else TextRange(lo, hi), out.selection)
            }
            val c = value.composition
            val cut = c != null && (within(c.min, fresh) != null || within(c.max, fresh) != null)
            assertEquals(about, if (cut) null else c, out.composition)
            if (sel == out.selection && !cut) assertSame(about, value, out)
            // Settling a settled value changes nothing, so it is never written again.
            assertSame(about, out, BoxEmoji.settleOnNewPieces(out, fresh))
        }
    }

    @Test
    fun anEmojiGoingAwayLeavesNothingToSettle() {
        // A name that stops being an emoji turns its piece back into text and makes no other piece,
        // so a value settled with it is settled without it.
        val rnd = Random(41)
        val parts = listOf(":smile:", ":pepe-pray:", ":party_parrot:", ":smile_big:", ":nope:", ":pepe", ":", "::", "`", "e\u0301", " ", "\n", "x")
        repeat(20000) {
            val text = buildString { repeat(rnd.nextInt(0, 8)) { append(parts[rnd.nextInt(parts.size)]) } }
            val composition = if (rnd.nextInt(4) == 0) null else rnd.nextInt(text.length + 1).let { a -> TextRange(a, rnd.nextInt(a, text.length + 1)) }
            val all = pieces(text)
            val value = BoxEmoji.settleOnNewPieces(TextFieldValue(text, TextRange(rnd.nextInt(text.length + 1), rnd.nextInt(text.length + 1)), composition), all)
            val left = customs.filter { rnd.nextBoolean() }.toSet()
            val fewer = BoxEmoji.pieces(text, standard::get) { it in left }
            assertTrue(all.containsAll(fewer))
            assertSame("$value without some of $customs", value, BoxEmoji.settleOnNewPieces(value, fewer))
            assertTrue(composingBoundsFit(value, BoxEmoji.shape(text, fewer, room)))
        }
    }

    @Test
    fun theBoxSettlesOnceWhenItsPiecesChange() {
        val composer = File(chat, "chat/Composer.kt").readText()
        val shapes = composer.indexOf("val shapes = remember(customs, roomStyle)")
        val once = composer.indexOf("val boxValue = if (piecesSettled[0] === shapes) value else BoxEmoji.settleOnNewPieces(value, shapes.of(value.text).pieces)")
        assertTrue(shapes in 0 until once)
        val effect = composer.substring(once).substringAfter("SideEffect {").substringBefore("\n    }\n")
        assertTrue(effect.contains("piecesSettled[0] = shapes"))
        assertTrue("written back as a change of the box", effect.contains("if (boxValue != value) onBoxChange(boxValue)"))
        val change = composer.substring(composer.indexOf("val onBoxChange: (TextFieldValue) -> Unit = { typed ->"))
        assertTrue(change.substringBefore("\n    }\n").contains("val v = BoxEmoji.settle(value, typed, shapes.of(value.text).pieces) { shapes.of(it).pieces }"))
        val field = composer.substring(composer.indexOf("BasicTextField("))
        assertTrue(field.contains("value = boxValue,\n"))
        assertTrue(field.contains("onValueChange = onBoxChange,\n"))
    }

    @Test
    fun aScreenReaderReadsTheTextAsTyped() {
        // The field's own reading is what is shown; the box replaces it with the text, each emoji by its :name:.
        val composer = File(chat, "chat/Composer.kt").readText()
        val field = composer.substring(composer.indexOf("BasicTextField("))
        val chain = field.substring(field.indexOf("modifier = "), field.indexOf("onPreviewKeyEvent"))
        assertTrue(chain.contains(".semantics { editableText = AnnotatedString(value.text) }"))
        assertEquals("the field's reading is set in one place", 1, Regex("editableText\\s*=").findAll(composer).count())
    }

    @Test
    fun aPictureIsAsLargeAsInMessagesAndCentredOnItsRoomAndLine() {
        // 16 sp at density 2.625 is 42 px: the picture is 1.3 em, 54.6 px, over a room of that width.
        assertEquals(5.46f, BoxEmoji.roomScale(roomWidthPx = 10f, fontPx = 42f), 0.0001f)
        val at = BoxEmoji.pictureAt(left = 100f, right = 154.6f, lineTop = 57.75f, lineBottom = 115.5f, sizePx = 54.6f)
        assertEquals(100f, at.x, 0.0001f)
        assertEquals((57.75f + 115.5f - 54.6f) / 2, at.y, 0.0001f)
    }

    @Test
    fun picturesArePlacedFromTheLeftInBothDirections() {
        // The text's layout gives its rooms from the field's left edge whatever the direction. A
        // Start alignment and Modifier.offset mirror in a right-to-left layout, so the pictures are
        // placed from the left: an absolute top left and an absolute offset.
        val composer = File(chat, "chat/Composer.kt").readText()
        val start = composer.indexOf("private fun BoxScope.BoxPictures(")
        assertTrue("the pictures are children of the box the field is in", start >= 0)
        val pictures = composer.substring(start, composer.indexOf("\n}\n", start))
        assertTrue(pictures.contains("modifier = Modifier.align(AbsoluteAlignment.TopLeft).absoluteOffset {"))
        assertFalse(Regex("[.\\s]offset\\s*\\{").containsMatchIn(pictures))
        assertFalse(pictures.contains("TopStart"))
        assertTrue(pictures.contains("return@absoluteOffset IntOffset(0, -100_000)"))
        // The field fills that box, so the box's left edge is the field's, and both scroll as one.
        val scrolled = composer.substring(composer.indexOf(".heightIn(max = boxMaxHeight).verticalScroll(boxScroll)) {"))
        val inside = scrolled.substring(0, scrolled.indexOf("SendCluster("))
        assertTrue(inside.contains("modifier = Modifier.fillMaxWidth().focusRequester(focus)"))
        assertTrue(inside.contains("BoxPictures(shape.pictures, boxLayout, customs, boxStyle.fontSize)"))
        assertTrue(inside.indexOf("BasicTextField(") < inside.indexOf("BoxPictures("))
    }

    private val chat = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui") }.first { it.isDirectory }

    @Test
    fun theBoxShowsItsEmojiAndTheCardNoLongerPreviewsTheMessage() {
        val composer = File(chat, "chat/Composer.kt").readText()
        assertTrue(composer.contains("visualTransformation = boxEmoji,"))
        assertTrue(composer.contains("val v = BoxEmoji.settle(value, typed, shapes.of(value.text).pieces) { shapes.of(it).pieces }"))
        assertTrue("the box scrolls itself, so its pictures scroll with it", composer.contains(".heightIn(max = boxMaxHeight).verticalScroll(boxScroll)"))
        assertTrue(!composer.contains("maxLines = 8,"))
        val picker = File(chat, "picker/ExpressionPicker.kt").readText()
        val popup = picker.substring(picker.indexOf("fun CustomEmojiPopup("))
        assertTrue(!popup.substringBefore("private fun").contains("MarkdownText("))
        assertTrue(!popup.substringBefore(")").contains("draft"))
        val features = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "docs/FEATURES.md") }.first { it.isFile }.readText().replace(Regex("\\s*\\n\\s*"), " ")
        assertTrue(features.contains("The emoji button floats the server's custom emoji just above the box, whether the box is empty or not (the keyboard already has the standard ones); while you type it merges into the send button"))
        assertTrue(features.contains("In the box, an emoji's `:name:` shows as the emoji itself, a server's custom emoji as its picture, as soon as its closing colon is there; the message still sends the name, so every Mattermost app shows it"))
        assertTrue(!features.contains("with a live preview of the message"))
    }
}
