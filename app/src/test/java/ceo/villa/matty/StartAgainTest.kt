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
 * A start whose reads failed is tried again by the same repository: at once on the socket's hello,
 * on coming to the front once the first wait has passed since the last try, and while Matty is in
 * front after a wait that grows. The page keeps the failure's words between tries, and a failure
 * the person must act on ends the tries.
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
    /** While set, /users/me waits for it in place of [hold], so a test can let it go first. */
    @Volatile private var holdMe: CountDownLatch? = null
    /** Each try of the start asks /users/me once. */
    private val tries = AtomicInteger()
    private val inFlight = AtomicInteger()
    private val mostAtOnce = AtomicInteger()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val isMe = path.endsWith("/users/me")
        // In flight before it is counted: a counted /users/me that is not in flight has ended.
        if (isMe) {
            mostAtOnce.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
            tries.incrementAndGet()
        }
        try {
            (holdMe?.takeIf { isMe } ?: hold)?.let { latch -> holding.countDown(); latch.await(10, TimeUnit.SECONDS) }
            down?.let { throw it() }
            val (code, body) = refuse?.let { (status, id) -> status to """{"id":"$id","message":"Refused here","status_code":$status}""" } ?: (200 to when {
                isMe -> MattermostJson.encodeToString(User.serializer(), User("u-alice", "alice", firstName = "Alice"))
                path.endsWith("/config/client") -> """{"SiteName":"Chat"}"""
                path.endsWith("/users/me/teams") || path.endsWith("/users/me/preferences") -> "[]"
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

    /** The repository's clock for the start, in milliseconds: it moves when the test says so. */
    @Volatile private var now = 100_000L

    /** Each wait the repository asks for, in virtual time: it passes when the test says so. */
    private val waits = Channel<Pair<Long, CompletableDeferred<Unit>>>(Channel.UNLIMITED)

    private fun repo(inFront: Boolean): ChatRepository {
        val client = MattermostClient(base, "token", http)
        val server = SavedServer(id = "s", url = base, name = "Chat", userId = "u-alice", username = "alice", sealedToken = "")
        return ChatRepository(
            server, client, MattermostSocket(client, http, scope), settings, scope,
            startWait = { ms -> val passed = CompletableDeferred<Unit>(); waits.send(ms to passed); passed.await() },
            startClock = { now },
        ).also { it.appInForeground = inFront }
    }

    private fun ChatRepository.begin(): Job = scope.launch { startUntilReady() }

    private fun hello() = WsEvent("hello", JsonObject(emptyMap()), JsonObject(emptyMap()), 0)

    private suspend fun until(what: String, check: () -> Boolean) {
        withTimeout(10_000) { while (!check()) delay(5) }
        assertTrue(what, check())
    }

    /**
     * Waits until [n] tries have asked /users/me and [asking] of them are still asking, then checks
     * the count. A try fails on the first of its reads that fails, which may come before its
     * /users/me reaches the server, so the count can lag behind the wait that follows the failure.
     * Fails at once on a count above [n], and after 10 s on one that never comes.
     */
    private suspend fun tried(n: Int, what: String = "tries", asking: Int = 0) {
        withTimeoutOrNull(10_000) { while (tries.get() < n || inFlight.get() != asking) delay(5) }
        assertEquals(what, n, tries.get())
        assertEquals("$what: /users/me still asking", asking, inFlight.get())
    }

    /** The wait asked for next, and the means to let it pass. */
    private suspend fun nextWait(): Pair<Long, CompletableDeferred<Unit>> = withTimeout(10_000) { waits.receive() }

    /** Whether a wait is asked for within a moment: none is, when the repository waits only for a trigger. */
    private suspend fun noWait() = assertNull(withTimeoutOrNull(300) { waits.receive() })

    /** Lets whatever is under way finish (real time): no try comes without a trigger. */
    private suspend fun settle() = delay(300)

    private val unreachable = "Couldn't reach Chat. Check your connection."

    @After fun stop() { hold?.countDown(); holdMe?.countDown(); scope.cancel() }

    @Test
    fun aStartThatFailedOpensTheChatOnceTheServerAnswersAgain() = runBlocking {
        // In the background: only the socket's hello brings the next try.
        val r = repo(inFront = false)
        r.begin()
        until("the page says the server can't be reached") { r.fatalError.value == unreachable }
        tried(1)
        assertFalse(r.ready.value)
        down = null
        r.handle(hello())
        until("the same repository is ready, without Try again") { r.ready.value }
        // The start sets ready, then clears the words: wait for both.
        until("the failure's words are gone") { r.fatalError.value == null }
        assertEquals("u-alice", r.me.value?.id)
        tried(2)
    }

    @Test
    fun aStartThatFailedOpensTheChatAfterTheWaitWhileInFront() = runBlocking {
        val r = repo(inFront = true)
        r.begin()
        val (ms, passed) = nextWait()
        assertEquals(2_000L, ms)
        assertEquals(unreachable, r.fatalError.value)
        tried(1)
        down = null
        passed.complete(Unit)
        until("ready after the wait") { r.ready.value }
        until("the failure's words are gone") { r.fatalError.value == null }
        tried(2)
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
            // A 401 without Mattermost's own words comes from something in front of the server.
            ApiException(401, null, "HTTP 401") to true,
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
            tried(n + 1)
            passed.complete(Unit)
        }
        // The seventh wait is under way and does not pass: nothing is tried without a trigger.
        val (ms, _) = nextWait()
        assertEquals(30_000L, ms)
        settle()
        tried(7)
        // Coming to the front once the first wait has passed since the last try: a try at once,
        // and the waits start again from 2 s.
        now += 2_000
        r.tryStartAgain(front = true)
        val (again, _) = nextWait()
        assertEquals(2_000L, again)
        tried(8)
        // A hello: a try at once, the waits go on from there.
        r.handle(hello())
        assertEquals(4_000L, nextWait().first)
        tried(9)
        assertFalse(r.ready.value)
        assertEquals(unreachable, r.fatalError.value)
    }

    @Test
    fun inTheBackgroundOnlyAHelloOrComingToTheFrontTriesAgain() = runBlocking {
        val r = repo(inFront = false)
        r.begin()
        until("the first try failed") { r.fatalError.value == unreachable }
        noWait()
        tried(1)
        r.handle(hello())
        until("a try at once on the hello") { tries.get() == 2 }
        noWait()
        tried(2)
        // Matty comes to the front 2 s after that try: a try at once, then the waits while in front.
        now += 2_000
        r.appInForeground = true
        r.tryStartAgain(front = true)
        val (ms, passed) = nextWait()
        assertEquals(2_000L, ms)
        tried(3)
        // Gone to the background before the wait is over: when it is, nothing is tried.
        r.appInForeground = false
        passed.complete(Unit)
        settle()
        noWait()
        tried(3)
        assertEquals(unreachable, r.fatalError.value)
    }

    @Test
    fun anOfflineLaunchMakesOneTryThenTheWaits() = runBlocking {
        // Matty starts and comes to the front while the first try is under way.
        val r = repo(inFront = true)
        val latch = CountDownLatch(1)
        hold = latch
        r.begin()
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        r.tryStartAgain(front = true)
        settle()
        hold = null
        latch.countDown()
        val (first, passed) = nextWait()
        assertEquals(2_000L, first)
        settle()
        tried(1, "coming to the front adds no try to the one under way")
        assertEquals(unreachable, r.fatalError.value)
        passed.complete(Unit)
        val (second, passedAgain) = nextWait()
        assertEquals(4_000L, second)
        tried(2)
        passedAgain.complete(Unit)
        assertEquals(8_000L, nextWait().first)
        tried(3)
        assertEquals(1, mostAtOnce.get())
    }

    @Test
    fun comingToTheFrontSoonAfterATryWaitsOutTheFirstWait() = runBlocking {
        // The try failed in the background, where no wait runs.
        val r = repo(inFront = false)
        r.begin()
        until("the first try failed") { r.fatalError.value == unreachable }
        noWait()
        // Matty comes to the front 1 s later: the next try comes 2 s after the last one, not at once.
        now += 1_000
        r.appInForeground = true
        r.tryStartAgain(front = true)
        val (ms, passed) = nextWait()
        assertEquals(1_000L, ms)
        settle()
        tried(1)
        passed.complete(Unit)
        // That try fails too, and the waits go on from the second, 4 s.
        assertEquals(4_000L, nextWait().first)
        tried(2)
    }

    @Test
    fun theFirstWaitIsCountedFromTheEndOfASlowTry() = runBlocking {
        // A try in the background that takes 5 s to fail.
        val r = repo(inFront = false)
        val latch = CountDownLatch(1)
        hold = latch
        r.begin()
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        now += 5_000
        hold = null
        latch.countDown()
        until("the slow try failed") { r.fatalError.value == unreachable }
        noWait()
        // Matty comes to the front 1 s after the try ended: the next try comes 2 s after its end.
        now += 1_000
        r.appInForeground = true
        r.tryStartAgain(front = true)
        val (ms, passed) = nextWait()
        assertEquals(1_000L, ms)
        settle()
        tried(1, "no try at once")
        passed.complete(Unit)
        assertEquals(4_000L, nextWait().first)
        tried(2)
        assertEquals(1, mostAtOnce.get())
    }

    @Test
    fun comingToTheFrontDuringTheWaitsKeepsTheFirstWaitAfterTheLastTry() = runBlocking {
        val r = repo(inFront = true)
        r.begin()
        val (first, passed) = nextWait()
        assertEquals(2_000L, first)
        tried(1)
        passed.complete(Unit)
        assertEquals(4_000L, nextWait().first)
        tried(2)
        // Back in front 0.5 s after the second try: the next try comes 2 s after it.
        now += 500
        r.tryStartAgain(front = true)
        val (rest, restPassed) = nextWait()
        assertEquals(1_500L, rest)
        settle()
        tried(2)
        restPassed.complete(Unit)
        assertEquals(4_000L, nextWait().first)
        tried(3)
        // A hello still tries at once, and the waits go on from there.
        r.handle(hello())
        assertEquals(8_000L, nextWait().first)
        tried(4)
        assertEquals(1, mostAtOnce.get())
    }

    @Test
    fun aTriggerDuringATryGivesOneMoreTryAfterItNeverTwoAtOnce() = runBlocking {
        val r = repo(inFront = false)
        val latch = CountDownLatch(1)
        val meLatch = CountDownLatch(1)
        hold = latch
        holdMe = meLatch
        r.begin()
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        r.handle(hello())
        r.handle(hello())
        r.tryStartAgain()
        settle()
        tried(1, "nothing more while a try is under way", asking = 1)
        // A failed try's other reads end on their own, after the next try may have begun. The
        // try's /users/me is let go first and fails it, so the two tries' /users/me never meet by chance.
        holdMe = null
        meLatch.countDown()
        until("the try's /users/me failed it") { r.fatalError.value == unreachable }
        latch.countDown()
        until("one more try after the one under way") { tries.get() == 2 }
        settle()
        noWait()
        tried(2)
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
        tried(3)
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
            tried(1, "$status $id: not tried again")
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
        tried(2)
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
            tried(1)
        }
    }

    @Test
    fun aScopeThatEndsStopsTheTriesAndSetsNothing() = runBlocking {
        val r = repo(inFront = true)
        val latch = CountDownLatch(1)
        hold = latch
        val job = r.begin()
        assertTrue(holding.await(10, TimeUnit.SECONDS))
        tried(1, "the try under way asks /users/me", asking = 1)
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
        tried(1)
    }

    // ---- which team it opens with ----------------------------------------------------------------

    /** The start on a server with the teams [mine], after [lastTeam] and [lastChannel] were open last; [answer] comes before the usual answers. */
    private fun started(lastTeam: String = "", lastChannel: String = "", mine: List<String> = listOf("t1", "t2"), answer: FakeMattermost.(Asked) -> Reply? = { null }, check: (FakeMattermost) -> Unit) {
        val server = FakeMattermost(lastTeamId = lastTeam, lastChannelId = lastChannel, startWait = { error("a start that needs no second try") }) { a ->
            answer(a) ?: when {
                a.path == "/users/me" -> ok("""{"id":"u-me","username":"me"}""")
                a.path == "/users/me/teams" -> ok(mine.joinToString(",", "[", "]") { """{"id":"$it","display_name":"$it"}""" })
                a.path == "/users/me/preferences" || "/channels/members" in a.path -> ok("[]")
                a.path.endsWith("/channels") -> a.path.split('/')[4].let { ok("""[{"id":"c-$it","team_id":"$it","type":"O","name":"town-square"},{"id":"dm","team_id":"","type":"D","name":"u-me__u-bob"}]""") }
                else -> null
            }
        }
        try {
            runBlocking { withTimeout(10_000) { server.repo.startUntilReady() } }
            assertNull(server.repo.fatalError.value)
            assertTrue(server.repo.ready.value)
            check(server)
        } finally { server.close() }
    }

    /** How often each team's channels were asked for, by its id. */
    private fun FakeMattermost.teamsRead() = asked.toList().filter { it.path.endsWith("/channels") }.groupingBy { it.path.split('/')[4] }.eachCount()

    @Test
    fun theTeamOpenLastIsAskedForWithTheFirstRequests() {
        val early = CountDownLatch(1)
        started("t2", "c-t2", answer = { a ->
            if (a.path == "/users/me/teams/t2/channels") early.countDown()
            // The teams are known only once its channels were asked for.
            if (a.path == "/users/me/teams") assertTrue("asked for at once", early.await(5, TimeUnit.SECONDS))
            null
        }) { server ->
            assertEquals("t2", server.repo.currentTeamId.value)
            assertEquals("none is read twice", mapOf("t1" to 1, "t2" to 1), server.teamsRead())
            assertEquals(setOf("c-t1", "c-t2", "dm"), server.repo.channels.value.keys)
        }
    }

    @Test
    fun aTeamWhoseEarlyReadFailedIsReadWithTheOthers() {
        val tries = AtomicInteger()
        started("t2", "c-t2", mine = listOf("t2"), answer = { a ->
            if (a.path == "/users/me/teams/t2/channels" && tries.incrementAndGet() == 1) throw IOException("one request that got lost") else null
        }) { server ->
            assertEquals(2, tries.get())
            assertEquals("t2", server.repo.currentTeamId.value)
            assertEquals(setOf("c-t2", "dm"), server.repo.channels.value.keys)
        }
    }

    @Test
    fun ofATeamTheReaderIsNoLongerInNothingStays() {
        // The server refuses it, or still answers: an archived one, or to an admin.
        for (refuses in listOf(true, false)) started("gone", "c-gone", answer = { a -> if (refuses && "/teams/gone/" in a.path) refused(403, "No") else null }) { server ->
            assertEquals("the first of the others", "t1", server.repo.currentTeamId.value)
            assertEquals(setOf("c-t1", "c-t2", "dm"), server.repo.channels.value.keys)
            assertFalse("gone" in server.repo.categories.value)
        }
    }

    @Test
    fun theStartDoesntWaitForATeamTheReaderIsNoLongerIn() {
        val late = CountDownLatch(1)
        try {
            started("gone", "c-gone", answer = { a -> if ("/teams/gone/" in a.path) late.await(30, TimeUnit.SECONDS); null }) { server ->
                assertEquals("t1", server.repo.currentTeamId.value)
                late.countDown()
                runBlocking { settle() }
                assertEquals("its answers come too late for anything", setOf("c-t1", "c-t2", "dm"), server.repo.channels.value.keys)
                assertFalse("gone" in server.repo.categories.value)
            }
        } finally { late.countDown() }
    }

    @Test
    fun aTryDoesntWaitForTheTeamTheLastOneAskedFor() {
        val tries = AtomicInteger()
        val reads = AtomicInteger()
        val asked = CountDownLatch(1)
        val late = CountDownLatch(1)
        val server = FakeMattermost(lastTeamId = "t2", lastChannelId = "c-t2") { a ->
            when {
                a.path == "/users/me" -> {
                    if (tries.incrementAndGet() == 1) { asked.await(5, TimeUnit.SECONDS); throw IOException("one request that got lost") }
                    ok("""{"id":"u-me","username":"me"}""")
                }
                a.path == "/users/me/teams" -> ok("""[{"id":"t2","display_name":"t2"}]""")
                a.path == "/users/me/teams/t2/channels" -> {
                    // The first answer hangs until the test is over.
                    if (reads.incrementAndGet() == 1) { asked.countDown(); late.await(30, TimeUnit.SECONDS) }
                    ok("""[{"id":"c-t2","team_id":"t2","type":"O","name":"town-square"}]""")
                }
                a.path == "/users/me/preferences" || "/channels/members" in a.path -> ok("[]")
                else -> null
            }
        }
        try {
            runBlocking {
                // In the background: only the socket's hello brings the next try.
                server.repo.appInForeground = false
                server.scope.launch { server.repo.startUntilReady() }
                until("the first try failed") { server.repo.fatalError.value != null }
                server.repo.handle(hello())
                until("ready with the first answer still on its way") { server.repo.ready.value }
                assertEquals(2, tries.get())
                assertEquals(2, reads.get())
                assertEquals(setOf("c-t2"), server.repo.channels.value.keys)
            }
        } finally { late.countDown(); server.close() }
    }

    @Test
    fun withNoTeamSavedNoneIsAskedForEarly() = started { server ->
        val paths = server.asked.toList().map { it.path }
        assertTrue(paths.indexOfFirst { it.endsWith("/channels") } > paths.indexOf("/users/me/teams"))
        assertEquals(mapOf("t1" to 1, "t2" to 1), server.teamsRead())
        assertEquals("the first one, where nothing was open yet", "t1", server.repo.currentTeamId.value)
    }

    @Test
    fun whereADirectMessageWasOpenLastTheirListIsShownAgain() = started(lastChannel = "dm") { server ->
        assertNull(server.repo.currentTeamId.value)
        assertEquals("the teams are all there", setOf("c-t1", "c-t2", "dm"), server.repo.channels.value.keys)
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
