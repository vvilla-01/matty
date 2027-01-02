package ceo.villa.matty

import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.PostMetadata
import ceo.villa.matty.data.api.Reaction
import ceo.villa.matty.data.repo.SendState
import ceo.villa.matty.plugins.villanet.*
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.profile.MentionBox
import ceo.villa.matty.ui.profile.mentionBox
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chat of a stream without a screen: how reads and events become one list, when there is a chat at all, and its routes. */
class StreamChatTest {
    private fun post(id: String, at: Long, message: String = id, updated: Long = at, user: String = "ana", key: String = "") =
        VnChatPost(id = id, createAt = at, updateAt = updated, userId = user, message = message, pendingPostId = key)

    private fun page(vararg posts: VnChatPost, room: String = "r1", moderate: Boolean = false) = VnStreamChat("h", room, moderate, posts = posts.toList())
    private fun talk(vararg posts: VnChatPost, room: String = "r1") = StreamTalk("h", room, loaded = true, posts = posts.toList())
    private val StreamTalk.ids get() = posts.map { it.id }

    // ---- one list ----

    @Test
    fun aReadIsTheWholeOfAShortChat() {
        val read = StreamTalk("h").withPage(page(post("b", 2), post("a", 1), moderate = true), Meanwhile())
        assertEquals("in the order they were written", listOf("a", "b"), read.ids)
        assertTrue(read.loaded && read.moderate)
        assertEquals("r1", read.room)
        assertEquals("deleted while nobody was told", listOf("b"), read.withPage(page(post("b", 2)), Meanwhile()).ids)
        assertEquals("another chat: the stream ended and began again", listOf("z"), read.withPage(page(post("z", 9), room = "r2"), Meanwhile()).ids)
    }

    @Test
    fun whatWasToldWhileAReadWasOutWins() {
        val gap = Meanwhile().apply { told += "c"; deleted += "a" }
        val read = talk(post("b", 2), post("c", 3)).withPage(page(post("a", 1), post("b", 2)), gap)
        assertEquals("the deleted one doesn't come back and the new one stays", listOf("b", "c"), read.ids)
        val edited = talk(post("b", 2, "new words", updated = 8)).withPage(page(post("b", 2, "old words")), Meanwhile())
        assertEquals("new words", edited.posts.single().message)
    }

    @Test
    fun olderThanAFullReadStays() {
        val latest = (1..CHAT_PAGE).map { post("n%03d".format(it), 1_000L + it) }.toTypedArray()
        val read = talk(post("old", 5)).withPage(page(*latest), Meanwhile())
        assertEquals(CHAT_PAGE + 1, read.posts.size)
        assertEquals("old", read.ids.first())
        // A read that isn't full is all there is.
        assertFalse("old" in talk(post("old", 5)).withPage(page(*latest.drop(1).toTypedArray()), Meanwhile()).ids)
        assertFalse("it may have been deleted without a word", "old" in talk(post("old", 5)).withPage(page(*latest), Meanwhile(), whole = true).ids)
        // Where messages go one by one: over by the server's times, or up to the one after it.
        for ((lasts, stays) in listOf(0L to true, 1_000L + CHAT_PAGE - 5 to false, 1_001L + CHAT_PAGE - 5 to true))
            assertEquals("$lasts", stays, "old" in talk(post("old", 5)).withPage(page(*latest).copy(lasts = lasts), Meanwhile()).ids)
        assertTrue("told of while that read was out", "old" in talk(post("old", 5)).withPage(page(*latest), Meanwhile().apply { told += "old" }, whole = true).ids)
    }

    @Test
    fun aLongEveningKeepsTheNewest() {
        var t = talk()
        repeat(CHAT_KEPT + 20) { t = t.withPost(post("p$it", it.toLong())) }
        assertEquals(CHAT_KEPT, t.posts.size)
        assertEquals("p20", t.ids.first())
        assertEquals("p${CHAT_KEPT + 19}", t.ids.last())
    }

    @Test
    fun anOlderLookAtAMessageChangesNothing() {
        val now = talk(post("a", 1, "edited", updated = 9))
        assertEquals("edited", now.withPost(post("a", 1, "first")).posts.single().message)
        assertEquals("again", now.withPost(post("a", 1, "again", updated = 10)).posts.single().message)
        assertEquals(emptyList<String>(), now.withoutPost("a").ids)
        assertEquals(listOf("a"), now.withPost(post("", 3)).ids)
        assertEquals("the list would have that row twice", listOf("a"), now.withPost(post("stream:k1", 3)).ids)
        assertEquals(listOf("a"), now.withPage(page(post("a", 1), post("stream:k1", 3)), Meanwhile()).ids)
    }

    @Test
    fun aMessageOfMineIsThereOnceHoweverItComes() {
        val waiting = talk(post("a", 1)).copy(waiting = listOf(ChatWaiting("k1", "hi", 50), ChatWaiting("k2", "there", 51, trouble = "No.")))
        assertEquals("below all, the newest first", listOf("stream:k2", "stream:k1", "a"), waiting.newestFirst("me").map { it.id })
        assertEquals(mapOf("stream:k1" to SendState.Sending, "stream:k2" to SendState.Failed), waiting.sending)
        val told = waiting.withPost(post("b", 2, "hi", user = "me", key = "k1"))
        assertEquals(listOf("stream:k2", "b", "a"), told.newestFirst("me").map { it.id })
        val read = waiting.withPage(page(post("a", 1), post("b", 2, "hi", user = "me", key = "k1")), Meanwhile())
        assertEquals(listOf("k2"), read.waiting.map { it.key })
    }

    @Test
    fun aReactionIsPutAndTakenBack() {
        val t = talk(post("a", 1).copy(metadata = PostMetadata(reactions = listOf(Reaction("bob", "", "tada", 3)))))
        assertFalse(t.reactedBy("a", "me", "tada"))
        val on = t.reacted("a", "me", "tada", on = true, at = 7)
        assertTrue(on.reactedBy("a", "me", "tada"))
        assertEquals("once, pressed twice", 2, on.reacted("a", "me", "tada", on = true, at = 8).posts.single().metadata.reactions!!.size)
        assertEquals(listOf("bob"), on.reacted("a", "me", "tada", on = false, at = 9).posts.single().metadata.reactions!!.map { it.userId })
    }

    @Test
    fun theLengthIsCountedAsPeopleCountIt() {
        assertNull(chatTooLong("🎉".repeat(CHAT_MOST)))
        assertEquals("A message here can have 4,000 characters. This one has 4,001.", chatTooLong("a".repeat(CHAT_MOST + 1)))
    }

    // ---- rows ----

    @Test
    fun anEmptyChatSaysWhenItIsDeleted() {
        assertEquals("Everybody who watches can read and write here. It's deleted when the stream ends.", chatHello(0))
        assertEquals("Everybody who watches can read and write here. Messages are deleted after 24 hours.", chatHello(86_400_000))
        assertEquals("read with the chat, and gone with the setting", listOf(5L, 0L), listOf(VnStreamChat("h", lasts = 5), VnStreamChat("h")).map { StreamTalk("h", lasts = 7).withPage(it, Meanwhile()).lasts })
    }

    @Test
    fun theDayIsNamedUnlessAllOfItIsOfToday() {
        val evening = java.time.LocalDate.of(2026, 9, 1).atTime(23, 50).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val one = chatRows(talk(post("a", evening), post("b", evening + 1_000)), "me", now = evening + 2_000)
        assertEquals(listOf("b", "a"), one.map { it.post.id })
        assertTrue(one.all { it.dayHeader == null })
        assertTrue("one after another by the same person", one.first().grouped)
        assertEquals(listOf(true, true), chatRows(talk(post("a", evening), post("b", evening + 3_600_000)), "me", now = evening + 3_600_000).map { it.dayHeader != null })
        assertEquals("yesterday's", listOf(false, true), chatRows(talk(post("a", evening), post("b", evening + 1_000)), "me", now = evening + 3_600_000).map { it.dayHeader != null })
        val unsent = talk(post("a", evening + 3_600_000)).copy(waiting = listOf(ChatWaiting("w", "unsent", evening)))
        assertEquals("one of yesterday that wasn't sent stands below", listOf("stream:w" to true, "a" to true), chatRows(unsent, "me", now = evening + 3_700_000).map { it.post.id to (it.dayHeader != null) })
        assertEquals("this phone's clock is behind", listOf(false), chatRows(talk(post("a", evening + 3_600_000)), "me", now = evening).map { it.dayHeader != null })
        assertEquals(emptyList<Any>(), chatRows(talk(), "me"))
    }

    // ---- where there is a chat ----

    private val stream = VnStream(handle = "h", userId = "ana", chat = true)

    @Test
    fun aStreamWithoutAChatSaysNothing() {
        fun place(s: VnStream, ended: Boolean = false, me: String = "me", mine: VnMeStreamChat? = VnMeStreamChat()) = chatPlace(s, ended, me, mine, switching = null, folded = false)
        assertEquals(ChatPlace(open = true, off = false, own = false), place(stream))
        assertNull(place(stream.copy(chat = false)))
        assertNull(place(stream, ended = true))
        assertNull("Twitch has its own", place(stream.copy(source = "twitch", chat = false), me = "ana"))
        assertNull("a server without chats says nothing of them to the streamer either", place(stream.copy(chat = false), me = "ana", mine = null))
        assertNull("nobody is signed in yet", place(stream.copy(chat = false, userId = ""), me = ""))
    }

    @Test
    fun theStreamerHasTheSwitchAndIsToldWhenItIsOff() {
        fun place(on: Boolean, switching: Boolean? = null, folded: Boolean = false) = chatPlace(stream.copy(chat = on), false, "ana", VnMeStreamChat(on), switching, folded)
        assertEquals(ChatPlace(open = true, off = false, own = true), place(on = true))
        assertEquals(ChatPlace(open = false, off = false, own = true), place(on = true, folded = true))
        assertEquals(ChatPlace(open = false, off = true, own = true), place(on = false))
        assertEquals("at once, before the server has answered", ChatPlace(open = false, off = true, own = true), place(on = true, switching = false))
        assertEquals("on its way: the switch is over, and the chat comes with the stream's own word", ChatPlace(open = false, off = false, own = true), place(on = false, switching = true))
    }

    // ---- the event ----

    @Test
    fun anEventIsAMessageOrADeletion() {
        val body = """{"id":"a","create_at":5,"update_at":5,"user_id":"ana","message":"hi","pending_post_id":"k1","who":"Ana","metadata":{}}"""
        val said = checkNotNull(chatNews(buildJsonObject { put("handle", "h"); put("room", "r1"); put("post", body) }))
        assertEquals("k1", said.post!!.pendingPostId)
        assertNull(said.deleted)
        val gone = checkNotNull(chatNews(buildJsonObject { put("handle", "h"); put("room", "r1"); put("deleted", "a") }))
        assertEquals("a", gone.deleted)
        assertNull(gone.post)
        for (odd in listOf(
            buildJsonObject { put("room", "r1"); put("post", body) },
            buildJsonObject { put("handle", "h"); put("post", body) },
            buildJsonObject { put("handle", "h"); put("room", "r1") },
            buildJsonObject { put("handle", "h"); put("room", "r1"); put("post", "{not json") },
            buildJsonObject { put("handle", "h"); put("room", "r1"); put("post", "{}") },
            buildJsonObject { put("handle", "h"); put("room", "r1"); put("post", "[".repeat(5_000)) },
        )) assertNull("$odd", chatNews(odd))
    }

    // ---- routes ----

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun FakePluginServer.Asked.route() = "$method ${target.removePrefix("/plugins/$VILLANET_ID/api/v1")}"
    private fun <T> asking(status: Int, body: String, work: suspend (VillaNetApi) -> T): Pair<T, FakePluginServer.Asked> =
        FakePluginServer { FakePluginServer.Answer(status, body) }.use { server ->
            runBlocking { work(VillaNetApi(server.client())) } to server.asked.single()
        }

    @Test
    fun theRoutesAreTheContracts() {
        val answer = """{"id":"a","create_at":5,"message":"![x](http://proxy/1)","message_source":"![x](http://far/1)","pending_post_id":"k1"}"""
        val (said, asked) = asking(201, answer) { it.sayInStreamChat("h", "hi **you**", "k1") }
        assertEquals("POST /stream-chat", asked.route())
        assertEquals(json("""{"handle":"h","message":"hi **you**","pending_post_id":"k1"}"""), json(asked.body))
        assertEquals("what its writer typed, to edit it", "![x](http://far/1)", said!!.typed)
        assertEquals("what is drawn", "![x](http://proxy/1)", said.post.message)
        val edit = asking(200, answer) { it.editInStreamChat("h", "a", "ho") }.second
        assertEquals("PUT /stream-chat" to json("""{"handle":"h","id":"a","message":"ho"}"""), edit.route() to json(edit.body))
        assertEquals("DELETE /stream-chat?handle=h&id=a", asking(200, """{"ok":true}""") { it.deleteInStreamChat("h", "a") }.second.route())
        val react = asking(200, answer) { it.reactInStreamChat("h", "a", "tada", false) }.second
        assertEquals("POST /stream-chat/reaction" to json("""{"handle":"h","id":"a","emoji_name":"tada","on":false}"""), react.route() to json(react.body))
        val switch = asking(200, """{"on":false}""") { it.streamChatOn(false) }.second
        assertEquals("PUT /me/stream-chat" to json("""{"on":false}"""), switch.route() to json(switch.body))
    }

    @Test
    fun aReadSaysWhichCopyIsHeld() {
        FakePluginServer { asked ->
            if (asked.header("If-None-Match") == "\"t1\"") FakePluginServer.Answer(304)
            else FakePluginServer.Answer(200, """{"handle":"h","room":"r1","moderate":true,"posts":[{"id":"a"}]}""", mapOf("ETag" to "\"t1\""))
        }.use { server ->
            val api = VillaNetApi(server.client())
            val first = runBlocking { api.streamChat("h", null) }
            assertNotNull(first)
            assertEquals(listOf("a"), first!!.value.posts.map { it.id })
            assertNull("nothing new", runBlocking { api.streamChat("h", first.tag) })
            assertEquals(listOf("GET /stream-chat?handle=h", "GET /stream-chat?handle=h"), server.asked.map { it.route() })
        }
    }

    // ---- its room ----

    /** What the chat itself has left, over its box, where it stands under the picture of a window [height] high under the panel's header. */
    private fun words(width: Int, height: Int, bar: Int): Float {
        val picture = pictureWidth(width.dp - 32.dp, height.dp, chat = true, typing = false, bar = bar.dp)
        val rest = height.dp - picture * (9f / 16f) - 64.dp
        return (rest - factsRoom(height.dp, rest, chat = true, bar = bar.dp) - 48.dp - 84.dp - bar.dp).value
    }

    @Test
    fun anOpenChatHasRoomInHalfASplitScreen() {
        // The upper half, and the lower one over a gesture bar and over three buttons.
        for (bar in listOf(0, 24, 48)) assertTrue("a message, with a bar of $bar: ${words(411, 374, bar)}", words(411, 374, bar) >= 40f)
        // Lower than this, the picture at its smallest and the box are all that fits.
        for (height in 340..900 step 7) for (bar in listOf(0, 24, 48)) assertTrue("$height high over $bar", words(411, height, bar) >= 0f)
        // On its side after full screen: the picture is beside it.
        for (bar in listOf(0, 24)) assertTrue((212.dp - factsRoom(276.dp, 212.dp, chat = true, bar = bar.dp) - 48.dp - 84.dp - bar.dp).value >= 48f)
    }

    @Test
    fun onAWholePhoneNothingGivesWay() {
        val column = 379.dp
        assertEquals("the picture is as wide as it was", column, pictureWidth(column, 800.dp, chat = true, typing = false, bar = 24.dp))
        assertEquals(column, pictureWidth(column, 800.dp, chat = false, typing = false, bar = 24.dp))
        assertTrue(factsRoom(800.dp, 520.dp, chat = true, bar = 24.dp) >= 200.dp)
        // Folded away, what is said of the stream has the room that it had.
        assertEquals(96.dp, factsRoom(374.dp, 120.dp, chat = false, bar = 24.dp))
        assertEquals("and the picture too", 338f, pictureWidth(column, 374.dp, chat = false, typing = false, bar = 24.dp).value, 1f)
        assertEquals("never smaller than can be made out", 160.dp, pictureWidth(column, 200.dp, chat = true, typing = false, bar = 48.dp))
    }

    // ---- Mention on a profile over it ----

    @Test
    fun aMentionGoesIntoTheBoxInView() {
        val stream = chatDraft("h") + "|"
        fun box(top: Route?, chat: String? = stream) = mentionBox(top, "general", threadsChannel = { if (it == "root") "town" else null }, panelsBox = { if (it == "ceo.villa.matty") chat else null })
        assertEquals("the chat of the stream that is watched", MentionBox(stream, inView = true), box(Route.Plugin("ceo.villa.matty")))
        assertEquals("folded away, or another tab", MentionBox("general|", inView = false), box(Route.Plugin("ceo.villa.matty"), chat = null))
        assertEquals("another plugin's panel", MentionBox("general|", inView = false), box(Route.Plugin("other")))
        assertEquals("a thread over the panel", MentionBox("town|root", inView = true), box(Route.Thread("root")))
        assertNull("one that isn't here any more", box(Route.Thread("gone")))
        assertEquals("no page, or one that covers the chat", MentionBox("general|", inView = false), box(null))
    }
}
