package ceo.villa.matty.data.api

import android.net.Uri
import ceo.villa.matty.data.net.toWebUrlOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import ceo.villa.matty.data.net.NetErrors
import ceo.villa.matty.data.giphy.ServerGifs
import ceo.villa.matty.data.net.PictureCopies
import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.net.text
import ceo.villa.matty.plugins.villanet.VILLANET_ID
import ceo.villa.matty.service.OneOff
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

val MattermostJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    isLenient = true
    encodeDefaults = true
}

/** A refusal that came with the server's own, human-readable reason. */
interface ServerError {
    val serverMessage: String?
    /** Without such a sentence, what the app makes of the answer itself, as a sentence of its own; null when that is nothing. */
    val appWords: String? get() = null
}

class ApiException(val status: Int, val error: ApiError?, message: String) : IOException(message), ServerError {
    val errorId: String get() = error?.id.orEmpty()
    override val serverMessage: String? get() = error?.message?.trim()?.ifBlank { null }
}

private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

/** How long a plugin upload may wait for Mattermost's answer, in minutes. */
internal const val PLUGIN_UPLOAD_READ_MINUTES = 2L

/** How many threads of a team are asked for at a time: an answer with fewer named them all. */
internal const val THREADS_ASKED = 40

/**
 * The moment by which every request a coroutine makes through [MattermostClient] must be over,
 * on [clock] (by default the one that counts the phone's sleep). Work that Android gives a few
 * seconds in all (a broadcast receiver) carries one: a coroutine timeout cannot stop a request
 * already on the wire, but the call's own timeout can.
 */
class RequestDeadline(
    val endsAt: Long,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : AbstractCoroutineContextElement(RequestDeadline) {
    companion object Key : CoroutineContext.Key<RequestDeadline> {
        /** [ms] from now. */
        fun after(ms: Long) = RequestDeadline(android.os.SystemClock.elapsedRealtime() + ms)
    }

    /** What is left of the time, in ms (0 or less: none). */
    fun leftMs(): Long = endsAt - clock()
}

/**
 * Thin, typed wrapper over the Mattermost REST v4 API. One instance per signed-in server.
 * Every call is main-safe (runs on [Dispatchers.IO]).
 */
class MattermostClient(
    serverUrl: String,
    @Volatile var token: String?,
    val http: OkHttpClient,
) {
    val baseUrl: String = serverUrl.trimEnd('/')
    val apiUrl: String = "$baseUrl/api/v4"

    /** The server's exact origin. The session token is only ever sent here. */
    val origin: HttpUrl = baseUrl.toWebUrlOrNull() ?: throw IllegalArgumentException("Not a valid server address")
    val host: String = origin.host

    /** What this server keeps copies of, of the pictures people post from other sites. */
    val copies = PictureCopies(origin)

    /** Whether this server asks Giphy for the GIF picker, in this phone's place. */
    val gifs = ServerGifs(origin)

    init {
        // Defence in depth: the UI never builds a client for an unencrypted server, and nothing else may either.
        require(TransportPolicy.isAllowed(origin)) { NetErrors.HTTPS_REQUIRED }
    }

    /**
     * API calls never follow redirects: a 307/308 on /users/login would otherwise replay the
     * password to wherever the redirect points.
     */
    val apiHttp: OkHttpClient = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** Called when the server says our token is no longer valid (HTTP 401 on its own API). */
    @Volatile var onUnauthorized: (() -> Unit)? = null

    /** The server's clock minus this device's, in ms, by the Date of its latest answer (to the second). */
    @Volatile var clockOffsetMs: Long = 0L
        private set

    fun isSameOrigin(url: String): Boolean = TransportPolicy.sameOrigin(url, origin)

    // ---- plumbing -------------------------------------------------------------------------

    fun request(pathOrUrl: String): Request.Builder {
        val url = if (pathOrUrl.startsWith("http")) pathOrUrl else apiUrl + pathOrUrl
        return Request.Builder().url(url).apply {
            header("X-Requested-With", "XMLHttpRequest")
            // Only this server, over an allowed connection, ever sees the token.
            if (isSameOrigin(url)) token?.let { header("Authorization", "Bearer $it") }
        }
    }

    /**
     * The call for [req] on [http] (by default [apiHttp]), held to the calling coroutine's
     * [RequestDeadline] when it has one: its timeout is then the smaller of the client's own and
     * the time left, and with no time left it fails without going out. Without one, the client's
     * own timeout alone.
     */
    suspend fun newCall(req: Request, http: OkHttpClient = apiHttp): Call {
        val left = currentCoroutineContext()[RequestDeadline]?.leftMs() ?: return http.newCall(req)
        if (left <= 0) throw IOException("Out of time")
        val call = http.newCall(req)
        val own = http.callTimeoutMillis.toLong()
        if (own == 0L || left < own) call.timeout().timeout(left, TimeUnit.MILLISECONDS)
        return call
    }

    /**
     * Sends [req] on [http] and gives back its answer, or throws Mattermost's refusal
     * ([ApiException]). The caller reads and closes the answer on [Dispatchers.IO]: closing an
     * answer that was not read whole reads the rest of it from the network, which Android refuses
     * on the main thread. [executeUnread] does that for an answer nobody reads.
     */
    suspend fun execute(req: Request, http: OkHttpClient = apiHttp): Response = withContext(Dispatchers.IO) {
        val resp = newCall(req, http).execute()
        // The server's clock against this device's: what "five minutes after posting" means is
        // the server's to say, and a tablet's clock can be minutes out.
        if (TransportPolicy.sameOrigin(req.url, origin)) resp.headers.getDate("Date")?.let { clockOffsetMs = it.time - resp.receivedResponseAtMillis }
        if (!resp.isSuccessful) {
            val body = resp.use { it.text() }
            val err = runCatching { MattermostJson.decodeFromString(ApiError.serializer(), shallowJson(body)) }.getOrNull()
            if (resp.code == 401 && token != null && req.header("Authorization") != null &&
                req.url.encodedPath.startsWith(origin.encodedPath.trimEnd('/') + "/api/v4/") &&
                !req.url.encodedPath.endsWith("/users/login")
            ) onUnauthorized?.invoke()
            throw ApiException(resp.code, err, err?.message?.ifBlank { null } ?: "HTTP ${resp.code}")
        }
        resp
    }

    suspend fun <T> call(req: Request, ser: KSerializer<T>): T = withContext(Dispatchers.IO) {
        execute(req).use { r -> MattermostJson.decodeFromString(ser, shallowJson(r.text())) }
    }

    suspend fun <T> get(path: String, ser: KSerializer<T>): T = call(request(path).get().build(), ser)

    suspend fun <T> post(path: String, body: JsonElement, ser: KSerializer<T>): T =
        call(request(path).post(body.toString().toRequestBody(JSON_TYPE)).build(), ser)

    suspend fun <T> put(path: String, body: JsonElement, ser: KSerializer<T>): T =
        call(request(path).put(body.toString().toRequestBody(JSON_TYPE)).build(), ser)

    /** Sends [req] on [http] and closes its answer unread, on [Dispatchers.IO] (see [execute]). */
    private suspend fun executeUnread(req: Request, http: OkHttpClient = apiHttp) = withContext(Dispatchers.IO) {
        execute(req, http).close()
    }

    suspend fun send(method: String, path: String, body: JsonElement? = null) {
        val rb = body?.toString()?.toRequestBody(JSON_TYPE) ?: if (method == "GET" || method == "DELETE") null else "".toRequestBody(JSON_TYPE)
        executeUnread(request(path).method(method, rb).build())
    }

    suspend fun getRaw(path: String): String = withContext(Dispatchers.IO) {
        execute(request(path).get().build()).use { it.text() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    // ---- system / auth --------------------------------------------------------------------

    suspend fun ping(): JsonObject = get("/system/ping", JsonObject.serializer())

    suspend fun clientConfig(): Map<String, String> {
        val obj = get("/config/client?format=old", JsonObject.serializer())
        return obj.mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: v.toString() }
    }

    suspend fun clientLicense(): Map<String, String> = runCatching {
        get("/license/client?format=old", JsonObject.serializer()).mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: "" }
    }.getOrDefault(emptyMap())

    /** Returns the signed-in user and the session token from the `Token` header. */
    suspend fun login(loginId: String, password: String, mfaToken: String?): Pair<User, String> = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("login_id", loginId); put("password", password)
            if (!mfaToken.isNullOrBlank()) put("token", mfaToken)
            put("device_id", "")
        }
        val resp = execute(request("/users/login").post(body.toString().toRequestBody(JSON_TYPE)).build())
        resp.use { r ->
            val t = r.header("Token") ?: throw IOException("Server returned no session token")
            MattermostJson.decodeFromString(User.serializer(), shallowJson(r.text())) to t
        }
    }

    /**
     * Ends this session on the server. True when Mattermost settled it (200: revoked; 400 and its
     * own 401: not revocable or already gone), false when it couldn't be reached or something in
     * front of it answered — the caller should retry later rather than assume the token is dead.
     */
    suspend fun logout(): Boolean = try {
        send("POST", "/users/logout"); true
    } catch (e: ApiException) {
        // 400 (a token /logout can't revoke) and Mattermost's own 401 (already invalid) are final.
        // Another 401 comes from something in front of the server and, like a 5xx, 429 or redirect,
        // means the server didn't act, so keep the revocation queued and retry.
        e.status == 400 || OneOff.mattermosts401(e)
    } catch (e: IOException) {
        false
    }

    /** Attach the device to the session so the server knows this is a mobile client. */
    suspend fun attachDevice(deviceId: String) = runCatching {
        send("PUT", "/users/sessions/device", buildJsonObject { put("device_id", deviceId) })
    }

    // ---- users ----------------------------------------------------------------------------

    suspend fun me(): User = get("/users/me", User.serializer())
    suspend fun user(id: String): User = get("/users/$id", User.serializer())
    suspend fun userByUsername(username: String): User = get("/users/username/${enc(username)}", User.serializer())

    /** The people with these [ids]; with [since] (ms), only those changed after it. */
    suspend fun usersByIds(ids: Collection<String>, since: Long = 0): List<User> =
        if (ids.isEmpty()) emptyList()
        else post("/users/ids" + (if (since > 0) "?since=$since" else ""), buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } }, ListSerializer(User.serializer()))

    suspend fun usersByUsernames(names: Collection<String>): List<User> =
        if (names.isEmpty()) emptyList()
        else post("/users/usernames", buildJsonArray { names.forEach { add(JsonPrimitive(it)) } }, ListSerializer(User.serializer()))

    /** One page of everybody on the server (200 at most to a page), in the server's own order. */
    suspend fun users(page: Int, perPage: Int = 200): List<User> =
        get("/users?page=$page&per_page=$perPage", ListSerializer(User.serializer()))

    suspend fun statusesByIds(ids: Collection<String>): List<UserStatus> =
        if (ids.isEmpty()) emptyList()
        else post("/users/status/ids", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } }, ListSerializer(UserStatus.serializer()))

    /** One person's status, with when they were last active (0 when they or the server don't share it). */
    suspend fun status(userId: String): UserStatus = get("/users/$userId/status", UserStatus.serializer())

    suspend fun setStatus(userId: String, status: String) {
        send("PUT", "/users/$userId/status", buildJsonObject { put("user_id", userId); put("status", status) })
    }

    suspend fun setCustomStatus(emoji: String, text: String, duration: String, expiresAt: String?) {
        send("PUT", "/users/me/status/custom", buildJsonObject {
            put("emoji", emoji); put("text", text); put("duration", duration)
            if (expiresAt != null) put("expires_at", expiresAt)
        })
    }

    suspend fun clearCustomStatus() = send("DELETE", "/users/me/status/custom")

    suspend fun patchMe(patch: JsonObject): User = put("/users/me/patch", patch, User.serializer())

    suspend fun uploadProfileImage(userId: String, bytes: ByteArray, mime: String) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("image", "avatar.jpg", bytes.toRequestBody(mime.toMediaType()))
            .build()
        executeUnread(request("/users/$userId/image").post(body).build())
    }

    /** Autocomplete users; when [channelId] is given, results are split into in/out of channel. */
    suspend fun autocompleteUsers(term: String, teamId: String?, channelId: String?): List<User> {
        val q = buildString {
            append("/users/autocomplete?name=").append(enc(term)).append("&limit=25")
            if (teamId != null) append("&in_team=").append(teamId)
            if (channelId != null) append("&in_channel=").append(channelId)
        }
        val obj = get(q, JsonObject.serializer())
        val ser = ListSerializer(User.serializer())
        val users = obj["users"]?.let { MattermostJson.decodeFromJsonElement(ser, it) }.orEmpty()
        val out = obj["out_of_channel"]?.let { MattermostJson.decodeFromJsonElement(ser, it) }.orEmpty()
        return users + out
    }

    suspend fun searchUsers(term: String, teamId: String?): List<User> =
        post("/users/search", buildJsonObject {
            put("term", term); put("allow_inactive", false); put("limit", 50)
            if (teamId != null) put("team_id", teamId)
        }, ListSerializer(User.serializer()))

    // ---- a system admin's actions (Mattermost checks every one) ---------------------------

    /** Every account whose name, username or email matches [term], deactivated ones too: the Admin page's People. */
    suspend fun searchAllUsers(term: String, limit: Int = 50): List<User> =
        post("/users/search", buildJsonObject {
            put("term", term); put("allow_inactive", true); put("limit", limit)
        }, ListSerializer(User.serializer()))

    suspend fun userSessions(userId: String): List<Session> = get("/users/${enc(userId)}/sessions", ListSerializer(Session.serializer()))

    /** Signs [userId] out of one session; its id goes in the body only. */
    suspend fun revokeSession(userId: String, sessionId: String) =
        send("POST", "/users/${enc(userId)}/sessions/revoke", buildJsonObject { put("session_id", sessionId) })

    /** Signs [userId] out of every session of theirs (never anybody else's). */
    suspend fun revokeAllSessions(userId: String) = send("POST", "/users/${enc(userId)}/sessions/revoke/all")

    suspend fun sendPasswordReset(email: String) = send("POST", "/users/password/reset/send", buildJsonObject { put("email", email) })

    /** Sets somebody else's password: sent once, in the body only. */
    suspend fun setUserPassword(userId: String, newPassword: String) =
        send("PUT", "/users/${enc(userId)}/password", buildJsonObject { put("new_password", newPassword) })

    suspend fun turnOffMfa(userId: String) = send("PUT", "/users/${enc(userId)}/mfa", buildJsonObject { put("activate", false) })

    suspend fun setActive(userId: String, active: Boolean) = send("PUT", "/users/${enc(userId)}/active", buildJsonObject { put("active", active) })

    /** [roles] replaces every system role [userId] has: see [ceo.villa.matty.ui.admin.adminRoles]. */
    suspend fun setRoles(userId: String, roles: String) = send("PUT", "/users/${enc(userId)}/roles", buildJsonObject { put("roles", roles) })

    suspend fun teamsOf(userId: String): List<Team> = get("/users/${enc(userId)}/teams", ListSerializer(Team.serializer()))

    suspend fun removeFromTeam(teamId: String, userId: String) = send("DELETE", "/teams/${enc(teamId)}/members/${enc(userId)}")

    suspend fun channelMembersUsers(channelId: String, page: Int = 0, perPage: Int = 200): List<User> =
        get("/users?in_channel=$channelId&page=$page&per_page=$perPage&sort=status", ListSerializer(User.serializer()))

    fun avatarUrl(userId: String, lastUpdate: Long = 0): String = "$apiUrl/users/$userId/image?_=$lastUpdate"

    // ---- teams ----------------------------------------------------------------------------

    suspend fun myTeams(): List<Team> = get("/users/me/teams", ListSerializer(Team.serializer()))
    suspend fun myTeamUnreads(): List<TeamUnread> = get("/users/me/teams/unread", ListSerializer(TeamUnread.serializer()))
    suspend fun joinTeam(teamId: String, userId: String) =
        send("POST", "/teams/$teamId/members", buildJsonObject { put("team_id", teamId); put("user_id", userId) })

    fun teamIconUrl(teamId: String, lastUpdate: Long): String = "$apiUrl/teams/$teamId/image?_=$lastUpdate"

    // ---- channels -------------------------------------------------------------------------

    suspend fun myChannels(teamId: String): List<Channel> =
        get("/users/me/teams/$teamId/channels?include_deleted=false", ListSerializer(Channel.serializer()))

    suspend fun myChannelMembers(teamId: String): List<ChannelMember> =
        get("/users/me/teams/$teamId/channels/members", ListSerializer(ChannelMember.serializer()))

    suspend fun channel(id: String): Channel = get("/channels/$id", Channel.serializer())
    suspend fun myChannelMember(channelId: String): ChannelMember = get("/channels/$channelId/members/me", ChannelMember.serializer())

    suspend fun viewChannel(channelId: String) = ceo.villa.matty.data.runCatchingCancellable {
        send("POST", "/channels/members/me/view", buildJsonObject { put("channel_id", channelId); put("collapsed_threads_supported", true) })
    }

    /**
     * Marks [channelIds] read for [userId] without making the person active: the server does not
     * set their status, active channel or last activity, as viewing a channel does. Throws on a
     * refusal (a server without the route answers 404).
     */
    suspend fun markChannelsRead(userId: String, channelIds: List<String>) =
        send("POST", "/channels/members/$userId/mark_read", buildJsonArray { channelIds.forEach { add(JsonPrimitive(it)) } })

    suspend fun createDirect(myId: String, otherId: String): Channel =
        post("/channels/direct", buildJsonArray { add(JsonPrimitive(myId)); add(JsonPrimitive(otherId)) }, Channel.serializer())

    suspend fun createGroup(userIds: List<String>): Channel =
        post("/channels/group", buildJsonArray { userIds.forEach { add(JsonPrimitive(it)) } }, Channel.serializer())

    suspend fun createChannel(teamId: String, name: String, displayName: String, purpose: String, private: Boolean): Channel =
        post("/channels", buildJsonObject {
            put("team_id", teamId); put("name", name); put("display_name", displayName)
            put("purpose", purpose); put("type", if (private) "P" else "O")
        }, Channel.serializer())

    /** The team's public channels, and the private ones the reader is in, whose name starts with [term]. */
    suspend fun autocompleteChannels(teamId: String, term: String): List<Channel> =
        get("/teams/$teamId/channels/autocomplete?name=${enc(term)}", ListSerializer(Channel.serializer()))

    suspend fun joinChannel(channelId: String, userId: String) =
        send("POST", "/channels/$channelId/members", buildJsonObject { put("user_id", userId) })

    suspend fun leaveChannel(channelId: String, userId: String) = send("DELETE", "/channels/$channelId/members/$userId")

    suspend fun updateChannelNotifyProps(channelId: String, userId: String, props: Map<String, String>) =
        send("PUT", "/channels/$channelId/members/$userId/notify_props", buildJsonObject {
            put("channel_id", channelId); put("user_id", userId)
            props.forEach { (k, v) -> put(k, v) }
        })

    suspend fun channelStats(channelId: String): JsonObject = get("/channels/$channelId/stats", JsonObject.serializer())

    // ---- posts ----------------------------------------------------------------------------

    suspend fun channelPosts(channelId: String, before: String? = null, perPage: Int = 60, collapsed: Boolean): PostList {
        val q = buildString {
            append("/channels/$channelId/posts?per_page=$perPage&skipFetchThreads=false")
            append("&collapsedThreads=$collapsed&collapsedThreadsExtended=false")
            if (before != null) append("&before=").append(before)
        }
        return get(q, PostList.serializer())
    }

    suspend fun postsSince(channelId: String, since: Long, collapsed: Boolean): PostList =
        get("/channels/$channelId/posts?since=$since&collapsedThreads=$collapsed&skipFetchThreads=false", PostList.serializer())

    /**
     * The thread of [postId], oldest first, [perPage] posts: from its start, or after the post
     * [fromPost] posted at [fromCreateAt] (the server's has_next says whether more follow).
     */
    suspend fun thread(postId: String, fromPost: String? = null, fromCreateAt: Long = 0, perPage: Int = 200): PostList {
        val q = buildString {
            append("/posts/$postId/thread?skipFetchThreads=false&collapsedThreads=true&collapsedThreadsExtended=false&direction=down&perPage=$perPage")
            if (fromPost != null) append("&fromPost=").append(enc(fromPost)).append("&fromCreateAt=").append(fromCreateAt)
        }
        return get(q, PostList.serializer())
    }

    suspend fun post(id: String): Post = get("/posts/$id", Post.serializer())

    /** [setOnline] false: posting does not make the person show as online (a reply from a notification). */
    suspend fun createPost(
        channelId: String, message: String, rootId: String, fileIds: List<String>, pendingId: String,
        props: JsonObject? = null, setOnline: Boolean = true,
    ): Post =
        post(if (setOnline) "/posts" else "/posts?set_online=false", buildJsonObject {
            put("channel_id", channelId); put("message", message); put("root_id", rootId)
            put("pending_post_id", pendingId)
            put("file_ids", buildJsonArray { fileIds.forEach { add(JsonPrimitive(it)) } })
            if (props != null) put("props", props)
        }, Post.serializer())

    suspend fun editPost(id: String, message: String): Post =
        put("/posts/$id/patch", buildJsonObject { put("message", message) }, Post.serializer())

    suspend fun deletePost(id: String) = send("DELETE", "/posts/$id")
    suspend fun pinPost(id: String) = send("POST", "/posts/$id/pin")
    suspend fun unpinPost(id: String) = send("POST", "/posts/$id/unpin")

    suspend fun pinnedPosts(channelId: String): PostList = get("/channels/$channelId/pinned", PostList.serializer())

    suspend fun flaggedPosts(userId: String): PostList = get("/users/$userId/posts/flagged?per_page=60", PostList.serializer())

    suspend fun markPostUnread(userId: String, postId: String) =
        send("POST", "/users/$userId/posts/$postId/set_unread", buildJsonObject { put("collapsed_threads_supported", true) })

    /** Messages matching [terms] in the team [teamId], or in every team of the person's when it is null. */
    suspend fun searchPosts(teamId: String?, terms: String, page: Int = 0): PostList =
        post(if (teamId == null) "/posts/search" else "/teams/$teamId/posts/search", buildJsonObject {
            put("terms", terms); put("is_or_search", false); put("include_deleted_channels", false)
            put("time_zone_offset", java.util.TimeZone.getDefault().rawOffset / 1000)
            put("page", page); put("per_page", 40)
        }, PostList.serializer())

    /** What the page at [url] says about itself, asked for by the server; refused where link previews are off. */
    suspend fun openGraph(url: String): OpenGraph = post("/opengraph", buildJsonObject { put("url", url) }, OpenGraph.serializer())

    suspend fun doPostAction(postId: String, actionId: String, selectedOption: String?): PostActionResponse =
        post("/posts/$postId/actions/${enc(actionId)}", buildJsonObject {
            if (selectedOption != null) put("selected_option", selectedOption)
        }, PostActionResponse.serializer())

    // ---- reactions ------------------------------------------------------------------------

    suspend fun addReaction(userId: String, postId: String, emoji: String) =
        send("POST", "/reactions", buildJsonObject { put("user_id", userId); put("post_id", postId); put("emoji_name", emoji) })

    suspend fun removeReaction(userId: String, postId: String, emoji: String) =
        send("DELETE", "/users/$userId/posts/$postId/reactions/${enc(emoji)}")

    // ---- threads (collapsed reply threads) ------------------------------------------------

    suspend fun userThreads(userId: String, teamId: String, unreadOnly: Boolean = false): UserThreads =
        get("/users/$userId/teams/$teamId/threads?extended=true&deleted=false&per_page=$THREADS_ASKED&unread=$unreadOnly", UserThreads.serializer())

    /** Marks the thread read up to [at] (Unix ms): its replies made then or before count as read. */
    suspend fun markThreadRead(userId: String, teamId: String, threadId: String, at: Long = System.currentTimeMillis()) = runCatching {
        send("PUT", "/users/$userId/teams/$teamId/threads/$threadId/read/$at")
    }

    suspend fun followThread(userId: String, teamId: String, threadId: String, follow: Boolean) =
        send(if (follow) "PUT" else "DELETE", "/users/$userId/teams/$teamId/threads/$threadId/following")

    // ---- files ----------------------------------------------------------------------------

    fun fileUrl(id: String) = "$apiUrl/files/$id"
    fun fileThumbUrl(id: String) = "$apiUrl/files/$id/thumbnail"
    fun filePreviewUrl(id: String) = "$apiUrl/files/$id/preview"
    /** What the tile of the picture [f] shows: the server's preview of it, or the file where there is none ([FileInfo.tileFromFile]). */
    fun tilePictureUrl(f: FileInfo) = if (f.tileFromFile) fileUrl(f.id) else filePreviewUrl(f.id)

    suspend fun uploadFile(
        channelId: String,
        fileName: String,
        mime: String,
        length: Long,
        open: () -> InputStream,
        onProgress: (Float) -> Unit,
    ): FileInfo {
        // Checked between chunks: an upload nobody is waiting for any more stops sending.
        val job = currentCoroutineContext()[Job]
        val stream = object : RequestBody() {
            override fun contentType() = mime.toMediaType()
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                open().source().use { src ->
                    var total = 0L
                    val buf = okio.Buffer()
                    while (true) {
                        if (job?.isActive == false) throw IOException("Upload cancelled")
                        val n = src.read(buf, 64 * 1024)
                        if (n < 0) break
                        sink.write(buf, n)
                        total += n
                        if (length > 0) onProgress((total.toFloat() / length).coerceIn(0f, 1f))
                    }
                }
            }
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("channel_id", channelId)
            .addFormDataPart("files", fileName, stream)
            .build()
        val res = try {
            call(request("/files").post(body).build(), FileUploadResponse.serializer())
        } catch (e: IOException) {
            // Stopped because nobody is waiting any more: that's a cancellation, not a failure.
            currentCoroutineContext().ensureActive()
            throw e
        }
        return res.fileInfos.firstOrNull() ?: throw IOException("Upload returned no file")
    }

    // ---- plugins --------------------------------------------------------------------------

    /**
     * The request that hands the plugin bundle in [file] to Mattermost under [name], over the
     * plugin of the same id if it is there, as the System Console's upload does (system admins).
     */
    fun uploadPluginRequest(file: File, name: String): Request {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("plugin", name, file.asRequestBody("application/gzip".toMediaType()))
            .addFormDataPart("force", "true")
            .build()
        return request("/plugins").post(body).build()
    }

    /**
     * The client for [uploadPlugin]: Mattermost installs the plugin before it answers, so its
     * answer is waited for up to [PLUGIN_UPLOAD_READ_MINUTES].
     */
    internal val pluginUploadHttp: OkHttpClient by lazy { apiHttp.newBuilder().readTimeout(PLUGIN_UPLOAD_READ_MINUTES, TimeUnit.MINUTES).build() }

    /** Sends [uploadPluginRequest]. Refused with Mattermost's own sentence ([ApiException]). */
    suspend fun uploadPlugin(file: File, name: String) {
        executeUnread(uploadPluginRequest(file, name), pluginUploadHttp)
    }

    // ---- emoji ----------------------------------------------------------------------------

    suspend fun customEmojis(page: Int): List<CustomEmoji> =
        get("/emoji?page=$page&per_page=200&sort=name", ListSerializer(CustomEmoji.serializer()))

    fun customEmojiUrl(id: String) = "$apiUrl/emoji/$id/image"

    // ---- preferences ----------------------------------------------------------------------

    suspend fun preferences(): List<Preference> = get("/users/me/preferences", ListSerializer(Preference.serializer()))

    suspend fun savePreferences(userId: String, prefs: List<Preference>) {
        put("/users/$userId/preferences", MattermostJson.encodeToJsonElement(ListSerializer(Preference.serializer()), prefs), JsonElement.serializer())
    }

    suspend fun deletePreferences(userId: String, prefs: List<Preference>) {
        post("/users/$userId/preferences/delete", MattermostJson.encodeToJsonElement(ListSerializer(Preference.serializer()), prefs), JsonElement.serializer())
    }

    // ---- commands & integrations ----------------------------------------------------------

    suspend fun commandSuggestions(teamId: String, channelId: String, rootId: String, input: String): List<AutocompleteSuggestion> =
        get("/teams/$teamId/commands/autocomplete_suggestions?user_input=${enc(input)}&channel_id=$channelId&root_id=$rootId",
            ListSerializer(AutocompleteSuggestion.serializer()))

    suspend fun teamCommands(teamId: String): List<SlashCommand> =
        get("/teams/$teamId/commands/autocomplete", ListSerializer(SlashCommand.serializer()))

    suspend fun executeCommand(teamId: String, channelId: String, rootId: String, command: String): CommandResponse =
        post("/commands/execute", buildJsonObject {
            put("channel_id", channelId); put("team_id", teamId); put("root_id", rootId); put("command", command)
        }, CommandResponse.serializer())

    suspend fun submitDialog(
        url: String, callbackId: String, state: String, userId: String, channelId: String, teamId: String,
        submission: Map<String, JsonElement>, cancelled: Boolean,
    ): DialogSubmitResponse = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("url", url); put("callback_id", callbackId); put("state", state)
            put("user_id", userId); put("channel_id", channelId); put("team_id", teamId)
            put("submission", JsonObject(submission)); put("cancelled", cancelled)
        }
        execute(request("/actions/dialogs/submit").post(body.toString().toRequestBody(JSON_TYPE)).build()).use { r ->
            val s = r.text()
            if (s.isBlank()) DialogSubmitResponse() else MattermostJson.decodeFromString(DialogSubmitResponse.serializer(), shallowJson(s))
        }
    }

    /** The plugins this server runs that have a web part; throws when the server couldn't be asked. */
    suspend fun webappPlugins(): List<WebappPlugin> = get("/plugins/webapp", ListSerializer(WebappPlugin.serializer()))

    /**
     * Where a picture somebody posted is loaded from: the server's own address as it is, another
     * site's through the server's image proxy when one is configured, or straight from that site
     * when the transport policy allows it (https). Null for anything else: a member's post never
     * makes the phone open a file:, content:, android.resource: or data: address of its own. Nor
     * for one of this server's that is longer than the reverse proxy in front of it may take: that
     * can close the connection over it, with everything else that is on its way.
     */
    fun proxiedImage(url: String, proxyEnabled: Boolean): String? {
        val u = url.trim()
        if (!TransportPolicy.isWebAddress(u)) return null
        return when {
            isSameOrigin(u) -> u.takeIf(::fitsHere)
            // The server fetches it, so plain http is the server's to judge.
            proxyEnabled -> "$apiUrl/image?url=${Uri.encode(u)}".takeIf(::fitsHere)
            // From that site, unless this server has a copy: see PictureCopies.
            TransportPolicy.isAllowed(u) -> copies.marked(u)
            else -> null
        }
    }

    /** Whether [url] is short enough to ask this server for, as long as it is once a request spells it out. */
    private fun fitsHere(url: String): Boolean = url.toWebUrlOrNull()?.let { it.toString().length <= PictureCopies.LONGEST_HERE } == true

    /**
     * Whether the picture at [url] is this server's own, one that is on it: a file, an emoji,
     * somebody's or a team's picture, or what it and its plugins came with. Anything else at its
     * address can be one it fetches from another site for the reader. A server with its image proxy
     * on writes every picture in a post and in a link preview that way ("/api/v4/image?url=…"), and
     * the copies it keeps are asked for much the same ([behindProxy]).
     */
    fun isOwnPicture(url: String): Boolean {
        val path = pathHere(url) ?: return false
        val base = origin.pathSegments.filter { it.isNotEmpty() }
        if (path.take(base.size) != base) return false
        val at = path.drop(base.size)
        return when (at.firstOrNull()) {
            "files", "static" -> true
            "api" -> at.getOrNull(1) == "v4" && when (at.getOrNull(2)) {
                "files" -> true
                "emoji", "users", "teams" -> at.getOrNull(4) == "image"
                "brand" -> at.getOrNull(3) == "image"
                else -> false
            }
            // A plugin's own files, and the pictures of announcements.
            "plugins" -> at.getOrNull(2) == "public" || at.getOrNull(1) == VILLANET_ID && at.getOrNull(2) == "static"
            else -> false
        }
    }

    /**
     * The address on another site that this server is asked for by [url]: by its image proxy, or for
     * the copy it keeps. Null when [url] asks for neither, as is so of every one that [isOwnPicture]
     * takes for the server's own, and blank when it doesn't name exactly one address.
     */
    fun behindProxy(url: String): String? {
        val path = pathHere(url) ?: return null
        val base = origin.pathSegments.filter { it.isNotEmpty() }
        if (path != base + PROXY && path != base + COPIES) return null
        return url.trim().toWebUrlOrNull()?.queryParameterValues("url")?.singleOrNull().orEmpty()
    }

    /**
     * The path of [url] as this server reads it, null when [url] is another's: decoded, with
     * doubled slashes as one and "." and ".." resolved, also where the slash beside them is
     * written "%2F". A server sends such an address on to the plain one, and the app follows.
     */
    private fun pathHere(url: String): List<String>? {
        val u = url.trim().toWebUrlOrNull()?.takeIf { TransportPolicy.sameOrigin(it, origin) } ?: return null
        val path = ArrayList<String>()
        for (part in u.pathSegments.flatMap { it.split('/') }) when (part) {
            "", "." -> {}
            ".." -> path.removeLastOrNull()
            else -> path += part
        }
        return path
    }

    private companion object {
        val PROXY = listOf("api", "v4", "image")
        val COPIES = listOf("plugins", VILLANET_ID, "api", "v1", "picture")
    }

    @Suppress("unused")
    private val stringMap = MapSerializer(String.serializer(), String.serializer())
}
