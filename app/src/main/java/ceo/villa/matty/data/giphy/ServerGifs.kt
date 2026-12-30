package ceo.villa.matty.data.giphy

import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.plugins.villanet.VILLANET_ID
import okhttp3.HttpUrl

/**
 * Whether the server at [server] asks Giphy in this phone's place (the Matty plugin's `GET /gifs/`
 * routes, from 4.14.0), so that Giphy sees the server and not who searches. While it does, the GIF
 * picker asks Giphy for nothing: neither a page nor a preview, also not when the server refuses.
 */
class ServerGifs(private val server: HttpUrl) {
    @Volatile private var route: HttpUrl? = null

    /** Whether it does now. */
    val on: Boolean get() = route != null

    /** Told what the server now says, for the next start, when the picker can be opened before it has been asked. */
    var remember: (Boolean) -> Unit = {}

    /** The server asks Giphy itself, at [route]: "trending", "search" and "picture" stand under it. */
    fun offered(route: HttpUrl) {
        recalled(route)
        remember(true)
    }

    /** [offered], as the server said it last time. */
    fun recalled(route: HttpUrl) {
        this.route = route
    }

    /** It doesn't (any more). */
    fun withdrawn() {
        route = null
        remember(false)
    }

    /** Where to ask for a page, with nothing in the query yet; null while Giphy itself is asked. */
    internal fun page(trending: Boolean): HttpUrl? = route?.newBuilder()?.addPathSegment(if (trending) "trending" else "search")?.build()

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
