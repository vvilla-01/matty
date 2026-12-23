package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay

internal const val HISTORY_TITLE = "History cleanup"

/** How often the page looks again while a count or a run is under way. */
private const val HISTORY_AGAIN_MS = 3_000L

/** This many channels are listed before Show all. */
private const val CHANNELS_FIRST = 10

private const val COUNTING = "count"
private const val CONFIRMING = "confirm"
private const val PAUSING = "pause"

/**
 * The nightly cleanup of old messages: what goes and what stays, how it stands, and counting,
 * confirming and pausing it. Nothing is deleted from here: confirming lets the server's nightly
 * runs do it, and asks first. [fromSettings]: opened from the settings, where the way back leads.
 */
@Composable
internal fun HistoryCleanupScreen(plugin: VillaNetPlugin, host: PluginHost, fromSettings: Boolean, onClose: () -> Unit) {
    val access by plugin.access.collectAsState()
    val state = rememberCard<VnHistory>(plugin, host)
    var reads by remember { mutableIntStateOf(0) }
    var confirming by remember { mutableStateOf<VnHistory?>(null) }
    val held = state.held
    LaunchedEffect(state, reads) { state.read("Couldn't read how the history cleanup stands") { history() } }
    val underWay = held != null && historyBusy(held)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(state, underWay, owner) {
        if (underWay) owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { delay(HISTORY_AGAIN_MS); state.read("Couldn't read how the history cleanup stands") { history() } }
        }
    }
    AdminFrame(HISTORY_TITLE, onClose, subtitle = plugin.displayName(), actions = {
        Pill { PillIconButton(Icons.Outlined.Refresh, "Refresh") { reads++ } }
    }) {
        val why = state.failed
        when {
            state.missing -> EmptyState(Icons.Outlined.AutoDelete, "This needs Matty Plugin $HISTORY_SINCE or newer on the server.")
            held != null -> {
                HistoryNow(held, state, onConfirm = { confirming = held }) { host.repo.emitNotice(it) }
                HistoryRules(held, if (!fromSettings && settingsOffered(access?.version.orEmpty())) { { host.openAdmin(ADMIN_SETTINGS, "history") } } else null)
                held.count?.tally?.channels?.takeIf { it.isNotEmpty() }?.let { HistoryChannels(it, held.count?.tally?.channelCount ?: 0) }
                HistoryRuns(held.runs)
            }
            why != null -> LoadFailed(Icons.Outlined.AutoDelete, why) { reads++ }
            else -> CenteredLoading()
        }
    }
    confirming?.let { asked ->
        ConfirmDialog("Delete old messages each night?", historyConfirmWords(asked), "Confirm", Icons.Outlined.AutoDelete, onDismiss = { confirming = null }) {
            confirming = null
            // The count that was shown, and no other: the server refuses one that is no longer the last.
            val startedAt = asked.count?.startedAt ?: return@ConfirmDialog
            state.run(CONFIRMING, "Couldn't confirm") { confirmHistory(startedAt).also { host.repo.emitNotice(HISTORY_CONFIRMED) } }
        }
    }
}

@Composable
private fun HistoryNow(v: VnHistory, state: CardState<VnHistory>, onConfirm: () -> Unit, say: (String) -> Unit) = MattyCard(Modifier.fillMaxWidth()) {
    CardHead(Icons.Outlined.AutoDelete, historyHead(v))
    historyLines(v).forEach { AdminText(it) }
    state.failed?.let { AdminText(AdminLine(it, Tone.Error)) }
    state.refused?.let { AdminText(AdminLine(it, Tone.Error)) }
    val free = state.busy == null
    FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val counting = state.busy == COUNTING || historyCounting(v)
        PillButton("Count", enabled = free && historyCanCount(v) || counting, loading = counting, height = 40.dp) {
            state.run(COUNTING, "Couldn't count") { countHistory() }
        }
        if (historyCanConfirm(v)) PillButton("Confirm", enabled = free || state.busy == CONFIRMING, loading = state.busy == CONFIRMING, height = 40.dp, onClick = onConfirm)
        PillButton(if (v.paused) "Resume" else "Pause", enabled = free || state.busy == PAUSING, loading = state.busy == PAUSING, height = 40.dp) {
            val pause = !v.paused
            state.run(PAUSING, if (pause) "Couldn't pause" else "Couldn't resume") { pauseHistory(pause)?.also { say(historyPauseWords(it)) } }
        }
    }
}

@Composable
private fun HistoryRules(v: VnHistory, onSettings: (() -> Unit)?) = MattyCard(Modifier.fillMaxWidth()) {
    CardHead(Icons.Outlined.Tune, if (v.on) "What goes and what stays" else "What would go and what would stay")
    historyRules(v).forEach { AdminText(AdminLine(it)) }
    if (onSettings != null) PillButton("Settings", Modifier.padding(top = 12.dp), height = 40.dp, onClick = onSettings)
}

/** The channels the last count found old messages in, those with the most first as the server sends them. */
@Composable
private fun HistoryChannels(channels: List<VnHistoryChannel>, all: Int) = MattyCard(Modifier.fillMaxWidth()) {
    val c = Matty.colors
    var more by remember { mutableStateOf(false) }
    CardHead(Icons.Outlined.Forum, "Channels in the last count")
    (if (more) channels else channels.take(CHANNELS_FIRST)).forEach { ch ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(ch.name.ifBlank { "A channel" }, style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Text(counted(ch.messages, "message"), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
    if (!more && channels.size > CHANNELS_FIRST) TextButton(onClick = { more = true }) { Text("Show all ${channels.size}") }
    else if (all > channels.size) AdminText(AdminLine("And ${counted((all - channels.size).toLong(), "more channel")}.", Tone.Quiet))
}

@Composable
private fun HistoryRuns(runs: List<VnHistoryRun>) = MattyCard(Modifier.fillMaxWidth()) {
    CardHead(Icons.Outlined.History, "The last runs")
    if (runs.isEmpty()) AdminText(AdminLine("There has been none yet.", Tone.Quiet))
    runs.forEach { AdminText(AdminLine(historyRunLine(it), if (it.notStarted.isBlank() && it.finished && it.errors.isEmpty()) Tone.Plain else Tone.Warning)) }
}
