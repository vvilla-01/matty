package ceo.villa.matty

import ceo.villa.matty.data.net.AWAY_BEFORE_SAID_MS
import ceo.villa.matty.data.net.ConnectionLost
import ceo.villa.matty.data.net.connectionLost
import ceo.villa.matty.ui.SaidOnce
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the line about the connection shows, and what it says. The waits are let go by hand. */
class ConnectionLostTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val away = MutableStateFlow(false)
    private val online = MutableStateFlow(true)
    private val waits = ArrayList<Pair<Long, CompletableDeferred<Unit>>>()
    private var kicks = 0
    private val said = ArrayList<ConnectionLost?>()

    init {
        scope.launch {
            connectionLost(away, online, networkBack = { kicks++ }) { ms -> CompletableDeferred<Unit>().also { waits += ms to it }.await() }.collect { said += it }
        }
    }

    @After fun stop() = scope.cancel()

    private fun waited() { waits.last().second.complete(Unit) }

    @Test fun nothingIsSaidOfAShortDrop() {
        assertEquals("connected from the start: no wait even begins", 0, waits.size)
        away.value = true
        assertEquals(AWAY_BEFORE_SAID_MS, waits.single().first)
        away.value = false
        waited()
        assertEquals(listOf(null), said)
        // The next drop counts from its own start, not from the first one's.
        away.value = true
        assertEquals(2, waits.size)
        assertNull(said.last())
    }

    @Test fun aLongOneIsSaidAndGoesTheMomentItIsBack() {
        away.value = true
        waited()
        assertEquals(ConnectionLost.Reconnecting, said.last())
        away.value = false
        assertNull(said.last())
        assertEquals(listOf(null, ConnectionLost.Reconnecting, null), said)
    }

    @Test fun aPhoneWithoutANetworkIsToldSoAndTriesAsSoonAsThereIsOne() {
        online.value = false
        away.value = true
        waited()
        assertEquals(ConnectionLost.Offline, said.last())
        assertEquals(0, kicks)
        online.value = true
        assertEquals(ConnectionLost.Reconnecting, said.last())
        assertEquals("the network is back: the wait after the last attempt is skipped", 1, kicks)
        away.value = false
        assertNull(said.last())
        // Connected, what the network does is no longer looked at.
        online.value = false
        online.value = true
        assertEquals(1, kicks)
    }

    @Test fun aNetworkThatWasThereAllAlongTriesNothing() {
        away.value = true
        waited()
        assertEquals(0, kicks)
    }

    @Test fun oneOfThePlacesReadsItOnce() {
        val once = SaidOnce()
        val chat = Any(); val list = Any()
        assertFalse(once.by(null, chat, shown = true))
        assertFalse("behind the chat", once.by(ConnectionLost.Reconnecting, list, shown = false))
        assertTrue(once.by(ConnectionLost.Reconnecting, chat, shown = true))
        assertFalse("the list slides in: heard already", once.by(ConnectionLost.Reconnecting, list, shown = true))
        assertFalse(once.by(ConnectionLost.Reconnecting, chat, shown = false))
        assertFalse("and back in the chat", once.by(ConnectionLost.Reconnecting, chat, shown = true))
        assertTrue("other words are news", once.by(ConnectionLost.Offline, chat, shown = true))
        assertFalse("it is back while the reader is on another page", once.by(null, list, shown = false))
        assertTrue("the next time it is read again", once.by(ConnectionLost.Offline, list, shown = true))
    }

    private fun source(path: String) = generateSequence(java.io.File("").absoluteFile) { it.parentFile }
        .map { java.io.File(it, "app/src/main/java/ceo/villa/matty/$path") }.first { it.isFile }.readText()

    /** What the rules above are fed with, and where the line is: a chat, a thread and the tab pill, no page of a stream. */
    @Test fun onlyAReadySessionInFrontIsAway() {
        val app = source("MattyApp.kt")
        assertTrue("combine(front, repo.ready, repo.socket.state) { fore, ready, state -> fore && ready && state != SocketState.Connected }," in app)
        assertTrue("each session for itself", "connectionLost: StateFlow<ConnectionLost?> = _current.flatMapLatest { repo ->" in app)
        assertTrue("onClick = { if (now == ConnectionLost.NotAllowed) network.ask() else repo.socket.kick() }" in source("ui/ConnectionLine.kt"))
        assertTrue("ConnectionLine(inView && nav.stack.isEmpty(), " in source("ui/chat/ChatScreen.kt"))
        assertTrue("ConnectionLine(nav.top == Route.Thread(rootId), " in source("ui/chat/ThreadScreen.kt"))
        assertTrue("val lineHere = showBar && !chatVisible" in source("ui/home/HomeScreen.kt"))
    }
}
