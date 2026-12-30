package ceo.villa.matty

import androidx.media3.common.Player
import ceo.villa.matty.ui.components.endListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A video that has ended shows its thumbnail, not its last picture, until it shows something else itself. */
class EndStillTest {
    private val heard = mutableListOf<Boolean>()
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private fun source(name: String) = File(main, name).readText()

    @Test
    fun aChatVideoShowsItFromItsEndUntilThePictureOfAnotherPlaceIsThere() {
        val listener = endListener(backToStart = false) { heard += it }
        listener.onIsPlayingChanged(true)
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        listener.onIsPlayingChanged(false)
        assertEquals(listOf(false, true), heard)
        // Play again, or a place on the bar: its last picture is still there while that loads.
        listener.onPlaybackStateChanged(Player.STATE_BUFFERING)
        assertEquals("not yet", listOf(false, true), heard)
        listener.onPlaybackStateChanged(Player.STATE_READY)
        assertEquals("paused there too", listOf(false, true, false), heard)
    }

    @Test
    fun aClipKeepsItWhileItWaitsAtItsStartAgain() {
        val listener = endListener(backToStart = true) { heard += it }
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        // It goes back by itself and is ready there, paused: still at its end for whoever watches.
        listener.onIsPlayingChanged(false)
        listener.onPlaybackStateChanged(Player.STATE_BUFFERING)
        listener.onPlaybackStateChanged(Player.STATE_READY)
        assertEquals(listOf(true), heard)
        listener.onIsPlayingChanged(true)
        assertEquals(listOf(true, false), heard)
    }

    @Test
    fun everyPlayerHasTheThumbnailToShow() {
        assertTrue("showEndStill(poster, ended)" in source("ui/components/Media.kt"))
        assertTrue("hold = hold, poster = item.poster)" in source("ui/components/MediaViewer.kt"))
        assertTrue("showEndStill(now.items[now.index].poster, ended)" in source("ui/components/VideoDock.kt"))
        assertTrue("poster = api.clipPicture(cl.id, cl.thumb)" in source("plugins/villanet/VillaNetClipsUi.kt"))
        assertTrue("poster = api.adminClipPicture(shown)" in source("plugins/villanet/ModerationClipsUi.kt"))
    }
}
