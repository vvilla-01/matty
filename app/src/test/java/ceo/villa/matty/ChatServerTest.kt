package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.UserThread
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.OutboxStore
import ceo.villa.matty.data.repo.SendState
import ceo.villa.matty.data.repo.Timeline
import ceo.villa.matty.data.repo.UnreadThreads
import ceo.villa.matty.data.repo.threadsRead
import ceo.villa.matty.data.repo.unreadThreadsWith
import ceo.villa.matty.data.repo.withThreadOf
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.ui.chat.UP_TO_NOW
import ceo.villa.matty.ui.chat.buildRows
import ceo.villa.matty.ui.components.MenuSource
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** What the chat asks a server, and what it makes of the answers: sending, searching, unread marks, threads, a bot's menus. */
class ChatServerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** The answer to a request ("METHOD /path?query", body), or null for an empty one. */
    @Volatile private var answer: (String, String) -> Pair<Int, String>? = { _, _ -> null }

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val body = req.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
        val line = req.method + " " + req.url.toString().removePrefix("https://chat.example.test/api/v4")
        asked += "$line $body".trim()
        val (code, text) = answer(line, body) ?: (200 to "{}")
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("x")
            .body(text.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private object NoPrefs : SharedPreferences {
        override fun getAll(): Map<String, *> = emptyMap<String, Any>()
        override fun getString(key: String?, defValue: String?) = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = false
        override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private val store = OutboxStore(null, "s")
    private var waited: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) }

    private fun repo(): ChatRepository {
        val client = MattermostClient("https://chat.example.test", "token", http)
        val settings = AppSettings(object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs
        })
        val server = SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = "me", username = "me", sealedToken = "")
        return ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope, unsentStore = store, startWait = { waited(it) }).apply {
            teams.value = listOf(Team(id = "t1", name = "crew", displayName = "Crew"))
            currentTeamId.value = "t1"
            channels.value = listOf(
                Channel(id = "c1", teamId = "t1", type = "O", name = "off-topic", displayName = "Off-Topic"),
                Channel(id = "d1", teamId = "", type = "D", name = "bob__me"),
            ).associateBy { it.id }
            timelines.value = mapOf("c1" to Timeline(loaded = true))
        }
    }

    @After fun stop() = scope.cancel()

    private fun until(test: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!test()) { yield(); Thread.sleep(2) } } }

    private fun saved(id: String, body: String): String {
        val message = Regex("\"message\":\"([^\"]*)\"").find(body)?.groupValues?.get(1)
        val pending = Regex("\"pending_post_id\":\"([^\"]*)\"").find(body)?.groupValues?.get(1)
        return """{"id":"$id","channel_id":"c1","user_id":"me","message":"$message","pending_post_id":"$pending","create_at":9000000000000}"""
    }

    @Test fun aMessageEndsItsWritersTyping() {
        val repo = repo()
        fun typing(who: String, root: String = "") = repo.handle(WsEvent("typing", JsonObject(mapOf("user_id" to JsonPrimitive(who), "parent_id" to JsonPrimitive(root))), JsonObject(mapOf("channel_id" to JsonPrimitive("c1"))), 1))
        typing("bob"); typing("cy"); typing("bob", root = "r")
        repo.handle(event("posted", """{"id":"p","channel_id":"c1","user_id":"bob","create_at":1}"""))
        assertEquals("but not in the thread", mapOf("c1|" to setOf("cy"), "c1|r" to setOf("bob")), repo.typing.value.mapValues { it.value.keys })
        repo.handle(event("posted", """{"id":"q","channel_id":"c1","user_id":"cy","create_at":2}"""))
        repo.handle(event("posted", """{"id":"a","channel_id":"c1","root_id":"r","user_id":"bob","create_at":3}"""))
        assertTrue(repo.typing.value.isEmpty())
    }

    // ---- sending ----

    @Test fun aMessageThatFailedGoesAgainAsTheSameOneInItsPlace() {
        var down = true
        answer = { line, body -> if (line != "POST /posts") null else if (down) 502 to "<html>Bad gateway</html>" else 201 to saved("real", body) }
        val repo = repo()
        repo.sendMessage("c1", "", "hello", props = JsonObject(mapOf("k" to JsonPrimitive("v"))), files = listOf(FileInfo("f1", name = "a.png")))
        val id = repo.timelines.value["c1"]!!.order.single()
        until { repo.sendStates.value[id] == SendState.Waiting }
        assertEquals("hello", repo.posts.value[id]!!.message)
        assertEquals("the file shows meanwhile", listOf("a.png"), repo.posts.value[id]!!.metadata.files!!.map { it.name })
        down = false
        repo.retry(id)
        until { repo.timelines.value["c1"]!!.order == listOf("real") }
        val sent = asked.filter { it.startsWith("POST /posts ") }
        assertEquals(2, sent.size)
        assertEquals("the same id, props and files", sent[0], sent[1])
        assertTrue("\"props\":{\"k\":\"v\"}" in sent[0] && "\"file_ids\":[\"f1\"]" in sent[0] && "\"pending_post_id\":\"$id\"" in sent[0])
        assertTrue("it was looked for in between", asked.any { it.startsWith("GET /channels/c1/posts?since=") && "collapsedThreads=false" in it })
        assertNull(repo.sendStates.value[id])
        assertNull(repo.posts.value[id])
        assertEquals(0, repo.unsent.value.size)
    }

    @Test fun oneThatTheServerHadAllAlongIsNotPostedAgain() {
        var body = ""
        answer = { line, b ->
            when {
                line == "POST /posts" -> { body = b; 504 to "" }
                line.startsWith("GET /channels/c1/posts?since=") -> 200 to """{"order":["real"],"posts":{"real":${saved("real", body)}}}"""
                else -> null
            }
        }
        val repo = repo()
        repo.sendMessage("c1", "", "hello")
        val id = repo.unsent.value.single().id
        until { repo.sendStates.value[id] == SendState.Waiting }
        repo.retry(id)
        until { repo.timelines.value["c1"]!!.order == listOf("real") }
        assertEquals(1, asked.count { it.startsWith("POST /posts ") })
    }

    @Test fun twoMessagesOfTheSameMomentHaveTheirOwnIds() {
        answer = { line, _ -> if (line == "POST /posts") 502 to "" else null }
        val repo = repo()
        repeat(5) { repo.sendMessage("c1", "", "m$it") }
        assertEquals(5, repo.unsent.value.map { it.id }.toSet().size)
        assertEquals("newest first in the conversation", (4 downTo 0).map { "m$it" }, repo.timelines.value["c1"]!!.order.map { repo.posts.value[it]!!.message })
    }

    @Test fun deletingOneThatWaitsTakesItOutEverywhere() {
        answer = { line, _ -> if (line == "POST /posts") 502 to "" else null }
        val repo = repo()
        repo.sendMessage("c1", "", "hello")
        val id = repo.unsent.value.single().id
        until { repo.sendStates.value[id] == SendState.Waiting }
        repo.removeLocal(id)
        assertEquals(0, repo.unsent.value.size)
        assertEquals(emptyList<String>(), repo.timelines.value["c1"]!!.order)
        assertNull(repo.sendStates.value[id])
    }

    @Test fun whatTheServerRefusesSaysWhyAndStays() {
        answer = { line, _ -> if (line == "POST /posts") 403 to """{"id":"api.context.permissions.app_error","message":"You do not have the appropriate permissions.","status_code":403}""" else null }
        val repo = repo()
        repo.sendMessage("c1", "", "hello")
        until { repo.unsent.value.singleOrNull()?.held != null }
        assertEquals("You do not have the appropriate permissions.", repo.unsent.value.single().words)
        // Said a moment after the message is held.
        until { repo.sendStates.value[repo.unsent.value.single().id] == SendState.Failed }
    }

    @Test fun aCommandThatDidNotRunGoesBackIntoItsBox() {
        answer = { line, _ -> if (line == "POST /commands/execute") 404 to """{"id":"api.command.execute_command.not_found.app_error","message":"Command with a trigger of '/shrgu' not found.","status_code":404}""" else null }
        val repo = repo()
        val said = Collections.synchronizedList(ArrayList<String>())
        scope.launch { repo.notices.collect { said += it } }
        try {
            repo.sendMessage("c1", "r1", "/shrgu a long thought")
            until { said.isNotEmpty() }
            assertEquals("/shrgu a long thought", ceo.villa.matty.ui.chat.Drafts.map["c1|r1"])
            assertEquals(listOf("Couldn't run the command: Command with a trigger of '/shrgu' not found."), said.toList())
            assertEquals("it is no message that waits", 0, repo.unsent.value.size)
        } finally {
            ceo.villa.matty.ui.chat.Drafts.clear()
        }
    }

    @Test fun whatWaitsForAChannelGoesWithTheChannel() {
        answer = { line, _ -> if (line == "POST /posts") 403 to """{"id":"api.context.permissions.app_error","message":"No.","status_code":403}""" else null }
        val repo = repo()
        repo.sendMessage("c1", "", "hello")
        repo.sendMessage("d1", "", "to bob")
        until { repo.unsent.value.count { it.held != null } == 2 }
        runBlocking { repo.leaveChannel("c1") }
        val left = repo.unsent.value.single()
        assertEquals("nothing is counted as not sent to a channel that was left", "to bob", left.message)
        assertEquals(setOf(left.id), repo.sendStates.value.keys)
    }

    @Test fun aMessageThatGotThereAsItsChannelWasLeftIsNotTakenBack() {
        val onItsWay = java.util.concurrent.CountDownLatch(1)
        val left = java.util.concurrent.CountDownLatch(1)
        answer = { line, body -> if (line == "POST /posts") { onItsWay.countDown(); left.await(10, java.util.concurrent.TimeUnit.SECONDS); 201 to saved("real", body) } else null }
        val repo = repo()
        repo.sendMessage("c1", "", "bye all")
        assertTrue(onItsWay.await(10, java.util.concurrent.TimeUnit.SECONDS))
        runBlocking { repo.leaveChannel("c1") }
        left.countDown()
        // Long enough for the answer to be read, and for what it would set off.
        Thread.sleep(500)
        assertFalse(asked.any { it.startsWith("DELETE /posts/") })
    }

    // ---- searching ----

    private val found = """{"order":["p1","p2"],"posts":{"p1":{"id":"p1","channel_id":"d1","user_id":"bob","message":"tea"},"p2":{"id":"p2","channel_id":"c9","user_id":"bob","message":"tea"}}}"""

    @Test fun aSearchInOneConversationNamesItToTheServerAndShowsOnlyIt() = runBlocking {
        answer = { line, _ -> if (line.endsWith("/posts/search")) 200 to found else null }
        val repo = repo()
        val page = repo.searchPage("tea", 2, "d1")
        assertEquals(listOf("p1"), page.posts.map { it.id })
        assertEquals(false, page.last)
        val request = asked.single { "/posts/search" in it }
        assertTrue(request, request.startsWith("POST /teams/t1/posts/search ") && "\"terms\":\"in:bob__me tea\"" in request && "\"page\":2" in request)
        assertEquals("a conversation that is gone has nothing", true, repo.searchPage("tea", 0, "c404").last)
    }

    @Test fun anEmptyPageIsTheEndOfASearchAndOfTheMentions() = runBlocking {
        answer = { line, _ -> if (line.endsWith("/posts/search")) 200 to """{"order":[],"posts":{}}""" else null }
        val repo = repo()
        repo.me.value = ceo.villa.matty.data.api.User(id = "me", username = "alice")
        assertTrue(repo.searchPage("tea", 1).last)
        assertTrue(repo.recentMentions(3).last)
        assertTrue(asked.last().let { "\"page\":3" in it && "\"terms\":\"@alice\"" in it })
    }

    // ---- unread ----

    @Test fun markingAnOwnMessageUnreadPutsTheLineAboveIt() = runBlocking {
        answer = { line, _ -> if (line.endsWith("/channels/c1/members/me")) 200 to """{"channel_id":"c1","user_id":"me","last_viewed_at":1999}""" else null }
        val repo = repo()
        val bob = Post(id = "p1", createAt = 1_000, userId = "bob", channelId = "c1")
        val mine = Post(id = "p2", createAt = 2_000, userId = "me", channelId = "c1")
        val later = Post(id = "p3", createAt = 3_000, userId = "bob", channelId = "c1")
        repo.markUnread(mine)
        val t = repo.timelines.value["c1"]!!
        assertEquals("p2", t.unreadFrom)
        fun line(from: String?) = buildRows(listOf(later, mine, bob), t.lastViewedAt, "me", emptyMap(), false, from).filter { it.newDivider }.map { it.post.id }
        assertEquals(listOf("p2"), line(t.unreadFrom))
        assertEquals("without the mark it would stand above the next one by somebody else", listOf("p3"), line(null))
        assertEquals("a mark on a message that isn't loaded", listOf("p3"), line("p0"))
        val before = asked.size
        repo.markViewed("c1")
        assertEquals("looking at it doesn't read it again", before, asked.size)
    }

    private fun thread(id: String, channel: String, unread: Int = 1, following: Boolean = true) =
        UserThread(id = id, unreadReplies = unread, isFollowing = following, post = Post(id = id, channelId = channel))

    private fun event(name: String, post: String?, vararg data: Pair<String, String>) =
        WsEvent(name, JsonObject(data.associate { (k, v) -> k to JsonPrimitive(v) } + mapOf("post" to JsonPrimitive(post))), JsonObject(emptyMap()), 1)

    @Test fun theThreadOfAQuoteComesWholeAndOnce() {
        fun page(more: Boolean, vararg ids: String) = 200 to
            """{"has_next":$more,"order":[],"posts":{${ids.joinToString(",") { """"$it":{"id":"$it","channel_id":"c1","user_id":"bob","root_id":"${if (it == "r1") "" else "r1"}","create_at":${it.drop(1)},"update_at":5,"message":"words $it"}""" }}}}"""
        var down = 502
        lateinit var repo: ChatRepository
        answer = { line, _ -> when {
            "/posts/r1/thread" !in line -> null
            down > 0 -> down to "{}"
            "fromPost=p3" in line -> {
                // While the answer is on its way one is deleted and one changed.
                repo.removeLocal("p4")
                repo.posts.value += "p5" to Post(id = "p5", rootId = "r1", channelId = "c1", updateAt = 6, message = "changed")
                page(false, "r1", "p4", "p5", "p6")
            }
            else -> page(true, "r1", "p2", "p3")
        } }
        repo = repo()
        fun ask() = runBlocking { repo.askWholeThread("r1", "c1")?.join() }
        val loads = { asked.count { "/posts/r1/thread" in it }.also { asked.clear() } }
        val waits = ArrayList<Long>()
        waited = { waits += it }
        ask()
        assertTrue(repo.posts.value.isEmpty())
        assertTrue(repo.wholeThreads.value.isEmpty())
        assertEquals("tried again by itself, but not forever", 4 to listOf(2_000L, 4_000L, 8_000L), loads() to waits)
        waited = { down = 0 }
        ask(); ask()
        assertEquals(setOf("r1", "p2", "p3", "p5", "p6"), repo.posts.value.keys)
        assertEquals("changed", repo.posts.value["p5"]!!.message)
        assertEquals(setOf("r1"), repo.wholeThreads.value.keys)
        assertEquals("one that failed, then two pages, then none", 3, loads())
        // A thread that isn't to be had is not asked for again.
        repo = repo()
        down = 404
        ask(); ask()
        assertEquals(1, loads())
        // What came for a quote is no message of the channel's list, nor the thread as it is opened.
        assertTrue(repo.timelines.value["c1"]!!.order.isEmpty())
        assertTrue(repo.threadOrders.value.isEmpty())
    }

    @Test fun aThreadLongerThanIsAskedForIsNotTakenForWhole() {
        answer = { line, _ -> if ("/posts/r1/thread" !in line) null else (if ("fromPost" in line) "p3" else "p2").let { id ->
            200 to """{"has_next":true,"order":[],"posts":{"$id":{"id":"$id","channel_id":"c1","root_id":"r1","create_at":${id.drop(1)}}}}"""
        } }
        val repo = repo()
        repeat(2) { runBlocking { repo.askWholeThread("r1", "c1", max = 4, perPage = 2)?.join() } }
        assertEquals(setOf("p2", "p3"), repo.posts.value.keys)
        assertEquals(2, asked.count { "/posts/r1/thread" in it })
        assertTrue(repo.wholeThreads.value.isEmpty())
    }

    @Test fun withAPageComeTheWholeThreadsOfItsReplies() {
        answer = { line, _ -> if (!line.startsWith("GET /channels/c1/posts")) null else 200 to
            """{"order":["a","b"],"posts":{"a":{"id":"a","channel_id":"c1","root_id":"r1","create_at":9},"b":{"id":"b","channel_id":"c1","create_at":8},"r1":{"id":"r1","channel_id":"c1","create_at":1}}}""" }
        val repo = repo()
        repo.timelines.value = emptyMap()
        runBlocking { repo.openChannel("c1") }
        assertEquals(setOf("r1"), repo.wholeThreads.value.keys)
        assertEquals(listOf("a", "b"), repo.timelines.value["c1"]!!.order.take(2))
        assertNull(repo.askWholeThread("r1", "c1"))
    }

    @Test fun afterALostConnectionTheThreadsOfOtherChannelsAreNotWholeAnyMore() = runBlocking {
        waited = { }
        var since = 200
        fun page(id: String, channel: String) = """{"order":["$id"],"posts":{"$id":{"id":"$id","channel_id":"$channel","root_id":"r$id","create_at":9},"r$id":{"id":"r$id","channel_id":"$channel","create_at":1}}}"""
        answer = { line, _ -> when {
            "/posts?since=" in line -> since to """{"order":[],"posts":{}}"""
            line.startsWith("GET /channels/c1/posts") -> 200 to page("a", "c1")
            line.startsWith("GET /channels/d1/posts") -> 200 to page("b", "d1")
            else -> null
        } }
        val repo = repo()
        repo.timelines.value = emptyMap()
        repo.openChannel("d1")
        repo.openChannel("c1")
        assertEquals(setOf("ra", "rb"), repo.wholeThreads.value.keys)
        // What was missed in the open one comes with the answer to "what changed since?".
        repo.resync()
        assertEquals(setOf("ra"), repo.wholeThreads.value.keys)
        repo.openChannel("d1")
        assertEquals(setOf("ra", "rb"), repo.wholeThreads.value.keys)
        since = 502
        repo.resync()
        assertEquals("the open one is only up to then when that does not come", mapOf("rb" to 9L), repo.wholeThreads.value)
        assertEquals("nor is what begins in its list", mapOf("d1" to 9L), repo.gaps.value)
        // Once more: what came by itself meanwhile does not fill the hole.
        repo.posts.value += "late" to Post(id = "late", channelId = "d1", createAt = 20)
        repo.timelines.value += "d1" to repo.timelines.value["d1"]!!.let { it.copy(order = listOf("late") + it.order) }
        repo.resync()
        assertEquals(mapOf("d1" to 9L), repo.gaps.value)
        since = 200
        repo.resync()
        assertEquals(mapOf("rb" to UP_TO_NOW), repo.wholeThreads.value)
        assertEquals(emptyMap<String, Long>(), repo.gaps.value)
        repo.forgetConversation("d1")
        assertEquals("left", emptySet<String>(), repo.wholeThreads.value.keys)
    }

    @Test fun aThreadAskedForBeforeTheConnectionWasLostIsAskedForAgain() {
        lateinit var repo: ChatRepository
        var lost = true
        answer = { line, _ -> if ("/posts/r1/thread" !in line) null else {
            if (lost) { lost = false; runBlocking { repo.resync() } }
            200 to """{"has_next":false,"order":[],"posts":{"r1":{"id":"r1","channel_id":"d1","create_at":1}}}"""
        } }
        repo = repo()
        waited = { }
        runBlocking { repo.askWholeThread("r1", "c1")?.join() }
        assertEquals(2, asked.count { "/posts/r1/thread" in it })
        assertEquals(setOf("r1"), repo.wholeThreads.value.keys)
    }

    @Test fun whileTheTeamsAreReadAgainTheOpenConversationHasAGap() = runBlocking {
        waited = { }
        lateinit var repo: ChatRepository
        val seen = ArrayList<Long?>()
        answer = { line, _ -> when {
            "/users/me/teams" in line -> { seen += repo.gaps.value["c1"]; null }
            "/posts?since=" in line -> 200 to """{"order":[],"posts":{}}"""
            line.startsWith("GET /channels/c1/posts") -> 200 to """{"order":["a"],"posts":{"a":{"id":"a","channel_id":"c1","create_at":9}}}"""
            else -> null
        } }
        repo = repo()
        repo.timelines.value = emptyMap()
        repo.openChannel("c1")
        repo.resync()
        assertEquals(9L, seen.first())
        assertNull(repo.gaps.value["c1"])
    }

    @Test fun aThreadWantedAgainDuringItsLastTryIsAskedForAgain() {
        var loads = 0
        var down = true
        lateinit var repo: ChatRepository
        lateinit var during: () -> Unit
        answer = { line, _ -> if ("/posts/r1/thread" !in line) null else {
            if (++loads == 4) during()
            if (down) 502 to "{}" else 200 to """{"has_next":false,"order":[],"posts":{"r1":{"id":"r1","channel_id":"d1","create_at":1}}}"""
        } }
        waited = { }
        // A row asks once more when the connection is there again; or the connection was lost and all is forgotten.
        for (what in listOf<() -> Unit>({ assertNull(repo.askWholeThread("r1", "d1")) }, { runBlocking { repo.resync() } })) {
            loads = 0; down = true
            repo = repo()
            during = { what(); down = false }
            runBlocking { repo.askWholeThread("r1", "d1")?.join() }
            assertEquals(setOf("r1"), repo.wholeThreads.value.keys)
        }
    }

    @Test fun aPageThatHasAReplyButNotItsThreadSaysNothingOfTheThread() {
        answer = { line, _ -> if (!line.startsWith("GET /channels/c1/posts")) null else 200 to
            """{"order":["q"],"posts":{"q":{"id":"q","channel_id":"c1","root_id":"r1","create_at":90000}}}""" }
        val repo = repo()
        repo.timelines.value = emptyMap()
        repo.posts.value = listOf(Post(id = "r1", channelId = "c1", createAt = 1), Post(id = "a", rootId = "r1", channelId = "c1", createAt = 2)).associateBy { it.id }
        runBlocking { repo.openChannel("c1") }
        assertEquals(setOf("r1", "a", "q"), repo.posts.value.keys)
        assertTrue(repo.wholeThreads.value.isEmpty())
    }

    @Test fun whatIsDeletedWhileAPageIsOnItsWayStaysDeleted() {
        lateinit var repo: ChatRepository
        val gone = """{"id":"r1","channel_id":"c1","create_at":1}"""
        answer = { line, _ -> if (!line.startsWith("GET /channels/c1/posts")) null else {
            if ("before=" in line) repo.handle(event("post_deleted", gone))
            200 to if ("before=" in line) """{"order":["a","b","r1"],"posts":{"a":{"id":"a","channel_id":"c1","root_id":"r1","create_at":3},"b":{"id":"b","channel_id":"c1","create_at":2},"r1":$gone}}"""
            else """{"order":["z"],"posts":{"z":{"id":"z","channel_id":"c1","create_at":9}}}"""
        } }
        repo = repo()
        repo.timelines.value = emptyMap()
        runBlocking { repo.openChannel("c1") }
        repo.timelines.value += "c1" to repo.timelines.value["c1"]!!.copy(hasMoreOlder = true)
        runBlocking { repo.loadOlder("c1") }
        assertEquals(listOf("z", "b"), repo.timelines.value["c1"]!!.order)
        assertEquals(setOf("z", "b"), repo.posts.value.keys)
    }

    @Test fun anOlderVersionDoesNotReplaceANewerOne() {
        val repo = repo()
        fun post(text: String, at: Long) = """{"id":"p1","channel_id":"c1","user_id":"bob","create_at":10,"update_at":$at,"message":"$text"}"""
        repo.handle(event("post_edited", post("Freitag (Friday)", 12)))
        repo.handle(event("posted", post("Freitag", 10)))
        assertEquals("Freitag (Friday)", repo.posts.value["p1"]!!.message)
        assertEquals(listOf("p1"), repo.timelines.value["c1"]!!.order)
        // The reader's own, too.
        repo.sendMessage("c1", "", "Freitag")
        val pending = repo.timelines.value["c1"]!!.order.first()
        fun own(text: String, at: Long) = """{"id":"p2","channel_id":"c1","user_id":"me","pending_post_id":"$pending","create_at":20,"update_at":$at,"message":"$text"}"""
        repo.handle(event("post_edited", own("Freitag (Friday)", 22)))
        repo.handle(event("posted", own("Freitag", 20)))
        assertEquals("Freitag (Friday)", repo.posts.value["p2"]!!.message)
        assertEquals(listOf("p2", "p1"), repo.timelines.value["c1"]!!.order)
    }

    /** It never reached the list, and the answer to "what changed since?" fills the hole. */
    @Test fun aPageThatWasOnItsWayWhenTheConnectionWasLostIsFollowedByWhatChangedSince() = runBlocking {
        waited = { }
        lateinit var repo: ChatRepository
        var lose = true
        answer = { line, _ -> when {
            "/posts?since=" in line -> 200 to """{"order":["b"],"posts":{"b":{"id":"b","channel_id":"c1","create_at":12,"update_at":12}}}"""
            line.startsWith("GET /channels/c1/posts") -> {
                if (lose) { lose = false; runBlocking { repo.resync() } }
                200 to """{"order":["a"],"posts":{"a":{"id":"a","channel_id":"c1","create_at":9,"update_at":9}}}"""
            }
            else -> null
        } }
        repo = repo()
        repo.timelines.value = emptyMap()
        repo.openChannel("c1")
        assertEquals(listOf("b", "a"), repo.timelines.value["c1"]!!.order)
        assertEquals(emptyMap<String, Long>(), repo.gaps.value)
    }

    @Test fun anEmptyConversationIsReadAgainAfterALostConnection() = runBlocking {
        waited = { }
        answer = { line, _ -> if (!line.startsWith("GET /channels/d1/posts")) null else
            200 to """{"order":["a"],"posts":{"a":{"id":"a","channel_id":"d1","create_at":9,"update_at":9}}}""" }
        val repo = repo()
        repo.timelines.value = mapOf("d1" to Timeline(loaded = true))
        repo.openChannel("d1")
        repo.resync()
        assertEquals(listOf("a"), repo.timelines.value["d1"]!!.order)
        assertEquals(emptyMap<String, Long>(), repo.gaps.value)
        // Also when the next one comes before it is asked.
        val b = """{"id":"b","channel_id":"d1","create_at":12,"update_at":12}"""
        lateinit var other: ChatRepository
        answer = { line, _ -> when {
            line.startsWith("GET /users/me/teams") -> { if (other.gaps.value.isNotEmpty() && other.posts.value.isEmpty()) other.handle(event("posted", b)); null }
            "/posts?since=" in line -> 200 to """{"order":["b"],"posts":{"b":$b}}"""
            line.startsWith("GET /channels/d1/posts") -> 200 to """{"order":["b","a"],"posts":{"a":{"id":"a","channel_id":"d1","create_at":9,"update_at":9},"b":$b}}"""
            else -> null
        } }
        other = repo()
        other.timelines.value = mapOf("d1" to Timeline(loaded = true))
        other.openChannel("d1")
        other.resync()
        assertEquals(listOf("b", "a"), other.timelines.value["d1"]!!.order)
    }

    @Test fun aMessageThatIsBroughtBackBringsItsReplies() {
        fun thread(more: String = "") = """"r1":{"id":"r1","channel_id":"c1","create_at":1$more},"a":{"id":"a","channel_id":"c1","root_id":"r1","create_at":2$more}"""
        val gone = """"x":{"id":"x","channel_id":"c1","root_id":"r1","create_at":2,"delete_at":3},${thread(""","delete_at":4""")}"""
        answer = { line, _ -> when {
            "/posts/r1/thread" in line -> 200 to """{"has_next":false,"order":[],"posts":{${thread()}}}"""
            "/posts?since=" in line -> 200 to """{"order":[],"posts":{$gone}}"""
            else -> null
        } }
        // Told as it happened, by the answer to "what changed since?", or by both.
        for (told in listOf("1", "2", "12")) {
            val repo = repo()
            fun ask() { runBlocking { repo.askWholeThread("r1", "c1")?.join() } }
            ask()
            assertEquals(setOf("r1", "a"), repo.posts.value.keys)
            if ('1' in told) repo.handle(event("post_deleted", """{"id":"r1","channel_id":"c1","create_at":1}"""))
            if ('2' in told) runBlocking { repo.refreshChannel("c1", 1) }
            assertTrue(repo.posts.value.isEmpty())
            repo.handle(event("post_edited", """{"id":"r1","channel_id":"c1","create_at":1,"update_at":5}"""))
            assertTrue(repo.wholeThreads.value.isEmpty())
            ask()
            assertEquals(told, setOf("r1", "a"), repo.posts.value.keys)
        }
    }

    @Test fun aChannelTheReaderIsTakenOutOfAndGivenBackHasNoHole() {
        fun post(id: String, at: Long, more: String = "") = """"$id":{"id":"$id","channel_id":"c1","create_at":$at,"update_at":$at$more}"""
        var member = true
        answer = { line, _ -> when {
            "/teams/t1/channels" in line -> 200 to if (member) """[{"id":"c1","team_id":"t1","type":"O","name":"off-topic","display_name":"Off-Topic"}]""" else "[]"
            "/posts?since=" in line -> 200 to """{"order":["back","out"],"posts":{${post("back", 30)},${post("out", 20)},${post("a", 8, ""","delete_at":21""")}}}"""
            line.startsWith("GET /channels/c1/posts") -> 200 to """{"order":["b","a"],"posts":{${post("b", 9)},${post("a", 8)}}}"""
            else -> null
        } }
        for (front in listOf(true, false)) {
            member = true
            val repo = repo()
            repo.timelines.value = emptyMap()
            runBlocking { repo.openChannel("c1") }
            assertEquals(listOf("b", "a"), repo.timelines.value["c1"]!!.order)
            fun told(name: String, now: Boolean) { member = now; repo.handle(event(name, null, "user_id" to "me", "channel_id" to "c1")); until { ("c1" in repo.channels.value) == now } }
            told("user_removed", false)
            // As the screen does, unless Matty is in the background.
            if (front) repo.leaveActiveChannel()
            told("user_added", true)
            repo.handle(event("posted", """{"id":"back","channel_id":"c1","user_id":"bob","create_at":30,"update_at":30}"""))
            if (front) runBlocking { repo.openChannel("c1") }
            until { repo.timelines.value["c1"]!!.order == listOf("back", "out", "b") }
            until { repo.gaps.value.isEmpty() }
        }
    }

    @Test fun aChannelTheReaderWasTakenOutOfIsReadAnewAfterwards() {
        answer = { line, _ -> if ("/teams/t1/channels" in line) 200 to "[]" else null }
        // The open one stays, up to then: with Matty in the background nobody would ask for it again.
        val open = repo()
        open.posts.value = mapOf("a" to Post(id = "a", channelId = "c1", createAt = 9))
        open.timelines.value = mapOf("c1" to Timeline(order = listOf("a"), loaded = true))
        runBlocking { open.openChannel("c1") }
        open.handle(event("user_removed", null, "user_id" to "me", "channel_id" to "c1"))
        runBlocking { kotlinx.coroutines.withTimeoutOrNull(5_000) { while (open.gaps.value.isEmpty()) kotlinx.coroutines.delay(5) } }
        assertFalse("c1" in open.channels.value)
        assertEquals(listOf("a"), open.timelines.value["c1"]!!.order)
        assertEquals(mapOf("c1" to 9L), open.gaps.value)

        val repo = repo()
        repo.handle(event("user_removed", null, "user_id" to "me", "channel_id" to "c1"))
        runBlocking { kotlinx.coroutines.withTimeoutOrNull(5_000) { while ("c1" in repo.channels.value) kotlinx.coroutines.delay(5); while ("c1" in repo.timelines.value) kotlinx.coroutines.delay(5) } }
        assertFalse("c1" in repo.channels.value)
        assertFalse("c1" in repo.timelines.value)
    }

    @Test fun whatWasDeletedMeanwhileGoesWhenItsThreadComes() {
        fun said(id: String, at: Long, type: String = "") = id to Post(id = id, rootId = "r1", channelId = "c1", createAt = at, type = type)
        val answered = """"posts":{"r1":{"id":"r1","channel_id":"c1","create_at":1},"a":{"id":"a","channel_id":"c1","root_id":"r1","create_at":90000}}}"""
        answer = { line, _ -> when {
            line.startsWith("GET /channels/c1/posts") -> 200 to """{"order":["a"],$answered"""
            "/posts/r1/thread" in line -> 200 to """{"has_next":false,"order":[],$answered"""
            else -> null
        } }
        for (byPage in listOf(true, false)) {
            val repo = repo()
            repo.timelines.value = emptyMap()
            repo.posts.value = mapOf(
                said("gone", 5), said("me:7", 6), said("shown", 7, "system_ephemeral"), said("now", 89_000), said("later", 91_000),
                "other" to Post(id = "other", rootId = "r2", channelId = "c1", createAt = 5),
            )
            runBlocking { if (byPage) repo.openChannel("c1") else repo.askWholeThread("r1", "c1")?.join() }
            assertEquals(setOf("r1", "a", "me:7", "shown", "now", "later", "other"), repo.posts.value.keys)
            assertEquals(setOf("r1"), repo.wholeThreads.value.keys)
        }
    }

    @Test fun whatWasReadLeavesTheThreadsUnreadList() {
        val l = listOf(thread("a", "c1", 3), thread("b", "c2", 2), thread("c", "c1", 1))
        assertEquals(listOf(0, 2, 1), threadsRead(l, "a", "c1", 0, 0).map { it.unreadReplies })
        assertEquals("marked unread again", listOf(5, 2, 1), threadsRead(l, "a", "c1", 5, 1).map { it.unreadReplies })
        assertEquals("the whole channel", listOf(0, 2, 0), threadsRead(l, null, "c1", 0, 0).map { it.unreadReplies })
        assertEquals("the whole team", listOf(0, 0, 0), threadsRead(l, null, "", 0, 0).map { it.unreadReplies })
    }

    @Test fun aNewReplyBringsItsThreadToTheTopOfTheUnreadOnes() {
        val l = listOf(thread("a", "c1"), thread("b", "c1"))
        assertEquals(listOf("b", "a"), unreadThreadsWith(l, thread("b", "c1", 2)).map { it.id })
        assertEquals(listOf("c", "a", "b"), unreadThreadsWith(l, thread("c", "c1", 2)).map { it.id })
        assertEquals(listOf("a"), unreadThreadsWith(l, thread("b", "c1", 0)).map { it.id })
        assertEquals("no longer followed", listOf("a"), unreadThreadsWith(l, thread("b", "c1", 2, following = false)).map { it.id })
    }

    @Test fun theUnreadThreadsAreAskedForAndKeptApart() = runBlocking {
        answer = { line, _ -> if ("/threads?" in line) 200 to """{"total":1,"threads":[{"id":"r1","unread_replies":2,"is_following":true,"post":{"id":"r1","channel_id":"c1","user_id":"bob"}}]}""" else null }
        val repo = repo()
        repo.refreshUnreadThreads()
        assertTrue(asked.toString(), asked.any { "/users/me/teams/t1/threads?" in it && "unread=true" in it })
        assertEquals(listOf("r1"), repo.unreadThreads.value!!.threads.map { it.id })
        assertEquals("the badge's list is another", 0, repo.threads.value.size)
        repo.teams.value = emptyList()
        repo.currentTeamId.value = null
        repo.refreshUnreadThreads()
        assertEquals("in no team there are none, and that is an answer", UnreadThreads(null, emptyList()), repo.unreadThreads.value)
    }

    /** A list can't draw two of one id, so none gets them, whatever a server answers. */
    @Test fun whatAServerNamesTwiceStandsOnceInEachList() = runBlocking {
        fun post(id: String, at: Int, root: String = "") = """{"id":"$id","channel_id":"c1","user_id":"bob","root_id":"$root","create_at":$at}"""
        val page = """{"order":["o2","o2","n","o1","o1"],"posts":{"o2":${post("o2", 2)},"n":${post("n", 3)},"o1":${post("o1", 1)}}}"""
        answer = { line, _ ->
            when {
                "/channels/c1/posts?" in line || line.endsWith("/channels/c1/pinned") || "/posts/search" in line || "/posts/flagged" in line -> 200 to page
                // The same message under two names.
                "/posts/r/thread" in line -> 200 to """{"order":["r"],"posts":{"r":${post("r", 1)},"a":${post("a", 2, "r")},"b":${post("a", 2, "r")}}}"""
                "/threads?" in line -> 200 to """{"threads":[{"id":"r","post":${post("r", 1)}},{"id":"q","post":${post("q", 1)}},{"id":"r","post":${post("r", 1)}}]}"""
                else -> null
            }
        }
        val repo = repo()
        repo.posts.value = mapOf("n" to Post(id = "n", channelId = "c1", createAt = 3))
        repo.timelines.value = mapOf("c1" to Timeline(order = listOf("n"), loaded = true, hasMoreOlder = true))
        repo.loadOlder("c1", perPage = 5)
        assertEquals(listOf("n", "o2", "o1"), repo.timelines.value["c1"]!!.order)
        assertTrue("a page as long as was asked for has more behind it", repo.timelines.value["c1"]!!.hasMoreOlder)
        for (list in listOf(repo.pinnedPosts("c1"), repo.savedPosts(), repo.search("x"))) assertEquals(listOf("n", "o2", "o1"), list.map { it.id })

        repo.loadThread("r")
        assertEquals(listOf("r", "a"), repo.threadOrders.value["r"])
        assertNull("held under its own id", repo.posts.value["b"])
        repeat(2) { repo.handle(event("ephemeral_message", post("e", 4, "r"))) }
        assertEquals(listOf("r", "a", "e"), repo.threadOrders.value["r"])

        repo.refreshThreads()
        repo.refreshUnreadThreads()
        assertEquals(listOf("r", "q"), repo.threads.value.map { it.id })
        assertEquals(listOf("r", "q"), repo.unreadThreads.value!!.threads.map { it.id })
    }

    // ---- a bot's menus, and a page's preview ----

    @Test fun aMenuOfPeopleOrChannelsIsSearchedForOnTheServer() = runBlocking {
        assertEquals(MenuSource.People, MenuSource.of("users"))
        assertEquals(MenuSource.Channels, MenuSource.of("channels"))
        assertNull(MenuSource.of(""))
        assertNull(MenuSource.of("planets"))
        answer = { line, _ -> if ("/channels/autocomplete" in line) 200 to """[{"id":"c5","type":"O","name":"off","display_name":"Off"}]""" else null }
        val client = repo().client
        assertEquals(listOf("c5"), client.autocompleteChannels("t1", "off & on").map { it.id })
        assertEquals("GET /teams/t1/channels/autocomplete?name=off+%26+on", asked.last())
        client.doPostAction("p1", "../../x?y", "c5")
        assertEquals("POST /posts/p1/actions/..%2F..%2Fx%3Fy {\"selected_option\":\"c5\"}", asked.last())
    }

    @Test fun aListShowsWhatAnEmbedCodeStandsFor() {
        val code = "<iframe src=\"https://open.spotify.com/embed/album/4PTG3Z6ehGkBFwjybzWkR8\" width=\"100%\"></iframe>"
        assertEquals("Album on Spotify", ceo.villa.matty.ui.chat.plainPreview(Post(id = "p1", message = code), repo()))
        assertEquals("hello", ceo.villa.matty.ui.chat.plainPreview(Post(id = "p1", message = "hello"), repo()))
    }

    @Test fun aPreviewIsAskedOfTheServer() = runBlocking {
        answer = { line, _ -> if (line == "POST /opengraph") 200 to """{"title":"Summer"}""" else null }
        assertEquals("Summer", repo().client.openGraph("https://open.spotify.com/track/x").title)
        assertEquals("POST /opengraph {\"url\":\"https://open.spotify.com/track/x\"}", asked.last())
    }

    @Test fun whatWasSavedElsewhereIsKnownAsSaved() {
        answer = { line, _ -> if (line.startsWith("GET /users/me/posts/flagged")) 200 to """{"order":["p1"],"posts":{"p1":{"id":"p1","channel_id":"c1","user_id":"u","message":"keep","create_at":5}}}""" else null }
        val repo = repo()
        assertFalse(repo.isFlagged("p1"))
        assertEquals(listOf("p1"), runBlocking { repo.savedPosts() }.map { it.id })
        // Its menu then says "Remove from saved", and doing so asks for just that.
        assertTrue(repo.isFlagged("p1"))
        runBlocking { repo.toggleFlag("p1") }
        assertFalse(repo.isFlagged("p1"))
        assertTrue(asked.any { it.startsWith("POST /users/me/preferences/delete") && "p1" in it })
    }

    @Test fun aThreadKeepsItsFacesWhenItsMessageIsFoundOrEdited() = runBlocking {
        // A search, the lists of saved and pinned messages and an edit all bring the message without who replied and when.
        val slim = """{"id":"p1","channel_id":"c1","user_id":"u","message":"snacks","create_at":5,"update_at":9,"reply_count":3,"last_reply_at":0,"participants":null}"""
        answer = { line, _ ->
            when {
                line.startsWith("POST /teams/t1/posts/search") -> 200 to """{"order":["p1"],"posts":{"p1":$slim}}"""
                line.startsWith("PUT /posts/p1/patch") -> 200 to slim.replace("snacks", "drinks")
                else -> null
            }
        }
        val repo = repo()
        repo.posts.value = mapOf("p1" to Post(id = "p1", channelId = "c1", userId = "u", message = "old", replyCount = 2, lastReplyAt = 8, participants = listOf(User("a"), User("b")), isFollowing = false))
        fun held() = repo.posts.value.getValue("p1")
        fun told(words: String) {
            assertEquals(words, held().message)
            assertEquals("what it does say counts", 3, held().replyCount)
            assertEquals(listOf("a", "b"), held().participants.orEmpty().map { it.id })
            assertEquals(8L, held().lastReplyAt)
            assertEquals(false, held().isFollowing)
        }
        repo.search("snacks")
        told("snacks")
        repo.editPost("p1", "drinks")
        told("drinks")
        // The channel's own page says it all, and what it says stands.
        assertEquals(listOf("c"), withThreadOf(held(), Post(id = "p1", participants = listOf(User("c")), lastReplyAt = 12)).participants?.map { it.id })
        assertEquals(null, withThreadOf(null, Post(id = "p2")).participants)
    }
}
