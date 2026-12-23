package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.clipsAdmin
import ceo.villa.matty.plugins.villanet.pendingWords
import ceo.villa.matty.plugins.villanet.refusalOf
import ceo.villa.matty.plugins.villanet.saidOr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The server is there, but the plugin isn't running on it: the pages say that, and not only that something couldn't be read. */
class PluginAwayTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var answer = 200 to "{}"
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val (code, body) = answer
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody("text/plain".toMediaType())).build()
    }.build()
    private val client = MattermostClient("https://chat.example.test", "token", http)
    private val api = VillaNetApi(client, name = { "Acme TV" })

    private object NoPrefs : SharedPreferences {
        override fun getAll(): Map<String, *> = emptyMap<String, Any>()
        override fun getString(key: String?, defValue: String?) = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = false
        override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private val repo = ChatRepository(
        SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = "me", username = "me", sealedToken = ""),
        client, MattermostSocket(client, http, scope),
        AppSettings(object : ContextWrapper(null) { override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs }), scope,
    )

    @After fun stop() = scope.cancel()

    private fun refused(status: Int, body: String): VillaNetException = runBlocking {
        answer = status to body
        try { api.clipsAdmin(); error("it was answered") } catch (e: VillaNetException) { e }
    }

    @Test fun mattermostsAnswersForAPluginThatIsNotRunningSaySo() {
        val away = "The Acme TV plugin isn't running on this server right now."
        // Off or starting again, broken down over the request, every plugin off, and a proxy that has nothing behind it.
        for ((status, body) in listOf(404 to "404 page not found\n", 500 to "500 internal server error\n", 501 to """{"id":"app.plugin.disabled.app_error","message":"Enable plugins","status_code":501}""", 503 to "")) {
            val e = refused(status, body)
            assertTrue("$status", e.notRunning)
            assertEquals("Couldn't read the clips. $away", refusalOf(repo, "Couldn't read the clips", e))
            assertEquals("Couldn't read the clips. $away", repo.saidOr("Couldn't read the clips", e))
            assertEquals("Couldn't vote. $away", repo.failureText("Couldn't vote", e))
            // The panel, whose streams couldn't be read: the plugin, not the connection.
            assertEquals("Can't reach Acme TV" to away, pendingWords("Acme TV", null, notRunning = e.message == VillaNetApi.notRunning("Acme TV")))
        }
    }

    @Test fun thePluginsOwnRefusalsAreItsOwn() {
        // A route an older plugin doesn't have, and a store it couldn't read just now.
        val older = refused(404, """{"error":"Unknown endpoint.","code":"not_found"}""")
        assertFalse(older.notRunning)
        assertEquals("Unknown endpoint.", refusalOf(repo, "Couldn't read the clips", older))
        val busy = refused(503, """{"error":"Clips could not be read just now.","code":"store"}""")
        assertFalse(busy.notRunning)
        assertEquals("Clips could not be read just now.", refusalOf(repo, "Couldn't read the clips", busy))
        assertEquals("Couldn't vote: Clips could not be read just now.", repo.failureText("Couldn't vote", busy))
    }

    @Test fun anotherAnswerThatIsNotThePluginsClaimsNothing() {
        // A proxy that can't reach the server at all knows nothing of its plugins.
        for (status in listOf(403, 502, 504)) {
            val e = refused(status, "<html>nginx</html>")
            assertFalse("$status", e.notRunning)
            assertEquals("Couldn't read the clips", refusalOf(repo, "Couldn't read the clips", e))
        }
    }

    /** Five cards read five answers: the page says it once, over what they still show, and no card repeats it. */
    @Test fun theStatusPageSaysItOnce() {
        val page = File("src/main/java/ceo/villa/matty/plugins/villanet/AdminStatusUi.kt").readText()
        assertTrue("away = e is VillaNetException && e.notRunning" in page)
        assertTrue("state.failed?.takeIf { !state.away }?.let { AdminText(AdminLine(it, Tone.Error)) }" in page)
        assertEquals(1, Regex("VillaNetApi\\.notRunning\\(").findAll(page).count())
    }
}
