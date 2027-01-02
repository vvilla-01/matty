package ceo.villa.matty

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import ceo.villa.matty.ui.chat.PICTURE_TYPES
import ceo.villa.matty.ui.chat.PicturePasteMenu
import ceo.villa.matty.ui.chat.copyUpTo
import ceo.villa.matty.ui.chat.holdsPicture
import ceo.villa.matty.ui.chat.pastesPicture
import ceo.villa.matty.ui.chat.tooBigHere
import ceo.villa.matty.ui.chat.tooManyFiles
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

/** A picture from the keyboard or the clipboard becomes an attachment, within what the server takes. */
class PastePicturesTest {
    @Test fun onlyAPictureIsOffered() {
        assertTrue(holdsPicture(listOf("image/png")))
        assertTrue(holdsPicture(listOf("text/uri-list", "image/gif")))
        assertFalse(holdsPicture(listOf("text/plain", "text/html")))
        assertFalse(holdsPicture(emptyList()))
    }

    @Test fun wordsCopiedWithAPictureArePastedAsWords() {
        assertTrue(pastesPicture(listOf("image/png")))
        assertTrue("a browser's Copy image", pastesPicture(listOf("text/html", "image/png")))
        assertFalse(pastesPicture(listOf("text/plain", "image/png")))
        assertFalse(pastesPicture(listOf("text/plain")))
    }

    @Test fun theKeyboardIsToldOfPicturesOnly() {
        assertTrue("image/gif" in PICTURE_TYPES && "image/png" in PICTURE_TYPES)
        assertTrue(PICTURE_TYPES.all { it.startsWith("image/") })
    }

    @Test fun aCopyStopsAtTheServersLimit() {
        val bytes = ByteArray(200_000) { it.toByte() }
        val whole = ByteArrayOutputStream()
        assertTrue(copyUpTo(ByteArrayInputStream(bytes), whole, 200_000))
        assertArrayEquals(bytes, whole.toByteArray())
        val part = ByteArrayOutputStream()
        assertFalse(copyUpTo(ByteArrayInputStream(bytes), part, 199_999))
        assertTrue(part.size() <= 199_999)
    }

    @Test fun theLimitsAreExplained() {
        assertEquals("A message can have 10 files, so one more wasn't added.", tooManyFiles(1))
        assertEquals("A message can have 10 files, so 3 more weren't added.", tooManyFiles(3))
        assertEquals("beach.png is too big. This server takes files of up to 50 MB.", tooBigHere("beach.png", 50L shl 20))
    }

    /** The phone's own menu, with what it was last given. */
    private class PhoneMenu : TextToolbar {
        override var status = TextToolbarStatus.Hidden
        var shown = 0
        var closed = 0
        var paste: (() -> Unit)? = null
        override fun hide() { status = TextToolbarStatus.Hidden; closed++ }
        override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
            status = TextToolbarStatus.Shown; shown++; paste = onPasteRequested
        }
    }

    private var copied = listOf("image/png")
    private val done = mutableListOf<String>()
    private val phone = PhoneMenu()
    private var pressedFor = false
    private val menu = PicturePasteMenu(phone, { copied }, { done += "deselected" }, { pressedFor }) { done += "picture" }

    /** As the field asks for its menu: Copy is only there with words selected, Select all only with words that aren't. */
    private fun ask(selected: Boolean, more: Boolean = false) = menu.showMenu(Rect.Zero, if (selected) ({}) else null, { done += "words" }, null, if (more) ({}) else null)

    /** As the field closes its menu: only one that is there. */
    private fun close() { if (menu.status == TextToolbarStatus.Shown) menu.hide() }

    @Test fun theMenuClosesAfterAPastedPictureAndStaysClosed() {
        ask(selected = true)
        phone.paste!!()
        assertEquals("the words are let go", listOf("picture", "deselected"), done)
        assertEquals(1, phone.closed)
        // The field's text is still the same, so it asks again by itself.
        ask(selected = false)
        assertEquals("not shown again", 1, phone.shown)
        // The next touch closes the field's menu first, then asks for a new one.
        close()
        ask(selected = true)
        assertEquals(2, phone.shown)
        assertEquals(TextToolbarStatus.Shown, menu.status)
    }

    @Test fun theMenuStaysClosedOverAnEmptyBoxToo() {
        ask(selected = false)
        phone.paste!!()
        assertEquals("nothing was selected", listOf("picture"), done)
        assertEquals(1, phone.closed)
        ask(selected = false)
        assertEquals("not shown again", 1, phone.shown)
        close()
        ask(selected = false)
        assertEquals(2, phone.shown)
    }

    @Test fun aTapOnTheCursorsHandleStillBringsTheMenu() {
        ask(selected = false, more = true)
        phone.paste!!()
        assertEquals(listOf("picture"), done)
        assertEquals(1, phone.closed)
        ask(selected = false, more = true)
        assertEquals(2, phone.shown)
    }

    @Test fun aScreenReadersLongPressBringsTheMenuAgain() {
        pressedFor = true
        for (selected in listOf(false, true)) {
            ask(selected)
            phone.paste!!()
            assertEquals("closed by the paste", TextToolbarStatus.Hidden, phone.status)
            val before = phone.shown
            // The field is told of the long press itself: it asks without having closed anything.
            ask(selected)
            assertEquals(before + 1, phone.shown)
            close()
        }
        assertEquals(listOf("picture", "picture", "deselected"), done)
    }

    @Test fun aPasteOfWordsIsLeftToTheField() {
        copied = listOf("text/plain")
        ask(selected = true)
        phone.paste!!()
        assertEquals(listOf("words"), done)
        assertEquals(0, phone.closed)
        ask(selected = true)
        assertEquals(2, phone.shown)
    }

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private val composer = File(main, "ui/chat/Composer.kt").readText()

    @Test fun everyWayOfPickingIsHeldToTenFilesAndToTheServersSize() {
        val start = composer.substringAfter("fun startUploads(").substringBefore("fun pastePictures(")
        val counted = start.indexOf(">= FILES_PER_MESSAGE")
        assertTrue("counted right before it is added", counted > 0 && start.indexOf("chips += up") in counted..(counted + 200))
        val size = start.indexOf("sending > limit")
        assertTrue("before it is uploaded for nothing", size > 0 && size < start.indexOf("repo.client.uploadFile("))
        for (way in listOf("PickedFrom.PhotosAndVideos)", "PickedFrom.Files)", "PickedFrom.Share)")) assertTrue(way, way in composer)
        assertTrue("startUploads(taken.uris" in composer.substringAfter("fun pastePictures("))
    }

    @Test fun aPastedPictureIsCopiedAtOnceAndTheCopyGoesWithItsChip() {
        assertTrue("PictureInput(clipboard, { pastePictures(it) }, deselect = { value = value.copy(selection = TextRange(value.selection.max)) })" in composer)
        assertTrue("\"Paste picture\"" in composer)
        assertTrue("PastedPictures.forget()" in composer.substringAfter("fun forgetUploads()").substringBefore("internal fun holds"))
        assertTrue("PastedPictures.tidy()" in composer.substringAfter("fun send() {").substringBefore("/** A line break at the cursor"))
        assertTrue("uploads.remove(up); PastedPictures.tidy()" in composer)
        val file = File(main, "ui/chat/PastePictures.kt").readText()
        val take = file.substringAfter("suspend fun take(").substringBefore("/** [uris] have their chips")
        assertTrue("what was lent is given back however it went", take.indexOf("finally") < take.indexOf("picture.release()"))
        assertTrue("only what an app hands over, never a path", "it.scheme == \"content\"" in file)
    }
}
