package ceo.villa.matty.data.repo

import ceo.villa.matty.AppContainer
import ceo.villa.matty.BuildConfig
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.Preference
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.UserThread
import ceo.villa.matty.data.net.NetErrors
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.closesTo
import ceo.villa.matty.service.OneOff
import ceo.villa.matty.ui.lock.AppLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** One conversation with something unread, on one of the saved servers. */
data class UnreadRow(
    val serverId: String,
    val channelId: String,
    /** The root of an unread thread, or "" for a conversation. */
    val threadRoot: String,
    val title: String,
    /** The team it is in; "" for a direct or group message. */
    val team: String,
    /** A direct or group message, which counts before other channels. */
    val direct: Boolean,
    val mentions: Int,
    /** When something was last posted there, by the server's clock. */
    val lastAt: Long,
) {
    val key: String get() = "$serverId/$channelId/$threadRoot"
}

/** What is needed of one server to list what is unread there. */
class UnreadFacts(
    val teams: List<Team>,
    val channels: Collection<Channel>,
    val members: Map<String, ChannelMember>,
    val threads: List<UserThread>,
    val collapsed: Boolean,
)

/**
 * What is unread on [serverId]: its conversations, muted ones only when they mention the person,
 * and with collapsed threads its unread threads too. [title] names a channel as the app shows it.
 * Each row once, whatever the server says: the list can't draw two of one key.
 */
internal fun unreadRows(serverId: String, facts: UnreadFacts, title: (Channel) -> String): List<UnreadRow> {
    val teamNames = facts.teams.associate { it.id to it.displayName.ifBlank { it.name } }
    val channels = facts.channels.associateBy { it.id }
    val rows = channels.values.mapNotNull { ch ->
        val m = facts.members[ch.id] ?: return@mapNotNull null
        if (ch.deleteAt != 0L) return@mapNotNull null
        val unread = if (facts.collapsed) ch.totalMsgCountRoot > m.msgCountRoot else ch.totalMsgCount > m.msgCount
        val mentions = (if (facts.collapsed) m.mentionCountRoot else m.mentionCount).coerceIn(0, 9_999).toInt()
        if (mentions == 0 && (!unread || m.isMuted)) return@mapNotNull null
        val last = if (facts.collapsed && ch.lastRootPostAt > 0) ch.lastRootPostAt else ch.lastPostAt
        UnreadRow(serverId, ch.id, "", title(ch), if (ch.isDmOrGm) "" else teamNames[ch.teamId].orEmpty(), ch.isDmOrGm, mentions, last)
    }
    if (!facts.collapsed) return rows.take(MOST_ROWS)
    return (rows + facts.threads.distinctBy { it.id }.filter { it.unreadReplies > 0 || it.unreadMentions > 0 }.mapNotNull { t ->
        val ch = channels[t.post.channelId] ?: return@mapNotNull null
        if (t.unreadMentions == 0 && facts.members[ch.id]?.isMuted == true) return@mapNotNull null
        UnreadRow(serverId, ch.id, t.id, "Thread in " + (if (ch.isDmOrGm) "" else "#") + title(ch), if (ch.isDmOrGm) "" else teamNames[ch.teamId].orEmpty(),
            ch.isDmOrGm, t.unreadMentions, t.lastReplyAt)
    }).distinctBy { it.key }.take(MOST_ROWS)
}

/** The most rows one server has in the list. It is another server's answer, and the list is every server's. */
private const val MOST_ROWS = 1_000

/** Mentions first, then direct and group messages, then the rest, the newest of each first. */
internal fun sortedUnread(rows: List<UnreadRow>): List<UnreadRow> = rows.sortedWith(
    compareBy<UnreadRow> { it.mentions == 0 }.thenBy { !it.direct }.thenByDescending { it.lastAt }.thenBy { it.title.lowercase() }.thenBy { it.key }
)

/** Whether threads are collapsed for somebody with [prefs] on a server with [config] (as [ChatRepository.collapsedThreads]). */
internal fun threadsCollapsed(config: Map<String, String>, prefs: List<Preference>): Boolean {
    val pref = prefs.firstOrNull { it.category == "display_settings" && it.name == "collapsed_reply_threads" }?.value
    return when (config["CollapsedThreads"]) {
        "always_on" -> true
        "default_on" -> pref != "off"
        "default_off" -> pref == "on"
        else -> false
    }
}

/** A person's name as a server with [config] shows it. */
internal fun nameShown(user: User?, config: Map<String, String>): String? {
    if (user == null || user.username.isEmpty()) return null
    return when (config["TeammateNameDisplay"]) {
        "username" -> user.username
        "full_name" -> user.fullName.ifBlank { user.username }
        else -> user.displayName
    }
}

/** What a saved server that is not on screen has unread, as last asked. */
sealed interface ServerUnread {
    /** Being asked for the first time. */
    data object Asking : ServerUnread
    data class Rows(val rows: List<UnreadRow>, val at: Long) : ServerUnread {
        val mentions: Int get() = rows.sumOf { it.mentions }
    }
    /** It could not be asked: why, for the person. */
    data class Failed(val why: String) : ServerUnread
    /** It asks for an unlock first: nothing is asked of it, and nothing of it is told. */
    data object Locked : ServerUnread
    /** It takes only a newer Matty. */
    data object NeedsUpdate : ServerUnread
}

/** Why [server] could not be asked, with its own reason when it gave one. */
internal fun unreadFailure(e: Throwable, server: String): String = when {
    e is ServerError -> e.serverMessage?.let { "Couldn't load what's unread on $server: $it" } ?: "Couldn't load what's unread on $server"
    NetErrors.isUntrustedCert(e) -> NetErrors.UNTRUSTED_CERT
    NetErrors.isUnreachable(e) -> "Couldn't reach $server"
    else -> "Couldn't load what's unread on $server"
}

/** Whether a saved server may be asked now, and may show what it answered; null when it may. */
internal fun closedNow(server: SavedServer, own: String = BuildConfig.VERSION_NAME, locked: (String) -> Boolean): ServerUnread? = when {
    server.policy.asksUnlock && locked(server.id) -> ServerUnread.Locked
    // Not one heard by a Matty that has been updated since.
    closesTo(server.appNeed, own) -> ServerUnread.NeedsUpdate
    else -> null
}

/**
 * What is unread on the saved servers other than the live one, asked with a client of its own for
 * each ([OneOff]) while the person looks at a list that shows it, and never in the background.
 * Only reading: it marks nothing read and makes nobody online. A server that asks for an unlock is
 * neither asked nor told about before it. Kept in memory only.
 */
class ServerUnreads(private val c: AppContainer) {
    private val _state = MutableStateFlow<Map<String, ServerUnread>>(emptyMap())
    private val asking = ConcurrentHashMap<String, Unit>()
    private val askedAt = ConcurrentHashMap<String, Long>()

    /** By saved server id; read through [shownFor], which holds a lock that came up since. */
    val state: StateFlow<Map<String, ServerUnread>> = _state

    /** What may be shown of [server] now; null before it was asked. */
    fun shownFor(server: SavedServer, state: Map<String, ServerUnread>): ServerUnread? =
        closedNow(server) { AppLock.book.isLocked(it, AppLock.now()) } ?: state[server.id]?.takeIf { it != ServerUnread.Locked && it != ServerUnread.NeedsUpdate }

    /** Asks every other saved server that was not asked within the last minute; [again]: whenever that was. */
    fun refresh(again: Boolean = false) {
        val saved = c.sessionStore.servers.value
        val live = c.sessions.current.value?.server?.id
        val others = saved.filter { it.id != live }
        // A server signed out of, or on screen now, leaves nothing here.
        val ids = others.mapTo(HashSet()) { it.id }
        _state.update { m -> m.filterKeys { it in ids } }
        askedAt.keys.retainAll(ids)
        others.forEach { ask(it, again) }
    }

    private fun ask(server: SavedServer, again: Boolean) {
        if (closedNow(server) { AppLock.book.isLocked(it, AppLock.now()) } != null) {
            _state.update { it - server.id }
            askedAt.remove(server.id)
            return
        }
        val now = AppLock.now()
        if (!again && now - (askedAt[server.id] ?: Long.MIN_VALUE / 2) < FRESH_MS) return
        if (asking.putIfAbsent(server.id, Unit) != null) return
        askedAt[server.id] = now
        _state.update { if (it[server.id] is ServerUnread.Rows) it else it + (server.id to ServerUnread.Asking) }
        c.appScope.launch {
            val found = try { read(server) } finally { asking.remove(server.id) }
            // Signed out of, or opened, meanwhile: it is not kept.
            val still = c.sessionStore.servers.value.any { it.id == server.id } && c.sessions.current.value?.server?.id != server.id
            _state.update { if (still && found != null) it + (server.id to found) else it - server.id }
        }
    }

    /** Null when the session turned out to be over: the server goes, and says so itself. */
    private suspend fun read(server: SavedServer): ServerUnread? = withContext(Dispatchers.IO) {
        val one = c.sessions.oneOff(server.id, OneOff.ACTION_SECONDS)
            ?: return@withContext ServerUnread.Failed("Couldn't open your sign-in for ${server.shownName}. Try again in a moment.")
        try {
            ServerUnread.Rows(read(one.client, server), System.currentTimeMillis())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (one.sessionOver(e)) { c.sessions.endedAway(server.id); null }
            else ServerUnread.Failed(unreadFailure(e, server.shownName))
        }
    }

    companion object {
        /** Asked again at most this often by itself. */
        const val FRESH_MS = 60_000L

        /** Everything unread on [server], through [client]. */
        internal suspend fun read(client: MattermostClient, server: SavedServer): List<UnreadRow> = coroutineScope {
            val config = async { client.clientConfig() }
            val prefs = async { client.preferences() }
            val teams = client.myTeams().filter { it.deleteAt == 0L }
            val collapsed = threadsCollapsed(config.await(), prefs.await())
            val perTeam = teams.map { t ->
                async {
                    val channels = async { client.myChannels(t.id) }
                    val members = async { client.myChannelMembers(t.id) }
                    val threads = async { if (collapsed) client.userThreads(server.userId, t.id, unreadOnly = true).threads else emptyList() }
                    Triple(channels.await(), members.await(), threads.await())
                }
            }.awaitAll()
            // Each team's answer holds the direct and group messages too: each counts once.
            val facts = UnreadFacts(
                teams, perTeam.flatMap { it.first }.distinctBy { it.id }, perTeam.flatMap { it.second }.associateBy { it.channelId },
                perTeam.flatMap { it.third }, collapsed,
            )
            val rows = unreadRows(server.id, facts) { it.id }.mapTo(HashSet()) { it.channelId }
            // Only the names that are shown are asked for.
            val people = facts.channels.filter { it.isDirect && it.id in rows }.mapNotNull { it.otherUserId(server.userId) }.distinct()
            val users = if (people.isEmpty()) emptyMap() else people.chunked(100).flatMap { client.usersByIds(it) }.associateBy { it.id }
            val shown = config.await()
            unreadRows(server.id, facts) { titleOf(it, server, users, shown) }
        }

        private fun titleOf(ch: Channel, server: SavedServer, users: Map<String, User>, config: Map<String, String>): String = when {
            ch.isDirect -> nameShown(users[ch.otherUserId(server.userId)], config) ?: ch.displayName.ifBlank { "Direct message" }
            ch.isGroup -> ch.displayName.split(",").map { it.trim() }.filter { it.isNotEmpty() && it != server.username }.joinToString(", ").ifBlank { ch.displayName }
            else -> ch.displayName.ifBlank { ch.name }
        }
    }
}
