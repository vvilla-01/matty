package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.myTeamMember
import ceo.villa.matty.data.api.rolesByNames
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.home.isGuest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** The channel everybody on a team is in: nobody leaves it, and it is never closed, hidden or given another address. */
const val DEFAULT_CHANNEL = "town-square"

/**
 * What the reader may do to one channel, by the permissions the server gives their roles there.
 * It decides again on every change, so these only choose what is offered.
 */
data class ChannelRights(
    /** Its name, purpose and header. */
    val edit: Boolean = false,
    /** Its address, the last part of its link. */
    val address: Boolean = false,
    /** Adding people, and removing them (see [memberChoices] for whom). */
    val people: Boolean = false,
    /** Making somebody a channel admin. */
    val roles: Boolean = false,
    /** Making a public channel private, or a private one public. */
    val convert: Boolean = false,
    val archive: Boolean = false,
    /** Whether the server said so. Without its word everything is offered, and it has the last one. */
    val known: Boolean = true,
) {
    val any: Boolean get() = edit || address || people || roles || convert || archive
}

/**
 * The rights over [ch] of somebody with [permissions], from all their roles together (channel, team
 * and system), or null when the server didn't say. Only a public or private channel has any of it,
 * and an archived one none.
 */
internal fun channelRights(ch: Channel, permissions: Set<String>?): ChannelRights {
    if ((ch.type != "O" && ch.type != "P") || ch.deleteAt > 0) return ChannelRights(known = permissions != null)
    val kind = if (ch.isPrivate) "private" else "public"
    // A system admin may do all of it, whatever else their roles say.
    fun may(permission: String) = permissions == null || permission in permissions || "manage_system" in permissions
    val everybodys = ch.name == DEFAULT_CHANNEL
    val edit = may("manage_${kind}_channel_properties")
    return ChannelRights(
        edit = edit,
        address = edit && !everybodys,
        people = may("manage_${kind}_channel_members"),
        roles = may("manage_channel_roles"),
        convert = may(if (ch.isPrivate) "convert_private_channel_to_public" else "convert_public_channel_to_private") && (ch.isPrivate || !everybodys),
        archive = may("delete_${kind}_channel") && !everybodys,
        known = permissions != null,
    )
}

/**
 * Whether somebody with [permissions] may delete what other people wrote in [ch], a direct message
 * too. Nothing can be deleted in an archived channel, and where the server didn't say it isn't offered.
 */
internal fun deletesOthers(ch: Channel, permissions: Set<String>?): Boolean =
    ch.deleteAt == 0L && permissions != null && ("delete_others_posts" in permissions || "manage_system" in permissions)

/** What can be done about one person in a channel. */
data class MemberChoices(
    val remove: Boolean = false,
    /** Whether they can be made a channel admin, or an ordinary member again (which: [isAdmin]). */
    val changeRole: Boolean = false,
    val isAdmin: Boolean = false,
) {
    val any: Boolean get() = remove || changeRole
}

/**
 * What the reader ([myId]), with [rights], may do about [user], whose place in [ch] is [member].
 * Never about themselves: leaving is its own thing. A channel tied to groups keeps its people, and
 * everybody stays in the default one, except bots there and guests here, as Mattermost has it.
 */
internal fun memberChoices(ch: Channel, rights: ChannelRights, user: User, member: ChannelMember?, myId: String): MemberChoices {
    val admin = member?.schemeAdmin == true
    if (user.id == myId) return MemberChoices(isAdmin = admin)
    val guest = member?.schemeGuest == true || isGuest(user)
    return MemberChoices(
        remove = rights.people && (!ch.groupConstrained || user.isBot) && (ch.name != DEFAULT_CHANNEL || guest),
        changeRole = rights.roles && !guest && member?.schemeUser == true && member.schemeAdmin != null,
        isAdmin = admin,
    )
}

/** Whether the reader can leave [ch]: Mattermost keeps everybody but guests in the default channel, and has no way out of a group. */
internal fun canLeave(ch: Channel, guest: Boolean): Boolean = !ch.isDmOrGm && (ch.name != DEFAULT_CHANNEL || guest)

/** The counts on a channel's details, null for what the server didn't say. */
data class ChannelCounts(val members: Int? = null, val guests: Int? = null, val pinned: Int? = null)

internal fun channelCounts(stats: JsonObject): ChannelCounts {
    // Some answers say -1 for a count that wasn't made.
    fun count(key: String) = (stats[key] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0 }?.toInt()
    return ChannelCounts(count("member_count"), count("guest_count"), count("pinnedpost_count"))
}

/** "12 members, including 2 guests"; null when the server didn't say how many. */
internal fun membersLine(counts: ChannelCounts): String? {
    val members = counts.members ?: return null
    val guests = counts.guests ?: 0
    return (if (members == 1) "1 member" else "$members members") +
        when { guests <= 0 -> ""; guests == 1 -> ", including 1 guest"; else -> ", including $guests guests" }
}

/**
 * Learns what the reader may do in a channel ([ChannelRights]). Their roles in the channel and on
 * the system come with the session; those in a team, and what each role may do on this server, are
 * asked for once and kept for a while, until the server says that they changed.
 */
class ChannelRightsKeeper(private val repo: ChatRepository, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val asking = Mutex()
    private val permissions = HashMap<String, Set<String>>()
    private val teamRoles = HashMap<String, String>()
    private var askedAt = 0L

    private val _changes = MutableStateFlow(0)
    /** Goes up when roles changed on the server: whoever shows rights asks for them again. */
    val changes: StateFlow<Int> = _changes
    @Volatile private var stale = false

    /** The last answers of [mayDeleteOthers], by conversation. */
    private val deleters = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Whether the reader may delete other people's messages in [channelId] as last asked, for a menu to open with. */
    fun deletedOthers(channelId: String): Boolean = deleters[channelId] == true

    /** Whether the reader may delete other people's messages in [channelId], a conversation of theirs; false when the server doesn't say. */
    suspend fun mayDeleteOthers(channelId: String): Boolean {
        val may = repo.channels.value[channelId]?.let { ch -> deletesOthers(ch, runCatchingCancellable { permissionsIn(ch, fresh = false) }.getOrNull()) } ?: false
        deleters[channelId] = may
        return may
    }

    /** What the server last said the reader may do, by channel (see [last]). */
    private val said = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()

    /**
     * The reader's rights over [ch] by what the server last said of them, without asking: for what
     * depends on them to be drawn at once with what it was, and not a moment later. Null until it
     * said so once. It may be out of date (it outlives [forget]), so whoever draws by it asks as
     * well ([of]); what is allowed the server decides again on every change.
     */
    fun last(ch: Channel): ChannelRights? = if (ch.isDmOrGm) channelRights(ch, emptySet()) else said[ch.id]?.let { channelRights(ch, it) }

    /** Asks about [ch] ahead, for [last] to know it. On the session's scope: whoever stops waiting for the answer doesn't stop the question. */
    fun ask(ch: Channel): Job = repo.scope.launch { of(ch) }

    fun forget() {
        stale = true
        deleters.clear()
        _changes.update { it + 1 }
    }

    /**
     * The reader's rights over [ch]; with [fresh], as the server has them now. When it doesn't
     * answer, what it last said holds with [orLast]; a page about them says instead that it didn't.
     */
    suspend fun of(ch: Channel, fresh: Boolean = false, orLast: Boolean = !fresh): ChannelRights {
        // A direct or group message has nothing to ask about.
        if (ch.isDmOrGm) return channelRights(ch, emptySet())
        val permissions = runCatchingCancellable { permissionsIn(ch, fresh) }.getOrNull()
        if (permissions != null) said[ch.id] = permissions
        return channelRights(ch, permissions ?: if (orLast) said[ch.id] else null)
    }

    private suspend fun permissionsIn(ch: Channel, fresh: Boolean): Set<String>? = asking.withLock {
        val now = clock()
        if (fresh || stale || now - askedAt > KEPT_MS) {
            stale = false
            permissions.clear()
            teamRoles.clear()
            askedAt = now
        }
        val inChannel = repo.members.value[ch.id]?.takeIf { !fresh } ?: repo.client.myChannelMember(ch.id)
        // A direct message is in no team.
        val inTeam = if (ch.teamId.isEmpty()) "" else teamRoles.getOrPut(ch.teamId) { repo.client.myTeamMember(ch.teamId).roles }
        val names = roleNames(inChannel.roles, inTeam, repo.me.value?.roles.orEmpty())
        if (names.isEmpty()) return@withLock null
        val unknown = names.filter { it !in permissions }
        unknown.chunked(ROLES_AT_ONCE).forEach { some ->
            repo.client.rolesByNames(some).forEach { r -> permissions[r.name] = if (r.deleteAt > 0) emptySet() else r.permissions.toSet() }
        }
        // A role the server doesn't answer for gives nothing.
        unknown.forEach { permissions.putIfAbsent(it, emptySet()) }
        names.flatMapTo(HashSet()) { permissions[it].orEmpty() }
    }

    private companion object {
        const val KEPT_MS = 10 * 60_000L
        /** Mattermost answers for a hundred roles in one question. */
        const val ROLES_AT_ONCE = 100
    }
}

/** The names in some space-separated lists of roles, each once. */
internal fun roleNames(vararg lists: String): List<String> = lists.flatMap { it.split(' ') }.filter { it.isNotBlank() }.distinct()

/**
 * Does something the reader asked for on the session's scope, so it finishes even if the page
 * closes, and gives back why it couldn't be done, in words (null: done). For a dialog that stays
 * open to say it; when that was closed meanwhile, a failure is said as a notice.
 */
suspend fun ChatRepository.attempt(failure: String, block: suspend () -> Unit): String? {
    val work = scope.async {
        try {
            block()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failureText(failure, e)
        }
    }
    return try {
        work.await()
    } catch (e: CancellationException) {
        scope.launch { work.await()?.let(::emitNotice) }
        throw e
    }
}

// ---- a channel's own words --------------------------------------------------------------------

/** The four things about a channel that can be changed, by the server's name for each and how long it may be. */
enum class ChannelField(val key: String, val max: Int) {
    Name("display_name", 64), Purpose("purpose", 250), Header("header", 1024), Address("name", 64);

    fun of(ch: Channel): String = when (this) { Name -> ch.displayName; Purpose -> ch.purpose; Header -> ch.header; Address -> ch.name }

    /** What is sent for [typed]: a name and an address lose the spaces around them. */
    fun tidy(typed: String): String = if (this == Name || this == Address) typed.trim() else typed

    /** Characters as Mattermost counts them: an emoji is one, not two. */
    fun length(typed: String): Int = tidy(typed).let { it.codePointCount(0, it.length) }
}

private val AddressRule = Regex("[a-z0-9][a-z0-9_-]*")

/** What is wrong with [typed] for [field] of a channel, null when nothing is. [taken]: the addresses other channels of the team have, as far as Matty knows. */
internal fun channelFieldProblem(field: ChannelField, typed: String, taken: Set<String> = emptySet()): String? {
    val v = field.tidy(typed)
    return when {
        field.length(typed) > field.max -> "Use at most ${field.max} characters."
        field == ChannelField.Name && v.isEmpty() -> "Enter a name."
        field == ChannelField.Address && v.isEmpty() -> "Enter an address."
        field == ChannelField.Address && !AddressRule.matches(v) -> "Use small letters, digits, - and _, and start with a letter or digit."
        field == ChannelField.Address && (v == DEFAULT_CHANNEL || v in taken) -> "Another channel already has this address."
        else -> null
    }
}
