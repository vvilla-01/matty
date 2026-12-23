package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The routes of the bot's announcements, asked of a server that keeps what it was sent. */
class AnnounceRoutesTest {
    private val base = "/plugins/$VILLANET_ID/api/v1/admin/announcements"
    private val one = """{"id":"a1","name":"Movie night","paused":false,"channels":["ch1"],"message":"Hi","card":{},"notify":"here",
        "schedule":{"kind":"weekly","zone":"UTC","date":"2026-10-05","time":"09:00","weekdays":[1]},"removePrevious":true,"pinNewest":false,"dueFrom":5,"next":7,"channelNames":{"ch1":"Den / Town"},"extra":1}"""

    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<T, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runBlocking { work(VillaNetApi(server.client())) } to server.asked.single()
        }

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun FakePluginServer.Asked.was(method: String, target: String, body: String? = null) {
        assertEquals(method to base + target, this.method to this.target)
        if (body != null) assertEquals(json(body), json(this.body))
    }

    @Test
    fun theListKeepsWhatTheServerSentOfEach() {
        val (list, asked) = asking(200, """{"on":true,"zone":"Europe/London","announcements":[$one]}""") { it.announcements() }
        asked.was("GET", "")
        assertTrue(list.on)
        assertEquals("Europe/London", list.zone)
        val a = list.announcements.single()
        assertEquals("Movie night", a.view.name)
        assertEquals(7L, a.view.next)
        assertEquals(json(one), a.raw)
        assertTrue("none is a list too", asking(200, """{"on":false,"zone":"","announcements":[]}""") { it.announcements() }.first.announcements.isEmpty())
    }

    @Test
    fun aNewOneIsMadeAndAnOldOneChanged() {
        val answer = """{"announcement":$one,"warnings":["Careful."],"edited":2}"""
        val new = VnAnnouncement(name = "Movie night", channels = listOf("ch1"), message = "Hi")
        val (saved, made) = asking(200, answer) { it.saveAnnouncement(new, null, editLast = true) }
        made.was("POST", "")
        assertEquals(setOf("announcement"), json(made.body).jsonObject.keys)
        assertEquals(listOf("Careful."), saved.warnings)
        assertEquals("a1", saved.announcement.view.id)

        val (changed, sent) = asking(200, answer) { it.saveAnnouncement(new.copy(id = "a1"), json(one).jsonObject, editLast = true) }
        sent.was("PUT", "")
        val body = json(sent.body).jsonObject
        assertEquals("true", body["editLast"].toString())
        assertEquals("1", body["announcement"]!!.jsonObject["extra"].toString())
        assertNull(body["announcement"]!!.jsonObject["next"])
        assertEquals(2, changed.edited)
    }

    @Test
    fun pausingPostingTestingAndDeletingNameTheOne() {
        val (paused, asked) = asking(200, """{"announcement":${one.replace("\"paused\":false", "\"paused\":true")},"warnings":[]}""") { it.pauseAnnouncement("a1", true) }
        asked.was("POST", "/pause", """{"id":"a1","paused":true}""")
        assertTrue(paused.announcement.view.paused)

        val (copies, now) = asking(200, """{"copies":[{"at":5,"how":"now","state":"posted","channel":"ch1","post":"p1"}]}""") { it.postAnnouncementNow("a1") }
        now.was("POST", "/now", """{"id":"a1"}""")
        assertEquals("posted", copies.single().state)

        val (warnings, test) = asking(200, """{"warnings":["Careful."]}""") { it.testAnnouncement(VnAnnouncement(message = "Hi"), null) }
        test.was("POST", "/test")
        assertEquals(listOf("Careful."), warnings)

        asking(200, """{"ok":true}""") { it.deleteAnnouncement("a1") }.second.was("DELETE", "?id=a1")
    }

    @Test
    fun postingWhileItIsOffIsRefusedInTheServersWords() {
        FakePluginServer { FakePluginServer.Answer(409, """{"error":"Announcements are off."}""") }.use { server ->
            val e = runCatching { runBlocking { VillaNetApi(server.client()).postAnnouncementNow("a1") } }.exceptionOrNull() as VillaNetException
            assertEquals("Announcements are off.", e.serverMessage)
        }
    }

    @Test
    fun theHistoryNamesItsChannels() {
        val (h, asked) = asking(200, """{"copies":[{"at":9,"for":8,"how":"late","state":"posted","channel":"ch1","post":"p1","pinned":true}],"channelNames":{"ch1":"Den / Town"}}""") { it.announceHistory("a1") }
        asked.was("GET", "/history?id=a1")
        assertEquals(8L, h.copies.single().`for`)
        assertEquals("Den / Town", h.channelNames["ch1"])
    }

    @Test
    fun channelsAreSearchedAndNoneSaysWhy() {
        val (found, asked) = asking(200, """{"channels":[{"id":"ch1","name":"Den / Staff","private":true}]}""") { it.announceChannels("den/staff") }
        asked.was("GET", "/channels?q=den%2Fstaff")
        assertTrue(found.channels.single().private)
        assertEquals("No channels match.", asking(200, """{"channels":[],"note":"No channels match."}""") { it.announceChannels("x") }.first.note)
    }

    @Test
    fun aPictureIsSentAsItIs() {
        val (url, asked) = asking(200, """{"url":"https://chat.example.test/plugins/x/static/announce/0123456789abcdef"}""") { it.uploadAnnouncePicture("GIF89a".toByteArray(), "image/gif") }
        asked.was("POST", "/image")
        assertEquals("GIF89a", asked.body)
        assertEquals("image/gif", asked.header("content-type"))
        assertTrue(url.endsWith("0123456789abcdef"))
    }
}
