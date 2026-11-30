package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * A server on 127.0.0.1 that answers as a test tells it to, and keeps every request it was sent:
 * the plugin's routes faked to the shapes its contract gives, with nothing leaving the machine.
 */
class FakePluginServer(private val answer: (Asked) -> Answer) : AutoCloseable {
    /** One request: its method, its path with the query, its headers (names in lower case) and its body. */
    class Asked(val method: String, val target: String, val headers: Map<String, String>, val body: String) {
        val path get() = target.substringBefore('?')
        fun header(name: String): String? = headers[name.lowercase()]
    }

    /** What to send back. */
    class Answer(val status: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap()) {
        constructor(status: Int, body: String, headers: Map<String, String> = mapOf("Content-Type" to "application/json")) :
            this(status, body.toByteArray(), headers)
    }

    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val asked = CopyOnWriteArrayList<Asked>()
    val port get() = socket.localPort
    val origin get() = "http://127.0.0.1:$port"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val s = runCatching { socket.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { serve(s) }
            }
        }
    }

    /** A client of this server as the app has one (plain http is the debug build's local exception), at [path] under it. */
    fun client(path: String = "", token: String = "tok-alice"): MattermostClient =
        MattermostClient(origin + path, token, OkHttpClient())

    private fun serve(s: Socket) = s.use {
        runCatching {
            val input = s.getInputStream().buffered()
            val head = readHead(input) ?: return@runCatching
            val lines = head.split("\r\n").filter { it.isNotEmpty() }
            val (method, target) = lines.first().split(' ').let { it[0] to it[1] }
            val headers = lines.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(length)
            var read = 0
            while (read < length) { val n = input.read(body, read, length - read); if (n < 0) break; read += n }
            val q = Asked(method, target, headers, String(body, 0, read))
            asked += q
            val a = answer(q)
            val out = s.getOutputStream()
            val text = StringBuilder("HTTP/1.1 ${a.status} Answer\r\n")
            a.headers.forEach { (k, v) -> text.append("$k: $v\r\n") }
            text.append("Content-Length: ${a.body.size}\r\nConnection: close\r\n\r\n")
            out.write(text.toString().toByteArray())
            out.write(a.body)
            out.flush()
        }
    }

    private fun readHead(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        var last = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            bytes.write(b)
            last = (last shl 8) or b
            if (last == 0x0d0a0d0a) return bytes.toString(Charsets.ISO_8859_1.name())
        }
    }

    override fun close() = socket.close()
}
