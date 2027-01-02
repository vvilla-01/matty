package ceo.villa.matty

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import ceo.villa.matty.plugins.villanet.VnClip
import ceo.villa.matty.plugins.villanet.clipKept
import ceo.villa.matty.plugins.villanet.draftLoadControl
import ceo.villa.matty.ui.components.clipLoadControl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the players of clips and drafts hold in memory, so that what was played isn't loaded from the server again. */
@OptIn(UnstableApi::class)
class ClipBufferTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private val player = PlayerId("test")

    /** Whether a player that has [aheadMs] in hand, and had room for more a moment ago, goes on loading. */
    private fun LoadControl.loadsMore(aheadMs: Long): Boolean {
        val file = SinglePeriodTimeline(120_000_000, true, false, false, null, MediaItem.Builder().build())
        fun at(ms: Long) = shouldContinueLoading(
            LoadControl.Parameters(player, file, MediaPeriodId(file.getUidOfPeriod(0)), 0, ms * 1_000, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET),
        )
        onPrepared(player)
        assertTrue("nothing in hand", at(0))
        return at(aheadMs)
    }

    @Test
    fun aClipOfUpToAMinuteStartsAgainFromMemory() {
        val held = clipLoadControl()
        assertEquals(60_000_000L, held.getBackBufferDurationUs(player))
        assertTrue("from a whole picture on", held.retainBackBufferFromKeyframe(player))
        assertTrue("as far ahead as any video", held.loadsMore(aheadMs = 45_000))
    }

    /** Only a clip that fits in whole is kept: any other would lose its start, and the room of what is loaded ahead. */
    @Test
    fun aClipThatIsLongerOrBiggerIsPlayedAsAnyVideo() {
        val clip = VnClip(id = "a".repeat(16), durationMs = 60_000, leadMs = 4_000, bytes = 45_000_000)
        assertTrue("its length doesn't count what comes before its start", clipKept(clip))
        assertFalse(clipKept(clip.copy(durationMs = 60_001)))
        assertTrue(clipKept(clip.copy(bytes = 134_217_728)))
        assertFalse("more than a player holds", clipKept(clip.copy(bytes = 134_217_729)))
        assertFalse("nobody said how long it is", clipKept(clip.copy(durationMs = 0)))
        // Only for clips: a video in the chat may be an hour long.
        val media = File(main, "ui/components/Media.kt").readText()
        assertTrue(media.contains(".apply { if (keepsPlayed) setLoadControl(clipLoadControl()) }"))
        assertTrue(media.contains("keepsPlayed: Boolean = false,"))
        assertFalse(File(main, "ui/components/MediaViewer.kt").readText().contains("keepsPlayed"))
        assertTrue(File(main, "plugins/villanet/VillaNetClipsUi.kt").readText().contains("keepsPlayed = clipKept(cl)"))
        assertTrue(File(main, "plugins/villanet/ModerationClipsUi.kt").readText().contains("keepsPlayed = clipKept(clip)"))
    }

    @Test
    fun aDraftsPreviewLoadsItsPartOnceAndLittleBehindIt() {
        val held = draftLoadControl()
        assertEquals(60_000_000L, held.getBackBufferDurationUs(player))
        assertTrue(held.retainBackBufferFromKeyframe(player))
        assertTrue(held.loadsMore(aheadMs = 14_000))
        assertFalse(draftLoadControl().loadsMore(aheadMs = 16_000))
        assertTrue(File(main, "plugins/villanet/ClipMakingUi.kt").readText().contains(".setLoadControl(draftLoadControl())"))
    }
}
