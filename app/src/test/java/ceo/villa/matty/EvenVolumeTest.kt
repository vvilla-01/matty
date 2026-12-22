package ceo.villa.matty

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import ceo.villa.matty.ui.components.EvenVolumeProcessor
import ceo.villa.matty.ui.components.PlaybackGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** "Even out volume": loud passages come down to how loud talk is, quiet ones are left as they are. */
class EvenVolumeTest {
    private fun PlaybackGain.hear(rms: Double, seconds: Double): Double { repeat((seconds / 0.02).toInt()) { update(rms, 0.02) }; return value }

    @Test fun `a loud passage is turned down fast, and comes back slowly`() {
        val g = PlaybackGain()
        val after = g.hear(rms = 0.5, seconds = 0.2)
        assertEquals("a fifth of a second is enough", 0.25, after, 0.01)
        assertTrue("not at once", PlaybackGain().update(0.5, 0.02) > 0.5)
        val back = g.hear(rms = 0.05, seconds = 0.5)
        assertTrue("still well down half a second later: $back", back < 0.5)
        assertTrue(g.hear(rms = 0.05, seconds = 15.0) > 0.99)
    }

    @Test fun `it never makes anything louder, and holds through silence`() {
        val g = PlaybackGain()
        assertEquals(1.0, g.hear(rms = 0.01, seconds = 5.0), 0.0)
        val low = g.hear(rms = 0.9, seconds = 1.0)
        assertEquals(low, g.hear(rms = 0.0, seconds = 10.0), 0.0)
        assertEquals(low, g.update(Double.NaN, 0.02), 0.0)
        assertEquals("a step no player makes", low, g.update(0.01, 5.0), 0.0)
        g.reset()
        assertEquals(1.0, g.value, 0.0)
    }

    private fun tone(level: Double, seconds: Double, rate: Int, channels: Int, floats: Boolean): ByteBuffer {
        val frames = (rate * seconds).toInt()
        val b = ByteBuffer.allocateDirect(frames * channels * if (floats) 4 else 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) repeat(channels) {
            val v = level * sin(2 * PI * 440 * i / rate)
            if (floats) b.putFloat(v.toFloat()) else b.putShort((v * 32767).toInt().toShort())
        }
        b.flip()
        return b
    }

    private fun samples(b: ByteBuffer, floats: Boolean): DoubleArray =
        DoubleArray(b.remaining() / if (floats) 4 else 2) { if (floats) b.getFloat().toDouble() else b.getShort() / 32768.0 }

    private fun rms(d: DoubleArray) = sqrt(d.sumOf { it * it } / d.size)

    @Test fun `the sound itself comes down, sample for sample in its own shape and length`() {
        for (floats in listOf(false, true)) for (channels in listOf(1, 2)) {
            val p = EvenVolumeProcessor()
            val format = AudioProcessor.AudioFormat(44_100, channels, if (floats) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT)
            assertEquals(format, p.configure(format))
            p.flush()
            assertTrue(p.isActive)
            val loud = tone(0.9, 1.0, 44_100, channels, floats)
            val size = loud.remaining()
            p.queueInput(loud)
            assertEquals("all of it is taken", 0, loud.remaining())
            val out = p.output
            assertEquals(size, out.remaining())
            val heard = samples(out, floats)
            // The first moment is still loud, the last tenth of a second is at the level of talk.
            assertTrue(rms(heard.copyOfRange(0, 200 * channels)) > 0.3)
            assertEquals(PlaybackGain.TARGET, rms(heard.copyOfRange(heard.size - 4410 * channels, heard.size)), 0.01)
            // No step between two samples is larger than the tone's own.
            val step = (channels until heard.size).maxOf { abs(heard[it] - heard[it - channels]) }
            assertTrue("a click of $step", step < 0.9 * 2 * PI * 440 / 44_100 * 1.05)
        }
    }

    @Test fun `quiet sound passes as it is, and a kind it doesn't know is refused`() {
        val p = EvenVolumeProcessor()
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val quiet = tone(0.05, 0.5, 48_000, 2, floats = false)
        val was = samples(quiet.duplicate().order(ByteOrder.nativeOrder()), false)
        p.queueInput(quiet)
        assertTrue(was.contentEquals(samples(p.output, false)))
        assertThrows(AudioProcessor.UnhandledAudioFormatException::class.java) {
            EvenVolumeProcessor().configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT))
        }
    }
}
