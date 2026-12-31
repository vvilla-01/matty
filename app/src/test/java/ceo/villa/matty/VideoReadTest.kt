package ceo.villa.matty

import ceo.villa.matty.data.net.HttpRangeSource
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What is read of a video for its still or its shape: a block at a time, asked for as a range, and
 * of each answer no more than the block that was asked for.
 */
class VideoReadTest {
    private val block = 256 * 1024
    private val ranges = mutableListOf<String?>()
    /** How much of the latest answer was read. */
    private var read = 0L

    /** The byte of the video at [place]. */
    private fun at(place: Long) = (place % 251).toByte()

    /** The video from [from] on, [size] bytes of it, made as they are read; its length is said in [says]. */
    private fun part(from: Long, size: Long, says: Long = -1) = object : ResponseBody() {
        private val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = minOf(byteCount, size - read)
                if (n <= 0) return -1
                sink.write(ByteArray(n.toInt()) { at(from + read + it) })
                read += n
                return n
            }
            override fun timeout() = Timeout.NONE
            override fun close() {}
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength() = says
        override fun source(): BufferedSource = source
    }

    private fun video(answer: (from: Long, builder: Response.Builder) -> Response.Builder): HttpRangeSource {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val range = chain.request().header("Range").also { ranges += it }!!
            read = 0
            val from = range.removePrefix("bytes=").substringBefore('-').toLong()
            answer(from, Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("-")).build()
        }.build()
        return HttpRangeSource(http, "https://chat.example.test/api/v4/files/v1")
    }

    private fun HttpRangeSource.bytes(place: Long, size: Int): ByteArray {
        val into = ByteArray(size)
        return into.copyOf(readAt(place, into, 0, size).coerceAtLeast(0))
    }

    private fun expected(place: Long, size: Int) = ByteArray(size) { at(place + it) }

    @Test
    fun ofALongerAnswerOnlyTheBlockIsRead() {
        val whole = 16L * 1024 * 1024
        // A server that goes on from the place asked for to the end of the file.
        val video = video { from, r -> r.code(206).header("Content-Range", "bytes $from-${whole - 1}/$whole").body(part(from, whole - from)) }
        assertArrayEquals(expected(0, 1000), video.bytes(0, 1000))
        assertTrue("$read bytes read", read in block..block + 8192)
        assertEquals(whole, video.getSize())
        // The next block stands where it should.
        assertArrayEquals(expected(block + 5L, 1000), video.bytes(block + 5L, 1000))
        assertTrue("$read bytes read", read in block..block + 8192)
        assertEquals(listOf<String?>("bytes=0-${block - 1}", "bytes=$block-${2 * block - 1}"), ranges)
    }

    @Test
    fun theLastBlockIsAsLongAsWhatIsLeft() {
        val whole = block + 1000L
        val video = video { from, r -> r.code(206).header("Content-Range", "bytes $from-${whole - 1}/$whole").body(part(from, minOf(block.toLong(), whole - from))) }
        assertEquals(whole, video.getSize())
        assertArrayEquals(expected(block + 900L, 100), video.bytes(block + 900L, 500))
        assertEquals("nothing after the end", -1, video.readAt(whole, ByteArray(10), 0, 10))
    }

    @Test
    fun withoutRangesTheStartIsStillRead() {
        val whole = 16L * 1024 * 1024
        val video = video { _, r -> r.code(200).body(part(0, whole, says = whole)) }
        assertArrayEquals(expected(100, 1000), video.bytes(100, 1000))
        assertTrue("$read bytes read", read in block..block + 8192)
        assertEquals(whole, video.getSize())
        assertEquals("anything further would take the whole file", -1, video.readAt(block + 1L, ByteArray(10), 0, 10))
    }
}
