package ceo.villa.matty

import android.content.ContextWrapper
import ceo.villa.matty.data.net.PicturesOnly
import coil3.annotation.ExperimentalCoilApi
import coil3.network.CacheStrategy
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.request.Options
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the picture cache keeps. Coil on its own would keep a 404 too, and never ask for that picture again. */
@OptIn(ExperimentalCoilApi::class)
class PicturesOnlyTest {
    private val asked = NetworkRequest("https://chat.example/plugins/ceo.villa.matty/api/v1/banner")
    private fun kept(code: Int, before: NetworkResponse? = null, headers: NetworkHeaders = NetworkHeaders.EMPTY) =
        runBlocking { PicturesOnly.write(before, asked, NetworkResponse(code = code, headers = headers), Options(ContextWrapper(null))) }.response

    @Test
    fun `a picture is kept`() {
        for (code in listOf(200, 203)) assertEquals(code, kept(code)?.code)
    }

    @Test
    fun `an answer without a picture is not kept, so the next look asks again`() {
        for (code in listOf(300, 301, 302, 400, 401, 403, 404, 405, 410, 414, 429, 500, 501, 502, 503)) assertNull(kept(code), "$code was kept")
    }

    @Test
    fun `a picture that has not changed stays, with the headers it came with now`() {
        val before = NetworkResponse(code = 200, headers = NetworkHeaders.Builder().set("Content-Type", "image/png").build())
        val now = kept(304, before, NetworkHeaders.Builder().set("ETag", "b").build())
        assertEquals("image/png", now?.headers?.get("Content-Type"))
        assertEquals("b", now?.headers?.get("ETag"))
        assertNull(now?.body)
    }

    @Test
    fun `the app's picture loader goes by it`() {
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue("OkHttpNetworkFetcherFactory(callFactory = { pictures }, cacheStrategy = { pictureWays.over(ceo.villa.matty.data.net.PicturesOnly) })" in app)
    }

    @Test
    fun `it still answers from the disk without asking`() {
        val before = NetworkResponse(code = 200)
        val read = runBlocking { PicturesOnly.read(before, asked, Options(ContextWrapper(null))) }
        assertEquals(CacheStrategy.ReadResult(before), read)
    }
}
