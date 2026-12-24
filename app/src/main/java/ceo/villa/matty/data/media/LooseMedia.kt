package ceo.villa.matty.data.media

/**
 * Sound files and the open video containers: told by their first bytes, and cleaned of their tags
 * without touching a note of the sound. They differ from pictures and MP4 in one thing: a sound
 * that can't be followed is still sent, as it is, and the person is told ([OutgoingMedia.uncleaned]).
 */
enum class LooseKind {
    /** An ID3 tag comes first (or an APE one): what follows says what the file is. */
    Tagged,
    /** MP3, or AAC as a bare stream: frames, one after another. */
    Frames,
    Flac, Wav, Aiff, Ogg,
    /** WebM and Matroska. */
    Matroska;

    companion object {
        /** Null for anything else, a document say, which is not even copied. */
        fun of(head: ByteArray): LooseKind? {
            fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
            return when {
                isMatroska(head) -> Matroska
                head.startsWith(ascii("ID3")) || head.startsWith(ascii("APETAGEX")) -> Tagged
                head.startsWith(ascii("fLaC")) -> Flac
                head.startsWith(ascii("OggS")) -> Ogg
                // A long recording has RF64 or BW64 in its place, with its sizes elsewhere: known as a sound, but not followed.
                (head.startsWith(ascii("RIFF")) || head.startsWith(ascii("RF64")) || head.startsWith(ascii("BW64"))) && head.startsWith(ascii("WAVE"), 8) -> Wav
                head.startsWith(ascii("FORM")) && (head.startsWith(ascii("AIFF"), 8) || head.startsWith(ascii("AIFC"), 8)) -> Aiff
                // Layer II and III, and AAC's own mark. Layer I is left out: a text file in UTF-16 starts the same.
                at(0) == 0xFF && at(1) and 0xE0 == 0xE0 && at(1) and 0x18 != 0x08 && at(1) and 0x06 != 0x06 &&
                    (at(1) and 0x06 != 0 || at(1) and 0xF0 == 0xF0) -> Frames
                else -> null
            }
        }
    }
}

/** A sound file or an open video container without its tags, and what it is by its bytes. */
class LooseCleaned(val cleaned: Cleaned, val mime: String)

/** [src] without its tags; null when it is none of [LooseKind], or can't be followed. */
fun cleanLoose(src: Source): LooseCleaned? = try {
    val head = ByteArray(minOf(MediaKind.HEAD.toLong(), src.size).toInt()).also { src.read(0, it, 0, it.size) }
    when (LooseKind.of(head)) {
        null -> null
        LooseKind.Matroska -> MatroskaCleaner.plan(src)
        LooseKind.Wav -> LooseCleaned(WavCleaner.plan(src), "audio/wav")
        LooseKind.Aiff -> LooseCleaned(AiffCleaner.plan(src), "audio/aiff")
        LooseKind.Tagged, LooseKind.Frames, LooseKind.Flac, LooseKind.Ogg -> {
            val from = SoundTags.start(src)
            val end = SoundTags.end(src, from)
            val first = ByteArray(minOf(16L, end - from).toInt()).also { src.read(from, it, 0, it.size) }
            when {
                first.startsWith(ascii("fLaC")) -> LooseCleaned(FlacCleaner.plan(src, from, end), "audio/flac")
                first.startsWith(ascii("OggS")) -> OggCleaner.plan(src, from, end)
                else -> FrameCleaner.plan(src, from, end)
            }
        }
    }
} catch (e: NotFollowed) {
    null
}

/** The tags written before and after the sound itself, in any format: ID3, APE and Lyrics3. */
internal object SoundTags {
    /** No file has more tags than this one after another. */
    private const val MOST = 16

    /** Where the sound starts: after every tag at the front. */
    fun start(src: Source): Long {
        var at = 0L
        repeat(MOST) { at = after(src, at, src.size) ?: return at }
        throw NotFollowed("tags without end")
    }

    /** Where the tag at [at] ends; null when none starts there. */
    fun after(src: Source, at: Long, end: Long): Long? {
        val h = read(src, at, 32, end)
        val next = when {
            h.size >= 10 && h.startsWith(ascii("ID3")) -> {
                val size = synchsafe(h, 6) ?: return null
                at + 10 + size + if (h[5].toInt() and 0x10 != 0) 10 else 0
            }
            h.size >= 32 && h.startsWith(ascii("APETAGEX")) -> at + 32 + u32le(h, 12)
            else -> return null
        }
        if (next > end) throw NotFollowed("a tag past the end")
        return next
    }

    /** Where the sound ends: before every tag at the back. */
    fun end(src: Source, from: Long): Long {
        var end = src.size
        repeat(MOST) { end = before(src, from, end) ?: return end }
        throw NotFollowed("tags without end")
    }

    private fun before(src: Source, from: Long, end: Long): Long? {
        fun at(back: Long, n: Int) = if (end - from >= back) read(src, end - back, n, end) else ByteArray(0)
        val length = when {
            at(128, 3).startsWith(ascii("TAG")) -> 128L
            at(227, 4).startsWith(ascii("TAG+")) -> 227L
            at(9, 9).startsWith(ascii("LYRICS200")) -> {
                val digits = String(at(15, 6), Charsets.ISO_8859_1)
                if (digits.length != 6 || !digits.all { it in '0'..'9' }) return null
                digits.toLong() + 15
            }
            at(10, 3).startsWith(ascii("3DI")) -> 20 + (synchsafe(at(10, 10), 6) ?: return null)
            else -> {
                val foot = at(32, 32)
                if (!foot.startsWith(ascii("APETAGEX"))) return null
                // The size counts the footer, and a header of the same length when the flags say there is one.
                u32le(foot, 12) + if (foot[23].toInt() and 0x80 != 0) 32 else 0
            }
        }
        if (length <= 0 || length > end - from) throw NotFollowed("a tag past the start")
        return end - length
    }

    private fun read(src: Source, at: Long, n: Int, end: Long): ByteArray {
        val want = minOf(n.toLong(), end - at).toInt()
        if (want <= 0) return ByteArray(0)
        val b = ByteArray(want)
        return if (src.read(at, b, 0, want) == want) b else ByteArray(0)
    }

    /** ID3's sizes: four bytes of seven bits each; null for anything else. */
    private fun synchsafe(b: ByteArray, at: Int): Long? {
        var n = 0L
        for (i in at until at + 4) {
            val v = b[i].toInt()
            if (v < 0) return null
            n = (n shl 7) or v.toLong()
        }
        return n
    }

    private fun u32le(b: ByteArray, at: Int): Long =
        (0..3).sumOf { (b[at + it].toLong() and 0xFF) shl (8 * it) }
}
