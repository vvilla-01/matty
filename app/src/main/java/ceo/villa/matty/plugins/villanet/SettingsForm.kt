package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

// The plugin's own settings, for system admins (`GET` and `PUT /admin/settings/form`): what the
// server sends, what the page makes of it, and what a save sends back. Nothing here knows a setting
// by name: a setting added to the plugin shows here with nothing to add to the app.

/** The first plugin that has its settings as a form. */
internal const val SETTINGS_SINCE = "4.10.0"

/** Whether the plugin at [version] has its settings as a form. */
internal fun settingsOffered(version: String): Boolean = version.isNotBlank() && !olderThan(version, SETTINGS_SINCE)

/** What to say on a server whose plugin is older. */
internal const val SETTINGS_NEEDED = "These settings need Matty Plugin $SETTINGS_SINCE or newer."

/** `GET /admin/settings/form`. [revision] names the values: a save carries it back, and is refused when they changed meanwhile. */
@Serializable
data class VnSettingsForm(val revision: String = "", val sections: List<VnSettingsSection> = emptyList())

@Serializable
data class VnSettingsSection(
    val key: String = "",
    val title: String = "",
    val subtitle: String = "",
    val settings: List<VnSetting> = emptyList(),
    /** What this section also has, in the System Console alone. */
    val console: List<String> = emptyList(),
)

@Serializable
data class VnSetting(
    val key: String = "",
    val name: String = "",
    /** text | longtext | number | bool | dropdown | minimum | test */
    val type: String = "",
    val help: String = "",
    val placeholder: String = "",
    val options: List<VnSettingOption> = emptyList(),
    /** Text, a whole number or a switch; left out for a [secret], of which only [set] is said. */
    val value: JsonElement? = null,
    val secret: Boolean = false,
    val set: Boolean = false,
    /** Where a `test` is sent, under the plugin's own address. */
    val route: String = "",
)

@Serializable
data class VnSettingOption(val name: String = "", val value: String = "")

/** `PUT /admin/settings/form`, saved: how many changed, which were kept as something other than what was sent, and the form as it is now. */
@Serializable
data class VnSettingsSaved(
    val changed: Int = 0,
    val adjusted: List<String> = emptyList(),
    val warning: String = "",
    val form: VnSettingsForm = VnSettingsForm(),
)

/** What a section's `test` answers: what worked, what did not, or both, each in the server's own words. */
@Serializable
data class VnSettingsTested(val done: String = "", val failed: String = "")

internal suspend fun VillaNetApi.settingsForm(): VnSettingsForm = get("/admin/settings/form", VnSettingsForm.serializer())

internal suspend fun VillaNetApi.saveSettings(body: JsonObject): VnSettingsSaved =
    put("/admin/settings/form", body, VnSettingsSaved.serializer()) ?: VnSettingsSaved()

/** Tries settings out without saving them, at the [route] the form gave for it. */
internal suspend fun VillaNetApi.testSettings(route: String, body: JsonObject): VnSettingsTested =
    post(route, body, VnSettingsTested.serializer()) ?: VnSettingsTested()

// ---- what the page works with ------------------------------------------------------------------

/** [Test] is no setting but a button: it tries the others of its section out as they stand on the page. */
internal enum class SettingKind { Text, LongText, Number, Switch, Choice, Minimum, Test }

/**
 * One setting as the page shows it. [value] is always text ("true" and "false" for a switch), and
 * empty for a [secret], which the server never sends: [saved] says whether it holds one.
 */
internal data class SettingField(
    val key: String,
    val name: String,
    val kind: SettingKind,
    val help: String = "",
    val placeholder: String = "",
    val options: List<VnSettingOption> = emptyList(),
    val value: String = "",
    val secret: Boolean = false,
    val saved: Boolean = false,
    /** Where a [SettingKind.Test] is sent. */
    val route: String = "",
)

internal data class SettingSection(
    val key: String, val title: String, val subtitle: String = "",
    val fields: List<SettingField> = emptyList(), val console: List<String> = emptyList(),
)

internal data class SettingsRead(val revision: String, val sections: List<SettingSection>) {
    fun field(key: String): SettingField? = sections.firstNotNullOfOrNull { s -> s.fields.firstOrNull { it.key == key } }
    fun section(key: String?): SettingSection? = sections.firstOrNull { it.key == key }
    fun sectionOf(key: String): SettingSection? = sections.firstOrNull { s -> s.fields.any { it.key == key } }
}

/** Where a test may be sent: what a server names is only ever one of the plugin's own routes for admins. */
private val TestRoute = Regex("/admin(/[a-z0-9-]+)+")

/** A setting this page can show, or null: a kind it does not know, or a value that is not of its kind. */
private fun fieldOf(s: VnSetting): SettingField? {
    if (s.key.isBlank() || s.name.isBlank()) return null
    if (s.type == "test") return if (TestRoute.matches(s.route)) SettingField(s.key, s.name, SettingKind.Test, s.help.trim(), route = s.route) else null
    val kind = when (s.type) {
        "text" -> SettingKind.Text
        "longtext" -> SettingKind.LongText
        "number" -> SettingKind.Number
        "bool" -> SettingKind.Switch
        "dropdown" -> SettingKind.Choice
        "minimum" -> SettingKind.Minimum
        else -> return null
    }
    val held = s.value as? JsonPrimitive
    val value = when {
        // Whatever came with it is left where it is: the page only ever says that one is saved.
        s.secret -> ""
        held == null -> return null
        kind == SettingKind.Switch -> if (held.isString) return null else held.booleanOrNull?.toString()
        kind == SettingKind.Number -> if (held.isString) return null else held.longOrNull?.toString()
        kind == SettingKind.Minimum -> held.takeIf { it.isString }?.content?.trim()
        else -> held.takeIf { it.isString }?.content
    } ?: return null
    return SettingField(s.key, s.name, kind, s.help.trim(), s.placeholder, s.options.filter { it.name.isNotBlank() }, value, s.secret, s.secret && s.set)
}

/** [form] as the page works with it, or null when it is not one. What this app cannot show is named as being in the System Console. */
internal fun settingsReadOf(form: VnSettingsForm): SettingsRead? {
    if (form.revision.isBlank()) return null
    val sections = form.sections.filter { it.key.isNotBlank() && it.title.isNotBlank() }.map { s ->
        val fields = s.settings.map { it to fieldOf(it) }
        SettingSection(
            s.key, s.title, s.subtitle.trim(), fields.mapNotNull { it.second },
            (s.console + fields.filter { it.second == null }.map { it.first.name }).filter { it.isNotBlank() },
        )
    }.filter { it.fields.isNotEmpty() || it.console.isNotEmpty() }
    return SettingsRead(form.revision, sections)
}

/**
 * The unsaved changes, by setting: the new value as text. A secret's is what was typed, or "" to
 * remove the saved one.
 */
internal typealias SettingDrafts = Map<String, String>

/** A one-line setting as it is typed or pasted: a line break around it goes, and one inside is not kept (a secret is joined up, words get a space). */
internal fun oneLineTyped(text: String, secret: Boolean): String {
    if (text.none { it == '\n' || it == '\r' }) return text
    return text.trim('\n', '\r').replace(Regex("[\\r\\n]+"), if (secret) "" else " ")
}

/** [drafts] with [field] changed to [typed]; a change back to what the server has is no longer one. */
internal fun drafted(drafts: SettingDrafts, field: SettingField, typed: String): SettingDrafts {
    val value = when (field.kind) {
        SettingKind.LongText, SettingKind.Switch, SettingKind.Choice -> typed
        else -> oneLineTyped(typed, field.secret)
    }
    // An emptied secret leaves the saved one alone: removing it is asked for by its own button. Spaces
    // alone do too: the server would keep them as no secret at all.
    return if (value == field.value || field.secret && value.isBlank()) drafts - field.key else drafts + (field.key to value)
}

/** What [field] shows with [drafts] over it. */
internal fun shownValue(field: SettingField, drafts: SettingDrafts): String = drafts[field.key] ?: field.value

/** The most one text may hold, in bytes, as the server counts. */
internal const val SETTING_TEXT_MAX = 64 * 1024

private val WholeNumber = Regex("-?[0-9]{1,9}")
private val VersionNumber = Regex("[0-9]{1,9}(\\.[0-9]{1,9}){2}")

/** What is wrong with [value] for [field] before the server is asked, or null. */
internal fun settingProblem(field: SettingField, value: String): String? = when {
    field.kind == SettingKind.Number && !WholeNumber.matches(value.trim()) -> "Enter a whole number."
    field.kind == SettingKind.Minimum && minimumOf(value) == MinimumChoice.Version && !VersionNumber.matches(value.trim()) -> "Enter a version such as 0.1.41."
    value.length > SETTING_TEXT_MAX / 4 && value.toByteArray().size > SETTING_TEXT_MAX -> "This is longer than 64 KB."
    else -> null
}

/** The settings whose change cannot be sent as it is, and why. */
internal fun settingProblems(read: SettingsRead, drafts: SettingDrafts): Map<String, String> =
    drafts.mapNotNull { (key, value) -> read.field(key)?.let { f -> settingProblem(f, value) }?.let { key to it } }.toMap()

/** The ways the oldest Matty a server answers can be set. */
internal enum class MinimumChoice(val label: String) {
    None("No minimum"), Latest("The latest release of Matty"), Version("This version or newer")
}

internal const val MINIMUM_LATEST = "latest"

/** "This version or newer", with no version typed yet: not a value, and never "no minimum". */
internal const val MINIMUM_UNTYPED = " "

internal fun minimumOf(value: String): MinimumChoice = when {
    value.isEmpty() -> MinimumChoice.None
    value.trim().equals(MINIMUM_LATEST, ignoreCase = true) -> MinimumChoice.Latest
    else -> MinimumChoice.Version
}

/** The value [choice] stands for, keeping a version already in [now], else the one the server has ([saved]). */
internal fun minimumValue(choice: MinimumChoice, now: String, saved: String = ""): String = when (choice) {
    MinimumChoice.None -> ""
    MinimumChoice.Latest -> MINIMUM_LATEST
    MinimumChoice.Version -> listOf(now, saved).firstOrNull { minimumOf(it) == MinimumChoice.Version } ?: MINIMUM_UNTYPED
}

/** What a save sends: only what changed, from the values [read] was made of. */
internal fun settingsBody(read: SettingsRead, drafts: SettingDrafts, confirm: Boolean): JsonObject = buildJsonObject {
    put("revision", read.revision)
    put("changes", changesOf(read, drafts))
    put("confirm", confirm)
}

/** What a test of [section] sends: its own unsaved changes. Those of the other sections have no part in it. */
internal fun testBody(read: SettingsRead, section: SettingSection, drafts: SettingDrafts): JsonObject = buildJsonObject {
    put("changes", changesOf(read, drafts.filterKeys { key -> section.fields.any { it.key == key } }))
}

/** [drafts], each as its kind. */
private fun changesOf(read: SettingsRead, drafts: SettingDrafts): JsonObject = buildJsonObject {
    drafts.forEach { (key, value) ->
        val field = read.field(key) ?: return@forEach
        when (field.kind) {
            SettingKind.Number -> put(key, value.trim().toInt())
            SettingKind.Switch -> put(key, value == "true")
            SettingKind.Minimum -> put(key, value.trim())
            SettingKind.Test -> Unit
            else -> put(key, value)
        }
    }
}

/** Changes made over an older read, kept over a newer one: [drafts], and those whose setting somebody changed meanwhile ([moved]). */
internal data class Rebased(val drafts: SettingDrafts, val moved: Set<String>)

/** [drafts], made over [old], over [fresh]: what the server now has anyway, or no longer has at all, is not a change any more. */
internal fun rebased(old: SettingsRead?, fresh: SettingsRead, drafts: SettingDrafts): Rebased {
    val kept = drafts.filter { (key, value) ->
        val f = fresh.field(key)
        when {
            f == null -> false
            // What a secret holds is never known: only that there is nothing left to remove.
            f.secret -> value.isNotEmpty() || f.saved
            else -> value != f.value
        }
    }
    val moved = kept.keys.filter { key ->
        val was = old?.field(key)
        val now = fresh.field(key)
        was != null && now != null && (was.value != now.value || was.saved != now.saved)
    }.toSet()
    return Rebased(kept, moved)
}

/** What to say of a setting changed here and, meanwhile, on the server: what it is there now, where that can be said in a word. */
internal fun movedWords(field: SettingField): String {
    val now = when {
        field.secret || field.kind == SettingKind.LongText -> null
        field.kind == SettingKind.Switch -> if (field.value == "true") "on" else "off"
        field.kind == SettingKind.Choice -> field.options.firstOrNull { it.value == field.value }?.name
        field.value.isEmpty() -> "empty"
        else -> field.value
    }
    return "Somebody else changed this meanwhile." + if (now != null) " On the server it is now: $now." else ""
}

/** One row of the list of sections. [note] is what was found in it while searching, else what it is about. */
internal data class SectionRow(val key: String, val title: String, val note: String, val edited: Int)

/** The sections with [query] in their title or in the name of something in them; all of them for an empty one. */
internal fun sectionRows(read: SettingsRead, drafts: SettingDrafts, query: String): List<SectionRow> {
    val term = query.trim()
    return read.sections.mapNotNull { s ->
        val found = if (term.isEmpty()) emptyList() else (s.fields.map { it.name } + s.console).filter { it.contains(term, ignoreCase = true) }
        if (term.isNotEmpty() && found.isEmpty() && !s.title.contains(term, ignoreCase = true)) return@mapNotNull null
        SectionRow(s.key, s.title, found.joinToString(", ").ifEmpty { plainHelp(s.subtitle) }, s.fields.count { it.key in drafts })
    }
}

/** What the Save button says for [n] changes. */
internal fun saveWords(n: Int): String = if (n == 1) "Save 1 change" else "Save $n changes"

/** What was saved, in one notice: what the server kept differently, and its word on what was saved, if any. */
internal fun settingsSavedWords(saved: VnSettingsSaved): String =
    listOfNotNull("Matty Plugin settings saved.", settingsSavedNote(saved)).joinToString(" ")

/** What there is to say of a save besides that it was done, or null. */
internal fun settingsSavedNote(saved: VnSettingsSaved): String? = listOfNotNull(
    saved.adjusted.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { "The server corrected: ${it.joinToString(", ")}." },
    saved.warning.trim().ifEmpty { null },
).joinToString(" ").ifEmpty { null }

/** A stretch of a setting's help, as the System Console would draw it. */
internal data class HelpRun(val text: String, val bold: Boolean = false, val code: Boolean = false)

/** [help] with its `**bold**` and `` `code` `` told apart. A mark that is never closed is only a character. */
internal fun helpRuns(help: String): List<HelpRun> {
    val out = mutableListOf<HelpRun>()
    var at = 0
    HelpMarks.findAll(help).forEach { m ->
        if (m.range.first > at) out += HelpRun(help.substring(at, m.range.first))
        val bold = m.groupValues[1]
        out += if (bold.isNotEmpty()) HelpRun(bold, bold = true) else HelpRun(m.groupValues[2], code = true)
        at = m.range.last + 1
    }
    if (at < help.length) out += HelpRun(help.substring(at))
    return out
}

private val HelpMarks = Regex("\\*\\*([^*]+)\\*\\*|`([^`]+)`")

/** [help] without its marks. */
internal fun plainHelp(help: String): String = helpRuns(help).joinToString("") { it.text }
