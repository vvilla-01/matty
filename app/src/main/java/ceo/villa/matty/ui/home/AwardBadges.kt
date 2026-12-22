package ceo.villa.matty.ui.home

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PersonAward

// The awards somebody shows beside their name, small, wherever that name is: the headers of their
// posts, the member list, their profile, a stream's card. Which they are and what each says is
// the plugin's to know ([PersonAward]); how many of them a line has room for is worked out here.

private val STUD = Color(0xFFF2C94C)
private val STUD_RIM = Color(0xFF102338)

/** One award's picture, with a gold stud on its rim for each step past the last coin there is a picture of. */
@Composable
internal fun AwardPicture(@DrawableRes art: Int, studs: Int, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size)) {
        Image(painterResource(art), null, Modifier.fillMaxSize())
        if (studs > 0) Canvas(Modifier.fillMaxSize()) {
            val k = this.size.width / 128f
            for (i in 0 until studs) {
                val at = Offset((64f + (i - (studs - 1) / 2f) * 18f) * k, 113f * k)
                drawCircle(STUD, 8.5f * k, at)
                drawCircle(STUD_RIM, 8.5f * k, at, style = Stroke(3.5f * k))
            }
        }
    }
}

/** What a screen reader hears of [awards]: each one's own words, in order. */
internal fun awardsSaid(awards: List<PersonAward>): String = awards.map { it.says.trim() }.filter { it.isNotEmpty() }.joinToString(", ")

/** How many of [count] badges, each [size] wide with [gap] between them and [lead] before the first, fit whole in [room]. */
internal fun badgesThatFit(count: Int, room: Int, lead: Int, size: Int, gap: Int): Int =
    if (count <= 0 || size <= 0 || room < lead + size) 0 else minOf(count.toLong(), 1L + (room.toLong() - lead - size) / (size + gap)).toInt()

/**
 * [awards] right after a name, in order, as tall as [size] (in sp, so they grow with the words
 * beside them). They never push the name away: of the room their line has left for them they
 * leave [leaves] (which grows with the text too) for the name or whatever else is still to be
 * laid out, and only as many are drawn as fit whole in the rest, the first ones first. A screen
 * reader hears all of them. Nothing at all for somebody who shows none.
 */
@Composable
internal fun AwardBadges(awards: List<PersonAward>, size: TextUnit, modifier: Modifier = Modifier, leaves: Dp = 0.dp, lead: Dp = 5.dp) {
    if (awards.isEmpty()) return
    val density = LocalDensity.current
    val side = with(density) { size.toDp() }
    val kept = leaves * density.fontScale
    val said = awardsSaid(awards)
    Layout(
        content = { awards.forEach { AwardPicture(it.art, it.studs, side) } },
        modifier = modifier.clearAndSetSemantics { if (said.isNotEmpty()) contentDescription = said },
    ) { parts, constraints ->
        val wide = side.roundToPx()
        val before = lead.roundToPx()
        val between = BADGE_GAP.roundToPx()
        val room = if (constraints.hasBoundedWidth) constraints.maxWidth - kept.roundToPx() else Int.MAX_VALUE
        val placed = parts.take(badgesThatFit(parts.size, room, before, wide, between)).map { it.measure(Constraints.fixed(wide, wide)) }
        val width = if (placed.isEmpty()) 0 else before + placed.size * wide + (placed.size - 1) * between
        layout(constraints.constrainWidth(width), constraints.constrainHeight(if (placed.isEmpty()) 0 else wide)) {
            placed.forEachIndexed { i, p -> p.placeRelative(before + i * (wide + between), 0) }
        }
    }
}

private val BADGE_GAP: Dp = 3.dp
