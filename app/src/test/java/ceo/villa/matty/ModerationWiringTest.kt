package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** How a system admin's pages about people are reached, and that they ask first: read from their source, as a screen can't be drawn here. */
class ModerationWiringTest {
    private val dir = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/plugins/villanet") }.first { it.isDirectory }
    private fun source(name: String): String = File(dir, name).readText()

    private fun part(text: String, from: String, to: String): String {
        val a = text.indexOf(from).also { assertTrue("$from is there", it >= 0) }
        return text.substring(a, text.indexOf(to, a + from.length).also { assertTrue("$to is there", it >= 0) })
    }

    private val pages = listOf("ModerationAccessUi.kt", "ModerationAccountsUi.kt", "ModerationClipsUi.kt", "ModerationLevelsUi.kt", "ModerationStillsUi.kt", "ModerationUserCards.kt", "AnnounceUi.kt")

    @Test
    fun theyAreReachedFromTheAdminPageAndFromAPersonsOwn() {
        val plugin = source("VillaNetPlugin.kt")
        assertTrue("override fun AdminCard(host: PluginHost) = PluginAdminCards(this, host)" in plugin)
        assertTrue("ModerationEntry(plugin, host)" in part(source("PluginAdmin.kt"), "internal fun PluginAdminCards(", "\n}\n"))
        assertTrue("override fun AdminUserCards(userId: String, host: PluginHost) = PersonAdminCards(this, userId, host)" in plugin)
        assertTrue("args[MODERATION_ARG] != null) VillaNetColors { ModerationScreen(this, host, args, onClose) }" in plugin)
    }

    @Test
    fun nobodyButASystemAdminSeesThem() {
        val screen = part(source("ModerationPages.kt"), "fun ModerationScreen(", "\n}\n")
        assertTrue("if (admin == false) onClose()" in screen)
        assertTrue("nothing is asked before that is known", screen.indexOf("if (admin != true) {") < screen.indexOf("AccessPage("))
        assertTrue("return@Column" in screen)
    }

    @Test
    fun nothingOfTheServerLeftStays() {
        val forgets = part(source("AnnounceDesk.kt"), "override fun forget() {", "\n    }\n")
        assertTrue("_draft.value = null" in forgets)
        assertTrue("a draft comes back on its own server only", "_draft.value = held[repo.server.id]" in source("AnnounceDesk.kt"))
        assertTrue("override fun forget() { held = null }" in source("ModerationUserCards.kt"))
        assertTrue("announcing, personDesk)" in source("VillaNetPlugin.kt"))
    }

    /** Every call that takes something from somebody is inside a question: [Asking] is what the dialog's own button runs. */
    @Test
    fun whatTakesSomethingAwayAsksFirst() {
        val takes = Regex(
            """\.(takeOffLetIn|unlinkPerson|resetXp|setLetEverybodyIn|dismissClipReports|removeClipPicture|deleteClip|wipeRecording|removeStill|disconnectPerson|deleteAnnouncement|postAnnouncementNow|blockConnecting\([^)]*, true)""" +
                """|(?<!fun )\b(stopClipping|stopSharing|resetScore)\(work""",
        )
        var seen = 0
        for (name in pages) {
            val text = source(name)
            for (m in takes.findAll(text)) {
                seen++
                // The question opens within the few lines before, and the call is still inside its braces.
                val from = text.lastIndexOf("Asking(", m.range.first)
                assertTrue("$name: ${m.value} asks first", from >= 0)
                val between = text.substring(text.indexOf('{', from), m.range.first)
                assertTrue("$name: ${m.value} is what the question does", between.count { it == '{' } > between.count { it == '}' })
            }
        }
        assertTrue("they were found", seen >= 15)
    }

    /** Whom an admin unlinked: a list under the people let in, there only while somebody is on it, and the same on the person's own page. */
    @Test
    fun whoCantSetUpStreamingStandsUnderTheListOfPeopleLetIn() {
        val page = part(source("ModerationAccessUi.kt"), "internal fun AccessPage(", "\n}\n")
        assertTrue("KeepRead(plugin, repo, keys, work, refreshes," in page)
        assertTrue("if (kept.isNotEmpty() || keys.failed != null) item(key = \"kept\")" in page)
        assertTrue(page.indexOf("letInLine(p)") < page.indexOf("keptFromSetUpLine(p)"))
        assertTrue("allowSetUp(work, p.userId, who)" in page && "Text(ALLOW_AGAIN)" in page)
        assertTrue("about.setUp.value?.kept?.let { ActionRow(" in source("ModerationUserCards.kt"))
        // In large text the button stands under the words, which it would leave no room for beside them.
        val row = part(source("ModerationPages.kt"), "internal fun ModerationRow(", "\n}\n")
        assertTrue("val under = trailing != null && LocalDensity.current.fontScale > 1.3f" in row)
        assertTrue(row.indexOf("if (under) Box(") < row.indexOf("if (!under) trailing?.invoke()"))
        // The question before unlinking says it only where the server makes tokens.
        assertTrue("unlinkWords(name, makes = keys.value?.on == true)" in page)
        assertTrue("unlinkWords(who, makes = about.setUp.value?.makes == true)" in source("ModerationUserCards.kt"))
    }

    @Test
    fun theButtonOfAQuestionIsAllThatRunsIt() {
        val ask = part(source("ModerationPages.kt"), "internal fun AskFirst(", "\n}\n")
        assertTrue("{ onDismiss(); ask.run() }" in ask)
        assertEquals(1, Regex("""\.run\(\)""").findAll(pages.joinToString("\n") { source(it) } + source("ModerationPages.kt")).count())
    }

    /** Some routes take a username. One kept on the phone may be somebody else's by now, so it is asked of the server by id each time. */
    @Test
    fun aNameThatChangedHandsHitsNobodyElse() {
        val name = part(source("ModerationPages.kt"), "internal suspend fun usernameOf(", "\n\n")
        assertTrue("repo.client.user(userId).username" in name)
        assertFalse("users.value" in name)
        val byName = Regex("""\.(letIn|unlinkPerson|resetXp|setXp|blockFromSounds)\(""")
        for (file in pages + "AdminSoundsUi.kt") for (line in source(file).lines()) {
            if (byName.containsMatchIn(line)) assertTrue("$file: $line", "usernameOf(repo, " in line)
        }
    }

    /** What is held about the person of Manage user is read again once anything was done from any of these pages. */
    @Test
    fun aChangeMadeOnOnePageShowsOnTheOthers() {
        assertTrue("plugin.personDesk.changed()" in part(source("ModerationPages.kt"), "fun run(key: String", "\n    }\n"))
        assertTrue("plugin.personDesk.changed()" in part(source("AdminSoundsUi.kt"), "fun change(", "\n    }\n"))
        val cards = source("ModerationUserCards.kt")
        assertTrue("LaunchedEffect(about, plugin.personDesk.changes, levels, tries)" in cards)
        assertTrue("readChange != changes()" in cards)
    }

    @Test
    fun aDraftIsNotLostByABackSwipe() {
        val editor = part(source("AnnounceEditorUi.kt"), "fun AnnounceEditor(", "\n}\n")
        assertTrue("if (draft.changed) leaving = true else desk.close()" in editor)
        assertTrue("BackHandler { leave() }" in editor)
        assertTrue("onBack = leave" in editor)
    }

    @Test
    fun noPageLogsOrOpensWhatTheServerSentUnlooked() {
        val all = pages.joinToString("\n") { source(it) } + source("ModerationPages.kt") + source("AnnounceDesk.kt") + source("AnnounceEditorUi.kt")
        assertFalse(Regex("""\bLog\.|println\(""").containsMatchIn(all))
        // Two services' own pages, by address made or checked here, and a message on this server.
        assertEquals(3, Regex("""openUrl\(""").findAll(all).count())
        assertEquals(2, Regex("""(twitchPageOf|steamPageOf)\(p\)\?\.let \{ page -> [^\n]*openUrl\(page\)""").findAll(all).count())
        assertTrue("openUrl(\"/_redirect/pl/\${copy.post}\")" in all && "POST_ID.matches(copy.post)" in all)
    }
}
