package ceo.villa.matty.plugins.villanet

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// How loud a sound is, and making every sound on the board about as loud as every other before it
// is encoded: the web panel's loudness.ts, number for number.
//
// ITU-R BS.1770-4's integrated loudness for one channel at 48 kHz: the K-weighting (a high shelf
// and a high-pass), mean squares over blocks of 400 ms a tenth of a second apart, the absolute gate
// at -70 LUFS and the relative one 10 LU under the blocks that pass it. A sound shorter than 400 ms
// is one block, padded with silence. Then a gain to -20 LUFS, and a peak limiter that looks 5 ms
// ahead and holds it under -1 dBFS.

internal const val LOUDNESS_BLOCK = SOUND_RATE * 400 / 1000
internal const val LOUDNESS_STEP = SOUND_RATE * 100 / 1000
internal const val TARGET_LUFS = -20.0
/** -1 dBFS. */
internal val PEAK_MOST: Double = 10.0.pow(-1 / 20.0)
private const val LOOK_AHEAD = SOUND_RATE * 5 / 1000
/** After a peak was turned down, back up over 50 ms. */
private const val RELEASE = 1.0 / (SOUND_RATE * 0.05)
private const val FADE = SOUND_RATE * 5 / 1000

private class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0
    fun step(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1; x1 = x
        y2 = y1; y1 = y
        return y
    }
}

/** [samples] through the standard's two filters, with its own coefficients for 48 kHz. */
internal fun kWeighted(samples: FloatArray): FloatArray {
    val shelf = Biquad(1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585)
    val highPass = Biquad(1.0, -2.0, 1.0, -1.99004745483398, 0.99007225036621)
    return FloatArray(samples.size) { highPass.step(shelf.step(samples[it].toDouble())).toFloat() }
}

internal fun loudnessOf(meanSquare: Double): Double = if (meanSquare > 0) -0.691 + 10 * log10(meanSquare) else Double.NEGATIVE_INFINITY

private fun blockPowers(weighted: FloatArray): List<Double> {
    fun sum(from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += weighted[i].toDouble() * weighted[i]
        return s
    }
    if (weighted.size < LOUDNESS_BLOCK) return listOf(sum(0, weighted.size) / LOUDNESS_BLOCK)
    return (0..weighted.size - LOUDNESS_BLOCK step LOUDNESS_STEP).map { sum(it, it + LOUDNESS_BLOCK) / LOUDNESS_BLOCK }
}

/** Integrated loudness in LUFS; minus infinity when nothing is above the absolute gate, which is silence. */
internal fun integratedLoudness(samples: FloatArray): Double {
    val audible = blockPowers(kWeighted(samples)).filter { loudnessOf(it) > -70 }
    if (audible.isEmpty()) return Double.NEGATIVE_INFINITY
    val relative = loudnessOf(audible.average()) - 10
    return loudnessOf(audible.filter { loudnessOf(it) > relative }.average())
}

/**
 * [samples] held under [ceiling] by gain alone: each sample's gain reaches what its loudest
 * neighbour in the next 5 ms needs in a straight line, so that a peak is met already turned down
 * rather than cut off, and comes back up over 50 ms.
 */
internal fun limited(samples: FloatArray, ceiling: Double = PEAK_MOST): FloatArray {
    val n = samples.size
    val needs = FloatArray(n)
    var any = false
    for (i in 0 until n) {
        val level = abs(samples[i].toDouble())
        needs[i] = if (level > ceiling) (ceiling / level).toFloat() else 1f
        any = any || needs[i] < 1f
    }
    if (!any) return samples.copyOf()
    // Where the next sample that must be turned down is, so that a quiet stretch costs nothing.
    val next = IntArray(n + 1)
    next[n] = n
    for (i in n - 1 downTo 0) next[i] = if (needs[i] < 1f) i else next[i + 1]
    val out = FloatArray(n)
    var gain = 1.0
    for (i in 0 until n) {
        var wanted = 1.0
        var ahead = next[i] - i
        while (ahead <= LOOK_AHEAD && i + ahead < n) {
            val need = needs[i + ahead].toDouble()
            if (need < 1) wanted = min(wanted, need + (1 - need) * (ahead / LOOK_AHEAD.toDouble()))
            ahead++
        }
        gain = min(wanted, gain + RELEASE)
        out[i] = (samples[i] * gain).toFloat()
    }
    return out
}

/** A sound made ready for the board, and what it measured before; [silent] when there was nothing to hear. */
internal class Levelled(val samples: FloatArray, val loudness: Double) {
    val silent: Boolean get() = !loudness.isFinite()
}

/** [samples] with 5 ms fades at both ends, so that it starts and stops without a click, brought to [TARGET_LUFS] and held under [PEAK_MOST]. */
internal fun levelled(samples: FloatArray): Levelled {
    val faded = samples.copyOf()
    val fade = min(FADE, faded.size / 2)
    for (i in 0 until fade) {
        val shape = i / fade.toFloat()
        faded[i] *= shape
        faded[faded.size - 1 - i] *= shape
    }
    val loudness = integratedLoudness(faded)
    if (!loudness.isFinite()) return Levelled(faded, loudness)
    val gain = 10.0.pow((TARGET_LUFS - loudness) / 20)
    return Levelled(limited(FloatArray(faded.size) { (faded[it] * gain).toFloat() }), loudness)
}

private const val SHORTEST_SAMPLES = (SOUND_MIN_MS * SOUND_RATE / 1000).toInt()

/** [samples] with silence after it up to the shortest sound the server takes; anything longer as it is. */
internal fun atLeastShortest(samples: FloatArray): FloatArray = if (samples.size >= SHORTEST_SAMPLES) samples else samples.copyOf(SHORTEST_SAMPLES)

/** [samples] as 16-bit numbers. */
internal fun shortsOf(samples: FloatArray): ShortArray = ShortArray(samples.size) { (samples[it] * 32767f).roundToInt().coerceIn(-32768, 32767).toShort() }

internal fun floatsOf(samples: ShortArray): FloatArray = FloatArray(samples.size) { samples[it] / 32768f }

/** How loud each [PEAK_MS] of a sound is as it goes by, for its waveform. */
internal class PeakMeter(private val slice: Int = (SOUND_RATE * PEAK_MS / 1000).toInt()) {
    private var peaks = FloatArray(256)
    private var count = 0
    private var filled = 0
    private var most = 0f

    fun feed(samples: ShortArray, n: Int = samples.size) {
        for (i in 0 until n) {
            val level = abs(samples[i].toInt()) / 32768f
            if (level > most) most = level
            if (++filled == slice) close()
        }
    }

    private fun close() {
        if (count == peaks.size) peaks = peaks.copyOf(count * 2)
        peaks[count++] = most
        most = 0f
        filled = 0
    }

    /** The peaks so far with the loudest of them at 1, or all 0 for silence. */
    fun shown(): FloatArray {
        if (filled > 0) close()
        val loudest = (0 until count).fold(0f) { m, i -> max(m, peaks[i]) }
        return FloatArray(count) { if (loudest > 0f) peaks[it] / loudest else 0f }
    }
}
