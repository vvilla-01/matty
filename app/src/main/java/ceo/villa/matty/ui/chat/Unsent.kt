package ceo.villa.matty.ui.chat

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.Held
import ceo.villa.matty.data.repo.SendState
import ceo.villa.matty.data.repo.Unsent
import ceo.villa.matty.ui.LocalActions
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.components.MattySheet
import ceo.villa.matty.ui.home.SidebarRow
import ceo.villa.matty.ui.home.WhenListLeaves
import ceo.villa.matty.ui.theme.Matty

/** How a message that isn't on the server stands, in words. [held] and [words] say why it doesn't go by itself. */
internal fun unsentWords(held: Held?, words: String?): String = when (held) {
    null -> "Waiting to send"
    Held.Unclear -> "This may have been sent already"
    Held.Refused -> words?.let { "Not sent: $it" } ?: "Not sent"
    Held.Old -> "Not sent"
}

/** What the channel list says about the messages that need a hand: none for none. */
internal fun unsentCountWords(count: Int): String? = when (count) {
    0 -> null
    1 -> "1 message not sent"
    else -> "$count messages not sent"
}

/**
 * Puts a message that wasn't sent back into the box it was written in, words and files, and takes
 * it out of the conversation. Not one that may be there already: it would be sent as a new message.
 */
internal fun editUnsent(repo: ChatRepository, u: Unsent) {
    val key = "${u.channelId}|${u.rootId}"
    val box = Drafts.uploads(key)
    u.files.filter { f -> box.none { it.info?.id == f.id } }.forEach { f ->
        box += PendingUpload(Uri.parse(repo.client.tilePictureUrl(f)), f.name.ifEmpty { "file" }, f.mimeType, f.size).apply { info = f; progress = 1f }
    }
    if (u.message.isNotBlank()) Drafts.append(key, u.message, block = true, own = true)
    repo.removeLocal(u.id)
}

/**
 * Under a message that isn't on the server yet: how it stands, and what can be done about it. One
 * that waits for the connection goes by itself; one the server refused, or that waited too long,
 * is the person's to send again, change or delete.
 */
@Composable
internal fun UnsentRow(post: Post, state: SendState, inThread: Boolean) {
    val repo = LocalRepo.current
    val actions = LocalActions.current
    val c = Matty.colors
    val unsent by repo.unsent.collectAsState()
    val u = unsent.firstOrNull { it.id == post.id }
    val waiting = state == SendState.Waiting
    Column(Modifier.padding(top = 4.dp)) {
        UnsentLine(if (waiting) unsentWords(null, null) else unsentWords(u?.held ?: Held.Old, u?.words), waiting)
        FlowRow(Modifier.padding(start = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            UnsentAction(if (waiting) "Try now" else "Send again", c.link) { repo.retry(post.id) }
            if (!waiting && u != null && u.held != Held.Unclear) UnsentAction("Edit", c.link) {
                editUnsent(repo, u)
                // A reply shown in the channel goes back into its thread's box, which is another screen.
                if (u.rootId.isNotEmpty() && !inThread) actions.openThread(u.rootId)
            }
            UnsentAction("Delete", c.textSecondary) { repo.removeLocal(post.id) }
        }
    }
}

/** How it stands: [waiting], it goes by itself; otherwise [words] say why it doesn't. */
@Composable
internal fun UnsentLine(words: String, waiting: Boolean) {
    val c = Matty.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (waiting) Icons.Outlined.Schedule else Icons.Outlined.ErrorOutline, null, tint = if (waiting) c.textSecondary else c.error, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(words, color = if (waiting) c.textSecondary else c.error, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
internal fun UnsentAction(label: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Text(label, color = color, style = MaterialTheme.typography.labelLarge) }
}

/**
 * In the channel list while messages wait for a decision, in whatever conversation: how many, and
 * a tap shows them. What goes by itself isn't counted.
 */
@Composable
internal fun UnsentNote(nav: Navigator) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val unsent by repo.unsent.collectAsState()
    val stuck = unsent.filter { it.held != null }
    val words = unsentCountWords(stuck.size)
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(words == null) { if (words == null) open = false }
    WhenListLeaves { open = false }
    if (words != null) SidebarRow(
        icon = { Icon(Icons.Outlined.ErrorOutline, null, tint = c.error, modifier = Modifier.size(20.dp)) },
        name = words, unread = true, mentions = 0, selected = false, muted = false,
    ) { open = true }
    if (open && stuck.isNotEmpty()) UnsentSheet(repo, stuck, onDismiss = { open = false }) { u ->
        open = false
        if (u.rootId.isNotEmpty() && repo.collapsedThreads) nav.openThread(u.rootId) else nav.openChannel(u.channelId)
    }
}

@Composable
private fun UnsentSheet(repo: ChatRepository, list: List<Unsent>, onDismiss: () -> Unit, onOpen: (Unsent) -> Unit) {
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    val state = rememberLazyListState()
    val sheetScroll = ceo.villa.matty.ui.components.rememberSheetScrolling { state.canScrollForward || state.canScrollBackward }
    // A state of its own, so one back closes it (see ReactionsWhoSheet).
    MattySheet(onDismiss, rememberModalBottomSheetState()) {
        Text("Not sent", style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        LazyColumn(
            Modifier.navigationBarsPadding().padding(bottom = 12.dp).nestedScroll(sheetScroll.connection),
            state = state, overscrollEffect = sheetScroll.overscroll,
        ) {
            items(list, key = { it.id }) { u ->
                val ch = channels[u.channelId]
                Column(
                    Modifier.fillMaxWidth().clickable(enabled = ch != null, onClickLabel = "Open the conversation") { onOpen(u) }
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                ) {
                    Text(
                        ch?.let { if (it.isDmOrGm) repo.channelTitle(it) else "#" + repo.channelTitle(it) } ?: "A conversation you're no longer in",
                        style = MaterialTheme.typography.labelLarge, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(unsentPreview(u), style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(unsentWords(u.held, u.words), style = MaterialTheme.typography.bodySmall, color = c.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        UnsentAction("Send again", c.link) { repo.retry(u.id) }
                        UnsentAction("Delete", c.textSecondary) { repo.removeLocal(u.id) }
                    }
                }
            }
        }
    }
}

/** An unsent message on its line of the list: its words, else what it carries. */
internal fun unsentPreview(u: Unsent): String = u.message.ifBlank {
    when (u.files.size) {
        0 -> "Message"
        1 -> u.files[0].name.ifEmpty { "1 file" }
        else -> "${u.files.size} files"
    }
}
