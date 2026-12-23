package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.SocketState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * A server that shuts down says so with a close frame. OkHttp hears nothing more after it and
 * doesn't call the connection closed until the app has closed it too, so Matty does that at once:
 * it would think itself connected until its pings failed, most of a minute later. Over a real
 * connection to a server of the test's own.
 */
class SocketCloseTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    @Volatile private var there: Socket? = null

    @After fun stop() {
        scope.cancel()
        there?.close()
        server.close()
    }

    private fun frame(first: Int, payload: ByteArray) = byteArrayOf(first.toByte(), payload.size.toByte()) + payload

    @Test fun aCloseFrameFromTheServerIsADropAtOnce() {
        val say = java.util.concurrent.CountDownLatch(1)
        thread(isDaemon = true) {
            val s = server.accept().also { there = it }
            val lines = s.getInputStream().bufferedReader()
            var key = ""
            while (true) {
                val line = lines.readLine()
                if (line.isNullOrEmpty()) break
                if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) key = line.substringAfter(":").trim()
            }
            val accept = (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeUtf8().sha1().base64()
            val out = s.getOutputStream()
            out.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".toByteArray())
            out.write(frame(0x81, """{"event":"hello","data":{"connection_id":"c1"},"broadcast":{},"seq":0}""".toByteArray()))
            out.flush()
            say.await()
            // "Going away" (1001). The connection under it stays up, as it does behind some proxies.
            out.write(frame(0x88, byteArrayOf(0x03, 0xE9.toByte())))
            out.flush()
        }
        var now = 0L
        val client = MattermostClient("http://127.0.0.1:${server.localPort}", "token", OkHttpClient())
        val socket = MattermostSocket(client, OkHttpClient(), scope, clock = { now }, pause = { awaitCancellation() })
        runBlocking {
            socket.connect()
            withTimeout(10_000) { socket.state.first { it == SocketState.Connected } }
            say.countDown()
            withTimeout(5_000) { socket.state.first { it == SocketState.Disconnected } }
        }
        assertEquals(SocketState.Disconnected, socket.state.value)
        socket.disconnect()
    }
}
