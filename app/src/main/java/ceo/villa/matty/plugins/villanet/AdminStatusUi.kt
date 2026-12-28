package ceo.villa.matty.plugins.villanet

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal const val STATUS_TITLE = "Plugin status"

/** This many sign-ins are listed before Show all. */
private const val VERDICTS_FIRST = 20

/**
 * What one card holds: the server's last answer, and what became of the last thing asked. An answer
 * that is overtaken by a newer question is dropped.
 */
@Stable
internal class CardState<T>(private val repo: ChatRepository, private val api: () -> VillaNetApi?, private val name: () -> String) {
    var held by mutableStateOf<T?>(null)
        private set
    /** Why the last read failed. What was held stays, except from a server that has no such answer. */
    var failed by mutableStateOf<String?>(null)
        private set
    /** It failed because the plugin isn't running at all, which the page says once for all its cards. */
    var away by mutableStateOf(false)
        private set
    /** The server's plugin has nothing of the kind (404). */
    var missing by mutableStateOf(false)
        private set
    /** Something was asked to be done and is on its way, by its name. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** Why it was not done. */
    var refused by mutableStateOf<String?>(null)
        private set
    private var asked = 0
    /** How the card is read, for reading it again after something was done. */
    private var reading: Pair<String, suspend VillaNetApi.() -> T>? = null

    suspend fun read(failure: String, ask: suspend VillaNetApi.() -> T) {
        reading = failure to ask
        val mine = ++asked
        runCatchingCancellable { reached().ask() }
            .onSuccess { if (mine == asked) { held = it; failed = null; missing = false; away = false } }
            .onFailure { e ->
                if (mine != asked) return@onFailure
                away = e is VillaNetException && e.notRunning
                if (e is VillaNetException && e.status == 404 && !e.notRunning) { missing = true; held = null; failed = null }
                else {
                    failed = repo.saidOr(failure, e)
                    // Nothing an admin was shown stays for somebody who no longer is one.
                    if (e is VillaNetException && e.status == 403) held = null
                }
            }
    }

    /**
     * Does [work], called [what] while it runs, on the session's scope: leaving the page doesn't
     * cut it short. What it gives back is the card as it now stands; after null the card is read
     * again, whatever came of it: what failed may have been done in part.
     */
    fun run(what: String, failure: String, work: suspend VillaNetApi.() -> T?) {
        if (busy != null) return
        busy = what
        refused = null
        repo.scope.launch {
            try {
                val now = try {
                    reached().work()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    refused = repo.saidOr(failure, e)
                    null
                }
                if (now != null) { asked++; held = now; failed = null; away = false }
                else reading?.let { (words, ask) -> read(words, ask) }
            } finally {
                busy = null
            }
        }
    }

    private fun reached(): VillaNetApi = api() ?: throw PluginNotAnswering(name())
}

@Composable
internal fun <T> rememberCard(plugin: VillaNetPlugin, host: PluginHost, vararg keys: Any?): CardState<T> {
    val api = plugin.api
    return remember(api, *keys) { CardState(host.repo, { plugin.asking?.takeIf { it === api } }, { plugin.shownName }) }
}

/**
 * How the plugin stands on this server, one card for each thing, as the cards of the System
 * Console. [of] shows the card of one section alone, for the settings that lead to it.
 */
@Composable
internal fun PluginStatusScreen(plugin: VillaNetPlugin, host: PluginHost, of: String?, onClose: () -> Unit) {
    val access by plugin.access.collectAsState()
    val version = access?.version.orEmpty()
    // Each tap on Refresh, and each thing done, has the cards read again.
    var reads by remember { mutableIntStateOf(0) }
    val cards = StatusCard.entries.filter { (of == null || it.section == of) && it.offered(version) }
    val title = cards.singleOrNull()?.takeIf { of != null }?.title ?: STATUS_TITLE
    AdminFrame(title, onClose, subtitle = plugin.displayName(), actions = {
        Pill { PillIconButton(Icons.Outlined.Refresh, "Refresh") { reads++ } }
    }) {
        if (of == STATUS_UPDATES) { key(reads) { AdminUpdateCard(plugin, host, settings = false) }; return@AdminFrame }
        // Opened from the settings, the way back is the way to them.
        val settings: ((StatusCard) -> Unit)? = if (of == null && settingsOffered(version)) { { host.openAdmin(ADMIN_SETTINGS, it.settingsAt(version)) } } else null
        val away = remember(plugin.api) { mutableStateMapOf<StatusCard, Boolean>() }
        val at = CardsAt(reads, alone = of != null, away, settings)
        if (away.isNotEmpty()) {
            val words = VillaNetApi.notRunning(plugin.shownName)
            if (away.values.any { it }) AdminText(AdminLine(words, Tone.Error)) else LoadFailed(Icons.Outlined.MonitorHeart, words) { reads++ }
        }
        cards.forEach { card ->
            key(card) {
                when (card) {
                    StatusCard.Push -> PushCard(plugin, host, at)
                    StatusCard.Voice -> VoiceCard(plugin, host, at)
                    StatusCard.AppCheck -> AppCheckCard(plugin, host, at, canApprove = settingsOffered(version))
                    StatusCard.Airtime -> AirtimeCard(plugin, host, at)
                    StatusCard.Media -> MediaCard(plugin, host, at)
                }
            }
        }
        if (cards.isEmpty()) EmptyState(Icons.Outlined.Refresh, "This server's plugin is too old to say.")
    }
}

/**
 * What the cards of the page share: how often it was asked to read again, whether one card is all
 * there is, the cards that found the plugin not running (true: with an older answer still to show),
 * and the way to a card's settings.
 */
private class CardsAt(val reads: Int, val alone: Boolean, val away: MutableMap<StatusCard, Boolean>, val settings: ((StatusCard) -> Unit)?)

/**
 * One card: its name, and [content] over the answer in hand, or that it is on its way, or why there
 * is none. Nothing at all where the server's plugin has no such answer, unless it is the only card.
 */
@Composable
private fun <T> StatusCardView(
    card: StatusCard, state: CardState<T>, at: CardsAt, loading: String = "Loading…",
    actions: (@Composable (T) -> Unit)? = null, content: @Composable ColumnScope.(T) -> Unit,
) {
    SideEffect { if (state.away) at.away[card] = state.held != null else at.away.remove(card) }
    if (state.missing && !at.alone || state.away && state.held == null) return
    val settings = at.settings
    MattyCard(Modifier.fillMaxWidth()) {
        CardHead(card.icon, card.title)
        val held = state.held
        when {
            held != null -> content(held)
            state.missing -> AdminText(AdminLine("This server's plugin does not say.", Tone.Quiet))
            state.failed == null -> AdminText(AdminLine(loading, Tone.Quiet))
        }
        state.failed?.takeIf { !state.away }?.let { AdminText(AdminLine(it, Tone.Error)) }
        state.refused?.let { AdminText(AdminLine(it, Tone.Error)) }
        if (settings != null || held != null && actions != null) FlowRow(
            Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (held != null) actions?.invoke(held)
            if (settings != null) PillButton("Settings", Modifier.semantics { contentDescription = "${card.title} settings" }, height = 40.dp) { settings(card) }
        }
    }
}

@Composable
internal fun CardHead(icon: ImageVector, title: String) = Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    val c = Matty.colors
    Icon(icon, null, tint = c.icon, modifier = Modifier.size(22.dp))
    Spacer(Modifier.width(12.dp))
    Text(title, style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.semantics { heading() })
}

@Composable
internal fun AdminText(line: AdminLine) {
    val c = Matty.colors
    Text(
        line.text, style = MaterialTheme.typography.bodyMedium,
        color = when (line.tone) { Tone.Plain -> c.text; Tone.Quiet -> c.textSecondary; Tone.Warning -> c.title; Tone.Error -> c.dnd },
        modifier = Modifier.padding(top = 4.dp).then(if (line.tone == Tone.Error) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
    )
}

/** The sentence a card starts with. */
@Composable
internal fun AdminHead(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, color = Matty.colors.title, modifier = Modifier.padding(top = 2.dp))

/** A word on a row: how one thing stands. */
@Composable
private fun Flag(text: String, color: Color) = Text(
    text, style = MaterialTheme.typography.labelSmall, color = color,
    modifier = Modifier.background(Matty.colors.selected, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
)

// ---- the cards -----------------------------------------------------------------------------------

@Composable
private fun PushCard(plugin: VillaNetPlugin, host: PluginHost, at: CardsAt) {
    val c = Matty.colors
    val state = rememberCard<VnAdminPush>(plugin, host)
    LaunchedEffect(state, at.reads) { state.read("Couldn't read how push notifications stand") { adminPush() } }
    val now = rememberNow()
    StatusCardView(StatusCard.Push, state, at) { v ->
        AdminHead(pushHead(v))
        pushLines(v).forEach { AdminText(it) }
        v.hosts.forEach { h ->
            Column(Modifier.fillMaxWidth().padding(top = 10.dp).semantics(mergeDescendants = true) {}) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(h.host, style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.weight(1f, fill = false))
                    if (h.refused > 0 || h.failing > 0) { Spacer(Modifier.width(8.dp)); Flag(if (h.refused > 0) "Refused" else "Failing", c.dnd) }
                }
                Text(pushHostLine(h, now), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
        pushTroubleLines(v).forEach { AdminText(it) }
    }
}

@Composable
private fun VoiceCard(plugin: VillaNetPlugin, host: PluginHost, at: CardsAt) {
    val state = rememberCard<VnAdminVoice>(plugin, host)
    LaunchedEffect(state, at.reads) { state.read("Couldn't read how voice stands") { adminVoice() } }
    val now = rememberNow()
    StatusCardView(StatusCard.Voice, state, at) { v -> voiceLines(v, now).forEach { AdminText(it) } }
}

@Composable
private fun AppCheckCard(plugin: VillaNetPlugin, host: PluginHost, at: CardsAt, canApprove: Boolean) {
    val c = Matty.colors
    val ctx = LocalContext.current
    val state = rememberCard<VnAdminAppCheck>(plugin, host)
    val release = rememberCard<VnRelease>(plugin, host)
    var all by remember { mutableStateOf(false) }
    var approving by remember { mutableStateOf<VerdictRow?>(null) }
    LaunchedEffect(state, at.reads) { state.read("Couldn't load the app check's results") { adminAppCheck() } }
    LaunchedEffect(release, at.reads) { release.read("Couldn't read whether this plugin is a signed release") { release() } }
    val now = rememberNow()
    StatusCardView(StatusCard.AppCheck, state, at, actions = { v ->
        if (v.minimumFrom == "latest") PillButton("Check now", loading = state.busy == CHECKING, height = 40.dp) {
            state.run(CHECKING, "Couldn't look for the newest Matty") { adminAppLatest() }
        }
    }) { v ->
        release.held?.let { r -> releaseLineOf(r.state, r.version, r.reason)?.let { AdminText(it) } }
        AdminHead(appCheckHead(v))
        appCheckLines(v, now).forEach { AdminText(it) }
        val rows = remember(v) { verdictRows(v) }
        (if (all) rows else rows.take(VERDICTS_FIRST)).forEach { row ->
            VerdictRowView(
                row, now, busy = state.busy == row.session.computer,
                onOpen = { host.openUser(row.userId) },
                // Android shows its own word that it was copied.
                onCopy = { ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Computer", fingerprintWords(row.session.computer))) },
                onApprove = if (canApprove && row.canApprove) { { approving = row } } else null,
            )
        }
        if (!all && rows.size > VERDICTS_FIRST) TextButton(onClick = { all = true }) { Text("Show all ${rows.size}") }
        if (rows.isNotEmpty()) AdminText(AdminLine(VERDICT_MEANS, Tone.Quiet))
    }
    approving?.let { row ->
        val who = if (row.username.isBlank()) "this person" else "@${row.username}"
        ConfirmDialog(
            "Approve this computer?",
            "Ask $who first: anybody signed in can offer a computer. It goes on the list of approved computers, and Matty on it then passes the app check while approval is needed.\n\n${fingerprintWords(row.session.computer)}",
            "Approve", Icons.Outlined.Computer, destructive = false, onDismiss = { approving = null },
        ) {
            approving = null
            state.run(row.session.computer, "Couldn't approve the computer") {
                val added = approveComputer(row.session.computer)
                host.repo.emitNotice(if (added) "Computer approved. Matty on it proves itself again when it next opens." else "That computer is on the list already.")
                null
            }
        }
    }
}

/** What Check now is called while it runs. */
private const val CHECKING = "check"

@Composable
private fun VerdictRowView(row: VerdictRow, now: Long, busy: Boolean, onOpen: () -> Unit, onCopy: () -> Unit, onApprove: (() -> Unit)?) {
    val c = Matty.colors
    val s = row.session
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Column(Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(onClickLabel = "Open their profile", onClick = onOpen).heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (row.username.isBlank()) "Somebody" else "@${row.username}", style = MaterialTheme.typography.bodyLarge, color = c.text)
                Flag(row.state.label, if (row.state == VerdictState.Verified) c.join else c.textSecondary)
                if (row.state == VerdictState.Verified && s.development) Flag("Development", c.textSecondary)
            }
            Text(listOf(agoWords(s.at, now), verdictVersion(s), if (s.desktop) "computer" else "").filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            if (row.state != VerdictState.Verified) oneParagraph(s.reason)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary) }
            if (s.computer.isNotBlank()) Text(fingerprintWords(s.computer), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.textSecondary)
        }
        if (s.computer.isNotBlank()) Row {
            TextButton(onClick = onCopy) { Text("Copy fingerprint") }
            if (onApprove != null) TextButton(onClick = onApprove, enabled = !busy) { Text(if (busy) "Approving" else "Approve") }
        }
    }
}

@Composable
private fun AirtimeCard(plugin: VillaNetPlugin, host: PluginHost, at: CardsAt) {
    val state = rememberCard<VnAirtimeStatus>(plugin, host)
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(state, at.reads) { state.read("Couldn't read the recorded airtime") { adminAirtime() } }
    val now = rememberNow()
    StatusCardView(StatusCard.Airtime, state, at, actions = { v ->
        if (v.hasBackup) PillButton("Restore backup", loading = state.busy != null, height = 40.dp) { asking = true }
    }) { v ->
        AdminHead(airtimeHead(v))
        airtimeLines(v, now).forEach { AdminText(it) }
    }
    if (asking) ConfirmDialog(
        "Restore the backup?", "For each streamer the larger of the two figures is kept, so nothing recorded since is lost.", "Restore",
        Icons.Outlined.Restore, destructive = false, onDismiss = { asking = false },
    ) {
        asking = false
        state.run("restore", "Couldn't restore the backup") {
            host.repo.emitNotice(restoredWords(restoreAirtime()))
            plugin.resync()
            null
        }
    }
}

@Composable
private fun MediaCard(plugin: VillaNetPlugin, host: PluginHost, at: CardsAt) {
    val state = rememberCard<VnMediaCache>(plugin, host)
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(state, at.reads) { state.read("Couldn't count the remembered titles") { adminMediaCache() } }
    StatusCardView(StatusCard.Media, state, at, loading = "Counting…", actions = { v ->
        if (mediaHeld(v)) PillButton("Forget remembered titles", loading = state.busy != null, height = 40.dp) { asking = true }
    }) { v ->
        AdminHead(mediaHead(v))
        mediaLines(v).forEach { AdminText(it) }
    }
    if (asking) ConfirmDialog(
        "Forget every remembered title?", "The pictures kept with them go too. Anything wanted again is simply looked up again.", "Forget", Icons.Outlined.Movie,
        onDismiss = { asking = false },
    ) {
        asking = false
        state.run("forget", "Couldn't forget the remembered titles") {
            host.repo.emitNotice(forgottenWords(forgetMediaCache()))
            null
        }
    }
}
