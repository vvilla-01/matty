package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.HISTORY_COUNT_FRESH_MS
import ceo.villa.matty.plugins.villanet.HISTORY_COUNT_STUCK_MS
import ceo.villa.matty.plugins.villanet.Tone
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VnHistory
import ceo.villa.matty.plugins.villanet.VnHistoryConfirmation
import ceo.villa.matty.plugins.villanet.VnHistoryCount
import ceo.villa.matty.plugins.villanet.VnHistoryLine
import ceo.villa.matty.plugins.villanet.VnHistoryRun
import ceo.villa.matty.plugins.villanet.VnHistoryTally
import ceo.villa.matty.plugins.villanet.VnHistoryValues
import ceo.villa.matty.plugins.villanet.VnHistoryVoided
import ceo.villa.matty.plugins.villanet.confirmHistory
import ceo.villa.matty.plugins.villanet.countHistory
import ceo.villa.matty.plugins.villanet.history
import ceo.villa.matty.plugins.villanet.historyBusy
import ceo.villa.matty.plugins.villanet.historyCanConfirm
import ceo.villa.matty.plugins.villanet.historyCanCount
import ceo.villa.matty.plugins.villanet.historyConfirmWords
import ceo.villa.matty.plugins.villanet.historyGoes
import ceo.villa.matty.plugins.villanet.historyHead
import ceo.villa.matty.plugins.villanet.historyLines
import ceo.villa.matty.plugins.villanet.historyOffered
import ceo.villa.matty.plugins.villanet.historyPauseWords
import ceo.villa.matty.plugins.villanet.historyRules
import ceo.villa.matty.plugins.villanet.historyRunLine
import ceo.villa.matty.plugins.villanet.historyStays
import ceo.villa.matty.plugins.villanet.historyWhen
import ceo.villa.matty.plugins.villanet.pauseHistory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** The nightly cleanup of old messages: what the page says, and that nothing is confirmed but the count that was shown. */
class HistoryCleanupTest {
    private val now = 1_795_400_000_000L
    private val values = VnHistoryValues(days = 30, scope = "all", files = "remove", keepPinnedThreads = true)
    private val tally = VnHistoryTally(messages = 120, replies = 8, files = 3, fileBytes = 2L shl 20, channelCount = 4)
    private val count = VnHistoryCount("done", startedAt = now - 60_000, endedAt = now - 50_000, tally = tally)
    private val counted = VnHistory(on = true, filesLocal = true, values = values, zone = "Europe/London", hour = 3, count = count, countMatches = true, now = now)

    private fun VnHistory.says() = historyLines(this).map { it.text }

    @Test
    fun onlyAFreshCountOfTheSettingsInForceCanBeConfirmed() {
        assertTrue(historyCanConfirm(counted))
        assertFalse(historyCanConfirm(counted.copy(count = null)))
        assertFalse(historyCanConfirm(counted.copy(on = false)))
        assertFalse(historyCanConfirm(counted.copy(countMatches = false)))
        assertFalse(historyCanConfirm(counted.copy(databaseProblem = "x")))
        assertFalse(historyCanConfirm(counted.copy(lineProblem = "x")))
        assertFalse(historyCanConfirm(counted.copy(count = count.copy(state = "counting", tally = null))))
        assertFalse(historyCanConfirm(counted.copy(count = count.copy(state = "failed"))))
        assertFalse("over a day old", historyCanConfirm(counted.copy(now = count.endedAt + HISTORY_COUNT_FRESH_MS + 1)))
        assertFalse("confirmed already", historyCanConfirm(counted.copy(confirmation = VnHistoryConfirmation(countAt = count.startedAt))))
        assertTrue("another count was", historyCanConfirm(counted.copy(confirmation = VnHistoryConfirmation(countAt = 1))))
        assertFalse("voided since", historyCanConfirm(counted.copy(voided = VnHistoryVoided("x", count.startedAt + 1))))
        assertTrue(historyCanConfirm(counted.copy(voided = VnHistoryVoided("x", count.startedAt - 1))))
        assertTrue(historyCanCount(counted))
        assertFalse(historyCanCount(counted.copy(count = VnHistoryCount("counting"))))
        assertFalse(historyCanCount(counted.copy(on = false)))
    }

    @Test
    fun aCountTheServerNeverFinishedDoesNotStandInTheWayForGood() {
        fun begun(ago: Long) = counted.copy(count = VnHistoryCount("counting", startedAt = now - ago))
        assertTrue(historyBusy(begun(60_000)))
        assertFalse(historyCanCount(begun(60_000)))
        val stuck = begun(HISTORY_COUNT_STUCK_MS)
        assertFalse(historyBusy(stuck))
        assertTrue("the server takes another by then", historyCanCount(stuck))
        assertEquals("The last count did not finish. Count again.", stuck.says().last())
        assertTrue(stuck.copy(voided = VnHistoryVoided("the settings changed", 1)).says()[0].endsWith(" Count and confirm again."))
    }

    @Test
    fun howItStandsIsSaid() {
        assertEquals("Nothing is deleted.", historyHead(counted))
        assertEquals(listOf("History cleanup is off."), VnHistory().says())
        assertEquals("Not confirmed. Nothing is deleted until you count and confirm.", counted.says()[0])
        assertTrue(counted.says()[1].endsWith(": 120 messages (8 replies among them) would be deleted in 4 channels, with 3 files (2 MB)."))
        assertEquals("The settings changed since this count. Count again before you confirm.", counted.copy(countMatches = false).says().last())
        assertEquals("This count is more than a day old. Count again.", counted.copy(now = now + 2 * HISTORY_COUNT_FRESH_MS).says().last())

        val confirmed = counted.copy(confirmation = VnHistoryConfirmation("alice", now, count.startedAt, 120), nextRun = now + 3_600_000)
        assertEquals("Old messages are deleted each night.", historyHead(confirmed))
        assertTrue(confirmed.says()[0].startsWith("Confirmed by @alice on ") && confirmed.says()[0].endsWith(", when about 120 messages were to go."))
        assertTrue(confirmed.says()[1].startsWith("The next run starts "))
        assertEquals("The next run starts any moment now.", confirmed.copy(nextRun = now).says()[1])
        val paused = confirmed.copy(paused = true)
        assertEquals("Runs are paused.", historyHead(paused))
        assertEquals("Paused. No run starts until you tap Resume." to Tone.Warning, historyLines(paused)[0].let { it.text to it.tone })
        assertFalse(paused.says().any { it.startsWith("The next run") })

        val voided = counted.copy(voided = VnHistoryVoided("the settings changed", now), countMatches = false)
        assertEquals("The confirmation no longer holds, because the settings changed. Count and confirm again.", voided.says()[0])
        assertTrue(voided.copy(count = VnHistoryCount("counting", startedAt = now + 1)).says()[0].endsWith("because the settings changed."))
        assertTrue(counted.copy(voided = VnHistoryVoided("the settings changed", 1)).says()[0].endsWith("The new count can be confirmed."))
        assertEquals("The count did not finish because the database went away. Count again.", counted.copy(count = VnHistoryCount("failed", error = "the database went away.")).says().last())
        assertTrue(counted.copy(filesLocal = false).says().first().startsWith("Files of deleted messages stay where they are"))
    }

    @Test
    fun whatGoesAndWhatStays() {
        assertEquals("Nothing would be deleted.", historyGoes(VnHistoryTally()))
        assertEquals("1 message would be deleted in 1 channel.", historyGoes(VnHistoryTally(messages = 1, channelCount = 1)))
        assertEquals("", historyStays(tally))
        assertEquals("2 old messages stay for a pinned message, 1 stays under a newer reply and 1 archived channel is left alone (9 old messages).",
            historyStays(VnHistoryTally(keptPinned = 2, keptNewer = 1, archived = 1, archivedMessages = 9)))
        assertEquals("5 old messages stay under a newer reply.", historyStays(VnHistoryTally(keptNewer = 5)))
        assertEquals(
            listOf(
                "Messages older than 30 days go, in a run each night at 03:00, Europe/London time.", "In every channel.", "Direct and group messages stay.",
                "Pinned messages stay, and a thread with one stays whole.", "Files of deleted messages are removed from the server's disk.",
            ),
            historyRules(counted),
        )
        val listed = historyRules(counted.copy(zone = "Local", values = VnHistoryValues(7, "listed", listOf(VnHistoryLine("a/town"), VnHistoryLine("a/off")), dms = true, files = "keep")))
        assertEquals("Messages older than 7 days go, in a run each night at 03:00, the server's time.", listed[0])
        assertEquals("Only in these channels: a/town, a/off.", listed[1])
        assertEquals("In every channel but these: a/town.", historyRules(counted.copy(values = values.copy(scope = "except", channels = listOf(VnHistoryLine("a/town")))))[1])
    }

    @Test
    fun confirmingSaysWhatItDoesAndThatThereIsNoUndo() {
        val asked = historyConfirmWords(counted.copy(count = count.copy(tally = tally.copy(keptPinned = 1))))
        assertEquals(
            "From the next night on, each night deletes messages older than 30 days. There is no undo.\n\n" +
                "By the last count: 120 messages (8 replies among them) would be deleted in 4 channels, with 3 files (2 MB).\n\n1 old message stays for a pinned message.",
            asked,
        )
        assertEquals("Paused. A run under way stops now.", historyPauseWords(counted.copy(paused = true)))
        assertEquals("Resumed. Nothing runs until a count is confirmed.", historyPauseWords(counted))
        assertEquals("Resumed. Runs start again from the next night on.", historyPauseWords(counted.copy(confirmation = VnHistoryConfirmation())))
    }

    @Test
    fun aRunIsOneLine() {
        val run = VnHistoryRun("22 Dec", values = values, tally = VnHistoryTally(messages = 120, files = 8), finished = true)
        assertEquals("22 Dec: 120 messages deleted, 8 files removed. Finished.", historyRunLine(run))
        assertEquals("22 Dec: 120 messages deleted. Stopped because its two hours were over. 1 delete failed.",
            historyRunLine(run.copy(values = values.copy(files = "keep"), finished = false, stopped = "its two hours were over", errors = listOf("x"))))
        assertEquals("22 Dec: did not start. Another server was running it.", historyRunLine(VnHistoryRun("22 Dec", notStarted = "Another server was running it")))
        assertTrue(historyBusy(counted.copy(running = run)) && historyBusy(counted.copy(count = VnHistoryCount("counting"))))
        assertFalse(historyBusy(counted))
    }

    @Test
    fun aMomentIsSaidInTheCleanupsOwnZone() {
        val at = 1_798_254_000_000L // 2026-12-26 03:00 UTC
        assertEquals("Sat 26 Dec, 03:00", historyWhen(at, "UTC", Locale.UK))
        assertEquals("Sat 26 Dec, 04:00", historyWhen(at, "Europe/Amsterdam", Locale.UK))
        assertEquals("a zone this phone doesn't know is the reader's", historyWhen(at, "Local", Locale.UK), historyWhen(at, "Mars/Base", Locale.UK))
    }

    @Test
    fun thePageIsForAPluginThatHasTheCleanup() {
        assertTrue(historyOffered("4.8.0"))
        assertFalse(historyOffered("4.7.0") || historyOffered(""))
    }

    /** The shapes of the plugin's server/history_api.go. */
    @Test
    fun theThreeThingsAreAskedAsTheServerTakesThem() = runBlocking {
        val view = """{"on":true,"filesLocal":true,"values":{"days":30,"scope":"listed","channels":[{"line":"a/town","id":"c1"}],"dms":false,"keepPinnedThreads":true,"files":"remove"},
            "zone":"Local","zoneKnown":true,"hour":3,"count":{"state":"done","by":"u1","startedAt":77,"endedAt":78,"values":{},"tally":{"messages":5,"replies":1,"files":0,"fileBytes":0,
            "keptPinned":0,"keptNewer":0,"archived":0,"archivedMessages":0,"channelCount":1,"channels":[{"id":"c1","name":"a/town","messages":5}]}},"countMatches":true,"paused":false,
            "runs":[{"night":"21 Dec","start":1,"end":2,"confirmedBy":"u1","values":{"files":"keep"},"tally":{"messages":2},"finished":true}],"now":100}"""
        FakePluginServer { q -> FakePluginServer.Answer(if (q.path.endsWith("/count")) 202 else 200, view) }.use { server ->
            val api = VillaNetApi(server.client())
            val v = api.history()
            assertEquals(77L, v.count?.startedAt)
            assertEquals("a/town", v.count?.tally?.channels?.single()?.name)
            assertTrue(historyCanConfirm(v))
            api.countHistory()
            api.confirmHistory(v.count!!.startedAt)
            api.pauseHistory(true)
            assertEquals(
                listOf("GET /admin/history ", "POST /admin/history/count {}", """POST /admin/history/confirm {"startedAt":77}""", """POST /admin/history/pause {"paused":true}"""),
                server.asked.map { "${it.method} ${it.path.substringAfter("/api/v1")} ${it.body}" },
            )
        }
        assertEquals("a view with nothing in it is read", VnHistory(), MattermostJson.decodeFromString(VnHistory.serializer(), "{}"))
    }
}
