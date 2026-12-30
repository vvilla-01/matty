package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.TWITCH_ARG
import ceo.villa.matty.plugins.villanet.TWITCH_IN_APP_SINCE
import ceo.villa.matty.plugins.villanet.TwitchHold
import ceo.villa.matty.plugins.villanet.TwitchNav
import ceo.villa.matty.plugins.villanet.TwitchWindow
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnTwitchWatch
import ceo.villa.matty.plugins.villanet.isTwitchLogin
import ceo.villa.matty.plugins.villanet.twitchChannelUrl
import ceo.villa.matty.plugins.villanet.twitchInApp
import ceo.villa.matty.plugins.villanet.twitchInAppFor
import ceo.villa.matty.plugins.villanet.twitchGoesOutsideNow
import ceo.villa.matty.plugins.villanet.twitchOnTop
import ceo.villa.matty.plugins.villanet.twitchRefusalGoesOutside
import ceo.villa.matty.plugins.villanet.twitchNavigation
import ceo.villa.matty.plugins.villanet.twitchPlayerAddress
import ceo.villa.matty.ui.Route
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A Twitch live watched inside Matty: only with the admin's switch and Matty Plugin 4.6.0 or
 * newer, only on a page the server names this app's own host for, in a WebView kept to that page
 * whose every way out leaves through Android, and gone with the screen.
 */
class TwitchWatchTest {
    private val base = "https://chat.example.test/chat/plugins/ceo.villa.matty".toHttpUrl()
    private val ticket = "alice_live.1790000120000.0123456789abcdef0123456789abcdef"

    @Test
    fun inMattyOnlyWithTheSwitchAndA460Plugin() {
        assertEquals("4.6.0", TWITCH_IN_APP_SINCE)
        val on = VnSnapshot(twitchOn = true, twitchEmbed = true)
        assertTrue(twitchInApp(on, "4.6.0"))
        assertTrue(twitchInApp(on, "4.10.0"))
        assertFalse("the admin's switch is off", twitchInApp(on.copy(twitchEmbed = false), "4.6.0"))
        assertFalse("an older plugin", twitchInApp(on, "4.5.0"))
        assertFalse("not known", twitchInApp(on, null))
        assertFalse("no snapshot", twitchInApp(null, "4.6.0"))
    }

    @Test
    fun aLoginIsCheckedBeforeItGoesIntoAnAddress() {
        assertTrue(isTwitchLogin("alice_live"))
        assertTrue(isTwitchLogin("a".repeat(25)))
        for (bad in listOf("", "a".repeat(26), "Alice", "alice/../x", "alice?x=1", "alice live", "ålice")) assertFalse(bad, isTwitchLogin(bad))
        assertEquals("https://www.twitch.tv/alice_live", twitchChannelUrl("alice_live"))
        assertNull(twitchChannelUrl("alice/../x"))
    }

    @Test
    fun thePageIsLoadedOnlyWhenItNamesThisAppsHost() {
        val answer = VnTwitchWatch(url = "/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket", parent = "chat.example.test")
        // On this app's own base, the subpath kept: the ticket and nothing else is taken from the answer.
        assertEquals("https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket", twitchPlayerAddress(base, answer).toString())
        assertEquals("the host in any case", "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket",
            twitchPlayerAddress(base, answer.copy(parent = "Chat.Example.Test")).toString())
        assertNull("another host: Twitch would refuse the frame", twitchPlayerAddress(base, answer.copy(parent = "mattermost.example.test")))
        assertNull("no parent", twitchPlayerAddress(base, answer.copy(parent = "")))
        assertNull("another route", twitchPlayerAddress(base, answer.copy(url = "/plugins/ceo.villa.matty/api/v1/clips/download?t=$ticket")))
        assertNull("another plugin", twitchPlayerAddress(base, answer.copy(url = "/plugins/other/api/v1/twitch/player?t=$ticket")))
        assertNull("elsewhere", twitchPlayerAddress(base, answer.copy(url = "https://evil.example/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket")))
        assertNull("no ticket", twitchPlayerAddress(base, answer.copy(url = "/plugins/ceo.villa.matty/api/v1/twitch/player")))
    }

    @Test
    fun everyWayOutOfThePageLeavesThroughAndroidOrNotAtAll() {
        val page = "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket"
        assertEquals(TwitchNav.Stay, twitchNavigation(page, page, mainFrame = true))
        assertEquals("inside the player's own frame", TwitchNav.Stay, twitchNavigation("https://player.twitch.tv/?channel=alice_live", page, mainFrame = false))
        assertEquals(TwitchNav.Outside, twitchNavigation("https://www.twitch.tv/alice_live", page, mainFrame = true))
        assertEquals("the server's other pages too", TwitchNav.Outside, twitchNavigation("https://chat.example.test/chat/", page, mainFrame = true))
        for (other in listOf("http://www.twitch.tv/alice_live", "intent://x#Intent;end", "market://details?id=tv.twitch.android.app", "twitch://stream/alice_live", "javascript:alert(1)", "file:///sdcard/x")) {
            assertEquals(other, TwitchNav.Drop, twitchNavigation(other, page, mainFrame = true))
        }
    }

    @Test
    fun theTicketIsAskedForTheLoginAndRefusalsSayTheServersSentence() {
        FakePluginServer { q ->
            if (q.body.contains("alice_live")) FakePluginServer.Answer(200, """{"url":"/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket","parent":"127.0.0.1"}""")
            else FakePluginServer.Answer(409, """{"error":"Twitch streams are not played inside Matty on this server.","code":"conflict"}""")
        }.use { server ->
            val api = VillaNetApi(server.client())
            val answer = runBlocking { api.twitchWatch("alice_live") }
            assertEquals("127.0.0.1", answer.parent)
            val q = server.asked.single()
            assertEquals("POST", q.method)
            assertEquals("/plugins/ceo.villa.matty/api/v1/twitch/watch", q.target)
            assertEquals("""{"login":"alice_live"}""", q.body)
            assertEquals("XMLHttpRequest", q.header("X-Requested-With"))
            assertEquals("Bearer tok-alice", q.header("Authorization"))
            assertEquals("${server.origin}/plugins/ceo.villa.matty/api/v1/twitch/player?t=$ticket", twitchPlayerAddress(api.base.toHttpUrl(), answer).toString())
            val e = runCatching { runBlocking { api.twitchWatch("bob") } }.exceptionOrNull() as VillaNetException
            assertEquals("Twitch streams are not played inside Matty on this server.", e.serverMessage)
        }
    }

    @Test
    fun onlyAReaderWhoMayWatchHerePlaysTwitchInMatty() {
        val on = VnSnapshot(twitchOn = true, twitchEmbed = true)
        assertTrue("linked", twitchInAppFor(on, VnAccess(access = "linked", configured = true, version = "4.6.0")))
        assertTrue("let in", twitchInAppFor(on, VnAccess(access = "letIn", configured = true, version = "4.6.0")))
        // A locked reader (or one not known yet) would only be refused the page: Twitch opens outside.
        assertFalse("locked", twitchInAppFor(on, VnAccess(access = "locked", configured = true, version = "4.6.0")))
        assertFalse("not known", twitchInAppFor(on, VnAccess(access = "unknown", configured = true, version = "4.6.0")))
        assertFalse("no answer yet", twitchInAppFor(on, null))
        assertFalse("an older plugin", twitchInAppFor(on, VnAccess(access = "linked", configured = true, version = "4.5.0")))
        assertFalse("the switch off", twitchInAppFor(on.copy(twitchEmbed = false), VnAccess(access = "linked", configured = true, version = "4.6.0")))
        // Both of the plugin's ways of asking go through it.
        val plugin = code("plugins/villanet/VillaNetPlugin.kt")
        val here = plugin.first { it.startsWith("internal fun twitchHere(): Boolean") }
        assertTrue(here, "twitchInAppFor(_snapshot.value, _access.value)" in here)
        val now = plugin.indexOfFirst { it.startsWith("internal fun twitchHereNow(): Boolean") }
        assertTrue(plugin.subList(now, now + 6).any { "twitchInAppFor(snap, me)" in it })
        assertTrue(plugin.none { "twitchInApp(_snapshot" in it || "twitchInApp(snap" in it })
    }

    @Test
    fun aRefusalThatTwitchOutsideAnswersOpensItThere() {
        val refusals = mapOf(
            409 to """{"error":"Twitch streams are not played inside Matty on this server.","code":"conflict"}""",
            403 to """{"error":"Unlock it first.","code":"locked"}""",
            4031 to """{"error":"Link your account first.","code":"watch_only"}""",
            404 to """{"error":"This server does not follow that channel.","code":"not_found"}""",
            429 to """{"error":"Too many.","code":"rate_limited","retryAfterMs":1000}""",
            503 to """{"error":"The store did not answer.","code":"store"}""",
            4032 to """{"error":"Nope.","code":"forbidden"}""",
        )
        val outside = mutableMapOf<Int, Boolean>()
        for ((key, body) in refusals) {
            val status = if (key > 1000) 403 else key
            FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
                val e = runCatching { runBlocking { VillaNetApi(server.client()).twitchWatch("alice_live") } }.exceptionOrNull()
                outside[key] = twitchRefusalGoesOutside(e!!)
            }
        }
        assertEquals(mapOf(409 to true, 403 to true, 4031 to true, 404 to false, 429 to false, 503 to false, 4032 to false), outside)
        assertFalse("no answer at all", twitchRefusalGoesOutside(java.io.IOException("unreachable")))
        // The screen opens Twitch outside and closes on those, as when the server names another host.
        val screen = code("plugins/villanet/TwitchScreen.kt")
        val at = screen.indexOfFirst { it.startsWith("if (twitchRefusalGoesOutside(e))") }
        assertTrue(at >= 0)
        assertTrue(screen[at], "leave(channel)" in screen[at])
    }

    @Test
    fun anAnswerThatLandsInTheBackgroundOnlyCloses() {
        // Twitch opens outside only while Matty is in front.
        assertTrue(twitchGoesOutsideNow(Lifecycle.State.RESUMED))
        assertTrue(twitchGoesOutsideNow(Lifecycle.State.STARTED))
        assertFalse("in the background", twitchGoesOutsideNow(Lifecycle.State.CREATED))
        assertFalse("the screen is gone", twitchGoesOutsideNow(Lifecycle.State.DESTROYED))
        assertFalse(twitchGoesOutsideNow(Lifecycle.State.INITIALIZED))
        // Every answer that sends Twitch outside goes through it, then closes; only the reader's
        // own tap on Open on Twitch (or in OpenTubeX) opens it directly.
        val screen = code("plugins/villanet/TwitchScreen.kt")
        val leave = screen.indexOfFirst { it.startsWith("val leave = @DontMemoize { url: String ->") }
        assertTrue(leave >= 0)
        assertEquals(listOf("if (twitchGoesOutsideNow(lifecycle.currentState)) openOutside(context, url)", "close()", "}"), screen.subList(leave + 1, leave + 4))
        val start = screen.indexOfFirst { it.startsWith("LaunchedEffect(tries) {") }
        val answers = screen.subList(start, screen.indexOfFirst { it.startsWith("val conf = LocalConfiguration.current") })
        assertTrue(answers.toString(), answers.none { "openOutside(" in it })
        assertEquals(3, answers.count { "leave(channel)" in it })
        assertEquals(1, screen.count { "openOutside(context, channel)" in it })
        assertTrue(screen.single { "openOutside(context, channel)" in it }.startsWith("if (channel != null) PillButton(twitchWords(channel)"))
    }

    @Test
    fun theScreenClosesOnlyWhileItIsOnTop() {
        assertTrue(twitchOnTop(Route.Plugin("ceo.villa.matty", mapOf(TWITCH_ARG to "alice_live"))))
        assertTrue("nothing on the stack: closing does nothing", twitchOnTop(null))
        assertFalse("already gone: another screen is not popped", twitchOnTop(Route.Plugin("ceo.villa.matty")))
        assertFalse(twitchOnTop(Route.Settings))
        val screen = code("plugins/villanet/TwitchScreen.kt")
        assertTrue(screen.any { "twitchOnTop((host as? Navigator)?.top)" in it && "pop()" in it })
    }

    /** What a [TwitchHold] did, in order. */
    private class Held {
        val done = mutableListOf<String>()
        val hold = TwitchHold<String>(destroy = { done += "destroy $it" }, streamOn = { done += "stream on" }, streamOff = { done += "stream off" })
    }

    @Test
    fun minimisedThePlayerStopsAtOnceAndOnlyOnce() {
        val h = Held()
        h.hold.started()
        h.hold.playerIn("web")
        h.hold.fullIn { h.done += "full ends" }
        assertTrue(h.hold.fullShown)
        // ON_STOP: the full-screen view goes first, then the player is destroyed, then voice is told.
        h.hold.stop()
        assertEquals(listOf("stream on", "full ends", "destroy web", "stream off"), h.done)
        assertFalse(h.hold.fullShown)
        // The pop's own release, and closing, find nothing left to do.
        h.hold.playerOut("web")
        h.hold.endFull()
        h.hold.stop()
        assertEquals(4, h.done.size)
        // Try again: a new player tells voice again.
        h.hold.playerIn("web2")
        h.hold.playerOut("web2")
        assertEquals(listOf("stream on", "destroy web2", "stream off"), h.done.drop(4))
    }

    @Test
    fun theFullScreenViewIsReleasedOnEveryWayOut() {
        // The page leaves full screen, Back, closing, a dead renderer, Matty minimised: each ends it once.
        val ways = mapOf<String, (TwitchHold<String>) -> Unit>(
            "the page" to { it.endFull() },
            "Back" to { it.endFull() },
            "closing" to { it.stop() },
            "the renderer" to { it.playerOut("web") },
            "minimised" to { it.stop() },
        )
        for ((way, out) in ways) {
            val h = Held()
            h.hold.playerIn("web")
            h.hold.fullIn { h.done += "full ends" }
            out(h.hold)
            assertEquals(way, 1, h.done.count { it == "full ends" })
            assertFalse(way, h.hold.fullShown)
            h.hold.endFull()
            h.hold.stop()
            assertEquals(way, 1, h.done.count { it == "full ends" })
        }
        // A second full-screen view replaces the first, which is ended.
        val h = Held()
        h.hold.fullIn { h.done += "first ends" }
        h.hold.fullIn { h.done += "second ends" }
        assertEquals(listOf("first ends"), h.done)
        h.hold.stop()
        assertEquals(listOf("first ends", "second ends"), h.done)
        // The screen wires it: the player's chrome client hands its view to the hold, the page
        // leaving full screen and Back end it, and closing ends it before the pop.
        val screen = code("plugins/villanet/TwitchScreen.kt")
        assertTrue(screen.contains("override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) = full(view, callback)"))
        assertTrue(screen.contains("override fun onHideCustomView() = hold.endFull()"))
        val show = screen.indexOfFirst { it.startsWith("val showFull = @DontMemoize { full: View, callback: WebChromeClient.CustomViewCallback ->") }
        assertEquals(listOf("hold.showFull(full, twitchWindow(activity), { sidewaysNow }) { callback.onCustomViewHidden() }", "}"), screen.subList(show + 1, show + 3))
        assertTrue(screen.any { "TwitchPlayer(at, hold, onFull = showFull" in it })
        assertTrue(screen.any { it.startsWith("BackHandler(enabled = hold.fullShown)") && "hold.endFull()" in it })
        val close = screen.indexOfFirst { it.startsWith("val close = @DontMemoize {") }
        assertEquals("hold.endFull()", screen[close + 1])
        // The chrome client brings nothing else: the page's dialogs are never shown.
        for (dialog in listOf("onJsAlert(", "onJsConfirm(", "onJsPrompt(")) {
            val line = screen.first { it.startsWith("override fun $dialog") }
            assertTrue(line, "result.cancel(); return true" in line)
        }
    }

    /** The window a full-screen view goes on, as it was used, in order. */
    private class Window(val done: MutableList<String>) : TwitchWindow<String> {
        override fun cover(full: String) { done += "cover $full" }
        override fun uncover(full: String) { done += "uncover $full" }
        override fun hideBars() { done += "bars aside" }
        override fun showBars() { done += "bars back" }
    }

    @Test
    fun thePlayersFullScreenGoesUpAndComesDownOnceOnEachWayOut() {
        val ways = mapOf<String, (TwitchHold<String>) -> Unit>(
            "the page leaves full screen" to { it.endFull() },
            "Back" to { it.endFull() },
            "closing" to { it.endFull() },
            "a dead renderer" to { it.playerOut("web") },
            "Matty minimised" to { it.stop() },
        )
        for ((way, out) in ways) {
            for (sideways in listOf(false, true)) {
                val h = Held()
                val window = Window(h.done)
                h.hold.playerIn("web")
                h.done.clear()
                h.hold.showFull("full", window, { sideways }) { h.done += "player told" }
                // Up: over the whole window, the system bars aside, and Back ends it first.
                assertEquals(way, listOf("cover full", "bars aside"), h.done)
                assertTrue(way, h.hold.fullShown)
                h.done.clear()
                out(h.hold)
                // Down once: the view off the window, the bars back unless the screen is sideways
                // (the player fills it then), and the player told once.
                val down = if (sideways) listOf("uncover full", "player told") else listOf("uncover full", "bars back", "player told")
                assertEquals("$way, sideways $sideways", down, h.done.filterNot { it.startsWith("destroy") || it.startsWith("stream") })
                assertFalse(way, h.hold.fullShown)
                h.done.clear()
                h.hold.endFull()
                h.hold.playerOut("web")
                h.hold.stop()
                assertTrue("$way: nothing more: ${h.done}", h.done.none { it.startsWith("uncover") || it.startsWith("bars") || it == "player told" })
            }
        }
        // No window to put it on: the player is told at once that it is not shown.
        val h = Held()
        h.hold.showFull("full", null, { false }) { h.done += "player told" }
        assertEquals(listOf("player told"), h.done)
        assertFalse(h.hold.fullShown)
        // A second view replaces the first, which comes down first.
        val two = Held()
        val window = Window(two.done)
        two.hold.showFull("one", window, { false }) { two.done += "one told" }
        two.hold.showFull("two", window, { false }) { two.done += "two told" }
        assertEquals(listOf("cover one", "bars aside", "uncover one", "bars back", "one told", "cover two", "bars aside"), two.done)
        assertTrue(two.hold.fullShown)
    }

    @Test
    fun fullScreenComesFromTurningThePhoneNotFromAButton() {
        // The player page gives Twitch's player no full screen of its own: the manuals say that
        // turning the phone sideways fills the screen, and no word of a full-screen button.
        val docs = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "docs") }.first { File(it, "FEATURES.md").isFile }
        val features = File(docs, "FEATURES.md").readText().replace(Regex("\\s+"), " ")
        assertTrue(features.contains("played in Twitch's own player on a screen of their own inside Matty, full screen when you turn the phone sideways, its cached files deleted when the screen closes"))
        for (doc in listOf("FEATURES.md", "PLUGINS.md")) {
            val text = File(docs, doc).readText().replace(Regex("\\s+"), " ")
            assertFalse(doc, text.contains("full-screen button"))
        }
        // The app still handles a page that asks for full screen, and its comments say just that.
        val comments = File(main, "plugins/villanet/TwitchScreen.kt").readText()
        assertFalse(comments.contains("full-screen button"))
        assertTrue(comments.contains("If the page asks for full screen"))
    }

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun code(file: String) = File(main, file).readText().lines().map { it.trim() }
        .filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    @Test
    fun theWebViewIsKeptToWhatTwitchsPlayerNeeds() {
        val screen = code("plugins/villanet/TwitchScreen.kt")
        for (line in listOf(
            "settings.javaScriptEnabled = true",
            "settings.domStorageEnabled = true",
            "settings.allowFileAccess = false",
            "settings.allowContentAccess = false",
            "settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW",
            "settings.useWideViewPort = true",
            "settings.setSupportMultipleWindows(false)",
            "settings.javaScriptCanOpenWindowsAutomatically = false",
            "CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)",
            "isSaveEnabled = false",
        )) assertTrue(line, screen.contains(line))
        assertTrue("no JavaScript interface", screen.none { "addJavascriptInterface" in it })
        // The page's own viewport sets the width and the scale: nothing fits it again from outside.
        assertTrue("no overview mode", screen.none { "loadWithOverviewMode" in it })
        // The WebView fills the space Compose gives it, so the page is laid out at its real height
        // (without its own layout params it is WRAP_CONTENT, and the page is 0 px high).
        val made = screen.indexOfFirst { it.startsWith("WebView(context).apply {") }
        val params = screen.indexOfFirst {
            it == "layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)"
        }
        val load = screen.indexOfFirst { it == "loadUrl(page)" }
        assertTrue("layout params set in the factory before the page loads", made in 0 until params && params < load)
        // A renderer that dies takes only the player: handled, and the screen says so.
        val gone = screen.indexOfFirst { it.startsWith("override fun onRenderProcessGone(") }
        assertTrue(gone >= 0)
        assertTrue(screen.subList(gone, gone + 8).contains("return true"))
        assertTrue(screen.any { "\"The player stopped.\"" in it })
        // Destroyed with the screen, through the hold, which destroys it once.
        assertTrue(screen.any { it.startsWith("onRelease = {") && "hold.playerOut(it)" in it })
        assertTrue(screen.any { "destroy = { it.destroyPlayer() }" in it })
        assertTrue(screen.any { it.startsWith("onDispose {") && "hold.stop()" in it })
        // Minimised, the observer itself stops the player (Compose's clock stops with Matty, and an
        // exit animation with it): its view and WebView go, voice is told, and only then the pop.
        val stop = screen.indexOfFirst { "Lifecycle.Event.ON_STOP" in it }
        assertTrue(stop >= 0)
        val then = screen.subList(stop, stop + 6)
        val stops = then.indexOfFirst { it == "hold.stop()" }
        val pops = then.indexOfFirst { it == "close()" }
        assertTrue(then.toString(), stops >= 0 && pops > stops)
        // Its WebView's files go with it: Twitch's cached files do not outlive the screen.
        val destroy = screen.indexOfFirst { it.startsWith("private fun WebView.destroyPlayer()") }
        val body = screen.subList(destroy, destroy + 8)
        val clears = body.indexOfFirst { "clearCache(true)" in it }
        assertTrue(body.toString(), clears >= 0 && clears < body.indexOfFirst { "destroy()" in it })
        // A stream beside voice: the rule every stream keeps; the plugin's own stops.
        assertTrue(screen.contains("plugin.stop()"))
        assertTrue(screen.any { "streamOn = { plugin.voice.streamStarting() }" in it })
        assertTrue(screen.any { "streamOff = { plugin.voice.streamStopped() }" in it })
        // The URL comes from a fresh ask for each WebView, never from saved state.
        assertTrue(screen.none { "rememberSaveable" in it })
    }

    @Test
    fun outsideIsAViewIntentFirstSoTheTwitchAppTakesIt() {
        val out = code("plugins/villanet/TwitchScreen.kt")
        val at = out.indexOfFirst { it.startsWith("internal fun openOutside(") }
        assertTrue(at >= 0)
        val body = out.subList(at, at + 14)
        val view = body.indexOfFirst { "Intent.ACTION_VIEW" in it }
        val tab = body.indexOfFirst { "CustomTabsIntent" in it }
        assertTrue("ACTION_VIEW first, a Custom Tab only when nothing else can", view in 0 until tab)
        val app = body.indexOfFirst { "!toTwitch && openInLinkApp(context, url)) return" in it }
        assertTrue("OpenTubeX before both, where Settings has it", app in 0 until view)
        assertTrue("a way out of Twitch's own player stays with Twitch", out.any { "onOutside = { openOutside(context, it, toTwitch = true) }" in it })
        val ui = panelSource()
        assertFalse("no Twitch tap goes through openUrl", ui.contains("host.openUrl(\"https://www.twitch.tv/"))
    }
}
