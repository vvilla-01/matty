package ceo.villa.matty.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.container
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.ServerUnread
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay

/**
 * Has the other saved servers asked what is unread there, while a list that shows it is in front:
 * each at most once a minute. A server whose lock has come up meanwhile is taken off the list.
 */
@Composable
fun AskServerUnreads() {
    val unreads = LocalContext.current.container.serverUnreads
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(unreads, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { unreads.refresh(); delay(30_000) }
        }
    }
}

/** How much waits on [server], beside its name: a count of mentions, or a dot for anything else unread. Nothing while that isn't known. */
@Composable
fun ServerUnreadBadge(server: SavedServer) {
    val unreads = LocalContext.current.container.serverUnreads
    val state by unreads.state.collectAsState()
    val rows = unreads.shownFor(server, state) as? ServerUnread.Rows ?: return
    when {
        rows.mentions > 0 -> CountBadge(rows.mentions, Modifier.semantics { contentDescription = if (rows.mentions == 1) "1 mention" else "${rows.mentions} mentions" })
        rows.rows.isNotEmpty() -> Box(Modifier.size(10.dp).background(Matty.colors.accent, CircleShape).semantics { contentDescription = "Unread messages" })
    }
}

/** What the server on screen is called where servers are told apart: a new name given to it shows at once. */
@Composable
fun rememberServerName(repo: ChatRepository): String {
    val servers by LocalContext.current.container.sessionStore.servers.collectAsState()
    return (servers.firstOrNull { it.id == repo.server.id } ?: repo.server).shownName
}
