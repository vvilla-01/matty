package ceo.villa.matty

import ceo.villa.matty.data.media.AvifCompared
import ceo.villa.matty.data.media.AvifTest
import ceo.villa.matty.data.media.avifComparedWords
import ceo.villa.matty.data.media.avifTestWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The test of AVIF for photos: when it is offered and in effect, which of the two goes, and what Settings says of it. */
class AvifPhotosTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private fun code(path: String) = File(main, path).readText()

    private fun kb(n: Long) = n * 1024

    @Test
    fun theAvifGoesOnlyWhereItIsSmaller() {
        assertTrue(AvifCompared(webp = 1000, avif = 999, longer = 5).avifGoes)
        assertFalse(AvifCompared(webp = 1000, avif = 1000, longer = 5).avifGoes)
        assertFalse(AvifCompared(webp = 1000, avif = 1200, longer = 5).avifGoes)
        assertFalse("none was made", AvifCompared(webp = 1000, avif = null, longer = 5).avifGoes)
    }

    @Test
    fun onlySizesTheLibraryWritesRightAreTried() {
        assertTrue(AvifTest.takes(2560, 1920) && AvifTest.takes(1080, 2560) && AvifTest.takes(4096, 4096))
        assertFalse("filled up to 192 wide, and the filling shows", AvifTest.takes(180, 320))
        assertFalse(AvifTest.takes(512, 512))
        assertFalse("512 once its side is even", AvifTest.takes(180, 513))
        assertTrue("tiles, cut to the picture's size", AvifTest.takes(180, 514))
        assertFalse("more than a graphics chip may hold", AvifTest.takes(4097, 1080))
        // Tiles that come to an odd size are no picture to a browser.
        assertEquals(listOf(1080, 1080, 514), listOf(1080, 1081, 515).map(AvifTest::even))
        assertTrue("whole(out, even(bitmap.width), even(bitmap.height))" in code("data/media/AvifTest.kt"))
    }

    @Test
    fun theRowSaysHowTheLastPhotoCameOut() {
        assertEquals(
            "Last photo made both ways: 412 KB as WebP, 298 KB as AVIF (28% smaller), 1.3 s longer to make",
            avifComparedWords(AvifCompared(kb(412), kb(298), 1_310)),
        )
        assertEquals(
            "Last photo made both ways: 1.5 MB as WebP, 1000 KB as AVIF (35% smaller), 0.2 s less to make",
            avifComparedWords(AvifCompared(kb(1536), kb(1000) - 1, -200)),
        )
        assertEquals(
            "Last photo made both ways: 200 KB as WebP, 220 KB as AVIF (10% larger, so the WebP was sent), 0.0 s longer to make",
            avifComparedWords(AvifCompared(kb(200), kb(220), 0)),
        )
        assertEquals(
            "Last photo made both ways: 200 KB as WebP, 200 KB as AVIF (no smaller, so the WebP was sent), 2.0 s longer to make",
            avifComparedWords(AvifCompared(kb(200), kb(200), 2_000)),
        )
        assertEquals(
            "Last photo made both ways: 200 KB as WebP, 200 KB as AVIF (hardly smaller), 2.0 s longer to make",
            avifComparedWords(AvifCompared(kb(200), kb(200) - 1, 2_000)),
        )
        assertEquals("Last photo made both ways: 412 KB as WebP. This phone couldn't make an AVIF of it", avifComparedWords(AvifCompared(kb(412), null, 20)))
        // Before one was sent, only what the switch does and what it costs; afterwards both.
        val before = avifTestWords(null)
        assertTrue("Mattermost's website shows an AVIF as a file, without a picture" in before)
        assertFalse("Last photo" in before)
        val c = AvifCompared(kb(412), kb(298), 1_310)
        assertEquals(before + ".\n" + avifComparedWords(c), avifTestWords(c))
    }

    @Test
    fun aPhotoNotMadeBothWaysLeavesTheLastOneStanding() {
        val c = AvifCompared(kb(412), kb(298), 1_310)
        AvifTest.sent(c)
        AvifTest.sent(null)
        assertEquals(c, AvifTest.last.value)
    }

    @Test
    fun itIsThereAndInEffectOnlyWhileTheServersAdminTriesItToo() {
        // The word of the server on screen, gone with the snapshot it came in.
        val plugin = code("plugins/villanet/VillaNetPlugin.kt")
        assertTrue("_triesAvif.value = s?.pictures?.avif == true && webpPhotosTaken(s)" in plugin.substringAfter("private fun show(s: VnSnapshot?, tag: String?) {").substringBefore("\n    }"))
        assertEquals("said in one place", 1, Regex("_triesAvif\\.value = ").findAll(plugin).count())
        assertEquals("and the snapshot changes only there", 1, Regex("_snapshot\\.value = ").findAll(plugin).count())
        assertTrue("val triesAvif: StateFlow<Boolean> get() = NOT_SAID" in code("plugins/PluginRegistry.kt"))
        val row = code("ui/settings/SettingsScreen.kt").substringAfter("if (avifTried()) {").substringBefore("\n                }")
        assertTrue("SwitchRow(\"Send photos as AVIF (test)\", avifTestWords(last), s.avifTest)" in row)
        // The choice is kept while the row is away, so sending asks for both.
        assertTrue("avif = container.settings.value.avifTest && container.plugins.triesAvif())" in code("ui/chat/Composer.kt"))
    }

    @Test
    fun onlyThatOneFileKnowsTheLibrary() {
        val users = main.walkTopDown().filter { it.extension == "kt" && "androidx.heifwriter" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("AvifTest.kt"), users)
        // And only the message box ever asks for an AVIF.
        val ask = main.walkTopDown().filter { it.extension == "kt" && "DrawnAs.WebpOrAvif" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("PhotoPlan.kt", "OutgoingMedia.kt", "AvifTest.kt"), ask)
        val choose = main.walkTopDown().filter { it.extension == "kt" && "photosDrawnAs(" in it.readText() }.map { it.name }.toSet()
        assertEquals(setOf("PhotoPlan.kt", "Composer.kt"), choose)
    }

    @Test
    fun theAvifIsTheBestAndroidMakesAndNeverOfAPhotoAtItsFullSize() {
        assertEquals(100, AvifTest.QUALITY)
        assertTrue("|| !smaller) return made\n            return orAvif(" in code("data/media/OutgoingMedia.kt"))
        // It is still softer than the WebP, and the row says so before anybody switches it on.
        assertTrue("Android makes it a little softer than the WebP" in avifTestWords(null))
        // The library writes sRGB and nothing wider, so a photo with more colours stays the WebP that has them.
        assertTrue("|| bitmap.colorSpace != ColorSpace.get(ColorSpace.Named.SRGB)) return null" in code("data/media/AvifTest.kt"))
        assertTrue("A photo in wide colours stays a WebP" in avifTestWords(null))
    }
}
