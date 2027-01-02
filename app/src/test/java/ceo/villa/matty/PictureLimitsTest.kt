package ceo.villa.matty

import android.content.ContextWrapper
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.net.PictureLimits
import ceo.villa.matty.data.net.PicturesOnly
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.fetch.SourceFetchResult
import coil3.network.CacheStrategy
import coil3.network.ConnectivityChecker
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.NetworkFetcher
import coil3.network.okhttp.asNetworkClient
import coil3.request.CachePolicy
import coil3.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

/**
 * Every picture that is begun also ends: by its size, by its time, or once nobody waits for it any more.
 * Nothing of one that broke off is kept. Loaded as the app does, from a site of the test's own.
 */
@OptIn(ExperimentalCoilApi::class)
class PictureLimitsTest {
    @get:Rule val folder = TemporaryFolder()
    private val site = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    /** The site heard that nobody listens any more. */
    private val hungUp = CountDownLatch(1)
    /** How often the site was asked. */
    private val asks = AtomicInteger()
    /** The site may send the rest of a picture that it holds back. */
    private val rest = CountDownLatch(1)
    private val dedupe = DeDupeConcurrentRequestStrategy()

    /** What the site has: a header beside the usual ones, and what writes the picture. */
    private val pictures: Map<String, Pair<String, (OutputStream) -> Unit>> = mapOf(
        "/fits" to Pair("") { it.write(ByteArray(SIZE)) },
        "/fits-zipped" to Pair("Content-Encoding: gzip\r\n") { it.write(zipped(SIZE)) },
        "/says-so" to Pair("Content-Length: ${SIZE + 1}\r\n") { it.write(ByteArray(SIZE + 1)) },
        "/more" to Pair("") { it.write(ByteArray(SIZE + 1)) },
        "/more-zipped" to Pair("Content-Encoding: gzip\r\nContent-Length: ${zipped(SIZE + 1).size}\r\n") { it.write(zipped(SIZE + 1)) },
        // More of it than is ever sent.
        "/much-more" to Pair("") { out -> out.write(ByteArray(2 * SIZE)); rest.await(60, TimeUnit.SECONDS) },
        // Half a minute of it.
        "/slow" to Pair("") { out -> repeat(3_000) { out.write(0); out.flush(); Thread.sleep(10) } },
        "/in-halves" to Pair("Content-Length: $SIZE\r\nCache-Control: max-age=60\r\n") { out ->
            out.write(ByteArray(SIZE / 2))
            rest.await(60, TimeUnit.SECONDS)
            out.write(ByteArray(SIZE / 2))
        },
    )

    @Before fun open() {
        thread(isDaemon = true) {
            while (true) {
                val s = runCatching { site.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { s.use(::answer) }
            }
        }
    }

    @After fun close() {
        rest.countDown()
        site.close()
    }

    private fun answer(s: Socket) {
        val lines = s.getInputStream().bufferedReader()
        val asked = lines.readLine().split(' ')[1]
        while (!lines.readLine().isNullOrEmpty()) { }
        val (header, body) = pictures.getValue(asked)
        asks.incrementAndGet()
        try {
            s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nConnection: close\r\n$header\r\n".toByteArray())
            body(s.getOutputStream())
        } catch (_: IOException) {
            hungUp.countDown()
        }
    }

    private fun limits(bytes: Long = SIZE.toLong(), seconds: Long = 600) = PictureLimits.Limit(bytes, seconds).let { PictureLimits(it, it) { null } }
    private fun cache() = DiskCache.Builder().directory(folder.newFolder().toOkioPath()).maxSizeBytes(100L * SIZE).build()
    private fun filesIn(folder: File) = folder.walk().filter { it.isFile && !it.name.startsWith("journal") }.map { it.name }.toList()

    /** Loads the picture at [path] into [kept]: its size in the file that it is shown from. */
    private suspend fun load(path: String, limits: PictureLimits, kept: DiskCache, http: Cache? = null): Long? = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder().cache(http).addInterceptor(limits)
            // Coil is told that there is no network (or it would ask Android which thread this is), and asks for what is kept only.
            .addInterceptor { it.proceed(it.request().newBuilder().removeHeader("Cache-Control").build()) }.build()
        NetworkFetcher(
            "http://127.0.0.1:${site.localPort}$path", Options(ContextWrapper(null), diskCacheKey = path, networkCachePolicy = CachePolicy.DISABLED),
            lazyOf(limits.within(client).asNetworkClient()), lazyOf(kept), lazyOf<CacheStrategy>(PicturesOnly),
            lazyOf(ConnectivityChecker.ONLINE), lazyOf(dedupe),
        ).fetch().let { shown -> (shown as SourceFetchResult).source.use { it.fileOrNull()?.toFile()?.length() } }
    }

    /** Some of the picture is in [kept]: its fetch waits for the rest. */
    private suspend fun begun(kept: DiskCache) {
        while (filesIn(kept.directory.toFile()).none { it.endsWith(".1.tmp") || it.endsWith(".1") }) delay(5)
    }

    @Test fun `a picture as large as the limit is loaded and kept`() = runBlocking {
        for (path in listOf("/fits", "/fits-zipped")) assertEquals(path, SIZE.toLong(), load(path, limits(), cache()))
    }

    @Test fun `a larger one fails, whatever its answer says of its length, and nothing of it is kept`() = runBlocking {
        for (path in listOf("/says-so", "/more", "/more-zipped", "/much-more")) {
            val kept = cache()
            val http = folder.newFolder()
            val failed = runCatching { load(path, limits(), kept, Cache(http, 100L * SIZE)) }.exceptionOrNull()
            assertTrue("$path: $failed", failed is PictureLimits.TooLarge)
            assertNull(path, kept.openSnapshot(path))
            assertEquals(path, emptyList<String>(), filesIn(kept.directory.toFile()))
            if (path == "/much-more") assertEquals(emptyList<String>(), filesIn(http))
        }
    }

    @Test fun `one that takes longer than its time fails, also while it still comes`() = runBlocking {
        val kept = cache()
        val failed = withTimeout(60_000) { runCatching { load("/slow", limits(seconds = 1), kept) }.exceptionOrNull() }
        assertTrue("$failed", failed is IOException)
        assertEquals(emptyList<String>(), filesIn(kept.directory.toFile()))
        assertTrue(hungUp.await(60, TimeUnit.SECONDS))
    }

    @Test fun `one nobody waits for any more ends there`() = runBlocking {
        val kept = cache()
        val shown = async { load("/slow", limits(), kept) }
        withTimeout(60_000) {
            begun(kept)
            shown.cancelAndJoin()
        }
        assertEquals(emptyList<String>(), filesIn(kept.directory.toFile()))
        assertTrue(hungUp.await(60, TimeUnit.SECONDS))
    }

    @Test fun `one that was called off half-way is whole the next time`() = runBlocking {
        val kept = cache()
        val http = Cache(folder.newFolder(), 100L * SIZE)
        val shown = async { load("/in-halves", limits(), kept, http) }
        withTimeout(60_000) {
            begun(kept)
            shown.cancel()
            rest.countDown()
            shown.join()
            assertEquals(SIZE.toLong(), load("/in-halves", limits(), kept, http))
        }
    }

    @Test fun `one that several places show at once is loaded once, for all of them`() = runBlocking {
        val kept = cache()
        withTimeout(60_000) {
            val shown = List(3) { async { load("/in-halves", limits(), kept) } }
            begun(kept)
            rest.countDown()
            for (one in shown) assertEquals(SIZE.toLong(), one.await())
        }
        assertEquals(1, asks.get())
    }

    @Test fun `one that several places show ends once none of them waits for it any more`() = runBlocking {
        val kept = cache()
        withTimeout(60_000) {
            val shown = List(3) { async { load("/in-halves", limits(), kept) } }
            for (one in shown) {
                // Another of them loads it when the one that did is called off.
                begun(kept)
                one.cancelAndJoin()
            }
        }
        assertEquals(emptyList<String>(), filesIn(kept.directory.toFile()))
    }

    @Test fun `the server's own files may be larger and take longer than any other picture`() {
        val chat = MattermostClient("https://chat.example.test/mm", "token", OkHttpClient())
        val limits = PictureLimits { chat }
        /** What a picture at [url] of [bytes] comes to. */
        fun loads(url: String, bytes: Long) = runCatching {
            OkHttpClient.Builder().addInterceptor(limits).addInterceptor {
                Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1).code(200).message("-").body(Buffer().asResponseBody(null, bytes)).build()
            }.build().newCall(Request.Builder().url(url).build()).execute().close()
        }.isSuccess
        fun seconds(url: String) = TimeUnit.NANOSECONDS.toSeconds(limits.within(OkHttpClient()).newCall(Request.Builder().url(url).build()).timeout().timeoutNanos())
        val mb = 1024L * 1024
        for (own in listOf("api/v4/files/f1", "api/v4/files/f1/preview", "files/f1/public?h=x", "api/v4/users/u1/image")) {
            // As large as Mattermost lets a file be unless its admin says otherwise.
            assertTrue(own, loads("https://chat.example.test/mm/$own", 100 * mb))
            assertTrue(own, !loads("https://chat.example.test/mm/$own", 128 * mb + 1))
            assertEquals(own, 600, seconds("https://chat.example.test/mm/$own"))
        }
        for (other in listOf(
            "https://i.example.com/api/v4/files/f1", "https://chat.example.test/mm/api/v4/image?url=https%3A%2F%2Fi.example.com%2Fa.gif",
            "https://chat.example.test/mm/plugins/ceo.villa.matty/api/v1/picture?url=x", "https://chat.example.test/mm/plugins/ceo.villa.matty/api/v1/gifs/picture?url=x",
        )) {
            // The server's copies are 20 MB at most.
            assertTrue(other, loads(other, 24 * mb))
            assertTrue(other, !loads(other, 24 * mb + 1))
            assertEquals(other, 180, seconds(other))
        }
    }

    @Test fun `the app's one loader holds every picture to them, on threads of its own`() {
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText().substringAfter("val imageLoader: ImageLoader by lazy {").substringBefore("\n    }\n")
        assertTrue("it counts what the others give", app.indexOf("interceptors().add(0, limits)") > app.indexOf("interceptors().add(0, pictureWays.notes)"))
        assertTrue("val pictures = limits.within(" in app)
        assertTrue("concurrentRequestStrategy = { coil3.network.DeDupeConcurrentRequestStrategy() }" in app)
        assertTrue("more at once from one server than OkHttp lets through by itself", "mediaHttp.newBuilder().dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = PICTURES_AT_ONCE })" in app)
        assertEquals(8, AppContainer.PICTURES_AT_ONCE)
        assertFalse("kept once, by the image loader", ".cache(" in app)
        val whole = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue("File(app.cacheDir, \"http_images\").deleteRecursively()" in whole)
        for (place in listOf("private fun wipeDiskCaches() {", "fun migrate() {")) assertTrue(place, "dropSecondPictureCache()" in whole.substringAfter(place).substringBefore("\n    }\n"))
        assertTrue(".fetcherCoroutineContext(Dispatchers.IO.limitedParallelism(16))" in app)
        assertTrue(".decoderCoroutineContext(Dispatchers.IO.limitedParallelism(4))" in app)
    }

    private companion object {
        const val SIZE = 100_000

        private fun zipped(size: Int) = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(ByteArray(size)) } }.toByteArray()
    }
}
