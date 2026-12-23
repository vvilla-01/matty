package ceo.villa.matty

import ceo.villa.matty.data.api.ApiError
import ceo.villa.matty.data.api.ApiException
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.repo.Held
import ceo.villa.matty.data.repo.LOOK_BACK_MS
import ceo.villa.matty.data.repo.Outbox
import ceo.villa.matty.data.repo.OutboxStore
import ceo.villa.matty.data.repo.SendState
import ceo.villa.matty.data.repo.SendTrouble
import ceo.villa.matty.data.repo.UNSENT_BY_ITSELF_MS
import ceo.villa.matty.data.repo.Unsent
import ceo.villa.matty.data.repo.Whereabouts
import ceo.villa.matty.data.repo.lookFrom
import ceo.villa.matty.data.repo.sendTrouble
import ceo.villa.matty.data.repo.unsentWaitMs
import ceo.villa.matty.data.repo.whereIs
import ceo.villa.matty.ui.chat.unsentCountWords
import ceo.villa.matty.ui.chat.unsentPreview
import ceo.villa.matty.ui.chat.unsentWords
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections

/** Messages wait for the connection in the order they were written, and none is posted twice. */
class OutboxTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun stop() = scope.cancel()

    private val store = OutboxStore(null, "s")
    private val sent: MutableList<Unsent> = Collections.synchronizedList(ArrayList())
    private val looked: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val arrived: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val undone: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val refusals: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val states: MutableMap<String, SendState> = Collections.synchronizedMap(HashMap())
    @Volatile private var now = 1_000_000L
    @Volatile private var allowed = true
    /** What sending does; the post by default. */
    @Volatile private var answer: suspend (Unsent) -> Post = { Post(id = "real-" + it.message, message = it.message) }
    @Volatile private var where: suspend (Unsent) -> Whereabouts = { Whereabouts.NotThere }

    private val outbox = Outbox(
        store, scope,
        send = { sent += it; answer(it) },
        find = { u, _ -> looked += u.id; where(u) },
        arrived = { u, p -> arrived += "${u.id} ${p.id}" },
        show = { id, s -> states[id] = s },
        refused = { u, _ -> refusals += u.id },
        unwanted = { undone += it.id },
        mayGo = { allowed },
        now = { now }, serverNow = { now },
        // The next try by itself only comes when a test asks for it.
        wait = { CompletableDeferred<Unit>().await() },
    )

    private fun item(n: Int, channel: String = "c1", at: Long = now) = Unsent("me:$n", channel, "", "m$n", writtenAt = at)

    private fun until(what: String, test: () -> Boolean) = runBlocking {
        withTimeout(10_000) { while (!test()) { yield(); Thread.sleep(2) } }
        what
    }

    private val offline: suspend (Unsent) -> Post = { throw UnknownHostException("chat") }

    @Test fun oneAfterTheOtherInTheOrderTheyWereWritten() {
        answer = offline
        (1..3).forEach { outbox.add(item(it)) }
        until("all wait") { (1..3).all { states["me:$it"] == SendState.Waiting } }
        sent.clear()
        answer = { Post(id = "real-" + it.message) }
        outbox.wake()
        until("sent") { store.items.value.isEmpty() && arrived.size == 3 }
        assertEquals(listOf("m1", "m2", "m3"), sent.map { it.message })
        assertEquals(listOf("me:1 real-m1", "me:2 real-m2", "me:3 real-m3"), arrived.toList())
        assertEquals("one that never left the phone isn't looked for", emptyList<String>(), looked.toList())
    }

    @Test fun aConversationThatWaitsDoesNotHoldUpAnother() {
        answer = { if (it.channelId == "c1") CompletableDeferred<Post>().await() else Post(id = "real") }
        outbox.add(item(1, "c1"))
        outbox.add(item(2, "c2"))
        until("the other one went") { arrived.toList() == listOf("me:2 real") }
        assertEquals(SendState.Sending, states["me:1"])
    }

    @Test fun oneThatMayHaveArrivedIsLookedForBeforeItGoesAgain() {
        answer = { throw SocketTimeoutException("timeout") }
        outbox.add(item(1))
        until("waits") { states["me:1"] == SendState.Waiting }
        assertEquals(now, store["me:1"]!!.triedAt)
        where = { Whereabouts.There(Post(id = "there")) }
        outbox.wake()
        until("found") { arrived.toList() == listOf("me:1 there") }
        assertEquals("sent once only", 1, sent.size)
        assertNull(store["me:1"])
    }

    @Test fun oneThatIsNotThereGoesAgainAsItWas() {
        answer = { throw SocketTimeoutException("timeout") }
        outbox.add(item(1).copy(files = listOf(FileInfo("f1"))))
        until("waits") { states["me:1"] == SendState.Waiting }
        answer = { Post(id = "real") }
        outbox.wake()
        until("sent") { arrived.toList() == listOf("me:1 real") }
        assertEquals(listOf("me:1"), looked.toList())
        assertEquals("the same id and files both times", listOf("me:1" to listOf("f1"), "me:1" to listOf("f1")), sent.map { it.id to it.fileIds })
    }

    @Test fun whenNobodyCanTellThePersonDecides() {
        answer = { throw SocketTimeoutException("timeout") }
        outbox.add(item(1))
        until("waits") { states["me:1"] == SendState.Waiting }
        where = { Whereabouts.Unclear }
        outbox.wake()
        until("held") { store["me:1"]?.held == Held.Unclear && states["me:1"] == SendState.Failed }
        outbox.wake()
        assertEquals("not by itself", 1, sent.size)
        answer = { Post(id = "real") }
        outbox.again("me:1")
        until("sent") { arrived.toList() == listOf("me:1 real") }
        assertEquals(2, sent.size)
    }

    @Test fun nothingIsDecidedWhileTheServerDoesNotAnswer() {
        answer = { throw SocketTimeoutException("timeout") }
        outbox.add(item(1))
        until("waits") { states["me:1"] == SendState.Waiting }
        where = { Whereabouts.NoAnswer }
        outbox.again("me:1")
        until("looked for") { looked.size == 1 && states["me:1"] == SendState.Waiting }
        assertEquals(1, sent.size)
        assertNull(store["me:1"]!!.held)
    }

    @Test fun askingForOneThatWaitsIsNoWordOnOneThatMayBeThere() {
        answer = { throw SocketTimeoutException("timeout") }
        outbox.add(item(1))
        until("waits") { states["me:1"] == SendState.Waiting }
        // Nothing on screen has said yet that it may have been sent: "Try now" can't mean "all the same".
        where = { Whereabouts.Unclear }
        outbox.again("me:1")
        until("the person is asked") { store["me:1"]?.held == Held.Unclear && states["me:1"] == SendState.Failed }
        assertEquals("not posted a second time meanwhile", 1, sent.size)
    }

    @Test fun whatThePersonDecidedStandsUntilTheServerAnswers() {
        answer = { throw SocketTimeoutException("timeout") }
        outbox.add(item(1))
        until("waits") { states["me:1"] == SendState.Waiting }
        where = { Whereabouts.Unclear }
        outbox.wake()
        until("held") { store["me:1"]?.held == Held.Unclear }
        // "Send again", said without a connection.
        where = { Whereabouts.NoAnswer }
        outbox.again("me:1")
        until("looked for in vain") { looked.size == 2 && states["me:1"] == SendState.Waiting }
        where = { Whereabouts.Unclear }
        answer = { Post(id = "real") }
        outbox.wake()
        until("sent without asking again") { arrived.toList() == listOf("me:1 real") }
        assertEquals("the word was for one time", 2, sent.size)
    }

    @Test fun wokenWhileATryIsFailingItGoesAgainAtOnce() {
        val gate = CompletableDeferred<Unit>()
        answer = { if (sent.size == 1) { gate.await(); throw UnknownHostException("chat") } else Post(id = "real") }
        outbox.add(item(1))
        until("on its way") { sent.size == 1 }
        // The connection is back before the try made without it has given up.
        outbox.wake()
        gate.complete(Unit)
        until("sent") { arrived.toList() == listOf("me:1 real") }
        assertEquals(2, sent.size)
    }

    @Test fun aRefusedOneStaysAndTheNextOneGoes() {
        answer = { if (it.message == "m1") throw ApiException(400, ApiError(id = "api.post.too_long", message = "Too long."), "x") else Post(id = "real") }
        outbox.add(item(1))
        outbox.add(item(2))
        until("the next went") { arrived.toList() == listOf("me:2 real") }
        assertEquals(Held.Refused, store["me:1"]!!.held)
        assertEquals("Too long.", store["me:1"]!!.words)
        assertEquals("the server said no: it is not there", 0L, store["me:1"]!!.triedAt)
        assertEquals(SendState.Failed, states["me:1"])
        assertEquals(listOf("me:1"), refusals.toList())
        outbox.wake()
        assertEquals("not again by itself", 2, sent.size)
    }

    @Test fun anErrorOfTheServersOwnMayComeAfterItSavedTheMessage() {
        answer = { throw ApiException(500, ApiError(id = "app.post.save.app_error", message = "x"), "x") }
        outbox.add(item(1))
        until("held") { store["me:1"]?.held == Held.Refused }
        assertEquals(now, store["me:1"]!!.triedAt)
        where = { Whereabouts.There(Post(id = "there")) }
        outbox.again("me:1")
        until("found") { arrived.toList() == listOf("me:1 there") }
        assertEquals(1, sent.size)
    }

    @Test fun aDayOldOneWaitsForAWord() {
        store.add(item(1, at = now - UNSENT_BY_ITSELF_MS - 1))
        var back = 0
        outbox.start { back = it.size }
        until("held") { store["me:1"]?.held == Held.Old }
        assertEquals(1, back)
        assertEquals(0, sent.size)
        outbox.again("me:1")
        until("sent") { arrived.size == 1 }
    }

    @Test fun aDayOldOneThatMayBeThereIsLookedForBeforeItIsCalledNotSent() {
        val old = now
        now += UNSENT_BY_ITSELF_MS + 1
        store.add(item(1, at = old).copy(triedAt = old))
        store.add(item(2, "c2", at = old).copy(triedAt = old))
        where = { if (it.id == "me:1") Whereabouts.There(Post(id = "there")) else Whereabouts.NotThere }
        outbox.start {}
        until("found") { arrived.toList() == listOf("me:1 there") }
        until("the other one is held") { store["me:2"]?.held == Held.Old && states["me:2"] == SendState.Failed }
        assertEquals("known not to be there", 0L, store["me:2"]!!.triedAt)
        assertEquals("nothing that old goes by itself", 0, sent.size)
    }

    @Test fun oneThatWentBeforeIsNotTakenForTheNextOneAfterARestart() {
        // The same word twice in one conversation and once in another, written without a connection.
        answer = offline
        outbox.add(item(1).copy(message = "yes", heard = 5))
        outbox.add(item(2).copy(message = "yes", heard = 5))
        outbox.add(item(3, "c2").copy(message = "yes", heard = 5))
        until("all wait") { (1..3).all { states["me:$it"] == SendState.Waiting } }
        // The first arrives; the app ends while the second is on its way.
        val first = Post(id = "r1", createAt = now, userId = "me", channelId = "c1", message = "yes")
        answer = { if (it.id == "me:1") first else CompletableDeferred<Post>().await() }
        outbox.wake()
        until("the second left") { sent.any { it.id == "me:2" && it.triedAt > 0 } && arrived.size == 1 && sent.last().id != "me:1" }
        // The next run knows only what is kept of it.
        val left = store["me:2"]!!
        assertEquals(Whereabouts.NotThere, whereIs(left, "me", listOf(first), emptySet(), full = false))
        assertEquals("nor does it leave a doubt", Whereabouts.NotThere, whereIs(left.copy(message = "no"), "me", listOf(first), emptySet(), full = false))
        assertEquals("another conversation has nothing to do with it", 5L, store["me:3"]!!.heard)
    }

    @Test fun oneTheSocketToldOfCountsAsGoneBeforeToo() {
        answer = { CompletableDeferred<Post>().await() }
        outbox.add(item(1).copy(heard = 5))
        outbox.add(item(2).copy(heard = 5))
        outbox.arrivedByItself("me:1", Post(id = "r1", createAt = 77, channelId = "c1"))
        assertEquals(77L, store["me:2"]!!.heard)
    }

    @Test fun oneDeletedOnItsWayIsTakenBack() {
        val gate = CompletableDeferred<Post>()
        answer = { gate.await() }
        outbox.add(item(1))
        until("on its way") { sent.size == 1 }
        outbox.remove(listOf("me:1"))
        gate.complete(Post(id = "real"))
        until("undone") { undone.toList() == listOf("real") }
        assertEquals(emptyList<String>(), arrived.toList())
    }

    @Test fun oneTheSocketToldOfFirstArrivesOnce() {
        val gate = CompletableDeferred<Post>()
        answer = { gate.await() }
        outbox.add(item(1))
        until("on its way") { sent.size == 1 }
        outbox.arrivedByItself("me:1", Post(id = "real"))
        assertNull(store["me:1"])
        gate.complete(Post(id = "real"))
        until("settled") { arrived.toList() == listOf("me:1 real") }
        assertEquals(emptyList<String>(), undone.toList())
    }

    @Test fun signingOutUndoesNothing() {
        val gate = CompletableDeferred<Post>()
        answer = { gate.await() }
        outbox.add(item(1))
        until("on its way") { sent.size == 1 }
        store.forget()
        gate.complete(Post(id = "real"))
        Thread.sleep(50)
        assertEquals(emptyList<String>(), undone + arrived)
    }

    @Test fun nothingGoesWhileThisMattyIsTooOldForTheServer() {
        allowed = false
        outbox.add(item(1))
        assertEquals(SendState.Waiting, states["me:1"])
        assertEquals(0, sent.size)
        allowed = true
        outbox.wake()
        until("sent") { arrived.size == 1 }
    }

    // ---- what a failure means ----

    @Test fun onlyAFailureBeforeAConnectionStoodIsSure() {
        for (e in listOf(UnknownHostException("x"), ConnectException("refused"), ApiException(401, null, "x"), ApiException(429, null, "x"), ApiException(302, null, "x")))
            assertEquals("$e", SendTrouble.NotThere, sendTrouble(e))
        for (e in listOf(SocketTimeoutException("x"), IOException("unexpected end of stream"), ApiException(502, null, "x"),
            ApiException(500, ApiError(id = "api.post.deduplicate_create_post.pending"), "x"))) assertEquals("$e", SendTrouble.Unsure, sendTrouble(e))
        for (e in listOf(ApiException(400, null, "x"), ApiException(403, ApiError(id = "api.context.permissions.app_error"), "x"), ApiException(500, ApiError(id = "app.post.save.app_error"), "x")))
            assertEquals("$e", SendTrouble.Refused, sendTrouble(e))
        // OkHttp tried one address, got through, lost it, and then found no other.
        assertEquals(SendTrouble.Unsure, sendTrouble(ConnectException("refused").apply { addSuppressed(IOException("reset")) }))
        assertEquals(SendTrouble.NotThere, sendTrouble(ConnectException("refused").apply { addSuppressed(ConnectException("refused")) }))
    }

    @Test fun theNextTryComesLaterEachTime() {
        assertEquals(listOf(5_000L, 15_000L, 30_000L, 60_000L, 120_000L, 120_000L), (1..6).map(::unsentWaitMs))
    }

    // ---- where a message is ----

    private val base = 50_000_000L
    private val waiting = Unsent("me:1", "c1", "", "hello", writtenAt = base, heard = base - 60_000, triedAt = base)
    private fun post(id: String, text: String = "hello", at: Long = base + 500, by: String = "me", root: String = "", files: List<String> = emptyList(), type: String = "") =
        Post(id = id, createAt = at, userId = by, channelId = "c1", rootId = root, message = text, fileIds = files, type = type)
    private fun look(u: Unsent, vararg p: Post, others: Set<String> = emptySet(), full: Boolean = false) = whereIs(u, "me", p.toList(), others, full)

    @Test fun theServerIsAskedFromBeforeTheFirstTry() {
        assertEquals(base - LOOK_BACK_MS, lookFrom(waiting))
        assertEquals("never later than what was held then", 7L, lookFrom(waiting.copy(heard = 7)))
        assertEquals(1L, lookFrom(waiting.copy(heard = 0, triedAt = 5)))
    }

    @Test fun itIsKnownByItsWords() {
        assertEquals(Whereabouts.There(post("p2")), look(waiting, post("p1", "other", by = "bob"), post("p2")))
        assertEquals(Whereabouts.NotThere, look(waiting, post("p1", by = "bob")))
        assertEquals("in another thread", Whereabouts.NotThere, look(waiting, post("p1", root = "r1")))
        assertEquals("said before this one was written", Whereabouts.NotThere, look(waiting, post("p1", at = base - 60_000)))
        assertEquals("the same words, sent as another message", Whereabouts.NotThere, look(waiting, post("p1"), others = setOf("p1")))
        assertEquals("nearest to when it was sent", "p2", (look(waiting, post("p1", at = base + 90_000), post("p2")) as Whereabouts.There).post.id)
    }

    @Test fun aPictureLinkComesBackThroughTheServersProxy() {
        val u = waiting.copy(message = "look ![cat](https://pics.example/a b.png)".replace(" b", "%20b"))
        val back = "look ![cat](https://chat.example.test/api/v4/image?url=https%3A%2F%2Fpics.example%2Fa%2520b.png)"
        assertEquals(Whereabouts.There(post("p1", back)), look(u, post("p1", back)))
    }

    @Test fun oneThatAPluginChangedCannotBeTold() {
        assertEquals(Whereabouts.Unclear, look(waiting, post("p1", "HELLO")))
        assertEquals("long after, it is something else", Whereabouts.NotThere, look(waiting, post("p1", "HELLO", at = base + LOOK_BACK_MS)))
        assertEquals("more than one answer holds", Whereabouts.Unclear, look(waiting, full = true))
    }

    @Test fun filesBelongToOneMessageOnly() {
        val u = waiting.copy(message = "", files = listOf(FileInfo("f1"), FileInfo("f2")))
        assertEquals("p1", (look(u, post("p1", "changed", files = listOf("f2", "f1"))) as Whereabouts.There).post.id)
        assertEquals(Whereabouts.NotThere, look(u, post("p1", "", files = listOf("f3"))))
        assertEquals("a message with files is not one of the same words without", Whereabouts.NotThere, look(waiting, post("p1", files = listOf("f3"))))
    }

    // ---- words ----

    @Test fun theWords() {
        assertEquals("Waiting to send", unsentWords(null, null))
        assertEquals("Not sent: Too long.", unsentWords(Held.Refused, "Too long."))
        assertEquals("Not sent", unsentWords(Held.Refused, null))
        assertEquals("This may have been sent already", unsentWords(Held.Unclear, null))
        assertNull(unsentCountWords(0))
        assertEquals("1 message not sent", unsentCountWords(1))
        assertEquals("3 messages not sent", unsentCountWords(3))
        assertEquals("m1", unsentPreview(item(1)))
        assertEquals("2 files", unsentPreview(item(1).copy(message = "", files = listOf(FileInfo("a"), FileInfo("b")))))
        assertEquals("beach.jpg", unsentPreview(item(1).copy(message = "", files = listOf(FileInfo("a", name = "beach.jpg")))))
    }
}
