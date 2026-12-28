package ceo.villa.matty.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.channelMembersByIds
import ceo.villa.matty.data.api.searchChannelPeople
import ceo.villa.matty.data.api.setChannelAdmin
import ceo.villa.matty.data.api.usersInside
import ceo.villa.matty.data.api.usersOutside
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.memberChoices
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MoreRow
import ceo.villa.matty.ui.components.PagedLoad
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val PEOPLE_PAGE = 60
/** How long typing rests before a search is asked for. */
internal const val SEARCH_REST_MS = 250L

/** What came of adding some people: who is in now, and why each of the others isn't. */
internal data class Added(val done: List<User>, val refused: List<Pair<User, String>>)

/** The sentence about [result]; the first refusal stands for the others. */
internal fun addedWords(result: Added, channel: String, nameOf: (User) -> String): String {
    val done = when (result.done.size) { 0 -> null; 1 -> "Added ${nameOf(result.done[0])} to $channel"; else -> "Added ${result.done.size} people to $channel" }
    val first = result.refused.firstOrNull() ?: return done.orEmpty()
    val others = result.refused.size - 1
    val refused = "Couldn't add ${nameOf(first.first)}" + (if (others > 0) " and $others more" else "") + first.second.let { if (it.isEmpty()) "" else ": $it" }
    return if (done == null) refused else "$done. $refused"
}

/** Adds [people] one after another, as Mattermost takes them; one refused doesn't keep the others out. */
internal suspend fun addPeople(repo: ChatRepository, channelId: String, people: List<User>): Added {
    val done = ArrayList<User>()
    val refused = ArrayList<Pair<User, String>>()
    for (u in people) {
        runCatchingCancellable { repo.client.joinChannel(channelId, u.id) }
            .onSuccess { done += u }
            .onFailure { refused += u to repo.failureText("", it).removePrefix(": ").removePrefix(". ") }
    }
    if (done.isNotEmpty()) repo.refreshChannelMembers(channelId)
    return Added(done, refused)
}

/** Adds people from the team to a channel, several at once. */
@Composable
fun AddPeopleScreen(nav: Navigator, channelId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val channels by repo.channels.collectAsState()
    val statuses by repo.statuses.collectAsState()
    CloseWhenGone(nav, channelId)
    val ch = channels[channelId] ?: return
    val rights = rememberChannelRights(ch, fresh = true)
    var query by rememberSaveable { mutableStateOf("") }
    val people = remember(channelId) { PagedLoad<User>(PEOPLE_PAGE) { it.id } }
    var tries by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf(emptyList<User>()) }
    var busy by remember { mutableStateOf(false) }
    val why = { e: Throwable -> repo.failureText("Couldn't load people", e) }
    // Somebody whose account is switched off can't be added.
    suspend fun seen(list: List<User>) = list.filter { it.deleteAt == 0L }.also { l -> repo.users.update { m -> m + l.associateBy { it.id } }; repo.launchSafe { repo.refreshStatuses(l.map { it.id }) } }
    LaunchedEffect(channelId, query, tries) {
        if (query.isNotBlank()) delay(SEARCH_REST_MS)
        val term = query.trim()
        people.first(why, paged = term.isEmpty()) { page ->
            if (term.isEmpty()) repo.client.usersOutside(channelId, ch.teamId, ch.groupConstrained, page, PEOPLE_PAGE).also { seen(it) }
            else seen(repo.client.searchChannelPeople(term, channelId, ch.teamId, outside = true, groupsOnly = ch.groupConstrained))
        }
    }
    ListPage("Add people", repo.channelTitle(ch), onBack = { nav.pop() }) {
        if (rights?.people == false) {
            EmptyState(Icons.Outlined.PersonAdd, "You can't add people here", "Your roles don't allow it. Ask one of the channel's admins.")
            return@ListPage
        }
        SearchBox(query, "Search people on the team") { query = it }
        if (picked.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().heightIn(max = 132.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            picked.forEach { u -> ChipPill(repo.nameOf(u), selected = true, leading = { Icon(Icons.Outlined.Close, "Take out", modifier = Modifier.size(14.dp)) }) { if (!busy) picked = picked.filter { it.id != u.id } } }
        }
        val l = people.items
        val failed = people.failed
        when {
            failed != null -> Column(Modifier.weight(1f)) { LoadFailed(Icons.Outlined.Groups, failed) { tries++ } }
            l == null -> CenteredLoading(Modifier.weight(1f))
            l.isEmpty() && !people.more -> EmptyState(Icons.Outlined.Groups,
                if (query.isBlank()) "Everybody is here already" else "Nobody matches",
                if (ch.groupConstrained) "Only people of the groups this channel is tied to can be added." else "Only people on the team can be added.", Modifier.weight(1f).verticalScroll(rememberScrollState()))
            else -> LazyColumn(Modifier.weight(1f)) {
                items(l.filter { it.deleteAt == 0L }, key = { it.id }) { u ->
                    val on = picked.any { it.id == u.id }
                    PersonRow(repo, u, statuses[u.id], Modifier.toggleable(value = on, enabled = !busy, role = Role.Checkbox) { picked = if (it) picked + u else picked.filter { p -> p.id != u.id } }) { PickMark(on) }
                }
                if (people.more) item(key = "more") {
                    MoreRow(people) { people.next(why) { page -> repo.client.usersOutside(channelId, ch.teamId, ch.groupConstrained, page, PEOPLE_PAGE).also { seen(it) } } }
                }
            }
        }
        PillButton(if (picked.size > 1) "Add ${picked.size} people" else "Add", primary = true, enabled = picked.isNotEmpty(), loading = busy,
            modifier = Modifier.fillMaxWidth().padding(16.dp), height = 56.dp) {
            busy = true
            val going = picked
            val name = repo.channelTitle(ch)
            scope.launch {
                val result = repo.runAction("Couldn't add them") { addPeople(repo, channelId, going).also { repo.emitNotice(addedWords(it, name, repo::nameOf)) } }
                busy = false
                when {
                    result == null -> {}
                    result.refused.isEmpty() -> nav.close(Route.AddPeople(channelId))
                    // Whoever wasn't let in stays picked; the others are gone from the list.
                    else -> {
                        val inNow = result.done.mapTo(HashSet()) { it.id }
                        picked = result.refused.map { it.first }
                        people.change { list -> list.filter { it.id !in inNow } }
                    }
                }
            }
        }
    }
}

/** Somebody in a list: their picture and name, what they are here ([tags]), and [end]. */
@Composable
private fun PersonRow(repo: ChatRepository, u: User, status: String?, tap: Modifier, tags: String? = null, end: @Composable () -> Unit) {
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().then(tap).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(repo.client.avatarUrl(u.id, u.lastPictureUpdate), repo.nameOf(u), 40.dp, status = status ?: "offline")
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(repo.nameOf(u), style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                AwardBadges(ceo.villa.matty.plugins.personOf(u.id).awards, 15.sp, leaves = HEADER_NAME_LEAST)
                if (u.isBot) BotTag()
            }
            Text("@${u.username}" + if (tags != null) " · $tags" else "", style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end()
    }
}

/** Somebody in a channel, and their place in it; null when the server didn't say, and then their role isn't offered to change. */
internal data class ChannelPerson(val user: User, val place: ChannelMember?)

/** What somebody is in the channel, for the line under their name; null for an ordinary member. */
internal fun placeWords(p: ChannelPerson, myId: String): String? = listOfNotNull(
    if (p.user.id == myId) "You" else null,
    when { p.place?.schemeAdmin == true -> "Channel admin"; p.place?.schemeGuest == true || isGuest(p.user) -> "Guest"; else -> null },
).joinToString(", ").ifEmpty { null }

private enum class MemberStep { Menu, Role, Remove }

/** Everybody in a channel, with what they are there; who may, changes that, or takes somebody out. */
@Composable
fun ChannelMembersScreen(nav: Navigator, channelId: String) {
    val repo = LocalRepo.current
    val channels by repo.channels.collectAsState()
    val statuses by repo.statuses.collectAsState()
    CloseWhenGone(nav, channelId)
    val ch = channels[channelId] ?: return
    val rights = rememberChannelRights(ch, fresh = true)
    var query by rememberSaveable { mutableStateOf("") }
    val people = remember(channelId) { PagedLoad<ChannelPerson>(PEOPLE_PAGE) { it.user.id } }
    var tries by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<String?>(null) }
    val why = { e: Throwable -> repo.failureText("Couldn't load the members", e) }
    suspend fun placed(list: List<User>): List<ChannelPerson> {
        repo.users.update { m -> m + list.associateBy { it.id } }
        repo.launchSafe { repo.refreshStatuses(list.map { it.id }) }
        val places = runCatchingCancellable { repo.client.channelMembersByIds(channelId, list.map { it.id }) }.getOrNull().orEmpty().associateBy { it.userId }
        return list.map { ChannelPerson(it, places[it.id]) }
    }
    LaunchedEffect(channelId, query, tries) {
        if (query.isNotBlank()) delay(SEARCH_REST_MS)
        val term = query.trim()
        people.first(why, paged = term.isEmpty()) { page ->
            placed(if (term.isEmpty()) repo.client.usersInside(channelId, page, PEOPLE_PAGE) else repo.client.searchChannelPeople(term, channelId, ch.teamId, outside = false, groupsOnly = false))
        }
    }
    ListPage("Members", repo.channelTitle(ch), onBack = { nav.pop() }) {
        SearchBox(query, "Search members") { query = it }
        val l = people.items
        val failed = people.failed
        when {
            failed != null -> LoadFailed(Icons.Outlined.Groups, failed) { tries++ }
            l == null -> CenteredLoading()
            l.isEmpty() -> EmptyState(Icons.Outlined.Groups, if (query.isBlank()) "Nobody here" else "Nobody matches")
            else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 32.dp)) {
                if (rights?.people == true && query.isBlank()) item(key = "add") {
                    Column(Modifier.padding(horizontal = 8.dp)) { ActionRow(Icons.Outlined.PersonAdd, "Add people") { nav.push(Route.AddPeople(channelId)) } }
                }
                items(l, key = { it.user.id }) { p ->
                    PersonRow(repo, p.user, statuses[p.user.id], Modifier.clickable(role = Role.Button) { open = p.user.id }, placeWords(p, repo.myId)) {}
                }
                if (people.more) item(key = "more") {
                    MoreRow(people) { people.next(why) { page -> placed(repo.client.usersInside(channelId, page, PEOPLE_PAGE)) } }
                }
            }
        }
    }
    val person = people.items?.firstOrNull { it.user.id == open } ?: return
    var step by remember(open) { mutableStateOf(MemberStep.Menu) }
    val name = repo.nameOf(person.user)
    val can = rights?.let { memberChoices(ch, it, person.user, person.place, repo.myId) }
    val done = { open = null }
    when (step) {
        MemberStep.Menu -> RowsSheet(name, listOfNotNull("@${person.user.username}", placeWords(person, repo.myId)).joinToString(" · "), done) {
            ActionRow(Icons.Outlined.PersonOutline, "View profile") { done(); nav.openUser(person.user.id) }
            if (can?.changeRole == true) ActionRow(Icons.Outlined.AdminPanelSettings, if (can.isAdmin) "Make an ordinary member" else "Make channel admin") { step = MemberStep.Role }
            if (can?.remove == true) ActionRow(Icons.Outlined.PersonRemove, "Remove from channel", tint = Matty.colors.destructive) { step = MemberStep.Remove }
        }
        MemberStep.Role -> {
            val admin = can?.isAdmin != true
            ConfirmDialog(
                if (admin) "Make $name a channel admin?" else "Make $name an ordinary member?",
                if (admin) "They can then look after this channel as far as your server lets its channel admins." else "They stay in the channel, but no longer look after it.",
                if (admin) "Make admin" else "Change", Icons.Outlined.AdminPanelSettings, destructive = false, onDismiss = done,
            ) {
                done()
                repo.launchAction("Couldn't change their role") {
                    repo.client.setChannelAdmin(channelId, person.user.id, admin)
                    // What the server made of it, not what was asked.
                    val now = runCatchingCancellable { repo.client.channelMembersByIds(channelId, listOf(person.user.id)).firstOrNull() }.getOrNull()
                        ?: person.place?.copy(schemeAdmin = admin)
                    people.change { list -> list.map { if (it.user.id == person.user.id) it.copy(place = now) else it } }
                    repo.emitNotice(if (admin) "$name is a channel admin now" else "$name is an ordinary member now")
                }
            }
        }
        MemberStep.Remove -> ConfirmDialog(
            "Remove $name?", if (ch.isPrivate) "They no longer see ${repo.channelTitle(ch)} until somebody adds them again." else "They leave ${repo.channelTitle(ch)}, and can join it again by themselves.",
            "Remove", Icons.Outlined.PersonRemove, onDismiss = done,
        ) {
            done()
            repo.launchAction("Couldn't remove them") {
                repo.removeFromChannel(channelId, person.user.id)
                people.change { list -> list.filter { it.user.id != person.user.id } }
                repo.emitNotice("Removed $name from ${repo.channelTitle(ch)}")
            }
        }
    }
}

/**
 * At the top of the member panel: adding somebody, and the page to look after everybody. Only for
 * who may. The panel opens with them, or without ([rememberRightsHeard]); a row that comes or goes
 * later, with a role given or taken, moves the list in a short slide instead of a jump.
 */
@Composable
internal fun MemberPanelActions(nav: Navigator, channelId: String) = key(channelId) {
    val channels by nav.repo.channels.collectAsState()
    val rights = rememberChannelRights(channels[channelId])
    val people = rights?.people == true
    Column(Modifier.padding(horizontal = 8.dp)) {
        AnimatedVisibility(people) { ActionRow(Icons.Outlined.PersonAdd, "Add people") { nav.push(Route.AddPeople(channelId)) } }
        AnimatedVisibility(people || rights?.roles == true) { ActionRow(Icons.Outlined.Groups, "Manage members") { nav.push(Route.ChannelMembers(channelId)) } }
    }
}

/** How long the member panel waits for the server to say what the reader may do before it shows the list without that. */
private const val RIGHTS_WAIT_MS = 1_000L

/**
 * Whether the member panel can show its list: the server has said what the reader may do in
 * [channelId], or has been given long enough to. Known from before in nearly every case, since a
 * chat that is opened asks ahead.
 */
@Composable
internal fun rememberRightsHeard(repo: ChatRepository, channelId: String?): Boolean {
    var heard by remember(repo, channelId) { mutableStateOf(channelId?.let { repo.channels.value[it] }?.let(repo.channelRights::last) != null) }
    LaunchedEffect(repo, channelId) {
        if (heard) return@LaunchedEffect
        channelId?.let { repo.channels.value[it] }?.let { ch -> withTimeoutOrNull(RIGHTS_WAIT_MS) { repo.channelRights.ask(ch).join() } }
        heard = true
    }
    return heard
}
