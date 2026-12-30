package ceo.villa.matty.data.net

import ceo.villa.matty.data.api.MattermostClient
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/**
 * The copies the server at [server] keeps of the pictures people post from other sites (the Matty
 * plugin's `GET /picture`): whether it keeps any, and which of the pictures this app loads it may
 * be asked for.
 *
 * Only a picture a message made the app show is ever asked for there, so that an address loaded
 * for another reason (another signed-in server's, the GIF search's) is never told to this one.
 * Such a picture's address is given a mark that names the server ([marked]). The mark stands after
 * the "#", so no request carries it, but the app's own caches go by the whole address: what one
 * server says a picture is can't be shown in another server's messages.
 */
class PictureCopies(server: HttpUrl) {
    private class Offer(val route: HttpUrl, val except: Set<String>)

    private val mark = "$MARKED$server"
    @Volatile private var offer: Offer? = null

    /**
     * Told what the server now says, for the next start, when messages are drawn before it has
     * been asked: the sites it leaves alone, or null for no copies.
     */
    var remember: (List<String>?) -> Unit = {}

    /** The server keeps copies: they are at [route], for every site but those in [except] and what is under them. */
    fun offered(route: HttpUrl, except: List<String>) {
        recalled(route, except)
        remember(except)
    }

    /** [offered], as the server said it last time. */
    fun recalled(route: HttpUrl, except: List<String>) {
        offer = Offer(route, except.mapTo(HashSet()) { it.trim().trim('.').lowercase() }.apply { remove("") })
    }

    /** It keeps none (any more). */
    fun withdrawn() {
        offer = null
        remember(null)
    }

    /**
     * The address to load a message's picture at [url], on another site, from: marked while there
     * may be a copy of it. What stands after the "#" in the message goes either way, or a message
     * here could name another server.
     */
    internal fun marked(url: String): String {
        val address = url.toWebUrlOrNull() ?: return url
        return if (kept(address)) address.newBuilder().fragment(mark).build().toString() else url.substringBefore('#')
    }

    /** Whether [url] is marked for another server than this one. */
    internal fun isAnothers(url: HttpUrl): Boolean = isMarked(url) && url.fragment != mark

    /**
     * Where the copy of the picture loaded from [url] is; null when there is none to ask for.
     * [behind] is the address on the other site when [url] asks this server's own image proxy for it.
     * The server has none of an address longer than [LONGEST].
     */
    internal fun of(url: HttpUrl, behind: String?): HttpUrl? {
        val from = offer ?: return null
        val outside = if (behind != null) behind.toWebUrlOrNull() else url.takeIf { it.fragment == mark }
        if (outside == null || !kept(outside)) return null
        val address = outside.newBuilder().fragment(null).build().toString()
        if (address.length > LONGEST) return null
        return from.route.newBuilder().addQueryParameter("url", address).build().takeIf { it.toString().length <= LONGEST_HERE }
    }

    /** Whether there are copies, and the site of [url] is not one of those left alone, or under one. */
    private fun kept(url: HttpUrl): Boolean {
        val except = offer?.except ?: return false
        return generateSequence(url.host.lowercase().trimEnd('.')) { it.substringAfter('.', "").ifEmpty { null } }.none { it in except }
    }

    internal companion object {
        private const val MARKED = "matty-copy="
        private const val LONGEST = 4096

        /**
         * The longest address the server is asked for a picture at, as it is sent. The reverse
         * proxy in front of it closes the whole connection over a longer one: nginx does past 8 KB.
         */
        const val LONGEST_HERE = 8_000

        /** Whether [url] is a message's picture that some server may have a copy of. */
        fun isMarked(url: HttpUrl): Boolean = url.fragment?.startsWith(MARKED) == true

        /** The server named by [url]'s mark; null without one. */
        fun serverIn(url: HttpUrl): HttpUrl? = url.fragment?.takeIf { isMarked(url) }?.removePrefix(MARKED)?.toWebUrlOrNull()
    }
}

/**
 * For the image loader's client: a picture from another site is asked for at the signed-in
 * server's copies first, and loaded as it always was when there is no copy, for whatever reason.
 *
 * It goes before what adds the session's token, which the request for the copy needs as any other
 * picture of the server's does.
 */
internal class CopiesFirst(private val client: () -> MattermostClient?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val asked = chain.request()
        val current = client()
        // One still waiting from the messages of a server that was left since: it has the copy, and
        // the site is not asked from here because of that.
        if (current?.copies?.isAnothers(asked.url) ?: PictureCopies.isMarked(asked.url)) throw IOException("Its server is no longer the one shown")
        val copy = copyOf(asked, current) ?: return chain.proceed(asked)
        val answer = try {
            chain.proceed(asked.newBuilder().url(copy).removeHeader("If-None-Match").removeHeader("If-Modified-Since").build())
        } catch (e: IOException) {
            if (chain.call().isCanceled()) throw e
            null
        }
        // Only what says it is a copy is one: a page some proxy answers with is not.
        if (answer != null && answer.code == 200 && answer.header(MARK) == "copy") return answer
        answer?.close()
        return chain.proceed(asked)
    }

    private fun copyOf(asked: Request, c: MattermostClient?): HttpUrl? {
        // A request with a sign-in of its own is another server's: it goes nowhere else.
        if (c == null || asked.method != "GET" || asked.header("Authorization") != null) return null
        return c.copies.of(asked.url, c.behindProxy(asked.url.toString()))
    }

    internal companion object {
        /** The header by which an answer says that it is a copy. */
        const val MARK = "X-Matty-Picture"
    }
}
