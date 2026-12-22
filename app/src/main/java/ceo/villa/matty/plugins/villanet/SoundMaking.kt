package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where a sound is cut from: a file the reader picked, by its content address, or one of the server's clips. */
internal sealed interface SoundFrom {
    val label: String
    data class Picked(val uri: String, override val label: String) : SoundFrom
    data class OfClip(val id: String, override val label: String) : SoundFrom
}

/** What [SoundMaker] asks of the phone and of the server. Everything here may take a while and gives up when its coroutine does. */
internal interface SoundBench {
    /** Whether this phone can encode what the server takes. */
    suspend fun canMake(): Boolean
    suspend fun open(from: SoundFrom, progress: (Float) -> Unit): SoundSource
    suspend fun record(most: Long, enough: () -> Boolean, going: (ms: Long, level: Float) -> Unit): SoundSource
    /** The part as others will hear it, evened out: to be listened to first. Throws [SoundUnmakeable] for silence. */
    suspend fun evened(source: SoundSource, trim: SoundTrim): FloatArray
    /** The bytes the server takes, already held to its rules. Throws [SoundUnmakeable] when this phone can't make them. */
    suspend fun section(samples: FloatArray, maxMs: Long): ByteArray
    suspend fun add(name: String, emoji: VnSoundEmoji, section: ByteArray)
    /** The ids of the reader's own sounds as the board last listed them. */
    fun ownKnown(): Set<String>
    /** The ids of the reader's own sounds called [name], asked of the server now. */
    suspend fun ownCalled(name: String): Set<String>
    fun words(failure: String, e: Throwable): String
    fun notice(text: String)
    /** The board has a new sound. */
    fun added()
}

/** What the screen for a new sound shows. */
internal enum class MakingStep { Choose, Clips, Record, Open, Shape }

/**
 * A sound being made. [trouble] is what went wrong last, in place; [progress] how far a file has
 * been read; [recordedMs] and [level] what the microphone gives. [making] while it is encoded and
 * [sending] while it is on its way to the server, which can no longer be called off.
 */
internal data class SoundDraft(
    val step: MakingStep = MakingStep.Choose,
    val maxMs: Long = SOUND_MAX_MS,
    val nameMost: Int = SOUND_NAME_MOST,
    /** Null until the phone has been asked. */
    val canMake: Boolean? = null,
    val label: String = "",
    val progress: Float = 0f,
    val recording: Boolean = false,
    val recordedMs: Long = 0,
    val level: Float = 0f,
    val source: SoundSource? = null,
    val trim: SoundTrim? = null,
    val viewStart: Long = 0,
    val name: String = "",
    val emoji: VnSoundEmoji = DEFAULT_SOUND_EMOJI,
    val making: Boolean = false,
    val sending: Boolean = false,
    val trouble: String? = null,
) {
    val busy: Boolean get() = making || sending
    val ready: Boolean get() = step == MakingStep.Shape && source != null && !busy && soundNameOk(name, nameMost)
}

/**
 * Makes one sound at a time, from picking where it comes from to having it on the board. It lives with
 * the server, not with the screen, so that turning the phone loses nothing. Closing it stops
 * whatever the phone was doing and drops the decoded sound; only an upload that has begun goes on,
 * and a notice then says what came of it.
 *
 * Everything happens on [scope]'s one thread, but for how far a file has been read and how loud the
 * microphone is, which come from wherever that is found out.
 */
internal class SoundMaker(private val scope: CoroutineScope, private val bench: SoundBench) {
    private val _draft = MutableStateFlow<SoundDraft?>(null)
    /** What the screen shows; null while it is closed. */
    val draft: StateFlow<SoundDraft?> = _draft

    private var job: Job? = null
    /** An upload whose screen may have been closed. */
    private var upload: Job? = null
    /** Asked by the thread that records. */
    @Volatile private var enough = false

    fun open(maxMs: Long, nameMost: Int) {
        if (_draft.value != null) return
        _draft.value = SoundDraft(maxMs = longestSound(maxMs), nameMost = nameMost.takeIf { it > 0 } ?: SOUND_NAME_MOST)
        scope.launch {
            val can = bench.canMake()
            change { it.copy(canMake = can) }
        }
    }

    fun close() {
        job?.cancel()
        job = null
        enough = true
        _draft.value?.source?.close()
        _draft.value = null
    }

    /** The server was left: an upload to it is given up as well. */
    fun clear() {
        close()
        upload?.cancel()
        upload = null
    }

    private fun change(how: (SoundDraft) -> SoundDraft) = _draft.update { it?.let(how) }

    /** One step back: to where the sound comes from, or out ([false]: there is nothing further back). */
    fun back(): Boolean {
        val d = _draft.value ?: return false
        if (d.step == MakingStep.Choose) return false
        if (d.sending) return true
        job?.cancel()
        job = null
        enough = true
        if (d.making) {
            change { it.copy(making = false) }
            return true
        }
        d.source?.close()
        change { SoundDraft(maxMs = it.maxMs, nameMost = it.nameMost, canMake = it.canMake) }
        return true
    }

    fun toClips() { change { if (it.step == MakingStep.Choose) it.copy(step = MakingStep.Clips, trouble = null) else it } }

    fun toRecord() { change { if (it.step == MakingStep.Choose) it.copy(step = MakingStep.Record, trouble = null, recordedMs = 0, level = 0f) else it } }

    fun trouble(words: String) { change { it.copy(trouble = words) } }

    // ---- where it comes from ----

    fun read(from: SoundFrom) {
        val d = _draft.value ?: return
        if (d.source != null || d.busy) return
        change { it.copy(step = MakingStep.Open, label = from.label, progress = 0f, trouble = null) }
        job?.cancel()
        job = scope.launch {
            try {
                val source = bench.open(from) { p -> change { if (it.step == MakingStep.Open) it.copy(progress = p) else it } }
                took(source, soundNameOf(from.label, d.nameMost))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val before = if (from is SoundFrom.OfClip) MakingStep.Clips else MakingStep.Choose
                change { it.copy(step = before, trouble = wordsOf("Couldn't open it", e)) }
            }
        }
    }

    fun record() {
        val d = _draft.value ?: return
        if (d.step != MakingStep.Record || d.recording) return
        enough = false
        change { it.copy(recording = true, recordedMs = 0, level = 0f, trouble = null) }
        job?.cancel()
        job = scope.launch {
            try {
                val source = bench.record(d.maxMs, enough = { enough }) { ms, level -> change { it.copy(recordedMs = ms, level = level) } }
                if (source.durationMs < SOUND_MIN_MS) {
                    source.close()
                    change { it.copy(recording = false, recordedMs = 0, level = 0f, trouble = "That was too short. Record a little longer.") }
                } else took(source, "")
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                change { it.copy(recording = false, level = 0f, trouble = wordsOf(NO_MIC_WORDS, e)) }
            }
        }
    }

    /** What was recorded so far is enough. */
    fun stopRecording() { enough = true }

    /** The source is there: the screen may have been closed in the meantime, and then it is dropped. */
    private fun took(source: SoundSource, name: String) {
        val d = _draft.value
        if (d == null) { source.close(); return }
        val trim = firstTrim(source.peaks, source.durationMs, d.maxMs)
        change { it.copy(step = MakingStep.Shape, recording = false, source = source, trim = trim, viewStart = viewStartFor(trim, trim.inMs - 1_000), name = it.name.ifBlank { name }, trouble = null) }
    }

    // ---- what becomes of it ----

    private fun trimmed(how: (SoundTrim) -> SoundTrim) = change { d ->
        val trim = d.trim?.takeIf { !d.busy }?.let(how) ?: return@change d
        d.copy(trim = trim, trouble = null)
    }

    fun start(ms: Long) = trimmed { it.withStart(ms) }
    fun end(ms: Long) = trimmed { it.withEnd(ms) }
    /** The whole part moved within what is in view. */
    fun slideTo(ms: Long) = trimmed { it.movedTo(ms) }
    /** The whole part moved anywhere, and the view with it. */
    fun moveTo(ms: Long) { slideTo(ms); follow() }

    /** The view over a longer source moves along with the part, once the handle is let go of. */
    fun follow() = change { d -> d.trim?.let { d.copy(viewStart = viewStartFor(it, d.viewStart)) } ?: d }

    fun named(typed: String) = change { if (it.busy) it else it.copy(name = soundNameTyped(typed, it.nameMost), trouble = null) }
    fun withEmoji(emoji: VnSoundEmoji) = change { if (it.busy) it else it.copy(emoji = emoji, trouble = null) }

    /** The chosen part as others will hear it, or null with the reason on screen. */
    suspend fun preview(): FloatArray? {
        val d = _draft.value ?: return null
        val source = d.source ?: return null
        val trim = d.trim ?: return null
        return try {
            bench.evened(source, trim)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (_draft.value?.source === source) change { it.copy(trouble = wordsOf("Couldn't play it", e)) }
            null
        }
    }

    /** Makes the packets and puts the sound on the board. */
    fun add() {
        val d = _draft.value ?: return
        if (!d.ready || upload?.isActive == true) return
        val source = d.source ?: return
        val trim = d.trim ?: return
        val name = d.name.trim()
        change { it.copy(making = true, trouble = null) }
        job?.cancel()
        job = scope.launch {
            val section = try {
                bench.section(bench.evened(source, trim), d.maxMs)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                change { it.copy(making = false, trouble = wordsOf("Couldn't make the sound", e)) }
                return@launch
            }
            change { it.copy(making = false, sending = true) }
            send(source, name, d.emoji, section)
        }
    }

    /** On its own from here on: closing the screen no longer stops it. */
    private fun send(source: SoundSource, name: String, emoji: VnSoundEmoji, section: ByteArray) {
        upload = scope.launch {
            fun shown() = _draft.value?.source === source
            try {
                val before = bench.ownKnown()
                try {
                    bench.add(name, emoji, section)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    // No answer is not a no: the server may well have it, and asking again would add it twice.
                    val after = if (answerLost(e)) runCatchingCancellable { bench.ownCalled(name) }.getOrNull() else null
                    if (after == null || (after - before).isEmpty()) throw e
                }
                bench.notice("Added “$name”.")
                bench.added()
                if (shown()) close()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val words = wordsOf("Couldn't add the sound", e)
                if (shown()) change { it.copy(sending = false, trouble = words) } else bench.notice(words)
            }
        }
    }

    private fun wordsOf(failure: String, e: Exception): String = (e as? SoundUnmakeable)?.message ?: bench.words(failure, e)
}

/** Whether [e] leaves open what the server did: no answer, or a proxy's page in place of one. */
internal fun answerLost(e: Throwable): Boolean = when (e) {
    is SoundUnmakeable -> false
    is VillaNetException -> e.code.isEmpty() && e.serverMessage == null && e.status >= 500
    else -> true
}
