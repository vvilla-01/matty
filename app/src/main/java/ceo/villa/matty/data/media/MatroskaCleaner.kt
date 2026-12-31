package ceo.villa.matty.data.media

/**
 * A WebM or Matroska file without its tags, title, dates, chapters, attachments (cover art), the
 * names of its tracks and of the program that made it, and the comments in what a track's codec
 * starts with. It is cleaned in place: what goes becomes an empty element of the same length (or
 * empty comments of the same length), so every position the file notes still holds and the pictures
 * and the sound are not touched.
 */
internal object MatroskaCleaner {
    private const val EBML = 0x1A45DFA3L
    private const val DOC_TYPE = 0x4282L
    private const val SEGMENT = 0x18538067L
    private const val SEEK_HEAD = 0x114D9B74L
    private const val SEEK = 0x4DBBL
    private const val SEEK_ID = 0x53ABL
    private const val INFO = 0x1549A966L
    private const val TRACKS = 0x1654AE6BL
    private const val TRACK = 0xAEL
    private const val TRACK_TYPE = 0x83L
    private const val CODEC = 0x86L
    private const val CODEC_PRIVATE = 0x63A2L
    private const val CLUSTER = 0x1F43B675L
    private const val CUES = 0x1C53BB6BL
    private const val ATTACHMENTS = 0x1941A469L
    private const val CHAPTERS = 0x1043A770L
    private const val TAGS = 0x1254C367L
    private const val VOID = 0xECL
    private const val CRC = 0xBFL

    /** What goes whole. */
    private val GONE = setOf(TAGS, ATTACHMENTS, CHAPTERS)
    /** What can follow a cluster that doesn't say how long it is. */
    private val TOP = GONE + setOf(CLUSTER, CUES, INFO, TRACKS, SEEK_HEAD, EBML, SEGMENT)
    /** Of the file's facts only its clock and its length say how to play it. */
    private val INFO_KEPT = setOf(0x2AD7B1L, 0x4489L)
    /** The programs that made it, which have to be there but may be empty. */
    private val INFO_EMPTIED = setOf(0x4D80L, 0x5741L)
    /** A track's name, and its link to an attachment. */
    private val TRACK_GONE = setOf(0x536EL, 0x7446L)

    private class Element(val id: Long, val start: Long, val data: Long, /** Null when it doesn't say. */ val size: Long?) {
        val end: Long? = size?.let { data + it }
    }

    fun plan(src: Source): LooseCleaned {
        val c = Cursor(src)
        val out = PlanBuilder()
        val header = element(c)
        val headerEnd = header.end
        if (header.id != EBML || headerEnd == null || header.size!! > 64 * 1024 || headerEnd > src.size) throw NotFollowed("no header")
        var webm = false
        within(c, header) { if (it.id == DOC_TYPE) webm = String(c.at(it), Charsets.ISO_8859_1).trimEnd('\u0000') == "webm" }
        out.copy(0, headerEnd)
        c.pos = headerEnd
        var segment = element(c)
        while (segment.id == VOID) {
            empty(out, segment, src.size)
            c.pos = segment.end!!
            segment = element(c)
        }
        if (segment.id != SEGMENT) throw NotFollowed("no segment")
        out.copy(segment.start, segment.data - segment.start)
        val end = minOf(segment.end ?: src.size, src.size)
        var video = false
        var tracks = false
        c.pos = segment.data
        while (c.pos < end) {
            val e = element(c)
            val stop = e.end
            // Where a recording was cut short, everything up to there still plays.
            val short = stop != null && stop > end
            when (e.id) {
                CLUSTER -> if (stop != null) { out.copy(e.start, minOf(stop, end) - e.start) } else { cluster(c, out, e, end); continue }
                CUES -> { if (stop == null || short) break; out.copy(e.start, stop - e.start) }
                SEEK_HEAD -> { fits(e, end); out.copy(e.start, e.data - e.start); within(c, e) { if (it.id == SEEK && !pointsAtGone(c, it)) out.copy(it.start, it.end!! - it.start) else empty(out, it, end) } }
                INFO -> { fits(e, end); out.copy(e.start, e.data - e.start); within(c, e) { info(out, it, end) } }
                TRACKS -> {
                    fits(e, end)
                    tracks = true
                    out.copy(e.start, e.data - e.start)
                    within(c, e) { track ->
                        if (track.id != TRACK) { empty(out, track, end); return@within }
                        out.copy(track.start, track.data - track.start)
                        // The codec first: what it needs to start with may stand before its name.
                        var codec = ""
                        within(c, track) {
                            if (it.id == TRACK_TYPE && it.size!! in 1..8 && c.at(it).last().toInt() == 1) video = true
                            if (it.id == CODEC) codec = String(c.at(it), Charsets.ISO_8859_1).trimEnd('\u0000')
                        }
                        within(c, track) {
                            if (it.id in TRACK_GONE || it.id == VOID || it.id == CRC) empty(out, it, end)
                            else if (it.id == CODEC_PRIVATE) setup(c, out, it, codec)
                            else out.copy(it.start, it.end!! - it.start)
                        }
                    }
                }
                EBML, SEGMENT -> throw NotFollowed("a second file behind the first")
                else -> {
                    if (stop == null) throw NotFollowed("an element without its length")
                    if (short) { if (e.id in GONE || e.id == VOID) break else throw NotFollowed("an element past the end") }
                    empty(out, e, end)
                }
            }
            if (short) break
            c.pos = stop!!
        }
        if (!tracks) throw NotFollowed("no tracks")
        // What another program hung behind the file goes; a second file joined to it would be lost, so then nothing is done.
        if (end < src.size && src.size - end >= 4 && Cursor(src, end).u32be() == EBML) throw NotFollowed("a second file behind the first")
        val base = if (webm) "webm" else "x-matroska"
        return LooseCleaned(out.build(), if (video) "video/$base" else "audio/$base")
    }

    private fun info(out: PlanBuilder, e: Element, end: Long) = when (e.id) {
        in INFO_KEPT -> out.copy(e.start, e.end!! - e.start)
        in INFO_EMPTIED -> { out.copy(e.start, e.data - e.start); out.zeros(e.size!!) }
        else -> empty(out, e, end)
    }

    /** What [codec] needs to start with, [e], which for some is where their comments stand as well: those are written over, and every byte keeps its place. */
    private fun setup(c: Cursor, out: PlanBuilder, e: Element, codec: String) = when (codec) {
        // No writer's name and no comments, as in [OggCleaner]: two lengths of zero, and for Vorbis a last bit that is set.
        "A_VORBIS" -> packets(c, out, e, byteArrayOf(3) + ascii("vorbis"), ByteArray(8) + 1)
        "V_THEORA" -> packets(c, out, e, byteArrayOf(0x81.toByte()) + ascii("theora"), ByteArray(8))
        "A_FLAC" -> blocks(c, out, e)
        else -> out.copy(e.start, e.end!! - e.start)
    }

    /**
     * The three packets a Vorbis or a Theora begins with, one after another behind the lengths of the first
     * two: the second is its comments, which begin with [mark] and are written over with [none].
     */
    private fun packets(c: Cursor, out: PlanBuilder, e: Element, mark: ByteArray, none: ByteArray) {
        val end = e.end!!
        c.pos = e.data
        if (c.u8() != 2) throw NotFollowed("not three packets")
        fun length(): Long { var n = 0L; do { val b = c.u8(); n += b } while (b == 255); return n }
        val first = length()
        val comments = length()
        val from = c.pos + first
        if (from + comments > end) throw NotFollowed("comments past the end")
        if (comments < mark.size + none.size) throw NotFollowed("comments too short")
        c.pos = from
        if (!c.bytes(mark.size).contentEquals(mark)) throw NotFollowed("not its comments")
        out.copy(e.start, c.pos - e.start)
        out.put(none)
        out.zeros(comments - mark.size - none.size)
        out.copy(from + comments, end - from - comments)
    }

    /**
     * The blocks a FLAC begins with: its facts and its seek table stay, and its comments, its cover art and what
     * programs keep in it become padding. Of the comments the one that says where its [speakers] stand is kept.
     */
    private fun blocks(c: Cursor, out: PlanBuilder, e: Element) {
        val end = e.end!!
        c.pos = e.data
        if (e.size!! < 4 || !c.bytes(4).contentEquals(ascii("fLaC"))) throw NotFollowed("not a FLAC's blocks")
        out.copy(e.start, c.pos - e.start)
        var first = true
        while (first || c.pos < end) {
            val at = c.pos
            val h = c.u32be()
            val type = ((h ushr 24) and 0x7F).toInt()
            val length = h and 0xFFFFFF
            if (type == 127 || first != (type == STREAM_INFO) || (first && length != 34L)) throw NotFollowed("not a FLAC's blocks")
            val stop = c.pos + length
            val last = h ushr 31 != 0L
            if (stop > end || (last && stop != end)) throw NotFollowed("not where its blocks end")
            if (type == STREAM_INFO || type == SEEK_TABLE) out.copy(at, stop - at) else {
                val said = if (type == COMMENTS) speakers(c, stop) else null
                val kind = if (said == null) PADDING else COMMENTS
                // No writer's name, and one comment.
                val kept = said?.let { byteArrayOf(0, 0, 0, 0, 1, 0, 0, 0, it.size.toByte(), 0, 0, 0) + it } ?: ByteArray(0)
                out.put(byteArrayOf((if (last) 0x80 or kind else kind).toByte(), (length ushr 16).toByte(), (length ushr 8).toByte(), length.toByte()) + kept)
                out.zeros(length - kept.size)
            }
            c.pos = stop
            first = false
        }
    }

    /**
     * The comment that says where a FLAC's speakers stand, among the comments from [c] to [stop]: a FLAC has
     * numbers for the common ways only, and tells of another (2.1, say) here. Null when there is none.
     */
    private fun speakers(c: Cursor, stop: Long): ByteArray? {
        if (stop - c.pos < 8) return null
        // Behind the writer's name and how many comments there are, each stands behind its length.
        var at = c.pos + 8 + c.u32le()
        while (at + 4 <= stop) {
            c.pos = at
            val length = c.u32le()
            at += 4 + length
            if (at > stop) break
            if (length <= SPEAKERS.size || length > SPEAKERS.size + 8) continue
            val said = c.bytes(length.toInt())
            if (said.startsWith(SPEAKERS) && said.drop(SPEAKERS.size).all { it.toInt().toChar() in "0123456789abcdefABCDEF" }) return said
        }
        return null
    }

    private val SPEAKERS = ascii("WAVEFORMATEXTENSIBLE_CHANNEL_MASK=0x")

    /** The kinds of a FLAC's blocks. */
    private const val STREAM_INFO = 0
    private const val PADDING = 1
    private const val SEEK_TABLE = 3
    private const val COMMENTS = 4

    /** A cluster that doesn't say how long it is (a recording written as it was made): its parts, up to the next element that can't be one. */
    private fun cluster(c: Cursor, out: PlanBuilder, e: Element, end: Long) {
        out.copy(e.start, e.data - e.start)
        c.pos = e.data
        while (c.pos < end) {
            val part = element(c)
            if (part.id in TOP) { c.pos = part.start; return }
            val stop = minOf(part.end ?: throw NotFollowed("a part without its length"), end)
            out.copy(part.start, stop - part.start)
            c.pos = stop
        }
    }

    /** Whether a note of where things stand is of something that is gone. */
    private fun pointsAtGone(c: Cursor, seek: Element): Boolean {
        var gone = false
        within(c, seek) { e ->
            if (e.id == SEEK_ID && e.size!! in 1..4) gone = c.at(e).fold(0L) { n, b -> (n shl 8) or (b.toLong() and 0xFF) } in GONE
        }
        return gone
    }

    private fun fits(e: Element, end: Long) {
        if (e.end == null || e.end > end) throw NotFollowed("an element past the end")
    }

    /** Every element inside [parent], whose length is known and holds. [c] stands anywhere after. */
    private fun within(c: Cursor, parent: Element, each: (Element) -> Unit) {
        val end = parent.end ?: throw NotFollowed("an element without its length")
        c.pos = parent.data
        while (c.pos < end) {
            val e = element(c)
            val stop = e.end ?: throw NotFollowed("an element without its length")
            if (stop > end) throw NotFollowed("an element past its parent")
            each(e)
            c.pos = stop
        }
    }

    private fun Cursor.at(e: Element): ByteArray {
        if (e.size == null || e.size > 4096) throw NotFollowed("an element too long")
        pos = e.data
        return bytes(e.size.toInt())
    }

    /** [e] as an empty element of the same length. */
    private fun empty(out: PlanBuilder, e: Element, end: Long) {
        val stop = e.end ?: throw NotFollowed("an element without its length")
        if (stop > end) throw NotFollowed("an element past the end")
        val whole = stop - e.start
        // One byte says its length up to 126; beyond that, eight do.
        if (whole - 2 <= 126) {
            out.put(byteArrayOf(VOID.toByte(), (0x80 or (whole - 2).toInt()).toByte()))
            out.zeros(whole - 2)
        } else {
            val size = whole - 9
            out.put(byteArrayOf(VOID.toByte(), 1) + ByteArray(7) { (size ushr (48 - 8 * it)).toByte() })
            out.zeros(size)
        }
    }

    private fun element(c: Cursor): Element {
        val start = c.pos
        val first = c.u8()
        val idBytes = Integer.numberOfLeadingZeros(first) - 23
        if (idBytes !in 1..4) throw NotFollowed("not an element")
        var id = first.toLong()
        repeat(idBytes - 1) { id = (id shl 8) or c.u8().toLong() }
        val lead = c.u8()
        val sizeBytes = Integer.numberOfLeadingZeros(lead) - 23
        if (sizeBytes !in 1..8) throw NotFollowed("not a length")
        var size = (lead and (0xFF ushr sizeBytes)).toLong()
        repeat(sizeBytes - 1) { size = (size shl 8) or c.u8().toLong() }
        val unknown = size == (1L shl (7 * sizeBytes)) - 1
        return Element(id, start, c.pos, if (unknown) null else size)
    }
}
