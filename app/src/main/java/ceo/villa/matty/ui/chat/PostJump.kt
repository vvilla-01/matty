package ceo.villa.matty.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.repo.PagedTo
import ceo.villa.matty.ui.Navigator
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * A message asked for (a search result, a pinned or saved message, a link to a message), to be
 * brought into view: in its channel's list, or with [inThread] in the thread of [rootId].
 * [createAt] is when it was posted (0: not known). [nonce] tells two asks for the same message apart.
 */
data class PostFocus(
    val postId: String,
    val channelId: String,
    val rootId: String,
    val inThread: Boolean,
    val createAt: Long,
    val nonce: Int,
)

/** Where a message opens: in its channel, or in the thread of [rootId]. */
sealed interface PostPlace {
    data object Channel : PostPlace
    data class Thread(val rootId: String) : PostPlace
}

/**
 * Where [post] opens. In its channel when Matty has the channel ([channelKnown]) and the post is in
 * the channel's own list: a root post, or any post while threads are not collapsed. A reply under
 * [collapsedThreads] is only in its thread, and a channel Matty does not have (archived, left)
 * cannot be opened as a chat: both open the thread view.
 */
fun postPlace(post: Post, collapsedThreads: Boolean, channelKnown: Boolean): PostPlace {
    val root = post.rootId.ifEmpty { post.id }
    return when {
        !channelKnown -> PostPlace.Thread(root)
        post.rootId.isNotEmpty() && collapsedThreads -> PostPlace.Thread(root)
        else -> PostPlace.Channel
    }
}

/**
 * What opening [post] asks for (see [postPlace]): in its channel, the focus on the message with
 * when it was posted, so the channel pages back to it; otherwise its thread, at the message.
 */
fun postFocus(post: Post, collapsedThreads: Boolean, channelKnown: Boolean, nonce: Int): PostFocus =
    when (val place = postPlace(post, collapsedThreads, channelKnown)) {
        PostPlace.Channel -> PostFocus(post.id, post.channelId, post.rootId.ifEmpty { post.id }, inThread = false, createAt = post.createAt, nonce = nonce)
        is PostPlace.Thread -> threadFocus(post.id, post.channelId, place.rootId, nonce)
    }

/** The message [postId] in the thread of [rootId]. */
fun threadFocus(postId: String, channelId: String, rootId: String, nonce: Int): PostFocus =
    PostFocus(postId, channelId, rootId, inThread = true, createAt = 0, nonce = nonce)

/** How many messages a page asked for a jump holds (the server's most). */
const val JUMP_PAGE = 200

/** How many messages back a jump pages before the message opens in its thread instead. */
const val JUMP_MAX = 1_000

/** How long a jump waits for its channel's newest page before it ends unfinished. */
const val JUMP_WAIT_MS = 15_000L

/**
 * What a jump to a reply in its thread says when the reply does not come
 * ([ceo.villa.matty.data.repo.ChatRepository.loadThreadUntil] came to [paged]); null when it came.
 */
fun threadJumpNotice(paged: PagedTo): String? = when (paged) {
    PagedTo.Found -> null
    PagedTo.TooFar -> "That reply is further down a long thread than Matty loads."
    PagedTo.NotThere -> "Couldn't find that reply in the thread."
    PagedTo.Failed -> "Couldn't load that message"
}

/** How long the message jumped to is kept in the middle while things above and below it settle. */
internal const val RECENTRE_MS = 3_000L

/** How long the message jumped to is lit: held, then faded out. */
internal const val FLASH_HOLD_MS = 600
internal const val FLASH_FADE_MS = 1_400
internal const val FLASH_MS = (FLASH_HOLD_MS + FLASH_FADE_MS).toLong()

/** How strongly the accent lights the message jumped to, at its brightest. */
internal const val FLASH_ALPHA = 0.18f

/**
 * How far to scroll (a positive amount goes towards older messages) to bring a row to the middle of
 * the list's visible area. [offset] and [size] are the row's place and height along the list, from
 * the start of the area (the newest end), and [areaEnd] is where the area ends, as
 * [androidx.compose.foundation.lazy.LazyListLayoutInfo] gives them. A row taller than the area has
 * its top at the top of the area, so it is read from its start.
 */
internal fun recentreBy(offset: Int, size: Int, areaEnd: Int): Float =
    if (size >= areaEnd) (offset + size - areaEnd).toFloat()
    else offset + size / 2f - areaEnd / 2f

/** The message lit in a list: [postId], and the ask it came from. */
data class PostFlash(val postId: String, val nonce: Int)

/**
 * A list's jumps: how many there have been (FollowNewest stops following on each), the row lit,
 * and the [hold] keeping the row in the middle while it runs.
 */
@Stable
internal class PostJumps {
    var count by mutableIntStateOf(0)
    var flash by mutableStateOf<PostFlash?>(null)
    var hold: Job? = null

    /** Ends the hold: the list is being taken to the newest message (Jump to present, a pill, a message followed). */
    fun endHold() {
        hold?.cancel()
        hold = null
    }
}

/**
 * Whether the hold keeps the row in the middle after a change of layout: not once the row is off
 * screen ([onScreen] false) with the list at the newest message ([firstVisible] 0), where something
 * other than the hold has taken it.
 */
internal fun holdGoesOn(onScreen: Boolean, firstVisible: Int): Boolean = onScreen || firstVisible != 0

/**
 * Brings the message asked for in [Navigator.focus] into view in this list, when it is this list's
 * ([ours]): [reach] makes sure it is in the list's messages (false: it is not, and [reach] has
 * dealt with that), then the row is scrolled to the middle of the screen and lit. Until the
 * reader touches the list or [RECENTRE_MS] pass, it is put back in the middle after any change of
 * layout (a picture or video taking its real shape above or below it). FollowNewest stops
 * following at the jump ([PostJumps.count]).
 */
@Composable
internal fun JumpToPost(
    nav: Navigator,
    state: LazyListState,
    rows: List<MessageRowInfo>,
    ours: (PostFocus) -> Boolean,
    reach: suspend (PostFocus) -> Boolean,
): PostJumps {
    val jumps = remember(state) { PostJumps() }
    val currentRows by rememberUpdatedState(rows)
    val currentReach by rememberUpdatedState(reach)
    // Taken from the navigator as it is asked, so the jump goes on when the navigator lets it go.
    var running by remember(state) { mutableStateOf<PostFocus?>(null) }
    val asked = nav.focus
    LaunchedEffect(asked, state) {
        if (asked != null && ours(asked)) { nav.focus = null; running = asked }
    }
    LaunchedEffect(running, state) {
        val f = running ?: return@LaunchedEffect
        if (!currentReach(f)) return@LaunchedEffect
        fun index() = currentRows.indexOfFirst { it.post.id == f.postId }
        // The rows follow the messages a composition later.
        if (withTimeoutOrNull(5_000) { snapshotFlow { index() }.first { it >= 0 } } == null) return@LaunchedEffect
        jumps.count++
        // FollowNewest hears of the jump before the list moves.
        withFrameNanos { }
        val at = index()
        if (at < 0) return@LaunchedEffect
        state.scrollToItem(at)
        state.centre(f.postId)
        jumps.flash = PostFlash(f.postId, f.nonce)
        coroutineScope {
            launch { delay(FLASH_MS); if (jumps.flash?.nonce == f.nonce) jumps.flash = null }
            jumps.hold = launch { state.holdCentred(f.postId) { index() } }
        }
    }
    return jumps
}

/** The row keyed [postId] to the middle of the visible area, when it is on screen. */
private suspend fun LazyListState.centre(postId: String) {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == postId } ?: return
    val by = recentreBy(item.offset, item.size, info.viewportEndOffset - info.afterContentPadding)
    if (abs(by) >= 1f) scrollBy(by)
}

/**
 * Keeps the row keyed [postId] in the middle, for [ms], until the reader's finger is on the list,
 * or until the list is at the newest message with the row off screen ([holdGoesOn]): after every
 * change of layout it is put back (scrolled back to by [index] when the change took it off screen).
 */
internal suspend fun LazyListState.holdCentred(postId: String, ms: Long = RECENTRE_MS, index: () -> Int) {
    keepCentred(
        ms,
        places = snapshotFlow {
            val info = layoutInfo
            val placed = info.visibleItemsInfo.firstOrNull { it.key == postId }
                ?.let { Triple(it.offset, it.size, info.viewportEndOffset - info.afterContentPadding) }
            placed to firstVisibleItemIndex
        },
        interactions = interactionSource.interactions,
        scrollTo = { scrollToItem(it) },
        scrollBy = { scrollBy(it) },
        index = index,
    )
}

/**
 * The hold of [holdCentred], for any list. [places] gives, after each change of layout, the row's
 * offset, size and the visible area's end (as [recentreBy] takes them; null while the row is off
 * screen) with the first visible index. For [ms] each one is answered: the row is scrolled back to
 * the middle by [scrollBy], or back to [index] by [scrollTo] when it is off screen. It ends at once
 * when [holdGoesOn] says so, and when a drag starts in [interactions]: the centring and the wait for
 * the finger each end the other.
 */
internal suspend fun keepCentred(
    ms: Long,
    places: Flow<Pair<Triple<Int, Int, Int>?, Int>>,
    interactions: Flow<Interaction>,
    scrollTo: suspend (Int) -> Unit,
    scrollBy: suspend (Float) -> Unit,
    index: () -> Int,
) {
    withTimeoutOrNull(ms) {
        coroutineScope {
            val centring = launch {
                places.first { (placed, firstVisible) ->
                    if (!holdGoesOn(placed != null, firstVisible)) return@first true
                    if (placed == null) { val i = index(); if (i >= 0) scrollTo(i) }
                    else {
                        val by = recentreBy(placed.first, placed.second, placed.third)
                        if (abs(by) >= 1f) scrollBy(by)
                    }
                    false
                }
            }
            val touched = launch {
                interactions.first { it is DragInteraction.Start }
                centring.cancel()
            }
            centring.join()
            touched.cancel()
        }
    }
}

/** The light on a row jumped to ([nonce] 0: none): held, then faded out. */
@Composable
internal fun rememberFlash(nonce: Int): Animatable<Float, *> {
    val glow = remember { Animatable(0f) }
    LaunchedEffect(nonce) {
        if (nonce == 0) { glow.snapTo(0f); return@LaunchedEffect }
        glow.snapTo(1f)
        delay(FLASH_HOLD_MS.toLong())
        glow.animateTo(0f, tween(FLASH_FADE_MS))
    }
    return glow
}
