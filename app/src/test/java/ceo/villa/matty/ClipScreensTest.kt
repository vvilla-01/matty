package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.ClipShelf
import ceo.villa.matty.plugins.villanet.ClipList
import ceo.villa.matty.plugins.villanet.ClipsSeen
import ceo.villa.matty.plugins.villanet.VnClipCard
import ceo.villa.matty.plugins.villanet.downloadTapWords
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** Where the clips' scissors, marks, drafts and deleting are in the app, and what is kept for them. */
class ClipScreensTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private val panel = panelSource()
    private fun file(path: String) = File(main, path).readText()
    private fun body(source: String, start: String): String {
        val i = source.indexOf(start)
        assertTrue(start, i >= 0)
        return source.substring(i, source.indexOf("\n}\n", i))
    }

    // ---- what is kept ----

    @Test
    fun theNewestClipSeenIsKeptForEachServerUntilItIsSignedOut() {
        val prefs = MemoryPrefs()
        val here = ClipsSeen(prefs, "here")
        val there = ClipsSeen(prefs, "there")
        assertEquals("never looked", 0L, here.read())
        here.write(500)
        there.write(900)
        assertEquals(500L, here.read())
        assertEquals(900L, there.read())
        ClipsSeen.keepOnly(prefs, setOf("here"))
        assertEquals(500L, here.read())
        assertEquals("signed out: nothing of it stays", 0L, there.read())
        assertTrue(file("MattyApp.kt").contains("ClipsSeen.keepOnly(clipsSeenPrefs, sessionStore.servers.value.mapTo(HashSet()) { it.id })"))
    }

    @Test
    fun aCardThatCouldntBeCheckedSaysSoUntilItCan() = runBlocking {
        val id = "a".repeat(16)
        val unchecked = MutableStateFlow<Set<String>>(emptySet())
        var down = true
        val shelf = ClipShelf(
            scope = this, clock = { 1_000_000L }, fetchList = { emptyList() },
            fetchCards = { ids -> if (down) throw IOException("no network") else ids.associateWith { VnClipCard(id = it) } },
            cards = MutableStateFlow(emptyMap()), list = MutableStateFlow(ClipList()), visible = { true },
            jitter = { 0.0 }, batchDelayMs = 1, retryMs = 40, unchecked = unchecked,
        )
        shelf.show(id)
        withTimeout(2_000) { unchecked.first { it == setOf(id) } }
        down = false
        withTimeout(2_000) { unchecked.first { it.isEmpty() } }
        down = true
        shelf.show("b".repeat(16))
        withTimeout(2_000) { unchecked.first { it.isNotEmpty() } }
        shelf.clear()
        assertEquals("nothing of the server just left stays", emptySet<String>(), unchecked.value)
        delay(1)
    }

    // ---- the scissors ----

    @Test
    fun theScissorsAreOnTheCardInFullScreenAndOnAStreamThatJustEnded() {
        val now = body(panel, "private fun NowPlaying(")
        val ended = now.substring(now.indexOf("if (ended) {"), now.indexOf("} else {", now.indexOf("if (ended) {")))
        assertTrue("beside Close, while its end is held", ended.contains("ClipButton(plugin, s)"))
        assertTrue(now.substringAfter("} else {").contains("ClipButton(plugin, s)"))
        assertTrue("over the full-screen picture, white", panel.contains("ClipButton(plugin, s, overPicture = true)"))
        assertTrue("streams that stopped, in the live feed", body(panel, "private fun StreamFeed(").contains("ClipTailsSection(plugin, snap)"))
        assertTrue("and above the clips", body(panel, "internal fun ClipsTab(").contains("ClipTailsSection(plugin, it)"))
    }

    @Test
    fun theEditorIsOverTheWholeAppAndClosingTheOverlaysKeepsTheDraft() {
        val plugin = file("plugins/villanet/VillaNetPlugin.kt")
        assertTrue(plugin.contains("ClipMakingOverlay(this, host)"))
        val close = plugin.substring(plugin.indexOf("override fun closeOverlays()")).substringBefore("\n    }")
        assertTrue(close.contains("clipMaking.maker.value?.close()"))
        assertFalse(close.contains("discard"))
    }

    @Test
    fun leavingTheEditorAsksBeforeWorkIsThrownAway() {
        val editor = body(file("plugins/villanet/ClipMakingUi.kt"), "private fun ClipEditor(")
        assertTrue("back and the X both ask while there is a draft to lose", editor.contains("val back = { if (e.step == ClipStep.Ready) leaving = true else maker.close() }"))
        assertTrue(editor.contains("onDismissRequest = back"))
        assertTrue(editor.contains("\"Close\", onClick = back"))
        // The only ways to throw a draft away are the two that asked.
        assertEquals(2, editor.split("maker.discard(draft)").size - 1)
        assertTrue(editor.contains("if (leaving && draft != null && e.step == ClipStep.Ready) MattyDialog(\"Keep this draft?\""))
        assertTrue(editor.contains("DiscardDialog(onDismiss = { discarding = false }) { discarding = false; maker.discard(draft) }"))
    }

    /** The order matters: a player that asks Android for the sound while the stream is still heard stops the stream. */
    @Test
    fun thePreviewsPlayerAndTheStreamNeverTakeEachOthersSound() {
        val editor = file("plugins/villanet/ClipMakingUi.kt")
        val again = editor.substringAfter("fun again() {").substringBefore("\n    }")
        assertTrue("told to play before it prepares", again.indexOf("player.play()") in 0 until again.indexOf("player.prepare()"))
        val preview = body(editor, "private fun rememberDraftPreview(")
        assertTrue("one that failed means to play no more", preview.substringAfter("override fun onPlayerError(").substringBefore("\n            }").contains("player.pause()"))
        assertTrue(preview.contains("streamStaysQuiet(reason, player.playbackSuppressionReason) -> making.staySilent()"))
        val gone = preview.substringAfter("onDispose {").substringBefore("\n        }")
        assertTrue("looked at while there is still a player to ask", gone.indexOf("making.staySilent()") in 0 until gone.indexOf("player.release()"))
        assertTrue(gone.indexOf("player.release()") < gone.indexOf("making.soundBack()"))
        assertTrue("a handle nobody lets go of", body(editor, "private fun Trimming(").contains("DisposableEffect(preview, enabled) { onDispose { if (preview.held) preview.letGo(preview.positionMs) } }"))
    }

    @Test
    fun aVideoPausesWhenMattyIsLeft() {
        // Whatever its controls: a clip's one button, and the full ones of a video in the chat.
        assertTrue(file("ui/components/Media.kt").contains(
            "\n        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }\n        if (controls == VideoControls.PlayPause) PlayPauseOverlay(player, startMs)\n",
        ))
    }

    @Test
    fun theHandlesAreFingerSizedAndMovedByTalkBackAndByKeys() {
        val trimmer = file("plugins/villanet/ClipTrimmer.kt")
        assertTrue(trimmer.contains("private val HANDLE_WIDTH = 48.dp"))
        assertTrue(trimmer.contains("private val TRACK_HEIGHT = 56.dp"))
        val handle = body(trimmer, "private fun TrimHandle(")
        for (needed in listOf("progressBarRangeInfo = secondsRange(", "setProgress { to -> nudge(", "stateDescription = words", "Key.DirectionLeft", "Key.DirectionRight")) {
            assertTrue(needed, handle.contains(needed))
        }
    }

    // ---- the list, the viewer and the card ----

    @Test
    fun theClipsTabHasYoursAndADotForWhatIsNew() {
        val tab = body(panel, "internal fun ClipsTab(")
        assertTrue("only for somebody with a stream", tab.contains("if (linked) ChipPill(\"Yours\", selected = yours, role = Role.Checkbox)"))
        assertTrue(tab.contains("val list = if (yours) yourClips(all.orEmpty()) else all.orEmpty()"))
        assertTrue("what it shows is news no more", tab.contains("if (open && newest > 0) plugin.clipMaking.sawClips(newest)"))
        assertTrue("away from the tab only", panel.contains("alsoDotAt = if (clipsNews != null && tab != 1) 1 else -1, alsoDotLabel = clipsNews"))
    }

    @Test
    fun deletingAsksFirstAndSharingAsksWhere() {
        val viewer = body(panel, "internal fun ClipViewer(")
        assertTrue("the row only asks", viewer.contains("onDelete = if (clipDeleteShown(cl, access, admin)) ({ if (!deleting) confirmDelete = cl }) else null"))
        assertTrue("so does Report's", viewer.contains("onReport = if (clipReportShown(cl, access)) ({ if (!reporting) confirmReport = cl }) else null"))
        val rows = body(panel, "private fun ClipMoreSheet(")
        assertTrue("on its way: it says so and is off", rows.contains("if (deleting) \"Deleting…\" else null, tint = Matty.colors.destructive, enabled = !deleting)"))
        assertTrue("a report too", rows.contains("if (reporting) \"Sending your report…\" else null, enabled = !reporting)"))
        assertEquals("deleted from the question alone", 1, viewer.split("confirmDelete = null; delete(cl)").size - 1)
        assertTrue(viewer.contains("MattyDialog(\"Delete this clip?\""))
        assertTrue(viewer.contains("ChannelPickerSheet(host.repo, \"Share the clip to\""))
        assertFalse("no longer only to the channel behind it", viewer.contains("activeChannelId"))
    }

    @Test
    fun aTapOnADownloadThatIsCountingStopsIt() {
        assertEquals("Download", downloadTapWords(null))
        assertEquals("Cancel download", downloadTapWords(0))
        assertTrue(body(panel, "internal fun ClipViewer(").contains("if (downloads[cl.id] == null) plugin.downloadClip(cl) else plugin.cancelDownload(cl.id)"))
        val plugin = file("plugins/villanet/VillaNetPlugin.kt")
        val cancel = plugin.substring(plugin.indexOf("internal fun cancelDownload(")).substringBefore("\n    }")
        assertTrue("offered again at once", cancel.contains("_clipDownloads.update { it - id }") && cancel.contains("job.cancel()"))
        assertFalse("quietly", cancel.contains("emitNotice"))
    }

    @Test
    fun theCardInAChatSaysWhatBecameOfItsClip() {
        val card = body(panel, "fun ClipPostCard(")
        assertTrue(card.contains("cardGone("))
        assertTrue(card.contains("cardByLine("))
        assertTrue(card.contains("CARD_UNCHECKED"))
    }
}
