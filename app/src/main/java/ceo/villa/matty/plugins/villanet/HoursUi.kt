package ceo.villa.matty.plugins.villanet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.BottomChrome
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.theme.Matty
import java.time.LocalTime
import java.time.ZoneId

/** The panel's route with this among its arguments is [HoursScreen]. */
internal const val HOURS_ARG = "hours"

private const val HOURS_TITLE = "Your hours"

/**
 * The reader's own work hours and holidays, for the free times in Plans: where they are, when they
 * work, and when they are off. It closes once they are saved or removed.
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
    val dayless = draft?.now?.shifts?.any { it.days.isEmpty() } == true
    val unread by desk.unread.collectAsState()
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(plugin, tries) { desk.readHours() }
    LaunchedEffect(draft?.done) { if (draft?.done == true) onClose() }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val close = { desk.closeHours(); onClose() }
    val leave = { if (draft?.busy == null) { if (draft?.changed == true) leaving = true else close() } }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize().background(Matty.colors.background).semantics { paneTitle = HOURS_TITLE }, horizontalAlignment = Alignment.CenterHorizontally) {
        FloatingTopBar(HOURS_TITLE, onBack = leave) {
            if (draft != null) {
                Spacer(Modifier.width(8.dp))
                PillButton("Save", if (dayless) Modifier.semantics { stateDescription = HOURS_DAYS } else Modifier, primary = true, height = 44.dp, loading = draft.busy == HoursDraft.SAVING, enabled = draft.savable && draft.busy != HoursDraft.REMOVING) { desk.saveHours(draft) }
            }
        }
        draft?.trouble?.let { PageLine(it, error = true) }
        val why = unread
        when {
            draft != null -> HoursForm(draft, dayless, onRemove = { removing = true })
            why != null -> LoadFailed(Icons.Outlined.Schedule, why) { tries++ }
            else -> CenteredLoading()
        }
    }
    if (leaving) ConfirmDialog("Discard your edits?", "Nothing you changed here has been saved.", "Discard", onDismiss = { leaving = false }) { leaving = false; close() }
    if (removing && draft != null) ConfirmDialog(
        "Remove your hours?", "Your work hours and holidays are deleted, and you no longer count for when everyone’s free.", "Remove",
        onDismiss = { removing = false },
    ) { removing = false; desk.removeHours(draft) }
}

@Composable
private fun HoursForm(draft: HoursDraft, dayless: Boolean, onRemove: () -> Unit) = Box(Modifier.widthIn(max = 720.dp)) {
    val c = Matty.colors
    val now = rememberNow()
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Others see when you’re free or on holiday and your local time, never your hours.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(horizontal = 16.dp).alpha(if (dayless) 0f else 1f))
        ZonePart(draft, now)
        ShiftsPart(draft)
        OffPart(draft, now)
        if (draft.saved.set) TextButton(onClick = onRemove, enabled = draft.busy == null, modifier = Modifier.padding(start = 4.dp)) { Text("Remove my hours", color = c.textSecondary) }
        Spacer(Modifier.navigationBarsPadding().padding(bottom = 24.dp + BottomChrome.barSpace))
    }
    // Under Save wherever the page is scrolled to, and in the place of the note: the days being chosen stay under the finger.
    if (dayless) Text(HOURS_DAYS, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary,
        modifier = Modifier.fillMaxWidth().background(c.background).pointerInput(Unit) {}.padding(horizontal = 32.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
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

@Composable
private fun ZonePart(draft: HoursDraft, now: Long) {
    val c = Matty.colors
    val zone = draft.now.zone
    val here = ZoneId.systemDefault().id
    val free = draft.busy == null
    var choosing by rememberSaveable { mutableStateOf(false) }
    MattyCard(Modifier.fillMaxWidth(), padding = RowsPadding) {
        Row(
            Modifier.fillMaxWidth().clip(Matty.FieldShape).clickable(enabled = free, onClickLabel = "Change", role = Role.Button) { choosing = true }.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Time zone", style = MaterialTheme.typography.titleSmall, color = c.title)
                Text(zoneText(zone), style = MaterialTheme.typography.bodyLarge, color = c.text)
            }
            Spacer(Modifier.width(12.dp))
            Text(clockIn(zone, now), style = MaterialTheme.typography.bodyLarge, color = c.textSecondary)
        }
        if (!sameZone(zone, here)) Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val place = zoneName(here).place
            Text("This device is in $place", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
            TextButton(onClick = { draft.change { it.copy(zone = here) } }, enabled = free, modifier = Modifier.semantics { contentDescription = "Use $place" }) { Text("Use", color = c.accent) }
        }
    }
    if (choosing) HoursZoneSheet(zone, here, same = null, onDismiss = { choosing = false }) { name -> choosing = false; draft.change { it.copy(zone = name) } }
}

/** The app's list of time zones, with that of the phone first. */
@Composable
private fun HoursZoneSheet(now: String, here: String, same: String?, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val quiet = SpanStyle(color = Matty.colors.textSecondary)
    ZoneSheet(now, onDismiss, same = same, found = { placesFound(it, here, now) }, shown = { zoneText(it, quiet) }, onPick = onPick)
}

// ---- when they work -------------------------------------------------------------------------------

@Composable
private fun ShiftsPart(draft: HoursDraft) = MattyCard(Modifier.fillMaxWidth(), padding = EndsWithAdd) {
    val c = Matty.colors
    val shifts = draft.now.shifts
    val free = draft.busy == null
    if (shifts.isEmpty()) Text("No fixed hours. You count as free all day.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    shifts.forEachIndexed { i, s ->
        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = c.divider)
        ShiftBlock(s, free, onRemove = { draft.shift(i) { null } }) { with -> draft.shift(i, with) }
    }
    if (shifts.size < SHIFTS_MOST) QuietAdd(if (shifts.isEmpty()) "Add hours" else "Add other hours", free) { draft.change { it.copy(shifts = it.shifts + anotherShift(it.shifts)) } }
}

/** Around a card whose last row is [QuietAdd], which has room of its own. */
private val EndsWithAdd = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)

/** A text button under a list, in line with what is over it. */
@Composable
private fun QuietAdd(text: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.padding(top = 4.dp).offset(x = (-12).dp)) { Text(text, color = Matty.colors.accent) }
}

private const val PICK_FROM = 1
private const val PICK_TO = 2

/** One row of hours: its days, and from when to when. */
@Composable
private fun ShiftBlock(s: VnShift, enabled: Boolean, onRemove: () -> Unit, onChange: ((VnShift) -> VnShift) -> Unit) {
    val c = Matty.colors
    var picking by rememberSaveable { mutableIntStateOf(0) }
    val week = remember { weekButtons() }
    Row(Modifier.widthIn(max = 400.dp).fillMaxWidth()) {
        week.forEach { day ->
            val n = day.number
            DayToggle(day, n in s.days, enabled, Modifier.weight(1f)) { on -> onChange { it.copy(days = if (on) (it.days + n).distinct().sorted() else it.days - n) } }
        }
    }
    val from = clockTyped(s.from)?.let(::clockLabel) ?: s.from
    val to = clockTyped(s.to)?.let(::clockLabel) ?: s.to
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            PillButton(from, enabled = enabled, height = 44.dp, modifier = Modifier.semantics { contentDescription = "From $from" }) { picking = PICK_FROM }
            Text("–", color = c.textSecondary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clearAndSetSemantics {})
            PillButton(to, enabled = enabled, height = 44.dp, modifier = Modifier.semantics { contentDescription = "To $to" }) { picking = PICK_TO }
            if (endsNextDay(s)) Text("next day", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.offset(x = 8.dp)) { Icon(Icons.Outlined.Close, "Remove $from to $to", tint = c.icon) }
    }
    if (picking != 0) TimeOfDayPicker(clockTyped(if (picking == PICK_FROM) s.from else s.to) ?: LocalTime.of(9, 0), onDismiss = { picking = 0 }) { time ->
        val which = picking
        picking = 0
        onChange { if (which == PICK_FROM) it.copy(from = clockSent(time)) else it.copy(to = clockSent(time)) }
    }
}

@Composable
private fun DayToggle(day: WeekDay, on: Boolean, enabled: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    val c = Matty.colors
    Box(modifier.heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).semantics { contentDescription = day.name }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(38.dp).background(if (on) c.accent.copy(alpha = 0.22f) else c.pill, CircleShape), contentAlignment = Alignment.Center) {
            Text(day.letter, color = if (on) c.accent else c.textSecondary, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

// ---- when they are off ----------------------------------------------------------------------------

private const val PICK_FIRST = 1
private const val PICK_LAST = 2
private const val PICK_ZONE = 3

@Composable
private fun OffPart(draft: HoursDraft, now: Long) = MattyCard(Modifier.fillMaxWidth(), padding = EndsWithAdd) {
    val c = Matty.colors
    val h = draft.now
    val free = draft.busy == null
    Text("Holidays", style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.padding(bottom = if (h.off.isEmpty()) 0.dp else 10.dp).semantics { heading() })
    h.off.forEachIndexed { i, o ->
        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 14.dp), color = c.divider)
        OffBlock(o, h.zone, now, free, onRemove = { draft.off(i) { null } }) { with -> draft.off(i, with) }
    }
    if (h.off.isNotEmpty()) Text("Free: off work, up for plans. Away: not free at all.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 12.dp))
    if (h.off.size < DAYS_OFF_MOST) QuietAdd("Add a holiday", free) { draft.change { it.copy(off = it.off + anotherHoliday(todayIn(it.zone, now))) } }
}

/** One holiday: its days, whether they are up for plans then, and if they are, where that is when it is elsewhere. */
@Composable
private fun OffBlock(o: VnDaysOff, home: String, now: Long, enabled: Boolean, onRemove: () -> Unit, onChange: ((VnDaysOff) -> VnDaysOff) -> Unit) {
    val c = Matty.colors
    var picking by rememberSaveable { mutableIntStateOf(0) }
    val today = todayIn(if (o.away) home else o.zone.ifEmpty { home }, now)
    val days = offWords(o, today)
    Row(verticalAlignment = Alignment.CenterVertically) {
        PillButton(days, enabled = enabled, height = 44.dp, modifier = Modifier.semantics { contentDescription = "Days: $days" }) { picking = PICK_FIRST }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onRemove, enabled = enabled, modifier = Modifier.offset(x = 8.dp)) { Icon(Icons.Outlined.Close, "Remove $days", tint = c.icon) }
    }
    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        SegmentedPill(listOf("Free", "Away"), selected = if (o.away) 1 else 0, onSelect = { at -> if (enabled) onChange { it.copy(away = at == 1) } }, modifier = Modifier.width(168.dp))
        if (!o.away) TextButton(onClick = { picking = PICK_ZONE }, enabled = enabled) { Text(if (o.zone.isEmpty()) "Another time zone" else "in ${zoneName(o.zone).place}", color = c.textSecondary) }
    }
    val first = dayTyped(o.first) ?: today
    when (picking) {
        PICK_FIRST -> DayPicker(first, firstDays(today), onDismiss = { picking = 0 }, title = "First day") { day -> picking = PICK_LAST; onChange { startingOn(it, day) } }
        PICK_LAST -> DayPicker(dayTyped(o.last) ?: first, lastDays(first, today), onDismiss = { picking = 0 }, title = "Last day") { day -> picking = 0; onChange { it.copy(last = day.toString()) } }
        PICK_ZONE -> HoursZoneSheet(o.zone, ZoneId.systemDefault().id, same = "Same as your hours", onDismiss = { picking = 0 }) { name -> picking = 0; onChange { it.copy(zone = name) } }
    }
}
