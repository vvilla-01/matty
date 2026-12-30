package ceo.villa.matty.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import ceo.villa.matty.data.repo.ChatRepository
import java.util.IdentityHashMap

/**
 * What the pages on the route stack hold while another page lies over them. Only the top page is
 * drawn, so its own state goes when one opens over it (somebody's account from a list of people,
 * say), and Back would show it from the top, with nothing read. In memory only, and gone once the
 * page is off the stack.
 */
class PagesKept {
    class Page {
        private class Held(val of: Any?, val value: Any)
        private val held = HashMap<String, Held>()

        /** What was made under [name] before for the same [of], or what [make] makes now. */
        @Suppress("UNCHECKED_CAST")
        fun <T : Any> keep(name: String, of: Any?, make: () -> T): T {
            held[name]?.let { if (it.of === of) return it.value as T }
            return make().also { held[name] = Held(of, it) }
        }
    }

    private val pages = IdentityHashMap<Route, Page>()

    /** What [route], the very entry on the stack, holds. */
    fun of(route: Route): Page = pages.getOrPut(route) { Page() }

    /** [stack] changed: what pages no longer on it held goes. */
    fun keepOnly(stack: List<Route>) {
        pages.keys.retainAll { k -> stack.any { it === k } }
    }
}

/** What the page being drawn holds ([PagesKept]); null for what isn't a page of the stack. */
val LocalPageKept = staticCompositionLocalOf<PagesKept.Page?> { null }

/**
 * [make]s it once for as long as the page is on the stack, also while another page covers it; made
 * anew for another [of]. Elsewhere it is a plain remember. [name] is for one thing of a page only:
 * the place in the code will not do, as two calls in a row can have the same key.
 */
@Composable
fun <T : Any> rememberOnPage(name: String, of: Any? = null, make: () -> T): T {
    val page = LocalPageKept.current
    return remember(page, name, of) { page?.keep(name, of, make) ?: make() }
}

/** A list's place, kept as [rememberOnPage] does. Whoever comes back finds the list where they left it, if what it lists is kept as well. */
@Composable
fun rememberListOnPage(name: String = "list"): LazyListState {
    val place = rememberOnPage(name) { IntArray(2) }
    val list = rememberLazyListState(place[0], place[1])
    DisposableEffect(list) { onDispose { place[0] = list.firstVisibleItemIndex; place[1] = list.firstVisibleItemScrollOffset } }
    return list
}

/** The same for a grid of cards. */
@Composable
fun rememberGridOnPage(name: String): LazyStaggeredGridState {
    val place = rememberOnPage(name) { IntArray(2) }
    val grid = rememberLazyStaggeredGridState(place[0], place[1])
    DisposableEffect(grid) { onDispose { place[0] = grid.firstVisibleItemIndex; place[1] = grid.firstVisibleItemScrollOffset } }
    return grid
}

/** Where the person is in [repo]'s session, and what the pages open there hold. */
class KeptPlace(
    val repo: ChatRepository, val place: SharePlace, val channelId: String?,
    val peopleSearched: String, val search: ceo.villa.matty.ui.chat.SearchKept, val pages: PagesKept,
    val buttons: PageButtons,
)

/**
 * Where the person is while Android makes the activity again under a running app (another
 * language, say): the next activity's navigator goes on from there. In memory only: once the
 * process is gone, Matty opens on the last conversation.
 */
object PlaceKept {
    private var kept: KeptPlace? = null

    fun leave(place: KeptPlace) { kept = place }

    /** What was left in [repo]'s session. It is taken once: whatever was left is held no longer. */
    fun take(repo: ChatRepository): KeptPlace? = kept.also { kept = null }?.takeIf { it.repo === repo }
}
