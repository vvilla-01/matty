package ceo.villa.matty.ui.chat

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import ceo.villa.matty.container
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FieldHint
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.picker.ExpressionPicker
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.data.giphy.GiphyClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun ThreadScreen(nav: Navigator, rootId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val orders by repo.threadOrders.collectAsState()
    val posts by repo.posts.collectAsState()
    val users by repo.users.collectAsState()
    val sendStates by repo.sendStates.collectAsState()
    var failed by remember { mutableStateOf<Throwable?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(rootId, tries) {
        failed = null
        ceo.villa.matty.data.runCatchingCancellable { repo.loadThread(rootId) }.onSuccess { loaded = true }.onFailure { failed = it }
    }
    // The repository marks its new replies read while it is the page on top, and alerts for none of them.
    val onTop = nav.top == Route.Thread(rootId)
    DisposableEffect(rootId, onTop) {
        repo.threadOnTop(rootId, onTop)
        onDispose { repo.threadOnTop(rootId, false) }
    }
    val root = posts[rootId]
    val ids = orders[rootId]
    val rows = remember(ids, posts, sendStates) {
        val list = threadNewestFirst(ids.orEmpty().mapNotNull { posts[it] }.filter { it.deleteAt == 0L }, sendStates)
        buildRows(list, 0, repo.myId, sendStates, inThread = true)
    }
    val channels by repo.channels.collectAsState()
    val ch = root?.let { channels[it.channelId] }
    var following by remember(root?.isFollowing) { mutableStateOf(root?.isFollowing ?: true) }
    var picker by remember { mutableStateOf<Pair<PickerMode, (String) -> Unit>?>(null) }
    var reactTo by remember { mutableStateOf<Post?>(null) }
    var sheetFor by remember { mutableStateOf<Post?>(null) }
    var whoFor by remember { mutableStateOf<Pair<Post, String>?>(null) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }

    Column(Modifier.fillMaxSize().background(c.background).imePadding()) {
        FloatingTopBar("Thread", subtitle = ch?.let { if (it.isDmOrGm) repo.channelTitle(it) else "#" + repo.channelTitle(it) }, onBack = { nav.pop() }) {
            if (repo.collapsedThreads && root != null) Pill {
                PillIconButton(if (following) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsNone, if (following) "Unfollow thread" else "Follow thread") {
                    val teamId = ch?.teamId?.ifEmpty { null } ?: repo.currentTeamId.value ?: return@PillIconButton
                    val follow = !following
                    scope.launch {
                        val done = repo.runAction(if (follow) "Couldn't follow the thread" else "Couldn't unfollow the thread") { repo.client.followThread(repo.myId, teamId, rootId, follow) }
                        if (done != null) following = follow
                    }
                }
            }
        }
        Box(Modifier.weight(1f)) {
            // As in the channel: the reply pill floats over the thread, and rises as it opens.
            val dockHeight = remember { mutableStateOf(if (root != null) 120.dp else 0.dp) }
            var dock by dockHeight
            // As in the channel: reading back up the thread slides the reply pill away.
            val scrollAway = rememberScrollAway(rootId)
            val threadList = rememberLazyListState()
            // The replies by others that arrived below what you have had on screen, for the pill.
            val newReplies = rememberNewReplies(rootId, threadList, rows, repo.myId)
            // A message asked for in this thread: in the middle and lit, once the thread has loaded and
            // paged on to it (up to 1,000 posts past its first 200). When it does not come, a notice says why.
            val jumps = JumpToPost(nav, threadList, rows, ours = { it.inThread && it.rootId == rootId }) { f ->
                kotlinx.coroutines.withTimeoutOrNull(JUMP_WAIT_MS) { androidx.compose.runtime.snapshotFlow { loaded || failed != null }.first { it } }
                val paged = if (loaded) repo.loadThreadUntil(rootId, f.postId) else ceo.villa.matty.data.repo.PagedTo.Failed
                threadJumpNotice(paged)?.let { repo.emitNotice(it) }
                paged == ceo.villa.matty.data.repo.PagedTo.Found
            }
            // As in the channel: the thread follows its newest reply, yours always when it has just arrived.
            FollowNewest(threadList, rootId, rows, repo.myId, jumps) { newest, followed ->
                newReplies.decided(newest, followed, threadList.firstVisibleKey() as? String)
            }
            ScrollAwayEffects(scrollAway, threadList, keep = editing != null || typingHere("${root?.channelId}|$rootId") ||
                ceo.villa.matty.ui.ShareInbox.target == "thread:$rootId")
            ReportDock("thread:$rootId", root != null && !scrollAway.hidden, dockHeight)
            val bar = ceo.villa.matty.ui.BottomChrome.barSpace
            val lineRoom = ceo.villa.matty.ui.connectionLineRoom(ceo.villa.matty.ui.connectionLostNow() != null)
            // Why there is nothing to show; a thread already held stays up whatever became of asking again.
            val why = failed.takeIf { ids == null || root == null }
            when {
                why != null && threadGone(why) -> EmptyState(Icons.Outlined.Search, "This thread isn't available", "It may have been deleted.")
                why != null -> Box(Modifier.padding(top = lineRoom)) { LoadFailed(Icons.Outlined.Forum, repo.failureText("Couldn't load the thread", why)) { tries++ } }
                ids == null -> CenteredLoading(Modifier.padding(RoomBelow(dockHeight, bar)))
                else -> MessageList(
                    rows = rows, state = threadList, users = users, padding = RoomBelow(dockHeight, DockClearance + bar, top = 8.dp + lineRoom),
                    modifier = Modifier.nestedScroll(scrollAway.connection),
                    hasMore = false, loadingMore = false, onLoadMore = {},
                    onLongPress = { sheetFor = it }, onReact = { reactTo = it }, onShowReactions = { p, e -> whoFor = p to e },
                    flash = jumps.flash,
                )
            }
            if (root != null) ComposerDock(inView = !scrollAway.hidden, Modifier.align(Alignment.BottomCenter), riseOnOpen = true, onHeight = { dock = it }) {
                TypingIndicator(root.channelId, rootId)
                // The server takes nothing more there: no message box that looks as if it did.
                if (ch == null) Text("You can't reply here. The channel is archived, or you're not in it.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp))
                else Composer(root.channelId, rootId, "Reply to thread", editing, { editing = null }, { mode, insert -> picker = mode to insert },
                    active = nav.top == Route.Thread(rootId),
                    reveal = if (scrollAway.hidden) ({ scrollAway.show() }) else null)
            }
            // Over the dock, as the channel's pill is; it follows the reply pill down when that
            // slides away, resting just above the navigation bar.
            val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val drop by animateDpAsState(
                if (scrollAway.hidden) (dock - navBottom).coerceAtLeast(0.dp) else 0.dp,
                spring(stiffness = Spring.StiffnessMediumLow), label = "newRepliesDrop",
            )
            if (ids != null && why == null) NewRepliesPill(newReplies, threadList, jumps,
                Modifier.align(Alignment.BottomEnd).padding(end = 12.dp).padding(RoomBelow(dockHeight, 8.dp + bar)).offset { IntOffset(0, drop.roundToPx()) })
            ceo.villa.matty.ui.ConnectionLine(nav.top == Route.Thread(rootId), Modifier.align(Alignment.TopCenter).padding(top = 2.dp))
        }
    }
    val ctx = LocalContext.current
    picker?.let { (mode, insert) ->
        ExpressionPicker(mode == PickerMode.Gif, gifsOffered(repo), onEmoji = { insert(":$it:"); ctx.container.settings.noteEmojiUsed(it) }, onGif = { g ->
            val md = GiphyClient.markdownFor(g)
            if (ctx.container.settings.value.sendGifsImmediately && root != null) repo.sendMessage(root.channelId, rootId, md) else insert(md)
            picker = null
        }, onDismiss = { picker = null })
    }
    reactTo?.let { p -> ExpressionPicker(false, false, { repo.toggleReaction(p.id, it); reactTo = null }, null) { reactTo = null } }
    sheetFor?.let { p -> MessageActionsSheet(nav, p, { sheetFor = null }, { reactTo = p }, { editing = p.id to p.message }, inThread = true) }
    whoFor?.let { (p, e) -> ReactionsWhoSheet(p, e) { whoFor = null } }
}

/** Whether the server said there is no such thread for this person, rather than failing to answer. */
internal fun threadGone(e: Throwable): Boolean = e is ceo.villa.matty.data.api.ApiException && (e.status == 404 || e.status == 403)

/**
 * A thread's [replies], newest first, as its list shows them. Your own replies still being sent
 * ([sending] says [SendState.Sending][ceo.villa.matty.data.repo.SendState.Sending]) come first,
 * so the list follows them there even when a reply from somebody else carries a later time of the
 * server's. One that failed sorts by its own time, which is never behind what the phone held of
 * the channel when it was written ([ceo.villa.matty.data.repo.pendingCreateAt]): it keeps its
 * place below the replies it came after, and newer ones pass it, as in the channel, once their
 * time is later than its stamp (on a phone whose clock is ahead, that takes as long as it is ahead).
 */
internal fun threadNewestFirst(replies: List<Post>, sending: Map<String, ceo.villa.matty.data.repo.SendState>): List<Post> =
    replies.sortedWith(compareByDescending<Post> { sending[it.id] == ceo.villa.matty.data.repo.SendState.Sending }.thenByDescending { it.createAt })

/**
 * What each Search page on the stack holds: its words, what they found and where its list was.
 * A result opened over the page (its thread) and Back find them as they were. What a page held
 * goes once it is off the stack (on Back, or when another Search page opens).
 */
class SearchKept {
    class Page(initial: String, channelId: String? = null) {
        var query by mutableStateOf(initial)
        /** The one conversation searched in; null: everywhere. */
        var channelId by mutableStateOf(channelId)
        /** What was searched for last: the pages after the first are of it, whatever is typed since. */
        private var searched by mutableStateOf("" to channelId)
        /** The words the results are of. */
        val searchedWords: String get() = searched.first
        val more = MorePosts()
        var results by mutableStateOf<List<Post>?>(null)
        /** Why the last search came to nothing, when it failed; never shown as no results. */
        var failed by mutableStateOf<String?>(null)
        /** Whether a search was asked for (the page opened with words, or Search was pressed). */
        var asked = initial.isNotBlank()
        var firstItem = 0
        var firstItemOffset = 0

        /**
         * What the page does when it shows: nothing over the results it holds, the search again
         * when one was asked and nothing came back (the page was left while it ran), else the
         * keyboard for the words.
         */
        fun onShow(): OnShow = when {
            results != null -> OnShow.AsItWas
            asked -> OnShow.Search
            else -> OnShow.Type
        }

        /**
         * Searches for [words] with [find] and keeps what came back, or, for a failure, no results
         * and what [why] says of it: the page asks again when it next shows. A search
         * called off midway (the page was left) keeps nothing, so the page searches again when it
         * shows ([onShow]).
         */
        suspend fun search(words: String, why: (Throwable) -> String, find: suspend (String) -> List<Post>) {
            val asked = words to channelId
            ceo.villa.matty.data.runCatchingCancellable { find(words) }
                .onSuccess { results = it; failed = null; searched = asked; more.after(it) }
                .onFailure { results = null; failed = why(it); more.after(null) }
        }

        /** The page after what is held, of the same search. */
        suspend fun loadMore(why: (Throwable) -> String, find: suspend (words: String, page: Int, channelId: String?) -> ceo.villa.matty.data.repo.SearchPage) {
            val (words, place) = searched
            more.load(results ?: return, why) { find(words, it, place) }?.let { results = it }
        }
    }

    enum class OnShow { AsItWas, Search, Type }

    private val pages = java.util.IdentityHashMap<Route, Page>()

    /** The page of [route], the very entry on [stack]. */
    fun page(route: Route.Search, stack: List<Route>): Page {
        keepOnly(stack)
        return pages.getOrPut(route) { Page(route.initial, route.channelId) }
    }

    /** [stack] changed: pages no longer on it go. */
    fun keepOnly(stack: List<Route>) {
        pages.keys.retainAll { k -> stack.any { it === k } }
    }
}

/** Search across the current team (from direct messages, every team) or in one conversation, with jump-to-message. */
@Composable
fun SearchScreen(nav: Navigator, route: Route.Search) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val page = remember(route) { nav.searchKept.page(route, nav.stack) }
    val query = page.query
    val results = page.results
    var busy by remember { mutableStateOf(false) }
    val running = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val users by repo.users.collectAsState()
    val list = rememberLazyListState(page.firstItem, page.firstItemOffset)
    DisposableEffect(list) { onDispose { page.firstItem = list.firstVisibleItemIndex; page.firstItemOffset = list.firstVisibleItemScrollOffset } }
    fun run() {
        val words = page.query
        if (words.isBlank()) return
        page.asked = true
        busy = true
        // One search at a time: an older answer never lands on a newer question.
        running[0]?.cancel()
        running[0] = scope.launch {
            page.search(words.trim(), { repo.failureText("Couldn't search", it) }) { repo.searchPage(it, 0, page.channelId).posts }
            // A new search shows its results from the top; only the return from a result keeps the place.
            list.requestScrollToItem(0)
            busy = false
        }
    }
    LaunchedEffect(Unit) {
        when (page.onShow()) {
            SearchKept.OnShow.AsItWas -> {}
            SearchKept.OnShow.Search -> run()
            SearchKept.OnShow.Type -> runCatching { focus.requestFocus() }
        }
    }
    Column(Modifier.fillMaxSize().background(c.background)) {
        val place = page.channelId?.let { repo.channels.value[it] }
        FloatingTopBar("Search", subtitle = if (place != null) null else repo.teams.value.firstOrNull { it.id == repo.currentTeamId.value }?.displayName, onBack = { nav.pop() })
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(24.dp)).background(c.pill).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = c.textSecondary)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                BasicTextField(query, { page.query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text),
                    cursorBrush = SolidColor(c.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { run() }), modifier = Modifier.fillMaxWidth().focusRequester(focus)) { field ->
                    // Inside the field, so a screen reader says what it is for.
                    Box {
                        FieldHint(if (place != null) "Messages, from:user, #tags" else "Messages, from:user, in:channel, #tags", query.isEmpty())
                        field()
                    }
                }
            }
        }
        // The one conversation searched in, by the name people know it by; without it, everywhere.
        if (page.channelId != null) SearchPlaceChip(place?.let { if (it.isDmOrGm) repo.channelTitle(it) else "#" + repo.channelTitle(it) } ?: "a conversation you left") {
            page.channelId = null
            if (page.asked) run()
        }
        val loadMore = { scope.launch { page.loadMore({ repo.failureText("Couldn't load more", it) }, repo::searchPage) }; Unit }
        // One deleted since, here or by somebody else, leaves the list.
        val held by repo.posts.collectAsState()
        val r = remember(results, held) { results?.let { stillThere(it, held) } }
        val why = page.failed
        when {
            busy -> CenteredLoading()
            why != null -> LoadFailed(Icons.Outlined.Search, why) { run() }
            r == null && place != null -> EmptyState(Icons.Outlined.Search, "Search this conversation", "Try a word, from:alice, or a #hashtag.")
            r == null -> EmptyState(Icons.Outlined.Search, "Search everything", "Try from:alice, in:off-topic, or a #hashtag.")
            r.isEmpty() -> EmptyState(Icons.Outlined.Search, "No results", if (results.isNullOrEmpty()) "Nothing matched “${page.searchedWords}”." else null)
            else -> {
                MoreAtEnd(list, r.size, page.more, loadMore)
                LazyColumn(state = list, contentPadding = PaddingValues(bottom = 32.dp)) {
                    items(r, key = { it.id }) { p -> SearchResult(nav, p, users) }
                    item(key = "more") { MoreFooter(page.more, loadMore) }
                }
            }
        }
    }
}

@Composable
fun SearchResult(nav: Navigator, p: Post, users: Map<String, ceo.villa.matty.data.api.User>) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val ch = repo.channels.value[p.channelId]
    val settings = LocalContext.current.container.settings.state.value
    // As the server has it now (a reaction or a pin from the menu below shows at once).
    val posts by repo.posts.collectAsState()
    val post = posts[p.id] ?: p
    var menu by remember { mutableStateOf(false) }
    var reacting by remember { mutableStateOf(false) }
    var who by remember { mutableStateOf<String?>(null) }
    // A tap on the message opens it where it is; links, pictures, mentions and reactions in it keep their own taps.
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(ch?.let { if (it.isDmOrGm) repo.channelTitle(it) else "#" + repo.channelTitle(it) } ?: "", style = MaterialTheme.typography.labelMedium,
            color = c.textSecondary, modifier = Modifier.padding(start = if (settings.compactMessages) 12.dp else 66.dp).clickable { nav.openPost(post) })
        MessageRow(MessageRowInfo(post, false, null, false, null, inThread = true), users, settings,
            onLongPress = { menu = true }, onReact = { reacting = true }, onShowReactions = { _, emoji -> who = emoji },
            onTap = { nav.openPost(post) }, doubleTapReacts = false)
        HorizontalDivider(color = c.divider, modifier = Modifier.padding(top = 6.dp, start = 16.dp, end = 16.dp))
    }
    // The message's menu, as in the chat, without Edit: a list of results has no message box.
    if (menu) MessageActionsSheet(nav, post, onDismiss = { menu = false }, onMoreReactions = { reacting = true }, onEdit = {},
        inThread = false, canEdit = false)
    if (reacting) ExpressionPicker(false, false, { repo.toggleReaction(post.id, it); reacting = false }, null) { reacting = false }
    who?.let { emoji -> ReactionsWhoSheet(post, emoji) { who = null } }
    @Suppress("UNUSED_EXPRESSION") Modifier.size(1.dp)
}
