package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import kotlinx.coroutines.CoroutineExceptionHandler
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
import org.junit.Test
import java.util.Collections

/** Search from direct messages (no current team) looks in every team; inside a team, in that team. */
class SearchEverywhereTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
    private val searched: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** What the server answers the search across teams with. */
    @Volatile private var everywhereCode = 200

    private val hit = """{"order":["p1"],"posts":{"p1":{"id":"p1","channel_id":"c-crew","user_id":"u-alice","message":"marmalade"}}}"""

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val search = path.endsWith("/posts/search")
        if (search) searched += "${req.method} ${path.removePrefix("/api/v4")}"
        val code = if (path == "/api/v4/posts/search") everywhereCode else 200
        val body = when {
            code != 200 -> """{"id":"api.context.404.app_error","message":"Sorry, we could not find the page.","status_code":$code}"""
            search -> hit
            path.endsWith("/plugins/webapp") || path.endsWith("/teams/unread") -> "[]"
            else -> "{}"
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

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

    private fun repo(): ChatRepository {
        val client = MattermostClient("https://chat.example.test", "token", http)
        val settings = AppSettings(object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs
        })
        val server = SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = "me", username = "me", sealedToken = "")
        return ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope).apply {
            // Sorted by name, as the app holds them: Game Night comes first.
            teams.value = listOf(Team(id = "t-game", name = "game-night", displayName = "Game Night"), Team(id = "t-crew", name = "crew", displayName = "VillaNET Crew"))
        }
    }

    @After fun stop() = scope.cancel()

    @Test fun fromDirectMessagesEveryTeamIsSearched() = runBlocking {
        val repo = repo()
        repo.currentTeamId.value = null
        val found = repo.search("marmalade")
        assertEquals(listOf("POST /posts/search"), searched.toList())
        assertEquals(listOf("p1"), found.map { it.id })
    }

    @Test fun insideATeamThatTeamIsSearched() = runBlocking {
        val repo = repo()
        repo.currentTeamId.value = "t-crew"
        repo.search("marmalade")
        assertEquals(listOf("POST /teams/t-crew/posts/search"), searched.toList())
    }

    @Test fun aServerWithoutTheSearchAcrossTeamsIsSearchedInTheFirstTeam() = runBlocking {
        for (code in listOf(404, 405)) {
            searched.clear()
            everywhereCode = code
            val repo = repo()
            repo.currentTeamId.value = null
            val found = repo.search("marmalade")
            assertEquals(listOf("POST /posts/search", "POST /teams/t-game/posts/search"), searched.toList())
            assertEquals(listOf("p1"), found.map { it.id })
        }
    }

    @Test fun anotherRefusalIsNotHiddenByTheFirstTeam() = runBlocking {
        everywhereCode = 500
        val repo = repo()
        repo.currentTeamId.value = null
        val failed = runCatching { repo.search("marmalade") }
        assertEquals(true, failed.isFailure)
        assertEquals(listOf("POST /posts/search"), searched.toList())
    }
}
