package ceo.villa.matty

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PersonAward
import ceo.villa.matty.plugins.PersonFacts
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.villanet.FanOf
import ceo.villa.matty.plugins.villanet.VillaNetAwardLogic
import ceo.villa.matty.plugins.villanet.VnAwardBeside
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnFan
import ceo.villa.matty.plugins.villanet.VnPersonFacts
import ceo.villa.matty.plugins.villanet.VnSnapshot
import ceo.villa.matty.plugins.villanet.VnStream
import ceo.villa.matty.plugins.villanet.boardAwards
import ceo.villa.matty.plugins.villanet.chosenNameIn
import ceo.villa.matty.plugins.villanet.clapperOf
import ceo.villa.matty.plugins.villanet.fanOnCard
import ceo.villa.matty.plugins.villanet.personsOf
import ceo.villa.matty.plugins.villanet.withLevelsAndLooks
import ceo.villa.matty.ui.chat.headerRest
import ceo.villa.matty.ui.home.awardsSaid
import ceo.villa.matty.ui.home.badgesThatFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The awards beside a name: each with its own picture and the server's words, and never at the name's cost. */
class AwardBadgesTest {
    private fun award(kind: String, rank: Int = 0, family: String = "", tier: Int = 0) = VnAwardBeside(kind, kind, rank, family, tier, "says $kind $rank")

    @Test
    fun eachAwardHasItsOwnPictureAndAnUnknownOneNone() {
        fun art(a: VnAwardBeside) = VillaNetAwardLogic.badge(a)?.res
        assertEquals(R.drawable.vn_stream_alltime_1, art(award("alltime", 1)))
        assertEquals(R.drawable.vn_stream_monthly_3, art(award("month", 3)))
        assertEquals("a month that is over is not this month's place", R.drawable.vn_stream_past_2, art(award("past", 2)))
        assertEquals(R.drawable.vn_snoop_alltime_1, art(award("snooper")))
        assertEquals(R.drawable.vn_clip_best, art(award("clipper")))
        assertEquals(R.drawable.vn_fan_biggest, art(award("fan")))
        assertEquals(R.drawable.vn_ach_podium_4, art(award("ach", family = "podium", tier = 4)))
        assertEquals("a 24/7 channel's own family", R.drawable.vn_ach_channel_2, art(award("ach", family = "ch-1a2b", tier = 2)))
        assertEquals(2, VillaNetAwardLogic.badge(award("ach", family = "streamed", tier = 7))?.studs)
        // Free times, a connected account and Matty's official apps have one step, and one coin whatever step a server says.
        for (tier in listOf(1, 2, 9)) {
            assertEquals(R.drawable.vn_ach_freetimes_1, art(award("ach", family = "freetimes", tier = tier)))
            assertEquals(R.drawable.vn_ach_steam_1, art(award("ach", family = "steam", tier = tier)))
            assertEquals(R.drawable.vn_ach_twitch_1, art(award("ach", family = "twitch", tier = tier)))
            assertEquals(R.drawable.vn_ach_hytale_1, art(award("ach", family = "hytale", tier = tier)))
            assertEquals(R.drawable.vn_ach_android_1, art(award("ach", family = "android", tier = tier)))
            assertEquals(R.drawable.vn_ach_plasma_1, art(award("ach", family = "plasma", tier = tier)))
            assertEquals(0, VillaNetAwardLogic.badge(award("ach", family = "plasma", tier = tier))?.studs)
        }
        // Nothing is drawn that isn't known, rather than another award.
        listOf(award("marathon", 1), award("alltime", 0), award("month", 4), award("past"), award("ach"), award("ach", family = "podium"), award("")).forEach { assertNull(art(it)) }
        val mixed = VillaNetAwardLogic.beside(listOf(award("fan"), award("marathon", 1), award("alltime", 2)))
        assertEquals("the rest keep their order", listOf("says fan 0", "says alltime 2"), mixed.map { it.says })
    }

    @Test
    fun theyComeWithWhatIsKnownOfAPersonAndStayWithIt() {
        val snap = VnSnapshot(people = mapOf("u-bob" to VnPersonFacts(awards = listOf(award("alltime", 2)))))
        val crown = PersonAward(R.drawable.vn_stream_alltime_2, 0, "says alltime 2")
        // Somebody known for nothing else, and to a reader who may not watch.
        assertEquals(PersonFacts(awards = listOf(crown)), personsOf(snap, null, canWatch = false)["u-bob"])
        // Levels and looks beside them, and another module's facts, take nothing away.
        assertEquals(listOf(crown), withLevelsAndLooks(personsOf(snap, null, false), mapOf("u-bob" to 3), null).getValue("u-bob").awards)
        assertEquals(listOf(crown), (PersonFacts(live = true) + PersonFacts(awards = listOf(crown))).awards)
        assertEquals(listOf(crown), (PersonFacts(awards = listOf(crown)) + PersonFacts(live = true)).awards)
    }

    @Test
    fun onlyAsManyAreDrawnAsLeaveTheNameItsRoom() {
        // 5 before the first, 15 wide, 3 between them.
        fun fit(count: Int, room: Int) = badgesThatFit(count, room, lead = 5, size = 15, gap = 3)
        assertEquals(4, fit(4, 74))
        assertEquals("never a part of one", 3, fit(4, 73))
        assertEquals(1, fit(4, 20))
        assertEquals(0, fit(4, 19))
        assertEquals("a line with no room left at all", 0, fit(4, -80))
        assertEquals(0, fit(0, 500))
        assertEquals("a line as wide as it likes", 4, fit(4, Int.MAX_VALUE))
        // What a post's header leaves for the time, longer with its day, and for Live.
        fun rest(live: Boolean = false, today: Boolean = true, emoji: Boolean = false, pinned: Boolean = false) = headerRest(live, today, emoji, pinned)
        assertEquals(60.dp, rest())
        assertTrue(rest(live = true) > rest())
        assertTrue(rest(today = false) > rest())
        // And for a status's emoji (16 wide, 4 before it) and a pin (13 and 4), which come after them too.
        assertEquals(rest() + 20.dp, rest(emoji = true))
        assertEquals(rest(live = true, today = false) + 37.dp, rest(live = true, today = false, emoji = true, pinned = true))
        val item = File("src/main/java/ceo/villa/matty/ui/chat/MessageItem.kt").readText()
        assertTrue(item.contains("sameDay(post.createAt, System.currentTimeMillis()), marks.emoji != null, post.isPinned))"))
        assertEquals("2nd for airtime, all time, Top Snooper", awardsSaid(listOf(PersonAward(1, says = "2nd for airtime, all time"), PersonAward(2, says = " "), PersonAward(3, says = "Top Snooper"))))
    }

    @Test
    fun aBoardDoesntDrawTheCrownItAlreadyShows() {
        val snap = VnSnapshot(people = mapOf("u-bob" to VnPersonFacts(awards = listOf(award("alltime", 1), award("snooper")))))
        assertEquals(listOf("says alltime 1", "says snooper 0"), boardAwards(snap, "u-bob").map { it.says })
        assertEquals(listOf("says snooper 0"), boardAwards(snap, "u-bob", but = "alltime").map { it.says })
        assertEquals(emptyList<PersonAward>(), boardAwards(snap, ""))
    }

    @Test
    fun theClapperboardIsOnlyForWhoeverShowsIt() {
        val snap = VnSnapshot(people = mapOf("u-bob" to VnPersonFacts(awards = listOf(award("alltime", 1), award("clipper"))), "u-dave" to VnPersonFacts(awards = listOf(award("alltime", 2)))))
        assertEquals(listOf(R.drawable.vn_clip_best), clapperOf(snap, "u-bob").map { it.art })
        assertEquals(emptyList<PersonAward>(), clapperOf(snap, "u-dave"))
        assertEquals(emptyList<PersonAward>(), clapperOf(snap, ""))
        assertEquals(emptyList<PersonAward>(), clapperOf(null, "u-bob"))
    }

    @Test
    fun aCardNamesItsStreamersBiggestFanOnlyWhereSomebodyIsCounted() {
        val boards = VnBoards(fansOn = true, fans = listOf(VnFan("u-dave", "Dave", "u-bob", "Bob", 41)))
        val card = VnStream(handle = "h", userId = "u-dave")
        assertEquals(FanOf("u-bob", "Bob", 41), fanOnCard(boards, card))
        assertNull("on Twitch nobody here is counted", fanOnCard(boards, card.copy(source = "twitch")))
        assertNull("nor on a 24/7 channel", fanOnCard(boards, card.copy(alwaysOn = true)))
        assertNull("a stream that is nobody's", fanOnCard(boards, card.copy(userId = "")))
        assertNull("biggest fans switched off", fanOnCard(boards.copy(fansOn = false), card))
        assertNull(fanOnCard(null, card))
        assertNull(fanOnCard(boards, card.copy(userId = "u-erin")))
    }

    @Test
    fun aNameInThePanelIsColouredOnlyByItsOwner() {
        val look = PersonLook(name = Color.Red, nameOnDark = Color.Yellow, nameOnLight = Color.Blue)
        assertEquals(Color.Yellow, chosenNameIn(look, colorful = true, surface = Color.Black))
        assertEquals(Color.Blue, chosenNameIn(look, colorful = true, surface = Color.White))
        assertNull("the reader has colorful names off", chosenNameIn(look, colorful = false, surface = Color.Black))
        assertNull("nothing chosen: no colour handed out", chosenNameIn(PersonLook(background = Color.Red), colorful = true, surface = Color.Black))
        assertNull(chosenNameIn(null, colorful = true, surface = Color.Black))
    }

    private fun source(path: String): String = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty/$path") }.first { it.isFile }.readText()

    /** [source] from [from] to the next function at the top of the file. */
    private fun body(source: String, from: String): String {
        val at = source.indexOf(from)
        assertTrue("$from is there", at >= 0)
        return source.substring(at, source.indexOf("\n}\n", at))
    }

    @Test
    fun everyPlaceThatNamesSomebodyDrawsThem() {
        // Both of the places a name heads a profile: somebody's sheet and one's own page.
        val profile = source("ui/profile/Profile.kt")
        assertTrue(body(profile, "fun ProfileSheet(").contains("AwardBadges(facts.awards, 20.sp"))
        assertTrue(body(profile, "fun YouScreen(").contains("AwardBadges(ceo.villa.matty.plugins.personOf(u.id).awards, 20.sp"))
        // A channel's members, and the people to add to it.
        assertTrue(body(source("ui/home/ChannelPeopleScreens.kt"), "private fun PersonRow(").contains("AwardBadges(ceo.villa.matty.plugins.personOf(u.id).awards, 15.sp"))
        // The cards: the server's own list for each, which a stream nobody is linked to has too.
        val live = source("plugins/villanet/VillaNetLiveUi.kt")
        listOf("private fun StreamHero(", "private fun StreamRow(", "private fun ChannelTile(", "private fun NowPlaying(").forEach {
            assertTrue(it, body(live, it).contains("StreamName(s, cardAwards(s)"))
        }
        assertTrue("the biggest fan is on a card with room for them", body(live, "private fun StreamHero(").contains("BiggestFanLine(plugin, s)"))
        // The clip viewer's line, and the name in it whose clapperboard it is.
        assertTrue(body(source("plugins/villanet/VillaNetClipsUi.kt"), "internal fun ClipViewer(").contains("ClippedBy(plugin, cl)"))
        assertTrue(body(source("plugins/villanet/PanelNames.kt"), "internal fun ClippedBy(").contains("clapperOf(snap, clip.clipper.userId)"))
    }

    @Test
    fun aNewAchievementIsSaidOverTheAppOnlyInStepWithTheServer() {
        val overlay = source("plugins/villanet/VillaNetPlugin.kt").let { it.substring(it.indexOf("override fun Overlay("), it.indexOf("override fun closeOverlays(")) }
        val block = overlay.substring(overlay.indexOf("if (theirs == null) VillaNetColors {"))
        assertTrue(block.substring(0, block.indexOf("}")).contains("NewAchievementNote(this, host)"))
        // Its few seconds are counted while Matty is in front, and it is told of once.
        val note = body(source("plugins/villanet/AwardsUi.kt"), "internal fun NewAchievementNote(")
        assertTrue(note.contains("lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {"))
        assertTrue(note.contains("delay(ACHIEVEMENT_NOTE_MS)"))
        assertTrue(note.contains("plugin.awards.told(step)"))
    }
}
