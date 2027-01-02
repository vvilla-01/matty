package ceo.villa.matty

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.repo.PagedTo
import ceo.villa.matty.ui.chat.FLASH_ALPHA
import ceo.villa.matty.ui.chat.FLASH_MS
import ceo.villa.matty.ui.chat.JUMP_MAX
import ceo.villa.matty.ui.chat.JUMP_PAGE
import ceo.villa.matty.ui.chat.JUMP_WAIT_MS
import ceo.villa.matty.ui.chat.PostFocus
import ceo.villa.matty.ui.chat.PostJumps
import ceo.villa.matty.ui.chat.PostPlace
import ceo.villa.matty.ui.chat.RECENTRE_MS
import ceo.villa.matty.ui.chat.holdGoesOn
import ceo.villa.matty.ui.chat.keepCentred
import ceo.villa.matty.ui.chat.postFocus
import ceo.villa.matty.ui.chat.postPlace
import ceo.villa.matty.ui.chat.quoteOffered
import ceo.villa.matty.ui.chat.recentreBy
import ceo.villa.matty.ui.chat.threadFocus
import ceo.villa.matty.ui.chat.threadJumpNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Tapping a search result (or a pinned, mentioned or saved message, or a link to a message) takes
 * the reader to it: in its channel, mid-screen and lit, or in its thread. The rules are functions;
 * that the screens use them is held by the source itself (as FollowNewestTest does).
 */
class PostJumpTest {
    private val ui = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/ui") }.first { it.isDirectory }
    private fun source(path: String) = File(ui, path).readText()

    /** The lines of code in [source], comments left out. */
    private fun code(source: String): String = source.lines().filterNot { line ->
        val l = line.trimStart(); l.startsWith("//") || l.startsWith("*") || l.startsWith("/*")
    }.joinToString("\n") { it.substringBefore(" // ") }

    /** The body of the function named [name] in [source]: from its declaration to the next top-level one. */
    private fun function(source: String, name: String): String {
        val from = Regex("fun (\\w+\\.)?$name\\(").find(source)?.range?.first ?: -1
        assertTrue("no $name", from >= 0)
        val next = Regex("\n(@Composable\n)?(internal |private )?(suspend )?fun |\n@Composable\n").find(source, from + 1)?.range?.first ?: source.length
        return source.substring(from, next)
    }

    private val root = Post(id = "p-root", channelId = "c-town", createAt = 1_000, userId = "u-alice")
    private val reply = Post(id = "p-reply", channelId = "c-town", rootId = "p-root", createAt = 2_000, userId = "u-bob")

    @Test
    fun aRootPostOpensInItsChannel() {
        assertEquals(PostPlace.Channel, postPlace(root, collapsedThreads = true, channelKnown = true))
        assertEquals(PostPlace.Channel, postPlace(root, collapsedThreads = false, channelKnown = true))
        // With replies too: it is in the channel's list.
        assertEquals(PostPlace.Channel, postPlace(root.copy(replyCount = 4), collapsedThreads = true, channelKnown = true))
    }

    @Test
    fun aReplyOpensInItsChannelWhenThreadsAreNotCollapsed() {
        assertEquals(PostPlace.Channel, postPlace(reply, collapsedThreads = false, channelKnown = true))
    }

    @Test
    fun aReplyUnderCollapsedThreadsOpensItsThread() {
        assertEquals(PostPlace.Thread("p-root"), postPlace(reply, collapsedThreads = true, channelKnown = true))
    }

    @Test
    fun aChannelMattyDoesNotHaveOpensTheThreadView() {
        assertEquals(PostPlace.Thread("p-root"), postPlace(root, collapsedThreads = false, channelKnown = false))
        assertEquals(PostPlace.Thread("p-root"), postPlace(reply, collapsedThreads = false, channelKnown = false))
        assertEquals(PostPlace.Thread("p-root"), postPlace(reply, collapsedThreads = true, channelKnown = false))
    }

    @Test
    fun openingAMessageAsksForItInItsPlace() {
        // A root post: its channel, paged back to by when it was posted.
        assertEquals(PostFocus("p-root", "c-town", "p-root", inThread = false, createAt = 1_000, nonce = 7), postFocus(root, collapsedThreads = true, channelKnown = true, nonce = 7))
        assertEquals(PostFocus("p-root", "c-town", "p-root", inThread = false, createAt = 1_000, nonce = 7), postFocus(root, collapsedThreads = false, channelKnown = true, nonce = 7))
        // A reply while threads are not collapsed: in the channel's list too, its root kept.
        assertEquals(PostFocus("p-reply", "c-town", "p-root", inThread = false, createAt = 2_000, nonce = 8), postFocus(reply, collapsedThreads = false, channelKnown = true, nonce = 8))
        // A reply under collapsed threads: its thread, at the reply.
        assertEquals(PostFocus("p-reply", "c-town", "p-root", inThread = true, createAt = 0, nonce = 9), postFocus(reply, collapsedThreads = true, channelKnown = true, nonce = 9))
        // A channel Matty does not have: the thread view, for a root post and a reply.
        assertEquals(PostFocus("p-root", "c-town", "p-root", inThread = true, createAt = 0, nonce = 10), postFocus(root, collapsedThreads = false, channelKnown = false, nonce = 10))
        assertEquals(PostFocus("p-reply", "c-town", "p-root", inThread = true, createAt = 0, nonce = 11), postFocus(reply, collapsedThreads = false, channelKnown = false, nonce = 11))
        // Too far back in its channel: its thread, at the message.
        assertEquals(PostFocus("p-reply", "c-town", "p-root", inThread = true, createAt = 0, nonce = 12), threadFocus("p-reply", "c-town", "p-root", nonce = 12))
    }

    @Test
    fun theNavigatorOpensWhereTheFocusSays() {
        val nav = source("Navigator.kt")
        val open = code(function(nav, "openPost"))
        assertTrue(open.contains("openFocus(postFocus(post, repo.collapsedThreads, repo.channels.value.containsKey(post.channelId), ++focusAsked))"))
        assertTrue(code(function(nav, "openPostInThread")).contains("openFocus(threadFocus(postId, channelId, rootId, ++focusAsked))"))
        val focus = code(function(nav, "openFocus"))
        assertTrue(focus.contains("focus = f"))
        assertTrue(focus.contains("if (f.inThread) openThread(f.rootId) else openChannel(f.channelId)"))
        assertTrue("the focus is set before the screen opens", focus.indexOf("focus = f") < focus.indexOf("if (f.inThread)"))
    }

    @Test
    fun aResultHeldDownGivesTheMenuWithoutEdit() {
        val result = code(function(source("chat/ThreadScreen.kt"), "SearchResult"))
        assertTrue(result.contains("onLongPress = { menu = true }, onReact = { reacting = true }, onShowReactions = { _, emoji -> who = emoji },"))
        // A reaction held down shows who reacted, as in the chat.
        assertTrue(result.contains("who?.let { emoji -> ReactionsWhoSheet(post, emoji) { who = null } }"))
        assertTrue(result.contains("if (menu) MessageActionsSheet(nav, post, onDismiss = { menu = false }, onMoreReactions = { reacting = true }, onEdit = {},"))
        assertTrue(result.contains("inThread = false, canEdit = false)"))
        assertTrue(result.contains("if (reacting) ExpressionPicker(false, false, { repo.toggleReaction(post.id, it); reacting = false }, null) { reacting = false }"))
        val sheet = code(function(source("chat/ChatScreen.kt"), "MessageActionsSheet"))
        assertTrue(sheet.contains("canEdit: Boolean = true,"))
        assertTrue(sheet.contains("if (canEdit && mine && !pending && !post.isSystem) {"))
    }

    @Test
    fun quoteIsOfferedWhereItsBoxCanBeOpened() {
        // A channel Matty has, in the chat or in a thread: the box opens with the quote in it.
        assertTrue("a channel Matty has", quoteOffered("Hello", channelKnown = true))
        // An archived or left channel, in a list of results or in its thread: there is no box to open.
        assertFalse("a channel Matty does not have", quoteOffered("Hello", channelKnown = false))
        assertFalse("nothing to quote", quoteOffered(" ", channelKnown = true))
        // The menu asks with the channel alone, in the chat and in a thread alike.
        val sheet = code(function(source("chat/ChatScreen.kt"), "MessageActionsSheet"))
        assertTrue(sheet.contains("if (quoteOffered(post.message, repo.channels.value.containsKey(post.channelId))) ActionRow(Icons.Outlined.FormatQuote, \"Quote\") {"))
        assertEquals(1, Regex("quoteOffered\\(").findAll(sheet).count())
    }

    @Test
    fun theRowIsScrolledToTheMiddle() {
        // A row at the newest end of a 1,000 px area: towards the newest by 450 px (it moves up).
        assertEquals(-450f, recentreBy(offset = 0, size = 100, areaEnd = 1_000), 0f)
        // Near the top: towards the older ones.
        assertEquals(450f, recentreBy(offset = 900, size = 100, areaEnd = 1_000), 0f)
        // Already in the middle: nothing.
        assertEquals(0f, recentreBy(offset = 450, size = 100, areaEnd = 1_000), 0f)
        // A tile above it grew by 200 px and pushed it up: back down again.
        assertEquals(200f, recentreBy(offset = 650, size = 100, areaEnd = 1_000), 0f)
        // A tile below it (newer) grew: in a list held at its newest end, the row moved up by as much.
        assertEquals(120f, recentreBy(offset = 570, size = 100, areaEnd = 1_000), 0f)
    }

    @Test
    fun aRowTallerThanTheScreenShowsFromItsTop() {
        // 1,500 px high, its top at 1,300: scrolled so its top meets the top of the area.
        assertEquals(300f, recentreBy(offset = -200, size = 1_500, areaEnd = 1_000), 0f)
        assertEquals(0f, recentreBy(offset = -500, size = 1_500, areaEnd = 1_000), 0f)
    }

    @Test
    fun theJumpPagesTwoHundredAtATimeUpToAThousandAndHoldsThreeSeconds() {
        assertEquals(200, JUMP_PAGE)
        assertEquals(1_000, JUMP_MAX)
        assertEquals(15_000L, JUMP_WAIT_MS)
        assertEquals(3_000L, RECENTRE_MS)
        assertEquals(2_000L, FLASH_MS)
        assertEquals(0.18f, FLASH_ALPHA, 0f)
    }

    @Test
    fun aTapOnAResultOpensIt() {
        val thread = source("chat/ThreadScreen.kt")
        val result = code(function(thread, "SearchResult"))
        // The tap goes to MessageRow's own click: no clickable of the result's around the row swallows it.
        assertFalse(result, Regex("Column\\(Modifier[^\\n]*clickable").containsMatchIn(result))
        assertTrue(result.contains("onTap = { nav.openPost(post) }, doubleTapReacts = false"))
        assertTrue(result.contains("MessageActionsSheet(") && result.contains("canEdit = false"))
        val row = code(function(source("chat/MessageItem.kt"), "MessageRow"))
        assertTrue(row.contains("onClick = onTap ?: {},"))
        assertTrue(row.contains("onDoubleClick = if (!doubleTapReacts) null else ({"))
        assertTrue(row.contains("onTap: (() -> Unit)? = null,"))
        assertTrue(row.contains("doubleTapReacts: Boolean = true,"))
    }

    @Test
    fun searchPinnedMentionsAndSavedAllUseTheResult() {
        assertTrue(code(source("chat/ThreadScreen.kt")).contains("items(r, key = { it.id }) { p -> SearchResult(nav, p, users) }"))
        assertTrue(code(source("home/ChannelScreens.kt")).contains("SearchResult(nav, it, users)"))
        // Mentions and Saved are the same feed.
        val activity = code(source("activity/ActivityScreen.kt"))
        assertTrue(activity.contains("SearchResult(nav, it, users)"))
        assertTrue(activity.contains("PostFeed(nav, key = \"mentions\"") && activity.contains("PostFeed(nav, key = \"saved\""))
    }

    @Test
    fun linksToAMessageTakeTheSamePath() {
        val nav = code(source("Navigator.kt"))
        assertTrue(nav.contains("runCatchingCancellable { repo.client.post(place.id) }.onSuccess { p -> if (here()) openPost(p) }"))
    }

    @Test
    fun theChannelPagesBackAndFallsBackToTheThread() {
        val chat = code(source("chat/ChatScreen.kt"))
        assertTrue(chat.contains("JumpToPost(nav, listState, rows, ours = { !it.inThread && it.channelId == ch.id })"))
        assertTrue(chat.contains("when (repo.loadUntil(f.channelId, f.postId, f.createAt))"))
        // That call takes loadUntil's own wait, so the channel waits JUMP_WAIT_MS at most.
        val repoCode = code(File(ui.parentFile, "data/repo/ChatRepository.kt").readText())
        val params = repoCode.substringAfter("suspend fun loadUntil(", "").substringBefore("): PagedTo")
        assertTrue(params.contains("waitMs: Long = JUMP_WAIT_MS,"))
        assertTrue(chat.contains("PagedTo.TooFar -> { repo.emitNotice(\"That message is far back, so it opens in its thread.\"); nav.openPostInThread(f.postId, f.channelId, f.rootId); false }"))
        assertTrue(chat.contains("PagedTo.NotThere -> { nav.openPostInThread(f.postId, f.channelId, f.rootId); false }"))
        // A page that does not come: said, and the list stays where it is.
        assertTrue(chat.contains("PagedTo.Failed -> { repo.emitNotice(\"Couldn't load that message\"); false }"))
        val thread = code(source("chat/ThreadScreen.kt"))
        assertTrue(thread.contains("JumpToPost(nav, threadList, rows, ours = { it.inThread && it.rootId == rootId })"))
        // The thread waits for its own load, pages on to the reply, and says why when it does not get there.
        assertTrue(thread.contains("ceo.villa.matty.data.runCatchingCancellable { repo.loadThread(rootId) }.onSuccess { loaded = true }.onFailure { failed = it }"))
        assertTrue(thread.contains("kotlinx.coroutines.withTimeoutOrNull(JUMP_WAIT_MS) { androidx.compose.runtime.snapshotFlow { loaded || failed != null }.first { it } }"))
        assertTrue(thread.contains("val paged = if (loaded) repo.loadThreadUntil(rootId, f.postId) else ceo.villa.matty.data.repo.PagedTo.Failed"))
        assertTrue(thread.contains("threadJumpNotice(paged)?.let { repo.emitNotice(it) }"))
        assertTrue(thread.contains("paged == ceo.villa.matty.data.repo.PagedTo.Found"))
    }

    @Test
    fun aReplyThatDoesNotComeInItsThreadSaysWhy() {
        assertNull(threadJumpNotice(PagedTo.Found))
        assertEquals("That reply is further down a long thread than Matty loads.", threadJumpNotice(PagedTo.TooFar))
        assertEquals("Couldn't find that reply in the thread.", threadJumpNotice(PagedTo.NotThere))
        assertEquals("Couldn't load that message", threadJumpNotice(PagedTo.Failed))
    }

    @Test
    fun aJumpStopsFollowingTheNewestMessage() {
        val chat = code(source("chat/ChatScreen.kt"))
        val follow = code(function(source("chat/ChatScreen.kt"), "FollowNewest"))
        assertTrue(follow.contains("LaunchedEffect(jumps?.count, key) { if ((jumps?.count ?: 0) > 0) following = false }"))
        assertTrue(chat.contains("FollowNewest(listState, ch.id, rows, repo.myId, jumps)"))
        assertTrue(code(source("chat/ThreadScreen.kt")).contains("FollowNewest(threadList, rootId, rows, repo.myId, jumps)"))
        // Each jump counts, and FollowNewest hears of it before the list moves.
        val jump = code(function(source("chat/PostJump.kt"), "JumpToPost"))
        val counted = jump.indexOf("jumps.count++")
        assertTrue(counted >= 0)
        assertTrue(counted < jump.indexOf("withFrameNanos { }") && jump.indexOf("withFrameNanos { }") < jump.indexOf("state.scrollToItem(at)"))
    }

    @Test
    fun theRowIsKeptInTheMiddleUntilTouchedOrThreeSecondsPass() {
        val jump = code(source("chat/PostJump.kt"))
        val keep = code(function(source("chat/PostJump.kt"), "keepCentred"))
        assertTrue(keep.contains("withTimeoutOrNull(ms)"))
        assertTrue(keep.contains("val by = recentreBy(placed.first, placed.second, placed.third)"))
        // Pushed off screen by a change of layout: back to it.
        assertTrue(keep.contains("if (placed == null) { val i = index(); if (i >= 0) scrollTo(i) }"))
        // The reader's finger ends it.
        assertTrue(keep.contains("interactions.first { it is DragInteraction.Start }"))
        // The list's hold gives the core its own layout, finger, scrolling and row (the tests below drive the core).
        val hold = code(function(source("chat/PostJump.kt"), "holdCentred")).lines().map { it.trim() }
        for (line in listOf(
            "keepCentred(", "ms,", "places = snapshotFlow {", "val info = layoutInfo",
            "val placed = info.visibleItemsInfo.firstOrNull { it.key == postId }",
            "?.let { Triple(it.offset, it.size, info.viewportEndOffset - info.afterContentPadding) }",
            "placed to firstVisibleItemIndex", "interactions = interactionSource.interactions,",
            "scrollTo = { scrollToItem(it) },", "scrollBy = { scrollBy(it) },", "index = index,",
        )) assertTrue(line, line in hold)
        assertTrue(jump.contains("ms: Long = RECENTRE_MS"))
        assertTrue(jump.contains("jumps.hold = launch { state.holdCentred(f.postId) { index() } }"))
    }

    @Test
    fun theHoldEndsWhenTheListIsTakenToTheNewest() {
        // Off screen with the list at the newest message: something else took it there, so the hold ends.
        assertFalse(holdGoesOn(onScreen = false, firstVisible = 0))
        // Pushed off screen by a tile growing, the list elsewhere: scrolled back to.
        assertTrue(holdGoesOn(onScreen = false, firstVisible = 40))
        // On screen: kept in the middle, also at the newest end.
        assertTrue(holdGoesOn(onScreen = true, firstVisible = 0))
        assertTrue(holdGoesOn(onScreen = true, firstVisible = 40))
        val keep = code(function(source("chat/PostJump.kt"), "keepCentred"))
        assertTrue(keep.contains("if (!holdGoesOn(placed != null, firstVisible)) return@first true"))
        assertTrue(keep.indexOf("holdGoesOn(") < keep.indexOf("if (placed == null) { val i = index(); if (i >= 0) scrollTo(i) }"))
        // Ending it cancels the hold that runs.
        val jumps = PostJumps()
        val running = Job()
        jumps.hold = running
        jumps.endHold()
        assertTrue(running.isCancelled)
        assertNull(jumps.hold)
        jumps.endHold()
        // Jump to present, the thread's pill and a newest message followed each end it before the list moves.
        val glide = ") { jumps.endHold(); scope.launch { state.glideToPresent() } }"
        assertTrue(code(function(source("chat/ChatScreen.kt"), "JumpToPresent")).contains(glide))
        assertTrue(code(function(source("chat/NewReplies.kt"), "NewRepliesPill")).contains(glide))
        val follow = code(function(source("chat/ChatScreen.kt"), "FollowNewest")).lines().map { it.trim() }
        assertEquals("state.animateScrollToItem(0)", follow[follow.indexOf("jumps?.endHold()") + 1])
        assertTrue(code(source("chat/ChatScreen.kt")).contains("JumpToPresent(listState, newMessages, jumps, inView, dockHeight,"))
        assertTrue(code(source("chat/ThreadScreen.kt")).contains("NewRepliesPill(newReplies, threadList, jumps,"))
    }

    /** A list for [keepCentred]: its layout, the reader's finger, and the moves the hold makes. */
    private class HeldList {
        val places = MutableStateFlow<Pair<Triple<Int, Int, Int>?, Int>>(Triple(0, 100, 1_000) to 5)
        val interactions = MutableSharedFlow<Interaction>()
        val moves = mutableListOf<String>()
        fun hold(scope: CoroutineScope, ms: Long = 60_000): Job = scope.launch {
            keepCentred(ms, places, interactions, scrollTo = { moves += "to $it" }, scrollBy = { moves += "by $it" }, index = { 12 })
        }
    }

    private suspend fun settle() = repeat(20) { yield() }

    @Test
    fun theHoldAnswersEveryChangeUntilTheFingerComes() = runBlocking {
        val list = HeldList()
        val hold = list.hold(this)
        settle()
        assertEquals(listOf("by -450.0"), list.moves)
        // A tile grows above it, then another: each change is answered while the hold runs.
        list.places.value = Triple(200, 100, 1_000) to 5
        settle()
        list.places.value = Triple(300, 100, 1_000) to 5
        settle()
        assertEquals(listOf("by -450.0", "by -250.0", "by -150.0"), list.moves)
        // Pushed off screen, the list elsewhere: scrolled back to the row.
        list.places.value = null to 5
        settle()
        assertEquals("to 12", list.moves.last())
        // Something other than a drag (a hover) does not end it.
        list.interactions.emit(HoverInteraction.Enter())
        settle()
        assertTrue(hold.isActive)
        list.places.value = Triple(400, 100, 1_000) to 5
        settle()
        assertEquals("by -50.0", list.moves.last())
        // The reader's finger ends it at once: the list no longer moves under it.
        list.interactions.emit(DragInteraction.Start())
        settle()
        assertTrue("the hold ends when a drag starts", hold.isCompleted)
        val before = list.moves.toList()
        list.places.value = Triple(700, 100, 1_000) to 5
        settle()
        assertEquals(before, list.moves)
    }

    @Test
    fun theHoldEndsAtTheNewestAndWhenItsTimeIsUp() = runBlocking {
        // Off screen with the list at the newest message: it ends without moving the list.
        val atNewest = HeldList()
        val first = atNewest.hold(this)
        settle()
        atNewest.places.value = null to 0
        settle()
        assertTrue(first.isCompleted)
        assertEquals(listOf("by -450.0"), atNewest.moves)
        // Once its time has passed, a change of layout is left alone.
        val timed = HeldList()
        val second = timed.hold(this, ms = 100)
        settle()
        delay(400)
        assertTrue(second.isCompleted)
        timed.places.value = Triple(200, 100, 1_000) to 5
        settle()
        assertEquals(listOf("by -450.0"), timed.moves)
    }

    @Test
    fun theRowIsLitForAMoment() {
        val chat = code(source("chat/ChatScreen.kt"))
        assertTrue(chat.contains("flash = if (flash?.postId == info.post.id) flash.nonce else 0)"))
        assertTrue(chat.contains("flash = jumps.flash,"))
        assertTrue(code(source("chat/ThreadScreen.kt")).contains("flash = jumps.flash,"))
        val row = code(function(source("chat/MessageItem.kt"), "MessageRow"))
        assertTrue(row.contains("val glow = if (flash != 0) rememberFlash(flash) else null"))
        assertTrue(row.contains("drawRect(c.accent.copy(alpha = FLASH_ALPHA * glow.value))"))
        val jump = code(source("chat/PostJump.kt"))
        assertTrue(jump.contains("launch { delay(FLASH_MS); if (jumps.flash?.nonce == f.nonce) jumps.flash = null }"))
    }
}
