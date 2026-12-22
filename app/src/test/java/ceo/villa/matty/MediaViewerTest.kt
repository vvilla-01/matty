package ceo.villa.matty

import ceo.villa.matty.ui.components.viewerTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The full-screen viewer's bar says where you are among a post's photos and videos, never a file's name. */
class MediaViewerTest {
    @Test
    fun theTitleIsWhereYouAreAmongSeveralAndNothingForOne() {
        assertEquals("", viewerTitle(0, 1))
        assertEquals("1 of 3", viewerTitle(0, 3))
        assertEquals("2 of 5", viewerTitle(1, 5))
        assertEquals("5 of 5", viewerTitle(4, 5))
        // A page past either end (the pager settling as the list changes) stays within the count.
        assertEquals("5 of 5", viewerTitle(9, 5))
        assertEquals("1 of 5", viewerTitle(-1, 5))
    }

    @Test
    fun theFileNameIsNotShownButStillSavesAndDescribes() {
        val viewer = File("src/main/java/ceo/villa/matty/ui/components/MediaViewer.kt").readText()
        val bar = viewer.substringAfter("FloatingTopBar(").substringBefore("Pill {")
        assertTrue(bar.contains("viewerTitle(pager.currentPage, items.size),"))
        assertFalse(bar.contains("current.title"))
        assertFalse(bar.contains("subtitle"))
        // The download keeps the file's own name; TalkBack keeps the title as the picture's description.
        assertTrue(viewer.contains("nav.downloadAttachment(fileId, current.title.ifBlank { \"matty-file\" }, current.mime)"))
        assertEquals(2, Regex("contentDescription = item\\.title").findAll(viewer).count())
    }
}
