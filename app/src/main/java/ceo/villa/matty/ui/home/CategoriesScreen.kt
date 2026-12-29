package ceo.villa.matty.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.repo.CATEGORY_CHANNELS
import ceo.villa.matty.data.repo.CATEGORY_DIRECT
import ceo.villa.matty.data.repo.CategorySorting
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.canHold
import ceo.villa.matty.data.repo.canMove
import ceo.villa.matty.data.repo.categoryOf
import ceo.villa.matty.data.repo.isManaged
import ceo.villa.matty.data.repo.sidebarSections
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.ReorderList
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch

/** A page with a bar above and its list centred when there is more room than it needs. */
@Composable
internal fun ListPage(title: String, subtitle: String?, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Matty.colors.background).imePadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        FloatingTopBar(title, subtitle = subtitle, onBack = onBack, actions = { actions() })
        Column(Modifier.widthIn(max = PageMaxWidth).weight(1f), content = content)
    }
}

/** How the page of a team's categories stands: read again when it opens, over what is held already. */
@Composable
private fun rememberCategories(teamId: String): Pair<List<SidebarCategory>?, Pair<String?, () -> Unit>> {
    val repo = LocalRepo.current
    val cats by repo.categories.collectAsState()
    var tries by remember { mutableIntStateOf(0) }
    var asking by remember(teamId) { mutableStateOf(true) }
    var failed by remember(teamId) { mutableStateOf<String?>(null) }
    LaunchedEffect(teamId, tries) {
        asking = true
        failed = null
        runCatchingCancellable { repo.sidebar.refresh(teamId) }.onFailure { failed = repo.failureText("Couldn't load the categories", it) }
        asking = false
    }
    val held = cats[teamId].orEmpty()
    // What is held shows while it is read again, and stays when that fails: changing it says so then.
    val list = held.takeIf { it.isNotEmpty() || (!asking && failed == null) }
    return list to (failed.takeIf { held.isEmpty() } to { tries++ })
}

private fun conversations(n: Int): String = when (n) { 0 -> "Empty"; 1 -> "1 conversation"; else -> "$n conversations" }

/** The line under a category on its page. */
internal fun categoryLine(c: SidebarCategory, count: Int): String = when {
    c.isManaged -> "${conversations(count)}, kept by your server's admins"
    c.type == CATEGORY_DIRECT -> "In Matty they have a list of their own"
    else -> conversations(count) + when (CategorySorting.of(c.sorting)) {
        CategorySorting.Manual -> ""
        CategorySorting.Recent -> ", latest first"
        CategorySorting.Alphabetical -> ", A to Z"
    }
}

/** Every category of the reader's in one team, in order: to put them in another, and to change each. */
@Composable
fun CategoriesScreen(nav: Navigator, teamId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val teams by repo.teams.collectAsState()
    val channels by repo.channels.collectAsState()
    val (all, trouble) = rememberCategories(teamId)
    var menuOf by remember { mutableStateOf<String?>(null) }
    var making by remember { mutableStateOf(false) }
    ListPage("Categories", teams.firstOrNull { it.id == teamId }?.displayName, onBack = { nav.pop() }, actions = {
        if (!all.isNullOrEmpty()) Pill { PillIconButton(Icons.Outlined.Add, "New category") { making = true } }
    }) {
        val (why, retry) = trouble
        when {
            why != null -> LoadFailed(Icons.Outlined.Folder, why, retry)
            all == null -> CenteredLoading()
            all.isEmpty() -> EmptyState(Icons.Outlined.Folder, "No categories here", "This server doesn't sort its channels into categories.")
            else -> {
                val counts = remember(all, channels) {
                    val shown = sidebarSections(all, channels, teamId) { it.displayName }.associate { it.category.id to it.channels.size }
                    all.associate { it.id to (shown[it.id] ?: it.channelIds.count(channels::containsKey)) }
                }
                ReorderList(
                    all, keyOf = { it.id }, nameOf = ::categoryTitle, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 32.dp),
                    fixed = { it.isManaged },
                    before = {
                        item(key = "about") {
                            Text("Drag a category to move it. They are the same in every app you use here.", style = MaterialTheme.typography.bodyMedium,
                                color = c.textSecondary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                        }
                    },
                    onMoved = { id, after -> repo.runAction("Couldn't move the category") { repo.sidebar.place(teamId, id, after) } },
                ) { cat, actions, handle ->
                    PlacedRow(handle, actions, onClick = { menuOf = cat.id }, label = "Change ${categoryTitle(cat)}",
                        icon = { Icon(if (cat.isManaged) Icons.Outlined.Lock else Icons.Outlined.Folder, null, tint = c.textSecondary, modifier = Modifier.size(22.dp)) },
                        title = categoryTitle(cat), line = categoryLine(cat, counts[cat.id] ?: 0))
                }
            }
        }
    }
    menuOf?.let { id -> CategoryMenu(nav, teamId, id, onPage = true) { menuOf = null } }
    if (making) NewCategoryDialog(teamId, onDismiss = { making = false })
}

/** A row that can be dragged: its handle, what it is, and three dots that say there is more behind a tap. */
@Composable
private fun PlacedRow(
    handle: @Composable () -> Unit, actions: Modifier, onClick: () -> Unit, label: String,
    icon: @Composable () -> Unit, title: String, line: String?,
) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).clip(Matty.RowShape).background(c.card),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        handle()
        Row(
            Modifier.weight(1f).heightIn(min = 60.dp).clickable(onClickLabel = label, role = Role.Button, onClick = onClick).then(actions)
                .padding(top = 8.dp, bottom = 8.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            icon()
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!line.isNullOrBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            Icon(Icons.Outlined.MoreVert, null, tint = c.textTertiary, modifier = Modifier.size(20.dp))
        }
    }
}

/** A conversation's picture in a list: the person's, or the kind of channel it is. */
@Composable
internal fun ConversationMark(repo: ChatRepository, ch: Channel, size: Dp = 32.dp) {
    val c = Matty.colors
    val other = ch.otherUserId(repo.myId)
    if (other != null) Avatar(repo.avatarUrl(other), repo.channelTitle(ch), size, ringColor = c.card)
    else Box(Modifier.size(size).background(c.pill, CircleShape), contentAlignment = Alignment.Center) {
        Icon(when { ch.isGroup -> Icons.Outlined.Groups; ch.isPrivate -> Icons.Outlined.Lock; else -> Icons.Outlined.Tag }, if (ch.isPrivate) "Private" else null, tint = c.icon, modifier = Modifier.size(size * 0.56f))
    }
}

/** One category's conversations, put in order by hand. */
@Composable
fun ArrangeCategoryScreen(nav: Navigator, teamId: String, categoryId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    val users by repo.users.collectAsState()
    val (all, trouble) = rememberCategories(teamId)
    val cat = all?.firstOrNull { it.id == categoryId }
    LaunchedEffect(all, cat) { if (!all.isNullOrEmpty() && cat == null) nav.close(Route.ArrangeCategory(teamId, categoryId)) }
    val shown = remember(all, channels, users) { sidebarSections(all.orEmpty(), channels, teamId, repo::channelTitle).firstOrNull { it.category.id == categoryId }?.channels.orEmpty() }
    var menuOf by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ids = shown.map { it.id }
    suspend fun put(id: String, after: String?) {
        repo.runAction("Couldn't move the conversation") { repo.sidebar.arrange(teamId, categoryId, ids, id, after) }
    }
    ListPage(cat?.let(::categoryTitle) ?: "Category", "Arrange conversations", onBack = { nav.pop() }) {
        val (why, retry) = trouble
        when {
            why != null -> LoadFailed(Icons.Outlined.Folder, why, retry)
            cat == null -> CenteredLoading()
            shown.isEmpty() -> EmptyState(Icons.Outlined.Folder, "Nothing in it yet", "Add conversations to it first.")
            else -> ReorderList(
                shown, keyOf = { it.id }, nameOf = repo::channelTitle, modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 32.dp),
                fixed = { cat.isManaged },
                before = {
                    val sorting = CategorySorting.of(cat.sorting)
                    item(key = "about") {
                        Text(when {
                            cat.isManaged -> "Your server's admins keep this category."
                            sorting == CategorySorting.Manual -> "Drag a conversation to move it."
                            else -> "This category is sorted by itself now (${sortingWords(sorting).lowercase()}). Once you move a conversation, it keeps your order."
                        }, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                    }
                },
                onMoved = ::put,
            ) { ch, actions, handle ->
                val title = repo.channelTitle(ch)
                PlacedRow(handle, actions, onClick = { menuOf = ch.id }, label = "Move $title", icon = { ConversationMark(repo, ch) }, title = title, line = null)
            }
        }
    }
    val at = ids.indexOf(menuOf)
    if (menuOf != null && at >= 0 && cat != null && !cat.isManaged) RowsSheet(repo.channelTitle(shown[at]), null, { menuOf = null }) {
        fun go(after: String?) { val id = ids[at]; menuOf = null; scope.launch { put(id, after) } }
        if (at > 0) ActionRow(Icons.Outlined.ArrowUpward, "Move up") { go(ids.getOrNull(at - 2)) }
        if (at < ids.lastIndex) ActionRow(Icons.Outlined.ArrowDownward, "Move down") { go(ids[at + 1]) }
        if (at > 1) ActionRow(Icons.Outlined.VerticalAlignTop, "Move to the top") { go(null) }
    }
}

/** What can be added to the category [id]: conversations that aren't in it, the ones of its team and the direct ones, by name. */
internal fun addable(all: List<SidebarCategory>, channels: Collection<Channel>, teamId: String, id: String, query: String, titleOf: (Channel) -> String): List<Channel> {
    val to = all.firstOrNull { it.id == id } ?: return emptyList()
    val q = query.trim().lowercase()
    return channels
        .filter { it.deleteAt == 0L && (it.teamId == teamId || it.isDmOrGm) && canHold(to, it) && canMove(all, it) && categoryOf(all, it)?.id != id }
        .filter { q.isEmpty() || q in titleOf(it).lowercase() }
        .sortedWith(compareBy<Channel> { it.isDmOrGm }.thenBy { titleOf(it).lowercase() })
}

/** Picks conversations to put in a category, several at once. */
@Composable
fun AddToCategoryScreen(nav: Navigator, teamId: String, categoryId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    val users by repo.users.collectAsState()
    val (all, trouble) = rememberCategories(teamId)
    val cat = all?.firstOrNull { it.id == categoryId }
    LaunchedEffect(all, cat) { if (!all.isNullOrEmpty() && cat == null) nav.close(Route.AddToCategory(teamId, categoryId)) }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val shown = remember(all, channels, users, query) { addable(all.orEmpty(), channels.values, teamId, categoryId, query, repo::channelTitle) }
    ListPage("Add conversations", cat?.let(::categoryTitle), onBack = { nav.pop() }) {
        SearchBox(query, "Search conversations") { query = it }
        val (why, retry) = trouble
        when {
            why != null -> LoadFailed(Icons.Outlined.Folder, why, retry)
            cat == null -> CenteredLoading()
            shown.isEmpty() -> EmptyState(Icons.Outlined.Folder, if (query.isBlank()) "Everything is in it already" else "No conversation matches", modifier = Modifier.weight(1f))
            else -> LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { ch ->
                    val on = ch.id in picked
                    val now = categoryOf(all, ch)
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = on, role = Role.Checkbox) { picked = if (it) picked + ch.id else picked - ch.id }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ConversationMark(repo, ch)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(repo.channelTitle(ch), style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (now != null && now.type != CATEGORY_CHANNELS && now.type != CATEGORY_DIRECT) Text("Now in ${categoryTitle(now)}",
                                style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        PickMark(on)
                    }
                }
            }
        }
        val going = picked.mapNotNull { channels[it] }
        if (cat != null) PillButton(if (going.size > 1) "Add ${going.size} conversations" else "Add", primary = true, enabled = going.isNotEmpty(), loading = busy,
            modifier = Modifier.fillMaxWidth().padding(16.dp), height = 56.dp) {
            busy = true
            scope.launch {
                val done = repo.runAction("Couldn't add them") { repo.sidebar.move(teamId, going, categoryId) }
                busy = false
                if (done != null) nav.close(Route.AddToCategory(teamId, categoryId))
            }
        }
    }
}

/** The round mark at the end of a row that can be picked. */
@Composable
internal fun PickMark(on: Boolean) {
    val c = Matty.colors
    Box(Modifier.size(26.dp).clip(CircleShape).background(if (on) c.accent else c.pill), contentAlignment = Alignment.Center) {
        if (on) Icon(Icons.Outlined.Check, null, tint = c.onAccent, modifier = Modifier.size(16.dp))
    }
}
