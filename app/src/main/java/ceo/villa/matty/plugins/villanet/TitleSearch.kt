package ceo.villa.matty.plugins.villanet

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** What the title box has to show under what was typed. */
internal sealed interface TitleLookup {
    /** Nothing asked: too few letters, or nothing to look up. */
    data object Idle : TitleLookup

    /** What the plugin found for [query]; an empty list is an answer too. */
    data class Found(val kind: String, val query: String, val titles: VnTitles) : TitleLookup

    /** Titles of this kind can't be looked up on this server; [words] are its own. */
    data class Off(val words: String) : TitleLookup

    /** The search didn't go through. */
    data class Failed(val words: String) : TitleLookup
}

/**
 * Looks titles up while somebody types one, gently: a search goes out only once the typing has
 * rested for a moment, an answer in hand is not asked for again, and never more than
 * [MOST_A_MINUTE] go out in a minute (the plugin answers 40, and the web panel may be searching
 * for the same person). [look] is cancelled when the words change, and the request with it.
 *
 * Not thread-safe: the main thread only. [ask] is the request, [words] what a failure of it is
 * called, [clock] any clock that only goes forward, and [wait] lets it pass.
 */
internal class TitleSearch(
    private val ask: suspend (kind: String, query: String) -> VnTitles,
    private val words: (Throwable) -> String,
    private val clock: () -> Long,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    private val kept = object : LinkedHashMap<String, TitleLookup.Found>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TitleLookup.Found>) = size > KEPT
    }

    /** The kinds this server can't look up, with its sentence and when it said so. */
    private val off = HashMap<String, Pair<String, Long>>()
    private val asked = ArrayDeque<Long>()

    /** The plugin asked for a pause until then. */
    private var restUntil = 0L

    /** What is already known for [query], at once: nothing has to be asked. */
    fun known(kind: String, query: String): TitleLookup? {
        off[kind]?.let { (said, at) -> if (clock() - at < OFF_MS) return TitleLookup.Off(said) else off.remove(kind) }
        return kept[key(kind, query)]
    }

    /**
     * Looks [query] up among titles of [kind] ("movie" or "game") and hands [show] what there is
     * to say, more than once when a source that hadn't answered does later. [busy] is told
     * whether an answer is being waited for.
     */
    suspend fun look(kind: String, query: String, busy: (Boolean) -> Unit, show: (TitleLookup) -> Unit) {
        known(kind, query)?.let { show(it); return }
        try {
            wait(REST_MS)
            busy(true)
            var onceMore = true
            while (true) {
                pace()
                val titles = try {
                    ask(kind, query)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    show(TitleLookup.Failed(words(e)))
                    val refused = e as? VillaNetException
                    if (refused == null || refused.code != RATE_LIMITED) return
                    // Too many in a minute: the plugin says when it will answer again, and the
                    // words still in the box are looked up then.
                    restUntil = clock() + refused.retryAfterMs.coerceIn(LEAST_REST_MS, WINDOW_MS)
                    continue
                }
                if (titles.unavailable.isNotBlank()) {
                    off[kind] = titles.unavailable to clock()
                    show(TitleLookup.Off(titles.unavailable))
                    return
                }
                val found = TitleLookup.Found(kind, query, titles)
                show(found)
                if (titles.incomplete.isEmpty()) {
                    kept[key(kind, query)] = found
                    return
                }
                // One of the two sources was too slow. The plugin has its answer a moment later.
                if (!onceMore) return
                onceMore = false
                busy(false)
                wait(INCOMPLETE_AGAIN_MS)
                busy(true)
            }
        } finally {
            busy(false)
        }
    }

    fun clear() {
        kept.clear()
        off.clear()
        asked.clear()
        restUntil = 0
    }

    /** Waits until another search may go out, and counts it. */
    private suspend fun pace() {
        while (true) {
            val now = clock()
            while (asked.isNotEmpty() && now - asked.first() >= WINDOW_MS) asked.removeFirst()
            val left = maxOf(restUntil - now, if (asked.size >= MOST_A_MINUTE) asked.first() + WINDOW_MS - now else 0)
            if (left <= 0) { asked.addLast(now); return }
            wait(left)
        }
    }

    private fun key(kind: String, query: String) = kind + "|" + query.lowercase()

    companion object {
        /** How long the typing must rest. */
        const val REST_MS = 300L
        const val INCOMPLETE_AGAIN_MS = 1_500L
        const val MOST_A_MINUTE = 30
        const val WINDOW_MS = 60_000L
        const val LEAST_REST_MS = 1_000L
        /** A server that can't look a kind up is asked again after this: its admin may have set it up. */
        const val OFF_MS = 5 * 60_000L
        private const val KEPT = 60
        private const val RATE_LIMITED = "rate_limited"
    }
}
