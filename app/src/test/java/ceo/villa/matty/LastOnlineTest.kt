package ceo.villa.matty

import ceo.villa.matty.plugins.MattyPlugin
import ceo.villa.matty.plugins.lastSeenOf
import ceo.villa.matty.plugins.villanet.LAST_SEEN_SINCE
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VillaNetException
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnSeen
import ceo.villa.matty.plugins.villanet.lastSeenAnswer
import ceo.villa.matty.plugins.villanet.lastSeenOffered
import ceo.villa.matty.ui.chat.dateLabel
import ceo.villa.matty.ui.profile.asksLastSeen
import ceo.villa.matty.ui.profile.lastOnlineOf
import ceo.villa.matty.ui.profile.lastOnlineWords
import ceo.villa.matty.ui.profile.showsLastOnline
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * "Last online 5 min ago" on a profile: the words for each age, at their edges, and when it is said
 * at all; and, with Matty Plugin 4.6.0 or newer noting when people were last on, which time it says
 * and when the plugin is asked.
 */
class LastOnlineTest {
    private val now = 1_790_000_000_000L
    private val min = 60_000L
    private val hr = 60 * min
    private val day = 24 * hr

    private val utc = ZoneId.of("UTC")

    private fun words(agoMs: Long) = lastOnlineWords(now - agoMs, now, utc)

    private fun at(zone: ZoneId, text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun words(zone: ZoneId, last: String, now: String) = lastOnlineWords(at(zone, last), at(zone, now), zone)

    @Test
    fun eachAgeInItsWords() {
        assertEquals("Last online just now", words(0))
        assertEquals("Last online just now", words(min - 1))
        assertEquals("Last online 1 min ago", words(min))
        assertEquals("Last online 59 min ago", words(hr - 1))
        assertEquals("Last online 1 hr ago", words(hr))
        assertEquals("Last online 23 hr ago", words(day - 1))
        // A week or more: the date, as the app writes dates.
        assertEquals("Last online ${dateLabel(now - 400 * day)}", words(400 * day))
        // A clock ahead of this one's is not "in the future".
        assertEquals("Last online just now", words(-5 * min))
    }

    @Test
    fun fromADayOnItCountsTheCalendarsDays() {
        for (zone in listOf(utc, ZoneId.of("America/New_York"), ZoneId.of("Asia/Kolkata"))) {
            // Under a day it is hours, whichever side of midnight.
            assertEquals("$zone", "Last online 23 hr ago", words(zone, "2026-11-10T23:59", "2026-11-11T23:00"))
            assertEquals("$zone", "Last online 22 hr ago", words(zone, "2026-11-11T00:01", "2026-11-11T23:00"))
            // Read just after midnight: the day before is "yesterday", the one before that is not.
            assertEquals("$zone", "Last online yesterday", words(zone, "2026-11-10T00:01", "2026-11-11T00:30"))
            assertEquals("$zone", "Last online 2 days ago", words(zone, "2026-11-09T23:59", "2026-11-11T00:30"))
            assertEquals("$zone", "Last online yesterday", words(zone, "2026-11-10T08:00", "2026-11-11T23:59"))
            assertEquals("$zone", "Last online 3 days ago", words(zone, "2026-11-09T23:30", "2026-11-12T00:30"))
            // Across the end of a month.
            assertEquals("$zone", "Last online yesterday", words(zone, "2026-02-28T00:10", "2026-03-01T00:30"))
            assertEquals("$zone", "Last online 2 days ago", words(zone, "2026-02-27T23:59", "2026-03-01T00:30"))
            // Six calendar days is still words; seven is the date.
            assertEquals("$zone", "Last online 6 days ago", words(zone, "2026-11-05T00:01", "2026-11-11T23:59"))
            val weekAgo = at(zone, "2026-11-04T23:59")
            assertEquals("$zone", "Last online ${dateLabel(weekAgo)}", lastOnlineWords(weekAgo, at(zone, "2026-11-11T00:01"), zone))
        }
        // The 25-hour day when New York's clocks go back: a full day passes within one date, so it is said in hours, not "0 days ago".
        val ny = ZoneId.of("America/New_York")
        assertEquals("Last online 24 hr ago", words(ny, "2026-11-01T00:00", "2026-11-01T23:30"))
    }

    @Test
    fun saidOnlyOfSomebodyOfflineWhenTheServerSharesIt() {
        assertTrue(showsLastOnline("offline", isBot = false, mine = false, lastActiveMs = now))
        for (status in listOf("online", "away", "dnd", null)) {
            assertFalse("$status", showsLastOnline(status, isBot = false, mine = false, lastActiveMs = now))
        }
        assertFalse("a bot", showsLastOnline("offline", isBot = true, mine = false, lastActiveMs = now))
        assertFalse("you", showsLastOnline("offline", isBot = false, mine = true, lastActiveMs = now))
        assertFalse("not shared", showsLastOnline("offline", isBot = false, mine = false, lastActiveMs = 0))
    }

    private val alice = "aaaaaaaaaaaaaaaaaaaaaaaaaa"

    @Test
    fun thePluginIsAskedOnlyAboutSomebodyOfflineWhoIsNeitherABotNorYou() {
        assertTrue(asksLastSeen("offline", isBot = false, mine = false))
        for (status in listOf("online", "away", "dnd", null)) {
            assertFalse("$status", asksLastSeen(status, isBot = false, mine = false))
        }
        assertFalse("a bot", asksLastSeen("offline", isBot = true, mine = false))
        assertFalse("not known yet to be a person", asksLastSeen("offline", isBot = null, mine = false))
        assertFalse("you", asksLastSeen("offline", isBot = false, mine = true))
    }

    @Test
    fun theNewerOfTheTwoTimesIsSaid() {
        assertEquals("the plugin saw them later", now, lastOnlineOf(now - day, now))
        assertEquals("Mattermost's is newer", now, lastOnlineOf(now, now - day))
        assertEquals("no answer leaves Mattermost's", now - day, lastOnlineOf(now - day, null))
        assertEquals("never seen since it was on", now - day, lastOnlineOf(now - day, 0))
        assertEquals("only the plugin's", now, lastOnlineOf(0, now))
        // And the newer one is said under today's rules: never while they are online.
        assertFalse(showsLastOnline("online", isBot = false, mine = false, lastActiveMs = lastOnlineOf(0, now)))
    }

    private fun access(version: String, lastSeen: Boolean) = VnAccess(access = "linked", configured = true, contract = 4, version = version, lastSeen = lastSeen)

    @Test
    fun onlyAPluginOf460OrNewerThatSaysLastSeenIsAsked() {
        assertEquals("4.6.0", LAST_SEEN_SINCE)
        assertTrue(lastSeenOffered(access("4.6.0", lastSeen = true)))
        assertTrue(lastSeenOffered(access("4.7.1", lastSeen = true)))
        assertFalse("the setting is off", lastSeenOffered(access("4.6.0", lastSeen = false)))
        assertFalse("an older plugin", lastSeenOffered(access("4.5.0", lastSeen = true)))
        assertFalse("no version", lastSeenOffered(access("", lastSeen = true)))
        assertFalse("nothing read yet", lastSeenOffered(null))
    }

    @Test
    fun aRefusalOrNoAnswerLeavesTodaysLine() = runBlocking {
        var asked = 0
        val on = access("4.6.0", lastSeen = true)
        assertEquals(now, lastSeenAnswer(on, alice) { id -> asked++; VnSeen(id, now) })
        assertEquals("never seen", 0L, lastSeenAnswer(on, alice) { id -> VnSeen(id, 0) })
        assertNull("an answer about somebody else", lastSeenAnswer(on, alice) { VnSeen("bbbbbbbbbbbbbbbbbbbbbbbbbb", now) })
        assertNull("a refusal", lastSeenAnswer(on, alice) { throw VillaNetException("conflict", "Last seen is off on this server.", 409, "Last seen is off on this server.") })
        assertNull("no answer", lastSeenAnswer(on, alice) { throw IOException("unreachable") })
        val before = asked
        assertNull("off: not asked", lastSeenAnswer(access("4.6.0", lastSeen = false), alice) { asked++; VnSeen(it, now) })
        assertNull("older: not asked", lastSeenAnswer(access("4.5.0", lastSeen = true), alice) { asked++; VnSeen(it, now) })
        assertEquals(before, asked)
    }

    @Test
    fun theRouteIsAskedWithTheIdAndItsAnswerAndRefusalAreRead() {
        FakePluginServer { q ->
            when {
                q.target == "/plugins/ceo.villa.matty/api/v1/people/seen?id=$alice" -> FakePluginServer.Answer(200, """{"id":"$alice","seen":$now}""")
                else -> FakePluginServer.Answer(409, """{"error":"Last seen is off on this server.","code":"conflict"}""")
            }
        }.use { server ->
            val api = VillaNetApi(server.client())
            val seen = runBlocking { api.seen(alice) }
            assertEquals(VnSeen(alice, now), seen)
            val q = server.asked.single()
            assertEquals("GET", q.method)
            assertEquals("Bearer tok-alice", q.header("Authorization"))
            assertEquals("a request the app decided to make", "XMLHttpRequest", q.header("X-Requested-With"))
            val refused = runCatching { runBlocking { api.seen("bbbbbbbbbbbbbbbbbbbbbbbbbb") } }.exceptionOrNull()
            assertTrue(refused is VillaNetException)
            assertEquals("conflict", (refused as VillaNetException).code)
            assertEquals("Last seen is off on this server.", refused.serverMessage)
        }
    }

    /** A module that answers [seen] for everybody, or throws. */
    private fun module(pluginId: String, seen: Long?): MattyPlugin = object : MattyPlugin {
        override val id = pluginId
        override val name = pluginId
        override val description = ""
        override suspend fun lastSeen(userId: String): Long? = seen
    }

    @Test
    fun everyModuleIsAskedAndTheNewestAnswerKept() = runBlocking {
        assertNull("nobody says", lastSeenOf(emptyList(), alice))
        assertNull("nobody knows", lastSeenOf(listOf(module("a", null)), alice))
        assertEquals(now, lastSeenOf(listOf(module("a", now - day), module("b", null), module("c", now)), alice))
    }

    @Test
    fun theProfileAsksThePluginOnlyWhenTheLineCouldShow() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
        val sheet = File(main, "ui/profile/Profile.kt").readText().let { it.substring(it.indexOf("fun ProfileSheet(")) }.lines().map { it.trim() }
        val ask = sheet.indexOfFirst { it.startsWith("if (asksLastSeen(") }
        assertTrue("the plugin is asked under the rule", ask >= 0)
        assertTrue(sheet[ask + 1].startsWith("lastActive = lastOnlineOf(lastActive, ceo.villa.matty.plugins.lastSeenOf("))
    }
}
