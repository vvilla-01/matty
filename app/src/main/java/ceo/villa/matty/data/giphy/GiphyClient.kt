package ceo.villa.matty.data.giphy

import android.util.Log
import ceo.villa.matty.BuildConfig
import ceo.villa.matty.data.api.GiphyGif
import ceo.villa.matty.data.api.GiphyResponse
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.shallowJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The GIF picker, done the way Mattermost's web and desktop apps do it: the server hands out a
 * Giphy SDK key in its client config (ServiceSettings.GiphySdkKey, or Mattermost's built-in key
 * when the admin leaves it blank) and the client talks to Giphy directly. A chosen GIF is posted
 * as `![title](fixed_height url)`, so every Mattermost client renders it.
 *
 * Every Giphy call of the app goes through here. A 429 (the key's limit) stops every call with
 * that key for a cool-down, 2 minutes doubling up to 30 on each further 429, back to 2 after an
 * answer that works. The cool-down ends when the key in Settings changes.
 */
class GiphyClient(
    private val fetcher: GiphyFetcher,
    /** The Giphy key typed in Settings (blank for the server's). */
    private val settingsKey: () -> String = { "" },
    /** Milliseconds on a clock that only goes forward. */
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    /** One line per request with a running count; only debug builds write it. */
    private val log: (String) -> Unit = { if (BuildConfig.DEBUG) Log.d("Matty", it) },
    /** Where an answer is decoded: a page of 50 is a few hundred kilobytes of JSON. */
    private val decodeOn: CoroutineContext = Dispatchers.Default,
) {
    constructor(http: OkHttpClient, settingsKey: () -> String) : this(OkHttpGiphyFetcher(http), settingsKey)

    private class Cooling(val until: Long, val nextMs: Long)

    private val cooling = HashMap<String, Cooling>()
    private var seenSettingsKey: String? = null

    /** Requests sent to Giphy by this client so far. */
    @Volatile var requests: Int = 0
        private set

    /**
     * One page: trending when [query] is null, otherwise a search. Throws [GiphyLimited] without a
     * call while the key cools down, and [IOException] for any other failure.
     */
    suspend fun page(key: String, query: String?, offset: Int, lang: String, rating: String = RATING, limit: Int = LIMIT): GiphyPage {
        synchronized(cooling) {
            val typed = settingsKey()
            if (seenSettingsKey != null && seenSettingsKey != typed) cooling.clear()
            seenSettingsKey = typed
            val left = (cooling[key]?.until ?: 0L) - now()
            if (left > 0) throw GiphyLimited(left)
        }
        val url = if (query == null) {
            "https://api.giphy.com/v1/gifs/trending?api_key=${enc(key)}&limit=$limit&offset=$offset&rating=$rating"
        } else {
            "https://api.giphy.com/v1/gifs/search?api_key=${enc(key)}&q=${enc(query)}&limit=$limit&offset=$offset&rating=$rating&lang=$lang"
        }
        val n = synchronized(cooling) { ++requests }
        log(requestLine(n, query == null, offset))
        val answer = fetcher.get(url)
        if (answer.code == 429) {
            val ms = synchronized(cooling) {
                val step = cooling[key]?.nextMs ?: FIRST_COOL_MS
                cooling[key] = Cooling(now() + step, (step * 2).coerceAtMost(LONGEST_COOL_MS))
                step
            }
            throw GiphyLimited(ms)
        }
        if (answer.code !in 200..299) throw IOException("Giphy returned ${answer.code}")
        synchronized(cooling) { cooling.remove(key) }
        val r = withContext(decodeOn) { MattermostJson.decodeFromString(GiphyResponse.serializer(), shallowJson(answer.body)) }
        return GiphyPage(r.data, r.pagination?.totalCount, offset, r.data.size)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        /** Giphy's most per call for a beta key. */
        const val LIMIT = 50
        const val RATING = "g"
        /** The highest offset Giphy takes for trending and for a search. */
        const val TRENDING_MAX_OFFSET = 499
        const val SEARCH_MAX_OFFSET = 4999
        const val FIRST_COOL_MS = 2 * 60_000L
        const val LONGEST_COOL_MS = 30 * 60_000L

        /** The debug log's line for request [n]; never the key or what was searched. */
        fun requestLine(n: Int, trending: Boolean, offset: Int) =
            "Giphy request $n: ${if (trending) "trending" else "search"} at offset $offset"

        fun markdownFor(gif: GiphyGif): String {
            val title = gif.title.replace("[", "").replace("]", "").ifBlank { "GIF" }
            return "![$title](${gif.images.fixedHeight.url})"
        }
    }
}

/** One page of Giphy's answer: the GIFs, Giphy's total for the query (when given), where it began. */
data class GiphyPage(val gifs: List<GiphyGif>, val total: Int?, val offset: Int, val count: Int)

/** Giphy's limit for the key was reached; no call is made for [msLeft] more milliseconds. */
class GiphyLimited(val msLeft: Long) : IOException("Giphy's limit for this key was reached")

/** What Giphy answered: the status and the body. */
class GiphyAnswer(val code: Int, val body: String)

/** Sends one GET to Giphy. */
fun interface GiphyFetcher {
    suspend fun get(url: String): GiphyAnswer
}

/**
 * The real fetcher: a call that is cancelled with its coroutine, read and closed on OkHttp's own
 * thread.
 */
class OkHttpGiphyFetcher(private val http: OkHttpClient) : GiphyFetcher {
    override suspend fun get(url: String): GiphyAnswer = suspendCancellableCoroutine { cont ->
        val call = http.newCall(Request.Builder().url(url).build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val answer = try {
                    response.use { GiphyAnswer(it.code, it.body?.string().orEmpty()) }
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                    return
                }
                if (cont.isActive) cont.resume(answer)
            }
        })
    }
}
