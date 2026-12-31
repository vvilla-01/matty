package ceo.villa.matty

import ceo.villa.matty.data.api.ApiException
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.giphy.OkHttpGiphyFetcher
import ceo.villa.matty.data.net.ANSWER_MOST_BYTES
import ceo.villa.matty.data.net.REFUSAL_MOST_BYTES
import ceo.villa.matty.data.net.text
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * What is read into memory whole has a limit, far above what a large server has to say: a longer
 * answer is a request that failed, and a longer refusal is still that refusal.
 */
class AnswersTest {
    /** How much of the latest answer was read. */
    private var read = 0L

    /** An empty list, [size] bytes long with the blanks in it, made as it is read. */
    private inner class LongList(private val size: Long) : ResponseBody() {
        private val source = object : Source {
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = minOf(byteCount, size - read)
                if (n <= 0) return -1
                sink.write(ByteArray(n.toInt()) { i -> (when (read + i) { 0L -> '['; size - 1 -> ']'; else -> ' ' }).code.toByte() })
                read += n
                return n
            }
            override fun timeout() = Timeout.NONE
            override fun close() {}
        }.buffer()
        override fun contentType(): MediaType? = null
        override fun contentLength() = -1L
        override fun source(): BufferedSource = source
    }

    @Volatile private var code = 200
    @Volatile private var size = 0L

    private fun answer(request: Request, body: ResponseBody) =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("-").body(body).build()

    private val http = OkHttpClient.Builder().addInterceptor { chain -> read = 0; answer(chain.request(), LongList(size)) }.build()
    private val client = MattermostClient("https://chat.example.test", "token", http)
    private val plugin = VillaNetApi(client)

    private fun <T> failure(block: suspend () -> T): Throwable? = runCatching { runBlocking { block() } }.exceptionOrNull()

    private fun plainFailure(what: String, block: suspend () -> Any?) {
        val e = failure(block)
        assertTrue("$what: $e", e is IOException && e !is ApiException && e !is VillaNetException)
    }

    @Test
    fun aTextIsReadUpToItsLimitAndFailsBeyondIt() {
        val request = Request.Builder().url("https://chat.example.test/").build()
        fun text(words: String, most: Long) = answer(request, words.toResponseBody()).use { it.text(most) }
        assertEquals("", text("", 5))
        assertEquals("12345", text("12345", 5))
        assertEquals("counted in bytes", "ééé", text("ééé", 6))
        plainFailure("one more") { text("123456", 5) }
        plainFailure("one more byte") { text("ééé", 5) }
    }

    @Test
    fun theServersAnswersHaveALimit() {
        size = ANSWER_MOST_BYTES
        assertEquals(emptyList<Any>(), runBlocking { client.myTeams() })
        size = ANSWER_MOST_BYTES + 1
        plainFailure("Mattermost's") { client.myTeams() }
        size = 2 * ANSWER_MOST_BYTES
        plainFailure("Mattermost's, however long") { client.myTeams() }
        assertTrue("$read bytes read", read <= ANSWER_MOST_BYTES + 8192)
        val request = plugin.req("/boards").get().build()
        plainFailure("the plugin's") { plugin.run(request, JsonArray.serializer()) }
        assertTrue("$read bytes read", read <= ANSWER_MOST_BYTES + 8192)
    }

    @Test
    fun giphysAnswersHaveALimit() {
        val fetcher = OkHttpGiphyFetcher(http)
        size = OkHttpGiphyFetcher.PAGE_MOST_BYTES
        assertEquals(size, runBlocking { fetcher.get("https://api.giphy.com/v1/gifs/trending") }.body.length.toLong())
        size++
        plainFailure("a longer page") { fetcher.get("https://api.giphy.com/v1/gifs/trending") }
        // Its limit for the key is that, whatever comes with it.
        code = 429
        assertEquals(429, runBlocking { fetcher.get("https://api.giphy.com/v1/gifs/trending") }.code)
    }

    @Test
    fun aRefusalStaysOneHoweverLongItIs() {
        code = 404
        size = 4 * REFUSAL_MOST_BYTES
        assertEquals(404, (failure { client.myTeams() } as? ApiException)?.status)
        assertTrue("$read bytes read", read <= REFUSAL_MOST_BYTES + 8192)
        assertEquals(404, (failure { plugin.run(plugin.req("/boards").get().build(), JsonArray.serializer()) } as? VillaNetException)?.status)
        assertTrue("$read bytes read", read <= REFUSAL_MOST_BYTES + 8192)
    }

    @Test
    fun nothingElseReadsAnAnswerWhole() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val whole = Regex("""body(\(\))?(\?|!!)?\.(string|bytes|byteString|charStream)\(""")
        val found = main.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .flatMap { f -> f.readLines().filter(whole::containsMatchIn).map { "${f.name}: ${it.trim()}" } }.toList()
        assertEquals(listOf("Answers.kt: return body.string()"), found)
    }
}
