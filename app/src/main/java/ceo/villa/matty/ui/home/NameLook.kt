package ceo.villa.matty.ui.home

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.data.api.User
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.isDarkSurface

// What a person's level and chosen look do to the places their name is shown: the member list's
// rows and the headers of their posts. The rules are pure, so a JVM test holds every one.

/** The words on a row that has a surface of its own: white on a dark one, near black on a light one. */
internal val ROW_TEXT_ON_LIGHT = Color(0xFF111114)

/** White or [ROW_TEXT_ON_LIGHT], whichever [surface] takes by the looks' one rule; for a look the server sent no `text` with. */
internal fun neutralOn(surface: Color): Color = if (isDarkSurface(surface)) Color.White else ROW_TEXT_ON_LIGHT

/** The chosen name colour for [surface] (dark or light by [isDarkSurface]); null when none was chosen. */
internal fun chosenName(look: PersonLook?, surface: Color): Color? =
    look?.let { if (isDarkSurface(surface)) it.nameOnDark else it.nameOnLight }

/**
 * The colours of a member row's words. [name] the name; [second] the line under it; [words], on
 * a row with a surface of its own, what the status line's red words, the Lv chip and BotTag are
 * drawn in (null: their own colours). [dimRow]: an offline row is dimmed whole; on a row with a
 * surface of its own only the picture is, so its words keep the contrast the server checked.
 */
internal data class RowColors(val name: Color, val second: Color, val words: Color?, val dimRow: Boolean)

/**
 * A member row's colours for somebody with [look] (null for none), for a reader with colorful
 * names on or off ([colorful]): with them on, a name with nothing chosen is in its handed-out
 * colour ([handedOut]), off it is [title]. A row with a background or a picture draws every word
 * in the server's `text` for it, but a chosen name with colorful names on, which is drawn in its
 * colour for that surface (the background, or black under a picture's scrim). Without either the
 * row is on the list's own [surface].
 */
internal fun memberRowColors(look: PersonLook?, colorful: Boolean, handedOut: Color, title: Color, secondary: Color, surface: Color): RowColors {
    if (look == null || !look.surfaced) {
        val name = if (colorful) chosenName(look, surface) ?: handedOut else title
        return RowColors(name, secondary, null, dimRow = true)
    }
    val own = look.background ?: Color.Black
    val text = look.text ?: neutralOn(own)
    val name = if (colorful) chosenName(look, own) ?: text else text
    return RowColors(name, text, text, dimRow = false)
}

/**
 * The colour of a post header's name: with colorful names on, the author's chosen colour for the
 * chat's [background], else the handed-out one; with them off (or a post under another name,
 * [renamed]), [title].
 */
internal fun headerNameColor(look: PersonLook?, colorful: Boolean, renamed: Boolean, handedOut: Color, title: Color, background: Color): Color =
    if (!colorful || renamed) title else chosenName(look, background) ?: handedOut

/**
 * The fill and the words of the main button on somebody's profile in their accent, for a theme
 * that is [dark] or not: the accent made for dark surfaces with black words, or the one for
 * light surfaces with white words (each reads at least 5.4:1 that way). Null with no accent.
 */
internal fun accentButton(look: PersonLook?, dark: Boolean): Pair<Color, Color>? =
    if (dark) look?.accentOnDark?.let { it to Color.Black } else look?.accentOnLight?.let { it to Color.White }

/** Whether [user] is a guest account: guests earn no XP and have no level. */
internal fun isGuest(user: User?): Boolean = user?.roles?.split(' ')?.contains("system_guest") == true

/**
 * The level shown beside [user]'s name: [level] (0 for somebody not on the list, while levels are
 * on), for a person who is known and is neither a bot nor a guest; null shows none.
 */
internal fun levelShown(level: Int?, user: User?): Int? =
    level?.takeIf { user != null && !user.isBot && !isGuest(user) }

/** "Lv 12", as the chip says it. */
internal fun levelChipText(level: Int): String = "Lv $level"

/**
 * "Lv 12" in a small outlined chip after a name, no taller than the name: in [color], which is the
 * quiet secondary colour, or on a row with a surface of its own that row's words.
 */
@Composable
fun LevelChip(level: Int, color: Color, modifier: Modifier = Modifier) {
    Text(
        levelChipText(level),
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium),
        color = color, maxLines = 1, softWrap = false,
        modifier = modifier.padding(start = 6.dp)
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 0.dp)
            .semantics { contentDescription = "Level $level" },
    )
}

/** The least room a post header's name keeps beside the marks after it. */
internal val HEADER_NAME_LEAST: Dp = 96.dp

/**
 * How a header line [max] wide is shared between a name that would be [nameWidth] wide and the
 * marks after it (the Lv chip, BotTag, status emoji, Live, the time, the pin) that would be
 * [marksWidth]: the name keeps at least [least] (or its own width, when narrower), the marks give
 * way first, and the name has whatever they leave. Returns the name's width and the marks'.
 */
internal fun nameRoom(max: Int, nameWidth: Int, marksWidth: Int, least: Int): Pair<Int, Int> {
    val keep = minOf(nameWidth, least).coerceAtLeast(0)
    val marks = minOf(marksWidth, (max - keep).coerceAtLeast(0))
    val name = minOf(nameWidth, (max - marks).coerceAtLeast(0))
    return name to marks
}

/**
 * A post header's line: [name], then [marks] right after it, shared by [nameRoom] so the name
 * keeps [HEADER_NAME_LEAST]. Both are centred on the line.
 */
@Composable
internal fun HeaderLine(name: @Composable () -> Unit, marks: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Layout(contents = listOf(name, marks), modifier = modifier) { (nameParts, markParts), constraints ->
        val max = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE / 2
        val n = nameParts.firstOrNull()
        val m = markParts.firstOrNull()
        val least = HEADER_NAME_LEAST.roundToPx()
        val nameWants = n?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
        val keep = minOf(nameWants, least)
        val marksPlaced = m?.measure(Constraints(maxWidth = (max - keep).coerceAtLeast(0)))
        val (nameWidth, _) = nameRoom(max, nameWants, marksPlaced?.width ?: 0, least)
        val namePlaced = n?.measure(Constraints(maxWidth = nameWidth.coerceAtLeast(0)))
        val height = maxOf(namePlaced?.height ?: 0, marksPlaced?.height ?: 0)
        val width = (namePlaced?.width ?: 0) + (marksPlaced?.width ?: 0)
        layout(width.coerceIn(constraints.minWidth, maxOf(constraints.minWidth, max)), height.coerceAtLeast(constraints.minHeight)) {
            namePlaced?.placeRelative(0, (height - namePlaced.height) / 2)
            marksPlaced?.placeRelative(namePlaced?.width ?: 0, (height - marksPlaced.height) / 2)
        }
    }
}
