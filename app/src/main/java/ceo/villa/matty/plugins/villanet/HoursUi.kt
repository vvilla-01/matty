package ceo.villa.matty.plugins.villanet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.ui.BottomChrome
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import java.time.LocalTime
import java.time.ZoneId

/** The panel's route with this among its arguments is [HoursScreen]. */
internal const val HOURS_ARG = "hours"

private const val HOURS_TITLE = "Your free times"

/**
 * When the reader is free, for the free times in Plans: a week to press, or exact times, and under it
 * their holidays and time zone. It asks when they are free, and nowhere when they are not. It closes
 * once they are saved or removed.
 */
@Composable
internal fun HoursScreen(plugin: VillaNetPlugin, onClose: () -> Unit) {
    val desk = plugin.freeTimes
    DisposableEffect(plugin) {
        plugin.setVisible(true)
        onDispose { plugin.setVisible(false) }
    }
    val held by desk.draft.collectAsState()
    // The last one stays while the page closes over what was saved.
    val last = remember { arrayOfNulls<HoursDraft>(1) }
    held?.let { last[0] = it }
    val draft = last[0]
    val unread by desk.unread.collectAsState()
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(plugin, tries) { desk.readHours() }
    LaunchedEffect(draft?.done) { if (draft?.done == true) onClose() }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val close = { desk.closeHours(); onClose() }
    val leave = { if (draft?.busy == null) { if (draft?.changed == true) leaving = true else close() } }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize().background(Matty.colors.background).imePadding().semantics { paneTitle = HOURS_TITLE }, horizontalAlignment = Alignment.CenterHorizontally) {
        FloatingTopBar(HOURS_TITLE, onBack = leave, titleLines = 2)
        val why = unread
        when {
            draft != null -> {
                val scroll = rememberScrollState()
                HoursForm(draft, Modifier.weight(1f).verticalScroll(scroll), onRemove = { removing = true })
                SaveBar(draft, over = scroll.canScrollForward) { desk.saveHours(draft) }
            }
            why != null -> LoadFailed(Icons.Outlined.Schedule, why) { tries++ }
            else -> CenteredLoading()
        }
    }
    if (leaving) ConfirmDialog("Discard your edits?", "Nothing you changed here has been saved.", "Discard", onDismiss = { leaving = false }) { leaving = false; close() }
    if (removing && draft != null) ConfirmDialog(
        "Remove your free times?", "They are deleted, and your holidays with them. You no longer count for when everyone’s free.", "Remove",
        onDismiss = { removing = false },
    ) { removing = false; desk.removeHours(draft) }
}

/** As wide as the page gets: a week drawn wider is no easier to read. */
private val PAGE_WIDTH = 600.dp

@Composable
private fun HoursForm(draft: HoursDraft, modifier: Modifier, onRemove: () -> Unit) {
    val c = Matty.colors
    val now = rememberNow()
    val free = draft.busy == null
    Column(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
        Text("Pick when you’re usually free. It repeats every week.", style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.padding(horizontal = 4.dp))
        DeviceZone(draft)
        val exact = draft.exact
        if (exact == null) {
            val week = remember(draft.now.shifts) { FreeWeek.without(draft.now.shifts) }
            WeekToPress(week, free, Modifier.padding(top = 8.dp)) { draft.press(it) }
            QuietButton("Set exact times", free) { draft.openExact() }
        } else {
            exact.forEachIndexed { i, row ->
                TimesRow(row, free, onRemove = if (exact.size > 1) { { draft.times { it.changedAt(i) { null } } } } else null) { with -> draft.times { it.changedAt(i, with) } }
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (exact.size < SHIFTS_MOST) QuietButton("Add other times", free, accent = true) { draft.times { it + anotherTime() } }
                QuietButton("Back to the week", free) { draft.closeExact() }
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), color = c.divider)
        OffPart(draft, now)
        ZoneLine(draft, now)
        Text("Others only see that you added these, whether you’re free or on holiday at a time, and your local time.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
        if (draft.saved.set) QuietButton("Remove my free times", free, onClick = onRemove)
    }
}

/** Save, in sight wherever the page is scrolled to, and beside it what it waits for. [over]: there is more of the page under it. */
@Composable
private fun SaveBar(draft: HoursDraft, over: Boolean, onSave: () -> Unit) {
    val c = Matty.colors
    val needs = draft.needs
    Column(Modifier.fillMaxWidth().background(c.background), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalDivider(color = if (over) c.divider else Color.Transparent)
        val sides = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).widthIn(max = PAGE_WIDTH)
        draft.trouble?.let { PageLine(it, error = true, modifier = sides) }
        Row(
            sides.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp + BottomChrome.barSpace),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (needs != null) Text(needs, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f).padding(start = 4.dp, end = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
            PillButton("Save", if (needs == null) Modifier.weight(1f) else Modifier.semantics { stateDescription = needs }, primary = true, height = 52.dp,
                loading = draft.busy == HoursDraft.SAVING, enabled = draft.savable && draft.busy != HoursDraft.REMOVING, onClick = onSave)
        }
    }
}

/** A few words to press, in line with what is over them: quiet, or in the [accent] for what adds something. */
@Composable
private fun QuietButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, accent: Boolean = false, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 4.dp), modifier = modifier) { Text(text, color = if (accent) Matty.colors.accent else Matty.colors.textSecondary) }
}

/** A question or a fact, and the word to press after it. */
@Composable
private fun QuietLine(text: String, content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary, modifier = Modifier.padding(start = 4.dp))
    content()
}

// ---- where ----------------------------------------------------------------------------------------

/** "Chicago", with the part of the world it is in after it, quieter. */
@Composable
private fun zoneText(zone: String): AnnotatedString {
    val quiet = Matty.colors.textSecondary
    return remember(zone, quiet) { zoneText(zone, SpanStyle(color = quiet)) }
}

private fun zoneText(zone: String, quiet: SpanStyle): AnnotatedString = buildAnnotatedString {
    val name = zoneName(zone)
    append(name.place)
    if (name.region.isNotEmpty()) withStyle(quiet) { append("  ${name.region}") }
}

/** That the times are those of another place than the phone is in, and the way to the phone's. */
@Composable
private fun DeviceZone(draft: HoursDraft) {
    val here = ZoneId.systemDefault().id
    if (sameZone(draft.now.zone, here)) return
    val place = zoneName(here).place
    QuietLine("These are ${zoneName(draft.now.zone).place} times, and this device is in $place.") {
        QuietButton("Use $place", draft.busy == null, accent = true) { draft.change { it.copy(zone = here) } }
    }
}

@Composable
private fun ZoneLine(draft: HoursDraft, now: Long) {
    val zone = draft.now.zone
    var choosing by rememberSaveable { mutableStateOf(false) }
    QuietLine("In ${zoneName(zone).place} time, ${clockIn(zone, now)} now") {
        QuietButton("Change", draft.busy == null, Modifier.semantics { contentDescription = "Change the time zone" }, accent = true) { choosing = true }
    }
    if (choosing) HoursZoneSheet(zone, ZoneId.systemDefault().id, same = null, onDismiss = { choosing = false }) { name -> choosing = false; draft.change { it.copy(zone = name) } }
}

/** The app's list of time zones, with that of the phone first. */
@Composable
private fun HoursZoneSheet(now: String, here: String, same: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val quiet = SpanStyle(color = Matty.colors.textSecondary)
    ZoneSheet(now, onDismiss, same = same, found = { placesFound(it, here, now) }, shown = { zoneText(it, quiet) }, onPick = onPick)
}

// ---- exact times ----------------------------------------------------------------------------------

private const val PICK_FROM = 1
private const val PICK_TO = 2

/** One row of exact times: its days, and from when to when they are free on them. The only one there is can't be removed ([onRemove] null). */
@Composable
private fun TimesRow(s: VnShift, enabled: Boolean, onRemove: (() -> Unit)?, onChange: ((VnShift) -> VnShift) -> Unit) = MattyCard(Modifier.padding(top = 8.dp).fillMaxWidth(), padding = PaddingValues(12.dp)) {
    val c = Matty.colors
    var picking by rememberSaveable { mutableIntStateOf(0) }
    DayToggles(s.days, enabled) { n, on -> onChange { it.copy(days = if (on) (it.days + n).distinct().sorted() else it.days - n) } }
    val from = timeWords(s.from)
    val to = timeWords(s.to)
    // To the first line of it: "next day" may stand on one of its own.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.Top) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            PillButton(from, enabled = enabled, height = 48.dp, modifier = Modifier.semantics { contentDescription = "Free from $from" }) { picking = PICK_FROM }
            Text("to", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clearAndSetSemantics {})
            PillButton(to, enabled = enabled, height = 48.dp, modifier = Modifier.semantics { contentDescription = "Free to $to" }) { picking = PICK_TO }
            if (endsNextDay(s)) Text("next day", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (onRemove != null) IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.offset(x = 4.dp)) { Icon(Icons.Outlined.Close, "Remove $from to $to", tint = c.icon) }
    }
    if (picking != 0) TimeOfDayPicker(clockTyped(if (picking == PICK_FROM) s.from else s.to) ?: LocalTime.of(18, 0), onDismiss = { picking = 0 }, title = if (picking == PICK_FROM) "Free from" else "Free to") { time ->
        val which = picking
        picking = 0
        onChange { if (which == PICK_FROM) it.copy(from = clockSent(time)) else it.copy(to = clockSent(time)) }
    }
}

/** The days of a week side by side, by their short names, each on or off. */
@Composable
private fun DayToggles(on: List<Int>, enabled: Boolean, onChange: (Int, Boolean) -> Unit) {
    val c = Matty.colors
    val week = remember { weekDays() }
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.sp)
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.widthIn(max = 480.dp)) {
        val room = with(density) { ((maxWidth - 4.dp * 6) / 7 - 4.dp).toPx() }
        val names = remember(room, style, density, measurer) { fitting(week.map { it.short }, style, measurer, room, breaking = false) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            week.forEachIndexed { i, day ->
                val chosen = day.number in on
                val ground by animateColorAsState(if (chosen) c.accent else c.pill, label = "day of the week")
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(Matty.RowShape).background(ground)
                        .toggleable(chosen, enabled = enabled, role = Role.Checkbox) { onChange(day.number, it) }.semantics { contentDescription = day.name },
                    contentAlignment = Alignment.Center,
                ) { Text(names.words[i], color = if (chosen) c.onAccent else c.text, style = names.style, maxLines = 1, softWrap = false, modifier = Modifier.clearAndSetSemantics {}) }
            }
        }
    }
}

// ---- holidays -------------------------------------------------------------------------------------

private const val PICK_FIRST = 1
private const val PICK_LAST = 2
private const val PICK_ZONE = 3

@Composable
private fun OffPart(draft: HoursDraft, now: Long) {
    val h = draft.now
    val free = draft.busy == null
    val add: @Composable () -> Unit = { QuietButton("Add a holiday", free, accent = true) { draft.change { it.copy(off = it.off + anotherHoliday(todayIn(it.zone, now))) } } }
    if (h.off.isEmpty()) { QuietLine("Going away?", add); return }
    SectionLabel("Holidays", Modifier.offset(x = (-4).dp))
    h.off.forEachIndexed { i, o -> OffBlock(o, h.zone, now, free, onRemove = { draft.off(i) { null } }) { with -> draft.off(i, with) } }
    if (h.off.size < DAYS_OFF_MOST) add()
}

/** One holiday: its days, whether they are up for plans then, and if they are, where that is when it is elsewhere. */
@Composable
private fun OffBlock(o: VnDaysOff, home: String, now: Long, enabled: Boolean, onRemove: () -> Unit, onChange: ((VnDaysOff) -> VnDaysOff) -> Unit) = MattyCard(Modifier.padding(bottom = 8.dp).fillMaxWidth(), padding = PaddingValues(12.dp)) {
    val c = Matty.colors
    var picking by rememberSaveable { mutableIntStateOf(0) }
    val today = todayIn(if (o.away) home else o.zone.ifEmpty { home }, now)
    val days = offWords(o, today)
    Row(verticalAlignment = Alignment.CenterVertically) {
        PillButton(days, enabled = enabled, height = 48.dp, modifier = Modifier.semantics { contentDescription = "Days: $days" }) { picking = PICK_FIRST }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.offset(x = 4.dp)) { Icon(Icons.Outlined.Close, "Remove $days", tint = c.icon) }
    }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        // As wide as its words in any text size, which a width in sp isn't: a large one doesn't grow with the text.
        val width = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() * 15 }
        SegmentedPill(listOf("Away", "Free all day"), selected = if (o.away) 0 else 1, onSelect = { at -> if (enabled) onChange { it.copy(away = at == 0) } }, modifier = Modifier.width(width))
        if (!o.away) TextButton(onClick = { picking = PICK_ZONE }, enabled = enabled) { Text(if (o.zone.isEmpty()) "Another time zone" else "in ${zoneName(o.zone).place}", color = c.textSecondary) }
    }
    val first = dayTyped(o.first) ?: today
    when (picking) {
        PICK_FIRST -> DayPicker(first, firstDays(today), onDismiss = { picking = 0 }, title = "First day") { day -> picking = PICK_LAST; onChange { startingOn(it, day) } }
        PICK_LAST -> DayPicker(dayTyped(o.last) ?: first, lastDays(first, today), onDismiss = { picking = 0 }, title = "Last day") { day -> picking = 0; onChange { it.copy(last = day.toString()) } }
        PICK_ZONE -> HoursZoneSheet(o.zone, ZoneId.systemDefault().id, same = "Same as your free times", onDismiss = { picking = 0 }) { name -> picking = 0; onChange { it.copy(zone = name) } }
    }
}
