package ceo.villa.matty.ui.components

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How loud a video plays while "Even out volume" is on: turned down quickly when it gets loud, and
 * back up slowly once it is quiet again. Never louder than it was made, so nothing distorts and
 * no hiss is brought up. The same numbers as Matty on the computer.
 */
internal class PlaybackGain {
    var value = 1.0
        private set

    /** The gain after [seconds] of sound whose level (root mean square, full scale 1) is [rms]. */
    fun update(rms: Double, seconds: Double): Double {
        // Through a pause the level holds, or the next word would come out too loud.
        if (!rms.isFinite() || rms < FLOOR || !(seconds > 0 && seconds <= 1)) return value
        val goal = min(1.0, TARGET / rms)
        val tau = if (goal < value) 0.035 else 2.0
        value = goal + (value - goal) * exp(-seconds / tau)
        return value
    }

    fun reset() { value = 1.0 }

    companion object {
        /** About 18 dB under full scale: how loud talk is on most recordings. */
        const val TARGET = 0.125
        const val FLOOR = 0.003
    }
}

/**
 * [PlaybackGain] over the sound a player decoded, before it reaches the speaker: measured and
 * turned down in short steps, each step easing into the next so the change is not heard as a click.
 */
@OptIn(UnstableApi::class)
internal class EvenVolumeProcessor : BaseAudioProcessor() {
    private val gain = PlaybackGain()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        val floats = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val width = if (floats) 4 else 2
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val step = maxOf(1, rate / STEPS_A_SECOND) * channels
        while (inputBuffer.remaining() >= width) {
            val n = min(step, inputBuffer.remaining() / width)
            val from = inputBuffer.position()
            var sum = 0.0
            for (i in 0 until n) {
                val v = if (floats) inputBuffer.getFloat(from + 4 * i).toDouble() else inputBuffer.getShort(from + 2 * i) / 32768.0
                sum += v * v
            }
            val was = gain.value
            val now = gain.update(sqrt(sum / n), n.toDouble() / channels / rate)
            for (i in 0 until n) {
                val g = was + (now - was) * (i + 1) / n
                if (floats) out.putFloat((inputBuffer.getFloat() * g).toFloat()) else out.putShort((inputBuffer.getShort() * g).toInt().toShort())
            }
        }
        // Never part of a sample in practice; taken all the same, as the player waits for the buffer to be used up.
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    /** The player is done. A jump to another place keeps the level, or a loud video would start loud again each time. */
    override fun onReset() = gain.reset()

    private companion object {
        /** 20 ms at a time. */
        const val STEPS_A_SECOND = 50
    }
}

/** A player's parts, with [EvenVolumeProcessor] in its sound's way when [even]. */
@OptIn(UnstableApi::class)
internal fun renderersFor(context: Context, even: Boolean): DefaultRenderersFactory =
    if (!even) DefaultRenderersFactory(context)
    else object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf<AudioProcessor>(EvenVolumeProcessor()))
                .build()
    }
