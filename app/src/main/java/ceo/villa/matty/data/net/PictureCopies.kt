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

    private val mark = "matty-copy=$server"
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

    /** The address to load a message's picture at [url], on another site, from: marked while there may be a copy of it. */
    internal fun marked(url: String): String {
        val address = url.toWebUrlOrNull()
        return if (address == null || !kept(address)) url else address.newBuilder().fragment(mark).build().toString()
    }

    /**
     * Where the copy of the picture loaded from [url] is; null when there is none to ask for.
     * [behind] is the address on the other site when [url] asks this server's own image proxy for it.
     */
    internal fun of(url: HttpUrl, behind: String?): HttpUrl? {
        val from = offer ?: return null
        val outside = if (behind != null) behind.toWebUrlOrNull() else url.takeIf { it.fragment == mark }
        if (outside == null || !kept(outside)) return null
        return from.route.newBuilder().addQueryParameter("url", outside.newBuilder().fragment(null).build().toString()).build()
    }

    /** Whether there are copies, and the site of [url] is not one of those left alone, or under one. */
    private fun kept(url: HttpUrl): Boolean {
        val except = offer?.except ?: return false
        return generateSequence(url.host.lowercase().trimEnd('.')) { it.substringAfter('.', "").ifEmpty { null } }.none { it in except }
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
        val copy = copyOf(asked) ?: return chain.proceed(asked)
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

    private fun copyOf(asked: Request): HttpUrl? {
        // A request with a sign-in of its own is another server's: it goes nowhere else.
        if (asked.method != "GET" || asked.header("Authorization") != null) return null
        val c = client() ?: return null
        return c.copies.of(asked.url, c.behindProxy(asked.url.toString()))
    }

    private companion object {
        const val MARK = "X-Matty-Picture"
    }
}
