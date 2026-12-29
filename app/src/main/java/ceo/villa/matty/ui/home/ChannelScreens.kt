package ceo.villa.matty.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.publicChannels
import ceo.villa.matty.data.api.searchChannels
import ceo.villa.matty.data.repo.ChannelCounts
import ceo.villa.matty.data.repo.canLeave
import ceo.villa.matty.data.repo.categoryOf
import ceo.villa.matty.data.repo.channelCounts
import ceo.villa.matty.data.repo.membersLine
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.chat.MarkdownText
import ceo.villa.matty.ui.chat.SearchResult
import ceo.villa.matty.ui.chat.stillThere
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FieldHint
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.ListLoad
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MoreRow
import ceo.villa.matty.ui.components.PagedLoad
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.SwitchRow
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChannelInfoScreen(nav: Navigator, channelId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    val members by repo.members.collectAsState()
    val cats by repo.categories.collectAsState()
    val me by repo.me.collectAsState()
    CloseWhenGone(nav, channelId)
    val ch = channels[channelId] ?: return
    val muted = members[channelId]?.isMuted == true
    val rights = rememberChannelRights(ch)
    var counts by remember(channelId) { mutableStateOf(ChannelCounts()) }
    var moving by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(channelId) {
        runCatchingCancellable { channelCounts(repo.client.channelStats(channelId)) }.onSuccess { counts = it }
    }
    LazyColumn(Modifier.fillMaxSize().background(c.background), contentPadding = PaddingValues(bottom = 48.dp)) {
        item { FloatingTopBar(if (ch.isDmOrGm) repo.channelTitle(ch) else "#" + repo.channelTitle(ch), subtitle = membersLine(counts), onBack = { nav.pop() }) }
        item {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (ch.isDirect) {
                    val other = ch.otherUserId(repo.myId)
                    if (other != null) PillButton("View profile", primary = true, modifier = Modifier.fillMaxWidth()) { nav.openUser(other) }
                }
                if (ch.purpose.isNotBlank() || ch.header.isNotBlank()) MattyCard(Modifier.fillMaxWidth()) {
                    if (ch.purpose.isNotBlank()) { SectionLabel("Purpose"); MarkdownText(ch.purpose, modifier = Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium) }
                    if (ch.header.isNotBlank()) { Spacer(Modifier.height(8.dp)); SectionLabel("Header"); MarkdownText(ch.header, modifier = Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium) }
                }
                if (!ch.isDirect) MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
                    ActionRow(Icons.Outlined.Groups, "Members", membersLine(counts)) { nav.push(Route.ChannelMembers(channelId)) }
                    if (rights?.people == true) ActionRow(Icons.Outlined.PersonAdd, "Add people") { nav.push(Route.AddPeople(channelId)) }
                    if (rights?.any == true) ActionRow(Icons.Outlined.Tune, "Manage channel", "Name, purpose, who can find it") { nav.push(Route.ManageChannel(channelId)) }
                }
                MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
                    ActionRow(Icons.Outlined.PushPin, "Pinned messages", counts.pinned?.let { if (it == 0) "None" else "$it pinned" }) { nav.push(Route.Pinned(channelId)) }
                    ActionRow(Icons.Outlined.Search, if (ch.isDmOrGm) "Search in this conversation" else "Search in channel") { nav.push(Route.Search(channelId = channelId)) }
                    FavoriteRow(ch, cats)
                    if (movable(ch, cats)) ActionRow(Icons.AutoMirrored.Outlined.DriveFileMove, "Move to category", categoryNow(ch, cats)) { moving = true }
                    SwitchRow(if (ch.isDmOrGm) "Mute conversation" else "Mute channel", "No unread dot or notifications unless you're mentioned", muted) { v ->
                        repo.launchAction(if (v) "Couldn't mute the channel" else "Couldn't unmute the channel") { repo.setChannelMuted(channelId, v) }
                    }
                    if (canLeave(ch, isGuest(me))) ActionRow(Icons.AutoMirrored.Outlined.Logout, "Leave channel", tint = c.destructive) { leaving = true }
                }
            }
        }
    }
    if (moving) MoveToCategory(ch) { moving = false }
    if (leaving) LeaveChannelDialog(nav, ch) { leaving = false }
}

/** The category a channel is in now; not said for a direct message, which has a place in each team's list. */
private fun categoryNow(ch: Channel, cats: Map<String, List<SidebarCategory>>): String? =
    if (ch.teamId.isEmpty()) null else categoryOf(cats[ch.teamId].orEmpty(), ch)?.let(::categoryTitle)

@Composable
fun PinnedScreen(nav: Navigator, channelId: String) {
    val repo = LocalRepo.current
    val users by repo.users.collectAsState()
    val list = remember(channelId) { ListLoad<Post>() }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(channelId, tries) { list.read({ repo.failureText("Couldn't load the pinned messages", it) }) { repo.pinnedPosts(channelId) } }
    // One unpinned or deleted from here, or by somebody else, leaves the list.
    val held by repo.posts.collectAsState()
    Column(Modifier.fillMaxSize().background(Matty.colors.background)) {
        FloatingTopBar("Pinned", onBack = { nav.pop() })
        val l = remember(list.items, held) { list.items?.let { all -> stillThere(all, held) { it.isPinned } } }
        val why = list.failed
        when {
            why != null -> LoadFailed(Icons.Outlined.PushPin, why) { tries++ }
            l == null -> CenteredLoading()
            l.isEmpty() -> EmptyState(Icons.Outlined.PushPin, "Nothing pinned", "Long-press a message and pin it so everyone can find it.")
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) { items(l, key = { it.id }) { SearchResult(nav, it, users) } }
        }
    }
}

/** Find people and start a DM, or pick several for a group. */
@Composable
fun NewMessageScreen(nav: Navigator) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val statuses by repo.statuses.collectAsState()
    var query by remember { mutableStateOf("") }
    val people = remember { ListLoad<User>() }
    var tries by remember { mutableIntStateOf(0) }
    val picked = remember { mutableStateListOf<User>() }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(query, tries) {
        delay(200)
        people.read({ repo.failureText("Couldn't load people", it) }) {
            val found = if (query.isBlank()) repo.client.autocompleteUsers("", repo.currentTeamId.value, null)
            else repo.client.searchUsers(query.trim(), null)
            found.filter { it.id != repo.myId && it.deleteAt == 0L }.also { l -> repo.users.value = repo.users.value + l.associateBy { it.id } }
        }
        people.items?.let { l -> repo.refreshStatuses(l.map { it.id }) }
    }
    Column(Modifier.fillMaxSize().background(c.background).navigationBarsPadding()) {
        FloatingTopBar("New message", subtitle = if (picked.size > 1) "Group of ${picked.size + 1}" else null, onBack = { nav.pop() })
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(24.dp)).background(c.pill).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = c.textSecondary)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text), cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth()) { field ->
                    // Inside the field, so a screen reader says what it is for.
                    Box {
                        FieldHint("Who do you want to talk to?", query.isEmpty(), lines = 2)
                        field()
                    }
                }
            }
        }
        if (picked.isNotEmpty()) FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            picked.forEach { u -> ChipPill(repo.nameOf(u), selected = true, leading = { Icon(Icons.Outlined.Close, null, modifier = Modifier.size(14.dp)) }) { picked.remove(u) } }
        }
        val results = people.items
        val why = people.failed
        LazyColumn(Modifier.weight(1f)) {
            if (why != null) item { LoadFailed(Icons.Outlined.Groups, why) { tries++ } }
            else if (results == null) item { CenteredLoading() }
            else items(results, key = { it.id }) { u ->
                val sel = picked.any { it.id == u.id }
                Row(Modifier.fillMaxWidth().toggleable(value = sel, role = androidx.compose.ui.semantics.Role.Checkbox) { if (sel) picked.removeAll { it.id == u.id } else picked += u }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(repo.avatarUrl(u.id), repo.nameOf(u), 40.dp, status = statuses[u.id] ?: "offline")
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(repo.nameOf(u), style = MaterialTheme.typography.bodyLarge, color = c.title)
                            if (u.isBot) BotTag()
                        }
                        Text("@${u.username}", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                    Box(Modifier.size(26.dp).clip(CircleShape).background(if (sel) c.accent else c.pill), contentAlignment = Alignment.Center) {
                        if (sel) Icon(Icons.Outlined.Check, null, tint = c.onAccent, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        PillButton(if (picked.size > 1) "Start group" else "Message", primary = true, enabled = picked.isNotEmpty(), loading = busy,
            modifier = Modifier.fillMaxWidth().padding(16.dp), height = 56.dp) {
            busy = true
            val ids = picked.map { it.id }
            scope.launch {
                val ch = repo.runAction("Couldn't start the conversation") {
                    if (ids.size == 1) repo.openDirect(ids.first()) else repo.openGroup(ids)
                }
                if (ch != null) { nav.pop(); nav.selectTeam(null); nav.openChannel(ch.id) }
                busy = false
            }
        }
    }
}

private fun Navigator.selectTeam(id: String?) = repo.selectTeam(id)

private const val BROWSE_PAGE = 100

/** The words looked for in [typed]: "~general" and "#general" mean general. */
internal fun browseTerm(typed: String): String = typed.trim().removePrefix("~").removePrefix("#").trim()

/** Whether [ch] is what somebody looking for [term] means: its name, its address or its purpose. */
internal fun browseMatches(ch: Channel, term: String): Boolean =
    term.isEmpty() || ch.displayName.contains(term, true) || ch.name.contains(term, true) || ch.purpose.contains(term, true)

/**
 * What Discover lists for [term]: the ones the server [found], and the reader's own on the
 * team that match, private ones too, which the server's list of open channels leaves out. Those
 * whose name starts with the words come first; an archived one is never there.
 */
internal fun browsed(found: List<Channel>, mine: Collection<Channel>, teamId: String, term: String): List<Channel> =
    (found + mine.filter { it.teamId == teamId && !it.isDmOrGm && browseMatches(it, term) })
        .filter { it.deleteAt == 0L }.distinctBy { it.id }
        .sortedWith(compareByDescending<Channel> { it.displayName.startsWith(term, true) }.thenBy { it.displayName.lowercase() })

/** The rail's Discover: the team's channels to look through, join or open, a new one, and other teams. */
@Composable
fun DiscoverScreen(
    nav: Navigator,
    /** On a phone, the way back to the side bar, as the chat's menu button. */
    onMenu: (() -> Unit)? = null,
) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val current by repo.currentTeamId.collectAsState()
    val teams by repo.teams.collectAsState()
    val teamId = current ?: teams.firstOrNull()?.id
    val mine by repo.channels.collectAsState()
    val list = remember(teamId) { PagedLoad<Channel>(BROWSE_PAGE) { it.id } }
    var tries by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // What the list was asked for: the words may have gone on since.
    var asked by remember(teamId) { mutableStateOf("") }
    var joining by remember { mutableStateOf<String?>(null) }
    val why = { e: Throwable -> repo.failureText("Couldn't load the channels", e) }
    LaunchedEffect(teamId, query, tries) {
        if (teamId == null) return@LaunchedEffect
        val term = browseTerm(query)
        if (term.isNotEmpty()) delay(SEARCH_REST_MS)
        list.first(why, paged = term.isEmpty()) { page ->
            (if (term.isEmpty()) repo.client.publicChannels(teamId, page, BROWSE_PAGE) else repo.client.searchChannels(teamId, term)).also { asked = term }
        }
    }
    PageColumn(Modifier.fillMaxSize().background(c.background)) {
        item {
            FloatingTopBar("Discover", subtitle = teams.firstOrNull { it.id == teamId }?.displayName, leading = onMenu?.let { { MainPageMenu(it) } })
        }
        if (teamId != null) item(key = "search") { SearchBox(query, "Search channels") { query = it } }
        item {
            if (creating && teamId != null) CreateChannelCard(teamId, onDone = { ch ->
                creating = false
                if (ch != null) { repo.channels.value = repo.channels.value + (ch.id to ch); repo.launchSafe { repo.loadTeam(teamId) }; nav.openChannel(ch.id) }
            }) else FlowRow(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (teamId != null) PillButton("New channel", icon = Icons.Outlined.Add, primary = true) { creating = true }
                PillButton("Other teams", icon = Icons.Outlined.Groups) { nav.push(Route.Teams()) }
            }
        }
        val l = list.items
        val failed = list.failed
        if (teamId == null) item { EmptyState(Icons.Outlined.Groups, "You're not on a team yet", "Join one to see its channels.") }
        else if (failed != null) item { LoadFailed(Icons.Outlined.Tag, failed) { tries++ } }
        else if (l == null) item { CenteredLoading() }
        else {
            // While the server is still asked for these words: the ones that match among those held.
            val term = browseTerm(query)
            val shown = if (term.isEmpty()) l.filter { it.deleteAt == 0L } else browsed(if (asked == term) l else l.filter { browseMatches(it, term) }, mine.values, teamId, term)
            if (shown.isNotEmpty()) item(key = "channels") { SectionLabel("Channels", Modifier.padding(start = 16.dp)) }
            if (shown.isEmpty() && asked == term && !list.more) item { EmptyState(Icons.Outlined.Tag, if (term.isEmpty()) "No open channels here" else "No channel matches") }
            items(shown, key = { it.id }) { ch ->
                val joined = mine.containsKey(ch.id)
                Row(Modifier.fillMaxWidth().clickable(enabled = joining == null, onClickLabel = if (joined) "Open" else "Join") {
                    if (joined) nav.openChannel(ch.id) else {
                        joining = ch.id
                        scope.launch {
                            val done = repo.runAction("Couldn't join the channel") { repo.joinChannel(ch, teamId) }
                            joining = null
                            if (done != null) nav.openChannel(ch.id)
                        }
                    }
                }.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ConversationMark(repo, ch, 40.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ch.displayName, style = MaterialTheme.typography.bodyLarge, color = c.title)
                        if (ch.purpose.isNotBlank()) Text(ch.purpose, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(12.dp))
                    if (joined) Text("Joined", color = c.textTertiary, style = MaterialTheme.typography.labelLarge)
                    // Drawn as a button; the row is what is pressed.
                    else Box(Modifier.heightIn(min = 36.dp).background(c.selected, CircleShape).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                        Text(if (joining == ch.id) "Joining…" else "Join", color = c.title, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            if (list.more) item(key = "more") { MoreRow(list) { list.next(why) { page -> repo.client.publicChannels(teamId, page, BROWSE_PAGE) } } }
        }
    }
}

@Composable
private fun CreateChannelCard(teamId: String, onDone: (Channel?) -> Unit) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var purpose by remember { mutableStateOf("") }
    var private by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim)
    MattyCard(Modifier.padding(16.dp).fillMaxWidth()) {
        SectionLabel("New channel")
        OutlinedTextField(name, { name = it.take(64) }, label = { Text("Name") }, singleLine = true, shape = Matty.FieldShape, colors = colors, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(purpose, { purpose = it.take(250) }, label = { Text("What's it for? (optional)") }, shape = Matty.FieldShape, colors = colors, modifier = Modifier.fillMaxWidth())
        SwitchRow("Private", "Only invited people can see it", private) { private = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Cancel", enabled = !busy) { onDone(null) }
            PillButton("Create", primary = true, enabled = name.isNotBlank(), loading = busy) {
                busy = true
                val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(60).ifBlank { "channel-${System.currentTimeMillis() % 100000}" }
                val title = name.trim(); val about = purpose.trim(); val isPrivate = private
                scope.launch {
                    val created = repo.runAction("Couldn't create the channel") {
                        repo.client.createChannel(teamId, slug, title, about, isPrivate).also { ch -> repo.channels.value = repo.channels.value + (ch.id to ch) }
                    }
                    if (created != null) onDone(created) else busy = false
                }
            }
        }
    }
}
