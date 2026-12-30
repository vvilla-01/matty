package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import java.time.ZoneId

/** How long a time has to rest before it is asked about: a time still being chosen asks nothing. */
private const val ASK_AFTER_MS = 300L

/** From this wide on, the chosen day stands beside the two weeks rather than under them. */
private val SIDE_BY_SIDE = 600.dp

/** How long after a read that failed, or brought only what has passed, the next one is made. */
private const val READ_AGAIN_MS = 5 * 60_000L

/** The space between two days. */
private val DAY_GAP = 4.dp

/** Reads the free times as Plans opens, and again when anybody's hours or plans change, when what was read has passed, when the server answers again, and when the phone is in another time zone. */
@Composable
internal fun KeepFreeTimes(plugin: VillaNetPlugin, snap: VnSnapshot, now: Long, answering: Boolean) {
    val zone = ZoneId.systemDefault()
    val free by plugin.freeTimes.free.collectAsState()
    val none = free == null
    val passed = free?.let { freeTimesPassed(it, now, zone) } == true
    LaunchedEffect(plugin, snap.freeTimes, snap.schedule, answering, zone) { plugin.freeTimes.read() }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(plugin, none, passed, owner) {
        if (none || passed) owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // The first read is the one above.
            if (none) delay(READ_AGAIN_MS)
            while (true) { plugin.freeTimes.read(); delay(READ_AGAIN_MS) }
        }
    }
}

/**
 * On top of Plans: the next two weeks with the best time of each day, what the chosen one means for
 * everybody, and the way to the reader's own hours. Nothing before the first answer, and then it
 * grows into its place: the row it is in is there from the start. Its times are those of [zone], the phone's.
 */
@Composable
internal fun FreeTimesCard(plugin: VillaNetPlugin, host: PluginHost, linked: Boolean, zone: ZoneId) {
    val c = Matty.colors
    val free by plugin.freeTimes.free.collectAsState()
    val me = host.repo.myId
    var chosen by rememberOnPage("free day") { mutableStateOf<String?>(null) }
    AnimatedVisibility(free != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val f = free ?: return@AnimatedVisibility
        val instead = insteadOfDays(f, me)
        MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                    Text("When everyone’s free", style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.semantics { heading() })
                    countingWords(f.people, me).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
                }
                val mine = f.people.any { it.userId == me }
                TextButton(onClick = { host.openPanel(VILLANET_ID, mapOf(HOURS_ARG to "1")) }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(if (mine) "Your hours" else "Add your hours", color = if (mine) c.textSecondary else c.accent)
                }
            }
            if (instead != null) Text(instead, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp))
            else dayShownOf(f, chosen)?.let { day ->
                val best = day.best ?: return@let
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    val about: @Composable (Modifier) -> Unit = { modifier -> ChosenDay(f, best, me, zone, modifier, onPlan = if (linked) { { plugin.plans.planNew(it) } } else null) }
                    if (maxWidth >= SIDE_BY_SIDE) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                        TwoWeeks(f, me, zone, day.date, Modifier.weight(1.2f)) { chosen = it }
                        about(Modifier.weight(1f))
                    } else Column {
                        TwoWeeks(f, me, zone, day.date, Modifier.fillMaxWidth()) { chosen = it }
                        about(Modifier.fillMaxWidth().padding(top = 14.dp))
                    }
                }
            }
        }
    }
}

/** Two rows of seven days from today on, each a choice while it has a good time. */
@Composable
private fun TwoWeeks(free: VnFreeTimes, me: String, zone: ZoneId, chosen: String, modifier: Modifier, onChoose: (String) -> Unit) {
    val c = Matty.colors
    val cells = remember(free, me, zone) { dayCells(free, me) }
    val letters = remember(free) { dayLetters(free) }
    val measurer = rememberTextMeasurer()
    // Without the letter spacing of a label: the room is a seventh of a phone.
    val style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.sp)
    val density = LocalDensity.current
    BoxWithConstraints(modifier) {
        val room = with(density) { ((maxWidth - DAY_GAP * 6) / 7 - 5.dp).toPx() }
        val times = remember(cells, room, style, density, measurer) { fitting(cells.map { shortClock(it.time) }, style, measurer, room) }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(DAY_GAP)) {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(DAY_GAP)) {
                letters.forEach { Text(it, style = style, color = c.textTertiary, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.weight(1f)) }
            }
            cells.indices.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(DAY_GAP)) {
                    week.forEach { i -> Day(cells[i], times.words[i], times.style, times.lines, cells[i].date == chosen, Modifier.weight(1f)) { onChoose(cells[i].date) } }
                }
            }
        }
    }
}

@Composable
private fun Day(cell: DayCell, time: String, timeStyle: TextStyle, timeLines: Int, chosen: Boolean, modifier: Modifier, onChoose: () -> Unit) {
    val c = Matty.colors
    val ground by animateColorAsState(if (chosen) c.accent else if (cell.look == DayLook.Everyone) c.accent.copy(alpha = 0.16f) else c.accent.copy(alpha = 0f), label = "day")
    val rim = if (cell.look == DayLook.Most && !chosen) c.accent.copy(alpha = 0.4f) else Color.Transparent
    val ink = when {
        chosen -> c.onAccent
        cell.look == DayLook.Everyone -> c.accent
        cell.look == DayLook.Most -> c.text
        else -> c.textTertiary
    }
    Column(
        modifier.clip(Matty.RowShape).background(ground).border(1.dp, rim, Matty.RowShape)
            .selectable(chosen, enabled = cell.look != DayLook.None, role = Role.RadioButton, onClick = onChoose)
            .semantics { contentDescription = cell.said }.heightIn(min = 48.dp).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(cell.day, style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1)
            Text(time, style = timeStyle, color = ink, textAlign = TextAlign.Center, minLines = timeLines, maxLines = timeLines, softWrap = false)
        }
    }
}

/** The times under the days, all drawn alike: [words], in [style] and on so many [lines]. */
private class Fitted(val words: List<String>, val style: TextStyle, val lines: Int)

/**
 * [times] in a day's [room]: on one line, a little smaller if that is all it takes; else with AM and PM
 * on a line of their own, and smaller still for a large text size.
 */
private fun fitting(times: List<String>, style: TextStyle, measurer: TextMeasurer, room: Float): Fitted {
    fun fits(words: List<String>) = minOf(1f, room / (words.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0).coerceAtLeast(1))
    fun sized(by: Float) = style.copy(fontSize = style.fontSize * by, lineHeight = style.lineHeight * by)
    val whole = fits(times)
    if (whole >= SMALLER_LEAST) return Fitted(times, sized(whole), 1)
    val broken = times.map { it.replace(Regex("[\\s\u202f\u00a0]"), "\n") }
    return Fitted(broken, sized(fits(broken)), broken.maxOf { it.count { ch -> ch == '\n' } } + 1)
}

/** How much smaller than the others a line may be without looking like another one. */
private const val SMALLER_LEAST = 0.85f

/** What the chosen day's time means for everybody, and planning a stream then for who may ([onPlan]). */
@Composable
private fun ChosenDay(free: VnFreeTimes, best: VnFreeStart, me: String, zone: ZoneId, modifier: Modifier, onPlan: ((Long) -> Unit)?) {
    val c = Matty.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(bestWhen(best.start, zone), style = MaterialTheme.typography.titleSmall, color = c.title)
            Text(buildAnnotatedString {
                append(suitsWords(best.out, free.people, me))
                withStyle(SpanStyle(color = c.textSecondary)) { append("  ${stretchWords(best)}") }
            }, style = MaterialTheme.typography.bodySmall, color = c.text)
            asideWords(best.start, best.holiday, best.clocks, free.people, me, zone).takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
        if (onPlan != null) {
            Spacer(Modifier.width(12.dp))
            TintPill("Plan it") { onPlan(best.start) }
        }
    }
}

/** A button in the tint of a day on which everybody is free. Its words may take more than one line. */
@Composable
private fun TintPill(text: String, onClick: () -> Unit) {
    val c = Matty.colors
    Box(
        Modifier.clip(RoundedCornerShape(20.dp)).background(c.accent.copy(alpha = 0.16f)).clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp).padding(horizontal = 18.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = c.accent, style = MaterialTheme.typography.labelLarge) }
}

// ---- in the plan editor ----------------------------------------------------------------------------

/**
 * Under the time in the plan editor: who is free [at] it, and a better time close by, which a tap
 * takes. It never stops anybody from saving. While the next answer is on its way the last one stays,
 * faded, and once the better time is taken all of this keeps its height until another one is chosen,
 * so that nothing moves under the finger.
 */
@Composable
internal fun FreeAtTime(plugin: VillaNetPlugin, at: Long, plan: String?, now: Long, enabled: Boolean, onTake: (Long) -> Unit) {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val offered = freeTimesOffered(access, snap)
    val zone = ZoneId.systemDefault()
    // What is known counts the plan being moved as one that keeps its people from this time.
    var free by remember { mutableStateOf(if (plan == null) plugin.freeTimes.knownAt(at) else null) }
    var took by remember { mutableStateOf<Long?>(null) }
    var height by remember { mutableIntStateOf(0) }
    val room = with(LocalDensity.current) { if (took == at) height.toDp() else 0.dp }
    LaunchedEffect(plugin, at, plan, offered, snap?.freeTimes, snap?.schedule, zone) {
        if (!offered) { free = null; return@LaunchedEffect }
        delay(ASK_AFTER_MS)
        // One that fails leaves what is known of this time, and nothing of another.
        free = plugin.freeTimes.readAt(at, plan) ?: free?.takeIf { it.asked?.start == at }
    }
    val c = Matty.colors
    val me = plugin.repo?.myId.orEmpty()
    val f = free
    val line = f?.let { askedLine(it, me, zone) }
    if (f == null || line == null) return
    val current = f.asked?.start == at
    Column(Modifier.heightIn(min = room).onSizeChanged { height = it.height }.alpha(if (current) 1f else 0.4f)) {
        Text(buildAnnotatedString {
            append(line.words)
            if (line.aside.isNotEmpty()) withStyle(SpanStyle(color = c.textSecondary)) { append(" · ${line.aside}") }
        }, color = c.text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
        val better = f.asked?.better
        if (better != null) {
            Spacer(Modifier.height(8.dp))
            TintPill(betterWords(better, f.people, me, now, zone)) {
                if (enabled && current) { free = taken(f, better); took = better.start; onTake(better.start) }
            }
        }
    }
}
