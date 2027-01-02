package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.AWARDS_AUTOMATIC
import ceo.villa.matty.plugins.villanet.AWARDS_SHOWN_MOST
import ceo.villa.matty.plugins.villanet.AwardNotes
import ceo.villa.matty.plugins.villanet.NewStep
import ceo.villa.matty.plugins.villanet.VnAchievementKind
import ceo.villa.matty.plugins.villanet.VnAchievementsMine
import ceo.villa.matty.plugins.villanet.VnAwardHeld
import ceo.villa.matty.plugins.villanet.VnAwardsMine
import ceo.villa.matty.plugins.villanet.VnAwardsShown
import ceo.villa.matty.plugins.villanet.VnFan
import ceo.villa.matty.plugins.villanet.VnProgress
import ceo.villa.matty.plugins.villanet.VnStepHeld
import ceo.villa.matty.plugins.villanet.awardNameOf
import ceo.villa.matty.plugins.villanet.awardsShownBody
import ceo.villa.matty.plugins.villanet.familyCounts
import ceo.villa.matty.plugins.villanet.familyHead
import ceo.villa.matty.plugins.villanet.mayChoose
import ceo.villa.matty.plugins.villanet.moved
import ceo.villa.matty.plugins.villanet.newAwards
import ceo.villa.matty.plugins.villanet.progressRows
import ceo.villa.matty.plugins.villanet.quickest
import ceo.villa.matty.plugins.villanet.shownAwards
import ceo.villa.matty.plugins.villanet.stepName
import ceo.villa.matty.plugins.villanet.stepShort
import ceo.villa.matty.plugins.villanet.stepsToSay
import ceo.villa.matty.plugins.villanet.toggled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The reader's own awards: what the server says they hold, what a choice of theirs will look
 * like, the words of the achievements, and which new step there is to tell them of. The rules
 * are the web panel's (its awardLogic.ts), so the two never disagree.
 */
class AwardRulesTest {
    private val hours = VnAchievementKind("streamed", "Streamed", "hours", listOf(10, 50, 100), listOf("Streamed 10 hours", "Streamed 50 hours", "Streamed 100 hours"))
    private val podium = VnAchievementKind("podium", "Podium", "months", listOf(1, 3), listOf("On the podium 1 month", "On the podium 3 months"))
    private val thumbs = VnAchievementKind("thumbs", "Thumbs up", "thumbs", listOf(10, 50), listOf("10 thumbs up", "50 thumbs up"))
    private val radio = VnAchievementKind("ch-1a2b", "Lo-fi radio", "hours", listOf(10), listOf("Lo-fi radio: 10 hours"))
    private val phone = VnAchievementKind("android", "Matty for Android", "app", listOf(1), listOf("Official Matty for Android"))
    private val computer = VnAchievementKind("plasma", "Matty Plasma", "app", listOf(1), listOf("Official Matty Plasma"))

    private val times = VnAchievementKind("freetimes", "Free times", "once", listOf(1), listOf("Added free times"))

    private val accounts = listOf("steam" to "Steam", "twitch" to "Twitch", "hytale" to "Hytale").map { (id, name) -> VnAchievementKind(id, name, "account", listOf(1), listOf("Connected $name")) }

    private fun held(vararg ids: String) = ids.map { VnAwardHeld(id = it, kind = it.substringBefore(':'), label = it) }

    @Test
    fun theReadersAwardsAreReadAsTheServerSendsThem() {
        val mine = MattermostJson.decodeFromString(
            VnAwardsMine.serializer(),
            """{"show":["month","ach:streamed"],"readable":true,"held":[
                {"id":"month","kind":"month","rank":2,"label":"2nd for airtime this month","short":"This month, 2nd"},
                {"id":"past","kind":"past","rank":1,"label":"Monthly champion, 3 months","short":"Monthly champion","wins":3,"months":["2026-06"]},
                {"id":"fan:u-dave","kind":"fan","label":"Biggest fan of Dave, 41 hours","short":"Biggest fan of Dave","streamer":"Dave","hours":41},
                {"id":"ach:streamed","kind":"ach","family":"streamed","tier":3,"label":"Streamed 100 hours","short":"Streamed 100 hours"}]}""",
        )
        assertEquals(listOf("month", "ach:streamed"), mine.show)
        assertTrue(mine.readable)
        assertEquals(listOf("month", "past", "fan:u-dave", "ach:streamed"), mine.held.map { it.id })
        assertEquals("streamed" to 3, mine.held.last().beside.let { it.family to it.tier })
        // Automatic is null, which is not the same as showing nothing.
        val automatic = MattermostJson.decodeFromString(VnAwardsMine.serializer(), """{"show":null,"readable":false,"held":[]}""")
        assertNull(automatic.show)
        assertFalse(automatic.readable)
        assertEquals(emptyList<String>(), MattermostJson.decodeFromString(VnAwardsMine.serializer(), """{"show":[],"readable":true,"held":[]}""").show)
        // What was stored, as the answer to a choice.
        assertNull(MattermostJson.decodeFromString(VnAwardsShown.serializer(), """{"ok":true,"show":null}""").show)
        assertEquals(listOf("month"), MattermostJson.decodeFromString(VnAwardsShown.serializer(), """{"ok":true,"show":["month"]}""").show)
        val along = MattermostJson.decodeFromString(VnAchievementsMine.serializer(), """{"progress":[{"id":"streamed","value":62,"next":100},{"id":"podium","value":12,"next":0}]}""")
        assertEquals(listOf(VnProgress("streamed", 62, 100), VnProgress("podium", 12, 0)), along.progress)
    }

    @Test
    fun aChoiceIsSentWithNothingBesideIt() {
        // The server refuses a body with a field it doesn't know, and tells null from nothing.
        assertEquals("""{"show":["past","month"]}""", awardsShownBody(listOf("past", "month")).toString())
        assertEquals("""{"show":[]}""", awardsShownBody(emptyList()).toString())
        assertEquals("""{"show":null}""", awardsShownBody(null).toString())
    }

    @Test
    fun whatAChoiceShowsIsTheServersRule() {
        val all = held("clipper", "month", "past", "alltime", "fan:u-dave")
        // Automatic: the four, whichever are held, in its own order, and nothing new by itself.
        assertEquals(listOf("alltime", "month", "clipper"), shownAwards(all, null).map { it.id })
        assertEquals(4, AWARDS_AUTOMATIC.size)
        // A choice: in the order chosen, without what isn't held now, never the same twice, never more than four.
        assertEquals(listOf("fan:u-dave", "month"), shownAwards(all, listOf("fan:u-dave", "snooper", "month", "month")).map { it.id })
        assertEquals(listOf("past", "month", "alltime", "clipper"), shownAwards(all, listOf("past", "month", "alltime", "clipper", "fan:u-dave")).map { it.id })
        assertEquals(emptyList<VnAwardHeld>(), shownAwards(all, emptyList()))
    }

    @Test
    fun aChoiceIsMadeOneAwardAtATimeAndPutInOrder() {
        assertEquals(listOf("month", "past"), toggled(listOf("month"), "past"))
        assertEquals(listOf("past"), toggled(listOf("month", "past"), "month"))
        val full = listOf("a", "b", "c", "d")
        assertEquals("no room for a fifth", full, toggled(full, "e"))
        assertEquals(AWARDS_SHOWN_MOST, full.size)
        assertEquals(listOf("a", "c", "d"), toggled(full, "b"))
        assertEquals(listOf("b", "a", "c", "d"), moved(full, "b", -1))
        assertEquals(listOf("a", "c", "b", "d"), moved(full, "b", 1))
        assertEquals("already first", full, moved(full, "a", -1))
        assertEquals("already last", full, moved(full, "d", 1))
        assertEquals(full, moved(full, "z", 1))
    }

    @Test
    fun anAwardIsNewOnlyOnceThePickerHasBeenSeen() {
        val now = held("alltime", "past", "ach:streamed")
        assertEquals("the first time nothing is new", emptySet<String>(), newAwards(now, null, null))
        assertEquals(setOf("past", "ach:streamed"), newAwards(now, setOf("alltime"), null))
        assertEquals("one already chosen is not pointed out", setOf("past"), newAwards(now, setOf("alltime"), listOf("ach:streamed")))
        assertEquals(emptySet<String>(), newAwards(now, setOf("alltime", "past", "ach:streamed", "month"), null))
    }

    @Test
    fun anAwardNoLongerHeldKeepsItsName() {
        val kinds = listOf(hours, radio)
        val fans = listOf(VnFan(streamerId = "u-dave", streamer = "Dave"))
        assertEquals("All-time place", awardNameOf("alltime", kinds, fans))
        assertEquals("This month's place", awardNameOf("month", kinds, fans))
        assertEquals("Top Snooper", awardNameOf("snooper", kinds, fans))
        assertEquals("Best Clipper", awardNameOf("clipper", kinds, fans))
        assertEquals("Monthly champion", awardNameOf("past", kinds, fans))
        assertEquals("Biggest fan of Dave", awardNameOf("fan:u-dave", kinds, fans))
        assertEquals("Biggest fan", awardNameOf("fan:u-gone", kinds, fans))
        assertEquals("On air", awardNameOf("ach:streamed", kinds, fans))
        assertEquals("Lo-fi radio", awardNameOf("ach:ch-1a2b", kinds, fans))
        assertEquals("never an id for a name", "An award", awardNameOf("ach:ch-gone", kinds, fans))
    }

    @Test
    fun theLaddersWordsAreThePanels() {
        assertEquals("Streamed 50 hours", stepName(hours, 2))
        assertEquals("past the last step, the last", "Streamed 100 hours", stepName(hours, 9))
        assertEquals("Streamed 10 hours", stepName(hours, 0))
        assertEquals("Streamed", stepName(hours.copy(names = emptyList()), 2))
        assertEquals(listOf("250 h", "1 month", "6 months", "50"), listOf(stepShort(hours, 250), stepShort(podium, 1), stepShort(podium, 6), stepShort(thumbs, 50)))
        assertEquals(listOf("On air", "Podium", "Clipper", "Lo-fi radio"), listOf(hours, podium, thumbs, radio).map(::familyHead))
        assertEquals(listOf("Hours streamed", "Months ended on a podium", "Thumbs up on their clips", "Hours watching"), listOf(hours, podium, thumbs, radio).map(::familyCounts))
    }

    @Test
    fun progressIsSaidOnlyOnceItIsKnown() {
        val kinds = listOf(hours, podium, thumbs, radio)
        val have = listOf(VnStepHeld("streamed", 3), VnStepHeld("podium", 1))
        // Not answered yet: the step the boards say they hold, and no figure, rather than "0 of 10 hours".
        val waiting = progressRows(kinds, have, null)
        assertEquals(listOf(3, 1, 0, 0), waiting.map { it.tier })
        assertTrue(waiting.all { it.share == null && it.words == null })
        assertEquals("Next: 10 thumbs up", waiting[2].title)
        // Answered: by its figures alone.
        val rows = progressRows(kinds, have, listOf(VnProgress("streamed", 62, 100), VnProgress("podium", 5, 0), VnProgress("thumbs", 4, 10)))
        assertEquals(listOf(2, 2, 0, 0), rows.map { it.tier })
        assertEquals(listOf("62 of 100 hours", "All done", "4 of 10 thumbs up", "0 of 10 hours"), rows.map { it.words })
        assertEquals(listOf(0.62f, 1f, 0.4f, 0f), rows.map { it.share })
        assertEquals("Streamed 50 hours", rows[0].title)
        assertEquals("0 of 1 month", progressRows(listOf(podium), emptyList(), listOf(VnProgress("podium", 0, 1))).single().words)
    }

    @Test
    fun anOfficialAppIsOpenedOrItIsNot() {
        assertEquals(listOf("Official", "Official"), listOf(stepShort(phone, 1), stepShort(computer, 1)))
        assertEquals(listOf("Matty for Android", "Matty Plasma"), listOf(phone, computer).map(::familyHead))
        assertEquals(listOf("Opened the official app", "Opened the official app"), listOf(phone, computer).map(::familyCounts))
        assertEquals("Matty Plasma", awardNameOf("ach:plasma", listOf(phone, computer), emptyList()))
        // No hours and no "0 of 1": what there is to do, until it is done.
        val rows = progressRows(listOf(phone, computer), listOf(VnStepHeld("android", 1)), listOf(VnProgress("android", 1, 0), VnProgress("plasma", 0, 1)))
        assertEquals(listOf("Official Matty for Android", "Next: Official Matty Plasma"), rows.map { it.title })
        assertEquals(listOf("All done", "Open the official app on your computer to get it"), rows.map { it.words })
        assertEquals("Yours once this phone's Matty passes the app check in Settings > Verification", progressRows(listOf(phone), emptyList(), listOf(VnProgress("android", 0, 1))).single().words)
        // The quickest there is, for a board nobody is on yet; a server that checks no app has none to open.
        assertEquals("The quickest is opening the official Matty app.", quickest(listOf(hours, phone)))
        assertEquals("The first comes at 10 hours streamed or watched.", quickest(listOf(hours, radio)))
    }

    @Test
    fun anAccountIsConnectedOrItIsNotAndEachServiceHasItsOwn() {
        accounts.forEach { kind ->
            assertEquals("Connected", stepShort(kind, 1))
            assertEquals(kind.name to "Connected their ${kind.name} account", familyHead(kind) to familyCounts(kind))
            assertEquals(kind.name, awardNameOf("ach:${kind.id}", accounts, emptyList()))
            val without = progressRows(listOf(kind), emptyList(), listOf(VnProgress(kind.id, 0, 1))).single()
            assertEquals("Next: Connected ${kind.name}" to "Connect your ${kind.name} account to get it", without.title to without.words)
            val member = progressRows(listOf(kind), emptyList(), listOf(VnProgress(kind.id, 0, 1)), linked = false).single()
            assertEquals("only linked people can", "Link your stream, then connect your ${kind.name} account to get it", member.words)
            val with = progressRows(listOf(kind), listOf(VnStepHeld(kind.id, 1)), listOf(VnProgress(kind.id, 1, 0))).single()
            assertEquals("Connected ${kind.name}" to "All done", with.title to with.words)
        }
    }

    @Test
    fun freeTimesAreAddedOrTheyAreNot() {
        assertEquals("Added", stepShort(times, 1))
        assertEquals("Free times" to "Added their free times", familyHead(times) to familyCounts(times))
        assertEquals("Free times", awardNameOf("ach:freetimes", listOf(times), emptyList()))
        // No "0 of 1": what there is to do, until it is done.
        val without = progressRows(listOf(times), emptyList(), listOf(VnProgress("freetimes", 0, 1))).single()
        assertEquals("Next: Added free times" to "Add your free times to get it", without.title to without.words)
        val with = progressRows(listOf(times), listOf(VnStepHeld("freetimes", 1)), listOf(VnProgress("freetimes", 1, 0))).single()
        assertEquals("Added free times" to "All done", with.title to with.words)
        assertNull("until the server has answered", progressRows(listOf(times), emptyList(), null).single().words)
        // They take a minute, so they come before an app to install; a server without them has none to add.
        assertEquals("The quickest is adding your free times.", quickest(listOf(hours, times, phone)))
        assertEquals("The quickest is opening the official Matty app.", quickest(listOf(hours, phone)))
    }

    @Test
    fun aNewStepIsSaidOnceAndAnOldOneNever() {
        val kinds = listOf(hours, podium, thumbs)
        // The first sight of somebody says nothing, however much they hold; every family is noted, held or not.
        val (first, quiet) = stepsToSay(null, kinds, listOf(VnStepHeld("streamed", 2)))
        assertEquals(emptyList<NewStep>(), quiet)
        assertEquals(mapOf("streamed" to 2, "podium" to 0, "thumbs" to 0), first)
        // The same again: nothing.
        assertEquals(first to emptyList<NewStep>(), stepsToSay(first, kinds, listOf(VnStepHeld("streamed", 2))))
        // Two families at once are two, in the catalogue's order, each at its highest step.
        val (second, says) = stepsToSay(first, kinds, listOf(VnStepHeld("podium", 2), VnStepHeld("streamed", 3)))
        assertEquals(listOf(NewStep("streamed", 3), NewStep("podium", 2)), says)
        // A figure that dips (a Twitch disconnect takes hours away) and comes back is no news.
        val (dipped, none) = stepsToSay(second, kinds, listOf(VnStepHeld("streamed", 1)))
        assertEquals(second, dipped)
        assertEquals(emptyList<NewStep>(), none)
        assertEquals(emptyList<NewStep>(), stepsToSay(dipped, kinds, listOf(VnStepHeld("streamed", 3), VnStepHeld("podium", 2))).second)
        // A family there was none of before is a first sight of its own; one switched off meanwhile keeps what was noted.
        val (third, still) = stepsToSay(second, listOf(hours, radio), listOf(VnStepHeld("streamed", 3), VnStepHeld("ch-1a2b", 1)))
        assertEquals(emptyList<NewStep>(), still)
        assertEquals(mapOf("streamed" to 3, "podium" to 2, "thumbs" to 0, "ch-1a2b" to 1), third)
    }

    @Test
    fun whatIsNotedIsEachPersonsOnEachServerAndGoesWithTheServer() {
        val prefs = MemoryPrefs()
        val notes = AwardNotes { prefs }
        val alice = AwardNotes.who("s1", "alice")
        assertNull(notes.steps(alice))
        notes.keepSteps(alice, emptyMap())
        assertEquals("noted, and nothing held: not a first sight any more", emptyMap<String, Int>(), notes.steps(alice))
        notes.keepSteps(alice, mapOf("streamed" to 2))
        notes.keepHeld(alice, setOf("month"))
        notes.keepSteps(AwardNotes.who("s2", "alice"), mapOf("streamed" to 1))
        notes.board = "Chat"
        // Read by another start of the app.
        val again = AwardNotes { prefs }
        assertEquals(mapOf("streamed" to 2), again.steps(alice))
        assertEquals(setOf("month"), again.held(alice))
        assertNull("another person on the same server", again.steps(AwardNotes.who("s1", "bob")))
        assertEquals("Chat", again.board)
        // Signed out of the first server.
        again.keepOnly(setOf("s2"))
        assertNull(again.steps(alice))
        assertEquals(mapOf("streamed" to 1), again.steps(AwardNotes.who("s2", "alice")))
        assertEquals("the board last looked at is the device's", "Chat", again.board)
        // At the sign-out itself, not only when a server is next opened: there may be none.
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        val gone = app.substring(app.indexOf("private fun wipeServersGone()"), app.indexOf("fun wipeOwed()"))
        assertTrue(gone.contains("awardNotes.keepOnly(sessionStore.servers.value.mapTo(HashSet()) { it.id })"))
    }

    @Test
    fun aChoiceIsOfferedOnlyWhenThereIsSomethingToChoose() {
        // The server keeps no choice for somebody who holds nothing: the switch would say "Saved" and go back by itself.
        assertFalse(mayChoose(VnAwardsMine(), null))
        assertTrue(mayChoose(VnAwardsMine(held = listOf(VnAwardHeld(id = "month", kind = "month"))), null))
        // A choice made while something was held can still be undone.
        assertTrue(mayChoose(VnAwardsMine(), listOf("month")))
        assertTrue("nothing beside the name is a choice too", mayChoose(VnAwardsMine(), emptyList()))
    }
}
