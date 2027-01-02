package ceo.villa.matty

import androidx.media3.common.Player
import ceo.villa.matty.ui.components.PLAY_PAUSE_SHOWN_MS
import ceo.villa.matty.ui.components.meansToPlay
import ceo.villa.matty.ui.components.playOrPause
import ceo.villa.matty.ui.components.playPauseLabel
import ceo.villa.matty.ui.components.playPauseListener
import ceo.villa.matty.ui.components.playPauseShown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/** The clip viewer: one play-and-pause button over the clip, and nothing on the card to close it but a tap beside it. */
class ClipViewerTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private val ui = panelSource()
    private fun body(start: String): String { val i = ui.indexOf(start); assertTrue(start, i >= 0); return ui.substring(i, ui.indexOf("\n}\n", i)) }

    @Test
    fun theButtonShowsWhilePausedAndForAMomentAfterATapWhilePlaying() {
        // Playing, never tapped: nothing over the clip.
        assertFalse(playPauseShown(playing = true, tappedAt = null, now = 10_000))
        // A tap shows it, until its time is up.
        assertTrue(playPauseShown(playing = true, tappedAt = 10_000, now = 10_000))
        assertTrue(playPauseShown(playing = true, tappedAt = 10_000, now = 10_000 + PLAY_PAUSE_SHOWN_MS - 1))
        assertFalse(playPauseShown(playing = true, tappedAt = 10_000, now = 10_000 + PLAY_PAUSE_SHOWN_MS))
        // Paused, or at the end: always, tapped or not.
        assertTrue(playPauseShown(playing = false, tappedAt = null, now = 10_000))
        assertTrue(playPauseShown(playing = false, tappedAt = 1_000, now = 99_000))
        assertEquals(2_000L, PLAY_PAUSE_SHOWN_MS)
    }

    @Test
    fun talkBackHearsWhatATapDoesNext() {
        assertEquals("Pause", playPauseLabel(playing = true))
        assertEquals("Play", playPauseLabel(playing = false))
        // On the video itself, which is always there: a double tap plays or pauses, said as such.
        val overlay = File(main, "ui/components/PlayPause.kt").readText()
        assertTrue(overlay.contains("onClick(label = playPauseLabel(playing)) { toggle(); true }"))
        assertTrue("with a name of its own", overlay.contains("contentDescription = \"Video\""))
        // The button that fades is no second one for it: what comes after a clear on a node is cleared, what comes before is kept.
        assertTrue(overlay.contains(".clearAndSetSemantics {}\n                .clickable(onClick = toggle)"))
    }

    /** A player loads the place it goes to at once: a clip that is only closed at its end isn't loaded again for that. */
    @Test
    fun atTheEndTheClipWaitsAndOnlyTheButtonTakesItBackToItsStart() {
        val player = FakePlayer(playWhenReady = true, state = Player.STATE_READY)
        val heard = mutableListOf<Boolean>()
        val listener = playPauseListener(player.proxy) { heard += it }
        listener.onPlaybackStateChanged(Player.STATE_BUFFERING)
        assertTrue("told to play still", player.playWhenReady)
        assertEquals(listOf(true), heard)
        player.state = Player.STATE_ENDED
        listener.onPlaybackStateChanged(Player.STATE_ENDED)
        assertFalse("paused there", player.playWhenReady)
        assertEquals("the button shows", listOf(true, false), heard)
        assertEquals("and it goes nowhere by itself", emptyList<String>(), player.told)
        // First back to its start: a player at its end that is only told to play does nothing.
        playOrPause(player.proxy, 4_500L)
        assertEquals(listOf("seekTo 4500", "play"), player.told)
        assertTrue(meansToPlay(player.proxy))
        // Between, it pauses and goes on where it is.
        player.state = Player.STATE_READY
        playOrPause(player.proxy, 4_500L)
        playOrPause(player.proxy, 4_500L)
        assertEquals(listOf("seekTo 4500", "play", "pause", "play"), player.told)
        // Ended and still told to play is not playing either.
        assertFalse(meansToPlay(FakePlayer(playWhenReady = true, state = Player.STATE_ENDED).proxy))
    }

    @Test
    fun theViewerHasOnlyPlayAndPauseAndClosesByATapBesideIt() {
        val viewer = body("internal fun ClipViewer(")
        assertTrue(viewer.contains("controls = VideoControls.PlayPause"))
        assertFalse("no close button", viewer.contains("Icons.Outlined.Close"))
        assertFalse(viewer.contains("Kept while in the top 3"))
        // A tap anywhere in the window but on the card closes it; the card takes its own taps.
        assertTrue(viewer.contains("Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }"))
        assertTrue(viewer.contains(".pointerInput(Unit) { detectTapGestures { } }"))
        // TalkBack names the card and offers Close.
        assertTrue(viewer.contains("paneTitle = title; dismiss(label = \"Close\") { close(); true }"))
        // Chat media keep media3's own controller.
        val media = File(main, "ui/components/MediaViewer.kt").readText()
        assertTrue(media.contains("VideoPlayer(item.url, headers, Modifier.fillMaxSize(), onControlsVisible = onControlsVisible, hold = hold, poster = item.poster)"))
        assertFalse(media.contains("controls = "))
        assertTrue(File(main, "ui/components/Media.kt").readText().contains("controls: VideoControls = VideoControls.Full,"))
    }

    /**
     * The video is drawn through a TextureView, so the card's rounded shape clips it. A SurfaceView
     * is drawn apart from the window, and its square corners would show over the card's round ones.
     */
    @Test
    fun theVideoIsRoundedByTheCardsCorners() {
        val viewer = body("internal fun ClipViewer(")
        assertTrue(viewer.contains("controls = VideoControls.PlayPause, keepsPlayed = clipKept(cl), clippable = true,"))
        assertTrue("the card clips what it holds", viewer.contains("val card = Modifier.clip(Matty.DialogShape)"))
        assertTrue(viewer.contains("Column(Modifier.width(width).then(card)) {\n                    video(Modifier.fillMaxWidth())"))
        assertTrue(viewer.contains("Row(card) {\n                    video(Modifier.width(videoWidth))"))
        val media = File(main, "ui/components/Media.kt").readText()
        assertTrue(media.contains("(if (clippable) android.view.LayoutInflater.from(ctx).inflate(ceo.villa.matty.R.layout.texture_player_view, null) as PlayerView else PlayerView(ctx))"))
        val layout = File(main, "../../../../res/layout/texture_player_view.xml").readText()
        assertTrue(layout.contains("<androidx.media3.ui.PlayerView"))
        assertTrue(layout.contains("app:surface_type=\"texture_view\""))
    }

    /** A video that won't play keeps the card: only the video area waits, then says it didn't load. */
    @Test
    fun aVideoThatFailsLeavesTheRestOfTheCard() {
        val viewer = body("internal fun ClipViewer(")
        val failed = viewer.substringAfter("onError = {").substringBefore("})")
        assertTrue(failed.contains("videoFailed = true"))
        assertTrue(failed.contains("playErrors++"))
        assertFalse("the clip stays", failed.contains("clip = null"))
        assertTrue(viewer.contains("null -> if (cl != null && !videoFailed) api.clipVideoUrl(cl.id).let { url ->"))
        assertTrue(viewer.contains("val shown = clipShownAfter(plugin.openClip(clipId), afterFailure, clip)"))
        assertTrue(viewer.contains("if (!afterFailure) videoFailed = false"))
    }

    /** The list has all of a clip already, so the viewer plays it at once and asks about it beside that. */
    @Test
    fun aClipInTheListShowsBeforeItHasBeenAskedAbout() {
        val viewer = body("internal fun ClipViewer(")
        assertTrue(viewer.contains("var clip by remember { mutableStateOf(plugin.clipList.value.clips?.firstOrNull { it.id == clipId }) }"))
        // A thumbs up given meanwhile isn't taken back by an answer from before it, and a refused one changes only the thumb.
        assertTrue(viewer.contains("val votesBefore = if (voting) -1 else votes[0]\n        val shown = clipShownAfter("))
        assertTrue(viewer.contains("clip = if (votes[0] == votesBefore) shown.clip else withVoteInHand(shown.clip, clip)"))
        assertTrue(viewer.contains("voting = true\n        votes[0]++\n"))
        // Nor in the list and the card: they hear how much had been done when it was asked about.
        val asking = File(main, "plugins/villanet/VillaNetPlugin.kt").readText().substringAfter("internal suspend fun openClip(").substringBefore("\n    }\n")
        assertTrue(asking.contains("val asked = shelf?.deeds ?: 0\n        return runCatchingCancellable { a.clip(clipId) }"))
        assertTrue(asking.contains("ClipOpen.Found((if (api === a) shelf?.took(clip, asked) else null) ?: clip)"))
        assertTrue(viewer.contains("clip = clip?.copy(voted = before.voted, upvotes = before.upvotes)\n                throw e"))
    }

    /** The viewer is a window over the app: what became of a vote, a report or a share is told in it, not behind it. */
    @Test
    fun whatBecameOfAVoteIsToldInTheViewer() {
        val viewer = body("internal fun ClipViewer(")
        val window = viewer.substring(viewer.indexOf("ui.window.Dialog(onDismissRequest = onClose"), viewer.indexOf("// Composed after the viewer"))
        assertTrue(window.contains("if (!more) NoticesHere(Modifier.align(Alignment.BottomCenter))"))
        // The sheet behind the dots is a window over this one, and may be open when a download ends.
        assertTrue(body("private fun ClipMoreSheet(").contains("onDismiss, notices = true)"))
        val sheet = File(main, "ui/components/PageParts.kt").readText().substringAfter("fun RowsSheet(").substringBefore("\n}\n")
        assertTrue(sheet.contains("if (notices) NoticesHere(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())"))
        // One place at a time: the app's own foot leaves them to a window that draws them.
        assertTrue(File(main, "ui/MattyRoot.kt").readText().contains("if (notices.windows == 0) NoticeHost(notices, "))
        val notices = File(main, "ui/Notices.kt").readText()
        assertTrue(notices.contains("notices.windows++\n        onDispose { notices.windows-- }"))
    }

    @Test
    fun theSharedCardSaysHowLongTheClipIsInABadgeAndNothingAtItsTopLeft() {
        val card = body("fun ClipPostCard(")
        assertFalse(card.contains("🎬"))
        assertFalse(card.contains(" clip · "))
        assertTrue(card.contains("if (durMs > 0) GlassBadge(duration(durMs), small = true, modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp))"))
    }

    /**
     * Under the video: the clip's name, whose it is, the thumbs up and three dots. How long, how old and
     * how big it is, Share, Download, Report and Delete are behind the dots, so that nothing vies with
     * the thumbs up.
     */
    @Test
    fun underTheVideoAreItsNameWhoseItIsTheThumbsUpAndTheDots() {
        val viewer = body("internal fun ClipViewer(")
        val card = viewer.substring(viewer.indexOf("val words: @Composable () -> Unit = {"), viewer.indexOf("// Composed after the viewer"))
        for (behind in listOf("clipFactsLine", "clipDetails", "tagLine", "streamNote", "PillIconButton", "Icons.")) assertFalse(behind, card.contains(behind))
        assertEquals("one line of buttons", 1, card.split("ThumbsUpAndMore(").size - 1)
        assertTrue(card.contains("thumbsUp = { ThumbsUpButton("))
        val sheet = body("private fun ClipMoreSheet(")
        for (row in listOf("\"Share to a channel\"", "downloadTapWords(percent)", "\"Report this clip\"", "\"Reported\"", "\"Delete this clip\"")) assertTrue(row, sheet.contains(row))
        assertTrue("and all there is to know", sheet.contains("clipDetails(clip, now)"))
        assertTrue("named for a screen reader", body("private fun ClipMoreButton(").contains("\"More about this clip\""))
    }

    /** The name is in full, however long; where large text leaves it no room it scrolls, and the thumbs up stays. */
    @Test
    fun aLongNameIsInFull() {
        val viewer = body("internal fun ClipViewer(")
        assertTrue(viewer.contains("Text(title, color = c.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)"))
        assertTrue("beside the video and under it", viewer.contains("Box(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) { words() }\n            buttons()"))
    }

    /** The brighter red is for black: on the light theme's white a thumbs up in it, or a field's edge, is faint. */
    @Test
    fun aGivenThumbsUpIsTheThemesOwnRed() {
        assertTrue(body("private fun ClipTile(").contains("tint = if (clip.voted) votedTint(c.isDark) else c.textTertiary"))
        // In a chat too, which has Matty's own colours.
        assertTrue(body("fun ClipPostCard(").contains("tint = if (card.voted) votedTint(c.isDark) else c.textSecondary"))
        assertTrue(File(main, "plugins/villanet/VillaNetClipsUi.kt").readText().contains("private fun votedTint(dark: Boolean): Color = if (dark) VillaNetRedOnBlack else VillaNetRed\n"))
        val mine = File(main, "plugins/villanet/MyStreamUi.kt").readText()
        assertEquals("the title's field and the token's", 2, mine.split("focusedBorderColor = c.accent").size - 1)
        assertFalse(mine.contains("VillaNetRedOnBlack"))
    }

    /** A [Player] that holds play when ready and the state, and what it was told to do, in turn. */
    private class FakePlayer(var playWhenReady: Boolean, var state: Int) {
        val told = mutableListOf<String>()
        val proxy: Player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, args ->
            when (method.name) {
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackState" -> state
                "setPlayWhenReady" -> { playWhenReady = args[0] as Boolean; null }
                "play", "pause" -> { told += method.name; playWhenReady = method.name == "play"; null }
                "seekTo" -> { told += "seekTo ${args[0]}"; if (state == Player.STATE_ENDED) state = Player.STATE_BUFFERING; null }
                else -> error("not expected: ${method.name}")
            }
        } as Player
    }
}
