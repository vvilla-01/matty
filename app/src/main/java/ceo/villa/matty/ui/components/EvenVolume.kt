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
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How loud a video or a live stream plays while "Even out volume" is on: turned down quickly when
 * it gets loud, and back up slowly once it is quiet again. Never louder than it was made, so nothing
 * distorts and no hiss is brought up. The same numbers as Matty on the computer.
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
 * How loud the last 80 ms were (root mean square, full scale 1), by the louder channel: what Matty on
 * the computer goes by. Over less, a drum or a hard consonant alone would turn everything down.
 */
internal class SoundLevel(private val channels: Int, rate: Int) {
    private val slot = max(1, rate / STEPS_A_SECOND)
    private val energy = Array(SLOTS) { DoubleArray(channels) }
    private val frames = IntArray(SLOTS)
    private var at = 0

    /** The level after [n] more frames, whose squares add up to [squares] in each channel. */
    fun after(squares: DoubleArray, n: Int): Double {
        if (frames[at] >= slot) {
            at = (at + 1) % SLOTS
            energy[at].fill(0.0)
            frames[at] = 0
        }
        for (c in 0 until channels) energy[at][c] += squares[c]
        frames[at] += n
        val all = frames.sum()
        var loudest = 0.0
        for (c in 0 until channels) loudest = max(loudest, energy.sumOf { it[c] })
        return if (all > 0) sqrt(loudest / all) else 0.0
    }

    companion object {
        /** Measured, and turned down, 20 ms at a time. */
        const val STEPS_A_SECOND = 50
        private const val SLOTS = 4
    }
}

/**
 * [PlaybackGain] over the sound a player decoded, before it reaches the speaker: measured and
 * turned down in short steps, each step easing into the next so the change is not heard as a click.
 * While it isn't [on], the sound passes as it is; switched meanwhile, that is heard at once. On top
 * of it comes the [volume] it may be heard at, from 0 to 1, which the evening out takes no notice of.
 *
 * One for each player, and so for each video. Whatever the player starts over meanwhile (a jump to
 * another place, a handle dragged in the clip editor) keeps the gain, or a loud video would start
 * loud again each time.
 */
@OptIn(UnstableApi::class)
internal class EvenVolumeProcessor(private val volume: () -> Double = { 1.0 }, private val on: () -> Boolean) : BaseAudioProcessor() {
    private val gain = PlaybackGain()
    /** The volume the last step ended at. */
    private var reached = 1.0
    private var level = SoundLevel(1, 1)
    private var squares = DoubleArray(1)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    /** The start, or a jump to another place: what was measured before it doesn't count any more. */
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) = measureAfresh()

    private fun measureAfresh() {
        // The player also flushes one it has reset, which has no format: there is no sound to measure then.
        val channels = max(1, inputAudioFormat.channelCount)
        level = SoundLevel(channels, inputAudioFormat.sampleRate)
        squares = DoubleArray(channels)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // The player asks for sound before it has any to give.
        if (!inputBuffer.hasRemaining()) return
        val channels = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        val floats = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val width = if (floats) 4 else 2
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val even = on()
        val volume = volume()
        if (!even && gain.value == 1.0 && reached == 1.0 && volume == 1.0) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        val step = max(1, rate / SoundLevel.STEPS_A_SECOND) * channels
        while (inputBuffer.remaining() >= width) {
            val n = min(step, inputBuffer.remaining() / width)
            val was = reached
            if (even) {
                val from = inputBuffer.position()
                squares.fill(0.0)
                for (i in 0 until n) {
                    val v = if (floats) inputBuffer.getFloat(from + 4 * i).toDouble() else inputBuffer.getShort(from + 2 * i) / 32768.0
                    squares[i % channels] += v * v
                }
                gain.update(level.after(squares, n / channels), n.toDouble() / channels / rate)
            } else if (gain.value != 1.0) {
                // Just switched off: back to how loud it was made, within this one step.
                gain.reset()
                measureAfresh()
            }
            val now = gain.value * volume
            reached = now
            for (i in 0 until n) {
                val g = was + (now - was) * (i + 1) / n
                if (floats) out.putFloat((inputBuffer.getFloat() * g).toFloat()) else out.putShort((inputBuffer.getShort() * g).toInt().toShort())
            }
        }
        // Never part of a sample in practice; taken all the same, as the player waits for the buffer to be used up.
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }
}

/** A player's parts, with [EvenVolumeProcessor] in its sound's way: [even] says whether to even it out, asked all along. */
@OptIn(UnstableApi::class)
internal fun renderersFor(context: Context, even: () -> Boolean): DefaultRenderersFactory =
    object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
                .setAudioProcessors(arrayOf<AudioProcessor>(EvenVolumeProcessor(on = even)))
                .build()
    }
