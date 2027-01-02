package ceo.villa.matty

import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a fresh connection asks for, since nothing that happened meanwhile is told again: the open
 * conversation's messages and the open thread's, who is online, what people changed of themselves, new emoji. And who is
 * online while it stays.
 */
class BackOnlineTest {
    private var answer: (Asked) -> Reply? = { null }
    private val server = FakeMattermost(startWait = { }) { a ->
        answer(a) ?: when {
            a.path == "/users/me/teams" -> ok("""[{"id":"t1","name":"t1","display_name":"T"}]""")
            a.path == "/users/me/teams/t1/channels" -> ok("""[{"id":"c","team_id":"t1","type":"O","name":"c","display_name":"C"}]""")
            "/teams/" in a.path || a.path == "/emoji" -> ok("[]")
            else -> null
        }
    }
    private val repo = server.repo

    init {
        repo.teams.value = listOf(Team(id = "t1"))
        repo.channels.value = mapOf("c" to Channel(id = "c", teamId = "t1", type = "O"))
    }

    @After fun stop() = server.close()

    private fun until(what: String, test: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!test()) { assertTrue(what, System.nanoTime() < end); Thread.sleep(5) }
    }

    private fun told(name: String, data: JsonObject) = repo.handle(WsEvent(name, data, JsonObject(emptyMap()), 1))
    private fun posted(id: String, at: Long, root: String = "") = told("posted", buildJsonObject {
        put("channel_type", "O"); put("post", """{"id":"$id","channel_id":"c","root_id":"$root","user_id":"bob","create_at":$at,"update_at":$at,"message":"$id"}""")
    })

    // ---- the open conversation ----

    private fun page(vararg posts: Pair<String, Long>) = ok(posts.sortedByDescending { it.second }.let { l ->
        """{"order":[${l.joinToString(",") { "\"${it.first}\"" }}],"posts":{${l.joinToString(",") { (id, at) -> "\"$id\":{\"id\":\"$id\",\"channel_id\":\"c\",\"create_at\":$at,\"update_at\":$at}" }}}}"""
    })

    /** "c" open with one message, or none; "m" is written while the connection is away, and the first [lost] answers about it don't come. */
    private fun missedOne(lost: Int, empty: Boolean = false) {
        var left = 0
        answer = { a ->
            when {
                a.path != "/channels/c/posts" -> null
                left > 0 -> { left--; refused(502, "Bad gateway") }
                "since=" in a.query -> page("m" to 12L)
                server.asked.count { it.path == "/channels/c/posts" } == 1 -> if (empty) page() else page("a" to 9L)
                else -> page("m" to 12L, "a" to 9L)
            }
        }
        runBlocking { repo.openChannel("c") }
        assertEquals(if (empty) emptyList() else listOf("a"), order())
        left = lost
        runBlocking { repo.resync() }
    }

    private fun order() = repo.timelines.value.getValue("c").order

    @Test(timeout = 60_000) fun theOpenConversationIsAskedForBeforeAnythingElse() {
        var held: List<String>? = null
        answer = { a ->
            when {
                a.path == "/users/me/teams" -> { until("there while the teams are still to come") { "m" in order() }; held = order(); null }
                a.path != "/channels/c/posts" -> null
                "since=" in a.query -> page("m" to 12L)
                else -> page("a" to 9L)
            }
        }
        runBlocking { repo.openChannel("c"); repo.resync() }
        assertEquals(listOf("m", "a"), held)
        assertEquals("asked once", 1, server.asked.count { "since=" in it.query })
    }

    @Test(timeout = 60_000) fun oneLostAnswerIsAskedForAgainAtOnce() {
        missedOne(lost = 1)
        assertEquals(listOf("m", "a"), order())
        assertNull(repo.gaps.value["c"])
    }

    @Test(timeout = 60_000) fun theMissedMessagesAreAskedForUntilTheyCome() {
        missedOne(lost = 2)
        posted("n", 20)
        assertEquals("one that comes meanwhile", listOf("n", "a"), order())
        until("asked for again by itself") { "m" in order() }
        assertEquals(listOf("n", "m", "a"), order())
        until("whole again") { repo.gaps.value["c"] == null }
    }

    @Test(timeout = 60_000) fun aConversationThatWasEmptyIsAskedForUntilItComes() {
        missedOne(lost = 1, empty = true)
        posted("n", 20)
        assertEquals(listOf("n"), order())
        until("asked for again by itself") { "m" in order() }
        assertTrue(order().containsAll(listOf("m", "a")))
    }

    @Test(timeout = 60_000) fun onceTheConversationIsLeftNothingMoreIsAskedForIt() {
        missedOne(lost = 2)
        repo.activeChannelId.value = null
        val asked = server.asked.count { it.path == "/channels/c/posts" }
        Thread.sleep(3_500)
        assertEquals(asked, server.asked.count { it.path == "/channels/c/posts" })
        runBlocking { repo.openChannel("c") }
        until("opened again") { "m" in order() }
    }

    @Test(timeout = 60_000) fun threadsFoldedOrNotElsewhereAndOnePageLostStillBringsTheConversation() {
        repo.config.value = mapOf("CollapsedThreads" to "default_on")
        var lost = 0
        answer = { a ->
            when {
                a.path == "/users/me/preferences" -> ok("""[{"user_id":"u-me","category":"display_settings","name":"collapsed_reply_threads","value":"off"}]""")
                a.path != "/channels/c/posts" -> null
                "since=" in a.query -> page("m" to 12L)
                lost > 0 -> { lost--; refused(502, "Bad gateway") }
                else -> page("m" to 12L, "a" to 9L)
            }
        }
        runBlocking { repo.openChannel("c") }
        lost = 1
        runBlocking { repo.resync() }
        until("there, as the other kind of list") { repo.timelines.value["c"]?.loaded == true }
        assertEquals(listOf("m", "a"), order())
    }

    @Test(timeout = 60_000) fun aConversationThatNeverCameIsAskedForUntilItDoes() {
        var lost = 2
        answer = { a ->
            when {
                a.path != "/channels/c/posts" -> null
                lost > 0 -> { lost--; refused(502, "Bad gateway") }
                "since=" in a.query -> page("n" to 20L)
                else -> page("n" to 20L, "m" to 12L, "a" to 9L)
            }
        }
        runBlocking { repo.openChannel("c") }
        posted("n", 20)
        runBlocking { repo.resync() }
        assertEquals("both answers lost", 0, lost)
        until("asked for again by itself") { repo.timelines.value["c"]?.loaded == true }
        assertEquals(listOf("n", "m", "a"), order())
    }

    // ---- the open thread ----

    private val replies = ArrayList<Pair<String, Long>>()
    private var threadAnswer: (Asked) -> Reply? = { null }

    /** The thread of "r", with "a" in it, open on top and read; then the connection goes. What [replies] has more is written meanwhile. */
    private fun openThread() {
        repo.config.value = mapOf("CollapsedThreads" to "always_on")
        repo.currentTeamId.value = "t1"
        replies += listOf("r" to 1000L, "a" to 1100L)
        answer = { a -> if (a.path != "/posts/r/thread") null else threadAnswer(a) ?: thread(replies) }
        server.connected()
        repo.threadOnTop("r", true)
        runBlocking { repo.loadThread("r") }
        until("marked read as it opens") { threadReads() == listOf(1101L) }
        server.asked.clear()
        server.connected(false)
    }

    private fun thread(posts: List<Pair<String, Long>>, more: Boolean = false) = ok("""{"has_next":$more,"order":[],"posts":{${
        posts.joinToString(",") { (id, at) -> """"$id":{"id":"$id","channel_id":"c","user_id":"bob","root_id":"${if (id == "r") "" else "r"}","create_at":$at}""" }}}}""")

    private fun threadReads() = server.asked.toList().mapNotNull { Regex("^/users/u-me/teams/t1/threads/r/read/(\\d+)$").find(it.path)?.groupValues?.get(1)?.toLong() }
    private fun threadAsked() = server.asked.count { it.path == "/posts/r/thread" }
    private fun inThread() = repo.threadOrders.value["r"]

    private fun backOnline() { server.connected(); runBlocking { repo.resync() } }

    @Test(timeout = 60_000) fun repliesMissedInTheOpenThreadAreThereBeforeItCountsAsRead() {
        openThread()
        replies += "missed" to 1200L
        backOnline()
        until("there") { inThread() == listOf("r", "a", "missed") }
        until("and read") { threadReads() == listOf(1201L) }
        posted("live", 1300, root = "r")
        until("as the next one is") { threadReads() == listOf(1201L, 1301L) }
        assertEquals(listOf("r", "a", "missed", "live"), inThread())
        assertEquals("asked once", 1, threadAsked())
    }

    @Test(timeout = 60_000) fun untilTheMissedRepliesComeNothingOfTheThreadCountsAsRead() {
        openThread()
        var lost = 1
        threadAnswer = { if (lost-- > 0) refused(502, "Bad gateway") else null }
        replies += "missed" to 1200L
        backOnline()
        replies += "live" to 1300L
        posted("live", 1300, root = "r")
        Thread.sleep(500)
        assertEquals(listOf("r", "a", "live"), inThread())
        assertEquals(emptyList<Long>(), threadReads())
        until("asked for again by itself") { inThread() == listOf("r", "a", "missed", "live") }
        until("read up to the newest") { threadReads() == listOf(1301L) }
    }

    @Test(timeout = 60_000) fun aReplyThatComesWhileTheThreadIsReadAgainStaysInIt() {
        openThread()
        threadAnswer = {
            val before = thread(replies + ("missed" to 1200L) + ("gone" to 1250L))
            posted("live", 1300, root = "r")
            told("ephemeral_message", buildJsonObject { put("post", """{"id":"only-me","channel_id":"c","root_id":"r","create_at":1350,"message":"x"}""") })
            told("post_deleted", buildJsonObject { put("post", """{"id":"gone","channel_id":"c","root_id":"r","create_at":1250}""") })
            before
        }
        backOnline()
        until("read up to the newest") { threadReads().isNotEmpty() }
        assertEquals(listOf("r", "a", "missed", "live", "only-me"), inThread())
        assertEquals(listOf(1351L), threadReads())
        // Away once more: what only the reader was shown is in no answer.
        threadAnswer = { null }
        replies += listOf("missed" to 1200L, "later" to 1400L)
        backOnline()
        until("there") { "later" in inThread().orEmpty() }
        assertEquals("one deleted meanwhile is gone", listOf("r", "a", "missed", "only-me", "later"), inThread())
    }

    @Test(timeout = 60_000) fun aLongThreadIsReadOnToWhatWasMissed() {
        openThread()
        posted("held", 1150, root = "r")
        until("read") { threadReads() == listOf(1151L) }
        threadAnswer = { a -> if ("fromPost=a" in a.query) thread(listOf("held" to 1150L, "missed" to 1200L)) else thread(replies, more = true) }
        backOnline()
        until("read up to the newest") { threadReads() == listOf(1151L, 1201L) }
        assertEquals(listOf("r", "a", "held", "missed"), inThread())
    }

    @Test(timeout = 60_000) fun aThreadUnderAnotherPageIsReadAgainOnceItIsOnTop() {
        openThread()
        repo.threadOnTop("r", false)
        replies += "missed" to 1200L
        backOnline()
        Thread.sleep(500)
        assertEquals("nobody looks at it", 0, threadAsked())
        repo.threadOnTop("r", true)
        until("there, and read") { threadReads() == listOf(1201L) }
        assertEquals(listOf("r", "a", "missed"), inThread())
    }

    @Test(timeout = 60_000) fun aThreadOpenedJustAsTheConnectionCameBackIsReadOnceMore() {
        openThread()
        var asked = 0
        threadAnswer = {
            if (asked++ > 0) null else thread(replies).also {
                replies += "missed" to 1200L
                backOnline()
            }
        }
        runBlocking { repo.loadThread("r") }
        until("there, and read") { inThread() == listOf("r", "a", "missed") && threadReads().lastOrNull() == 1201L }
        posted("live", 1300, root = "r")
        until("as the next one is") { threadReads().last() == 1301L }
        assertEquals(listOf("r", "a", "missed", "live"), inThread())
    }

    @Test(timeout = 60_000) fun aThreadMarkedUnreadByHandStaysSoWhenItIsReadAgain() {
        openThread()
        runBlocking { repo.markUnread(repo.posts.value.getValue("a")) }
        replies += "missed" to 1200L
        backOnline()
        until("there") { inThread() == listOf("r", "a", "missed") }
        Thread.sleep(500)
        assertEquals(emptyList<Long>(), threadReads())
    }

    @Test(timeout = 60_000) fun aThreadThatIsGoneIsAskedForOnce() {
        openThread()
        threadAnswer = { refused(404, "Gone") }
        backOnline()
        Thread.sleep(3_500)
        assertEquals(1, threadAsked())
        assertEquals(emptyList<Long>(), threadReads())
    }

    // ---- who is online ----

    private val around = HashMap<String, String>()
    private fun statuses(a: Asked): Reply? = if (a.path != "/users/status/ids") null else
        ok("[" + a.json.jsonArray.map { it.jsonPrimitive.content }.filter { it in around }.joinToString(",") { """{"user_id":"$it","status":"${around[it]}"}""" } + "]")

    private fun statusesAsked() = server.asked.toList().filter { it.path == "/users/status/ids" }.map { a -> a.json.jsonArray.map { it.jsonPrimitive.content }.toSet() }

    @Test(timeout = 60_000) fun aFreshConnectionAsksWhoIsOnlineTheReaderIncluded() {
        answer = ::statuses
        repo.users.value = mapOf("bob" to User(id = "bob", username = "bob"))
        repo.statuses.value = mapOf("bob" to "online", "u-me" to "online")
        around += mapOf("bob" to "away", "u-me" to "dnd")
        val heard = ArrayList<String>()
        server.scope.launch { repo.alerts.collect { heard += it.first.id } }
        runBlocking { repo.resync() }
        until("told") { repo.statuses.value == mapOf("bob" to "away", "u-me" to "dnd") }
        assertEquals("once, with everybody in it", listOf(setOf("bob", "u-me")), statusesAsked())
        told("posted", buildJsonObject { put("channel_type", "D"); put("mentions", "[\"u-me\"]"); put("post", """{"id":"p","channel_id":"d","user_id":"bob","create_at":5,"message":"hi"}""") })
        assertEquals("Do Not Disturb, set elsewhere meanwhile, holds", emptyList<String>(), heard)
    }

    @Test(timeout = 60_000) fun anAnswerAboutTheReaderFromBeforeTheirOwnChangeIsNotUsed() {
        repo.users.value = mapOf("bob" to User(id = "bob", username = "bob"))
        around += mapOf("bob" to "away", "u-me" to "online")
        var change: () -> Unit = { told("status_change", buildJsonObject { put("user_id", "u-me"); put("status", "dnd") }) }
        answer = { a -> statuses(a)?.also { change() } }
        runBlocking { repo.refreshStatuses(listOf("bob", "u-me")) }
        assertEquals(mapOf("bob" to "away", "u-me" to "dnd"), repo.statuses.value)
        change = { runBlocking { repo.setMyStatus("offline") } }
        runBlocking { repo.refreshStatuses(listOf("bob", "u-me")) }
        assertEquals("offline", repo.statuses.value["u-me"])
        change = {}
        runBlocking { repo.refreshStatuses(listOf("bob", "u-me")) }
        assertEquals("online", repo.statuses.value["u-me"])
    }

    @Test(timeout = 60_000) fun whileMattyIsInFrontItAsksWhoElseIsOnline() {
        answer = ::statuses
        repo.users.value = listOf("bob", "u-me").associateWith { User(id = it, username = it) }
        around += mapOf("bob" to "away", "u-me" to "online")
        val asking = server.scope.launch { repo.whoIsAround(everyMs = 50) }
        Thread.sleep(300)
        assertEquals("not without a connection", 0, statusesAsked().size)
        repo.appInForeground = false
        server.connected()
        Thread.sleep(300)
        assertEquals("nor in the background", 0, statusesAsked().size)
        repo.appInForeground = true
        until("asked") { repo.statuses.value == mapOf("bob" to "away") }
        around["bob"] = "online"
        until("and again") { repo.statuses.value["bob"] == "online" }
        asking.cancel()
        assertEquals("the reader's own comes by itself", setOf(setOf("bob")), statusesAsked().toSet())
    }

    @Test(timeout = 60_000) fun comingToTheFrontAsksWhoElseIsOnline() {
        answer = ::statuses
        repo.users.value = listOf("bob", "u-me").associateWith { User(id = it, username = it) }
        around += "bob" to "dnd"
        repo.cameToFront()
        until("asked") { repo.statuses.value == mapOf("bob" to "dnd") }
        assertEquals(listOf(setOf("bob")), statusesAsked())
    }

    // ---- people and emoji ----

    private fun person(id: String, name: String, at: Long) = """{"id":"$id","username":"$id","nickname":"$name","update_at":$at}"""

    @Test(timeout = 60_000) fun aFreshConnectionAsksWhatPeopleChangedOfThemselves() {
        var people = listOf(person("bob", "Robert", 20))
        answer = { a ->
            when (a.path) {
                "/users/ids" -> ok("[${people.joinToString(",")}]")
                "/users/me" -> ok(person("u-me", "New me", 20))
                else -> null
            }
        }
        repo.users.value = mapOf("bob" to User(id = "bob", username = "bob", nickname = "Bob", updateAt = 10), "cy" to User(id = "cy", username = "cy", nickname = "Cy", updateAt = 10))
        repo.me.value = User(id = "u-me", username = "u-me", nickname = "Me", updateAt = 10)
        runBlocking { repo.resync() }
        until("told") { repo.me.value?.nickname == "New me" && "u-me" in repo.users.value }
        Thread.sleep(100)
        assertEquals(mapOf("bob" to "Robert", "cy" to "Cy", "u-me" to "New me"), repo.users.value.mapValues { it.value.nickname })
        // An answer from before what was told since.
        people = listOf(person("bob", "Bobby", 15))
        server.asked.clear()
        runBlocking { repo.resync() }
        until("asked again") { server.asked.any { it.path == "/users/me" } }
        Thread.sleep(200)
        assertEquals("Robert", repo.users.value.getValue("bob").nickname)
        val since = server.asked.first { it.path == "/users/ids" }.query.removePrefix("since=").toLong()
        assertTrue("only who changed since the last time, with a minute to spare: $since", System.currentTimeMillis() - since in 50_000..120_000)
    }

    @Test(timeout = 60_000) fun aFreshConnectionBringsTheServersNewEmoji() {
        repo.config.value = mapOf("EnableCustomEmoji" to "true")
        repo.customEmojis.value = mapOf("old" to CustomEmoji(id = "1", name = "old"), "gone" to CustomEmoji(id = "2", name = "gone"))
        answer = { a ->
            if (a.path != "/emoji") null else {
                told("emoji_added", buildJsonObject { put("emoji", """{"id":"4","name":"just now"}""") })
                ok("""[{"id":"1","name":"old"},{"id":"3","name":"new"}]""")
            }
        }
        runBlocking { repo.resync() }
        until("told") { "new" in repo.customEmojis.value }
        assertEquals("with the one added while the answer was on its way", setOf("old", "new", "just now"), repo.customEmojis.value.keys)
    }
}
