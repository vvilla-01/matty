package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.chat.ChipOther
import ceo.villa.matty.ui.chat.ChipSelf
import ceo.villa.matty.ui.chat.ChipTag
import ceo.villa.matty.ui.chat.EmojiPicture
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.Mentions
import ceo.villa.matty.ui.chat.buildInline
import ceo.villa.matty.ui.chat.TypicalSpaceEm
import ceo.villa.matty.ui.chat.chipLeftShiftEm
import ceo.villa.matty.ui.chat.chipRoomScale
import ceo.villa.matty.ui.chat.chipRoomSpacing
import ceo.villa.matty.ui.theme.Palette
import ceo.villa.matty.ui.theme.mattyColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MentionChipsTest {
    private val labels = mapOf("itzdave" to "Dave", "vic" to "Vic V", "bob" to "bob", "carol" to "carol", "erin" to "erin")
    private val colors = mattyColors(Palette.Oled, Color(0xFF8AB4FF))

    private object NoActions : ChatActions {
        override fun openUser(userId: String) {}
        override fun openUsername(username: String) {}
        override fun openChannel(channelId: String) {}
        override fun openChannelByName(name: String) {}
        override fun openThread(rootId: String) {}
        override fun openUrl(url: String) {}
        override fun openMedia(url: String, isVideo: Boolean, title: String) {}
        override fun openFile(file: FileInfo) {}
        override fun search(terms: String) {}
        override fun openPlugin(pluginId: String, args: Map<String, String>) {}
        override fun messageUser(userId: String) {}
    }

    private fun build(message: String, me: String = "vic", spaceEm: Float = TypicalSpaceEm): AnnotatedString {
        val inlines = Markdown.parseInlines(message)
        val drawn = Mentions.names(inlines).associateWith { Mentions.drawn(it, labels) }
        return buildInline(inlines, colors, me, emptyMap(), NoActions, edited = false, mentions = drawn, spaceEm = spaceEm).first
    }

    /** Each chip as the words it covers and whose colours it takes. */
    private fun chips(s: AnnotatedString) = s.getStringAnnotations(ChipTag, 0, s.length).map { s.text.substring(it.start, it.end) to it.item }

    @Test fun somebodyKnownAndEverybodyAreChips() {
        assertEquals(listOf("@Dave" to ChipOther, "@here" to ChipSelf), chips(build("hey @itzdave and @here")))
        // Their own mention keeps its own colours, as a chip too.
        assertEquals(listOf("@Vic V" to ChipSelf), chips(build("ping @vic")))
        // The rest of the token after a known name stays outside the chip.
        assertEquals(listOf("@Dave" to ChipOther), chips(build("@itzdave.thanks")))
    }

    @Test fun aNameNobodyHasIsTextWithItsTapAndNoChip() {
        val s = build("ask @nobody about it")
        assertEquals(emptyList(), chips(s))
        assertEquals("ask @nobody about it", s.text)
        val tap = s.getLinkAnnotations(0, s.length).single()
        assertEquals("mention", (tap.item as LinkAnnotation.Clickable).tag)
        assertEquals("@nobody", s.text.substring(tap.start, tap.end))
    }

    @Test fun theWordsAndWhatIsCopiedAreUnchanged() {
        assertEquals("hey @Dave, and @here", build("hey @itzdave, and @here").text)
        assertEquals("@Dave said hi", build("@itzdave said hi").text)
        // Bold, italics and a link around a mention keep their words, and its chip.
        val s = build("**@itzdave** _see @here_ [@itzdave](https://example.com)")
        assertEquals("@Dave see @here @Dave", s.text)
        assertEquals(listOf("@Dave" to ChipOther, "@here" to ChipSelf, "@Dave" to ChipOther), chips(s))
    }

    /** Each character given room beside a chip: its index, and how: "scale" or "spacing". */
    private fun room(s: AnnotatedString) = s.spanStyles.mapNotNull { r ->
        when {
            r.item.textGeometricTransform != null -> Triple(r.start, "scale", r.item.textGeometricTransform!!.scaleX)
            r.item.letterSpacing.isEm -> Triple(r.start, "spacing", r.item.letterSpacing.value)
            else -> null
        }
    }.sortedBy { it.first }

    @Test fun aSpaceBesideAChipIsWidenedBySpacelessScale() {
        // "hey @Bob, ok": the space before the chip is scaled wider, the comma after it spaced.
        val s = build("hey @bob, ok")
        val r = room(s)
        assertEquals(listOf(3 to "scale", 8 to "spacing"), r.map { it.first to it.second })
        // The scale adds the room of one chip and a little gap, as a share of a space's own width.
        assertEquals(1f + 0.30f / TypicalSpaceEm, r[0].third, 1e-5f)
        assertEquals(0.60f, r[1].third, 1e-6f)
        // The space carries no letter spacing at all: its advance grows by the scale alone.
        assertTrue(s.spanStyles.none { it.start == 3 && it.item.letterSpacing.isEm })
        // A chip at the very start has nothing before it to widen.
        assertEquals(listOf(4 to "scale"), room(build("@bob hi")).map { it.first to it.second })
        assertTrue(room(build("nobody here")).isEmpty())
    }

    @Test fun theScaleFollowsTheSpacesMeasuredWidth() {
        // A narrower space needs a larger scale for the same added width (in ems of the text).
        val wide = room(build("hey @bob", spaceEm = 0.25f)).single().third
        val narrow = room(build("hey @bob", spaceEm = 0.20f)).single().third
        assertEquals(1f + 0.30f / 0.25f, wide, 1e-5f)
        assertEquals(1f + 0.30f / 0.20f, narrow, 1e-5f)
        assertEquals(0.30f * 1f, (wide - 1f) * 0.25f, 1e-5f)
        assertEquals(0.30f * 1f, (narrow - 1f) * 0.20f, 1e-5f)
    }

    @Test fun oneSpaceBetweenTwoChipsHoldsBothChipsRoom() {
        // "@Bob @Carol": the one space between them borders two chips, so it carries the room of
        // both and the same gap a lone chip leaves before the next word.
        val r = room(build("@bob @carol")).single()
        assertEquals(4 to "scale", r.first to r.second)
        assertEquals(0.55f, chipRoomSpacing(' ', 2), 1e-6f)
        assertEquals(chipRoomScale(2, TypicalSpaceEm), r.third, 1e-6f)
        assertEquals(1f + 0.55f / TypicalSpaceEm, r.third, 1e-5f)
        // A comma between two chips: half of its spacing on each side already holds a chip's room.
        val comma = room(build("@bob,@carol")).single()
        assertEquals(4 to "spacing", comma.first to comma.second)
        assertEquals(0.60f, comma.third, 1e-6f)
    }

    @Test fun theLeftEdgeIsCorrectedOnlyAfterASpacedCharacter() {
        // Android reports the offset after a letter-spaced character without the half of its
        // spacing that follows it: the "@" is that much further right than reported.
        fun shift(message: String, chip: Int): Float {
            val s = build(message)
            val c = s.getStringAnnotations(ChipTag, 0, s.length)[chip]
            return chipLeftShiftEm(s, c.start)
        }
        assertEquals(0.30f, shift("@bob,@carol", 1), 1e-6f)
        assertEquals(0.30f, shift("(@bob)", 0), 1e-6f)
        assertEquals(0.30f, shift("\"@erin\"", 0), 1e-6f)
        // A widened space has no spacing, so nothing to correct; nor at the very start.
        assertEquals(0f, shift("hey @bob", 0), 0f)
        assertEquals(0f, shift("and @erin", 0), 0f)
        assertEquals(0f, shift("@bob @carol", 0), 0f)
        assertEquals(0f, shift("@bob @carol", 1), 0f)
        assertEquals(0f, shift("@bob, @carol", 1), 0f)
        // After a line break the chip starts a line: nothing before it on that line.
        assertEquals(0f, shift("hi\n@bob", 0), 0f)
        // A mark of a script Android never letter-spaces gets no spacing drawn, so none to correct.
        assertEquals(0f, shift("\u0928\u0947@bob", 0), 0f)
    }

    @Test fun aCustomEmojiBeforeAChipNeedsNoCorrection() {
        // A picture is measured as one piece by its own width, never short of its spacing.
        val inlines = Markdown.parseInlines(":pepe:@bob")
        val drawn = Mentions.names(inlines).associateWith { Mentions.drawn(it, labels) }
        val customs = mapOf("pepe" to CustomEmoji(id = "e1", name = "pepe"))
        val s = buildInline(inlines, colors, "vic", customs, NoActions, edited = false, mentions = drawn).first
        val c = s.getStringAnnotations(ChipTag, 0, s.length).single()
        assertEquals(0f, chipLeftShiftEm(s, c.start), 0f)
    }

    /** Each span that gives a chip its room: where it starts and ends. */
    private fun roomRanges(s: AnnotatedString) = s.spanStyles
        .filter { it.item.letterSpacing.isEm || it.item.textGeometricTransform != null }
        .map { it.start to it.end }.sortedBy { it.first }

    private fun shiftBefore(message: String, chip: Int = 0): Float {
        val s = build(message)
        return chipLeftShiftEm(s, s.getStringAnnotations(ChipTag, 0, s.length)[chip].start)
    }

    @Test fun onlyAnOrdinarySpaceInTheTextsOwnFontIsScaled() {
        // A space and a no-break space are as wide as the space that was measured.
        assertEquals(listOf(3 to "scale"), room(build("hey\u00A0@bob")).map { it.first to it.second })
        // Wider or narrower spaces (ideographic, thin, em) are letter-spaced instead.
        for (m in listOf("hey\u3000@bob", "hey\u2009@bob", "hey\u2003@bob")) {
            val r = room(build(m)).single()
            assertEquals(3 to "spacing", r.first to r.second, m)
            assertEquals(0.30f, r.third, 1e-6f)
            assertEquals(0.15f, shiftBefore(m), 1e-6f)
        }
        assertEquals(listOf(4 to "spacing"), room(build("@bob\u3000hi")).map { it.first to it.second })
        // Inline code's thin spaces at its ends are in its monospace font, far wider than the text's space.
        val code = build("`x`@bob")
        assertEquals("\u2009x\u2009@bob", code.text)
        assertEquals(listOf(2 to "spacing"), room(code).map { it.first to it.second })
        // Its spacing is in ems of the code's smaller size, and so is the half that is corrected.
        assertEquals(0.15f * 0.9f, shiftBefore("`x`@bob"), 1e-6f)
        assertEquals(listOf(4 to "spacing"), room(build("@bob`x`")).map { it.first to it.second })
    }

    @Test fun theRoomTakesTheWholeCharacterBesideAChip() {
        assertEquals(listOf(0 to 2), roomRanges(build("\uD83D\uDE4F@bob")))
        assertEquals(listOf(4 to 6), roomRanges(build("@bob\uD83D\uDE4F")))
        // An emoji with its skin tone, with its presentation selector, a letter with its accent.
        assertEquals(listOf(0 to 4), roomRanges(build("\uD83D\uDC4D\uD83C\uDFFD@bob")))
        assertEquals(listOf(0 to 2), roomRanges(build("\u2764\uFE0F@bob")))
        assertEquals(listOf(0 to 2), roomRanges(build("e\u0301@bob")))
        assertEquals(listOf(4 to 6), roomRanges(build("@bob\u2764\uFE0F")))
        // One emoji between two chips is one character with the room of both.
        val between = room(build("@bob\uD83D\uDE4F@carol")).single()
        assertEquals(4 to "spacing", between.first to between.second)
        assertEquals(0.60f, between.third, 1e-6f)
        assertEquals(listOf(4 to 6), roomRanges(build("@bob\uD83D\uDE4F@carol")))
        assertEquals(0.30f, shiftBefore("\uD83D\uDE4F@bob"), 1e-6f)
        assertEquals("\uD83D\uDC4D\uD83C\uDFFD@bob", build("\uD83D\uDC4D\uD83C\uDFFD@bob").text)
    }

    @Test fun aPictureBesideAChipTakesTheRoomInItsOwnWidth() {
        val customs = mapOf("pepe" to CustomEmoji(id = "e1", name = "pepe"))
        fun built(message: String): Pair<AnnotatedString, Set<EmojiPicture>> {
            val inlines = Markdown.parseInlines(message)
            val drawn = Mentions.names(inlines).associateWith { Mentions.drawn(it, labels) }
            return buildInline(inlines, colors, "vic", customs, NoActions, edited = false, mentions = drawn)
        }
        val room = 0.30f
        val cases = mapOf(
            ":pepe:@bob" to EmojiPicture("pepe", 0f, room),
            "@bob:pepe:" to EmojiPicture("pepe", room, 0f),
            "@bob:pepe:@carol" to EmojiPicture("pepe", room, room),
            "hi :pepe: @bob" to EmojiPicture("pepe"),
        )
        for ((message, picture) in cases) {
            val (s, pictures) = built(message)
            val placeholder = s.getStringAnnotations("androidx.compose.foundation.text.inlineContent", 0, s.length).single()
            // Android measures a picture once for each styled piece of its text: no style may
            // start or end inside it, or its width is counted twice.
            for (r in s.spanStyles) {
                assertTrue(r.start !in placeholder.start + 1 until placeholder.end, "$message: $r")
                assertTrue(r.end !in placeholder.start + 1 until placeholder.end, "$message: $r")
            }
            assertTrue(roomRanges(s).none { it.first < placeholder.end && it.second > placeholder.start }, message)
            assertEquals(setOf(picture), pictures, message)
            assertEquals(picture.id, placeholder.item, message)
            assertEquals(message, s.text)
        }
        assertEquals("ce:pepe", EmojiPicture("pepe").id)
        // The chip after a picture starts where the picture's whole width ends: nothing to correct.
        val (s) = built(":pepe:@bob")
        assertEquals(0f, chipLeftShiftEm(s, s.getStringAnnotations(ChipTag, 0, s.length).single().start), 0f)
    }

    @Test fun theWordsStayTheSameWhereverTheRoomGoes() {
        for (m in listOf("hey @bob", "and @erin", "@bob @carol", "@bob, @carol", "@bob,@carol", "(@bob)", "\"@erin\"", "@bob"))
            assertEquals(m, build(m).text)
    }
}
