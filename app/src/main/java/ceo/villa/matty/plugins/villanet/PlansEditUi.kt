package ceo.villa.matty.plugins.villanet

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimeInputDefaults
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.TimePickerDialogDefaults
import androidx.compose.material3.TimePickerDisplayMode
import androidx.compose.material3.isInputValid
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.timeLabel
import ceo.villa.matty.ui.components.ChannelPickerSheet
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// ---- what is on -----------------------------------------------------------------------------------

/** On the reader's own stream: what is on (a movie, a series, a game), and a way to say it. */
@Composable
internal fun WhatsOnSection(plugin: VillaNetPlugin, host: PluginHost, s: VnStream) {
    val said = rememberOnNow(plugin, s.nowPlaying) ?: return
    val next = rememberOwnNext(plugin, host)
    val now = rememberNow()
    OnNowRow(
        plugin, said, s.nowPlaying, live = true,
        // One line, for want of room beside the picture: what comes next says more than how to change this.
        next = next?.let { "Next: ${it.title} · ${planWhen(it, now, live = false)}" },
        onRetry = { host.repo.launchSafe { plugin.plans.readOnNow() } }, onSay = { plugin.plans.say() },
    )
}

/** On the reader's own page: what is on their stream now and what they planned next, whether or not they are live. */
@Composable
internal fun YouWhatsOnSection(plugin: VillaNetPlugin, host: PluginHost) {
    val snap by plugin.snapshot.collectAsState()
    val self by host.repo.me.collectAsState()
    // The card that stands for them while they're on the air: the server says which.
    val live = snap?.people?.get(self?.id.orEmpty())?.live.orEmpty()
    val mine = if (live.isEmpty()) null else snap?.streams?.firstOrNull { it.handle == live }
    val said = rememberOnNow(plugin, mine?.nowPlaying) ?: return
    val next = rememberOwnNext(plugin, host)
    val now = rememberNow()
    SectionLabel("What's on")
    MattyCard(Modifier.fillMaxWidth(), padding = RowsPadding) {
        OnNowRow(plugin, said, mine?.nowPlaying, live = mine != null, next = null,
            onRetry = { host.repo.launchSafe { plugin.plans.readOnNow() } }, onSay = { plugin.plans.say() })
        if (next != null) TitleRow(plugin, next.media?.ref.orEmpty(), next.category, next.title, "Next · ${planWhen(next, now, live = false)}", "Details") { plugin.plans.show(next, inPanel = false) }
        else TitleRow(plugin, "", "", "Plan a stream", "Nothing planned next. Say what and when, and everybody sees it.", "Plan", Icons.Outlined.CalendarMonth) { plugin.plans.planNew() }
    }
}

/** What the reader said is on, read as this shows and again when their card says something new; null for one who isn't linked. */
@Composable
private fun rememberOnNow(plugin: VillaNetPlugin, onCard: VnNowPlaying?): OnNowRead? {
    val access by plugin.access.collectAsState()
    val said by plugin.plans.onNow.collectAsState()
    val linked = access?.linked == true
    LaunchedEffect(plugin, linked, onCard) { if (linked) plugin.plans.readOnNow() }
    return said.takeIf { linked }
}

@Composable
private fun rememberOwnNext(plugin: VillaNetPlugin, host: PluginHost): VnPlan? {
    val snap by plugin.snapshot.collectAsState()
    val self by host.repo.me.collectAsState()
    val now = rememberNow()
    return plansOf(snap?.schedule.orEmpty(), self?.id.orEmpty(), now).firstOrNull { it.startsAt > now }
}

@Composable
private fun OnNowRow(plugin: VillaNetPlugin, read: OnNowRead, onCard: VnNowPlaying?, live: Boolean, next: String?, onRetry: () -> Unit, onSay: () -> Unit) {
    val words = onNowRowWords(read, onCard, live)
    val shown = read.said ?: onCard
    TitleRow(plugin, shown?.media?.ref.orEmpty(), shown?.category.orEmpty(), words.title, if (words.retry) words.hint else next ?: words.hint, if (words.retry) "Try again" else "Change",
        icon = if (shown == null) Icons.Outlined.LiveTv else null, onClick = if (words.retry) onRetry else onSay)
}

@Composable
private fun TitleRow(
    plugin: VillaNetPlugin, ref: String, category: String, title: String, hint: String, action: String,
    icon: ImageVector? = null, onClick: () -> Unit,
) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(onClickLabel = action, role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // As far in, and as wide, as an ActionRow's icon, so the rows on the reader's page stand in one line; a picture has the same place.
        Box(Modifier.width(38.dp), contentAlignment = Alignment.CenterStart) {
            if (icon != null) Icon(icon, null, tint = c.icon, modifier = Modifier.size(22.dp))
            else TitlePicture(plugin, ref, category, tallSize(ref), Modifier.size(28.dp, 40.dp), iconSize = 18.dp)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(hint, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- on a profile ---------------------------------------------------------------------------------

/** On a profile: the streams they have planned. */
@Composable
internal fun ProfilePlans(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val snap by plugin.snapshot.collectAsState()
    val access by plugin.access.collectAsState()
    val now = rememberNow()
    val plans = plansOf(snap?.schedule.orEmpty(), userId, now)
    // Said here: a notice would be behind the profile.
    var trouble by remember(userId) { mutableStateOf<String?>(null) }
    if (plans.isEmpty()) return
    VillaNetColors {
        val c = Matty.colors
        Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.pill).padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp)) {
            Text("Streaming next", color = c.title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            plans.forEach { p ->
                val watch = planWatchOf(p, snap?.people.orEmpty(), now)
                Row(
                    Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(onClickLabel = "Details", role = Role.Button) { plugin.plans.show(p, inPanel = false) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ref = p.media?.ref.orEmpty()
                    TitlePicture(plugin, ref, p.category, tallSize(ref), Modifier.size(40.dp, 60.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(planWhen(p, now, watch != null), color = c.accent, style = MaterialTheme.typography.labelMedium)
                        planCompany(p.joined.orEmpty()).takeIf { it.isNotEmpty() }?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Spacer(Modifier.width(8.dp))
                    if (watch != null) PillButton("Watch", primary = true, height = 36.dp, modifier = Modifier.semantics { contentDescription = "Watch ${watch.who} now" }) {
                        plugin.plans.watch(host, watch.handle, p.id, inPanel = false)
                    } else if (access?.canWatch == true) JoinButton(plugin, p, onTrouble = { trouble = it })
                }
            }
            Trouble(trouble)
        }
    }
}

// ---- over everything ------------------------------------------------------------------------------

/** The plan editor and a title's details, over whatever is on screen while one is open. */
@Composable
internal fun PlansOverlay(plugin: VillaNetPlugin, host: PluginHost) {
    val plans = plugin.plans
    val shown by plans.shown.collectAsState()
    val editing by plans.editing.collectAsState()
    val saying by plans.saying.collectAsState()
    val cancelling by plans.cancelling.collectAsState()
    val sharing by plans.sharing.collectAsState()
    // In the order they open over one another.
    shown?.let { TitleSheet(plugin, host, it) }
    editing?.let { draft -> key(draft) { PlanEditor(plugin, draft) } }
    saying?.let { draft -> key(draft) { OnNowEditor(plugin, draft) } }
    cancelling?.let { p -> key(p.id) { CancelPlanDialog(plugin, host, p) } }
    sharing?.let { p ->
        ChannelPickerSheet(host.repo, "Share “${p.title}” to", onDismiss = { plans.closeShare() }) { id, name -> plans.share(p, id, name) }
    }
    val activity = LocalContext.current as? Activity
    DisposableEffect(plans) { onDispose { if (activity?.isChangingConfigurations != true) plans.uiGone() } }
}

@Composable
private fun CancelPlanDialog(plugin: VillaNetPlugin, host: PluginHost, p: VnPlan) {
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val self by host.repo.me.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val keep = { if (!busy) plugin.plans.keepPlan() }
    MattyDialog("Cancel this plan?", onDismiss = keep, icon = Icons.Outlined.EventBusy, actions = {
        TextButton(onClick = keep, enabled = !busy) { Text("Keep it") }
        TextButton(enabled = !busy, onClick = {
            busy = true
            trouble = null
            scope.launch {
                trouble = plugin.plans.cancel(p)
                busy = false
            }
        }) { Text(if (busy) "Cancelling…" else "Cancel plan", color = c.destructive) }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(cancelPlanWords(p, "${planDate(p.startsAt)}, ${timeLabel(p.startsAt)}", mine = p.userId == self?.id), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            Trouble(trouble)
        }
    }
}

@Composable
private fun Trouble(words: String?) {
    if (words != null) Text(words, color = Matty.colors.error, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

// ---- the editors ----------------------------------------------------------------------------------

/** One dialog of a [draft]: closing it with something typed asks first, and it stays while it is being saved. */
@Composable
private fun DraftDialog(title: String, icon: ImageVector, draft: TitleDraft, onClose: () -> Unit, actions: @Composable RowScope.() -> Unit, content: @Composable () -> Unit) {
    var leaving by rememberSaveable { mutableStateOf(false) }
    MattyDialog(title, icon = icon, actions = actions, onDismiss = { if (!draft.busy) { if (draft.changed) leaving = true else onClose() } }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { content() }
    }
    if (leaving) MattyDialog("Discard what you wrote?", onDismiss = { leaving = false }, actions = {
        TextButton(onClick = { leaving = false }) { Text("Keep it") }
        TextButton(onClick = onClose) { Text("Discard", color = Matty.colors.destructive) }
    }) { Text("It hasn't been saved.", style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary) }
}

@Composable
private fun PlanEditor(plugin: VillaNetPlugin, draft: PlanDraft) {
    val c = Matty.colors
    val plans = plugin.plans
    val close = { plans.closeEditor() }
    val saved = draft.saved
    if (saved != null) {
        MattyDialog("Planned", onDismiss = close, icon = Icons.Outlined.CalendarMonth, actions = {
            TextButton(onClick = close) { Text("Done") }
        }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("“${saved.title}” is planned for ${planDate(saved.startsAt)}, ${timeLabel(saved.startsAt)}. Everybody finds it under Up next.",
                    style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Spacer(Modifier.height(14.dp))
                PillButton("Share to a channel", icon = Icons.AutoMirrored.Outlined.Send) { close(); plans.askShare(saved) }
            }
        }
        return
    }
    DraftDialog(if (draft.plan == null) "Plan a stream" else "Change plan", Icons.Outlined.CalendarMonth, draft, close, actions = {
        TextButton(onClick = close, enabled = !draft.busy) { Text("Cancel") }
        TextButton(onClick = { plans.save(draft) }, enabled = !draft.busy) { Text(if (draft.busy) "Saving…" else if (draft.plan == null) "Plan" else "Save") }
    }) {
        TitleFields(plugin, draft, "What are you streaming?")
        Spacer(Modifier.height(16.dp))
        WhenFields(plugin, draft)
        Trouble(draft.trouble)
    }
}

@Composable
private fun OnNowEditor(plugin: VillaNetPlugin, draft: OnNowDraft) {
    val plans = plugin.plans
    val close = { plans.closeSaying() }
    DraftDialog("What's on", Icons.Outlined.LiveTv, draft, close, actions = {
        TextButton(onClick = close, enabled = !draft.busy) { Text("Cancel") }
        TextButton(onClick = { plans.saveOnNow(draft) }, enabled = !draft.busy) { Text(if (draft.busy) "Saving…" else "Save") }
    }) {
        TitleFields(plugin, draft, "What's on your stream?")
        Text("It shows with your stream, and clears itself once your stream has been off the air for a moment.",
            color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
        if (draft.was != null) TextButton(onClick = { plans.takeDown(draft) }, enabled = !draft.busy) { Text("Take it down", color = Matty.colors.destructive) }
        Trouble(draft.trouble)
    }
}

/** The kind, the words, and the title they are linked to, with what a search finds for them. */
@Composable
private fun TitleFields(plugin: VillaNetPlugin, draft: TitleDraft, label: String) {
    val c = Matty.colors
    val focus = LocalFocusManager.current
    val me by plugin.me.collectAsState()
    val lookups = me?.media
    val kind = if (draft.picked == null && !draft.ownWords) lookupKind(draft.category, lookups) else null
    val query = titleQuery(draft.title)
    var found by remember { mutableStateOf<TitleLookup>(TitleLookup.Idle) }
    var looking by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(kind, query, tries) {
        // What was found for a movie says nothing of a game; for other words of the same kind it stays until the next answer.
        if (kind == null || query == null || (found as? TitleLookup.Found)?.kind != kind) found = TitleLookup.Idle
        if (kind != null && query != null) plugin.plans.titles.look(kind, query, { looking = it }) { found = it }
    }
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        KindChip("Movie or show", KIND_MOVIE, Icons.Outlined.Movie, draft)
        KindChip("Game", KIND_GAME, Icons.Outlined.SportsEsports, draft)
    }
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = draft.title, onValueChange = { if (!draft.busy) draft.type(it) },
        label = { Text(label) }, singleLine = true, enabled = !draft.busy,
        trailingIcon = when {
            looking -> { { LoadingIndicator(Modifier.size(28.dp), color = c.accent) } }
            draft.title.isNotEmpty() && draft.picked == null && !draft.busy -> { { IconButton(onClick = { draft.type("") }) { Icon(Icons.Outlined.Close, "Clear", tint = c.icon) } } }
            else -> null
        },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        shape = Matty.FieldShape, modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
    )
    val picked = draft.picked
    if (picked != null) PickedTitle(plugin, picked, enabled = !draft.busy) { draft.unlink() }
    else if (kind != null) FoundTitles(plugin, found, lookups, draft.title.trim(), onPick = { focus.clearFocus(); draft.pick(it) }, onKeep = { focus.clearFocus(); draft.keepWords() }, onAgain = { tries++ })
    // Words kept as they are, or a plan's from before: looked up only when asked.
    else if (query != null && lookupKind(draft.category, lookups) != null) TextButton(onClick = { draft.lookUp() }, enabled = !draft.busy) { Text("Find its title and cover") }
    else if (draft.category.isEmpty() && (lookups == null || lookups.movies || lookups.games))
        Text("Choose a kind to find its title and cover.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun KindChip(text: String, kind: String, icon: ImageVector, draft: TitleDraft) {
    val on = draft.category == kind
    val c = Matty.colors
    // Pressed again it is let go: a plan needn't say what kind it is. The rim is the box's below: the chip's own ground is the dialog's.
    Box(if (on) Modifier else Modifier.border(1.dp, c.rim, CircleShape)) {
        ChipPill(text, selected = on, role = Role.RadioButton, leading = { Icon(icon, null, tint = if (on) c.title else c.textSecondary, modifier = Modifier.size(18.dp)) }) { if (!draft.busy) draft.choose(kind) }
    }
}

/** The title the words are linked to, and the way to let it go. */
@Composable
private fun PickedTitle(plugin: VillaNetPlugin, t: VnTitle, enabled: Boolean, onUnlink: () -> Unit) {
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(Matty.RowShape).background(c.card).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TitlePicture(plugin, t.ref, if (t.kind == KIND_GAME) KIND_GAME else KIND_MOVIE, tallSize(t.ref), Modifier.size(40.dp, 60.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            foundLine(t).takeIf { it.isNotEmpty() }?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall) }
        }
        IconButton(onClick = onUnlink, enabled = enabled) { Icon(Icons.Outlined.Close, "Remove this title", tint = c.icon) }
    }
}

/** What a search found for the words, under them. */
@Composable
private fun FoundTitles(plugin: VillaNetPlugin, found: TitleLookup, lookups: VnLookups?, typed: String, onPick: (VnTitle) -> Unit, onKeep: () -> Unit, onAgain: () -> Unit) {
    val c = Matty.colors
    val small = MaterialTheme.typography.bodySmall
    val heard = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
    when (found) {
        TitleLookup.Idle -> {}
        is TitleLookup.Off -> Text(found.words, color = c.textSecondary, style = small, modifier = heard)
        is TitleLookup.Failed -> {
            Text(found.words, color = c.error, style = small, modifier = heard)
            TextButton(onClick = onAgain) { Text("Try again") }
        }
        is TitleLookup.Found -> {
            val list = found.titles.results
            if (list.isNotEmpty()) Text(titlesHead(found.kind, lookups), color = c.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
            // All the pictures' places are as wide as the widest, so that the names line up.
            val slot = if (list.any { wideArt(it.ref) }) 72.dp else 40.dp
            list.forEach { t ->
                Row(
                    Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(onClickLabel = "Choose", role = Role.Button) { onPick(t) }.heightIn(min = 56.dp).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(slot), contentAlignment = Alignment.Center) {
                        TitlePicture(plugin, t.ref, found.kind, "thumb", if (wideArt(t.ref)) Modifier.size(72.dp, 34.dp) else Modifier.size(36.dp, 54.dp), iconSize = 18.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(marked(t.title, found.query), color = c.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(foundLine(t), color = c.textSecondary, style = small)
                    }
                }
            }
            titlesNote(found.kind, found.query, found.titles, lookups)?.let { Text(it, color = c.textSecondary, style = small, modifier = heard) }
            if (list.isNotEmpty() && typed.isNotEmpty()) TextButton(onClick = onKeep) { Text("Keep “$typed” as my own title", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** [title] with the part that was typed in bold. */
private fun marked(title: String, query: String): AnnotatedString {
    val at = matchIn(title, query) ?: return AnnotatedString(title)
    return buildAnnotatedString {
        append(title)
        addStyle(SpanStyle(fontWeight = FontWeight.Bold), at.first, at.last + 1)
    }
}

// ---- when -----------------------------------------------------------------------------------------

private const val PICK_DAY = 1
private const val PICK_TIME = 2

/** The day and the time of [draft], each with Material's own picker, in the phone's time zone. */
@Composable
private fun WhenFields(plugin: VillaNetPlugin, draft: PlanDraft) {
    val c = Matty.colors
    var picking by rememberSaveable { mutableStateOf(0) }
    val zone = ZoneId.systemDefault()
    val now = rememberNow()
    val day = planDate(draft.startsAt)
    val time = timeLabel(draft.startsAt)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(day, icon = Icons.Outlined.CalendarMonth, enabled = !draft.busy, modifier = Modifier.semantics { contentDescription = "Day: $day" }) { picking = PICK_DAY }
        PillButton(time, icon = Icons.Outlined.Schedule, enabled = !draft.busy, modifier = Modifier.semantics { contentDescription = "Time: $time" }) { picking = PICK_TIME }
    }
    FreeAtTime(plugin, draft.startsAt, draft.plan?.id, now, enabled = !draft.busy) { draft.startAt(it) }
    val wrong = startTrouble(draft.startsAt, draft.plan?.startsAt, now)
    Text(wrong ?: startNote(draft.startsAt, now, zone), color = if (wrong != null) c.error else c.textSecondary, style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
    val at = timeOf(draft.startsAt, zone)
    when (picking) {
        PICK_DAY -> DayPicker(dayOf(draft.startsAt, zone), planDays(now, zone), onDismiss = { picking = 0 }) { picked ->
            picking = 0
            draft.startAt(instantOf(picked, at, zone))
        }
        PICK_TIME -> TimeOfDayPicker(at, onDismiss = { picking = 0 }) { picked ->
            picking = 0
            // The same minute again is no change: it keeps the seconds a plan made elsewhere may have.
            if (picked.hour != at.hour || picked.minute != at.minute) draft.startAt(instantOf(dayOf(draft.startsAt, zone), picked, zone))
        }
    }
}

/** The days to choose from, [days], with [day] chosen. [title] says which day is asked for, where that isn't plain. */
@Composable
internal fun DayPicker(day: LocalDate, days: ClosedRange<LocalDate>, onDismiss: () -> Unit, title: String? = null, onPick: (LocalDate) -> Unit) {
    val c = Matty.colors
    // A calendar needs height: on a phone on its side the date is typed instead.
    val short = LocalConfiguration.current.screenHeightDp < 480
    val state = rememberDatePickerState(
        initialSelectedDateMillis = pickerMillis(day),
        yearRange = minOf(day, days.start).year..maxOf(day, days.endInclusive).year,
        initialDisplayMode = if (short) DisplayMode.Input else DisplayMode.Picker,
        selectableDates = remember(day, days) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = pickerDay(utcTimeMillis).let { it in days || it == day }
            }
        },
    )
    val colors = DatePickerDefaults.colors(containerColor = c.pill)
    // Material's calendar is always 360dp wide. In a narrower window its edges, OK among them, would be cut off, so there it's drawn smaller.
    val fits = ((LocalConfiguration.current.screenWidthDp - 16) / 360f).coerceAtMost(1f)
    DatePickerDialog(
        onDismissRequest = onDismiss, colors = colors,
        modifier = if (fits < 1f) Modifier.graphicsLayer { scaleX = fits; scaleY = fits } else Modifier,
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            val picked = state.selectedDateMillis
            TextButton(onClick = { if (picked != null) onPick(pickerDay(picked)) }, enabled = picked != null) { Text("OK") }
        },
    ) {
        DatePicker(state, Modifier.verticalScroll(rememberScrollState()), colors = colors, showModeToggle = !short, title = {
            // Where Material's own stands.
            val place = Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)
            if (title != null) Text(title, place) else DatePickerDefaults.DatePickerTitle(state.displayMode, place)
        })
    }
}

/** A time of day to choose. [title] says which time is asked for, where that isn't plain. */
@Composable
internal fun TimeOfDayPicker(time: LocalTime, onDismiss: () -> Unit, title: String? = null, onPick: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(time.hour, time.minute, is24Hour = android.text.format.DateFormat.is24HourFormat(context))
    val tall = LocalConfiguration.current.screenHeightDp.dp >= TimePickerDialogDefaults.MinHeightForTimePicker
    var typed by rememberSaveable { mutableStateOf(false) }
    val mode = if (tall && !typed) TimePickerDisplayMode.Picker else TimePickerDisplayMode.Input
    // AM and PM as every other choice here: Material's own ground for them is a colour Matty has nowhere else.
    val c = Matty.colors
    TimePickerDialog(
        onDismissRequest = onDismiss, containerColor = c.pill,
        title = { if (title != null) Text(title, Modifier.padding(bottom = 20.dp)) else TimePickerDialogDefaults.Title(displayMode = mode) },
        modeToggleButton = if (tall) { { TimePickerDialogDefaults.DisplayModeToggle(onDisplayModeChange = { typed = !typed }, displayMode = mode) } } else null,
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        // What is typed can be refused (13 with AM chosen): the time is still the one before it then. The dial shows that one.
        confirmButton = {
            val valid = mode == TimePickerDisplayMode.Picker || state.isInputValid
            TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }, enabled = valid) { Text("OK") }
        },
    ) {
        if (mode == TimePickerDisplayMode.Picker) {
            TimePicker(state, colors = TimePickerDefaults.colors(periodSelectorSelectedContainerColor = c.selected, periodSelectorSelectedContentColor = c.title))
        } else {
            TimeInput(state, colors = TimeInputDefaults.colors(
                periodSelectorSelectedContainerColor = c.selected, periodSelectorSelectedContentColor = c.title,
                // Hour and minute share one ground, so only its edge tells which is being typed. The dialog's own colour, as its buttons have.
                timeTextFieldColors = TimeInputDefaults.colors().timeTextFieldColors.copy(focusedIndicatorColor = MaterialTheme.colorScheme.primary),
            ))
        }
    }
}
