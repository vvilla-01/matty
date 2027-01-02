package ceo.villa.matty.data.repo

import android.util.Log
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.OpenDialogRequest
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostList
import ceo.villa.matty.data.api.Preference
import ceo.villa.matty.data.api.Reaction
import ceo.villa.matty.data.api.SidebarCategory
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.UserThread
import ceo.villa.matty.data.api.WebappPlugin
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.api.archiveChannel
import ceo.villa.matty.data.api.joinByInvite
import ceo.villa.matty.data.api.patchChannel
import ceo.villa.matty.data.api.setChannelPrivate
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.data.api.str
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.AppNeed
import ceo.villa.matty.data.session.AppNeedKeeper
import ceo.villa.matty.data.session.PolicyKeeper
import ceo.villa.matty.data.session.ServerPolicy
import ceo.villa.matty.data.session.SystemWideKeeper
import ceo.villa.matty.data.session.TwoFactor
import ceo.villa.matty.service.OneOff
import ceo.villa.matty.ui.chat.JUMP_MAX
import ceo.villa.matty.ui.chat.JUMP_PAGE
import ceo.villa.matty.ui.chat.JUMP_WAIT_MS
import ceo.villa.matty.ui.chat.Mentions
import ceo.villa.matty.ui.chat.UP_TO_NOW
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

data class Timeline(
    /** Post ids, newest first. */
    val order: List<String> = emptyList(),
    val hasMoreOlder: Boolean = true,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    /** Member's last_viewed_at when the channel was opened, for the "new messages" divider. */
    val lastViewedAt: Long = 0,
    /** The message the person marked the channel unread from: the divider stands there, whoever wrote it. */
    val unreadFrom: String? = null,
)

/** One page of a search's messages; [last]: the server had none for it, so nothing follows. */
class SearchPage(val posts: List<Post>, val last: Boolean)

/** The followed threads with something unread in one team ([teamId]; null: asked for from direct messages). */
data class UnreadThreads(val teamId: String?, val threads: List<UserThread>)

/** How a message that isn't on the server yet stands: on its way, waiting for the connection ([Waiting] goes by itself), or not sent. */
enum class SendState { Sending, Failed, Waiting }

/**
 * What [ChatRepository.loadUntil] came to: the message is in the timeline ([Found]); it is further
 * back than a jump pages ([TooFar]); it is not in the channel's list ([NotThere]); the channel, its
 * newest messages or a page did not come ([Failed]). [ChatRepository.loadThreadUntil] comes to the
 * same for a reply in its thread.
 */
enum class PagedTo { Found, TooFar, NotThere, Failed }

/**
 * Whether an older page asked for did not come: the timeline is just as it was [before] and not
 * loading, with more said to be there ([after]). A page that came, or a fresh start meanwhile,
 * changes it.
 */
internal fun pageMissing(before: Timeline, after: Timeline): Boolean =
    after.order == before.order && !after.loading && after.hasMoreOlder

data class ChannelUnread(val unread: Boolean, val mentions: Long, val muted: Boolean)

/**
 * The live model of one signed-in server. Everything the UI shows is a StateFlow here, kept
 * current by REST fetches plus the WebSocket stream.
 */
class ChatRepository(
    val server: SavedServer,
    val client: MattermostClient,
    val socket: MattermostSocket,
    val settings: AppSettings,
    val scope: CoroutineScope,
    /** Recent messages kept on the device (see [ChatCache]); null when that's switched off. */
    private val chatCache: ChatCache? = null,
    /** The name colours handed out on this server, kept on the device (see [handOutNameColors]). */
    private val nameColorStore: NameColorStore? = null,
    /** Keeps what the server now requires (see [policy]) with its saved session. */
    rememberPolicy: (ServerPolicy) -> Unit = {},
    /** Keeps what newer Matty the server now requires (see [appNeed]) with its saved session. */
    rememberAppNeed: (AppNeed?) -> Unit = {},
    /** Keeps which system-wide notification was dismissed (see [systemWide]) with its saved session. */
    rememberDismissed: (String?) -> Unit = {},
    /**
     * Whether this server would be locked if it asked for the unlock (ui.lock.Unlocks): read when
     * it does ask, as the lock may come up after the moment it matters (see [readingChannel]).
     */
    private val unlockDue: () -> Boolean = { false },
    /** People kept on the device beside the messages (see [KeptFiles]); null when there is nowhere to keep them. */
    private val kept: KeptFiles? = null,
    /**
     * Fetches pictures into the image cache ahead (see [loadAhead]). Called on this session's
     * scope, so a sign-out cancels it before anything is wiped.
     */
    private val preloadPictures: suspend (urls: List<String>, budget: PictureBudget, wanted: () -> Boolean) -> Unit = { _, _, _ -> },
    /** Whether a video has nothing to measure: its shape is known, or its header couldn't be read before (see [aheadVideos]). */
    private val videoShapeKnown: (fileId: String) -> Boolean = { false },
    /**
     * Measures videos ahead, without a frame (see [loadAhead]), from the same budget as the
     * pictures. Called on this session's scope, so a sign-out cancels it.
     */
    private val measureVideos: suspend (videos: List<ceo.villa.matty.data.net.VideoStill>, budget: PictureBudget, wanted: () -> Boolean) -> Unit = { _, _, _ -> },
    /** Milliseconds, only ever compared with itself. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Waits this many milliseconds between tries of the start ([startUntilReady]), and of what a fresh connection reads again ([resync]). */
    private val startWait: suspend (Long) -> Unit = { delay(it) },
    /** Milliseconds for the start's tries ([startUntilReady]), sleep included; only ever compared with itself. */
    private val startClock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** This server's messages that aren't sent yet (see [Outbox]); it outlives this session. */
    private val unsentStore: OutboxStore = OutboxStore(null, server.id),
) {
    val me = MutableStateFlow<User?>(null)
    val config = MutableStateFlow<Map<String, String>>(emptyMap())

    private val policyKeeper = PolicyKeeper(server.policy, rememberPolicy)

    /**
     * What this server requires of the app (no screen capture, an unlock): from the last session
     * until its config has been read again, then from the server itself. Decided before [ready].
     */
    val policy: StateFlow<ServerPolicy> = policyKeeper.policy

    /**
     * A newer Matty that this server requires, heard from its Matty Plugin and kept with the saved
     * session; the module that hears it tells [appNeeds]. While [appNeed] is not null the server is
     * closed behind the update page (ui.lock.UpdateGate).
     */
    val appNeeds = AppNeedKeeper(server.appNeed, ceo.villa.matty.BuildConfig.VERSION_NAME, rememberAppNeed)
    val appNeed: StateFlow<AppNeed?> = appNeeds.need

    /** The admin's system-wide notification, which every page of this server makes room for. Known before [ready]. */
    val systemWide = SystemWideKeeper(server.dismissedNotification, rememberDismissed)
    val teams = MutableStateFlow<List<Team>>(emptyList())
    /** null means the Home (direct messages) space is selected. */
    val currentTeamId = MutableStateFlow<String?>(null)
    val channels = MutableStateFlow<Map<String, Channel>>(emptyMap())
    val members = MutableStateFlow<Map<String, ChannelMember>>(emptyMap())
    val categories = MutableStateFlow<Map<String, List<SidebarCategory>>>(emptyMap())
    /** Reads the sidebar's categories into [categories], and changes them. */
    val sidebar = SidebarEdits(this)
    /** What the reader may do in a channel. */
    val channelRights = ChannelRightsKeeper(this)
    val users = MutableStateFlow<Map<String, User>>(emptyMap())
    val statuses = MutableStateFlow<Map<String, String>>(emptyMap())
    val posts = MutableStateFlow<Map<String, Post>>(emptyMap())
    val timelines = MutableStateFlow<Map<String, Timeline>>(emptyMap())
    val threadOrders = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val sendStates = MutableStateFlow<Map<String, SendState>>(emptyMap())
    /** "channelId|parentId" -> (userId -> expiry ms). */
    val typing = MutableStateFlow<Map<String, Map<String, Long>>>(emptyMap())
    val customEmojis = MutableStateFlow<Map<String, CustomEmoji>>(emptyMap())
    val preferences = MutableStateFlow<List<Preference>>(emptyList())
    val webappPlugins = MutableStateFlow<List<WebappPlugin>>(emptyList())
    val threads = MutableStateFlow<List<UserThread>>(emptyList())
    /** Only the unread ones, once they were asked for ([refreshUnreadThreads]). */
    val unreadThreads = MutableStateFlow<UnreadThreads?>(null)
    val ready = MutableStateFlow(false)
    val fatalError = MutableStateFlow<String?>(null)
    /** Whether that is because the server isn't reached, and not for what it answered. */
    val unreached = MutableStateFlow(false)

    /** The channel the user is looking at right now (null when backgrounded or on a list). */
    val activeChannelId = MutableStateFlow<String?>(null)
    /** Whether Matty is in front. Going to the background stops the round of loading ahead under way ([loadAhead]). */
    @Volatile var appInForeground: Boolean = true
        set(value) {
            field = value
            if (!value) aheadJob?.cancel()
        }
    /**
     * Whether Matty's screen is shown: false from the moment its activity stops, which is before
     * Android counts the process as in the background (about 0.7 s later). Stopping stops the
     * round of loading ahead under way; nothing else follows it.
     */
    @Volatile var screenShown: Boolean = true
        set(value) {
            field = value
            if (!value) aheadJob?.cancel()
        }

    /** Whether loading ahead may ask for anything now: Matty in front with its screen shown. */
    val aheadInFront: Boolean get() = appInForeground && screenShown

    /**
     * The channel whose new messages count as read as they come: the open one, with the app in
     * front and no lock over it. The chat behind a lock keeps [activeChannelId] so that it opens
     * where it was after the unlock; asked of the book directly, because coming back to the front
     * reaches here before the lock has been drawn.
     */
    val readingChannel: String?
        get() = activeChannelId.value?.takeIf { inSight }

    private val inSight: Boolean get() = appInForeground && !(policy.value.asksUnlock && unlockDue())

    /** The thread whose page is the one on top ([threadOnTop]). */
    private var openThread: String? = null

    /** The thread whose new replies count as read as they come, as the messages of [readingChannel] do. */
    val readingThread: String? get() = openThread?.takeIf { inSight }

    /** The page of the thread [rootId] is the one on top, with nothing over it ([there]), or no longer. */
    fun threadOnTop(rootId: String, there: Boolean) {
        if (there) openThread = rootId else if (openThread == rootId) openThread = null
        // What came while pictures lay over it.
        if (there) seeThread()
    }

    /**
     * The thread in front is looked at again: what there is of it counts as read. Where replies may be missing
     * ([threadsBehind]) they are asked for first, and while the connection is away nothing counts: what was written
     * since isn't known here, and may have been read on another device.
     */
    fun seeThread() {
        val rootId = readingThread ?: return
        if (rootId in threadsBehind) bringThread(rootId)
        else if (socket.state.value == ceo.villa.matty.data.api.SocketState.Connected) markThreadRead(rootId)
    }

    private val _dialogs = MutableSharedFlow<OpenDialogRequest>(extraBufferCapacity = 4)
    val dialogs: SharedFlow<OpenDialogRequest> = _dialogs

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices

    /** A slash command's goto_location. Kept apart from notices so no text can turn into a link. */
    private val _gotoLocations = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val gotoLocations: SharedFlow<String> = _gotoLocations

    /**
     * The id of each plugin Mattermost says is running again (switched on, or installed again over
     * itself), for the module that speaks for it: the same version put back is not a change of the
     * plugin list, but what the plugin answers may be.
     */
    private val _pluginsEnabled = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val pluginsEnabled: SharedFlow<String> = _pluginsEnabled

    /** Every socket event, for plugins and the notifier. */
    val events: SharedFlow<WsEvent> get() = socket.events

    /** Posted events that should alert the user (mentions, DMs) while not looking at them. They wait for the notifier, which shows one at a time. */
    private val _alerts = MutableSharedFlow<Pair<Post, WsEvent>>(extraBufferCapacity = 256)
    val alerts: SharedFlow<Pair<Post, WsEvent>> = _alerts

    val myId: String get() = me.value?.id ?: server.userId

    // ---- derived helpers -------------------------------------------------------------------

    val collapsedThreads: Boolean
        get() {
            val pref = preferences.value.firstOrNull { it.category == "display_settings" && it.name == "collapsed_reply_threads" }?.value
            return when (config.value["CollapsedThreads"]) {
                "always_on" -> true
                "default_on" -> pref != "off"
                "default_off" -> pref == "on"
                else -> false
            }
        }

    val gifEnabled: Boolean get() = config.value["EnableGifPicker"] == "true"
    val giphyKey: String get() = settings.value.giphyKeyOverride.ifBlank { config.value["GiphySdkKey"].orEmpty() }
    val imageProxyEnabled: Boolean get() = config.value["HasImageProxy"] == "true"
    /** Whether the server lets a webhook or a bot post under another name, and with another picture (both off by default). */
    val postUsernameOverride: Boolean get() = config.value["EnablePostUsernameOverride"] == "true"
    val postIconOverride: Boolean get() = config.value["EnablePostIconOverride"] == "true"
    val siteName: String get() = config.value["SiteName"]?.ifBlank { null } ?: server.name

    fun nameOf(user: User?): String {
        if (user == null || user.username.isEmpty()) return "…"
        return when (config.value["TeammateNameDisplay"]) {
            "username" -> user.username
            "full_name" -> user.fullName.ifBlank { user.username }
            else -> user.displayName
        }
    }

    fun nameOf(userId: String): String = users.value[userId]?.let { nameOf(it) } ?: "…"

    /**
     * Each known username, in lower case, to the name drawn for a mention of them. Worked out once
     * when people or the name setting change, so a message only looks up its own mentions.
     */
    val mentionLabels: StateFlow<Map<String, String>> = combine(users, config) { all, _ ->
        all.values.filter { it.username.isNotEmpty() }.associate { it.username.lowercase() to nameOf(it) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    fun channelTitle(ch: Channel): String = when {
        ch.isDirect -> {
            val other = ch.otherUserId(myId)
            users.value[other]?.let { nameOf(it) } ?: ch.displayName.ifBlank { "Direct message" }
        }
        // Group names list every member; like Discord, leave yourself out.
        ch.isGroup -> me.value?.username?.let { mine ->
            ch.displayName.split(",").map { it.trim() }.filter { it.isNotEmpty() && it != mine }.joinToString(", ")
        }?.ifBlank { null } ?: ch.displayName
        else -> ch.displayName.ifBlank { ch.name }
    }

    fun unreadOf(ch: Channel, m: ChannelMember? = members.value[ch.id], collapsed: Boolean = collapsedThreads): ChannelUnread {
        if (m == null) return ChannelUnread(false, 0, false)
        val total = if (collapsed) ch.totalMsgCountRoot else ch.totalMsgCount
        val read = if (collapsed) m.msgCountRoot else m.msgCount
        val mentions = if (collapsed) m.mentionCountRoot else m.mentionCount
        return ChannelUnread(total > read, mentions, m.isMuted)
    }

    /**
     * What each team's channels among [all] add up to, for its badge: unread when one of them is that isn't
     * muted, and every mention. Direct and group messages belong to no team.
     */
    fun teamUnreads(all: Collection<Channel>, held: Map<String, ChannelMember>, collapsed: Boolean = collapsedThreads): Map<String, ChannelUnread> {
        val teams = HashMap<String, ChannelUnread>()
        for (ch in all) if (ch.teamId.isNotEmpty()) {
            val u = unreadOf(ch, held[ch.id], collapsed)
            val sum = teams[ch.teamId]
            teams[ch.teamId] = ChannelUnread(sum?.unread == true || (u.unread && !u.muted), (sum?.mentions ?: 0) + u.mentions, muted = false)
        }
        return teams
    }

    fun isFlagged(postId: String) = preferences.value.any { it.category == "flagged_post" && it.name == postId && it.value == "true" }

    fun avatarUrl(userId: String): String = client.avatarUrl(userId, users.value[userId]?.lastPictureUpdate ?: 0)

    // ---- startup ---------------------------------------------------------------------------

    private var started = false

    fun start() {
        if (started) return
        started = true
        peopleSince = System.currentTimeMillis()
        scope.launch { socketLoop() }
        scope.launch { socket.reconnected.collect { resync() } }
        scope.launch { typingSweeper() }
        scope.launch { whoIsAround() }
        scope.launch { keepNameColors() }
        scope.launch { keepPeople() }
        scope.launch { startUntilReady() }
        outbox.start(::bringBackUnsent)
        scope.launch { socket.state.collect { if (it == ceo.villa.matty.data.api.SocketState.Connected) { outbox.wake(); seeThread() } } }
        // Closed behind the update page nothing is sent; what waited goes once it opens again.
        scope.launch { appNeed.collect { if (it == null) outbox.wake() } }
        socket.connect()
    }

    fun stop() {
        socket.disconnect()
        scope.cancel()
    }

    /** The socket's hello asks for the start again ([tryStartAgain]); hellos during a try give one more try after it. */
    private val startAgain = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** Matty came to the front ([tryStartAgain]): read only between tries, so it never adds a try to one under way. */
    private val startFront = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** Failed starts in a row that count toward the next wait ([startWaitMs]); only [startUntilReady] changes it. */
    private var startFailures = 0

    /**
     * The start's reads ([bootstrap]) until they succeed. After a failure [startTriedAgain] allows,
     * they are tried again at once on the socket's hello, and while Matty is in front after
     * [startWaitMs]; in the background only on a hello or on coming to the front. Coming to the
     * front waits out the first wait ([startWaitMs] of 1) since the last try ended: once it has
     * passed, a try at once and the waits from the first again; before, the next try when it
     * passes and the waits after it from the second. Coming to the front during a try adds no
     * try; its failure waits the first wait. Never two tries at once. Any other failure ends the
     * tries, and so does the end of this session's scope. Between tries the page keeps the
     * failure's words.
     */
    internal suspend fun startUntilReady() {
        val firstWait = startWaitMs(1)
        while (true) {
            val failure = bootstrap() ?: return
            val endedAt = startClock()
            if (!startTriedAgain(failure)) return
            startFailures++
            coroutineScope {
                var timer: kotlinx.coroutines.Deferred<Unit>? = null
                // The next try after [ms], while Matty is in front; in the background no wait runs.
                fun waitFor(ms: Long) {
                    timer?.cancel()
                    timer = if (appInForeground) async { startWait(ms) } else null
                }
                // Matty came to the front: true when the next try is due at once.
                fun cameToFront(): Boolean {
                    val since = startClock() - endedAt
                    if (since >= firstWait) {
                        startFailures = 0
                        return true
                    }
                    startFailures = 1
                    waitFor(firstWait - since)
                    return false
                }
                // Coming to the front during the try is seen here, before any wait starts.
                var again = if (startFront.tryReceive().isSuccess) cameToFront() else {
                    waitFor(startWaitMs(startFailures))
                    false
                }
                while (!again) {
                    select<Unit> {
                        startFront.onReceive { again = cameToFront() }
                        startAgain.onReceive { again = true }
                        timer?.onAwait?.invoke { if (appInForeground) again = true else timer = null }
                    }
                }
                timer?.cancel()
            }
        }
    }

    /**
     * The server answered (the socket's hello), or Matty came to the [front]: a start that failed
     * is tried again as [startUntilReady] says.
     */
    fun tryStartAgain(front: Boolean = false) {
        (if (front) startFront else startAgain).trySend(Unit)
        // What waits longer by now begins with the shortest wait again.
        synchronized(missing) { missingRead?.cancel(); missingRead = null }
        readMissing()
    }

    /** Teams that could not be read at the start, which opened with the others. */
    private val missing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var missingRead: Job? = null

    /** Reads what is [missing] until it is there, while Matty is in front, with the start's waits ([startWaitMs]). */
    private fun readMissing() = synchronized(missing) {
        if (missing.isEmpty() || missingRead?.isActive == true) return@synchronized
        missingRead = launchSafe {
            var tries = 0
            while (missing.isNotEmpty() && appInForeground) {
                startWait(startWaitMs(++tries))
                if (!appInForeground) break
                for (id in missing.toList()) {
                    val failure = if (teams.value.none { it.id == id }) null else runCatchingCancellable { loadTeam(id) }.exceptionOrNull()
                    if (failure == null || !startTriedAgain(failure)) missing -= id
                }
            }
        }
    }

    /** The start's reads, once: null when they succeeded, else the failure, whose words [fatalError] shows. */
    private suspend fun bootstrap(): Throwable? {
        try {
            val jobs = listOf(
                scope.async { me.value = client.me().also { u -> users.update { it + (u.id to u) } } },
                scope.async { config.value = readConfig() },
                scope.async { teams.value = client.myTeams().filter { it.deleteAt == 0L }.sortedBy { it.displayName.lowercase() } },
                scope.async { preferences.value = client.preferences() },
                // Not part of what "ready" waits for or fails on: it looks after itself.
                scope.async { refreshPlugins() },
            )
            // The team that was open last is asked for beside them: what it shows is there one round of requests sooner.
            val early = server.lastTeamId.ifEmpty { null }?.let { id -> id to scope.async { runCatchingCancellable { loadTeam(id) }.isSuccess } }
            // A start that failed leaves nothing of it under way: the next try would wait for it, and reads that team itself.
            try { jobs.awaitAll() } catch (t: Throwable) { early?.second?.cancel(); throw t }
            // Of one the reader is no longer in, nothing stays, and the start doesn't wait for its answer.
            if (early != null && teams.value.none { it.id == early.first }) {
                early.second.cancelAndJoin()
                keepChannelsOf(teams.value)
            }
            // No team where the direct messages were open last.
            val start = if (server.onDirectMessages) null else server.lastTeamId.takeIf { id -> id.isNotEmpty() && teams.value.any { it.id == id } }
                ?: teams.value.firstOrNull()?.id
            // Load every team's channels so DMs and unread badges are complete everywhere.
            val failed = teams.value.map { t ->
                scope.async {
                    // One that is read already isn't read twice, but again when that failed.
                    if (early?.first == t.id && early.second.await()) null else runCatchingCancellable { loadTeam(t.id) }.exceptionOrNull()?.let { t.id to it }
                }
            }.awaitAll().filterNotNull()
            // One the server has no answer for leaves the others: Matty opens, and it is read again. No answer at all is a failed start.
            failed.firstOrNull { it.second !is ceo.villa.matty.data.api.ApiException || failed.size == teams.value.size }?.let { throw it.second }
            currentTeamId.value = start
            ready.value = true
            fatalError.value = null
            missing += failed.map { it.first }
            readMissing()
            launchSafe { loadCustomEmojis() }
            launchSafe { refreshStatuses(users.value.keys) }
            loadAhead()
            return null
        } catch (t: Throwable) {
            // This session's scope ended (a sign-out, a switch, Try again): nothing is set. Anything
            // else is a failure, a request that timed out included.
            currentCoroutineContext().ensureActive()
            // Off a phone (the unit tests) Log is a stub that throws: a log line never ends the tries.
            runCatching { Log.e("Matty", "bootstrap failed", t) }
            // Mattermost's own 401 here is handled by the session manager (sign in again). Any other
            // refusal is said as it is: neither is shown as an outage.
            unreached.value = !TwoFactor.isRequired(t) && t !is ceo.villa.matty.data.api.ApiException && !ceo.villa.matty.data.net.NetErrors.isUntrustedCert(t)
            // This server was reached over TLS at sign-in, so "no HTTPS here" never applies:
            // only a rejected certificate is worth calling out.
            fatalError.value = when {
                // The server wants two-factor authentication on this account first: only the web app sets it up.
                TwoFactor.isRequired(t) -> TwoFactor.SET_UP_ON_WEB
                t is ceo.villa.matty.data.api.ApiException -> t.message ?: "The server refused the request"
                ceo.villa.matty.data.net.NetErrors.isUntrustedCert(t) -> ceo.villa.matty.data.net.NetErrors.UNTRUSTED_CERT
                else -> "Couldn't reach $siteName. Check your connection."
            }
            return t
        }
    }

    /**
     * The server's client config, read from its own origin with this session's token. What it
     * requires of the app, and its system-wide notification, are taken from the answer; a read that
     * fails throws and changes nothing.
     */
    private suspend fun readConfig(): Map<String, String> {
        val ticket = policyKeeper.asking()
        val shown = systemWide.asking()
        return client.clientConfig().also { policyKeeper.answered(ticket, it); systemWide.answered(shown, it) }
    }

    /**
     * The config read once more on a fresh connection, where the first request may still fail as
     * [resync] says: left at that, a system-wide notification that is over would stay until the next one.
     */
    private suspend fun rereadConfig() {
        for (wait in listOf(2_000L, 10_000L)) {
            val failure = runCatchingCancellable { readConfig() }.exceptionOrNull() ?: return
            if (!startTriedAgain(failure)) return
            startWait(wait)
        }
        readConfig()
    }

    /** What was told of a channel by an event, as the number of the last one: [loadTeam] sees what came while its answer was on its way. */
    private val told = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val tellings = java.util.concurrent.atomic.AtomicLong()

    /** An event changes [channelId]: noted before the change is made, so that an answer put in just after it can't undo it. */
    private fun toldOf(channelId: String) { told[channelId] = tellings.incrementAndGet() }

    /** One read of a team goes on at a time: of two, the older answer could be the last to come. */
    private val teamReads = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /** Teams read once more because of what came during the last read: that one is not the reason for another. */
    private val secondReads: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    suspend fun loadTeam(teamId: String) {
        val unsure = teamReads.computeIfAbsent(teamId) { Mutex() }.withLock {
            val second = secondReads.remove(teamId)
            readTeam(teamId) && !second && secondReads.add(teamId)
        }
        if (unsure) readAgain(teamId)
    }

    /**
     * Reads a team's channels, and how far the reader is in each. True when something was told of one
     * meanwhile of which the answer has it otherwise than the phone had: which of the two is right,
     * only another read can say.
     */
    private suspend fun readTeam(teamId: String): Boolean {
        val asked = tellings.get()
        val chans = scope.async {
            // Somebody with no channel to list, not even a direct message, is told so with an error.
            try { client.myChannels(teamId) } catch (e: ceo.villa.matty.data.api.ApiException) { if (e.errorId == NO_CHANNELS) emptyList() else throw e }
        }
        val mems = scope.async { client.myChannelMembers(teamId) }
        val cats = scope.async { runCatchingCancellable { sidebar.read(teamId) }.getOrNull() }
        val list = chans.await().filter { it.deleteAt == 0L }
        val fresh = list.associateBy { c -> c.id }
        // This team's channels as the server has them now: ones left, removed from or archived go
        // (and their unread counts with them). DMs and groups have no team and are left alone.
        var dropped: Set<String> = emptySet()
        var behind = false
        channels.update { m ->
            behind = false
            dropped = m.values.filter { it.teamId == teamId && it.id !in fresh }.mapTo(HashSet()) { it.id }
            // The answer is what counts, but for a channel something happened in since it was asked for.
            m - dropped + fresh.mapValues { (id, c) ->
                val known = m[id]?.takeIf { (told[id] ?: 0) > asked } ?: return@mapValues c
                if (c.totalMsgCount > known.totalMsgCount) behind = true
                c.newerOf(known)
            }
        }
        dropped.forEach(::notToldOf)
        // The open one is the reader's again: what was written there meanwhile isn't told.
        activeChannelId.value?.takeIf { it in fresh && takenOut.remove(it) }?.let { launchSafe { catchUp(it, quiet = true) } }
        val mine = mems.await()
        var apart = false
        members.update { held ->
            apart = false
            held - dropped + mine.associate { m ->
                val known = held[m.channelId]?.takeIf { (told[m.channelId] ?: 0) > asked }
                if (known != null && (known.msgCount != m.msgCount || known.mentionCount != m.mentionCount)) apart = true
                m.channelId to (known?.let(m::newerOf) ?: m)
            }
        }
        missing -= teamId
        sidebar.show(teamId, cats.await())
        // DM partners and GM members need user records for names and avatars.
        val dmUsers = list.filter { it.isDirect }.mapNotNull { it.otherUserId(myId) }
        ensureUsers(dmUsers)
        return behind || apart
    }

    /** A team left: its channels go too. What is kept is that of [mine], whose ids are the answer. */
    private fun keepChannelsOf(mine: List<Team>): Set<String> {
        val ids = mine.mapTo(HashSet()) { it.id }
        val gone = channels.value.values.filter { it.teamId.isNotEmpty() && it.teamId !in ids }.mapTo(HashSet()) { it.id }
        if (gone.isNotEmpty()) { channels.update { it - gone }; members.update { it - gone }; gone.forEach(::notToldOf) }
        sidebar.keepOnly(ids)
        return ids
    }

    /** The reader's teams as the server has them now, and everything in each: one that can't be read leaves the others, and is thrown at the end. */
    suspend fun loadTeams() {
        teams.value = client.myTeams().filter { it.deleteAt == 0L }.sortedBy { it.displayName.lowercase() }
        val ids = keepChannelsOf(teams.value)
        // Was it the open one, the first of the others takes its place, as at the start; with none left, the direct messages do.
        currentTeamId.update { open -> if (open == null || open in ids) open else teams.value.firstOrNull()?.id }
        val failed = teams.value.mapNotNull { runCatchingCancellable { loadTeam(it.id) }.exceptionOrNull() }
        failed.firstOrNull()?.let { throw it }
    }

    private suspend fun loadCustomEmojis() {
        if (config.value["EnableCustomEmoji"] != "true") return
        val before = customEmojis.value
        val all = ArrayList<CustomEmoji>()
        var page = 0
        while (page < 20) {
            val batch = client.customEmojis(page)
            all += batch
            if (batch.size < 200) break
            page++
        }
        // One added while the answer was on its way may not be in it.
        customEmojis.update { now -> all.associateBy { it.name } + (now - before.keys) }
    }

    internal suspend fun resync() {
        // Where each conversation stood before any post arrived on the new connection: catching
        // up from a newer post would skip whatever was missed while disconnected.
        val stood = timelines.value.keys.associateWith { newestPostAt(it) }
        loseTouch(stood)
        // The threads held here lack the replies written meanwhile: the open one is read again at once, any other once it is on top.
        threadsBehind += threadOrders.value.keys + listOfNotNull(openThread)
        openThread?.let(::bringThread)
        // What was missed in the open conversation waits for nothing else here. (One that was empty has no time to
        // ask from: its newest page is loaded below.)
        val open = activeChannelId.value?.takeIf { timelines.value[it]?.loaded == true && (watermarks[it] ?: stood[it]) != null }
        val soon = open?.let { scope.async { refreshChannel(it, stood[it]) } }
        // A plugin may have been updated or switched off while the connection was away.
        refreshPlugins()
        // So may the config (and what it requires of the app): its config_changed is not replayed.
        launchSafe { rereadConfig() }
        // Nor is who came and went, the reader's own status with it, which decides over alerts.
        launchSafe { untilRead { refreshStatuses(users.value.keys + myId) } }
        // Nor what people changed of themselves, nor a new emoji of the server's.
        launchSafe { untilRead { rereadPeople() } }
        launchSafe { untilRead { runCatchingCancellable { loadCustomEmojis() }.isSuccess } }
        // What was saved, hidden or set elsewhere meanwhile: its events are not replayed either.
        val prefs = scope.async { runCatchingCancellable { rereadPreferences() } }
        // The first requests on a network that has only just come back may still fail. Left at that, a
        // channel archived or left meanwhile would stay in the list with its message box.
        for (wait in listOf(0L, 2_000L, 10_000L)) {
            startWait(wait)
            // The teams too: one the reader was taken out of meanwhile answers nothing, and would end this here.
            val failure = runCatchingCancellable { loadTeams() }.exceptionOrNull() ?: break
            if (!startTriedAgain(failure)) break
        }
        runCatchingCancellable {
            prefs.await()
            activeChannelId.value?.let { id ->
                val there = id == open && soon?.await() == true && timelines.value[id]?.loaded == true || refreshChannel(id, stood[id])
                // Asked for as long as it stays open: what comes next would land on top of a stretch that isn't there.
                if (!there && id in channels.value) {
                    stood[id]?.let { watermarks.putIfAbsent(id, it) }
                    behind += id
                    retryCatchUp(id)
                }
            }
            timelines.value.keys.filter { it != activeChannelId.value }.forEach { id ->
                dropTimeline(id) // stale; reload lazily on next open
            }
        }
        loadAhead()
    }

    /** Three tries for a [read] of what a fresh connection reads again: the first may still fail, as [resync] says. */
    private suspend fun untilRead(read: suspend () -> Boolean) {
        for (wait in listOf(0L, 2_000L, 10_000L)) {
            startWait(wait)
            if (read()) return
        }
    }

    /** Since when what people changed of themselves may not have been told, by the phone's clock: the start, then the last [rereadPeople] that came. */
    private var peopleSince = 0L

    /** The people the app knows who changed since [peopleSince], and the reader: names, pictures, custom statuses. False when the server didn't answer. */
    private suspend fun rereadPeople(): Boolean {
        val asked = System.currentTimeMillis()
        // By the server's clock, which is only known to the second: with a minute to spare.
        val since = (peopleSince + client.clockOffsetMs - 60_000).coerceAtLeast(0)
        // One told while the answer was on its way is newer than it.
        fun came(list: List<User>) = users.update { m ->
            m + list.filter { u -> u.username.isNotEmpty() && u.updateAt >= (m[u.id]?.updateAt ?: 0) }.associateBy { it.id }
        }
        for (ids in (users.value.keys - myId).chunked(100)) {
            came(runCatchingCancellable { client.usersByIds(ids, since) }.getOrNull() ?: return false)
        }
        val mine = runCatchingCancellable { client.me() }.getOrNull() ?: return false
        if (mine.updateAt >= (me.value?.updateAt ?: 0)) me.value = mine
        came(listOf(mine))
        peopleSince = asked
        return true
    }

    /** The reader's preferences as the server has them now. */
    private suspend fun rereadPreferences() {
        repeat(3) {
            val before = preferences.value
            val now = client.preferences()
            // One changed here, or told by the server, while the answer was on its way is newer than it: asked again.
            if (preferences.value === before) return threadModeMayChange { preferences.value = now }
        }
    }

    fun selectTeam(teamId: String?) {
        currentTeamId.value = teamId
        if (teamId != null && categories.value[teamId] == null) launchSafe { loadTeam(teamId) }
    }

    private var pluginReads = 0

    /**
     * Reads which plugins the server runs: at start, on a fresh connection, and when the server
     * says one was switched on or off (an update is both).
     *
     * A read that fails says nothing about the plugins, so the list stays as it was and the read
     * is tried again a few times: a hiccup must not switch every native module off (and stop a
     * stream that is playing). Only the latest read asked for counts: two events a moment apart
     * mustn't leave the older answer standing.
     */
    fun refreshPlugins() {
        val mine = ++pluginReads
        scope.launch {
            for (wait in listOf(0L, 2_000L, 10_000L, 60_000L)) {
                delay(wait)
                if (mine != pluginReads) return@launch
                val list = runCatchingCancellable { client.webappPlugins() }.getOrNull() ?: continue
                if (mine == pluginReads) {
                    webappPlugins.value = list
                    // A plugin no longer running requires nothing of the app.
                    appNeeds.listed(list.mapTo(HashSet()) { it.id })
                    // Nor has one copies of pictures, or asks Giphy for anybody.
                    if (list.none { it.id == ceo.villa.matty.plugins.villanet.VILLANET_ID }) {
                        client.copies.withdrawn()
                        client.gifs.withdrawn()
                    }
                }
                return@launch
            }
        }
    }

    // ---- users & presence ------------------------------------------------------------------

    private val userLock = Any()
    private val pendingUsers = HashSet<String>()
    private var userFetchScheduled = false

    /**
     * Whether [id] still needs the server's record: nobody known by it, only a placeholder, or the
     * person as a kept file brought them back ([keptOnly]), which holds less than the server's.
     */
    private fun unknownUser(id: String, known: Map<String, User>): Boolean {
        val u = known[id]
        return u == null || u.username.isEmpty() || keptOnly[id] === u
    }

    /** Fetch any users we don't know yet, batched; every id either joins a scheduled batch or schedules one. */
    fun ensureUsers(ids: Collection<String>) {
        val known = users.value
        val missing = ids.filter { it.isNotEmpty() && unknownUser(it, known) }
        if (missing.isEmpty()) return
        synchronized(userLock) {
            pendingUsers += missing
            if (userFetchScheduled) return
            userFetchScheduled = true
        }
        scope.launch {
            delay(40)
            val batch = synchronized(userLock) {
                userFetchScheduled = false
                pendingUsers.toList().also { pendingUsers.clear() }
            }.filter { unknownUser(it, users.value) }
            batch.chunked(100).forEach { chunk ->
                runCatching { client.usersByIds(chunk) }.onSuccess { list ->
                    users.update { it + list.associateBy { u -> u.id } }
                    list.forEach { u -> keptOnly.remove(u.id) }
                    refreshStatuses(list.map { it.id })
                }
            }
        }
    }

    /** Usernames already asked for, found or not: the server isn't asked about one twice. */
    private val askedUsernames = HashSet<String>()

    /**
     * Learns the people mentioned in [list] that the app doesn't know yet, in one request, so a
     * mention is drawn with their name without anybody opening them first.
     */
    fun ensureMentioned(list: Collection<Post>) {
        val known = users.value.values.mapTo(HashSet()) { it.username.lowercase() }
        val asked = synchronized(userLock) { askedUsernames.toHashSet() }
        val wanted = Mentions.unknown(list.map { it.message }, known::contains, asked)
        if (wanted.isEmpty()) return
        val ask = synchronized(userLock) { wanted.filter { askedUsernames.add(it) } }
        if (ask.isEmpty()) return
        launchSafe {
            ask.chunked(100).forEach { chunk ->
                runCatchingCancellable { client.usersByUsernames(chunk) }
                    .onSuccess { found -> users.update { m -> m + found.filter { it.username.isNotEmpty() }.associateBy { u -> u.id } } }
                    // Not an answer about these names: they may be asked for again.
                    .onFailure { synchronized(userLock) { askedUsernames.removeAll(chunk.toSet()) } }
            }
        }
    }

    /**
     * Hands out name colours on this server and keeps them. What was handed out before is read back
     * first; then the server's people are read once (oldest account first decides, so the order is
     * the same from the first screen) before anybody is given a colour; then whoever the app comes
     * to know later is given the next one. Should the server have more people than it reads, the
     * rest get theirs as they become known; should the first read of all fail, nobody is given
     * one until it has succeeded.
     */
    private suspend fun keepNameColors() {
        val store = nameColorStore
        // Not another server's colours, nor anyone's before this server's saved ones are back.
        NameColors.assigned = emptyMap()
        var mine = store?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { it.read() } }.orEmpty()
        NameColors.assigned = mine
        // Nobody is handed a colour before the server's people have been read once, now or in a
        // session before (the saved colours are that read's): handed out from whoever the device
        // happens to hold, the order would be an accident, and a colour once given is kept. Until
        // then names take the fallback, and the read is tried again, less and less often.
        var wait = 15_000L
        while (true) {
            val read = runCatchingCancellable {
                for (page in 0 until 3) {
                    val list = client.users(page, 200)
                    users.update { it + list.associateBy { u -> u.id } }
                    if (list.size < 200) break
                }
            }
            if (read.isSuccess || mine.isNotEmpty()) break
            delay(wait)
            wait = (wait * 2).coerceAtMost(10 * 60_000L)
        }
        users.collect { all ->
            val next = handOutNameColors(mine, all.values)
            if (next !== mine) {
                mine = next
                NameColors.assigned = next
                store?.write(next)
            }
        }
    }

    /** Counts the times the reader's own status was told or set here: an answer that was asked for before that is the older one. */
    @Volatile private var ownStatusTold = 0

    /** What the server answered about people's statuses; the reader's own stays as it was told or set since that was asked ([told]). */
    private fun statusesCame(list: List<ceo.villa.matty.data.api.UserStatus>, told: Int) =
        statuses.update { it + list.filter { s -> s.userId != myId || told == ownStatusTold }.associate { s -> s.userId to s.status } }

    /** Reads the statuses of [ids]; false when one of the answers didn't come. */
    suspend fun refreshStatuses(ids: Collection<String>): Boolean = ids.chunked(200).map { chunk ->
        val told = ownStatusTold
        runCatchingCancellable { client.statusesByIds(chunk) }.onSuccess { statusesCame(it, told) }.isSuccess
    }.all { it }

    /**
     * Mattermost tells a status only to the person it is of: everybody else's is asked for again and
     * again while Matty is in front and connected. The reader's own is left to its events.
     */
    internal suspend fun whoIsAround(everyMs: Long = STATUSES_MS) {
        while (scope.isActive) {
            delay(everyMs)
            if (appInForeground && socket.state.value == ceo.villa.matty.data.api.SocketState.Connected) refreshStatuses(users.value.keys - myId)
        }
    }

    /**
     * One person's status, asked afresh for their profile: their dot is brought up to date, and
     * the answer (with when they were last active) is the caller's to keep. Null when it couldn't
     * be asked.
     */
    suspend fun statusOf(userId: String): ceo.villa.matty.data.api.UserStatus? {
        val told = ownStatusTold
        return runCatchingCancellable { client.status(userId) }.onSuccess { s -> statusesCame(listOf(s), told) }.getOrNull()
    }

    suspend fun setMyStatus(status: String) {
        client.setStatus(myId, status)
        ownStatusTold++
        statuses.update { it + (myId to status) }
    }

    suspend fun setCustomStatus(emoji: String, text: String, duration: String, expiresAt: String?) {
        client.setCustomStatus(emoji, text, duration, expiresAt)
        me.value = client.me().also { u -> users.update { it + (u.id to u) } }
    }

    suspend fun clearCustomStatus() {
        client.clearCustomStatus()
        me.value = client.me().also { u -> users.update { it + (u.id to u) } }
    }

    /**
     * Who's in each channel (user ids, the people themselves are in [users]), as last read. The
     * member panel shows this at once and [refreshChannelMembers] brings it up to date behind
     * it, so opening the panel a second time is never a blank wait.
     */
    val channelMemberIds = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private val memberReads = HashMap<String, Long>()
    private val memberJobs = HashMap<String, Job>()

    /**
     * Reads [channelId]'s members again, unless that was done within [maxAgeMs] or is under way.
     * Cheap to call whenever the list might be looked at.
     */
    fun refreshChannelMembers(channelId: String, maxAgeMs: Long = 0) {
        synchronized(memberReads) {
            if (memberJobs[channelId]?.isActive == true) return
            val last = memberReads[channelId]
            if (last != null && android.os.SystemClock.elapsedRealtime() - last < maxAgeMs) return
            memberJobs[channelId] = scope.launch {
                runCatchingCancellable { loadChannelMembers(channelId) }.onFailure {
                    // Nothing to show yet and nothing came: an empty list beats a spinner that never ends.
                    channelMemberIds.update { m -> if (channelId in m) m else m + (channelId to emptyList()) }
                }
            }
        }
    }

    private suspend fun loadChannelMembers(channelId: String) {
        val fresh = channelId !in channelMemberIds.value
        var ids = emptyList<String>()
        // The server pages through people ordered by presence. Somebody coming online between
        // two pages moves up the order: everyone between shifts down one, a person shows up twice
        // and the one who moved is on neither page. So a read in which anybody appears twice is
        // a torn one, and is made again (three times at most).
        for (attempt in 0 until 3) {
            val all = ArrayList<User>()
            // 200 a page; ten pages is more people than a panel is for.
            for (page in 0 until 10) {
                val list = client.channelMembersUsers(channelId, page, 200)
                all += list
                users.update { it + list.associateBy { u -> u.id } }
                // Their presence before they're shown: the panel files anybody it knows nothing
                // about under Offline, and would regroup them all a moment later.
                refreshStatuses(list.map { it.id })
                // A first read shows as it arrives; a re-read replaces the list once, when it's whole.
                if (fresh && attempt == 0) channelMemberIds.update { it + (channelId to all.map { u -> u.id }.distinct()) }
                if (list.size < 200) break
            }
            ids = all.map { it.id }.distinct()
            if (ids.size == all.size) break
        }
        channelMemberIds.update { it + (channelId to ids) }
        synchronized(memberReads) { memberReads[channelId] = android.os.SystemClock.elapsedRealtime() }
    }

    suspend fun openDirect(userId: String): Channel {
        val ch = client.createDirect(myId, userId)
        channels.update { it + (ch.id to ch) }
        runCatchingCancellable { client.myChannelMember(ch.id) }.onSuccess { m -> members.update { it + (m.channelId to m) } }
        ensureUsers(listOf(userId))
        return ch
    }

    /** A new group message with these people (and me), ready to open. */
    suspend fun openGroup(userIds: List<String>): Channel {
        val ch = client.createGroup(listOf(myId) + userIds)
        channels.update { it + (ch.id to ch) }
        runCatchingCancellable { client.myChannelMember(ch.id) }.onSuccess { m -> members.update { it + (m.channelId to m) } }
        ensureUsers(userIds)
        return ch
    }

    /** Joins [ch], an open channel of [teamId]: joined whatever comes of reading the team after it. */
    suspend fun joinChannel(ch: Channel, teamId: String?) {
        client.joinChannel(ch.id, myId)
        val read = teamId != null && runCatchingCancellable { loadTeam(teamId) }.isSuccess
        // As the list it was picked from has it, so that it opens now; the event the server sends brings the rest.
        if (!read) channels.update { if (ch.id in it) it else it + (ch.id to ch) }
    }

    suspend fun leaveChannel(channelId: String) {
        client.leaveChannel(channelId, myId)
        forgetConversation(channelId)
    }

    /**
     * [channelId] is no longer the reader's, by their own doing (left, archived): it goes from the
     * lists, and what the phone kept of it goes too, its messages, what was being written there and
     * what was still to be sent there.
     */
    suspend fun forgetConversation(channelId: String) {
        channels.update { it - channelId }
        members.update { it - channelId }
        channelMemberIds.update { it - channelId }
        synchronized(saving) { saving.remove(channelId)?.cancel() }
        // A page being loaded ahead isn't kept either.
        aheadTouched(channelId)
        dropTimeline(channelId)
        behind -= channelId
        posts.update { m -> m.filterValues { it.channelId != channelId } }
        // The server would refuse these now, and they would be counted as not sent for good.
        val unsent = unsentStore.items.value.filter { it.channelId == channelId }.mapTo(HashSet()) { it.id }
        outbox.remove(unsent)
        sendStates.update { it - unsent }
        ceo.villa.matty.ui.chat.Drafts.forget(channelId)
        val cache = chatCache
        if (cache != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cache.remove(channelId) }
        // Its threads leave the reader's list of them as well.
        launchSafe { refreshThreads() }
    }

    /** Takes [ch], as the server answered it, for the channel's own words and kind; its counts stay the ones kept here. */
    private fun channelChanged(ch: Channel) = channels.update { m ->
        val old = m[ch.id] ?: return@update m
        m + (ch.id to old.copy(displayName = ch.displayName, name = ch.name, header = ch.header, purpose = ch.purpose, type = ch.type, groupConstrained = ch.groupConstrained))
    }

    /**
     * Saves one [field] of a channel. It is read first, and saved only while it still says what
     * the reader started from ([opened]): somebody else's words are not written over unseen.
     */
    suspend fun saveChannelField(channelId: String, field: ChannelField, opened: String, typed: String) {
        val now = client.channel(channelId)
        channelChanged(now)
        if (field.of(now) != opened) throw ChangeRefused("Somebody else changed it meanwhile. Open it again to see how it is now.")
        channelChanged(client.patchChannel(channelId, mapOf(field.key to field.tidy(typed))))
    }

    /** Makes the channel private, or public. What the reader may do there is asked again: it goes by the kind of channel. */
    suspend fun setChannelPrivate(channelId: String, private: Boolean) {
        channelChanged(client.setChannelPrivate(channelId, private))
        channelRights.forget()
    }

    suspend fun archiveChannel(channelId: String) {
        client.archiveChannel(channelId)
        forgetConversation(channelId)
    }

    suspend fun removeFromChannel(channelId: String, userId: String) {
        client.leaveChannel(channelId, userId)
        channelMemberIds.update { m -> m[channelId]?.let { ids -> m + (channelId to ids - userId) } ?: m }
    }

    /** Joins an open team; its channels are there when this returns. */
    suspend fun joinTeam(teamId: String) {
        client.joinTeam(teamId, myId)
        teamJoined(teamId)
    }

    /** Joins the team [invite] is for, and gives back its id. */
    suspend fun joinTeam(invite: ceo.villa.matty.data.api.TeamInvite): String = client.joinByInvite(invite).also { teamJoined(it) }

    /** Joined whatever comes of this: when it can't be read now, the event the server sends brings the team. */
    private suspend fun teamJoined(teamId: String) {
        runCatchingCancellable { loadTeams() }
        if (teams.value.any { it.id == teamId }) selectTeam(teamId)
    }

    suspend fun setChannelMuted(channelId: String, muted: Boolean) {
        val markUnread = if (muted) "mention" else "all"
        client.updateChannelNotifyProps(channelId, myId, mapOf("mark_unread" to markUnread))
        members.update { m -> m[channelId]?.let { mem -> m + (channelId to mem.copy(notifyProps = mem.notifyProps + ("mark_unread" to markUnread))) } ?: m }
    }

    suspend fun setCollapsedThreads(on: Boolean) {
        val pref = Preference(myId, "display_settings", "collapsed_reply_threads", if (on) "on" else "off")
        client.savePreferences(myId, listOf(pref))
        preferences.update { l -> l.filterNot { it.category == pref.category && it.name == pref.name } + pref }
        timelines.value = emptyMap()
        forgetThreads()
    }

    suspend fun updateProfileImage(bytes: ByteArray, mime: String) {
        client.uploadProfileImage(myId, bytes, mime)
        me.value = client.me().also { u -> users.update { it + (u.id to u) } }
        avatarVersion.value = System.currentTimeMillis()
    }

    /** Bumped when my picture changes, so cached copies of the old one are skipped. */
    val avatarVersion = MutableStateFlow(0L)

    /**
     * An interactive message button or menu. The server applies the integration's update and
     * ephemeral text over the socket; anything it also returns here is applied straight away.
     */
    suspend fun doPostAction(postId: String, actionId: String, option: String?) {
        val r = client.doPostAction(postId, actionId, option)
        r.update?.let { u -> posts.update { it + (u.id to u) } }
        if (r.ephemeralText.isNotBlank()) _notices.tryEmit(r.ephemeralText)
    }

    // ---- posts -----------------------------------------------------------------------------

    private fun mergePosts(list: PostList) {
        if (list.posts.isEmpty()) return
        posts.update { m -> m + list.posts.values.associate { p -> p.id to withThreadOf(m[p.id], p) } }
        val authors = HashSet<String>()
        list.posts.values.forEach { p ->
            authors += p.userId
            p.metadata.reactions?.forEach { r -> authors += r.userId }
            // Thread participants often arrive as bare ids; only keep full records.
            p.participants?.forEach { u ->
                if (u.username.isNotEmpty()) users.update { m -> if (m[u.id]?.username.isNullOrEmpty()) m + (u.id to u) else m }
                else authors += u.id
            }
        }
        ensureUsers(authors)
        ensureMentioned(list.posts.values)
    }

    suspend fun openChannel(channelId: String) {
        activeChannelId.value = channelId
        val existing = timelines.value[channelId]
        if (existing == null && restore(channelId)) {
            showUnsent(channelId)
            // What was kept on the device is on screen already: ask only what changed since.
            catchUp(channelId)
            keepOlderAhead(channelId)
        } else if (existing == null || !existing.loaded) {
            loadLatest(channelId)
            keepOlderAhead(channelId)
        } else {
            // The mark set by hand is still there the first time the channel is opened again.
            val mark = existing.unreadFrom.takeIf { channelId in leftUnread }
            timelines.update { it + (channelId to existing.copy(lastViewedAt = members.value[channelId]?.lastViewedAt ?: existing.lastViewedAt, unreadFrom = mark)) }
            // Saved messages that were never brought up to date (left before the answer came, or offline then).
            if (channelId in behind) catchUp(channelId)
        }
        leftUnread -= channelId
        markViewed(channelId)
        channels.value[channelId]?.teamId?.takeIf { it.isNotEmpty() }?.let { /* stays on the current team */ }
    }

    /**
     * The channel's newest page from the server, as its timeline (replacing whatever was there). [again]: it didn't
     * come before ([retryCatchUp]), so nothing more is said of that, and what came by itself meanwhile stays in sight.
     */
    private suspend fun loadLatest(channelId: String, again: Boolean = false) {
        run {
            val start = starts.merge(channelId, 1, Int::plus)
            forgetThreads(channelId)
            val touch = touches
            val m = members.value[channelId]
            // Whatever is still on its way out (or failed to send) stays through the reload.
            timelines.update { it + (channelId to Timeline(order = it[channelId]?.order.orEmpty().filter { id -> again || id.contains(':') }, loading = !again, lastViewedAt = m?.lastViewedAt ?: 0)) }
            showUnsent(channelId)
            try {
                val list = client.channelPosts(channelId, collapsed = collapsedThreads).withoutRemoved()
                mergePosts(list)
                if (starts[channelId] == start && touches == touch) noteWholeThreads(list)
                noteHeard(channelId, list)
                timelines.update {
                    val cur = it[channelId]
                    val fetched = list.order.filter { id -> list.posts[id]?.let { p -> !collapsedThreads || p.rootId.isEmpty() } ?: false }
                    // Anything posted or sent while this was loading stays, and what was kept on the device should that have come first.
                    it + (channelId to Timeline(
                        order = newestFirst(cur?.order.orEmpty() + fetched),
                        hasMoreOlder = list.order.size >= 60, loading = false, loaded = true,
                        lastViewedAt = m?.lastViewedAt ?: 0,
                    ))
                }
                keepSoon(channelId)
                // The connection was lost and made again while this was on its way: something may be missing.
                if (touches != touch) refreshChannel(channelId)
            } catch (e: CancellationException) {
                // Left before it loaded (switched channel, closed the app): try again next time.
                timelines.update { it + (channelId to (it[channelId] ?: Timeline()).copy(loading = false)) }
                throw e
            } catch (e: Exception) {
                timelines.update { it + (channelId to (it[channelId] ?: Timeline()).copy(loading = false)) }
                if (!again) _notices.tryEmit(failureText("Couldn't load messages", e))
            }
        }
    }

    // ---- messages kept on the device -------------------------------------------------------

    /**
     * Per channel, the latest change the server itself has reported (a post's update time):
     * where "what changed since?" is asked from. Only answers to that question and fresh page
     * loads move it. A post arriving over the socket doesn't: it says nothing about what was
     * missed before it, and asking from its time would skip exactly that.
     */
    private val watermarks = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val saving = HashMap<String, Job>()
    /** Channels showing saved messages, or what there was before a lost connection, that the server hasn't yet been asked about. */
    private val behind: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun noteHeard(channelId: String, list: PostList) {
        val latest = list.posts.values.maxOfOrNull { maxOf(it.updateAt, it.createAt, it.deleteAt) } ?: return
        watermarks.merge(channelId, latest) { a, b -> maxOf(a, b) }
    }

    /** Saves [channelId]'s newest messages to the device in a moment (once, however often it's asked). */
    private fun keepSoon(channelId: String) {
        val cache = chatCache ?: return
        if (channelId.isEmpty()) return
        synchronized(saving) {
            if (saving[channelId]?.isActive == true) return
            saving[channelId] = scope.launch {
                delay(1500)
                synchronized(saving) { saving.remove(channelId) }
                val gap = gaps.value[channelId]
                val t = timelines.value[channelId]?.takeIf { it.loaded } ?: return@launch
                val mark = watermarks[channelId] ?: return@launch
                val all = posts.value
                // Not the unsent, not what only this session was shown (a command's "only visible
                // to you" answer, which the server never stored and so never reports), and
                // nothing deleted.
                val real = t.order.filter { id -> !id.contains(':') && all[id]?.let { p -> p.type != "system_ephemeral" && p.deleteAt == 0L } != false }
                // Up to the first one that's missing, should one ever be: what's kept has no other holes.
                val kept = real.asSequence().take(ChatCache.MAX_POSTS).map { all[it] }.takeWhile { it != null }.filterNotNull().toList()
                val people = HashSet<String>()
                kept.forEach { p -> people += p.userId; p.metadata.reactions?.forEach { r -> people += r.userId } }
                val known = users.value
                val snapshot = ChatCache.Snapshot(
                    collapsed = collapsedThreads, posts = kept, users = people.mapNotNull { known[it] },
                    hasMoreOlder = t.hasMoreOlder || real.size > kept.size, watermark = mark, savedAt = System.currentTimeMillis(), gap = gap,
                )
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (kept.isEmpty()) cache.remove(channelId) else cache.write(channelId, snapshot)
                }
            }
        }
    }

    /** Brings [channelId]'s saved messages back as its timeline; false when nothing usable is saved. */
    private suspend fun restore(channelId: String): Boolean {
        val cache = chatCache ?: return false
        val snap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cache.read(channelId) }
            ?.let { s -> s.copy(posts = s.posts.filterNot { it.id in removed || it.rootId in removed }) } ?: return false
        if (snap.posts.isEmpty() || snap.collapsed != collapsedThreads || snap.watermark <= 0) return false
        // Anything that arrived over the socket meanwhile is newer than what was saved: it stays.
        posts.update { m -> m + snap.posts.filter { p -> m[p.id]?.let { it.updateAt < p.updateAt } ?: true }.associateBy { it.id } }
        // Its people as it kept them, for whoever the app does not know yet: names and pictures at
        // once, and asked for again, as anybody unknown is ([keptOnly]), until the server's record comes.
        val known = users.value
        val restored = snap.users.filter { it.id.isNotEmpty() && it.id !in known }
        restored.forEach { keptOnly[it.id] = it }
        users.update { m -> restored.associateBy { it.id } + m }
        watermarks[channelId] = snap.watermark
        behind += channelId
        gaps.update { it + (channelId to (snap.gap ?: snap.posts.maxOf { p -> p.createAt })) }
        starts.merge(channelId, 1, Int::plus)
        val member = members.value[channelId]
        timelines.update {
            it + (channelId to Timeline(
                order = newestFirst(it[channelId]?.order.orEmpty() + snap.posts.map { p -> p.id }), hasMoreOlder = snap.hasMoreOlder, loading = false, loaded = true,
                lastViewedAt = member?.lastViewedAt ?: 0,
            ))
        }
        // The people in it, afresh: their names and pictures may have changed since it was saved,
        // somebody whose record wasn't known then is asked for now, and everyone's presence.
        val people = HashSet<String>()
        snap.posts.forEach { p -> people += p.userId; p.metadata.reactions?.forEach { r -> people += r.userId } }
        snap.users.forEach { people += it.id }
        ensureMentioned(snap.posts)
        launchSafe {
            people.filter { it.isNotEmpty() }.chunked(100).forEach { chunk ->
                runCatchingCancellable { client.usersByIds(chunk) }.onSuccess { list ->
                    users.update { it + list.associateBy { u -> u.id } }
                    list.forEach { u -> keptOnly.remove(u.id) }
                }
            }
            refreshStatuses(people)
        }
        return true
    }

    /**
     * After [restore]: what changed on the server since the saved messages were last brought up
     * to date. When that's more than one answer holds, there may be a stretch missing in between,
     * so the saved messages give way to the newest page instead.
     */
    private suspend fun catchUp(channelId: String, quiet: Boolean = false) {
        val since = watermarks[channelId] ?: return loadLatest(channelId)
        val touch = touches
        try {
            val list = client.postsSince(channelId, since, collapsedThreads)
            behind -= channelId
            if (list.posts.size >= SINCE_LIMIT) {
                watermarks.remove(channelId)
                loadLatest(channelId)
            } else {
                mergeSince(channelId, list, touch)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!quiet) _notices.tryEmit(failureText("Showing saved messages. Couldn't check for new ones", e))
            retryCatchUp(channelId)
        }
    }

    private val catchUpRetries = HashMap<String, Job>()

    /**
     * A conversation showing saved messages that couldn't be checked against the server, or one
     * whose missed messages didn't come after a lost connection ([resync]), is asked
     * about again for as long as it stays open: sooner at first, then once a minute. Otherwise
     * new messages would land over the socket on top of a stretch that was never filled in, and
     * the conversation would look live with a hole in it.
     */
    private fun retryCatchUp(channelId: String) {
        synchronized(catchUpRetries) {
            if (catchUpRetries[channelId]?.isActive == true) return
            catchUpRetries[channelId] = scope.launch {
                for (wait in sequenceOf(3_000L, 10_000L, 30_000L) + generateSequence { 60_000L }) {
                    delay(wait)
                    if (channelId !in behind || activeChannelId.value != channelId) break
                    // Not through catchUp's own failure path: this loop is the retrying.
                    val since = watermarks[channelId]?.takeIf { timelines.value[channelId]?.loaded == true }
                    if (since == null) {
                        // It was empty when it was last there, or never came: there is no time to ask from, so its newest page.
                        if (timelines.value[channelId]?.loading != true) loadLatest(channelId, again = true)
                        if (timelines.value[channelId]?.loaded != true) continue
                        behind -= channelId
                        break
                    }
                    val touch = touches
                    val list = runCatchingCancellable { client.postsSince(channelId, since, collapsedThreads) }.getOrNull() ?: continue
                    behind -= channelId
                    if (list.posts.size >= SINCE_LIMIT) { watermarks.remove(channelId); loadLatest(channelId) } else mergeSince(channelId, list, touch)
                    break
                }
            }
        }
    }

    /** A timeline that no longer holds, with where "what changed since?" was asked from: both go together. */
    private fun dropTimeline(channelId: String) {
        starts.merge(channelId, 1, Int::plus)
        timelines.update { it - channelId }
        watermarks.remove(channelId)
        forgetThreads(channelId)
    }

    /** The conversation that was open when the reader was taken out of it. */
    private val takenOut: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The reader is no longer in [channelId], and nobody tells what is written there: loaded anew, should they come back. If it is open, it stays as far as it goes, and is brought up to date then. */
    private fun notToldOf(channelId: String) {
        if (channelId != activeChannelId.value) return dropTimeline(channelId)
        loseTouch(mapOf(channelId to newestPostAt(channelId)), alone = true)
        behind += channelId
        takenOut += channelId
    }

    /** New, edited and deleted posts from a "since" answer, asked for at [touch], into [channelId]'s timeline as it is now. */
    private fun mergeSince(channelId: String, answer: PostList, touch: Int) {
        val list = answer.withoutRemoved()
        mergePosts(list)
        noteHeard(channelId, answer)
        // Deleted since: gone from memory and from the timeline, so nothing writes them back to
        // the device (the server only marks a deleted post; its words are still in the answer).
        // Also what is known to be: it can have come back from there meanwhile.
        val gone = answer.posts.values.filter { it.deleteAt != 0L }
        gone.forEach { removeLocal(it.id) }
        // A whole thread: its replies come back with the message that started it.
        gone.forEach { if (answer.posts[it.rootId]?.deleteAt == it.deleteAt) removed[it.id] = it.rootId }
        val all = posts.value
        timelines.update { m ->
            // Only into a timeline that is loaded: what changed since says nothing about the rest.
            val cur = m[channelId]?.takeIf { it.loaded } ?: return@update m
            val fresh = sinceAdditions(cur.order, cur.hasMoreOlder, all, list.ordered(), collapsedThreads)
            if (fresh.isEmpty()) m else m + (channelId to cur.copy(order = newestFirst(fresh + cur.order)))
        }
        if (touches == touch) caughtUp(channelId)
        keepSoon(channelId)
    }

    /** The newest real (sent, not pending) post in a channel's timeline. */
    private fun newestPostAt(channelId: String): Long? =
        timelines.value[channelId]?.order?.firstOrNull { !it.contains(':') }?.let { posts.value[it]?.createAt }

    /** Brings [channelId]'s timeline up to date with the server; false when the server did not answer. */
    suspend fun refreshChannel(channelId: String, since: Long? = null): Boolean {
        // Never loaded (opened offline, say): there's nothing to bring up to date, only to load
        // (unless that is already under way).
        val held = timelines.value[channelId]
        if (held?.loaded != true) { if (held?.loading != true) loadLatest(channelId); return timelines.value[channelId]?.loaded == true }
        // From the last thing the server itself reported, which also catches edits and deletions
        // of older messages; failing that, from the newest message there was.
        val from = watermarks[channelId] ?: since ?: newestPostAt(channelId).takeIf { gaps.value[channelId] != 0L }
        // Nothing was written there yet when that was last known.
        if (from == null) { loadLatest(channelId); return timelines.value[channelId]?.loaded == true }
        val touch = touches
        return runCatchingCancellable { client.postsSince(channelId, from, collapsedThreads) }.onSuccess { list ->
            behind -= channelId
            // More than one answer holds: there may be a stretch missing, so start from the newest page.
            if (list.posts.size >= SINCE_LIMIT) { watermarks.remove(channelId); loadLatest(channelId) }
            // Into the timeline as it is now (posts that arrived meanwhile stay), newest first:
            // a missed post can be older than one the socket delivered while this was loading.
            else mergeSince(channelId, list, touch)
        }.isSuccess && timelines.value[channelId]?.loaded == true
    }

    /** Pending sends stay on top as they are; everything else by time, newest first. */
    private fun newestFirst(ids: List<String>): List<String> {
        val all = posts.value
        val (pending, real) = ids.distinct().partition { it.contains(':') }
        return pending + real.sortedByDescending { all[it]?.createAt ?: Long.MIN_VALUE }
    }

    /** Counts each fresh start of a conversation's timeline: an answer asked of an earlier one is not for this one. */
    private val starts = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** The page before the oldest message held, [perPage] messages (the server gives at most 200). */
    suspend fun loadOlder(channelId: String, perPage: Int = 60) {
        val t = timelines.value[channelId] ?: return
        if (t.loading || !t.hasMoreOlder) return
        val oldest = t.order.lastOrNull { !it.contains(':') } ?: return
        val start = starts[channelId]
        val touch = touches
        timelines.update { it + (channelId to (it[channelId] ?: t).copy(loading = true)) }
        try {
            val list = client.channelPosts(channelId, before = oldest, perPage = perPage, collapsed = collapsedThreads).withoutRemoved()
            mergePosts(list)
            // Started afresh meanwhile (restored, reloaded from the newest page, dropped): this
            // page continues the old stretch and would leave a hole in the new one, and the
            // "loading" there now is the reload's own.
            if (starts[channelId] != start) return
            if (touches == touch) noteWholeThreads(list)
            // Into the timeline as it is now: a post or send that landed meanwhile must stay.
            timelines.update { m ->
                // Gone meanwhile means dropped on purpose (stale after a reconnect): don't rebuild it.
                val cur = m[channelId] ?: return@update m
                // Each once, whatever the server says: the list can't draw two of one id.
                val held = cur.order.toHashSet()
                val older = list.order.distinct().filter { id -> id !in held && list.posts[id]?.let { p -> !collapsedThreads || p.rootId.isEmpty() } == true }
                m + (channelId to cur.copy(order = cur.order + older, hasMoreOlder = list.order.size >= perPage, loading = false))
            }
            keepSoon(channelId)
        } catch (e: CancellationException) {
            if (starts[channelId] == start) timelines.update { m -> m[channelId]?.let { m + (channelId to it.copy(loading = false)) } ?: m }
            throw e
        } catch (e: Exception) {
            Log.w("Matty", "older messages", e)
            if (starts[channelId] == start) timelines.update { m -> m[channelId]?.let { m + (channelId to it.copy(loading = false)) } ?: m }
        }
    }

    /**
     * Pages [channelId]'s timeline back, [perPage] messages a page, until [postId] is in it: the
     * timeline stays one stretch from the newest message back. It waits first for the channel's
     * newest page (a channel just opened is still loading), until a load ends without it or for
     * [waitMs] at most ([PagedTo.Failed] then). Saved messages the server has not been asked about
     * yet, or a message newer than the newest one held, bring the channel up to date first
     * ([PagedTo.Failed] when the server does not answer). Stops at the channel's start, once the
     * oldest message held is older than the one wanted ([createAt], when known: it is not in the
     * channel's list, a reply under collapsed threads say), after [max] messages asked for, or
     * when a page does not come.
     */
    suspend fun loadUntil(
        channelId: String, postId: String, createAt: Long = 0, max: Int = JUMP_MAX, perPage: Int = JUMP_PAGE,
        waitMs: Long = JUMP_WAIT_MS,
    ): PagedTo {
        var sawLoading = false
        val was = timelines.value[channelId]
        val start = starts[channelId]
        kotlinx.coroutines.withTimeoutOrNull(waitMs) {
            timelines.first { m ->
                val t = m[channelId]
                // A load that fails at once may be over before its "loading" is seen here, as a state
                // flow gives only the latest: it left another timeline, and was counted.
                if (t?.loading == true || t != null && t !== was && starts[channelId] != start) sawLoading = true
                t?.loaded == true || (sawLoading && t?.loading != true)
            }
        }
        val held = timelines.value[channelId]
        if (held?.loaded != true) return PagedTo.Failed
        // What is held may end before the message: a saved copy shown while the server is still
        // being asked what changed since, or a message posted after the newest one held. Once up
        // to date, what is held reaches the channel's newest message, as the paging below needs.
        val stale = postId !in held.order && (channelId in behind || createAt > (newestPostAt(channelId) ?: 0L))
        if (stale && !refreshChannel(channelId)) return PagedTo.Failed
        var asked = 0
        while (true) {
            val t = timelines.value[channelId] ?: return PagedTo.NotThere
            if (postId in t.order) return PagedTo.Found
            // Somebody else's page on its way (scrolling up, loading ahead): wait for it, then look again.
            if (t.loading) { timelines.first { it[channelId]?.loading != true }; continue }
            if (!t.hasMoreOlder) return PagedTo.NotThere
            val oldestAt = t.order.lastOrNull { !it.contains(':') }?.let { posts.value[it]?.createAt }
            if (createAt > 0 && oldestAt != null && oldestAt < createAt) return PagedTo.NotThere
            if (asked >= max) return PagedTo.TooFar
            loadOlder(channelId, perPage)
            asked += perPage
            val now = timelines.value[channelId] ?: return PagedTo.NotThere
            if (pageMissing(t, now)) return PagedTo.Failed
        }
    }

    // ---- loading ahead ---------------------------------------------------------------------

    @Volatile private var aheadJob: Job? = null
    /**
     * The pictures the current round of loading ahead may still fetch, shared with the plugins'
     * (see [PictureBudget]). A round has one of its own, except the session's first, which shares
     * the one made with the session: a plugin's round may come before it.
     */
    @Volatile var aheadBudget: PictureBudget = PictureBudget()
        private set
    /** When the last round of loading ahead began, by [clock]; null for never. */
    private var aheadAt: Long? = null
    /**
     * The channels whose page is on its way, each with whether a message in it was edited or
     * deleted over the socket meanwhile: such a page no longer holds, and is not kept.
     */
    private val aheadOut = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Whether loading ahead may go on: switched on, Matty in front with its screen shown, and the server open to this version. */
    private fun aheadGoesOn(): Boolean = settings.value.loadAhead && aheadInFront && appNeed.value == null && ready.value

    private fun aheadTouched(channelId: String) {
        aheadOut.computeIfPresent(channelId) { _, _ -> true }
    }

    /** Matty came to the front: [loadAhead], unless a round began within [AHEAD_EVERY_MS]. */
    fun cameToFront(): Job? {
        outbox.wake()
        // Who came and went meanwhile isn't told ([whoIsAround]).
        launchSafe { refreshStatuses(users.value.keys - myId) }
        return loadAhead(front = true)
    }

    /**
     * Load ahead (Settings › Chat), after the start, after each reconnect and on coming to the
     * front ([cameToFront]): the newest page of up to [AHEAD_CHANNELS] conversations ([aheadChannels]),
     * one after another, goes to the disk cache only, never into the timelines in memory, so
     * nothing is marked read or unread by it; a conversation opened later shows at once from the
     * cache and catches up as usual. Only while messages are kept ([ChatCache.usable]); a
     * conversation whose kept copy is as new as the channel is skipped. Then the videos in those
     * pages whose shape isn't known are measured ([aheadVideos]), so their tiles have it when they
     * are first drawn, and then their pictures ([aheadPictures]), together as many as the round's
     * [aheadBudget] has left. Nothing while Matty is
     * in the background (its screen stopping stops a round under way, its pictures too, see
     * [screenShown]), and nothing for a
     * server closed to this version. It runs on this session's scope, so signing out stops it.
     */
    fun loadAhead(front: Boolean = false): Job? {
        if (!aheadGoesOn() || aheadJob?.isActive == true) return null
        val now = clock()
        if (front) aheadAt?.let { if (now - it < AHEAD_EVERY_MS) return null }
        if (aheadAt != null) aheadBudget = PictureBudget()
        aheadAt = now
        val budget = aheadBudget
        return launchSafe { aheadRound(budget) }.also { aheadJob = it }
    }

    private suspend fun aheadRound(budget: PictureBudget) {
        val cache = chatCache
        val pages = ArrayList<Post>()
        if (cache != null && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cache.usable() }) {
            val picks = aheadChannels(channels.value.values, members.value, timelines.value.keys) { ch, m -> unreadOf(ch, m).unread }
            var asked = false
            for (ch in picks) {
                if (!aheadGoesOn()) return
                val crt = collapsedThreads
                val held = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cache.read(ch.id) }
                if (held != null && held.collapsed == crt && ch.lastPostAt <= held.watermark) continue
                if (asked) delay(AHEAD_GAP_MS)
                asked = true
                if (!aheadGoesOn() || timelines.value.containsKey(ch.id)) continue
                aheadPage(cache, ch.id, crt)?.let { pages += it.posts }
            }
        }
        if (pages.isEmpty() || !aheadGoesOn()) return
        // Videos first: a tile drawn at a guessed shape changes size when its real one arrives, a
        // picture not fetched ahead only comes in a moment later.
        val videos = aheadVideos(pages, videoShapeKnown, client::fileUrl)
        if (videos.isNotEmpty()) measureVideos(videos, budget, ::aheadGoesOn)
        if (!aheadGoesOn()) return
        val previews = settings.value.linkPreviews
        val proxy = imageProxyEnabled
        val remote = settings.value.remotePictures
        val pictures = aheadPictures(
            pages, customEmojis.value,
            avatar = { id -> users.value[id]?.let { client.avatarUrl(id, it.lastPictureUpdate) } },
            preview = client::filePreviewUrl,
            emoji = client::customEmojiUrl,
            // A link preview's picture only while previews are on, and only from the server itself:
            // another site's through its proxy, unless those wait for a tap.
            linkImage = { url -> if (!previews || (!remote && !client.isOwnPicture(url))) null else client.proxiedImage(url, proxy)?.takeIf(client::isSameOrigin) },
        )
        // Asked again before each picture: Matty may go to the background, or the switch off, meanwhile.
        if (pictures.isNotEmpty()) preloadPictures(pictures, budget, ::aheadGoesOn)
    }

    /** [channelId]'s newest page, to the disk only; what was kept, or null when nothing was. */
    private suspend fun aheadPage(cache: ChatCache, channelId: String, collapsed: Boolean): ChatCache.Snapshot? {
        aheadOut[channelId] = false
        try {
            val list = runCatchingCancellable { client.channelPosts(channelId, collapsed = collapsed) }.getOrNull() ?: return null
            val snapshot = aheadSnapshot(list, collapsed, users.value, System.currentTimeMillis()) ?: return null
            ensureUsers(snapshot.posts.map { it.userId })
            val written = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                cache.writeUnless(channelId, snapshot) {
                    aheadOut[channelId] == true || timelines.value.containsKey(channelId) || collapsed != collapsedThreads
                }
            }
            return snapshot.takeIf { written }
        } finally {
            aheadOut.remove(channelId)
        }
    }

    /**
     * Load ahead, for the conversation just opened: the next older page is fetched in the
     * background right after the first, so scrolling up doesn't wait (the list asks for the
     * one after once it comes within a page of the end: see ui.chat.olderMargin).
     */
    private fun keepOlderAhead(channelId: String) {
        if (settings.value.loadAhead) launchSafe { loadOlder(channelId) }
    }

    // ---- people kept on the device ---------------------------------------------------------

    /**
     * The people as [bringBackPeople] or a kept conversation ([restore]) brought them back, by
     * id: while one is still the very entry in [users], the server's whole record of them has not
     * come since, and [ensureUsers] asks for it whenever it would for somebody unknown. Anything
     * loaded from the server replaces them.
     */
    private val keptOnly = java.util.concurrent.ConcurrentHashMap<String, User>()

    private suspend fun keepPeople() {
        if (kept == null) return
        bringBackPeople()
        users.collect { keepPeopleSoon() }
    }

    /**
     * The people kept at the last session, shown at once (whoever the app has learnt meanwhile
     * stays as learnt), then, once the session is up, checked with the server: only those
     * changed since the newest kept change come back, in batches. A file written by an older
     * version, which kept people's whole records, is written again at once with only what
     * [KeptPerson] holds (or removed, when nobody in it can be shown).
     */
    internal suspend fun bringBackPeople() {
        val store = kept ?: return
        val held = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val read = store.read(KEPT_PEOPLE, KeptPeople.serializer()) ?: return@withContext emptyList()
            val people = read.users.filter { it.id.isNotEmpty() && it.username.isNotEmpty() }
            if (read.v < KEPT_PEOPLE_VERSION) {
                if (people.isEmpty()) store.remove(KEPT_PEOPLE) else store.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = people))
            }
            people.map { it.toUser() }
        }
        if (held.isEmpty()) return
        held.forEach { keptOnly[it.id] = it }
        users.update { m -> held.associateBy { it.id } + m }
        launchSafe {
            ready.first { it }
            val since = held.maxOf { it.updateAt }
            held.map { it.id }.chunked(100).forEach { chunk ->
                runCatchingCancellable { client.usersByIds(chunk, since) }.onSuccess { list ->
                    users.update { it + list.filter { u -> u.username.isNotEmpty() }.associateBy { u -> u.id } }
                }
            }
            // Their presence is never kept: asked for whoever the start's own read left out.
            refreshStatuses(held.map { it.id }.filter { it !in statuses.value })
        }
    }

    private var peopleSaving: Job? = null

    /** Keeps the people the app has loaded in a moment (once, however often it's asked), off the main thread. */
    internal fun keepPeopleSoon() {
        val store = kept ?: return
        if (peopleSaving?.isActive == true) return
        peopleSaving = scope.launch {
            delay(KEEP_SOON_MS)
            val all = users.value.values.filter { it.id.isNotEmpty() && it.username.isNotEmpty() }.take(KEPT_USERS_MAX)
            if (all.isEmpty()) return@launch
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                // Not after a sign-out has begun wiping.
                if (isActive) store.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = all.map(KeptPerson::of)))
            }
        }
    }

    /** Per thread, the last post of its latest page while more follow it on the server; none once it is whole. */
    private val threadNext = java.util.concurrent.ConcurrentHashMap<String, Post>()

    /** Where the thread of [rootId] goes on after [list], a page of it that began after [after]. */
    private fun noteThreadNext(rootId: String, list: PostList, after: Post? = null) {
        val byTime = compareBy<Post>({ it.createAt }, { it.id })
        val last = list.posts.values.filter { it.id != rootId }.maxWithOrNull(byTime)
        if (list.hasNext && last != null && (after == null || byTime.compare(last, after) > 0)) threadNext[rootId] = last
        else threadNext.remove(rootId)
    }

    /** The thread of [rootId] from its start: its first page (200 posts) into [threadOrders]. */
    suspend fun loadThread(rootId: String) {
        readThread(rootId)
        leftUnread -= rootId
        if (openThread == rootId && rootId in threadsBehind) bringThread(rootId)
        markThreadRead(rootId)
    }

    /**
     * Reads the thread of [rootId] into [threadOrders]: its first page, and what came by itself while that was on
     * its way. [again]: the thread is on screen already, so what is held beyond that page stays, and it is read on to
     * its end, where the newest replies are.
     */
    private suspend fun readThread(rootId: String, again: Boolean = false) {
        val touch = touches
        val before = posts.value
        val list = client.thread(rootId).withoutRemoved()
        mergePosts(list)
        val held = if (again) threadOrders.value[rootId].orEmpty().toHashSet() else emptySet()
        val last = list.posts.values.maxOfOrNull { it.createAt } ?: 0L
        val stays = posts.value.values.filter { p ->
            p.rootId == rootId && p.id !in list.posts && !p.id.contains(':') &&
                (p.id !in before || p.id in held && (p.type == "system_ephemeral" || list.hasNext && p.createAt >= last))
        }
        threadOrders.update { it + (rootId to ((list.posts.values + stays).sortedBy { p -> p.createAt }.map { p -> p.id } + unsentIn(rootId)).distinct()) }
        noteThreadNext(rootId, list)
        if (again && loadThreadUntil(rootId, postId = "") == PagedTo.Failed) throw java.io.IOException("the rest of the thread didn't come")
        // The connection was lost and made again while this was on its way: something may be missing.
        if (touches == touch) threadsBehind -= rootId else threadsBehind += rootId
        // The server is told again how far this one is read.
        toldRead -= rootId
    }

    /**
     * Threads that may lack replies written while the connection was away, until they are read again. None of them
     * counts as read meanwhile: what is missing would count with it, unseen.
     */
    private val threadsBehind: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var bringing: Job? = null

    /**
     * Reads the open thread [rootId] again after a lost connection, and asks until it comes, as [retryCatchUp] does
     * for a conversation: while it stays open with Matty in front. One marked unread by hand stays so.
     */
    private fun bringThread(rootId: String) {
        bringing?.cancel()
        bringing = launchSafe {
            for (wait in sequenceOf(0L, 3_000L, 10_000L, 30_000L) + generateSequence { 60_000L }) {
                delay(wait)
                if (rootId !in threadsBehind || openThread != rootId || wait > 0 && !appInForeground) break
                val failure = runCatchingCancellable { readThread(rootId, again = true) }.exceptionOrNull()
                if (rootId !in threadsBehind) {
                    if (readingThread == rootId) markThreadRead(rootId)
                    break
                }
                if (failure != null && !startTriedAgain(failure)) break
            }
        }
    }

    /** Per thread, the time of its newest reply here when the server was last told that it was read (0: it had none). */
    private val toldRead = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Tells the server that the thread of [rootId] was read, in a moment: up to its newest reply here, by the
     * server's own time of it, as the phone's clock may be behind. One marked unread by hand stays so. Told again
     * only once there is a newer one, as the server takes an earlier time too: what was read on another device
     * since would be unread again.
     */
    fun markThreadRead(rootId: String) {
        if (!collapsedThreads || rootId in leftUnread || rootId in threadsBehind || rootId !in threadOrders.value) return
        val teamId = posts.value[rootId]?.let { channels.value[it.channelId]?.teamId }?.ifEmpty { null } ?: currentTeamId.value ?: teams.value.firstOrNull()?.id ?: return
        viewJobs.remove(rootId)?.cancel()
        viewJobs[rootId] = scope.launch {
            try {
                delay(300)
                val newest = threadOrders.value[rootId].orEmpty().mapNotNull { id -> posts.value[id]?.takeIf { it.rootId == rootId && !id.contains(':') }?.createAt }.maxOrNull()
                val told = toldRead[rootId]
                if (rootId in threadsBehind || told != null && (newest ?: 0L) <= told) return@launch
                val now = System.currentTimeMillis() + client.clockOffsetMs
                // One after it: Mattermost still counts a mention at the very time given. With no reply, or more of them on
                // the server than here as it is opened, all there is by now.
                client.markThreadRead(myId, teamId, rootId, if (newest == null) now else if (told == null && threadNext.containsKey(rootId)) maxOf(now, newest + 1) else newest + 1)
                    .onSuccess { toldRead[rootId] = newest ?: 0L }
            } finally {
                if (viewJobs[rootId] === coroutineContext[Job]) viewJobs.remove(rootId)
            }
        }
    }

    /**
     * Pages the thread of [rootId] on from its latest page, [perPage] posts a page, until [postId]
     * is in [threadOrders]: a reply beyond the thread's first page. The thread is loaded first
     * ([loadThread]). Stops at the thread's end ([PagedTo.NotThere]), after [max] posts asked for
     * ([PagedTo.TooFar]), or when the thread or a page does not come ([PagedTo.Failed]).
     */
    suspend fun loadThreadUntil(rootId: String, postId: String, max: Int = JUMP_MAX, perPage: Int = JUMP_PAGE): PagedTo {
        var asked = 0
        while (true) {
            val held = threadOrders.value[rootId] ?: return PagedTo.Failed
            if (postId in held) return PagedTo.Found
            val from = threadNext[rootId] ?: return PagedTo.NotThere
            if (asked >= max) return PagedTo.TooFar
            val list = try {
                client.thread(rootId, fromPost = from.id, fromCreateAt = from.createAt, perPage = perPage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return PagedTo.Failed
            }
            asked += perPage
            mergePosts(list)
            val more = list.posts.values.filter { it.id != rootId }.sortedWith(compareBy({ it.createAt }, { it.id })).map { it.id }
            threadOrders.update { m -> m[rootId]?.let { m + (rootId to (it + more).distinct()) } ?: m }
            noteThreadNext(rootId, list, after = from)
        }
    }

    /**
     * Conversations that may lack messages written after this time, that of the newest one there was:
     * the connection was lost, or what is shown was kept on the device. Until the server has said
     * what changed since ([caughtUp]).
     */
    val gaps = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Threads with all of their messages in [posts] up to this time ([UP_TO_NOW]): they came with a page of their channel, or on their own ([askWholeThread]). */
    val wholeThreads = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** Asks for a thread of [channelId]. [again]: asked for meanwhile once more. [enough]: it is too long, or not to be had. */
    private class Asking(val channelId: String) {
        var again = false
        var enough = false
    }
    private val threadsAsked = HashMap<String, Asking>()
    /** Counts the times something may have been missed: an answer asked for before doesn't tell of it. */
    @Volatile private var touches = 0
    /** Deleted on this connection, each with the message that started its thread: an answer that was on its way then still has them. */
    private val removed: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()

    private fun PostList.withoutRemoved(): PostList =
        if (posts.values.none { it.id in removed || it.rootId in removed }) this else copy(posts = posts.filterValues { it.id !in removed && it.rootId !in removed })

    /** The connection was away: what was written meanwhile isn't there. [stood]: the time of each conversation's newest message then. [alone]: that holds for these only. */
    private fun loseTouch(stood: Map<String, Long?>, alone: Boolean = false) = synchronized(threadsAsked) {
        touches++
        if (!alone) removed.clear()
        val since = gaps.updateAndGet { stood.mapValues { (_, at) -> at ?: 0L } + it }
        threadsAsked.values.removeAll { !it.enough && (!alone || it.channelId in stood) }
        val held = posts.value
        wholeThreads.update { m ->
            m.mapNotNull { (root, until) ->
                val channel = held[root]?.channelId
                if (alone && channel !in stood) root to until else since[channel]?.let { root to minOf(until, it) }
            }.toMap()
        }
    }

    /** A deleted message was brought back, as a reported one can be, and with it its replies, of which nobody tells. */
    private fun broughtBack(id: String) = synchronized(threadsAsked) {
        if (removed.remove(id) == null) return@synchronized
        removed.values.removeAll { it == id }
        threadsAsked -= id
        wholeThreads.update { it - id }
    }

    /** All that was missed in [channelId] is there now. */
    private fun caughtUp(channelId: String) = synchronized(threadsAsked) {
        if (channelId !in gaps.value) return@synchronized
        gaps.update { it - channelId }
        val held = posts.value
        wholeThreads.update { m -> m.mapValues { (root, until) -> if (held[root]?.channelId == channelId) UP_TO_NOW else until } }
    }

    /** The threads of [channelId], or all of them, are read anew before they count as whole again. */
    private fun forgetThreads(channelId: String? = null) = synchronized(threadsAsked) {
        gaps.update { if (channelId == null) emptyMap() else it - channelId }
        threadsAsked.values.removeAll { channelId == null || it.channelId == channelId }
        val held = posts.value
        wholeThreads.update { m -> if (channelId == null) emptyMap() else m.filterKeys { held[it]?.channelId != channelId } }
    }

    /** With a reply in a page of a channel ([list]) Mattermost sends its whole thread, unless threads are folded away. */
    private fun noteWholeThreads(list: PostList) {
        if (collapsedThreads) return
        // One written while the page was made can come without its thread.
        val roots = list.order.mapNotNullTo(HashSet()) { list.posts[it]?.rootId?.takeIf { root -> root in list.posts } }
        if (roots.isEmpty()) return
        dropDeleted(roots, list.posts)
        wholeThreads.update { m -> m + roots.associateWith { UP_TO_NOW } }
    }

    /** The server's answer ([there]) has all that is left of the threads of [roots]: what is held here beyond it was deleted when nobody could tell. */
    private fun dropDeleted(roots: Set<String>, there: Map<String, Post>) {
        // One written at the same moment may have been saved after the answer was made.
        val until = (there.values.maxOfOrNull { it.createAt } ?: return) - 10_000
        posts.value.values.filter { it.rootId in roots && it.createAt < until && it.id !in there && !it.id.contains(':') && it.type != "system_ephemeral" }
            .forEach { removeLocal(it.id); removed -= it.id }
    }

    /**
     * Asks for the thread of [rootId] in [channelId], up to [max] messages, into [posts] and nowhere
     * else: for the message that one of its replies quotes. Once for each thread, and a few times
     * more if it does not come. A longer one is never in [wholeThreads].
     */
    fun askWholeThread(rootId: String, channelId: String, max: Int = JUMP_MAX, perPage: Int = JUMP_PAGE): Job? {
        val mine = Asking(channelId)
        synchronized(threadsAsked) {
            if (wholeThreads.value[rootId] == UP_TO_NOW) return null
            threadsAsked[rootId]?.let { it.again = true; return null }
            threadsAsked[rootId] = mine
        }
        return scope.launch {
            var tries = 0
            while (true) {
                if (tries > 0) startWait(startWaitMs(tries))
                val got = runCatchingCancellable { readThread(rootId, max, perPage) }
                val failure = got.exceptionOrNull()
                synchronized(threadsAsked) {
                    val asking = threadsAsked[rootId]
                    when {
                        // Something may have been missed while the answer was on its way.
                        asking == null -> { threadsAsked[rootId] = mine; tries = 0 }
                        asking !== mine -> return@launch
                        got.getOrNull() == true -> { threadsAsked -= rootId; wholeThreads.update { it + (rootId to UP_TO_NOW) }; return@launch }
                        failure == null || !startTriedAgain(failure) -> { mine.enough = true; return@launch }
                        tries++ < 3 -> {}
                        // Wanted once more meanwhile, by a fresh connection say.
                        mine.again -> { mine.again = false; tries = 1 }
                        else -> { threadsAsked -= rootId; return@launch }
                    }
                }
            }
        }
    }

    /** The thread of [rootId] into [posts]; whether that is all of it. */
    private suspend fun readThread(rootId: String, max: Int, perPage: Int): Boolean {
        val there = HashMap<String, Post>()
        var last: Post? = null
        var asked = 0
        while (asked < max) {
            val list = client.thread(rootId, last?.id, last?.createAt ?: 0, perPage)
            // What changed or was deleted while this was on its way stays so.
            val held = posts.value
            mergePosts(list.copy(posts = list.posts.filter { (id, p) -> id !in removed && held[id].let { it == null || it.updateAt < p.updateAt } }))
            there += list.posts
            asked += perPage
            last = list.posts.values.filter { it.id != rootId }.maxWithOrNull(compareBy({ it.createAt }, { it.id }))
            if (!list.hasNext || last == null) {
                if (rootId in there) dropDeleted(setOf(rootId), there)
                return true
            }
        }
        return false
    }

    /** One pending "viewed" per channel, or per thread by its first message: marking B read must never cancel marking A read. */
    private val viewJobs = HashMap<String, Job>()

    /**
     * Channels, and threads by their first message, marked unread by hand: they stay so while they are
     * looked at, and count as read again when they are opened anew or written in.
     */
    private val leftUnread: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun markViewed(channelId: String) {
        if (channelId in leftUnread) return
        viewJobs.remove(channelId)?.cancel()
        viewJobs[channelId] = scope.launch {
            var newest: Long? = null
            try {
                delay(300)
                newest = channels.value[channelId]?.lastPostAt
                // Never throws: offline, the server is told the next time the channel is viewed.
                client.viewChannel(channelId)
            } finally {
                if (viewJobs[channelId] === coroutineContext[Job]) viewJobs.remove(channelId)
            }
            val ch = channels.value[channelId] ?: return@launch
            // Written since this was asked, with the channel no longer looked at: that one isn't read. How far the
            // server took it comes as an event ([readUpTo]).
            if (ch.lastPostAt != newest) return@launch
            toldOf(channelId)
            members.update { m ->
                val mem = m[channelId] ?: return@update m
                // Read up to its newest message, as the server has it: the phone's own clock may be another.
                m + (channelId to mem.copy(
                    msgCount = ch.totalMsgCount, msgCountRoot = ch.totalMsgCountRoot,
                    mentionCount = 0, mentionCountRoot = 0, lastViewedAt = maxOf(mem.lastViewedAt, ch.lastPostAt),
                ))
            }
        }
    }

    fun leaveActiveChannel() {
        activeChannelId.value = null
    }

    // ---- sending ---------------------------------------------------------------------------

    /**
     * What this server hasn't got yet: sent in the order written, kept until it is there or
     * deleted, tried again when the connection is back (see [Outbox]).
     */
    private val outbox = Outbox(
        unsentStore, scope,
        send = { u -> client.createPost(u.channelId, u.message, u.rootId, u.fileIds, u.id, u.props) },
        find = ::findOnServer,
        arrived = { u, real ->
            resolvePending(u.id, real)
            // It may be older than what came while it waited, or deleted on another device since.
            if (real.deleteAt != 0L) removeLocal(real.id)
            else timelines.update { m -> m[u.channelId]?.let { t -> m + (u.channelId to t.copy(order = newestFirst(t.order))) } ?: m }
        },
        show = { id, state -> sendStates.update { it + (id to state) } },
        refused = { _, e -> _notices.tryEmit(failureText("Message not sent", e)) },
        // Not one that got there just before its channel was left: that one was meant to.
        unwanted = { real -> if (real.channelId in channels.value) launchSafe { deletePost(real.id) } },
        mayGo = { appNeed.value == null },
        worthTrying = { appInForeground || socket.state.value == ceo.villa.matty.data.api.SocketState.Connected },
        serverNow = { System.currentTimeMillis() + client.clockOffsetMs },
    )

    /** The messages this server hasn't got yet, oldest first. */
    val unsent: StateFlow<List<Unsent>> get() = unsentStore.items

    private var lastStamp = 0L

    /** The phone's clock, and never the same twice: a message's id until the server gives it one is made of it. */
    private fun stamp(): Long = maxOf(System.currentTimeMillis(), lastStamp + 1).also { lastStamp = it }

    /**
     * Sends a message: it is in the conversation at once, and stays there until the server has it
     * or it is deleted. [files] are the uploads it goes with, so that it shows them meanwhile;
     * [fileIds] names them where only their ids are known.
     */
    fun sendMessage(
        channelId: String, rootId: String, text: String, fileIds: List<String> = emptyList(), props: JsonObject? = null,
        files: List<ceo.villa.matty.data.api.FileInfo> = fileIds.map { ceo.villa.matty.data.api.FileInfo(it) },
    ) {
        val trimmed = text.trimEnd()
        if (trimmed.isBlank() && files.isEmpty()) return
        if (trimmed.startsWith("/") && !trimmed.startsWith("//") && files.isEmpty()) {
            runCommand(channelId, rootId, trimmed)
            return
        }
        val now = stamp()
        val pendingId = "$myId:$now"
        // Never behind what the phone holds of the channel, whatever its clock says (see pendingCreateAt).
        val at = pendingCreateAt(now, posts.value.values.filter { it.channelId == channelId }.maxOfOrNull { it.createAt })
        val heard = posts.value.values.filter { it.channelId == channelId && !it.id.contains(':') }.maxOfOrNull { it.createAt } ?: 0
        val unsent = Unsent(pendingId, channelId, rootId, trimmed, files, props, writtenAt = now, shownAt = at, heard = heard)
        posts.update { it + (pendingId to pendingPost(unsent)) }
        if (rootId.isEmpty() || !collapsedThreads) prependToTimeline(channelId, pendingId)
        if (rootId.isNotEmpty()) threadOrders.update { m -> m[rootId]?.let { m + (rootId to it + pendingId) } ?: m }
        outbox.add(unsent)
    }

    /** A message on its way as a post of its conversation, with its files. */
    private fun pendingPost(u: Unsent): Post {
        val pendingId = u.id
        val at = u.shownAt
        return Post(
            id = pendingId, createAt = at, updateAt = at, userId = myId, channelId = u.channelId,
            rootId = u.rootId, message = u.message, pendingPostId = pendingId, fileIds = u.fileIds,
            props = u.props ?: JsonObject(emptyMap()),
            metadata = ceo.villa.matty.data.api.PostMetadata(files = u.files.filter { it.name.isNotEmpty() }.ifEmpty { null }),
        )
    }

    /** Sends a message that wasn't sent, at the person's word: the same one, under the same id. */
    fun retry(pendingId: String) = outbox.again(pendingId)

    /** What an earlier run, or an earlier session on this server, left unsent is in its conversations again. */
    private fun bringBackUnsent(left: List<Unsent>) {
        posts.update { m -> left.filter { it.id !in m }.associate { it.id to pendingPost(it) } + m }
        sendStates.update { m -> left.associate { it.id to if (it.held == null) SendState.Waiting else SendState.Failed } + m }
        left.map { it.channelId }.distinct().forEach { if (timelines.value[it] != null) showUnsent(it) }
        threadOrders.update { m -> m.mapValues { (root, order) -> (order + unsentIn(root)).distinct() } }
    }

    /** What is still to be sent to [channelId] stands in its timeline, at the newest end, whatever that was loaded from. */
    private fun showUnsent(channelId: String) {
        val ids = unsentStore.items.value
            .filter { it.channelId == channelId && it.id in posts.value && (it.rootId.isEmpty() || !collapsedThreads) }
            .map { it.id }.reversed()
        if (ids.isEmpty()) return
        timelines.update { m -> m[channelId]?.let { t -> m + (channelId to t.copy(order = ids + t.order.filterNot { it in ids })) } ?: m }
    }

    /** The replies still to be sent to the thread of [rootId], oldest first. */
    private fun unsentIn(rootId: String): List<String> =
        unsentStore.items.value.filter { it.rootId == rootId && it.id in posts.value }.map { it.id }

    /** Looks for [u] among the server's messages ([whereIs]). */
    private suspend fun findOnServer(u: Unsent, others: Set<String>): Whereabouts = try {
        // Replies too: with threads folded away the server would leave them out.
        val list = client.postsSince(u.channelId, lookFrom(u), collapsed = false)
        whereIs(u, myId, list.posts.values, others, full = list.posts.size >= SINCE_LIMIT)
    } catch (e: ceo.villa.matty.data.api.ApiException) {
        // No such channel for this person any more: sending it brings the server's own reason.
        if (e.status == 403 || e.status == 404) Whereabouts.NotThere else Whereabouts.NoAnswer
    } catch (e: java.io.IOException) {
        Whereabouts.NoAnswer
    } catch (e: kotlinx.serialization.SerializationException) {
        Whereabouts.NoAnswer
    }

    /** A message deleted on the server, in a conversation that may only exist as saved messages. */
    private fun forgetSaved(channelId: String, postId: String) {
        val cache = chatCache ?: return
        if (channelId.isEmpty() || timelines.value[channelId]?.loaded == true) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { cache.forgetPost(channelId, postId) }
    }

    fun removeLocal(id: String) {
        posts.value[id]?.let { keepSoon(it.channelId) }
        // With its replies: the server deletes a thread with the message that started it, and says
        // so only for that message. Shown inline (threads not folded away) they would otherwise
        // stay on screen, and be kept on the device.
        val gone = posts.value.values.filter { it.rootId == id }.mapTo(HashSet()) { it.id } + id
        gone.forEach { removed.putIfAbsent(it, id) }
        posts.update { it - gone }
        sendStates.update { it - gone }
        outbox.remove(gone)
        timelines.update { m -> m.mapValues { (_, t) -> if (t.order.any { it in gone }) t.copy(order = t.order.filterNot { it in gone }) else t } }
        threadOrders.update { m -> m.mapValues { (_, l) -> if (l.any { it in gone }) l.filterNot { it in gone } else l } }
    }

    private fun resolvePending(pendingId: String, real: Post) {
        outbox.arrivedByItself(pendingId, real)
        sendStates.update { it - pendingId }
        posts.update { it - pendingId + (real.id to (it[real.id]?.takeIf { held -> held.updateAt > real.updateAt } ?: real)) }
        timelines.update { m ->
            m.mapValues { (_, t) ->
                if (pendingId in t.order) t.copy(order = t.order.map { if (it == pendingId) real.id else it }.distinct()) else t
            }
        }
        threadOrders.update { m -> m.mapValues { (_, l) -> l.map { if (it == pendingId) real.id else it }.distinct() } }
    }

    private fun prependToTimeline(channelId: String, postId: String) {
        timelines.update { m ->
            val t = m[channelId] ?: return@update m
            if (postId in t.order) m else m + (channelId to t.copy(order = listOf(postId) + t.order))
        }
        keepSoon(channelId)
    }

    private fun runCommand(channelId: String, rootId: String, command: String) {
        val teamId = channels.value[channelId]?.teamId?.ifEmpty { null } ?: currentTeamId.value ?: teams.value.firstOrNull()?.id ?: return
        scope.launch {
            runCatchingCancellable { client.executeCommand(teamId, channelId, rootId, command) }
                .onSuccess { r ->
                    if (r.gotoLocation.isNotBlank()) _gotoLocations.tryEmit(r.gotoLocation)
                }
                .onFailure { e ->
                    // A command isn't kept to go later: its words go back into the box they were written in.
                    ceo.villa.matty.ui.chat.Drafts.append("$channelId|$rootId", command, block = true, own = true)
                    _notices.tryEmit(failureText("Couldn't run the command", e))
                }
        }
    }

    suspend fun editPost(postId: String, message: String) {
        val updated = try {
            client.editPost(postId, message)
        } catch (e: ceo.villa.matty.data.api.ApiException) {
            // The server's own sentence counts in seconds ("only allowed for 1800 seconds").
            if (e.errorId == "api.post.update_post.permissions_time_limit.app_error") throw EditWindowClosed(postEditLimitSeconds) else throw e
        }
        posts.update { it + (updated.id to withThreadOf(it[updated.id], updated)) }
    }

    /** How long after posting a message can still be edited on this server, in seconds; null when there's no limit. */
    val postEditLimitSeconds: Long? get() = config.value["PostEditTimeLimit"]?.toLongOrNull()?.takeIf { it >= 0 }

    /**
     * Whether [post] is past this server's edit window (the server refuses the edit then). Judged
     * by the server's clock, as the server will: a device a few minutes fast would otherwise grey
     * out an edit the server still takes, with no way to try.
     */
    fun editWindowClosed(post: Post, now: Long = System.currentTimeMillis() + client.clockOffsetMs): Boolean =
        postEditLimitSeconds?.let { now > post.createAt + it * 1000 } ?: false

    /** Refused by the server: the message is older than its edit window. */
    class EditWindowClosed(limitSeconds: Long?) : java.io.IOException("edit window closed"), ceo.villa.matty.data.api.ServerError {
        override val serverMessage: String = limitSeconds?.let { "this server only allows edits for ${spanWords(it)} after posting" }
            ?: "this server no longer allows editing a message this old"
    }

    suspend fun deletePost(postId: String) {
        client.deletePost(postId)
        removeLocal(postId)
    }

    suspend fun togglePin(post: Post) {
        if (post.isPinned) client.unpinPost(post.id) else client.pinPost(post.id)
        posts.update { it + (post.id to post.copy(isPinned = !post.isPinned)) }
    }

    suspend fun toggleFlag(postId: String) {
        val pref = Preference(myId, "flagged_post", postId, "true")
        if (isFlagged(postId)) {
            client.deletePreferences(myId, listOf(pref))
            preferences.update { l -> l.filterNot { it.category == "flagged_post" && it.name == postId } }
        } else {
            client.savePreferences(myId, listOf(pref))
            preferences.update { it + pref }
        }
    }

    suspend fun markUnread(post: Post) {
        client.markPostUnread(myId, post.id)
        // With threads folded away a reply marks its thread, not the channel.
        if (post.rootId.isEmpty() || !collapsedThreads) {
            leftUnread += post.channelId
            viewJobs.remove(post.channelId)?.cancel()
            timelines.update { m -> m[post.channelId]?.let { m + (post.channelId to it.copy(lastViewedAt = post.createAt - 1, unreadFrom = post.id)) } ?: m }
        } else {
            leftUnread += post.rootId
            viewJobs.remove(post.rootId)?.cancel()
        }
        runCatching { client.myChannelMember(post.channelId) }.onSuccess { m -> toldOf(m.channelId); members.update { it + (m.channelId to m) } }
    }

    // ---- reactions -------------------------------------------------------------------------

    fun toggleReaction(postId: String, emoji: String) {
        val post = posts.value[postId] ?: return
        val mine = post.metadata.reactions.orEmpty().any { it.userId == myId && it.emojiName == emoji }
        applyReaction(Reaction(myId, postId, emoji, System.currentTimeMillis()), add = !mine)
        settings.noteEmojiUsed(emoji)
        scope.launch {
            runCatchingCancellable {
                if (mine) client.removeReaction(myId, postId, emoji) else client.addReaction(myId, postId, emoji)
            }.onFailure { e ->
                applyReaction(Reaction(myId, postId, emoji), add = mine)
                _notices.tryEmit(failureText(if (mine) "Couldn't take the reaction back" else "Couldn't react", e))
            }
        }
    }

    private fun applyReaction(r: Reaction, add: Boolean) {
        posts.update { m ->
            val p = m[r.postId] ?: return@update m
            val current = p.metadata.reactions.orEmpty().filterNot { it.userId == r.userId && it.emojiName == r.emojiName }
            val next = if (add) current + r else current
            m + (p.id to p.copy(metadata = p.metadata.copy(reactions = next)))
        }
        posts.value[r.postId]?.let { keepSoon(it.channelId) }
    }

    // ---- threads ---------------------------------------------------------------------------

    suspend fun refreshThreads() {
        val teamId = currentTeamId.value ?: teams.value.firstOrNull()?.id ?: return
        threads.value = heard(client.userThreads(myId, teamId))
    }

    /** The followed threads with something unread, as the server has them. */
    suspend fun refreshUnreadThreads() {
        val selected = currentTeamId.value
        val teamId = selected ?: teams.value.firstOrNull()?.id
        unreadThreads.value = UnreadThreads(selected, if (teamId == null) emptyList() else heard(client.userThreads(myId, teamId, unreadOnly = true)))
    }

    /** Takes in what a list of threads tells of messages and people, and gives back the threads, each once. */
    private fun heard(t: ceo.villa.matty.data.api.UserThreads): List<UserThread> {
        t.threads.forEach { th -> mergeThreadRoot(th) }
        t.threads.flatMap { it.participants }.filter { it.username.isNotEmpty() }
            .forEach { u -> users.update { m -> if (m[u.id]?.username.isNullOrEmpty()) m + (u.id to u) else m } }
        ensureUsers(t.threads.map { it.post.userId })
        // A root post's mentions are drawn by name here too.
        ensureMentioned(t.threads.map { it.post })
        return t.threads.distinctBy { it.id }
    }

    /**
     * With collapsed threads, the unread threads of every team join [threads], for the list of
     * everything unread; what was held of the others stays. One held as unread that the server no
     * longer names was read elsewhere, while nothing told this device.
     */
    suspend fun loadUnreadThreads() {
        if (!collapsedThreads) return
        val before = threads.value
        val told = coroutineScope {
            teams.value.map { t -> async { t.id to client.userThreads(myId, t.id, unreadOnly = true).threads } }.awaitAll()
        }
        val found = told.flatMap { it.second }.distinctBy { it.id }
        found.forEach { mergeThreadRoot(it) }
        val ids = found.mapTo(HashSet()) { it.id }
        // Only a team that named all it has: a full page may go on. Direct messages are in every team's.
        val whole = told.filter { it.second.size < ceo.villa.matty.data.api.THREADS_ASKED }.mapTo(HashSet()) { it.first }
        fun readElsewhere(t: UserThread): Boolean {
            if (t.unreadReplies == 0 && t.unreadMentions == 0) return false
            val team = channels.value[t.post.channelId]?.teamId ?: return false
            // One an event changed meanwhile is newer than the answer.
            return (if (team.isEmpty()) whole.isNotEmpty() else team in whole) && before.any { it === t }
        }
        threads.update { l ->
            found + l.filterNot { it.id in ids }.map { if (readElsewhere(it)) it.copy(unreadReplies = 0, unreadMentions = 0) else it }
        }
    }

    /** Thread payloads carry a slimmed root post; only take the thread fields from it. */
    private fun mergeThreadRoot(th: UserThread) {
        posts.update { m ->
            val cur = m[th.post.id]
            val merged = cur?.copy(
                replyCount = th.replyCount, lastReplyAt = th.lastReplyAt,
                participants = th.participants.ifEmpty { cur.participants.orEmpty() },
                isFollowing = th.isFollowing,
            )
                // Nothing held yet: the slim copy stands in, dated "never updated" (as Mattermost's
                // own web app keeps it), so that any full copy of the post, from the server or
                // from the messages kept on the device, replaces it instead of losing to it.
                ?: th.post.copy(updateAt = 0)
            m + (th.post.id to merged)
        }
    }

    suspend fun recentMentions(): List<Post> = recentMentions(0).posts

    suspend fun recentMentions(page: Int): SearchPage {
        val teamId = currentTeamId.value ?: teams.value.firstOrNull()?.id ?: return SearchPage(emptyList(), last = true)
        val username = me.value?.username ?: return SearchPage(emptyList(), last = true)
        val list = client.searchPosts(teamId, "@$username", page)
        mergePosts(list)
        return SearchPage(list.ordered().sortedByDescending { it.createAt }, last = list.order.isEmpty())
    }

    suspend fun savedPosts(): List<Post> {
        val list = client.flaggedPosts(myId)
        mergePosts(list)
        // Saved elsewhere while nothing told this device: its menus say so too from now on.
        val untold = list.order.filterNot(::isFlagged)
        if (untold.isNotEmpty()) preferences.update { l -> l + untold.map { Preference(myId, "flagged_post", it, "true") } }
        return list.ordered().sortedByDescending { it.createAt }
    }

    suspend fun pinnedPosts(channelId: String): List<Post> {
        val list = client.pinnedPosts(channelId)
        mergePosts(list)
        return list.ordered().sortedByDescending { it.createAt }
    }

    /**
     * Search: in the current team, or from direct messages (no current team) in every team. A
     * server without the search across teams (404 or 405) is searched in the first team instead.
     */
    suspend fun search(terms: String): List<Post> = searchPage(terms).posts

    /**
     * [search], its [page]th page, in the whole team or only in the conversation [channelId]. The
     * server is asked for the conversation by the name it has for it (a direct message has one
     * too), in the team it belongs to; one of the same name in another team is left out here.
     */
    suspend fun searchPage(terms: String, page: Int = 0, channelId: String? = null): SearchPage {
        val inside = channelId?.let { channels.value[it] }
        if (channelId != null && inside == null) return SearchPage(emptyList(), last = true)
        val words = if (inside == null) terms else "in:${inside.name} $terms"
        val team = inside?.teamId?.ifEmpty { null } ?: currentTeamId.value
        val list = if (team != null) client.searchPosts(team, words, page) else try {
            client.searchPosts(null, words, page)
        } catch (e: ceo.villa.matty.data.api.ApiException) {
            if (e.status != 404 && e.status != 405) throw e
            client.searchPosts(teams.value.firstOrNull()?.id ?: return SearchPage(emptyList(), last = true), words, page)
        }
        mergePosts(list)
        // Channels from search results may be ones we have not loaded (e.g. archived).
        val found = list.ordered().filter { channelId == null || it.channelId == channelId }
        return SearchPage(found.sortedByDescending { it.createAt }, last = list.order.isEmpty())
    }

    // ---- typing ----------------------------------------------------------------------------

    private var lastTypingSent = 0L
    fun userTyping(channelId: String, parentId: String) {
        if (!settings.value.sendTyping) return
        val now = System.currentTimeMillis()
        if (now - lastTypingSent < 3_000) return
        lastTypingSent = now
        socket.sendTyping(channelId, parentId)
    }

    private suspend fun typingSweeper() {
        while (scope.isActive) {
            delay(1_000)
            val now = System.currentTimeMillis()
            if (typing.value.values.any { m -> m.values.any { it < now } }) {
                typing.update { m -> m.mapValues { (_, u) -> u.filterValues { it >= now } }.filterValues { it.isNotEmpty() } }
            }
        }
    }

    // ---- socket events ---------------------------------------------------------------------

    private suspend fun socketLoop() {
        socket.events.collect { e ->
            runCatching { handle(e) }.onFailure { Log.w("Matty", "event ${e.event} failed", it) }
        }
    }

    internal fun handle(e: WsEvent) {
        when (e.event) {
            "hello" -> tryStartAgain()
            "posted" -> onPosted(e)
            "post_edited" -> e.decodeString("post", Post.serializer())?.let { p ->
                aheadTouched(p.channelId)
                if (p.deleteAt == 0L) broughtBack(p.id)
                posts.update { m -> m + (p.id to withThreadOf(m[p.id], p)) }
                ensureMentioned(listOf(p))
                keepSoon(p.channelId)
            }
            "post_deleted" -> e.decodeString("post", Post.serializer())?.let { p -> aheadTouched(p.channelId); forgetSaved(p.channelId, p.id); removeLocal(p.id) }
            "reaction_added" -> e.decodeString("reaction", Reaction.serializer())?.let {
                ensureUsers(listOf(it.userId)); applyReaction(it, true)
            }
            "reaction_removed" -> e.decodeString("reaction", Reaction.serializer())?.let { applyReaction(it, false) }
            "typing" -> {
                val uid = e.data.str("user_id") ?: return
                if (uid == myId) return
                val key = e.channelId + "|" + (e.data.str("parent_id") ?: "")
                ensureUsers(listOf(uid))
                typing.update { m -> m + (key to ((m[key] ?: emptyMap()) + (uid to System.currentTimeMillis() + 6_000))) }
            }
            "status_change" -> {
                val uid = e.data.str("user_id") ?: return
                val st = e.data.str("status") ?: return
                if (uid == myId) ownStatusTold++
                statuses.update { it + (uid to st) }
            }
            "user_updated" -> (e.data["user"] as? JsonObject)?.let { obj ->
                runCatching { ceo.villa.matty.data.api.MattermostJson.decodeFromJsonElement(User.serializer(), obj) }.getOrNull()?.let { u ->
                    users.update { it + (u.id to u) }
                    if (u.id == myId) me.value = u
                }
            }
            // Your own system role changed: you are read again, so what Matty shows an admin follows.
            "user_role_updated" -> if (e.userId == myId) launchSafe { me.value = client.me().also { u -> users.update { it + (u.id to u) } } }
            "channel_viewed" -> {
                val cid = e.data.str("channel_id") ?: return
                val ch = channels.value[cid] ?: return
                toldOf(cid)
                members.update { m ->
                    val mem = m[cid] ?: return@update m
                    m + (cid to mem.copy(msgCount = ch.totalMsgCount, msgCountRoot = ch.totalMsgCountRoot, mentionCount = 0, mentionCountRoot = 0))
                }
            }
            "multiple_channels_viewed" -> readUpTo(e)
            // Marked unread, here or on another device: how far it is read now stands with the channel.
            "post_unread" -> readAgain(teamOf(e))
            // The channel comes with it, so nothing is asked for one the list has. Its counts are the ones kept here.
            "channel_updated" -> {
                val now = e.decodeString("channel", Channel.serializer())
                if (now == null || now.deleteAt > 0 || now.id !in channels.value) readAgain(teamOf(e))
                else {
                    toldOf(now.id)
                    channels.update { m -> m[now.id]?.let { m + (now.id to now.countedAs(it)) } ?: m }
                }
            }
            "channel_created", "channel_converted", "direct_added", "group_added",
            "channel_deleted", "channel_restored", "channel_member_updated" -> readAgain(teamOf(e))
            "user_added", "user_removed" -> {
                // Somebody joined or left a channel whose members are cached: keep the cached list true.
                val who = e.data.str("user_id").orEmpty().ifEmpty { e.userId }
                val where = e.channelId
                if (who.isNotEmpty() && where.isNotEmpty() && where in channelMemberIds.value) {
                    if (e.event == "user_added") {
                        ensureUsers(listOf(who))
                        channelMemberIds.update { m -> m[where]?.let { ids -> if (who in ids) m else m + (where to ids + who) } ?: m }
                    } else {
                        channelMemberIds.update { m -> m[where]?.let { ids -> m + (where to ids - who) } ?: m }
                    }
                }
                if (e.userId == myId || e.data.str("user_id") == myId) readAgain(EACH_TEAM)
            }
            "added_to_team", "leave_team", "update_team" -> readAgain(THE_TEAMS)
            "sidebar_category_created", "sidebar_category_updated", "sidebar_category_deleted", "sidebar_category_order_updated" ->
                launchSafe {
                    // Saving preferences names no team, and may have made a direct message a favorite in each.
                    val changed = if (e.teamId.isNotEmpty()) listOf(e.teamId) else teams.value.map { it.id }
                    changed.forEach { tid -> sidebar.refresh(tid) }
                }
            // What roles may do, or the reader's place in a team: what is offered in a channel follows.
            "role_updated", "memberrole_updated", "channel_scheme_updated" -> channelRights.forget()
            "preferences_changed" -> e.decodeString("preferences", ListSerializer(Preference.serializer()))?.let { list ->
                threadModeMayChange { preferences.update { cur -> cur.filterNot { p -> list.any { it.category == p.category && it.name == p.name } } + list } }
            }
            "preferences_deleted" -> e.decodeString("preferences", ListSerializer(Preference.serializer()))?.let { list ->
                threadModeMayChange { preferences.update { cur -> cur.filterNot { p -> list.any { it.category == p.category && it.name == p.name } } } }
            }
            "emoji_added" -> e.decodeString("emoji", CustomEmoji.serializer())?.let { em -> customEmojis.update { it + (em.name to em) } }
            "open_dialog" -> e.decodeString("dialog", OpenDialogRequest.serializer())?.let { _dialogs.tryEmit(it) }
            "ephemeral_message" -> e.decodeString("post", Post.serializer())?.let { p ->
                val eph = p.copy(type = "system_ephemeral")
                posts.update { it + (eph.id to eph) }
                if (eph.rootId.isEmpty() || !collapsedThreads) prependToTimeline(eph.channelId, eph.id)
                if (eph.rootId.isNotEmpty()) threadOrders.update { m -> m[eph.rootId]?.let { if (eph.id in it) m else m + (eph.rootId to it + eph.id) } ?: m }
            }
            "thread_updated" -> e.decodeString("thread", UserThread.serializer())?.let { th ->
                mergeThreadRoot(th)
                threads.update { l -> listOf(th) + l.filterNot { it.id == th.id } }
                // One of the team the list is of (or of direct messages, which belong to every team).
                val team = channels.value[th.post.channelId]?.teamId
                unreadThreads.update { u -> if (u == null || (!team.isNullOrEmpty() && u.teamId != null && team != u.teamId)) u else u.copy(threads = unreadThreadsWith(u.threads, th)) }
            }
            "thread_read_changed" -> {
                // One thread with what is left unread in it, every thread of a channel, or all of them.
                val tid = e.data.str("thread_id")
                val shown = currentTeamId.value ?: teams.value.firstOrNull()?.id
                if (tid == null && e.channelId.isEmpty() && e.teamId.isNotEmpty() && e.teamId != shown) return
                fun count(key: String) = (e.data[key] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0
                val read = { l: List<UserThread> -> threadsRead(l, tid, e.channelId, count("unread_replies"), count("unread_mentions")) }
                threads.update(read)
                unreadThreads.update { u -> u?.copy(threads = read(u.threads).filter { it.unreadReplies > 0 || it.unreadMentions > 0 }) }
            }
            // A plugin switched on, off or replaced by another version: which native modules apply
            // (and what they may expect of their plugin) follows the server's list.
            "plugin_enabled" -> {
                refreshPlugins()
                enabledPluginId(e.data)?.let { _pluginsEnabled.tryEmit(it) }
            }
            "plugin_disabled" -> refreshPlugins()
            "config_changed" -> (e.data["config"] as? JsonObject)?.let { obj ->
                threadModeMayChange { config.value = obj.mapValues { (_, v) -> (v as? JsonPrimitive)?.content ?: v.toString() } }
                // What it now requires: more at once; less only once a read of its own says so.
                policyKeeper.pushed(config.value)
                systemWide.pushed(config.value)
                launchSafe { readConfig() }
            }
            // Requirements arrive with a licence, and so does the system-wide notification (Mattermost's
            // own app reads the config again too).
            "license_changed" -> launchSafe { readConfig() }
        }
    }

    /**
     * Conversations read, here or on another device, each up to the server's time that comes with it
     * ("channel_times"). Every message read on this phone comes back as this, so the server is asked only
     * where the phone has a newer one than that, or doesn't know the channel: how much is unread there,
     * only the server can say.
     */
    private fun readUpTo(e: WsEvent) {
        val times = (e.data["channel_times"] as? JsonObject).orEmpty()
            .mapNotNull { (id, at) -> (at as? JsonPrimitive)?.longOrNull?.let { id to it } }
        if (times.isEmpty()) return readAgain(EACH_TEAM)
        val known = channels.value
        val (read, unsure) = times.partition { (id, at) -> id in members.value && known[id].let { it != null && it.lastPostAt <= at } }
        unsure.forEach { (id, _) -> readAgain(known[id]?.teamId?.ifEmpty { null } ?: EACH_TEAM) }
        read.forEach { (id, _) -> toldOf(id) }
        // All in one go: "Mark all as read" names every channel of a team.
        members.update { m ->
            m + read.mapNotNull { (id, at) ->
                val ch = known[id] ?: return@mapNotNull null
                m[id]?.let { id to it.copy(msgCount = ch.totalMsgCount, msgCountRoot = ch.totalMsgCountRoot, mentionCount = 0, mentionCountRoot = 0, lastViewedAt = at) }
            }
        }
    }

    /** The team an event is about, or each of them when it names none. */
    private fun teamOf(e: WsEvent) = e.teamId.ifEmpty { e.data.str("team_id").orEmpty() }.ifEmpty { EACH_TEAM }

    /** What events asked to have read again and isn't being read yet: teams, [EACH_TEAM] or [THE_TEAMS]. */
    private val toReadAgain = LinkedHashSet<String>()
    private var readingAgain = false

    /**
     * Reads a team again because an event said that something in it changed: at once, and whatever
     * more events ask for meanwhile in one further read a moment later. However many events come,
     * and whoever has them sent, one read goes on at a time.
     */
    private fun readAgain(what: String) {
        synchronized(toReadAgain) {
            toReadAgain += what
            if (readingAgain) return
            readingAgain = true
        }
        launchSafe {
            while (true) {
                val asked = synchronized(toReadAgain) { toReadAgain.toSet().also { toReadAgain.clear(); readingAgain = it.isNotEmpty() } }
                if (asked.isEmpty()) break
                val reads: List<suspend () -> Unit> = if (THE_TEAMS in asked) listOf { loadTeams() }
                else (if (EACH_TEAM in asked) teams.value.map { it.id } else asked).map { id -> suspend { loadTeam(id) } }
                for (read in reads) try { read() } catch (t: Throwable) {
                    // Only the session's own end ends this: no answer, however odd, may stop what later events ask for.
                    currentCoroutineContext().ensureActive()
                    runCatching { Log.w("Matty", "reading a team again failed", t) }
                }
                delay(READ_AGAIN_MS)
            }
        }
    }

    /**
     * Replies folded into threads, or shown inline: the two are different timelines. When a
     * change made elsewhere (in the web app, by an admin) switches between them, every timeline
     * held is of the wrong kind, and so is anything about to be saved from one: they are dropped,
     * and the conversation on screen is loaded again as the new kind.
     */
    private fun threadModeMayChange(change: () -> Unit) {
        val before = collapsedThreads
        change()
        if (collapsedThreads == before) return
        synchronized(saving) { saving.values.forEach { it.cancel() }; saving.clear() }
        timelines.value.keys.forEach { dropTimeline(it) }
        forgetThreads()
        activeChannelId.value?.let { open -> launchSafe { loadLatest(open) } }
    }

    private fun onPosted(e: WsEvent) {
        val post = e.decodeString("post", Post.serializer()) ?: return
        ensureUsers(listOf(post.userId))
        ensureMentioned(listOf(post))
        // Our own pending message coming back: swap it in place. Only the reader's own message, still
        // waiting in this conversation, is one; everything else is a new message.
        val waiting = if (post.userId == myId && post.pendingPostId != post.id) posts.value[post.pendingPostId] else null
        if (waiting != null && waiting.pendingPostId == waiting.id && waiting.channelId == post.channelId) {
            resolvePending(post.pendingPostId, post)
        } else {
            // A plugin can change a message before the server tells that it was written.
            posts.update { m -> m + (post.id to (m[post.id]?.takeIf { it.updateAt > post.updateAt } ?: post)) }
            if (post.rootId.isEmpty() || !collapsedThreads) prependToTimeline(post.channelId, post.id)
            if (post.rootId.isNotEmpty()) {
                threadOrders.update { m -> m[post.rootId]?.let { if (post.id in it) m else m + (post.rootId to it + post.id) } ?: m }
                posts.update { m ->
                    val root = m[post.rootId] ?: return@update m
                    val parts = (root.participants.orEmpty().filterNot { it.id == post.userId } +
                        (users.value[post.userId] ?: User(post.userId)))
                    m + (root.id to root.copy(replyCount = root.replyCount + 1, lastReplyAt = post.createAt, participants = parts))
                }
            }
        }
        // What they were typing is here now.
        typing.update { m ->
            val key = post.channelId + "|" + post.rootId
            val others = m[key]?.minus(post.userId) ?: return@update m
            if (others.isEmpty()) m - key else m + (key to others)
        }
        // Unread bookkeeping.
        val isRoot = post.rootId.isEmpty()
        val counted = if (post.isCounted) 1 else 0
        toldOf(post.channelId)
        channels.update { m ->
            val ch = m[post.channelId] ?: return@update m
            m + (ch.id to ch.copy(
                lastPostAt = post.createAt,
                totalMsgCount = ch.totalMsgCount + counted,
                totalMsgCountRoot = ch.totalMsgCountRoot + if (isRoot) counted else 0,
                lastRootPostAt = if (isRoot) post.createAt else ch.lastRootPostAt,
            ))
        }
        if (!channels.value.containsKey(post.channelId)) {
            // A brand-new DM/GM: fetch it so it shows up in the list.
            launchSafe {
                val ch = client.channel(post.channelId)
                val member = runCatchingCancellable { client.myChannelMember(ch.id) }.getOrNull()
                // Or the last word in a channel just left or archived, come after it went: that doesn't bring it back.
                if (!ch.isDmOrGm && (member == null || ch.deleteAt > 0)) return@launchSafe
                channels.update { it + (ch.id to ch) }
                if (member != null) members.update { it + (member.channelId to member) }
            }
        }
        val mentions = e.decodeString("mentions", ListSerializer(String.serializer())).orEmpty()
        val mentioned = myId in mentions
        val viewing = readingChannel == post.channelId
        if (post.userId == myId) {
            leftUnread -= post.channelId
            if (!isRoot) leftUnread -= post.rootId
            markViewed(post.channelId)
            return
        }
        val inThreadOnScreen = !isRoot && readingThread == post.rootId
        if (inThreadOnScreen) markThreadRead(post.rootId)
        if (viewing) {
            markViewed(post.channelId)
            // Read as it arrives: don't draw a "NEW" divider above it unless one is already showing.
            timelines.update { m ->
                val t = m[post.channelId] ?: return@update m
                val alreadyUnread = t.order.any { id -> id != post.id && posts.value[id]?.let { it.createAt > t.lastViewedAt && it.userId != myId } == true }
                if (alreadyUnread) m else m + (post.channelId to t.copy(lastViewedAt = maxOf(t.lastViewedAt, post.createAt)))
            }
        } else {
            if (mentioned) members.update { m ->
                val mem = m[post.channelId] ?: return@update m
                m + (mem.channelId to mem.copy(
                    mentionCount = mem.mentionCount + 1,
                    mentionCountRoot = mem.mentionCountRoot + if (isRoot) 1 else 0,
                ))
            }
        }
        val channelType = e.data.str("channel_type").orEmpty()
        val muted = members.value[post.channelId]?.isMuted == true
        val dm = channelType == "D" || channelType == "G"
        // Mattermost names the reader in "mentions" of every direct and group message, and in "followers" of a reply
        // in a thread they follow when they want to hear of those.
        val wanted = if (dm) settings.value.notifyAllDms || me.value?.username?.let { ceo.villa.matty.ui.chat.Mentions.names(post.message, it) } == true
        else mentioned || myId in e.decodeString("followers", ListSerializer(String.serializer())).orEmpty()
        // A muted conversation and Do Not Disturb hold all of it back, as they do a push.
        if (wanted && !viewing && !inThreadOnScreen && !post.isSystem && !muted && statuses.value[myId] !in QUIET) {
            _alerts.tryEmit(post to e)
        }
    }

    /** Whether [post], which alerts, was read since, here or on another device: nothing is unread any more where it stands. */
    fun readMeanwhile(post: Post): Boolean {
        if (post.rootId.isNotEmpty() && collapsedThreads)
            return threads.value.firstOrNull { it.id == post.rootId }?.let { it.lastReplyAt >= post.createAt && it.unreadReplies == 0 } == true
        val ch = channels.value[post.channelId] ?: return false
        return post.isCounted && ch.id in members.value && !unreadOf(ch).unread
    }

    // ---- misc ------------------------------------------------------------------------------

    fun launchSafe(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Matty", "background op failed", e)
        }
    }

    /**
     * Something the user asked for (delete, pin, share…), run on the session's scope so it
     * finishes even when the sheet, dialog or screen that started it closes straight away. A
     * real failure becomes a notice; being cancelled (signing out) is never reported as one.
     */
    fun launchAction(failure: String, block: suspend () -> Unit): Job = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Matty", failure, e)
            _notices.tryEmit(failureText(failure, e))
        }
    }

    /**
     * Like [launchAction], for a screen that wants the result (to navigate, close a dialog…):
     * the work runs on the session's scope and reports its own failure, so it finishes and is
     * reported even if the screen closes meanwhile; only the screen's follow-up is skipped then.
     * Null when it failed.
     */
    suspend fun <T> runAction(failure: String, block: suspend () -> T): T? = scope.async {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Matty", failure, e)
            _notices.tryEmit(failureText(failure, e))
            null
        }
    }.await()

    /** [failure], with the server's own reason when it gave one; never an exception's internals. */
    fun failureText(failure: String, e: Throwable): String = when {
        e is ceo.villa.matty.data.api.ServerError -> e.serverMessage?.let { "$failure: $it" } ?: e.appWords?.let { "$failure. $it" } ?: failure
        ceo.villa.matty.data.net.NetErrors.isUntrustedCert(e) -> ceo.villa.matty.data.net.NetErrors.UNTRUSTED_CERT
        ceo.villa.matty.data.net.NetErrors.isUnreachable(e) -> "$failure. Couldn't reach $siteName."
        else -> failure
    }

    fun emitNotice(text: String) { _notices.tryEmit(text) }

    /** Whether a post is still up (not deleted). When the server can't be asked, assume it is. */
    suspend fun postStillThere(postId: String): Boolean = try {
        client.post(postId).deleteAt == 0L
    } catch (e: ceo.villa.matty.data.api.ApiException) {
        e.status != 404 && e.status != 403
    } catch (e: java.io.IOException) {
        true
    }

    /** Changes what is given of who the reader is. The rest isn't sent, so a copy here that is behind never undoes a change made elsewhere. */
    suspend fun updateProfile(firstName: String? = null, lastName: String? = null, nickname: String? = null, position: String? = null) {
        val u = client.patchMe(profilePatch(firstName, lastName, nickname, position))
        me.value = u
        users.update { it + (u.id to u) }
    }

    @Suppress("unused")
    private val stringMap = MapSerializer(String.serializer(), String.serializer())
}

/** The body of `PUT /users/me/patch`, with only what is given: the server leaves the rest as it is. */
internal fun profilePatch(firstName: String?, lastName: String?, nickname: String?, position: String?): JsonObject = buildJsonObject {
    firstName?.let { put("first_name", it) }
    lastName?.let { put("last_name", it) }
    nickname?.let { put("nickname", it) }
    position?.let { put("position", it) }
}

/**
 * The id of the plugin a `plugin_enabled` event is about. Its data carries the plugin's manifest,
 * as an object (as Mattermost sends it) or as a string of JSON; null when it names none.
 */
internal fun enabledPluginId(data: JsonObject): String? {
    val manifest = when (val m = data["manifest"]) {
        is JsonObject -> m
        is JsonPrimitive -> if (m.isString) runCatching { MattermostJson.parseToJsonElement(m.content) as? JsonObject }.getOrNull() else null
        else -> null
    }
    return manifest?.str("id")?.takeIf { it.isNotEmpty() }
}

/** A length of time in plain words: "45 seconds", "30 minutes", "1 hour", "2 days". */
fun spanWords(seconds: Long): String {
    fun n(count: Long, unit: String) = "$count $unit" + if (count == 1L) "" else "s"
    return when {
        seconds < 60 -> n(seconds, "second")
        seconds < 3600 -> n(seconds / 60, "minute")
        seconds < 86_400 -> n(seconds / 3600, "hour")
        else -> n(seconds / 86_400, "day")
    }
}

/** How many posts one "since" answer holds at most (Mattermost's own limit): at it, more may be missing. */
private const val SINCE_LIMIT = 1000

/** Mattermost's name for having no channel in a team. */
private const val NO_CHANNELS = "app.channel.get_channels.not_found.app_error"

/** The statuses in which nothing alerts: Do Not Disturb and Out of Office. */
private val QUIET = setOf("dnd", "ooo")

/** In what is to be read again: each team, and the list of teams with everything in it. A team's id is neither. */
private const val EACH_TEAM = "each"
private const val THE_TEAMS = "teams"

/** How often people's statuses are asked for while Matty is in front. */
private const val STATUSES_MS = 60_000L

/** How long a read that events asked for waits after the one before it. */
private const val READ_AGAIN_MS = 1_000L

/**
 * Which posts of a "since" answer join a timeline ([order], newest first): the ones new to it and
 * not deleted, and only within the stretch that's loaded. An old message edited further back than
 * the timeline reaches would land past its end and leave a hole before it (and the next "load
 * older" would start from there, skipping the hole for good).
 */
internal fun sinceAdditions(order: List<String>, hasMoreOlder: Boolean, known: Map<String, Post>, answer: List<Post>, collapsed: Boolean): List<String> {
    val oldest = order.lastOrNull { !it.contains(':') }?.let { known[it]?.createAt }
    val floor = if (hasMoreOlder && oldest != null) oldest else Long.MIN_VALUE
    val have = order.toHashSet()
    return answer.filter { (!collapsed || it.rootId.isEmpty()) && it.deleteAt == 0L && it.createAt >= floor && it.id !in have }.map { it.id }
}

/**
 * The time a message being sent is stamped with: the phone's [clock], or one millisecond after
 * [newestHeld] (the newest post the phone holds of that channel) when that is not earlier, so the
 * message never sits behind what was there when it was written, even on a phone whose clock is
 * behind the server's.
 */
internal fun pendingCreateAt(clock: Long, newestHeld: Long?): Long =
    if (newestHeld == null || newestHeld < clock) clock else newestHeld + 1

/**
 * Whether a start whose reads failed with [failure] is tried again: every failure but two-factor
 * authentication the account still needs, and a server answer other than 408, 429 or 500 and
 * above. A 401 that is not Mattermost's own ([OneOff.mattermosts401]) is no answer of the server's
 * and is tried again. So is an untrusted certificate; nothing about it is ever accepted.
 */
internal fun startTriedAgain(failure: Throwable): Boolean = when {
    TwoFactor.isRequired(failure) -> false
    failure is ceo.villa.matty.data.api.ApiException -> failure.status == 408 || failure.status == 429 || failure.status >= 500 ||
        failure.status == 401 && !OneOff.mattermosts401(failure)
    else -> true
}

/** How long Matty in front waits after the [failures]th failed start in a row: 2 s, 4 s, 8 s, 16 s, then 30 s. */
internal fun startWaitMs(failures: Int): Long = (1_000L shl failures.coerceIn(1, 5)).coerceAtMost(30_000L)

/**
 * [new], as the server sent it, with who replied and when as in [held] where it doesn't say: an edited
 * message, and those found by a search or listed as saved or pinned, come without it.
 */
internal fun withThreadOf(held: Post?, new: Post): Post =
    if (held == null || new.participants != null) new
    else new.copy(participants = held.participants, lastReplyAt = maxOf(new.lastReplyAt, held.lastReplyAt), isFollowing = new.isFollowing ?: held.isFollowing)
