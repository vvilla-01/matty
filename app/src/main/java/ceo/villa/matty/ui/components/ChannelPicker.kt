package ceo.villa.matty.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.ui.theme.Matty

/** One conversation [ChannelPickerSheet] offers. */
data class PickableChannel(val id: String, val title: String, val team: String, val channel: Channel)

/**
 * The reader's conversations that match [query], as the picker lists them: the one open first,
 * then the ones written in most recently. Archived ones aren't offered. [titleOf] names one, and
 * [teamOf] its team ("" for a direct or group message, and on a server with one team).
 */
internal fun pickableChannels(
    channels: Collection<Channel>, query: String, openId: String?, titleOf: (Channel) -> String, teamOf: (Channel) -> String,
): List<PickableChannel> {
    val q = query.trim().removePrefix("~").removePrefix("@").trim().lowercase()
    return channels.asSequence()
        .filter { it.deleteAt == 0L }
        .map { PickableChannel(it.id, titleOf(it), teamOf(it), it) }
        .filter { q.isEmpty() || q in it.title.lowercase() || (!it.channel.isDirect && q in it.channel.name.lowercase()) }
        .sortedWith(compareByDescending<PickableChannel> { it.id == openId }.thenByDescending { it.channel.lastPostAt }.thenBy { it.title.lowercase() })
        .toList()
}

/**
 * Picks one of the reader's conversations: a sheet with a search over their channels, group and
 * direct messages ([pickableChannels]). [onPick] is called with its id and name, and closing the
 * sheet is the caller's.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelPickerSheet(repo: ChatRepository, title: String, onDismiss: () -> Unit, onPick: (id: String, name: String) -> Unit) {
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    val users by repo.users.collectAsState()
    val teams by repo.teams.collectAsState()
    val open by repo.activeChannelId.collectAsState()
    var query by remember { mutableStateOf("") }
    val shown = remember(channels, users, teams, open, query) {
        val names = if (teams.size > 1) teams.associate { it.id to it.displayName.ifBlank { it.name } } else emptyMap()
        pickableChannels(channels.values, query, open, repo::channelTitle) { names[it.teamId].orEmpty() }
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding()) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.padding(horizontal = 20.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(24.dp)).background(c.pill).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, null, tint = c.textSecondary)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Search conversations", color = c.textTertiary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.clearAndSetSemantics {})
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text),
                        cursorBrush = SolidColor(c.accent),
                        // While it's empty a screen reader has only this to say of it; then the words in it.
                        modifier = Modifier.fillMaxWidth().semantics { if (query.isEmpty()) contentDescription = "Search conversations" })
                }
            }
            if (shown.isEmpty()) Text("No conversation matches.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            else LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { p -> PickableRow(repo, p) { onPick(p.id, p.title) } }
            }
        }
    }
}

@Composable
private fun PickableRow(repo: ChatRepository, p: PickableChannel, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val other = p.channel.otherUserId(repo.myId)
        if (other != null) Avatar(repo.avatarUrl(other), p.title, 32.dp)
        else Box(Modifier.size(32.dp).clip(CircleShape).background(c.pill), contentAlignment = Alignment.Center) {
            Icon(when { p.channel.isGroup -> Icons.Outlined.Groups; p.channel.isPrivate -> Icons.Outlined.Lock; else -> Icons.Outlined.Tag }, null,
                tint = c.icon, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.team.isNotEmpty()) Text(p.team, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
