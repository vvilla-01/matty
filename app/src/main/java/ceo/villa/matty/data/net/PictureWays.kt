package ceo.villa.matty.data.net

import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options
import okhttp3.HttpUrl
import okhttp3.Interceptor

/** Which way a picture came to this phone. */
enum class PictureWay {
    /** From the signed-in server: a file on it, or another site's picture that it passed on or has a copy of. */
    Server,

    /** Straight from another site, which saw this phone's address. */
    Site,
}

/**
 * Who handed out the pictures the app shows, for the mark on each ([PictureWay]).
 *
 * It goes by who was really asked: the server can send a request on, another site can send one on to
 * the server once it has seen this phone, and the copy of a picture that was asked for may be missing
 * ([CopiesFirst]). [notes] hears the answer to every request and writes who had a part in it into the
 * answer's headers, which the picture cache keeps with the picture; read from there, [over] tells of
 * it again. A name another site writes there itself is overwritten. In memory only the latest [MOST],
 * more than there are pictures kept in memory.
 */
@OptIn(ExperimentalCoilApi::class)
class PictureWays {
    /** The sites and servers that a picture came from, one after another, by the address it was asked for at. */
    private val from = object : LinkedHashMap<String, List<HttpUrl>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<HttpUrl>>) = size > MOST
    }

    /**
     * Which way the picture at [address] came, for somebody signed in to [server]. Null where that
     * isn't known: it was marked as one the server may have a copy of, and who answered is forgotten.
     */
    fun of(address: String, server: HttpUrl): PictureWay? {
        val asked = address.toWebUrlOrNull() ?: return null
        val came = synchronized(from) { from[asked.toString()] } ?: listOf(asked.takeUnless(PictureCopies::isMarked) ?: return null)
        return if (came.all { TransportPolicy.sameOrigin(it, server) }) PictureWay.Server else PictureWay.Site
    }

    fun forget() = synchronized(from) { from.clear() }

    private fun note(asked: HttpUrl, came: List<HttpUrl>) {
        synchronized(from) { from[asked.toString()] = came }
    }

    /** For the image loader's client, before everything else in it: it hears the answer last, from whoever gave it. */
    val notes = Interceptor { chain ->
        val asked = chain.request().url
        val answer = chain.proceed(chain.request())
        // 304: the picture that is kept is the right one, says whoever answers now.
        if (!answer.isSuccessful && answer.code != 304) return@Interceptor answer
        val came = generateSequence(answer) { it.priorResponse }.map { it.request.url.site() }.distinct().toList()
        note(asked, came)
        answer.newBuilder().header(CAME_FROM, came.joinToString(" ")).build()
    }

    /** [strategy], and what it answers from the disk is noted too. */
    fun over(strategy: CacheStrategy): CacheStrategy = object : CacheStrategy by strategy {
        override suspend fun read(cacheResponse: NetworkResponse, networkRequest: NetworkRequest, options: Options): CacheStrategy.ReadResult {
            val read = strategy.read(cacheResponse, networkRequest, options)
            if (read.response != null) networkRequest.url.toWebUrlOrNull()?.let { note(it, keptFrom(it, cacheResponse.headers)) }
            return read
        }
    }

    internal companion object {
        private const val CAME_FROM = "X-Matty-Came-From"
        private const val MOST = 2_000

        /** Who the picture at [asked] is from, that was kept with [headers]: as they say, or as they show in one kept before this was written into them. */
        internal fun keptFrom(asked: HttpUrl, headers: NetworkHeaders): List<HttpUrl> =
            headers[CAME_FROM]?.split(' ')?.mapNotNull { it.toWebUrlOrNull() }?.ifEmpty { null }
                ?: listOf(if (headers[CopiesFirst.MARK] == "copy") PictureCopies.serverIn(asked) ?: asked.site() else asked.site())

        private fun HttpUrl.site(): HttpUrl = HttpUrl.Builder().scheme(scheme).host(host).port(port).build()
    }
}
