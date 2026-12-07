package ceo.villa.matty

import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.net.MediaShapes
import ceo.villa.matty.ui.chat.TileBox
import ceo.villa.matty.ui.chat.fileShape
import ceo.villa.matty.ui.chat.mediaRows
import ceo.villa.matty.ui.chat.shapeLearned
import ceo.villa.matty.ui.chat.tileShape
import ceo.villa.matty.ui.chat.tileShapeOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
        // Within the limits, like any other shape.
        learned.learn("p-sized", 10f)
        near(3f, tileShapeOf(photo, learned, still))
    }

    // ---- how it is drawn ----

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun code(file: String) = File(main, file).readText().lines().map { it.trim() }
        .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    @Test
    fun theMemoryIsNeitherComposeStateNorKeptOnDisk() {
        val src = code("data/net/MediaShapes.kt").joinToString("\n")
        assertTrue(src.contains("LinkedHashMap<String, Float>()"))
        assertTrue(src.contains("synchronized(shapes)"))
        for (word in listOf("mutableState", "SnapshotState", "androidx.compose", "StateFlow", "SharedPreferences", "File(", "prefs")) assertFalse(word, src.contains(word))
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
        // Every tile's size is fixed once, from what is known when the message is first drawn.
        assertTrue(parts.any { it.contains("remember(media.map { it.id }, width) {") })
        assertTrue(parts.any { it.contains("mediaRows(media.map { tileShapeOf(it, container.mediaShapes, container.videoStills::aspect) }, width.value)") })
        // A lone tile too, and from the shapes learned so far.
        assertTrue(parts.contains("val shape = remember(f.id) { tileShapeOf(f, container.mediaShapes, container.videoStills::aspect) }"))
        assertEquals(2, parts.count { it.contains("tileShapeOf(") })
        assertTrue(parts.any { it.contains("val width = min(300.dp, maxWidth)") })
        assertTrue(parts.any { it.contains("Modifier.widthIn(max = 300.dp).heightIn(max = 380.dp).aspectRatio(shape, matchHeightConstraintsFirst = shape < 1f)") })
        // Other pictures Fit by default; only the link card's thumbnail asks for Crop.
        assertTrue(parts.any { it.startsWith("fun PostMediaImage(") && it.contains("contentScale: ContentScale = ContentScale.Fit") })
        assertEquals(1, parts.count { it.contains("PostMediaImage(") && it.contains("ContentScale.Crop") })
    }

    @Test
    fun theWordsSayIt() {
        val root = main.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile.parentFile
        val features = File(root, "docs/FEATURES.md").readText().replace(Regex("\\s+"), " ")
        assertTrue(features.contains("Pictures and videos show whole, at their own shape, two to a row when a message has several."))
    }
}
