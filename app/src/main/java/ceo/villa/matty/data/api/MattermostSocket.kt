package ceo.villa.matty.data.api

import android.util.Log
import ceo.villa.matty.data.net.toWebUrlOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ceo.villa.matty.data.net.TransportPolicy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

/** A server-pushed event: `event`, its `data`, and the `broadcast` scope. */
data class WsEvent(
    val event: String,
    val data: JsonObject,
    val broadcast: JsonObject,
    val seq: Long,
) {
    val channelId: String get() = broadcast.str("channel_id").orEmpty().ifEmpty { data.str("channel_id").orEmpty() }
    val teamId: String get() = broadcast.str("team_id").orEmpty().ifEmpty { data.str("team_id").orEmpty() }
    val userId: String get() = broadcast.str("user_id").orEmpty().ifEmpty { data.str("user_id").orEmpty() }

    /** Mattermost double-encodes many payloads (e.g. `data.post` is a JSON string). */
    fun <T> decodeString(key: String, ser: kotlinx.serialization.KSerializer<T>): T? =
        data.str(key)?.let { runCatching { MattermostJson.decodeFromString(ser, shallowJson(it)) }.getOrNull() }
}

enum class SocketState { Disconnected, Connecting, Connected }

/**
 * Mattermost WebSocket with automatic reconnect (exponential backoff, capped at 30s) and
 * resumable sessions via connection_id + sequence_number, so events missed during a short
 * drop are replayed by the server. Mattermost sends "hello" only on a fresh connection (or with a
 * new connection id when it cannot resume), so an attempt that asks to resume counts as connected
 * once it is open ([attemptLive]). When the token is dead, Mattermost still opens the connection,
 * then closes it without a reply to the authentication challenge. A live connection whose upgrade
 * header signed it in gets no reply to the challenge either (Mattermost sends OK only when the header
 * did not sign the connection in). So a resumed attempt proves itself only by a frame from the
 * server or by staying open [PROVE_MS] ([attemptProved]); one that drops before that has the token
 * checked and keeps the backoff growing.
 */
class MattermostSocket(
    private val client: MattermostClient,
    baseHttp: OkHttpClient,
    private val scope: CoroutineScope,
    /** A monotonic clock (ms) that counts the phone's sleep: an attempt begun before a sleep is old after it. */
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    /** What opens each connection: the socket's own HTTP client unless another is given. */
    private val sockets: WebSocket.Factory? = null,
    /** How the socket waits before it tries again: [delay] unless another is given. */
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val http = baseHttp.newBuilder()
        .pingInterval(25, TimeUnit.SECONDS)
        // A redirected upgrade would carry the auth challenge (and its token) to the new host.
        .followRedirects(false)
        .followSslRedirects(false)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    /** The room grows only as events wait in it, so its size costs nothing. */
    private val _events = MutableSharedFlow<WsEvent>(extraBufferCapacity = EVENTS_WAITING)
    val events: SharedFlow<WsEvent> = _events

    private val _state = MutableStateFlow(SocketState.Disconnected)
    val state: StateFlow<SocketState> = _state

    /** How many times the connection came up, resumed or not: what failed before that is worth another try. */
    private val _cameUp = MutableStateFlow(0)
    val cameUp: StateFlow<Int> = _cameUp

    /**
     * Emits each time a fresh (non-resumed) connection is made, and when an event found no room in
     * [events], so callers can resync. While one resyncs, all that comes makes one more of it.
     */
    private val _reconnected = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val reconnected: SharedFlow<Unit> = _reconnected

    private var ws: WebSocket? = null
    private var connectionId: String = ""
    private val lastSeq = AtomicLong(0)
    private val sendSeq = AtomicLong(1)
    private var retryJob: Job? = null
    private var attempts = 0
    private var authSeq = -1L
    @Volatile private var gotHello = false
    @Volatile private var opened = false
    /** Whether the latest attempt asked to resume (it carried a connection id and a sequence). */
    @Volatile private var resuming = false
    /** Whether a frame came from the server over the latest attempt. */
    @Volatile private var heard = false
    @Volatile private var wanted = false
    /** Held while Matty is in the background ([hold]): a drop is not followed by a new attempt. */
    @Volatile private var held = false
    private var hadConnection = false
    /** When the latest connection attempt began ([clock]). */
    @Volatile private var openedAt = 0L
    /** When the latest attempt opened ([clock]). */
    @Volatile private var openAt = 0L

    fun connect() {
        wanted = true
        if (ws != null) return
        open()
    }

    fun disconnect() {
        wanted = false
        held = false
        retryJob?.cancel()
        ws?.close(1000, "bye")
        ws = null
        _state.value = SocketState.Disconnected
    }

    /**
     * Matty went to the background with nothing that keeps it connected: a connection that is up
     * stays up, but once it drops no new attempt is made ([reopensAfterDrop]), and a retry
     * waiting is called off.
     */
    fun hold() {
        if (!wanted || held) return
        held = true
        retryJob?.cancel()
    }

    /**
     * A held connection is closed, so Mattermost no longer counts the person as connected here. It
     * keeps its id and sequence, so [resume] picks up the events missed meanwhile.
     */
    fun closeHeld() {
        if (!held) return
        retryJob?.cancel()
        ws?.close(1000, "bye")
        ws = null
        _state.value = SocketState.Disconnected
    }

    /** The hold ends (Matty in front, or something that keeps it connected runs): a closed connection opens again. */
    fun resume() {
        if (!held) return
        held = false
        if (!wanted || ws != null) return
        attempts = 0
        open()
    }

    /**
     * Tells Mattermost the person is using Matty ([activeFrame]), over a live connection only.
     * False when there was none.
     */
    fun sendActive(): Boolean {
        val socket = ws ?: return false
        if (_state.value != SocketState.Connected) return false
        return socket.send(activeFrame(sendSeq.getAndIncrement()))
    }

    /**
     * Force a reconnect, e.g. when the network comes back or the app comes to the foreground. An
     * attempt that has only just begun is left to finish ([kickReopens]); either way the backoff
     * starts afresh, so a try after a failure follows within a second.
     */
    fun kick() {
        if (!reopensAfterDrop(wanted, held)) return
        attempts = 0
        if (!kickReopens(_state.value, clock() - openedAt)) return
        retryJob?.cancel()
        ws?.cancel()
        ws = null
        open()
    }

    private fun open() {
        // Built from the parsed server origin (never by string surgery), and checked to be that
        // exact origin over an allowed scheme. OkHttp upgrades https -> wss itself.
        val resumes = connectionId.isNotEmpty()
        val wsUrl = "${client.apiUrl}/websocket".toWebUrlOrNull()?.newBuilder()?.apply {
            if (resumes) {
                addQueryParameter("connection_id", connectionId)
                addQueryParameter("sequence_number", lastSeq.get().toString())
            }
        }?.build()
        if (wsUrl == null || !TransportPolicy.isAllowed(wsUrl) || !TransportPolicy.sameOrigin(wsUrl, client.origin)) {
            wanted = false
            _state.value = SocketState.Disconnected
            return
        }
        _state.value = SocketState.Connecting
        openedAt = clock()
        gotHello = false
        opened = false
        heard = false
        resuming = resumes
        val req = Request.Builder().url(wsUrl).apply {
            client.token?.let { header("Authorization", "Bearer $it") }
        }.build()
        ws = (sockets ?: http).newWebSocket(req, listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            opened = true
            openAt = clock()
            // A resumed connection gets no hello: it is live once the upgrade succeeded. The backoff
            // starts afresh only once it has proved itself ([attemptProved]).
            if (ws === webSocket && attemptLive(resuming, opened = true, gotHello = gotHello)) live()
            // Belt and braces: some proxies strip the Authorization header on upgrade.
            client.token?.let { t ->
                val seq = sendSeq.getAndIncrement()
                authSeq = seq
                val msg = buildJsonObject {
                    put("seq", seq); put("action", "authentication_challenge")
                    put("data", buildJsonObject { put("token", t) })
                }
                webSocket.send(msg.toString())
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val obj = runCatching { MattermostJson.parseToJsonElement(shallowJson(text)).jsonObject }.getOrNull() ?: return
            // A FAIL reply to the authentication challenge means the token is dead; let the client
            // confirm. Mattermost itself sends none: it closes the connection ([dropped]).
            if (obj.str("status") == "FAIL" && obj["seq_reply"]?.jsonPrimitive?.longOrNull == authSeq) {
                client.onUnauthorized?.invoke()
                return
            }
            if (ws === webSocket) heard = true
            val event = obj.str("event") ?: return // replies to our actions carry no event
            val data = obj["data"] as? JsonObject ?: JsonObject(emptyMap())
            val broadcast = obj["broadcast"] as? JsonObject ?: JsonObject(emptyMap())
            val seq = obj["seq"]?.jsonPrimitive?.longOrNull ?: 0
            if (event == "hello") {
                attempts = 0
                gotHello = true
                val newId = data.str("connection_id").orEmpty()
                val resumed = newId.isNotEmpty() && newId == connectionId
                connectionId = newId
                if (!resumed) lastSeq.set(0)
                live()
                if (hadConnection && !resumed) _reconnected.tryEmit(Unit)
                hadConnection = true
            }
            lastSeq.set(seq + 1)
            // Counted as had, so no resume brings it again: without room for it, everything is read again.
            if (!_events.tryEmit(WsEvent(event, data, broadcast, seq))) _reconnected.tryEmit(Unit)
        }

        // The server ends the connection, as when it restarts. OkHttp calls it closed only once Matty has
        // closed it too, and says nothing of it before a ping fails, most of a minute later.
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = dropped(webSocket)

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            // Off a phone (the unit tests) Log is a stub that throws: a log line never ends the tries.
            runCatching { Log.w("MattySocket", "socket failure: ${t.message}") }
            // The token may be gone, or something in front of the server said this: the client checks.
            // The tries go on with their growing waits, until a session that is over ends them ([disconnect]).
            if (response?.code == 401) client.onUnauthorized?.invoke()
            dropped(webSocket)
        }
    }

    private fun live() {
        if (_state.value == SocketState.Connected) return
        _state.value = SocketState.Connected
        _cameUp.value++
    }

    private fun dropped(socket: WebSocket) {
        if (ws !== socket) return
        ws = null
        // Upgraded but closed before it proved itself: often a rejected token. Ask the client to
        // check (one cheap /users/me); a network blip just falls through to the backoff below.
        if (attemptProved(resuming, opened, gotHello, heard, clock() - openAt)) attempts = 0
        else if (opened) client.onUnauthorized?.invoke()
        _state.value = SocketState.Disconnected
        if (!reopensAfterDrop(wanted, held)) return
        val delayMs = min(30_000L, 1_000L shl min(attempts, 5))
        attempts++
        retryJob?.cancel()
        retryJob = scope.launch {
            pause(delayMs)
            if (reopensAfterDrop(wanted, held) && ws == null) open()
        }
    }

    companion object {
        /** How many events may wait for whoever is slowest to take them: far more than Mattermost keeps for a connection that resumes. */
        const val EVENTS_WAITING = 4096

        /** How long a connection attempt is given before a kick starts another. */
        const val FRESH_ATTEMPT_MS = 3_000L

        /**
         * Whether a kick starts a new attempt: never over a live connection, nor over an attempt
         * begun under [FRESH_ATTEMPT_MS] ago ([attemptAgeMs]), which would only be torn down and
         * begun again (the app coming to the foreground just after it started connecting).
         */
        fun kickReopens(state: SocketState, attemptAgeMs: Long): Boolean = when (state) {
            SocketState.Connected -> false
            SocketState.Connecting -> attemptAgeMs >= FRESH_ATTEMPT_MS
            SocketState.Disconnected -> true
        }

        /**
         * Whether a connection that dropped is tried again (and a kick may start one): while it is
         * [wanted] and not [held] in the background.
         */
        fun reopensAfterDrop(wanted: Boolean, held: Boolean): Boolean = wanted && !held

        /**
         * Whether an attempt is a live connection: once "hello" came ([gotHello]), or, for an attempt
         * that asked to resume ([resuming]), once the upgrade succeeded ([opened]), since Mattermost
         * sends no hello when it resumes a connection.
         */
        fun attemptLive(resuming: Boolean, opened: Boolean, gotHello: Boolean): Boolean =
            gotHello || (resuming && opened)

        /** How long a resumed attempt stays open to prove itself when no frame comes. */
        const val PROVE_MS = 10_000L

        /**
         * Whether an attempt has proved the server took it: "hello" came ([gotHello]), or, for an
         * attempt that asked to resume ([resuming]) and opened, any frame came from the server
         * ([heard]) or it stayed open [PROVE_MS] ([openMs]). One that drops before that has the
         * token checked, and the backoff keeps growing.
         */
        fun attemptProved(resuming: Boolean, opened: Boolean, gotHello: Boolean, heard: Boolean, openMs: Long): Boolean =
            gotHello || (resuming && opened && (heard || openMs >= PROVE_MS))

        /**
         * The frame that tells Mattermost the person is active. `manual` false: a status the person
         * set by hand (Do not disturb, Away, Offline) stays as they set it.
         */
        fun activeFrame(seq: Long): String = buildJsonObject {
            put("action", "user_update_active_status"); put("seq", seq)
            put("data", buildJsonObject { put("user_is_active", true); put("manual", false) })
        }.toString()
    }

    fun sendTyping(channelId: String, parentId: String) {
        val msg = buildJsonObject {
            put("action", "user_typing"); put("seq", sendSeq.getAndIncrement())
            put("data", buildJsonObject { put("channel_id", channelId); put("parent_id", parentId) })
        }
        ws?.send(msg.toString())
    }
}
