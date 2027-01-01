package ceo.villa.matty.plugins.villanet

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.SwitchRow
import ceo.villa.matty.ui.lock.SecureWindow
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** On [YouScreen]: the reader's stream, its title, its bearer token ([BearerToken]), what others may do with clips of it, linking and unlinking. */
@Composable
internal fun YouStreamSection(plugin: VillaNetPlugin, host: PluginHost, token: TokenCard, toToken: Boolean, onToken: () -> Unit) {
    val access by plugin.access.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val error by plugin.error.collectAsState()
    val a = access
    val theirs = outdated
    SectionLabel("Your stream")
    when {
        theirs != null -> NoteCard(outOfStepWords(theirs))
        a == null || a.access == "unknown" ->
            if (a == null && error == null) CenteredLoading() else NoteCard("Couldn't check whether your stream is linked.", onAgain = plugin::askAgain)
        !a.linked -> NoStream(plugin)
        else -> {
            LinkedStream(plugin, host)
            if (tokenMadeHere(a)) BearerToken(plugin, token, a, toToken, onToken)
            ChatOfMyStream(plugin)
            ClipsOfMyStream(plugin, host, a)
        }
    }
}

/** What there is to say in place of something, with the way to ask again when that may help. */
@Composable
private fun NoteCard(words: String, onAgain: (() -> Unit)? = null) {
    MattyCard(Modifier.fillMaxWidth()) {
        Text(words, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary)
        if (onAgain != null) {
            Spacer(Modifier.height(10.dp))
            PillButton("Try again", onClick = onAgain)
        }
    }
}

@Composable
private fun NoStream(plugin: VillaNetPlugin) {
    var linking by rememberSaveable { mutableStateOf(false) }
    MattyCard(Modifier.fillMaxWidth()) {
        Text("No stream is linked to this account.", style = MaterialTheme.typography.bodyLarge, color = Matty.colors.text)
        Spacer(Modifier.height(4.dp))
        Text(
            "Link yours to show as live when you stream, to set its title and to decide about clips of it.",
            style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary,
        )
        Spacer(Modifier.height(12.dp))
        PillButton("Link my stream", icon = Icons.Outlined.Link, primary = true) { linking = true }
    }
    if (linking) LinkStreamDialog(plugin, "Link your stream", null) { linking = false }
}

/** [LinkForm] in a dialog, for a first stream and for another one. It closes by itself once a stream is linked. */
@Composable
internal fun LinkStreamDialog(plugin: VillaNetPlugin, title: String, note: String?, onDismiss: () -> Unit) {
    MattyDialog(title, onDismiss = onDismiss, icon = Icons.Outlined.Link, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (note != null) {
                Text(note, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary)
                Spacer(Modifier.height(8.dp))
            }
            LinkForm(plugin, "Link", onDismiss)
        }
    }
}

@Composable
private fun LinkedStream(plugin: VillaNetPlugin, host: PluginHost) {
    val mine = plugin.myStream
    val info by mine.info.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val self by host.repo.me.collectAsState()
    // Read as the page opens, whatever was known, and again once another stream is linked.
    LaunchedEffect(mine) { mine.readInfo() }
    val nothingYet = info == StreamInfo()
    LaunchedEffect(nothingYet) { if (nothingYet) mine.readInfo() }
    var editing by rememberSaveable { mutableStateOf(false) }
    var relinking by rememberSaveable { mutableStateOf(false) }
    var unlinking by rememberSaveable { mutableStateOf(false) }
    val live = ownStream(snap, self?.id.orEmpty()) != null
    MattyCard(Modifier.fillMaxWidth(), padding = RowsPadding) {
        // In as far as the rows under it, so what is said and their icons share an edge.
        Column(Modifier.padding(start = 8.dp, top = 8.dp, bottom = 4.dp)) {
            StreamTitleRow(info, onEdit = { editing = true }, onAgain = mine::readInfo)
            if (info.hidden && !live) {
                Spacer(Modifier.height(8.dp))
                Text(HIDDEN, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary, modifier = Modifier.padding(end = 8.dp))
                Spacer(Modifier.height(10.dp))
                PillButton("Show me in the list", loading = info.saving, onClick = mine::listAgain)
                Spacer(Modifier.height(4.dp))
            }
        }
        ActionRow(Icons.Outlined.Link, "Link another stream", "It takes the place of the one linked now") { relinking = true }
        ActionRow(Icons.Outlined.LinkOff, "Unlink my stream", tint = Matty.colors.destructive) { unlinking = true }
    }
    if (editing) StreamTitleDialog(plugin, info.held?.motd.orEmpty()) { editing = false }
    if (relinking) LinkStreamDialog(
        plugin, "Link another stream", "The stream linked now stays linked until this one is. Your choice about clips stays with it: clips of another stream are allowed until you switch them off.",
    ) { relinking = false }
    if (unlinking) UnlinkDialog(plugin, host) { unlinking = false }
}

/** The title as Broadcast Box has it, the wait for it, or why it can't be had. */
@Composable
internal fun StreamTitleRow(info: StreamInfo, onEdit: () -> Unit, onAgain: () -> Unit) {
    val c = Matty.colors
    val held = info.held
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Stream title", style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
            Text(
                when {
                    held == null -> if (info.trouble == null) "Loading…" else "Not known"
                    held.motd.isBlank() -> "No title"
                    else -> held.motd
                },
                style = MaterialTheme.typography.bodyLarge, color = if (held?.motd.isNullOrBlank()) c.textTertiary else c.text,
            )
        }
        if (held != null) PillIconButton(Icons.Outlined.Edit, "Change the title", enabled = !info.saving, onClick = onEdit)
    }
    if (info.trouble != null) {
        Text(info.trouble, style = MaterialTheme.typography.bodySmall, color = c.error, modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(8.dp))
        PillButton("Try again", loading = info.reading, onClick = onAgain)
    }
}

/** Writes the stream's title, or clears it. [now] is the title it has. */
@Composable
internal fun StreamTitleDialog(plugin: VillaNetPlugin, now: String, onDismiss: () -> Unit) {
    val c = Matty.colors
    val info by plugin.myStream.info.collectAsState()
    var text by rememberSaveable { mutableStateOf(titleTyped(now)) }
    var trouble by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val changed = text.trim() != now.trim()
    val save = {
        // It would be on the stream's card, for everybody.
        if (VillaNetApi.looksLikeToken(text)) trouble = "That looks like your bearer token. Everybody would see it, so it wasn't saved."
        else scope.launch {
            trouble = plugin.myStream.saveTitle(text.trim())
            if (trouble == null) { plugin.repo?.emitNotice(if (text.isBlank()) "Your stream has no title now." else "Your stream's title is saved."); onDismiss() }
        }
        Unit
    }
    MattyDialog("Stream title", onDismiss = onDismiss, icon = Icons.Outlined.Edit, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = save, enabled = changed && !info.saving) { Text(if (info.saving) "Saving…" else "Save") }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(
                value = text, onValueChange = { text = titleTyped(it); trouble = null },
                label = { Text("Title") }, placeholder = { Text("What are you streaming?") }, maxLines = 4, enabled = !info.saving,
                trailingIcon = if (text.isEmpty()) null else { { IconButton(onClick = { text = ""; trouble = null }) { Icon(Icons.Outlined.Close, "Clear the title", tint = c.icon) } } },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = Matty.FieldShape, modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
            )
            Text(
                when {
                    titleLength(text) >= STREAM_TITLE_MAX -> "That is as long as a title can be."
                    // The server lists the stream with every save.
                    info.hidden -> "Shown with your stream. Saving also shows you in the list again."
                    else -> "Shown with your stream. Leave it empty for no title."
                },
                style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp),
            )
            trouble?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = c.error, modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
    }
}

/** The time for words like "for 3 more minutes": moves on by itself while [counting]. */
@Composable
private fun rememberNow(counting: Boolean): Long {
    var turns by remember { mutableIntStateOf(0) }
    LaunchedEffect(counting) { while (counting) { delay(NOW_AGAIN_MS); turns++ } }
    return remember(turns, counting) { System.currentTimeMillis() }
}

/** Whether whoever watches may write beside the reader's streams. Not there where the server has no such chats. */
@Composable
private fun ChatOfMyStream(plugin: VillaNetPlugin) {
    val me by plugin.me.collectAsState()
    val switching by plugin.streamChat.switching.collectAsState()
    val on = switching ?: (me?.streamChat ?: return).on
    SectionLabel("Chat with your stream")
    MattyCard(Modifier.fillMaxWidth(), padding = RowsPadding) {
        Box(Modifier.padding(horizontal = 4.dp)) { SwitchRow("Let people chat with my stream", chatHint(on), on, plugin.streamChat::allow) }
    }
}

internal fun chatHint(on: Boolean): String =
    if (on) "Everybody who watches can read and write beside it. All of it is deleted when the stream ends."
    else "Nobody sees a chat with your streams until you turn it on."

/** What the reader decides about clips of their stream, what is kept of it now, and wiping that. */
@Composable
private fun ClipsOfMyStream(plugin: VillaNetPlugin, host: PluginHost, access: VnAccess) {
    val mine = plugin.myStream
    val me by plugin.me.collectAsState()
    val meTrouble by plugin.meTrouble.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val self by host.repo.me.collectAsState()
    val changes by mine.changes.collectAsState()
    val handle by mine.handle.collectAsState()
    val list by plugin.clipList.collectAsState()
    val error by plugin.error.collectAsState()
    val scope = rememberCoroutineScope()
    SectionLabel("Clips of your stream")
    if (!meOffered(access.version)) return NoteCard(ME_NEEDED)
    val said = me?.clipsStreamer
    val shown = snap
    if (said == null || shown == null) {
        if ((me == null && meTrouble == null) || (said != null && error == null)) return CenteredLoading()
        return NoteCard("What is set for clips of your stream can't be read right now.") { scope.launch { plugin.refreshMe() }; plugin.askAgain() }
    }
    val myId = self?.id.orEmpty()
    val own = ownStream(shown, myId)
    // An end that is held lets go by itself, and clips just allowed count as kept only for a while.
    val now = rememberNow(counting = own != null || shown.clipTails.any { it.userId == myId || it.handle == handle })
    val clips = ownClips(
        said.copy(allowed = changes.allow ?: said.allowed, downloads = if (said.downloads == null) null else changes.downloads ?: said.downloads),
        shown.clips, own, heldEnd(shown, myId, own, handle, now), mine.justAllowed(), now,
    )
    if (clips == null) return NoteCard(CLIPS_OFF)
    var wiping by rememberSaveable { mutableStateOf(false) }
    MattyCard(Modifier.fillMaxWidth(), padding = RowsPadding) {
        OwnClipsBody(
            clips, ofMyStreamLine(list.clips), busy = changes.busy,
            onAllow = mine::allowClips, onDownloads = mine::allowDownloads, onWipe = { wiping = true },
        )
    }
    val wipe = clips.wipe
    // Let go while it was being asked about: there is nothing to ask any more, now or later.
    LaunchedEffect(wipe == null) { if (wipe == null) wiping = false }
    if (wiping && wipe != null) MattyDialog("Wipe what is kept?", onDismiss = { wiping = false }, icon = Icons.Outlined.DeleteOutline, actions = {
        TextButton(onClick = { wiping = false }) { Text("Cancel") }
        TextButton(onClick = { wiping = false; mine.wipe(wipe) }) { Text("Wipe", color = Matty.colors.destructive) }
    }) {
        Text(
            "The last ${clips.wipeTime} of your stream goes, and so do the drafts people made from it. Clips already shared stay." +
                if (own != null) " Keeping starts again at once, while you're live." else "",
            style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary,
        )
    }
}

@Composable
internal fun OwnClipsBody(
    clips: OwnClips, count: String, busy: Boolean, onAllow: (Boolean) -> Unit, onDownloads: (Boolean) -> Unit, onWipe: () -> Unit,
) {
    val c = Matty.colors
    // A switch's row goes less far in than one with an icon: made up here, so everything in the card begins at one edge.
    clips.allowed?.let { on ->
        Box(Modifier.padding(horizontal = 4.dp)) { SwitchRow("Allow clips of my stream", if (on) "Switching this off drops what is kept, and the drafts made from it." else null, on) { if (!busy) onAllow(it) } }
    }
    Text(clips.line, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
    if (clips.wipe != null) ActionRow(Icons.Outlined.DeleteOutline, "Wipe the last ${clips.wipeTime}", tint = c.destructive, enabled = !busy, onClick = onWipe)
    clips.downloads?.let { on ->
        Box(Modifier.padding(horizontal = 4.dp)) { SwitchRow("Let people download clips of my stream", downloadsHint(on), on) { if (!busy) onDownloads(it) } }
    }
    if (count.isNotEmpty()) Text(count, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
}

/** Asks before the reader's stream is unlinked, and says what goes and what stays. From the panel's menu too. */
@Composable
internal fun UnlinkDialog(plugin: VillaNetPlugin, host: PluginHost, onDismiss: () -> Unit) {
    val me by plugin.me.collectAsState()
    val access by plugin.access.collectAsState()
    // Whether they would still be let in may have changed since it was last read.
    LaunchedEffect(plugin) { plugin.refreshMe() }
    val words = unlinkWords(plugin.displayName(), me, made = tokenMadeHere(access))
    MattyDialog("Unlink your stream?", onDismiss = onDismiss, icon = Icons.Outlined.LinkOff, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = {
            onDismiss()
            // On the session's scope, not this dialog's: a failure is reported, never thrown.
            host.repo.launchSafe { host.repo.emitNotice(plugin.unlink() ?: "Your stream is unlinked.") }
        }) { Text("Unlink", color = Matty.colors.destructive) }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(words.after, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.text)
            WordList("What goes", words.goes)
            WordList("What stays", words.stays)
        }
    }
}

@Composable
private fun WordList(title: String, lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = Matty.colors.title, modifier = Modifier.semantics { heading() })
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = Matty.colors.textSecondary) }
    }
}

/**
 * The bearer token's field: dots, and the token itself for [TOKEN_SHOWN_MS] after a tap on the
 * eye. It goes back to dots when it is sent ([sending]) and when Matty leaves the front, and no
 * screenshot or recording can be made while it can be read.
 */
@Composable
internal fun TokenField(token: String, sending: Boolean, onSend: () -> Unit, onChange: (String) -> Unit) {
    val c = Matty.colors
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (shown) { delay(TOKEN_SHOWN_MS); shown = false } }
    LaunchedEffect(sending) { if (sending) shown = false }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { shown = false }
    // The field is mostly in a dialog, whose context is not the activity itself.
    val activity = LocalActivity.current
    if (shown && activity != null) DisposableEffect(activity) {
        SecureWindow.hold(activity)
        onDispose { SecureWindow.release(activity) }
    }
    OutlinedTextField(
        value = token, onValueChange = onChange,
        label = { Text("Bearer token") }, singleLine = true,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onSend() }),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (shown) "Hide token" else "Show token for 15 seconds", tint = c.icon)
            }
        },
        // Never stored on this phone: no password manager offers to save it, or fills it in.
        shape = Matty.FieldShape, modifier = Modifier.semantics { contentDataType = ContentDataType.None }.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
    )
}

/**
 * On [YouScreen]: the Twitch, Steam and Hytale accounts the reader connected. [alone] on
 * [ConnectedAccountsScreen], which has its name on top and nothing above to say what is wrong.
 */
@Composable
internal fun YouAccountsSection(plugin: VillaNetPlugin, host: PluginHost, alone: Boolean = false) {
    val access by plugin.access.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val me by plugin.me.collectAsState()
    val meTrouble by plugin.meTrouble.collectAsState()
    val accounts by plugin.accounts.collectAsState()
    val self by host.repo.me.collectAsState()
    val busy by plugin.myStream.accountsBusy.collectAsState()
    val scope = rememberCoroutineScope()
    val a = access
    if (a == null || a.access == "unknown" || outdated != null) {
        if (!alone) return  // The section above says it.
        val error by plugin.error.collectAsState()
        val theirs = outdated
        return if (theirs != null) NoteCard(outOfStepWords(theirs))
        else if (a == null && error == null) CenteredLoading()
        else NoteCard("Your connected accounts can't be read right now.", onAgain = plugin::askAgain)
    }
    if (!alone) SectionLabel(ACCOUNTS_TITLE)
    if (!meOffered(a.version)) return NoteCard(ME_NEEDED)
    val mine = me
    if (mine == null) {
        if (meTrouble == null) return CenteredLoading()
        return NoteCard("Your connected accounts can't be read right now.") { scope.launch { plugin.refreshMe() } }
    }
    LostAccounts(plugin, mine)
    val rows = accountRows(mine, a.linked, accounts?.people?.get(self?.id.orEmpty())?.steam)
    var leaving by rememberSaveable { mutableStateOf<String?>(null) }
    if (rows.isEmpty()) NoteCard(if (a.linked) "There is no account to connect on this server." else "Connecting an account is for people who have linked their stream.")
    else MattyCard(Modifier.fillMaxWidth(), padding = RowsPadding) {
        rows.forEach { row ->
            AccountRowLine(
                row, busy = row.service in busy,
                onConnect = { host.openPanel(VILLANET_ID, mapOf(CONNECT_ARG to row.service.id)) },
                onDisconnect = { leaving = row.service.id },
            )
        }
    }
    val service = SignInService.of(leaving)
    val account = rows.firstOrNull { it.service == service && it.step == AccountStep.Disconnect }?.name
    // Disconnected elsewhere while it was being asked about.
    LaunchedEffect(account == null) { if (account == null) leaving = null }
    if (service != null && account != null) {
        val name = plugin.displayName()
        MattyDialog("Disconnect ${service.title}?", onDismiss = { leaving = null }, icon = Icons.Outlined.PersonOff, actions = {
            TextButton(onClick = { leaving = null }) { Text("Cancel") }
            TextButton(onClick = { leaving = null; plugin.myStream.disconnect(service, disconnected(service, name)) }) { Text("Disconnect", color = Matty.colors.destructive) }
        }) {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(disconnectWarning(service, account, name), style = MaterialTheme.typography.bodyMedium, color = Matty.colors.text)
                if (service == SignInService.Twitch) Text(TWITCH_ELSEWHERE, style = MaterialTheme.typography.bodySmall, color = Matty.colors.textSecondary)
            }
        }
    }
}

@Composable
internal fun AccountRowLine(row: AccountRow, busy: Boolean, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val c = Matty.colors
    val line = listOf(row.name.orEmpty(), row.line).filter { it.isNotBlank() }.joinToString(" · ")
    ActionRow(
        serviceIcon(row.service), row.service.title, line, enabled = !busy && row.step != AccountStep.None,
        trailing = {
            val (word, color) = when {
                busy -> "Working…" to c.textSecondary
                row.step == AccountStep.Connect -> "Connect" to c.accent
                row.step == AccountStep.Disconnect -> "Disconnect" to c.destructive
                else -> return@ActionRow
            }
            Spacer(Modifier.width(12.dp))
            Text(word, style = MaterialTheme.typography.labelLarge, color = color)
        },
    ) { if (row.step == AccountStep.Connect) onConnect() else onDisconnect() }
}

/** The accounts of the reader's that somebody else connected since, each until they say OK. */
@Composable
private fun LostAccounts(plugin: VillaNetPlugin, me: VnMe) {
    val busy by plugin.myStream.accountsBusy.collectAsState()
    val lost = remember(me) { lostAccounts(me) }
    lost.filter { it.service !in busy }.forEach { l ->
        NoticeCard(Icons.Outlined.AccountCircle, lostWords(l, lostDate(l.at)), "OK") { plugin.myStream.dismiss(l.service) }
    }
}

private fun lostDate(at: Long): String = if (at <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))

/** At the top of the live feed: what the reader should know of their own stream just now. */
@Composable
internal fun MyStreamNotices(plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot) {
    val mine = plugin.myStream
    val access by plugin.access.collectAsState()
    val me by plugin.me.collectAsState()
    val info by mine.info.collectAsState()
    val changes by mine.changes.collectAsState()
    val handle by mine.handle.collectAsState()
    val unseen by mine.unseen.collectAsState()
    val self by host.repo.me.collectAsState()
    val linked = access?.linked == true
    LaunchedEffect(mine, linked) { if (linked) mine.readInfoOnce() }
    var linking by rememberSaveable { mutableStateOf(false) }
    val myId = self?.id.orEmpty()
    val now = rememberNow(counting = snap.clipTails.isNotEmpty())
    val said = me?.clipsStreamer?.let { it.copy(allowed = changes.allow ?: it.allowed) }
    val kept = keptNotice(access, said, snap, myId, handle, now)
    val open = { host.openPanel(VILLANET_ID, mapOf(YOU_ARG to "1")) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        me?.let { LostAccounts(plugin, it) }
        tokenNews(access, unseen)?.let { NoticeCard(Icons.Outlined.Key, it, "My bearer token") { openToken(host) } }
        if (linked && info.hidden && ownStream(snap, myId) == null)
            NoticeCard(Icons.Outlined.VisibilityOff, HIDDEN, "Show me in the list", busy = info.saving) { mine.listAgain() }
        if (kept != null) {
            if (kept.linkToStop) NoticeCard(Icons.Outlined.ContentCut, kept.words, "Link my stream") { linking = true }
            // An older plugin has nothing to switch there: the page would only say so.
            else NoticeCard(Icons.Outlined.ContentCut, kept.words, "Clips of my stream".takeIf { meOffered(access?.version) }, onAct = open)
        }
    }
    // Linked elsewhere meanwhile: not asked for again once they unlink.
    LaunchedEffect(linked) { if (linked) linking = false }
    if (linking && linkOffered(access)) LinkStreamDialog(plugin, "Link your stream", null) { linking = false }
}

@Composable
internal fun NoticeCard(icon: ImageVector, words: String, action: String?, busy: Boolean = false, onAct: () -> Unit) {
    val c = Matty.colors
    MattyCard(Modifier.fillMaxWidth()) {
        Row {
            Icon(icon, null, tint = c.icon, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(words, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.weight(1f))
        }
        if (action != null) {
            Spacer(Modifier.height(8.dp))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { PillButton(action, loading = busy, onClick = onAct) }
        }
    }
}

/** Under the player when the stream playing is the reader's own. */
@Composable
internal fun MyStreamControls(plugin: VillaNetPlugin, host: PluginHost, s: VnStream) {
    val access by plugin.access.collectAsState()
    // One only matched to them by their username is not theirs to change.
    if (access?.linked != true || s.linkSource != "manual") return
    var editing by rememberSaveable { mutableStateOf(false) }
    val c = Matty.colors
    // As the server gives it: a title just saved, here or on the web, is on the stream a moment later.
    val title = s.motd
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text("Stream title", style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
            Text(title.ifBlank { "No title" }, style = MaterialTheme.typography.bodyMedium, color = if (title.isBlank()) c.textTertiary else c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        PillIconButton(Icons.Outlined.Edit, "Change the title") { editing = true }
        PillIconButton(Icons.Outlined.Tune, YOU_TITLE) { host.openPanel(VILLANET_ID, mapOf(YOU_ARG to "1")) }
    }
    if (editing) StreamTitleDialog(plugin, title) { editing = false }
}

/** Round a card of rows, which bring the rest of it themselves, as the cards on the profile page have it. */
internal val RowsPadding = PaddingValues(8.dp)

private const val HIDDEN = "Broadcast Box has your stream hidden from the list, so nobody here sees you go live."

/** How long the token can be read after a tap on its eye. */
internal const val TOKEN_SHOWN_MS = 15_000L

/** How often words with minutes in them are written again. */
private const val NOW_AGAIN_MS = 15_000L
