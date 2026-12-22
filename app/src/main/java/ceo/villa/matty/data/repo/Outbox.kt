package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.ApiException
import ceo.villa.matty.data.api.Post
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URLDecoder
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlin.math.abs

/** How long after it was written a message still goes by itself: a day. Later only when the person says so. */
const val UNSENT_BY_ITSELF_MS = 24 * 60 * 60_000L

/** How far before its first try a message is looked for on the server: a phone's idea of the server's clock is no better than this. */
internal const val LOOK_BACK_MS = 10 * 60_000L

/** What a try that did not bring the message to the server means for the next one. */
internal enum class SendTrouble {
    /** It never got there, or the server said it wants it later: it goes again as it is. */
    NotThere,
    /** It may have got there all the same: the server's messages are read before it goes again. */
    Unsure,
    /** The server said no: it doesn't go again by itself. */
    Refused,
}

/**
 * What [e] says about the message that was being sent. Only failures before a connection stood
 * are sure not to have brought it there; a connection that broke, a time that ran out or an
 * answer that couldn't be read may all come after the server saved it.
 */
internal fun sendTrouble(e: Throwable): SendTrouble = when {
    e is ApiException -> when {
        // Not signed in, too slow, too many: all before anything was made of it. A redirect is not the server's API.
        e.status == 401 || e.status == 408 || e.status == 429 || e.status in 300..399 -> SendTrouble.NotThere
        e.status in 400..499 -> SendTrouble.Refused
        // The same message is still being saved from the try before this one.
        e.errorId == "api.post.deduplicate_create_post.pending" -> SendTrouble.Unsure
        // Mattermost's own words for what went wrong: it would go wrong again. Without any, it is
        // whatever stands in front of the server saying that it is away.
        e.errorId.isNotEmpty() -> SendTrouble.Refused
        else -> SendTrouble.Unsure
    }
    neverLeft(e) -> SendTrouble.NotThere
    else -> SendTrouble.Unsure
}

/** A failure to connect, and nothing else: a try that got further before is among what OkHttp added to it. */
private fun neverLeft(e: Throwable): Boolean =
    (e is UnknownHostException || e is ConnectException || e is NoRouteToHostException || e is SSLHandshakeException ||
        e is SSLPeerUnverifiedException || e.message == "Out of time") && e.suppressed.all { neverLeft(it) }

/** Where a message stands on the server, as far as its messages tell ([whereIs]). */
internal sealed interface Whereabouts {
    data class There(val post: Post) : Whereabouts
    data object NotThere : Whereabouts
    data object Unclear : Whereabouts
    data object NoAnswer : Whereabouts
}

/** From when on the server is asked for its messages to find [u] among them. */
internal fun lookFrom(u: Unsent): Long {
    val before = u.triedAt - LOOK_BACK_MS
    return (if (u.heard > 0) minOf(u.heard, before) else before).coerceAtLeast(1)
}

/**
 * Whether [u] is among [answer], the server's messages since [lookFrom] ([full]: as many as one
 * answer holds, so there may be more). The server doesn't keep the id a message was sent under,
 * so it is known by its files, which belong to one message only, or by its words. A message of
 * mine from about that time with other words may be this one as a plugin of the server changed
 * it: then nobody can tell. [others] are messages known to be something else that was sent.
 */
internal fun whereIs(u: Unsent, myId: String, answer: Collection<Post>, others: Set<String>, full: Boolean): Whereabouts {
    val mine = answer.filter {
        it.userId == myId && it.channelId == u.channelId && it.rootId == u.rootId && it.createAt > u.heard &&
            !it.isSystem && it.prop("from_webhook") != "true" && it.id !in others
    }
    val found = if (u.files.isNotEmpty()) {
        val ids = u.fileIds.toHashSet()
        mine.firstOrNull { p -> p.fileIds.any { it in ids } }
    } else {
        val words = sameWords(u.message)
        mine.filter { it.fileIds.isEmpty() && sameWords(it.message) == words }.minByOrNull { abs(it.createAt - u.triedAt) }
    }
    if (found != null) return Whereabouts.There(found)
    if (full) return Whereabouts.Unclear
    if (u.files.isNotEmpty()) return Whereabouts.NotThere
    return if (mine.any { it.fileIds.isEmpty() && abs(it.createAt - u.triedAt) < LOOK_BACK_MS }) Whereabouts.Unclear else Whereabouts.NotThere
}

private val PROXIED = Regex("https?://[^\\s()<>]+/api/v4/image\\?url=([^\\s()<>&]+)")

/** A message's words as they were typed: the server gives a picture's address back through its own proxy. */
private fun sameWords(text: String): String =
    PROXIED.replace(text.trim()) { m -> runCatching { URLDecoder.decode(m.groupValues[1], "UTF-8") }.getOrDefault(m.value) }

/** How long after the [failures]th try in a row that reached no server the next one is due: 5 s, 15 s, 30 s, a minute, then two. */
internal fun unsentWaitMs(failures: Int): Long = when (failures) {
    0, 1 -> 5_000L
    2 -> 15_000L
    3 -> 30_000L
    4 -> 60_000L
    else -> 120_000L
}

/**
 * Sends one server's [store] of unsent messages, in the order they were written, one at a time in
 * each conversation: a message never overtakes one that is waiting for the connection. What can't
 * reach the server stays, and is tried again when [wake] is called (a connection came, Matty came
 * to the front), after a while, or at the person's word ([again]).
 *
 * That none is sent twice rests on three things. A message goes out under the same id every time,
 * and the server gives back what it has for an id it saw in the last half minute. That a try may
 * have reached the server is on the disk before the message leaves. And a message that may be
 * there already is looked for there ([find]) before it goes again; when that can't tell, it stays
 * until the person decides.
 */
internal class Outbox(
    val store: OutboxStore,
    private val scope: CoroutineScope,
    /** Brings it to the server, or throws. */
    private val send: suspend (Unsent) -> Post,
    /** Looks for it on the server; [others][whereIs] are messages known to be something else that was sent. */
    private val find: suspend (Unsent, others: Set<String>) -> Whereabouts,
    /** It is on the server as this post. */
    private val arrived: (Unsent, Post) -> Unit,
    /** How it stands, for its row. */
    private val show: (id: String, SendState) -> Unit,
    /** The server refused it, for this reason. */
    private val refused: (Unsent, Throwable) -> Unit,
    /** It was deleted here while it was on its way, and arrived all the same. */
    private val unwanted: (Post) -> Unit,
    /** Whether anything may be sent now (not while this Matty is too old for the server). */
    private val mayGo: () -> Boolean = { true },
    /** Whether trying again by itself makes sense: somebody is looking, or there is a connection. */
    private val worthTrying: () -> Boolean = { true },
    private val now: () -> Long = { System.currentTimeMillis() },
    private val serverNow: () -> Long = { System.currentTimeMillis() },
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** Guards the sets below. */
    private val lock = Any()
    /** A conversation being sent to, one message after the other; [knock]: it was woken meanwhile. */
    private class Lane { var knock = false }
    private val lanes = HashMap<String, Lane>()
    /** Messages the person asked for again although they may be there already: they go once. */
    private val asked = HashSet<String>()
    /** Messages the socket said had arrived before the answer to sending them was in. */
    private val early = HashSet<String>()
    /** What was sent became these posts. */
    private val became = HashSet<String>()
    private var failures = 0
    private var timer: Job? = null

    /** Brings back what an earlier run or session left ([back] is told of it), and sends what may go. */
    fun start(back: (List<Unsent>) -> Unit) {
        scope.launch {
            store.open()
            store.items.value.takeIf { it.isNotEmpty() }?.let(back)
            wake()
        }
    }

    fun add(item: Unsent) {
        store.add(item)
        show(item.id, SendState.Sending)
        scope.launch { store.keep() }
        wake(item.channelId)
    }

    /**
     * The person wants [id] sent now: what held it no longer counts, and its day of waiting starts
     * again. Only somebody who was told that it may be there already has decided that it goes all
     * the same; of any other that is found out first.
     */
    fun again(id: String) {
        val item = store[id] ?: return
        if (item.held == Held.Unclear) synchronized(lock) { asked += id }
        store.change(id) { it.copy(held = null, words = null, writtenAt = now()) }
        show(id, SendState.Sending)
        wake(item.channelId)
    }

    /** These are no longer to be sent: deleted here, or the thread they were for is gone. */
    fun remove(ids: Collection<String>) {
        if (!store.remove(ids)) return
        synchronized(lock) { asked -= ids.toSet() }
        scope.launch { store.keep() }
    }

    /** The socket told that [id] is on the server, as the post [real]. */
    fun arrivedByItself(id: String, real: Post) {
        val item = store[id] ?: return
        synchronized(lock) { early += id }
        gone(item.channelId, real)
        remove(listOf(id))
    }

    /** Whatever may go is tried now. */
    fun wake() {
        store.items.value.filter { it.held == null }.map { it.channelId }.distinct().forEach { wake(it) }
    }

    private fun wake(channelId: String) {
        // It stays where it is; nothing about it may look as if it were on its way.
        if (!mayGo()) return waiting(channelId)
        val lane = Lane()
        synchronized(lock) { lanes.putIfAbsent(channelId, lane)?.let { it.knock = true; return } }
        scope.launch {
            try {
                run(channelId, lane)
            } finally {
                synchronized(lock) { lanes.remove(channelId, lane) }
            }
        }
    }

    private fun waiting(channelId: String) =
        store.items.value.filter { it.channelId == channelId && it.held == null }.forEach { show(it.id, SendState.Waiting) }

    private suspend fun run(channelId: String, lane: Lane) {
        while (true) {
            // Found empty and closed in one step: a message added a moment later opens a new one.
            val next = synchronized(lock) { next(channelId).also { if (it == null) lanes.remove(channelId, lane) } } ?: return
            synchronized(lock) { lane.knock = false }
            if (deliver(next)) {
                failures = 0
                continue
            }
            store.keep()
            // Woken while that try was failing (the connection came back, say): once more, at once.
            if (synchronized(lock) { lane.knock.also { if (!it) lanes.remove(channelId, lane) } }) continue
            waiting(channelId)
            tryLater()
            return
        }
    }

    /**
     * The oldest message of the conversation that may go; one that waited too long is held here,
     * unless it may be on the server already: that is found out first ([deliver]).
     */
    private fun next(channelId: String): Unsent? {
        if (!mayGo()) return null
        for (u in store.items.value) {
            if (u.channelId != channelId || u.held != null) continue
            if (u.triedAt > 0 || !tooOld(u)) return u
            store.change(u.id) { it.copy(held = Held.Old) }
            show(u.id, SendState.Failed)
        }
        return null
    }

    private fun tooOld(u: Unsent) = abs(now() - u.writtenAt) >= UNSENT_BY_ITSELF_MS

    private fun tryLater() {
        if (timer?.isActive == true) return
        val pause = unsentWaitMs(++failures)
        timer = scope.launch {
            wait(pause)
            timer = null
            if (worthTrying()) wake()
        }
    }

    /** One try for [u]. False when the server couldn't be reached: the messages behind it wait too. */
    private suspend fun deliver(u: Unsent): Boolean {
        if (u.triedAt > 0) when (val at = find(u, synchronized(lock) { became.toSet() })) {
            is Whereabouts.There -> { settle(u, at.post); return true }
            // What the person decided about it still stands when the server answers.
            Whereabouts.NoAnswer -> return false
            Whereabouts.Unclear -> if (synchronized(lock) { u.id !in asked }) { hold(u.id, Held.Unclear, null); return true }
            Whereabouts.NotThere -> if (store[u.id]?.let(::tooOld) == true) {
                store.change(u.id) { it.copy(triedAt = 0) }
                hold(u.id, Held.Old, null)
                return true
            }
        }
        synchronized(lock) { asked -= u.id }
        // Written down before it leaves: should the app end now, it is looked for before it goes again.
        store.change(u.id) { it.copy(triedAt = serverNow().coerceAtLeast(1)) } ?: return true
        store.keep()
        val item = store[u.id] ?: return true
        val real = try {
            send(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(lock) { early -= u.id }
            // Deleted meanwhile, or the socket told that it is there.
            if (store[u.id] == null) return true
            return when (sendTrouble(e)) {
                SendTrouble.NotThere -> { store.change(u.id) { it.copy(triedAt = 0) }; false }
                SendTrouble.Unsure -> false
                SendTrouble.Refused -> {
                    // An error of the server's own can come after it saved the message: that one is looked for first.
                    if (e is ApiException && e.status < 500) store.change(u.id) { it.copy(triedAt = 0) }
                    hold(u.id, Held.Refused, (e as? ApiException)?.serverMessage)
                    refused(item, e)
                    true
                }
            }
        }
        val told = synchronized(lock) { early.remove(u.id) }
        // Signed out meanwhile: nothing is undone behind the person's back.
        if (store.closed) return true
        if (store[u.id] == null && !told) unwanted(real) else settle(item, real)
        return true
    }

    /**
     * [real] is on the server. What still waits in its conversation and never left the phone comes
     * after it, so it is never looked for as far back: by its words it could be taken for this one,
     * also by a later run of the app, which doesn't know what was sent.
     */
    private fun gone(channelId: String, real: Post) {
        synchronized(lock) { became += real.id }
        store.items.value.filter { it.channelId == channelId && it.triedAt == 0L && it.heard < real.createAt }
            .forEach { u -> store.change(u.id) { it.copy(heard = real.createAt) } }
    }

    private fun settle(u: Unsent, real: Post) {
        gone(u.channelId, real)
        remove(listOf(u.id))
        arrived(u, real)
    }

    private suspend fun hold(id: String, why: Held, words: String?) {
        store.change(id) { it.copy(held = why, words = words) } ?: return
        show(id, SendState.Failed)
        store.keep()
    }
}
