package ceo.villa.matty.data.media

/**
 * An MP3 or a bare AAC stream without its tags: only its frames are kept, each byte for byte.
 * What stands between them (a tag left where two files were joined, padding) goes, as a player
 * skips it too.
 */
internal object FrameCleaner {
    /** More than this that is no frame, and the file isn't what it seemed. */
    private const val MOST_BETWEEN = 256L * 1024

    private val V1_L3 = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val V1_L2 = intArrayOf(32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384)
    private val V2 = intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)
    private val RATES = intArrayOf(44_100, 48_000, 32_000)

    fun plan(src: Source, from: Long, end: Long): LooseCleaned {
        val c = Cursor(src)
        val out = PlanBuilder()
        var at = from
        var kind = 0
        var following = false
        var between = 0L
        var frames = 0L
        var first = 0
        while (at < end) {
            val h = header(c, at, end)
            val length = frame(h)
            val same = kind == 0 || kindOf(h) == kind
            // The first frame, the first after something else and the first of another kind (two
            // files joined, at two sample rates) has to be followed by another one: two bytes alone
            // turn up anywhere.
            if (length > 0 && ((same && (following || at + length == end)) || (at + length < end && header(c, at + length, end).let { frame(it) > 0 && kindOf(it) == kindOf(h) }))) {
                val n = minOf(length.toLong(), end - at)
                out.copy(at, n)
                at += n
                kind = kindOf(h)
                if (frames == 0L) first = kind
                following = true
                frames++
                continue
            }
            following = false
            // 'I' of ID3, 'A' of APETAGEX: looked at closer only there.
            val next = (if ((h ushr 40).toInt() == 0x49 || (h ushr 40).toInt() == 0x41) SoundTags.after(src, at, end) else null) ?: (at + 1)
            if (next == at + 1) between++
            if (between > MOST_BETWEEN) throw NotFollowed("not a stream of frames")
            at = next
        }
        if (frames == 0L) throw NotFollowed("no frames")
        return LooseCleaned(out.build(), if (first and 0x0006_0000 == 0) "audio/aac" else "audio/mpeg")
    }

    /** The six bytes that say how long a frame is, zero past the end. */
    private fun header(c: Cursor, at: Long, end: Long): Long {
        if (at + 6 > end) return 0
        c.pos = at
        return (c.u32be() shl 16) or c.u16be().toLong()
    }

    /** What stays the same through a stream: its version, layer and sample rate. */
    private fun kindOf(h: Long): Int = ((h ushr 16) and 0xFFFE_0C00).toInt()

    /** How long the frame with the header [h] is; 0 when it is none. */
    private fun frame(h: Long): Int {
        val w = (h ushr 16).toInt()
        if (w ushr 21 != 0x7FF) return 0
        val version = (w ushr 19) and 3
        val layer = (w ushr 17) and 3
        val rate = (w ushr 10) and 3
        if (layer == 0) {
            // AAC: twelve bits of mark, and its length in thirteen bits across three bytes.
            if (w ushr 20 != 0xFFF) return 0
            if ((w ushr 10) and 0xF > 12) return 0
            val length = ((h ushr 5) and 0x1FFF).toInt()
            return if (length >= 7) length else 0
        }
        val bits = (w ushr 12) and 0xF
        if (version == 1 || layer == 3 || rate == 3 || bits == 0 || bits == 15) return 0
        val v1 = version == 3
        val kbit = (if (!v1) V2 else if (layer == 1) V1_L3 else V1_L2)[bits - 1]
        val hz = RATES[rate] / (if (v1) 1 else if (version == 2) 2 else 4)
        val samples = if (layer == 1 && !v1) 72 else 144
        return samples * kbit * 1000 / hz + ((w ushr 9) and 1)
    }
}

/**
 * A FLAC without its comments, its cover art and what programs keep in it: of the blocks before
 * the sound only the stream's own facts and its seek table stay.
 */
internal object FlacCleaner {
    private const val STREAM_INFO = 0
    private const val SEEK_TABLE = 3

    fun plan(src: Source, from: Long, end: Long): Cleaned {
        val c = Cursor(src, from)
        c.skip(4)
        val kept = ArrayList<Pair<Long, Long>>()
        var first = true
        while (true) {
            val h = c.u32be()
            val type = ((h ushr 24) and 0x7F).toInt()
            val length = h and 0xFFFFFF
            if (type == 127 || first != (type == STREAM_INFO) || (first && length != 34L)) throw NotFollowed("not a FLAC's blocks")
            // One at most, and a file of nothing but tables mustn't make a list of millions.
            if (type == SEEK_TABLE && kept.size > 1) throw NotFollowed("two seek tables")
            if (type == STREAM_INFO || type == SEEK_TABLE) kept += c.pos to length
            c.skip(length)
            if (c.pos > end) throw NotFollowed("a block past the end")
            first = false
            if (h ushr 31 != 0L) break
        }
        val sound = c.pos
        if (end - sound < 2 || c.u16be() and 0xFFFC != 0xFFF8) throw NotFollowed("no sound after the blocks")
        val out = PlanBuilder()
        out.copy(from, 4)
        kept.forEachIndexed { i, (at, length) ->
            val type = (if (i == 0) STREAM_INFO else SEEK_TABLE) or (if (i == kept.lastIndex) 0x80 else 0)
            out.put(byteArrayOf(type.toByte(), (length ushr 16).toByte(), (length ushr 8).toByte(), length.toByte()))
            out.copy(at, length)
        }
        out.copy(sound, end - sound)
        return out.build()
    }
}

/** A WAV with only what plays: its format and its sound. Notes, dates, markers and tags go. */
internal object WavCleaner {
    fun plan(src: Source): Cleaned {
        // The kinds for long recordings don't say here how long the sound is, so what comes after it would be taken for sound.
        if (!Cursor(src).bytes(4).contentEquals(ascii("RIFF"))) throw NotFollowed("its sizes are elsewhere")
        val kept = chunks(src, setOf("fmt ", "fact"), "data") { it.u32le() }
        val total = 4 + kept.sumOf { 8 + it.length + (it.length and 1) }
        return written(kept, ascii("RIFF") + le(total) + ascii("WAVE"), ::le)
    }

    private fun le(n: Long): ByteArray {
        if (n > 0xFFFF_FFFFL) throw NotFollowed("too long")
        return ByteArray(4) { (n ushr (8 * it)).toByte() }
    }
}

/** An AIFF with only what plays: its format and its sound. */
internal object AiffCleaner {
    fun plan(src: Source): Cleaned {
        val kind = Cursor(src, 8).bytes(4)
        val kept = chunks(src, setOf("COMM", "FVER"), "SSND") { it.u32be() }
        val total = 4 + kept.sumOf { 8 + it.length + (it.length and 1) }
        return written(kept, ascii("FORM") + be(total) + kind, ::be)
    }

    private fun be(n: Long): ByteArray {
        if (n > 0xFFFF_FFFFL) throw NotFollowed("too long")
        return ByteArray(4) { (n ushr (24 - 8 * it)).toByte() }
    }
}

private class Chunk(val id: String, val at: Long, val length: Long)

/** The chunks of a WAV or an AIFF worth keeping: [facts], and the one named [sound], which has to be there once. */
private fun chunks(src: Source, facts: Set<String>, sound: String, size: (Cursor) -> Long): List<Chunk> {
    val c = Cursor(src, 12)
    val kept = ArrayList<Chunk>()
    var heard = false
    var seen = 0
    while (c.remaining >= 8) {
        if (++seen > 10_000) throw NotFollowed("too many chunks")
        val id = String(c.bytes(4), Charsets.ISO_8859_1)
        if (!id.all { it in ' '..'~' }) {
            // Nonsense after the sound (a tag another program hung on) goes with the rest of the file.
            if (heard) break
            throw NotFollowed("not a chunk")
        }
        val stated = size(c)
        // A recording that ended without its length written: the sound runs to the end.
        val length = if (id == sound) minOf(stated, c.remaining) else stated
        if (id == sound) {
            if (heard) throw NotFollowed("two sounds")
            if (length == 0L && c.remaining > 0) throw NotFollowed("a recording never finished")
            heard = true
        } else if (length > c.remaining) {
            if (heard) break
            throw NotFollowed("a chunk past the end")
        }
        if (id == sound || id in facts) {
            if (kept.any { it.id == id }) throw NotFollowed("a chunk twice")
            if (id != sound && length > 64 * 1024) throw NotFollowed("a chunk too long")
            kept += Chunk(id, c.pos, length)
        }
        c.skip(minOf(length + (length and 1), c.remaining))
    }
    if (!heard || kept.size < 2) throw NotFollowed("no sound")
    return kept
}

private fun written(kept: List<Chunk>, head: ByteArray, size: (Long) -> ByteArray): Cleaned {
    val out = PlanBuilder()
    out.put(head)
    kept.forEach {
        out.put(ascii(it.id) + size(it.length))
        out.copy(it.at, it.length)
        if (it.length and 1 == 1L) out.zeros(1)
    }
    return out.build()
}
