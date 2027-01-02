package ceo.villa.matty

import android.content.SharedPreferences
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.net.MediaShapes
import ceo.villa.matty.data.net.TILE_MOST_BYTES
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.data.net.VideoStills
import ceo.villa.matty.data.net.shownSize
import ceo.villa.matty.data.net.shownSizeOf
import ceo.villa.matty.ui.chat.TileBox
import ceo.villa.matty.ui.chat.fileShape
import ceo.villa.matty.ui.chat.mediaRows
import ceo.villa.matty.ui.chat.rowTileShapes
import ceo.villa.matty.ui.chat.shapeLearned
import ceo.villa.matty.ui.chat.tileShape
import ceo.villa.matty.ui.chat.tileShapeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.OkHttpClient
import java.io.File

/** Pictures and videos in the chat show whole, at their own shape, two to a row when a message has several. */
class MediaLayoutTest {
    private fun near(expected: Float, actual: Float, what: String = "") = assertEquals(what, expected, actual, 0.01f)
    private fun near(expected: TileBox, actual: TileBox) { near(expected.width, actual.width, "width"); near(expected.height, actual.height, "height") }

    @Test
    fun aTilesShapeIsTheFilesOwnClamped() {
        near(4f / 3f, tileShape(4000, 3000, isVideo = false, still = null, learned = null))
        near(3f, tileShape(4000, 500, isVideo = false, still = null, learned = null))
        near(0.4f, tileShape(500, 4000, isVideo = false, still = null, learned = null))
        // A phone screenshot fits exactly.
        near(1080f / 2400f, tileShape(1080, 2400, isVideo = false, still = null, learned = null))
        // Unknown: a video's still, else 16:9; a picture 4:3.
        near(16f / 9f, tileShape(0, 0, isVideo = true, still = null, learned = null))
        near(9f / 16f, tileShape(0, 0, isVideo = true, still = 9f / 16f, learned = null))
        near(4f / 3f, tileShape(0, 0, isVideo = false, still = null, learned = null))
        // A shape learned from the picture itself comes first; a nonsense one is ignored.
        near(0.75f, tileShape(4000, 3000, isVideo = false, still = null, learned = 0.75f))
        near(4f / 3f, tileShape(4000, 3000, isVideo = false, still = null, learned = Float.NaN))
        near(16f / 9f, tileShape(0, 0, isVideo = true, still = Float.POSITIVE_INFINITY, learned = null))
    }

    @Test
    fun aDecodedShapeIsLearnedOnlyWhenItIsReallyAnother() {
        // An upload whose stored size ignores its turn: 4000 x 3000 stored, upright 3000 x 4000.
        val own = fileShape(4000, 3000, isVideo = false)
        near(0.75f, shapeLearned(300, 400, own)!!)
        assertNull(shapeLearned(400, 300, own))
        assertNull(shapeLearned(410, 300, own))
        assertNull(shapeLearned(0, 300, own))
        // Against the file's own shape, not the clamped box: a panorama decoded as itself is no news.
        assertNull(shapeLearned(8000, 1000, fileShape(8000, 1000, isVideo = false)))
        // A picture with no size: against the default.
        near(1f, shapeLearned(500, 500, fileShape(0, 0, isVideo = false))!!)
    }

    @Test
    fun twoToARowFillingTheWidthAtOneHeight() {
        val boxes = mediaRows(listOf(4f / 3f, 4f / 3f), 300f)
        near(TileBox(148f, 111f), boxes[0])
        near(TileBox(148f, 111f), boxes[1])
        // Each tile as wide as its shape asks, one height.
        val mixed = mediaRows(listOf(16f / 9f, 0.75f), 300f)
        near(mixed[0].height, mixed[1].height)
        near(296f, mixed[0].width + mixed[1].width)
        near(16f / 9f, mixed[0].width / mixed[0].height)
        near(0.75f, mixed[1].width / mixed[1].height)
        // On a narrower column, the same at its width.
        val narrow = mediaRows(listOf(4f / 3f, 4f / 3f), 242f)
        near(238f, narrow[0].width + narrow[1].width)
    }

    @Test
    fun theRowsHeightIsClampedAndThePicturesFitInside() {
        // Very wide pictures: the row stays 90 high.
        val wide = mediaRows(listOf(3f, 3f), 300f)
        near(TileBox(148f, 90f), wide[0])
        near(TileBox(148f, 90f), wide[1])
        // Very tall ones: at most 260 high.
        val tall = mediaRows(listOf(0.4f, 0.4f), 300f)
        near(TileBox(148f, 260f), tall[0])
        // Beyond the clamp counts as the clamp.
        assertEquals(mediaRows(listOf(0.4f, 0.4f), 300f), mediaRows(listOf(0.05f, 0.1f), 300f))
    }

    @Test
    fun aTileIsNeverNarrowerThan80() {
        for (width in listOf(300f, 242f)) {
            val (a, b) = mediaRows(listOf(0.4f, 3f), width)
            near(TileBox(80f, 90f), a)
            near(TileBox(width - 4f - 80f, 90f), b)
            val (c, d) = mediaRows(listOf(3f, 0.4f), width)
            near(TileBox(width - 4f - 80f, 90f), c)
            near(TileBox(80f, 90f), d)
        }
        // Whatever the shapes, at any phone's width: no short side under 80, nothing wider than the column.
        val shapes = listOf(0.01f, 0.4f, 0.5f, 0.75f, 1f, 4f / 3f, 16f / 9f, 3f, 50f)
        for (width in listOf(242f, 260f, 282f, 300f)) for (x in shapes) for (y in shapes) for (z in shapes) {
            val boxes = mediaRows(listOf(x, y, z), width)
            assertEquals(3, boxes.size)
            boxes.forEach { assertTrue("$x $y $z at $width: $it", minOf(it.width, it.height) >= 80f - 0.01f) }
            assertTrue(boxes[0].width + 4f + boxes[1].width <= width + 0.01f)
            assertTrue(boxes[2].width <= width + 0.01f && boxes[2].height <= 260f + 0.01f)
        }
    }

    @Test
    fun anOddLastFileSitsAloneAtItsOwnShape() {
        val boxes = mediaRows(listOf(1f, 1f, 0.4f), 300f)
        assertEquals(3, boxes.size)
        near(TileBox(104f, 260f), boxes[2])
        near(TileBox(300f, 225f), mediaRows(listOf(1f, 1f, 4f / 3f), 300f)[2])
        near(TileBox(260f, 260f), mediaRows(listOf(1f, 1f, 1f), 300f)[2])
        near(TileBox(242f, 242f / 3f), mediaRows(listOf(1f, 1f, 3f), 242f)[2])
        // Unknown shapes come in as their defaults.
        val unknown = mediaRows(listOf(tileShape(0, 0, true, null, null), tileShape(0, 0, false, null, null)), 300f)
        near(16f / 9f, unknown[0].width / unknown[0].height)
        near(4f / 3f, unknown[1].width / unknown[1].height)
        assertTrue(mediaRows(emptyList(), 300f).isEmpty())
    }

    @Test
    fun theLayoutDependsOnlyOnItsInputs() {
        val shapes = listOf(0.75f, 16f / 9f, 1f, 3f, 0.4f)
        val first = mediaRows(shapes, 282f)
        mediaRows(listOf(1f, 1f), 300f)
        mediaRows(shapes, 242f)
        assertEquals(first, mediaRows(shapes, 282f))
        assertEquals(first, mediaRows(shapes.toMutableList(), 282f))
    }

    @Test
    fun learnedShapesAreAPlainBoundedMemory() {
        val shapes = MediaShapes()
        shapes.learn("f1", 0.75f)
        assertEquals(0.75f, shapes.shape("f1"))
        for (i in 0 until 450) shapes.learn("x$i", 1f)
        assertNull(shapes.shape("f1"))
        assertNull(shapes.shape("x49"))
        assertEquals(1f, shapes.shape("x50"))
        assertEquals(1f, shapes.shape("x449"))
        shapes.forget()
        assertNull(shapes.shape("x449"))
    }

    @Test
    fun aPictureTheServerMadeNoPreviewOfIsDrawnFromTheFile() {
        val client = MattermostClient("https://chat.example.test", "token", OkHttpClient())
        fun shows(f: FileInfo) = client.tilePictureUrl(f).removePrefix("https://chat.example.test/api/v4/files/")
        val avif = FileInfo("a", mimeType = "image/avif", size = 300_000)
        assertEquals("a", shows(avif))
        for (mime in listOf("image/heic", "image/webp", "image/JPEG", "image/png")) assertEquals(mime, "a", shows(avif.copy(mimeType = mime)))
        // What has a preview shows that, as ever, and so does what the phone can't draw or is too much to fetch for a tile.
        assertEquals("a/preview", shows(avif.copy(hasPreviewImage = true)))
        for (mime in listOf("image/svg+xml", "image/tiff", "image/vnd.adobe.photoshop", "")) assertEquals(mime, "a/preview", shows(avif.copy(mimeType = mime)))
        assertEquals("a", shows(avif.copy(size = TILE_MOST_BYTES)))
        assertEquals("a/preview", shows(avif.copy(size = TILE_MOST_BYTES + 1)))
        assertEquals("a length nobody gave", "a/preview", shows(avif.copy(size = 0)))
        // Of a WebP that moves there is no preview, though the server says so; it sends no miniature with one. Of a still one there is.
        val webp = avif.copy(mimeType = "image/webp", hasPreviewImage = true)
        assertEquals("a", shows(webp))
        assertEquals("a", shows(webp.copy(miniPreview = "", mimeType = "image/WebP")))
        assertEquals("a/preview", shows(webp.copy(miniPreview = "/9j/4AAQSkZJRgABAQAAAQ")))
        assertEquals("a/preview", shows(webp.copy(size = TILE_MOST_BYTES + 1)))
        assertEquals("a/preview", shows(webp.copy(mimeType = "image/png")))
        // It plays or stands still as a GIF does.
        assertTrue("f.isGif || f.movingWebp && f.tileFromFile -> remember(f.id, autoplay) { gifRequest(" in File("src/main/java/ceo/villa/matty/ui/chat/MessageParts.kt").readText())
        // The tile in a message and the chip of one being sent again.
        assertTrue("else -> repo.client.tilePictureUrl(f)" in File("src/main/java/ceo/villa/matty/ui/chat/MessageParts.kt").readText())
        assertTrue("Uri.parse(repo.client.tilePictureUrl(f))" in File("src/main/java/ceo/villa/matty/ui/chat/Unsent.kt").readText())
    }

    @Test
    fun aVideosStillIsKeptAsAWebpApartFromTheJpegsOfOlderVersions() {
        assertEquals("video-still-webp:v1", VideoStills.cacheKey(VideoStill("v1", "https://chat.example.test/api/v4/files/v1")))
        val code = File("src/main/java/ceo/villa/matty/data/net/VideoStills.kt").readText()
        assertTrue("frame.compress(Bitmap.CompressFormat.WEBP_LOSSY, STILL_QUALITY, outputStream())" in code)
        assertTrue("ImageSource(snap.data, cache.fileSystem, key, snap), \"image/webp\", DataSource.DISK)" in code)
        assertFalse("image/jpeg" in code)
    }

    @Test
    fun aFilesTileTakesTheLearnedShapeThenItsSizeThenItsStillThenTheDefault() {
        val learned = MediaShapes()
        val stills = mapOf("v-sized" to 9f / 16f, "v-bare" to 9f / 16f, "p-bare" to 0.5f)
        val still = { id: String -> stills[id] }
        val photo = FileInfo("p-sized", mimeType = "image/jpeg", width = 4000, height = 3000)
        val video = FileInfo("v-sized", mimeType = "video/mp4", width = 1920, height = 1080)
        val bareVideo = FileInfo("v-bare", mimeType = "video/mp4")
        val barePhoto = FileInfo("p-bare", mimeType = "image/png")
        // Nothing learned: the file's own size, else (a video) its still, else the default.
        near(4f / 3f, tileShapeOf(photo, learned, still))
        near(16f / 9f, tileShapeOf(video, learned, still))
        near(9f / 16f, tileShapeOf(bareVideo, learned, still))
        near(16f / 9f, tileShapeOf(FileInfo("v-none", mimeType = "video/mp4"), learned, still))
        near(4f / 3f, tileShapeOf(barePhoto, learned, still))
        // A shape learned from the picture itself comes before all of them.
        learned.learn("p-sized", 0.75f)
        learned.learn("v-sized", 1f)
        learned.learn("v-bare", 2f)
        learned.learn("p-bare", 1.5f)
        near(0.75f, tileShapeOf(photo, learned, still))
        near(1f, tileShapeOf(video, learned, still))
        near(2f, tileShapeOf(bareVideo, learned, still))
        near(1.5f, tileShapeOf(barePhoto, learned, still))
        // The first shape learned stays: a later decode at another scale changes nothing.
        learned.learn("p-sized", 10f)
        near(0.75f, tileShapeOf(photo, learned, still))
        // Within the limits, like any other shape.
        learned.learn("p-wide", 10f)
        near(3f, tileShapeOf(FileInfo("p-wide", mimeType = "image/png", width = 100, height = 100), learned, still))
    }

    // ---- learning a shape: first wins, and it can be watched ----

    /** The phone's settings, in memory. */
    private class MapPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()
        override fun getAll(): Map<String, *> = values
        override fun getString(key: String?, defValue: String?) = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = values[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int) = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = values[key] as? Boolean ?: defValue
        override fun contains(key: String?) = key in values
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?) = apply { values[key!!] = value }
            override fun putStringSet(key: String?, value: MutableSet<String>?) = apply { values[key!!] = value }
            override fun putInt(key: String?, value: Int) = apply { values[key!!] = value }
            override fun putLong(key: String?, value: Long) = apply { values[key!!] = value }
            override fun putFloat(key: String?, value: Float) = apply { values[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { values[key!!] = value }
            override fun remove(key: String?) = apply { values.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() {}
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private fun stills(prefs: SharedPreferences = MapPrefs()) = VideoStills({ OkHttpClient() }, prefs)

    @Test
    fun aPicturesFirstShapeWinsAndIsSeenOnce() {
        val shapes = MediaShapes()
        val seen = shapes.version.value
        // An upload measured before it was sent: exact.
        assertTrue(shapes.learn("f1", 3024f / 4032f))
        assertEquals(seen + 1, shapes.version.value)
        // The decoded preview, scaled and rounded, comes later: it changes nothing, and nobody is told.
        assertFalse(shapes.learn("f1", 300f / 401f))
        assertEquals(3024f / 4032f, shapes.shape("f1"))
        assertEquals(seen + 1, shapes.version.value)
        // Nonsense is never learned, so it can't block the real shape.
        assertFalse(shapes.learn("f2", Float.NaN))
        assertFalse(shapes.learn("f2", 0f))
        assertFalse(shapes.learn("f2", Float.POSITIVE_INFINITY))
        assertNull(shapes.shape("f2"))
        assertTrue(shapes.learn("f2", 2f))
        // A wipe is news too: tiles go back to what they know without it.
        val before = shapes.version.value
        shapes.forget()
        assertTrue(shapes.version.value > before)
        assertNull(shapes.shape("f1"))
    }

    @Test
    fun aVideosFirstShapeWinsIsKeptAcrossLaunchesAndIsSeenOnce() {
        val prefs = MapPrefs()
        val stills = stills(prefs)
        val seen = stills.version.value
        assertFalse(stills.known("v1"))
        // Measured exactly (an upload, or its header read ahead): 1080 x 1920 as shown.
        assertTrue(stills.learn("v1", 1080, 1920))
        assertEquals(seen + 1, stills.version.value)
        assertTrue(stills.known("v1"))
        // A still taken later, scaled to at most 960 and rounded, never replaces it.
        assertFalse(stills.learn("v1", 541, 960))
        assertEquals(1080f / 1920f, stills.aspect("v1"))
        assertEquals(seen + 1, stills.version.value)
        // No size is no shape.
        assertFalse(stills.learn("v2", 0, 1080))
        assertFalse(stills.known("v2"))
        // Kept on the phone, as video shapes always were.
        assertEquals(1080f / 1920f, stills(prefs).aspect("v1"))
        val before = stills.version.value
        stills.forget()
        assertTrue(stills.version.value > before)
        assertNull(stills(prefs).aspect("v1"))
    }

    @Test
    fun aVideosShapeIsTheWayItIsShown() {
        assertEquals(1920 to 1080, shownSize(1920, 1080, 0))
        assertEquals(1080 to 1920, shownSize(1920, 1080, 90))
        assertEquals(1920 to 1080, shownSize(1920, 1080, 180))
        assertEquals(1080 to 1920, shownSize(1920, 1080, 270))
        assertEquals(1080 to 1920, shownSize(1920, 1080, -90))
        assertEquals(1080 to 1920, shownSize(1920, 1080, 450))
        assertNull(shownSize(0, 1080, 90))
        assertNull(shownSize(1920, 0, 0))
        assertNull(shownSize(-1, 1080, 0))
        // As MediaMetadataRetriever answers it: strings, any of them missing.
        assertEquals(1080 to 1920, shownSizeOf("1920", "1080", "90"))
        assertEquals(1920 to 1080, shownSizeOf("1920", "1080", null))
        assertNull(shownSizeOf(null, "1080", "0"))
        assertNull(shownSizeOf("wide", "1080", "0"))
    }

    /**
     * What one file's tile is drawn at as the stores learn, one event after another: the guess,
     * then the first shape learned, then nothing more whatever is learned after it.
     */
    private fun tileShapesOver(file: FileInfo, shapes: MediaShapes, stills: VideoStills, events: List<() -> Unit>): List<Float> {
        val drawn = arrayListOf(tileShapeOf(file, shapes, stills::aspect))
        events.forEach { it(); drawn += tileShapeOf(file, shapes, stills::aspect) }
        return drawn
    }

    private fun resizes(drawn: List<Float>) = drawn.zipWithNext().count { (a, b) -> a != b }

    @Test
    fun aTileChangesSizeAtMostOnceFromTheGuessToTheLearnedShape() {
        // Somebody else's video, first seen: 16:9, then the header read ahead, then the still, then a second still.
        run {
            val shapes = MediaShapes(); val stills = stills()
            val video = FileInfo("v", mimeType = "video/mp4")
            val drawn = tileShapesOver(video, shapes, stills, listOf(
                { stills.learn("v", 1080, 1920) }, { stills.learn("v", 540, 961) }, { stills.learn("v", 541, 960) },
            ))
            near(16f / 9f, drawn.first())
            near(1080f / 1920f, drawn.last())
            assertEquals(drawn.toString(), 1, resizes(drawn))
        }
        // A picture whose stored size ignores its turn: the stored shape, then the decoded one, then a decode at another scale.
        run {
            val shapes = MediaShapes(); val stills = stills()
            val photo = FileInfo("p", mimeType = "image/jpeg", width = 4032, height = 3024)
            val drawn = tileShapesOver(photo, shapes, stills, listOf(
                { shapes.learn("p", 300f / 400f) }, { shapes.learn("p", 299f / 400f) }, { shapes.learn("p", 3024f / 4032f) },
            ))
            near(4032f / 3024f, drawn.first())
            near(0.75f, drawn.last())
            assertEquals(drawn.toString(), 1, resizes(drawn))
        }
        // An upload measured before it was sent: right from the first draw, never resized.
        run {
            val shapes = MediaShapes(); val stills = stills()
            stills.learn("mine", 1080, 1920)
            val drawn = tileShapesOver(FileInfo("mine", mimeType = "video/mp4"), shapes, stills, listOf({ stills.learn("mine", 539, 960) }))
            assertEquals(drawn.toString(), 0, resizes(drawn))
        }
        // Other files learning their shapes don't move this one.
        run {
            val shapes = MediaShapes(); val stills = stills()
            val video = FileInfo("v", mimeType = "video/mp4")
            val drawn = tileShapesOver(video, shapes, stills, listOf({ stills.learn("w", 1, 2) }, { shapes.learn("x", 3f) }))
            assertEquals(0, resizes(drawn))
        }
    }

    /** A post's tile boxes in a 300 dp column as the stores learn, one event after another. */
    private fun boxesOver(files: List<FileInfo>, shapes: MediaShapes, stills: VideoStills, events: List<() -> Unit>): List<List<TileBox>> {
        val drawn = arrayListOf(mediaRows(rowTileShapes(files, shapes, stills::aspect, stills::known), 300f))
        events.forEach { it(); drawn += mediaRows(rowTileShapes(files, shapes, stills::aspect, stills::known), 300f) }
        return drawn
    }

    /** How many times row [row] (two tiles) changed its boxes. */
    private fun rowResizes(drawn: List<List<TileBox>>, row: Int) = drawn.map { it.subList(2 * row, minOf(2 * row + 2, it.size)) }.zipWithNext().count { (a, b) -> a != b }

    @Test
    fun aRowChangesSizeAtMostOnceAsItsFilesShapesArriveOneByOne() {
        // Two videos the server gave no size, then a third alone: each shape arrives on its own, then stills at another scale.
        val shapes = MediaShapes(); val stills = stills()
        val files = listOf(FileInfo("a", mimeType = "video/mp4"), FileInfo("b", mimeType = "video/mp4"), FileInfo("c", mimeType = "video/mp4"))
        val drawn = boxesOver(files, shapes, stills, listOf(
            { stills.learn("a", 1080, 1920) }, { stills.learn("c", 1080, 1920) }, { stills.learn("b", 1080, 1920) },
            { stills.learn("a", 540, 960) }, { stills.learn("b", 541, 960) },
        ))
        assertEquals(drawn.toString(), 1, rowResizes(drawn, 0))
        assertEquals(drawn.toString(), 1, rowResizes(drawn, 1))
        // The row kept its guess while only one of its files was known, and ends at both real shapes.
        assertEquals(drawn[0].subList(0, 2), drawn[1].subList(0, 2))
        assertEquals(mediaRows(listOf(9f / 16f, 9f / 16f, 9f / 16f), 300f), drawn.last())
        // The lone file took its shape as soon as it arrived.
        assertEquals(drawn.last()[2], drawn[2][2])
        // A picture with a stored size beside a video learned later: the row changes once, when the video's shape comes.
        run {
            val shapes2 = MediaShapes(); val stills2 = stills()
            val row = listOf(FileInfo("p", mimeType = "image/jpeg", width = 4000, height = 3000), FileInfo("v", mimeType = "video/mp4"))
            val drawn2 = boxesOver(row, shapes2, stills2, listOf({ shapes2.learn("v", 0.5f) }, { stills2.learn("v", 1080, 1920) }))
            assertEquals(drawn2.toString(), 1, rowResizes(drawn2, 0))
        }
        // Known from the start (a stored size, an upload measured before it was sent): right at once, never resized.
        run {
            val shapes3 = MediaShapes(); val stills3 = stills()
            stills3.learn("mine", 1080, 1920)
            val row = listOf(FileInfo("p", mimeType = "image/jpeg", width = 3000, height = 4000), FileInfo("mine", mimeType = "video/mp4"))
            val drawn3 = boxesOver(row, shapes3, stills3, listOf({ stills3.learn("mine", 539, 960) }))
            assertEquals(drawn3.toString(), 0, rowResizes(drawn3, 0))
            assertEquals(mediaRows(listOf(0.75f, 1080f / 1920f), 300f), drawn3.first())
        }
    }

    @Test
    fun aRowTakesItsShapesOnceNothingMoreWillBeLearnedAboutItsFiles() {
        val portrait = 1080f / 1920f
        // A video no still can be had from (given up on, kept across launches) beside a portrait video learned since.
        run {
            val shapes = MediaShapes(); val stills = stills(MapPrefs().apply { values["video_no_still"] = "w" })
            stills.learn("p", 1080, 1920)
            val row = listOf(FileInfo("w", mimeType = "video/webm"), FileInfo("p", mimeType = "video/mp4"))
            assertEquals(listOf(16f / 9f, portrait), rowTileShapes(row, shapes, stills::aspect, stills::known))
        }
        // Given up on while the row is on screen: the stills' memory says so, and the row changes once.
        run {
            val shapes = MediaShapes(); val stills = stills()
            val row = listOf(FileInfo("w", mimeType = "video/webm"), FileInfo("p", mimeType = "video/mp4"))
            val seen = stills.version.value
            val drawn = boxesOver(row, shapes, stills, listOf({ stills.learn("p", 1080, 1920); Unit }, { stills.giveUpOn("w") }, { stills.giveUpOn("w") }))
            assertEquals(seen + 2, stills.version.value)
            assertEquals(drawn.toString(), 1, rowResizes(drawn, 0))
            assertEquals(mediaRows(listOf(16f / 9f, portrait), 300f), drawn.last())
        }
        // A picture with no stored size whose decode is just 4:3 (no shape learned from it) beside a portrait video.
        run {
            val shapes = MediaShapes(); val stills = stills()
            val row = listOf(FileInfo("q", mimeType = "image/heic"), FileInfo("p", mimeType = "video/mp4"))
            val decode = { shapes.decoded("q", shapeLearned(4032, 3024, fileShape(0, 0, isVideo = false))) }
            val seen = shapes.version.value
            val drawn = boxesOver(row, shapes, stills, listOf({ stills.learn("p", 1080, 1920); Unit }, decode, decode))
            assertNull(shapes.shape("q"))
            assertTrue(shapes.known("q"))
            assertEquals(seen + 1, shapes.version.value)
            assertEquals(drawn.toString(), 1, rowResizes(drawn, 0))
            assertEquals(mediaRows(listOf(4f / 3f, portrait), 300f), drawn.last())
            // A decode that finds another shape learns it.
            shapes.decoded("r", shapeLearned(3024, 4032, fileShape(0, 0, isVideo = false)))
            near(0.75f, shapes.shape("r")!!)
            // In memory only, bounded, and wiped with the rest.
            for (i in 0 until 2100) shapes.decoded("d$i", null)
            assertFalse(shapes.known("d0"))
            assertTrue(shapes.known("d2099"))
            shapes.forget()
            assertFalse(shapes.known("q"))
            assertFalse(shapes.known("d2099"))
        }
        // Your own picture the server gave no size, its shape kept when it was sent, not decoded yet,
        // beside a video with its still: right at once, and its decode later changes nothing.
        run {
            val shapes = MediaShapes(); val stills = stills()
            stills.learn("p", 1080, 1920)
            shapes.learn("q", 0.75f)
            val row = listOf(FileInfo("q", mimeType = "image/jpeg"), FileInfo("p", mimeType = "video/mp4"))
            assertEquals(listOf(0.75f, portrait), rowTileShapes(row, shapes, stills::aspect, stills::known))
            val drawn = boxesOver(row, shapes, stills, listOf({ shapes.decoded("q", shapeLearned(3024, 4032, fileShape(0, 0, isVideo = false))) }))
            assertEquals(drawn.toString(), 0, rowResizes(drawn, 0))
            assertEquals(mediaRows(listOf(0.75f, portrait), 300f), drawn.first())
        }
        // Not yet decoded, and no still yet: the row keeps its guess.
        run {
            val shapes = MediaShapes(); val stills = stills()
            stills.learn("p", 1080, 1920)
            val row = listOf(FileInfo("q", mimeType = "image/heic"), FileInfo("p", mimeType = "video/mp4"))
            assertEquals(listOf(4f / 3f, 16f / 9f), rowTileShapes(row, shapes, stills::aspect, stills::known))
        }
    }

    // ---- how it is drawn ----

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun code(file: String) = File(main, file).readText().lines().map { it.trim() }
        .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    @Test
    fun thePicturesMemoryCanBeWatchedButIsNeverKeptOnDisk() {
        val src = code("data/net/MediaShapes.kt").joinToString("\n")
        assertTrue(src.contains("LinkedHashMap<String, Float>()"))
        assertTrue(src.contains("synchronized(shapes)"))
        assertTrue(src.contains("val version: StateFlow<Int>"))
        for (word in listOf("mutableState", "SnapshotState", "androidx.compose", "SharedPreferences", "File(", "prefs", "Context")) assertFalse(word, src.contains(word))
        val app = code("MattyApp.kt")
        val wipe = app.indexOf("videoStills.forget()")
        assertTrue(wipe > 0)
        assertEquals("mediaShapes.forget()", app[wipe + 1])
    }

    @Test
    fun chatTilesShowThePictureWhole() {
        val parts = code("ui/chat/MessageParts.kt")
        val tile = parts.subList(parts.indexOfFirst { it.startsWith("private fun MediaTile(") }, parts.indexOfFirst { it.startsWith("fun FileCard(") })
        assertFalse(tile.any { it.contains("ContentScale.Crop") })
        assertTrue(tile.any { it.contains("contentScale = ContentScale.Fit") })
        assertTrue(tile.any { it.contains("Image(mini, null, contentScale = ContentScale.FillBounds") })
        assertTrue(tile.any { it.contains("shapeLearned(") })
        // A video the server gave no size learns its shape in the videos' memory, never from a still a second time.
        assertTrue(tile.contains("if (f.isVideo && (f.width <= 0 || f.height <= 0)) {"))
        assertTrue(tile.contains("if (model !is ceo.villa.matty.data.net.VideoStill) stills.learn(f.id, image.width, image.height)"))
        // The shapes learned are read as state: a tile takes its real shape when it arrives.
        assertTrue(parts.contains("val shapesLearned by container.mediaShapes.version.collectAsState()"))
        assertTrue(parts.contains("val stillsLearned by container.videoStills.version.collectAsState()"))
        assertTrue(parts.any { it.contains("remember(media.map { it.id }, width, shapesLearned, stillsLearned) {") })
        assertTrue(parts.any { it.contains("mediaRows(rowTileShapes(media, container.mediaShapes, container.videoStills::aspect, container.videoStills::known), width.value)") })
        // Every decode of a picture is kept, so its row knows when nothing more is coming for it.
        assertTrue(tile.contains("shapes.decoded(f.id, shapeLearned(image.width, image.height, fileShape(f.width, f.height, f.isVideo)))"))
        assertTrue(code("data/net/VideoStills.kt").contains("if (frame == null) { giveUpOn(data.fileId); throw IOException(\"No still for this video\") }"))
        assertTrue(parts.contains("val shape = remember(f.id, shapesLearned, stillsLearned) { tileShapeOf(f, container.mediaShapes, container.videoStills::aspect) }"))
        assertEquals(1, parts.count { it.contains("tileShapeOf(") })
        assertTrue(parts.any { it.contains("val width = min(300.dp, maxWidth)") })
        // In a short animation, a lone tile and the rows' tiles alike.
        assertTrue(parts.contains("private const val TILE_RESIZE_MS = 200"))
        assertTrue(parts.contains("val shown by animateFloatAsState(shape, tween(TILE_RESIZE_MS), label = \"tileShape\")"))
        assertTrue(parts.any { it.contains("Modifier.widthIn(max = 300.dp).heightIn(max = 380.dp).aspectRatio(shown, matchHeightConstraintsFirst = shown < 1f)") })
        assertTrue(parts.contains("val tileWidth by animateFloatAsState(boxes[i].width, tween(TILE_RESIZE_MS), label = \"tileWidth\")"))
        assertTrue(parts.contains("val tileHeight by animateFloatAsState(boxes[i].height, tween(TILE_RESIZE_MS), label = \"tileHeight\")"))
        assertTrue(parts.any { it.contains("MediaTile(media[i], Modifier.size(tileWidth.dp, tileHeight.dp), spots)") })
        // Other pictures Fit by default; only the link card's thumbnail asks for Crop.
        assertTrue(parts.any { it.startsWith("fun PostMediaImage(") && it.contains("contentScale: ContentScale = ContentScale.Fit") })
        assertEquals(1, parts.count { it.contains("PostMediaImage(") && it.contains("ContentScale.Crop") })
    }

    @Test
    fun measuringAVideoReadsItsHeaderNeverAFrame() {
        val stills = code("data/net/VideoStills.kt")
        val read = stills.subList(stills.indexOfFirst { it.startsWith("private fun readSize(") }, stills.indexOfFirst { it.startsWith("inner class FetcherFactory") })
        assertTrue(read.any { it.contains("MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION") })
        for (frame in listOf("FrameAtTime", "frameAtTime", "getFrameAt", "ImageAtIndex", "Bitmap")) assertFalse(frame, read.any { it.contains(frame) })
        // At most 2 MiB of it, through the same client, rules and gate as a still; a read cut short teaches nothing.
        assertTrue(stills.contains("val source = HttpRangeSource(http(), still.url, MEASURE_BUDGET)"))
        assertTrue(stills.contains("private const val MEASURE_BUDGET = 2L * 1024 * 1024"))
        assertTrue(stills.contains("if (nothingToMeasure(still.fileId) || !TransportPolicy.isAllowed(still.url)) return"))
        assertTrue(stills.contains("val work = async(Dispatchers.IO) { readSize(source).let { measuredOf(it, source.interrupted, source.starved) } }"))
        assertTrue(stills.contains("budget = minOf(budget, MATROSKA_BUDGET)"))
    }

    @Test
    fun theWordsSayIt() {
        val root = main.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile
        val features = File(root, "docs/FEATURES.md").readText().replace(Regex("\\s+"), " ")
        assertTrue(features.contains("Pictures and videos show whole, at their own shape, two to a row when a message has several."))
    }
}
