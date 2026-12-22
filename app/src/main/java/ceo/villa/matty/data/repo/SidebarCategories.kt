package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.api.SidebarCategory
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/*
 * The rules of the channel list's categories, apart from the network and the screen. They are the
 * reader's own and live on the server, one set for each team, shared with every client they use.
 */

/** The longest name Mattermost keeps for a category. */
const val CATEGORY_NAME_MAX = 64

const val CATEGORY_FAVORITES = "favorites"
const val CATEGORY_CHANNELS = "channels"
const val CATEGORY_DIRECT = "direct_messages"

/** Made by the reader: only these can be renamed and deleted. */
val SidebarCategory.isCustom: Boolean get() = type == "custom"

/** Kept by the server's admins: it stays as and where it is, and so does what is in it. */
val SidebarCategory.isManaged: Boolean get() = type == "managed"

/** Why Matty doesn't send a change (to the categories, to a channel's details), in words for the reader. */
class ChangeRefused(override val serverMessage: String) : Exception(serverMessage), ServerError

/** How a category lists its conversations: Mattermost's own words for it. */
enum class CategorySorting(val key: String) {
    Manual("manual"), Recent("recent"), Alphabetical("alpha");

    companion object {
        /** "" is what a category starts with, and behaves as the order made by hand. */
        fun of(key: String): CategorySorting = entries.firstOrNull { it.key == key } ?: Manual
    }
}

/** The ways this one can be sorted: Mattermost keeps no order made by hand for the direct messages. */
val SidebarCategory.sortings: List<CategorySorting>
    get() = CategorySorting.entries.filter { it != CategorySorting.Manual || type != CATEGORY_DIRECT }

/**
 * One team's categories as the server gave them at one moment, in order. Mattermost replaces a
 * category with what it is sent, so what goes back is the whole document as it came with only the
 * change laid over it ([whole]): a field a newer server has and Matty doesn't know stays too.
 */
class CategoryDocuments(answer: JsonObject, userId: String, teamId: String) {
    private val raw: Map<String, JsonObject> = (answer["categories"] as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .mapNotNull { o -> (o["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { it to o } }.toMap()

    /** In the order the server says; any it left out of that come last. */
    val list: List<SidebarCategory> = run {
        val known = raw.values.mapNotNull { runCatching { MattermostJson.decodeFromJsonElement(SidebarCategory.serializer(), it) }.getOrNull() }
            .map { it.copy(userId = it.userId.ifEmpty { userId }, teamId = it.teamId.ifEmpty { teamId }, channelIds = it.channelIds.distinct()) }
            .associateBy { it.id }
        val order = (answer["order"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.distinct()
        order.mapNotNull { known[it] } + known.values.filter { it.id !in order }
    }

    /** [changed], as it is sent back: the document it came from with the change over it. */
    fun whole(changed: SidebarCategory): JsonObject =
        JsonObject(raw[changed.id].orEmpty() + MattermostJson.encodeToJsonElement(SidebarCategory.serializer(), changed).jsonObject)
}

/** What is wrong with [name] for a category of [all], null when nothing is. [except] is the one being renamed. */
internal fun categoryNameProblem(name: String, all: List<SidebarCategory>, except: String? = null): String? {
    val n = name.trim()
    return when {
        n.isEmpty() -> "Enter a name."
        n.codePointCount(0, n.length) > CATEGORY_NAME_MAX -> "Use at most $CATEGORY_NAME_MAX characters."
        n.any { it.isISOControl() } -> "Use letters, digits and signs only."
        all.any { it.id != except && it.displayName.equals(n, ignoreCase = true) } -> "You already have a category with that name."
        else -> null
    }
}

/** Whether [category] can hold [channel]: a direct message has its own home, and a channel another. */
internal fun canHold(category: SidebarCategory, channel: Channel): Boolean = when (category.type) {
    "custom", CATEGORY_FAVORITES -> true
    CATEGORY_DIRECT -> channel.isDmOrGm
    CATEGORY_CHANNELS -> !channel.isDmOrGm
    else -> false
}

/**
 * The category of [all] that [channel] is in: the one that lists it, or its home when none does
 * (Mattermost leaves a direct message that was never moved out of every list).
 */
internal fun categoryOf(all: List<SidebarCategory>, channel: Channel): SidebarCategory? =
    all.firstOrNull { channel.id in it.channelIds } ?: homeOf(all, channel)

/** Where [channel] goes when it is in no category of the reader's own making. */
internal fun homeOf(all: List<SidebarCategory>, channel: Channel): SidebarCategory? =
    all.firstOrNull { it.type == if (channel.isDmOrGm) CATEGORY_DIRECT else CATEGORY_CHANNELS }

/** Whether the reader may move [channel] at all: not out of a category the admins keep. */
internal fun canMove(all: List<SidebarCategory>, channel: Channel): Boolean = all.none { it.isManaged && channel.id in it.channelIds }

/** The categories [channel] can be moved to: every one that can hold it, the one it is in as well. */
internal fun categoriesFor(all: List<SidebarCategory>, channel: Channel): List<SidebarCategory> = all.filter { canHold(it, channel) }

/**
 * [moving] put first in the category [toId], and out of every other: only the categories that
 * change, each complete, to be sent in one call. Empty when they are all there already.
 */
internal fun withMoved(all: List<SidebarCategory>, moving: List<Channel>, toId: String): List<SidebarCategory> {
    val target = all.firstOrNull { it.id == toId } ?: throw ChangeRefused("That category is gone.")
    if (target.isManaged) throw ChangeRefused("Only your server's admins can change that category.")
    val going = moving.distinctBy { it.id }.filter { ch ->
        val holding = all.filter { ch.id in it.channelIds }
        if (holding.isEmpty()) homeOf(all, ch)?.id != toId else holding.any { it.id != toId }
    }
    for (ch in going) {
        if (!canMove(all, ch)) throw ChangeRefused("Your server's admins keep it where it is.")
        if (!canHold(target, ch)) throw ChangeRefused("It can't go into that category.")
    }
    if (going.isEmpty()) return emptyList()
    val ids = going.mapTo(LinkedHashSet()) { it.id }
    return all.mapNotNull { c ->
        when {
            c.id == toId -> c.copy(channelIds = ids.toList() + c.channelIds.filter { it !in ids })
            c.channelIds.any { it in ids } -> c.copy(channelIds = c.channelIds.filter { it !in ids })
            else -> null
        }
    }
}

/** [ids] with [id] put right after [after], or first when that is null. Null when either is not there (any more). */
internal fun placedAfter(ids: List<String>, id: String, after: String?): List<String>? {
    if (id !in ids || after == id) return null
    val rest = ids - id
    if (after == null) return listOf(id) + rest
    val at = rest.indexOf(after)
    return if (at < 0) null else rest.subList(0, at + 1) + id + rest.subList(at + 1, rest.size)
}

/**
 * The conversations of a category, [current] as the server keeps them, in the order [shown] on the
 * screen: where the order made by hand starts from when the category was sorted another way. One
 * that isn't on the screen (archived, or just moved in) stays behind the one it was behind.
 */
internal fun asShown(current: List<String>, shown: List<String>): List<String> {
    val there = current.toSet()
    val order = shown.filter { it in there }.distinct().toMutableList()
    val placed = order.toHashSet()
    current.forEachIndexed { i, id ->
        if (placed.add(id)) order.add(if (i == 0) 0 else order.indexOf(current[i - 1]) + 1, id)
    }
    return order
}

/** Whether nothing went past a category the admins keep between the orders [before] and [now]. */
internal fun keptStay(before: List<String>, now: List<String>, kept: Set<String>): Boolean =
    kept.none { it in before && (it !in now || before.take(before.indexOf(it)).toSet() != now.take(now.indexOf(it)).toSet()) }

/**
 * The order of [all] once [id] has gone one place up or down in the list the reader looks at,
 * past the ones in [unseen]: a step over a category that isn't drawn would look like nothing had
 * happened. Null when it can't go that way.
 */
internal fun stepped(all: List<SidebarCategory>, id: String, up: Boolean, unseen: Set<String> = emptySet()): List<String>? {
    val from = all.indexOfFirst { it.id == id }
    if (from < 0 || all[from].isManaged) return null
    var at = if (up) from - 1 else from + 1
    while (at in all.indices) {
        if (all[at].isManaged) return null
        if (all[at].id !in unseen) {
            val ids = all.map { it.id }
            return if (up) placedAfter(ids, id, ids.getOrNull(at - 1)) else placedAfter(ids, id, ids[at])
        }
        if (up) at-- else at++
    }
    return null
}

/** One category as the channel list draws it: its conversations in the order they are shown. */
data class SidebarSection(val category: SidebarCategory, val channels: List<Channel>)

/** The category that stands for the server's own Channels where it is missing. */
private fun leftover(teamId: String) = SidebarCategory(id = "other:$teamId", teamId = teamId, type = CATEGORY_CHANNELS, displayName = "Channels")

/**
 * What the channel list of [teamId] draws, in order. Direct messages have a list of their own, so
 * their category isn't drawn; one put in Favorites or a category of the reader's is. An empty
 * category of their own is drawn too, or making one would seem to do nothing; an empty Favorites
 * or Channels is not. A channel no category lists (just joined, or the categories couldn't be
 * read) comes with the Channels, never missing. [titleOf] names a conversation, for A to Z.
 */
internal fun sidebarSections(
    all: List<SidebarCategory>, channels: Map<String, Channel>, teamId: String, titleOf: (Channel) -> String,
): List<SidebarSection> {
    val listed = all.flatMapTo(HashSet()) { it.channelIds }
    val left = channels.values.filter { it.teamId == teamId && !it.isDmOrGm && it.id !in listed }.sortedBy { titleOf(it).lowercase() }
    val shown = all.filter { it.type != CATEGORY_DIRECT }
    val withHome = if (left.isEmpty() || shown.any { it.type == CATEGORY_CHANNELS }) shown else shown + leftover(teamId)
    return withHome.mapNotNull { c ->
        val own = c.channelIds.mapNotNull { channels[it] } + if (c.type == CATEGORY_CHANNELS) left else emptyList()
        if (own.isEmpty() && !c.isCustom) return@mapNotNull null
        SidebarSection(c, when (CategorySorting.of(c.sorting)) {
            CategorySorting.Alphabetical -> own.sortedBy { titleOf(it).lowercase() }
            CategorySorting.Recent -> own.sortedByDescending { it.lastPostAt }
            CategorySorting.Manual -> own
        })
    }
}

/** The categories of [all] the channel list doesn't draw (see [sidebarSections]): what a step up or down goes past. */
internal fun unseenCategories(all: List<SidebarCategory>, sections: List<SidebarSection>): Set<String> {
    val drawn = sections.mapTo(HashSet()) { it.category.id }
    return all.mapNotNullTo(HashSet()) { c -> c.id.takeIf { it !in drawn } }
}

/** Whether [channel] is among the reader's favorites: a direct message in any team's, as it belongs to none. */
internal fun isFavorite(categories: Map<String, List<SidebarCategory>>, channel: Channel): Boolean {
    val sets = if (channel.teamId.isNotEmpty()) listOfNotNull(categories[channel.teamId]) else categories.values
    return sets.any { all -> all.any { it.type == CATEGORY_FAVORITES && channel.id in it.channelIds } }
}
