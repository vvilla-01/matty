package ceo.villa.matty.data.giphy

import ceo.villa.matty.data.api.GiphyGif
import ceo.villa.matty.data.api.MattermostClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/** What the GIF tab shows. */
data class GifView(
    /** The search shown, as searched (see [GifFeed.normalise]); blank for trending. */
    val query: String = "",
    /** Null while its first page loads. */
    val gifs: List<GiphyGif>? = null,
    /** A sentence: in place of the list when there is none, under it when paging stopped. */
    val error: String? = null,
    val loadingMore: Boolean = false,
    /** The first page failed: the Search key or "Try again" asks for it again. */
    val failed: Boolean = false,
    /** The failure is Giphy's limit for the key, so "Try again" is not offered; the Search key still asks. */
    val limited: Boolean = false,
)

/**
 * The GIF picker's results for one opening of the sheet, asking Giphy as little as it can: the
 * search waits for 700 ms without typing (the keyboard's Search key searches at once), nothing under
 * 2 characters is searched, a search already made is shown again without a call, trending is asked
 * for once (a search started meanwhile leaves its first page to finish), 50 a page, and paging stops
 * at Giphy's total, at its highest offset and at a short page. Trending and the last [KEPT] searches
 * are kept. A page that failed is not asked for again by scrolling or by showing the tab again; a
 * failed first page is asked for again by the Search key or "Try again". Every page of a search has
 * the same language and rating. Results live only as long as this object (the sheet), as Giphy's
 * terms ask.
 *
 * Runs on one thread (the main thread in the app): every call and every launch is from it.
 */
class GifFeed(
    private val client: GiphyClient,
    /** The server of the chat the sheet is over, which may ask Giphy in this phone's place. */
    private val server: () -> MattermostClient?,
    private val key: () -> String,
    private val scope: CoroutineScope,
    private val lang: String = Locale.getDefault().language,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** A search no longer kept, so whatever was kept beside it (its grid) can go too. */
    private val onDrop: (String) -> Unit = {},
) {
    private class Results(val query: String) {
        var gifs: List<GiphyGif> = emptyList()
        var next = 0
        var done = false
        /** Why paging stopped, when a page failed. */
        var error: String? = null

        fun add(page: GiphyPage) {
            gifs = (gifs + page.gifs).distinctBy { it.id }
            next = page.offset + page.count
            val max = if (query.isEmpty()) GiphyClient.TRENDING_MAX_OFFSET else GiphyClient.SEARCH_MAX_OFFSET
            done = page.count < GiphyClient.LIMIT || (page.total != null && next >= page.total) || next > max
        }
    }

    private enum class Phase { Waiting, Loading, Shown, Failed }

    private val _view = MutableStateFlow(GifView())
    val view: StateFlow<GifView> = _view

    private var trending: Results? = null
    /** Searches made in this sheet, the one used longest ago going first past [KEPT]. */
    private val searches = object : LinkedHashMap<String, Results>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Results>) =
            (size > KEPT).also { if (it) onDrop(eldest.key) }
    }
    private fun kept(q: String) = if (q.isEmpty()) trending else searches[q]
    private var wanted: String? = null
    private var phase = Phase.Waiting
    private var first: Job? = null
    /** Trending's first page, never cancelled for a search. */
    private var trendingFirst: Job? = null
    private var more: Job? = null

    /** The tab is shown with [text] in the box: what it asks for, at once. A failed first page stays failed. */
    fun open(text: String) = want(normalise(text), now = true, retry = false)

    /** The box now holds [text]: searched once typing stops for [DEBOUNCE_MS]. */
    fun type(text: String) = want(normalise(text), now = false)

    /** The keyboard's Search key, and "Try again": searched at once, a failed first page asked for again. */
    fun search(text: String) = want(normalise(text), now = true)

    /** The list is near its end: the next page, if there is one and nothing stopped it. */
    fun more() {
        val q = wanted ?: return
        val r = kept(q) ?: return
        if (phase != Phase.Shown || more?.isActive == true || r.done || r.error != null) return
        more = scope.launch {
            show(r, loadingMore = true)
            try {
                r.add(client.page(server(), key(), q.ifEmpty { null }, r.next, lang))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                r.error = sentenceFor(e)
            } finally {
                // Not once these results were let go of.
                if (wanted == q && kept(q) === r) show(r)
            }
        }
    }

    /**
     * The server asks Giphy from now on: what Giphy itself found goes, because its previews would go
     * on being loaded from there, and what is shown is asked for again.
     */
    fun serverTookOver() {
        listOf(first, trendingFirst).forEach { it?.cancel() }
        letGo()
        val target = wanted ?: return
        wanted = null
        _view.value = GifView(target)
        want(target, now = phase != Phase.Waiting)
    }

    /**
     * The server no longer asks Giphy, and has no previews of what it found either. A search under
     * way sees to itself ([GiphyClient.page]). Otherwise Giphy is asked for nothing before somebody
     * searches or tries again: a server whose plugin only starts again is back in a moment.
     */
    fun serverLeft() {
        letGo()
        val target = wanted ?: return
        _view.value = GifView(target)
        if ((if (target.isEmpty()) trendingFirst else first)?.isActive == true) return
        phase = Phase.Failed
        _view.value = GifView(target, emptyList(), LEFT_SENTENCE, failed = true)
    }

    private fun letGo() {
        more?.cancel()
        trending = null
        onDrop("")
        searches.keys.forEach(onDrop)
        searches.clear()
    }

    private fun want(target: String, now: Boolean, retry: Boolean = now) {
        if (target == wanted) {
            // Still typing (a space, say) waits again; the Search key ends a wait or tries a failed search again.
            val again = phase == Phase.Waiting || (retry && phase == Phase.Failed)
            if (!again) return
        }
        wanted = target
        first?.cancel()
        more?.cancel()
        val have = kept(target)
        if (have != null) {
            phase = Phase.Shown
            show(have)
            return
        }
        if (target.isEmpty()) {
            trendingFirstPage()
            return
        }
        phase = Phase.Waiting
        first = scope.launch {
            if (!now) sleep(DEBOUNCE_MS)
            phase = Phase.Loading
            _view.value = GifView(target)
            val r = Results(target)
            try {
                r.add(client.page(server(), key(), target, 0, lang))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                phase = Phase.Failed
                _view.value = failedView(target, e)
                return@launch
            }
            searches[target] = r
            phase = Phase.Shown
            show(r)
        }
    }

    /** Trending is never typed, so it never waits; a call already on its way is waited for, not made again. */
    private fun trendingFirstPage() {
        phase = Phase.Loading
        _view.value = GifView("")
        if (trendingFirst?.isActive == true) return
        trendingFirst = scope.launch {
            val r = Results("")
            val failed = try {
                r.add(client.page(server(), key(), null, 0, lang))
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            if (failed == null) trending = r
            if (wanted != "") return@launch
            if (failed == null) {
                phase = Phase.Shown
                show(r)
            } else {
                phase = Phase.Failed
                _view.value = failedView("", failed)
            }
        }
    }

    private fun failedView(q: String, e: Exception) =
        GifView(q, emptyList(), sentenceFor(e), failed = true, limited = e is GiphyLimited)

    private fun show(r: Results, loadingMore: Boolean = false) {
        _view.value = GifView(r.query, r.gifs, r.error, loadingMore)
    }

    companion object {
        const val DEBOUNCE_MS = 700L
        /** Searches kept besides trending while the sheet is open. */
        const val KEPT = 12

        const val LIMIT_SENTENCE = "Giphy's limit for this key was reached. Try again in a few minutes, or set your own key in Settings."
        const val FAILED_SENTENCE = "GIFs aren't loading. Try again, or set your own Giphy key in Settings."

        /** When the server asks Giphy in this phone's place and doesn't say what is wrong: another key would change nothing. */
        const val SERVER_SENTENCE = "GIFs aren't loading. Your server asks Giphy for them. Try again in a moment."

        /** When the server stopped asking Giphy while its GIFs were shown. */
        const val LEFT_SENTENCE = "Your server isn't searching Giphy right now. Try again to search from this phone."

        fun sentenceFor(e: Exception) = when (e) {
            is GiphyLimited -> LIMIT_SENTENCE
            is GifsRefused -> e.sentence.ifEmpty { SERVER_SENTENCE }
            else -> FAILED_SENTENCE
        }

        /** What is searched for [text]: trimmed, single spaces, lower case; under 2 characters, trending (""). */
        fun normalise(text: String): String {
            val q = text.trim().split(Regex("\\s+")).joinToString(" ").lowercase(Locale.ROOT)
            return if (q.codePointCount(0, q.length) < 2) "" else q
        }
    }
}
