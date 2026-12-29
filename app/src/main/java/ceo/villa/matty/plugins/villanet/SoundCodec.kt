package ceo.villa.matty.plugins.villanet

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * Android's decoders and its Opus encoder, for the sounds of the soundboard: any file with sound in
 * it becomes mono at 48 kHz, and a few seconds of that become the packets the server takes.
 */

/** Something about a sound that the reader should be told in these words. */
internal class SoundUnmakeable(override val message: String) : Exception(message)

internal const val NO_SOUND_WORDS = "There is no sound in this file."
internal const val UNREADABLE_WORDS = "Matty can't read the sound in this file. Try another one."
internal const val SILENT_WORDS = "That sounds silent. Pick a part with something to hear."
internal const val NO_ENCODER_WORDS =
    "This phone can't make sounds for the soundboard: it has no Opus encoder. You can still play them, and add yours from Matty on a computer."
internal const val WRONG_ENCODER_WORDS =
    "This phone's Opus encoder makes sounds the server doesn't take, so nothing was sent. You can add yours from Matty on a computer."

/** Of a longer file, this much from its start is there to choose from. */
internal const val SOURCE_MOST_MS = 10 * 60_000L

/** Decoded sound: mono, 48 kHz, 16 bits. */
internal interface SoundPcm {
    val samples: Long
    /** [count] samples from [from] on, fewer at the end. Off the main thread. */
    fun read(from: Long, count: Int): ShortArray
    /** It is no longer wanted. */
    fun close()
}

/** Kept in memory: a recording, which never touches the phone's storage. */
internal class HeldPcm(private val all: ShortArray) : SoundPcm {
    override val samples: Long get() = all.size.toLong()
    override fun read(from: Long, count: Int): ShortArray {
        val start = from.coerceIn(0, samples).toInt()
        return all.copyOfRange(start, minOf(all.size, start + count.coerceAtLeast(0)))
    }
    override fun close() {}
}

/** Kept in a file of Matty's own cache, which goes with [close]. */
internal class FilePcm(private val file: File) : SoundPcm {
    override val samples: Long = file.length() / 2
    override fun read(from: Long, count: Int): ShortArray {
        val start = from.coerceIn(0, samples)
        val bytes = ByteArray(2 * minOf(samples - start, count.coerceAtLeast(0).toLong()).toInt())
        RandomAccessFile(file, "r").use { it.seek(2 * start); it.readFully(bytes) }
        return ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
    }
    override fun close() { file.delete() }
}

/** A sound to cut from: its [pcm], how loud each [PEAK_MS] of it is, and whether it was longer than what is here. */
internal class SoundSource(val pcm: SoundPcm, val peaks: FloatArray, val cutShort: Boolean = false) {
    val durationMs: Long get() = pcm.samples * 1000 / SOUND_RATE
    fun close() = pcm.close()
}

/** What of [source] is inside [trim]. */
internal fun cutOf(source: SoundSource, trim: SoundTrim): ShortArray =
    source.pcm.read(trim.inMs * SOUND_RATE / 1000, (trim.ms * SOUND_RATE / 1000).toInt())

/** Samples as a decoder left them in [bytes], between -1 and 1; null for a kind of sample Android's decoders don't document. */
internal fun pcmFloats(bytes: ByteBuffer, encoding: Int, into: FloatArray): Int? {
    val b = bytes.order(ByteOrder.nativeOrder())
    val n: Int
    when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> { n = minOf(into.size, b.remaining() / 2); for (i in 0 until n) into[i] = b.getShort() / 32768f }
        AudioFormat.ENCODING_PCM_FLOAT -> { n = minOf(into.size, b.remaining() / 4); for (i in 0 until n) into[i] = b.getFloat().let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f } }
        AudioFormat.ENCODING_PCM_8BIT -> { n = minOf(into.size, b.remaining()); for (i in 0 until n) into[i] = ((b.get().toInt() and 0xff) - 128) / 128f }
        AudioFormat.ENCODING_PCM_32BIT -> { n = minOf(into.size, b.remaining() / 4); for (i in 0 until n) into[i] = b.getInt() / 2147483648f }
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
            n = minOf(into.size, b.remaining() / 3)
            val little = b.order() == ByteOrder.LITTLE_ENDIAN
            for (i in 0 until n) {
                val x = b.get().toInt() and 0xff
                val y = b.get().toInt() and 0xff
                val z = b.get().toInt() and 0xff
                into[i] = (if (little) (z shl 24) or (y shl 16) or (x shl 8) else (x shl 24) or (y shl 16) or (z shl 8)) / 2147483648f
            }
        }
        else -> return null
    }
    return n
}

private fun sampleBytes(encoding: Int): Int = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT -> 1
    AudioFormat.ENCODING_PCM_16BIT -> 2
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
    else -> 4
}

/**
 * Decodes the first sound track of what [open] gives the extractor into a file of its own in
 * [dir], and says how far it is through [progress] (0 to 1, from the thread it works on). Nothing is
 * left behind when it fails or is given up; [made] is told of the result before it is handed back,
 * for a caller that may have given up by the time it gets there.
 */
internal suspend fun decodeSound(dir: File, open: (MediaExtractor) -> Unit, made: (SoundSource) -> Unit, progress: (Float) -> Unit): SoundSource = withContext(Dispatchers.IO) {
    val context = currentCoroutineContext()
    dir.mkdirs()
    val file = File.createTempFile("sound", ".pcm", dir)
    var kept = false
    val extractor = MediaExtractor()
    try {
        val format = try {
            open(extractor)
            (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
                ?.let { extractor.selectTrack(it); extractor.getTrackFormat(it) }
        } catch (e: Exception) {
            context.ensureActive()
            throw SoundUnmakeable(UNREADABLE_WORDS)
        } ?: throw SoundUnmakeable(NO_SOUND_WORDS)
        val meter = PeakMeter()
        val most = SOURCE_MOST_MS * SOUND_RATE / 1000
        val length = if (format.containsKey(MediaFormat.KEY_DURATION)) (format.getLong(MediaFormat.KEY_DURATION) / 1000).coerceIn(1, SOURCE_MOST_MS) * SOUND_RATE / 1000 else 0L
        var written = 0L
        val cutShort = FileOutputStream(file).buffered(64 * 1024).use { out ->
            var bytes = ByteArray(0)
            decodeTrack(extractor, format, active = { context.ensureActive() }) { samples, n ->
                val take = minOf(n.toLong(), most - written).toInt()
                if (bytes.size < 2 * take) bytes = ByteArray(2 * take)
                for (i in 0 until take) { bytes[2 * i] = samples[i].toByte(); bytes[2 * i + 1] = (samples[i].toInt() shr 8).toByte() }
                out.write(bytes, 0, 2 * take)
                meter.feed(samples, take)
                written += take
                if (length > 0) progress((written / length.toFloat()).coerceIn(0f, 1f))
                written < most
            }
        }
        if (written == 0L) throw SoundUnmakeable(NO_SOUND_WORDS)
        SoundSource(FilePcm(file), meter.shown(), cutShort).also { made(it); kept = true }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SoundUnmakeable) {
        throw e
    } catch (e: IOException) {
        // Writing the decoded sound is all that can fail this way: the file itself was read above.
        throw if (dir.usableSpace < LEAST_SPACE) SoundUnmakeable("There isn't enough free space on this phone to open the file.") else SoundUnmakeable(UNREADABLE_WORDS)
    } catch (e: Exception) {
        // MediaCodec's own exceptions, whose words are for nobody.
        context.ensureActive()
        throw SoundUnmakeable(UNREADABLE_WORDS)
    } finally {
        runCatching { extractor.release() }
        if (!kept) file.delete()
    }
}

private const val LEAST_SPACE = 8L * 1024 * 1024
private const val WAIT_US = 10_000L
/** A codec that takes nothing in and gives nothing back for this long has stopped. */
private const val STALLED_MS = 10_000L

/**
 * Runs [extractor]'s chosen track through its decoder and gives [take] the sound at 48 kHz in mono
 * as it comes, until the track ends or [take] says that is enough. True when it was stopped early.
 */
private fun decodeTrack(extractor: MediaExtractor, format: MediaFormat, active: () -> Unit, take: (ShortArray, Int) -> Boolean): Boolean {
    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
    val codec = MediaCodec.createDecoderByType(mime)
    try {
        codec.configure(format, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()
        var ended = false
        var more = true
        var rate = 0
        var channels = 0
        var encoding = AudioFormat.ENCODING_PCM_16BIT
        var mono: MonoResampler? = null
        var floats = FloatArray(0)
        var moved = System.nanoTime()
        fun described(f: MediaFormat) {
            val r = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
            if (r !in MonoResampler.RATES || ch < 1) throw SoundUnmakeable(UNREADABLE_WORDS)
            if (r != rate || mono == null) {
                // A rate that changes on the way: what came before it is finished at its own.
                mono?.finish()
                mono = MonoResampler(r) { samples, n -> if (more) more = take(samples, n) }
                rate = r
            }
            channels = ch
        }
        while (more) {
            active()
            var fed = false
            if (!ended) {
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) {
                    fed = true
                    val into = codec.getInputBuffer(i) ?: throw SoundUnmakeable(UNREADABLE_WORDS)
                    val n = extractor.readSampleData(into, 0)
                    if (n < 0) {
                        codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        ended = true
                    } else {
                        codec.queueInputBuffer(i, 0, n, extractor.sampleTime.coerceAtLeast(0), 0)
                        extractor.advance()
                    }
                    moved = System.nanoTime()
                }
            }
            // Waited for only when there was nothing to hand in.
            val o = codec.dequeueOutputBuffer(info, if (fed) 0 else WAIT_US)
            when {
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> described(codec.outputFormat)
                o >= 0 -> {
                    moved = System.nanoTime()
                    if (info.size > 0) {
                        if (mono == null) described(codec.outputFormat)
                        val bytes = codec.getOutputBuffer(o) ?: throw SoundUnmakeable(UNREADABLE_WORDS)
                        bytes.position(info.offset)
                        bytes.limit(info.offset + info.size)
                        val count = info.size / sampleBytes(encoding)
                        if (floats.size < count) floats = FloatArray(count)
                        val n = pcmFloats(bytes, encoding, floats) ?: throw SoundUnmakeable(UNREADABLE_WORDS)
                        mono?.feed(floats, n / channels, channels)
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        mono?.finish()
                        return false
                    }
                }
                System.nanoTime() - moved > STALLED_MS * 1_000_000 -> throw SoundUnmakeable(UNREADABLE_WORDS)
            }
        }
        return true
    } finally {
        runCatching { codec.stop() }
        codec.release()
    }
}

// ---- Opus --------------------------------------------------------------------------------------

private const val OPUS = MediaFormat.MIMETYPE_AUDIO_OPUS

/** This phone's Opus encoders for one channel at 48 kHz, those that keep a constant bit rate first. */
private fun opusEncoders(): List<MediaCodecInfo> = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
    .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(OPUS, ignoreCase = true) } }
    .filter { info -> runCatching { info.getCapabilitiesForType(OPUS).audioCapabilities?.isSampleRateSupported(SOUND_RATE) != false }.getOrDefault(true) }
    .sortedBy { if (constant(it)) 0 else 1 }

private fun constant(info: MediaCodecInfo): Boolean = offers(info, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)

private fun offers(info: MediaCodecInfo, mode: Int): Boolean =
    runCatching { info.getCapabilitiesForType(OPUS).encoderCapabilities?.isBitrateModeSupported(mode) == true }.getOrDefault(false)

/** Whether this phone can make sounds at all. Off the main thread. */
internal fun hasOpusEncoder(): Boolean = runCatching { opusEncoders().isNotEmpty() }.getOrDefault(false)

/**
 * [samples] as the packets the server takes, no longer than [maxMs] allows: encoded, put in the one
 * shape it knows, and held to every rule of its own, the last of them by decoding the packets again
 * and listening as it will. Then smaller, where that sounds as good ([SMALLER_RATES]). Throws
 * [SoundUnmakeable] with what to tell the reader when no encoder of this phone gets there, before
 * anything is sent.
 */
internal suspend fun soundPackets(samples: FloatArray, maxMs: Long): List<ByteArray> = withContext(Dispatchers.Default) {
    val context = currentCoroutineContext()
    val active = { context.ensureActive() }
    val encoders = opusEncoders()
    if (encoders.isEmpty()) throw SoundUnmakeable(NO_ENCODER_WORDS)
    val pcm = shortsOf(samples)
    var trouble: SoundTrouble? = null
    fun made(encoder: MediaCodecInfo, rate: SoundRate): List<ByteArray>? {
        active()
        try {
            val packets = encodeOpus(encoder, rate, pcm, active).map { plainFrame(it) ?: it }
            trouble = packetTrouble(packets, maxMs) ?: ceilingTrouble(floatsOf(decodeOpus(packets, active))) ?: return packets
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            trouble = SoundTrouble.Shape
        }
        return null
    }
    for (encoder in encoders) {
        val plain = made(encoder, PLAIN_RATE) ?: continue
        return@withContext SMALLER_RATES.firstNotNullOfOrNull { rate -> made(encoder, rate)?.takeIf { soundsAsGood(it, plain) } } ?: plain
    }
    throw SoundUnmakeable(if (trouble == SoundTrouble.Silent) SILENT_WORDS else WRONG_ENCODER_WORDS)
}

/** [samples] through [encoder] at [rate], a frame of 20 ms at a time: Android's own encoder packs what it is given at once into one buffer. */
private fun encodeOpus(encoder: MediaCodecInfo, rate: SoundRate, samples: ShortArray, active: () -> Unit): List<ByteArray> {
    val wanted = packetsFor(samples.size)
    val mode = if (rate.constant) MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR else MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
    val format = MediaFormat.createAudioFormat(OPUS, SOUND_RATE, 1).apply {
        setInteger(MediaFormat.KEY_BIT_RATE, rate.bits)
        if (offers(encoder, mode)) setInteger(MediaFormat.KEY_BITRATE_MODE, mode)
        val best = runCatching { encoder.getCapabilitiesForType(OPUS).encoderCapabilities?.complexityRange?.upper }.getOrNull()
        if (best != null && best > 0) setInteger(MediaFormat.KEY_COMPLEXITY, minOf(10, best))
        setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, SOUND_FRAME * 2)
    }
    val frame = ByteArray(SOUND_FRAME * 2)
    return throughCodec(
        MediaCodec.createByCodecName(encoder.name), format, MediaCodec.CONFIGURE_FLAG_ENCODE, wanted, active,
        fill = { into, n ->
            for (i in 0 until SOUND_FRAME) {
                val s = samples.getOrElse(n * SOUND_FRAME + i) { 0 }.toInt()
                frame[2 * i] = s.toByte()
                frame[2 * i + 1] = (s shr 8).toByte()
            }
            into.put(frame)
            frame.size
        },
    ).take(wanted)
}

/** The sound of [packets], each one mono frame of 20 ms: to hear a sound of the board, and to check one as the server will. */
internal fun decodeOpus(packets: List<ByteArray>, active: () -> Unit): ShortArray {
    val format = MediaFormat.createAudioFormat(OPUS, SOUND_RATE, 1).apply {
        setByteBuffer("csd-0", ByteBuffer.wrap(opusHead()))
        // How much of the start to leave out, and how far back to start after a seek, in nanoseconds: none of either.
        setByteBuffer("csd-1", ByteBuffer.wrap(ByteArray(8)))
        setByteBuffer("csd-2", ByteBuffer.wrap(ByteArray(8)))
    }
    val pieces = throughCodec(MediaCodec.createDecoderByType(OPUS), format, 0, packets.size, active, fill = { into, n -> into.put(packets[n]); packets[n].size })
    val bytes = ByteArray(pieces.sumOf { it.size })
    var at = 0
    for (p in pieces) { p.copyInto(bytes, at); at += p.size }
    return ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asShortBuffer().get(it) }
}

/** The header of an Opus stream (RFC 7845, 5.1) of one channel at 48 kHz. */
internal fun opusHead(): ByteArray = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
    .put("OpusHead".toByteArray(Charsets.US_ASCII)).put(1).put(1).putShort(0).putInt(SOUND_RATE).putShort(0).put(0).array()

/** Puts [count] buffers through [codec], each filled by [fill], and gives back every buffer that came out, without its headers. The codec is let go of either way. */
private fun throughCodec(codec: MediaCodec, format: MediaFormat, flags: Int, count: Int, active: () -> Unit, fill: (ByteBuffer, Int) -> Int): List<ByteArray> {
    try {
        codec.configure(format, null, null, flags)
        codec.start()
        val out = ArrayList<ByteArray>(count)
        val info = MediaCodec.BufferInfo()
        var given = 0
        var moved = System.nanoTime()
        while (true) {
            active()
            var fed = false
            if (given <= count) {
                val i = codec.dequeueInputBuffer(0)
                if (i >= 0) {
                    fed = true
                    val time = given * 20_000L
                    if (given == count) codec.queueInputBuffer(i, 0, 0, time, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    else codec.queueInputBuffer(i, 0, fill(codec.getInputBuffer(i)!!, given), time, 0)
                    given++
                    moved = System.nanoTime()
                }
            }
            val o = codec.dequeueOutputBuffer(info, if (fed) 0 else WAIT_US)
            if (o >= 0) {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val piece = ByteArray(info.size)
                    codec.getOutputBuffer(o)!!.apply { position(info.offset); get(piece) }
                    out += piece
                }
                codec.releaseOutputBuffer(o, false)
                moved = System.nanoTime()
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return out
            } else if (System.nanoTime() - moved > STALLED_MS * 1_000_000) {
                throw IOException("The codec stopped")
            }
        }
    } finally {
        runCatching { codec.stop() }
        codec.release()
    }
}
