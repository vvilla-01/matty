package ceo.villa.matty.plugins.villanet

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// The bytes a sound is sent as. The server takes one shape only and checks every byte of it
// (its sounds_check.go): one Opus frame of 20 ms to a packet, mono, at 48 kHz, each packet with its
// length before it. The same rules are held here, so that a phone whose encoder does otherwise is
// told so before anything is sent.

internal const val SOUND_RATE = 48_000
/** The samples of one packet: 20 ms. */
internal const val SOUND_FRAME = 960
private const val FRAME_MS = 20

/** What an encoder is asked for: so many bits a second, always the same ([constant]) or as the sound needs. */
internal data class SoundRate(val bits: Int, val constant: Boolean)

/** What Mumble's own client uses too, and always fits: every packet is 100 bytes. */
internal val PLAIN_RATE = SoundRate(40_000, constant = true)

/**
 * What a sound is tried at to make it smaller, in this order. A variable bit rate spends bytes where
 * the sound has something in it; where it starts sharply one packet can be twice the others, and
 * past the server's 128 bytes the next is tried.
 */
internal val SMALLER_RATES = listOf(SoundRate(32_000, constant = false), SoundRate(28_000, constant = false))

private const val PACKETS_LEAST = 13
private const val PACKET_BYTES_MOST = 128
private const val SECTION_BYTES_MOST = 40_000
/** The most packets of 100 bytes that fit in a section: what a server that allows longer sounds can still be sent. */
private const val PACKETS_FIT = (SECTION_BYTES_MOST - 2) / 102

/** What is wrong with a sound's packets, or with how loud they came out. */
internal enum class SoundTrouble { Count, Size, Shape, Silent, TooLoud }

/** The longest sound that can be sent to a server that allows [maxMs]. */
internal fun longestSound(maxMs: Long): Long = min(if (maxMs > 0) maxMs else SOUND_MAX_MS, (PACKETS_FIT - 1L) * FRAME_MS).coerceAtLeast(SOUND_MIN_MS)

/** The most packets a sound may have: one more than its length needs, for the encoder's delay. */
internal fun mostPackets(maxMs: Long): Int = (longestSound(maxMs) / FRAME_MS).toInt() + 1

/**
 * How many packets [samples] become. The encoder is a few milliseconds behind (its look-ahead, 312
 * samples at 48 kHz), so the end of the sound comes out only when that much more goes in.
 */
internal fun packetsFor(samples: Int): Int = max(PACKETS_LEAST, ceil((samples + ENCODER_DELAY) / SOUND_FRAME.toDouble()).toInt())
internal const val ENCODER_DELAY = 312

/** The packets as the server reads them: how many, then each one's length and bytes; every number two bytes, the greater first. */
internal fun packetSection(packets: List<ByteArray>): ByteArray {
    val out = ByteArray(2 + packets.sumOf { 2 + it.size })
    fun number(at: Int, n: Int) { out[at] = (n shr 8).toByte(); out[at + 1] = n.toByte() }
    number(0, packets.size)
    var at = 2
    for (p in packets) {
        number(at, p.size)
        p.copyInto(out, at + 2)
        at += 2 + p.size
    }
    return out
}

/** The packets of a [section], or null when it isn't one: too many, too few, a wrong length, or anything after the last. */
internal fun readSection(section: ByteArray, maxMs: Long = SOUND_MAX_MS): List<ByteArray>? {
    if (section.size < 2 || section.size > SECTION_BYTES_MOST) return null
    fun number(at: Int) = (section[at].toInt() and 0xff shl 8) or (section[at + 1].toInt() and 0xff)
    val count = number(0)
    if (count < PACKETS_LEAST || count > mostPackets(maxMs)) return null
    val packets = ArrayList<ByteArray>(count)
    var at = 2
    repeat(count) {
        if (at + 2 > section.size) return null
        val length = number(at)
        at += 2
        if (length < 1 || length > PACKET_BYTES_MOST || at + length > section.size) return null
        packets += section.copyOfRange(at, at + length)
        at += length
    }
    return packets.takeIf { at == section.size }
}

/** The configurations of an Opus packet (its first byte's upper five bits) whose frames are 20 ms (RFC 6716, 3.1). */
private val TWENTY_MS = setOf(1, 5, 9, 13, 15, 19, 23, 27, 31)

/** Whether [packet] is one mono frame of 20 ms, by its first byte. */
internal fun oneMonoFrame(packet: ByteArray): Boolean {
    if (packet.isEmpty()) return false
    val toc = packet[0].toInt() and 0xff
    return toc and 3 == 0 && toc and 4 == 0 && toc shr 3 in TWENTY_MS
}

/** Whether [packet] is coded as speech, wholly or in its lower half (RFC 6716, 3.1), rather than as any sound. */
private fun speech(packet: ByteArray): Boolean = packet[0].toInt() and 0xff shr 3 < 16

/**
 * Whether [smaller] can take the place of [plain], the same sound at [PLAIN_RATE]. An encoder codes
 * more of a sound as speech the fewer bits it has, and a chime comes out rough that way; Android's
 * can't be told that it has music in front of it. So no more than a twentieth more of it may be.
 */
internal fun soundsAsGood(smaller: List<ByteArray>, plain: List<ByteArray>): Boolean =
    smaller.count(::speech) <= plain.count(::speech) + plain.size / 20

/**
 * [packet] in the one shape the server takes, or null when it can't be. At a constant bit rate an
 * encoder may fill a quiet frame up to its size with padding, which Opus writes as "any number
 * of frames" (code 3) with a count of one: without the padding it is the same frame in the plain
 * shape.
 */
internal fun plainFrame(packet: ByteArray): ByteArray? {
    if (oneMonoFrame(packet)) return packet
    if (packet.size < 2 || packet[0].toInt() and 3 != 3) return null
    val toc = packet[0].toInt() and 0xfc
    val count = packet[1].toInt() and 0xff
    if (count and 0x3f != 1) return null
    var at = 2
    var padding = 0
    if (count and 0x40 != 0) {
        while (true) {
            if (at >= packet.size) return null
            val n = packet[at++].toInt() and 0xff
            // 255 stands for 254 bytes of padding, with more of the count to come.
            padding += if (n == 255) 254 else n
            if (n != 255) break
        }
    }
    val end = packet.size - padding
    if (end < at) return null
    val plain = ByteArray(1 + end - at)
    plain[0] = toc.toByte()
    packet.copyInto(plain, 1, at, end)
    return plain.takeIf(::oneMonoFrame)
}

/** What the server would find wrong with [packets] before it listens to them, or null. */
internal fun packetTrouble(packets: List<ByteArray>, maxMs: Long = SOUND_MAX_MS): SoundTrouble? = when {
    packets.size < PACKETS_LEAST || packets.size > mostPackets(maxMs) -> SoundTrouble.Count
    packets.any { it.isEmpty() || it.size > PACKET_BYTES_MOST } || 2 + packets.sumOf { 2 + it.size } > SECTION_BYTES_MOST -> SoundTrouble.Size
    packets.any { !oneMonoFrame(it) } -> SoundTrouble.Shape
    else -> null
}

// What the server allows of how loud a sound is once decoded, K-weighted and without gates: as a
// whole, in its loudest 400 ms, and the least its loudest 400 ms must have to be a sound at all.
private const val WHOLE_MOST = -14.0
private const val WINDOW_MOST = -5.0
private const val WINDOW_LEAST = -50.0

/** What the server would find wrong with [pcm], a sound's packets decoded again, or null. */
internal fun ceilingTrouble(pcm: FloatArray): SoundTrouble? {
    val (whole, loudest) = soundLevels(pcm)
    return when {
        loudest <= WINDOW_LEAST -> SoundTrouble.Silent
        whole > WHOLE_MOST || loudest > WINDOW_MOST -> SoundTrouble.TooLoud
        else -> null
    }
}

/** [pcm]'s level as a whole and in its loudest 400 ms, the windows a tenth of a second apart. */
internal fun soundLevels(pcm: FloatArray): Pair<Double, Double> {
    if (pcm.isEmpty()) return Double.NEGATIVE_INFINITY to Double.NEGATIVE_INFINITY
    val weighted = kWeighted(pcm)
    // Running sums of squares, so that each window is two looks.
    val sums = DoubleArray(weighted.size + 1)
    for (i in weighted.indices) sums[i + 1] = sums[i] + weighted[i].toDouble() * weighted[i]
    val whole = loudnessOf(sums[weighted.size] / weighted.size)
    if (weighted.size < LOUDNESS_BLOCK) return whole to loudnessOf(sums[weighted.size] / LOUDNESS_BLOCK)
    var loudest = Double.NEGATIVE_INFINITY
    var start = 0
    while (start + LOUDNESS_BLOCK <= weighted.size) {
        loudest = max(loudest, loudnessOf((sums[start + LOUDNESS_BLOCK] - sums[start]) / LOUDNESS_BLOCK))
        start += LOUDNESS_STEP
    }
    return whole to loudest
}
