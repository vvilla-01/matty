package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.User
import ceo.villa.matty.plugins.PersonFacts
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.villanet.BoardTab
import ceo.villa.matty.plugins.villanet.PEOPLE_RETRY_MOST_MS
import ceo.villa.matty.plugins.villanet.PEOPLE_RETRY_MS
import ceo.villa.matty.plugins.villanet.PEOPLE_SPREAD_MS
import ceo.villa.matty.plugins.villanet.PeopleShelf
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnLevelPerson
import ceo.villa.matty.plugins.villanet.VnLevels
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.boardTabs
import ceo.villa.matty.plugins.villanet.chatBoardFoot
import ceo.villa.matty.plugins.villanet.levelsOffered
import ceo.villa.matty.plugins.villanet.looksOffered
import ceo.villa.matty.plugins.villanet.peopleRetryGap
import ceo.villa.matty.plugins.villanet.rankWords
import ceo.villa.matty.plugins.villanet.unlistedFacts
import ceo.villa.matty.plugins.villanet.withLevelsAndLooks
import ceo.villa.matty.ui.home.HEADER_NAME_LEAST
import ceo.villa.matty.ui.home.levelChipText
import ceo.villa.matty.ui.home.levelShown
import ceo.villa.matty.ui.home.nameRoom
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Levels in the app (Matty Plugin 4.8.0): the contract's shapes as the app reads them, when
 * `GET /levels` is asked, who shows which level, a profile's words for one, the Chat board, and the
 * chip's place in a post header and a member row. The answers are written here as the contract
 * gives them, until the plugin's own fixtures are copied in.
 */
class VillaNetLevelsTest {
    private inline fun <reified T> decode(ser: kotlinx.serialization.KSerializer<T>, json: String): T = MattermostJson.decodeFromString(ser, json)

    @Test
    fun theContractsShapesAreReadAsSent() {
        val levels = decode(VnLevels.serializer(), """{"version":"v7","people":{"u-alice":3,"u-bob":0}}""")
        assertEquals("v7", levels.version)
        assertEquals(mapOf("u-alice" to 3, "u-bob" to 0), levels.people)

        val person = decode(VnLevelPerson.serializer(), """{"level":3,"xp":455,"levelXP":55,"nextXP":255,"rank":4,"messages":31}""")
        assertEquals(VnLevelPerson(3, 455, 55, 255, 4, 31), person)

        val snap = decode(VnSnapshot.serializer(), """{"streams":[],"people":{},"levels":{"version":"v7"},"looks":{"version":"k2"}}""")
        assertEquals("v7", snap.levels?.version)
        assertEquals("k2", snap.looks?.version)
        // Absent while off.
        val off = decode(VnSnapshot.serializer(), """{"streams":[],"people":{}}""")
        assertNull(off.levels)
        assertNull(off.looks)

        val boards = decode(
            VnBoards.serializer(),
            """{"version":"b1","allTime":[],"month":[],"people":{},"chat":[{"rank":1,"title":"Alice","xp":455,"level":3,"userId":"u-alice","username":"alice","displayName":"Alice"}],"chatTotal":12}""",
        )
        assertEquals(1, boards.chat.size)
        assertEquals(455L, boards.chat[0].xp)
        assertEquals(3, boards.chat[0].level)
        assertEquals(12, boards.chatTotal)
    }

    @Test
    fun nothingIsAskedOfAPluginOlderThan480() {
        assertFalse(levelsOffered(null))
        assertFalse(levelsOffered(""))
        assertFalse(levelsOffered("4.7.0"))
        assertTrue(levelsOffered("4.8.0"))
        assertTrue(levelsOffered("4.9.1"))
        assertFalse(looksOffered("4.7.9"))
        assertTrue(looksOffered("4.8.0"))
    }

    // ---- the shelf ----------------------------------------------------------------------------

    private class Fixture(scope: CoroutineScope, jitter: Double = 0.0, spreadMs: Long = 1) {
        val held = MutableStateFlow<VnLevels?>(null)
        var allowed = true
        var visible = true
        val calls = Channel<String>(Channel.UNLIMITED)
        var levels = VnLevels("v1", mapOf("u-alice" to 2))
        var tag = "\"t1\""
        var now = 1_000_000L
        var failing = false
        val shelf = PeopleShelf(
            scope = scope,
            clock = { now },
            fetch = { sent ->
                calls.send(sent ?: "(no tag)")
                if (failing) throw java.io.IOException("503")
                if (sent == tag) null else VillaNetApi.Tagged(levels, tag)
            },
            held = held, versionOf = { it.version }, allowed = { allowed }, visible = { visible }, jitter = { jitter }, spreadMs = spreadMs,
        )

        suspend fun nextCall(): String = withTimeout(2_000) { calls.receive() }
        suspend fun noCallWithin(ms: Long) = assertNull("an unexpected read of the levels", withTimeoutOrNull(ms) { calls.receive() })
        suspend fun settle() { repeat(5) { yield() }; delay(5) }
    }

    @Test
    fun theWordReadsAtOnceWithNoCopyAndWithTheTagWhenItMoves() = runBlocking {
        val f = Fixture(this)
        f.shelf.follow("v1")
        assertEquals("(no tag)", f.nextCall())
        f.settle()
        assertEquals(2, f.held.value?.people?.get("u-alice"))
        // The same word again: nothing.
        f.shelf.follow("v1")
        f.noCallWithin(30)

        // The word moves: read with the copy's tag, once however often it is said.
        f.levels = VnLevels("v2", mapOf("u-alice" to 3, "u-bob" to 0)); f.tag = "\"t2\""
        f.shelf.follow("v2")
        f.shelf.follow("v2")
        assertEquals("\"t1\"", f.nextCall())
        f.settle()
        assertEquals("v2", f.held.value?.version)
        f.noCallWithin(30)
        f.shelf.clear()
        assertNull(f.held.value)
    }

    @Test
    fun aMovedWordIsReadARandomShareOfThreeSecondsLater() = runBlocking {
        assertEquals(3_000L, PEOPLE_SPREAD_MS)
        // The longest wait the share can give: the whole spread.
        val f = Fixture(this, jitter = 1.0, spreadMs = 400)
        f.shelf.follow("v1")
        assertEquals("with no copy, at once", "(no tag)", f.nextCall())
        f.settle()
        f.levels = VnLevels("v2", emptyMap()); f.tag = "\"t2\""
        f.shelf.follow("v2")
        f.noCallWithin(250)
        assertEquals("\"t1\"", f.nextCall())
        f.settle()
        assertEquals("v2", f.held.value?.version)
    }

    @Test
    fun nothingIsReadWhileTheFeatureIsOffOrThePluginTooOld() = runBlocking {
        val f = Fixture(this)
        f.allowed = false
        f.shelf.follow("v1")
        f.shelf.lookedAt()
        f.shelf.behind()
        f.noCallWithin(40)
        assertNull(f.held.value)
        // Allowed now (the answer of `/access` came): something that shows them opens and reads.
        f.allowed = true
        f.shelf.lookedAt()
        assertEquals("(no tag)", f.nextCall())
    }

    @Test
    fun inTheBackgroundTheWordWaitsForMattyToComeBack() = runBlocking {
        val f = Fixture(this)
        f.shelf.follow("v1")
        f.nextCall(); f.settle()
        f.visible = false
        f.levels = VnLevels("v2", emptyMap()); f.tag = "\"t2\""
        f.shelf.follow("v2")
        f.noCallWithin(40)
        f.visible = true
        f.shelf.cameBack()
        assertEquals("\"t1\"", f.nextCall())
        f.settle()
        assertEquals("v2", f.held.value?.version)
        // Back again with nothing missed: nothing.
        f.shelf.cameBack()
        f.noCallWithin(30)
    }

    @Test
    fun somethingThatShowsThemOpeningReadsOnlyWhatIsBehind() = runBlocking {
        val f = Fixture(this)
        f.shelf.lookedAt()
        assertEquals("(no tag)", f.nextCall())
        f.settle()
        f.shelf.follow("v1")
        f.shelf.lookedAt()
        f.noCallWithin(30)
    }

    @Test
    fun withNoCopyAReadThatFailsIsTriedAgainOnlyAfterAGrowingGapAndSpread() = runBlocking {
        assertEquals(15_000L, PEOPLE_RETRY_MS)
        assertEquals(listOf(15_000L, 30_000L, 60_000L, 120_000L, 120_000L, 120_000L), (1..6).map { peopleRetryGap(it) })
        assertEquals(120_000L, PEOPLE_RETRY_MOST_MS)

        val f = Fixture(this, jitter = 1.0, spreadMs = 300)
        f.failing = true
        // Three pushed snapshots a moment apart, all with a word the shelf has no copy of: one read.
        repeat(3) {
            f.shelf.follow("v1")
            f.settle(); f.now += 20
        }
        assertEquals("(no tag)", f.nextCall())
        f.noCallWithin(40)
        assertNull(f.held.value)

        // Short of the gap: still nothing.
        f.now += PEOPLE_RETRY_MS - 100
        f.shelf.follow("v1")
        f.noCallWithin(40)
        // The gap has passed: the next snapshot reads, a random share of the spread later.
        f.now += 100
        f.shelf.follow("v1")
        f.noCallWithin(150)
        assertEquals("(no tag)", f.nextCall())
        f.settle()

        // Failed twice: the gap is 30 s now.
        f.now += PEOPLE_RETRY_MS
        f.shelf.follow("v1")
        f.noCallWithin(400)
        f.now += PEOPLE_RETRY_MS
        f.shelf.follow("v1")
        assertEquals("(no tag)", f.nextCall())
        f.settle()

        // Somebody opening a profile reads at once, gap or not.
        f.failing = false
        f.shelf.lookedAt()
        assertEquals("(no tag)", f.nextCall())
        f.settle()
        assertEquals("v1", f.held.value?.version)

        // A read that succeeded starts the gaps again from 15 s: the copy goes (the reader's own
        // change took it), the read behind it fails once, and 15 s later the next snapshot reads.
        f.failing = true
        f.shelf.took { null }
        assertEquals("(no tag)", f.nextCall())
        f.settle()
        f.now += PEOPLE_RETRY_MS
        f.shelf.follow("v1")
        assertEquals("(no tag)", f.nextCall())
        f.settle()

        // Another server (cleared): a first read is at once again, even after failures before.
        f.failing = true
        f.shelf.clear()
        f.shelf.follow("v1")
        assertEquals("(no tag)", f.nextCall())
        f.settle()
        f.shelf.clear()
        f.shelf.follow("v1")
        assertEquals("(no tag)", f.nextCall())
        f.settle()
        // That one failed read after clear() counts alone: the next snapshot reads 15 s later, not 30 s or more.
        f.now += PEOPLE_RETRY_MS - 100
        f.shelf.follow("v1")
        f.noCallWithin(400)
        f.now += 100
        f.shelf.follow("v1")
        assertEquals("(no tag)", f.nextCall())
    }

    // ---- who shows which level ---------------------------------------------------------------

    @Test
    fun everybodyNotListedIsAtLevelZeroWhileLevelsAreOn() {
        val base = mapOf("u-carol" to PersonFacts(live = true))
        val on = withLevelsAndLooks(base, mapOf("u-alice" to 4), null)
        assertEquals(4, on["u-alice"]?.level)
        assertEquals(0, on["u-carol"]?.level)
        assertTrue(on["u-carol"]!!.live)
        assertEquals(PersonFacts(level = 0), unlistedFacts(true))
        // Off (or not yet read): nobody has a level, and nobody unlisted is given one.
        val off = withLevelsAndLooks(base, null, null)
        assertNull(off["u-carol"]?.level)
        assertNull(unlistedFacts(false))
        // A look rides along with the level.
        val look = PersonLook(background = androidx.compose.ui.graphics.Color.Black, text = androidx.compose.ui.graphics.Color.White)
        assertEquals(look, withLevelsAndLooks(base, null, mapOf("u-dave" to look))["u-dave"]?.look)
    }

    @Test
    fun theChipIsForPeopleNotBotsOrGuests() {
        val alice = User(id = "u-alice", username = "alice")
        val bot = User(id = "u-bot", username = "bot", isBot = true)
        val guest = User(id = "u-erin", username = "erin", roles = "system_guest")
        assertEquals(0, levelShown(0, alice))
        assertEquals(7, levelShown(7, alice))
        assertNull(levelShown(0, bot))
        assertNull(levelShown(3, guest))
        assertNull("unknown yet", levelShown(2, null))
        assertNull("levels off", levelShown(null, alice))
        assertEquals("Lv 12", levelChipText(12))
    }

    @Test
    fun theLevelOnAProfileSaysTheServersFigures() {
        val before = rankWords(2, null)
        assertEquals("Level 2", before.title)
        assertNull(before.toNext)
        assertEquals("nothing more to say until the server answers", "Level 2", before.said)
        val w = rankWords(0, VnLevelPerson(level = 3, xp = 455, levelXP = 55, nextXP = 255, rank = 4, messages = 31))
        assertEquals("Level 3", w.title)
        assertEquals(55f / 255f, w.progress, 1e-6f)
        assertEquals("55 of 255 XP to level 4", w.toNext)
        assertEquals("Rank 4 · 31 messages", w.standing)
        assertEquals(listOf("55 of 255 XP to level 4", "Rank 4 · 31 messages"), w.lines)
        assertEquals("Level 3. 55 of 255 XP to level 4. Rank 4 · 31 messages", w.said)
        assertEquals("Not ranked yet", rankWords(0, VnLevelPerson()).standing)
        assertEquals("Rank 1 · 1 message", rankWords(0, VnLevelPerson(level = 1, rank = 1, messages = 1, nextXP = 155)).standing)
    }

    @Test
    fun theChatBoardSaysHowManyItLeavesOut() {
        assertEquals("Top 10 of 42", chatBoardFoot(10, 42))
        assertNull(chatBoardFoot(3, 3))
        assertNull(chatBoardFoot(0, 0))
    }

    // ---- the chip's place -----------------------------------------------------------------------

    @Test
    fun aPostHeadersNameKeepsItsLeastRoom() {
        val least = 96
        // A long name and long marks on a narrow line: the name keeps 96, the marks have the rest.
        assertEquals(96 to 204, nameRoom(300, 400, 260, least))
        // A short name keeps all of itself.
        assertEquals(40 to 200, nameRoom(300, 40, 200, least))
        // Room for both.
        assertEquals(120 to 100, nameRoom(300, 120, 100, least))
        // Marks that fit leave the name the rest.
        assertEquals(200 to 100, nameRoom(300, 400, 100, least))
        assertEquals(96f, HEADER_NAME_LEAST.value)
    }

    private fun source(path: String): String = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/$path") }.first { it.isFile }.readText()

    @Test
    fun theChipComesRightAfterTheNameAndFollowsTheAuthor() {
        val item = source("ui/chat/MessageItem.kt")
        val header = item.substring(item.indexOf("private fun Header("), item.indexOf("private fun Post.byAuthor"))
        val chip = header.indexOf("LevelChip(")
        assertTrue("the header draws the chip", chip > 0)
        assertTrue("before BotTag", chip < header.indexOf("BotTag()"))
        assertTrue("before the status emoji and Live", chip < header.indexOf("headerMarks(user, facts)"))
        assertTrue("one author's facts, as Live", header.contains("personOf(if (post.byAuthor(repo.postUsernameOverride)) post.userId else null)"))
        assertTrue("the name keeps its least room", header.contains("HeaderLine("))

        val list = source("ui/home/MemberList.kt")
        val row = list.substring(list.indexOf("fun MemberRow("), list.indexOf("sealed interface StatusLineContent"))
        assertTrue("the name gives way to the chip", row.contains("color = colors.name, modifier = Modifier.weight(1f, fill = false)"))
        assertTrue(row.indexOf("LevelChip(") in 1 until row.indexOf("BotTag(colors.words)"))
        // Then the awards, after the chip in both, leaving the rest of the line its room.
        assertTrue(header.indexOf("AwardBadges(facts.awards, 15.sp, leaves = headerRest(facts.live, ") in chip until header.indexOf("BotTag()"))
        assertTrue(row.indexOf("AwardBadges(facts.awards, 15.sp, leaves = HEADER_NAME_LEAST)") in row.indexOf("LevelChip(") until row.indexOf("BotTag(colors.words)"))
    }

    @Test
    fun theBoardsTabHasAChatBoardWhileLevelsAreOn() {
        val ui = panelSource()
        val tab = ui.substring(ui.indexOf("internal fun BoardsTab("), ui.indexOf("private fun BoardTabRow("))
        assertTrue(tab.contains("val chatOn = snap.levels != null && levelsOffered(access?.version)"))
        assertTrue(tab.contains("chatOn = chatOn, own = mayDo(access, CAN_AWARDS))"))
        assertTrue(tab.contains("BoardTab.Chat -> chat(host, snap, boards, me)"))
        val board = ui.substring(ui.indexOf("private fun LazyListScope.chat("), ui.indexOf("private fun LazyListScope.achievements("))
        assertTrue(board.contains("ChatBoardRow(host, snap, l, me, most)"))
        assertEquals(listOf(BoardTab.Streamers, BoardTab.Chat), boardTabs(VnBoards(), clipsOn = false, chatOn = true, own = false))
        assertEquals(listOf(BoardTab.Streamers), boardTabs(VnBoards(), clipsOn = false, chatOn = false, own = false))
    }
}
