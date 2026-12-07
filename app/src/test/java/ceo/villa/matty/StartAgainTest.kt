package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.ApiError
import ceo.villa.matty.data.api.ApiException
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.net.NetErrors
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.startTriedAgain
import ceo.villa.matty.data.repo.startWaitMs
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.TwoFactor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLHandshakeException

/**
 * A start whose reads failed is tried again by the same repository: at once on the socket's hello
 * and on coming to the front, and while Matty is in front after a wait that grows. The page keeps
 * the failure's words between tries, and a failure the person must act on ends the tries.
 */
class StartAgainTest {
    private val base = "https://chat.example.test"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    /** What every request meets while set: thrown, as a network that can't reach the server. */
    @Volatile private var down: (() -> Throwable)? = { ConnectException("Connection refused") }
    /** While set, every request is answered with this status and Mattermost's error body. */
    @Volatile private var refuse: Pair<Int, String>? = null
    /** While set, every request waits for it before it is answered: a try under way. */
    @Volatile private var hold: CountDownLatch? = null
    @Volatile private var holding = CountDownLatch(1)
    /** Each try of the start asks /users/me once. */
    private val tries = AtomicInteger()
    private val inFlight = AtomicInteger()
    private val mostAtOnce = AtomicInteger()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val isMe = path.endsWith("/users/me")
        if (isMe) {
            tries.incrementAndGet()
            mostAtOnce.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
        }
        try {
            hold?.let { latch -> holding.countDown(); latch.await(10, TimeUnit.SECONDS) }
            down?.let { throw it() }
            val (code, body) = refuse?.let { (status, id) -> status to """{"id":"$id","message":"Refused here","status_code":$status}""" } ?: (200 to when {
                isMe -> MattermostJson.encodeToString(User.serializer(), User("u-alice", "alice", firstName = "Alice"))
                path.endsWith("/config/client") -> """{"SiteName":"Chat"}"""
                path.endsWith("/users/me/teams") || path.endsWith("/users/me/preferences") || path.endsWith("/users/me/teams/unread") -> "[]"
                path.endsWith("/plugins/webapp") || path.endsWith("/users/status/ids") -> "[]"
                else -> "{}"
            })
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message(if (code == 200) "OK" else "Refused")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        } finally {
            if (isMe) inFlight.decrementAndGet()
        }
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

    private val settings = AppSettings(object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs
    })

    /** Each wait the repository asks for, in virtual time: it passes when the test says so. */
    private val waits = Channel<Pair<Long, CompletableDeferred<Unit>>>(Channel.UNLIMITED)

    private fun repo(inFront: Boolean): ChatRepository {
        val client = MattermostClient(base, "token", http)
        val server = SavedServer(id = "s", url = base, name = "Chat", userId = "u-alice", username = "alice", sealedToken = "")
        return ChatRepository(
            server, client, MattermostSocket(client, http, scope), settings, scope,
            startWait = { ms -> val passed = CompletableDeferred<Unit>(); waits.send(ms to passed); passed.await() },
        ).also { it.appInForeground = inFront }
    }

    private fun ChatRepository.begin(): Job = scope.launch { startUntilReady() }

    private fun hello() = WsEvent("hello", JsonObject(emptyMap()), JsonObject(emptyMap()), 0)

    private suspend fun until(what: String, check: () -> Boolean) {
        withTimeout(10_000) { while (!check()) delay(5) }
        assertTrue(what, check())
    }

    /** The wait asked for next, and the means to let it pass. */
    private suspend fun nextWait(): Pair<Long, CompletableDeferred<Unit>> = withTimeout(10_000) { waits.receive() }

    /** Whether a wait is asked for within a moment: none is, when the repository waits only for a trigger. */
    private suspend fun noWait() = assertNull(withTimeoutOrNull(300) { waits.receive() })

    /** Lets whatever is under way finish (real time): no try comes without a trigger. */
    private suspend fun settle() = delay(300)

    private val unreachable = "Couldn't reach Chat. Check your connection."

    @After fun stop() { hold?.countDown(); scope.cancel() }

    @Test
    fun aStartThatFailedOpensTheChatOnceTheServerAnswersAgain() = runBlocking {
        // In the background: only the socket's hello brings the next try.
        val r = repo(inFront = false)
        r.begin()
        until("the page says the server can't be reached") { r.fatalError.value == unreachable }
        assertFalse(r.ready.value)
        down = null
        r.handle(hello())
        until("the same repository is ready, without Try again") { r.ready.value }
        assertNull(r.fatalError.value)
        assertEquals("u-alice", r.me.value?.id)
        assertEquals(2, tries.get())
    }

    @Test
    fun aStartThatFailedOpensTheChatAfterTheWaitWhileInFront() = runBlocking {
        val r = repo(inFront = true)
        r.begin()
        val (ms, passed) = nextWait()
        assertEquals(2_000L, ms)
        assertEquals(unreachable, r.fatalError.value)
        assertEquals(1, tries.get())
        down = null
        passed.complete(Unit)
        until("ready after the wait") { r.ready.value }
        assertNull(r.fatalError.value)
        assertEquals(2, tries.get())
    }

    @Test
    fun whatIsTriedAgain() {
        fun refused(status: Int, id: String = "api.x") = ApiException(status, ApiError(id, "Refused here", status), "Refused here")
        val table = listOf(
            ConnectException("Connection refused") to true,
            UnknownHostException("chat.example.test") to true,
            SocketTimeoutException("timeout") to true,
            IOException("unexpected end of stream") to true,
            kotlinx.coroutines.CancellationException("timed out") to true,
            SSLHandshakeException("Trust anchor for certification path not found.").apply { initCause(CertPathValidatorException("untrusted")) } to true,
            kotlinx.serialization.SerializationException("not JSON") to true,
            refused(408) to true,
            refused(429) to true,
            refused(500) to true,
            refused(502) to true,
            refused(503) to true,
            refused(504) to true,
            refused(400) to false,
            refused(401) to false,
            refused(403) to false,
            refused(404) to false,
            refused(403, TwoFactor.REQUIRED_ID) to false,
        )
        table.forEach { (failure, again) -> assertEquals("$failure", again, startTriedAgain(failure)) }
    }

    @Test
    fun theWaitsGrowAndStartAgainFromTheFirstOnComingToTheFront() = runBlocking {
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L, 30_000L), (1..7).map { startWaitMs(it) })
        val r = repo(inFront = true)
        r.begin()
        for ((n, expected) in listOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L).withIndex()) {
            val (ms, passed) = nextWait()
            assertEquals(expected, ms)
            assertEquals(n + 1, tries.get())
            passed.complete(Unit)
        }
        // The seventh wait is under way and does not pass: nothing is tried without a trigger.
        val (ms, _) = nextWait()
        assertEquals(30_000L, ms)
        settle()
        assertEquals(7, tries.get())
        // Coming to the front: a try at once, and the waits start again from 2 s.
        r.tryStartAgain(front = true)
        val (again, _) = nextWait()
        assertEquals(2_000L, again)
        assertEquals(8, tries.get())
        // A hello: a try at once, the waits go on from there.
        r.handle(hello())
        assertEquals(4_000L, nextWait().first)
        assertEquals(9, tries.get())
        assertFalse(r.ready.value)
        assertEquals(unreachable, r.fatalError.value)
    }

    @Test
    fun inTheBackgroundOnlyAHelloOrComingToTheFrontTriesAgain() = runBlocking {
        val r = repo(inFront = false)
        r.begin()
        until("the first try failed") { r.fatalError.value == unreachable }
        noWait()
        assertEquals(1, tries.get())
        r.handle(hello())
        until("a try at once on the hello") { tries.get() == 2 }
        noWait()
        assertEquals(2, tries.get())
        // Matty comes to the front: a try at once, then the waits while in front.
        r.appInForeground = true
        r.tryStartAgain(front = true)
        val (ms, passed) = nextWait()
        assertEquals(2_000L, ms)
        assertEquals(3, tries.get())
        // Gone to the background before the wait is over: when it is, nothing is tried.
        r.appInForeground = false
        passed.complete(Unit)
        settle()
        noWait()
        assertEquals(3, tries.get())
        assertEquals(unreachable, r.fatalError.value)
    }

    @Test
    fun aTriggerDuringATryGivesOneMoreTryAfterItNeverTwoAtOnce() = runBlocking {
        val r = repo(inFront = false)
        val latch = CountDownLatch(1)
        hold = latch
        r.begin()
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        r.handle(hello())
        r.handle(hello())
        r.tryStartAgain()
        settle()
        assertEquals("nothing more while a try is under way", 1, tries.get())
        latch.countDown()
        until("one more try after the one under way") { tries.get() == 2 }
        settle()
        noWait()
        assertEquals(2, tries.get())
        assertEquals(1, mostAtOnce.get())
        assertEquals(unreachable, r.fatalError.value)
        // A trigger during a try that succeeds: the chat opens, and nothing more is tried.
        val again = CountDownLatch(1)
        holding = CountDownLatch(1)
        hold = again
        r.handle(hello())
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        down = null
        r.handle(hello())
        again.countDown()
        until("ready") { r.ready.value }
        settle()
        assertEquals(3, tries.get())
        assertEquals(1, mostAtOnce.get())
    }

    @Test
    fun aFailureThePersonMustActOnEndsTheTries() = runBlocking {
        down = null
        for ((status, id, words) in listOf(
            Triple(403, TwoFactor.REQUIRED_ID, TwoFactor.SET_UP_ON_WEB),
            Triple(403, "api.context.permissions.app_error", "Refused here"),
            Triple(404, "api.x", "Refused here"),
            Triple(400, "api.x", "Refused here"),
        )) {
            tries.set(0)
            refuse = status to id
            val r = repo(inFront = true)
            r.begin()
            until("$status $id: its words on the page") { r.fatalError.value == words }
            noWait()
            r.handle(hello())
            r.tryStartAgain(front = true)
            settle()
            assertEquals("$status $id: not tried again", 1, tries.get())
            assertFalse(r.ready.value)
        }
    }

    @Test
    fun aServerThatIsBusyOrAnUntrustedCertificateIsTriedAgainWithItsWords() = runBlocking {
        down = null
        refuse = 503 to "api.x"
        val r = repo(inFront = true)
        r.begin()
        val (ms, passed) = nextWait()
        assertEquals(2_000L, ms)
        assertEquals("Refused here", r.fatalError.value)
        // The next try fails another way: the page shows its words.
        refuse = null
        down = { SSLHandshakeException("Trust anchor for certification path not found.").apply { initCause(CertPathValidatorException("untrusted")) } }
        passed.complete(Unit)
        assertEquals(4_000L, nextWait().first)
        assertEquals(NetErrors.UNTRUSTED_CERT, r.fatalError.value)
        assertEquals(2, tries.get())
    }

    @Test
    fun aRequestThatTimesOutIsAFailureLikeAnyOther() = runBlocking {
        for (timeout in listOf<() -> Throwable>({ SocketTimeoutException("timeout") }, { kotlinx.coroutines.CancellationException("timed out") })) {
            tries.set(0)
            down = timeout
            val r = repo(inFront = true)
            r.begin()
            val (ms, _) = nextWait()
            assertEquals(2_000L, ms)
            assertEquals(unreachable, r.fatalError.value)
            assertEquals(1, tries.get())
        }
    }

    @Test
    fun aScopeThatEndsStopsTheTriesAndSetsNothing() = runBlocking {
        val r = repo(inFront = true)
        val latch = CountDownLatch(1)
        hold = latch
        val job = r.begin()
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        // Signed out (or switched, or Try again built a new session) while a try is under way.
        scope.cancel()
        withTimeout(10_000) { job.join() }
        latch.countDown()
        settle()
        assertNull("nothing on a repository that has ended", r.fatalError.value)
        assertFalse(r.ready.value)
        r.handle(hello())
        r.tryStartAgain(front = true)
        settle()
        noWait()
        assertEquals(1, tries.get())
    }

    @Test
    fun comingToTheFrontAsksForTheStartAgain() {
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        val front = app.substringAfter("fun onForeground(fg: Boolean) {").substringBefore("\n    }\n")
        val inFront = front.substringAfter("if (fg) {")
        assertTrue("onForeground asks the live repository to try its start again", inFront.contains("repo.tryStartAgain(front = true)"))
        assertTrue(inFront.indexOf("repo.tryStartAgain(front = true)") < inFront.indexOf("}"))
        assertTrue(front.indexOf("repo.appInForeground = fg") < front.indexOf("repo.tryStartAgain(front = true)"))
        val repo = File("src/main/java/ceo/villa/matty/data/repo/ChatRepository.kt").readText()
        assertTrue("the start runs until it is ready", repo.contains("scope.launch { startUntilReady() }"))
        assertTrue("the socket's hello asks for it", repo.contains("\"hello\" -> tryStartAgain()"))
    }
}
