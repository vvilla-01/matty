package ceo.villa.matty

import ceo.villa.matty.data.media.ArraySource
import ceo.villa.matty.data.media.DrawnAs
import ceo.villa.matty.data.media.MediaKind
import ceo.villa.matty.data.media.PhotoPlans
import ceo.villa.matty.data.media.PhotoQuality
import ceo.villa.matty.data.media.PickedFrom
import ceo.villa.matty.data.media.Written
import ceo.villa.matty.data.media.compressesPhotos
import ceo.villa.matty.data.media.photosDrawnAs
import ceo.villa.matty.data.media.pngInWebp
import ceo.villa.matty.ui.settings.photoQualityWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** When a photo is made smaller before it is sent, to what size, and when the original goes. */
class PhotoPlanTest {
    @Test fun `photos are made smaller unless the person chose otherwise, and never those picked as files`() {
        assertEquals(PhotoQuality.Smaller, PhotoQuality.saved(null))
        assertEquals(PhotoQuality.Smaller, PhotoQuality.saved("Medium"))
        assertEquals(PhotoQuality.Original, PhotoQuality.saved("Original"))
        PickedFrom.entries.forEach { assertEquals(it.name, it != PickedFrom.Files, compressesPhotos(it)) }
        PhotoQuality.entries.map { photoQualityWords(it) }.let { assertEquals(it.size, it.toSet().size) }
    }

    @Test fun `only a JPEG of a photo's size is made smaller, and only a PNG rewritten with every pixel kept`() {
        val mb = 1024L * 1024
        assertTrue(PhotoPlans.tries(MediaKind.Jpeg, 4 * mb))
        assertFalse("nothing worth saving", PhotoPlans.tries(MediaKind.Jpeg, 100 * 1024))
        assertFalse("no ordinary photo", PhotoPlans.tries(MediaKind.Jpeg, 65 * mb))
        // Screenshots keep their sharp edges, and what may move keeps moving.
        MediaKind.entries.filter { it != MediaKind.Jpeg }.forEach { assertFalse(it.name, PhotoPlans.tries(it, 4 * mb)) }
        assertTrue(PhotoPlans.triesLossless(MediaKind.Png, 2 * mb))
        assertFalse("nothing worth saving", PhotoPlans.triesLossless(MediaKind.Png, 100 * 1024))
        assertFalse("no screenshot", PhotoPlans.triesLossless(MediaKind.Png, 65 * mb))
        MediaKind.entries.filter { it != MediaKind.Png }.forEach { assertFalse(it.name, PhotoPlans.triesLossless(it, 2 * mb)) }
    }

    @Test fun `what is drawn again goes as a WebP, and a profile picture as the JPEG or PNG it always was`() {
        assertEquals(Written.Jpeg, PhotoPlans.writtenAs(DrawnAs.JpegOrPng, 4000, 3000, seeThrough = false))
        assertEquals(Written.Png, PhotoPlans.writtenAs(DrawnAs.JpegOrPng, 4000, 3000, seeThrough = true))
        assertEquals(Written.Jpeg, PhotoPlans.writtenAs(DrawnAs.JpegPhoto, 2560, 1920, seeThrough = false))
        assertEquals(Written.Png, PhotoPlans.writtenAs(DrawnAs.JpegPhoto, 2560, 1920, seeThrough = true))
        for (webp in listOf(DrawnAs.Webp, DrawnAs.WebpOrAvif)) {
            assertEquals(Written.Webp, PhotoPlans.writtenAs(webp, 2560, 1920, seeThrough = false))
            // The format ends at 16383 a side, either way up: above it, what went before.
            assertEquals(Written.Webp, PhotoPlans.writtenAs(webp, 16_383, 1080, seeThrough = false))
            assertEquals(Written.Jpeg, PhotoPlans.writtenAs(webp, 16_384, 1080, seeThrough = false))
            assertEquals(Written.Jpeg, PhotoPlans.writtenAs(webp, 1080, 20_000, seeThrough = false))
            // Mattermost fills in what shows through in its preview of anything but a PNG.
            assertEquals(Written.Png, PhotoPlans.writtenAs(webp, 2560, 1920, seeThrough = true))
            assertEquals(Written.Png, PhotoPlans.writtenAs(webp, 1080, 20_000, seeThrough = true))
        }
        assertEquals(listOf("image/jpeg", "image/png", "image/webp", "image/webp"), Written.entries.map { it.mime })
    }

    @Test fun `a photo goes as a WebP only where its preview comes out right`() {
        assertEquals(DrawnAs.JpegPhoto, photosDrawnAs(webp = false, avif = false))
        assertEquals("an AVIF is only ever made beside a WebP", DrawnAs.JpegPhoto, photosDrawnAs(webp = false, avif = true))
        assertEquals(DrawnAs.Webp, photosDrawnAs(webp = true, avif = false))
        assertEquals(DrawnAs.WebpOrAvif, photosDrawnAs(webp = true, avif = true))
        assertTrue("photosDrawnAs(webp = container.plugins.takesWebpPhotos(), avif = " in File(main, "ui/chat/Composer.kt").readText())
    }

    @Test fun `each is written at its own quality`() {
        assertEquals(90, PhotoPlans.quality(Written.Webp, smaller = true))
        assertEquals(94, PhotoPlans.quality(Written.Webp, smaller = false))
        assertEquals(90, PhotoPlans.quality(Written.Jpeg, smaller = true))
        assertEquals(92, PhotoPlans.quality(Written.Jpeg, smaller = false))
        assertEquals(100, PhotoPlans.quality(Written.LosslessWebp, smaller = true))
    }

    private fun png(width: Int = 1080, height: Int = 2400, depth: Int = 8, vararg extra: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        fun chunk(type: String, data: ByteArray) {
            val body = type.toByteArray(Charsets.ISO_8859_1) + data
            out.write(ByteBuffer.allocate(4).putInt(data.size).array())
            out.write(body)
            out.write(ByteBuffer.allocate(4).putInt(CRC32().apply { update(body) }.value.toInt()).array())
        }
        out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        chunk("IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(depth.toByte()).put(6).put(ByteArray(3)).array())
        extra.forEach { (type, data) -> chunk(type, data) }
        chunk("IDAT", ByteArray(20))
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    /** A colour profile with [tags], packed as a PNG carries one. */
    private fun profile(vararg tags: String): ByteArray {
        val plain = ByteBuffer.allocate(132 + tags.size * 12 + 5000).apply {
            position(128)
            putInt(tags.size)
            tags.forEach { put(it.toByteArray(Charsets.ISO_8859_1)).putInt(200).putInt(20) }
        }.array()
        return "Screen".toByteArray() + byteArrayOf(0, 0) + ByteArrayOutputStream().also { o -> DeflaterOutputStream(o).use { it.write(plain) } }.toByteArray()
    }

    @Test fun `a PNG is rewritten only when a WebP can hold all of it`() {
        fun keeps(b: ByteArray) = pngInWebp(ArraySource(b))
        fun sample(name: String) = javaClass.getResourceAsStream("/media/$name")!!.use { it.readBytes() }
        assertTrue(keeps(png()))
        assertTrue("fewer colours are no loss", keeps(png(depth = 4)))
        assertFalse("16 bits a channel", keeps(png(depth = 16)))
        assertFalse("16 bits a channel", keeps(sample("photo.png")))
        assertFalse("it moves", keeps(sample("anim.png")))
        assertTrue(keeps(png(width = 16_383, height = 400)))
        assertFalse(keeps(png(width = 16_384, height = 400)))
        assertFalse("more memory than it is worth", keeps(png(width = 4000, height = 3000)))
        for (mark in listOf("cICP", "mDCV", "cLLI", "acTL")) assertFalse(mark, keeps(png(extra = arrayOf(mark to ByteArray(8)))))
        // Its colours: three of them and their curves the phone follows; a printer's tables it doesn't.
        assertTrue(keeps(png(extra = arrayOf("iCCP" to profile("rXYZ", "gXYZ", "bXYZ", "rTRC", "gTRC", "bTRC")))))
        assertFalse(keeps(png(extra = arrayOf("iCCP" to profile("rXYZ", "A2B0", "B2A0")))))
        assertFalse("a profile that can't be read", keeps(png(extra = arrayOf("iCCP" to "Screen".toByteArray() + byteArrayOf(0, 0, 9, 9, 9)))))
        assertFalse(keeps(png(extra = arrayOf("iCCP" to ByteArray(0)))))
        assertTrue(keeps(png(extra = arrayOf("sRGB" to ByteArray(1), "tEXt" to ByteArray(40)))))
        // A broken file never crashes it.
        val whole = png(extra = arrayOf("iCCP" to profile("rXYZ")))
        for (n in 0..60) assertFalse("$n bytes of it", keeps(whole.copyOf(n)))
        for (i in whole.indices) keeps(whole.clone().also { it[i] = (it[i] + 101).toByte() })
    }

    @Test fun `the long side comes to 2560, in the photo's own shape`() {
        assertEquals(2560 to 1920, PhotoPlans.fit(4000, 3000))
        assertEquals(1920 to 2560, PhotoPlans.fit(3000, 4000))
        assertEquals(2560 to 1440, PhotoPlans.fit(8000, 4500))
        // Never larger than it was.
        assertEquals(2560 to 1920, PhotoPlans.fit(2560, 1920))
        assertEquals(800 to 600, PhotoPlans.fit(800, 600))
        assertEquals(1 to 1, PhotoPlans.fit(1, 1))
    }

    @Test fun `a panorama and a long page stay readable`() {
        // 12000 by 3000 at 2560 would be 640 high: it keeps 1080 across instead.
        assertEquals(4320 to 1080, PhotoPlans.fit(12_000, 3_000))
        assertEquals(1080 to 9000, PhotoPlans.fit(1_440, 12_000))
        assertEquals("narrow already", 1080 to 20_000, PhotoPlans.fit(1080, 20_000))
        for (w in listOf(700, 1080, 1500, 2560, 5000, 9000)) for (h in listOf(700, 1080, 1500, 2560, 5000, 9000)) {
            val (a, b) = PhotoPlans.fit(w, h)
            assertTrue("$w x $h became $a x $b", a in 1..w && b in 1..h)
            assertEquals("$w x $h", w.toDouble() / h, a.toDouble() / b, 0.01)
        }
    }

    @Test fun `what isn't clearly smaller isn't sent in the original's place`() {
        assertTrue(PhotoPlans.keepMade(made = 700, source = 1000))
        assertTrue(PhotoPlans.keepMade(made = 875, source = 1000))
        assertFalse(PhotoPlans.keepMade(made = 876, source = 1000))
        assertFalse(PhotoPlans.keepMade(made = 2000, source = 1000))
        assertFalse("nothing came of it", PhotoPlans.keepMade(made = 0, source = 1000))
    }

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    @Test fun `a photo is measured against its cleaned original, and a profile picture asks for none of it`() {
        val outgoing = File(main, "data/media/OutgoingMedia.kt").readText()
        assertTrue("photo: PhotoQuality = PhotoQuality.Original): Outcome" in outgoing)
        // Sent as it is, nothing is made of it; else a photo is made smaller and a screenshot shorter, each only where that is worth it.
        val lossless = outgoing.substringAfter("is Route.Lossless -> source(copy)").substringBefore("Route.Movie ->")
        assertTrue("!lighter -> null\n" in lossless)
        assertTrue("PhotoPlans.tries(r.kind, c.size) -> redraw(copy, dir, drawnAs, smaller = true) { PhotoPlans.keepMade(it, c.size) }" in lossless)
        assertTrue("drawnAs != DrawnAs.JpegOrPng && PhotoPlans.triesLossless(r.kind, c.size) -> losslessWebp(copy, dir, c)" in lossless)
        assertTrue("} ?: Outcome.Ready(copy, c, r.kind.mime!!)" in lossless)
        assertTrue("if (same && !(bitmap.hasAlpha() && seeThrough(bitmap))) written(bitmap, dir, Written.LosslessWebp, smaller = true) { PhotoPlans.keepMade(it, cleaned.size) }" in outgoing)
        assertTrue("if (done && worth(out.length())) return redrawn(out, written.mime)\n            out.delete()" in outgoing)
        // Only the message box passes the person's choice on.
        val callers = main.walkTopDown().filter { it.extension == "kt" && it.name != "OutgoingMedia.kt" }
            .flatMap { f -> f.readLines().filter { "OutgoingMedia.prepare(" in it }.map { f.name to it } }.toList()
        assertTrue(callers.any { it.first == "Composer.kt" && it.second.endsWith("claimedMime, work, drawnAs, photo)") })
        assertTrue(callers.any { it.first != "Composer.kt" })
        callers.filter { it.first != "Composer.kt" }.forEach { (file, line) -> assertFalse("$file asks for a smaller photo", "photo" in line) }
        // A profile picture stays a JPEG or a PNG, a picture for an announcement becomes a WebP, and neither is ever an AVIF.
        assertTrue("drawnAs: DrawnAs = DrawnAs.JpegOrPng" in outgoing)
        assertEquals(setOf("AnnounceDesk.kt", "Composer.kt", "Profile.kt"), callers.map { it.first }.toSet())
        callers.forEach { (file, line) -> assertEquals("$file: $line", file != "Profile.kt", "drawnAs" in line) }
        assertTrue(callers.single { it.first == "AnnounceDesk.kt" }.second.endsWith("drawnAs = DrawnAs.Webp) as? OutgoingMedia.Outcome.Ready"))
    }
}
