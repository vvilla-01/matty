package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.AlertSection
import ceo.villa.matty.plugins.villanet.ModerationTopic
import ceo.villa.matty.plugins.villanet.StatusCard
import ceo.villa.matty.plugins.villanet.Tone
import ceo.villa.matty.plugins.villanet.VerdictState
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnAdminAppCheck
import ceo.villa.matty.plugins.villanet.VnAdminCertificate
import ceo.villa.matty.plugins.villanet.VnAdminLatest
import ceo.villa.matty.plugins.villanet.VnAdminPush
import ceo.villa.matty.plugins.villanet.VnAdminPushHost
import ceo.villa.matty.plugins.villanet.VnAdminSeveral
import ceo.villa.matty.plugins.villanet.VnAdminTrouble
import ceo.villa.matty.plugins.villanet.VnAdminVoice
import ceo.villa.matty.plugins.villanet.VnAirtimeAlert
import ceo.villa.matty.plugins.villanet.VnAirtimeResult
import ceo.villa.matty.plugins.villanet.VnAirtimeStatus
import ceo.villa.matty.plugins.villanet.VnLedgerAlert
import ceo.villa.matty.plugins.villanet.VnMe
import ceo.villa.matty.plugins.villanet.VnMeTwitch
import ceo.villa.matty.plugins.villanet.VnMediaCache
import ceo.villa.matty.plugins.villanet.VnMediaForgotten
import ceo.villa.matty.plugins.villanet.VnReleaseAlert
import ceo.villa.matty.plugins.villanet.VnReleaseWord
import ceo.villa.matty.plugins.villanet.adminAlerts
import ceo.villa.matty.plugins.villanet.adminNewsOf
import ceo.villa.matty.plugins.villanet.airtimeHead
import ceo.villa.matty.plugins.villanet.airtimeLines
import ceo.villa.matty.plugins.villanet.appCheckHead
import ceo.villa.matty.plugins.villanet.appCheckLines
import ceo.villa.matty.plugins.villanet.approveComputer
import ceo.villa.matty.plugins.villanet.asSentence
import ceo.villa.matty.plugins.villanet.consoleWords
import ceo.villa.matty.plugins.villanet.fingerprintWords
import ceo.villa.matty.plugins.villanet.forgottenWords
import ceo.villa.matty.plugins.villanet.mediaHead
import ceo.villa.matty.plugins.villanet.mediaHeld
import ceo.villa.matty.plugins.villanet.mediaLines
import ceo.villa.matty.plugins.villanet.olderAdminNews
import ceo.villa.matty.plugins.villanet.olderNewsOf
import ceo.villa.matty.plugins.villanet.pushHead
import ceo.villa.matty.plugins.villanet.pushHostLine
import ceo.villa.matty.plugins.villanet.pushLines
import ceo.villa.matty.plugins.villanet.pushTroubleLines
import ceo.villa.matty.plugins.villanet.releaseLineOf
import ceo.villa.matty.plugins.villanet.restoredWords
import ceo.villa.matty.plugins.villanet.verdictRows
import ceo.villa.matty.plugins.villanet.verdictVersion
import ceo.villa.matty.plugins.villanet.voiceLines
import ceo.villa.matty.plugins.villanet.withComputer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a system admin is told of the plugin: what needs attention, and how each thing stands. */
class PluginStatusTest {
    private val now = 1_795_400_000_000L
    private val hour = 3_600_000L

    // ---- what needs attention ----------------------------------------------------------------------

    @Test
    fun onlyASystemAdminIsToldAnything() {
        val all = VnMe(pushAlert = "x", clipsAlert = "y")
        assertEquals(emptyList<Any>(), adminAlerts(all))
        assertEquals(emptyList<Any>(), adminAlerts(null))
        assertEquals(emptyList<Any>(), adminAlerts(VnMe(isAdmin = true)))
        assertEquals(2, adminAlerts(all.copy(isAdmin = true)).size)
    }

    @Test
    fun everyAlertIsSaidWithWhereItIsPutRight() {
        val alerts = adminAlerts(VnMe(
            isAdmin = true, pushAlert = "Mattermost pushes to nobody", letInAlert = "The list could not be read.", voiceTalkAlert = "the port is taken",
            voiceAlert = "timed out", birthdayAlert = "bad bytes", airtimeAlert = VnAirtimeAlert(missingSeconds = 3 * 3600 + 600, pluginVersion = "4.8.0"),
            clipsAlert = "the disk is full", soundAlert = "Muted.", achievementsAlert = "Line 3 names no channel.", ledgerAlert = VnLedgerAlert(fansResetAt = now),
            twitch = VnMeTwitch(problem = "Twitch refused the application"),
        ))
        assertEquals(
            listOf(AlertSection.Push, AlertSection.Access, AlertSection.VoiceTalk, AlertSection.Voice, AlertSection.Birthdays, AlertSection.Airtime, AlertSection.Clips, AlertSection.Soundboard, AlertSection.Airtime, null, AlertSection.Twitch),
            alerts.map { it.section },
        )
        // Reported clips and the list of the let in are dealt with on their own pages, not in the settings.
        assertEquals(listOf(1 to ModerationTopic.Access, 6 to ModerationTopic.Clips), alerts.mapIndexedNotNull { i, a -> a.topic?.let { i to it } })
        // Until 4.12.0 the settings of Talking from Matty were among Mumble's.
        assertEquals("voice", adminAlerts(VnMe(isAdmin = true, voiceTalkAlert = "x"), "4.11.1").single().section?.key)
        assertEquals("voicetalk", adminAlerts(VnMe(isAdmin = true, voiceTalkAlert = "x"), "4.12.0").single().section?.key)
        assertEquals("voice", adminAlerts(VnMe(isAdmin = true, voiceAlert = "x"), "4.12.0").single().section?.key)
        assertEquals(listOf("voice", "voicetalk"), listOf("4.11.1", "4.12.0").map { StatusCard.Voice.settingsAt(it) })
        assertEquals("push", StatusCard.Push.settingsAt("4.12.0"))
        assertEquals("Push notifications need attention: Mattermost pushes to nobody.", alerts[0].text)
        assertEquals("The list could not be read.", alerts[1].text)
        assertEquals("Talking from Matty is down: the port is taken.", alerts[2].text)
        assertEquals("Recorded airtime is 3h 10m short of the backup taken when the plugin last started (version 4.8.0).", alerts[5].text)
        assertEquals(StatusCard.Airtime, alerts[5].card)
        assertTrue(alerts[9].text.startsWith("The biggest-fan hours couldn't be read on ") && alerts[9].text.endsWith(", so they were started again from zero."))
        assertEquals("Put it right in System Console, Plugins, Matty, Airtime and awards.", consoleWords(AlertSection.Airtime))
        val halted = adminAlerts(VnMe(isAdmin = true, airtimeAlert = VnAirtimeAlert(halted = "the totals would not decode"))).single()
        assertEquals("Airtime recording has stopped so the stored history is not overwritten: the totals would not decode.", halted.text)
    }

    @Test
    fun thePluginsFilesNotAsSignedComeFirst() {
        val altered = adminAlerts(VnMe(isAdmin = true, clipsAlert = "x", releaseAlert = VnReleaseAlert("altered", "This plugin's files are not as signed", "server/plugin"))).first()
        assertEquals("This plugin's files are not as signed.", altered.text)
        assertEquals(listOf("server/plugin"), altered.files)
        assertEquals(StatusCard.AppCheck, altered.card)
        val beside = adminAlerts(VnMe(isAdmin = true, releaseAlert = VnReleaseAlert("signed", unlisted = 12, unlistedFiles = listOf("a", "b")))).single()
        assertTrue(beside.text.contains("also holds 12 files nobody signed"))
        assertEquals(listOf("a", "b", "and 10 more"), beside.files)
        val one = adminAlerts(VnMe(isAdmin = true, releaseAlert = VnReleaseAlert("signed", unlisted = 1, unlistedFiles = listOf("a")))).single()
        assertTrue(one.text.contains("also holds a file nobody signed. Mattermost does not read it"))
        assertEquals(listOf("a"), one.files)
        assertEquals(emptyList<Any>(), adminAlerts(VnMe(isAdmin = true, releaseAlert = VnReleaseAlert("signed"))))
    }

    @Test
    fun theQuietMarkSaysTroubleBeforeAnUpdate() {
        val one = adminAlerts(VnMe(isAdmin = true, clipsAlert = "x"))
        assertEquals("1 thing needs attention" to true, adminNewsOf(one, offer = true)?.let { it.says to it.trouble })
        assertEquals("2 things need attention", adminNewsOf(one + one, offer = false)?.says)
        assertEquals("An update of Matty Plugin is available" to false, adminNewsOf(emptyList(), offer = true)?.let { it.says to it.trouble })
        assertNull(adminNewsOf(emptyList(), offer = false))
    }

    /** Before 4.11.0 the reader's own document is never asked for: the admin routes say the same. */
    @Test
    fun anOlderPluginsRoutesSayWhatNeedsAttention() = runBlocking {
        FakePluginServer { q ->
            when (q.path.substringAfter("/api/v1")) {
                "/admin/push" -> FakePluginServer.Answer(200, """{"on":true,"ready":true,"mattermost":false,"mattermostProblem":"Mattermost's own are off.","people":0,"devices":0,"hosts":[]}""")
                "/admin/airtime/status" -> FakePluginServer.Answer(200, """{"readable":true,"halted":true,"haltedReason":"it would not decode","backupAheadSeconds":60,"backupVersion":"4.8.0"}""")
                "/admin/twitch" -> FakePluginServer.Answer(200, """{"enabled":false,"problem":"no client id","people":[]}""")
                "/admin/steam" -> FakePluginServer.Answer(200, """{"enabled":true,"problem":"Steam refused the key","people":[{"name":"x"}]}""")
                "/admin/clips" -> FakePluginServer.Answer(200, """{"problem":"","halted":"The list of clips could not be read.","clips":[]}""")
                "/admin/voice" -> FakePluginServer.Answer(503, """{"error":"away"}""")
                else -> FakePluginServer.Answer(404, "")
            }
        }.use { server ->
            val me = VillaNetApi(server.client()).olderAdminNews(VnAccess(version = "4.9.0", release = VnReleaseWord("signed", "4.9.0")))
            assertEquals(
                listOf(
                    "Push notifications need attention: Mattermost's own are off.",
                    "Airtime recording has stopped so the stored history is not overwritten: it would not decode.",
                    "Clips need attention: The list of clips could not be read.",
                    "Steam needs attention: Steam refused the key.",
                ),
                adminAlerts(me).map { it.text },
            )
            assertFalse("never the document with the stream key in it", server.asked.any { it.target.contains("/me") })
            assertFalse(server.asked.any { it.path.endsWith("/release") })
        }
        // A plugin from before push and voice isn't asked about them.
        FakePluginServer { FakePluginServer.Answer(404, "") }.use { server ->
            val me = VillaNetApi(server.client()).olderAdminNews(VnAccess(version = "4.0.0", release = VnReleaseWord("altered", "4.0.0")))
            assertTrue(adminAlerts(me).single().text.startsWith("This plugin's files are altered."))
            assertFalse(server.asked.any { it.path.endsWith("/admin/push") || it.path.endsWith("/admin/voice") })
        }
    }

    @Test
    fun nothingWrongOnAnOlderPluginIsNothingSaid() {
        assertEquals(emptyList<Any>(), adminAlerts(olderNewsOf(null, null, null, null)))
        assertEquals(emptyList<Any>(), adminAlerts(olderNewsOf(
            null, VnAdminPush(on = false, mattermostProblem = "off"), VnAdminVoice(on = false, problem = "closed"), VnAirtimeStatus(readable = true, recording = true),
            VnAdminTrouble(), VnAdminTrouble(), VnAdminTrouble(enabled = false, problem = "x"),
        )))
    }

    // ---- the cards ---------------------------------------------------------------------------------

    @Test
    fun aSentenceEndsOnce() {
        assertEquals("It broke.", asSentence(" It broke "))
        assertEquals("It broke.", asSentence("It broke."))
        assertEquals("Why?", asSentence("Why?"))
        assertEquals("", asSentence("  "))
    }

    @Test
    fun pushNotificationsInWords() {
        assertEquals("No phone is registered for push notifications here.", pushHead(VnAdminPush(on = true)))
        val v = VnAdminPush(
            on = true, ready = true, mattermost = true, people = 2, devices = 5,
            hosts = listOf(VnAdminPushHost("ntfy.sh", 4, working = 2, waiting = 1, failing = 1, failingSince = now - 2 * hour), VnAdminPushHost("own.example", 1, refused = 1)),
            dropped = mapOf("queue full" to 2, "other plugin" to 7, "store" to 0, "new word" to 1),
        )
        assertEquals("5 phones of 2 people: 2 working, 1 waiting for their first push, 1 failing, 1 refused", pushHead(v))
        assertEquals("4 phones · 2 working · 1 waiting for the first push · 1 failing since 2 hours ago", pushHostLine(v.hosts[0], now))
        assertEquals("1 phone · 1 refused", pushHostLine(v.hosts[1], now))
        val trouble = pushTroubleLines(v)
        assertEquals(3, trouble.size)
        assertEquals("Not sent since the plugin last started on this server: 7 made by another plugin, such as Calls; 2 more than the queues hold; 1 new word.", trouble.last().text)
        assertEquals(emptyList<Any>(), pushTroubleLines(VnAdminPush()))
        // Off: Mattermost's own part is only what switching on would need.
        assertEquals(listOf(Tone.Plain, Tone.Quiet), pushLines(VnAdminPush()).map { it.tone })
        assertEquals(listOf(Tone.Error, Tone.Error), pushLines(VnAdminPush(on = true, ready = true, mattermostProblem = "Off in the console")).map { it.tone })
        assertTrue(pushLines(VnAdminPush(on = true)).first().text.contains("push key is not ready yet"))
    }

    @Test
    fun voiceInWords() {
        val v = VnAdminVoice(on = true, connected = true, port = 8445, open = true, addresses = listOf("203.0.113.7", "2001:db8::7"), talking = 2, tcp = true, tcpOpen = true,
            certificate = VnAdminCertificate("mumble.example.com", passed = true, until = 1803945600000L), refused = "The server is full", refusedAt = now - hour)
        assertEquals(
            listOf(
                "Phones reach this server on UDP port 8445, at 203.0.113.7 and 2001:db8::7.",
                "Phones on a network that lets no UDP through reach it on TCP port 8445.",
                "The voice server is connected.",
                "The voice server's certificate passed the check for mumble.example.com. It ends on 2 March 2027. You can now choose to refuse a server that fails.",
                "2 people are talking from Matty through this server now.",
                "Matty opens at most 8 connections to the voice server in any two minutes, below the autoban of a Mumble server as it comes.",
                "The voice server last turned somebody away 1 hour ago: The server is full.",
            ),
            java.util.Locale.getDefault().let { was -> java.util.Locale.setDefault(java.util.Locale.UK); try { voiceLines(v, now).map { it.text } } finally { java.util.Locale.setDefault(was) } },
        )
        val down = voiceLines(VnAdminVoice(on = true, port = 8445, problem = "the port is taken"), now)
        assertEquals("Nobody can join from Matty: the port is taken." to Tone.Error, down[0].text to down[0].tone)
        assertEquals(Tone.Error, down[1].tone)
        assertEquals("The voice port 8445 is not open yet. Refresh in a moment.", voiceLines(VnAdminVoice(on = true, port = 8445), now)[0].text)
        // Off: whether the certificate passed, and what the channel lines name, is said all the same.
        val off = voiceLines(VnAdminVoice(
            certificate = VnAdminCertificate("m", passed = false, problem = "it is for another name", refuse = true),
            unmatched = listOf("a", "b", "c", "d", "e", "f"), several = listOf(VnAdminSeveral("Lounge", listOf("A/Lounge", "B/Lounge"), more = 1)), tooLong = listOf("x"), dropped = 1,
        ), now).map { it.text }
        assertEquals("Talking from Matty is off: the app shows who is in voice, and nobody can join a channel from it.", off[0])
        assertEquals("The voice server's certificate did not pass the check for m: it is for another name. Matty refuses it, so voice is off.", off[1])
        assertEquals("\"a\", \"b\", \"c\", \"d\", \"e\" and 1 more in Channels to show match no channel on the voice server.", off[2])
        assertEquals("\"x\" in Channels to show is longer than 256 characters, so it is not used.", off[3])
        assertEquals("Only the first 200 lines of Channels to show are used; 1 more is not.", off[4])
        assertEquals("\"Lounge\" in Channels to show matches more than one channel: A/Lounge, B/Lounge and 1 more.", off[5])
    }

    private val check = MattermostJson.decodeFromString(VnAdminAppCheck.serializer(), """
        {"check":"require","minimum":"0.1.41","minimumFrom":"latest","latest":{"version":"0.1.41","lookedAt":${now - hour},"trouble":"GitHub did not answer","troubleAt":${now - 60_000}},
         "people":[
          {"userId":"u1","username":"alice","sessions":[{"session":"SECRET-SESSION","verified":true,"development":true,"at":${now - hour},"expires":9,"versionCode":41,"said":"0.1.41","claims":{"package":"x"}},
            {"verified":false,"reason":"This computer is not approved","at":${now - 60_000},"expires":9,"said":"0.1.40","desktop":true,"computer":"12ab34cd"}]},
          {"userId":"u2","sessions":[{"verified":false,"stale":true,"at":${now - 3 * hour},"expires":9,"versionCode":40}]}]}""")

    @Test
    fun theAppCheckInWords() {
        assertEquals("3 sign-ins of 2 people: 1 verified, 1 not verified, 1 no longer accepted", appCheckHead(check))
        val rows = verdictRows(check)
        assertEquals("newest first", listOf(VerdictState.NotVerified, VerdictState.Verified, VerdictState.Stale), rows.map { it.state })
        assertEquals(listOf(true, false, false), rows.map { it.canApprove })
        assertEquals(listOf("Matty 0.1.40", "Matty 0.1.41 (41)", "Version code 40"), rows.map { verdictVersion(it.session) })
        assertEquals("12:AB:34:CD", fingerprintWords(rows[0].session.computer))
        assertFalse("what else is held of a session is not read", check.toString().contains("SECRET-SESSION"))
        val lines = appCheckLines(check, now)
        assertEquals("The oldest Matty this server answers: 0.1.41, the latest release. Last looked: 1 hour ago.", lines[1].text)
        assertEquals("The last look, 1 min ago, failed: GitHub did not answer." to Tone.Error, lines[2].text to lines[2].tone)
        assertEquals("The minimum goes by what each phone proved in its check.", lines[3].text)
        assertEquals(1, appCheckLines(VnAdminAppCheck("off"), now).size)
        assertTrue(appCheckLines(VnAdminAppCheck("report", minimumFrom = "latest", latest = VnAdminLatest()), now)[1].text.endsWith("so no minimum is in force."))
        assertEquals("No Matty has a verdict here: none has been checked yet, or every verdict has expired.", appCheckHead(VnAdminAppCheck()))
    }

    @Test
    fun aComputerIsAddedToTheListOnce() {
        assertEquals("12:AB", withComputer("", "12ab"))
        assertEquals("FF:00\n12:AB", withComputer("FF:00\n", "12ab"))
        assertNull(withComputer("ff00\n 12-AB ", "12ab"))
    }

    @Test
    fun approvingAComputerChangesOnlyThatSetting() = runBlocking {
        val form = checkNotNull(javaClass.getResourceAsStream("/villanet/admin-settings-form.json")).bufferedReader().use { it.readText() }
        FakePluginServer { q -> FakePluginServer.Answer(200, if (q.method == "GET") form else """{"ok":true,"changed":1,"form":$form}""") }.use { server ->
            assertTrue(VillaNetApi(server.client()).approveComputer("12ab34cd"))
            assertEquals(
                """{"revision":"0123456789abcdef0123456789abcdef","changes":{"AppCheckComputers":"12:AB:34:CD"},"confirm":false}""",
                server.asked.last().body,
            )
        }
        val none = """{"revision":"r","sections":[]}"""
        FakePluginServer { FakePluginServer.Answer(200, none) }.use { server ->
            assertFalse(VillaNetApi(server.client()).approveComputer("12ab34cd"))
            assertEquals(1, server.asked.size)
        }
    }

    @Test
    fun theReleaseInWords() {
        assertNull(releaseLineOf("", "4.10.0", ""))
        assertEquals("This plugin is a signed release of Matty Plugin 4.10.0.", releaseLineOf("signed", "4.10.0", "")?.text)
        val altered = releaseLineOf("altered", "4.10.0", "server/plugin is not as signed.")!!
        assertEquals("This plugin's files are altered. They are not as the signed release of Matty Plugin 4.10.0 has them: server/plugin is not as signed." to Tone.Error, altered.text to altered.tone)
        assertEquals("This plugin's files are altered. They are not as the signed release of Matty Plugin has them.", releaseLineOf("altered", "", "")?.text)
        assertEquals(Tone.Error, releaseLineOf("odd", "", "")?.tone)
    }

    @Test
    fun recordedAirtimeInWords() {
        val v = VnAirtimeStatus(readable = true, recording = true, recordedSeconds = 26 * 3600, streamers = 1, months = 2, hasBackup = true, backupSavedAt = now - 2 * hour, backupVersion = "4.9.0",
            backupSeconds = 27 * 3600, backupStreamers = 2, backupAheadSeconds = 3600)
        assertEquals("26h recorded across 1 stream and 2 months.", airtimeHead(v))
        assertEquals(
            listOf(
                "Recorded airtime is 1h short of the backup. Restore backup puts back what is missing and takes nothing away.",
                "Backed up 2 hours ago by version 4.9.0: 27h across 2 streams.",
            ),
            airtimeLines(v, now).map { it.text },
        )
        assertEquals("The stored airtime could not be read.", airtimeHead(VnAirtimeStatus()))
        val halted = airtimeLines(VnAirtimeStatus(halted = true, haltedReason = "it would not decode", quarantined = listOf("totals")), now)
        assertEquals("Recording has stopped so the stored history is not overwritten: it would not decode.", halted.first().text)
        assertEquals("Kept aside because it could not be read: totals.", halted.last().text)
        assertEquals("Airtime restored from the backup. 1 streamer updated.", restoredWords(VnAirtimeResult(1, "Airtime restored from the backup.")))
    }

    @Test
    fun rememberedTitlesInWords() {
        assertEquals("Nothing remembered yet.", mediaHead(VnMediaCache()))
        assertEquals("Nothing remembered.", mediaHead(VnMediaCache(bytes = 40)))
        assertFalse(mediaHeld(VnMediaCache(bytes = 40)))
        assertEquals("Remembering 1 title and 2 searches (79 KB of 2 MB).", mediaHead(VnMediaCache(1, 2, bytes = 79 * 1024, limitBytes = 2 * 1024 * 1024)))
        assertTrue(mediaHead(VnMediaCache(3, 0, missing = 1, bytes = 1024, limitBytes = 1024, oldest = now)).startsWith("Remembering 3 titles, 0 searches and 1 title not found (1 KB of 1 KB), the oldest from "))
        assertEquals("a server from before pictures were kept says nothing of them", emptyList<Any>(), mediaLines(VnMediaCache()))
        assertEquals("Pictures are kept in memory only, because Mattermost's file storage is not local.", mediaLines(VnMediaCache(picturesKept = false)).single().text)
        assertEquals("Keeping 1 picture on this server's disk (3 MB of 256 MB).",
            mediaLines(VnMediaCache(picturesKept = true, pictures = 1, pictureBytes = 3L shl 20, pictureLimitBytes = 256L shl 20)).single().text)
        assertEquals("There was nothing to forget.", forgottenWords(VnMediaForgotten()))
        assertEquals("Forgot 1 remembered entry and 2 pictures.", forgottenWords(VnMediaForgotten(1, 2)))
        assertEquals("Forgot 2 pictures.", forgottenWords(VnMediaForgotten(0, 2)))
    }

    @Test
    fun aCardIsForAPluginThatHasIt() {
        assertFalse(StatusCard.Push.offered("4.0.0"))
        assertTrue(StatusCard.Push.offered("4.1.0"))
        assertFalse(StatusCard.AppCheck.offered("4.3.0"))
        assertTrue("one whose version isn't known is asked", StatusCard.Voice.offered(""))
        assertTrue(StatusCard.Airtime.offered("4.0.0"))
    }
}
