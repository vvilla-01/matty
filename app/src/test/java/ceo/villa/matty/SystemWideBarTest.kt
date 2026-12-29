package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.session.SystemWideNotification
import ceo.villa.matty.ui.BAR_READS
import ceo.villa.matty.ui.ChatActions
import ceo.villa.matty.ui.SHEET_READS
import ceo.villa.matty.ui.SYSTEM_WIDE
import ceo.villa.matty.ui.barSaid
import ceo.villa.matty.ui.barText
import ceo.villa.matty.ui.chat.ChipTag
import ceo.villa.matty.ui.chat.LinkUrlTag
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.Mentions
import ceo.villa.matty.ui.chat.buildInline
import ceo.villa.matty.ui.sheetText
import ceo.villa.matty.ui.theme.Palette
import ceo.villa.matty.ui.theme.mattyColors
import ceo.villa.matty.ui.typingNeedsTheRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * What the bar of the system-wide notification and its sheet make of the admin's text, and where they
 * are joined to the rest of the app, held by the source itself (as AppNeedWiringTest holds a minimum Matty).
 */
class SystemWideBarTest {
    // ---- the words ---------------------------------------------------------------------------------

    @Test fun theBarHasTheTextOnOneLineAndTheSheetAsItWasWritten() {
        val text = "\n Down **tonight**\r\nfrom 22:00\n\n\tto   23:00 \n"
        assertEquals("Down **tonight** from 22:00 to 23:00", barText(text))
        assertEquals("Down **tonight**\nfrom 22:00\n\n\tto   23:00", sheetText(text))
    }

    @Test fun noTextIsReadPastItsEnd() {
        val long = "x".repeat(5_000_000)
        assertEquals(BAR_READS + 1, barText(long).length)
        assertTrue(barText(long).endsWith("…"))
        assertEquals(SHEET_READS + 1, sheetText(long).length)
        assertEquals("one that fits is whole", "x".repeat(SHEET_READS), sheetText("x".repeat(SHEET_READS)))
        // Never cut inside a character, which would be drawn as a box.
        assertFalse(barText("x".repeat(BAR_READS - 1) + "\ud83c\udf89").any { it.isSurrogate() })
    }

    @Test fun aHostileTextIsReadInNoTimeAndBreaksNothing() {
        val hostile = listOf(
            "*".repeat(200_000), "[".repeat(200_000), "[a](".repeat(50_000), "`".repeat(200_000), "@a ".repeat(100_000), ":a:".repeat(100_000), "~~".repeat(100_000),
            "https://".repeat(50_000), "<img src=x onerror=alert(1)>".repeat(10_000), "\u202e\u0000\ud83c\udc00".repeat(50_000), "_*".repeat(100_000), "![a](https://example.com/a.png)".repeat(10_000),
        )
        val start = System.nanoTime()
        for (t in hostile) {
            barSaid(barText(t))
            build(barText(t), Color.Black)
            build(sheetText(t))
        }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("$ms ms", ms < 10_000)
    }

    @Test fun aScreenReaderHearsTheWordsAndNotTheSigns() {
        assertEquals("$SYSTEM_WIDE: Down tonight, see status or ask @alice", barSaid("Down **tonight**, see [status](https://example.com) or ask @alice"))
        // A custom emoji by its name, the same before and after its picture is known.
        assertEquals("$SYSTEM_WIDE: Party party parrot", barSaid("Party :party_parrot:"))
        assertEquals("$SYSTEM_WIDE: <b>x</b>", barSaid("<b>x</b>"))
        // What stands between the colons of a time is no emoji.
        assertEquals("$SYSTEM_WIDE: From 22:00: no voice", barSaid("From 22:00: no voice"))
    }

    // ---- how they are drawn ------------------------------------------------------------------------

    private val colors = mattyColors(Palette.Oled, Color(0xFF8AB4FF))

    private object NoActions : ChatActions {
        override fun openUser(userId: String) {}
        override fun openUsername(username: String) {}
        override fun openChannel(channelId: String) {}
        override fun openChannelByName(name: String) {}
        override fun openThread(rootId: String) {}
        override fun openUrl(url: String) {}
        override fun openMedia(url: String, isVideo: Boolean, title: String) {}
        override fun openFile(file: FileInfo) {}
        override fun search(terms: String) {}
        override fun openPlugin(pluginId: String, args: Map<String, String>) {}
        override fun messageUser(userId: String) {}
    }

    private val party = CustomEmoji("e1", "party")
    private val labels = mapOf("alice" to "Alice", "me" to "Me")

    /** The bar's words when written in [ink], the sheet's without one. */
    private fun build(text: String, ink: Color? = null) = Markdown.parseInlines(text).let { inlines ->
        buildInline(
            inlines, colors, "me", mapOf("party" to party), NoActions, edited = false, interactive = ink == null,
            mentions = Mentions.names(inlines).associateWith { Mentions.drawn(it, labels) }, lit = false, ink = ink,
        )
    }
    private fun AnnotatedString.colorsOf(words: String): Set<Color> = text.indexOf(words).let { at ->
        spanStyles.filter { it.start < at + words.length && it.end > at }.map { it.item.color }.filter { it != Color.Unspecified }.toSet()
    }

    @Test fun aMentionIsAWordAndNobodyIsCalled() {
        for (ink in listOf(null, Color.Black)) {
            val s = build("@here ask @alice or @me in ~town-square", ink).first
            assertEquals("@here ask @Alice or @Me in ~town-square", s.text)
            assertEquals("no chip, for the reader either", emptyList<Any>(), s.getStringAnnotations(ChipTag, 0, s.length))
        }
        // In the sheet somebody can still be opened, in a link's colour; everybody is nobody to open.
        val sheet = build("@here ask @alice").first
        assertEquals(listOf("@Alice"), sheet.getLinkAnnotations(0, sheet.length).map { sheet.text.substring(it.start, it.end) })
        assertEquals(emptySet<Color>(), sheet.colorsOf("@here"))
    }

    @Test fun onTheAdminsGroundEverythingIsInTheAdminsColour() {
        val ink = Color(0xFF123456)
        val s = build("a **b** `code` [status](https://example.com) @alice ~town-square #tag https://example.org", ink).first
        assertEquals(setOf(ink), s.spanStyles.map { it.item.color }.filter { it != Color.Unspecified }.toSet())
        // With no colour of its own a link is told by its line.
        val at = s.text.indexOf("status")
        assertTrue(s.spanStyles.any { it.start <= at && it.end > at && it.item.textDecoration == TextDecoration.Underline })
        // The bar is one thing to tap: nothing in it is a link of its own.
        assertEquals(0, s.getLinkAnnotations(0, s.length).size)
    }

    @Test fun aPictureIsALinkAndACustomEmojiADrawnOne() {
        val (s, pictures) = build("see ![the plan](https://example.com/plan.png) :party:")
        assertEquals(listOf("party"), pictures.map { it.name })
        val link = s.getLinkAnnotations(0, s.length).single()
        assertEquals("the plan", s.text.substring(link.start, link.end))
        assertTrue(link.item is LinkAnnotation.Clickable)
        assertEquals(listOf("https://example.com/plan.png"), s.getStringAnnotations(LinkUrlTag, 0, s.length).map { it.item })
    }

    // ---- the code, as it must stay -----------------------------------------------------------------

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    /** [path]'s code: comment lines left out, and what follows `//` on a line. */
    private fun code(path: String): String = File(main, path).readLines()
        .filterNot { val t = it.trimStart(); t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") }
        .joinToString("\n") { line -> line.replace(Regex("""\s//\s.*$"""), "") }

    private fun inOrder(text: String, vararg parts: String) {
        var at = -1
        for (p in parts) {
            val next = text.indexOf(p, at + 1)
            assertTrue("'$p' after what comes before it", next > at)
            at = next
        }
    }

    private fun body(text: String, signature: String): String {
        val start = text.indexOf(signature).also { assertTrue("$signature is there", it >= 0) }
        val open = text.indexOf('{', start)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) { '{' -> depth++; '}' -> if (--depth == 0) return text.substring(open, i + 1) }
        }
        error("unbalanced $signature")
    }

    private val bar = code("ui/SystemWideBar.kt")
    private val root = code("ui/MattyRoot.kt")
    private val repo = code("data/repo/ChatRepository.kt")

    @Test fun everyPageMakesRoomForItAndThePicturesLieOverIt() {
        // Inside the signed-in session, so neither the sign-in screen nor the lock has it.
        assertEquals(1, Regex("""SystemWideRoom\(""").findAll(root).count())
        val session = body(root, "private fun Session(")
        val room = body(session, "SystemWideRoom(nav, covered = pictures != null)")
        inOrder(room, "HomeScreen(nav)", "updateTransition(nav.openPage, ", "RouteScreen(nav, route)")
        assertFalse("the picture viewer has the whole screen", "MediaViewer" in room)
        inOrder(session, "SystemWideRoom(nav, covered = pictures != null)", "MediaViewer", "SystemWideSheet(nav)")
        // The bar and the pages are measured together: no page is drawn first and moved after.
        val measured = bar.substringAfter("{ (pages, bar), space ->")
        inOrder(measured, "bar.measure(", "pages.measure(Constraints.fixed(space.maxWidth, space.maxHeight - strip.height))", "under.place(0, strip.height)")
    }

    @Test fun whatHasTheWholeScreenTakesItAway() {
        assertTrue("ceo.villa.matty.ui.TakesWholeScreen()" in body(code("plugins/villanet/VillaNetLiveUi.kt"), "internal fun FullscreenPlayer("))
        assertTrue("if (sideways) TakesWholeScreen()" in body(code("plugins/villanet/TwitchScreen.kt"), "internal fun TwitchScreen("))
        assertTrue("if (TopChrome.wholeScreens == 0) AnimatedVisibility(now != null" in bar)
        // What floats at the top of the window by itself keeps clear of it.
        assertTrue("64.dp + TopChrome.barRoom" in body(code("plugins/villanet/AwardsUi.kt"), "internal fun NewAchievementNote("))
    }

    @Test fun itStepsAsideWhereTypingLeavesItNoRoom() {
        // A phone held sideways, and half the screen of one held upright: the pills would lie on the message box.
        assertTrue(typingNeedsTheRoom(360.dp, 200.dp, popup = false))
        assertTrue(typingNeedsTheRoom(411.dp, 210.dp, popup = false))
        assertTrue(typingNeedsTheRoom(445.dp, 300.dp, popup = false))
        // The emoji popup in the keyboard's place takes the room as well.
        assertTrue(typingNeedsTheRoom(360.dp, 0.dp, popup = true))
        assertTrue(typingNeedsTheRoom(411.dp, 0.dp, popup = true))
        // Not while nobody types, however low the window.
        assertFalse(typingNeedsTheRoom(360.dp, 0.dp, popup = false))
        assertFalse(typingNeedsTheRoom(280.dp, 0.dp, popup = false))
        // Upright there is room for all of it, on a small phone too, and so there is on a tablet.
        assertFalse(typingNeedsTheRoom(640.dp, 280.dp, popup = false))
        assertFalse(typingNeedsTheRoom(640.dp, 0.dp, popup = true))
        assertFalse(typingNeedsTheRoom(891.dp, 320.dp, popup = false))
        assertFalse(typingNeedsTheRoom(800.dp, 350.dp, popup = false))
        // The pages move up for it, and it isn't read aloud again when it is back.
        assertTrue("AnimatedVisibility(now != null && !aside, " in bar)
        assertTrue("val shown = now != null && TopChrome.wholeScreens == 0 && !aside" in bar)
        // Nor does it look in for a moment between the emoji popup and the keyboard.
        inOrder(body(bar, "private fun typingTakesItsRoom()"), "containerSize.height", "WindowInsets.imeAnimationTarget", "BottomChrome.popups.isNotEmpty()", "if (!takes) delay(", "return takes || took")
    }

    @Test fun theSheetStepsAsideForALinkAlsoToWhatIsOpenAlready() {
        // A page that is on top already is not opened twice, but it was asked for: the sheet over it has to go.
        inOrder(code("ui/Navigator.kt").substringAfter("fun push(r: Route) {").substringBefore("\n"), "pageAsked++", "if (stack.lastOrNull() != r)")
        inOrder(body(bar, "internal fun SystemWideSheet("), "Triple(nav.pageAsked, nav.showChatSignal, nav.profileUserId)", "first { it != from }", "sheet.hide()")
    }

    @Test fun theBarIsAButtonReadAloudOnceAndItsCrossIsThereOnlyWhereItWorks() {
        val drawn = body(bar, "private fun SystemWideBar(")
        assertTrue("clickable(role = Role.Button, onClickLabel = \"Show all of it\", onClick = onOpen)" in drawn)
        assertTrue("contentDescription = said; if (aloud) liveRegion = LiveRegionMode.Polite" in drawn)
        inOrder(drawn, "if (n.dismissible) Box(", "Modifier.size(48.dp)", "\"Dismiss \$SYSTEM_WIDE\"")
        assertTrue("notificationSaid.by(now?.let { repo.server.id to it.text }, me, shown && !covered)" in bar)
        inOrder(body(bar, "internal fun SystemWideSheet("), "Text(SYSTEM_WIDE,", "sheetVerticalScroll(", "if (n.dismissible)", "PillButton(\"Dismiss\"", "NoticesHere()")
        // Something asked for from outside the app isn't to open beneath the sheet.
        assertTrue("notificationOpen = false" in body(code("ui/Navigator.kt"), "fun clearTheWay()"))
        // The words of both go no other way than through the caps, and only as inline Markdown: no block, so no picture.
        assertEquals(listOf("barText(n.text)", "sheetText(n.text)"), Regex("""\b\w+Text\(n\.text\)""").findAll(bar).map { it.value }.toList())
        assertFalse("MarkdownView(" in bar)
    }

    @Test fun whatWasDismissedIsKeptWithTheSavedServer() {
        val app = code("MattyApp.kt")
        assertTrue("rememberDismissed = { notification -> c.sessionStore.rememberDismissed(server.id, notification) }" in app)
        // The saved copy wins, one that was forgotten included.
        assertTrue("dismissedNotification = if (saved != null) saved.dismissedNotification else server.dismissedNotification" in app)
        assertTrue("SystemWideKeeper(server.dismissedNotification, rememberDismissed)" in repo)
    }

    @Test fun everyReadOfTheConfigIsHeard() {
        inOrder(body(repo, "private suspend fun readConfig()"), "systemWide.asking()", "client.clientConfig()", "systemWide.answered(shown, it)")
        assertEquals("nothing else reads it past the keeper", 1, Regex("""client\.clientConfig\(\)""").findAll(repo).count())
        inOrder(repo, "\"config_changed\" ->", "systemWide.pushed(config.value)", "\"license_changed\" -> launchSafe { readConfig() }")
        // Known before the first page is there, so nothing moves at a start.
        inOrder(body(repo, "private suspend fun bootstrap(): Throwable?"), "config.value = readConfig()", "ready.value = true")
    }

    @Test fun itIsNeverCalledAnAnnouncement() {
        for (f in listOf("ui/SystemWideBar.kt", "ui/BarColors.kt")) assertFalse(f, Regex("\"[^\"]*(?i:announcement|banner)[^\"]*\"").containsMatchIn(code(f)))
        assertEquals("System-wide notification", SYSTEM_WIDE)
        assertTrue("dismissing is off unless the server says otherwise", !SystemWideNotification("x").dismissible)
    }
}
