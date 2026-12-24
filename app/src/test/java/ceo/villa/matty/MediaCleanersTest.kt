package ceo.villa.matty

import ceo.villa.matty.data.media.ArraySource
import ceo.villa.matty.data.media.Cleaned
import ceo.villa.matty.data.media.FileSource
import ceo.villa.matty.data.media.MediaKind
import ceo.villa.matty.data.media.Orientation
import ceo.villa.matty.data.media.Piece
import ceo.villa.matty.data.media.Route
import ceo.villa.matty.data.media.cleanLossless
import ceo.villa.matty.data.media.cleanMovie
import ceo.villa.matty.data.media.movieMime
import ceo.villa.matty.data.media.CLEANING_SPARE_BYTES
import ceo.villa.matty.data.media.noRoomToClean
import ceo.villa.matty.data.media.notAttached
import ceo.villa.matty.data.media.roomToClean
import ceo.villa.matty.data.media.withContextOrDiscard
import ceo.villa.matty.plugins.villanet.cleanBannerGif
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import javax.imageio.ImageIO

/**
 * Pictures and videos leave the phone without their hidden details. Each sample under
 * test/resources/media was made with exiftool, ffmpeg and ImageMagick and carries a position, a
 * camera, times, XMP, comments and the rest, with "Secret…" written into every field that holds
 * text: none of it may survive, and the picture must stay as it was.
 */
class MediaCleanersTest {
    private fun sample(name: String) = javaClass.getResourceAsStream("/media/$name")!!.use { it.readBytes() }

    private fun clean(kind: MediaKind, bytes: ByteArray): ByteArray? {
        val src = ArraySource(bytes)
        return cleanLossless(kind, src)?.toByteArray(src)
    }

    private fun movie(bytes: ByteArray): ByteArray? {
        val src = ArraySource(bytes)
        return cleanMovie(src)?.toByteArray(src)
    }

    private fun ByteArray.has(text: String) = indexOf(text.toByteArray(Charsets.ISO_8859_1)) >= 0
    private fun ByteArray.indexOf(needle: ByteArray, from: Int = 0): Int {
        outer@ for (i in from..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun assertNoneOf(out: ByteArray, vararg planted: String) = planted.forEach { assertFalse("\"$it\" survived", out.has(it)) }

    private fun pixels(bytes: ByteArray): IntArray {
        val img = ImageIO.read(ByteArrayInputStream(bytes))!!
        return img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
    }

    // ---- JPEG -----------------------------------------------------------------------------

    /** The segments of a JPEG up to its first scan, as (marker, payload). */
    private fun jpegSegments(b: ByteArray): List<Pair<Int, ByteArray>> {
        val out = ArrayList<Pair<Int, ByteArray>>()
        var i = 2
        while (i + 4 <= b.size) {
            val m = b[i + 1].toInt() and 0xFF
            val len = ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            out += m to b.copyOfRange(i + 4, i + 2 + len)
            if (m == 0xDA) break
            i += 2 + len
        }
        return out
    }

    /** Where the picture's first scan starts (past any thumbnail, which sits inside EXIF). */
    private fun scanAt(b: ByteArray): Int {
        var i = 2
        while (b[i + 1].toInt() and 0xFF != 0xDA) i += 2 + (((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF))
        return i
    }

    @Test fun `a JPEG loses its position, camera, times, XMP, IPTC, comment, thumbnail and trailer`() {
        val original = sample("photo.jpg")
        // The sample really does carry all of it.
        listOf("SecretMaker", "SecretModel", "SecretArtist", "SecretXmp", "SecretIptc", "SecretComment", "SecretTrailer", "Photoshop 3.0", "http://ns.adobe.com/xap/1.0/").forEach { assertTrue(it, original.has(it)) }
        val out = clean(MediaKind.Jpeg, original)!!
        assertNoneOf(out, "SecretMaker", "SecretModel", "SecretArtist", "SecretXmp", "SecretIptc", "SecretComment", "SecretTrailer", "Photoshop 3.0", "http://ns.adobe.com/xap/1.0/", "2026:11:10")
        // No embedded thumbnail: the only start of a JPEG is the picture's own.
        assertEquals(0, out.indexOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertEquals(-1, out.indexOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), 1))
        // Ends at the picture's end.
        assertEquals(0xD9, out.last().toInt() and 0xFF)
        // The compressed picture is byte for byte what it was, and it decodes to the same pixels.
        val scanIn = original.copyOfRange(scanAt(original), original.indexOf("SecretTrailer".toByteArray()))
        val scanOut = out.copyOfRange(scanAt(out), out.size)
        assertArrayEquals(scanIn, scanOut)
        assertArrayEquals(pixels(original), pixels(out))
    }

    @Test fun `a JPEG that isn't upright keeps an EXIF holding only its Orientation`() {
        val out = clean(MediaKind.Jpeg, sample("photo.jpg"))!!
        val app1 = jpegSegments(out).filter { it.first == 0xE1 }
        assertEquals(1, app1.size)
        val exif = app1[0].second
        assertTrue(exif.copyOfRange(0, 6).contentEquals("Exif\u0000\u0000".toByteArray()))
        val tiff = exif.copyOfRange(6, exif.size)
        assertEquals(6, Orientation.read(tiff))
        assertArrayEquals(Orientation.tiff(6), tiff)
        // JFIF stays, without a thumbnail.
        val jfif = jpegSegments(out).single { it.first == 0xE0 }.second
        assertEquals(14, jfif.size)
        assertEquals(0, jfif[12].toInt())
        assertEquals(0, jfif[13].toInt())
    }

    /** [base] with [segments] put straight after its start, and [tail] after its end. */
    private fun jpegWith(base: ByteArray, segments: List<Pair<Int, ByteArray>>, tail: ByteArray = ByteArray(0)): ByteArray {
        val extra = segments.flatMap { (m, p) -> listOf(0xFF.toByte(), m.toByte(), ((p.size + 2) shr 8).toByte(), (p.size + 2).toByte()) + p.toList() }
        return base.copyOfRange(0, 2) + extra.toByteArray() + base.copyOfRange(2, base.size) + tail
    }

    private val upright: ByteArray by lazy {
        // The sample without its trailer and with its EXIF turned upright, as a base to build on.
        val s = sample("photo.jpg")
        val src = ArraySource(s)
        val clean = cleanLossless(MediaKind.Jpeg, src)!!.toByteArray(src)
        val segs = jpegSegments(clean)
        // Drop the Orientation-only EXIF.
        val at = clean.indexOf(byteArrayOf(0xFF.toByte(), 0xE1.toByte()))
        val len = ((clean[at + 2].toInt() and 0xFF) shl 8) or (clean[at + 3].toInt() and 0xFF)
        assertTrue(segs.isNotEmpty())
        clean.copyOfRange(0, at) + clean.copyOfRange(at + 2 + len, clean.size)
    }

    @Test fun `a JPEG keeps its colour profile and Adobe note and loses MPF, extended XMP, JUMBF and a gain map`() {
        val icc = "ICC_PROFILE\u0000\u0001\u0001fakeprofile".toByteArray(Charsets.ISO_8859_1)
        val adobe = "Adobe".toByteArray() + byteArrayOf(0, 100, 0, 0, 0, 0, 1)
        val mpf = "MPF\u0000MMSecretMpf".toByteArray(Charsets.ISO_8859_1)
        val extXmp = "http://ns.adobe.com/xmp/extension/\u0000SecretExtended".toByteArray(Charsets.ISO_8859_1)
        val jumbf = "JPSecretJumbf".toByteArray()
        val gainMap = upright // a second JPEG after the end, as Ultra HDR stores its gain map
        val input = jpegWith(upright, listOf(0xE2 to icc, 0xEE to adobe, 0xE2 to mpf, 0xE1 to extXmp, 0xEB to jumbf, 0xFE to "SecretCom".toByteArray()), gainMap + "SecretAfter".toByteArray())
        val out = clean(MediaKind.Jpeg, input)!!
        assertNoneOf(out, "SecretMpf", "SecretExtended", "SecretJumbf", "SecretCom", "SecretAfter", "MPF", "Exif")
        val segs = jpegSegments(out)
        assertTrue(segs.any { it.first == 0xE2 && it.second.contentEquals(icc) })
        assertTrue(segs.any { it.first == 0xEE && it.second.contentEquals(adobe) })
        assertEquals(-1, out.indexOf(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), 1))
        // Upright as it is: no EXIF at all.
        assertTrue(segs.none { it.first == 0xE1 })
        assertArrayEquals(pixels(upright), pixels(out))
    }

    @Test fun `a JPEG that can't be followed is left to be drawn again`() {
        val good = sample("photo.jpg")
        // Cut inside the compressed picture: no end.
        assertNull(clean(MediaKind.Jpeg, good.copyOfRange(0, good.size - 400)))
        // A segment whose length runs past the end.
        assertNull(clean(MediaKind.Jpeg, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0xFF.toByte(), 0xFF.toByte(), 1, 2, 3)))
        // A length under its own two bytes.
        assertNull(clean(MediaKind.Jpeg, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 0, 1)))
        // An end with no picture before it.
        assertNull(clean(MediaKind.Jpeg, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())))
    }

    // ---- PNG ------------------------------------------------------------------------------

    private class Chunk(val type: String, val data: ByteArray, val crcOk: Boolean)

    private fun pngChunks(b: ByteArray): List<Chunk> {
        val out = ArrayList<Chunk>()
        var i = 8
        while (i + 12 <= b.size) {
            val n = ByteBuffer.wrap(b, i, 4).int
            val type = String(b, i + 4, 4, Charsets.ISO_8859_1)
            val data = b.copyOfRange(i + 8, i + 8 + n)
            val crc = CRC32().apply { update(b, i + 4, 4 + n) }.value.toInt()
            out += Chunk(type, data, crc == ByteBuffer.wrap(b, i + 8 + n, 4).int)
            i += 12 + n
        }
        return out
    }

    @Test fun `a PNG loses its text, XMP, eXIf and time, and keeps its colour and transparency`() {
        val original = sample("photo.png")
        val before = pngChunks(original).map { it.type }
        listOf("tEXt", "zTXt", "iTXt", "eXIf", "tIME").forEach { assertTrue(it, it in before) }
        val out = clean(MediaKind.Png, original)!!
        assertNoneOf(out, "SecretPngComment", "SecretPngArtist", "SecretXmp", "SecretMaker", "tEXt", "zTXt", "iTXt", "tIME")
        val chunks = pngChunks(out)
        assertTrue(chunks.all { it.crcOk })
        assertEquals(listOf("IHDR", "eXIf", "cHRM", "bKGD", "IDAT", "IEND"), chunks.map { it.type })
        // The one eXIf holds nothing but the Orientation (8 in the sample).
        assertArrayEquals(Orientation.tiff(8), chunks.single { it.type == "eXIf" }.data)
        assertArrayEquals(pngChunks(original).single { it.type == "IDAT" }.data, chunks.single { it.type == "IDAT" }.data)
        assertArrayEquals(pixels(original), pixels(out))
        // Still see-through where it was.
        assertTrue(pixels(out).any { it ushr 24 != 0xFF })
    }

    @Test fun `an animated PNG stays animated`() {
        val original = sample("anim.png")
        val out = clean(MediaKind.Png, original)!!
        assertNoneOf(out, "SecretApng", "SecretXmp")
        assertEquals(listOf("IHDR", "pHYs", "acTL", "fcTL", "IDAT", "fcTL", "fdAT", "IEND"), pngChunks(out).map { it.type })
        val frames = { b: ByteArray -> pngChunks(b).filter { it.type in setOf("acTL", "fcTL", "fdAT", "IDAT") }.map { it.data.toList() } }
        assertEquals(frames(original), frames(out))
    }

    @Test fun `a PNG with a critical chunk it doesn't know, or a length past the end, is left to be drawn again`() {
        val original = sample("photo.png")
        val iend = original.size - 12
        val bogus = byteArrayOf(0, 0, 0, 0) + "ZZZZ".toByteArray() + byteArrayOf(0, 0, 0, 0)
        assertNull(clean(MediaKind.Png, original.copyOfRange(0, iend) + bogus + original.copyOfRange(iend, original.size)))
        val huge = original.copyOf().also { ByteBuffer.wrap(it, 33, 4).putInt(0x7FFFFFFF) }
        assertNull(clean(MediaKind.Png, huge))
        val overflow = original.copyOf().also { ByteBuffer.wrap(it, 33, 4).putInt(-1) }
        assertNull(clean(MediaKind.Png, overflow))
        assertNull(clean(MediaKind.Png, original.copyOfRange(0, iend)))
    }

    // ---- WebP -----------------------------------------------------------------------------

    private fun webpChunks(b: ByteArray): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var i = 12
        while (i + 8 <= b.size) {
            val n = ByteBuffer.wrap(b, i + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            out += String(b, i, 4, Charsets.ISO_8859_1) to b.copyOfRange(i + 8, i + 8 + n)
            i += 8 + n + (n and 1)
        }
        return out
    }

    @Test fun `a WebP loses its EXIF and XMP, keeping only its Orientation`() {
        val original = sample("photo.webp")
        val out = clean(MediaKind.Webp, original)!!
        assertNoneOf(out, "SecretMaker", "SecretXmp", "XMP ", "adobe")
        assertEquals(out.size - 8, ByteBuffer.wrap(out, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        val chunks = webpChunks(out)
        assertEquals(listOf("VP8X", "VP8L", "EXIF"), chunks.map { it.first })
        assertArrayEquals(Orientation.tiff(3), chunks.last().second)
        // Alpha and EXIF are flagged, XMP no longer is.
        assertEquals(0x10 or 0x08, chunks[0].second[0].toInt() and 0x3E)
        assertArrayEquals(webpChunks(original).single { it.first == "VP8L" }.second, chunks[1].second)
    }

    @Test fun `an animated WebP stays animated and loses its metadata`() {
        val original = sample("anim.webp")
        val out = clean(MediaKind.Webp, original)!!
        assertNoneOf(out, "SecretMaker", "SecretXmp", "EXIF", "XMP ")
        val chunks = webpChunks(out)
        assertEquals(listOf("VP8X", "ANIM", "ANMF", "ANMF"), chunks.map { it.first })
        assertEquals(0x02, chunks[0].second[0].toInt() and 0x0E)
        assertEquals(webpChunks(original).filter { it.first.startsWith("AN") }.map { it.second.toList() }, chunks.drop(1).map { it.second.toList() })
        assertEquals(out.size - 8, ByteBuffer.wrap(out, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun `a WebP whose sizes don't hold is left to be drawn again`() {
        val original = sample("photo.webp")
        assertNull(clean(MediaKind.Webp, original.copyOf().also { ByteBuffer.wrap(it, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(-2) }))
        assertNull(clean(MediaKind.Webp, original.copyOf().also { ByteBuffer.wrap(it, 16, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x7FFFFFF0) }))
        assertNull(clean(MediaKind.Webp, original.copyOfRange(0, 40)))
    }

    // ---- GIF ------------------------------------------------------------------------------

    @Test fun `a GIF loses its comment and XMP and keeps its frames and loop`() {
        val original = sample("anim.gif")
        assertTrue(original.has("SecretGifComment") && original.has("XMP DataXMP"))
        val out = clean(MediaKind.Gif, original)!!
        assertNoneOf(out, "SecretGifComment", "SecretXmp", "XMP DataXMP")
        assertTrue(out.has("NETSCAPE2.0"))
        assertEquals(0x3B, out.last().toInt())
        val frames = { b: ByteArray ->
            val r = ImageIO.getImageReadersByFormatName("gif").next()
            r.input = ImageIO.createImageInputStream(ByteArrayInputStream(b))
            (0 until r.getNumImages(true)).map { i -> r.read(i).let { it.getRGB(0, 0, it.width, it.height, null, 0, it.width).toList() } }
        }
        assertEquals(2, frames(out).size)
        assertEquals(frames(original), frames(out))
    }

    @Test fun `a banner's GIF goes through the same cleaner`() {
        val out = cleanBannerGif(sample("anim.gif"))!!
        assertNoneOf(out, "SecretGifComment", "SecretXmp")
        assertNull(cleanBannerGif("GIF89a".toByteArray()))
    }

    // ---- video ----------------------------------------------------------------------------

    /** Every box down the movie's tree, as (path, start, size, header). */
    private fun boxes(b: ByteArray, start: Int = 0, end: Int = b.size, path: String = ""): List<Triple<String, Int, Int>> {
        val out = ArrayList<Triple<String, Int, Int>>()
        var i = start
        while (i + 8 <= end) {
            val n = ByteBuffer.wrap(b, i, 4).int.let { if (it == 0) end - i else it }
            val t = String(b, i + 4, 4, Charsets.ISO_8859_1)
            out += Triple("$path/$t", i, n)
            if (t in setOf("moov", "trak", "mdia", "udta", "minf", "stbl", "moof", "traf")) out += boxes(b, i + 8, i + n, "$path/$t")
            i += n
        }
        return out
    }

    private fun checkMovie(name: String) {
        val original = sample(name)
        assertTrue(original.has("Secret"))
        val out = movie(original)!!
        // Nothing moves: same size, and the media data is byte for byte where it was.
        assertEquals(original.size, out.size)
        assertNoneOf(out, "Secret", "+48.8577", "48.8577", "com.apple.quicktime", "xmpmeta", "loci", "udta", "keys", "ilst")
        val inBoxes = boxes(original)
        val outBoxes = boxes(out)
        assertTrue(outBoxes.none { it.first.endsWith("/udta") || it.first.endsWith("/meta") || it.first.endsWith("/uuid") })
        val mdat = inBoxes.single { it.first == "/mdat" }
        assertArrayEquals(original.copyOfRange(mdat.second, mdat.second + mdat.third), out.copyOfRange(mdat.second, mdat.second + mdat.third))
        // Everything a player reads is untouched.
        for (keep in listOf("/ftyp", "/moov/trak/edts")) {
            inBoxes.filter { it.first.startsWith(keep) }.forEach { (_, at, n) -> assertArrayEquals(keep, original.copyOfRange(at, at + n), out.copyOfRange(at, at + n)) }
        }
        // Of a track's kind and its tables only names go: who made it, the track's own, and its encoder's.
        val named = inBoxes.filter { it.first.endsWith("/hdlr") }.map { (_, at, n) -> at + 20 until at + n } +
            inBoxes.filter { it.first.endsWith("/stsd") }.map { (_, at, _) -> at + 16 + 20 until at + 16 + 24 } +
            inBoxes.filter { it.first.endsWith("/stsd") && String(original, it.second + 20, 4, Charsets.ISO_8859_1) == "avc1" }.map { (_, at, _) -> at + 16 + 50 until at + 16 + 82 }
        for ((path, at, n) in inBoxes.filter { it.first == "/moov/trak/mdia/hdlr" || it.first == "/moov/trak/mdia/minf" }) {
            for (i in at until at + n) assertEquals("$path at $i", if (named.any { i in it }) 0 else original[i], out[i])
        }
        // Times are zero; everything else in those headers (duration, the rotation matrix) is as it was.
        for (head in outBoxes.filter { it.first.endsWith("/mvhd") || it.first.endsWith("/tkhd") || it.first.endsWith("/mdhd") }) {
            val at = head.second
            assertTrue(out.copyOfRange(at + 12, at + 20).all { it == 0.toByte() })
            assertFalse(original.copyOfRange(at + 12, at + 20).all { it == 0.toByte() })
            assertArrayEquals(original.copyOfRange(at + 20, at + head.third), out.copyOfRange(at + 20, at + head.third))
        }
        // The blanked boxes are free boxes of zeros.
        for (gone in inBoxes.filter { it.first.count { c -> c == '/' } <= 2 && (it.first.endsWith("/udta") || it.first.endsWith("/meta") || it.first.endsWith("/uuid")) }) {
            assertEquals("free", String(out, gone.second + 4, 4, Charsets.ISO_8859_1))
            assertTrue(out.copyOfRange(gone.second + 8, gone.second + gone.third).all { it == 0.toByte() })
        }
    }

    @Test fun `an MP4 loses its position, keys, XMP and times, in place`() = checkMovie("movie.mp4")

    @Test fun `a MOV loses its position, keys, XMP and times, in place`() = checkMovie("movie.mov")

    // A small movie made here: its boxes, its tracks, and where the samples of each are.
    private fun ints(vararg n: Int): ByteArray = ByteBuffer.allocate(4 * n.size).also { b -> n.forEach(b::putInt) }.array()
    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = parts.fold(ByteArray(0)) { all, p -> all + p }
        return ints(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body
    }

    /** A track of [kind] whose samples have [sizes], [perChunk] of them in each chunk at [chunks]. */
    private fun track(id: Int, kind: String, sizes: List<Int>, perChunk: Int, chunks: List<Int>, wide: Boolean = false, small: Int = 32, vararg more: ByteArray) = box("trak",
        box("tkhd", ints(0, 7, 7, id), ByteArray(68)),
        box("tref", box("cdsc", ints(2)), box("fall", ints(9, 2))),
        box("mdia", box("mdhd", ints(0, 7, 7, 1000, 1000, 0)), box("hdlr", ints(0, 0), kind.toByteArray(), ByteArray(12), "SecretMaker ${kind}\u0000".toByteArray()),
            box("minf", box("stbl",
                if (small == 32) box("stsz", ints(0, if (sizes.distinct().size == 1) sizes[0] else 0, sizes.size), if (sizes.distinct().size == 1) ByteArray(0) else ints(*sizes.toIntArray()))
                else box("stz2", ints(0, small, sizes.size), if (small == 8) ByteArray(sizes.size) { sizes[it].toByte() } else ByteArray((sizes.size + 1) / 2) { i -> ((sizes[2 * i] shl 4) or (sizes.getOrNull(2 * i + 1) ?: 0)).toByte() }),
                box("stsc", ints(0, 1, 1, perChunk, 1)),
                if (wide) box("co64", ints(0, chunks.size), chunks.fold(ByteArray(0)) { all, at -> all + ints(0, at) }) else box("stco", ints(0, chunks.size), ints(*chunks.toIntArray())),
            ))),
        *more,
    )

    private val head = box("ftyp", "isom".toByteArray(), ints(0))
    private fun media(n: Int) = ByteArray(n) { (it % 251 + 1).toByte() }

    /** What is left of the [n] bytes of media data at [at], where the bytes in [gone] became zeros. */
    private fun assertMedia(out: ByteArray, at: Int, n: Int, gone: (Int) -> Boolean) {
        val was = media(n)
        for (i in 0 until n) assertEquals("byte $i", if (gone(i)) 0 else was[i], out[at + i])
    }

    @Test fun `a track that is neither picture nor sound goes with its samples, and the others stay`() {
        val at = head.size + 8
        for (kind in listOf("text", "sbtl", "subt", "meta", "camm", "tmcd")) for (wide in listOf(false, true)) for (small in listOf(32, 8, 4)) {
            // 1000 bytes: the picture's samples are the first 100 of every 200, and the track that goes has chunks of 3 samples in between.
            val film = track(1, "vide", List(5) { 100 }, 1, List(5) { at + it * 200 })
            val told = track(2, kind, List(8) { 5 + it }, 3, List(3) { at + 100 + it * 200 }, wide, small)
            val movie = head + box("mdat", media(1000)) + box("moov", box("mvhd", ints(0, 7, 7, 1000), ByteArray(84)), film, told)
            val out = movie(movie)!!
            assertEquals(movie.size, out.size)
            assertNoneOf(out, "Secret", kind)
            assertEquals(listOf("/moov/mvhd", "/moov/trak", "/moov/free"), boxes(out).map { it.first }.filter { it.count { c -> c == '/' } == 2 })
            // What the picture says of the track that went goes, and what it says of another stays.
            assertTrue(boxes(out).any { it.first.endsWith("/tref") } && !out.has("cdsc"))
            assertEquals(movie.indexOf(box("fall", ints(9, 2))), out.indexOf(box("fall", ints(9, 0))))
            // Its samples, and what else is between the picture's.
            assertMedia(out, at, 1000) { it % 200 >= 100 }
        }
        // With no such track, what a track says of another stays.
        val plain = head + box("mdat", media(300)) + box("moov", track(1, "vide", List(2) { 100 }, 1, listOf(at, at + 200)), track(2, "soun", List(2) { 50 }, 2, listOf(at + 100)))
        val out = movie(plain)!!
        assertEquals(plain.indexOf(box("cdsc", ints(2))), out.indexOf(box("cdsc", ints(2))))
        assertTrue(out.indexOf(box("fall", ints(9, 2))) > 0)
        assertMedia(out, at, 300) { false }
    }

    @Test fun `a track that says how bright an HDR picture is shown stays`() {
        val at = head.size + 8
        /** A picture's 100 bytes, then the 20 of a track described as [about]. */
        fun beside(vararg about: ByteArray) = movie(head + box("mdat", media(200)) + box("moov", track(1, "vide", listOf(100), 1, listOf(at)), box("trak", box("tkhd", ints(0, 7, 7, 2), ByteArray(68)),
            box("tref", box("cdsc", ints(1))), box("mdia", box("hdlr", ints(0, 0), "meta".toByteArray(), ByteArray(12)), box("minf", box("nmhd", ints(0)), box("stbl",
                box("stsd", ints(0, about.size), *about), box("stsz", ints(0, 20, 1)), box("stsc", ints(0, 1, 1, 1, 1)), box("stco", ints(0, 1, at + 100))))))))!!
        fun t35(vararg begins: Int) = box("it35", ByteArray(6), byteArrayOf(0, 1), byteArrayOf(begins.size.toByte()), ByteArray(begins.size) { begins[it].toByte() })
        for (bright in listOf(t35(0xB5, 0, 0x90, 0, 1), t35(0xB5, 0, 0x3C, 0, 1, 4))) {
            val out = beside(bright)
            assertTrue(out.has("it35") && out.has("cdsc") && out.indexOf(bright) > 0)
            assertMedia(out, at, 200) { it >= 120 }
        }
        // Any other messages of that kind, and a track that has something else as well, are hidden readings.
        for (other in listOf(arrayOf(t35(0xB5, 0, 0x90, 0)), arrayOf(t35(0x26, 0, 4, 0, 5)), arrayOf(t35()), arrayOf(box("it35", ByteArray(6))), arrayOf(t35(0xB5, 0, 0x90, 0, 1), box("mett", ByteArray(20))), emptyArray())) {
            val out = beside(*other)
            assertFalse(out.has("it35") || out.has("cdsc"))
            assertMedia(out, at, 200) { it >= 100 }
        }
    }

    @Test fun `such a track is told in a fragment too, wherever it says its samples are`() {
        fun moov() = box("moov", track(1, "vide", emptyList(), 1, emptyList()), track(2, "text", emptyList(), 1, emptyList()),
            box("mvex", box("trex", ints(0, 1, 1, 0, 0, 0)), box("trex", ints(0, 2, 1, 0, 4, 0))))
        val before = head + moov()
        /** One fragment: a picture of 40 bytes, then the text's samples; [text] is its traf, told where the fragment starts and where the text's bytes are. */
        fun fragment(text: (Int, Int) -> ByteArray): ByteArray {
            fun moof(data: Int) = box("moof", box("mfhd", ints(0, 1)), box("traf", box("tfhd", ints(0x020000, 1)), box("trun", ints(0x201, 1, data, 40))), text(before.size, data + 40))
            val n = moof(0).size
            return before + moof(n + 8) + box("mdat", media(100))
        }
        for ((name, text) in listOf<Pair<String, (Int, Int) -> ByteArray>>(
            "counted from the fragment, sizes one by one" to { _, data -> box("traf", box("tfhd", ints(0x020000, 2)), box("trun", ints(0x301, 2, data, 1, 12, 1, 8))) },
            "counted from the file's start, one size for all" to { moof, data -> box("traf", box("tfhd", ints(0x11, 2, 0, moof, 10)), box("trun", ints(0x1, 2, data))) },
            "the size the movie gives, in two runs" to { _, data -> box("traf", box("tfhd", ints(0x020000, 2)), box("trun", ints(0x1, 2, data)), box("trun", ints(0x0, 3))) },
        )) {
            val original = fragment(text)
            val out = movie(original)!!
            assertEquals(name, original.size, out.size)
            assertEquals(name, listOf("/moof/mfhd", "/moof/traf", "/moof/free"), boxes(out).map { it.first }.filter { it.startsWith("/moof/") && it.count { c -> c == '/' } == 2 })
            assertMedia(out, original.size - 100, 100) { it >= 40 }
        }
        // Counted from where the part before it ends: a text's, which goes, or a picture's behind another of the picture.
        val follows = fragment { _, _ -> box("traf", box("tfhd", ints(0, 1)), box("trun", ints(0x200, 2, 10, 11))) + box("traf", box("tfhd", ints(0, 2)), box("trun", ints(0, 2))) }
        assertMedia(movie(follows)!!, follows.size - 100, 100) { it >= 40 + 21 }
        // Behind the text's a player would no longer find where to count from.
        assertNull(movie(fragment { _, _ -> box("traf", box("tfhd", ints(0, 2)), box("trun", ints(0, 2))) + box("traf", box("tfhd", ints(0, 1)), box("trun", ints(0x200, 2, 10, 11))) }))
        assertNotNull("one that says where it is", movie(fragment { _, data -> box("traf", box("tfhd", ints(0, 2)), box("trun", ints(0, 2))) + box("traf", box("tfhd", ints(0x020000, 1)), box("trun", ints(0x201, 2, data + 8, 10, 11))) }))
        // Said nowhere where it counts from: from the end of the part before it, or from the fragment as some programs mean it.
        val sounds = before.copyOf().also { b -> "soun".toByteArray().copyInto(b, before.indexOf("text".toByteArray())) }
        fun two(offset: (Int) -> Int): ByteArray {
            fun moof(data: Int) = box("moof", box("mfhd", ints(0, 1)), box("traf", box("tfhd", ints(0, 1)), box("trun", ints(0x201, 1, data, 40))), box("traf", box("tfhd", ints(0, 2)), box("trun", ints(0x201, 1, offset(data), 20))))
            return moof(moof(0).size + 8) + box("mdat", media(250))
        }
        val meant = two { it + 100 }
        assertMedia(movie(sounds + meant)!!, sounds.size + meant.size - 250, 250) { it >= 40 && it !in 100 until 120 }
        assertMedia(movie(sounds + two { 10 })!!, sounds.size + meant.size - 250, 250) { it >= 40 && it !in 50 until 70 }
        // Where it can be both, both stay, but not beside a track that goes.
        val both = two { it + 20 }
        assertMedia(movie(sounds + both)!!, sounds.size + both.size - 250, 250) { val n = both.size - 250; it >= 40 && it !in 20 until 40 && it !in 60 + n until 80 + n }
        // A part of a track the movie doesn't have is nobody's picture.
        val nobodys = fragment { _, data -> box("traf", box("tfhd", ints(0x020000, 7)), box("trun", ints(0x201, 1, data, 40))) }
        val out = movie(nobodys)!!
        assertEquals("free", String(out, boxes(nobodys).filter { it.first == "/moof/traf" }[1].second + 4, 4, Charsets.ISO_8859_1))
        assertMedia(out, nobodys.size - 100, 100) { it >= 40 }
    }

    @Test fun `of the media data only the picture and the sound stay, whatever else is in it and wherever it is said to be`() {
        val at = head.size + 8
        val film = track(1, "vide", List(2) { 100 }, 1, listOf(at, at + 200))
        fun with(told: ByteArray, first: ByteArray = film) = movie(head + box("mdat", media(300)) + box("moov", first, told))
        val lying = box("trak", box("tkhd", ints(0, 7, 7, 2), ByteArray(68)), box("mdia", box("hdlr", ints(0, 0), "text".toByteArray(), ByteArray(12)), box("minf", box("stbl",
            box("stsz", ints(0, 0, Int.MAX_VALUE)), box("stsc", ints(0, 1, 1, 1, 1)), box("stco", ints(0, 1, at))))))
        for ((name, told) in mapOf(
            "no other track, as with the positions some dashcams write between the frames" to box("free"),
            "where it is" to track(2, "text", List(2) { 50 }, 2, listOf(at + 100)),
            "past the end" to track(2, "text", List(2) { 50 }, 2, listOf(1 shl 30)),
            "among the movie's own boxes" to track(2, "text", List(2) { 50 }, 2, listOf(4)),
            "more than any file holds" to track(2, "text", List(2) { -1 }, 2, listOf(at + 100)),
            "in fewer places than it has parts" to track(2, "text", List(9) { 50 }, 1, listOf(at + 100)),
            "tables that claim more than they hold" to lying,
            "a track that doesn't say what it is" to box("trak", box("tkhd", ints(0, 7, 7, 2), ByteArray(68)), box("mdia", box("mdhd", ints(0, 7, 7, 1000, 1000, 0)))),
        )) {
            val out = with(told)
            assertNotNull(name, out)
            assertMedia(out!!, at, 300) { it in 100 until 200 }
            assertNoneOf(out, "Secret text", "text")
        }
        assertNull("nothing left to watch or hear", movie(head + box("mdat", media(300)) + box("moov", track(2, "text", List(2) { 50 }, 2, listOf(at + 100)))))
        assertNull("two tracks of one name", with(track(1, "text", List(2) { 50 }, 2, listOf(at + 100))))
        assertNull("a picture that isn't in the media data but in what goes", movie(head + box("free", media(100)) + box("mdat", media(300)) + box("moov", track(1, "vide", listOf(100), 1, listOf(at)))))
        // A second file behind the first: its places count from its own start. The same one again is only its movie once more, which no player reads.
        val one = head + box("mdat", media(300)) + box("moov", film)
        assertNotNull(movie(one))
        assertNull(movie(one + head + box("mdat", media(300)) + box("moov", track(1, "vide", List(2) { 100 }, 1, listOf(at + 100, at + 200)))))
        val twice = movie(one + box("moov", film))!!
        assertArrayEquals(movie(one), twice.copyOf(one.size))
        assertEquals("/free", boxes(twice).last().first)
        assertTrue(twice.drop(one.size + 8).all { it == 0.toByte() })
        // A video cut short still plays as far as it goes.
        assertMedia(movie(head + box("mdat", media(300)) + box("moov", track(1, "vide", List(2) { 100 }, 1, listOf(at + 100, 1 shl 30))))!!, at, 300) { it !in 100 until 200 }
    }

    @Test fun `sound that isn't compressed stays whole, also where its table counts it by the byte`() {
        val at = head.size + 8
        /** [n] samples of sound at the start of the media data, each called [same] bytes long, described by [about]; the table says that there are [said]. */
        fun sound(same: Int, about: ByteArray, n: Int = 25, said: Int = n) = movie(head + box("mdat", media(1000)) + box("moov", box("trak", box("tkhd", ints(0, 7, 7, 1), ByteArray(68)), box("mdia", box("hdlr", ints(0, 0), "soun".toByteArray(), ByteArray(12)),
            box("minf", box("stbl", box("stsd", ints(0, 1), about), box("stsz", ints(0, same, said)), box("stsc", ints(0, 1, 1, n, 1)), box("stco", ints(0, 1, at))))))))!!
        /** [channels] of 16 bits, as QuickTime describes a sound: the [version] of the description, and what that adds. */
        fun about(format: String, version: Int, more: ByteArray = ByteArray(0), channels: Int = 2) = box(format, ByteArray(6), byteArrayOf(0, 1), byteArrayOf(0, version.toByte(), 0, 0), "niko".toByteArray(), byteArrayOf(0, channels.toByte(), 0, 16), ByteArray(4), ints(48_000 shl 16), more)
        for ((name, made) in mapOf(
            "said by the byte" to (sound(1, about("sowt", 0)) to 100),
            "said as it is" to (sound(4, about("twos", 0)) to 100),
            "with its frames told apart" to (sound(1, about("in24", 1, ints(1, 3, 6, 3))) to 150),
            "packed, in packets of so many samples" to (sound(1, about("ima4", 1, ints(5, 34, 68, 2))) to 340),
            "newer still" to (sound(1, about("lpcm", 2, ints(72, 0, 0, 2, 0x7F000000, 32, 9, 8, 1))) to 200),
            "newer still, in shorter samples than the older fields say" to (sound(1, about("lpcm", 2, ints(72, 0, 0, 1, 0x7F000000, 16, 9, 2, 1))) to 50),
            "of eight bits, said to be of sixteen" to (sound(1, about("ulaw", 0)) to 50),
            "the other one, newer" to (sound(1, about("alaw", 1, ints(1, 1, 2, 2))) to 50),
            "of its own width, whatever is said" to (sound(1, about("fl32", 0)) to 200),
            "packed, the older way" to (sound(1, about("ima4", 0)) to 68),
            "packed otherwise" to (sound(1, about("ms\u0000\u0011", 1, ints(10, 8, 16, 2))) to 48),
            "packed in a way unknown here" to (sound(1, about("QDM2", 0)) to 100),
            "packed, in fewer bytes than samples" to (sound(1, about("ima4", 1, ints(64, 34, 68, 2)), n = 640) to 680),
            "of one channel, in fewer bytes than samples" to (sound(1, about("ima4", 1, ints(64, 34, 34, 2), channels = 1), n = 640) to 340),
            "of one channel, the older way" to (sound(1, about("ima4", 0, channels = 1), n = 640) to 340),
            "packed, to the end of the media data" to (sound(1, about("ima4", 1, ints(64, 34, 34, 2), channels = 1), n = 6_400) to 1_000),
            "more than are counted" to (sound(4, about("sowt", 0), said = 12) to 100),
            "none counted" to (sound(1, about("ulaw", 0), said = 0) to 50),
            "compressed, one by one" to (sound(7, about("mp4a", 0)) to 175),
        )) assertMedia(made.first, at, 1000) { it >= made.second }
        assertFalse("who made it", sound(1, about("sowt", 0)).has("niko"))
    }

    @Test fun `samples a player would find in another place are not made zeros`() {
        val at = head.size + 8
        /** Three samples of 100 bytes in chunks at 0, 200 and 400, told by [runs] of (first chunk, how many samples in each). */
        fun film(vararg runs: Pair<Int, Int>, extra: ByteArray = ByteArray(0)) = movie(head + box("mdat", media(500)) + box("moov", box("trak", box("tkhd", ints(0, 7, 7, 1), ByteArray(68)), box("mdia", box("hdlr", ints(0, 0), "vide".toByteArray(), ByteArray(12)),
            box("minf", box("stbl", box("stsz", ints(0, 100, 3)), box("stsc", ints(0, runs.size), runs.fold(ByteArray(0)) { all, r -> all + ints(r.first, r.second, 1) }), box("stco", ints(0, 3, at, at + 200, at + 400)), extra))))))
        for (told in listOf(arrayOf(1 to 1), arrayOf(1 to 1, 2 to 1), arrayOf(1 to 1, 3 to 0))) assertMedia(film(*told)!!, at, 500) { it % 200 >= 100 }
        assertNull("not all are in a chunk", film(1 to 1, 2 to 0, 3 to 1))
        assertNull("nor here", film(2 to 1))
        assertNull("runs out of order", film(1 to 1, 1 to 1))
        assertNull("no runs", film())
        assertNull("a table twice", film(1 to 1, extra = box("stco", ints(0, 3, at + 100, at + 200, at + 400))))
    }

    @Test fun `what stands behind a table, in a sample's description or in a box no player reads goes too`() {
        val at = head.size + 8
        val secret = "SecretBehind".toByteArray()
        fun entry(type: String, fixed: Int, version: Int = 0) = box(type, ByteArray(6), byteArrayOf(0, 1, 0, version.toByte()), ByteArray(fixed - 18), box("esds", "kept".toByteArray()), box("udta", secret), box("uuid", secret), box("free", secret), box("pasp", ints(1, 1)))
        for ((kind, type, fixed, version) in listOf(listOf("vide", "avc1", 86, 0), listOf("soun", "mp4a", 36, 0), listOf("soun", "sowt", 52, 1), listOf("soun", "mp4a", 36, 1), listOf("soun", "lpcm", 72, 2))) {
            val described = entry(type as String, fixed as Int, version as Int)
            val original = head + box("mdat", media(50)) + box("moov", box("mvhd", ints(0, 7, 7, 1000), ByteArray(84), secret), box("mvex", box("trex", ints(0, 1, 1, 0, 0, 0), secret), box("udta", secret)),
                box("trak", box("tkhd", ints(0, 7, 7, 1), ByteArray(68), secret), box("edts", box("elst", ints(0, 1, 1000, 0, 0x10000), secret), box("free", secret)), box("trgr", secret), box("mdia", box("mdhd", ints(0, 7, 7, 1000, 1000, 0), secret),
                    box("hdlr", ints(0, 0), (kind as String).toByteArray(), ByteArray(12)), box("minf", box("vmhd", ints(1, 0, 0), secret), box("Secr", secret), box("dinf", box("dref", ints(0, 1), box("url ", ints(1)), secret), box("Secr", secret)),
                        box("stbl", box("stsd", ints(0, 1), described, secret), box("stts", ints(0, 1, 1, 1000), secret), box("stsz", ints(0, 50, 1), secret), box("stsc", ints(0, 1, 1, 1, 1), secret), box("stco", ints(0, 1, at), secret), box("Secr", secret)))))) +
                box("mfra", box("tfra", ints(0, 1, 0, 0)), box("udta", secret))
            val out = movie(original)!!
            assertEquals(original.size, out.size)
            assertNoneOf(out, "Secr", "udta", "uuid", "trgr")
            for (kept in listOf("kept", "pasp", "esds", "elst", "url ", "tfra", type)) assertTrue("$type $kept", out.has(kept))
            assertMedia(out, at, 50) { false }
        }
        // Behind the last sample a fragment tells of, too.
        fun moof(data: Int) = box("moof", box("mfhd", ints(0, 1), secret), box("traf", box("tfhd", ints(0x020010, 1, 40)), box("trun", ints(0x105, 1, data, 0, 1000), secret)))
        val part = head + box("moov", track(1, "vide", emptyList(), 1, emptyList())) + moof(moof(0).size + 8) + box("mdat", media(40))
        assertNoneOf(movie(part)!!, "Secret")
    }

    @Test(timeout = 20_000) fun `a file of very many small parts is read once and in little memory`() {
        val at = head.size + 8
        fun sound(id: Int, chunks: Int, descriptions: Int, refs: Int = 0) = box("trak", box("tkhd", ints(0, 7, 7, id), ByteArray(68)), box("tref", *Array(refs) { box("fall") }), box("mdia", box("hdlr", ints(0, 0), "soun".toByteArray(), ByteArray(12)), box("minf", box("stbl",
            box("stsd", ints(0, descriptions), ByteArray(descriptions * 8) { i -> if (i % 8 == 3) 8 else 0 }), box("stsz", ints(0, 1, chunks)), box("stsc", ints(0, 1, 1, 1, 1)), box("stco", ints(0, chunks), ints(*IntArray(chunks) { at + it % 1000 })))))) 
        val media = box("mdat", media(1000))
        assertNotNull(movie(head + media + box("moov", sound(1, 200_000, 200_000))))
        val many = movie(head + media + box("moov", *Array(500) { sound(it + 1, 1, 1, refs = 400) }))
        assertNotNull(many)
        // More tracks than any movie has, more kinds of one sound than there are, and media data in more places than there are frames.
        assertNull(movie(head + media + box("moov", *Array(2_000) { sound(it + 1, 1, 1) })))
        assertNull(movie(head + media + box("moov", track(1, "vide", listOf(10), 1, listOf(at)), box("mvex", *Array(2_000) { box("trex", ints(0, it, 1, 0, 0, 0)) }))))
        val places = 2_100_000
        val empty = ByteArray(places * 9) { i -> when (i % 9) { 3 -> 9; 4 -> 'm'.code.toByte(); 5 -> 'd'.code.toByte(); 6 -> 'a'.code.toByte(); 7 -> 't'.code.toByte(); else -> 0 } }
        assertNull(movie(head + media + box("moov", track(1, "vide", listOf(10), 1, listOf(at))) + empty))
    }

    @Test fun `who made a track's parts, and where its file was, go as well`() {
        val at = head.size + 8
        for (kind in listOf("vide", "auxv", "pict", "soun")) {
            val picture = kind != "soun"
            val entry = box(if (picture) "avc1" else "sowt", ByteArray(6), byteArrayOf(0, 1), ByteArray(4), "niko".toByteArray(), ByteArray(26), if (picture) "SecretEncoder".toByteArray().copyOf(32) else ByteArray(32), "kept".toByteArray())
            val original = head + box("mdat", media(50)) + box("moov", box("trak", box("tkhd", ints(0, 7, 7, 1), ByteArray(68)), box("mdia",
                box("hdlr", ints(0), "mhlr".toByteArray(), kind.toByteArray(), "appl".toByteArray(), ByteArray(8), "SecretName".toByteArray()),
                box("minf", box("dinf", box("dref", ints(0, 2), box("alis", ints(1), "SecretDisk:Users:me".toByteArray()), box("url ", ints(1)))),
                    box("stbl", box("stsd", ints(0, 2), entry, entry), box("stsz", ints(0, 50, 1)), box("stsc", ints(0, 1, 1, 1, 1)), box("stco", ints(0, 1, at)))))))
            assertTrue(original.has("niko") && original.has("appl") && original.has("SecretDisk"))
            val out = movie(original)!!
            assertEquals(original.size, out.size)
            assertNoneOf(out, "Secret", "niko", "appl")
            assertTrue(kind, out.has(kind) && out.has("kept") && out.has("mhlr") && out.has("alis"))
            assertMedia(out, at, 50) { false }
        }
        // An encrypted video keeps its keys somewhere among its samples: not one this knows.
        val locked = box("traf", box("tfhd", ints(0x020000, 1)), box("trun", ints(0x200, 1, 40)), box("saio", ints(0, 1, 8)))
        fun fragment(vararg traf: ByteArray) = head + box("moov", track(1, "vide", emptyList(), 1, emptyList())) + box("moof", box("mfhd", ints(0, 1)), *traf) + box("mdat", media(100))
        assertNull(movie(fragment(locked)))
    }

    /** A file whose media data is only said to be there: [front] is before it, and [moov] behind. */
    private class LongFile(val front: ByteArray, val nothing: Long, val moov: ByteArray) : ceo.villa.matty.data.media.Source {
        override val size = front.size + nothing + moov.size
        override fun read(at: Long, into: ByteArray, off: Int, len: Int): Int {
            val n = minOf(len.toLong(), size - at).toInt().coerceAtLeast(0)
            for (i in 0 until n) {
                val p = at + i
                into[off + i] = if (p < front.size) front[p.toInt()] else if (p < front.size + nothing) 7 else moov[(p - front.size - nothing).toInt()]
            }
            return n
        }
    }

    @Test(timeout = 60_000) fun `two hours with something hidden beside every frame are cleaned in little memory`() {
        val frames = 2 * 3600 * 60
        // A frame of 100 bytes, 20 of sound, and what two hidden tracks have between them: 40.
        val front = head + ints(1) + "mdat".toByteArray() + ByteBuffer.allocate(8).putLong(16 + frames * 160L).array()
        fun part(id: Int, kind: String, n: Int, from: Int) = box("trak", box("tkhd", ints(0, 7, 7, id), ByteArray(68)), box("mdia", box("hdlr", ints(0, 0), kind.toByteArray(), ByteArray(12)), box("minf", box("stbl",
            box("stsz", ints(0, n, frames)), box("stsc", ints(0, 1, 1, 1, 1)), box("stco", ints(0, frames), IntArray(frames) { front.size + from + it * 160 }.let { ints(*it) })))))
        val src = LongFile(front, frames * 160L, box("moov", part(1, "vide", 100, 0), part(2, "soun", 20, 140), part(3, "meta", 30, 100), part(4, "text", 10, 130)))
        val cleaned = cleanMovie(src)!!
        assertEquals(src.size, cleaned.size)
        assertEquals(1, cleaned.pieces.size)
        cleaned.open(src).use { s ->
            s.skipNBytes(front.size.toLong())
            val block = s.readNBytes(160 * 1000)
            for (i in block.indices) assertEquals(if (i % 160 in 100 until 140) 0 else 7, block[i].toInt())
        }
    }

    @Test fun `what a camera writes in padding, in boxes of its own or as a name goes too`() {
        val original = head + box("free", "SecretGps 48.8577".toByteArray()) + box("skip", "SecretModel".toByteArray()) + box("wide") + box("mdat", media(100)) +
            box("moov", box("mvhd", ints(0, 7, 7, 1000), ByteArray(84)), box("gps ", "SecretTable".toByteArray()), box("free", "SecretInside".toByteArray()),
                track(1, "vide", listOf(100), 1, listOf(head.size + 25 + 19 + 8 + 8), false, 32, box("CNTH", "SecretCanon".toByteArray()), box("skip", "SecretInTrack".toByteArray())))
        assertTrue(original.has("Secret"))
        val out = movie(original)!!
        assertEquals(original.size, out.size)
        assertNoneOf(out, "Secret", "48.8577", "gps ", "CNTH")
        assertTrue(out.has("vide"))
    }

    @Test fun `a recording made in fragments loses the user data and metadata in its fragments too`() {
        // An ffmpeg frag_keyframe+empty_moov MP4 with a moof/udta/©xyz position, a moof/traf/meta
        // with Android's keys and a moof/traf/udta maker added (trun offsets moved to match).
        val original = sample("fragmented.mp4")
        assertTrue(original.has("SecretMoofUdta+12.34-076.54/"))
        val out = movie(original)!!
        assertEquals(original.size, out.size)
        assertNoneOf(out, "Secret", "+12.34", "com.android", "\u00A9xyz")
        val inBoxes = boxes(original)
        val outBoxes = boxes(out)
        assertTrue(inBoxes.any { it.first == "/moof/udta" } && inBoxes.any { it.first == "/moof/traf/meta" } && inBoxes.any { it.first == "/moof/traf/udta" })
        assertTrue(outBoxes.none { it.first.endsWith("/udta") || it.first.endsWith("/meta") })
        for (gone in inBoxes.filter { it.first.startsWith("/moof") && (it.first.endsWith("/udta") || it.first.endsWith("/meta")) }) {
            assertEquals("free", String(out, gone.second + 4, 4, Charsets.ISO_8859_1))
        }
        // What plays the fragments is untouched: their headers, sample tables and media data.
        for ((path, at, n) in inBoxes.filter { it.first in setOf("/moof/mfhd", "/moof/traf/tfhd", "/moof/traf/tfdt", "/moof/traf/trun", "/mdat") }) {
            assertArrayEquals(path, original.copyOfRange(at, at + n), out.copyOfRange(at, at + n))
        }
    }

    @Test(timeout = 30_000) fun `a long recording made one fragment per frame is still cleaned`() {
        // ffmpeg's frag_every_frame writes seven boxes per frame (moof, mfhd, traf, tfhd, tfdt,
        // trun, mdat): 40 000 small fragments are 280 000 boxes, past a fixed 200 000.
        fun box(type: String, vararg parts: ByteArray): ByteArray {
            val body = parts.fold(ByteArray(0)) { acc, p -> acc + p }
            return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(body).array()
        }
        fun fullBox(type: String, payload: Int) = box(type, ByteArray(4), ByteBuffer.allocate(4).putInt(payload).array())
        val out = java.io.ByteArrayOutputStream()
        out.write(box("ftyp", "isom".toByteArray(), ByteArray(4)))
        out.write(box("moov", track(1, "vide", emptyList(), 1, emptyList())))
        val frame = ByteArray(64) { it.toByte() }
        repeat(40_000) { i ->
            fun moof(data: Int): ByteArray {
                val traf = listOf(fullBox("tfhd", 1), fullBox("tfdt", i), box("trun", ints(0x201, 1, data, frame.size))) +
                    (if (i == 39_999) listOf(box("udta", "SecretLastFragment".toByteArray())) else emptyList())
                return box("moof", fullBox("mfhd", i + 1), box("traf", *traf.toTypedArray()))
            }
            out.write(moof(moof(0).size + 8))
            out.write(box("mdat", frame))
        }
        val original = out.toByteArray()
        val cleaned = movie(original)
        assertNotNull("a long fragmented recording was refused", cleaned)
        assertEquals(original.size, cleaned!!.size)
        assertNoneOf(cleaned, "Secret")
        // Only the last fragment's user data changed; every frame and fragment header is as it was.
        val udta = original.indexOf("SecretLastFragment".toByteArray()) - 8
        val first = original.indexOf("moof".toByteArray())
        assertArrayEquals(original.copyOfRange(first, udta - 4), cleaned.copyOfRange(first, udta - 4))
        assertArrayEquals(original.copyOfRange(udta + 26, original.size), cleaned.copyOfRange(udta + 26, original.size))
    }

    @Test fun `a movie read from a file is cleaned the same, and a vendor's trailer after it goes`() {
        val original = sample("movie.mp4")
        val file = kotlin.io.path.createTempFile("movie", ".mp4").toFile()
        try {
            file.writeBytes(original + byteArrayOf(0x01, 0x02, 0x03) + "\u0000\u0000\u0000\u0010SEFTSecretSamsung".toByteArray(Charsets.ISO_8859_1).let { byteArrayOf(-1, -1) + it })
            val out = FileSource(file).use { src -> cleanMovie(src)!!.toByteArray(src) }
            assertEquals(original.size, out.size)
            assertArrayEquals(movie(original), out)
            // A trailer that begins with letters reads as a box longer than the file.
            assertArrayEquals(movie(original), movie(original + "GPS SecretTrailer: 48.8577".toByteArray()))
            // Taken back while it is read, the walk ends.
            var reads = 0
            assertThrows(kotlinx.coroutines.CancellationException::class.java) { FileSource(file) { if (++reads == 2) throw kotlinx.coroutines.CancellationException() }.use { cleanMovie(it) } }
        } finally {
            file.delete()
        }
    }

    @Test fun `a recording that ended abruptly goes as far as it goes`() {
        val before = head + box("moov", track(1, "vide", emptyList(), 1, emptyList()), box("mvex", box("trex", ints(0, 1, 1, 0, 0, 0))))
        fun part(n: Int): ByteArray {
            fun moof(data: Int) = box("moof", box("mfhd", ints(0, n)), box("traf", box("tfhd", ints(0x020000, 1)), box("trun", ints(0x201, 1, data, 40)), box("udta", "Secret".toByteArray())))
            return moof(moof(0).size + 8) + box("mdat", media(100))
        }
        val whole = before + part(1) + part(2)
        // Cut in the last media data, in the header of it, and in the part before it.
        assertMedia(movie(whole.copyOf(whole.size - 70))!!, whole.size - 100, 30) { false }
        assertMedia(movie(whole.copyOf(whole.size - 50))!!, whole.size - 100, 50) { it >= 40 }
        for (cut in listOf(104, 120, 150)) {
            val out = movie(whole.copyOf(whole.size - cut))!!
            assertEquals((before + part(1)).size + if (cut == 104) part(1).size - 108 else 0, out.size)
            assertMedia(out, (before + part(1)).size - 100, 100) { it >= 40 }
            assertNoneOf(out, "Secret")
        }
        // But not where samples would be in what is left out.
        val film = track(1, "vide", List(2) { 100 }, 1, listOf(1000, 1200))
        val moov = head + box("moov", film)
        val room = ByteArray(1000 - moov.size - 16)
        assertNotNull(movie(moov + box("free", room) + box("mdat", media(300))))
        assertNull(movie(moov + box("free", room) + ints(4) + "mdat".toByteArray() + media(300)))
    }

    @Test fun `a movie that can't be followed is refused rather than sent`() {
        val original = sample("movie.mp4")
        // The media data claims more than there is, with no movie before it to say what is in it.
        assertNull(movie(original.copyOfRange(0, 28) + box("mdat", media(300)).copyOf(200)))
        // A box shorter than its own header.
        assertNull(movie(byteArrayOf(0, 0, 0, 4) + "ftyp".toByteArray() + ByteArray(8)))
        // A 64-bit size of exabytes.
        assertNull(movie(byteArrayOf(0, 0, 0, 1) + "mdat".toByteArray() + byteArrayOf(0x40, 0, 0, 0, 0, 0, 0, 0)))
        assertNull(movie(byteArrayOf(0, 0, 0, 1) + "mdat".toByteArray() + byteArrayOf(-1, -1, -1, -1, -1, -1, -1, -1)))
        // No movie at all.
        assertNull(movie(byteArrayOf(0, 0, 0, 16) + "ftypisom".toByteArray() + ByteArray(4) + byteArrayOf(0, 0, 0, 8) + "free".toByteArray()))
        // A compressed movie header.
        assertNull(movie(byteArrayOf(0, 0, 0, 16) + "moov".toByteArray() + byteArrayOf(0, 0, 0, 8) + "cmov".toByteArray()))
    }

    @Test(timeout = 10_000) fun `boxes nested past any sense, or by the hundred thousand, don't spin`() {
        // 100 trak-in-trak levels: no movie has one in another, so all but the first is blanked unread.
        var inner = byteArrayOf(0, 0, 0, 8) + "free".toByteArray()
        repeat(100) { inner = ByteBuffer.allocate(4).putInt(inner.size + 8).array() + "trak".toByteArray() + inner }
        val film = track(1, "vide", emptyList(), 1, emptyList())
        val nested = movie(ByteBuffer.allocate(4).putInt(film.size + inner.size + 8).array() + "moov".toByteArray() + film + inner)!!
        assertEquals("/moov/free", boxes(nested).last().first)
        assertTrue(nested.drop(film.size + 16).all { it == 0.toByte() })
        // 100 of the kind that is read inside itself: deeper than the walk goes.
        inner = byteArrayOf(0, 0, 0, 8) + "free".toByteArray()
        repeat(100) { inner = ByteBuffer.allocate(4).putInt(inner.size + 8).array() + "stbl".toByteArray() + inner }
        for (outer in listOf("minf", "mdia", "trak", "moov")) inner = ByteBuffer.allocate(4).putInt(inner.size + 8).array() + outer.toByteArray() + inner
        assertNull(movie(inner))
        // 300 000 empty boxes inside the movie.
        val many = ByteArray(300_000 * 8) { i -> if (i % 8 == 3) 8 else if (i % 8 >= 4) "free"[i % 8 - 4].code.toByte() else 0 }
        assertNull(movie(ByteBuffer.allocate(4).putInt(many.size + 8).array() + "moov".toByteArray() + many))
    }

    // ---- everything, broken every way --------------------------------------------------------

    private val all = listOf(
        "photo.jpg" to MediaKind.Jpeg, "photo.png" to MediaKind.Png, "anim.png" to MediaKind.Png, "photo.webp" to MediaKind.Webp,
        "anim.webp" to MediaKind.Webp, "anim.gif" to MediaKind.Gif, "movie.mp4" to MediaKind.IsoMovie, "movie.mov" to MediaKind.IsoMovie,
        "fragmented.mp4" to MediaKind.IsoMovie,
    )

    private fun anyCleaner(kind: MediaKind, b: ByteArray) = if (kind == MediaKind.IsoMovie) movie(b) else clean(kind, b)

    @Test(timeout = 60_000) fun `every file cut short anywhere is cleaned or left alone, never a crash`() {
        for ((name, kind) in all) {
            val b = sample(name)
            for (n in 0 until b.size) anyCleaner(kind, b.copyOfRange(0, n))
        }
    }

    @Test(timeout = 60_000) fun `every file with bytes changed at random is cleaned or left alone, never a crash or a hang`() {
        val random = java.util.Random(23)
        for ((name, kind) in all) {
            val b = sample(name)
            repeat(1500) {
                val m = b.copyOf()
                repeat(1 + random.nextInt(4)) { m[random.nextInt(m.size)] = random.nextInt(256).toByte() }
                // Whatever comes out still carries none of what was planted in a field that was dropped.
                val out = anyCleaner(kind, m) ?: return@repeat
                assertFalse(name, out.has("SecretXmp"))
            }
        }
    }

    @Test fun `the Orientation reader takes any bytes`() {
        val random = java.util.Random(7)
        repeat(5000) { Orientation.read(ByteArray(random.nextInt(64)) { random.nextInt(256).toByte() }) }
        assertEquals(1, Orientation.read(ByteArray(0)))
        val lying = Orientation.tiff(6).also { it[7] = 0x7F; it[6] = 0x7F }
        assertEquals(1, Orientation.read(lying))
        assertEquals(1, Orientation.read(Orientation.tiff(9)))
        assertEquals(5, Orientation.read(Orientation.tiff(5)))
    }

    // ---- what a file is, and where it goes ---------------------------------------------------

    @Test fun `what a file is comes from its bytes, not its name or claimed type`() {
        assertEquals(Route.Lossless(MediaKind.Jpeg), Route.of(sample("photo.jpg"), "application/octet-stream"))
        assertEquals(Route.Lossless(MediaKind.Png), Route.of(sample("photo.png"), "text/plain"))
        assertEquals(Route.Lossless(MediaKind.Webp), Route.of(sample("photo.webp"), "image/jpeg"))
        assertEquals(Route.Lossless(MediaKind.Gif), Route.of(sample("anim.gif"), ""))
        assertEquals(Route.Movie, Route.of(sample("movie.mp4"), "application/octet-stream"))
        assertEquals(Route.Movie, Route.of(sample("movie.mov"), "video/quicktime"))
        fun ftyp(major: String, vararg compatible: String): ByteArray {
            val body = major.toByteArray() + ByteArray(4) + compatible.joinToString("").toByteArray()
            return ByteBuffer.allocate(4).putInt(8 + body.size).array() + "ftyp".toByteArray() + body
        }
        assertEquals(Route.Redraw(picture = true), Route.of(ftyp("heic", "mif1", "heic"), "image/heic"))
        assertEquals(Route.Redraw(picture = true), Route.of(ftyp("avif", "mif1"), "application/octet-stream"))
        assertEquals(Route.Redraw(picture = true), Route.of(ftyp("abcd", "mif1"), ""))
        assertEquals(Route.Movie, Route.of(ftyp("mp42", "isom", "mp42"), "image/heic"))
        assertEquals(Route.Movie, Route.of(ftyp("3gp4", "isom"), ""))
        assertEquals(Route.Redraw(picture = true), Route.of("II*\u0000\u0008\u0000\u0000\u0000".toByteArray(), "image/x-adobe-dng"))
        // Not pictures by their bytes: documents go as they are, whatever they are called.
        assertEquals(Route.AsIs, Route.of("%PDF-1.7".toByteArray(), "image/jpeg".replace("image/jpeg", "application/pdf")))
        assertEquals(Route.AsIs, Route.of(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + "webm".toByteArray(), "video/webm"))
        assertEquals(Route.AsIs, Route.of("BMW service notes".toByteArray(), "text/plain"))
        // Called a picture but not one by its bytes: drawn again if the phone can, else sent as it is.
        assertEquals(Route.Redraw(picture = false), Route.of("<svg xmlns=".toByteArray(), "image/svg+xml"))
        assertEquals(MediaKind.OtherPicture, MediaKind.of(byteArrayOf(0xFF.toByte(), 0x0A, 0, 0)))
        assertEquals(MediaKind.Unknown, MediaKind.of(ByteArray(0)))
    }

    @Test fun `pictures ImageDecoder can't read are still pictures by their bytes, so they are refused rather than sent`() {
        fun bytes(vararg parts: Any): ByteArray = parts.fold(ByteArray(0)) { acc, p ->
            acc + when (p) { is String -> p.toByteArray(Charsets.ISO_8859_1); is Int -> byteArrayOf(p.toByte()); else -> p as ByteArray }
        } + ByteArray(16)
        val pictures = mapOf(
            "BigTIFF, Intel" to bytes("II+\u0000", 8, 0, 0, 0),
            "BigTIFF, Motorola" to bytes("MM\u0000+", 0, 8, 0, 0),
            "Canon CRW" to bytes("II", 0x1A, 0, 0, 0, "HEAPCCDR"),
            "Minolta MRW" to bytes("\u0000MRM", 0, 0, 0, 0),
            "Sigma X3F" to bytes("FOVb", 0, 0, 2, 0),
            "JPEG XR" to bytes("II", 0xBC, 1, 8, 0, 0, 0),
            "MNG" to bytes(0x8A, "MNG\r\n\u001A\n"),
            "JNG" to bytes(0x8B, "JNG\r\n\u001A\n"),
        )
        for ((name, head) in pictures) {
            assertEquals(name, MediaKind.OtherPicture, MediaKind.of(head))
            // Whatever the Files picker called it, it is drawn again or not attached: never sent as it is.
            assertEquals(name, Route.Redraw(picture = true), Route.of(head, "image/tiff"))
        }
        // Near misses stay what they were.
        assertEquals(MediaKind.Unknown, MediaKind.of(bytes("II", 0x1A, 0, 0, 0, "HEAPXXXX")))
        assertEquals(MediaKind.Unknown, MediaKind.of(bytes(0x8A, "MNGxxxx")))
    }

    @Test fun `a cleaned movie goes as what it is`() {
        assertEquals("video/mp4", movieMime(sample("movie.mp4"), "application/octet-stream"))
        assertEquals("video/quicktime", movieMime(sample("movie.mov"), ""))
        assertEquals("video/3gpp", movieMime(byteArrayOf(0, 0, 0, 16) + "ftyp3gp4".toByteArray(), "application/octet-stream"))
        assertEquals("video/mp4", movieMime(sample("movie.mov"), "video/mp4"))
    }

    @Test fun `the person is told plainly why a file wasn't attached`() {
        assertEquals("IMG_1.dng wasn't attached because its hidden details couldn't be removed.", notAttached("IMG_1.dng"))
        assertEquals("VID_1.mp4 wasn't attached because the phone needs more free space to remove its hidden details.", noRoomToClean("VID_1.mp4"))
    }

    @Test fun `a file is copied to be cleaned only when the copy fits with room to spare`() {
        val gb = 1L shl 30
        // A 4 GB video with 3 GB free: turned down before any copying.
        assertFalse(roomToClean(4 * gb, 3 * gb))
        assertFalse(roomToClean(4 * gb, 4 * gb))
        assertTrue(roomToClean(4 * gb, 4 * gb + CLEANING_SPARE_BYTES))
        assertTrue(roomToClean(3_000_000, 10 * gb))
        // A length the other app doesn't say is tried.
        assertTrue(roomToClean(-1, 0))
    }

    @Test(timeout = 10_000) fun `a copy made just as the caller is cancelled is discarded, not left behind`() = runBlocking {
        val cleaning = CountDownLatch(1)
        val carryOn = CountDownLatch(1)
        val discarded = AtomicReference<String?>(null)
        val job = launch(Dispatchers.Default) {
            withContextOrDiscard(Dispatchers.IO, { discarded.set(it) }) {
                // The cleaning itself has no point to stop at: it finishes whatever happens meanwhile.
                cleaning.countDown()
                carryOn.await()
                "the private copy"
            }
            throw AssertionError("the result reached a caller that was cancelled")
        }
        cleaning.await()
        job.cancel()
        carryOn.countDown()
        job.join()
        assertEquals("the private copy", discarded.get())
        // A caller still there gets it, and nothing is discarded.
        discarded.set(null)
        assertEquals("kept", withContextOrDiscard(Dispatchers.IO, { discarded.set(it) }) { "kept" })
        assertNull(discarded.get())
    }

    @Test fun `a cleaned file is read out of the original piece by piece`() {
        val src = ArraySource("abcdefgh".toByteArray())
        val c = Cleaned(listOf(Piece.Copy(1, 3), Piece.Put("XY".toByteArray()), Piece.Zeros(2), Piece.Copy(6, 2)))
        assertEquals(9, c.size)
        assertArrayEquals("bcdXY".toByteArray() + byteArrayOf(0, 0) + "gh".toByteArray(), c.toByteArray(src))
        // One byte at a time reads the same.
        val stream = c.open(src)
        val bytes = generateSequence { stream.read().takeIf { it >= 0 } }.map { it.toByte() }.toList().toByteArray()
        assertArrayEquals(c.toByteArray(src), bytes)
        assertNotNull(c)
    }

    @Test fun `zeros and the word free land where they belong, however much is read at a time`() {
        val whole = "0123456789abcdefghijklmnopqrstuvwxyz".toByteArray()
        val src = ArraySource(whole)
        val c = Cleaned(listOf(Piece.Put("<<".toByteArray()), Piece.Blanked(35, longArrayOf(0, 3, 12, 34), longArrayOf(1, 4, 20, 35), longArrayOf(5, 21, 26)), Piece.Copy(35, 1)))
        val want = "<<\u000012\u00004free9ab\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000kfreepfreeuvwx\u0000z".toByteArray()
        assertEquals(want.size.toLong(), c.size)
        for (n in listOf(1, 2, 3, 5, 7, 11, 16, 64)) {
            val stream = c.open(src)
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(n)
            while (true) { val got = stream.read(buf, 0, n); if (got < 0) break; out.write(buf, 0, got) }
            assertArrayEquals("$n at a time", want, out.toByteArray())
        }
    }

    @Test fun `one read of a cleaned file fills what it asks for across short pieces`() {
        // A cleaned JPEG starts with short pieces of its own; a reader that asks once for its
        // signature, as ExifInterface does, must get all of it.
        val src = ArraySource(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 4, 1, 2, 3, 4))
        val c = Cleaned(listOf(Piece.Put(byteArrayOf(0xFF.toByte(), 0xD8.toByte())), Piece.Put(byteArrayOf(0xFF.toByte())), Piece.Zeros(1), Piece.Copy(0, 8)))
        val stream = c.open(src)
        val head = ByteArray(10)
        assertEquals(10, stream.read(head, 0, 10))
        assertArrayEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0, 0xFF.toByte(), 0xE0.toByte(), 0, 4, 1, 2), head)
        // Asking past the end gives what is left, then the end.
        val rest = ByteArray(8)
        assertEquals(2, stream.read(rest, 1, 7))
        assertArrayEquals(byteArrayOf(0, 3, 4, 0, 0, 0, 0, 0), rest)
        assertEquals(-1, stream.read(rest, 0, 8))
        // An original that got shorter still stops the read.
        val short = Cleaned(listOf(Piece.Put(byteArrayOf(1)), Piece.Copy(0, 20))).open(src)
        assertThrows(java.io.IOException::class.java) { short.read(ByteArray(21), 0, 21) }
    }
}
