package ceo.villa.matty.plugins.villanet

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

/** What [SoundPlayer] is playing: [key] names it for whoever asked, [ms] is how long it is. */
internal data class HeardSound(val key: String, val ms: Long)

/**
 * Where a sound that plays is, from a player that only tells its place in steps of some tens of
 * milliseconds: between two of them the clock counts on, held to what the player says, so that
 * what is drawn of it moves on every frame. It never goes back.
 */
internal class SoundPlace {
    private var shown = 0.0
    private var frame = 0L

    /** The place in ms as of [now], in nanoseconds, with the player at [told]. */
    fun at(told: Double, now: Long): Double {
        val passed = (now - frame) / 1e6
        frame = now
        shown = when {
            told <= 0 -> 0.0
            shown <= 0 -> told
            // Ahead of the player by no more than one of its steps: one that has stopped has stopped.
            else -> maxOf(shown, minOf(shown + passed + (told - shown - passed) * 0.1, told + STEP_MS))
        }
        return shown
    }

    private companion object { const val STEP_MS = 60.0 }
}

/**
 * Plays a few seconds of sound to the reader alone: a sound being made, or one of the board they
 * want to hear. During a call it comes out where the call does; otherwise as any media, with other
 * apps quiet meanwhile. One at a time, on the main thread.
 *
 * [quiet] is called before anything is heard (a stream playing here goes quiet), and [back] once
 * it is over. [lost] is called in place of [back] when another app's sound or a phone call cut it
 * off or didn't let it begin, or the headphones came out: the stream would start up over that, or
 * on the loudspeaker.
 */
internal class SoundPlayer(
    private val context: Context, private val inCall: () -> Boolean, private val quiet: () -> Unit, private val back: () -> Unit, private val lost: () -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val _playing = MutableStateFlow<HeardSound?>(null)
    val playing: StateFlow<HeardSound?> = _playing
    private var track: AudioTrack? = null
    private var place = SoundPlace()
    private var focus: AudioFocusRequest? = null
    private var end: Job? = null

    // Headphones unplugged or Bluetooth dropped: what they were to hear alone doesn't go on on the loudspeaker.
    private var listening = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (i.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) stop(lost) }
    }

    /** Where the sound that plays is, in ms, for the frame drawn at [frame], in nanoseconds. */
    fun positionMs(frame: Long): Long {
        val told = track?.let { t -> runCatching { t.playbackHeadPosition * 1000.0 / SOUND_RATE }.getOrNull() } ?: return 0
        return place.at(told, frame).toLong().coerceAtMost(_playing.value?.ms ?: 0)
    }

    /** Plays [samples] from the start, in place of whatever played; false when Android wouldn't. */
    fun play(key: String, samples: ShortArray, scope: CoroutineScope): Boolean {
        stop()
        if (samples.isEmpty()) return false
        val call = inCall()
        val attributes = AudioAttributes.Builder()
            .setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        quiet()
        // The call holds the focus already; asking for it again would hold the call.
        if (!call) {
            val ask = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener({ if (it < 0) stop(lost) }, Handler(Looper.getMainLooper())).build()
            if (audio.requestAudioFocus(ask) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                lost()
                return false
            }
            focus = ask
            // A call goes on on another of its outputs then, and the sound with it.
            context.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED)
            listening = true
        }
        val t = runCatching {
            AudioTrack.Builder().setAudioAttributes(attributes)
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SOUND_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
        }.getOrNull()
        val started = t != null && runCatching { t.write(samples, 0, samples.size); t.play(); t.playState == AudioTrack.PLAYSTATE_PLAYING }.getOrDefault(false)
        track = t
        if (t == null || !started) {
            stop()
            return false
        }
        val ms = samples.size * 1000L / SOUND_RATE
        place = SoundPlace()
        _playing.value = HeardSound(key, ms)
        end = scope.launch(Dispatchers.Main.immediate) {
            // The player's own position says when it is over; the clock is for a device that never gets there.
            var left = ms + 2_000
            while (left > 0 && runCatching { t.playbackHeadPosition }.getOrDefault(samples.size) < samples.size) { delay(20); left -= 20 }
            stop()
        }
        return true
    }

    fun stop() { stop(back) }

    private fun stop(then: () -> Unit) {
        end?.cancel()
        end = null
        if (listening) runCatching { context.unregisterReceiver(noisy) }
        listening = false
        val had = track != null || focus != null
        track?.let { runCatching { it.pause(); it.flush() }; it.release() }
        track = null
        focus?.let(audio::abandonAudioFocusRequest)
        focus = null
        _playing.value = null
        if (had) then()
    }
}

internal const val NO_MIC_WORDS = "Matty couldn't use the microphone. Another app may be using it."

/**
 * Records from the microphone until [most] ms are there or [enough] says so, telling [going] how
 * long it is and how loud (0 to 1) as it goes. Kept in memory only. The permission must have been
 * given. Throws [SoundUnmakeable] when the microphone can't be had.
 */
@SuppressLint("MissingPermission")
internal suspend fun recordSound(most: Long, enough: () -> Boolean, going: (ms: Long, level: Float) -> Unit): ShortArray = withContext(Dispatchers.IO) {
    val context = currentCoroutineContext()
    val least = AudioRecord.getMinBufferSize(SOUND_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    val recorder = runCatching {
        AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SOUND_RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(least, SOUND_RATE / 2)).build()
    }.getOrNull() ?: throw SoundUnmakeable(NO_MIC_WORDS)
    try {
        if (recorder.state != AudioRecord.STATE_INITIALIZED) throw SoundUnmakeable(NO_MIC_WORDS)
        runCatching { recorder.startRecording() }
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw SoundUnmakeable(NO_MIC_WORDS)
        val all = ShortArray((most * SOUND_RATE / 1000).toInt())
        var n = 0
        while (n < all.size && !enough()) {
            context.ensureActive()
            val got = recorder.read(all, n, min(SOUND_RATE / 20, all.size - n))
            if (got <= 0) throw SoundUnmakeable(NO_MIC_WORDS)
            var loud = 0
            for (i in n until n + got) loud = maxOf(loud, abs(all[i].toInt()))
            n += got
            going(n * 1000L / SOUND_RATE, loud / 32768f)
        }
        all.copyOf(n)
    } finally {
        runCatching { recorder.stop() }
        recorder.release()
    }
}
