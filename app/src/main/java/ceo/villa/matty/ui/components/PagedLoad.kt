package ceo.villa.matty.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.runCatchingCancellable

/**
 * A list the server gives a page at a time. Like [ListLoad] for its first page; the pages after it
 * come as the end is reached ([MoreRow]), and one that doesn't come leaves what is there.
 */
class PagedLoad<T>(private val pageSize: Int, private val idOf: (T) -> String) {
    var items by mutableStateOf<List<T>?>(null)
        private set
    var failed by mutableStateOf<String?>(null)
        private set
    /** Whether there may be more: the last page was a full one. */
    var more by mutableStateOf(false)
        private set
    var moreFailed by mutableStateOf<String?>(null)
        private set
    /** Pages held, so the number of the next one. */
    var pages by mutableIntStateOf(0)
        private set
    private var round = 0

    /** Starts again with the first page. With [paged] off, [load] gives all there is (a search). */
    suspend fun first(why: (Throwable) -> String, paged: Boolean = true, load: suspend (page: Int) -> List<T>) {
        val mine = ++round
        failed = null
        moreFailed = null
        runCatchingCancellable { load(0) }.onSuccess {
            if (mine != round) return
            items = it.distinctBy(idOf)
            pages = 1
            more = paged && it.size >= pageSize
        }.onFailure {
            if (mine != round) return
            items = null
            more = false
            failed = why(it)
        }
    }

    /** The page after the ones held. Somebody who moved up a page meanwhile isn't listed twice. */
    suspend fun next(why: (Throwable) -> String, load: suspend (page: Int) -> List<T>) {
        val mine = round
        val page = pages
        if (!more || page == 0) return
        moreFailed = null
        runCatchingCancellable { load(page) }.onSuccess {
            if (mine != round || page != pages) return
            items = (items.orEmpty() + it).distinctBy(idOf)
            pages = page + 1
            more = it.size >= pageSize
        }.onFailure { if (mine == round) moreFailed = why(it) }
    }

    /** Changes what is held, after something was done about one of them. */
    fun change(with: (List<T>) -> List<T>) {
        items = items?.let(with)
    }
}

/** The last row of a list with more to come: asks for the next page as it comes into view, and again when that failed. */
@Composable
fun MoreRow(list: PagedLoad<*>, next: suspend () -> Unit) {
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(list.pages, tries) { next() }
    val why = list.moreFailed
    if (why == null) CenteredLoading(size = 32.dp)
    else Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { PillButton("Couldn't load more. Try again") { tries++ } }
}
