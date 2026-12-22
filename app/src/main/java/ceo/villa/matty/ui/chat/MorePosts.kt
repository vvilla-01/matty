package ceo.villa.matty.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.repo.SearchPage
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.theme.Matty

/**
 * The pages of a search after its first one. Only a page with nothing in it is the end: a server
 * may give fewer than were asked for, or the same message twice.
 */
class MorePosts {
    var loading by mutableStateOf(false)
        private set
    /** Why the last page did not come; the list so far stays. */
    var failed by mutableStateOf<String?>(null)
        private set
    /** Nothing follows what is held. */
    var ended by mutableStateOf(true)
        private set
    private var next = 1
    private var round = 0

    /** A new search came back with [first]: whatever page is still on its way belongs to an older one. */
    fun after(first: List<Post>?) {
        round++
        next = 1
        loading = false
        failed = null
        ended = first.isNullOrEmpty()
    }

    /**
     * Asks for what follows [held] with [find] (by page number) and gives back [held] with the
     * messages that are new behind it; null when there is nothing to add (the end, a failure, or
     * another search meanwhile). A page that brought only messages already held is followed by the
     * next one, a few times.
     */
    suspend fun load(held: List<Post>, why: (Throwable) -> String, find: suspend (Int) -> SearchPage): List<Post>? {
        if (ended || loading) return null
        val mine = round
        loading = true
        failed = null
        try {
            val known = held.mapTo(HashSet()) { it.id }
            repeat(MAX_EMPTY_HANDED) {
                val page = runCatchingCancellable { find(next) }.getOrElse { e ->
                    if (mine == round) failed = why(e)
                    return null
                }
                if (mine != round) return null
                next++
                if (page.last) { ended = true; return null }
                val fresh = page.posts.filter { it.id !in known }
                if (fresh.isNotEmpty()) return held + fresh
            }
            return null
        } finally {
            if (mine == round) loading = false
        }
    }

    private companion object { const val MAX_EMPTY_HANDED = 5 }
}

/** Of the messages a list [found], those still held, as they are now, that still [belong] in it. */
internal fun stillThere(found: List<Post>, held: Map<String, Post>, belong: (Post) -> Boolean = { true }): List<Post> =
    found.filter { p -> held[p.id]?.let(belong) == true }

/** Asks for more as the end of the list comes near, and again after each page that came. */
@Composable
internal fun MoreAtEnd(state: LazyListState, count: Int, more: MorePosts, onMore: () -> Unit) {
    val near by remember(state) { derivedStateOf { state.layoutInfo.run { totalItemsCount > 0 && (visibleItemsInfo.lastOrNull()?.index ?: 0) >= totalItemsCount - 10 } } }
    LaunchedEffect(near, count, more.ended) { if (near && !more.ended && !more.loading && more.failed == null) onMore() }
}

/** The end of the list: the next page on its way, or why it did not come. */
@Composable
internal fun MoreFooter(more: MorePosts, onRetry: () -> Unit) {
    val why = more.failed
    when {
        more.loading -> CenteredLoading(size = 32.dp)
        why != null -> Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(why, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            PillButton("Try again", onClick = onRetry)
        }
    }
}
