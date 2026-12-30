package ceo.villa.matty.plugins.villanet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay

internal const val SETTINGS_TITLE = "Plugin settings"

/** Longer than a page takes to slide away: one still here after it was not left after all. */
private const val SLIDES_AWAY_MS = 1_000L

/** Lines of a setting's help before Read more. */
private const val HELP_LINES = 3

/**
 * The plugin's settings, for a system admin: the list of sections, and one section's settings, as
 * the server describes them ([SettingsEditing]). [of] opens one section on its own, and Back then
 * goes to where that was asked for. Kept out of captures throughout: what is typed here may be a
 * password.
 */
@Composable
internal fun PluginSettingsScreen(plugin: VillaNetPlugin, host: PluginHost, of: String?, onClose: () -> Unit) {
    KeepOutOfCaptures()
    val feature = plugin.settings
    val editing = feature.editing ?: return AdminFrame(SETTINGS_TITLE, onClose) { CenteredLoading() }
    // The page as it was when it was left, for as long as it slides away.
    var gone by remember { mutableStateOf<SettingsShown?>(null) }
    val s = gone ?: editing.state
    val autofill = LocalAutofillManager.current
    // What the settings know this page by.
    val page = remember { Any() }
    LaunchedEffect(editing) { editing.opened(of, page) }
    // Opened again before it had slid away, it is this very page that comes back: it starts over.
    // Never while another has taken its place, which a slow slide would otherwise hand it back.
    LaunchedEffect(gone) { if (gone != null) { do delay(SLIDES_AWAY_MS) while (editing.shown); gone = null; editing.opened(of, page) } }
    // A password typed here belongs to the server's setup, never to a password manager's list.
    DisposableEffect(editing) { onDispose { autofill?.cancel(); editing.covered(page) } }

    var leaving by remember { mutableStateOf(false) }
    val listScroll = rememberScrollState()
    val section = s.read?.section(s.section)

    fun leave() {
        if (gone != null) return
        gone = editing.state
        leaving = false
        editing.left()
        onClose()
    }
    fun back() {
        when {
            section != null && section.key != of -> editing.show(null)
            s.drafts.isNotEmpty() && !s.saving -> leaving = true
            else -> leave()
        }
    }
    BackHandler(enabled = gone == null) { back() }

    val bottom: (@Composable () -> Unit)? = if (s.read != null && (s.drafts.isNotEmpty() || s.trouble != null)) {
        { SaveBar(s, section, onShow = { editing.show(it) }) { feature.doing { it.save() } } }
    } else null

    when {
        s.read == null -> AdminFrame(SETTINGS_TITLE, { back() }) {
            val trouble = s.trouble
            if (trouble == null) CenteredLoading()
            else EmptyState(Icons.Outlined.Tune, trouble) {
                if (trouble != SETTINGS_NEEDED) PillButton("Try again") { feature.doing { it.load() } }
            }
        }
        // A new section starts at its top; the list is found where it was left.
        section != null -> key(section.key) {
            AdminFrame(section.title, { back() }, subtitle = SETTINGS_TITLE, bottom = bottom) {
                SectionPage(s, section, editing, plugin, host) { key -> feature.doing { it.test(key) } }
            }
        }
        else -> AdminFrame(
            SETTINGS_TITLE, { back() }, scroll = listScroll, bottom = bottom,
            header = { SearchBox(s.query, "Find a setting") { editing.search(it) } },
        ) {
            s.note?.let { Note(it) }
            val rows = sectionRows(s.read, s.drafts, s.query)
            if (rows.isEmpty()) EmptyState(Icons.Outlined.Search, "No settings found.")
            else MattyCard(padding = PaddingValues(8.dp)) {
                rows.forEach { row -> key(row.key) { SectionRowView(row) { editing.show(row.key) } } }
            }
        }
    }

    if (s.warnings.isNotEmpty() && gone == null) ConfirmDialog(
        "Save these settings?", s.warnings.joinToString("\n\n"), "Save anyway", Icons.Outlined.Settings,
        onDismiss = { editing.notConfirmed() },
    ) { feature.doing { it.save(confirm = true) } }
    if (leaving) ConfirmDialog(
        "Discard your edits?", "Nothing you changed here has been saved.", "Discard", Icons.Outlined.Settings,
        onDismiss = { leaving = false },
    ) { leave() }
}

@Composable
private fun SectionRowView(row: SectionRow, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge, color = c.text)
            if (row.note.isNotBlank()) Text(row.note, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (row.edited > 0) { Spacer(Modifier.width(12.dp)); EditedMark() }
    }
}

@Composable
private fun EditedMark() {
    val c = Matty.colors
    Text(
        "Edited", style = MaterialTheme.typography.labelMedium, color = c.accent,
        modifier = Modifier.background(c.selected, CircleShape).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** One line of news about the settings, above them. */
@Composable
private fun Note(text: String) = MattyCard(Modifier.fillMaxWidth()) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun ColumnScope.SectionPage(
    s: SettingsShown, section: SettingSection, editing: SettingsEditing, plugin: VillaNetPlugin, host: PluginHost, onTest: (String) -> Unit,
) {
    val c = Matty.colors
    val problems = s.problems
    s.note?.let { Note(it) }
    if (section.subtitle.isNotBlank()) Text(
        helpText(section.subtitle), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(horizontal = 8.dp),
    )
    section.fields.forEach { field ->
        key(field.key) {
            if (field.kind == SettingKind.Test) return@key TestCard(field, s.test?.takeIf { it.key == field.key }, s.canTest(section)) { onTest(field.key) }
            val edited = field.key in s.drafts
            SettingCard(
                field, shownValue(field, s.drafts), edited, enabled = !s.saving,
                removing = field.secret && s.drafts[field.key] == "",
                problem = problems[field.key], refused = s.refused[field.key], moved = field.key in s.moved,
                onChange = { editing.edit(field.key, it) }, onUndo = { editing.undo(field.key) }, onRemove = { editing.remove(field.key) },
            )
        }
    }
    val (here, console) = section.console.partition { adminPlaceOf(section.key, it) != null }
    if (here.isNotEmpty()) MattyCard(padding = PaddingValues(8.dp)) {
        here.forEach { name ->
            val place = adminPlaceOf(section.key, name) ?: return@forEach
            ActionRow(place.icon, name) { place.open(plugin, host) }
        }
    }
    if (console.isNotEmpty()) Text(
        "Only in the System Console: ${console.joinToString(", ")}.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        modifier = Modifier.padding(horizontal = 8.dp),
    )
}

/** The button that tries the section out as it stands here, and how that went. */
@Composable
private fun TestCard(field: SettingField, test: SettingsTest?, enabled: Boolean, onTest: () -> Unit) {
    val c = Matty.colors
    val into = remember { BringIntoViewRequester() }
    val said = test?.takeIf { !it.running }
    LaunchedEffect(said) { if (said != null) into.bringIntoView() }
    MattyCard(Modifier.fillMaxWidth().bringIntoViewRequester(into)) {
        val running = test?.running == true
        PillButton(field.name, Modifier.fillMaxWidth(), enabled = enabled || running, loading = running, onClick = onTest)
        if (said != null) Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            if (said.done.isNotEmpty()) Text(said.done, style = MaterialTheme.typography.bodyMedium, color = c.text)
            if (said.failed.isNotEmpty()) Text(said.failed, style = MaterialTheme.typography.bodyMedium, color = c.destructive)
        }
        if (field.help.isNotBlank()) Help(field.help)
    }
}

/** One setting: how it is changed, what it is for, and what there is to say of the change. */
@Composable
private fun SettingCard(
    field: SettingField, value: String, edited: Boolean, enabled: Boolean, removing: Boolean,
    problem: String?, refused: String?, moved: Boolean,
    onChange: (String) -> Unit, onUndo: () -> Unit, onRemove: () -> Unit,
) {
    val c = Matty.colors
    val into = remember { BringIntoViewRequester() }
    LaunchedEffect(refused) { if (refused != null) into.bringIntoView() }
    MattyCard(Modifier.fillMaxWidth().bringIntoViewRequester(into)) {
        when (field.kind) {
            SettingKind.Switch -> SettingSwitch(field.name, value == "true", enabled) { onChange(it.toString()) }
            SettingKind.Choice -> SettingChoices(field.name, field.options.map { it.value to it.name }, value, enabled, onChange)
            SettingKind.Minimum -> {
                val choice = minimumOf(value)
                SettingChoices(field.name, MinimumChoice.entries.map { it.name to it.label }, choice.name, enabled) { picked ->
                    onChange(minimumValue(MinimumChoice.valueOf(picked), value, field.value))
                }
                if (choice == MinimumChoice.Version) SettingText(
                    "Version", value.trim(), "0.1.41", enabled, wrong = problem != null || refused != null,
                ) { onChange(it.trim().ifEmpty { MINIMUM_UNTYPED }) }
            }
            else -> SettingText(
                field.name, value, field.placeholder, enabled, wrong = problem != null || refused != null, secret = field.secret,
                lines = if (field.kind == SettingKind.LongText) 8 else 1,
                keyboard = if (field.kind == SettingKind.Number) KeyboardType.Number else KeyboardType.Text, onChange = onChange,
            )
        }
        if (field.kind == SettingKind.Choice && field.options.none { it.value == value }) Small("Choose an option")
        if (field.secret && value.isEmpty()) Small(
            when { removing -> "Removed when you save"; field.saved -> "Saved. Type to replace it."; else -> "Not set" },
        )
        (refused ?: problem)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = c.destructive,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
        if (moved) Small(movedWords(field))
        if (field.help.isNotBlank()) Help(field.help)
        val takeAway = field.secret && field.saved && !removing
        // On a second line where one is too narrow: large text would press the last of them to a letter's width.
        if (edited || takeAway) FlowRow(horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
            if (edited) EditedMark()
            Spacer(Modifier.weight(1f))
            if (takeAway) TextButton(onClick = onRemove, enabled = enabled) { Text("Remove the saved one", color = c.destructive) }
            if (edited) TextButton(onClick = onUndo, enabled = enabled) { Text(if (removing) "Keep the saved one" else "Undo") }
        }
    }
}

@Composable
private fun Small(text: String) = Text(
    text, style = MaterialTheme.typography.bodySmall, color = Matty.colors.textSecondary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
)

@Composable
private fun SettingSwitch(name: String, on: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(Matty.RowShape).toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 48.dp).padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(name, style = MaterialTheme.typography.bodyLarge, color = Matty.colors.text, modifier = Modifier.weight(1f))
    Spacer(Modifier.width(12.dp))
    Switch(checked = on, onCheckedChange = null, enabled = enabled)
}

/** One of [choices] (what it stands for, and what it is called), under [name]. */
@Composable
private fun SettingChoices(name: String, choices: List<Pair<String, String>>, value: String, enabled: Boolean, onChange: (String) -> Unit) {
    val c = Matty.colors
    Text(name, style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
    Column(Modifier.selectableGroup().padding(top = 4.dp)) {
        choices.forEach { (stands, label) ->
            Row(
                Modifier.fillMaxWidth().clip(Matty.RowShape)
                    .selectable(value == stands, enabled = enabled, role = Role.RadioButton) { onChange(stands) }
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value == stands, onClick = null, enabled = enabled)
                Spacer(Modifier.width(12.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = c.text)
            }
        }
    }
}

@Composable
private fun SettingText(
    name: String, value: String, placeholder: String, enabled: Boolean, wrong: Boolean, secret: Boolean = false, lines: Int = 1,
    keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit,
) {
    val c = Matty.colors
    var show by remember { mutableStateOf(false) }
    // Shown in the clear once is not shown in the clear for good: the next one typed starts hidden.
    LaunchedEffect(value.isEmpty()) { if (value.isEmpty()) show = false }
    OutlinedTextField(
        value, onChange, label = { Text(name) }, enabled = enabled, isError = wrong,
        singleLine = lines == 1, minLines = if (lines > 1) 3 else 1, maxLines = lines, shape = Matty.FieldShape,
        placeholder = if (placeholder.isBlank()) null else { { Text(placeholder, color = c.textTertiary) } },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
        visualTransformation = if (secret && !show) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else keyboard),
        trailingIcon = if (secret && value.isNotEmpty()) { {
            IconButton(onClick = { show = !show }) {
                Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (show) "Hide what you typed" else "Show what you typed", tint = c.textSecondary)
            }
        } } else null,
        // Nothing here is the admin's own: no password manager fills or saves it.
        modifier = Modifier.semantics { contentDataType = ContentDataType.None }.fillMaxWidth(),
    )
}

@Composable
private fun Help(help: String) {
    val c = Matty.colors
    var open by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    Text(
        helpText(help), style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        maxLines = if (open) Int.MAX_VALUE else HELP_LINES, overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (!open) more = it.hasVisualOverflow },
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
    )
    if (more) TextButton(onClick = { open = !open }, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(if (open) "Show less" else "Read more") }
}

@Composable
internal fun helpText(help: String): AnnotatedString {
    val c = Matty.colors
    return remember(help, c) {
        buildAnnotatedString {
            helpRuns(help).forEach { run ->
                when {
                    run.bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.text)) { append(run.text) }
                    run.code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = c.codeBg)) { append(run.text) }
                    else -> append(run.text)
                }
            }
        }
    }
}

/** Save, with what stands in its way: said wherever on the page the admin is, with a way to the setting it is about. */
@Composable
private fun SaveBar(s: SettingsShown, section: SettingSection?, onShow: (String) -> Unit, onSave: () -> Unit) {
    val c = Matty.colors
    val read = s.read ?: return
    val wrong = s.problems.keys + s.refused.keys
    // The first one not already on screen.
    val elsewhere = wrong.firstNotNullOfOrNull { key -> read.sectionOf(key)?.takeIf { it.key != section?.key } }
    val said = s.trouble ?: if (s.problems.isEmpty()) null else "Not ready to save: ${s.problems.keys.mapNotNull { read.field(it)?.name }.joinToString(", ")}."
    Column(Modifier.fillMaxWidth().background(c.background).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (said != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                said, style = MaterialTheme.typography.bodySmall, color = c.destructive,
                modifier = Modifier.weight(1f).heightIn(max = 120.dp).verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (elsewhere != null) TextButton(onClick = { onShow(elsewhere.key) }) { Text("Show") }
        }
        if (s.drafts.isNotEmpty()) PillButton(
            saveWords(s.drafts.size), Modifier.fillMaxWidth(), primary = true, enabled = s.canSave || s.saving, loading = s.saving, onClick = onSave,
        )
    }
}
