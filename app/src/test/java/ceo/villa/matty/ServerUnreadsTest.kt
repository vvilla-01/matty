package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.Preference
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.api.THREADS_ASKED
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.UserThread
import ceo.villa.matty.data.media.PhotoQuality
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.ServerUnread
import ceo.villa.matty.data.repo.ServerUnreads
import ceo.villa.matty.data.repo.UnreadFacts
import ceo.villa.matty.data.repo.UnreadRow
import ceo.villa.matty.data.repo.closedNow
import ceo.villa.matty.data.repo.nameShown
import ceo.villa.matty.data.repo.sortedUnread
import ceo.villa.matty.data.repo.threadsCollapsed
import ceo.villa.matty.data.repo.unreadFailure
import ceo.villa.matty.data.repo.unreadRows
import ceo.villa.matty.data.session.AppNeed
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.ServerPolicy
import ceo.villa.matty.data.session.SessionStore
import ceo.villa.matty.data.session.YouTubeApp
import ceo.villa.matty.ui.activity.keptFromCaptures
import ceo.villa.matty.ui.activity.stateLine
import ceo.villa.matty.ui.activity.whereOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/** What is unread on every saved server, the person's own name for each, and signing out of one that isn't on screen. */
class ServerUnreadsTest {
    private fun channel(id: String, type: String = "O", team: String = "t1", total: Long = 10, at: Long = 100, deleted: Long = 0, name: String = id) =
        Channel(id = id, teamId = team, type = type, displayName = "Name of $id", name = name, lastPostAt = at, lastRootPostAt = at - 5, totalMsgCount = total, totalMsgCountRoot = total - 5, deleteAt = deleted)
    private fun member(id: String, seen: Long = 10, seenRoot: Long = 5, mentions: Long = 0, muted: Boolean = false) =
        ChannelMember(id, msgCount = seen, msgCountRoot = seenRoot, mentionCount = mentions, mentionCountRoot = mentions, notifyProps = if (muted) mapOf("mark_unread" to "mention") else emptyMap())
    private val team = Team(id = "t1", name = "team", displayName = "Friends")
    private fun facts(channels: List<Channel>, members: List<ChannelMember>, threads: List<UserThread> = emptyList(), collapsed: Boolean = false) =
        UnreadFacts(listOf(team), channels, members.associateBy { it.channelId }, threads, collapsed)

    // ---- what counts ----------------------------------------------------------------------

    @Test fun `a conversation is unread by its count, and a muted one only by a mention`() {
        val f = facts(
            listOf(channel("read"), channel("new"), channel("muted"), channel("mutedMention"), channel("dm", "D", team = ""), channel("gone", deleted = 5), channel("left")),
            listOf(member("read"), member("new", seen = 7), member("muted", seen = 1, muted = true), member("mutedMention", seen = 1, muted = true, mentions = 2),
                member("dm", seen = 9, mentions = 1), member("gone", seen = 1)),
        )
        val rows = unreadRows("s", f) { it.displayName }.associateBy { it.channelId }
        assertEquals(setOf("new", "mutedMention", "dm"), rows.keys)
        assertEquals("Friends", rows["new"]!!.team)
        assertEquals("a direct message is in no team", "", rows["dm"]!!.team)
        assertTrue(rows["dm"]!!.direct)
        assertEquals(2, rows["mutedMention"]!!.mentions)
        assertEquals("Name of new", rows["new"]!!.title)
    }

    @Test fun `with collapsed threads, replies count in their thread and not in the channel`() {
        val ch = channel("c", total = 10)
        val post = Post(id = "root", channelId = "c")
        fun thread(id: String, replies: Int, mentions: Int = 0) = UserThread(id = id, lastReplyAt = 77, post = post, unreadReplies = replies, unreadMentions = mentions)
        // All five root messages are read; two replies aren't.
        val f = facts(listOf(ch), listOf(member("c", seen = 8, seenRoot = 5)), listOf(thread("root", 2, 1), thread("root", 2, 1), thread("quiet", 0)), collapsed = true)
        val row = unreadRows("s", f) { "general" }.single()
        assertEquals("root", row.threadRoot)
        assertEquals("Thread in #general", row.title)
        assertEquals(1, row.mentions)
        assertEquals(77, row.lastAt)
        // Without them the same two are the channel's.
        assertEquals(listOf(""), unreadRows("s", facts(listOf(ch), listOf(member("c", seen = 8)), f.threads)) { "general" }.map { it.threadRoot })
        // A thread in a muted channel only when it mentions them.
        val muted = facts(listOf(ch), listOf(member("c", muted = true)), listOf(thread("a", 2), thread("b", 2, 1)), collapsed = true)
        assertEquals(listOf("b"), unreadRows("s", muted) { "general" }.map { it.threadRoot })
        assertEquals("Thread in Alice", unreadRows("s", facts(listOf(channel("c", "D")), listOf(member("c")), listOf(thread("a", 1)), true)) { "Alice" }.single().title)
    }

    @Test fun `each row is there once, whatever the server says`() {
        val ch = Channel(id = "c", displayName = "general", totalMsgCount = 9, totalMsgCountRoot = 9)
        val threads = listOf("", "", "r", "r").map { UserThread(id = it, post = Post(id = it, channelId = "c"), unreadReplies = 1) }
        val rows = unreadRows("s", facts(listOf(ch), listOf(member("c", seen = 1)), threads, collapsed = true)) { "general" }
        assertEquals(listOf("s/c/", "s/c/r"), rows.map { it.key })
        // And no server fills the list, which is every server's, without end.
        val many = (1..5_000).map { Channel(id = "c$it", totalMsgCount = 9, totalMsgCountRoot = 9) }
        for (collapsed in listOf(true, false)) assertEquals(1_000, unreadRows("s", UnreadFacts(emptyList(), many, many.associate { it.id to member(it.id, seen = 1) }, threads, collapsed)) { "x" }.size)
    }

    @Test fun `mentions come first, then direct messages, then the newest`() {
        fun row(id: String, direct: Boolean = false, mentions: Int = 0, at: Long = 0, server: String = "s") = UnreadRow(server, id, "", id, "", direct, mentions, at)
        val sorted = sortedUnread(listOf(row("old", at = 1), row("new", at = 9), row("dm", direct = true, at = 2), row("mention", mentions = 1, at = 1), row("dmMention", direct = true, mentions = 1), row("other", at = 5, server = "x")))
        assertEquals(listOf("dmMention", "mention", "dm", "new", "other", "old"), sorted.map { it.channelId })
        assertEquals("the same channel id on two servers is two rows", 2, setOf(row("a").key, row("a", server = "x").key).size)
    }

    @Test fun `whether threads are collapsed follows the server, then the person`() {
        fun prefs(v: String?) = listOfNotNull(v?.let { Preference(userId = "me", category = "display_settings", name = "collapsed_reply_threads", value = it) })
        fun on(server: String?, person: String?) = threadsCollapsed(if (server == null) emptyMap() else mapOf("CollapsedThreads" to server), prefs(person))
        assertTrue(on("always_on", "off")); assertTrue(on("default_on", null)); assertFalse(on("default_on", "off"))
        assertFalse(on("default_off", null)); assertTrue(on("default_off", "on")); assertFalse(on("disabled", "on")); assertFalse(on(null, "on"))
    }

    /** As in Matty Plasma: the nickname, else the full name, else the username, whatever the server's own pages show. */
    @Test fun `people go by their nickname`() {
        val u = User(id = "u", username = "alice", firstName = "Alice", lastName = "Smith", nickname = "Al")
        assertEquals("Al", nameShown(u))
        assertEquals("Alice Smith", nameShown(u.copy(nickname = " ")))
        assertEquals("alice", nameShown(User(id = "u", username = "alice")))
        assertNull("nothing is known of them yet", nameShown(User(id = "u", username = "")))
        assertNull(nameShown(null))
    }

    // ---- asking a server ------------------------------------------------------------------

    private val calls = CopyOnWriteArrayList<String>()
    private fun client(answers: Map<String, String>): MattermostClient = MattermostClient("https://work.example", "token", OkHttpClient.Builder().addInterceptor { chain ->
        val r = chain.request()
        val what = r.method + " " + r.url.encodedPath.removePrefix("/api/v4")
        calls += what
        val body = answers[what]
        Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(if (body == null) 404 else 200).message("")
            .body((body ?: """{"id":"api.context.404.app_error","message":"Sorry, we could not find the page.","status_code":404}""").toResponseBody("application/json".toMediaType())).build()
    }.build())

    private val server = SavedServer(id = "w", url = "https://work.example", name = "Work", userId = "me", username = "victor", sealedToken = "sealed")
    private val channels = """[{"id":"town","team_id":"t1","type":"O","display_name":"Town Square","name":"town-square","last_post_at":50,"total_msg_count":9},
        {"id":"dm","type":"D","name":"ann__me","last_post_at":60,"total_msg_count":3},{"id":"dm2","type":"D","name":"bob__me","last_post_at":60,"total_msg_count":3},
        {"id":"gm","type":"G","name":"x","display_name":"ann, bob, victor","last_post_at":70,"total_msg_count":3}]"""
    private val members = """[{"channel_id":"town","msg_count":4},{"channel_id":"dm","msg_count":1,"mention_count":2},{"channel_id":"dm2","msg_count":3},{"channel_id":"gm","msg_count":1}]"""
    private val answers = mapOf(
        "GET /config/client" to """{"CollapsedThreads":"disabled","TeammateNameDisplay":"username"}""", "GET /users/me/preferences" to "[]",
        "GET /users/me/teams" to """[{"id":"t1","display_name":"Friends","name":"friends"},{"id":"t2","display_name":"More","name":"more"}]""",
        "GET /users/me/teams/t1/channels" to channels, "GET /users/me/teams/t2/channels" to channels,
        "GET /users/me/teams/t1/channels/members" to members, "GET /users/me/teams/t2/channels/members" to members,
        "POST /users/ids" to """[{"id":"ann","username":"ann","first_name":"Ann","last_name":"Lee"}]""",
    )

    @Test fun `another server is only read from, and a conversation both teams name is one`() = runBlocking {
        val rows = ServerUnreads.read(client(answers), server)
        assertEquals(mapOf("town" to "Town Square", "dm" to "Ann Lee", "gm" to "ann, bob"), rows.associate { it.channelId to it.title })
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.serverId == "w" })
        assertEquals(2, rows.sumOf { it.mentions })
        // Nothing marks anything read or anybody online: every request reads (names are asked for with a POST).
        assertTrue(calls.toString(), calls.all { it.startsWith("GET ") || it == "POST /users/ids" })
        assertTrue("threads aren't asked for where they aren't collapsed", calls.none { "threads" in it })
    }

    @Test fun `a server that refuses says why`() {
        val e = runCatching { runBlocking { ServerUnreads.read(client(answers - "GET /users/me/teams/t2/channels"), server) } }.exceptionOrNull()!!
        assertTrue(e.toString(), e is ServerError)
        assertEquals("Couldn't load what's unread on Work: Sorry, we could not find the page.", unreadFailure(e, "Work"))
        assertEquals("Couldn't reach Work", unreadFailure(java.net.UnknownHostException("work.example"), "Work"))
        assertEquals("Couldn't load what's unread on Work", unreadFailure(IllegalStateException("secret inner words"), "Work"))
    }

    @Test fun `a locked server is neither asked nor told about`() {
        val locks = server.copy(policy = ServerPolicy(asksUnlock = true))
        assertEquals(ServerUnread.Locked, closedNow(locks) { true })
        assertNull("unlocked a moment ago", closedNow(locks) { false })
        assertNull("one that asks for none", closedNow(server) { true })
        val old = server.copy(appNeed = AppNeed(minimum = "2.0.0", heardBy = "1.0.0"))
        assertEquals(ServerUnread.NeedsUpdate, closedNow(old, own = "1.0.0") { false })
        assertNull("this Matty was updated since", closedNow(old, own = "2.0.0") { false })
        assertTrue("closedNow(server) { AppLock.book.isLocked(it, AppLock.now()) } ?:" in unreads.substringAfter("fun shownFor("))
        val ask = unreads.substringAfter("private fun ask(")
        assertTrue(ask.indexOf("closedNow(server)") < ask.indexOf("c.appScope.launch"))
    }

    @Test fun `a server that blocks screenshots keeps its names out of them in this list too`() {
        val some = ServerUnread.Rows(listOf(UnreadRow("w", "c", "", "Plans", "", false, 0, 1)), 1)
        assertTrue(keptFromCaptures(server.copy(policy = ServerPolicy(blocksCapture = true)), some))
        assertTrue(keptFromCaptures(server.copy(policy = ServerPolicy(asksUnlock = true)), some))
        assertFalse("nothing of it is shown", keptFromCaptures(server.copy(policy = ServerPolicy(blocksCapture = true)), ServerUnread.Rows(emptyList(), 1)))
        assertFalse(keptFromCaptures(server.copy(policy = ServerPolicy(asksUnlock = true)), ServerUnread.Locked))
        assertFalse("one that doesn't ask for it", keptFromCaptures(server, some))
    }

    @Test fun `each server says what stands in the way`() {
        assertNull(stateLine(server, ServerUnread.Rows(emptyList(), 1)))
        assertEquals("Asking Work…", stateLine(server, null)!!.text)
        assertEquals("Couldn't reach Work", stateLine(server, ServerUnread.Failed("Couldn't reach Work"))!!.text)
        assertEquals("Job is locked. Open it and unlock it to see what's unread there.", stateLine(server.copy(label = "Job"), ServerUnread.Locked)!!.text)
        assertNotNull(stateLine(server, ServerUnread.NeedsUpdate))
        assertEquals("Work · Friends", whereOf("Work", "Friends"))
        assertEquals("Friends", whereOf(null, "Friends"))
        assertEquals("Work", whereOf("Work", ""))
        assertEquals("", whereOf(null, " "))
    }

    // ---- this server's own threads, and the settings ---------------------------------------

    /** Preferences kept in memory. */
    private class Prefs {
        val values = HashMap<String, Any?>()
        private val editor: SharedPreferences.Editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { self, m, a ->
            when (m.name) { "apply" -> null; "commit" -> true; "remove" -> { values.remove(a[0]); self }; else -> { values[a[0] as String] = a[1]; self } }
        } as SharedPreferences.Editor
        val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            when (m.name) { "edit" -> editor; "contains" -> a[0] in values; "getAll" -> values; else -> values[a[0]] ?: a[1] }
        } as SharedPreferences
        fun settings() = AppSettings(object : ContextWrapper(null) { override fun getSharedPreferences(name: String?, mode: Int) = prefs })
    }

    @Test fun `the unread threads of every team join the ones held`() = runBlocking {
        fun threads(vararg t: String) = "{\"threads\":[" + t.joinToString(",") + "]}"
        fun thread(id: String, unread: Int) = "{\"id\":\"$id\",\"last_reply_at\":5,\"unread_replies\":$unread,\"post\":{\"id\":\"$id\",\"channel_id\":\"town\"}}"
        val client = client(mapOf("GET /users/me/teams/t1/threads" to threads(thread("a", 3)), "GET /users/me/teams/t2/threads" to threads(thread("a", 3), thread("b", 1))))
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val repo = ChatRepository(server, client, MattermostSocket(client, OkHttpClient(), scope), Prefs().settings(), scope)
            repo.teams.value = listOf(team, team.copy(id = "t2"))
            repo.threads.value = listOf(UserThread(id = "held", post = Post(id = "held"), unreadReplies = 0), UserThread(id = "a", post = Post(id = "a", channelId = "town"), unreadReplies = 0))
            repo.loadUnreadThreads()
            assertTrue("nothing is asked where threads aren't collapsed", calls.isEmpty())
            repo.config.value = mapOf("CollapsedThreads" to "always_on")
            repo.loadUnreadThreads()
            assertEquals(mapOf("a" to 3, "b" to 1, "held" to 0), repo.threads.value.associate { it.id to it.unreadReplies })
            assertEquals(3, repo.threads.value.size)
        } finally { scope.cancel() }
    }

    @Test fun `a thread read elsewhere doesn't stay in the list of everything unread`() = runBlocking {
        fun thread(id: String) = "{\"id\":\"$id\",\"last_reply_at\":5,\"unread_replies\":1,\"post\":{\"id\":\"$id\",\"channel_id\":\"town\"}}"
        val full = "{\"threads\":[" + (1..THREADS_ASKED).joinToString(",") { thread("other$it") } + "]}"
        val client = client(mapOf("GET /users/me/teams/t1/threads" to "{\"threads\":[${thread("a")}]}", "GET /users/me/teams/t2/threads" to full))
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        try {
            val repo = ChatRepository(server, client, MattermostSocket(client, OkHttpClient(), scope), Prefs().settings(), scope)
            repo.config.value = mapOf("CollapsedThreads" to "always_on")
            repo.teams.value = listOf(team, team.copy(id = "t2"))
            repo.channels.value = listOf(channel("town"), channel("far", team = "t2"), channel("dm", "D", team = "")).associateBy { it.id }
            fun held(id: String, channel: String) = UserThread(id = id, post = Post(id = id, channelId = channel), unreadReplies = 2, unreadMentions = 1)
            repo.threads.value = listOf(held("a", "town"), held("read", "town"), held("readDm", "dm"), held("further", "far"), held("unknown", "gone"))
            repo.loadUnreadThreads()
            val now = repo.threads.value.associateBy { it.id }
            assertEquals(1, now["a"]!!.unreadReplies)
            for (id in listOf("read", "readDm")) assertEquals(id, 0, now[id]!!.let { it.unreadReplies + it.unreadMentions })
            assertEquals("a full answer may go on", 2, now["further"]!!.unreadReplies)
            assertEquals("nothing is known of its team", 2, now["unknown"]!!.unreadReplies)
        } finally { scope.cancel() }
    }

    @Test fun `the new switches are kept, and start as they should`() {
        val kept = Prefs()
        val first = kept.settings().state.value
        assertEquals(PhotoQuality.Smaller, first.photoQuality)
        assertTrue("notifications say who and what, as they always have", first.messagePreviews)
        assertTrue("pictures load by themselves, as they always have", first.remotePictures)
        assertFalse(first.confirmLinks)
        assertFalse("a test, which nobody is in unasked", first.avifTest)
        assertTrue("on from the start, as on the computer", first.evenVolume)
        assertTrue("used where it is installed", first.youTubeApp == YouTubeApp.Automatic && first.openTubeXLinks)
        kept.settings().update { it.copy(photoQuality = PhotoQuality.Original, messagePreviews = false, confirmLinks = true, remotePictures = false, evenVolume = false, avifTest = true,
            youTubeApp = YouTubeApp.FreeTube, openTubeXLinks = false) }
        val again = kept.settings().state.value
        assertEquals(PhotoQuality.Original, again.photoQuality)
        assertTrue(!again.messagePreviews && again.confirmLinks && !again.remotePictures && !again.evenVolume && again.avifTest)
        assertTrue(again.youTubeApp == YouTubeApp.FreeTube && !again.openTubeXLinks)
        assertEquals("a choice that a later Matty made", YouTubeApp.Automatic, Prefs().apply { values["youtube_app"] = "Other" }.settings().state.value.youTubeApp)
        assertTrue("0.1.42 had it off, and wrote that down with any other setting: nobody's choice", Prefs().apply { values["even_volume"] = false }.settings().state.value.evenVolume)
    }

    // ---- a name of one's own --------------------------------------------------------------

    @Test fun `a server goes by the person's name for it, else by its own`() {
        assertEquals("Work", server.shownName)
        assertEquals("Day job", server.copy(label = "Day job").shownName)
        assertEquals("Day job", SessionStore.labelOf("  Day \n job ", "Work"))
        assertEquals("", SessionStore.labelOf("   ", "Work"))
        assertEquals("the server's own again", "", SessionStore.labelOf("Work", "Work"))
        assertEquals(SessionStore.MAX_LABEL, SessionStore.labelOf("x".repeat(100), "Work").length)
    }

    @Test fun `servers saved before have no name of one's own, and it is kept`() {
        val old = """{"id":"a","url":"https://a.example","name":"A","userId":"u","username":"n","sealedToken":"t"}"""
        assertEquals("", MattermostJson.decodeFromString(SavedServer.serializer(), old).label)
        val named = server.copy(label = "Day job")
        assertEquals(named, MattermostJson.decodeFromString(SavedServer.serializer(), MattermostJson.encodeToString(SavedServer.serializer(), named)))
    }

    // ---- signing out of one that isn't on screen ------------------------------------------

    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private val unreads = File(main, "data/repo/ServerUnreads.kt").readText()

    private fun inOrder(text: String, vararg parts: String) {
        var at = -1
        for (p in parts) {
            val next = text.indexOf(p, at + 1)
            assertTrue("'$p' after what comes before it", next > at)
            at = next
        }
    }

    @Test fun `signing out of another server takes its data, its pushes and its session, and leaves this one alone`() {
        val app = File(main, "MattyApp.kt").readText()
        val out = app.substringAfter("fun signOutOf(serverId: String) {").substringBefore("\n    }\n")
        // The one on screen goes the way it always has.
        inOrder(out, "if (_current.value?.server?.id == serverId) { signOut(); return }",
            // What all servers share is wiped at the next start; its own data now, once it is out of the store.
            "c.oweSharedWipe()", "c.sessionStore.remove(server.id)", "c.wipeServerData()", "revokeLater(server.url, server.sealedToken, tell = true)")
        assertFalse("nothing of the live session", "teardown" in out || "_current.value = " in out || "wipeSessionData" in out)
        // Its push registrations are taken back wherever a server leaves the store.
        assertTrue("sessionStore.servers" in File(main, "push/PushCenter.kt").readText().substringAfter("fun watch("))
        assertTrue("container.sessions.signOutOf(s.id)" in File(main, "ui/profile/ServersCard.kt").readText())
        // What is noted of the person's awards there goes with it, not at the next session.
        inOrder(app.substringAfter("private fun wipeServersGone() {").substringBefore("\n    }\n"), "awardNotes.keepOnly(sessionStore.servers.value.mapTo(HashSet()) { it.id })")
    }

    @Test fun `what is said of a server that was let go of calls it by the person's name for it`() {
        val app = File(main, "MattyApp.kt").readText()
        for (said in listOf("Your session on ${'$'}{it.shownName} ended.", "Your session on ${'$'}{server.shownName} ended.", "insecureNotice(insecure.map { it.shownName })", "insecureNotice(listOf(server.shownName))")) assertTrue(said, said in app)
        assertFalse(Regex("(it|server)\\.name\\}").containsMatchIn(app))
        // And by the name it has now, which the session in use may not know: it may have been given one since.
        val ended = app.substringAfter("private suspend fun confirmSessionEnded(").substringBefore("\n    }\n")
        assertTrue(ended.indexOf("val server = c.sessionStore.servers.value.firstOrNull { it.id == repo.server.id } ?: repo.server") in 0..ended.indexOf("c.sessionStore.remove(server.id)"))
        val everywhere = File(main, "ui/activity/UnreadEverywhere.kt").readText()
        assertTrue("stateLine(servers.firstOrNull { it.id == repo.server.id } ?: repo.server, ServerUnread.Asking)" in everywhere)
        assertFalse("stateLine(repo.server" in everywhere)
    }

    @Test fun `a new name outlives signing in again`() {
        val app = File(main, "MattyApp.kt").readText()
        assertTrue("label = c.sessionStore.servers.value.firstOrNull { it.userId == user.id && it.url.equals(clean, ignoreCase = true) }?.label.orEmpty()," in app)
    }
}
