package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.plugins.villanet.AccountSignIn
import ceo.villa.matty.plugins.villanet.AccountStep
import ceo.villa.matty.plugins.villanet.CONNECT_ARG
import ceo.villa.matty.plugins.villanet.HeldNow
import ceo.villa.matty.plugins.villanet.SignInAsks
import ceo.villa.matty.plugins.villanet.SignInEnd
import ceo.villa.matty.plugins.villanet.SignInPhase
import ceo.villa.matty.plugins.villanet.SignInService
import ceo.villa.matty.plugins.villanet.SignInStep
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnAccountLost
import ceo.villa.matty.plugins.villanet.VnAppConnect
import ceo.villa.matty.plugins.villanet.VnMe
import ceo.villa.matty.plugins.villanet.VnMeAccount
import ceo.villa.matty.plugins.villanet.VnMeTwitch
import ceo.villa.matty.plugins.villanet.VnSteamStatus
import ceo.villa.matty.plugins.villanet.VnTwitchLost
import ceo.villa.matty.plugins.villanet.VnAccounts
import ceo.villa.matty.plugins.villanet.VnHytaleService
import ceo.villa.matty.plugins.villanet.VnSteamService
import ceo.villa.matty.plugins.villanet.VnTwitchService
import ceo.villa.matty.plugins.villanet.accountRows
import ceo.villa.matty.plugins.villanet.accountsHint
import ceo.villa.matty.plugins.villanet.appConnect
import ceo.villa.matty.plugins.villanet.appFinish
import ceo.villa.matty.plugins.villanet.connectOnTop
import ceo.villa.matty.plugins.villanet.connectSettled
import ceo.villa.matty.plugins.villanet.connectWords
import ceo.villa.matty.plugins.villanet.connectedAs
import ceo.villa.matty.plugins.villanet.disconnectAccount
import ceo.villa.matty.plugins.villanet.disconnectWarning
import ceo.villa.matty.plugins.villanet.disconnected
import ceo.villa.matty.plugins.villanet.dismissAccountNotice
import ceo.villa.matty.plugins.villanet.lostAccounts
import ceo.villa.matty.plugins.villanet.lostWords
import ceo.villa.matty.plugins.villanet.signInAnswer
import ceo.villa.matty.plugins.villanet.signInBegins
import ceo.villa.matty.plugins.villanet.signInEnds
import ceo.villa.matty.plugins.villanet.signInRefused
import ceo.villa.matty.plugins.villanet.signInStep
import ceo.villa.matty.plugins.villanet.steamWords
import ceo.villa.matty.plugins.villanet.windowWords
import ceo.villa.matty.ui.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Connecting a Twitch, Steam or Hytale account: which rows a reader gets, a window that goes only
 * where a sign-in may, an answer caught at one exact address and never loaded, and every way it
 * can end.
 */
class AccountSignInTest {
    private val server = "https://chat.example.test/chat".toHttpUrl()
    private val finishAt = "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/steam/callback"

    // ---- the rows ----

    @Test
    fun aReaderGetsTheRowsTheyCanDoSomethingWith() {
        val open = VnMeAccount(available = true)
        val me = VnMe(twitch = VnMeTwitch(available = true), steam = open, hytale = open)
        assertEquals(listOf("Twitch", "Steam", "Hytale"), accountRows(me, linked = true, steam = null).map { it.service.title })
        assertTrue(accountRows(me, linked = true, steam = null).all { it.step == AccountStep.Connect && it.name == null })
        assertTrue("connecting is for people who linked a stream", accountRows(me, linked = false, steam = null).isEmpty())
        // What is connected can be taken back by anybody.
        val held = VnMe(twitch = VnMeTwitch(available = false, login = "alice_live", displayName = "Alice"), steam = open.copy(connected = true, name = "Alice S"))
        val rows = accountRows(held, linked = false, steam = null)
        assertEquals(listOf(AccountStep.Disconnect, AccountStep.Disconnect), rows.map { it.step })
        assertEquals(listOf("Alice", "Alice S"), rows.map { it.name })
        assertEquals("Twitch is switched off here", rows[0].line)
        // An admin keeps them from it: no row. Not set up: only an admin is told, and why.
        assertTrue(accountRows(VnMe(steam = open.copy(blocked = true)), linked = true, steam = null).isEmpty())
        val closed = VnMe(steam = VnMeAccount(problem = "The Site URL is not https."))
        assertTrue(accountRows(closed, linked = true, steam = null).isEmpty())
        val told = accountRows(closed.copy(isAdmin = true), linked = true, steam = null).single()
        assertEquals("Not available: The Site URL is not https." to AccountStep.None, told.line to told.step)
        assertTrue(accountRows(VnMe(hytale = VnMeAccount(), isAdmin = true), linked = true, steam = null).single().line.endsWith("Hytale is not set up on this server yet."))
        assertTrue(accountRows(VnMe(), linked = true, steam = null).isEmpty())
    }

    @Test
    fun theYouTabLeadsToThem() {
        assertEquals("Twitch, Steam and Hytale", accountsHint(VnAccounts(twitch = VnTwitchService(on = true), steam = VnSteamService(on = true), hytale = VnHytaleService(on = true))))
        assertEquals("Steam and Hytale", accountsHint(VnAccounts(steam = VnSteamService(on = true), hytale = VnHytaleService(on = true))))
        assertEquals("Steam", accountsHint(VnAccounts(steam = VnSteamService(on = true))))
        assertEquals("a server with none of them has no row", null, accountsHint(VnAccounts()))
        assertEquals("nor has one that Matty knows nothing of", null, accountsHint(null))
        // A server before 4.14.0 says it of Twitch only in what it tells the reader of themselves.
        fun me(blocked: Boolean = false) = VnMe(twitch = VnMeTwitch(available = true, blocked = blocked))
        assertEquals("Twitch and Steam", accountsHint(VnAccounts(steam = VnSteamService(on = true)), me()))
        assertEquals("Twitch", accountsHint(VnAccounts(), me()))
        assertEquals(null, accountsHint(VnAccounts(), me(blocked = true)))
        assertEquals("nor where the reader may not watch", null, accountsHint(null, me()))
        val main = File("src/main/java/ceo/villa/matty")
        val you = File(main, "ui/profile/Profile.kt").readText().substringAfter("fun YouScreen(")
        val row = you.indexOf("p.YouRows(nav)")
        assertTrue("right under your profile", row > you.indexOf("\"Your profile\"") && row < you.indexOf("\"Saved messages\""))
        val plugin = File(main, "plugins/villanet/VillaNetPlugin.kt").readText()
        assertTrue("override fun YouRows(host: PluginHost) = ConnectedAccountsRow(this, host)" in plugin)
        // Its own page, and asked for first: the other arguments of the reader's page open that one.
        assertTrue(plugin.indexOf("args[YOU_ARG] == YOU_ACCOUNTS").let { it >= 0 && it < plugin.indexOf("args[YOU_ARG] != null") })
        val page = File(main, "plugins/villanet/VillaNetYou.kt").readText()
        assertTrue("host.openPanel(VILLANET_ID, mapOf(YOU_ARG to YOU_ACCOUNTS))" in page && "YouAccountsSection(plugin, host, alone = true)" in page)
    }

    @Test
    fun aConnectedRowSaysWhatOthersSee() {
        fun line(me: VnMe, s: VnSteamStatus? = null) = accountRows(me, linked = true, steam = s).single()
        val steam = VnMe(steam = VnMeAccount(available = true, connected = true, name = "Alice"))
        assertEquals("Playing Hades", line(steam, VnSteamStatus(state = "online", inGame = true, game = "Hades")).line)
        assertEquals("In a game", steamWords(VnSteamStatus(inGame = true)))
        assertEquals("Online", steamWords(VnSteamStatus(state = "online")))
        assertEquals("", steamWords(VnSteamStatus()))
        assertEquals("", line(steam).line)
        assertEquals("Your profile is private, so people here see you as offline", line(VnMe(steam = VnMeAccount(available = true, connected = true, name = "Alice", hidden = true)), VnSteamStatus(state = "online")).line)
        val live = line(VnMe(twitch = VnMeTwitch(available = true, login = "alice_live", live = true)))
        assertEquals("alice_live", live.name)
        assertEquals("Live now", live.line)
        assertNull(connectedAs(steam, SignInService.Hytale))
        assertNull(connectedAs(null, SignInService.Steam))
    }

    @Test
    fun anAccountSomebodyElseConnectedIsSaidNewestFirst() {
        val me = VnMe(
            twitch = VnMeTwitch(available = true, lost = VnTwitchLost("alice_live", at = 5)),
            steam = VnMeAccount(available = true, lost = VnAccountLost("Alice", at = 9)),
            hytale = VnMeAccount(blocked = true, lost = VnAccountLost("AliceH", at = 20)),
        )
        val lost = lostAccounts(me)
        assertEquals(listOf(SignInService.Steam, SignInService.Twitch), lost.map { it.service })
        assertEquals("Your Steam account Alice was connected to another Mattermost account on 1 May 2026. If that was not you, tell an admin.", lostWords(lost[0], "1 May 2026"))
        assertEquals("Your Steam account was connected to another Mattermost account. If that was not you, tell an admin.", lostWords(lost[0].copy(name = ""), ""))
        assertTrue(lostAccounts(VnMe()).isEmpty())
    }

    @Test
    fun everyServiceHasItsWords() {
        for (s in SignInService.entries) {
            val all = connectWords(s, "VillaNET") + windowWords(s) + disconnectWarning(s, "Alice", "VillaNET") + disconnected(s, "VillaNET")
            for (words in all) {
                assertTrue(words, words.endsWith("."))
                assertFalse(words, words.contains('\u2014') || words.contains('!'))
            }
            assertTrue(disconnectWarning(s, "Alice", "VillaNET").contains("Alice"))
            assertEquals(s, SignInService.of(s.id))
        }
        assertTrue(disconnectWarning(SignInService.Twitch, "Alice", "VillaNET").contains("your Twitch hours"))
        assertEquals("the server has no name for it yet", "Your Steam account is connected to VillaNET. Disconnecting removes it.", disconnectWarning(SignInService.Steam, "", "VillaNET"))
        assertNull(SignInService.of("github"))
        assertNull(SignInService.of(null))
    }

    // ---- the window's rules ----

    @Test
    fun aSignInBeginsAtTheServiceItselfOverHttps() {
        val nowhere = { _: okhttp3.HttpUrl -> false }
        assertTrue(signInBegins(SignInService.Steam, "https://steamcommunity.com/openid/login?openid.mode=checkid_setup", nowhere))
        assertTrue(signInBegins(SignInService.Twitch, "https://id.twitch.tv/oauth2/authorize?client_id=x", nowhere))
        assertTrue(signInBegins(SignInService.Hytale, "https://connect.accounts.hytale.com/oauth2/auth", nowhere))
        for (bad in listOf(
            "http://steamcommunity.com/openid/login", "https://steamcommunity.com.evil.example/openid", "https://evilsteamcommunity.com/", "https://steamcommunity.com@evil.example/",
            "javascript:alert(1)", "file:///sdcard/x", "", "steam://open",
        )) assertFalse(bad, signInBegins(SignInService.Steam, bad, nowhere))
        assertFalse("Steam's page for Twitch", signInBegins(SignInService.Twitch, "https://steamcommunity.com/openid/login", nowhere))
        assertTrue("a developer's own server", signInBegins(SignInService.Steam, "http://10.0.2.2:9000/openid", { it.host == "10.0.2.2" }))
    }

    @Test
    fun aSignInEndsAtThePluginsOwnAddressForTheService() {
        fun ends(given: String, service: SignInService = SignInService.Steam, at: String = server.toString()) = signInEnds(service, given.toHttpUrl(), at.toHttpUrl())
        assertEquals(SignInEnd.Here, ends(finishAt))
        assertEquals("written another way", SignInEnd.Here, ends("HTTPS://CHAT.example.test:443/chat/plugins/ceo.villa.matty/api/v1/steam/callback"))
        assertEquals("at the root of a name", SignInEnd.Here, ends("https://a.example/plugins/ceo.villa.matty/api/v1/steam/callback", at = "https://a.example/"))
        // Every server with the plugin has such an address: what comes back there is that server's own, and no other's to have.
        for (other in listOf(
            "https://other.example/chat/plugins/ceo.villa.matty/api/v1/steam/callback", "https://chat.example.test:8443/chat/plugins/ceo.villa.matty/api/v1/steam/callback",
            "http://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/steam/callback", "https://chat.example.test/plugins/ceo.villa.matty/api/v1/steam/callback",
            "https://chat.example.test/other/plugins/ceo.villa.matty/api/v1/steam/callback", "https://chat.example.test.evil.example/chat/plugins/ceo.villa.matty/api/v1/steam/callback",
        )) assertEquals(other, SignInEnd.Elsewhere, ends(other))
        for (other in listOf(
            "https://shop.example/auth/steam/callback", "https://shop.example/", "https://shop.example/?next=/plugins/ceo.villa.matty/api/v1/steam/callback",
            "https://chat.example.test/plugins/ceo.villa.matty/api/v1/twitch/callback", "https://chat.example.test/plugins/ceo.villa.matty/api/v1/steam/callback/x",
        )) assertEquals(other, SignInEnd.Nowhere, ends(other))
        // A developer's own server goes by a name on the phone and another on the computer.
        val dev = { u: okhttp3.HttpUrl -> u.host in setOf("10.0.2.2", "localhost") }
        fun atDev(given: String) = signInEnds(SignInService.Steam, "$given/plugins/ceo.villa.matty/api/v1/steam/callback".toHttpUrl(), "http://10.0.2.2:8065".toHttpUrl(), dev)
        assertEquals(SignInEnd.Here, atDev("http://localhost:8065"))
        assertEquals(SignInEnd.Elsewhere, atDev("https://chat.example.test"))
    }

    @Test
    fun aSignInForAnotherServerIsNeverOpened() {
        val theirs = "https://other.example:8443/plugins/ceo.villa.matty/api/v1/steam/callback"
        val asks = Asks(steamAt.copy(finishAt = theirs))
        val s = signIn(asks)
        s.begin()
        val over = s.phase as SignInPhase.Over
        assertTrue(over.words, "other.example:8443" in over.words && "chat.example.test/chat" in over.words)
        assertTrue("what can be done", over.words.endsWith("Sign in to Matty at other.example:8443, or connect it there in a browser."))
        assertFalse("the same again would be refused again", over.again)
        s.caught("state=1")
        assertTrue("nothing is handed over", asks.handed.isEmpty())
    }

    @Test
    fun theAnswerIsTakenOnlyAtTheVeryAddressAndAsItWasWritten() {
        assertEquals("state=a%2Bb&openid.sig=x+y%3D", signInAnswer("$finishAt?state=a%2Bb&openid.sig=x+y%3D#top", finishAt))
        assertEquals("", signInAnswer(finishAt, finishAt))
        assertEquals("the same address written another way", "a=1", signInAnswer("HTTPS://CHAT.example.test:443/chat/plugins/ceo.villa.matty/api/v1/steam/callback?a=1", finishAt))
        assertEquals("a question mark in the answer stays", "u=x?y", signInAnswer("$finishAt?u=x?y", finishAt))
        for (other in listOf(
            "http://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/steam/callback?a=1",
            "https://chat.example.test:8443/chat/plugins/ceo.villa.matty/api/v1/steam/callback?a=1",
            "https://chat.example.test.evil.example/chat/plugins/ceo.villa.matty/api/v1/steam/callback?a=1",
            "https://evil.example/?next=$finishAt",
            "$finishAt/?a=1", "${finishAt}x?a=1", "https://chat.example.test/chat/plugins/ceo.villa.matty/api/v1/twitch/callback?a=1",
            finishAt.replace("callback", "Callback"), "https://user:pass@chat.example.test/chat/plugins/ceo.villa.matty/api/v1/steam/callback?a=1", "about:blank", "",
        )) assertNull(other, signInAnswer(other, finishAt))
    }

    @Test
    fun theWindowGoesOnlyWhereASignInMay() {
        val https = { u: okhttp3.HttpUrl -> u.isHttps }
        fun step(target: String, main: Boolean = true) = signInStep(target, finishAt, main, https)
        assertEquals(SignInStep.Go, step("https://www.twitch.tv/login?x=1"))
        assertEquals(SignInStep.Finish, step("$finishAt?code=1"))
        // A frame inside the page can't end the sign-in.
        assertEquals(SignInStep.Go, step("$finishAt?code=1", main = false))
        assertEquals(SignInStep.Unsafe, step("http://steamcommunity.com/"))
        assertEquals(SignInStep.Drop, step("http://steamcommunity.com/", main = false))
        for (app in listOf("steam://openurl/x", "intent://x#Intent;end", "market://details?id=x", "javascript:1", "file:///x", "content://x", "data:text/html,x", "about:blank", "blob:https://a/b"))
            assertEquals(app, SignInStep.Drop, step(app))
        for (own in listOf("about:blank", "about:srcdoc", "blob:https://a/b", "data:text/html,x")) assertEquals(own, SignInStep.Go, step(own, main = false))
        for (app in listOf("file:///x", "content://x", "javascript:1", "intent://x")) assertEquals(app, SignInStep.Drop, step(app, main = false))
    }

    // ---- one sign-in from its start to each of its ends ----

    private class Asks(var at: VnAppConnect) : SignInAsks {
        val said = mutableListOf<String>()
        val handed = mutableListOf<String>()
        var begins = 0
        var refusal: Exception? = null
        var held: HeldNow? = HeldNow(null)
        var waits: CompletableDeferred<Unit>? = null
        var finishes: () -> String = { "Alice" }
        override suspend fun begin(): VnAppConnect { begins++; waits?.await(); refusal?.let { throw it }; return at }
        override suspend fun finish(query: String): String { handed += query; waits?.await(); return finishes() }
        override suspend fun connectedNow(): HeldNow? = held
        override fun words(e: Throwable): String = (e as? VillaNetException)?.serverMessage ?: "No answer."
        override fun refused(e: Throwable): Boolean = signInRefused(e)
        override fun tell(words: String) { said += words }
    }

    private val steamAt = VnAppConnect("https://steamcommunity.com/openid/login", finishAt, 600)
    private var time = 1_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private fun signIn(asks: Asks, service: SignInService = SignInService.Steam) = AccountSignIn(service, asks, scope, server, { time })

    @Test
    fun aSignInGoesThroughAndSaysWhoIsConnected() {
        val asks = Asks(steamAt)
        val s = signIn(asks)
        assertEquals(SignInPhase.Explain, s.phase)
        s.caught("early")
        assertEquals("nothing is taken before a page is open", SignInPhase.Explain, s.phase)
        s.begin()
        assertEquals(SignInPhase.Window(steamAt.url, finishAt, 601_000), s.phase)
        s.begin()
        assertEquals("a second tap asks nothing", 1, asks.begins)
        s.caught("state=1")
        s.caught("state=2")
        assertEquals("the answer is handed over once", listOf("state=1"), asks.handed)
        assertEquals(SignInPhase.Done, s.phase)
        assertEquals(listOf("Steam is connected as Alice."), asks.said)
    }

    @Test
    fun aRefusalIsSaidInTheServersWordsAndCanBeStartedAgain() {
        val asks = Asks(steamAt).apply { refusal = VillaNetException("full", "x", 409, "This server already has 100 Steam accounts connected, which is as many as it keeps.") }
        val s = signIn(asks)
        s.begin()
        assertEquals(SignInPhase.Over("This server already has 100 Steam accounts connected, which is as many as it keeps."), s.phase)
        asks.refusal = null
        s.begin()
        assertTrue(s.phase is SignInPhase.Window)
        // The reader said no on Steam's page: the server says so.
        asks.finishes = { throw VillaNetException("cancelled", "x", 400, "You cancelled on Steam, so nothing was connected.") }
        asks.held = HeldNow("Alice")
        s.caught("openid.mode=cancel")
        assertEquals("a refusal is final: what is held isn't asked", SignInPhase.Over("You cancelled on Steam, so nothing was connected."), s.phase)
        assertTrue(asks.said.isEmpty())
    }

    @Test
    fun anAnswerThatNeverCameIsAskedAbout() {
        val asks = Asks(steamAt).apply { finishes = { throw IOException("timeout") } }
        val s = signIn(asks)
        s.begin()
        s.caught("state=1")
        assertEquals(SignInPhase.Over("No answer."), s.phase)
        // Nor does the server say what became of it: that isn't said to be nothing.
        asks.held = null
        s.begin()
        s.caught("state=1")
        val unsure = s.phase as SignInPhase.Over
        assertTrue(unsure.unsure)
        assertTrue(unsure.hint.startsWith("It may be connected all the same."))
        // The server finished, though its answer was lost on the way.
        asks.held = HeldNow("Alice")
        s.begin()
        s.caught("state=2")
        assertEquals(SignInPhase.Done, s.phase)
        assertEquals(listOf("Steam is connected as Alice."), asks.said)
    }

    /**
     * A connection that breaks with the server's answer on its way has the network client send the
     * request again by itself, and the second one is told that the sign-in was used already.
     */
    @Test
    fun aFinishTheNetworkSentTwiceIsAskedAbout() = runBlocking {
        val used = "This Twitch sign-in was already used, or took longer than 10 minutes. Start again."
        val sent = AtomicInteger()
        val e = ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) (runCatching { server.accept() }.getOrNull() ?: break).use { s ->
                    val input = s.getInputStream().buffered()
                    while (true) {
                        val head = StringBuilder()
                        while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) return@use; head.append(b.toChar()) }
                        repeat(Regex("(?im)^content-length:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0) { input.read() }
                        // The first one is taken, and the line goes dead before it is answered.
                        if ("/app-finish" in head && sent.incrementAndGet() == 1) return@use
                        val (code, body) = if ("/app-finish" in head) 400 to """{"error":"$used","code":"expired"}""" else 200 to "{}"
                        s.getOutputStream().apply { write("HTTP/1.1 $code Answer\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body".toByteArray()); flush() }
                    }
                }
            }
            val api = VillaNetApi(MattermostClient("http://127.0.0.1:${server.localPort}", "token", OkHttpClient()))
            api.appConnect(SignInService.Twitch)
            runCatching { api.appFinish(SignInService.Twitch, "code=1&state=1") }.exceptionOrNull()!!
        }
        assertEquals("sent again without a word", 2, sent.get())
        assertEquals("expired", (e as VillaNetException).code)
        // So it isn't the last word, as the others are.
        assertFalse(signInRefused(e))
        assertTrue(signInRefused(VillaNetException("cancelled", "x", 400, "You cancelled on Steam, so nothing was connected.")))
        assertFalse(signInRefused(VillaNetException("", "Matty returned 502", 502)))
        assertFalse(signInRefused(IOException("timeout")))
        val asks = Asks(steamAt).apply { finishes = { throw e }; held = HeldNow("Alice") }
        val s = signIn(asks)
        s.begin()
        s.caught("state=1")
        assertEquals("the first one went through", SignInPhase.Done, s.phase)
        assertEquals(listOf("Steam is connected as Alice."), asks.said)
        // Really used up, or too late: said as the server says it.
        asks.held = HeldNow(null)
        val t = signIn(asks)
        t.begin()
        t.caught("state=1")
        assertEquals(SignInPhase.Over(used), t.phase)
    }

    @Test
    fun aScreenWithNothingLeftToAskCloses() {
        for (idle in listOf(SignInPhase.Explain, SignInPhase.Over("No answer."))) {
            assertTrue("$idle", connectSettled(idle, connected = true))
            assertFalse("$idle", connectSettled(idle, connected = false))
        }
        for (busy in listOf(SignInPhase.Asking, SignInPhase.Window(steamAt.url, finishAt, 1), SignInPhase.Finishing, SignInPhase.Done)) assertFalse("$busy", connectSettled(busy, connected = true))
        val screen = code("plugins/villanet/ConnectScreen.kt")
        assertTrue("as the reader's document changes, not only as the screen opens", "val settled = connectSettled(phase, connectedAs(me, service) != null)" in screen)
        assertTrue("LaunchedEffect(settled) { if (settled) close() }" in screen)
    }

    @Test
    fun theTimeRunsOut() {
        val asks = Asks(steamAt.copy(expiresIn = 0))
        val s = signIn(asks)
        assertEquals("nothing is open", 0, s.left())
        s.begin()
        assertEquals("ten minutes where the server doesn't say", 600_000, s.left())
        time += 599_999
        assertFalse(s.expire())
        assertEquals(1, s.left())
        time += 1
        assertTrue(s.expire())
        assertTrue((s.phase as SignInPhase.Over).words.startsWith("The time for signing in ran out"))
        s.caught("late")
        assertTrue("and nothing late is taken", asks.handed.isEmpty())
    }

    @Test
    fun closingThePageSaysNothingWasConnected() {
        val s = signIn(Asks(steamAt))
        s.closed()
        assertEquals("nothing to close", SignInPhase.Explain, s.phase)
        s.begin()
        s.closed()
        assertEquals(SignInPhase.Over("You closed Steam's page before it was finished, so nothing was connected."), s.phase)
        val h = signIn(Asks(VnAppConnect("https://connect.accounts.hytale.com/oauth2/auth", finishAt.replace("steam", "hytale"), 600)), SignInService.Hytale)
        h.begin()
        h.closed()
        assertTrue((h.phase as SignInPhase.Over).hint.contains("Redirect URI"))
        s.begin()
        s.failed("Couldn't open Steam's page.")
        assertEquals(SignInPhase.Over("Couldn't open Steam's page."), s.phase)
    }

    @Test
    fun anAddressThatIsNotTheServicesIsNotOpened() {
        for (at in listOf(
            steamAt.copy(url = "https://evil.example/steam"), steamAt.copy(url = "http://steamcommunity.com/openid/login"), steamAt.copy(url = ""),
            steamAt.copy(finishAt = ""), steamAt.copy(finishAt = finishAt.replace("https:", "http:")),
            // The answer to a sign-in for another site is not the server's to have.
            steamAt.copy(finishAt = "https://shop.example/auth/steam/callback"),
        )) {
            val s = signIn(Asks(at))
            s.begin()
            assertTrue("$at", s.phase is SignInPhase.Over)
        }
    }

    @Test
    fun leavingStopsWhatHasntBeenHandedOverAndFinishesWhatHas() {
        // Asked for, and left: nothing opens.
        val asks = Asks(steamAt).apply { waits = CompletableDeferred() }
        val s = signIn(asks)
        s.begin()
        s.leave()
        asks.waits?.complete(Unit)
        assertEquals(SignInPhase.Asking, s.phase)
        s.begin()
        assertEquals(1, asks.begins)
        // Handed over, and left: it goes to the end, and what came of it is said wherever the reader is.
        for (ok in listOf(true, false)) {
            val on = Asks(steamAt)
            val t = signIn(on)
            t.begin()
            on.waits = CompletableDeferred()
            if (!ok) on.finishes = { throw VillaNetException("busy", "x", 503, "Steam asked Matty to wait.") }
            t.caught("state=1")
            assertEquals(SignInPhase.Finishing, t.phase)
            t.leave()
            on.waits?.complete(Unit)
            assertEquals(listOf(if (ok) "Steam is connected as Alice." else "Steam is not connected. Steam asked Matty to wait."), on.said)
        }
    }

    // ---- what is asked of the server ----

    @Test
    fun theRoutesAreAskedAsTheServerTakesThem() = runBlocking {
        val sent = mutableListOf<String>()
        fun api(body: String): VillaNetApi {
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val r = chain.request()
                sent += "${r.method} ${r.url.encodedPath.substringAfter("/api/v1")} ${r.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()}".trim()
                Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
            }.build()
            return VillaNetApi(MattermostClient("https://chat.example.test", "token", http))
        }
        val at = api("""{"url":"https://id.twitch.tv/oauth2/authorize?x=1","finishAt":"$finishAt","expiresIn":600}""").appConnect(SignInService.Twitch)
        assertEquals(VnAppConnect("https://id.twitch.tv/oauth2/authorize?x=1", finishAt, 600), at)
        val twitch = api("""{"ok":true,"account":{"available":true,"login":"alice_live","displayName":"Alice","live":false,"blocked":false}}""").appFinish(SignInService.Twitch, "code=a%2Bb&state=\"")
        assertEquals("Alice", twitch.account?.shown)
        val steam = api("""{"ok":true,"account":{"available":true,"connected":true,"name":"Alice S","url":"https://steamcommunity.com/profiles/1"}}""").appFinish(SignInService.Steam, "")
        assertEquals("Alice S", steam.account?.shown)
        api("""{"ok":true}""").disconnectAccount(SignInService.Hytale)
        api("""{"ok":true}""").dismissAccountNotice(SignInService.Steam)
        assertEquals(
            listOf(
                "POST /twitch/app-connect {}", """POST /twitch/app-finish {"query":"code=a%2Bb&state=\""}""", """POST /steam/app-finish {"query":""}""",
                "DELETE /hytale/link", "POST /steam/notice {}",
            ), sent,
        )
    }

    // ---- the window itself ----

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private fun code(name: String) = File(main, name).readText().lines().map { it.trim() }.filterNot { it.startsWith("//") || it.startsWith("*") || it.startsWith("/*") }

    @Test
    fun theWindowHasNoWayIntoThePhoneAndLeavesNothingBehind() {
        val screen = code("plugins/villanet/ConnectScreen.kt")
        for (line in listOf(
            "settings.allowFileAccess = false", "settings.allowContentAccess = false", "settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW",
            "settings.setSupportMultipleWindows(false)", "settings.javaScriptCanOpenWindowsAutomatically = false", "settings.setGeolocationEnabled(false)", "isSaveEnabled = false",
            "settings.safeBrowsingEnabled = true", "cookies.setAcceptThirdPartyCookies(this, service.framesNeedCookies)", "handler.cancel()", "SecureWindow.hold(activity)",
        )) assertTrue(line, line in screen)
        for (never in listOf("addJavascriptInterface", "addWebMessageListener", "evaluateJavascript", "allowUniversalAccessFromFileURLs = true", "setDownloadListener", "Log.", "handler.proceed"))
            assertTrue(never, screen.none { never in it })
        // Only Hytale's page can't do without cookies for what it frames.
        assertEquals(listOf(SignInService.Hytale), SignInService.entries.filter { it.framesNeedCookies })
        // Nobody's cookies before the first page, and everything gone with the window.
        val load = screen.indexOf("cookies.removeAllCookies {")
        assertEquals(listOf("if (tag == LIVE) {", "oweWebWipe(context, true)", "loadUrl(at.url)"), screen.subList(load + 1, load + 4))
        assertEquals("one load, with no header of Matty's", 1, screen.count { "loadUrl(" in it })
        val release = screen.indexOf("onRelease = {")
        val gone = screen.subList(release, release + 8)
        assertTrue(gone.indexOf("wipeWebSession(it)") in 0 until gone.indexOf("CookieManager.getInstance().apply { removeAllCookies { flush(); oweWebWipe(app, false) } }"))
        // Matty stopped in the middle: what was kept goes as Matty starts, by the clean-up that asks for the same word.
        assertTrue(screen.any { "\"matty_migrations\"" in it && "putBoolean(\"webview_wiped_v1\", !owed)" in it })
        val start = code("MattyApp.kt")
        assertTrue(start.any { it.startsWith("if (!p.getBoolean(\"webview_wiped_v1\", false))") })
        assertTrue(start.any { "getSharedPreferences(\"matty_migrations\"" in it })
        val login = code("ui/login/LoginScreen.kt")
        val wipe = login.indexOf("internal fun wipeWebSession(webView: WebView?) {")
        val body = login.subList(wipe, wipe + 5).joinToString(" ")
        for (part in listOf("removeAllCookies(null)", "flush()", "WebStorage.getInstance().deleteAllData()", "clearHistory()", "clearCache(true)", "clearFormData()", "destroy()")) assertTrue(part, part in body)
    }

    @Test
    fun theAnswerIsCaughtInBothPlacesAndNeverLoaded() {
        val screen = code("plugins/villanet/ConnectScreen.kt")
        assertTrue("SignInStep.Finish -> { catch(signInAnswer(target, at.finishAt).orEmpty()); true }" in screen)
        val intercept = screen.indexOfFirst { it.startsWith("override fun shouldInterceptRequest(") }
        val body = screen.subList(intercept, intercept + 7)
        assertTrue(body.any { it == "if (!request.isForMainFrame) return null" })
        assertTrue(body.any { it == "val query = signInAnswer(request.url.toString(), at.finishAt) ?: return null" })
        assertTrue(body.any { it.startsWith("return WebResourceResponse(") })
        // It comes on another thread: taken once, and handed on to the main one.
        assertTrue("fun catch(query: String) { if (caught.compareAndSet(false, true)) main.post { answer(query) } }" in screen)
    }

    @Test
    fun theScreenIsOneOfThePanelsRoute() {
        val plugin = code("plugins/villanet/VillaNetPlugin.kt")
        assertTrue(plugin.any { "SignInService.of(args[CONNECT_ARG])" in it && "ConnectScreen(this, host, it, onClose)" in it })
        assertTrue(connectOnTop(null))
        assertTrue(connectOnTop(Route.Plugin("ceo.villa.matty", mapOf(CONNECT_ARG to "steam"))))
        assertFalse("another screen is on top: closing would take that one", connectOnTop(Route.Plugin("ceo.villa.matty", mapOf("you" to "1"))))
    }
}
