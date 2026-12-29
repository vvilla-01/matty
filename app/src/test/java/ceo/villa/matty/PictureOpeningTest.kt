package ceo.villa.matty

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.MediaItem
import ceo.villa.matty.ui.components.PictureSpots
import ceo.villa.matty.ui.components.drawable
import ceo.villa.matty.ui.components.pictureIn
import ceo.villa.matty.ui.components.zoomedIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A picture tapped in a message grows out of its place there to the full screen, and shrinks back into it. */
class PictureOpeningTest {
    private val tile = Rect(60f, 500f, 360f, 700f)

    private fun assertRect(expected: Rect, actual: Rect) {
        for ((e, a) in listOf(expected.left to actual.left, expected.top to actual.top, expected.right to actual.right, expected.bottom to actual.bottom)) assertEquals("$expected $actual", e, a, 0.01f)
    }

    @Test fun aPictureLiesInItsTileAsItIsDrawnThere() {
        assertRect(tile, pictureIn(Size(1500f, 1000f), tile))
        assertRect(Rect(160f, 500f, 260f, 700f), pictureIn(Size(500f, 1000f), tile))
        assertRect(Rect(60f, 550f, 360f, 650f), pictureIn(Size(3000f, 1000f), tile))
        assertRect(Rect(60f, 300f, 360f, 900f), pictureIn(Size(500f, 1000f), tile, cropped = true))
        assertRect(Rect(-90f, 500f, 510f, 700f), pictureIn(Size(3000f, 1000f), tile, cropped = true))
        // Smaller than its tile, it is drawn larger, as the image loader does.
        assertRect(tile, pictureIn(Size(30f, 20f), tile))
    }

    @Test fun aZoomedPictureLeavesFromWhereItWasLeft() {
        val page = Size(400f, 800f)
        val fits = pictureIn(Size(1000f, 1000f), Rect(Offset.Zero, page))
        assertRect(Rect(0f, 200f, 400f, 600f), fits)
        assertRect(fits, zoomedIn(fits, page, 1f, Offset.Zero))
        // Round the middle of the page, then moved: what the page itself does to it.
        assertRect(Rect(-200f, 0f, 600f, 800f), zoomedIn(fits, page, 2f, Offset.Zero))
        assertRect(Rect(-150f, -30f, 650f, 770f), zoomedIn(fits, page, 2f, Offset(50f, -30f)))
    }

    @Test fun aPictureOfNoSizeCannotBeDrawn() {
        assertTrue(drawable(Size(1f, 1f)))
        for (none in listOf(Size.Unspecified, Size.Zero, Size(10f, 0f), Size(Float.POSITIVE_INFINITY, 10f))) assertFalse("$none", drawable(none))
    }

    @Test fun onlyThePictureOnItsWayLeavesItsPlace() {
        val spots = PictureSpots()
        assertFalse(spots.lifted("a"))
        val away = mutableStateOf(false)
        spots.lift("a", away)
        assertFalse("still drawn there until it moves, or it would blink", spots.lifted("a"))
        away.value = true
        assertTrue(spots.lifted("a"))
        assertFalse("the others stay", spots.lifted("b"))
        // Swiped on to another, that one is put back instead, whichever is let go first.
        val other = mutableStateOf(true)
        spots.lift("b", other)
        spots.putDown(away)
        assertTrue(spots.lifted("b"))
        assertFalse(spots.lifted("a"))
        spots.putDown(other)
        assertFalse(spots.lifted("b"))
    }

    @Test fun aPicturesPlaceIsItsFileOrItsAddress() {
        assertEquals("f1", MediaItem("https://chat.example/api/v4/files/f1", false, "a.jpg", fileId = "f1").place)
        assertEquals("https://pics.example/a.gif", MediaItem("https://pics.example/a.gif", false, "").place)
    }

    /** What opens a message's pictures but knows no places (a preview, a test) opens them as before. */
    @Test fun withoutPlacesPicturesOpenAsTheyDid() {
        val opened = mutableListOf<String>()
        val actions = object : ChatActions {
            override fun openUser(userId: String) {}
            override fun openUsername(username: String) {}
            override fun openChannel(channelId: String) {}
            override fun openChannelByName(name: String) {}
            override fun openThread(rootId: String) {}
            override fun openUrl(url: String) {}
            override fun openMedia(url: String, isVideo: Boolean, title: String) { opened += "$url $isVideo $title" }
            override fun openFile(file: FileInfo) { opened += file.id }
            override fun search(terms: String) {}
            override fun openPlugin(pluginId: String, args: Map<String, String>) {}
            override fun messageUser(userId: String) {}
        }
        actions.openPicture("u", "t", PictureSpots())
        actions.openGallery(listOf(FileInfo(id = "a"), FileInfo(id = "b")), 1, PictureSpots())
        assertEquals(listOf("u false t", "b"), opened)
    }

    // ---- put together

    private fun source(name: String) = File("src/main/java/ceo/villa/matty/$name").readText()

    @Test fun thePageAPictureCameFromStaysBeneathIt() {
        val root = source("ui/MattyRoot.kt")
        val pages = root.indexOf("updateTransition(nav.openPage, ")
        val pictures = root.indexOf("AnimatedContent(pictures, transitionSpec = { EnterTransition.None togetherWith ExitTransition.None using null }")
        assertTrue("over the page, not in its place", pages in 1 until pictures)
        assertTrue("screen readers read only the pictures", root.contains("Box(if (pictures != null) Modifier.clearAndSetSemantics {} else Modifier) {"))
        val nav = source("ui/Navigator.kt")
        assertTrue(nav.contains("val page: Route? get() = stack.lastOrNull { it !is Route.Media }"))
        assertTrue(nav.contains("val openPage: OpenPage? get() = page?.let { pageButtons.with(it) }"))
        // Opened from elsewhere (the small player), they don't come out of the last message's places.
        assertTrue(nav.contains("fun placesOf(media: Route.Media): PictureSpots? = opened?.takeIf { it.first === media }?.second"))
        assertTrue(source("ui/FloatingBar.kt").contains("nav.push(Route.Media(played.items, played.index))"))
    }

    @Test fun theViewTakesBackAndTouchesForItself() {
        val viewer = source("ui/components/MediaViewer.kt")
        // The page beneath is still there: neither a touch nor the back button may reach it.
        assertTrue(viewer.contains(".pointerInput(Unit) {}.drawBehind { drawRect(Color.Black, alpha = open.value) }"))
        assertTrue(viewer.contains("BackHandler(enabled = staying) { nav.pop() }"))
        assertTrue("nor stays its keyboard up", viewer.contains("LaunchedEffect(Unit) { focus.clearFocus(); keyboard?.hide() }"))
        assertTrue("a second press doesn't close the page too", viewer.contains("fun leave() { if (staying) nav.pop() }"))
        assertTrue(viewer.contains("onBack = ::leave,"))
        // A video starts once it has arrived, and one handed to the small player doesn't go back into its message.
        assertTrue(viewer.contains("playing = onScreen && staying && !apart"))
        assertTrue(viewer.contains("hold)) { docked = true; leave() }"))
    }

    @Test fun everyPictureOfAMessageHasItsPlace() {
        val parts = source("ui/chat/MessageParts.kt")
        assertTrue(parts.contains("Box(modifier.pictureSpot(spots, f.id).clip("))
        assertTrue(parts.contains(".pictureSpot(spots, url, cropped = contentScale == ContentScale.Crop)"))
        assertEquals("a post's one, and its several", 2, Regex("actions\\.openGallery\\(media, (0|i), spots\\)").findAll(parts).count())
        assertTrue(parts.contains("actions.openPicture(url, alt, spots)"))
        assertFalse("none opens without it", parts.contains("actions.openMedia("))
        // A tile that has gone is no place to go back to: the list makes another message's out of it.
        assertTrue(parts.contains("PlaceWhileHere(spots, url)") && parts.contains("PlaceWhileHere(spots, f.id)"))
    }
}
