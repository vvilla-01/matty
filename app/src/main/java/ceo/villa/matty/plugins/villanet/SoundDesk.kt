package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.ServerError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What [SoundDesk] asks of the world: the server's routes, its clock, and the words for a failure. */
internal interface SoundPort {
    /** This phone's own clock, in ms: what the board's waits run by. */
    fun now(): Long
    /** What the server's clock says, to a second or so, for a server whose answers about the board don't tell. */
    fun serverNow(): Long
    suspend fun board(): VnSoundBoard
    suspend fun play(id: String): VnSoundPlay
    suspend fun rename(id: String, name: String)
    suspend fun setEmoji(id: String, emoji: VnSoundEmoji)
    suspend fun remove(id: String)
    suspend fun removeAll(): Int
    /** What to say of [e]: the server's own sentence when it gave one, else [failure] with why. */
    fun words(failure: String, e: Throwable): String
    fun notice(text: String)
}

/**
 * The board as the sheet shows it. [sounds] is the last list the server gave: it stays, greyed,
 * when the reader has left voice and the server lists no more. [trouble] is why the board couldn't
 * be read, [said] what came of the last press. Every time in it is by this phone's clock ([SoundPort.now]).
 */
internal data class BoardShown(
    val board: VnSoundBoard? = null,
    val sounds: List<VnSound> = emptyList(),
    val own: OwnPlay? = null,
    val heard: BusyHeard? = null,
    val loading: Boolean = false,
    val trouble: String? = null,
    val said: String? = null,
    /** The sound pressed whose answer isn't here yet. */
    val pressed: String? = null,
    /** Sounds being deleted, or changed, by id. */
    val busy: Set<String> = emptySet(),
)

/**
 * Holds the soundboard while its sheet is open: reads it, plays, and follows what changes it. The
 * server's word is the only one that counts, so after anything it refused, and whenever the
 * snapshot, the reader's own place in voice or a sound's end says something has changed, the
 * board is read again.
 *
 * Everything happens on [scope]'s one thread.
 */
internal class SoundDesk(private val scope: CoroutineScope, private val port: SoundPort) {
    private val _shown = MutableStateFlow(BoardShown())
    val shown: StateFlow<BoardShown> = _shown

    /** Whether the sheet is on screen: only then is the server asked. */
    var open = false
        private set
    private var reading: Job? = null
    /** Something changed while the board was being read: it is read once more after that. */
    private var again = false
    private val jobs = HashSet<Job>()
    private var version: String? = null
    private var place: String? = null
    private var quiet: Job? = null

    fun opened() {
        if (open) return
        open = true
        _shown.update { it.copy(said = null, trouble = null) }
        read()
    }

    fun closed() {
        open = false
        again = false
        quiet?.cancel()
        _shown.update { it.copy(said = null) }
    }

    /** The server was left: nothing of it stays, and nothing on its way is heard. */
    fun clear() {
        jobs.toList().forEach { it.cancel() }
        jobs.clear()
        reading = null
        again = false
        open = false
        version = null
        place = null
        _shown.value = BoardShown()
    }

    private fun work(block: suspend () -> Unit): Job {
        val job = scope.launch { block() }
        jobs += job
        job.invokeOnCompletion { jobs -= job }
        return job
    }

    /** Reads the board now, or once more after the read that is out. */
    fun read() {
        if (!open) return
        if (reading?.isActive == true) { again = true; return }
        _shown.update { it.copy(loading = true) }
        reading = work {
            do {
                again = false
                try {
                    val board = port.board()
                    took(board)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    val words = port.words("Couldn't load the soundboard", e)
                    // The board has been switched off: nothing of the old one can be pressed any more.
                    if (codeOf(e) == "off") _shown.update { BoardShown(trouble = words) }
                    else _shown.update { it.copy(trouble = words) }
                }
            } while (again && open)
            _shown.update { it.copy(loading = false) }
        }
    }

    private fun took(answer: VnSoundBoard) {
        val at = port.now()
        val board = boardHere(answer, theirClock(answer.now), at)
        _shown.update { was ->
            was.copy(
                board = board, sounds = board.sounds ?: was.sounds, trouble = null,
                // One announced while the board was being read isn't on it.
                heard = busyHeard(was.heard, board.busyUntil, at) ?: was.heard?.takeIf { it.until > at },
            )
        }
    }

    /** What the server's clock said in an answer that has just come: [told], or for one that doesn't tell, the nearest there is. */
    private fun theirClock(told: Long): Long = if (told > 0) told else port.serverNow()

    // ---- what changes it ----

    /** The snapshot as it stands: the board's [v] (null while there is none) and the reader's own [placeInVoice]. */
    fun snapshotShown(v: String?, placeInVoice: String) {
        val moved = place != null && place != placeInVoice
        val changed = version != null && version != v.orEmpty()
        place = placeInVoice
        version = v.orEmpty()
        if (open && (moved || changed) && (moved || _shown.value.board?.v != v)) read()
    }

    /** The plugin said until when a sound plays in the reader's channel, with the quiet after it, or that it has ended. */
    fun heard(news: SoundNews) {
        val at = port.now()
        val until = timeHere(news.until, theirClock(news.now), at)
        val before = _shown.value.own
        val own = cutShort(before, until)
        // The newest word on it: one that was cut short is over sooner than the board said when it was read.
        _shown.update { it.copy(own = own, heard = busyHeard(it.heard, until, at), board = it.board?.copy(busyUntil = 0)) }
        // Over, or the reader's own stopped early: what the wait is now is the server's to say.
        if (until <= at || own != before) read()
    }

    // ---- what is done with it ----

    /** Plays [id] into the reader's channel, unless something is in the way already. */
    fun play(id: String) {
        val s = _shown.value
        if (s.pressed != null || s.board == null || boardPhase(s.board, s.own, s.heard, port.now()) != BoardPhase.Ready) return
        _shown.update { it.copy(pressed = id, said = null) }
        work {
            try {
                val play = port.play(id)
                _shown.update { it.copy(own = ownPlay(id, play, port.now())) }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                refused(e)
            } finally {
                _shown.update { it.copy(pressed = null) }
            }
        }
    }

    private fun refused(e: Exception) {
        val now = port.now()
        val wait = (e as? VillaNetException)?.retryAfterMs ?: 0
        when (codeOf(e)) {
            "cooldown" -> if (wait > 0) _shown.update { it.copy(board = it.board?.copy(cooldownUntil = now + wait)) }
            "busy" -> if (wait > 0) _shown.update { it.copy(heard = BusyHeard(now + wait, now)) }
        }
        say(soundWaitWords(codeOf(e), wait)?.takeIf { wait > 0 } ?: port.words("Couldn't play the sound", e))
        // Whatever it was, the board as it stood was wrong about it.
        read()
    }

    /** Said in the sheet for a while: long enough to be read, and gone before it is stale. */
    fun say(words: String) {
        quiet?.cancel()
        _shown.update { it.copy(said = words) }
        quiet = work {
            delay(SAID_MS)
            _shown.update { if (it.said == words) it.copy(said = null) else it }
        }
    }

    /** [words] where they are seen: in the sheet while it is open, which covers the app's notices, else as one of those. */
    fun tell(words: String) = if (open) say(words) else port.notice(words)

    /** Gives [id] another name: null once it is done, else what to say. */
    suspend fun rename(id: String, name: String): String? = changing(id, "Couldn't rename the sound") {
        port.rename(id, name)
        change(id) { it.copy(name = name) }
    }

    fun setEmoji(id: String, emoji: VnSoundEmoji) {
        if (id in _shown.value.busy) return
        work {
            changing(id, "Couldn't change the emoji") {
                port.setEmoji(id, emoji)
                change(id) { it.copy(emoji = emoji) }
            }?.let(::say)
        }
    }

    fun remove(id: String) {
        if (id in _shown.value.busy) return
        work {
            changing(id, "Couldn't delete the sound") {
                try {
                    port.remove(id)
                } catch (e: Exception) {
                    // Gone already, which is what was asked for.
                    if (codeOf(e) != "gone") throw e
                }
                _shown.update { s -> s.copy(sounds = s.sounds.filter { it.id != id }, board = s.board?.copy(sounds = s.board.sounds?.filter { it.id != id }, limits = s.board.limits?.let { it.copy(left = it.left + 1) })) }
            }?.let(::say)
        }
    }

    private var wiping = false

    /** Takes every sound of the reader's off the board, and says in a notice what came of it. [done] is told only when they are gone. */
    fun removeAll(done: () -> Unit = {}) {
        if (wiping) return
        wiping = true
        work {
            try {
                val n = port.removeAll()
                // With the room they took: a board with no sounds and no room reads as one that the server can't read.
                _shown.update { s -> s.copy(sounds = s.sounds.filter { !it.mine }, board = s.board?.copy(sounds = s.board.sounds?.filter { !it.mine }, limits = s.board.limits?.let { it.copy(left = it.left + n) })) }
                tell(if (n == 0) "You have no sounds on the board." else if (n == 1) "Deleted your sound." else "Deleted your $n sounds.")
                read()
                done()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                tell(port.words("Couldn't delete your sounds", e))
            } finally {
                wiping = false
            }
        }
    }

    private suspend fun changing(id: String, failure: String, what: suspend () -> Unit): String? {
        _shown.update { it.copy(busy = it.busy + id, said = null) }
        try {
            what()
            read()
            return null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            read()
            return port.words(failure, e)
        } finally {
            _shown.update { it.copy(busy = it.busy - id) }
        }
    }

    private fun change(id: String, how: (VnSound) -> VnSound) = _shown.update { s ->
        fun List<VnSound>.changed() = map { if (it.id == id) how(it) else it }
        s.copy(sounds = s.sounds.changed(), board = s.board?.copy(sounds = s.board.sounds?.changed()))
    }

    companion object {
        const val SAID_MS = 6_000L
    }
}

/** The server's word for a refusal, or "". */
internal fun codeOf(e: Throwable): String = (e as? VillaNetException)?.code.orEmpty()

/** The server's own sentence for [e], as it stands. */
internal fun sentenceOf(e: Throwable): String? = (e as? ServerError)?.serverMessage?.trim()?.ifEmpty { null }
