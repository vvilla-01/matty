package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.ui.theme.Matty

/** The space between two parts of the week. */
private val WEEK_GAP = 4.dp

/** What a finger needs. In a large text size a part grows with the words in it. */
private val PART_HEIGHT = 48.dp

/**
 * The week to press in Your free times: a row for every day, with its morning, its afternoon and its
 * evening. One pressed says "Free", in words as well as in colour. One that is free for some of it,
 * from exact times or from hours an older app saved, is filled for that much and says from when, or
 * until when. The name of a day presses all of it, and the name of a part presses it on every day.
 */
@Composable
internal fun WeekToPress(week: FreeWeek, enabled: Boolean, modifier: Modifier = Modifier, onPress: (List<WeekPart>) -> Unit) {
    val days = remember { weekDays() }
    val shown = remember(week) { days.map { day -> DayPart.entries.map { week.part(WeekPart(day.number, it)) } } }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val name = MaterialTheme.typography.labelLarge
    // Without the letter spacing of a label: the room is a third of what a phone has left.
    val small = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp)
    val times = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    BoxWithConstraints(modifier) {
        val side = with(density) { days.maxOf { measurer.measure(it.short, name).size.width }.toDp() + 14.dp }.coerceAtLeast(PART_HEIGHT)
        val room = with(density) { ((maxWidth - side - WEEK_GAP * 3) / 3 - 6.dp).toPx() }
        val heads = remember(room, name, density, measurer) { fitting(DayPart.entries.map { it.name }, name, measurer, room, breaking = false) }
        val hours = remember(room, times, density, measurer) { fitting(DayPart.entries.map(::partTimes), times, measurer, room, breaking = false) }
        val free = remember(room, name, density, measurer) { fitting(listOf("Free"), name, measurer, room, breaking = false).style }
        val some = remember(shown, room, small, density, measurer) { fitting(shown.flatten().filter { !it.all }.map(::partWords).distinct(), small, measurer, room) }
        val high = with(density) { maxOf(some.style.lineHeight.toDp() * some.lines, free.lineHeight.toDp()) + 12.dp }.coerceAtLeast(PART_HEIGHT)
        Column(verticalArrangement = Arrangement.spacedBy(WEEK_GAP)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(WEEK_GAP)) {
                Spacer(Modifier.width(side))
                DayPart.entries.forEachIndexed { i, part ->
                    PressName("Every ${part.name.lowercase()}, ${partTimes(part)}", shown.all { it[i].all }, enabled, Modifier.weight(1f).heightIn(min = PART_HEIGHT), { onPress(days.map { WeekPart(it.number, part) }) }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(part.name, style = heads.style, color = Matty.colors.text, maxLines = 1, softWrap = false)
                            Text(hours.words[i], style = hours.style, color = Matty.colors.textSecondary, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            days.forEachIndexed { row, day ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(WEEK_GAP)) {
                    PressName("All of ${day.name}", shown[row].all { it.all }, enabled, Modifier.width(side).height(high), { onPress(DayPart.entries.map { WeekPart(day.number, it) }) }, Alignment.CenterStart) {
                        Text(day.short, style = name, color = Matty.colors.text, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 4.dp))
                    }
                    DayPart.entries.forEachIndexed { i, part ->
                        val at = shown[row][i]
                        val words = partWords(at)
                        Part(at, "${day.name} ${part.name.lowercase()}", words, if (at.all) words else some.broken(words), if (at.all) free else some.style, enabled, Modifier.weight(1f).height(high)) { onPress(listOf(WeekPart(day.number, part))) }
                    }
                }
            }
        }
    }
}

/** The name of a day or of a part, which presses all there is of it: [said] is what that is. */
@Composable
private fun PressName(said: String, all: Boolean, enabled: Boolean, modifier: Modifier, onPress: () -> Unit, align: Alignment = Alignment.Center, content: @Composable () -> Unit) = Box(
    modifier.clip(Matty.RowShape).clickable(enabled = enabled, onClickLabel = if (all) "clear" else "mark as free", role = Role.Button, onClick = onPress).semantics { contentDescription = said },
    contentAlignment = align,
) { Box(Modifier.clearAndSetSemantics {}) { content() } }

/** One part of a day: [words] are what it says, and [shown] the same as it has room for them. */
@Composable
private fun Part(at: PartFree, name: String, words: String, shown: String, style: TextStyle, enabled: Boolean, modifier: Modifier, onPress: () -> Unit) {
    val c = Matty.colors
    val some = !at.all && !at.none
    val ground by animateColorAsState(if (at.all) c.accent else c.card, label = "part")
    Box(
        modifier.clip(Matty.RowShape).background(ground)
            .drawBehind {
                if (some) at.spans.forEach { (from, to) ->
                    val start = if (layoutDirection == LayoutDirection.Rtl) 1 - to else from
                    drawRect(c.accent.copy(alpha = 0.4f), Offset(size.width * start, 0f), Size(size.width * (to - from), size.height))
                }
            }
            .border(1.dp, if (at.all) c.accent else if (some) c.accent.copy(alpha = 0.6f) else c.rim, Matty.RowShape)
            .triStateToggleable(if (at.all) ToggleableState.On else if (some) ToggleableState.Indeterminate else ToggleableState.Off, enabled = enabled, role = Role.Checkbox, onClick = onPress)
            .semantics { contentDescription = if (some) "$name, $words" else name },
        contentAlignment = Alignment.Center,
    ) {
        Text(shown, style = style, color = if (at.all) c.onAccent else c.text, textAlign = TextAlign.Center, softWrap = false, modifier = Modifier.clearAndSetSemantics {})
    }
}
