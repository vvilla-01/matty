package ceo.villa.matty

import ceo.villa.matty.data.media.MediaKind
import ceo.villa.matty.data.media.PhotoPlans
import ceo.villa.matty.data.media.PhotoQuality
import ceo.villa.matty.data.media.PickedFrom
import ceo.villa.matty.data.media.compressesPhotos
import ceo.villa.matty.ui.settings.photoQualityWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** When a photo is made smaller before it is sent, to what size, and when the original goes. */
class PhotoPlanTest {
    @Test fun `photos are made smaller unless the person chose otherwise, and never those picked as files`() {
        assertEquals(PhotoQuality.Smaller, PhotoQuality.saved(null))
        assertEquals(PhotoQuality.Smaller, PhotoQuality.saved("Medium"))
        assertEquals(PhotoQuality.Original, PhotoQuality.saved("Original"))
        PickedFrom.entries.forEach { assertEquals(it.name, it != PickedFrom.Files, compressesPhotos(it)) }
        PhotoQuality.entries.map { photoQualityWords(it) }.let { assertEquals(it.size, it.toSet().size) }
    }

    @Test fun `only a JPEG of a photo's size is tried`() {
        val mb = 1024L * 1024
        assertTrue(PhotoPlans.tries(MediaKind.Jpeg, 4 * mb))
        assertFalse("nothing worth saving", PhotoPlans.tries(MediaKind.Jpeg, 100 * 1024))
        assertFalse("no ordinary photo", PhotoPlans.tries(MediaKind.Jpeg, 65 * mb))
        // Screenshots keep their sharp edges, and what may move keeps moving.
        MediaKind.entries.filter { it != MediaKind.Jpeg }.forEach { assertFalse(it.name, PhotoPlans.tries(it, 4 * mb)) }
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
        assertTrue("(if (lighter && PhotoPlans.tries(r.kind, c.size)) smallerPhoto(copy, dir, c.size) else null) ?: Outcome.Ready(copy, c, r.kind.mime!!)" in outgoing)
        assertTrue("if (PhotoPlans.keepMade(made.size, cleaned)) return made\n        made.discard()" in outgoing)
        // Only the message box passes the person's choice on.
        val callers = main.walkTopDown().filter { it.extension == "kt" && it.name != "OutgoingMedia.kt" }
            .flatMap { f -> f.readLines().filter { "OutgoingMedia.prepare(" in it }.map { f.name to it } }.toList()
        assertTrue(callers.any { it.first == "Composer.kt" && it.second.endsWith("claimedMime, work, photo)") })
        assertTrue(callers.any { it.first != "Composer.kt" })
        callers.filter { it.first != "Composer.kt" }.forEach { (file, line) -> assertFalse("$file asks for a smaller photo", "photo" in line) }
    }
}
