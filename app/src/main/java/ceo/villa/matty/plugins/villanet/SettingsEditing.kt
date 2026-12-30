package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.repo.ChatRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What a save said when somebody else had changed the settings meanwhile. */
internal const val SETTINGS_CONFLICT = "The settings were changed somewhere else. Your edits are still here. Review them and save again."
/** The same, when what is on the server now is what was to be saved. */
internal const val SETTINGS_SAME = "The settings were changed somewhere else, and already stand as you had them. There is nothing left to save."
internal const val SETTINGS_UNREADABLE = "The server sent settings this version cannot read."
internal const val TEST_UNREADABLE = "The server did not say how the test went."

/**
 * A section's test, under the button [key] that asked for it: on its way until it says what worked
 * ([done]), what did not ([failed]), or both. It is about the settings as they stood then, and goes
 * as soon as any of that changes.
 */
internal class SettingsTest(val key: String, val done: String = "", val failed: String = "") {
    val running: Boolean get() = done.isEmpty() && failed.isEmpty()
}

/**
 * How the settings page stands. [read] is what the server has, null while nothing is in hand.
 * [drafts] may hold a password somebody just typed: this is never logged, written down or put in
 * a saved state, and its own words leave it out.
 */
internal data class SettingsShown(
    val read: SettingsRead? = null,
    val loading: Boolean = false,
    val saving: Boolean = false,
    /** Why there is nothing to show, or why the last thing asked for was not done. */
    val trouble: String? = null,
    /** What there is to say of the last save. */
    val note: String? = null,
    val drafts: SettingDrafts = emptyMap(),
    /** What the server said of single settings it would not take. */
    val refused: Map<String, String> = emptyMap(),
    /** Settings changed here that somebody changed on the server as well. */
    val moved: Set<String> = emptySet(),
    /** What the server wants confirmed before it saves. */
    val warnings: List<String> = emptyList(),
    /** The last test asked for, while it still is about what is on the page. */
    val test: SettingsTest? = null,
    /** The section shown, or null for the list of them. */
    val section: String? = null,
    /** What is looked for in that list. */
    val query: String = "",
) {
    val problems: Map<String, String> get() = read?.let { settingProblems(it, drafts) }.orEmpty()
    val canSave: Boolean get() = read != null && drafts.isNotEmpty() && !saving && !loading && problems.isEmpty()

    /** Whether the settings of [section] can be tried out as they stand. */
    fun canTest(section: SettingSection): Boolean =
        read != null && !saving && !loading && test?.running != true && section.fields.none { it.key in problems }

    override fun toString() = "SettingsShown(${drafts.size} changes)"
}

/** Nothing may be asked of the plugin just now: it went away, or is out of step with this Matty. */
internal class PluginNotAnswering(name: String) : java.io.IOException(VillaNetApi.notAnswering(name)), ServerError {
    override val serverMessage: String? get() = message
}

/** What to say of [e] where a page or a card says it itself: the server's own sentence when it sent one, else [failure] and why. */
internal fun ChatRepository.saidOr(failure: String, e: Throwable): String = (e as? ServerError)?.serverMessage?.trim()?.ifEmpty { null } ?: failureText(failure, e)

/** What [SettingsEditing] asks of the server, and of the app. */
internal interface SettingsPort {
    suspend fun read(): VnSettingsForm
    suspend fun save(body: JsonObject): VnSettingsSaved
    suspend fun test(route: String, body: JsonObject): VnSettingsTested
    /** What to say of [e]: the server's own sentence when it sent one, else [failure]. */
    fun words(failure: String, e: Throwable): String
    /** Said whether or not the page is on screen. */
    fun notice(text: String)
    /** The settings were saved: what the app holds of the plugin may be behind. */
    fun saved()
}

/**
 * The plugin's settings while they are looked at and changed: what the server has, and the changes
 * not saved yet. They are kept while the page is covered by another and while moving between its
 * sections, in memory only. On the main thread.
 */
internal class SettingsEditing(private val port: SettingsPort) {
    var state by mutableStateOf(SettingsShown())
        private set

    /** The page on screen, by the mark it opened with; null while none is. */
    private var page: Any? = null
    /** Whether there is one. */
    val shown get() = page != null
    /** What it was opened for. */
    private var place: String? = null
    /** Counts what was dropped: an answer to a question from before is dropped too. */
    private var era = 0

    /** The page [by] opened, at [section] when it was opened for one. Reads the settings again, over what is held. */
    suspend fun opened(section: String?, by: Any = this) {
        page = by
        // The same page shown again (a turned phone, the page over it closed) is found where it was.
        // Opened for something else, the whole list too, it is there, whatever was looked at before.
        if (section != place || state.section == null) state = state.copy(section = section)
        place = section
        if (!state.saving) load()
    }

    /**
     * The page [by] went, or another covers it: with nothing changed there is nothing to keep but
     * the place. One that has only now slid away takes nothing from the page opened after it.
     */
    fun covered(by: Any = this) {
        if (page !== by) return
        page = null
        putAway()
    }

    private fun putAway() {
        if (state.drafts.isEmpty() && !state.saving) {
            era++
            state = SettingsShown(section = state.section, query = state.query)
        }
    }

    /** The page was left, and what was changed on it given up. A save on its way still is. */
    fun left() {
        page = null
        if (state.saving) state = state.copy(section = null) else forget()
    }

    /** Nothing is held any more: the server was left, or it refuses this reader or this Matty. [why] is shown in place of the settings. */
    fun forget(why: String? = null) {
        era++
        state = SettingsShown(trouble = why)
    }

    fun show(section: String?) {
        state = state.copy(section = section, note = null, test = null)
    }

    fun search(query: String) {
        state = state.copy(query = query)
    }

    suspend fun load() {
        if (state.loading || state.saving) return
        state = state.copy(loading = true, trouble = null, note = null, test = null)
        read(conflict = false)
    }

    /** Reads the settings, and keeps the changes over them. [conflict]: a save was refused for being behind. */
    private suspend fun read(conflict: Boolean) {
        val mine = era
        val form = try {
            port.read()
        } catch (e: CancellationException) {
            if (mine == era) state = state.copy(loading = false)
            throw e
        } catch (e: Exception) {
            if (mine != era) return
            refusedAll(e)?.let { return forget(it) }
            // An older plugin has no such route. (What is in hand came from one that has.)
            val old = e is VillaNetException && e.status == 404 && !e.notRunning
            state = state.copy(loading = false, trouble = if (old) SETTINGS_NEEDED else port.words("Couldn't load the settings", e))
            return
        }
        if (mine != era) return
        val fresh = settingsReadOf(form)
        if (fresh == null) {
            state = state.copy(loading = false, trouble = SETTINGS_UNREADABLE)
            return
        }
        val held = state
        val over = rebased(held.read, fresh, held.drafts)
        state = held.copy(
            read = fresh, loading = false, drafts = over.drafts, refused = emptyMap(),
            moved = over.moved + held.moved.filter { it in over.drafts },
            // The server's question was about a change to other values than these: a save asks it anew.
            warnings = if (over.drafts.isEmpty() || fresh.revision != held.read?.revision) emptyList() else held.warnings,
            trouble = SETTINGS_CONFLICT.takeIf { conflict && over.drafts.isNotEmpty() },
            note = SETTINGS_SAME.takeIf { conflict && over.drafts.isEmpty() },
        )
    }

    /**
     * What the server refuses this reader or this Matty altogether, or null: nothing it said before
     * is shown then. A 403 without the plugin's own sentence is not its refusal but that of something
     * on the way (a proxy that takes a value for an attack, say): what was typed stays.
     */
    private fun refusedAll(e: Exception): String? =
        (e as? VillaNetException)?.takeIf { it.status == 403 && it.serverMessage != null || it.code == VillaNetApi.APP_UNVERIFIED || it.code == VillaNetApi.APP_OUTDATED }
            ?.let { port.words("Couldn't load the settings", it) }

    /** [key] was changed to [typed]. */
    fun edit(key: String, typed: String) {
        val held = state
        val field = held.read?.field(key) ?: return
        if (held.saving || field.kind == SettingKind.Test) return
        state = held.copy(drafts = drafted(held.drafts, field, typed), refused = held.refused - key, trouble = null, note = null, test = null)
    }

    /** The change to [key] is taken back. */
    fun undo(key: String) {
        val held = state
        if (held.saving) return
        state = held.copy(drafts = held.drafts - key, refused = held.refused - key, moved = held.moved - key, trouble = null, test = null)
    }

    /** The saved secret in [key] goes with the next save. */
    fun remove(key: String) {
        val held = state
        if (held.saving || held.read?.field(key)?.let { it.secret && it.saved } != true) return
        state = held.copy(drafts = held.drafts + (key to ""), refused = held.refused - key, trouble = null, note = null, test = null)
    }

    /** The server's question is answered with no. */
    fun notConfirmed() {
        state = state.copy(warnings = emptyList())
    }

    /** Sends what was changed. [confirm]: the server asked about it, and was told yes. */
    suspend fun save(confirm: Boolean = false) {
        val held = state
        val read = held.read
        if (read == null || !held.canSave || (confirm && held.warnings.isEmpty())) return
        val mine = era
        state = held.copy(saving = true, trouble = null, note = null, refused = emptyMap(), warnings = emptyList(), test = null)
        val saved = try {
            port.save(settingsBody(read, held.drafts, confirm))
        } catch (e: CancellationException) {
            if (mine == era) state = state.copy(saving = false)
            throw e
        } catch (e: Exception) {
            if (mine == era) notSaved(e)
            return
        }
        // Whatever became of the page, it was done.
        port.notice(settingsSavedWords(saved))
        port.saved()
        if (mine != era) return
        state = SettingsShown(section = state.section, query = state.query, note = settingsSavedNote(saved))
        val fresh = settingsReadOf(saved.form)
        if (fresh != null) state = state.copy(read = fresh) else if (shown) load()
        if (!shown) putAway()
    }

    /** Tries the settings around the button [key] out as they stand here, saved or not. Nothing is saved. */
    suspend fun test(key: String) {
        val held = state
        val read = held.read ?: return
        val field = read.field(key)?.takeIf { it.kind == SettingKind.Test } ?: return
        val section = read.sectionOf(key) ?: return
        if (!held.canTest(section)) return
        val asked = SettingsTest(key)
        state = held.copy(test = asked)
        // An answer about settings that no longer stand as they were asked about is not shown.
        fun answered(test: SettingsTest?) { if (state.test === asked) state = state.copy(test = test) }
        val tested = try {
            port.test(field.route, testBody(read, section, held.drafts))
        } catch (e: CancellationException) {
            answered(null)
            throw e
        } catch (e: Exception) {
            if (state.test === asked) refusedAll(e)?.let { return forget(it) }
            return answered(SettingsTest(key, failed = port.words("Couldn't run the test", e)))
        }
        val done = tested.done.trim()
        val failed = tested.failed.trim()
        answered(SettingsTest(key, done, if (done.isEmpty() && failed.isEmpty()) TEST_UNREADABLE else failed))
    }

    private suspend fun notSaved(e: Exception) {
        refusedAll(e)?.let { why ->
            if (!shown) port.notice(why)
            return forget(why)
        }
        val refusal = e as? VillaNetException
        val warnings = refusal?.warnings.orEmpty().filter { it.isNotBlank() }
        when {
            refusal?.code == "confirm" && warnings.isNotEmpty() -> {
                state = state.copy(saving = false, warnings = warnings)
                if (!shown) port.notice("The settings were not saved yet: the server asks about the change. Open Plugin settings to answer.")
            }
            refusal?.code == "conflict" -> {
                state = state.copy(saving = false, loading = true)
                read(conflict = true)
                if (!shown) port.notice(state.trouble ?: SETTINGS_SAME)
            }
            else -> {
                val words = port.words("Couldn't save the settings", e)
                val key = refusal?.setting?.takeIf { it.isNotBlank() && state.read?.field(it) != null }
                state = state.copy(saving = false, trouble = words, refused = if (key != null) mapOf(key to words) else emptyMap())
                if (!shown) port.notice(words)
            }
        }
    }
}

/** The settings page's part of the plugin: [editing] is made anew for each server, and emptied when that one is left. */
internal class SettingsFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    var editing by mutableStateOf<SettingsEditing?>(null)
        private set

    override fun attached(repo: ChatRepository, api: VillaNetApi) {
        editing = SettingsEditing(object : SettingsPort {
            override suspend fun read() = asked().settingsForm()
            override suspend fun save(body: JsonObject) = asked().saveSettings(body)
            override suspend fun test(route: String, body: JsonObject) = asked().testSettings(route, body)
            override fun words(failure: String, e: Throwable) = repo.saidOr(failure, e)
            override fun notice(text: String) = repo.emitNotice(text)
            // The round reads the reader's own document too, with what admins are told in it.
            override fun saved() = plugin.resync()

            private fun asked(): VillaNetApi = asking?.takeIf { it === api } ?: throw PluginNotAnswering(plugin.shownName)
        })
    }

    override fun forget() {
        editing?.forget()
    }

    /** Runs [work] on the session's scope: leaving the page doesn't cut a save short. */
    fun doing(work: suspend (SettingsEditing) -> Unit) {
        val e = editing ?: return
        repo?.scope?.launch { work(e) }
    }
}
