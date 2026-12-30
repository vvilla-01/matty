package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.BoardTab
import ceo.villa.matty.plugins.villanet.VnAchievementKind
import ceo.villa.matty.plugins.villanet.VnAchiever
import ceo.villa.matty.plugins.villanet.VnBestClipper
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnChatRow
import ceo.villa.matty.plugins.villanet.VnFan
import ceo.villa.matty.plugins.villanet.VnLeader
import ceo.villa.matty.plugins.villanet.VnMonthMedals
import ceo.villa.matty.plugins.villanet.VnStepHeld
import ceo.villa.matty.plugins.villanet.boardFoot
import ceo.villa.matty.plugins.villanet.boardName
import ceo.villa.matty.plugins.villanet.boardOpened
import ceo.villa.matty.plugins.villanet.boardShare
import ceo.villa.matty.plugins.villanet.boardTabs
import ceo.villa.matty.plugins.villanet.chatBoardSub
import ceo.villa.matty.plugins.villanet.clipperScore
import ceo.villa.matty.plugins.villanet.durationSaid
import ceo.villa.matty.plugins.villanet.familySub
import ceo.villa.matty.plugins.villanet.fanRows
import ceo.villa.matty.plugins.villanet.highestStep
import ceo.villa.matty.plugins.villanet.inView
import ceo.villa.matty.plugins.villanet.hoursBoardSub
import ceo.villa.matty.plugins.villanet.ladder
import ceo.villa.matty.plugins.villanet.medalRows
import ceo.villa.matty.plugins.villanet.medalsSub
import ceo.villa.matty.plugins.villanet.ordinal
import ceo.villa.matty.plugins.villanet.thousands
import ceo.villa.matty.plugins.villanet.twitchPart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which boards there are to look at, in which order their rows come, and how their figures read. */
class BoardRulesTest {
    private val hours = VnAchievementKind("streamed", "Streamed", "hours", listOf(10, 50, 100), listOf("a", "b", "c"))

    @Test
    fun aBoardIsThereWhileItIsSwitchedOnEvenWithNobodyOnIt() {
        assertEquals(listOf(BoardTab.Streamers), boardTabs(VnBoards(), clipsOn = false, chatOn = false, own = false))
        assertEquals(BoardTab.entries.toList(), boardTabs(VnBoards(watchBoards = true, achievementKinds = listOf(hours)), clipsOn = true, chatOn = true, own = true))
        // From a plugin that doesn't say its board is on, rows say it; and somebody holding Best Clipper does with clips off.
        assertEquals(
            listOf(BoardTab.Streamers, BoardTab.Snoopers, BoardTab.Clippers),
            boardTabs(VnBoards(watchAllTime = listOf(VnLeader(1, "Bob", 60)), bestClipper = VnBestClipper("u-bob")), clipsOn = false, chatOn = false, own = false),
        )
    }

    @Test
    fun theTabOpensOnTheBoardLastLookedAtWhileItIsStillThere() {
        val b = VnBoards(watchBoards = true, watchAllTime = listOf(VnLeader(1, "Bob", 60)))
        val tabs = boardTabs(b, clipsOn = true, chatOn = false, own = true)
        assertEquals(BoardTab.You, boardOpened(tabs, "You", b))
        assertEquals("Chat was switched off: the first with anybody on it", BoardTab.Snoopers, boardOpened(tabs, "Chat", b))
        assertEquals(BoardTab.Snoopers, boardOpened(tabs, null, b))
        assertEquals(BoardTab.Streamers, boardOpened(tabs, null, b.copy(month = listOf(VnLeader(1, "Dave", 60)))))
        val apps = VnBoards(watchBoards = true, achievementKinds = listOf(hours), achievements = listOf(VnAchiever("u-bob")))
        assertEquals("only an app has been opened", BoardTab.Achievements, boardOpened(boardTabs(apps, clipsOn = true, chatOn = true, own = true), null, apps))
        assertEquals("nobody anywhere", BoardTab.Streamers, boardOpened(tabs, null, VnBoards(watchBoards = true)))
        assertEquals(BoardTab.Streamers, boardOpened(tabs, "nonsense", VnBoards()))
    }

    @Test
    fun aBoardSaysHowManyAreOnItAndWhatTheyComeTo() {
        val rows = listOf(VnLeader(1, "Dave", 7_200), VnLeader(2, "Bob", 5_400))
        assertEquals("2 streamers · 3h 30m between them", hoursBoardSub(rows, 2, "streamer"))
        assertEquals("25 snoopers · 3h 30m between them", hoursBoardSub(rows, 25, "snooper"))
        assertEquals("a total that wasn't sent is the rows", "1 streamer · 2h between them", hoursBoardSub(rows.take(1), 0, "streamer"))
        assertEquals("Showing the top 10 of 25.", boardFoot(10, 25))
        assertNull(boardFoot(3, 3))
        assertNull(boardFoot(0, 0))
        val chat = listOf(VnChatRow(1, "Bob", 9_000, 5), VnChatRow(2, "Dave", 120, 1))
        assertEquals("2 people · ${thousands(9_120)} XP between them", chatBoardSub(chat, 2))
        assertEquals("Top 2 of 25", chatBoardSub(chat, 25))
        assertEquals("1 person · 120 XP between them", chatBoardSub(chat.drop(1), 0))
    }

    @Test
    fun aRowsFiguresReadThePanelsWay() {
        assertNull(twitchPart(VnLeader(1, "Dave", 7_200)))
        assertEquals("2h 10m of it on Twitch", twitchPart(VnLeader(1, "Dave", 90_000, twitchSeconds = 7_800)))
        assertEquals(1f, boardShare(100, 100))
        assertEquals(0.5f, boardShare(50, 100))
        assertEquals("a little, for a little", 0.02f, boardShare(1, 100_000))
        assertEquals(0f, boardShare(0, 0))
        assertEquals(listOf("45 seconds", "1 minute", "1 hour 1 minute", "2 hours", "26 hours"), listOf(45L, 60L, 3_660L, 7_200L, 93_900L).map(::durationSaid))
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "102nd", "111th"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 102, 111).map(::ordinal))
        assertEquals("142 upvotes · 9 clips", clipperScore(142, 9))
        assertEquals("1 upvote · 1 clip", clipperScore(1, 1))
        assertEquals(listOf("Dave", "@dave", "Somebody"), listOf(boardName("Dave", "dave"), boardName(" ", "dave"), boardName("", "")))
    }

    @Test
    fun theMedalTableIsReadAsOneIs() {
        val rows = medalRows(listOf(
            VnMonthMedals("u-c", displayName = "carol", silver = listOf("2026-01", "2026-03")),
            VnMonthMedals("u-n", displayName = "Nobody"),
            VnMonthMedals("u-b", displayName = "Bob", gold = listOf("2026-01"), bronze = listOf("2026-02")),
            VnMonthMedals("u-a", username = "alice", gold = listOf("2026-02", "2026-03")),
            VnMonthMedals("u-d", displayName = "Al", silver = listOf("2026-02", "2025-12")),
        ))
        // Wins, then seconds, then thirds, then by name whatever its case; nobody without a medal.
        assertEquals(listOf("@alice", "Bob", "Al", "carol"), rows.map { it.name })
        assertEquals("newest first", listOf("2026-03", "2026-02"), rows[0].places[0])
        assertEquals("Podium finishes in months that have ended · 4 months", medalsSub(rows))
        assertEquals("Podium finishes in months that have ended · 1 month", medalsSub(medalRows(listOf(VnMonthMedals("u", gold = listOf("2026-01"))))))
    }

    @Test
    fun fansComeByTheirHours() {
        val fans = listOf(VnFan("u-d", "dave", "u-b", "Bob", 3), VnFan("u-a", "Alice", "u-b", "Bob", 3), VnFan("u-c", "Carol", "u-d", "Dave", 41))
        assertEquals(listOf("Carol", "Alice", "dave"), fanRows(fans).map { it.streamer })
    }

    @Test
    fun aLadderHasEveryStepHighestFirstAndEverybodyOnTheirHighest() {
        val holders = listOf(
            VnAchiever("u-a", have = listOf(VnStepHeld("streamed", 1), VnStepHeld("podium", 2))),
            VnAchiever("u-b", have = listOf(VnStepHeld("streamed", 3))),
            VnAchiever("u-c", have = listOf(VnStepHeld("podium", 1))),
            VnAchiever("u-d", have = listOf(VnStepHeld("streamed", 1))),
        )
        val rungs = ladder(hours, holders)
        assertEquals(listOf(3 to 100L, 2 to 50L, 1 to 10L), rungs.map { it.tier to it.step })
        assertEquals(listOf(listOf("u-b"), emptyList(), listOf("u-a", "u-d")), rungs.map { r -> r.people.map { it.userId } })
        assertEquals(3, highestStep(hours, holders))
        assertEquals(0, highestStep(hours, emptyList()))
        assertEquals("Hours streamed · 3 people", familySub(hours, holders))
        // Steps taken away meanwhile: whoever stood past the last there is now stands on it.
        assertTrue(ladder(hours.copy(tiers = listOf(10, 50)), holders).first().people.map { it.userId } == listOf("u-b"))
    }

    /** Cut off just after a tab nothing would say that there are more boards: the start of the next one shows, and the row runs to the window's edge. */
    @Test
    fun theBoardsTabsShowThatThereAreMore() {
        val ui = panelSource()
        val at = ui.indexOf("private fun BoardChips(").also { assertTrue(it >= 0) }
        val row = ui.substring(at, ui.indexOf("\n}\n", at))
        assertTrue(row.contains("modifier.bleed(16.dp).height(CHIPS_HEIGHT).horizontalScroll(row).selectableGroup().padding(start = 16.dp, end = 16.dp,"))
        // Again when the board is open: the finger that turned the page may have held the row until then.
        assertTrue(row.contains("LaunchedEffect(start, end, row.viewportSize, open) {"))
        assertTrue(row.contains("inView(row.value, row.viewportSize, start, end, with(density) { TAB_PEEK.roundToPx() }).coerceIn(0, row.maxValue)"))
        // More than the 8dp between two tabs, or it would be the gap alone.
        assertTrue(ui.contains("private val TAB_PEEK = 32.dp"))
        // A request to be brought into view would move the panel's pages by what the row has no room for.
        assertTrue("bringIntoView(" !in ui)
    }

    @Test
    fun theChosenBoardsTabComesIntoViewWithTheStartOfTheNext() {
        assertEquals("in view already", 0, inView(now = 0, view = 400, start = 16, end = 116, peek = 32).coerceAtLeast(0))
        assertEquals(200, inView(now = 200, view = 400, start = 240, end = 340, peek = 32))
        assertEquals("cut off at the end", 132, inView(now = 0, view = 400, start = 400, end = 500, peek = 32))
        assertEquals("just out by its neighbour's start", 12, inView(now = 0, view = 400, start = 280, end = 380, peek = 32))
        assertEquals("back again", 68, inView(now = 200, view = 400, start = 100, end = 180, peek = 32))
        assertTrue("before the first there is nothing", inView(now = 60, view = 400, start = 16, end = 116, peek = 32) < 0)
    }
}
