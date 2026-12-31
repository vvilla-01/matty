package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/** A bearer token the server makes with one press: who is offered it, what is asked of the server and said to people, and that nothing keeps it. */
class BearerTokenTest {
    private fun access(json: String): VnAccess = MattermostJson.decodeFromString(VnAccess.serializer(), json)

    private val locked = access("""{"access":"locked","configured":true,"publishKey":{"canMake":true}}""")
    private val letIn = access("""{"access":"letIn","configured":true,"publishKey":{"canMake":true}}""")
    private val made = access("""{"access":"linked","configured":true,"whip":"https://tv.example.com/api/whip","publishKey":{"made":true}}""")
    private val replaced = access("""{"access":"linked","configured":true,"publishKey":{"made":true,"replaced":true}}""")
    /** A server that makes none, an older plugin, or a token an admin gave by hand: nothing is said of it. */
    private val byHand = access("""{"access":"linked","configured":true,"whip":"https://tv.example.com/api/whip"}""")

    // ---- who is offered what

    @Test
    fun settingUpIsOfferedOnlyWhileTheServerSaysSo() {
        assertTrue(setUpOffered(locked))
        assertTrue(setUpOffered(letIn))
        assertFalse(setUpOffered(null))
        assertFalse("an older plugin says nothing", setUpOffered(access("""{"access":"locked","configured":true}""")))
        assertFalse("nor does one from before it with an address", setUpOffered(access("""{"access":"letIn","configured":true,"version":"9.0.0","whip":"https://tv.example.com/api/whip"}""")))
        assertFalse(setUpOffered(access("""{"access":"locked","publishKey":{}}""")))
        assertFalse("a linked reader has a stream", setUpOffered(made.copy(publishKey = VnPublishKeyWord(canMake = true))))
    }

    @Test
    fun theTokensPartIsForATokenMadeHere() {
        assertTrue(tokenMadeHere(made))
        assertFalse(tokenReplaced(made))
        assertTrue(tokenMadeHere(replaced) && tokenReplaced(replaced))
        for (a in listOf(null, byHand, locked, letIn)) assertFalse(tokenMadeHere(a) || tokenReplaced(a))
        // Unlinked meanwhile, and what is known of the token not taken away yet.
        assertFalse(tokenMadeHere(replaced.copy(access = "locked")) || tokenReplaced(replaced.copy(access = "locked")))
        assertFalse("replaced says nothing by itself", tokenReplaced(byHand.copy(publishKey = VnPublishKeyWord(replaced = true))))
    }

    /** The server counts a new token as seen once it has answered with it. The app goes on until somebody could read it. */
    @Test
    fun aNewTokenIsSpokenOfUntilItWasSeen() {
        assertEquals(TOKEN_REPLACED, tokenNews(replaced, null))
        assertNull(tokenNews(made, null))
        assertEquals("the server says nothing of it any more", TOKEN_REPLACED, tokenNews(made, TOKEN_REPLACED))
        assertEquals("one they asked for themselves", NEW_TOKEN_MADE, tokenNews(replaced, NEW_TOKEN_MADE))
        for (a in listOf(null, byHand, locked, letIn)) assertNull("no token of theirs was made here", tokenNews(a, TOKEN_REPLACED))
    }

    @Test
    fun aRefusalThatEndsTheOfferHasTheAccessReadAgain() {
        for (code in listOf("off", "blocked", "guest", "linked", "not_made")) assertTrue(code, offerOver(code))
        for (code in listOf("gone", "session", "busy", "unreachable", "store", "rate_limited", "", "later")) assertFalse(code, offerOver(code))
    }

    // ---- what is asked of the server

    private val base = "/plugins/$VILLANET_ID/api/v1/me/publish-key"

    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<Result<T>, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runCatching { runBlocking { work(VillaNetApi(server.client())) } } to server.asked.single()
        }

    private fun FakePluginServer.Asked.wasAPressOn(path: String) {
        assertEquals("POST" to base + path, method to target)
        assertEquals("Bearer tok-alice", header("authorization"))
        assertEquals("the server refuses a change without it", "XMLHttpRequest", header("x-requested-with"))
        assertEquals("it takes no body", "", body)
    }

    /** What setting up comes to, where the server answers [setUp] to it and [access] to the read after it, and what was asked. */
    private fun settingUp(setUp: String, access: FakePluginServer.Answer): Pair<VnAccess, List<FakePluginServer.Asked>> =
        FakePluginServer { if (it.method == "POST") FakePluginServer.Answer(200, setUp) else access }.use { server ->
            runBlocking { VillaNetApi(server.client()).setUpStreaming() } to server.asked.toList()
        }

    private val setUpAnswer = """{"streamKey":"dan-x4k2m","access":"linked","configured":true}"""

    /** Its answer has no address to stream to, which stands beside the token: the reader's access is read before the page opens. */
    @Test
    fun settingUpComesBackWithTheAddressAndTheStreamKeyIsNotRead() {
        val whole = """{"access":"linked","configured":true,"contract":4,"version":"4.15.0","whip":"https://tv.example.com/api/whip","publishKey":{"made":true}}"""
        val (access, asked) = settingUp(setUpAnswer, FakePluginServer.Answer(200, whole))
        assertEquals(2, asked.size)
        asked[0].wasAPressOn("")
        assertEquals("GET" to "/plugins/$VILLANET_ID/api/v1/access", asked[1].method to asked[1].target)
        assertTrue(access.linked && access.configured && tokenMadeHere(access))
        assertEquals("https://tv.example.com/api/whip", whipShown(access))
        assertFalse(access.toString().contains("dan-x4k2m"))
    }

    @Test
    fun aStreamThatWasSetUpIsSoWithoutThatRead() {
        for (none in listOf(FakePluginServer.Answer(503, """{"error":"Later.","code":"store"}"""), FakePluginServer.Answer(200, """{"access":"unknown","configured":true}"""))) {
            val (access, _) = settingUp(setUpAnswer, none)
            assertTrue(access.linked && access.configured)
            assertTrue("the token is there to be shown at once", tokenMadeHere(access))
        }
        // Not linked after all: nothing is said to have been made, and nothing more is asked.
        val (access, asked) = settingUp("""{"streamKey":"","access":"locked","configured":true}""", FakePluginServer.Answer(200, "{}"))
        assertNull(access.publishKey)
        assertEquals(1, asked.size)
    }

    @Test
    fun theTokenIsAskedForByShowAndANewOneByNew() {
        val answer = """{"token":"aaaaaaaa-0000-4000-8000-000000000001","whip":"https://tv.example.com/api/whip"}"""
        val (shown, show) = asking(200, answer) { it.bearerToken() }
        show.wasAPressOn("/show")
        assertEquals("aaaaaaaa-0000-4000-8000-000000000001", shown.getOrThrow().token)
        assertFalse(shown.getOrThrow().replaced)
        assertTrue(asking(200, """{"token":"aaaaaaaa-0000-4000-8000-000000000001","replaced":true}""") { it.bearerToken() }.first.getOrThrow().replaced)
        asking(200, answer) { it.newBearerToken() }.second.wasAPressOn("/new")
    }

    @Test
    fun aRefusalIsTheServersSentence() {
        val (no, _) = asking(403, """{"error":"Guests can’t set up streaming here.","code":"guest"}""") { it.setUpStreaming() }
        val e = no.exceptionOrNull() as VillaNetException
        assertEquals("guest", e.code)
        assertEquals("Guests can’t set up streaming here.", VillaNetApi.lockCopy(e.serverMessage, "Matty"))
        // An answer without a token is a failure, never an empty token.
        assertTrue(asking(200, """{"token":""}""") { it.bearerToken() }.first.exceptionOrNull() is IOException)
        assertTrue(asking(200, "{}") { it.newBearerToken() }.first.exceptionOrNull() is IOException)
    }

    /** What holds the token has no words of its own with the token in them, so that no log or crash line can have it by accident. */
    @Test
    fun whatHoldsTheTokenDoesNotSayIt() {
        val token = "aaaaaaaa-0000-4000-8000-000000000001"
        for (holder in listOf(VnBearerToken(token, replaced = true), TokenAnswer.Here(token, replaced = true))) assertFalse(holder.toString().contains(token))
        assertEquals(TokenAnswer.Refused("No."), TokenAnswer.Refused("No."))
    }

    /** A new one whose answer was lost may have been made: said, unless the server was never reached. */
    @Test
    fun aNewTokenWhoseAnswerWasLostMayHaveBeenMade() {
        for (e in listOf(IOException("closed"), java.net.SocketTimeoutException("timeout"))) assertTrue(maybeAsked(e))
        for (e in listOf(java.net.UnknownHostException("chat.example.com"), java.net.ConnectException("refused"))) assertFalse(maybeAsked(e))
        val asking = part(source("MyStreamFeature.kt"), "suspend fun askToken(renew: Boolean)", "\n    }\n")
        assertTrue("if (renew && asking === a && maybeAsked(e)) _unseen.value = _unseen.value ?: NEW_TOKEN_UNSURE" in asking)
        assertTrue("a refusal is one: nothing was made", asking.indexOf("catch (e: VillaNetException)") < asking.indexOf("NEW_TOKEN_UNSURE"))
        assertEquals(NEW_TOKEN_UNSURE, tokenNews(made, NEW_TOKEN_UNSURE))
        assertEquals("Your bearer token may have been replaced. Check that OBS has the one you have now.", NEW_TOKEN_UNSURE)
    }

    // ---- what people read

    @Test
    fun theWordsAreThePluginsOwn() {
        assertEquals("Set up streaming", SET_UP)
        assertEquals("Setting up…", SETTING_UP)
        assertEquals("No bearer token yet? Acme TV can make one for you, for OBS or anything else that streams with WHIP.", setUpLine("Acme TV"))
        assertEquals("In OBS, under Settings → Stream: choose WHIP, then enter the address and this token.", tokenHint(address = true))
        assertEquals("In OBS, under Settings → Stream: choose WHIP, then enter this token.", tokenHint(address = false))
        assertEquals("Make a new token? The old one stops working, so put the new one into OBS before you stream again.", "$NEW_TOKEN_TITLE $NEW_TOKEN_BODY")
        assertEquals("Make a new one", NEW_TOKEN)
        assertEquals(
            "You have a new bearer token. The old one no longer works, so put the new one into OBS. This happens when your password or your account changes, or when an admin resets it.",
            TOKEN_REPLACED,
        )
        assertEquals("You have a new bearer token. The old one no longer works, so put the new one into OBS.", NEW_TOKEN_MADE)
        // The app's own, for whoever has left the page: where it is, and never what it is.
        assertEquals("Streaming is set up. Your bearer token is under Your stream and accounts.", SET_UP_DONE)
        assertEquals("Your old bearer token no longer works. The new one is under Your stream and accounts.", NEW_TOKEN_READY)
        assertEquals("Press Show to see your token.", TOKEN_MISSED)
        // It is a bearer token to people, as it is to OBS. "Stream key" and "publish key" are other things.
        for (words in listOf(SET_UP, SETTING_UP, setUpLine("Matty"), tokenHint(true), tokenHint(false), NEW_TOKEN_TITLE, NEW_TOKEN_BODY, TOKEN_REPLACED, SET_UP_DONE, NEW_TOKEN_READY, TOKEN_MISSED)) {
            assertFalse(words, words.contains("stream key", ignoreCase = true) || words.contains("publish key", ignoreCase = true))
        }
    }

    @Test
    fun unlinkingATokenMadeHereSaysThatItCanBeSetUpAgain() {
        fun after(me: VnMe?) = unlinkWords("Acme TV", me, made = true).after
        assertEquals("You will be able to watch only, until you set up streaming again or enter a bearer token.", after(VnMe(alsoLetIn = true)))
        assertEquals("Acme TV locks for you until you set up streaming again or enter a bearer token.", after(VnMe(alsoLetIn = false)))
        assertEquals("Unless you are let in without a stream, Acme TV locks for you until you set up streaming again or enter a bearer token.", after(null))
        // A member stays one, whoever made the token. And what goes and stays is the same.
        val member = VnMe(alsoLetIn = true, alsoMember = true)
        assertEquals(unlinkWords("Acme TV", member), unlinkWords("Acme TV", member, made = true))
        assertEquals(unlinkWords("Acme TV", null).copy(after = ""), unlinkWords("Acme TV", null, made = true).copy(after = ""))
    }

    // ---- what a press on the card does, whatever becomes of its row meanwhile

    private val secret = "aaaaaaaa-0000-4000-8000-000000000001"

    /** A card on an open page, its row on screen and Matty in front until told otherwise. The server answers when [answer] is given. */
    private inner class Page {
        val asked = ArrayList<Boolean>()
        var answer = CompletableDeferred<TokenAnswer>()
        val clipboard = ArrayList<String>()
        var seen = 0
        var inFront = true
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val card = TokenCard(scope, { renew -> asked += renew; answer.await() }, { clipboard += it }, { seen++ }, { inFront }).also { it.drawn(true) }

        fun answers(token: String = secret, replaced: Boolean = false) = answers(TokenAnswer.Here(token, replaced))
        fun answers(what: TokenAnswer) { answer.complete(what); answer = CompletableDeferred() }
    }

    @Test
    fun showAsksOnceAndHidesWithoutAsking() {
        val p = Page()
        assertEquals("nothing before a press", emptyList<Boolean>(), p.asked)
        p.card.show()
        p.card.show(); p.card.copy(); p.card.renew()
        assertEquals("one thing at a time", listOf(false), p.asked)
        assertEquals(TokenPress.Show, p.card.press)
        p.answers()
        assertEquals(secret, p.card.token)
        assertNull(p.card.press)
        assertEquals(1, p.seen)
        p.card.show()
        assertNull(p.card.token)
        assertEquals(1, p.asked.size)
        assertEquals(emptyList<String>(), p.clipboard)
    }

    @Test
    fun aCopyIsMadeThoughTheRowHasLeftTheScreen() {
        val p = Page()
        p.card.copy()
        p.card.drawn(false)
        p.answers()
        assertEquals(listOf(secret), p.clipboard)
        assertTrue("and said once the row is back", p.card.copied)
        assertNull("it is not shown for it", p.card.token)
        assertEquals(1, p.seen)
        // One that can be read is copied as it is.
        p.card.drawn(true)
        p.card.show(); p.answers()
        p.card.copy()
        assertEquals(2, p.clipboard.size)
        assertEquals(2, p.asked.size)
    }

    @Test
    fun aTokenThatCameWhileNobodyCouldReadItIsDroppedAndSaid() {
        for (away in listOf<Page.() -> Unit>({ card.drawn(false) }, { inFront = false })) {
            val p = Page()
            p.card.told(TOKEN_REPLACED)
            p.card.show()
            p.away()
            p.answers()
            assertNull(p.card.token)
            assertTrue(p.card.missed)
            assertEquals("nobody has seen it", 0, p.seen)
            assertEquals(TOKEN_REPLACED, p.card.news)
            // One more press, back on the page, and there it is.
            p.card.drawn(true); p.inFront = true
            p.card.show()
            assertFalse(p.card.missed)
            p.answers()
            assertEquals(secret, p.card.token)
            assertEquals(1, p.seen)
            assertEquals("said for as long as the page is open, as the server no longer does", TOKEN_REPLACED, p.card.news)
        }
    }

    @Test
    fun theTokenGoesWithItsRow() {
        val p = Page()
        p.card.show(); p.answers()
        p.card.drawn(false)
        assertNull(p.card.token)
        p.card.drawn(true)
        assertNull(p.card.token)
        assertFalse("it was seen", p.card.missed)
    }

    @Test
    fun aNewOneTakesTheOldOneFromSightAtOnce() {
        val p = Page()
        p.card.told(TOKEN_REPLACED)
        p.card.show(); p.answers()
        p.card.renew()
        assertNull("it is about to be worth nothing", p.card.token)
        assertEquals(listOf(false, true), p.asked)
        p.answers("bbbbbbbb-0000-4000-8000-000000000002")
        assertEquals("bbbbbbbb-0000-4000-8000-000000000002", p.card.token)
        assertNull("the one they asked for is before them", p.card.news)
    }

    /** Replaced while the old one can be read: that one goes, and a copy after it is of the new one. */
    @Test
    fun aCopyIsOfTheTokenThatWorksNow() {
        val p = Page()
        p.card.show(); p.answers()
        p.card.told(TOKEN_REPLACED); p.card.hide()
        p.card.copy()
        assertEquals("asked for again", 2, p.asked.size)
        p.answers("bbbbbbbb-0000-4000-8000-000000000002")
        assertEquals(listOf("bbbbbbbb-0000-4000-8000-000000000002"), p.clipboard)
    }

    @Test
    fun aRefusalStandsUntilTheNextPressWhereverTheRowIs() {
        val p = Page()
        p.card.renew()
        p.card.drawn(false)
        p.answers(TokenAnswer.Refused("Broadcast Box isn’t answering."))
        p.card.drawn(true)
        assertEquals("Broadcast Box isn’t answering.", p.card.trouble)
        assertNull(p.card.press)
        assertEquals(0, p.seen)
        p.card.show()
        assertNull(p.card.trouble)
    }

    /** Replaced by the very request that shows it: the server says so in that answer and nowhere else. */
    @Test
    fun aTokenReplacedAsItWasAskedForIsSaidToBeNew() {
        val p = Page()
        p.card.show()
        p.answers(replaced = true)
        assertEquals(secret, p.card.token)
        assertEquals(TOKEN_REPLACED, p.card.news)
    }

    @Test
    fun aPageThatHasGoneIsGivenNothing() {
        val p = Page()
        p.card.copy()
        p.scope.cancel()
        p.answers()
        assertEquals(emptyList<String>(), p.clipboard)
        assertEquals(0, p.seen)
    }

    // ---- the pages, read from their source, as a screen can't be drawn here

    private val dir = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
    private fun source(name: String): String = File(dir, name).readText()
    private fun part(text: String, from: String, to: String = "\n}\n"): String {
        val a = text.indexOf(from).also { assertTrue("$from is there", it >= 0) }
        return text.substring(a, text.indexOf(to, a + from.length).also { assertTrue("$to is there", it >= 0) })
    }

    /** Held by the open page alone, for fifteen seconds, out of screenshots, and gone when Matty leaves the front. */
    @Test
    fun theTokenIsHeldByTheOpenPageAloneAndOnlyWhileItIsShown() {
        val ui = source("BearerTokenUi.kt")
        val holder = part(ui, "internal class TokenCard(")
        assertTrue("var token by mutableStateOf<String?>(null)\n        private set" in holder)
        assertEquals("only the open question is saved", 1, Regex("rememberSaveable \\{").findAll(ui).count())
        assertTrue("var asking by rememberSaveable { mutableStateOf(false) }" in ui)
        val card = part(ui, "internal fun rememberTokenCard(")
        assertTrue("a card for each link, on the page's own scope", "remember(plugin, tokenMadeHere(access)) {" in card && "val scope = rememberCoroutineScope()" in card)
        assertTrue("inFront = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }" in card)
        val kept = part(ui, "private fun KeepSecret(")
        assertTrue("if (card.token != null) { delay(TOKEN_SHOWN_MS); card.hide() }" in kept)
        assertTrue("LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { card.hide() }" in kept)
        assertTrue("SecureWindow.hold(activity)" in kept && "SecureWindow.release(activity)" in kept)
        // The page has it, not the row, which goes when it is scrolled out of sight.
        val page = part(source("VillaNetYou.kt"), "internal fun YouScreen(")
        assertTrue(page.indexOf("val token = rememberTokenCard(plugin)").let { it >= 0 && it < page.indexOf("PageColumn(") })
        val row = part(ui, "internal fun BearerToken(")
        assertTrue("Modifier.onVisibilityChanged(minFractionVisible = 0.25f, callback = card::drawn)" in row && "onDispose { card.drawn(false) }" in row)
        assertTrue("the token's own place, not the whole row", "Box(tokenAt) {\n            if (token == null) Text(DOTS," in part(ui, "internal fun BearerTokenBody("))
        assertTrue("one that can be read as the server says so is the old one", "val old = tokenReplaced(access)\n    LaunchedEffect(card, old) { if (old) card.hide() }" in card)
        assertTrue("brought to it once, not on every way back", "var toToken by rememberOnPage(\"to token\") {" in page)
    }

    @Test
    fun nothingAsksForTheTokenBeforeAPress() {
        val ui = source("BearerTokenUi.kt")
        assertEquals(1, Regex("""\.token\(renew""").findAll(ui).count())
        assertTrue("ask = { mine.token(renew = it) }" in part(ui, "internal fun rememberTokenCard("))
        // Three presses, the last after a question.
        assertEquals(1, Regex("""\bask\(""").findAll(ui).count())
        assertEquals(3, Regex("""\bstart\(TokenPress\.""").findAll(ui).count())
        val row = part(ui, "internal fun BearerToken(")
        assertTrue("onShow = card::show, onCopy = card::copy, onNew = { asking = true }" in row)
        assertEquals(1, Regex("""card\.renew\(\)""").findAll(ui).count())
        assertTrue(row.indexOf("ConfirmDialog(NEW_TOKEN_TITLE, NEW_TOKEN_BODY, NEW_TOKEN,").let { it >= 0 && it < row.indexOf("card.renew()") })
        // And nowhere else in the app.
        val others = dir.walkTopDown().filter { it.isFile && it.name !in setOf("BearerTokenUi.kt", "MyStreamFeature.kt", "VillaNetApiMyStream.kt") }.map { it.readText() }
        assertTrue(others.none { "myStream.token(" in it || "bearerToken()" in it || "newBearerToken()" in it })
    }

    /** The old one stops working whoever is there to see it, so a new one is made to the end, and what came of it is said. */
    @Test
    fun aNewTokenIsMadeAndSaidThoughThePageHasGone() {
        val feature = part(source("MyStreamFeature.kt"), "suspend fun token(renew: Boolean)", "\n    }\n")
        assertTrue("and one that is only shown: the answer may be the only one to say that it was replaced", "if (!renew) return r.scope.async { askToken(renew = false) }.await()" in feature)
        assertTrue("return renewals.ask(r.scope, alone = { r.emitNotice(if (it is TokenAnswer.Refused) it.words else NEW_TOKEN_READY) }) {" in feature)
        assertTrue("and the page, opened again meanwhile, says that it is being made", "card.press ?: TokenPress.New.takeIf { renewing }" in source("BearerTokenUi.kt"))
    }

    @Test
    fun everyCopyOfTheTokenIsMarkedAsASecret() {
        val ui = source("BearerTokenUi.kt")
        assertTrue("putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)" in part(ui, "private fun markSecret("))
        assertTrue(".also(::markSecret)" in part(ui, "private fun copySecret("))
        assertTrue("toClipboard = { copySecret(context, it) }" in ui)
        assertTrue("what Android's own menu copies too", "else SecretSelection { Text(token," in ui)
        assertTrue("clipEntry?.also { markSecret(it.clipData) }" in part(ui, "private fun SecretSelection("))
        // The plain way is for the address alone.
        assertEquals(1, Regex("""clipboard\.setText\(""").findAll(ui).count())
        assertTrue("onAddress = { clipboard.setText(AnnotatedString(it)) }" in ui)
    }

    @Test
    fun nothingWritesTheTokenDown() {
        val words = Regex("""\bLog\.|println\(|printStackTrace|emitNotice|savedState|SharedPreferences|dataStore""", RegexOption.IGNORE_CASE)
        assertNull(words.find(source("BearerTokenUi.kt"))?.value)
        assertNull(words.find(source("VillaNetApiMyStream.kt"))?.value)
        assertNull(words.find(part(source("MyStreamFeature.kt"), "suspend fun askToken(renew: Boolean)", "\n    }\n"))?.value)
        assertTrue("no data class, whose words for itself would have it", "\nclass VnBearerToken(" in source("VillaNetApiMyStream.kt"))
    }

    /** Both ways of getting in wait for each other, and the second is there only while it is offered or running. */
    @Test
    fun theFormOffersBothWaysAndRunsOneAtATime() {
        val form = part(source("VillaNetUi.kt"), "internal fun LinkForm(")
        assertEquals("neither starts while the other runs, or was pressed a moment ago", 2, Regex(Regex.escape("if (!busy && !making && !settingUp) {")).findAll(form).count())
        for (press in listOf("busy = true", "making = true")) assertTrue(press, form.indexOf(press) < form.indexOf("scope.launch {", form.indexOf(press)) && form.indexOf(press) > form.indexOf("val send = {"))
        assertTrue("if (setUpOffered(access) || settingUp) {" in form)
        assertTrue("PillButton(button, primary = true, enabled = !settingUp, loading = busy," in form)
        assertTrue("PillButton(SET_UP, enabled = !busy, loading = settingUp, loadingText = SETTING_UP," in form)
        assertTrue("the server's sentence stands where a refused token's does", "status = plugin.myStream.setUp()" in form)
        // The lock screen says why there is a second button by the button alone.
        assertTrue("LinkForm(plugin, \"Unlock\", explained = false)" in source("VillaNetUi.kt"))
    }

    /** Set up from the lock screen or a dialog, the page with the token opens by itself, and the same page is one press away while a new one waits to be seen. */
    @Test
    fun thePageWithTheTokenOpensWhenItIsNeeded() {
        // Whatever of the plugin's is on screen as it is done, or else the next that is. Once.
        assertTrue("LaunchedEffect(setUp) { if (setUp && plugin.myStream.takeToToken()) openToken(host) }" in source("VillaNetUi.kt"))
        assertTrue("LaunchedEffect(setUp) { if (setUp && plugin.myStream.takeToToken()) toToken = true }" in source("VillaNetYou.kt"))
        val feature = part(source("MyStreamFeature.kt"), "suspend fun setUp(): String?", "\n    }\n")
        assertTrue("on the session, as the server finishes it in any case", "return setUps.ask(r.scope, alone = { trouble ->" in feature)
        assertTrue("with a word when nothing of the plugin's is there to open", "else if (_toToken.subscriptionCount.value == 0) r.emitNotice(SET_UP_DONE)" in feature)
        assertTrue("and never for another server than the one asked", "if (it == null && repo === r) { relinked(); _toToken.value = true }" in feature)
        assertTrue("another link, or none, and there is nothing to open", "_toToken.value = false" in part(source("MyStreamFeature.kt"), "private fun streamForgotten()", "\n    }\n"))
        assertTrue("tokenNews(access, unseen)?.let { NoticeCard(Icons.Outlined.Key, it, \"My bearer token\") { openToken(host) } }" in source("MyStreamUi.kt"))
        assertTrue("if (tokenMadeHere(a)) BearerToken(plugin, token, a, toToken, onToken)" in source("MyStreamUi.kt"))
        assertTrue("unlinkWords(plugin.displayName(), me, made = tokenMadeHere(access))" in source("MyStreamUi.kt"))
        assertTrue("args[YOU_ARG] == YOU_TOKEN" in source("VillaNetYou.kt"))
    }
}
