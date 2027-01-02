package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * On a phone the channel list stays built while the chat covers it, so that the next swipe finds it
 * ready. Held by the source itself, as there is no screen here: a slide composes nothing, the covered
 * list is not placed, and what was open in the list goes when the list does, as if it had been built anew.
 */
class ListKeptTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }

    private fun function(file: String, signature: String): String =
        File(main, file).readText().substringAfter(signature, "").substringBefore("\n}\n").also { assertTrue("$signature in $file", it.isNotEmpty()) }

    private val panels = function("ui/home/Panels.kt", "fun OverlappingPanels(")

    @Test
    fun aSlideIsReadOnlyWhereItIsLaidOutAndDrawn() {
        val reads = panels.lines().map { it.trim() }.filter { "offset.value" in it || "state.progress" in it }
        assertTrue(reads.isNotEmpty())
        // As it is dragged, laid out or drawn; and what changes only once or twice on the way, such as which side shows.
        val fine = listOf("scope.launch { state.offset.snapTo(", "derivedStateOf {", ".offset { IntOffset(", ".drawBehind {", "val p = maxOf(")
        for (line in reads) assertTrue(line, fine.any { it in line })
        val scaled = panels.substringAfter(".graphicsLayer {").substringBefore("}")
        assertTrue("the chat's size is read as it is drawn", "val p = maxOf(state.progressStart, state.progressEnd)" in scaled)
    }

    @Test
    fun theCoveredListIsBuiltButNotPlaced() {
        val box = panels.substringAfter(".width(startW)").substringBefore(".width(endW)")
        assertTrue("if (listInSight) it.place(0, 0)" in box)
        assertTrue("if (listBuilt) CompositionLocalProvider(LocalListInSight provides listInSight, content = start)" in box)
        // Not before it was asked for the first time; and the members, opened far less, not at all.
        assertTrue("if (listInSight) listBuilt = true" in panels)
        assertTrue("{ if (membersInSight) end() }" in panels)
        // A word spoken moves no ring that is covered.
        assertTrue("if (speaking != null && ceo.villa.matty.ui.home.LocalListInSight.current) SpeakingRing(" in function("ui/components/Components.kt", "fun Avatar("))
        // A keyboard's Enter isn't for a row that is covered.
        assertTrue("if (!listInSight && focusInList) focus.clearFocus()" in panels)
    }

    @Test
    fun whatWasOpenInTheListGoesWithIt() {
        val open = Regex("""var (\w+) by remember(?:Saveable)? \{ mutableStateOf""")
        for ((name, held) in listOf(
            function("ui/home/Sidebar.kt", "private fun TeamSidebar(") to listOf("categoryHeld", "conversationHeld"),
            function("ui/home/Sidebar.kt", "fun DmSidebar(") to listOf("held"),
            function("ui/chat/Unsent.kt", "internal fun UnsentNote(") to listOf("open"),
        )) {
            assertEquals(held, open.findAll(name).map { it.groupValues[1] }.toList())
            val gone = name.substringAfter("WhenListLeaves {").substringBefore("}")
            for (h in held) assertTrue("$h is let go", "$h = null" in gone || "$h = false" in gone)
        }
    }

    @Test
    fun theListBeginsAtItsTopEachTimeItShows() {
        for (list in listOf("fun ServerRail(", "private fun TeamSidebar(", "fun DmSidebar("))
            assertTrue(list, ".requestScrollToItem(0)" in function("ui/home/Sidebar.kt", list).substringAfter("WhenListLeaves {").substringBefore("}"))
    }

    @Test
    fun threadsSwitchedOnOrOffElsewhereReachTheKeptList() {
        val followed = function("ui/home/Sidebar.kt", "private fun threadsCollapsed(")
        assertTrue("val prefs by repo.preferences.collectAsState()" in followed && "val config by repo.config.collectAsState()" in followed)
        assertTrue("return remember(prefs, config) { repo.collapsedThreads }" in followed)
        val sidebar = File(main, "ui/home/Sidebar.kt").readText()
        // Asked of the repository anywhere else, it would be as it was when the list was built.
        assertEquals(1, Regex("""repo\.collapsedThreads\b""").findAll(sidebar).count())
        for (list in listOf("fun ServerRail(", "private fun TeamSidebar(", "fun DmSidebar("))
            assertTrue(list, "val crt = threadsCollapsed()" in function("ui/home/Sidebar.kt", list))
        assertTrue("if (crt) {" in function("ui/home/Sidebar.kt", "private fun TeamSidebar("))
        val counts = Regex("""repo\.unreadOf\(.*?]([^)]*)\)""").findAll(sidebar).map { it.groupValues[1] }.toList()
        assertEquals("each row is told too", listOf(", crt", ", crt", ", crt", ", crt"), counts)
    }

    @Test
    fun aCustomStatusIsLookedAtAgainWhenTheListShows() {
        val row = function("ui/home/Sidebar.kt", "fun DmRow(")
        // Before the status is worked out, and only in a row that has one: the others aren't composed again.
        val asks = row.lines().indexOfFirst { it.trim() == "if (!user?.props?.get(\"customStatus\").isNullOrBlank()) LocalListInSight.current" }
        assertTrue(asks >= 0)
        assertTrue(asks < row.lines().indexOfFirst { "val custom = ownStatus(user, facts)" in it })
        assertEquals(1, Regex("""LocalListInSight""").findAll(row).count())
    }

    @Test
    fun aCoveredListFollowsToAnotherTeamAMomentLater() {
        val side = function("ui/home/Sidebar.kt", "fun ChannelSidebar(")
        // In sight it changes at once; behind the chat, not in the frame that opens the conversation.
        assertTrue("if (inSight) shown = current" in side)
        assertTrue("LaunchedEffect(current, inSight) { if (!inSight) { delay(FOLLOW_MS); shown = current } }" in side)
        assertTrue("shown.let { if (it == null) DmSidebar(nav) else TeamSidebar(nav, it) }" in side)
    }
}
