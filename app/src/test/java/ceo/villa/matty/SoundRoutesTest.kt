package ceo.villa.matty

import ceo.villa.matty.plugins.villanet.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The soundboard's routes, asked of a server that keeps what it was sent. */
class SoundRoutesTest {
    private val id = "0000000000000001"

    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<T, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runBlocking { work(VillaNetApi(server.client())) } to server.asked.single()
        }

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun FakePluginServer.Asked.route() = "$method ${target.removePrefix("/plugins/$VILLANET_ID/api/v1")}"

    @Test
    fun theReadersOwnRoutes() {
        val (play, played) = asking(200, """{"startedAt":5,"endsAt":10,"cooldownUntil":20,"channel":"Lounge"}""") { it.playSound(id) }
        assertEquals(VnSoundPlay(5, 10, 20, "Lounge"), play)
        assertEquals("POST /sounds/play?id=$id", played.route())
        val renamed = asking(200, """{"ok":true}""") { it.renameSound(id, "Horn") }.second
        assertEquals("POST /sounds/edit?id=$id", renamed.route())
        assertEquals("the emoji is left alone", json("""{"name":"Horn"}"""), json(renamed.body))
        val emoji = asking(200, """{"ok":true}""") { it.setSoundEmoji(id, VnSoundEmoji("custom", "trombone", id = "x")) }.second
        assertEquals("no field the server doesn't know", json("""{"emoji":{"kind":"custom","name":"trombone"}}"""), json(emoji.body))
        assertEquals("POST /sounds/remove?id=$id", asking(200, """{"ok":true}""") { it.removeSound(id) }.second.route())
        val (all, wiped) = asking(200, """{"deleted":4}""") { it.removeMySounds() }
        assertEquals(4 to "POST /sounds/remove-mine", all.deleted to wiped.route())
        val (count, asked) = asking(200, """{"sounds":3}""") { it.takebacks() }
        assertEquals(3 to "GET /takebacks", count.sounds to asked.route())
    }

    @Test
    fun aNewSoundIsItsNameItsEmojiAndItsPackets() {
        val section = packetSection(List(13) { byteArrayOf(0xf8.toByte(), it.toByte()) })
        val (added, asked) = asking(201, """{"id":"$id"}""") { it.addSound("Horn", DEFAULT_SOUND_EMOJI, section) }
        assertEquals(id, added.id)
        assertEquals("POST /sounds", asked.route())
        val base64 = java.util.Base64.getEncoder().encodeToString(section)
        assertEquals(json("""{"name":"Horn","emoji":{"kind":"system","name":"loud_sound"},"packets":"$base64"}"""), json(asked.body))
        // The largest there can be is under what the server reads of a request.
        val largest = soundAddBody("n".repeat(16), DEFAULT_SOUND_EMOJI, ByteArray(40_000)).toString()
        assertTrue("${largest.length}", largest.length < 80 * 1024)
    }

    @Test
    fun aSoundsBytesComeAsTheyAre() {
        val section = packetSection(List(13) { byteArrayOf(0xf8.toByte(), -1, 0) })
        FakePluginServer { FakePluginServer.Answer(200, section, mapOf("Content-Type" to "application/octet-stream")) }.use { server ->
            val api = VillaNetApi(server.client())
            assertArrayEquals(section, runBlocking { api.mySoundPackets(id) })
            assertArrayEquals(section, runBlocking { api.adminSoundPackets(id) })
            assertEquals(listOf("GET /sounds/audio?id=$id", "GET /admin/sounds/audio?id=$id"), server.asked.map { it.route() })
            assertTrue("the server hands them only to a request made on purpose", server.asked.all { it.header("X-Requested-With") == "XMLHttpRequest" })
        }
        FakePluginServer { FakePluginServer.Answer(200, ByteArray(70_000)) }.use { server ->
            assertTrue("no sound is as large", runCatching { runBlocking { VillaNetApi(server.client()).mySoundPackets(id) } }.exceptionOrNull() is java.io.IOException)
        }
    }

    @Test
    fun aRefusalKeepsItsCodeItsWaitAndItsSentence() {
        val refused = runCatching {
            asking(429, """{"error":"Wait a moment before your next sound.","code":"cooldown","retryAfterMs":4200}""") { it.playSound(id) }
        }.exceptionOrNull() as VillaNetException
        assertEquals("cooldown", refused.code)
        assertEquals(4_200, refused.retryAfterMs)
        assertEquals("Wait a moment before your next sound.", sentenceOf(refused))
    }

    @Test
    fun theAdminsRoutes() {
        val body = """{"on":true,"readable":true,"bot":{"ok":false,"line":"It may not speak in Lounge."},"totals":{"sounds":1,"bytes":1300,"people":1},
            "sounds":[{"id":"$id","name":"Horn","emoji":{"kind":"system","name":"bell","unified":"1f514"},"ownerId":"u1","owner":"Dave","ms":260,"bytes":1300,"level":-20.1,"at":5,"ok":false}],
            "blocked":[{"userId":"u2","username":"bob","name":"Bob","by":"Ana","at":6}]}"""
        val (list, asked) = asking(200, body) { it.adminSounds() }
        assertEquals("GET /admin/sounds", asked.route())
        assertEquals("It may not speak in Lounge.", list.bot.line)
        assertEquals(listOf(VnAdminSound(id, "Horn", VnSoundEmoji("system", "bell", "1f514"), "u1", "Dave", 260, ok = false, at = 5)), list.sounds)
        assertEquals(listOf(VnSoundBlocked("u2", "bob", "Bob", 6)), list.blocked)
        val stop = asking(200, """{"ok":true,"userId":"u2"}""") { it.blockFromSounds("bob", true) }.second
        assertEquals("POST /admin/sounds/block", stop.route())
        assertEquals(json("""{"username":"bob","blocked":true}"""), json(stop.body))
        assertEquals("POST /admin/sounds/remove?id=$id", asking(200, """{"ok":true}""") { it.adminRemoveSound(id) }.second.route())
        val (check, checked) = asking(200, """{"ok":false,"line":"Offline."}""") { it.checkSoundBot() }
        assertEquals(VnSoundCheck(false, "Offline.") to "POST /admin/sounds/check", check to checked.route())
        assertEquals("POST /admin/sounds/restart", asking(200, """{"ok":true}""") { it.restartSounds() }.second.route())
    }
}
