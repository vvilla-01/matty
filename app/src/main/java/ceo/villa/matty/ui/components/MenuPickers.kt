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
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay

/** What a bot's menu is filled with when it brings no options of its own. */
enum class MenuSource {
    People, Channels;

    companion object {
        /** From the menu's `data_source`; null for a menu with its own options, or a source nobody knows. */
        fun of(dataSource: String): MenuSource? = when (dataSource) {
            "users" -> People
            "channels" -> Channels
            else -> null
        }
    }
}

/** The name of what a menu of [source] stands at, for the [id] it holds; the id when it isn't known here. */
fun ChatRepository.menuChoiceName(source: MenuSource, id: String): String? = when {
    id.isBlank() -> null
    source == MenuSource.People -> users.value[id]?.let { nameOf(it) } ?: id
    else -> channels.value[id]?.let { channelTitle(it) } ?: id
}

/**
 * Picks for a bot's menu that asks for a person or a channel: a sheet with a search the server
 * answers, in the team [teamId] (null: wherever the reader is). [onPick] is called with the id and
 * the name, and closing the sheet is the caller's.
 */
@Composable
fun MenuPickSheet(repo: ChatRepository, source: MenuSource, teamId: String?, title: String, onDismiss: () -> Unit, onPick: (id: String, name: String) -> Unit) = when (source) {
    MenuSource.People -> SearchPickSheet(
        repo, title, "Search people", "No person matches.", "Couldn't look for people", onDismiss,
        load = { words -> repo.client.autocompleteUsers(words.removePrefix("@"), teamId, null).distinctBy { it.id }.filter { it.deleteAt == 0L } },
        key = { it.id },
    ) { PersonRow(repo, it) { onPick(it.id, repo.nameOf(it)) } }
    MenuSource.Channels -> SearchPickSheet(
        repo, title, "Search channels", "No channel matches.", "Couldn't look for channels", onDismiss,
        load = { words ->
            val team = teamId ?: repo.teams.value.firstOrNull()?.id
            if (team == null) emptyList() else repo.client.autocompleteChannels(team, words.removePrefix("~").removePrefix("#")).filter { !it.isDmOrGm && it.deleteAt == 0L }
        },
        key = { it.id },
    ) { ChannelRow(it) { onPick(it.id, it.displayName.ifBlank { it.name }) } }
}

@Composable
private fun <T> SearchPickSheet(
    repo: ChatRepository, title: String, hint: String, none: String, failure: String, onDismiss: () -> Unit,
    load: suspend (String) -> List<T>, key: (T) -> Any, row: @Composable (T) -> Unit,
) {
    val c = Matty.colors
    var query by rememberSaveable { mutableStateOf("") }
    var tries by remember { mutableIntStateOf(0) }
    val list = remember { ListLoad<T>() }
    val words = query.trim()
    LaunchedEffect(words, tries) {
        // A moment for the next letter, before the server is asked.
        if (words.isNotEmpty()) delay(200)
        list.read({ repo.failureText(failure, it) }) { load(words) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding()) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.padding(horizontal = 20.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(24.dp)).background(c.pill).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, null, tint = c.textSecondary)
                Spacer(Modifier.width(10.dp))
                BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text),
                    cursorBrush = SolidColor(c.accent), modifier = Modifier.weight(1f)) { field ->
                    // Inside the field, so a screen reader says what it is for while it is empty.
                    Box {
                        if (query.isEmpty()) Text(hint, color = c.textTertiary, style = MaterialTheme.typography.bodyLarge)
                        field()
                    }
                }
            }
            val found = list.items
            val why = list.failed
            when {
                why != null -> LoadFailed(Icons.Outlined.Search, why) { tries++ }
                found == null -> CenteredLoading()
                found.isEmpty() -> Text(none, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                else -> LazyColumn(Modifier.weight(1f)) { items(found, key = key) { row(it) } }
            }
        }
    }
}

@Composable
private fun PersonRow(repo: ChatRepository, user: User, onClick: () -> Unit) {
    val c = Matty.colors
    val name = repo.nameOf(user)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(repo.client.avatarUrl(user.id, user.lastPictureUpdate), name, 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (name != user.username) Text("@${user.username}", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ChannelRow(channel: Channel, onClick: () -> Unit) {
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(c.pill), contentAlignment = Alignment.Center) {
            Icon(if (channel.isPrivate) Icons.Outlined.Lock else Icons.Outlined.Tag, if (channel.isPrivate) "Private channel" else null, tint = c.icon, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(channel.displayName.ifBlank { channel.name }, style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}
