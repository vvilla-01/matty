package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.ui.components.PlaybackGain
import ceo.villa.matty.ui.components.SoundLevel
import org.webrtc.AudioTrackSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * "Even out volume" for a live stream. WebRTC plays the sound itself and lets nobody change it on
 * the way, but it shows what it decoded, as it was before the volume it plays it at. So the sound
 * is measured here, on WebRTC's own audio thread, and [turn] is told whenever the stream's volume
 * should follow; it then [take]s the new one. That is heard 10 to 20 ms later, as Matty on the
 * computer does it, and by the same numbers ([PlaybackGain]).
 *
 * One for each session: the next one starts at the volume it was made.
 */
internal class StreamEvenness(private val turn: () -> Unit) : AudioTrackSink {
    private val loudness = PlaybackGain()
    private var level: SoundLevel? = null
    private var squares = DoubleArray(0)
    private var rate = 0
    /** Measured since the last step. */
    private var frames = 0

    /** What [turn] was last told of. */
    @Volatile private var gain = 1.0
    private val told = AtomicBoolean(false)

    /** The volume the stream should have now, from 0 to 1. Any thread. */
    fun take(): Double {
        told.set(false)
        return gain
    }

    /** Ten milliseconds of sound. [data] is WebRTC's own memory, good for the length of this call only. */
    override fun onData(data: ByteBuffer, bitsPerSample: Int, sampleRate: Int, numberOfChannels: Int, numberOfFrames: Int, absoluteCaptureTimestampMs: Long) {
        if (bitsPerSample != 16 || sampleRate <= 0 || numberOfChannels <= 0 || numberOfFrames <= 0) return
        val count = numberOfFrames * numberOfChannels
        if (data.capacity() < 2 * count) return
        var level = level
        if (level == null || sampleRate != rate || numberOfChannels != squares.size) {
            level = SoundLevel(numberOfChannels, sampleRate).also { this.level = it }
            squares = DoubleArray(numberOfChannels)
            rate = sampleRate
            frames = 0
        }
        // A buffer made in native code says big-endian until told otherwise.
        data.order(ByteOrder.nativeOrder())
        for (i in 0 until count) {
            val v = data.getShort(2 * i) / 32768.0
            squares[i % numberOfChannels] += v * v
        }
        frames += numberOfFrames
        if (frames < sampleRate / SoundLevel.STEPS_A_SECOND) return
        val now = loudness.update(level.after(squares, frames), frames.toDouble() / sampleRate)
        squares.fill(0.0)
        frames = 0
        // Less than a twentieth of a decibel: nobody hears it, and it adds up until it is more.
        if (abs(now - gain) < 0.005 * gain) return
        gain = now
        // Told once until it has been taken: a busy moment doesn't leave a queue of old volumes behind.
        if (told.compareAndSet(false, true)) turn()
    }
}
