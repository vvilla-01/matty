package ceo.villa.matty.data.media

/**
 * A WebM or Matroska file without its tags, title, dates, chapters, attachments (cover art) and
 * the names of its tracks and of the program that made it. It is cleaned in place: what goes
 * becomes an empty element of the same length, so every position the file notes still holds and
 * the pictures and the sound are not touched.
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
                        within(c, track) {
                            if (it.id == TRACK_TYPE && it.size!! in 1..8 && c.at(it).last().toInt() == 1) video = true
                            if (it.id in TRACK_GONE || it.id == VOID || it.id == CRC) empty(out, it, end) else out.copy(it.start, it.end!! - it.start)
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
