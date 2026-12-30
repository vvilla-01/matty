package ceo.villa.matty.data.giphy

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.plugins.villanet.VILLANET_ID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Whether the server at [server] asks Giphy in this phone's place (the Matty plugin's `GET /gifs/`
 * routes, from 4.14.0), so that Giphy sees the server and not who searches. While it does, the GIF
 * picker asks Giphy for nothing: neither a page nor a preview, also not when the server refuses.
 */
class ServerGifs(private val server: HttpUrl) {
    private val _route = MutableStateFlow<HttpUrl?>(null)

    /** Where the server is asked; null while Giphy itself is. An open picker follows it. */
    val route: StateFlow<HttpUrl?> = _route.asStateFlow()

    /** Whether the server asks Giphy now. */
    val on: Boolean get() = _route.value != null

    /** Told what the server now says, for the next start, when the picker can be opened before it has been asked. */
    var remember: (Boolean) -> Unit = {}

    /** The server asks Giphy itself, at [route]: "trending", "search" and "picture" stand under it. */
    fun offered(route: HttpUrl) {
        recalled(route)
        remember(true)
    }

    /** [offered], as the server said it last time. */
    fun recalled(route: HttpUrl) {
        _route.value = route
    }

    /** It doesn't (any more). */
    fun withdrawn() {
        _route.value = null
        remember(false)
    }

    /** Where to ask for a page, with nothing in the query yet; null while Giphy itself is asked. */
    internal fun page(trending: Boolean): HttpUrl? = _route.value?.newBuilder()?.addPathSegment(if (trending) "trending" else "search")?.build()

    /** Where to load the preview from that the server's answer has at [address], a path on it; "" for anything else. */
    internal fun preview(address: String): String {
        if (!address.startsWith("/")) return ""
        return server.resolve(address)?.takeIf(::isPreview)?.toString().orEmpty()
    }

    /** Whether [url] is one of the server's previews. */
    fun isPreview(url: HttpUrl): Boolean = TransportPolicy.sameOrigin(url, server) && url.encodedPath.endsWith(PREVIEW)

    internal companion object {
        private const val PREVIEW = "/plugins/$VILLANET_ID/api/v1/gifs/picture"

        /** The previews loaded at once: as many as the server fetches for one person. */
        const val PREVIEWS_AT_ONCE = 8
    }
}

/**
 * Loads pictures with [http], and the GIF picker's previews that come from [server] in a queue of
 * their own: on their way there and on to Giphy, they would keep its other pictures waiting.
 */
class PreviewsApart(private val http: OkHttpClient, private val server: () -> MattermostClient?) : Call.Factory {
    internal val previews = http.newBuilder().dispatcher(Dispatcher().apply { maxRequestsPerHost = ServerGifs.PREVIEWS_AT_ONCE }).build()

    override fun newCall(request: Request): Call =
        (if (server()?.gifs?.isPreview(request.url) == true) previews else http).newCall(request)
}
