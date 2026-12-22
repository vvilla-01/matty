package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.core.snap
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.min
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.theme.Matty

// ---- boards -------------------------------------------------------------------------------

@Composable
internal fun BoardsTab(plugin: VillaNetPlugin, snap: VnSnapshot?, snapError: String?, top: Dp, bottom: Dp) {
    // The boards are not in the snapshot: the plugin reads them as the panel opens, and again
    // each minute while this tab is on screen, since their seconds tick.
    val held by plugin.boards.collectAsState()
    DisposableEffect(plugin) {
        plugin.boardsShown(true)
        onDispose { plugin.boardsShown(false) }
    }
    if (snap == null) { SnapshotPending(plugin, snapError, Icons.Outlined.EmojiEvents, top); return }
    val boards = held.boards
    if (boards == null) {
        val failed = held.error
        if (failed == null) CenteredLoading(Modifier.padding(top = top))
        else PanelMessage(Icons.Outlined.EmojiEvents, "The boards aren't loading", plugin.repo?.failureText("Couldn't load the boards", failed) ?: "Couldn't load the boards", top) {
            PillButton("Try again") { plugin.reloadBoards() }
        }
        return
    }
    // A third board, Chat, while levels are on.
    val access by plugin.access.collectAsState()
    val chatOn = snap.levels != null && levelsOffered(access?.version)
    var chosen by rememberSaveable { mutableStateOf(0) }
    val board = if (chosen == 2 && !chatOn) 0 else chosen
    val month = board == 0
    val list = if (month) boards.month else boards.allTime
    val c = Matty.colors
    // A readable column, centred when the window is wide.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, top = top, end = 16.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                SegmentedPill(
                    listOf(boards.monthLabel.ifBlank { "This month" }, "All time") + (if (chatOn) listOf("Chat") else emptyList()), selected = board,
                    onSelect = { chosen = it }, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp).width(if (chatOn) 330.dp else 260.dp),
                )
            }
            if (board == 2) {
                if (boards.chat.isEmpty()) item { EmptyState(Icons.Outlined.EmojiEvents, "No chat yet", "Chat in the channels to get on the board.") }
                items(boards.chat) { l -> ChatBoardRow(plugin, l) }
                chatBoardFoot(boards.chat.size, boards.chatTotal)?.let { foot ->
                    item { Text(foot, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 10.dp, top = 4.dp)) }
                }
                return@LazyColumn
            }
            if (list.isEmpty()) item { EmptyState(Icons.Outlined.EmojiEvents, "No airtime yet", "Stream on Broadcast Box to get on the board.") }
            items(list) { l ->
                Row(Modifier.fillMaxWidth().clip(Matty.RowShape).background(if (l.rank <= 3) c.card else Color.Transparent).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(when (l.rank) { 1 -> "🥇"; 2 -> "🥈"; 3 -> "🥉"; else -> "${l.rank}" }, fontSize = 18.sp, color = c.textSecondary, modifier = Modifier.width(36.dp))
                    Avatar(if (l.userId.isNotEmpty()) plugin.repo?.avatarUrl(l.userId) else null, l.title, 36.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(l.title, color = c.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1)
                    // The Twitch part is already in the total (twitchSeconds says how much of it).
                    Text(hours(l.seconds), color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

internal fun hours(sec: Long): String = if (sec >= 3600) "%.1f h".format(sec / 3600f) else "${sec / 60} min"

/** A row of the Chat board: the place, who, their level, and their XP. */
@Composable
private fun ChatBoardRow(plugin: VillaNetPlugin, l: VnChatRow) {
    val c = Matty.colors
    val name = l.title.ifBlank { l.displayName.ifBlank { l.username } }
    Row(Modifier.fillMaxWidth().clip(Matty.RowShape).background(if (l.rank <= 3) c.card else Color.Transparent).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(when (l.rank) { 1 -> "🥇"; 2 -> "🥈"; 3 -> "🥉"; else -> "${l.rank}" }, fontSize = 18.sp, color = c.textSecondary, modifier = Modifier.width(36.dp))
        Avatar(if (l.userId.isNotEmpty()) plugin.repo?.avatarUrl(l.userId) else null, name, 36.dp)
        Spacer(Modifier.width(12.dp))
        Text(name, color = c.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        ceo.villa.matty.ui.home.LevelChip(l.level, c.textSecondary)
        Spacer(Modifier.weight(1f).width(8.dp))
        Text("${thousands(l.xp)} XP", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
    }
}
