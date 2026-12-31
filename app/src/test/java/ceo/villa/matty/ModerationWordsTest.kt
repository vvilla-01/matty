package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

/** What the pages about people say, and what they pick out of the server's lists about one person. */
class ModerationWordsTest {
    private val utc = ZoneOffset.UTC
    private val uk = Locale.UK
    /** 5 October 2026, 09:00 UTC. */
    private val then = 1_791_190_800_000

    @Test
    fun aPersonIsNeverAHoleInASentence() {
        assertEquals("Ann", personCalled("Ann", "ann", "u1"))
        assertEquals("@ann", personCalled(" ", "ann", "u1"))
        assertEquals("u1", personCalled("", "", "u1"))
    }

    @Test
    fun momentsAreReadInBothWritings() {
        assertEquals("5 Oct 2026", dayWords(then, utc, uk))
        assertNull(dayWords(0, utc, uk))
        assertEquals(then, momentOf("2026-10-05T09:00:00Z"))
        assertEquals(then, momentOf("2026-10-05T11:00:00.000+02:00"))
        assertEquals(0L, momentOf("yesterday"))
    }

    @Test
    fun aSearchLooksAtEveryNameOfAPerson() {
        val people = listOf(VnLetInPerson("1", "ann", "Ann Lee"), VnLetInPerson("2", "bob"))
        fun found(q: String) = matching(people, q) { listOf(it.name, it.username) }.map { it.userId }
        assertEquals(listOf("1", "2"), found("  "))
        assertEquals(listOf("1"), found("LEE"))
        assertEquals(listOf("2"), found("@bob"))
        assertEquals(emptyList<String>(), found("carl"))
    }

    @Test
    fun aSearchThatStillHidesRowsKeepsItsBox() {
        assertFalse(searchShown(SEARCH_FROM - 1, ""))
        assertTrue(searchShown(SEARCH_FROM, ""))
        assertTrue("the ninth was taken away while the list was searched", searchShown(SEARCH_FROM - 1, "ann"))
    }

    @Test
    fun theLetInListSaysHowFullItIsOnlyNearTheEnd() {
        val one = VnLetInPerson("1")
        assertEquals("Nobody is let in", letInHead(VnLetInList(max = 500)))
        assertEquals("1 person let in", letInHead(VnLetInList(listOf(one), max = 500)))
        assertEquals("9 people let in, of 10 at most", letInHead(VnLetInList(List(9) { one }, max = 10)))
    }

    @Test
    fun aLetInRowSaysSinceWhenByWhomAndWhatBecameOfTheAccount() {
        assertEquals("@ann · let in since 5 Oct 2026 by @root", letInLine(VnLetInPerson("1", "ann", "Ann Lee", then, "root", LET_IN_ACTIVE), utc, uk))
        assertEquals("Account deactivated · let in since 5 Oct 2026", letInLine(VnLetInPerson("1", "ann", "", then, "", LET_IN_DEACTIVATED), utc, uk))
        assertEquals("Account deleted · let in", letInLine(VnLetInPerson("1", state = LET_IN_GONE), utc, uk))
        assertEquals("Let in since 5 Oct 2026 by @root", letInSince(VnLetInPerson("1", "ann", "Ann Lee", then, "root"), utc, uk))
    }

    @Test
    fun lettingInSaysWhetherItChangedAnything() {
        assertEquals("@ann can now watch.", letInDone("ann", VnLetInAdded(added = true)))
        assertEquals("@ann is already let in.", letInDone("ann", VnLetInAdded()))
        assertTrue(letInDone("ann", VnLetInAdded(added = true, linked = true)).endsWith("They have linked a stream, so this only matters if they unlink."))
    }

    @Test
    fun takingOffSaysWhoStillWatches() {
        assertTrue(takeOffWords("Ann", everybody = true).body.contains("a member can still watch"))
        assertEquals("They can no longer watch without a bearer token of their own.", takeOffWords("Ann", everybody = false).body)
        assertTrue("not known is said as it is", takeOffWords("Ann", everybody = null).body.contains("unless this server lets every member in"))
    }

    @Test
    fun unlinkingSaysWhatIsLeftToThem() {
        assertEquals("Ann had no linked stream.", unlinkedWords("Ann", VnUnlinkedPerson(), "Matty"))
        assertEquals("Unlinked. Ann can still watch, as every member can.", unlinkedWords("Ann", VnUnlinkedPerson(wasLinked = true, letIn = true, member = true), "Matty"))
        assertEquals("Unlinked. Ann is still let in to watch.", unlinkedWords("Ann", VnUnlinkedPerson(wasLinked = true, letIn = true), "Matty"))
        assertEquals("Unlinked. Matty is locked for Ann.", unlinkedWords("Ann", VnUnlinkedPerson(wasLinked = true), "Matty"))
    }

    @Test
    fun unlinkingOnAServerThatMakesTokensSaysWhatBecameOfTheirs() {
        val gone = VnUnlinkedPerson(wasLinked = true, blocked = true, made = true, replaced = true)
        assertEquals(
            "Unlinked. Matty is locked for Ann. Their bearer token no longer works, and they can't set up streaming again until you allow it.",
            unlinkedWords("Ann", gone, "Matty"),
        )
        assertEquals(
            "Unlinked. Ann is still let in to watch. Their bearer token stops working once Broadcast Box answers, and they can't set up streaming again until you allow it.",
            unlinkedWords("Ann", gone.copy(letIn = true, replaced = false), "Matty"),
        )
        assertEquals(
            "Unlinked. Ann can still watch, as every member can. They can't set up streaming until you allow it. Their own bearer token still works on Broadcast Box, so remove it there.",
            unlinkedWords("Ann", gone.copy(letIn = true, member = true, made = false, replaced = false), "Matty"),
        )
        assertEquals("Ann had no linked stream. They can't set up streaming until you allow it.", unlinkedWords("Ann", VnUnlinkedPerson(blocked = true), "Matty"))
        // Kept from nothing (a server that makes none): as it always was.
        assertEquals("Unlinked. Matty is locked for Ann.", unlinkedWords("Ann", gone.copy(blocked = false), "Matty"))
        // And the question before it says so only there.
        assertTrue(unlinkWords("Ann", makes = true).body.contains("a bearer token that this server looks after stops working. They can't set up streaming again until you allow it."))
        assertFalse(unlinkWords("Ann").body.contains("set up streaming"))
    }

    @Test
    fun whoCantSetUpStreamingSaysWhoUnlinkedThemAndWhen() {
        assertEquals("Can't set up streaming", NO_SET_UP)
        assertEquals("Allow again", ALLOW_AGAIN)
        assertEquals("Allow @ann to set up streaming again", allowAgainWords("@ann"))
        val ann = VnLetInPerson("1", "ann", "Ann Lee", then, "root", LET_IN_ACTIVE)
        assertEquals("@ann · unlinked by @root, 5 Oct 2026", keptFromSetUpLine(ann, utc, uk))
        assertEquals("Account deactivated · unlinked by @root", keptFromSetUpLine(ann.copy(name = "", at = 0, state = LET_IN_DEACTIVATED), utc, uk))
        assertEquals("@ann · unlinked 5 Oct 2026", keptFromSetUpLine(ann.copy(byUsername = ""), utc, uk))
        assertEquals("Unlinked", keptFromSetUpLine(VnLetInPerson("1"), utc, uk))
        assertEquals("Ann can set up streaming again.", allowedSetUpWords("Ann"))
        // About one person, on their own page.
        assertEquals(PersonSetUp(makes = true, kept = ann), personSetUp(VnPublishKeys(on = true, blocked = listOf(ann)), "1"))
        assertEquals(PersonSetUp(makes = false, kept = null), personSetUp(VnPublishKeys(), "1"))
    }

    @Test
    fun aStreamSaysWhoLooksAfterItsTokenAndWhyItCantBeTakenOver() {
        val dan = VnStreamPerson("1", "dan", "Dan Lee", LET_IN_ACTIVE, "tv-dan", canTake = true)
        assertEquals("@dan · tv-dan · Token set up by hand", streamLine(dan, "Matty"))
        assertEquals("@dan · tv-dan · Token looked after by Movie Night Club", streamLine(dan.copy(made = true), "Movie Night Club"))
        assertEquals("tv-dan · Token set up by hand. It is one of the 24/7 stream keys.", streamLine(dan.copy(name = "", why = "It is one of the 24/7 stream keys."), "Matty"))
        assertEquals("@dan · account deactivated · tv-dan · Token set up by hand", streamLine(dan.copy(state = LET_IN_DEACTIVATED), "Matty"))
        assertEquals("@dan · tv-dan · Token set up by hand. Taking it over ends their other stream, dan-x7k2m.", streamLine(dan.copy(ends = "dan-x7k2m"), "Matty"))
        assertEquals("all of them, but for whoever loses another stream by it", listOf(true, false, false), listOf(dan, dan.copy(ends = "dan-x7k2m"), dan.copy(canTake = false)).map { it.takenWithAll })
        // About one person, on their own page. An older plugin says nothing of anybody's stream.
        assertEquals(PersonSetUp(makes = true, kept = null, stream = dan), personSetUp(VnPublishKeys(on = true, people = listOf(dan)), "1"))
        assertNull(personSetUp(VnPublishKeys(on = true, people = listOf(dan)), "2").stream)
    }

    @Test
    fun takingOverSaysThatNothingChangesAndWhoWasLeft() {
        for (words in listOf(takeOverWords("Dan", "Matty"), takeAllWords(7, "Matty"))) {
            assertFalse("it takes nothing away", words.destructive)
            assertTrue(words.body, words.body.contains("nothing changes in"))
            assertTrue("there is no undoing it", words.body.contains("for good"))
        }
        val ending = takeOverWords("Dan", "Matty", "dan-x7k2m")
        assertTrue("that one ends", ending.destructive)
        assertTrue(ending.body, ending.body.endsWith("the token it has. Their other stream, dan-x7k2m, ends: its token stops working."))
        assertEquals("Matty looks after the stream of Dan now. Their other one, dan-x7k2m, no longer works.", tookOverWords(VnTakenStreams(1), "Dan", "Matty", "dan-x7k2m"))
        assertEquals("Take over 7 streams?", takeAllWords(7, "Matty").title)
        assertEquals("Take over all 7", takeAllLabel(7))
        val left = VnNotTaken("2", "bob", "Broadcast Box has no reserved stream with this name.")
        assertEquals("Matty looks after the stream of Dan now. Nothing changes in their OBS.", tookOverWords(VnTakenStreams(1), "Dan", "Matty"))
        assertEquals("Broadcast Box has no reserved stream with this name.", tookOverWords(VnTakenStreams(0, listOf(left)), "Bob", "Matty"))
        assertEquals(
            "Matty took over 6 streams. Nothing changes in anybody's OBS. @bob: Broadcast Box has no reserved stream with this name.",
            tookOverWords(VnTakenStreams(6, listOf(left)), null, "Matty"),
        )
        assertEquals("There was no stream to take over.", tookOverWords(VnTakenStreams(), null, "Matty"))
        assertTrue("the old one stops working", resetTokenWords("Dan").destructive)
        assertEquals("Dan has a new bearer token. Matty tells them to put it into OBS.", tokenResetWords(VnTokenReset(), "Dan", "Matty"))
        assertEquals("Dan has a new bearer token. They have unlinked their stream, so Matty can't tell them until they set up streaming again.", tokenResetWords(VnTokenReset(told = false), "Dan", "Matty"))
    }

    @Test
    fun xpIsAWholeNumberTheServerTakes() {
        assertEquals(0L, xpTyped("0"))
        assertEquals(14_200L, xpTyped(" 14,200 "))
        assertEquals(14_200L, xpTyped("14 200"))
        assertEquals(XP_MOST, xpTyped("1000000000"))
        listOf("", "-1", "1e3", "1000000001", "99999999999999999999", "ten", "٣").forEach { assertNull(it, xpTyped(it)) }
        assertNull(xpProblem("12"))
        assertTrue(xpProblem("x")!!.startsWith("XP is a whole number from 0 to 1"))
    }

    @Test
    fun pointsAreSaidWithTheirLevelAndPlace() {
        assertEquals("No XP", pointsLine(VnLevelPerson()))
        assertEquals("Level 12 · ${thousands(14_200)} XP · number 3 of everybody", pointsLine(VnLevelPerson(level = 12, xp = 14_200, rank = 3)))
        assertTrue(resetXpWords("Ann", 14_200).body.startsWith("Their ${thousands(14_200)} XP and their level go."))
        assertTrue(resetXpWords("Ann", null).body.startsWith("Their XP and their level go."))
        assertTrue("there is no undo", resetXpWords("Ann", null).body.endsWith("This can't be undone."))
    }

    @Test
    fun onlyReportedClipsAreReported() {
        val clips = listOf(VnClip(id = "a", reports = 2), VnClip(id = "b", reports = 0), VnClip(id = "c"))
        assertEquals(listOf("a"), reportedClips(clips).map { it.id })
        assertEquals("Reported by 1 person", reportWords(1))
        assertEquals("Reported by 2 people", reportWords(2))
    }

    @Test
    fun stoppingSomebodySaysWhatIsGone() {
        assertTrue(blockClippingWords("Ann").body.contains("Their clips stay."))
        assertEquals("Ann can't make clips now.", blockedClippingWords("Ann", 0))
        assertEquals("Ann can't make clips now. 1 draft of theirs is gone.", blockedClippingWords("Ann", 1))
        assertEquals("Ann can't make clips now. 2 drafts of theirs are gone.", blockedClippingWords("Ann", 2))
        assertEquals("Wiped what was kept of Den. 2 drafts made from it are gone.", wipedWords("Den", 2))
        assertTrue(resetScoreWords("Ann", 3).body.startsWith("Their 3 upvotes so far stop counting"))
    }

    @Test
    fun aRecordingSaysHowItIsDoing() {
        assertEquals("The last ${clipTime(90_000)} is kept", recorderWords(VnClipRecorder(state = "ready", heldSeconds = 90.0)))
        assertEquals("Not working: no video", recorderWords(VnClipRecorder(state = "failed", reason = "no video")))
        assertEquals("a state this app doesn't know is said as it came", "Resting", recorderWords(VnClipRecorder(state = "resting")))
    }

    @Test
    fun aConnectionSaysWhoseItIsAndNothingOfWhatTheyDo() {
        val steam = VnConnectedPerson("1", "Ann Lee", steamName = "annie", url = "https://steamcommunity.com/profiles/76561197960287930", since = then)
        assertEquals("annie · since 5 Oct 2026", connectedLine(SignInService.Steam, steam, utc, uk))
        val twitch = VnConnectedPerson("1", "", login = "annie", live = true, allDay = true, active = false)
        assertEquals("annie · live now · always on · account deactivated or deleted", connectedLine(SignInService.Twitch, twitch, utc, uk))
        assertEquals("only Twitch has a channel to be live on", "account deactivated or deleted", connectedLine(SignInService.Hytale, twitch, utc, uk))
        assertEquals("Not connected", personAccountLine(SignInService.Steam, PersonAccount(null, false)))
        assertEquals("Can't connect", personAccountLine(SignInService.Steam, PersonAccount(null, true)))
    }

    @Test
    fun onlyTheServicesOwnPagesOpen() {
        assertEquals("https://steamcommunity.com/profiles/76561197960287930", steamPageOf(VnConnectedPerson(url = "https://steamcommunity.com/profiles/76561197960287930")))
        listOf("http://steamcommunity.com/profiles/1", "https://steamcommunity.com.evil.test/profiles/1", "https://steamcommunity.com/profiles/1?x=y", "javascript:alert(1)")
            .forEach { assertNull(it, steamPageOf(VnConnectedPerson(url = it))) }
        assertEquals("https://www.twitch.tv/annie_1", twitchPageOf(VnConnectedPerson(login = "annie_1")))
        listOf("", "../x", "a/b", "ann?x").forEach { assertNull(it, twitchPageOf(VnConnectedPerson(login = it))) }
    }

    @Test
    fun disconnectingFromTwitchDeletesTheHoursAndSaysSo() {
        assertTrue(disconnectWords(SignInService.Twitch, "Ann", block = false).body.contains("Their Twitch hours are deleted."))
        assertFalse(disconnectWords(SignInService.Steam, "Ann", block = true).body.contains("hours"))
        assertTrue(disconnectWords(SignInService.Steam, "Ann", block = true).body.contains("until you let them again"))
    }

    @Test
    fun onePersonIsPickedOutOfTheListsForEverybody() {
        val ann = VnLetInPerson("1", "ann")
        assertEquals(PersonLetIn(ann, readOnly = true), personLetIn(VnLetInList(listOf(ann), readOnly = true), "1"))
        assertNull(personLetIn(VnLetInList(listOf(ann)), "2").entry)

        val clips = VnClipsAdmin(people = listOf(VnClipPerson("1", clips = 4, upvotes = 7)), blocked = listOf(VnClipBlocked("2")))
        assertEquals(PersonClipping(false, 4, 7), personClipping(clips, "1"))
        assertEquals(PersonClipping(true, 0, 0), personClipping(clips, "2"))

        assertTrue(personSharing(VnStillsAdmin(blocked = listOf(VnStillBlocked("1"))), "1").stopped)
        assertTrue(personSounds(VnAdminSounds(blocked = listOf(VnSoundBlocked("1"))), "1").stopped)
        assertFalse(personSounds(VnAdminSounds(blocked = listOf(VnSoundBlocked("1"))), "2").stopped)
        val steam = VnConnections(people = listOf(VnConnectedPerson("1")), blocked = listOf(VnConnectBlocked("2")))
        assertEquals(PersonAccount(VnConnectedPerson("1"), false), personAccount(steam, "1"))
        assertEquals(PersonAccount(null, true), personAccount(steam, "2"))
    }

    @Test
    fun pointsAreKnownFromThePersonTheFirstTenOrNotAtAll() {
        val all = VnLevelsAdmin(enabled = true, top = listOf(VnChatRow(userId = "1", xp = 500, level = 4)))
        assertEquals(700L, personPoints(all, VnLevelPerson(level = 5, xp = 700, rank = 1), "1").xp)
        assertEquals(PersonPoints(true, 500, "Level 4 · 500 XP"), personPoints(all, null, "1"))
        assertNull("not said is not nothing", personPoints(all, null, "2").xp)
        assertEquals("Levels are off, and the XP is kept", personPoints(all.copy(enabled = false), null, "2").line)
    }

    @Test
    fun aPageIsOfferedByThePluginThatHasIt() {
        assertTrue(ModerationTopic.Access.offered(null))
        assertFalse(ModerationTopic.Announcements.offered(null))
        assertFalse(ModerationTopic.Announcements.offered("4.7.2"))
        assertTrue(ModerationTopic.Announcements.offered("4.8.0"))
        assertTrue(ModerationTopic.Levels.offered("4.10.0"))
        assertEquals(ModerationTopic.Clips, ModerationTopic.of("clips"))
        assertNull(ModerationTopic.of(""))
    }
}
