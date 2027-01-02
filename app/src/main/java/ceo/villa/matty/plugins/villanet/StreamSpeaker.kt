package ceo.villa.matty.plugins.villanet

import android.media.AudioAttributes
import android.media.AudioTrack
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import ceo.villa.matty.ui.components.EvenVolumeProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A live stream's sound on its way to the speaker, ten milliseconds at a time: evened out while
 * [even] says so ("Even out volume"), by the same class as a clip's, and as loud as [volume] says
 * (0 to 1: what the phone's other sounds leave it).
 *
 * One for each session: the next one starts at the volume it was made.
 */
@OptIn(UnstableApi::class)
internal class StreamTone(private val even: () -> Boolean) {
    /** Any thread; heard with the next ten milliseconds. */
    @Volatile var volume = 1.0

    private val processor = EvenVolumeProcessor({ volume }) { even() }
    private var format: AudioFormat? = null

    /** What to play in place of [sound], which is 16 bits a sample. Good until the next call; WebRTC's playing thread only. */
    fun through(sound: ByteBuffer, rate: Int, channels: Int): ByteBuffer {
        val format = format?.takeIf { it.sampleRate == rate && it.channelCount == channels }
        if (format == null) this.format = AudioFormat(rate, channels, C.ENCODING_PCM_16BIT).also { processor.configure(it); processor.flush() }
        processor.queueInput(sound)
        return processor.output
    }
}

/**
 * Where WebRTC's sound leaves for the phone's speaker. WebRTC has no place of its own for it, so the
 * build has its playing thread call [write] where it would have written to Android's [AudioTrack]
 * itself (`WebRtcSpeaker` in app/build.gradle.kts). Voice channels' sound comes by too, and passes as it is.
 */
internal object StreamSpeaker {
    /** The stream playing now. Streams share one WebRTC factory, and so one way out: the newest has it. */
    @Volatile private var tone: StreamTone? = null
    /** Once is enough in the log: a thing that goes wrong here does so a hundred times a second. */
    @Volatile private var told = false

    fun play(tone: StreamTone) = synchronized(this) { this.tone = tone }

    /** Only if [tone] still has it: another stream may have begun meanwhile. */
    fun stop(tone: StreamTone) = synchronized(this) { if (this.tone === tone) this.tone = null }

    /** In place of `track.write(sound, bytes, mode)`, with its answer: how many bytes went out, or Android's error. */
    @JvmStatic
    fun write(track: AudioTrack, sound: ByteBuffer, bytes: Int, mode: Int): Int {
        val tone = tone ?: return track.write(sound, bytes, mode)
        val out = try {
            if (track.audioAttributes.usage != AudioAttributes.USAGE_MEDIA) sound
            // WebRTC's own memory says big-endian until told otherwise; the copy of the view leaves its place alone.
            else tone.through(sound.duplicate().order(ByteOrder.nativeOrder()), track.sampleRate, track.channelCount)
        } catch (e: RuntimeException) {
            if (!told) Log.w("Matty", "The stream's sound can't be changed", e)
            told = true
            // As it was made, but only where it may be that loud.
            if (tone.volume == 1.0) sound else ByteBuffer.allocateDirect(bytes)
        }
        return track.write(out, bytes, mode)
    }
}
