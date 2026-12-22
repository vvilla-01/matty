package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.dateLabel
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MenuPickSheet
import ceo.villa.matty.ui.components.MenuSource
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.rememberSheetScrolling
import ceo.villa.matty.ui.theme.Matty

/** The sounds in [list] whose own name, or whose owner's, has [query] in it. */
internal fun adminSoundsFound(list: List<VnAdminSound>, query: String): List<VnAdminSound> {
    val q = query.trim()
    return if (q.isEmpty()) list else list.filter { it.name.contains(q, ignoreCase = true) || it.owner.contains(q, ignoreCase = true) }
}

/** "12 sounds from 4 people". */
internal fun adminSoundTotals(t: VnAdminSounds.Totals): String =
    if (t.sounds == 0) "No sounds" else "${soundCount(t.sounds)} from ${if (t.people == 1) "1 person" else "${t.people} people"}"

/** Something an admin is about to do that can't simply be taken back, by what the question names. */
private sealed interface AdminAsk : java.io.Serializable {
    data class Delete(val id: String, val name: String, val owner: String) : AdminAsk
    data class Stop(val userId: String, val name: String) : AdminAsk
    data object Restart : AdminAsk { private fun readResolve(): Any = Restart }
}

/**
 * For system admins: every sound of the board with who added it, to hear and to delete, and the
 * people who may not use the board. It is the server's own list, asked for each time.
 */
@Composable
internal fun AdminSoundsSheet(plugin: VillaNetPlugin, host: PluginHost, onDismiss: () -> Unit) {
    val c = Matty.colors
    val repo = host.repo
    val sounds = plugin.sounds
    val name = plugin.displayName()
    var list by remember { mutableStateOf<VnAdminSounds?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var ask by rememberSaveable { mutableStateOf<AdminAsk?>(null) }
    var gone by remember { mutableStateOf(false) }
    LaunchedEffect(plugin, tries) { failed = plugin.trying("Couldn't load the sounds") { list = it.adminSounds() } }
    DisposableEffect(Unit) { onDispose { gone = true; sounds.stopListening() } }

    /** One change at a time, on the server's scope: closing the sheet doesn't cut it short. */
    fun change(done: String, failure: String, what: suspend (VillaNetApi) -> Unit) {
        if (busy) return
        busy = true
        said = null
        repo.launchAction(failure) {
            try {
                val words = plugin.trying(failure, what) ?: done
                if (gone) repo.emitNotice(words) else said = words
                tries++
                sounds.desk.value?.read()
            } finally {
                busy = false
            }
        }
    }
    fun setBlocked(userId: String, who: String, blocked: Boolean) = change(
        if (blocked) "$who can't use the soundboard any more." else "$who can use the soundboard again.",
        if (blocked) "Couldn't stop $who" else "Couldn't let $who back",
    ) { api -> api.blockFromSounds(usernameOf(repo, userId), blocked) }

    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        val now = list
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f)) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Everybody's sounds", color = c.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                if (now != null) Text(adminSoundTotals(now.totals), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            (said ?: failed?.takeIf { now != null })?.let {
                Text(it, color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
            when {
                now != null -> AdminSoundRows(
                    now, name, busy, onSound = { chosen = it.id },
                    onCheck = { change("$name can play sounds now.", "Couldn't check") { api -> api.checkSoundBot().let { if (!it.ok) throw SoundBotAway(it.line) } } },
                    onRestart = { ask = AdminAsk.Restart }, onLet = { setBlocked(it.userId, it.name, false) }, onStop = { picking = true },
                )
                failed != null -> LoadFailed(Icons.Outlined.MusicNote, failed.orEmpty()) { failed = null; tries++ }
                else -> CenteredLoading()
            }
        }
    }
    list?.sounds?.firstOrNull { it.id == chosen }?.let { sound ->
        AdminSoundMenu(
            plugin, sound, stopped = list?.blocked.orEmpty().any { it.userId == sound.ownerId }, onDismiss = { chosen = null },
            onDelete = { chosen = null; ask = AdminAsk.Delete(sound.id, sound.name, sound.owner) },
            onStop = { chosen = null; ask = AdminAsk.Stop(sound.ownerId, sound.owner) },
            onLet = { chosen = null; setBlocked(sound.ownerId, sound.owner, false) },
        )
    }
    if (picking) MenuPickSheet(repo, MenuSource.People, null, "Who may not use the soundboard?", onDismiss = { picking = false }) { id, who -> picking = false; ask = AdminAsk.Stop(id, who) }
    when (val a = ask) {
        is AdminAsk.Delete -> ConfirmDialog("Delete “${a.name}”?", "${a.owner} added it. It goes from the soundboard for everybody.", "Delete", Icons.Outlined.DeleteOutline, onDismiss = { ask = null }) {
            ask = null
            change("Deleted “${a.name}”.", "Couldn't delete the sound") { api ->
                try { api.adminRemoveSound(a.id) } catch (e: VillaNetException) { if (e.code != "gone") throw e }
            }
        }
        is AdminAsk.Stop -> ConfirmDialog("Stop ${a.name}?", "They can't play or add sounds until you let them again. The sounds they added stay.", "Stop them", Icons.Outlined.Block, onDismiss = { ask = null }) {
            ask = null
            setBlocked(a.userId, a.name, true)
        }
        AdminAsk.Restart -> ConfirmDialog(
            "Start an empty soundboard?", "Every sound on the board that can't be read is lost, and so is the list of people who may not use it.", "Start empty", Icons.Outlined.RestartAlt, onDismiss = { ask = null },
        ) { ask = null; change("The soundboard is empty now. Sounds can be added again.", "Couldn't start the soundboard") { it.restartSounds() } }
        null -> {}
    }
}

/** The plugin still can't play into voice: the server's line on why. */
private class SoundBotAway(line: String) : java.io.IOException(line), ceo.villa.matty.data.api.ServerError {
    override val serverMessage: String? = line.trim().ifEmpty { null }
}

/** The account name the server is told of [userId] by. */
private suspend fun usernameOf(repo: ChatRepository, userId: String): String = repo.users.value[userId]?.username ?: repo.client.user(userId).username

@Composable
private fun AdminSoundRows(
    list: VnAdminSounds, name: String, busy: Boolean,
    onSound: (VnAdminSound) -> Unit, onCheck: () -> Unit, onRestart: () -> Unit, onLet: (VnSoundBlocked) -> Unit, onStop: () -> Unit,
) {
    val c = Matty.colors
    var query by rememberSaveable { mutableStateOf("") }
    val state = rememberLazyListState()
    val scrolling = rememberSheetScrolling { state.canScrollForward || state.canScrollBackward }
    val searched = list.sounds.size >= SEARCH_FROM
    val found = remember(list, query, searched) { if (searched) adminSoundsFound(list.sounds, query) else list.sounds }
    LazyColumn(Modifier.fillMaxWidth().nestedScroll(scrolling.connection), state, contentPadding = PaddingValues(horizontal = 12.dp), overscrollEffect = scrolling.overscroll) {
        if (!list.readable) item(key = "unreadable") {
            AdminNote("The list of sounds can't be read, so nothing can be played, added or changed. You can start again with an empty soundboard.", "Start an empty soundboard", busy, onRestart)
        } else if (!list.on) item(key = "off") {
            AdminNote("The soundboard is switched off in the System Console. The sounds stay until they are deleted.", null, busy) {}
        } else if (!list.bot.ok) item(key = "bot") {
            AdminNote(list.bot.line.ifBlank { "$name can't play into voice just now." }, "Check again", busy, onCheck)
        }
        if (searched) item(key = "search") { SearchBox(query, "Search sounds and people") { query = it } }
        if (list.sounds.isEmpty() && list.readable) item(key = "none") { EmptyState(Icons.Outlined.MusicNote, "No sounds yet", "Nobody has added one.") }
        else if (found.isEmpty() && list.readable) item(key = "unfound") { Text("No sound matches.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
        items(found, key = { it.id }) { sound ->
            val line = "${sound.owner} · ${soundSeconds(sound.ms)}" + if (sound.at > 0) " · ${dateLabel(sound.at)}" else ""
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !busy, onClickLabel = "What to do with it") { onSound(sound) }.padding(horizontal = 8.dp, vertical = 8.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "${sound.name}, $line" + if (sound.ok) "" else ", damaged" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) { SoundGlyph(sound.emoji, 28.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).clearAndSetSemantics {}) {
                    Text(sound.name, color = c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(line, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (!sound.ok) Text("Its sound is damaged and can't be played.", color = c.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (list.readable) {
            item(key = "blocked-label") { SectionLabel("May not use the soundboard", Modifier.padding(top = 12.dp)) }
            if (list.blocked.isEmpty()) item(key = "blocked-none") { Text("Nobody.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) }
            items(list.blocked, key = { "blocked:${it.userId}" }) { b ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(b.name, color = c.text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (b.at > 0) Text("Since ${dateLabel(b.at)}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    // An account that is gone has no name to let back in by.
                    if (b.username.isNotEmpty()) PillButton("Let them", height = 40.dp, enabled = !busy, modifier = Modifier.minimumInteractiveComponentSize()) { onLet(b) }
                }
            }
            item(key = "stop") { ActionRow(Icons.Outlined.PersonOff, "Stop somebody", "From playing and adding sounds", enabled = !busy, onClick = onStop) }
        }
        item(key = "end") { Spacer(Modifier.navigationBarsPadding().height(16.dp)) }
    }
}

@Composable
private fun AdminNote(words: String, action: String?, busy: Boolean, onAction: () -> Unit) {
    val c = Matty.colors
    MattyCard(Modifier.fillMaxWidth().padding(vertical = 6.dp), color = c.pill) {
        Text(words, color = c.text, style = MaterialTheme.typography.bodyMedium)
        if (action != null) {
            Spacer(Modifier.height(10.dp))
            PillButton(action, loading = busy, onClick = onAction)
        }
    }
}

@Composable
private fun AdminSoundMenu(plugin: VillaNetPlugin, sound: VnAdminSound, stopped: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onStop: () -> Unit, onLet: () -> Unit) {
    val c = Matty.colors
    val sounds = plugin.sounds
    val playing by sounds.player.playing.collectAsState()
    val fetching by sounds.fetching.collectAsState()
    var trouble by remember { mutableStateOf<String?>(null) }
    val key = "admin:${sound.id}"
    DisposableEffect(Unit) { onDispose { sounds.stopListening() } }
    RowsSheet(sound.name, "${soundSeconds(sound.ms)} · added by ${sound.owner}", onDismiss) {
        trouble?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        val hearing = playing?.key == key
        ActionRow(
            if (hearing) Icons.Filled.Stop else Icons.Outlined.Hearing, if (hearing) "Stop" else if (fetching == key) "Getting it" else "Listen",
            if (sound.ok) "Only you hear it" else "It is damaged and can't be played", enabled = sound.ok,
        ) {
            trouble = null
            sounds.listen(key, { it.adminSoundPackets(sound.id) }) { trouble = it }
        }
        ActionRow(Icons.Outlined.DeleteOutline, "Delete", "From the soundboard, for everybody", tint = c.destructive, onClick = onDelete)
        if (stopped) ActionRow(Icons.Outlined.LockOpen, "Let ${sound.owner} use the soundboard again", onClick = onLet)
        else ActionRow(Icons.Outlined.Block, "Stop ${sound.owner} from using the soundboard", "The sounds they added stay", tint = c.destructive, onClick = onStop)
    }
}
