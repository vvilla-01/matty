package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.SocketState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ProtocolException

/**
 * Mattermost sends "hello" only on a fresh connection: a connection that resumes (with its id and
 * sequence) is live as soon as it is open, and the person's activity can be sent over it. When the
 * token is dead, Mattermost opens the connection and then closes it, with no reply to the
 * authentication challenge. It sends no reply either when the upgrade's Authorization header signed
 * the connection in, so a quiet live connection proves itself only by staying open 10 s. A resumed
 * connection that drops before any frame came and before it was open 10 s has the token checked and
 * backs off further. So has an upgrade refused with 401, which something in front of the server may
 * say as well: only the end of the session ends the tries.
 */
class SocketResumeTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    @After fun stop() = scope.cancel()

    /** A connection that only records what is sent over it. */
    private class FakeSocket(val request: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<String>()
        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String): Boolean { sent += text; return true }
        override fun send(bytes: ByteString) = true
        override fun close(code: Int, reason: String?) = true
        override fun cancel() {}

        fun open() = listener.onOpen(this, Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(101).message("Switching Protocols").build())
        fun hello(id: String) = listener.onMessage(this, """{"event":"hello","data":{"connection_id":"$id"},"broadcast":{},"seq":0}""")
        fun event(seq: Long) = listener.onMessage(this, """{"event":"typing","data":{},"broadcast":{},"seq":$seq}""")
        fun drop() = listener.onClosed(this, 1006, "")
        /** The upgrade is answered with [code] in place of a connection. */
        fun refuse(code: Int) = listener.onFailure(this, ProtocolException("Expected HTTP 101 response but was '$code'"), Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Refused").build())
        /**
         * A reply from the server (here the OK Mattermost sends to the challenge when the upgrade's
         * header did not sign in); any frame proves a resumed connection.
         */
        fun ok() = listener.onMessage(this, """{"status":"OK","seq_reply":${challengeSeq()}}""")
        fun challengeSeq() = Regex("\"seq\":(\\d+)").find(sent.first { "authentication_challenge" in it })!!.groupValues[1]
    }

    private val opened = mutableListOf<FakeSocket>()
    private var unauthorized = 0
    private var now = 0L
    /** Each wait before a new attempt, in ms; the next attempt follows at once, or when [waiting] is over. */
    private val waits = mutableListOf<Long>()
    private var waiting: CompletableDeferred<Unit>? = null

    private fun socket(): MattermostSocket {
        val client = MattermostClient("https://chat.example.test", "token", OkHttpClient())
        client.onUnauthorized = { unauthorized++ }
        val factory = WebSocket.Factory { req, l -> FakeSocket(req, l).also { opened += it } }
        return MattermostSocket(client, OkHttpClient(), scope, clock = { now }, sockets = factory, pause = { waits += it; waiting?.await() })
    }

    private fun activeSent(s: FakeSocket) = s.sent.count { "user_update_active_status" in it }

    /** Connected once with hello (id "c1"), then held in the background, closed and resumed. */
    private fun resumed(socket: MattermostSocket): FakeSocket {
        socket.connect()
        opened.last().apply { open(); hello("c1") }
        assertEquals(SocketState.Connected, socket.state.value)
        socket.hold()
        socket.closeHeld()
        socket.resume()
        val again = opened.last()
        assertEquals(2, opened.size)
        assertEquals("c1", again.request.url.queryParameter("connection_id"))
        return again
    }

    @Test fun aResumedConnectionIsLiveOnceOpenWithoutHello() {
        val socket = socket()
        val again = resumed(socket)
        assertEquals(SocketState.Connecting, socket.state.value)
        again.open()
        assertEquals(SocketState.Connected, socket.state.value)
    }

    @Test fun eachTimeTheConnectionComesUpIsCountedOnce() {
        val socket = socket()
        assertEquals(0, socket.cameUp.value)
        val again = resumed(socket)
        assertEquals("a fresh one, with its hello", 1, socket.cameUp.value)
        again.open()
        assertEquals("a resumed one, once it is open", 2, socket.cameUp.value)
        again.hello("c2")
        assertEquals("that couldn't be resumed after all", 2, socket.cameUp.value)
        again.drop()
        assertEquals(2, socket.cameUp.value)
        opened.last().open()
        assertEquals(3, socket.cameUp.value)
    }

    @Test fun theActiveFrameGoesOverAResumedConnection() {
        val socket = socket()
        val again = resumed(socket)
        again.open()
        assertTrue(socket.sendActive())
        assertEquals(1, activeSent(again))
    }

    @Test fun aKickLeavesAResumedConnectionAlone() {
        val socket = socket()
        resumed(socket).open()
        now += MattermostSocket.FRESH_ATTEMPT_MS * 10
        socket.kick()
        assertEquals(2, opened.size)
    }

    @Test fun aFreshConnectionWaitsForHello() {
        val socket = socket()
        socket.connect()
        val first = opened.single()
        first.open()
        assertEquals(SocketState.Connecting, socket.state.value)
        assertFalse(socket.sendActive())
        assertEquals(0, activeSent(first))
        first.hello("c1")
        assertEquals(SocketState.Connected, socket.state.value)
        assertTrue(socket.sendActive())
    }

    @Test fun aResumedConnectionThatDropsAfterAFrameIsNotARejectedToken() {
        val socket = socket()
        val again = resumed(socket)
        again.open()
        again.ok()
        again.drop()
        assertEquals(0, unauthorized)
        assertEquals(listOf(1_000L), waits)
    }

    @Test fun aResumedConnectionClosedWithoutAFrameIsCheckedAndBacksOff() {
        val socket = socket()
        val again = resumed(socket)
        again.open()
        assertEquals(SocketState.Connected, socket.state.value)
        now += MattermostSocket.PROVE_MS - 1
        again.drop()
        assertEquals(1, unauthorized)
        assertEquals(listOf(1_000L), waits)
        // The next attempt resumes with the same id and is closed the same way.
        val third = opened.last()
        assertEquals(3, opened.size)
        assertEquals("c1", third.request.url.queryParameter("connection_id"))
        third.open()
        third.drop()
        assertEquals(2, unauthorized)
        assertEquals(listOf(1_000L, 2_000L), waits)
    }

    @Test fun theEventsOfALongResumeWaitForAReaderThatIsBusy() {
        val socket = socket()
        val busy = CompletableDeferred<Unit>()
        val got = mutableListOf<Long>()
        var resyncs = 0
        scope.launch { socket.events.collect { busy.await(); got += it.seq } }
        scope.launch { socket.reconnected.collect { resyncs++ } }
        val live = resumed(socket).apply { open() }
        (1L..1_000L).forEach(live::event)
        busy.complete(Unit)
        assertEquals("the hello of the first connection, then every event in its order", (0L..1_000L).toList(), got)
        assertEquals("nothing to read again", 0, resyncs)
    }

    @Test fun anEventWithoutRoomHasEverythingReadAgain() {
        val socket = socket()
        val busy = CompletableDeferred<Unit>()
        val reading = CompletableDeferred<Unit>()
        var resyncs = 0
        scope.launch { socket.events.collect { busy.await() } }
        scope.launch { socket.reconnected.collect { resyncs++; reading.await() } }
        // The reader holds the hello of the first connection; behind it there is room for so many.
        val live = resumed(socket).apply { open() }
        val room = MattermostSocket.EVENTS_WAITING.toLong()
        (1L..room).forEach(live::event)
        assertEquals("all have room", 0, resyncs)
        (room + 1..room + 100).forEach(live::event)
        assertEquals("read again at once", 1, resyncs)
        reading.complete(Unit)
        assertEquals("and once more for what came during it, however much", 2, resyncs)
    }

    /** A resumed attempt closed without a frame, then the next one, which the test lets prove itself. */
    private fun afterADeadResume(socket: MattermostSocket): FakeSocket {
        resumed(socket).apply { open(); drop() }
        assertEquals(1, unauthorized)
        return opened.last().also { it.open() }
    }

    @Test fun aResumedConnectionProvedByAFrameDropsLikeALiveOne() {
        val socket = socket()
        val next = afterADeadResume(socket)
        next.ok()
        next.drop()
        assertEquals(1, unauthorized)
        assertEquals(listOf(1_000L, 1_000L), waits)
    }

    @Test fun aResumedConnectionProvedByStayingOpenDropsLikeALiveOne() {
        val socket = socket()
        val next = afterADeadResume(socket)
        now += MattermostSocket.PROVE_MS
        next.drop()
        assertEquals(1, unauthorized)
        assertEquals(listOf(1_000L, 1_000L), waits)
    }

    @Test fun aFreshConnectionThatDropsBeforeHelloIsCheckedForARejectedToken() {
        val socket = socket()
        socket.connect()
        opened.single().apply { open(); drop() }
        assertEquals(1, unauthorized)
    }

    @Test fun anUpgradeRefusedWith401IsCheckedAndTriedAgainWithGrowingWaits() {
        val socket = socket()
        socket.connect()
        repeat(3) { opened.last().refuse(401) }
        assertEquals("the client checks the session each time", 3, unauthorized)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), waits)
        opened.last().apply { open(); hello("c1") }
        assertEquals(SocketState.Connected, socket.state.value)
    }

    @Test fun aSessionThatIsOverEndsTheTries() {
        val socket = socket()
        waiting = CompletableDeferred()
        socket.connect()
        opened.single().refuse(401)
        assertEquals(1, unauthorized)
        // The client found the session over, which stops the repository and its socket.
        socket.disconnect()
        waiting?.complete(Unit)
        socket.kick()
        assertEquals("no attempt after it", 1, opened.size)
        assertEquals(SocketState.Disconnected, socket.state.value)
    }

    // Mattermost closes the connection instead (the test above); a server that does reply FAIL is heard too.
    @Test fun aFailReplyToTheChallengeOnAResumedConnectionIsARejectedToken() {
        val socket = socket()
        val again = resumed(socket)
        again.open()
        again.listener.onMessage(again, """{"status":"FAIL","seq_reply":${again.challengeSeq()}}""")
        assertEquals(1, unauthorized)
    }

    @Test fun theRule() {
        assertTrue(MattermostSocket.attemptLive(resuming = false, opened = true, gotHello = true))
        assertTrue(MattermostSocket.attemptLive(resuming = true, opened = true, gotHello = false))
        assertFalse(MattermostSocket.attemptLive(resuming = false, opened = true, gotHello = false))
        assertFalse(MattermostSocket.attemptLive(resuming = true, opened = false, gotHello = false))
    }

    @Test fun theRuleForProof() {
        val ten = MattermostSocket.PROVE_MS
        // A fresh attempt proves itself by hello only.
        assertTrue(MattermostSocket.attemptProved(resuming = false, opened = true, gotHello = true, heard = true, openMs = 0))
        assertFalse(MattermostSocket.attemptProved(resuming = false, opened = true, gotHello = false, heard = true, openMs = ten))
        // A resumed one by any frame, or by staying open 10 s.
        assertTrue(MattermostSocket.attemptProved(resuming = true, opened = true, gotHello = false, heard = true, openMs = 0))
        assertTrue(MattermostSocket.attemptProved(resuming = true, opened = true, gotHello = false, heard = false, openMs = ten))
        assertFalse(MattermostSocket.attemptProved(resuming = true, opened = true, gotHello = false, heard = false, openMs = ten - 1))
        assertFalse(MattermostSocket.attemptProved(resuming = true, opened = false, gotHello = false, heard = false, openMs = ten))
    }
}
