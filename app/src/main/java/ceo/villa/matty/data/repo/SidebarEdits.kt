package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.api.categoryDocuments
import ceo.villa.matty.data.api.createCategory
import ceo.villa.matty.data.api.deleteCategory
import ceo.villa.matty.data.api.putCategories
import ceo.villa.matty.data.api.putCategoryOrder
import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Reads the reader's sidebar categories and changes them. Every change is made to the categories
 * as the server has them that moment, read again right before the write, so one made meanwhile in
 * the web app or on the desktop is never undone by an older copy; and one change at a time.
 */
class SidebarEdits(private val repo: ChatRepository) {
    /** One answer of the server's, and when it was asked for: a later question knows better. */
    class Read internal constructor(internal val asked: Long, val documents: CategoryDocuments)

    private val asking = AtomicLong()
    /** When what is shown for a team was asked for. */
    private val shownAt = HashMap<String, Long>()
    private val writing = Mutex()

    /**
     * Categories folded or opened on this phone whose fold the server hasn't taken yet, by id:
     * a tap folds at once, and offline it still holds here until it can be sent.
     */
    val folds = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** The ones on their way there now. */
    private val sending: MutableSet<String> = ConcurrentHashMap.newKeySet()

    suspend fun read(teamId: String): Read {
        val asked = asking.incrementAndGet()
        return Read(asked, CategoryDocuments(repo.client.categoryDocuments(repo.myId, teamId), repo.myId, teamId))
    }

    /**
     * Puts [read] on screen, unless something asked for later is there already. With no answer
     * (null) what is there stays, and a team that had nothing has no categories: a plain list.
     */
    fun show(teamId: String, read: Read?) {
        if (!put(teamId, read)) return
        // The server answers again: a fold it couldn't be told before goes to it now.
        read?.documents?.list?.forEach { c -> folds.value[c.id]?.let { if (!c.isManaged && c.id !in sending) sendFold(teamId, c.id, it) } }
    }

    /**
     * [show], and nothing sent: a fold on its way reads the list too, and two that the server turns
     * down would send each other again for ever. False when something newer is there already.
     */
    private fun put(teamId: String, read: Read?): Boolean = synchronized(shownAt) {
        if (read != null) {
            if ((shownAt[teamId] ?: 0) > read.asked) return false
            shownAt[teamId] = read.asked
        }
        repo.categories.update { m -> if (read != null) m + (teamId to read.documents.list) else if (teamId in m) m else m + (teamId to emptyList()) }
        true
    }

    /** Only these [teams] are the reader's now: what was held of any other goes, a direct message's place in it as well. */
    fun keepOnly(teams: Set<String>) = repo.categories.update { m -> if (teams.containsAll(m.keys)) m else m.filterKeys { it in teams } }

    suspend fun refresh(teamId: String) = show(teamId, read(teamId))

    /**
     * Makes [change] to the team's categories as they are now. They are read again after it, for
     * what the server made of it; when that read fails the change is made all the same, and the
     * event the server sends about it brings the list along.
     */
    private suspend fun <T> edit(teamId: String, change: suspend (CategoryDocuments) -> T): T = writing.withLock {
        val now = read(teamId)
        show(teamId, now)
        if (now.documents.list.isEmpty()) throw ChangeRefused("This server doesn't offer categories.")
        change(now.documents).also { runCatchingCancellable { refresh(teamId) } }
    }

    private fun CategoryDocuments.own(id: String): SidebarCategory {
        val c = list.firstOrNull { it.id == id } ?: throw ChangeRefused("That category is gone.")
        if (c.isManaged) throw ChangeRefused("Only your server's admins can change that category.")
        return c
    }

    suspend fun create(teamId: String, name: String): SidebarCategory = edit(teamId) { now ->
        categoryNameProblem(name, now.list)?.let { throw ChangeRefused(it) }
        repo.client.createCategory(repo.myId, teamId, name.trim())
    }

    suspend fun rename(teamId: String, id: String, name: String) = edit(teamId) { now ->
        val c = now.own(id)
        if (!c.isCustom) throw ChangeRefused("Only your own categories can be renamed.")
        categoryNameProblem(name, now.list, except = id)?.let { throw ChangeRefused(it) }
        if (c.displayName != name.trim()) repo.client.putCategories(repo.myId, teamId, listOf(now.whole(c.copy(displayName = name.trim()))))
    }

    /** What was in it goes back to the server's own Channels and Direct Messages. */
    suspend fun delete(teamId: String, id: String) = edit(teamId) { now ->
        if (!now.own(id).isCustom) throw ChangeRefused("Only your own categories can be deleted.")
        repo.client.deleteCategory(repo.myId, teamId, id)
        folds.update { it - id }
    }

    suspend fun sort(teamId: String, id: String, sorting: CategorySorting) = edit(teamId) { now ->
        val c = now.own(id)
        if (CategorySorting.of(c.sorting) != sorting) repo.client.putCategories(repo.myId, teamId, listOf(now.whole(c.copy(sorting = sorting.key))))
    }

    /** Puts the category [id] right after [after], or first (null). */
    suspend fun place(teamId: String, id: String, after: String?) = edit(teamId) { now ->
        now.own(id)
        sendOrder(teamId, now, placedAfter(now.list.map { it.id }, id, after))
    }

    /** One place up or down, past the categories in [unseen] (see [stepped]). */
    suspend fun step(teamId: String, id: String, up: Boolean, unseen: Set<String>) = edit(teamId) { now ->
        now.own(id)
        sendOrder(teamId, now, stepped(now.list, id, up, unseen))
    }

    private suspend fun sendOrder(teamId: String, now: CategoryDocuments, order: List<String>?) {
        val before = now.list.map { it.id }
        if (order == null) throw ChangeRefused("The categories were changed somewhere else. Try again.")
        val kept = now.list.filter { it.isManaged }.mapTo(HashSet()) { it.id }
        if (!keptStay(before, order, kept)) throw ChangeRefused("It can't go past a category your server's admins keep.")
        if (order != before) repo.client.putCategoryOrder(repo.myId, teamId, order)
    }

    /** Moves [channels] into the category [toId], first in it, and out of the ones they were in. */
    suspend fun move(teamId: String, channels: List<Channel>, toId: String) = edit(teamId) { now ->
        val changed = withMoved(now.list, channels, toId)
        if (changed.isNotEmpty()) repo.client.putCategories(repo.myId, teamId, changed.map(now::whole))
    }

    /**
     * Puts [channelId] right after [after] in its category (null: first), which from then on keeps
     * the order made by hand. A category sorted another way starts that order from the one on the
     * screen, [shown].
     */
    suspend fun arrange(teamId: String, id: String, shown: List<String>, channelId: String, after: String?) = edit(teamId) { now ->
        val c = now.own(id)
        val manual = CategorySorting.of(c.sorting) == CategorySorting.Manual
        val order = placedAfter(if (manual) c.channelIds else asShown(c.channelIds, shown), channelId, after)
            ?: throw ChangeRefused("The category was changed somewhere else. Try again.")
        if (order != c.channelIds || !manual) {
            repo.client.putCategories(repo.myId, teamId, listOf(now.whole(c.copy(channelIds = order, sorting = CategorySorting.Manual.key))))
        }
    }

    /**
     * Makes [channel] a favorite, or puts it back where it belongs. A direct message is in every
     * team's list, and Matty shows it once: it becomes one in all of them.
     */
    suspend fun setFavorite(channel: Channel, on: Boolean) {
        val teams = if (channel.teamId.isNotEmpty()) listOf(channel.teamId) else repo.teams.value.map { it.id }
        for (team in teams) edit(team) { now ->
            if (!on && now.list.none { it.type == CATEGORY_FAVORITES && channel.id in it.channelIds }) return@edit
            val to = (if (on) now.list.firstOrNull { it.type == CATEGORY_FAVORITES } else homeOf(now.list, channel))
                ?: throw ChangeRefused("This server doesn't offer favorites.")
            val changed = withMoved(now.list, listOf(channel), to.id)
            if (changed.isNotEmpty()) repo.client.putCategories(repo.myId, team, changed.map(now::whole))
        }
    }

    /**
     * Folds or opens the category [id]: at once here, then on the server, where the reader's other
     * clients see it. Never a notice when that fails: the list is folded all the same. One the
     * admins keep can't be changed there, and folds on this phone only.
     */
    fun fold(teamId: String, id: String, collapsed: Boolean) {
        folds.update { it + (id to collapsed) }
        sendFold(teamId, id, collapsed)
    }

    private fun sendFold(teamId: String, id: String, collapsed: Boolean) {
        sending += id
        repo.launchSafe {
            try {
                writeFold(teamId, id, collapsed)
            } finally {
                sending -= id
            }
        }
    }

    private suspend fun writeFold(teamId: String, id: String, collapsed: Boolean) = writing.withLock {
        // Tapped again meanwhile: that tap's own write follows, with the last word.
        if (folds.value[id] != collapsed) return@withLock
        val now = read(teamId)
        put(teamId, now)
        val c = now.documents.list.firstOrNull { it.id == id }
        if (c != null && !c.isManaged && c.collapsed != collapsed) {
            repo.client.putCategories(repo.myId, teamId, listOf(now.documents.whole(c.copy(collapsed = collapsed))))
            put(teamId, read(teamId))
        }
        folds.update { if (it[id] == collapsed && c?.isManaged != true) it - id else it }
    }
}
