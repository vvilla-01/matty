package ceo.villa.matty.data.giphy

import android.util.Log
import ceo.villa.matty.BuildConfig
import ceo.villa.matty.data.api.GiphyGif
import ceo.villa.matty.data.api.GifPreview
import ceo.villa.matty.data.api.GiphyResponse
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.shallowJson
import ceo.villa.matty.data.net.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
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
 * A server whose Matty plugin asks Giphy itself ([ServerGifs]) is asked in Giphy's place, with the
 * same question, and answers in the same form. Its admin may have given it a key, which it then uses
 * and tells nobody, and its rating counts. Only a key typed in Settings stays in use: it is told that
 * the key is the person's own.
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

    /** Requests sent to Giphy by this client so far, by way of the server or not. */
    @Volatile var requests: Int = 0
        private set

    /**
     * One page: trending when [query] is null, otherwise a search. The server at [from] is asked for
     * it where it asks Giphy in this phone's place, and Giphy itself otherwise. Throws [GiphyLimited]
     * without a call while the key cools down, [GifsRefused] when the server is asked and has none to
     * give, and [IOException] for any other failure.
     */
    suspend fun page(from: MattermostClient?, key: String, query: String?, offset: Int, lang: String, rating: String = RATING, limit: Int = LIMIT): GiphyPage {
        val typed = settingsKey()
        synchronized(cooling) {
            if (seenSettingsKey != null && seenSettingsKey != typed) cooling.clear()
            seenSettingsKey = typed
            val left = (cooling[key]?.until ?: 0L) - now()
            if (left > 0) throw GiphyLimited(left)
        }
        val question = if (query == null) {
            "api_key=${enc(key)}&limit=$limit&offset=$offset&rating=$rating"
        } else {
            "api_key=${enc(key)}&q=${enc(query)}&limit=$limit&offset=$offset&rating=$rating&lang=$lang"
        }
        val n = synchronized(cooling) { ++requests }
        log(requestLine(n, query == null, offset))
        var here = from?.gifs?.page(query == null)
        val own = if (typed.isNotBlank() && key == typed) "&own=1" else ""
        var answer = if (from != null && here != null) askServer(from, "$here?$question$own") else null
        if (answer == null) {
            here = null
            answer = fetcher.get("https://api.giphy.com/v1/gifs/${if (query == null) "trending" else "search"}?$question")
        }
        if (answer.code == 429) {
            val ms = synchronized(cooling) {
                val step = cooling[key]?.nextMs ?: FIRST_COOL_MS
                cooling[key] = Cooling(now() + step, (step * 2).coerceAtMost(LONGEST_COOL_MS))
                step
            }
            throw GiphyLimited(ms)
        }
        if (answer.code !in 200..299) throw if (here != null) GifsRefused(sentenceIn(answer.body)) else IOException("Giphy returned ${answer.code}")
        synchronized(cooling) { cooling.remove(key) }
        val through = from?.gifs?.takeIf { here != null }
        val r = withContext(decodeOn) {
            val r = MattermostJson.decodeFromString(GiphyResponse.serializer(), shallowJson(answer.body))
            r.copy(data = r.data.map { it.copy(preview = previewOf(it, through)) })
        }
        // The server leaves out what can't be shown from there, and says how far the list has moved on.
        return GiphyPage(r.data, r.pagination?.totalCount?.takeIf { it > 0 }, offset, maxOf(r.data.size, r.pagination?.count ?: 0))
    }

    /**
     * What [from] answers at [url]; null when it no longer asks Giphy for anybody ([noLonger]).
     * Giphy is then asked from here, as with any other server.
     */
    private suspend fun askServer(from: MattermostClient, url: String): GiphyAnswer? {
        val answer = try {
            serverFetcher(from).get(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw GifsRefused("", e)
        }
        if (!noLonger(answer)) return answer
        from.gifs.withdrawn()
        return null
    }

    /**
     * Whether a server that answers so asks Giphy for nobody (any more): it sends the app there
     * itself (switched off just now), has no such route (its plugin is off, or an older one again),
     * or runs no plugins at all. To a reader who hasn't linked a stream, an older plugin says of any
     * route it doesn't know that it is for those who have; this one is for everybody.
     */
    private fun noLonger(answer: GiphyAnswer) = when (answer.code) {
        307, 404, 501 -> true
        403 -> refusalIn(answer.body).code.let { it == "locked" || it == "watch_only" }
        else -> false
    }

    private fun serverFetcher(from: MattermostClient) = OkHttpGiphyFetcher(from.apiHttp) { from.request(it) }

    /** The server's own word on why there is nothing; "" when it gave none. */
    private fun sentenceIn(body: String): String = refusalIn(body).error.trim()

    private fun refusalIn(body: String): Refusal =
        runCatching { MattermostJson.decodeFromString(Refusal.serializer(), body) }.getOrDefault(Refusal())

    @Serializable
    private class Refusal(val error: String = "", val code: String = "")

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

        /**
         * What the picker shows of [gif]: a small moving picture, from Giphy or [through] the server
         * that asked. That one's answer has an address of Giphy's in one place, the picture that is
         * posted ([markdownFor]), and it is not loaded here.
         */
        internal fun previewOf(gif: GiphyGif, through: ServerGifs?): GifPreview {
            val images = gif.images
            if (through == null) {
                val image = images.fixedWidthSmall.takeIf { it.url.isNotBlank() } ?: images.fixedHeight
                return GifPreview(image.webp.ifBlank { image.url }, image.width, image.height)
            }
            for (image in listOf(images.fixedWidthSmall, images.fixedHeightSmall)) {
                val address = through.preview(image.webp).ifEmpty { through.preview(image.url) }
                if (address.isNotEmpty()) return GifPreview(address, image.width, image.height)
            }
            return GifPreview(through.preview(images.fixedHeight.webp), images.fixedHeight.width, images.fixedHeight.height)
        }

        fun markdownFor(gif: GiphyGif): String {
            val title = gif.title.replace("[", "").replace("]", "").ifBlank { "GIF" }
            return "![$title](${gif.images.fixedHeight.url})"
        }
    }
}

/**
 * One page of Giphy's answer: the GIFs, Giphy's total for the query (when given), where it began, and
 * how many places of the list it has.
 */
data class GiphyPage(val gifs: List<GiphyGif>, val total: Int?, val offset: Int, val count: Int)

/** Giphy's limit for the key was reached; no call is made for [msLeft] more milliseconds. */
class GiphyLimited(val msLeft: Long) : IOException("Giphy's limit for this key was reached")

/** The server that asks Giphy in this phone's place has no GIFs to give: [sentence] is its own word on it, "" when there is none. */
class GifsRefused(val sentence: String, cause: Throwable? = null) : IOException("The server has no GIFs to give", cause)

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
class OkHttpGiphyFetcher(
    private val http: OkHttpClient,
    private val request: (String) -> Request.Builder = { Request.Builder().url(it) },
) : GiphyFetcher {
    override suspend fun get(url: String): GiphyAnswer = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request(url).build())
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val answer = try {
                    response.use { GiphyAnswer(it.code, it.text(PAGE_MOST_BYTES)) }
                } catch (e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                    return
                }
                if (cont.isActive) cont.resume(answer)
            }
        })
    }

    internal companion object {
        /** The most of a page that is read: its [GiphyClient.LIMIT] GIFs come to a few hundred KB. */
        const val PAGE_MOST_BYTES = 4L * 1024 * 1024
    }
}
