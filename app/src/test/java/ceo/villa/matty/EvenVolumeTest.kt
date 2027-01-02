package ceo.villa.matty

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import ceo.villa.matty.ui.components.EvenVolumeProcessor
import ceo.villa.matty.ui.components.PlaybackGain
import ceo.villa.matty.ui.components.SoundLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
            val p = EvenVolumeProcessor { true }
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
        val p = EvenVolumeProcessor { true }
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val quiet = tone(0.05, 0.5, 48_000, 2, floats = false)
        val was = samples(quiet.duplicate().order(ByteOrder.nativeOrder()), false)
        p.queueInput(quiet)
        assertTrue(was.contentEquals(samples(p.output, false)))
        assertThrows(AudioProcessor.UnhandledAudioFormatException::class.java) {
            EvenVolumeProcessor { true }.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_24BIT))
        }
    }

    private fun EvenVolumeProcessor.heard(b: ByteBuffer): DoubleArray { queueInput(b); return samples(output, false) }

    private fun processor(rate: Int = 48_000, channels: Int = 2, on: () -> Boolean) = EvenVolumeProcessor(on = on).apply {
        configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
        flush()
    }

    @Test fun `switched while something plays, that is heard at once, and off means untouched`() {
        var on = false
        val p = processor { on }
        val loud = tone(0.9, 1.0, 48_000, 2, floats = false)
        val made = samples(loud.duplicate().order(ByteOrder.nativeOrder()), false)
        fun play() = p.heard(loud.duplicate().order(ByteOrder.nativeOrder()))
        val end = 96_000 - 9_600 until 96_000
        assertTrue("off: as it was made", made.contentEquals(play()))
        on = true
        assertEquals(PlaybackGain.TARGET, rms(play().sliceArray(end)), 0.01)
        on = false
        val back = play()
        assertTrue("within 20 ms", made.sliceArray(1920 until 96_000).contentEquals(back.sliceArray(1920 until 96_000)))
        assertTrue("and without a click", (2 until 1920).maxOf { abs(back[it] - back[it - 2]) } < 0.9 * 2 * PI * 440 / 48_000 * 1.1)
        assertTrue(made.contentEquals(play()))
        on = true
        assertTrue("on again starts from how loud it was made", rms(play().sliceArray(0 until 200)) > 0.3)
    }

    /** How the player really drives it: asked for sound before it was given any. */
    @Test fun `a player gets through its start, a jump and its end, switched on or off`() {
        for (on in listOf(true, false)) {
            val line = AudioProcessingPipeline(com.google.common.collect.ImmutableList.of(EvenVolumeProcessor { on }))
            repeat(2) {
                line.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
                repeat(2) {
                    line.flush(AudioProcessor.StreamMetadata.DEFAULT)
                    assertTrue(line.isOperational)
                    assertEquals(0, line.output.remaining())
                    val b = tone(0.9, 0.5, 48_000, 2, floats = false)
                    var heard = 0
                    while (b.hasRemaining()) {
                        line.queueInput(b)
                        val out = line.output
                        heard += out.remaining()
                        out.position(out.limit())
                    }
                    assertEquals("on: $on", 96_000, heard)
                }
                line.queueEndOfStream()
                while (!line.isEnded) line.output.let { it.position(it.limit()) }
                line.reset()
            }
        }
    }

    @Test fun `a jump in a loud video doesn't start loud again, nor one dragged about in the clip editor`() {
        val p = processor { true }
        p.heard(tone(0.9, 1.0, 48_000, 2, floats = false))
        p.flush()
        assertTrue(rms(p.heard(tone(0.9, 0.02, 48_000, 2, floats = false))) < 0.15)
        // While a handle is held the editor's player lets go of the sound, and flushes what it has let go of.
        p.flush()
        p.reset()
        p.flush()
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        assertTrue(rms(p.heard(tone(0.9, 0.02, 48_000, 2, floats = false))) < 0.15)
    }

    @Test fun `the level is that of the last 80 ms, by the louder side`() {
        val rate = 48_000
        val l = SoundLevel(2, rate)
        fun step(left: Double, right: Double, n: Int = rate / 50) = l.after(doubleArrayOf(left * left * n, right * right * n), n)
        repeat(4) { step(0.1, 0.0) }
        assertEquals("one silent side doesn't make it quieter", 0.1, step(0.1, 0.0), 1e-9)
        assertEquals("one loud moment counts for a quarter", sqrt((0.25 + 3 * 0.01) / 4), step(0.5, 0.0), 1e-9)
        repeat(3) { step(0.0, 0.3) }
        assertEquals("80 ms later only that counts", 0.3, step(0.0, 0.3), 1e-9)
    }

    @Test fun `it doesn't matter how the player cuts the sound up`() {
        val loud = samples(tone(0.7, 2.0, 44_100, 2, floats = false), false)
        fun cut(frames: Int): Double {
            val p = processor(44_100) { true }
            val heard = ArrayList<Double>()
            for (from in 0 until loud.size step frames * 2) {
                val to = minOf(loud.size, from + frames * 2)
                val b = ByteBuffer.allocateDirect((to - from) * 2).order(ByteOrder.nativeOrder())
                for (i in from until to) b.putShort((loud[i] * 32768).toInt().toShort())
                b.flip()
                heard += p.heard(b).asList()
            }
            assertEquals("nothing is lost", loud.size, heard.size)
            return rms(heard.takeLast(8_820).toDoubleArray())
        }
        val whole = cut(88_200)
        for (frames in listOf(441, 882, 960, 1024, 1152, 4096)) assertEquals("$frames at a time", whole, cut(frames), 0.002)
    }

    @Test fun `no player is made without it`() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val made = main.walk().filter { it.extension == "kt" }.flatMap { f -> f.readLines().filter { "ExoPlayer.Builder(" in it }.map { f.name to it } }.toList()
        assertEquals(made.toString(), 2, made.size)
        for ((name, line) in made) assertTrue("$name: $line", "renderersFor(" in line && "settings.value.evenVolume }" in line)
    }
}
