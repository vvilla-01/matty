package ceo.villa.matty

import ceo.villa.matty.data.media.ArraySource
import ceo.villa.matty.data.media.LooseKind
import ceo.villa.matty.data.media.Route
import ceo.villa.matty.data.media.cleanLoose
import ceo.villa.matty.data.net.MediaNames
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Sound files, WebM, Matroska and OGG lose their tags, dates and cover art before they are sent,
 * and what plays stays byte for byte. The samples under test/resources/media were made with
 * ffmpeg and say "Secret…" in every field that holds text.
 */
class LooseMediaTest {
    private fun sample(name: String) = javaClass.getResourceAsStream("/media/$name")!!.use { it.readBytes() }

    private fun clean(bytes: ByteArray): ByteArray? {
        val src = ArraySource(bytes)
        return cleanLoose(src)?.cleaned?.toByteArray(src)
    }

    private fun mimeOf(bytes: ByteArray): String? = cleanLoose(ArraySource(bytes))?.mime
    private fun kindOf(bytes: ByteArray) = LooseKind.of(bytes.copyOf(minOf(bytes.size, 64)))

    private fun latin(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun ByteArray.at(needle: ByteArray, from: Int = 0): Int {
        outer@ for (i in from..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }
    private fun ByteArray.has(text: String) = at(latin(text)) >= 0

    private val samples = mapOf(
        "sound.mp3" to "audio/mpeg", "sound.aac" to "audio/aac", "sound.flac" to "audio/flac", "sound.wav" to "audio/wav", "sound.aiff" to "audio/aiff",
        "vorbis.ogg" to "audio/ogg", "opus.ogg" to "audio/ogg", "flac.ogg" to "audio/ogg", "speex.ogg" to "audio/ogg", "theora.ogv" to "video/ogg",
        "clip.webm" to "video/webm", "live.webm" to "video/webm", "clip.mkv" to "video/x-matroska",
    )

    @Test fun `every sample carries its secrets, and none is left afterwards`() {
        samples.forEach { (name, mime) ->
            val before = sample(name)
            assertTrue(name, before.has("SecretTitle") && before.has("SecretArtist"))
            assertNotNull(name, kindOf(before))
            val after = clean(before)
            assertNotNull("$name was not followed", after)
            assertFalse("$name still says a secret", after!!.has("Secret"))
            assertFalse("$name still has its cover", after.has("JFIF"))
            assertEquals(name, mime, mimeOf(before))
            // Clean already: a second time changes nothing.
            assertArrayEquals(name, after, clean(after))
            assertTrue(name, after.size <= before.size)
        }
    }

    @Test fun `none of them was a picture or an MP4 video before, so all went as they were`() {
        samples.keys.forEach { assertEquals(it, Route.AsIs, Route.of(sample(it).copyOf(64), "application/octet-stream")) }
    }

    @Test fun `documents are none of these, and aren't even copied`() {
        listOf(
            latin("%PDF-1.7\n%\u00e2\u00e3"), latin("PK\u0003\u0004\u0014\u0000"), latin("Just some words in a text file."), ByteArray(0), ByteArray(1) { -1 },
            // A text file in UTF-16, either way round.
            byteArrayOf(-1, -2, 72, 0, 105, 0), byteArrayOf(-2, -1, 0, 72, 0, 105),
            latin("RIFF\u0010\u0000\u0000\u0000AVI LIST"), latin("RIFF\u0010\u0000\u0000\u0000WEBPVP8 "), latin("FORM\u0000\u0000\u0000\u0010ILBMBMHD"),
        ).forEach { assertNull(String(it, Charsets.ISO_8859_1), LooseKind.of(it)); assertNull(clean(it)) }
    }

    // ---- MP3 and AAC ----------------------------------------------------------------------

    /** Where the first MP3 frame of the sample starts: after its ID3v2 tag. */
    private fun mp3Sound(b: ByteArray): ByteArray {
        val size = (0..3).fold(0) { n, i -> (n shl 7) or b[6 + i].toInt() }
        return b.copyOfRange(10 + size, b.size - 128)
    }

    @Test fun `an MP3 keeps exactly its frames`() {
        val before = sample("sound.mp3")
        assertEquals("TAG", String(before, before.size - 128, 3, Charsets.ISO_8859_1))
        assertArrayEquals(mp3Sound(before), clean(before))
    }

    @Test fun `every kind of tag goes, in front, behind and between`() {
        val sound = mp3Sound(sample("sound.mp3"))
        fun le(n: Int) = ByteArray(4) { (n ushr (8 * it)).toByte() }
        fun ape(footer: Boolean): ByteArray {
            val item = le(12) + le(0) + latin("Artist\u0000SecretArtist")
            fun mark(header: Boolean) = latin("APETAGEX") + le(2000) + le(item.size + 32) + le(1) + byteArrayOf(0, 0, 0, if (header) 0xA0.toByte() else 0x80.toByte()) + ByteArray(8)
            return if (footer) mark(true) + item + mark(false) else mark(true) + item + mark(false)
        }
        val v1 = latin("TAG") + latin("SecretTitle").copyOf(125)
        val plus = latin("TAG+") + latin("SecretTitle").copyOf(223)
        val words = latin("LYRICSBEGININD0000200LYR00012Secret words")
        val lyrics = words + latin("%06d".format(words.size)) + latin("LYRICS200")
        val id3 = latin("ID3") + byteArrayOf(4, 0, 0, 0, 0, 0, 20) + latin("SecretTitle").copyOf(20)
        val foot = latin("ID3") + byteArrayOf(4, 0, 0x10, 0, 0, 0, 20) + latin("SecretTitle").copyOf(20) + latin("3DI") + byteArrayOf(4, 0, 0x10, 0, 0, 0, 20)
        listOf(
            "ID3v2" to id3 + sound, "two ID3v2" to id3 + id3 + sound, "ID3v2 with a footer" to foot + sound, "ID3v2 behind" to sound + foot,
            "ID3v1" to sound + v1, "extended ID3v1" to sound + plus + v1, "APE behind" to sound + ape(true), "APE before ID3v1" to sound + ape(true) + v1,
            "APE in front" to ape(false) + sound, "Lyrics3" to sound + lyrics + v1, "padding" to id3 + ByteArray(500) + sound + ByteArray(300),
            "all of them" to id3 + sound + ape(true) + lyrics + plus + v1,
        ).forEach { (what, file) -> assertArrayEquals(what, sound, clean(file)) }
        // Two files joined, each with its tags.
        assertArrayEquals(sound + sound, clean(id3 + sound + v1 + id3 + sound + v1))
        // A bare one, without any, is what it was.
        assertArrayEquals(sound, clean(sound))
    }

    @Test fun `two sounds joined at two sample rates both stay`() {
        // An MPEG-1 frame at 128 kbit/s and 44.1 kHz, and an MPEG-2 one at 64 kbit/s and 22.05 kHz.
        fun frames(n: Int, length: Int, vararg head: Int) = (1..n).fold(ByteArray(0)) { all, i -> all + ByteArray(length) { k -> if (k < 4) head[k].toByte() else (i + k and 0x3F).toByte() } }
        val high = frames(6, 417, 0xFF, 0xFB, 0x90, 0x00)
        val low = frames(6, 208, 0xFF, 0xF3, 0x80, 0x00)
        val tag = latin("ID3") + byteArrayOf(3, 0, 0, 0, 0, 0, 12) + latin("SecretTitle ")
        assertArrayEquals(high + low, clean(tag + high + low))
        assertArrayEquals("with a tag between", high + low + high, clean(high + tag + low + high))
        assertEquals("audio/mpeg", mimeOf(high + low))
        // One mark of a frame in what stands between is still not a frame.
        assertArrayEquals(high + high, clean(high + low.copyOf(150) + high))
    }

    @Test fun `what only looks like an MP3 isn't touched`() {
        // An ID3 tag in front of something else, and noise that starts like a frame.
        val tag = latin("ID3") + byteArrayOf(3, 0, 0, 0, 0, 0, 4) + ByteArray(4)
        assertNull(clean(tag + latin("Nothing that plays. ".repeat(50))))
        assertNull(clean(byteArrayOf(-1, -5) + ByteArray(5000) { (it * 7).toByte() }.map { if (it == (-1).toByte()) 0 else it }.toByteArray()))
        // A tag that says it is longer than the file.
        assertNull(clean(latin("ID3") + byteArrayOf(3, 0, 0, 127, 127, 127, 127) + mp3Sound(sample("sound.mp3"))))
    }

    @Test fun `an AAC stream keeps exactly its frames`() {
        val before = sample("sound.aac")
        val after = clean(before)!!
        assertEquals(before.size, before.at(after) + after.size)
        assertEquals(0xFF, after[0].toInt() and 0xFF)
    }

    // ---- FLAC, WAV, AIFF ------------------------------------------------------------------

    @Test fun `a FLAC keeps its facts, and its sound`() {
        val before = sample("sound.flac")
        val after = clean(before)!!
        assertEquals("fLaC", String(after, 0, 4, Charsets.ISO_8859_1))
        // The facts are the only block left, and say they are the last.
        assertEquals(0x80, after[4].toInt() and 0xFF)
        assertArrayEquals(before.copyOfRange(8, 42), after.copyOfRange(8, 42))
        val sound = after.copyOfRange(42, after.size)
        assertEquals(before.size, before.at(sound) + sound.size)
        assertFalse(after.has("Lavf"))
        // With an ID3 tag in front, which players put up with.
        val tagged = latin("ID3") + byteArrayOf(4, 0, 0, 0, 0, 0, 20) + latin("SecretTitle").copyOf(20) + before
        assertArrayEquals(after, clean(tagged))
    }

    private fun chunks(b: ByteArray, little: Boolean): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var at = 12
        while (at + 8 <= b.size) {
            val n = (0..3).fold(0) { v, i -> v or ((b[at + 4 + i].toInt() and 0xFF) shl if (little) 8 * i else 24 - 8 * i) }
            out += String(b, at, 4, Charsets.ISO_8859_1) to b.copyOfRange(at + 8, at + 8 + n)
            at += 8 + n + (n and 1)
        }
        assertEquals(b.size, at)
        return out
    }

    @Test fun `a WAV and an AIFF keep their format and their sound, and say how long they are`() {
        for ((name, little, kept) in listOf(Triple("sound.wav", true, listOf("fmt ", "data")), Triple("sound.aiff", false, listOf("COMM", "SSND")))) {
            val before = sample(name)
            val after = clean(before)!!
            val was = chunks(before, little).toMap()
            val now = chunks(after, little)
            assertTrue(was.size > now.size)
            assertEquals(kept, now.map { it.first })
            now.forEach { (id, data) -> assertArrayEquals(id, was[id], data) }
            val stated = (0..3).fold(0) { v, i -> v or ((after[4 + i].toInt() and 0xFF) shl if (little) 8 * i else 24 - 8 * i) }
            assertEquals(after.size - 8, stated)
        }
    }

    @Test fun `a WAV whose recording was cut off keeps the sound it has`() {
        val fmt = latin("fmt \u0010\u0000\u0000\u0000\u0001\u0000\u0001\u0000\u0040\u001f\u0000\u0000\u0080\u003e\u0000\u0000\u0002\u0000\u0010\u0000")
        val head = latin("RIFF\u00ff\u00ff\u00ff\u007fWAVE") + fmt + latin("data\u00ff\u00ff\u00ff\u007f")
        val out = clean(head + ByteArray(101) { 5 })!!
        assertArrayEquals(ByteArray(101) { 5 }, chunks(out, true).single { it.first == "data" }.second)
        // One that never wrote its length, or has no format, isn't followed.
        assertNull(clean(latin("RIFF\u0000\u0000\u0000\u0000WAVE") + fmt + latin("data\u0000\u0000\u0000\u0000") + ByteArray(100) { 5 }))
        assertNull(clean(latin("RIFF\u0000\u0000\u0000\u0000WAVE") + latin("data\u0004\u0000\u0000\u0000") + ByteArray(4)))
    }

    // ---- OGG ------------------------------------------------------------------------------

    /** Every page of an OGG file, each checked against its own checksum (worked out here the long way). */
    private fun pages(b: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var at = 0
        while (at < b.size) {
            assertEquals("OggS", String(b, at, 4, Charsets.ISO_8859_1))
            val count = b[at + 26].toInt() and 0xFF
            val length = 27 + count + (0 until count).sumOf { b[at + 27 + it].toInt() and 0xFF }
            val page = b.copyOfRange(at, at + length)
            val stated = (0..3).fold(0) { n, i -> n or ((page[22 + i].toInt() and 0xFF) shl (8 * i)) }
            var crc = 0
            page.forEachIndexed { i, x ->
                crc = crc xor ((if (i in 22..25) 0 else x.toInt()) shl 24)
                repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            }
            assertEquals("a page's checksum", crc, stated)
            out += page
            at += length
        }
        return out
    }

    @Test fun `an OGG keeps every page in its place, with the sound's own untouched`() {
        for (name in listOf("vorbis.ogg", "opus.ogg", "flac.ogg", "speex.ogg", "theora.ogv")) {
            val before = sample(name)
            val after = clean(before)!!
            assertEquals(name, before.size, after.size)
            val was = pages(before)
            val now = pages(after)
            assertEquals(name, was.map { it.size }, now.map { it.size })
            // Only the pages with a stream's comments changed: each stream has one here.
            val changed = was.indices.filter { !was[it].contentEquals(now[it]) }
            assertEquals(name, if (name == "theora.ogv") 2 else 1, changed.size)
            assertTrue(name, changed.all { was[it].has("Secret") })
            assertFalse(name, after.has("Lavf"))
        }
    }

    @Test fun `an OGG with a page missing, or that ends in its comments, isn't touched`() {
        val pages = pages(sample("vorbis.ogg"))
        assertNull(clean(pages[0]))
        assertNull(clean(pages[0].copyOf(20)))
        // Without the first page the stream is unknown.
        assertNull(clean(pages.drop(1).fold(ByteArray(0)) { a, b -> a + b }))
    }

    // ---- WebM and Matroska ----------------------------------------------------------------

    @Test fun `a WebM and a Matroska keep every byte's place`() {
        for (name in listOf("clip.webm", "live.webm", "clip.mkv")) {
            val before = sample(name)
            val after = clean(before)!!
            assertEquals(name, before.size, after.size)
            // Neither what made the file, nor what made its sound (in the comments a Vorbis has beside its track).
            assertFalse(name, after.has("Lavf") || after.has("Lavc") || after.has("Xiph.Org"))
            // The clusters, with the pictures and the sound, are what they were.
            val mark = byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75)
            val from = before.at(mark)
            assertTrue(name, from > 0)
            assertEquals(name, from, after.at(mark))
            assertEquals(name, before.at(mark, from + 1), after.at(mark, from + 1))
            val length = if (name == "live.webm") before.size - from else minOf(400, before.size - from)
            assertArrayEquals(name, before.copyOfRange(from, from + length), after.copyOfRange(from, from + length))
        }
    }

    /** An element of a Matroska file, with its length in one byte or in two. */
    private fun element(id: String, vararg inside: ByteArray): ByteArray {
        val data = inside.fold(ByteArray(0)) { a, b -> a + b }
        val length = if (data.size < 127) byteArrayOf((0x80 or data.size).toByte()) else byteArrayOf((0x40 or (data.size shr 8)).toByte(), data.size.toByte())
        return id.chunked(2).map { it.toInt(16).toByte() }.toByteArray() + length + data
    }

    /** A WebM of one track, with what its codec starts with before or after the codec's name. */
    private fun webmOf(codec: String, private: ByteArray, privateFirst: Boolean = false): ByteArray {
        val parts = listOf(element("86", latin(codec)), element("63A2", private)).let { if (privateFirst) it.reversed() else it }
        val track = element("AE", element("D7", byteArrayOf(1)), element("83", byteArrayOf(if (codec[0] == 'V') 1 else 2)), parts[0], parts[1])
        return element("1A45DFA3", element("4282", latin("webm"))) + element("18538067", element("1654AE6B", track), element("1F43B675", element("E7", byteArrayOf(0))))
    }

    /** The three packets a Vorbis or a Theora begins with, as Matroska has them: the lengths of the first two in front. */
    private fun packets(vararg packets: ByteArray): ByteArray =
        packets.dropLast(1).fold(byteArrayOf((packets.size - 1).toByte())) { all, p -> all + ByteArray(p.size / 255) { -1 } + (p.size % 255).toByte() } + packets.fold(ByteArray(0)) { a, b -> a + b }

    /** The three marks of [name]'s packets are [marks], and its comments end in [last]. */
    private fun emptiesComments(codec: String, name: String, marks: List<Int>, last: ByteArray) {
        val words = byteArrayOf(10, 0, 0, 0) + latin("SecretTool") + byteArrayOf(1, 0, 0, 0, 88, 1, 0, 0) + latin("ARTIST=SecretArtist").copyOf(344) + last
        // What the sound is set up with is often longer than a short element of the file.
        val setup = ByteArray(5_000) { (it * 7).toByte() }
        fun packet(number: Int, inside: ByteArray) = byteArrayOf(marks[number].toByte()) + latin(name) + inside
        fun private(comments: ByteArray) = packets(packet(0, ByteArray(23) { 9 }), packet(1, comments), packet(2, setup))
        val whole = private(words)
        val emptied = private((ByteArray(8) + last).copyOf(words.size))
        for (privateFirst in listOf(false, true)) {
            assertArrayEquals("$codec, $privateFirst", webmOf(codec, emptied, privateFirst), clean(webmOf(codec, whole, privateFirst)))
        }
        // Comments that end past the private data, that are none, or that are too short to be empty ones.
        assertNull(clean(webmOf(codec, whole.copyOf(300))))
        assertNull(clean(webmOf(codec, packets(packet(0, ByteArray(23)), packet(2, words), packet(1, setup)))))
        assertNull(clean(webmOf(codec, packets(packet(0, ByteArray(23)), packet(1, ByteArray(7)), packet(2, setup)))))
        assertNull(clean(webmOf(codec, whole.copyOfRange(1, whole.size))))
    }

    @Test fun `the comments beside a WebM's Vorbis or Theora track are emptied, and what plays it stays`() {
        emptiesComments("A_VORBIS", "vorbis", listOf(1, 3, 5), byteArrayOf(1))
        emptiesComments("V_THEORA", "theora", listOf(0x80, 0x81, 0x82), ByteArray(0))
        // Another codec's is its own, whatever stands in it.
        val opus = webmOf("A_OPUS", latin("OpusHead") + ByteArray(11) { 3 })
        assertArrayEquals(opus, clean(opus))
    }

    @Test fun `the comments and the cover beside a Matroska's FLAC track become padding`() {
        fun block(type: Int, inside: ByteArray) = byteArrayOf(type.toByte(), 0, (inside.size shr 8).toByte(), inside.size.toByte()) + inside
        fun private(vararg blocks: ByteArray) = blocks.fold(latin("fLaC")) { a, b -> a + b }
        val facts = block(0, ByteArray(34) { 5 })
        val seeks = block(3, ByteArray(18) { 6 })
        val before = webmOf("A_FLAC", private(facts, block(4, latin("SecretArtist")), block(6, ByteArray(700) { 1 } + latin("SecretCover")), seeks, block(2 or 0x80, latin("SecretApp"))))
        assertArrayEquals(webmOf("A_FLAC", private(facts, block(1, ByteArray(12)), block(1, ByteArray(711)), seeks, block(1 or 0x80, ByteArray(9)))), clean(before))
        // The one comment that says how it plays stays: where its speakers stand.
        fun comments(vararg said: String) = byteArrayOf(4, 0, 0, 0) + latin("Tool") + byteArrayOf(said.size.toByte(), 0, 0, 0) + said.map { byteArrayOf(it.length.toByte(), 0, 0, 0) + latin(it) }.reduce { a, b -> a + b }
        val speakers = "WAVEFORMATEXTENSIBLE_CHANNEL_MASK=0x"
        val told = comments("ARTIST=SecretArtist", speakers + "B", "TITLE=x")
        val only = (ByteArray(4) + byteArrayOf(1, 0, 0, 0, 37, 0, 0, 0) + latin(speakers + "B")).copyOf(told.size)
        assertArrayEquals(webmOf("A_FLAC", private(facts, block(4, only), block(4 or 0x80, only))), clean(webmOf("A_FLAC", private(facts, block(4, told), block(4 or 0x80, told)))))
        for (other in listOf(comments(speakers + "SecretTo"), comments(speakers), comments("ARTIST=$speakers"), told.copyOf(60), ByteArray(3), ByteArray(12) { -1 }))
            assertArrayEquals(webmOf("A_FLAC", private(facts, block(1 or 0x80, ByteArray(other.size)))), clean(webmOf("A_FLAC", private(facts, block(4 or 0x80, other)))))
        val bare = webmOf("A_FLAC", private(block(0x80, ByteArray(34) { 5 })))
        assertArrayEquals(bare, clean(bare))
        // Without its facts in front, with a block past the end, or with something behind the last one.
        assertNull(clean(webmOf("A_FLAC", private(block(4, latin("SecretArtist")), facts))))
        assertNull(clean(webmOf("A_FLAC", private(facts, block(4, latin("SecretArtist")).copyOf(10)))))
        assertNull(clean(webmOf("A_FLAC", private(block(0x80, ByteArray(34)), latin("SecretArtist")))))
        assertNull(clean(webmOf("A_FLAC", latin("SecretArtist"))))
    }

    @Test fun `a WebM with only sound is a sound`() {
        // An EBML header that says webm, a segment, one sound track, and a cluster.
        val track = element("AE", element("D7", byteArrayOf(1)), element("83", byteArrayOf(2)), element("536E", latin("SecretMic")))
        val file = element("1A45DFA3", element("4282", latin("webm"))) + element("18538067",
            element("1549A966", element("7BA9", latin("SecretTitle")), element("4461", ByteArray(8) { 7 }), element("4D80", latin("SecretTool"))),
            element("1654AE6B", track), element("1F43B675", element("E7", byteArrayOf(0))))
        val out = clean(file)!!
        assertEquals("audio/webm", mimeOf(file))
        assertEquals(file.size, out.size)
        assertFalse(out.has("Secret"))
        assertFalse(out.at(ByteArray(8) { 7 }) >= 0)
        // A track without its number, or a file without tracks, is none.
        assertNull(clean(element("1A45DFA3", element("4282", latin("webm"))) + element("18538067", element("1F43B675", element("E7", byteArrayOf(0))))))
    }

    // ---- broken files ---------------------------------------------------------------------

    @Test fun `a file of nothing but tiny blocks is let go of, before it fills the memory`() {
        // 36 bytes each: a page that starts a stream, every one another's.
        val page = latin("OggS") + byteArrayOf(0, 2) + ByteArray(20) + byteArrayOf(1, 8) + latin("fishead\u0000")
        fun pages(n: Int) = ByteArray(n * page.size) { page[it % page.size] }.also { b -> for (i in 0 until n) for (k in 0..3) b[i * page.size + 14 + k] = (i ushr (8 * k)).toByte() }
        assertNotNull("a recording of many songs", clean(pages(2_000)))
        assertNull(clean(pages(20_000)))
        // A FLAC has one seek table at most.
        val facts = sample("sound.flac").let { it.copyOfRange(it.at(latin("fLaC")), it.at(latin("fLaC")) + 42) }.also { it[4] = 0 }
        val sound = byteArrayOf(-1, -8) + ByteArray(30)
        fun tables(n: Int) = (1..n).fold(ByteArray(0)) { all, i -> all + byteArrayOf(if (i == n) 0x83.toByte() else 3, 0, 0, 0) }
        assertNotNull(clean(facts + tables(1) + sound))
        assertNull(clean(facts + tables(2) + sound))
    }

    @Test fun `a broken file never crashes it, wherever it is cut or changed`() {
        val random = Random(41)
        samples.keys.forEach { name ->
            val whole = sample(name)
            for (n in (0 until minOf(whole.size, 600)) + List(150) { random.nextInt(whole.size) }) clean(whole.copyOf(n))
            repeat(600) {
                val b = whole.clone()
                repeat(1 + random.nextInt(4)) { b[random.nextInt(minOf(b.size, 3000))] = random.nextInt(256).toByte() }
                clean(b)
            }
        }
    }

    // ---- names ----------------------------------------------------------------------------

    @Test fun `each goes up under a name that says nothing but what it is`() {
        val ends = mapOf(
            "audio/mpeg" to "mp3", "audio/aac" to "aac", "audio/flac" to "flac", "audio/wav" to "wav", "audio/aiff" to "aiff", "audio/ogg" to "ogg",
            "video/ogg" to "ogv", "audio/webm" to "webm", "video/webm" to "webm", "audio/x-matroska" to "mka", "video/x-matroska" to "mkv", "audio/mp4" to "m4a",
        )
        (samples.values + ends.keys).forEach { assertTrue(it, MediaNames.isMedia(it)) }
        // Whatever the phone's own list calls it ("oga", say).
        ends.forEach { (mime, end) -> assertEquals(end, MediaNames.extension(mime, "Interview Monday", "oga")) }
        // A picture Matty made itself, whatever it was before and whether the phone's list knows it.
        for ((mime, end) in mapOf("image/webp" to "webp", "image/avif" to "avif")) for (phones in listOf(null, end)) {
            assertEquals(end, MediaNames.extension(mime, "IMG_1.heic", phones))
        }
        // As before for the rest: the phone's list, then the name's own ending.
        assertEquals("jpg", MediaNames.extension("image/jpeg", "IMG_1.jpeg", "jpeg"))
        assertEquals("heic", MediaNames.extension("image/heic", "a.heic", null))
        assertEquals("mp4", MediaNames.extension("video/x-odd", "clip", null))
        assertEquals("m4a", MediaNames.extension("audio/x-odd", "memo", null))
        assertFalse(MediaNames.isMedia("application/pdf"))
    }

    @Test fun `a sound that keeps its tags is told of, and a video that would keep them doesn't go`() {
        fun head(b: ByteArray) = ceo.villa.matty.data.media.OutgoingMedia.uncleaned(b.copyOf(64))
        assertEquals(ceo.villa.matty.data.media.OutgoingMedia.Outcome.AsIs, head(latin("%PDF-1.7")))
        assertEquals(ceo.villa.matty.data.media.OutgoingMedia.Outcome.Uncleaned, head(latin("ID3")))
        assertEquals(ceo.villa.matty.data.media.OutgoingMedia.Outcome.Uncleaned, head(latin("fLaC")))
        assertEquals(ceo.villa.matty.data.media.OutgoingMedia.Outcome.Refused, head(byteArrayOf(0x1A, 0x45, -0x21, -0x5D)))
        // A long recording's own kind of WAV is known as a sound, though it isn't followed.
        for (kind in listOf("RF64", "BW64")) {
            val long = latin("$kind\u00FF\u00FF\u00FF\u00FFWAVEds64\u001C\u0000\u0000\u0000") + ByteArray(28) + latin("fmt \u0010\u0000\u0000\u0000") + ByteArray(16) +
                latin("data\u00FF\u00FF\u00FF\u00FF") + ByteArray(100) + latin("LIST\u000A\u0000\u0000\u0000SecretName")
            assertEquals(LooseKind.Wav, LooseKind.of(long))
            assertNull(clean(long))
            assertEquals(ceo.villa.matty.data.media.OutgoingMedia.Outcome.Uncleaned, head(long))
        }
    }
}
