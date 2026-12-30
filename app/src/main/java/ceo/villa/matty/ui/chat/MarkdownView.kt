package ceo.villa.matty.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostImage
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.LocalActions
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.components.leftBar
import ceo.villa.matty.ui.theme.MattyColors
import coil3.compose.AsyncImage
import java.text.BreakIterator
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Renders Mattermost markdown natively. Emoji are drawn large when [sizeFrom] is only emoji: the
 * text itself, or the whole message when [text] is a part of it, so a part is drawn at the size
 * the whole message would have. [images] are the sizes the server measured of a message's pictures;
 * without them (a channel's header, a dialog) the text is no message, and a picture among its words
 * stays a link.
 */
@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = Matty.colors.text,
    images: Map<String, PostImage>? = null,
    edited: Boolean = false,
    sizeFrom: String = text,
) {
    val repo = LocalRepo.current
    val apart = rememberApart(images)
    val blocks = remember(text, apart) { Markdown.parse(text, apart) }
    val customs by repo.customEmojis.collectAsState()
    val jumbo = remember(sizeFrom, customs.size) { EmojiStore.isEmojiOnly(sizeFrom, customs.keys) }
    val baseStyle = if (jumbo) style.copy(fontSize = 34.sp, lineHeight = 42.sp) else style
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        blocks.forEachIndexed { idx, b ->
            MdBlockView(b, baseStyle, color, images.orEmpty(), edited = edited && idx == blocks.lastIndex)
        }
        if (edited && blocks.lastOrNull() !is MdBlock.Paragraph) {
            Text("(edited)", style = MaterialTheme.typography.labelSmall, color = Matty.colors.textTertiary)
        }
    }
}

@Composable
private fun MdBlockView(b: MdBlock, style: TextStyle, color: Color, images: Map<String, PostImage>, edited: Boolean) {
    val c = Matty.colors
    when (b) {
        is MdBlock.Paragraph -> InlineText(b.inlines, style, color, edited)
        is MdBlock.Heading -> {
            val size = when (b.level) { 1 -> 24.sp; 2 -> 21.sp; 3 -> 19.sp; else -> 17.sp }
            InlineText(b.inlines, style.copy(fontSize = size, lineHeight = size * 1.25f, fontWeight = FontWeight.Bold), c.title, edited)
        }
        is MdBlock.Code -> CodeBlock(b)
        is MdBlock.Quote -> Row(Modifier.leftBar(c.selected)) {
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                b.blocks.forEach { MdBlockView(it, style, color, images, false) }
            }
        }
        is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            b.items.forEachIndexed { idx, item ->
                Row {
                    val t = b.tasks.getOrNull(idx)
                    when {
                        t != null -> Icon(if (t) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null,
                            tint = if (t) c.accent else c.textSecondary, modifier = Modifier.padding(top = 2.dp, end = 6.dp).size(18.dp))
                        b.ordered -> Text("${b.start + idx}.", style = style, color = c.textSecondary, modifier = Modifier.widthIn(min = 22.dp).padding(end = 4.dp))
                        else -> Text("•", style = style, color = c.textSecondary, modifier = Modifier.padding(start = 4.dp, end = 8.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { item.forEach { MdBlockView(it, style, color, images, false) } }
                }
            }
        }
        is MdBlock.Table -> TableBlock(b, style, color)
        is MdBlock.Image -> PostMediaImage(b.url, images, alt = b.alt, link = b.link, size = b.size)
        MdBlock.Rule -> HorizontalDivider(color = c.divider, modifier = Modifier.padding(vertical = 6.dp))
    }
}

@Composable
private fun InlineText(
    inlines: List<MdInline>, style: TextStyle, color: Color, edited: Boolean, maxLines: Int = Int.MAX_VALUE, modifier: Modifier = Modifier, interactive: Boolean = true,
    lit: Boolean = true, ownGround: Boolean = false,
) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val colors = Matty.colors
    val me by repo.me.collectAsState()
    val customs by repo.customEmojis.collectAsState()
    val myName = me?.username.orEmpty()
    // Only this text's own mentions are looked up, and it is rebuilt only when what they draw
    // changes, not whenever anybody the app knows changes.
    val names = remember(inlines) { Mentions.names(inlines) }
    val labels = repo.mentionLabels.collectAsState()
    val drawn by remember(names, labels) {
        derivedStateOf(structuralEqualityPolicy()) { names.associateWith { Mentions.drawn(it, labels.value) } }
    }
    val fontPx = with(LocalDensity.current) { (if (style.fontSize.isSp) style.fontSize else 16.sp).toPx() }
    val spaceEm = spaceEm(style, fontPx)
    val ink = if (ownGround) color else null
    val built = remember(inlines, myName, customs, colors, edited, interactive, drawn, spaceEm, lit, ink) {
        buildInline(inlines, colors, myName, customs, actions, edited, interactive, drawn, spaceEm, lit, ink)
    }
    val inline = remember(built.second, customs) {
        built.second.associate { p ->
            val room = p.roomBefore + p.roomAfter
            p.id to InlineTextContent(Placeholder((1.3f + room).em, 1.3.em, PlaceholderVerticalAlign.TextCenter)) {
                val em = customs[p.name]
                val url = em?.let { repo.client.customEmojiUrl(it.id) }
                if (url != null && room == 0f) AsyncImage(model = url, contentDescription = ":${p.name}:", modifier = Modifier.fillMaxWidth())
                // The picture keeps its square; the room of a chip beside it stays empty on that chip's side.
                else if (url != null) Box(Modifier.fillMaxSize(), contentAlignment = when {
                    p.roomAfter == 0f -> Alignment.CenterEnd
                    p.roomBefore == 0f -> Alignment.CenterStart
                    else -> Alignment.Center
                }) {
                    AsyncImage(model = url, contentDescription = ":${p.name}:", modifier = Modifier.fillMaxHeight().aspectRatio(1f))
                }
            }
        }
    }
    // Mention chips: rounded shapes behind their words, from where the words were laid out. They
    // are worked out once per layout and only drawn after that, so scrolling costs nothing new.
    val chips = remember(built.first) { built.first.getStringAnnotations(ChipTag, 0, built.first.length) }
    var boxes by remember { mutableStateOf(emptyList<ChipBox>()) }
    val chipOther = colors.accent.copy(alpha = 0.14f)
    val chipSelf = colors.away.copy(alpha = 0.28f)
    // Where each web link goes, for a long press on it; the layout it was found in is kept
    // aside, not as state, so a new layout never recomposes anything.
    val hrefs = remember(built.first) { built.first.getStringAnnotations(LinkUrlTag, 0, built.first.length) }
    val laidOut = remember { arrayOfNulls<TextLayoutResult>(1) }
    val haptics = LocalHapticFeedback.current
    val withChips = if (chips.isEmpty()) modifier else modifier.drawBehind {
        val corner = CornerRadius(6.dp.toPx())
        for (b in boxes) drawRoundRect(b.color, b.topLeft, b.size, corner)
    }
    Text(built.first, style = style, color = color, inlineContent = inline, maxLines = maxLines,
        overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        onTextLayout = { layout ->
            laidOut[0] = layout
            if (chips.isNotEmpty()) boxes = chipBoxes(layout, chips, fontPx, chipOther, chipSelf)
        },
        modifier = if (hrefs.isEmpty()) withChips else withChips.pointerInput(hrefs) {
            // A long press on a link shows where it goes (to copy, or open). It is watched
            // before the link sees it, so the link's own tap doesn't follow when the finger lifts;
            // a tap, or a press that moves (a scroll), is left to the link and the list.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val layout = laidOut[0] ?: return@awaitEachGesture
                val href = linkAt(layout, hrefs, down.position) ?: return@awaitEachGesture
                val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed || change.isConsumed) break
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    }
                    true
                }
                if (ended != null) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                actions.showLink(href)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            }
        })
}

/** Where the web link under [position] goes, if one is there (and not merely the nearest character on another line). */
private fun linkAt(layout: TextLayoutResult, hrefs: List<AnnotatedString.Range<String>>, position: Offset): String? {
    val line = layout.getLineForVerticalPosition(position.y)
    if (position.y < layout.getLineTop(line) || position.y > layout.getLineBottom(line)) return null
    if (position.x < layout.getLineLeft(line) || position.x > layout.getLineRight(line)) return null
    val at = layout.getOffsetForPosition(position)
    return hrefs.firstOrNull { at >= it.start && at < it.end }?.item
}

/** The annotation that says where a web link goes, for a long press on it. */
internal const val LinkUrlTag = "link-url"

/** The annotation that marks a mention drawn as a chip; its item says whose colours it takes. */
internal const val ChipTag = "mention-chip"
internal const val ChipOther = "other"
internal const val ChipSelf = "self"

/**
 * How many mentions of one paragraph are drawn as chips, and how many of its pieces can be tapped. Each
 * is looked up in the laid out text, which goes over all of the paragraph's pieces every time; past these numbers
 * they keep their words and their colour.
 */
internal const val MOST_CHIPS = 60
internal const val MOST_TAPS = 250

/** How many pictures of a server's own emoji are drawn in one paragraph; the rest are shown as they were typed. */
internal const val MOST_PICTURES = 150

/** The room inside a chip at each end, in ems of its text: about 4dp at the message size. */
private const val ChipRoomEm = 0.25f

/** A space's width in ems in the usual sans-serif fonts, where it has not been measured. */
internal const val TypicalSpaceEm = 0.25f

/** The widths of a space already measured, in ems, for each text style and density. */
private val spaceWidths = ConcurrentHashMap<Any, Float>()

/**
 * A space's own width in [style], in ems of [fontPx], measured once for each style and density.
 * It is measured between two letters, with no letter spacing, so it is the width a space's
 * horizontal scale multiplies.
 */
@Composable
private fun spaceEm(style: TextStyle, fontPx: Float): Float {
    val density = LocalDensity.current
    val fonts = LocalFontFamilyResolver.current
    val direction = LocalLayoutDirection.current
    return remember(style, fontPx, density, fonts, direction) {
        val plain = style.copy(color = Color.Unspecified, letterSpacing = 0.sp)
        spaceWidths.getOrPut(listOf(plain, fontPx, density.density, density.fontScale, direction)) {
            val box = TextMeasurer(fonts, density, direction, cacheSize = 0).measure("x x", plain).getBoundingBox(1)
            if (box.width > 0f && fontPx > 0f) box.width / fontPx else TypicalSpaceEm
        }
    }
}

private class ChipBox(val color: Color, val topLeft: Offset, val size: Size)

/**
 * One rounded box per line each chip touches (a chip broken over two lines is two pieces), from
 * the boxes of its own characters on that line. Vertically it is sized from the line's baseline
 * and the text's size, kept inside the line, so it never changes how tall a line is.
 */
private fun chipBoxes(
    layout: TextLayoutResult, chips: List<AnnotatedString.Range<String>>, font: Float, other: Color, self: Color,
): List<ChipBox> {
    val text = layout.layoutInput.text.text
    val room = font * ChipRoomEm
    val out = ArrayList<ChipBox>(chips.size)
    for (chip in chips) {
        if (chip.start >= chip.end || chip.end > text.length) continue
        val color = if (chip.item == ChipSelf) self else other
        for (line in layout.getLineForOffset(chip.start)..layout.getLineForOffset(chip.end - 1)) {
            val from = maxOf(chip.start, layout.getLineStart(line))
            // Only what the line shows: a line cut short with "…" ends where the ellipsis begins,
            // so a chip in the cut-off part draws nothing and one cut part-way stops before it.
            var to = minOf(chip.end, layout.getLineEnd(line, visibleEnd = true))
            // A name with a space in it, broken there: the space left at the line's end isn't drawn.
            while (to > from && text[to - 1].isWhitespace()) to--
            if (to <= from) continue
            // Every character's own box, not just the first and last: in right-to-left text the
            // "@" can be drawn at one end of the name and its last letter right beside it.
            // The "@" right after a letter-spaced character, on a line all in one direction, is
            // drawn further right than Android reports it: see chipLeftShiftEm.
            val shift = if (from == chip.start && from > layout.getLineStart(line) && oneWayLtr(layout, line))
                chipLeftShiftEm(layout.layoutInput.text, from) * font else 0f
            var left = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            for (i in from until to) {
                val r = layout.getBoundingBox(i)
                val l = if (i == from) r.left + shift else r.left
                if (l < left) left = l
                if (r.right > right) right = r.right
            }
            left -= room
            right += room
            val baseline = layout.getLineBaseline(line)
            val top = maxOf(baseline - 0.9f * font, layout.getLineTop(line))
            val bottom = minOf(baseline + 0.3f * font, layout.getLineBottom(line))
            if (bottom > top) out += ChipBox(color, Offset(left, top), Size(right - left, bottom - top))
        }
    }
    return out
}

/** Whether [line] reads left to right from end to end, with no right-to-left run in it. */
private fun oneWayLtr(layout: TextLayoutResult, line: Int): Boolean {
    val start = layout.getLineStart(line)
    val end = layout.getLineEnd(line)
    if (layout.getParagraphDirection(start) != ResolvedTextDirection.Ltr) return false
    for (i in start until end) if (layout.getBidiRunDirection(i) != ResolvedTextDirection.Ltr) return false
    return true
}

/**
 * How far right of where Android reports it the character at [start] is drawn, in ems of the
 * text, when the character before it is letter-spaced. Android measures the offset at the end of
 * a styled piece of text as if that piece ended the line, and drops the half of the last
 * character's spacing that follows it; drawing keeps it. Positions further on are measured past
 * it and are right. Nothing is dropped after a space widened by its scale, after a custom emoji's
 * picture (its room is in its own width), or after a character of a script Android never
 * letter-spaces.
 */
internal fun chipLeftShiftEm(s: AnnotatedString, start: Int): Float {
    if (start <= 0 || start > s.length) return 0f
    val i = start - 1
    if (!letterSpaced(Character.codePointBefore(s.text, start))) return 0f
    if (s.getStringAnnotations(InlineContentTag, i, start).isNotEmpty()) return 0f
    val over = s.spanStyles.filter { it.start <= i && it.end >= start }
    val spacing = over.lastOrNull { it.item.letterSpacing.isEm } ?: return 0f
    // Spacing in ems is in the character's own size, which inline code makes smaller.
    val size = over.fold(1f) { size, r -> if (r.item.fontSize.isEm) size * r.item.fontSize.value else size }
    return spacing.item.letterSpacing.value / 2 * size
}

/** The annotation Compose marks an inline content's text with (a custom emoji's picture). */
private const val InlineContentTag = "androidx.compose.foundation.text.inlineContent"

/** The scripts Android draws without letter spacing, as their letters join or stack. */
private val unspacedScripts = EnumSet.of(
    Character.UnicodeScript.ARABIC, Character.UnicodeScript.NKO, Character.UnicodeScript.PSALTER_PAHLAVI,
    Character.UnicodeScript.MANDAIC, Character.UnicodeScript.MONGOLIAN, Character.UnicodeScript.PHAGS_PA,
    Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.BENGALI, Character.UnicodeScript.GURMUKHI,
    Character.UnicodeScript.MODI, Character.UnicodeScript.SHARADA, Character.UnicodeScript.SYLOTI_NAGRI,
    Character.UnicodeScript.TIRHUTA, Character.UnicodeScript.OGHAM,
)

private fun letterSpaced(codePoint: Int): Boolean = Character.UnicodeScript.of(codePoint) !in unspacedScripts

/**
 * Makes the room inside each chip's ends from the character just outside it, so the words, and
 * what is copied or read out, stay exactly as they are. That character is taken whole (an emoji
 * with its skin tone, a letter with its accent), never part of it. An ordinary or no-break space
 * in the text's own font is scaled wider ([spaceEm] is its measured width in ems), which draws
 * nothing and keeps every position Android reports right; any other character, other spaces and
 * inline code's space included, is letter-spaced. A custom emoji's picture is left alone, as its
 * room is in its own width (see [pictureRooms]). A chip at the start of a line has nothing there
 * to widen: its room hangs into the margin.
 */
internal fun withChipRoom(s: AnnotatedString, spaceEm: Float = TypicalSpaceEm): AnnotatedString {
    val chips = s.getStringAnnotations(ChipTag, 0, s.length)
    if (chips.isEmpty()) return s
    val text = s.text
    val pictures = s.getStringAnnotations(InlineContentTag, 0, s.length)
    val characters = BreakIterator.getCharacterInstance().apply { setText(text) }
    // Each whole character beside a chip, by where it starts: where it ends, and how many chip
    // ends it borders. One space between two chips ("@alice @bob") has both chips' room drawn into it.
    val ends = HashMap<Int, Int>()
    val sides = HashMap<Int, Int>()
    fun beside(i: Int) {
        val start = if (characters.isBoundary(i)) i else characters.preceding(i)
        val end = characters.following(i)
        // Never a character of a chip itself, nor one that runs into it: its words keep their own spacing.
        if (chips.any { start < it.end && end > it.start }) return
        if (pictures.any { start < it.end && end > it.start }) return
        if (text.substring(start, end).contains('\n')) return
        ends[start] = end
        sides.merge(start, 1, Int::plus)
    }
    for (chip in chips) {
        if (chip.start > 0) beside(chip.start - 1)
        if (chip.end < s.length) beside(chip.end)
    }
    return AnnotatedString.Builder(s).apply {
        for ((start, n) in sides) {
            val end = ends.getValue(start)
            val space = end == start + 1 && (text[start] == ' ' || text[start] == '\u00A0') &&
                s.spanStyles.none { it.start <= start && it.end > start && it.item.fontFamily != null }
            val style = if (space) SpanStyle(textGeometricTransform = TextGeometricTransform(scaleX = chipRoomScale(n, spaceEm)))
            else SpanStyle(letterSpacing = chipRoomSpacing(text[start], n).em)
            addStyle(style, start, end)
        }
    }.toAnnotatedString()
}

/**
 * A server's custom emoji drawn as a picture, with the room, in ems, left empty beside it for a
 * chip that ends just before it ([roomBefore]) or starts just after it ([roomAfter]).
 */
internal data class EmojiPicture(val name: String, val roomBefore: Float = 0f, val roomAfter: Float = 0f) {
    /** The inline content the picture's text is marked with: one for each name and room. */
    val id: String get() = if (roomBefore == 0f && roomAfter == 0f) "ce:$name" else "ce:$name:$roomBefore:$roomAfter"
}

/** The room a picture leaves for a chip beside it: what a letter-spaced character gives one side. */
private val PictureRoomEm = chipRoomSpacing('x', 1) / 2

/**
 * The custom emoji pictures beside a chip in [s], by where their text starts, with the room each
 * leaves for it. A picture's text is measured by Android once for each styled piece of it, so the
 * room cannot be a style on that text: the picture's placeholder is made wider instead.
 */
internal fun pictureRooms(s: AnnotatedString): Map<Int, EmojiPicture> {
    val chips = s.getStringAnnotations(ChipTag, 0, s.length)
    if (chips.isEmpty()) return emptyMap()
    val out = HashMap<Int, EmojiPicture>()
    for (p in s.getStringAnnotations(InlineContentTag, 0, s.length)) {
        val before = chips.any { it.end == p.start }
        val after = chips.any { it.start == p.end }
        if (before || after) out[p.start] = EmojiPicture("", if (before) PictureRoomEm else 0f, if (after) PictureRoomEm else 0f)
    }
    return out
}

/**
 * The width, in ems, added to a character just outside [chips] chip ends. A space's added width
 * and its own width are one gap, which each chip beside it draws its room into: a little more
 * than the room of every chip keeps the gap a lone chip leaves before the next word, also between
 * two chips. Anything else (a comma, a bracket) is letter-spaced, half on each side of it, and
 * each half holds one chip's room and a little gap, so it is the same whether one chip or two
 * are beside it.
 */
internal fun chipRoomSpacing(c: Char, chips: Int): Float =
    if (c.isWhitespace()) chips * ChipRoomEm + 0.05f else 2 * (ChipRoomEm + 0.05f)

/** The horizontal scale that widens a space [spaceEm] wide by the room [chips] chips beside it need. */
internal fun chipRoomScale(chips: Int, spaceEm: Float): Float =
    1f + chipRoomSpacing(' ', chips) / (if (spaceEm > 0f) spaceEm else TypicalSpaceEm)

/**
 * A line of Markdown's inline formatting (bold, italics, code, links, emoji, mentions) where a
 * whole message would be too much: a channel's purpose on the chat's header pill, for one.
 */
@Composable
fun InlineMarkdown(
    text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE,
    /** False where the text sits on something tappable (the header pill): styled, but taps go through. */
    interactive: Boolean = true,
    /** False where a mention calls nobody (a server's own notification): it is not lit up, for the reader either. */
    lit: Boolean = true,
    /** On a ground that isn't the theme's, where its colours may not be readable: everything is written in [color], and a line tells a link. */
    ownGround: Boolean = false,
) {
    val inlines = remember(text) { Markdown.parseInlines(text) }
    InlineText(inlines, style, color, edited = false, maxLines = maxLines, modifier = modifier, interactive = interactive, lit = lit, ownGround = ownGround)
}

internal fun buildInline(
    inlines: List<MdInline>,
    c: MattyColors,
    myName: String,
    customs: Map<String, CustomEmoji>,
    actions: ChatActions,
    edited: Boolean,
    interactive: Boolean = true,
    mentions: Map<String, Mentions.Drawn> = emptyMap(),
    /** A space's own width in ems of the text, which the room beside a chip is scaled from. */
    spaceEm: Float = TypicalSpaceEm,
    /** Whether a mention or a channel is lit up; if not, it is coloured as a link and no more. */
    lit: Boolean = true,
    /** The one colour everything is written in, on a ground that isn't the theme's; null for the theme's own. */
    ink: Color? = null,
): Pair<AnnotatedString, Set<EmojiPicture>> {
    val linkStyle = TextLinkStyles(if (ink != null) SpanStyle(color = ink, textDecoration = TextDecoration.Underline) else SpanStyle(color = c.link))
    val quiet = TextLinkStyles(SpanStyle(color = ink ?: c.link))
    // Their tints are chips drawn behind the words (see InlineText), not a span's square background.
    val mentionStyle = if (lit) TextLinkStyles(SpanStyle(color = c.accent, fontWeight = FontWeight.Medium)) else quiet
    val selfMention = if (lit) TextLinkStyles(SpanStyle(color = c.title, fontWeight = FontWeight.SemiBold)) else quiet
    // Inline `code` in VillaNET's code colours too.
    val code = CodeTheme.of(c.isDark)
    // [rooms]: the room each custom emoji's picture leaves for a chip beside it, by where its text starts.
    fun build(rooms: Map<Int, EmojiPicture>): Pair<AnnotatedString, Set<EmojiPicture>> {
        val customUsed = HashSet<EmojiPicture>()
        var chips = 0
        var taps = 0
        var drawnPictures = 0
        val s = buildAnnotatedString {
            // A link's look without its tap, where the text sits on something tappable of its own.
            fun link(tag: String, styles: TextLinkStyles, onClick: () -> Unit, body: () -> Unit) {
                if (interactive && taps++ < MOST_TAPS) withLink(LinkAnnotation.Clickable(tag, styles) { onClick() }) { body() }
                else withStyle(styles.style ?: SpanStyle()) { body() }
            }
            fun chip(kind: String, body: () -> Unit) {
                if (!lit || chips++ >= MOST_CHIPS) return body()
                pushStringAnnotation(ChipTag, kind)
                body()
                pop()
            }
            // Inside a link's words, an address written there is only words: one tap, the link's own.
            var inLink = false
            fun walk(list: List<MdInline>) {
                for (el in list) when (el) {
                    is MdInline.Text -> append(el.text)
                    is MdInline.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { walk(el.children) }
                    is MdInline.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { walk(el.children) }
                    is MdInline.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { walk(el.children) }
                    is MdInline.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = ink?.copy(alpha = 0.12f) ?: code.inlineBackground, fontSize = 0.9.em, color = ink ?: code.inlineText)) {
                        append(" "); append(el.code); append(" ")
                    }
                    is MdInline.Link -> if (inLink) walk(el.children) else {
                        // Words that are themselves an address of another site than the link's: the
                        // tap asks first, naming where it really goes.
                        val elsewhere = linkTextNamesAnotherHost(shownText(el.children), el.url)
                        val tapped = interactive && taps < MOST_TAPS
                        if (tapped) pushStringAnnotation(LinkUrlTag, el.url)
                        inLink = true
                        link("url", linkStyle, { if (elsewhere != null) actions.confirmUrl(el.url, elsewhere) else actions.openUrl(el.url) }) { walk(el.children) }
                        inLink = false
                        if (tapped) pop()
                    }
                    is MdInline.Mention -> {
                        val special = el.name in Mentions.special
                        // @here/@channel/@all have nobody to open: styled, never a dead tap target.
                        if (special && !lit) { append("@"); append(el.name) }
                        else if (special) chip(ChipSelf) { withStyle(selfMention.style ?: SpanStyle()) { append("@"); append(el.name) } }
                        else {
                            // Somebody known by their name, still opened and told apart as me by username.
                            val d = mentions[el.name] ?: Mentions.Drawn(null, el.name, "")
                            val who = d.username ?: el.name
                            val self = who.equals(myName, true)
                            val styles = if (self) selfMention else mentionStyle
                            val open = { actions.openUsername(who) }
                            // A name nobody has isn't a mention of anybody: its words, in the mention's colour, and no chip.
                            if (d.username == null) link("mention", styles, open) { append("@"); append(d.label) }
                            else chip(if (self) ChipSelf else ChipOther) { link("mention", styles, open) { append("@"); append(d.label) } }
                            append(d.rest)
                        }
                    }
                    // A channel had the mentions' square tint too: a chip like theirs.
                    is MdInline.ChannelLink -> chip(ChipOther) {
                        link("channel", mentionStyle, { actions.openChannelByName(el.name) }) { append("~"); append(el.name) }
                    }
                    is MdInline.Emoji -> {
                        val uni = EmojiStore.unicode(el.name)
                        when {
                            uni != null -> append(uni)
                            customs.containsKey(el.name) && drawnPictures++ < MOST_PICTURES -> {
                                val picture = rooms[length]?.copy(name = el.name) ?: EmojiPicture(el.name)
                                customUsed += picture
                                appendInlineContent(picture.id, ":${el.name}:")
                            }
                            else -> append(":${el.name}:")
                        }
                    }
                    is MdInline.Hashtag -> link("tag", linkStyle, { actions.search("#${el.tag}") }) {
                        append("#"); append(el.tag)
                    }
                    MdInline.LineBreak -> append('\n')
                }
            }
            walk(inlines)
            if (edited) withStyle(SpanStyle(color = c.textTertiary, fontSize = 0.72.em)) { append("  (edited)") }
        }
        return s to customUsed
    }
    // Where the chips are is known only once the text is built: a custom emoji beside one is
    // built again with its room (the text itself is the same both times).
    val plain = build(emptyMap())
    val rooms = pictureRooms(plain.first)
    val (s, pictures) = if (rooms.isEmpty()) plain else build(rooms)
    return withChipRoom(s, spaceEm) to pictures
}

@Composable
private fun CodeBlock(b: MdBlock.Code) {
    val c = Matty.colors
    val t = CodeTheme.of(c.isDark)
    val clipboard = LocalClipboardManager.current
    val shape = RoundedCornerShape(14.dp)
    // VillaNET's code block: near-black inside a thin separator-red line, tokens in its reds.
    Column(Modifier.fillMaxWidth().clip(shape).background(t.background).border(1.dp, t.border, shape)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(b.lang.ifBlank { "code" }, style = MaterialTheme.typography.labelSmall, color = t.label, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(16.dp))
                    .clickable { clipboard.setText(AnnotatedString(b.code)) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.ContentCopy, "Copy code", tint = t.comment, modifier = Modifier.size(16.dp))
            }
        }
        val highlighted = remember(b.code, b.lang, t) { highlightCode(b.code, b.lang, t) }
        Text(
            highlighted,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp),
            color = t.plain,
            softWrap = false,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        )
    }
}

@Composable
private fun TableBlock(b: MdBlock.Table, style: TextStyle, color: Color) {
    val c = Matty.colors
    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(c.well).horizontalScroll(rememberScrollState())) {
        val cols = maxOf(b.header.size, b.rows.maxOfOrNull { it.size } ?: 0)
        Row(Modifier.background(c.pill)) {
            for (i in 0 until cols) Box(Modifier.width(140.dp).padding(8.dp)) {
                b.header.getOrNull(i)?.let { InlineText(it, style.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp), c.title, false) }
            }
        }
        b.rows.forEach { row ->
            Row {
                for (i in 0 until cols) Box(Modifier.width(140.dp).padding(8.dp)) {
                    row.getOrNull(i)?.let { InlineText(it, style.copy(fontSize = 14.sp), color, false) }
                }
            }
        }
    }
}

/** The [words] a reply quotes from [post], for the line above it: all of them, without what [post] quotes itself. */
fun quotedPreview(words: String, post: Post, repo: ChatRepository): String {
    val (own, quoted) = ownAndQuoted(words)
    if (spotifySnippet(words) != null) return plainPreview(post, repo)
    return Markdown.plain(own.ifBlank { quoted }, whole = true) { EmojiStore.unicode(it) }.ifBlank { plainPreview(post, repo) }.let { readable(it, 1_000) }
}

/** One-line plain text for previews, notifications and reply quotes. */
fun plainPreview(post: Post, repo: ChatRepository): String {
    // The card the message is drawn as, not the code behind it.
    spotifySnippet(post.message)?.let { return "${it.kindLabel} on Spotify" }
    val text = Markdown.plain(post.message) { EmojiStore.unicode(it) }
    if (text.isNotBlank()) return text
    val att = post.attachments.firstOrNull()
    if (att != null) return readable(att.fallback.ifBlank { att.title.ifBlank { att.text } }, 1_000)
    val files = post.metadata.files.orEmpty()
    return when {
        files.isEmpty() -> ""
        files.all { it.isImage } -> if (files.size == 1) "Sent an image" else "Sent ${files.size} images"
        else -> "Sent ${files.first().name}"
    }.also { repo.hashCode() }
}
