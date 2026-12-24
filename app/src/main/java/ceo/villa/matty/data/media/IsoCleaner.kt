package ceo.villa.matty.data.media

/**
 * A video of the ISO base media family (MP4, MOV, 3GP, M4V: what phones record) without its
 * metadata, and without re-encoding: its boxes are walked, and every box that isn't one a player
 * needs where it stands (udta with its ©xyz position and maker, meta with Android's and Apple's
 * keys, XMP and other uuid boxes, QuickTime's preview picture) becomes a "free" box of zeros of the
 * same size, and the creation and modification times of the movie, its tracks and their media are
 * zeroed. Padding ("free", "skip", "wide") is zeroed as well, since some cameras write in it, and so
 * are what stands behind the last entry of a table, and the names a camera or an editor gives a
 * track and its encoder.
 *
 * A track that is neither picture nor sound goes: a drone's or an action camera's positions are
 * such a track, some of them written as subtitles, and so are the readings phones keep beside a
 * video. The one that says how bright an HDR picture is shown stays. Of the media data only what
 * the tables of the tracks that stay point to stays, and everything else in it becomes zeros: the
 * samples of a track that goes, and what some dashcams write between the frames without any track.
 *
 * Nothing moves, so every offset into the media data still holds: the picture, the sound, the
 * rotation matrix and the edit lists stay exactly as they were. Only the boxes' headers and the
 * tables are read, so a file of any size is cleaned without holding it.
 *
 * Not reached: what a camera or an encoder writes into the picture's own stream, between its frames
 * or in what sets its decoder up.
 */
internal object IsoCleaner {
    /** Every box that is read inside, and what a player needs there ("" is the file itself): any other box in it is blanked. */
    private val KEEP = mapOf(
        "" to setOf("ftyp", "styp", "moov", "mdat", "moof", "mfra", "sidx", "ssix", "pdin"),
        "moov" to setOf("mvhd", "trak", "mvex", "iods", "pssh"),
        "mvex" to setOf("mehd", "trex", "leva"),
        "trak" to setOf("tkhd", "edts", "mdia", "tref", "tapt"),
        "edts" to setOf("elst"),
        "tapt" to setOf("clef", "prof", "enof"),
        "mdia" to setOf("mdhd", "hdlr", "minf", "elng"),
        "minf" to setOf("vmhd", "smhd", "hmhd", "nmhd", "sthd", "hdlr", "dinf", "stbl"),
        "dinf" to setOf("dref"),
        "stbl" to setOf(
            "stsd", "stts", "ctts", "cslg", "stss", "stps", "stsh", "sdtp", "stdp", "padb",
            "stsc", "stsz", "stz2", "stco", "co64", "sbgp", "sgpd", "csgp", "subs", "saiz", "saio",
        ),
        "moof" to setOf("mfhd", "traf", "pssh"),
        "traf" to setOf("tfhd", "trun", "tfdt", "saiz", "saio", "sbgp", "sgpd", "csgp", "subs", "sdtp", "senc"),
        "mfra" to setOf("tfra", "mfro"),
    )
    private val PADDING = setOf("free", "skip", "wide")
    private val TIMES = setOf("mvhd", "tkhd", "mdhd")
    /** What goes among the boxes at the end of a sample description, where the others say how to decode it. */
    private val NOT_OF_A_CODEC = PADDING + setOf("udta", "meta", "uuid")
    /** How long some boxes are without their header, in their first and in their wider form; what is behind that says nothing. */
    private val LENGTHS = mapOf(
        "mvhd" to (100L to 112L), "tkhd" to (84L to 96L), "mdhd" to (24L to 36L), "vmhd" to (12L to 12L), "smhd" to (8L to 8L),
        "mehd" to (8L to 12L), "trex" to (24L to 24L), "mfhd" to (8L to 8L), "cslg" to (24L to 44L),
    )
    /** How long one entry is in the tables that say how many they have, likewise. */
    private val ENTRIES = mapOf(
        "stts" to (8L to 8L), "ctts" to (8L to 8L), "stss" to (4L to 4L), "stps" to (4L to 4L), "stsh" to (8L to 8L),
        "stsc" to (12L to 12L), "stco" to (4L to 4L), "co64" to (8L to 8L), "elst" to (12L to 20L),
    )
    /** The tracks that stay, by their handler: picture, sound, a picture that belongs to another, a sequence of stills. */
    private val SHOWN = setOf("vide", "soun", "auxv", "pict")
    /** What a track of ITU-T T.35 messages begins them with when they say how bright an HDR picture is shown: SMPTE ST 2094-50 and HDR10+. */
    private val BRIGHTNESS = listOf(byteArrayOf(0xB5.toByte(), 0, 0x90.toByte(), 0, 1), byteArrayOf(0xB5.toByte(), 0, 0x3C, 0, 1))
    /**
     * Sound that isn't compressed, whose tables may count its samples and not say how long one is:
     * how many bytes a sample of one channel takes, and 0 where only the description says that.
     */
    private val PLAIN_SOUND = mapOf(
        "raw " to 0L, "twos" to 0L, "sowt" to 0L, "NONE" to 0L, "lpcm" to 0L, "ipcm" to 0L, "fpcm" to 0L,
        "alaw" to 1L, "ulaw" to 1L, "in24" to 3L, "in32" to 4L, "fl32" to 4L, "fl64" to 8L,
    )
    /** QuickTime's older compressed sounds: so many samples of one channel take so many bytes. */
    private val PACKED_SOUND = mapOf("ima4" to Packet(64, 34), "MAC3" to Packet(6, 2), "MAC6" to Packet(6, 1), "agsm" to Packet(160, 33))
    /**
     * The walk reads only headers, so what it may read grows with the file: one box for every 8
     * bytes, which is the smallest a box can be, and never fewer than 200 000. (A recording written
     * one fragment per frame has seven boxes per frame, in little more than a hundred bytes.)
     */
    private const val MIN_BOXES = 200_000L
    private const val BYTES_PER_BOX = 8L
    /**
     * What is held is where the picture and the sound are and what becomes zeros, 16 bytes for each
     * stretch. Two hours at 60 frames a second, every frame and every bit of sound in a place of its
     * own, are 770 000.
     */
    private const val MOST_STRETCHES = 2_000_000
    /** And its tracks, of which a file has a handful. */
    private const val MOST_TRACKS = 1_000
    /** How many different descriptions of how long its samples are one sound may have. */
    private const val MOST_PACKETS = 16
    private const val MAX_DEPTH = 8

    /** Null when the file can't be followed. */
    fun clean(src: Source): Cleaned? = try { Walk(src).run() } catch (e: NotFollowed) { null }

    /** A box: where it starts, where what is in it starts, and where it ends. */
    private class Box(val type: String, val at: Long, val body: Long, val end: Long)

    /** A track: its id, whether it stays, its kind (null when it doesn't say), its sample descriptions, and the tables that say where its samples are. */
    private class Track(val id: Long, val stays: Boolean, val kind: String?, val about: Box?, val sizes: Box?, val perChunk: Box?, val chunks: Box?)

    /** So many [samples] of a sound take so many [bytes]. */
    private data class Packet(val samples: Long, val bytes: Long) {
        fun length(n: Long) = (n + samples - 1) / samples * bytes
    }

    /** Stretches of the file, as where each starts and where it ends. */
    private class Stretches {
        private var from = LongArray(64)
        private var to = LongArray(64)
        var size = 0
            private set

        fun add(start: Long, end: Long) {
            if (end <= start) return
            if (size > 0 && to[size - 1] == start) { to[size - 1] = end; return }
            if (size == from.size) {
                if (size >= MOST_STRETCHES) throw NotFollowed("too many stretches")
                val more = minOf(size * 2, MOST_STRETCHES)
                from = from.copyOf(more)
                to = to.copyOf(more)
            }
            from[size] = start
            to[size++] = end
        }

        /**
         * Puts them in order. The starts and the ends are sorted each on their own: the end at
         * a place is then where the stretches begun up to that place are over, whichever began
         * when, so what lies between it and the next start is in none of them.
         */
        fun sort() { from.sort(0, size); to.sort(0, size) }
        fun from(i: Int) = from[i]
        fun to(i: Int) = to[i]
    }

    private class Walk(val src: Source) {
        val c = Cursor(src)
        /** What becomes zeros, and where a box becomes a "free" one. */
        val zeros = Stretches()
        val frees = Stretches()
        var boxes = 0L
        val maxBoxes = maxOf(MIN_BOXES, src.size / BYTES_PER_BOX)
        /** The movie, where the media data is, and where the file's boxes really end. */
        var movie: Box? = null
        val media = Stretches()
        var fileEnd = src.size
        /** The movie's tracks, by where they start; the ids of those that stay and of those that go, and the size of a sample in a fragment that doesn't say. */
        val tracks = HashMap<Long, Track>()
        val staying = HashSet<Long>()
        val going = HashSet<Long>()
        val sampleSizes = HashMap<Long, Long>()
        /** The track being walked. */
        var track: Track? = null
        /** The fragment being walked: where it starts, and where the samples of the part before end, and those of the last part that stays. */
        var moof = 0L
        var follows = 0L
        var followsKept = 0L
        /** Where the picture and the sound are. */
        val kept = Stretches()

        fun run(): Cleaned {
            each(0, src.size, top = true) { b ->
                val first = movie
                when {
                    b.type == "mdat" -> media.add(b.body, b.end)
                    b.type != "moov" -> Unit
                    first == null -> movie = b
                    // The places in another one count from the start of a file that was joined to this one.
                    !same(first, b) -> throw NotFollowed("a second movie")
                }
            }
            readTracks(movie ?: throw NotFollowed("no movie"))
            boxes = 0
            children("", 0, fileEnd, 0)
            blankTheRest()
            zeros.sort()
            frees.sort()
            for (i in 1 until zeros.size) if (zeros.from(i) < zeros.to(i - 1)) throw NotFollowed("one change in another")
            return Cleaned(listOf(Piece.Blanked(fileEnd, LongArray(zeros.size) { zeros.from(it) }, LongArray(zeros.size) { zeros.to(it) }, LongArray(frees.size) { frees.from(it) })))
        }

        /** Whether two boxes are the same, byte for byte. */
        fun same(a: Box, b: Box): Boolean {
            if (a.end - a.at != b.end - b.at) return false
            val one = Cursor(src, a.at)
            val other = Cursor(src, b.at)
            while (one.pos < a.end) if (one.u8() != other.u8()) return false
            return true
        }

        /** The next box of a list that ends at [end], with the cursor at what is in it; null after the last one. */
        fun next(end: Long, top: Boolean = false): Box? {
            val at = c.pos
            if (at >= end) return null
            if (++boxes > maxBoxes) throw NotFollowed("too many boxes")
            // After a movie, what isn't a whole box is simply left out: a few stray bytes at the very
            // end of the file, a vendor's trailer, the last part of a recording that ended abruptly.
            fun stray(why: String): Box? = if (top && movie != null) null.also { fileEnd = at } else throw NotFollowed(why)
            if (end - at < 8) {
                // QuickTime ends some lists with four zero bytes.
                if (!top && end - at == 4L && c.u32be() == 0L) return null
                return stray("a box without its header")
            }
            val size32 = c.u32be()
            val typeBytes = c.bytes(4)
            if (!typeBytes.all(::letter)) return stray("not a box")
            val type = String(typeBytes, Charsets.ISO_8859_1)
            val size = when (size32) {
                0L -> end - at
                1L -> c.u64be()
                else -> size32
            }
            if (size < c.pos - at) return stray("a box shorter than its header")
            if (size > end - at) {
                // The media data of such a recording goes as far as the file does.
                return if (top && movie != null && type == "mdat") Box(type, at, c.pos, end) else stray("box runs past its end")
            }
            return Box(type, at, c.pos, at + size)
        }

        fun letter(b: Byte) = (b.toInt() and 0xFF).let { it in 0x20..0x7E || it == 0xA9 }

        /** Each box between [start] and [end], in order; [what] may move the cursor. */
        inline fun each(start: Long, end: Long, top: Boolean = false, what: (Box) -> Unit) {
            c.pos = start
            while (true) {
                val b = next(end, top) ?: return
                what(b)
                c.pos = b.end
            }
        }

        /** Walks the boxes of [parent], which are between [start] and [end]. */
        fun children(parent: String, start: Long, end: Long, depth: Int) {
            if (depth > MAX_DEPTH) throw NotFollowed("too deep")
            val keep = KEEP.getValue(parent)
            each(start, end, top = depth == 0) { b ->
                when {
                    b.type == "cmov" -> throw NotFollowed("compressed movie")
                    b.type in PADDING -> zeros.add(b.body, b.end)
                    b.type !in keep || (b.type == "trak" && tracks[b.at]?.stays == false) -> blank(b)
                    // The movie once more: a player reads the first.
                    b.type == "moov" && b.at != movie?.at -> blank(b)
                    b.type == "traf" -> if (fragment(b)) children(b.type, b.body, b.end, depth + 1) else blank(b)
                    b.type in KEEP -> {
                        if (b.type == "trak") track = tracks[b.at]
                        if (b.type == "moof") { moof = b.at; follows = b.at; followsKept = b.at }
                        children(b.type, b.body, b.end, depth + 1)
                    }
                    b.type == "tref" -> references(b)
                    // Its kind is in the first 12 bytes; then who made it, and its name.
                    b.type == "hdlr" -> behind(b, 12)
                    b.type == "stsd" -> descriptions(b)
                    b.type == "dref" -> otherFiles(b)
                    // Where the keys of an encrypted video are, somewhere among its samples.
                    b.type == "saio" -> throw NotFollowed("an encrypted video")
                    b.type in LENGTHS -> { if (b.type in TIMES) times(b); behind(b, wide(b, LENGTHS.getValue(b.type))) }
                    b.type in ENTRIES -> { val one = wide(b, ENTRIES.getValue(b.type)); if (b.end - b.body >= 8) { c.pos = b.body + 4; behind(b, 8 + c.u32be() * one) } }
                    b.type == "stsz" || b.type == "stz2" -> if (b.end - b.body >= 12) {
                        c.pos = b.body + 4
                        val each = c.u32be()
                        val bits = if (b.type == "stz2") each and 0xFF else if (each == 0L) 32L else 0L
                        behind(b, 12 + (c.u32be() * bits + 7) / 8)
                    }
                    b.type == "trun" -> if (b.end - b.body >= 8) {
                        val has = c.u32be()
                        val count = c.u32be()
                        behind(b, 8 + 4L * (has and 0x5).countOneBits() + count * 4 * (has and 0xF00).countOneBits())
                    }
                }
            }
        }

        /** The first or the second of [lengths], by the version of [b]. */
        fun wide(b: Box, lengths: Pair<Long, Long>): Long { c.pos = b.body; return if (b.end > b.body && c.u8() == 1) lengths.second else lengths.first }

        /** Zeroes what is in [b] behind its first [length] bytes. */
        fun behind(b: Box, length: Long) = zeros.add(minOf(b.body + length, b.end), b.end)

        /** The box becomes a "free" box of zeros: same size, so nothing after it moves. */
        fun blank(b: Box) {
            frees.add(b.at + 4, b.at + 8)
            zeros.add(b.body, b.end)
        }

        /** Zeroes the creation and modification times at the start of mvhd, tkhd or mdhd. */
        fun times(b: Box) {
            val width = wide(b, 4L to 8L)
            if (b.end - b.body < 4 + 2 * width) throw NotFollowed("a header too short")
            zeros.add(b.body + 4, b.body + 4 + 2 * width)
        }

        /** What a track says of others, as lists of their ids: one that is no longer there goes, and with the last of them the list. */
        fun references(tref: Box) = each(tref.body, tref.end) { b ->
            val ids = (b.end - b.body) / 4
            var gone = 0L
            for (i in 0 until ids) if (c.u32be() in going) gone++
            if (gone == ids) blank(b)
            else {
                c.pos = b.body
                if (gone > 0) for (i in 0 until ids) { val at = c.pos; if (c.u32be() in going) zeros.add(at, at + 4) }
                behind(b, ids * 4)
            }
        }

        /** Zeroes who made the encoder, its name, which only a picture's sample descriptions have, and what else in them isn't about decoding. */
        fun descriptions(stsd: Box) {
            val sound = track?.kind == "soun"
            val end = entries(stsd) { at, size ->
                if (track?.kind !in SHOWN) return@entries
                if (size >= 24) zeros.add(at + 20, at + 24)
                if (!sound && size >= 82) zeros.add(at + 50, at + 82)
                if (!sound) codecBoxes(at + 86, at + size)
                else if (size >= 36) {
                    c.pos = at + 16
                    // QuickTime's later descriptions of a sound are longer; an MP4's say so too and aren't.
                    val further = when (c.u16be()) { 1 -> 52L; 2 -> 72L; else -> 36L }
                    if (!codecBoxes(at + further, at + size)) codecBoxes(at + 36, at + size)
                }
            }
            zeros.add(end, stsd.end)
        }

        /**
         * Blanks what isn't about decoding among the boxes from [from] to [end]. False, and nothing
         * done, when what is there isn't one box after another, down to the last seven bytes.
         */
        fun codecBoxes(from: Long, end: Long): Boolean {
            for (blanking in listOf(false, true)) {
                var at = from
                while (end - at >= 8) {
                    c.pos = at
                    val size = c.u32be()
                    val type = c.bytes(4)
                    if (size < 8 || size > end - at || !type.all(::letter)) return false
                    if (blanking) {
                        val b = Box(String(type, Charsets.ISO_8859_1), at, c.pos, at + size)
                        if (b.type in NOT_OF_A_CODEC) blank(b)
                    }
                    at += size
                }
                if (at > end) return false
            }
            return true
        }

        /** Zeroes what a track says of the file its samples are in, a path on somebody's computer maybe: they are in this one. */
        fun otherFiles(dref: Box) {
            val end = entries(dref) { at, size -> if (size > 12) zeros.add(at + 12, at + size) }
            zeros.add(end, dref.end)
        }

        /** Each entry of a list (stsd, dref): where it starts, and how long it is. Returns where the last one ends, and the list's own end when they don't add up. */
        inline fun entries(list: Box, what: (Long, Long) -> Unit): Long {
            if (list.end - list.body < 8) return list.end
            c.pos = list.body + 4
            val count = c.u32be()
            var at = c.pos
            for (i in 0 until count) {
                if (list.end - at < 8) return list.end
                c.pos = at
                val size = c.u32be()
                if (size < 8 || size > list.end - at) return list.end
                what(at, size)
                at += size
            }
            return at
        }

        // ---- where the picture and the sound are ----

        /** Reads what the movie's tracks are, and where the samples of those that stay are. */
        fun readTracks(movie: Box) {
            each(movie.body, movie.end) { b ->
                if (b.type == "trak") tracks[b.at] = track(b)
                if (b.type == "mvex") each(b.body, b.end) { t ->
                    if (t.type == "trex" && t.end - t.body >= 24) { c.skip(4); val id = c.u32be(); c.skip(8); sampleSizes[id] = c.u32be() }
                    if (sampleSizes.size > MOST_TRACKS) throw NotFollowed("too many tracks")
                }
                if (tracks.size > MOST_TRACKS) throw NotFollowed("too many tracks")
            }
            val (stay, go) = tracks.values.partition { it.stays }
            if (stay.none { it.kind in SHOWN }) throw NotFollowed("neither picture nor sound")
            staying += stay.map { it.id }
            going += go.map { it.id }
            if (going.any { it in staying }) throw NotFollowed("two tracks of one name")
            stay.forEach(::samplesOf)
        }

        fun track(trak: Box): Track {
            var id = 0L
            var kind: String? = null
            var about: Box? = null
            var sizes: Box? = null
            var perChunk: Box? = null
            var chunks: Box? = null
            // Of two tables of one kind a player reads one, and which can't be told.
            fun only(known: Box?, b: Box): Box { if (known != null) throw NotFollowed("a table twice"); return b }
            fun look(parent: Box, depth: Int) {
                each(parent.body, parent.end) { b ->
                    when (b.type) {
                        "tkhd" -> { val wide = c.u8() == 1; c.skip(if (wide) 19 else 11); id = c.u32be() }
                        "hdlr" -> if (depth == 1) { c.skip(8); kind = String(c.bytes(4), Charsets.ISO_8859_1) }
                        "mdia", "minf", "stbl" -> if (depth < 3) look(b, depth + 1)
                        "stsd" -> about = only(about, b)
                        "stsz", "stz2" -> sizes = only(sizes, b)
                        "stsc" -> perChunk = only(perChunk, b)
                        "stco", "co64" -> chunks = only(chunks, b)
                    }
                }
            }
            look(trak, 0)
            return Track(id, kind in SHOWN || (kind == "meta" && brightness(about)), kind, about, sizes, perChunk, chunks)
        }

        /** Whether all that a track holds is how bright an HDR picture is shown, by its sample descriptions. */
        fun brightness(stsd: Box?): Boolean {
            var all = false
            if (stsd != null) entries(stsd) { at, size ->
                c.pos = at + 4
                val it35 = size >= 17 && String(c.bytes(4), Charsets.ISO_8859_1) == "it35"
                c.pos = minOf(at + 16, at + size)
                val begins = if (it35) c.bytes(minOf(c.u8().toLong(), at + size - at - 17).toInt()) else ByteArray(0)
                if (BRIGHTNESS.none { begins.startsWith(it) }) return false
                all = true
            }
            return all
        }

        /**
         * How long the samples of the sound described in [stsd] are, when its tables call each one
         * [same] bytes long. QuickTime counts a sound's samples there and calls each of them one
         * byte, so what its format and the description say counts as well.
         */
        fun packets(stsd: Box, same: Long): Set<Packet> {
            val all = HashSet<Packet>()
            entries(stsd) { at, size ->
                if (size < 36) return@entries
                c.pos = at + 4
                val format = String(c.bytes(4), Charsets.ISO_8859_1)
                val width = PLAIN_SOUND[format]
                if (width == null && same != 1L) return@entries
                c.pos = at + 16
                val version = c.u16be()
                c.pos = at + 24
                val channels = c.u16be().toLong()
                val bits = c.u16be()
                val told = when {
                    version == 1 && size >= 52 -> { c.pos = at + 36; val samples = c.u32be(); c.skip(4); Packet(samples, c.u32be()) }
                    version == 2 && size >= 72 -> { c.pos = at + 64; val bytes = c.u32be(); Packet(c.u32be(), bytes) }
                    else -> null
                }?.takeIf { it.samples > 0 && it.bytes > 0 }
                if (told != null) all += told
                // Sound that isn't compressed is read by the width of its samples, whatever its packets are said to be.
                if (told == null || (width != null && version == 1)) {
                    val packed = PACKED_SOUND[format]
                    all += if (packed != null) Packet(packed.samples, packed.bytes * channels) else Packet(1, channels * (width?.takeIf { it > 0 } ?: ((bits + 7) / 8).toLong()))
                }
                if (all.size > MOST_PACKETS) throw NotFollowed("too many kinds of sound")
            }
            return all
        }

        /** Adds where the samples of [t] are, as its tables have it: chunks of samples, one chunk after another. */
        fun samplesOf(t: Track) {
            val size = t.sizes ?: return
            val where = t.chunks ?: return
            val runs = t.perChunk ?: throw NotFollowed("samples in no chunk")
            // Each table is read in step with the others, by a cursor of its own.
            val sizes = Cursor(src, size.body + 4)
            val each = sizes.u32be()
            var left = sizes.u32be()
            val bits = if (size.type == "stz2") (each and 0xFF).toInt() else 32
            if (bits != 4 && bits != 8 && bits != 16 && bits != 32) throw NotFollowed("sizes of no width")
            val same = if (size.type == "stsz") each else 0
            if (same == 0L && left > (size.end - sizes.pos) * 8 / bits) throw NotFollowed("more samples than sizes")
            var half = -1
            fun one(): Long = when {
                same != 0L -> same
                bits == 32 -> sizes.u32be()
                bits == 16 -> sizes.u16be().toLong()
                bits == 8 -> sizes.u8().toLong()
                half >= 0 -> half.toLong().also { half = -1 }
                else -> sizes.u8().let { half = it and 0x0F; (it shr 4).toLong() }
            }
            val offsets = Cursor(src, where.body + 4)
            val width = if (where.type == "co64") 8 else 4
            val count = offsets.u32be()
            if (count > (where.end - offsets.pos) / width) throw NotFollowed("more chunks than places")
            val run = Cursor(src, runs.body + 4)
            var moreRuns = run.u32be()
            if (moreRuns > (runs.end - run.pos) / 12) throw NotFollowed("more runs than room")
            var inChunk = 0L
            // Each run says at which chunk it begins, and holds until the next one's.
            var nextFirst = if (moreRuns > 0) run.u32be() else Long.MAX_VALUE
            val packets = if (same != 0L && t.kind == "soun" && t.about != null) packets(t.about, same) else emptySet()
            // Such a sound is read chunk by chunk to the last, however many samples there are said to be.
            val byChunk = packets.isNotEmpty()
            if ((left > 0 || byChunk) && count > 0 && nextFirst != 1L) throw NotFollowed("samples in no chunk")
            var chunk = 1L
            while (chunk <= count && (left > 0 || byChunk)) {
                if (chunk == nextFirst) {
                    val n = run.u32be()
                    // Players pass over a last run of nothing.
                    if (n > 0 || moreRuns > 1 || chunk == 1L) inChunk = n
                    run.skip(4)
                    nextFirst = if (--moreRuns > 0) run.u32be() else Long.MAX_VALUE
                    if (nextFirst <= chunk) throw NotFollowed("runs out of order")
                }
                val at = if (width == 8) offsets.u64be() else offsets.u32be()
                val n = if (byChunk) inChunk else minOf(inChunk, left)
                left = maxOf(0, left - n)
                if (same == 0L) { var sum = 0L; for (i in 0 until n) sum += one(); keep(at, sum) }
                else if (!byChunk) keep(at, n * same)
                else {
                    val packed = packets.maxOf { it.length(n) }
                    // Called a byte each, samples that come in packets are a count: they may take less than that.
                    val length = if (same == 1L && packets.all { it.samples > 1 }) packed else maxOf(n * same, packed)
                    // What the packets say is kept only as far as the media data goes.
                    keep(at, mediaEnd(at)?.let { end -> minOf(length, end - at) } ?: length)
                }
                chunk++
            }
            // A player may find them somewhere all the same, where they would be zeros now.
            if (left > 0) throw NotFollowed("samples in no chunk")
        }

        /** Whether the part of a fragment in [traf] is of a track that stays; where its samples are is noted then. */
        fun fragment(traf: Box): Boolean {
            var head: Box? = null
            var offset: Long? = null
            each(traf.body, traf.end) { b ->
                if (b.type == "tfhd" && head == null) head = b
                if (b.type == "trun" && offset == null) offset = if (c.u32be() and 0x1 != 0L) { c.skip(4); c.u32be().toInt().toLong() } else 0
            }
            val h = head ?: return false
            c.pos = h.body
            val flags = c.u32be()
            val id = c.u32be()
            var base = when {
                flags and 0x1 != 0L -> c.u64be()
                flags and 0x20000 != 0L -> moof
                // Counted from where the samples of the part before it end, and those of the first from the fragment's own start.
                else -> follows
            }
            if (flags and 0x2 != 0L) c.skip(4)
            if (flags and 0x8 != 0L) c.skip(4)
            val size = if (flags and 0x10 != 0L) c.u32be() else sampleSizes[id] ?: 0
            if (flags and 0x20001 == 0L && follows != moof && id in staying && mediaEnd(moof + (offset ?: 0)) != null) {
                // Some programs count every part from the fragment's start and don't say so. Where the
                // samples can be in both places, both stay; with a track that goes, one may be its.
                if (mediaEnd(follows + (offset ?: 0)) == null) base = moof
                else if (going.isNotEmpty()) throw NotFollowed("samples in two places")
                else runs(traf, id, moof, size)
            }
            // Without the parts that go, a player would count from another place.
            if (flags and 0x20001 == 0L && id in staying && base == follows && followsKept != follows) throw NotFollowed("counted from a part that goes")
            follows = runs(traf, id, base, size)
            if (id in staying) followsKept = follows
            return id in staying
        }

        /** Notes where the samples of the track [id] in [traf] are, counted from [base]; returns where the last one ends. */
        fun runs(traf: Box, id: Long, base: Long, size: Long): Long {
            var at = base
            each(traf.body, traf.end) { b ->
                if (b.type == "trun") {
                    val has = c.u32be()
                    val count = c.u32be()
                    if (has and 0x1 != 0L) at = base + c.u32be().toInt()
                    if (has and 0x4 != 0L) c.skip(4)
                    var length = 0L
                    if (has and 0x200 == 0L) length = count * size
                    else {
                        val before = if (has and 0x100 != 0L) 4L else 0L
                        val after = (if (has and 0x400 != 0L) 4L else 0L) + if (has and 0x800 != 0L) 4L else 0L
                        if (count > (b.end - c.pos) / (before + 4 + after)) throw NotFollowed("more samples than sizes")
                        for (i in 0 until count) { c.skip(before); length += c.u32be(); c.skip(after) }
                    }
                    if (id in staying) keep(at, length)
                    at += length
                }
            }
            return at
        }

        /** Where the media data that [at] is in ends, null outside of it; it is in the order of the file. */
        fun mediaEnd(at: Long): Long? {
            var low = 0
            var high = media.size
            while (low < high) {
                val i = (low + high) ushr 1
                if (media.to(i) <= at) low = i + 1 else high = i
            }
            return if (low < media.size && media.from(low) <= at) media.to(low) else null
        }

        /** Notes that the [length] bytes at [at] stay. What a recording cut short no longer has isn't there to be kept. */
        fun keep(at: Long, length: Long) {
            if (at < 0 || length < 0) throw NotFollowed("samples of no known place")
            if (fileEnd < src.size && at < src.size && length > maxOf(0, fileEnd - at)) throw NotFollowed("samples in what is left out")
            if (at < fileEnd) kept.add(at, at + minOf(length, fileEnd - at))
        }

        /** Everything in the media data that isn't the picture or the sound becomes zeros. */
        fun blankTheRest() {
            kept.sort()
            zeros.sort()
            // A file with its picture in what goes isn't one this knows.
            var z = 0
            for (i in 0 until kept.size) {
                while (z < zeros.size && zeros.to(z) <= kept.from(i)) z++
                if (z < zeros.size && zeros.from(z) < kept.to(i)) throw NotFollowed("samples in what goes")
            }
            var k = 0
            for (m in 0 until media.size) {
                var at = media.from(m)
                val end = media.to(m)
                while (k < kept.size && kept.from(k) < end) {
                    if (kept.from(k) > at) zeros.add(at, kept.from(k))
                    at = maxOf(at, kept.to(k))
                    if (kept.to(k) > end) break
                    k++
                }
                if (at < end) zeros.add(at, end)
            }
        }
    }
}
