package ceo.villa.matty

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SinglePeriodTimeline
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
        // Only for clips: a video in the chat may be an hour long.
        assertTrue(File(main, "ui/components/Media.kt").readText().contains(".apply { if (controls == VideoControls.PlayPause) setLoadControl(clipLoadControl()) }"))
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
