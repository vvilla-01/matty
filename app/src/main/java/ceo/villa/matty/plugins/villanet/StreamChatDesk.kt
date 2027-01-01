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
 * it when the stream is over, so nothing here may outlive that either. It has no channel the reader
 * is in, so the app's own conversations never hear of it.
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
    private var tag: String? = null
    private var meanwhile = Meanwhile()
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
        meanwhile = Meanwhile()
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
        pulse()
    }

    private val looking: Boolean get() = front && eyes.isNotEmpty() && handle.isNotEmpty()

    private fun pulse() {
        if (!looking) { beat?.cancel(); beat = null; return }
        if (beat?.isActive != true) beat = scope.launch { while (true) { delay(BEAT_MS); ask() } }
    }

    /** Reads it, unless nobody is looking. One read at a time; asked again meanwhile, it reads once more. */
    fun ask() {
        if (!looking) return
        if (reading != null) { again = true; return }
        again = false
        val of = handle
        val gap = Meanwhile().also { meanwhile = it }
        // Put in place before it runs: on the main thread it may go as far as its first wait at once.
        val read = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val answer = port.read(of, tag)
                if (answer == null) _talk.update { it.copy(trouble = null) } else {
                    tag = answer.tag
                    port.meet(answer.value.posts)
                    _talk.update { it.withPage(answer.value, gap) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
        if (news.room != now.room) {
            // The first message of a chat that had none, or a chat that ended and began again.
            if (now.loaded) _talk.value = StreamTalk(now.handle, room = news.room, moderate = now.moderate, loaded = true, waiting = now.waiting)
            tag = null
            ask()
        }
        if (news.deleted != null) {
            meanwhile.deleted += news.deleted
            _talk.update { it.withoutPost(news.deleted) }
        } else if (news.post != null && news.post.id !in meanwhile.deleted) {
            meanwhile.told += news.post.id
            port.meet(listOf(news.post))
            _talk.update { it.withPost(news.post) }
        }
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
        scope.launch {
            try {
                val there = port.say(of, one.message, one.key)
                if (of == handle) _talk.update { t -> t.copy(waiting = t.waiting.filter { it.key != one.key }).let { if (there == null) it else it.withPost(there) } }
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
        val there = port.edit(of, id, message) ?: return
        if (of == handle) _talk.update { it.withPost(there) }
    }

    fun delete(id: String) {
        val of = handle
        scope.launch {
            try {
                port.delete(of, id)
                if (of == handle) { meanwhile.deleted += id; _talk.update { it.withoutPost(id) } }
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
        val on = !_talk.value.reactedBy(id, port.myId, emoji)
        _talk.update { it.reacted(id, port.myId, emoji, on, port.now()) }
        scope.launch {
            try {
                val there = port.react(of, id, emoji, on)
                if (of == handle && there != null) _talk.update { it.withPost(there) }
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
