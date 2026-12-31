package ceo.villa.matty.data.net

import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.request.Options
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Response
import okio.FileSystem
import okio.Path

/**
 * What Coil keeps on disk: pictures, and never the answer that there is none.
 *
 * Coil would also keep a 404, a 410, a 501 and a few more, and answer from them ever after without
 * asking again. Here they pass: a plugin that is starting again answers 404 for all it has, and a
 * server with its plugins off 501 (docs/PLUGINS.md). A picture looked at just then would be
 * missing on this phone for good.
 *
 * A picture is written there only while it is waited for ([WhileWaitedFor]).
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
        if (networkResponse.code in 200..299 || networkResponse.code == 304) CacheStrategy.DEFAULT.write(cacheResponse, networkRequest, networkResponse.copy(body = networkResponse.body?.let { WhileWaitedFor(it, networkResponse.delegate as? Response) }), options)
        else CacheStrategy.WriteResult.DISABLED

    /**
     * [body], written to the disk until nobody waits for the picture any more (the message scrolled away):
     * the load ends there, and its thread is free for a picture on screen.
     */
    private class WhileWaitedFor(private val body: NetworkResponseBody, private val answer: Response?) : NetworkResponseBody by body {
        // The writing blocks its thread. The request is called off then, and the thread never interrupted:
        // OkHttp writes a cache of its own there, which drops the part it has when the reading fails.
        override suspend fun writeTo(fileSystem: FileSystem, path: Path) = suspendCancellableCoroutine { waiting ->
            waiting.invokeOnCancellation { answer?.let(PictureLimits::stop) }
            waiting.resumeWith(runCatching { runBlocking { body.writeTo(fileSystem, path) } })
        }
    }
}
