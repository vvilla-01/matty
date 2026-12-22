package ceo.villa.matty

import ceo.villa.matty.ui.RailPage
import ceo.villa.matty.ui.RailPages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Something shared into Matty: the channel list is shown to pick where it goes, over nothing,
 * and Cancel returns to where the person was.
 */
class SharePickTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private val root = File(main, "ui/MattyRoot.kt").readText()
    private val nav = File(main, "ui/Navigator.kt").readText()
    private val home = File(main, "ui/home/HomeScreen.kt").readText()

    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf('{', start)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    private fun inOrder(text: String, vararg parts: String) {
        var at = 0
        for (part in parts) {
            val i = text.indexOf(part, at)
            assertTrue("'$part' in order", i >= 0)
            at = i + part.length
        }
    }

    @Test
    fun theRailPagesArePutBackAsTheyWere() {
        val pages = RailPages()
        pages.open(RailPage.Discover)
        pages.open(RailPage.Plugins)
        val kept = pages.pages
        pages.clear()
        assertNull(pages.current)
        pages.restore(kept)
        assertEquals(RailPage.Plugins, pages.current)
        assertTrue(pages.back())
        assertEquals(RailPage.Discover, pages.current)
        pages.restore(emptyList())
        assertNull(pages.current)
    }

    @Test
    fun aShareKeepsThePlaceOnceThenClosesWhatCoversTheListAndOpensIt() {
        val intent = body(root, "private fun handleIntent(")
        inOrder(intent, "Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE ->", "val before = ShareInbox.pending",
            "ShareInbox.uris = shared.filter", "ShareInbox.target = null", "if (ShareInbox.pending)", "nav.shareArrived(keepPlace = !before)", "closeDialog()")
        val arrived = body(nav, "fun shareArrived(keepPlace: Boolean)")
        inOrder(arrived, "if (keepPlace) sharePlace = SharePlace(tab, stack.toList(), railPages.pages, panelShown, profileUserId)",
            "tab = HomeTab.Home", "stack.clear()", "clearTheWay()", "panelAsked = PanelValue.Start")
        inOrder(body(nav, "fun clearTheWay()"), "profileUserId = null", "c.plugins.active.value.forEach { it.closeOverlays() }")
    }

    @Test
    fun aTappedNotificationIsNotOpenedUnderWhatLiesOverTheApp() {
        val intent = body(root, "private fun handleIntent(")
        // Both the conversation's and the call's, and only once it is known to be for this server.
        inOrder(intent, "MainActivity.ACTION_OPEN_CHANNEL ->", "return // handled after the switch", "nav.clearTheWay()", "nav.openChannel(channelId)",
            "MainActivity.ACTION_OPEN_VOICE ->", "return // handled after the switch", "nav.clearTheWay()", "nav.openPanel(")
    }

    @Test
    fun cancelPutsThePlaceBack() {
        inOrder(root, "Text(\"Pick a conversation to share into\"", "Text(\"Cancel\"", "clickableNoRipple { nav.cancelShare() }")
        val cancel = body(nav, "fun cancelShare()")
        inOrder(cancel, "ShareInbox.clear()", "val p = sharePlace ?: return", "sharePlace = null", "tab = p.tab",
            "stack.clear()", "stack.addAll(p.stack)", "railPages.restore(p.railPages)", "profileUserId = p.profileUserId", "panelAsked = p.panel")
    }

    @Test
    fun whileAShareIsPendingTheScreensBelowMakeRoomForItsBanner() {
        // The banner measures itself; the home screen and any view open over it move down by its
        // height less the status bar (which those screens leave empty), so it covers nothing of
        // them: not the server's name, the rail or a conversation's top bar. It is drawn after
        // them, so it stays on top and tappable.
        inOrder(root, "var shareBanner by remember { mutableIntStateOf(0) }",
            "val statusTop = WindowInsets.statusBars.getTop(density)",
            "if (ShareInbox.pending) (shareBanner - statusTop).coerceAtLeast(0) else 0",
            "Box(Modifier.fillMaxSize().padding(top = shareRoom))",
            "HomeScreen(nav)", "RouteScreen(nav, route)",
            "AnimatedVisibility(ShareInbox.pending, modifier = Modifier.align(Alignment.TopCenter).onSizeChanged { shareBanner = it.height })",
            "Modifier.statusBarsPadding().padding(12.dp)", "Text(\"Pick a conversation to share into\"")
        // Nothing else draws the banner's room: the home screen and the views are inside it.
        val room = body(root, "Box(Modifier.fillMaxSize().padding(top = shareRoom))")
        inOrder(room, "HomeScreen(nav)", "AnimatedContent(", "RouteScreen(nav, route)")
    }

    @Test
    fun thePhoneSlidesToThePanelAskedForAndTheWideLayoutLeavesItsPanelsAlone() {
        inOrder(home, "val shownPanel = panels.target", "SideEffect { nav.panelShown = shownPanel }")
        inOrder(home, "LaunchedEffect(nav.panelAsked)", "val asked = nav.panelAsked ?: return@LaunchedEffect",
            "nav.panelAsked = null", "if (!wide) scope.launch { panels.open(asked) }")
        // The plugin closes what it floats over the app: the clip viewer and the voice sheet.
        val plugin = File(main, "plugins/villanet/VillaNetPlugin.kt").readText()
        inOrder(body(plugin, "override fun closeOverlays()"), "poppedClip.value = null", "voiceSheet.value = null")
    }
}
