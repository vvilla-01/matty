package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MenuPickSheet
import ceo.villa.matty.ui.components.MenuSource
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.SwitchRow
import ceo.villa.matty.ui.theme.Matty

/**
 * Who may watch without a stream of their own: everybody, or the people let in one by one. And everybody
 * who has a stream: having the server look after its bearer token, resetting that, and unlinking it,
 * which keeps them from setting it up again.
 */
@Composable
internal fun AccessPage(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val repo = host.repo
    val access by plugin.access.collectAsState()
    val work = rememberWork(plugin, host)
    val list = rememberRead<VnLetInList>(plugin, "let in")
    val everybody = rememberRead<LetEverybodyRead>(plugin, "everybody")
    val keys = rememberRead<VnPublishKeys>(plugin, "publish keys")
    val refreshes = remember { Refreshes() }
    KeepRead(plugin, repo, list, work, refreshes, "Couldn't read who is let in") { it.letInList() }
    val changesSettings = access?.version?.let { it.isNotBlank() && !olderThan(it, SETTINGS_FORM_SINCE) } == true
    if (changesSettings) KeepRead(plugin, repo, everybody, work, refreshes, "Couldn't read the setting") { LetEverybodyRead(it.letEverybodyIn()) }
    KeepRead(plugin, repo, keys, work, refreshes, "Couldn't read who can't set up streaming") { it.publishKeys() }

    var query by rememberQuery()
    var letting by rememberSaveable { mutableStateOf(false) }
    var unlinking by rememberSaveable { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<VnLetInPerson?>(null) }
    var stream by remember { mutableStateOf<VnStreamPerson?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    val everybodyIn = everybody.value?.setting
    val readOnly = list.value?.readOnly == true

    ModerationPage(ModerationTopic.Access.title, plugin.displayName(), Icons.Outlined.LockOpen, list, refreshes, onClose) { d ->
        // A plugin whose settings are read and have no such switch gets no card for it.
        if (everybody.value == null || everybodyIn != null) item(key = "everybody") {
            EverybodyCard(everybodyIn, everybody.failed, changesSettings, busy = work.busy) { on ->
                val was = everybodyIn ?: return@EverybodyCard
                asking = Asking(letEverybodyWords(on)) {
                    work.run("everybody", "Couldn't change it") { api ->
                        val now = api.setLetEverybodyIn(was, on)
                        everybody.took(LetEverybodyRead(now))
                        now.warning.ifBlank { if (now.on) "Every member can watch now." else "Members can watch now once they link a stream or are let in." }
                    }
                }
            }
        }
        item(key = "add") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Let somebody in", icon = Icons.Outlined.PersonAdd, primary = true, enabled = !d.readOnly && !work.busy, loading = work.doing == "in") { letting = true }
                    PillButton("Unlink a stream", icon = Icons.Outlined.LinkOff, enabled = !work.busy, loading = work.doing == "unlink") { unlinking = true }
                }
            }
        }
        if (d.problem.isNotBlank()) item(key = "problem") { PageLine(d.problem, error = true) }
        item(key = "head") { SectionLabel(letInHead(d), Modifier.padding(start = 16.dp, top = 8.dp)) }
        // The one box searches everybody on the page: who is let in and who has a stream.
        val streams = keys.value?.people.orEmpty()
        if (searchShown(maxOf(d.people.size, streams.size), query)) item(key = "search") { SearchBox(query, "Search the list") { query = it } }
        val shown = matching(d.people, query) { listOf(it.name, it.username) }
        if (d.people.isEmpty()) item(key = "none") { PageLine("Everybody needs a stream of their own to watch" + if (everybodyIn?.on == true) ", or to be a member." else ".") }
        else if (shown.isEmpty()) item(key = "nobody") { PageLine("Nobody matches “${query.trim()}”.") }
        items(shown, key = { "in:" + it.userId }) { p ->
            PersonRow(host, p.userId, personCalled(p.name, p.username, p.userId), letInLine(p), enabled = !work.busy) { chosen = p }
        }
        // Only where the server makes bearer tokens: an older plugin has no such list.
        if (streams.isNotEmpty()) {
            item(key = "streams") { SectionLabel(STREAMS_HEAD, Modifier.padding(start = 16.dp, top = 16.dp)) }
            item(key = "streamshint") { PageLine(streamsHint(plugin.shownName)) }
            val byHand = streams.count { it.takenWithAll }
            if (byHand > 1) item(key = "takeall") {
                PillButton(takeAllLabel(byHand), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), icon = Icons.Outlined.Key, enabled = !work.busy, loading = work.doing == TAKING_ALL) {
                    asking = Asking(takeAllWords(byHand, plugin.shownName)) { takeOver(work, null, null, plugin.shownName) }
                }
            }
            val found = matching(streams, query) { listOf(it.name, it.username, it.streamKey) }
            if (found.isEmpty()) item(key = "nostream") { PageLine("Nobody matches “${query.trim()}”.") }
            items(found, key = { "stream:" + it.userId }) { p ->
                PersonRow(host, p.userId, personCalled(p.name, p.username, p.userId), streamLine(p, plugin.shownName), enabled = !work.busy) { stream = p }
            }
        }
        // Only where an admin has unlinked somebody.
        val kept = keys.value?.blocked.orEmpty()
        if (kept.isNotEmpty() || keys.failed != null) item(key = "kept") { SectionLabel(NO_SET_UP, Modifier.padding(start = 16.dp, top = 16.dp)) }
        keys.failed?.let { why -> item(key = "keptfailed") { PageLine(why, error = true) } }
        items(kept, key = { "no:" + it.userId }) { p ->
            val who = personCalled(p.name, p.username, p.userId)
            PersonRow(host, p.userId, who, keptFromSetUpLine(p), trailing = {
                TextButton(onClick = { allowSetUp(work, p.userId, who) }, enabled = !work.busy, modifier = Modifier.semantics { contentDescription = allowAgainWords(who) }) { Text(ALLOW_AGAIN) }
            }, onOpen = null)
        }
    }

    chosen?.let { p ->
        val who = personCalled(p.name, p.username, p.userId)
        RowsSheet(who, letInLine(p), onDismiss = { chosen = null }) {
            if (p.state != LET_IN_GONE) ActionRow(Icons.Outlined.Person, "Open their profile") { chosen = null; host.openUser(p.userId) }
            ActionRow(Icons.Outlined.PersonRemove, "Take off the list", if (readOnly) "The list can't be changed just now." else null, tint = Matty.colors.destructive, enabled = !readOnly) {
                chosen = null
                asking = Asking(takeOffWords(who, everybodyIn?.on)) {
                    work.run("off:${p.userId}", "Couldn't take them off the list") { it.takeOffLetIn(p.userId); takenOffWords(who) }
                }
            }
        }
    }
    stream?.let { p ->
        val who = personCalled(p.name, p.username, p.userId)
        val close = { stream = null }
        RowsSheet(who, streamLine(p, plugin.shownName), onDismiss = close) {
            if (p.state != LET_IN_GONE) ActionRow(Icons.Outlined.Person, "Open their profile") { close(); host.openUser(p.userId) }
            StreamRows(p, plugin.shownName, enabled = !work.busy, onTake = { close(); asking = Asking(takeOverWords(who, plugin.shownName, p.ends)) { takeOver(work, p.userId, who, plugin.shownName, p.ends) } }) {
                close()
                asking = Asking(resetTokenWords(who)) { resetToken(work, p.userId, who, plugin.shownName) }
            }
            if (p.state == LET_IN_ACTIVE) ActionRow(Icons.Outlined.LinkOff, "Unlink their stream", "It stops counting as theirs", tint = Matty.colors.destructive) {
                close()
                asking = Asking(unlinkWords(who, makes = true)) { work.run("unlink", "Couldn't unlink their stream") { api -> unlinkedWords(who, api.unlinkPerson(usernameOf(repo, p.userId)), plugin.shownName) } }
            }
        }
    }
    AskFirst(asking) { asking = null }
    if (letting) MenuPickSheet(repo, MenuSource.People, null, "Let somebody in", onDismiss = { letting = false }) { id, _ ->
        letting = false
        work.run("in", "Couldn't let them in") { api -> usernameOf(repo, id).let { letInDone(it, api.letIn(it)) } }
    }
    if (unlinking) MenuPickSheet(repo, MenuSource.People, null, "Unlink a stream", onDismiss = { unlinking = false }) { id, name ->
        unlinking = false
        asking = Asking(unlinkWords(name, makes = keys.value?.on == true)) {
            work.run("unlink", "Couldn't unlink their stream") { api -> unlinkedWords(name, api.unlinkPerson(usernameOf(repo, id)), plugin.shownName) }
        }
    }
    // The person whose row was open may have gone from the list meanwhile.
    LaunchedEffect(list.value) { if (chosen != null && list.value?.people?.none { it.userId == chosen?.userId } == true) chosen = null }
    // And their stream may have changed: what can be done about it is asked of the row as it is now.
    LaunchedEffect(keys.value) { stream = stream?.let { open -> keys.value?.people?.firstOrNull { it.userId == open.userId } } }
}

/** What can be done about somebody's stream, by what the server offers alone. */
@Composable
internal fun StreamRows(p: VnStreamPerson, product: String, enabled: Boolean, onTake: () -> Unit, onReset: () -> Unit) {
    if (p.canTake) ActionRow(Icons.Outlined.Key, TAKE_OVER, takeOverHint(product), enabled = enabled, onClick = onTake)
    if (p.canReset) ActionRow(Icons.Outlined.RestartAlt, RESET_TOKEN, RESET_TOKEN_HINT, tint = Matty.colors.destructive, enabled = enabled, onClick = onReset)
}

private const val TAKING_ALL = "take"

/** Has the server look after the stream of [userId], or with null after all it can. */
internal fun takeOver(work: PageWork, userId: String?, who: String?, product: String, ends: String = "") =
    work.run(if (userId == null) TAKING_ALL else "take:$userId", "Couldn't take it over") { tookOverWords(it.takeStreamsOver(userId), who, product, ends) }

internal fun resetToken(work: PageWork, userId: String, who: String, product: String) =
    work.run("reset:$userId", "Couldn't reset their bearer token") { tokenResetWords(it.resetToken(userId), who, product) }

/** Lets somebody who was unlinked set up streaming again. It takes nothing away, so nothing is asked first. */
internal fun allowSetUp(work: PageWork, userId: String, who: String) =
    work.run("setup:$userId", "Couldn't allow it again") { it.allowSetUp(userId); allowedSetUpWords(who) }

/** The setting, or null in it for a plugin whose settings don't have one. */
internal data class LetEverybodyRead(val setting: LetEverybodyIn?)

@Composable
private fun EverybodyCard(now: LetEverybodyIn?, failed: String?, offered: Boolean, busy: Boolean, onChange: (Boolean) -> Unit) {
    MattyCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), padding = PaddingValues(12.dp)) {
        if (now != null) SwitchRow("Let everybody in", EVERYBODY_HINT, now.on) { if (!busy) onChange(it) }
        else {
            val small = MaterialTheme.typography.bodySmall
            Text("Let everybody in", style = MaterialTheme.typography.bodyLarge, color = Matty.colors.text)
            Text(
                when {
                    !offered -> "This server's System Console has this switch. To change it here, the server needs Matty Plugin $SETTINGS_FORM_SINCE or newer."
                    failed != null -> failed
                    else -> "Reading the setting…"
                },
                style = small, color = if (failed != null) Matty.colors.error else Matty.colors.textSecondary, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
