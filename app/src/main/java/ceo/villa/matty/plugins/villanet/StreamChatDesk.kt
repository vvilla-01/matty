package ceo.villa.matty.plugins.villanet

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The chat of the stream being watched, one at a time and in memory only: the server deletes all of
 * it when the stream is over, or every day where a stream never is, so nothing here may outlive that
 * either. It has no channel the reader is in, so the app's own conversations never hear of it.
 *
 * Asking is also how the server knows that somebody is looking, and only they are told what changes:
 * so it is asked as the chat comes into view, every 30 seconds while it is there, and when the
 * connection is back. Called on the main thread only.
 */
internal class StreamChatDesk(private val scope: CoroutineScope, private val port: Port) {
    /** The server and the rest of the app, as far as the chat needs them. */
    interface Port {
        val myId: String
        suspend fun read(handle: String, tag: String?): VillaNetApi.Tagged<VnStreamChat>?
        suspend fun say(handle: String, message: String, key: String): VnChatPost?
        suspend fun edit(handle: String, id: String, message: String): VnChatPost?
        suspend fun delete(handle: String, id: String)
        suspend fun react(handle: String, id: String, emoji: String, on: Boolean): VnChatPost?
        /** What to say of [e]: the server's own sentence, or one that starts with [failure]. */
        fun words(failure: String, e: Throwable): String
        fun notice(words: String)
        /** These are about to be drawn: whoever wrote them, or is named in them, and isn't known yet is asked for. */
        fun meet(posts: List<VnChatPost>)
        fun now(): Long
    }

    private val _talk = MutableStateFlow(StreamTalk())
    val talk: StateFlow<StreamTalk> = _talk
    val handle: String get() = _talk.value.handle

    /** Whatever shows it: two places do while the window turns. */
    private val eyes = HashSet<Any>()
    private var front = true
    /** Of the last answer, while what is here is that answer and nothing else. */
    private var tag: String? = null
    /** It may not have been told of everything since the last read: the next answer stands for all there is. */
    private var missed = false
    private var meanwhile = Meanwhile()
    /** What was deleted for as long as this chat is held, messages and whole chats of this stream: an answer that was on its way for longer doesn't bring it back. */
    private val gone = HashSet<String>()
    /** How many whole chats the server said are over. */
    private var days = 0
    private var reading: Job? = null
    private var again = false
    private var beat: Job? = null
    private var said = 0

    /** Nothing of it is kept, and [next] is the stream whose chat comes after it ("" for none). */
    fun begin(next: String = "") {
        reading?.cancel()
        reading = null
        again = false
        tag = null
        missed = false
        meanwhile = Meanwhile()
        gone.clear()
        _talk.value = StreamTalk(next)
    }

    /** For good: nothing is asked any more. */
    fun close() {
        eyes.clear()
        begin()
        pulse()
    }

    fun foreground(on: Boolean) {
        front = on
        if (!on) missed = true
        ask()
        pulse()
    }

    /** [eye] shows the chat of [stream] from now on, until [away]. */
    fun look(eye: Any, stream: String) {
        eyes += eye
        if (stream != handle) begin(stream)
        ask()
        pulse()
    }

    fun away(eye: Any) {
        eyes -= eye
        if (eyes.isEmpty()) missed = true
        pulse()
    }

    /** Whether its message box is on screen, or only covered by a sheet. */
    val inView: Boolean get() = eyes.isNotEmpty() && handle.isNotEmpty()

    private val looking: Boolean get() = front && eyes.isNotEmpty() && handle.isNotEmpty()

    private fun pulse() {
        if (!looking) { beat?.cancel(); beat = null; return }
        if (beat?.isActive != true) beat = scope.launch { while (true) { delay(BEAT_MS); ask() } }
    }

    /** The connection was gone for a while. */
    fun back() {
        missed = true
        ask()
    }

    /** Reads it, unless nobody is looking. One read at a time; asked again meanwhile, it reads once more. */
    fun ask() {
        if (!looking) return
        if (reading != null) { again = true; return }
        again = false
        val of = handle
        val room = _talk.value.room
        val gap = Meanwhile().also { meanwhile = it }
        val whole = missed
        missed = false
        // Put in place before it runs: on the main thread it may go as far as its first wait at once.
        val read = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val answer = port.read(of, tag.takeUnless { whole })
                val now = _talk.value
                if (answer == null) _talk.update { it.copy(trouble = null) } else if (answer.value.room in gone || (now.loaded && now.room != room && now.room != answer.value.room)) {
                    // From before that chat was over, or the one that is here began. What told of it asked again.
                    missed = true
                } else {
                    tag = answer.tag.takeIf { gap.told.isEmpty() && gap.deleted.isEmpty() }
                    port.meet(answer.value.posts)
                    _talk.update { it.withPage(answer.value, gap, whole) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whoever hasn't asked for a while isn't told any more, whatever the reason.
                missed = true
                // What is here already stays, and the next beat asks again.
                if (!_talk.value.loaded) _talk.update { it.copy(trouble = port.words("Couldn't read the chat", e)) }
            }
            reading = null
            if (again) ask()
        }
        reading = read
        read.start()
    }

    /** What the server told of, to whoever is looking. */
    fun heard(news: ChatNews) {
        if (news.handle != handle || eyes.isEmpty()) return
        val now = _talk.value
        news.over?.let { over ->
            // All of it. Another chat may have begun by now, and that one stays.
            // What came before the first answer may be of either, and that answer is still to come.
            if (!now.loaded) _talk.value = now.copy(posts = emptyList())
            else if (over == now.room) _talk.value = now.next("", news.clears.takeIf { it > 0 } ?: now.clears)
            gone += over
            days++
            tag = null
            ask()
            return
        }
        if (news.room in gone) return
        if (news.room != now.room) {
            // The first message of a chat that had none, or a chat that ended and may have begun again.
            if (now.loaded) _talk.value = now.next(news.room, now.clears)
            tag = null
            // Where nothing could be read yet the beat asks again, not every message that somebody writes.
            if (now.loaded || reading != null) ask()
        }
        if (news.deleted != null) {
            drop(news.deleted)
        } else if (news.post != null && news.post.id !in gone) {
            port.meet(listOf(news.post))
            put(news.post)
        }
    }

    /** Another chat of the same stream: what is on its way to it stays. */
    private fun StreamTalk.next(room: String, clears: Long) = StreamTalk(handle, room = room, moderate = moderate, clears = clears, loaded = true, waiting = waiting)

    /** What was asked about a message of the chat [room], on [day], may be answered when that one is over. Nobody wants the message in the next one. */
    private fun isOver(room: String, day: Int): Boolean = day != days || _talk.value.room.let { it.isNotEmpty() && room.isNotEmpty() && it != room }

    /*
     * What is here is no longer the last answer after either of these. With its tag the server would
     * go on saying that nothing has changed once a message that came and went is gone there, and one
     * whose deletion wasn't told of would stay here.
     */

    private fun put(post: VnChatPost) {
        if (post.id in gone) return
        tag = null
        meanwhile.told += post.id
        _talk.update { it.withPost(post) }
    }

    private fun drop(id: String) {
        tag = null
        meanwhile.deleted += id
        gone += id
        _talk.update { it.withoutPost(id) }
    }

    /** Sends [message], which shows at once and is there once: the event with it is often faster than the answer, and both carry its key. */
    fun say(message: String) {
        val now = port.now()
        val one = ChatWaiting("phone-$now-${++said}", message, now)
        _talk.update { it.copy(waiting = it.waiting + one) }
        send(one)
    }

    private fun send(one: ChatWaiting) {
        val of = handle
        val day = days
        scope.launch {
            try {
                val there = port.say(of, one.message, one.key)
                if (of == handle) {
                    _talk.update { t -> t.copy(waiting = t.waiting.filter { it.key != one.key }) }
                    // Said across the end of a chat, it may be in that one or in the one after it.
                    if (day != days) ask() else if (there != null) put(there)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val words = port.words("Not sent", e)
                if (of == handle) _talk.update { t -> t.copy(waiting = t.waiting.map { if (it.key == one.key) it.copy(trouble = words) else it }) }
            }
        }
    }

    /** A message that wasn't taken ([id] as its row has it), sent once more. */
    fun sendAgain(id: String) {
        val one = _talk.value.waiting.firstOrNull { it.id == id && it.trouble != null } ?: return
        _talk.update { t -> t.copy(waiting = t.waiting.map { if (it.key == one.key) it.copy(trouble = null) else it }) }
        send(one)
    }

    fun giveUp(id: String) = _talk.update { t -> t.copy(waiting = t.waiting.filter { it.id != id }) }

    /** Throws what is in the way, for the message box to say. */
    suspend fun edit(id: String, message: String) {
        val of = handle
        val room = _talk.value.room
        val day = days
        val there = port.edit(of, id, message) ?: return
        if (of == handle && !isOver(room, day)) put(there)
    }

    fun delete(id: String) {
        val of = handle
        scope.launch {
            try {
                port.delete(of, id)
                if (of == handle) drop(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                port.notice(port.words("Couldn't delete the message", e))
            }
        }
    }

    /** Puts [emoji] on a message or takes it back: shown at once, and put right by the server's answer. */
    fun react(id: String, emoji: String) {
        val of = handle
        val room = _talk.value.room
        val day = days
        val on = !_talk.value.reactedBy(id, port.myId, emoji)
        _talk.update { it.reacted(id, port.myId, emoji, on, port.now()) }
        scope.launch {
            try {
                val there = port.react(of, id, emoji, on)
                if (of == handle && there != null && !isOver(room, day)) put(there)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (of == handle) _talk.update { it.reacted(id, port.myId, emoji, !on, port.now()) }
                port.notice(port.words(if (on) "Couldn't react" else "Couldn't take the reaction back", e))
            }
        }
    }

    internal companion object {
        const val BEAT_MS = 30_000L
    }
}
