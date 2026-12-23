package ceo.villa.matty.ui.activity

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.LoadFailed

/** The followed threads: all of them, or only those with something unread. */
@Composable
internal fun ThreadsTab(nav: Navigator) {
    var unreadOnly by rememberSaveable { mutableStateOf(false) }
    Column {
        Row(Modifier.selectableGroup().padding(horizontal = 16.dp).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipPill("All threads", selected = !unreadOnly, role = Role.RadioButton) { unreadOnly = false }
            ChipPill("Unread", selected = unreadOnly, role = Role.RadioButton) { unreadOnly = true }
        }
        if (unreadOnly) UnreadThreadsFeed(nav) else ThreadsFeed(nav)
    }
}

/**
 * The unread ones as the server lists them, which may be older than the threads [ThreadsFeed] has
 * loaded. One goes from the list when it is read, here or elsewhere, and comes back with a new
 * reply; coming back from a thread the server is asked again.
 */
@Composable
private fun UnreadThreadsFeed(nav: Navigator) {
    val repo = LocalRepo.current
    val team by repo.currentTeamId.collectAsState()
    val threads by repo.unreadThreads.collectAsState()
    val here = nav.top == null
    var failed by remember(team) { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(team, here, tries) {
        if (!here) return@LaunchedEffect
        failed = null
        runCatchingCancellable { repo.refreshUnreadThreads() }.onFailure { failed = repo.failureText("Couldn't load your unread threads", it) }
    }
    val list = threads?.takeIf { it.teamId == team }?.threads
    val why = failed
    when {
        // What is held stays up, whatever became of asking for it again.
        list.isNullOrEmpty() && why != null -> LoadFailed(Icons.Outlined.Forum, why) { tries++ }
        list == null -> CenteredLoading()
        list.isEmpty() -> EmptyState(Icons.Outlined.DoneAll, "Nothing unread", "Threads with new replies show up here.")
        else -> LazyColumn(contentPadding = PaddingValues(bottom = 120.dp + ceo.villa.matty.ui.BottomChrome.listSpace)) {
            items(list, key = { it.id }) { ThreadRow(nav, it) }
        }
    }
}
