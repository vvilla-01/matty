package ceo.villa.matty.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.repo.CATEGORY_CHANNELS
import ceo.villa.matty.data.repo.CATEGORY_DIRECT
import ceo.villa.matty.data.repo.CATEGORY_FAVORITES
import ceo.villa.matty.data.repo.CATEGORY_NAME_MAX
import ceo.villa.matty.data.repo.CategorySorting
import ceo.villa.matty.data.repo.attempt
import ceo.villa.matty.data.repo.canLeave
import ceo.villa.matty.data.repo.canMove
import ceo.villa.matty.data.repo.categoriesFor
import ceo.villa.matty.data.repo.categoryNameProblem
import ceo.villa.matty.data.repo.categoryOf
import ceo.villa.matty.data.repo.isCustom
import ceo.villa.matty.data.repo.isFavorite
import ceo.villa.matty.data.repo.isManaged
import ceo.villa.matty.data.repo.sortings
import ceo.villa.matty.data.repo.stepped
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.WordsDialog
import ceo.villa.matty.ui.theme.Matty

/** A category's name: the server's own ones come with theirs, in the reader's language. */
internal fun categoryTitle(c: SidebarCategory): String = c.displayName.ifBlank {
    when (c.type) {
        CATEGORY_FAVORITES -> "Favorites"
        CATEGORY_DIRECT -> "Direct messages"
        CATEGORY_CHANNELS -> "Channels"
        else -> "Category"
    }
}

internal fun sortingWords(s: CategorySorting): String = when (s) {
    CategorySorting.Manual -> "By hand"
    CategorySorting.Recent -> "Recent activity"
    CategorySorting.Alphabetical -> "A to Z"
}

internal const val LEAVE_PUBLIC = "You can join again from Browse channels whenever you like."
internal const val LEAVE_PRIVATE = "It's private, so somebody in it has to add you before you can come back."
internal const val LEAVE_GUEST = "Somebody has to add you again before you can come back."

/** Asks before the reader leaves [ch], and leaves. */
@Composable
internal fun LeaveChannelDialog(nav: Navigator, ch: Channel, onDone: () -> Unit) {
    val repo = nav.repo
    val me by repo.me.collectAsState()
    val back = when { ch.isPrivate -> LEAVE_PRIVATE; isGuest(me) -> LEAVE_GUEST; else -> LEAVE_PUBLIC }
    ConfirmDialog("Leave ${repo.channelTitle(ch)}?", back, "Leave", Icons.AutoMirrored.Outlined.Logout, onDismiss = onDone) {
        onDone()
        // Finishes even if the page closes meanwhile.
        repo.launchAction("Couldn't leave the channel") {
            repo.leaveChannel(ch.id)
            nav.conversationGone(ch.id)
        }
    }
}

/** Asks for the name of a new category; [then] gets it once it is made. */
@Composable
internal fun NewCategoryDialog(teamId: String, onDismiss: () -> Unit, then: (SidebarCategory) -> Unit = {}) {
    val repo = LocalRepo.current
    val cats by repo.categories.collectAsState()
    WordsDialog("New category", "Name", "Create", icon = Icons.Outlined.CreateNewFolder, max = CATEGORY_NAME_MAX,
        problem = { categoryNameProblem(it, cats[teamId].orEmpty()) }, onDismiss = onDismiss) { name ->
        var made: SidebarCategory? = null
        repo.attempt("Couldn't create the category") { made = repo.sidebar.create(teamId, name) }.also { made?.let(then) }
    }
}

private enum class CategoryStep { Menu, Sort, Rename, Delete, New }

/**
 * What can be done with one category of the channel list, opened by holding its header or from the
 * page of all of them ([onPage]). [unseen]: the categories the list behind it doesn't draw, which
 * a step up or down goes past.
 */
@Composable
internal fun CategoryMenu(nav: Navigator, teamId: String, categoryId: String, unseen: Set<String> = emptySet(), onPage: Boolean = false, onDone: () -> Unit) {
    val repo = nav.repo
    val cats by repo.categories.collectAsState()
    val all = cats[teamId].orEmpty()
    val cat = all.firstOrNull { it.id == categoryId }
    // Deleted meanwhile, here or in another client.
    if (cat == null) { LaunchedEffect(Unit) { onDone() }; return }
    var step by remember { mutableStateOf(CategoryStep.Menu) }
    val title = categoryTitle(cat)
    when (step) {
        CategoryStep.Menu -> RowsSheet(title, if (cat.isManaged) "Your server's admins keep this category" else null, onDone) {
            fun act(failure: String, block: suspend () -> Unit) { onDone(); repo.launchAction(failure, block) }
            if (!cat.isManaged) {
                if (cat.isCustom) ActionRow(Icons.Outlined.Edit, "Rename") { step = CategoryStep.Rename }
                ActionRow(Icons.Outlined.SwapVert, "Sort", sortingWords(CategorySorting.of(cat.sorting))) { step = CategoryStep.Sort }
                if (cat.type != CATEGORY_DIRECT) {
                    ActionRow(Icons.AutoMirrored.Outlined.PlaylistAdd, "Add conversations") { onDone(); nav.push(Route.AddToCategory(teamId, categoryId)) }
                    if (cat.channelIds.size > 1) ActionRow(Icons.AutoMirrored.Outlined.ViewList, "Arrange conversations") { onDone(); nav.push(Route.ArrangeCategory(teamId, categoryId)) }
                }
                if (stepped(all, categoryId, up = true, unseen) != null) ActionRow(Icons.Outlined.ArrowUpward, "Move up") {
                    act("Couldn't move the category") { repo.sidebar.step(teamId, categoryId, up = true, unseen) }
                }
                if (stepped(all, categoryId, up = false, unseen) != null) ActionRow(Icons.Outlined.ArrowDownward, "Move down") {
                    act("Couldn't move the category") { repo.sidebar.step(teamId, categoryId, up = false, unseen) }
                }
                if (cat.isCustom) ActionRow(Icons.Outlined.Delete, "Delete category", tint = Matty.colors.destructive) { step = CategoryStep.Delete }
            }
            if (!onPage) {
                ActionRow(Icons.Outlined.CreateNewFolder, "New category") { step = CategoryStep.New }
                ActionRow(Icons.Outlined.Folder, "All categories") { onDone(); nav.push(Route.Categories(teamId)) }
            }
        }
        CategoryStep.Sort -> RowsSheet("Sort $title", null, onDone) {
            val now = CategorySorting.of(cat.sorting)
            Column(Modifier.selectableGroup()) {
                cat.sortings.forEach { s ->
                    ChoiceRow(sortingWords(s), picked = s == now, hint = when (s) {
                        CategorySorting.Manual -> "In the order you put them"
                        CategorySorting.Recent -> "The latest messages first"
                        CategorySorting.Alphabetical -> null
                    }) { onDone(); repo.launchAction("Couldn't sort the category") { repo.sidebar.sort(teamId, categoryId, s) } }
                }
            }
        }
        CategoryStep.Rename -> WordsDialog("Rename category", "Name", "Save", initial = cat.displayName, icon = Icons.Outlined.Edit, max = CATEGORY_NAME_MAX,
            problem = { categoryNameProblem(it, all, except = categoryId) }, onDismiss = onDone) { name ->
            repo.attempt("Couldn't rename the category") { repo.sidebar.rename(teamId, categoryId, name) }
        }
        CategoryStep.Delete -> ConfirmDialog("Delete $title?", "Only the category goes. The conversations in it stay, and go back to where they belong.", "Delete", Icons.Outlined.Delete, onDismiss = onDone) {
            onDone()
            repo.launchAction("Couldn't delete the category") { repo.sidebar.delete(teamId, categoryId) }
        }
        CategoryStep.New -> NewCategoryDialog(teamId, onDone)
    }
}

/** One of several, of which one is picked. */
@Composable
private fun ChoiceRow(label: String, picked: Boolean, hint: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().selectable(selected = picked, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = c.text)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        if (picked) Icon(Icons.Outlined.Check, null, tint = c.accent, modifier = Modifier.size(22.dp))
    }
}

private enum class ConversationStep { Menu, Move, Leave }

/** What can be done with a conversation from the channel list, opened by holding its row. */
@Composable
internal fun ConversationMenu(nav: Navigator, channelId: String, onDone: () -> Unit) {
    val repo = nav.repo
    val channels by repo.channels.collectAsState()
    val members by repo.members.collectAsState()
    val cats by repo.categories.collectAsState()
    val me by repo.me.collectAsState()
    val ch = channels[channelId]
    if (ch == null) { LaunchedEffect(Unit) { onDone() }; return }
    var step by remember { mutableStateOf(ConversationStep.Menu) }
    when (step) {
        ConversationStep.Menu -> RowsSheet(repo.channelTitle(ch), null, onDone) {
            FavoriteRow(ch, cats, then = onDone)
            if (movable(ch, cats)) ActionRow(Icons.AutoMirrored.Outlined.DriveFileMove, "Move to category") { step = ConversationStep.Move }
            val muted = members[channelId]?.isMuted == true
            if (members[channelId] != null) ActionRow(if (muted) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff, if (muted) "Unmute" else "Mute") {
                onDone()
                repo.launchAction(if (muted) "Couldn't unmute the conversation" else "Couldn't mute the conversation") { repo.setChannelMuted(channelId, !muted) }
            }
            ActionRow(Icons.Outlined.Info, "Details") { onDone(); nav.push(Route.ChannelInfo(channelId)) }
            if (canLeave(ch, isGuest(me))) ActionRow(Icons.AutoMirrored.Outlined.Logout, "Leave channel", tint = Matty.colors.destructive) { step = ConversationStep.Leave }
        }
        ConversationStep.Move -> MoveToCategory(ch, onDone)
        ConversationStep.Leave -> LeaveChannelDialog(nav, ch, onDone)
    }
}

/** Whether [ch] can be put in a category: the server has some, and no admin keeps it where it is. */
internal fun movable(ch: Channel, cats: Map<String, List<SidebarCategory>>): Boolean =
    if (ch.teamId.isNotEmpty()) cats[ch.teamId].orEmpty().let { it.isNotEmpty() && canMove(it, ch) }
    else cats.values.any { it.isNotEmpty() && canMove(it, ch) }

/** Adds [ch] to the reader's favorites, or takes it out; not there where the server has none. */
@Composable
internal fun FavoriteRow(ch: Channel, cats: Map<String, List<SidebarCategory>>, then: () -> Unit = {}) {
    val repo = LocalRepo.current
    if (!movable(ch, cats)) return
    val on = isFavorite(cats, ch)
    ActionRow(if (on) Icons.Outlined.Star else Icons.Outlined.StarOutline, if (on) "Remove from favorites" else "Add to favorites") {
        then()
        repo.launchAction(if (on) "Couldn't remove it from your favorites" else "Couldn't add it to your favorites") { repo.sidebar.setFavorite(ch, !on) }
    }
}

/**
 * Where a conversation goes in the channel list. A direct message belongs to no team and has a
 * place in each one's list, so with several teams each comes with its own categories.
 */
@Composable
internal fun MoveToCategory(ch: Channel, onDone: () -> Unit) {
    val repo = LocalRepo.current
    val cats by repo.categories.collectAsState()
    val teams by repo.teams.collectAsState()
    val current by repo.currentTeamId.collectAsState()
    var newIn by remember { mutableStateOf<String?>(null) }
    newIn?.let { team ->
        NewCategoryDialog(team, onDone) { made -> repo.launchAction("Couldn't move the conversation") { repo.sidebar.move(team, listOf(ch), made.id) } }
        return
    }
    val places = (if (ch.teamId.isNotEmpty()) teams.filter { it.id == ch.teamId } else teams.sortedByDescending { it.id == current })
        .filter { t -> cats[t.id].orEmpty().let { it.isNotEmpty() && canMove(it, ch) } }
    RowsSheet("Move to category", repo.channelTitle(ch), onDone) {
        places.forEach { t ->
            val all = cats[t.id].orEmpty()
            val isIn = categoryOf(all, ch)
            if (places.size > 1) SectionLabel(t.displayName.ifBlank { t.name })
            Column(Modifier.selectableGroup()) {
                categoriesFor(all, ch).forEach { cat ->
                    ChoiceRow(categoryTitle(cat), picked = cat.id == isIn?.id, hint = if (cat.muted) "Muted, so this conversation will be too" else null) {
                        onDone()
                        if (cat.id != isIn?.id) repo.launchAction("Couldn't move the conversation") { repo.sidebar.move(t.id, listOf(ch), cat.id) }
                    }
                }
            }
            ActionRow(Icons.Outlined.Add, "New category") { newIn = t.id }
        }
    }
}
