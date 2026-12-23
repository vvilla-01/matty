package ceo.villa.matty.data.media

/**
 * An OGG file (Vorbis, Opus, Speex, FLAC or Theora) without its comments and cover art. Every
 * page keeps its place, its number and its length: the packet that holds the comments is written
 * over as an empty one of the same size, and the pages it stands on get a new checksum. The
 * sound's own pages are not touched.
 */
internal object OggCleaner {
    /** The most bytes of comment pages written over: far more than any cover art. */
    private const val MOST_REWRITTEN = 32L * 1024 * 1024
    /** The most streams beside or after one another: more than a radio recording has songs, and never a list of millions. */
    private const val MOST_STREAMS = 10_000

    private enum class Codec(val start: ByteArray, val comments: ByteArray) {
        Vorbis(byteArrayOf(1) + ascii("vorbis"), byteArrayOf(3) + ascii("vorbis")),
        Opus(ascii("OpusHead"), ascii("OpusTags")),
        Theora(byteArrayOf(0x80.toByte()) + ascii("theora"), byteArrayOf(0x81.toByte()) + ascii("theora")),
        Speex(ascii("Speex   "), ByteArray(0)),
        Flac(byteArrayOf(0x7F) + ascii("FLAC"), ByteArray(0)),
        /** An index beside the others: it says what they are, and nothing about who made them. */
        Skeleton(ascii("fishead"), ByteArray(0)),
    }

    private class Stream(val codec: Codec) {
        var packet = 0
        var offset = 0L
        /** A FLAC's current block: its type, and whether it is the last before the sound. */
        var block = 0
        var done = codec == Codec.Skeleton
    }

    fun plan(src: Source, from: Long, end: Long): LooseCleaned {
        val c = Cursor(src, from)
        val out = PlanBuilder()
        val streams = HashMap<Long, Stream>()
        var video = false
        var rewritten = 0L
        while (end - c.pos >= 27) {
            val start = c.pos
            val head = c.bytes(27)
            if (!head.startsWith(ascii("OggS")) || head[4].toInt() != 0) throw NotFollowed("not a page")
            val flags = head[5].toInt()
            val count = head[26].toInt() and 0xFF
            if (end - c.pos < count) break
            val lacing = c.bytes(count)
            val length = lacing.sumOf { it.toInt() and 0xFF }
            // A page cut short, where the recording ended: a player drops it too.
            if (end - c.pos < length) break
            val serial = (0..3).fold(0L) { n, i -> n or ((head[14 + i].toLong() and 0xFF) shl (8 * i)) }
            if (flags and 2 != 0) {
                val first = c.bytes(minOf(length, 32))
                c.pos = start + 27 + count
                val codec = Codec.entries.firstOrNull { first.startsWith(it.start) } ?: throw NotFollowed("a sound this doesn't know")
                if (codec == Codec.Theora) video = true
                streams[serial] = Stream(codec)
                if (streams.size > MOST_STREAMS) throw NotFollowed("too many streams")
            }
            val stream = streams[serial] ?: throw NotFollowed("a page of no stream")
            if (stream.done) {
                c.skip(length.toLong())
                out.copy(start, 27L + count + length)
                continue
            }
            // A page that says it goes on with a packet, when none is open (or the other way about), has lost one.
            if ((flags and 1 != 0) != (stream.offset > 0)) throw NotFollowed("a page is missing")
            val body = c.bytes(length)
            if (!clean(stream, lacing, body)) {
                out.copy(start, 27L + count + length)
                continue
            }
            rewritten += length
            if (rewritten > MOST_REWRITTEN) throw NotFollowed("comments too long")
            for (i in 22..25) head[i] = 0
            val page = head + lacing + body
            val crc = crc(page)
            for (i in 0..3) page[22 + i] = (crc ushr (8 * i)).toByte()
            out.put(page)
        }
        if (streams.isEmpty() || streams.values.any { !it.done }) throw NotFollowed("ends before the sound")
        return LooseCleaned(out.build(), if (video) "video/ogg" else "audio/ogg")
    }

    /** Writes over the comments on one page's [body]; whether there were any. */
    private fun clean(s: Stream, lacing: ByteArray, body: ByteArray): Boolean {
        var at = 0
        var changed = false
        var i = 0
        while (i < lacing.size && !s.done) {
            var length = 0
            var ended = false
            while (i < lacing.size && !ended) {
                val n = lacing[i++].toInt() and 0xFF
                length += n
                ended = n < 255
            }
            for (k in 0 until length) if (written(s, s.offset + k, body, at + k)) changed = true
            at += length
            s.offset += length
            if (ended) finished(s, body, at - length)
        }
        return changed
    }

    /** One byte of a header packet, [offset] into it, at [at] in [body]: whether it belongs to the comments, which it no longer does then. */
    private fun written(s: Stream, offset: Long, body: ByteArray, at: Int): Boolean {
        if (s.packet == 0) return false
        val was = body[at].toInt() and 0xFF
        if (s.codec == Codec.Flac) {
            if (offset == 0L) {
                s.block = was
                val type = was and 0x7F
                // Cover art and what programs keep become padding, which FLAC has a block for.
                if (type != COMMENT && type !in KEPT) body[at] = ((was and 0x80) or PADDING).toByte()
                return type !in KEPT
            }
            if ((s.block and 0x7F) in KEPT) return false
            if (offset >= 4) body[at] = 0
            return true
        }
        val mark = s.codec.comments
        if (offset < mark.size) {
            if (body[at] != mark[offset.toInt()]) throw NotFollowed("not its comments")
            return true
        }
        // No writer's name and no comments: two lengths of zero, and for Vorbis a last bit that is set.
        body[at] = if (s.codec == Codec.Vorbis && offset == mark.size + 8L) 1 else 0
        return true
    }

    private fun finished(s: Stream, body: ByteArray, from: Int) {
        val length = s.offset
        if (s.codec == Codec.Flac) {
            if (s.packet == 0) {
                // The stream's facts stand after "fLaC" in the first packet, with their own block header.
                if (length < 51 || from + 13 >= body.size) throw NotFollowed("no facts of the stream")
                s.block = body[from + 13].toInt() and 0xFF
            } else if (length < 4 || ((s.block and 0x7F) == COMMENT && length < 12)) {
                throw NotFollowed("a block too short")
            }
            s.done = s.block and 0x80 != 0
        } else if (s.packet == 1) {
            val least = s.codec.comments.size + 8 + if (s.codec == Codec.Vorbis) 1 else 0
            if (length < least) throw NotFollowed("comments too short")
            s.done = true
        }
        s.packet++
        s.offset = 0
    }

    private const val PADDING = 1
    private const val COMMENT = 4
    private val KEPT = setOf(0, 1, 3)

    private val TABLE = IntArray(256) { n ->
        var r = n shl 24
        repeat(8) { r = if (r < 0) (r shl 1) xor 0x04C11DB7 else r shl 1 }
        r
    }

    /** OGG's own checksum, over a page whose checksum is zero meanwhile. */
    fun crc(page: ByteArray): Int {
        var r = 0
        for (b in page) r = (r shl 8) xor TABLE[((r ushr 24) xor b.toInt()) and 0xFF]
        return r
    }
}
