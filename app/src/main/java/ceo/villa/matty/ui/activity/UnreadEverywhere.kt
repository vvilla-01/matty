package ceo.villa.matty.ui.activity

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.MainActivity
import ceo.villa.matty.container
import ceo.villa.matty.data.repo.ServerUnread
import ceo.villa.matty.data.repo.UnreadFacts
import ceo.villa.matty.data.repo.UnreadRow
import ceo.villa.matty.data.repo.sortedUnread
import ceo.villa.matty.data.repo.unreadRows
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.service.Notifier
import ceo.villa.matty.ui.BottomChrome
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.chat.dayLabel
import ceo.villa.matty.ui.chat.sameDay
import ceo.villa.matty.ui.chat.timeLabel
import ceo.villa.matty.ui.components.AskServerUnreads
import ceo.villa.matty.ui.components.CountBadge
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.ListLoad
import ceo.villa.matty.ui.lock.SecureWindow
import ceo.villa.matty.ui.theme.Matty

/**
 * Everything unread, on every server you're signed in to, in one list: mentions first, then direct
 * and group messages, then other channels, the newest of each first. This server's part is live;
 * the others are asked as the list opens. One tap opens the conversation, on its server.
 */
@Composable
fun UnreadEverywhere(nav: Navigator) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val container = ctx.container
    val servers by container.sessionStore.servers.collectAsState()
    val asked by container.serverUnreads.state.collectAsState()
    if (servers.size > 1) AskServerUnreads()

    val channels by repo.channels.collectAsState()
    val members by repo.members.collectAsState()
    val teams by repo.teams.collectAsState()
    val threads by repo.threads.collectAsState()
    val users by repo.users.collectAsState()
    val collapsed = repo.collapsedThreads
    val here = remember(channels, members, teams, threads, users, collapsed) {
        unreadRows(repo.server.id, UnreadFacts(teams, channels.values, members, threads, collapsed)) { repo.channelTitle(it) }
    }
    // Replies count in their thread there, and the threads of every team are asked for as the list opens.
    val ownThreads = remember { ListLoad<Unit>() }
    var tries by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(collapsed, tries) {
        if (collapsed) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ownThreads.read({ repo.failureText("Couldn't load your threads", it) }) { repo.loadUnreadThreads(); emptyList() }
        }
    }
    val ownState = when {
        !collapsed || ownThreads.items != null -> null
        else -> ownThreads.failed?.let { StateLine(Icons.Outlined.CloudOff, it) } ?: stateLine(servers.firstOrNull { it.id == repo.server.id } ?: repo.server, ServerUnread.Asking)
    }
    val others = servers.filter { it.id != repo.server.id }.associateWith { container.serverUnreads.shownFor(it, asked) }
    // A server that keeps its app out of screenshots keeps its conversations' names out of them here too.
    val activity = ctx as? Activity
    if (activity != null && others.any { (server, state) -> keptFromCaptures(server, state) }) DisposableEffect(activity) {
        SecureWindow.hold(activity)
        onDispose { SecureWindow.release(activity) }
    }
    val rows = sortedUnread(here + others.values.filterIsInstance<ServerUnread.Rows>().flatMap { it.rows })
    val names = servers.associate { it.id to it.shownName }

    LazyColumn(contentPadding = PaddingValues(bottom = 120.dp + BottomChrome.listSpace)) {
        items(rows, key = { it.key }) { row ->
            UnreadRowView(row, server = if (servers.size > 1) names[row.serverId] else null, serverName = names[row.serverId].orEmpty()) {
                if (row.serverId == repo.server.id) {
                    nav.openChannel(row.channelId)
                    if (row.threadRoot.isNotEmpty()) nav.openThread(row.threadRoot)
                } else (ctx as? MainActivity)?.pendingIntent?.value = openIntent(ctx, row, container.intentKey)
            }
        }
        if (ownState != null) item(key = "state/" + repo.server.id) {
            StateLineView(ownState, onAgain = if (ownThreads.failed != null) ({ tries++ }) else null)
        }
        others.forEach { (server, state) ->
            stateLine(server, state)?.let { line ->
                item(key = "state/" + server.id) {
                    StateLineView(line, onAgain = if (state is ServerUnread.Failed) ({ container.serverUnreads.refresh(again = true) }) else null)
                }
            }
        }
        // Said only once every server has answered: before that something may still come.
        if (rows.isEmpty() && ownState == null && others.values.all { it is ServerUnread.Rows }) item(key = "empty") {
            EmptyState(Icons.Outlined.DoneAll, "You're all caught up", if (servers.size > 1) "Nothing unread on any of your servers." else "Nothing unread here.")
        }
    }
}

/** Whether rows of [server] are in the list, and it asks for a window no screenshot, cast or app switcher shows. */
internal fun keptFromCaptures(server: SavedServer, state: ServerUnread?): Boolean =
    (server.policy.blocksCapture || server.policy.asksUnlock) && state is ServerUnread.Rows && state.rows.isNotEmpty()

/** The tap on a row of another server goes the way a tapped notification does: a call here is asked about first, and that server's lock comes before its conversation. */
private fun openIntent(ctx: Context, row: UnreadRow, key: String) = Intent(ctx, MainActivity::class.java).apply {
    action = MainActivity.ACTION_OPEN_CHANNEL
    putExtra(MainActivity.EXTRA_CHANNEL_ID, row.channelId)
    putExtra(MainActivity.EXTRA_SERVER_ID, row.serverId)
    putExtra(Notifier.EXTRA_ROOT_ID, row.threadRoot)
    putExtra(MainActivity.EXTRA_KEY, key)
}

/** What is said of a server whose unread conversations aren't in the list; null when they are. */
internal data class StateLine(val icon: ImageVector, val text: String)

internal fun stateLine(server: SavedServer, state: ServerUnread?): StateLine? = when (state) {
    is ServerUnread.Rows -> null
    null, ServerUnread.Asking -> StateLine(Icons.Outlined.Forum, "Asking ${server.shownName}…")
    is ServerUnread.Failed -> StateLine(Icons.Outlined.CloudOff, state.why)
    ServerUnread.Locked -> StateLine(Icons.Outlined.Lock, "${server.shownName} is locked. Open it and unlock it to see what's unread there.")
    ServerUnread.NeedsUpdate -> StateLine(Icons.Outlined.SystemUpdate, "${server.shownName} needs a newer version of Matty.")
}

/** "14:05" today, else the day. */
private fun whenLabel(ms: Long): String = if (sameDay(ms, System.currentTimeMillis())) timeLabel(ms) else dayLabel(ms)

/** Where a row is: its server when there is more than one, and its team. */
internal fun whereOf(server: String?, team: String): String = listOfNotNull(server, team.ifBlank { null }).joinToString(" · ")

@Composable
private fun UnreadRowView(row: UnreadRow, server: String?, serverName: String, onOpen: () -> Unit) {
    val c = Matty.colors
    val where = whereOf(server, row.team)
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = if (server == null) "Open" else "Open on $serverName", onClick = onOpen).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(c.pill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                if (row.threadRoot.isNotEmpty()) Icons.Outlined.Forum else if (row.direct) Icons.AutoMirrored.Outlined.Chat else Icons.Outlined.Tag, null,
                tint = c.icon, modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.titleSmall, color = c.title, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (where.isNotEmpty()) Text(where, style = MaterialTheme.typography.labelMedium, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (row.lastAt > 0) Text(whenLabel(row.lastAt), style = MaterialTheme.typography.labelSmall, color = c.textTertiary, maxLines = 1)
            if (row.mentions > 0) {
                CountBadge(row.mentions, Modifier.padding(top = 4.dp).semantics { contentDescription = if (row.mentions == 1) "1 mention" else "${row.mentions} mentions" })
            }
        }
    }
}

@Composable
private fun StateLineView(line: StateLine, onAgain: (() -> Unit)?) {
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(line.icon, null, tint = c.textTertiary, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Text(line.text, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.weight(1f))
        if (onAgain != null) TextButton(onClick = onAgain) { Text("Try again") }
    }
}
