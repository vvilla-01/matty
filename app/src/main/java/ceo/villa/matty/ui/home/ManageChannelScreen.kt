package ceo.villa.matty.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.repo.ChannelField
import ceo.villa.matty.data.repo.ChannelRights
import ceo.villa.matty.data.repo.attempt
import ceo.villa.matty.data.repo.channelFieldProblem
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.WordsDialog
import ceo.villa.matty.ui.theme.Matty

/**
 * What the reader may do in [ch]: what the server last said at once, so that rows which depend on
 * it don't push the others down a moment later; null until it said so once. Asked again behind
 * that, and when their roles or the kind of channel change. [fresh] asks the server at once, for a
 * page that is about it: that goes by nothing remembered, which might turn somebody away who may
 * by now, and is null until the answer.
 */
@Composable
internal fun rememberChannelRights(ch: Channel?, fresh: Boolean = false): ChannelRights? {
    val repo = LocalRepo.current
    val members by repo.members.collectAsState()
    val me by repo.me.collectAsState()
    val changes by repo.channelRights.changes.collectAsState()
    var rights by remember(ch?.id) { mutableStateOf(if (fresh) null else ch?.let(repo.channelRights::last)) }
    var asked by remember(ch?.id) { mutableStateOf(false) }
    LaunchedEffect(ch?.id, ch?.type, ch?.name, ch?.deleteAt, members[ch?.id]?.roles, me?.roles, changes) {
        if (ch == null) return@LaunchedEffect
        val now = fresh && !asked
        asked = true
        rights = repo.channelRights.of(ch, now, orLast = !fresh)
    }
    return rights
}

/** Closes the pages about a channel once it is no longer among the reader's: left, archived, or taken out of it. */
@Composable
internal fun CloseWhenGone(nav: Navigator, channelId: String) {
    val channels by nav.repo.channels.collectAsState()
    val gone = channelId !in channels
    LaunchedEffect(gone) { if (gone) nav.closePagesOf(channelId) }
}

/** What a page says when the server didn't tell what the reader may do. */
internal const val RIGHTS_UNKNOWN = "Matty couldn't check what your roles allow here, so your server may turn some of this down."

private enum class ManageStep { Name, Purpose, Header, Address, Privacy, Archive }

/** Changing a channel: its words and address, its people, who can find it, and archiving it. Only what the reader's roles allow is there. */
@Composable
fun ManageChannelScreen(nav: Navigator, channelId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    CloseWhenGone(nav, channelId)
    val ch = channels[channelId] ?: return
    val rights = rememberChannelRights(ch, fresh = true)
    var step by remember { mutableStateOf<ManageStep?>(null) }
    PageColumn(Modifier.fillMaxSize().background(c.background)) {
        item { FloatingTopBar("Manage channel", subtitle = repo.channelTitle(ch), onBack = { nav.pop() }) }
        when {
            rights == null -> item { CenteredLoading() }
            !rights.any -> item { EmptyState(Icons.Outlined.Tune, "You can't change this channel", "Your roles don't allow it. Ask one of its channel admins.") }
            else -> item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!rights.known) Text(RIGHTS_UNKNOWN, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(horizontal = 8.dp))
                    ManageCards(ch, rights, onStep = { step = it }, onAdd = { nav.push(Route.AddPeople(channelId)) }, onMembers = { nav.push(Route.ChannelMembers(channelId)) })
                }
            }
        }
    }
    when (val s = step) {
        null -> {}
        ManageStep.Name -> FieldDialog(ch, ChannelField.Name, "Channel name", Icons.Outlined.Edit) { step = null }
        ManageStep.Purpose -> FieldDialog(ch, ChannelField.Purpose, "Purpose", Icons.AutoMirrored.Outlined.Notes, "Says what the channel is for, where people browse channels.") { step = null }
        ManageStep.Header -> FieldDialog(ch, ChannelField.Header, "Header", Icons.Outlined.VerticalAlignTop, "Shown at the top of the channel. Links and other formatting work here.") { step = null }
        ManageStep.Address -> FieldDialog(ch, ChannelField.Address, "Address", Icons.Outlined.Link,
            "The last part of the channel's link. Links and mentions made with the old address stop working.") { step = null }
        ManageStep.Privacy -> PrivacyDialog(ch) { step = null }
        ManageStep.Archive -> ConfirmDialog("Archive ${repo.channelTitle(ch)}?", ARCHIVE_WORDS, "Archive", Icons.Outlined.Archive, onDismiss = { step = null }) {
            step = null
            repo.launchAction("Couldn't archive the channel") {
                val name = repo.channelTitle(ch)
                repo.archiveChannel(ch.id)
                nav.conversationGone(ch.id)
                repo.emitNotice("Archived $name")
            }
        }
    }
}

internal const val ARCHIVE_WORDS = "It closes for everybody in it, and nobody can write there any more. An admin can bring it back from the web app."
internal const val MAKE_PRIVATE_WORDS = "Only people who are added can find it and read it from then on. Everybody in it now stays."
internal const val MAKE_PUBLIC_WORDS = "Everybody on the team can then find it, join it and read everything written there so far."

/** The rows of the page, by what [rights] allow. */
@Composable
private fun ManageCards(ch: Channel, rights: ChannelRights, onStep: (ManageStep) -> Unit, onAdd: () -> Unit, onMembers: () -> Unit) {
    val c = Matty.colors
    if (rights.edit) MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
        SectionLabel("Details")
        ActionRow(Icons.Outlined.Edit, "Name", ch.displayName) { onStep(ManageStep.Name) }
        ActionRow(Icons.AutoMirrored.Outlined.Notes, "Purpose", firstLine(ch.purpose)) { onStep(ManageStep.Purpose) }
        ActionRow(Icons.Outlined.VerticalAlignTop, "Header", firstLine(ch.header)) { onStep(ManageStep.Header) }
        if (rights.address) ActionRow(Icons.Outlined.Link, "Address", ch.name) { onStep(ManageStep.Address) }
    }
    MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
        SectionLabel("People")
        if (rights.people) ActionRow(Icons.Outlined.PersonAdd, "Add people", onClick = onAdd)
        ActionRow(Icons.Outlined.Groups, "Members", if (rights.people || rights.roles) "Roles, and who stays" else null, onClick = onMembers)
    }
    if (rights.convert || rights.archive) MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
        if (rights.convert) {
            if (ch.isPrivate) ActionRow(Icons.Outlined.Public, "Make public", "Everybody on the team can join") { onStep(ManageStep.Privacy) }
            else ActionRow(Icons.Outlined.Lock, "Make private", "Only people who are added") { onStep(ManageStep.Privacy) }
        }
        if (rights.archive) ActionRow(Icons.Outlined.Archive, "Archive channel", tint = c.destructive) { onStep(ManageStep.Archive) }
    }
}

/** What a row says of a longer text: its first line, or that there is none. */
internal fun firstLine(text: String): String = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.let { if (it.length > 90) it.take(90).trimEnd() + "…" else it } ?: "None yet"

/** Changes one of a channel's own texts. It starts from what the channel said when this opened, and says so when that isn't true any more. */
@Composable
private fun FieldDialog(ch: Channel, field: ChannelField, title: String, icon: ImageVector, hint: String? = null, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val opened = remember { field.of(ch) }
    val taken = remember { repo.channels.value.values.filter { it.teamId == ch.teamId && it.id != ch.id }.mapTo(HashSet()) { it.name } }
    WordsDialog(
        title, title, "Save", initial = opened, icon = icon, hint = hint,
        lines = when (field) { ChannelField.Header -> 8; ChannelField.Purpose -> 5; else -> 1 },
        max = field.max, length = field::length, problem = { channelFieldProblem(field, it, taken) }, onDismiss = onDismiss,
    ) { typed ->
        if (field.tidy(typed) == opened) null else repo.attempt("Couldn't save it") { repo.saveChannelField(ch.id, field, opened, typed) }
    }
}

@Composable
private fun PrivacyDialog(ch: Channel, onDone: () -> Unit) {
    val repo = LocalRepo.current
    val private = !ch.isPrivate
    val name = repo.channelTitle(ch)
    ConfirmDialog(if (private) "Make $name private?" else "Make $name public?", if (private) MAKE_PRIVATE_WORDS else MAKE_PUBLIC_WORDS,
        if (private) "Make private" else "Make public", if (private) Icons.Outlined.Lock else Icons.Outlined.Public, onDismiss = onDone) {
        onDone()
        repo.launchAction(if (private) "Couldn't make it private" else "Couldn't make it public") {
            repo.setChannelPrivate(ch.id, private)
            repo.emitNotice(if (private) "$name is private now" else "$name is public now")
        }
    }
}
