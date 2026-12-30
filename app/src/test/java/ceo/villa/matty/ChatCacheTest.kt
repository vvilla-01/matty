package ceo.villa.matty

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.repo.ChatCache
import ceo.villa.matty.data.repo.KEPT_PEOPLE
import ceo.villa.matty.data.repo.KeptFiles
import ceo.villa.matty.data.repo.KeptPeople
import ceo.villa.matty.data.repo.KeptPerson
import ceo.villa.matty.data.repo.dropOlderKeptOnce
import ceo.villa.matty.data.repo.sinceAdditions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.SecretKey
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class ChatCacheTest {
    private val dir: File = Files.createTempDirectory("matty-chats").toFile()
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val channel = "abcdefghijklmnopqrstuvwxyz"
    private val other = "zyxwvutsrqponmlkjihgfedcba"

    private fun snapshot() = ChatCache.Snapshot(
        collapsed = false,
        posts = listOf(Post(id = "p2", createAt = 200, updateAt = 250, userId = "u1", channelId = channel, message = "second, secret"), Post(id = "p1", createAt = 100, updateAt = 100, userId = "u1", channelId = channel, message = "first")),
        users = listOf(User(id = "u1", username = "alice")),
        hasMoreOlder = true, watermark = 250, savedAt = 1, gap = 150,
    )

    @After fun cleanUp() { dir.deleteRecursively() }

    @Test
    fun whatIsSavedComesBackAndIsNotReadableOnDisk() {
        val cache = ChatCache(dir, { true }) { key }
        cache.write(channel, snapshot())
        assertEquals(snapshot(), cache.read(channel))
        val onDisk = File(dir, "$channel.bin").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("the words themselves must not be in the file", onDisk.contains("secret") || onDisk.contains("alice"))
    }

    @Test
    fun aMessageDeletedWhileItsConversationWasClosedLeavesTheDevice() {
        val cache = ChatCache(dir, { true }) { key }
        val reply = Post(id = "r1", createAt = 260, updateAt = 260, rootId = "p2", userId = "u1", channelId = channel, message = "a reply to the secret")
        cache.write(channel, snapshot().let { it.copy(posts = listOf(reply) + it.posts) })

        // Somebody else's message, somewhere else: nothing changes.
        cache.forgetPost(channel, "nope")
        cache.forgetPost(other, "p2")
        assertEquals(listOf("r1", "p2", "p1"), cache.read(channel)?.posts?.map { it.id })

        // The message goes, and the replies kept inline with it.
        cache.forgetPost(channel, "p2")
        val left = cache.read(channel)
        assertEquals(listOf("p1"), left?.posts?.map { it.id })
        assertEquals("what's left is otherwise as it was saved", 250L, left?.watermark)

        // The last one: nothing is kept at all.
        cache.forgetPost(channel, "p1")
        assertNull(cache.read(channel))
        assertFalse(File(dir, "$channel.bin").exists())
    }

    @Test
    fun anotherKeyOrAnotherChannelsFileDoesNotOpen() {
        ChatCache(dir, { true }) { key }.write(channel, snapshot())
        // A different key (the old one was dropped at sign-out, say): nothing, and the file goes.
        assertNull(ChatCache(dir, { true }) { SecretKeySpec(ByteArray(32) { 7 }, "AES") }.read(channel))
        assertFalse(File(dir, "$channel.bin").exists())
        // A file put under another channel's name doesn't pass for that channel's.
        val cache = ChatCache(dir, { true }) { key }
        cache.write(channel, snapshot())
        File(dir, "$channel.bin").copyTo(File(dir, "$other.bin"))
        assertNull(cache.read(other))
    }

    @Test
    fun nothingIsKeptWhileSwitchedOffOrWithoutAKey() {
        ChatCache(dir, { false }) { key }.write(channel, snapshot())
        assertFalse(File(dir, "$channel.bin").exists())
        ChatCache(dir, { true }) { null }.write(channel, snapshot())
        assertFalse(File(dir, "$channel.bin").exists())
        ChatCache(dir, { true }) { key }.write(channel, snapshot())
        assertNull(ChatCache(dir, { false }) { key }.read(channel))
        // Names that aren't channel ids never become file names.
        ChatCache(dir, { true }) { key }.write("../escape", snapshot())
        assertTrue(dir.listFiles().orEmpty().all { it.name.startsWith(channel) })
    }

    @Test
    fun sinceAnswersOnlyJoinTheStretchThatIsLoaded() {
        fun post(id: String, at: Long, root: String = "", deleted: Long = 0) = Post(id = id, createAt = at, rootId = root, deleteAt = deleted, channelId = channel)
        val known = mapOf("n2" to post("n2", 500), "n1" to post("n1", 400))
        val order = listOf("n2", "n1")
        val answer = listOf(post("new", 600), post("n2", 500), post("old-edited", 50), post("gone", 450, deleted = 700), post("reply", 610, root = "n2"))
        // More history above: only what's as new as the loaded stretch joins; the old edit would leave a hole.
        assertEquals(listOf("new", "reply"), sinceAdditions(order, hasMoreOlder = true, known, answer, collapsed = false))
        // The whole channel is loaded: nothing can be skipped, so the old one belongs too.
        assertEquals(listOf("new", "old-edited", "reply"), sinceAdditions(order, hasMoreOlder = false, known, answer, collapsed = false))
        // Replies stay in their threads when those are collapsed.
        assertEquals(listOf("new"), sinceAdditions(order, hasMoreOlder = true, known, answer, collapsed = true))
        // An empty timeline takes whatever is new.
        assertEquals(listOf("new", "n2", "old-edited", "reply"), sinceAdditions(emptyList(), hasMoreOlder = true, emptyMap(), answer, collapsed = false))
    }

    // ---- the people in a kept conversation ----

    /** The text a conversation's file holds, opened with the key, as the app opens it. */
    private fun plain(channelId: String): String {
        val raw = File(dir, "$channelId.bin").readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(channelId.toByteArray())
        return String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }

    /** A conversation's file as written with [text], sealed as the app seals it. */
    private fun sealed(channelId: String, text: String) {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(channelId.toByteArray())
        File(dir, "$channelId.bin").writeBytes(iv + cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    private val holiday = """{"emoji":"palm_tree","text":"On holiday","duration":"dont_clear"}"""

    /** Somebody's whole record, as the server sends it. */
    private fun whole(id: String, username: String) = User(
        id = id, username = username, firstName = username.replaceFirstChar { it.uppercase() }, email = "$username@example.test",
        roles = "system_user system_admin", locale = "fr_FR", timezone = mapOf("useAutomaticTimezone" to "false", "manualTimezone" to "Europe/Paris"),
        props = mapOf("customStatus" to holiday), lastPictureUpdate = 11, createAt = 5, updateAt = 1_000,
    )

    /** What a person's whole record says that no kept conversation may hold. */
    private val neverKept = listOf("@example.test", "On holiday", "palm_tree", "Europe/Paris", "system_admin", "fr_FR")

    @Test
    fun aKeptConversationHoldsItsPeopleOnlyAsKeptPeople() {
        val cache = ChatCache(dir, { true }) { key }
        val alice = whole("u-alice", "alice")
        val bob = whole("u-bob", "bob")
        val root = Post(id = "p3", createAt = 300, updateAt = 300, userId = "u-alice", channelId = channel, message = "a thread",
            replyCount = 2, participants = listOf(bob, User("u-carol")))
        cache.write(channel, snapshot().copy(posts = listOf(root) + snapshot().posts, users = listOf(alice)))

        val text = plain(channel)
        neverKept.forEach { assertFalse("$it is kept: $text", text.contains(it)) }
        val file = MattermostJson.parseToJsonElement(text).jsonObject
        val keptKeys = KeptPerson.serializer().descriptor.let { d -> (0 until d.elementsCount).map { d.getElementName(it) }.toSet() }
        val people = file["users"]!!.jsonArray.map { it.jsonObject }
        assertEquals(setOf("u-alice", "u-bob"), people.map { it["id"].toString().trim('"') }.toSet())
        people.forEach { assertEquals(keptKeys, it.keys) }
        file["posts"]!!.jsonArray.forEach { assertFalse("a post holds no records of people: $it", "participants" in it.jsonObject) }

        // Back as names and pictures, at once: the writers and the thread's participants.
        val back = cache.read(channel)!!
        val a = back.users.single { it.id == "u-alice" }
        assertEquals(listOf("alice", "Alice", 11L), listOf(a.username, a.firstName, a.lastPictureUpdate))
        assertEquals(listOf("", "", "", emptyMap<String, String>()), listOf(a.email, a.roles, a.locale, a.timezone))
        assertNull(a.customStatus)
        val parts = back.posts.first().participants!!
        assertEquals(listOf("u-bob", "u-carol"), parts.map { it.id })
        assertEquals(listOf("bob", ""), parts.map { it.username })
        assertEquals("", parts.first().email)
        assertTrue(back.users.any { it.id == "u-bob" && it.firstName == "Bob" })
        // A post without participants keeps none.
        assertNull(back.posts.last().participants)
    }

    /** A conversation's file as the older version wrote it: its writers' whole records inside. */
    private fun oldConversation(channelId: String) = sealed(channelId, JsonObject(mapOf(
        "v" to kotlinx.serialization.json.JsonPrimitive(1),
        "collapsed" to kotlinx.serialization.json.JsonPrimitive(false),
        "posts" to MattermostJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(Post.serializer()), snapshot().posts),
        "users" to MattermostJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(User.serializer()), listOf(whole("u1", "alice"))),
        "hasMoreOlder" to kotlinx.serialization.json.JsonPrimitive(true),
        "watermark" to kotlinx.serialization.json.JsonPrimitive(250),
        "savedAt" to kotlinx.serialization.json.JsonPrimitive(1),
    )).toString())

    @Test
    fun aFileOfTheOlderKindIsDroppedWhenRead() {
        val cache = ChatCache(dir, { true }) { key }
        oldConversation(channel)
        assertTrue(plain(channel).contains("alice@example.test"))
        assertNull(cache.read(channel))
        assertFalse("gone from the device", File(dir, "$channel.bin").exists())
    }

    // ---- what an older version kept, read or not ----

    private val server = "server-1"

    private fun people(k: () -> SecretKey?) = KeptFiles(File(dir, "kept"), server, { true }, k)

    /** The people file as the older version wrote it: whole records. */
    private fun oldPeople(kept: KeptFiles) = kept.write(
        KEPT_PEOPLE, JsonObject.serializer(),
        JsonObject(mapOf(
            "v" to kotlinx.serialization.json.JsonPrimitive(1),
            "users" to MattermostJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(User.serializer()), listOf(whole("u1", "alice"))),
        )),
    )

    private fun binFiles() = dir.listFiles { f -> f.name.endsWith(".bin") }.orEmpty().map { it.name.removeSuffix(".bin") }.toSet()

    @Test
    fun whatAnOlderVersionKeptGoesWhenTheCacheIsFirstUsedEvenUnread() {
        val cache = ChatCache(dir, { true }) { key }
        oldConversation(other)
        cache.write(channel, snapshot())
        val kept = people { key }
        oldPeople(kept)
        assertTrue(File(dir, "kept/people.kept").exists())
        var finished = 0
        dropOlderKeptOnce(cache, kept, { finished > 0 }) { finished++ }
        assertEquals("the unread older conversation is gone", setOf(channel), binFiles())
        assertFalse("the older people file is gone", File(dir, "kept/people.kept").exists())
        assertEquals(1, finished)
        // What the current version wrote stays as it was.
        assertEquals(snapshot(), cache.read(channel))
        val now = KeptPeople(users = listOf(KeptPerson.of(whole("u1", "alice"))))
        kept.write(KEPT_PEOPLE, KeptPeople.serializer(), now)
        dropOlderKeptOnce(cache, kept, { false }) { finished++ }
        assertEquals(now, kept.read(KEPT_PEOPLE, KeptPeople.serializer()))
        assertEquals(snapshot(), cache.read(channel))
    }

    @Test
    fun theSweepRunsAgainUntilItHasFinishedOnceAndThenNeverAgain() {
        var k: SecretKey? = null
        val cache = ChatCache(dir, { true }) { k }
        oldConversation(channel)
        oldConversation(other)
        var finished = 0
        // No key to hand: nothing can be looked at, so it has not finished.
        dropOlderKeptOnce(cache, people { k }, { finished > 0 }) { finished++ }
        assertEquals(0, finished)
        assertEquals(setOf(channel, other), binFiles())
        // The process ends half-way, after the first file.
        var asks = 0
        val dying = ChatCache(dir, { true }) { if (++asks > 1) throw IllegalStateException("the process ends") else key }
        assertTrue(runCatching { dropOlderKeptOnce(dying, people { key }, { finished > 0 }) { finished++ } }.isFailure)
        assertEquals(0, finished)
        assertEquals(1, binFiles().size)
        // The next start finishes it.
        k = key
        dropOlderKeptOnce(cache, people { k }, { finished > 0 }) { finished++ }
        assertEquals(1, finished)
        assertEquals(emptySet<String>(), binFiles())
        // And it never runs again.
        oldConversation(other)
        dropOlderKeptOnce(cache, people { k }, { finished > 0 }) { finished++ }
        assertEquals(setOf(other), binFiles())
        assertEquals(1, finished)
    }

    /** Runs [sweep] on a thread of its own that stops inside its key provider until let go. */
    private class Held {
        val inside = CountDownLatch(1)
        val go = CountDownLatch(1)
        @Volatile var thread: Thread? = null
        fun key(k: SecretKey): SecretKey {
            if (Thread.currentThread() === thread) { inside.countDown(); go.await() }
            return k
        }
        fun start(sweep: () -> Unit): Thread = Thread { sweep() }.also { thread = it; it.isDaemon = true; it.start(); assertTrue(inside.await(5, TimeUnit.SECONDS)) }
    }

    /** [check] with the sweep [held] stopped, then let go whatever [check] found. */
    private fun whileHeld(held: Held, check: () -> Unit) = try { check() } finally { held.go.countDown() }

    @Test
    fun aConversationWrittenWhileTheSweepDecidesIsNeverTheOneDeleted() {
        val held = Held()
        val cache = ChatCache(dir, { true }) { held.key(key) }
        oldConversation(channel)
        val sweep = held.start { dropOlderKeptOnce(cache, null, { false }) {} }
        val writer = Thread { cache.write(channel, snapshot()) }.also { it.isDaemon = true; it.start() }
        whileHeld(held) {
            writer.join(300)
            assertTrue("the write waits for the sweep's decision", writer.isAlive)
        }
        sweep.join(5_000); writer.join(5_000)
        assertEquals(snapshot(), cache.read(channel))
    }

    @Test
    fun peopleWrittenWhileTheSweepDecidesAreNeverTheOnesDeleted() {
        val held = Held()
        oldPeople(people { key })
        val cache = ChatCache(dir, { true }) { key }
        val sweep = held.start { dropOlderKeptOnce(cache, people { held.key(key) }, { false }) {} }
        val now = KeptPeople(users = listOf(KeptPerson.of(whole("u1", "alice"))))
        // The session's own store, another instance over the same file.
        val writer = Thread { people { key }.write(KEPT_PEOPLE, KeptPeople.serializer(), now) }.also { it.isDaemon = true; it.start() }
        whileHeld(held) {
            writer.join(300)
            assertTrue("the write waits for the sweep's decision", writer.isAlive)
        }
        sweep.join(5_000); writer.join(5_000)
        assertEquals(now, people { key }.read(KEPT_PEOPLE, KeptPeople.serializer()))
    }

    @Test
    fun theSweepRunsWherePruneDoesOffTheMainThreadAndIsRemembered() {
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        val body = app.substringAfter("fun chatCache(serverId: String)").substringBefore("\n    }\n")
        val launch = body.indexOf("appScope.launch(Dispatchers.IO)")
        val sweep = body.indexOf("dropOlderKeptOnce(cache, keptFiles(serverId)")
        val prune = body.indexOf("cache.prune()")
        assertTrue(body, launch >= 0 && sweep > launch && prune > sweep)
        assertTrue(body, body.contains("migrations.getBoolean(\"older_kept_dropped_\$safe\", false)"))
        assertTrue(body, body.contains("migrations.edit().putBoolean(\"older_kept_dropped_\$safe\", true)"))
    }
}
