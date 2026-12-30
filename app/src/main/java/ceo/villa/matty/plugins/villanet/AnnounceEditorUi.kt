package ceo.villa.matty.plugins.villanet

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.BottomChrome
import ceo.villa.matty.ui.chat.MarkdownText
import ceo.villa.matty.ui.chat.MessageAttachments
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.ListLoad
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.SwitchRow
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** How long after the last change the preview is drawn anew: an address half typed asks nothing of anybody. */
private const val PREVIEW_AFTER_MS = 900L

/** How long after the last letter the channels are searched. */
private const val CHANNELS_AFTER_MS = 300L

/** How far ahead a day can be chosen. */
private const val DAYS_AHEAD = 3650L

/** Writing [draft]: its words, where and when it is posted, the card under it, and how it will look. */
@Composable
internal fun AnnounceEditor(plugin: VillaNetPlugin, host: PluginHost, draft: AnnounceDraft) {
    val desk = plugin.announcing
    val c = Matty.colors
    val new = draft.was == null
    val title = if (new) "New announcement" else "Change announcement"
    var leaving by rememberSaveable { mutableStateOf(false) }
    val leave = { if (draft.busy != AnnounceDraft.SAVING) { if (draft.changed) leaving = true else desk.close() } }
    BackHandler { leave() }
    Column(Modifier.fillMaxSize().imePadding().semantics { paneTitle = title }, horizontalAlignment = Alignment.CenterHorizontally) {
        // The long title doesn't fit beside Save on a narrow phone.
        FloatingTopBar("Announcement", subtitle = draft.was?.view?.name?.ifBlank { null } ?: "New", onBack = leave, titleLines = 2) {
            Spacer(Modifier.width(8.dp))
            PillButton("Save", primary = true, height = 44.dp, loading = draft.busy == AnnounceDraft.SAVING, enabled = draft.busy == null) { desk.save(draft) }
        }
        // Over the form, wherever it is scrolled to: what came of Save, a test or a picture.
        draft.trouble?.let { PageLine(it, error = true) }
        draft.said?.let { PageLine(it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        Column(
            Modifier.widthIn(max = 720.dp).weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            WordsPart(draft)
            ChannelsPart(plugin, host.repo, draft)
            WhenPart(draft)
            CardPart(draft) { place, uri -> desk.upload(draft, place, uri) }
            CopiesPart(draft)
            PreviewPart(draft, desk.origin())
            PillButton("Send a test to me", Modifier.fillMaxWidth(), icon = Icons.AutoMirrored.Outlined.Send, loading = draft.busy == AnnounceDraft.TESTING, enabled = draft.busy == null) { desk.test(draft) }
            Text("It arrives in your own messages as people will see it, and notifies nobody else.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 8.dp))
            Spacer(Modifier.navigationBarsPadding().padding(bottom = 24.dp + BottomChrome.barSpace))
        }
    }
    if (leaving) ConfirmDialog("Discard what you wrote?", "It hasn't been saved.", "Discard", onDismiss = { leaving = false }) { leaving = false; desk.close() }
}

@Composable
private fun Part(title: String, content: @Composable ColumnScope.() -> Unit) {
    MattyCard(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = Matty.colors.title, modifier = Modifier.padding(bottom = 10.dp).semantics { heading() })
        content()
    }
}

@Composable
private fun Hint(text: String, error: Boolean = false) = Text(
    text, style = MaterialTheme.typography.bodySmall, color = if (error) Matty.colors.error else Matty.colors.textSecondary,
    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp).then(if (error) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
)

/** A text field of the form. It takes no more than [most] characters, as the server counts them. */
@Composable
private fun Field(
    label: String, value: String, most: Int, enabled: Boolean, modifier: Modifier = Modifier, lines: Int = 1, keyboard: KeyboardType = KeyboardType.Text,
    sentences: Boolean = true, trailing: (@Composable () -> Unit)? = null, onChange: (String) -> Unit,
) {
    val c = Matty.colors
    OutlinedTextField(
        value, { onChange(cutPoints(it, most)) }, label = { Text(label) }, enabled = enabled, singleLine = lines == 1, minLines = if (lines == 1) 1 else 3, maxLines = lines,
        trailingIcon = trailing, shape = Matty.FieldShape, colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
        keyboardOptions = KeyboardOptions(capitalization = if (sentences) KeyboardCapitalization.Sentences else KeyboardCapitalization.None, keyboardType = keyboard),
        // Counted once it matters. Nobody counts the letters of a colour or the digits of a number.
        supportingText = if (most > 10 && points(value) > most * 9 / 10) { { Text("${points(value)} / $most") } } else null,
        modifier = modifier.fillMaxWidth(),
    )
}

// ---- the words and where they go ------------------------------------------------------------------

@Composable
private fun WordsPart(draft: AnnounceDraft) = Part("What it says") {
    val a = draft.now
    // While it is being saved it stays as it was sent.
    val free = draft.busy != AnnounceDraft.SAVING
    Field("Name", a.name, ANNOUNCE_NAME_MOST, free) { name -> draft.change { it.copy(name = name) } }
    Hint("For this list only. Nobody else sees it.")
    Spacer(Modifier.padding(top = 10.dp))
    Field("Message", a.message, ANNOUNCE_MESSAGE_MOST, free, lines = 10) { words -> draft.change { it.copy(message = words) } }
    Hint("Written as any message is: **bold**, lists, links and emoji work.")
    Text("Notify", style = MaterialTheme.typography.labelLarge, color = Matty.colors.textSecondary, modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 6.dp))
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("" to "Nobody", "here" to "@here", "channel" to "@channel").forEach { (to, words) ->
            Choice(words, a.notify == to, free) { draft.change { it.copy(notify = to) } }
        }
    }
    if (a.notify.isNotEmpty()) Hint(notifyWords(a.notify) + ".")
}

@Composable
private fun Choice(text: String, selected: Boolean, enabled: Boolean, onChoose: () -> Unit) = ChipPill(text, selected = selected, role = Role.RadioButton) { if (enabled) onChoose() }

@Composable
private fun ChannelsPart(plugin: VillaNetPlugin, repo: ChatRepository, draft: AnnounceDraft) = Part("Where") {
    val a = draft.now
    val free = draft.busy != AnnounceDraft.SAVING
    var choosing by rememberSaveable { mutableStateOf(false) }
    val known by repo.channels.collectAsState()
    a.channels.forEach { id ->
        val name = a.channelNames[id].orEmpty().ifBlank { "A channel that is gone" }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            // A channel the admin isn't in, of an announcement saved before, is only a name here: it shows as a public one.
            val private = id in draft.privatePicked || known[id]?.isPrivate == true
            Icon(if (private) Icons.Outlined.Lock else Icons.Outlined.Tag, null, tint = Matty.colors.icon, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(name, style = MaterialTheme.typography.bodyLarge, color = Matty.colors.text,
                modifier = Modifier.weight(1f).then(if (private) Modifier.semantics { contentDescription = "$name, private" } else Modifier))
            IconButton(onClick = { draft.change { it.copy(channels = it.channels - id, channelNames = it.channelNames - id) } }, enabled = free) { Icon(Icons.Outlined.Close, "Remove $name", tint = Matty.colors.icon) }
        }
    }
    val full = a.channels.size >= ANNOUNCE_CHANNELS_MOST
    PillButton("Add a channel", icon = Icons.Outlined.Add, enabled = free && !full, height = 44.dp) { choosing = true }
    if (full) Hint(AnnounceWords.MANY_CHANNELS)
    if (choosing) ChannelSheet(plugin, repo, a.channels, onDismiss = { choosing = false }) { ch ->
        choosing = false
        if (ch.private) draft.privatePicked += ch.id
        draft.change { if (ch.id in it.channels) it else it.copy(channels = it.channels + ch.id, channelNames = it.channelNames + (ch.id to ch.name)) }
    }
}

/** The channels the bot can post in, searched on every team of the server. */
@Composable
private fun ChannelSheet(plugin: VillaNetPlugin, repo: ChatRepository, chosen: List<String>, onDismiss: () -> Unit, onPick: (VnAnnounceChannel) -> Unit) {
    val c = Matty.colors
    var query by rememberSaveable { mutableStateOf("") }
    var tries by remember { mutableIntStateOf(0) }
    var none by remember { mutableStateOf("") }
    val list = remember { ListLoad<VnAnnounceChannel>() }
    val words = query.trim()
    LaunchedEffect(words, tries) {
        if (words.isEmpty()) return@LaunchedEffect
        delay(CHANNELS_AFTER_MS)
        list.read({ refusalOf(repo, "Couldn't look for channels", it) }) {
            (plugin.asking ?: throw java.io.IOException("Not attached")).announceChannels(words).also { none = it.note }.channels
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding()) {
            Text("Add a channel", style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() })
            SearchBox(query, "Search public channels") { query = it }
            Text("For a private channel, type its team and channel as in its address: team/channel.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
            val found = list.items
            val why = list.failed
            when {
                words.isEmpty() -> {}
                why != null -> LoadFailed(Icons.Outlined.Search, why) { tries++ }
                found == null -> CenteredLoading()
                found.isEmpty() -> Text(none.ifBlank { "No channel matches." }, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                else -> LazyColumn(Modifier.weight(1f)) {
                    items(found, key = { it.id }) { ch ->
                        val there = ch.id in chosen
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !there, role = Role.Button) { onPick(ch) }.heightIn(min = 52.dp).padding(horizontal = 24.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (ch.private) Icons.Outlined.Lock else Icons.Outlined.Public, if (ch.private) "Private" else null, tint = c.icon, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(ch.name, style = MaterialTheme.typography.bodyLarge, color = if (there) c.textTertiary else c.text, modifier = Modifier.weight(1f))
                            if (there) Text("Added", style = MaterialTheme.typography.labelMedium, color = c.textTertiary)
                        }
                    }
                }
            }
        }
    }
}

// ---- when -----------------------------------------------------------------------------------------

private const val PICK_FIRST = 1
private const val PICK_TIME = 2
private const val PICK_LAST = 3
private const val PICK_ZONE = 4

@Composable
private fun WhenPart(draft: AnnounceDraft) = Part("When") {
    val s = draft.now.schedule
    val free = draft.busy != AnnounceDraft.SAVING
    var picking by rememberSaveable { mutableStateOf(0) }
    val zone = zoneOf(s.zone) ?: ZoneId.systemDefault()
    val now = rememberNow()
    val today = remember(now, zone) { Instant.ofEpochMilli(now).atZone(zone).toLocalDate() }
    val first = dayTyped(s.date)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(ANNOUNCE_ONCE to "Once", ANNOUNCE_DAYS to "Every few days", ANNOUNCE_WEEKLY to "Every week", ANNOUNCE_MONTHLY to "Every month").forEach { (kind, words) ->
            Choice(words, s.kind == kind, free) {
                draft.schedule { it.copy(kind = kind, every = if (kind == ANNOUNCE_DAYS && it.every !in 1..ANNOUNCE_EVERY_MOST) 7 else it.every) }
            }
        }
    }
    Spacer(Modifier.padding(top = 12.dp))
    if (s.kind == ANNOUNCE_WEEKLY) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WEEK.forEach { n -> WeekdayChip(n, n in s.weekdays, free) { on -> draft.schedule { it.copy(weekdays = if (on) (it.weekdays + n).distinct().sorted() else it.weekdays - n) } } }
        }
        Spacer(Modifier.padding(top = 12.dp))
    }
    if (s.kind == ANNOUNCE_DAYS) {
        Field("Days between copies", if (s.every > 0) s.every.toString() else "", 3, free, keyboard = KeyboardType.Number) { typed ->
            draft.schedule { it.copy(every = typed.filter(Char::isDigit).toIntOrNull() ?: 0) }
        }
        Spacer(Modifier.padding(top = 12.dp))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val day = if (first == null) "Choose a day" else dayShown(s.date)
        PillButton(if (s.kind == ANNOUNCE_ONCE || first == null) day else "From $day", icon = Icons.Outlined.CalendarMonth, enabled = free, height = 44.dp,
            modifier = Modifier.semantics { contentDescription = (if (s.kind == ANNOUNCE_ONCE) "Day: " else "First day: ") + day }) { picking = PICK_FIRST }
        PillButton(s.time.ifBlank { "Choose a time" }, icon = Icons.Outlined.Schedule, enabled = free, height = 44.dp, modifier = Modifier.semantics { contentDescription = "Time: ${s.time}" }) { picking = PICK_TIME }
        PillButton(zoneShown(s.zone).ifBlank { "Choose a time zone" }, icon = Icons.Outlined.Public, enabled = free, height = 44.dp, modifier = Modifier.semantics { contentDescription = "Time zone: ${zoneShown(s.zone)}" }) { picking = PICK_ZONE }
        if (s.kind != ANNOUNCE_ONCE) PillButton(if (s.end.isBlank()) "No last day" else "Until ${dayShown(s.end)}", icon = Icons.Outlined.CalendarMonth, enabled = free, height = 44.dp) { picking = PICK_LAST }
        if (s.kind != ANNOUNCE_ONCE && s.end.isNotBlank()) PillButton("Remove the last day", enabled = free, height = 44.dp) { draft.schedule { it.copy(end = "") } }
    }
    val wrong = scheduleProblem(s) ?: if (draft.was?.view?.schedule != s) timeProblem(s, now) else null
    Hint(wrong ?: (scheduleWords(s) + "."), error = wrong != null)

    // Any day but one already gone, which only an old announcement may still have.
    val days = today..today.plusDays(DAYS_AHEAD)
    when (picking) {
        PICK_FIRST -> DayPicker(first ?: today, days, onDismiss = { picking = 0 }) { day -> picking = 0; draft.schedule { it.copy(date = day.toString()) } }
        PICK_LAST -> DayPicker(dayTyped(s.end) ?: maxOf(first ?: today, today), maxOf(first ?: today, today)..today.plusDays(DAYS_AHEAD), onDismiss = { picking = 0 }) { day -> picking = 0; draft.schedule { it.copy(end = day.toString()) } }
        PICK_TIME -> TimeOfDayPicker(clockTyped(s.time) ?: LocalTime.of(9, 0), onDismiss = { picking = 0 }) { time -> picking = 0; draft.schedule { it.copy(time = clockSent(time)) } }
        PICK_ZONE -> ZoneSheet(s.zone, onDismiss = { picking = 0 }) { name -> picking = 0; draft.schedule { it.copy(zone = name) } }
    }
}

@Composable
private fun WeekdayChip(n: Int, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val c = Matty.colors
    val day = weekdayOf(n) ?: return
    val full = day.getDisplayName(TextStyle.FULL, Locale.getDefault())
    Box(
        Modifier.heightIn(min = 40.dp).widthIn(min = 48.dp).clip(CircleShape).background(if (on) c.accent else c.pill)
            .toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).semantics { contentDescription = full }.padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(day.getDisplayName(TextStyle.SHORT, Locale.getDefault()), color = if (on) c.onAccent else c.textSecondary, style = MaterialTheme.typography.labelLarge) }
}

/**
 * Every time zone that [found] has for what is searched for, with the one chosen [now] marked. [same]
 * is a choice of its own above them, for no zone (""). [shown] is how a zone is called.
 */
@Composable
internal fun ZoneSheet(
    now: String, onDismiss: () -> Unit, same: String? = null,
    found: (String) -> List<String> = { query -> zoneChoices(query).let { if (query.isBlank()) likelyFirst(it, now, ZoneId.systemDefault().id) else it } },
    shown: (String) -> AnnotatedString = { AnnotatedString(zoneShown(it)) }, onPick: (String) -> Unit,
) {
    val c = Matty.colors
    var query by rememberSaveable { mutableStateOf("") }
    val zones = remember(query, now) { found(query) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding()) {
            Text("Time zone", style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() })
            SearchBox(query, "Search for a city") { query = it }
            if (zones.isEmpty()) Text("Not in the list. Try a bigger city with the same time.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            LazyColumn(Modifier.weight(1f)) {
                if (same != null && query.isBlank()) item(key = "same") { ZoneRow(AnnotatedString(same), now.isEmpty()) { onPick("") } }
                items(zones, key = { it }) { z -> ZoneRow(shown(z), z == now) { onPick(z) } }
            }
        }
    }
}

@Composable
private fun ZoneRow(name: AnnotatedString, chosen: Boolean, onPick: () -> Unit) {
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onPick).heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.bodyLarge, color = if (chosen) c.accent else c.text, modifier = Modifier.weight(1f))
        if (chosen) Icon(Icons.Outlined.Check, null, tint = c.accent, modifier = Modifier.size(20.dp))
    }
}

// ---- the card -------------------------------------------------------------------------------------

/** Colours to start from, by name for a screen reader. */
private val CARD_COLORS = listOf("Blue" to "#1c58d9", "Green" to "#3db887", "Yellow" to "#ffbc1f", "Red" to "#d24b4e", "Purple" to "#7a5cd6", "Grey" to "#8a8f98")

@Composable
private fun CardPart(draft: AnnounceDraft, onUpload: (CardPicture, Uri) -> Unit) = Part("Card") {
    val card = draft.now.card
    val free = draft.busy != AnnounceDraft.SAVING
    // Open from the start when there is one: otherwise it is one button.
    var open by rememberSaveable { mutableStateOf(!cardEmpty(tidied(draft.now).card)) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val place = CardPicture.entries.firstOrNull { it.name == picking }
        picking = null
        if (uri != null && place != null) onUpload(place, uri)
    }
    val picture: @Composable (CardPicture) -> Unit = { place ->
        Field(place.label, place.of(card), ANNOUNCE_FOOTER_MOST, free, keyboard = KeyboardType.Uri, sentences = false, trailing = {
            IconButton(onClick = { picking = place.name; pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = draft.busy == null) {
                if (draft.busy == place.name) LoadingIndicator(Modifier.size(24.dp), color = Matty.colors.accent)
                else Icon(Icons.Outlined.Upload, "Upload: ${place.label}", tint = Matty.colors.icon)
            }
        }) { url -> draft.card { place.put(it, url) } }
    }
    Text("A coloured card under the message, with a title, a picture and more. It needn't have one.", style = MaterialTheme.typography.bodySmall, color = Matty.colors.textSecondary)
    Spacer(Modifier.padding(top = 10.dp))
    PillButton(if (open) "Show less" else "Fill in the card", icon = if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, height = 44.dp) { open = !open }
    if (!open) return@Part
    Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel("Colour")
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CARD_COLORS.forEach { (name, hex) -> Swatch(name, hex, card.color.equals(hex, ignoreCase = true), free) { draft.card { it.copy(color = hex) } } }
        }
        Field("Colour, such as #1c58d9", card.color, 7, free, sentences = false) { v -> draft.card { it.copy(color = v) } }
        Field("Above the card", card.pretext, ANNOUNCE_TEXT_MOST, free, lines = 4) { v -> draft.card { it.copy(pretext = v) } }
        Field("Author", card.authorName, ANNOUNCE_TITLE_MOST, free) { v -> draft.card { it.copy(authorName = v) } }
        Field("Author's link", card.authorLink, ANNOUNCE_FOOTER_MOST, free, keyboard = KeyboardType.Uri, sentences = false) { v -> draft.card { it.copy(authorLink = v) } }
        picture(CardPicture.AuthorIcon)
        Field("Title", card.title, ANNOUNCE_TITLE_MOST, free) { v -> draft.card { it.copy(title = v) } }
        Field("Title's link", card.titleLink, ANNOUNCE_FOOTER_MOST, free, keyboard = KeyboardType.Uri, sentences = false) { v -> draft.card { it.copy(titleLink = v) } }
        Field("Text", card.text, ANNOUNCE_TEXT_MOST, free, lines = 8) { v -> draft.card { it.copy(text = v) } }
        card.fields.forEachIndexed { i, f ->
            fun put(with: VnCardField) = draft.card { it.copy(fields = it.fields.mapIndexed { n, old -> if (n == i) with else old }) }
            Column(Modifier.fillMaxWidth().clip(Matty.RowShape).background(Matty.colors.pill).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Field ${i + 1}", style = MaterialTheme.typography.labelLarge, color = Matty.colors.textSecondary, modifier = Modifier.weight(1f))
                    IconButton(onClick = { draft.card { it.copy(fields = it.fields.filterIndexed { n, _ -> n != i }) } }, enabled = free) { Icon(Icons.Outlined.DeleteOutline, "Remove field ${i + 1}", tint = Matty.colors.icon) }
                }
                Field("Heading", f.title, ANNOUNCE_TITLE_MOST, free) { put(f.copy(title = it)) }
                Field("Words", f.value, ANNOUNCE_VALUE_MOST, free, lines = 4) { put(f.copy(value = it)) }
                SwitchRow("Beside the next field", "Where there is room for both", f.short) { if (free) put(f.copy(short = it)) }
            }
        }
        if (card.fields.size < ANNOUNCE_FIELDS_MOST) PillButton("Add a field", icon = Icons.Outlined.Add, enabled = free, height = 44.dp) { draft.card { it.copy(fields = it.fields + VnCardField()) } }
        picture(CardPicture.Image)
        picture(CardPicture.Thumb)
        Field("Footer", card.footer, ANNOUNCE_FOOTER_MOST, free) { v -> draft.card { it.copy(footer = v) } }
        picture(CardPicture.FooterIcon)
        Hint("An uploaded picture can be opened by anybody who has its address. PNG, JPEG, GIF or WebP, up to 2 MB. A larger photo is made smaller.")
    }
}

@Composable
private fun Swatch(name: String, hex: String, selected: Boolean, enabled: Boolean, onChoose: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onChoose).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).then(if (selected) Modifier.border(3.dp, Matty.colors.title, CircleShape) else Modifier).padding(if (selected) 5.dp else 0.dp).background(Color(android.graphics.Color.parseColor(hex)), CircleShape))
    }
}

// ---- its copies, and how it looks -----------------------------------------------------------------

@Composable
private fun CopiesPart(draft: AnnounceDraft) = Part("Copies") {
    val a = draft.now
    val free = draft.busy != AnnounceDraft.SAVING
    SwitchRow("Remove the previous copy", "When the next one is posted. One with replies stays.", a.removePrevious) { on -> if (free) draft.change { it.copy(removePrevious = on) } }
    SwitchRow("Pin the newest copy", "To the channel it is in", a.pinNewest) { on -> if (free) draft.change { it.copy(pinNewest = on) } }
    if (draft.hasCopy) SwitchRow("Change the last copy too", "In each channel it was posted in", draft.editLast) { if (free) draft.editLast = it }
}

@Composable
private fun PreviewPart(draft: AnnounceDraft, origin: String) = Part("Preview") {
    val c = Matty.colors
    var shown by remember { mutableStateOf(draft.now) }
    val latest = draft.now
    LaunchedEffect(latest) { if (latest != shown) { delay(PREVIEW_AFTER_MS); shown = latest } }
    val post = remember(shown, origin) { previewPost(shown, origin) }
    if (post.message.isBlank() && post.attachments.isEmpty()) Text("What you write shows here as people will see it.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
    if (post.message.isNotBlank()) MarkdownText(post.message, images = emptyMap())
    MessageAttachments(post)
    linkWarnings(shown).forEach { Hint(it) }
}
