package ceo.villa.matty.plugins.villanet

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns decoded sound, whatever its sample rate and number of channels, into mono at 48 kHz, a
 * piece at a time: the channels are averaged, and the rate is changed with a windowed sinc filter,
 * which keeps what is above the lower rate's half out instead of letting it fold back as noise.
 * Each piece's samples go to [out] as they are ready; [finish] gives the last of them.
 *
 * Not thread-safe: one file, one of these.
 */
internal class MonoResampler(private val from: Int, private val to: Int = SOUND_RATE, private val out: (ShortArray, Int) -> Unit) {
    init { require(from in RATES) { "A sample rate of $from can't be used" } }

    private val same = from == to
    /** Below 1 when the rate goes down: the filter then lets only so much through, and is that much longer. */
    private val scale = min(1.0, to / from.toDouble())
    private val half = ceil(ZEROS / scale).toInt()
    private val taps = 2 * half
    private val table = if (same) FloatArray(0) else sincTable()

    /** The last samples that came in, starting [half] - 1 before the one the next output is at. */
    private var held = FloatArray(8192)
    private var heldCount = 0
    /** The input sample [held] starts at (counted with the silence before the first). */
    private var heldFrom = -(half - 1).toLong()
    private var taken = 0L
    private var given = 0L
    private val ready = ShortArray(4096)
    private var readyCount = 0

    init { heldCount = half - 1 }

    /** [frames] of [channels] interleaved samples, each between -1 and 1. */
    fun feed(samples: FloatArray, frames: Int, channels: Int) {
        if (frames <= 0) return
        room(frames)
        for (f in 0 until frames) {
            var sum = 0f
            for (ch in 0 until channels) sum += samples[f * channels + ch]
            held[heldCount++] = sum / channels
        }
        taken += frames
        produce(taken - half)
        flush()
    }

    /** What is left once the last piece went in. */
    fun finish() {
        if (!same) {
            room(half)
            held.fill(0f, heldCount, heldCount + half)
            heldCount += half
        }
        produce(taken)
        flush()
    }

    /** Everything whose place in the input is before [until]. */
    private fun produce(until: Long) {
        if (same) {
            val n = heldCount - (half - 1)
            for (i in 0 until n) give(held[half - 1 + i])
            heldCount = half - 1
            return
        }
        while (true) {
            // Worked out from the count each time, so that nothing adds up over a long file.
            val at = given * from
            val whole = at / to
            if (whole >= until) break
            val phase = (at % to).toDouble() / to * PHASES
            val row = phase.toInt()
            val between = (phase - row).toFloat()
            val start = (whole - (half - 1) - heldFrom).toInt()
            var a = row * taps
            var b = a + taps
            var sum = 0f
            for (i in 0 until taps) {
                val h = table[a++]
                sum += held[start + i] * (h + (table[b++] - h) * between)
            }
            give(sum)
            given++
        }
        // What the next output no longer reaches back to goes.
        val keepFrom = given * from / to - (half - 1)
        val gone = min(heldCount.toLong(), keepFrom - heldFrom).toInt()
        if (gone > 0) {
            held.copyInto(held, 0, gone, heldCount)
            heldCount -= gone
            heldFrom += gone
        }
    }

    private fun room(more: Int) {
        if (heldCount + more > held.size) held = held.copyOf(max(held.size * 2, heldCount + more))
    }

    private fun give(sample: Float) {
        ready[readyCount++] = (sample * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        if (readyCount == ready.size) flush()
    }

    private fun flush() {
        if (readyCount > 0) out(ready, readyCount)
        readyCount = 0
    }

    /** The filter at [PHASES] places between two samples, and at the next one: what lies between two rows is drawn from both. */
    private fun sincTable(): FloatArray {
        val rows = FloatArray((PHASES + 1) * taps)
        // A little under half the lower rate, which leaves the filter room to fall.
        val cut = scale * 0.94
        val window = bessel(KAISER)
        for (p in 0..PHASES) {
            var sum = 0.0
            for (i in 0 until taps) {
                val t = i - (half - 1) - p / PHASES.toDouble()
                val x = t / half
                val shape = if (x <= -1 || x >= 1) 0.0 else bessel(KAISER * sqrt(1 - x * x)) / window
                val angle = PI * cut * t
                val h = cut * (if (t == 0.0) 1.0 else sin(angle) / angle) * shape
                rows[p * taps + i] = h.toFloat()
                sum += h
            }
            // Every row passes a steady level on exactly as it is.
            for (i in 0 until taps) rows[p * taps + i] = (rows[p * taps + i] / sum).toFloat()
        }
        return rows
    }

    private fun bessel(x: Double): Double {
        var sum = 1.0
        var term = 1.0
        var k = 1
        while (term > sum * 1e-12) {
            term *= (x / (2 * k)) * (x / (2 * k))
            sum += term
            k++
        }
        return sum
    }

    companion object {
        /** What decoders give; anything else is a file that isn't what it says. */
        val RATES = 4_000..768_000
        private const val ZEROS = 16
        private const val PHASES = 512
        private const val KAISER = 8.0
    }
}
