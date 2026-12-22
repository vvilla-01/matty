package ceo.villa.matty

import android.media.AudioFormat
import ceo.villa.matty.plugins.villanet.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Evening a sound out, against levels known in advance (the ones the web panel is held to), and getting any file to mono at 48 kHz. */
class SoundLoudnessTest {
    private fun sine(seconds: Double, amplitude: Double, hz: Double = 997.0, rate: Int = SOUND_RATE) =
        FloatArray((seconds * rate).toInt()) { (amplitude * sin(2 * PI * hz * it / rate)).toFloat() }

    private fun peak(samples: FloatArray) = samples.maxOf { abs(it) }.toDouble()

    @Test
    fun aToneOfKnownLevelReadsAsIt() {
        assertEquals(-20.0, integratedLoudness(sine(3.0, 0.1414)), 0.1)
        assertEquals("full scale, as the standard says", -3.01, integratedLoudness(sine(3.0, 1.0)), 0.1)
    }

    @Test
    fun silenceIsLeftOutOfWhatIsMeasured() {
        val half = FloatArray(4 * SOUND_RATE).also { sine(2.0, 0.1414).copyInto(it) }
        assertEquals("two seconds of tone, two of nothing", -20 + 10 * log10(18.5 / 20), integratedLoudness(half), 0.05)
        assertEquals("shorter than a block", -20 + 10 * log10(0.3 / 0.4), integratedLoudness(sine(0.3, 0.1414)), 0.15)
        assertEquals(Double.NEGATIVE_INFINITY, integratedLoudness(FloatArray(SOUND_RATE)), 0.0)
        assertTrue("and silence is refused, not raised", levelled(FloatArray(SOUND_RATE)).silent)
        assertTrue(levelled(FloatArray(0)).silent)
    }

    @Test
    fun quietAndLoudComeOutAlike() {
        for (amplitude in listOf(0.01, 0.1, 0.9)) {
            val made = levelled(sine(2.0, amplitude, 440.0)).samples
            assertEquals("a tone at $amplitude", -20.0, integratedLoudness(made), 0.3)
            assertTrue(peak(made) <= PEAK_MOST + 1e-6)
            assertNull("and the server takes it", ceilingTrouble(made))
        }
    }

    @Test
    fun aClickIsHeldUnderTheCeilingAndTheRestKeepsItsLevel() {
        val pcm = sine(2.0, 0.05, 440.0)
        pcm[SOUND_RATE] = 1f
        val made = levelled(pcm).samples
        assertTrue(peak(made) <= PEAK_MOST + 1e-6)
        assertEquals(-20.0, integratedLoudness(made), 0.5)
        val quiet = sine(0.5, 0.3)
        assertArrayEquals("nothing over the ceiling, nothing changed", quiet, limited(quiet), 0f)
        assertTrue(peak(limited(sine(0.5, 1.0))) <= PEAK_MOST + 1e-6)
    }

    @Test
    fun itStartsAndEndsWithoutAClick() {
        val made = levelled(FloatArray(SOUND_RATE) { if (it % 100 < 50) 0.5f else -0.5f }).samples
        assertEquals(0f, made.first(), 0f)
        assertEquals(0f, made.last(), 0f)
        assertTrue(abs(made[100]) < abs(made[SOUND_RATE / 2]))
    }

    @Test
    fun whatIsTooShortIsFilledUpWithSilence() {
        val short = atLeastShortest(sine(0.1, 0.5))
        assertEquals(SOUND_RATE / 4, short.size)
        assertTrue(short.drop(SOUND_RATE / 10).all { it == 0f })
        val long = sine(0.3, 0.5)
        assertTrue(atLeastShortest(long) === long)
        val made = atLeastShortest(levelled(sine(0.1, 0.5)).samples)
        assertNull("still within what the server allows", ceilingTrouble(made))
    }

    @Test
    fun theWavesBarsFollowTheSound() {
        val meter = PeakMeter()
        val quietThenLoud = shortsOf(sine(0.5, 0.1) + sine(0.5, 0.8) + FloatArray(1_000))
        // In pieces, as a decoder gives it.
        quietThenLoud.toList().chunked(1_777).forEach { meter.feed(it.toShortArray()) }
        val peaks = meter.shown()
        assertEquals("one for each 50 ms, and one for the rest", 21, peaks.size)
        assertEquals(0.125f, peaks[3], 0.01f)
        assertEquals(1f, peaks[15], 0.01f)
        assertEquals(0f, peaks[20], 0f)
        assertEquals("silence", listOf(0f, 0f), PeakMeter().apply { feed(ShortArray(4_800)) }.shown().toList())
        assertEquals(0, PeakMeter().shown().size)
    }

    // ---- from any rate ----

    private fun resampled(from: Int, samples: FloatArray, channels: Int = 1, piece: Int = 1_000): FloatArray {
        val out = ArrayList<Short>()
        val r = MonoResampler(from) { s, n -> for (i in 0 until n) out += s[i] }
        var at = 0
        val frames = samples.size / channels
        while (at < frames) {
            val n = minOf(piece, frames - at)
            r.feed(samples.copyOfRange(at * channels, (at + n) * channels), n, channels)
            at += n
        }
        r.finish()
        return floatsOf(out.toShortArray())
    }

    private fun rms(samples: FloatArray) = sqrt(samples.sumOf { it.toDouble() * it } / samples.size)

    @Test
    fun aToneIsTheSameToneFromEveryRate() {
        for (rate in listOf(8_000, 11_025, 16_000, 22_050, 32_000, 44_100, 48_000, 88_200, 96_000, 192_000)) {
            val out = resampled(rate, sine(1.0, 0.5, 1_000.0, rate))
            assertEquals("$rate: as long", SOUND_RATE.toDouble(), out.size.toDouble(), 2.0)
            val want = sine(1.0, 0.5, 1_000.0)
            // The ends aside, where there is nothing beyond the sound to filter with.
            val off = (2_000 until out.size - 2_000).maxOf { abs(out[it] - want[it]) }
            assertTrue("$rate: off by $off", off < 0.002)
        }
    }

    @Test
    fun whatIsAboveHalfTheRateIsKeptOut() {
        // 30 kHz can't be heard, and at 48 kHz it would come back as 18 kHz.
        val out = resampled(96_000, sine(1.0, 0.5, 30_000.0, 96_000))
        assertTrue("${rms(out)}", rms(out.copyOfRange(2_000, out.size - 2_000)) < 0.001)
    }

    @Test
    fun thePiecesItComesInChangeNothing() {
        val tone = sine(0.3, 0.5, 700.0, 44_100)
        val whole = resampled(44_100, tone, piece = tone.size)
        assertArrayEquals(whole, resampled(44_100, tone, piece = 1), 0f)
        assertArrayEquals(whole, resampled(44_100, tone, piece = 1_024), 0f)
    }

    @Test
    fun channelsAreAveraged() {
        val left = sine(0.5, 0.8, 500.0, 44_100)
        val both = FloatArray(left.size * 2) { if (it % 2 == 0) left[it / 2] else 0f }
        val out = resampled(44_100, both, channels = 2)
        assertEquals(0.4 / sqrt(2.0), rms(out.copyOfRange(1_000, out.size - 1_000)), 0.002)
        val opposite = FloatArray(left.size * 2) { if (it % 2 == 0) left[it / 2] else -left[it / 2] }
        assertEquals(0.0, rms(resampled(44_100, opposite, channels = 2)), 1e-4)
    }

    @Test
    fun aRateNoSoundHasIsRefused() {
        for (rate in listOf(0, -1, 1_000, 1_000_000)) assertTrue("$rate", runCatching { MonoResampler(rate) { _, _ -> } }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun aDecodersSamplesAreReadInEveryKindItGives() {
        fun read(encoding: Int, size: Int, put: ByteBuffer.() -> Unit): FloatArray? {
            val b = ByteBuffer.allocate(size).order(ByteOrder.nativeOrder()).apply(put).flip() as ByteBuffer
            val into = FloatArray(8)
            return pcmFloats(b, encoding, into)?.let { into.copyOf(it) }
        }
        assertArrayEquals(floatArrayOf(0.5f, -1f), read(AudioFormat.ENCODING_PCM_16BIT, 4) { putShort(16_384); putShort(-32_768) }, 0f)
        assertArrayEquals(floatArrayOf(0.25f, 1f, 0f), read(AudioFormat.ENCODING_PCM_FLOAT, 12) { putFloat(0.25f); putFloat(3f); putFloat(Float.NaN) }, 0f)
        assertArrayEquals(floatArrayOf(0f, -1f), read(AudioFormat.ENCODING_PCM_8BIT, 2) { put(128.toByte()); put(0) }, 0f)
        assertArrayEquals(floatArrayOf(-0.5f), read(AudioFormat.ENCODING_PCM_32BIT, 4) { putInt(-1_073_741_824) }, 0f)
        // -0.5 in three bytes, the least first.
        if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN) assertArrayEquals(floatArrayOf(-0.5f), read(AudioFormat.ENCODING_PCM_24BIT_PACKED, 3) { put(0); put(0); put(0xC0.toByte()) }, 0f)
        assertNull("a kind no decoder should give", read(AudioFormat.ENCODING_AC3, 4) { putInt(0) })
    }
}
