package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.ChannelUnread
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What counts as read, here and on another device, and what is asked of the server for it. */
class ReadMarksTest {
    private var answer: (Asked) -> Reply? = { null }
    private val server = FakeMattermost { a -> answer(a) ?: if ("/teams/" in a.path) ok("[]") else null }
    private val repo = server.repo

    @After fun stop() = server.close()

    private val read = ChannelUnread(false, 0, false)
    private val unread = ChannelUnread(true, 2, false)

    /** Two teams and a direct message; twelve messages in each conversation, the newest at 100, one of them read and two with the reader's name. */
    private fun twoTeams() {
        repo.teams.value = listOf(Team(id = "t1"), Team(id = "t2"))
        repo.currentTeamId.value = "t1"
        repo.channels.value = (listOf("c" to "t1", "d" to "") + (1..30).map { "c$it" to "t2" }).associate { (id, team) ->
            id to Channel(id = id, teamId = team, type = if (team.isEmpty()) "D" else "O", lastPostAt = 100, totalMsgCount = 12, totalMsgCountRoot = 11)
        }
        repo.members.value = repo.channels.value.mapValues { (id, _) -> ChannelMember(channelId = id, userId = "u-me", msgCount = 1, msgCountRoot = 1, mentionCount = 2, mentionCountRoot = 2, lastViewedAt = 50) }
    }

    private fun viewed(vararg times: Pair<String, Long>) = repo.handle(WsEvent("multiple_channels_viewed",
        buildJsonObject { put("channel_times", JsonObject(times.associate { (id, at) -> id to JsonPrimitive(at) })) }, buildJsonObject { put("user_id", "u-me") }, 1))

    private fun mark(id: String) = repo.unreadOf(repo.channels.value.getValue(id))
    private fun teamsAsked() = server.asked.toList().mapNotNull { Regex("^/users/me/teams/(t\\d)/channels$").find(it.path)?.groupValues?.get(1) }.sorted()

    private fun posted(id: String, channel: String, at: Long, root: String = "", from: String = "u-bob") = repo.handle(WsEvent("posted", buildJsonObject {
        put("post", MattermostJson.encodeToString(Post.serializer(), Post(id = id, channelId = channel, rootId = root, userId = from, message = "a", createAt = at)))
        put("channel_type", "O")
    }, buildJsonObject { put("channel_id", channel) }, 1))

    private fun until(what: String, test: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!test()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) }
    }

    // ---- conversations ----

    @Test(timeout = 60_000) fun aConversationReadUpToItsNewestMessageAsksForNothing() {
        twoTeams()
        viewed("c" to 100)
        assertEquals(read, mark("c"))
        assertEquals("up to then, by the server's time", 100L, repo.members.value["c"]!!.lastViewedAt)
        viewed("d" to 100)
        assertEquals("a direct message belongs to no team", read, mark("d"))
        // The server read further than the newest message held here (a join, which the list leaves out of its time).
        viewed("c1" to 110)
        assertEquals(read, mark("c1"))
        assertEquals(unread, mark("c2"))
        Thread.sleep(200)
        assertEquals(emptyList<Asked>(), server.asked.toList())
    }

    @Test(timeout = 60_000) fun aNewerMessageThanWhatWasReadAsksItsTeamAlone() {
        twoTeams()
        val looked = CountDownLatch(1)
        answer = { looked.await(5, TimeUnit.SECONDS); null }
        viewed("c" to 90)
        assertEquals("until the server says how much is left", unread, mark("c"))
        looked.countDown()
        until("its team is read") { teamsAsked().isNotEmpty() }
        Thread.sleep(200)
        assertEquals(listOf("t1"), teamsAsked())
    }

    @Test(timeout = 60_000) fun withoutTimesOrWithAConversationNobodyKnowsEachTeamIsAsked() {
        twoTeams()
        repo.handle(WsEvent("multiple_channels_viewed", JsonObject(emptyMap()), buildJsonObject { put("user_id", "u-me") }, 1))
        until("each team is read") { teamsAsked() == listOf("t1", "t2") }
        Thread.sleep(READ_AGAIN)
        server.asked.clear()
        viewed("new" to 5)
        until("each team is read for one that isn't in the list") { teamsAsked() == listOf("t1", "t2") }
        Thread.sleep(READ_AGAIN)
        server.asked.clear()
        // In the list, but not with how far it is read.
        twoTeams()
        repo.members.value -= "c"
        viewed("c" to 100)
        until("its team is read") { teamsAsked().isNotEmpty() }
        Thread.sleep(200)
        assertEquals(listOf("t1"), teamsAsked())
    }

    @Test(timeout = 60_000) fun aWholeTeamReadElsewhereIsOneChangeForTheSidebar() {
        twoTeams()
        var changes = 0
        server.scope.launch { repo.members.drop(1).collect { changes++ } }
        viewed(*(1..30).map { "c$it" to 100L }.toTypedArray())
        assertEquals(1, changes)
        assertTrue((1..30).all { mark("c$it") == read })
        assertEquals(unread, mark("c"))
        assertEquals(emptyList<Asked>(), server.asked.toList())
    }

    @Test(timeout = 60_000) fun aTeamReadAgainMeanwhileDoesNotPutItBack() {
        twoTeams()
        var asked = 0
        answer = { a ->
            when {
                a.path.endsWith("/teams/t1/channels") -> ok(MattermostJson.encodeToString(ListSerializer(Channel.serializer()), listOf(repo.channels.value.getValue("c"))))
                a.path.endsWith("/teams/t1/channels/members") -> {
                    val before = repo.members.value.getValue("c")
                    // Read on the computer, while this answer is still on its way.
                    if (++asked == 1) viewed("c" to 100)
                    ok(MattermostJson.encodeToString(ListSerializer(ChannelMember.serializer()), listOf(if (asked == 1) before else repo.members.value.getValue("c"))))
                }
                else -> null
            }
        }
        viewed("c" to 90)
        until("its team is read") { asked > 0 }
        Thread.sleep(300)
        assertEquals(read, mark("c"))
    }

    @Test(timeout = 60_000) fun aMessageSeenIsReadUpToItsOwnTime() {
        twoTeams()
        repo.activeChannelId.value = "c"
        posted("p", "c", at = 200)
        until("the server is told") { server.asked.any { it.path == "/channels/members/me/view" } }
        until("read here") { mark("c") == read }
        assertEquals(200L, repo.members.value["c"]!!.lastViewedAt)
        viewed("c" to 200)
        Thread.sleep(200)
        assertEquals("nothing is read again for it", emptyList<String>(), teamsAsked())
    }

    @Test(timeout = 60_000) fun aMessageThatComesWhileTheOneBeforeIsMarkedReadStaysUnreadOnceTheConversationIsLeft() {
        twoTeams()
        answer = { a ->
            if (a.path == "/channels/members/me/view") { repo.activeChannelId.value = null; posted("p2", "c", at = 300) }
            null
        }
        repo.activeChannelId.value = "c"
        posted("p1", "c", at = 200)
        until("the second one came") { "p2" in repo.posts.value }
        Thread.sleep(300)
        assertTrue(mark("c").unread)
    }

    // ---- threads ----

    /** A thread of "c", with the reader's message and one reply, as it is opened. */
    private fun openThread(onTop: Boolean = true) {
        twoTeams()
        repo.config.value = mapOf("CollapsedThreads" to "always_on")
        answer = { a -> if (a.path != "/posts/r/thread") null else ok("""{"order":["r","a"],"posts":{"r":{"id":"r","channel_id":"c","user_id":"u-me","create_at":1000},"a":{"id":"a","channel_id":"c","root_id":"r","user_id":"u-bob","create_at":1100}}}""") }
        repo.threadOnTop("r", onTop)
        runBlocking { repo.loadThread("r") }
        until("marked read as it opens") { threadReads().isNotEmpty() }
        assertEquals("one after the newest reply, by the server's time", listOf(1101L), threadReads())
        server.asked.clear()
    }

    private fun threadReads() = server.asked.toList().mapNotNull { Regex("^/users/u-me/teams/t1/threads/r/read/(\\d+)$").find(it.path)?.groupValues?.get(1)?.toLong() }

    @Test(timeout = 60_000) fun repliesInTheThreadOnScreenAreReadAsTheyCome() {
        openThread()
        posted("b", "c", at = 1200, root = "r")
        posted("b2", "c", at = 1300, root = "r")
        posted("b3", "c", at = 1400, root = "r")
        until("the server is told") { threadReads().isNotEmpty() }
        Thread.sleep(500)
        assertEquals("once for all of them", listOf(1401L), threadReads())
    }

    @Test(timeout = 60_000) fun repliesInAThreadOutOfSightStayUnreadUntilItIsSeen() {
        openThread()
        server.connected()
        repo.threadOnTop("r", false)
        posted("b", "c", at = 1200, root = "r")
        repo.threadOnTop("r", true)
        repo.appInForeground = false
        posted("b2", "c", at = 1300, root = "r")
        repo.appInForeground = true
        posted("other", "c", at = 1350, root = "r2")
        repo.threadOnTop("r", false)
        repo.threadOnTop("another", false)
        Thread.sleep(500)
        assertEquals("the first as the thread was on top again", listOf(1301L), threadReads())
        server.asked.clear()
        posted("b3", "c", at = 1400, root = "r")
        Thread.sleep(500)
        assertEquals(emptyList<Long>(), threadReads())
        repo.threadOnTop("r", true)
        until("seen") { threadReads() == listOf(1401L) }
    }

    /** A time before what another device has read since would take that back. */
    @Test(timeout = 60_000) fun comingBackToAThreadTellsTheServerOnlyOfSomethingNewer() {
        openThread()
        server.connected()
        fun away(meanwhile: () -> Unit = {}) { repo.appInForeground = false; meanwhile(); repo.appInForeground = true; repo.seeThread() }
        away()
        // Something lay over it.
        repo.threadOnTop("r", false)
        repo.threadOnTop("r", true)
        Thread.sleep(500)
        assertEquals("it was told so before", emptyList<Long>(), threadReads())
        away { posted("b", "c", at = 1200, root = "r") }
        until("one that came meanwhile is read") { threadReads() == listOf(1201L) }
        // The connection ended after one more; what came since isn't known here.
        away { posted("b2", "c", at = 1300, root = "r"); server.connected(false) }
        Thread.sleep(500)
        assertEquals("not before it is back", listOf(1201L), threadReads())
        server.connected()
        repo.seeThread()
        until("back") { threadReads() == listOf(1201L, 1301L) }
    }

    @Test(timeout = 60_000) fun aThreadMarkedUnreadByHandStaysSoUntilItIsOpenedAgain() {
        openThread()
        runBlocking { repo.markUnread(repo.posts.value.getValue("a")) }
        posted("b", "c", at = 1200, root = "r")
        Thread.sleep(500)
        assertEquals(emptyList<Long>(), threadReads())
        runBlocking { repo.loadThread("r") }
        until("opened again") { threadReads().size == 1 }
        // Written in, it counts as read again too.
        runBlocking { repo.markUnread(repo.posts.value.getValue("a")) }
        posted("mine", "c", at = 1500, root = "r", from = "u-me")
        posted("c", "c", at = 1600, root = "r")
        until("written in") { threadReads().lastOrNull() == 1601L }
    }

    @Test(timeout = 60_000) fun aThreadStillOnItsWayIsMarkedReadOnceItIsHere() {
        twoTeams()
        repo.config.value = mapOf("CollapsedThreads" to "always_on")
        answer = { a -> if (a.path != "/posts/r/thread") null else ok("""{"order":["r","b"],"posts":{"r":{"id":"r","channel_id":"c","create_at":1000},"b":{"id":"b","channel_id":"c","root_id":"r","create_at":1200}}}""") }
        repo.threadOnTop("r", true)
        posted("b", "c", at = 1200, root = "r")
        Thread.sleep(500)
        assertEquals(emptyList<Long>(), threadReads())
        runBlocking { repo.loadThread("r") }
        until("here") { threadReads() == listOf(1201L) }
    }

    /** Only the page on top, in front of the person, counts; back in front, what came meanwhile does. */
    @Test fun theThreadsPageSaysWhetherItIsOnTop() {
        fun source(path: String) = File("src/main/java/ceo/villa/matty/$path").readText()
        val page = source("ui/chat/ThreadScreen.kt").substringAfter("fun ThreadScreen(")
        assertTrue("val onTop = nav.top == Route.Thread(rootId)" in page && "repo.threadOnTop(rootId, onTop)" in page && "onDispose { repo.threadOnTop(rootId, false) }" in page)
        assertTrue("repo.seeThread()" in source("MattyApp.kt").substringAfter("repo.readingChannel?.let"))
        assertTrue("and once the connection is back", "SocketState.Connected) { outbox.wake(); seeThread() }" in source("data/repo/ChatRepository.kt"))
        assertFalse("the phone's clock says nothing of what was read", "client.markThreadRead(myId, teamId, rootId)" in source("data/repo/ChatRepository.kt"))
    }

    private companion object {
        /** A little longer than the wait between two reads that events ask for. */
        const val READ_AGAIN = 1_200L
    }
}
