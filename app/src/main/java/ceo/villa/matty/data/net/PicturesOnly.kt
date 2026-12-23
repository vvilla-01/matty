package ceo.villa.matty.data.net

import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options

/**
 * What Coil keeps on disk: pictures, and never the answer that there is none.
 *
 * Coil would also keep a 404, a 410, a 501 and a few more, and answer from them ever after without
 * asking again. Here they pass: a plugin that is starting again answers 404 for all it has, and a
 * server with its plugins off 501 (docs/PLUGINS.md). A picture looked at just then would be
 * missing on this phone for good.
 */
@OptIn(ExperimentalCoilApi::class)
internal object PicturesOnly : CacheStrategy by CacheStrategy.DEFAULT {
    override suspend fun write(
        cacheResponse: NetworkResponse?,
        networkRequest: NetworkRequest,
        networkResponse: NetworkResponse,
        options: Options,
    ): CacheStrategy.WriteResult =
        // 304: the picture kept is still the right one.
        if (networkResponse.code in 200..299 || networkResponse.code == 304) CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse, options)
        else CacheStrategy.WriteResult.DISABLED
}
