package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.SocketState
import ceo.villa.matty.data.repo.ChatCache
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.util.Collections

/** What a route answers: a code and its body. */
data class Reply(val code: Int, val body: String)

fun ok(body: JsonElement) = Reply(200, body.toString())
fun ok(body: String) = Reply(200, body)

/** Mattermost's own shape of a refusal. */
fun refused(code: Int, message: String) = Reply(code, """{"id":"api.refused","message":"$message","status_code":$code}""")

/** One request as the server got it. */
data class Asked(val method: String, val path: String, val query: String, val body: String) {
    val json: JsonElement get() = Json.parseToJsonElement(body)
    override fun toString() = "$method $path" + if (query.isEmpty()) "" else "?$query"
}

/**
 * A Mattermost that answers from memory, for a repository without a phone or a network. [answer]
 * gives the reply to a request (its path from /api/v4 on), null for one it has no word on, which
 * is told as an empty list or object. [everyDm]: the reader's "Notify for every DM". [lastTeamId] and
 * [lastChannelId]: what the phone saved as open last there.
 */
class FakeMattermost(val myId: String = "u-me", cache: ChatCache? = null, everyDm: Boolean = true, startWait: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }, lastTeamId: String = "", lastChannelId: String = "", private val answer: FakeMattermost.(Asked) -> Reply?) {
    val asked: MutableList<Asked> = Collections.synchronizedList(ArrayList())
    /** While set, nothing reaches the server. */
    @Volatile var offline = false
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        if (offline) throw java.net.UnknownHostException("offline")
        val req = chain.request()
        val body = req.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()
        val a = Asked(req.method, req.url.encodedPath.removePrefix("/api/v4"), req.url.encodedQuery.orEmpty(), body)
        asked += a
        val r = answer(a) ?: ok(if (a.path.endsWith("/ids") || a.path.endsWith("/usernames") || a.path.endsWith("/unread") || a.path == "/users/me/teams") "[]" else "{}")
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(r.code).message("-").body(r.body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private val settings = AppSettings(object : ContextWrapper(null) {
        private val prefs = NoPrefs(mapOf("notify_dms" to everyDm))
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    })

    val client = MattermostClient("https://chat.example.test", "token", http)
    val repo = ChatRepository(SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = myId, username = "me", sealedToken = "", lastTeamId = lastTeamId, lastChannelId = lastChannelId),
        client, MattermostSocket(client, http, scope), settings, scope, chatCache = cache, startWait = startWait, startClock = { 0 })

    /** The requests that change something, in order. */
    fun writes() = asked.toList().filter { it.method == "PUT" || it.method == "DELETE" || (it.method == "POST" && !it.path.endsWith("/ids") && !it.path.endsWith("/names") && !it.path.endsWith("/usernames") && !it.path.endsWith("/search")) }

    /** The live connection is there, or no longer ([there]), as the repository sees it. */
    @Suppress("UNCHECKED_CAST")
    fun connected(there: Boolean = true) {
        (MattermostSocket::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(repo.socket) as MutableStateFlow<SocketState>).value =
            if (there) SocketState.Connected else SocketState.Disconnected
    }

    fun close() = scope.cancel()
}

/** Settings that say what they say by default, but for the switches in [set]. */
private class NoPrefs(private val set: Map<String, Boolean>) : SharedPreferences {
    override fun getAll(): Map<String, *> = emptyMap<String, Any?>()
    override fun getString(key: String?, defValue: String?) = defValue
    override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
    override fun getInt(key: String?, defValue: Int) = defValue
    override fun getLong(key: String?, defValue: Long) = defValue
    override fun getFloat(key: String?, defValue: Float) = defValue
    override fun getBoolean(key: String?, defValue: Boolean) = set[key] ?: defValue
    override fun contains(key: String?) = false
    override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
}

/**
 * The sidebar categories of one person, kept as Mattermost keeps them: a category sent back takes
 * the place of the one there, whole; a change without its owner or team is refused; the order
 * needs every id; and the direct messages nobody moved are in no list.
 */
class FakeCategories(private val userId: String, private val teamId: String) {
    val docs = LinkedHashMap<String, JsonObject>()
    var order = mutableListOf<String>()
    private var made = 0

    fun add(id: String, type: String, name: String, channels: List<String> = emptyList(), more: Map<String, JsonElement> = emptyMap()) {
        docs[id] = JsonObject(buildJsonObject {
            put("id", id); put("user_id", userId); put("team_id", teamId); put("sort_order", order.size * 10); put("sorting", "")
            put("type", type); put("display_name", name); put("muted", false); put("collapsed", false)
            put("channel_ids", buildJsonArray { channels.forEach { add(JsonPrimitive(it)) } })
        } + more)
        order += id
    }

    fun channels(id: String): List<String> = docs.getValue(id)["channel_ids"]!!.jsonArray.map { it.jsonPrimitive.content }
    fun field(id: String, key: String): String? = (docs[id]?.get(key) as? JsonPrimitive)?.contentOrNull

    private val path = "/users/$userId/teams/$teamId/channels/categories"

    fun answer(a: Asked): Reply? = when {
        !a.path.startsWith(path) -> null
        a.method == "GET" -> ok(buildJsonObject {
            put("categories", JsonArray(order.map { docs.getValue(it) }))
            put("order", buildJsonArray { order.forEach { add(JsonPrimitive(it)) } })
        })
        a.method == "POST" -> {
            val o = a.json.jsonObject
            if (!mine(o)) refused(400, "Invalid category")
            else {
                val id = "made-${++made}"
                add(id, "custom", o["display_name"]!!.jsonPrimitive.content)
                order.remove(id)
                order.add(if (order.firstOrNull()?.let { field(it, "type") } == "favorites") 1 else 0, id)
                ok(docs.getValue(id))
            }
        }
        a.method == "PUT" && a.path == "$path/order" -> {
            val ids = a.json.jsonArray.map { it.jsonPrimitive.content }
            if (ids.size != order.size || ids.toSet() != order.toSet()) refused(400, "Invalid order") else { order = ids.toMutableList(); ok("[]") }
        }
        a.method == "PUT" && a.path == path -> {
            val sent = a.json.jsonArray.map { it.jsonObject }
            if (sent.any { !mine(it) || it["id"]!!.jsonPrimitive.content !in docs }) refused(400, "Invalid category")
            else {
                for (o in sent) docs[o["id"]!!.jsonPrimitive.content] = JsonObject(o.filterValues { it !is JsonNull })
                ok(JsonArray(sent))
            }
        }
        a.method == "DELETE" -> {
            val id = a.path.removePrefix("$path/")
            if (field(id, "type") != "custom") refused(400, "Only custom categories")
            else {
                val freed = channels(id)
                docs.remove(id); order.remove(id)
                val home = order.first { field(it, "type") == "channels" }
                docs[home] = JsonObject(docs.getValue(home) + ("channel_ids" to buildJsonArray { (channels(home) + freed).forEach { add(JsonPrimitive(it)) } }))
                ok("""{"status":"OK"}""")
            }
        }
        else -> null
    }

    private fun mine(o: JsonObject) = (o["user_id"] as? JsonPrimitive)?.contentOrNull == userId && (o["team_id"] as? JsonPrimitive)?.contentOrNull == teamId
}
