package ceo.villa.matty.data.net

import ceo.villa.matty.data.api.MattermostClient
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * How large a picture the app shows may be and how long its loading may take, so that every one that is
 * begun also ends. The signed-in server's own pictures ([MattermostClient.isOwnPicture]) may be as large as
 * the files people send there, and take as long as such a file needs on a slow connection. Those of other
 * sites are held to less, also where the server passes one on.
 *
 * For the image loader's client, before everything else in it: what it counts is the picture as it is
 * written to the disk, unzipped, whatever length the answer says it has and whoever gave it. A picture that
 * goes over its limit has failed like one that broke off, and no cache keeps the part that was there.
 */
internal class PictureLimits(
    private val own: Limit = Limit(128L * 1024 * 1024, 600),
    private val others: Limit = Limit(24L * 1024 * 1024, 180),
    private val server: () -> MattermostClient?,
) : Interceptor {
    /** At most [bytes], within [seconds] from the start of the request to the last of them. */
    class Limit(val bytes: Long, val seconds: Long)

    private fun of(url: HttpUrl): Limit = if (server()?.isOwnPicture(url.toString()) == true) own else others

    /** [calls], each with the time its picture may take. */
    fun within(calls: Call.Factory) = Call.Factory { request ->
        calls.newCall(request).apply { timeout().timeout(of(request.url).seconds, TimeUnit.SECONDS) }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val most = of(chain.request().url).bytes
        val answer = chain.proceed(chain.request())
        if (answer.body.contentLength() > most) {
            answer.close()
            throw TooLarge(most)
        }
        return answer.newBuilder().body(Counted(answer.body, most, chain.call())).build()
    }

    private class Counted(private val body: ResponseBody, private val most: Long, val call: Call) : ResponseBody() {
        private val counted = object : ForwardingSource(body.source()) {
            private var read = 0L
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount).also {
                if (it > 0) read += it
                if (read > most) throw TooLarge(most)
            }
        }.buffer()

        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()
        override fun source() = counted
    }

    class TooLarge(most: Long) : IOException("A picture of more than $most bytes isn't loaded")

    companion object {
        /** Ends the loading of the picture in [answer], from any thread: reading on fails, and no cache keeps the part that was there. */
        fun stop(answer: Response) { (answer.body as? Counted)?.call?.cancel() }
    }
}
