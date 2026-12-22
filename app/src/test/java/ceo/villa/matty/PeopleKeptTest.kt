package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.KEPT_PEOPLE
import ceo.villa.matty.data.repo.KeptFiles
import ceo.villa.matty.data.repo.KeptPeople
import ceo.villa.matty.data.repo.KeptPerson
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.plugins.villanet.BannerShelf
import ceo.villa.matty.plugins.villanet.BoardsHeld
import ceo.villa.matty.plugins.villanet.BoardsShelf
import ceo.villa.matty.plugins.villanet.KEPT_VILLANET
import ceo.villa.matty.plugins.villanet.KeptPlugin
import ceo.villa.matty.plugins.villanet.VillaNetApi
import ceo.villa.matty.plugins.villanet.VnAccess
import ceo.villa.matty.plugins.villanet.VnBanner
import ceo.villa.matty.plugins.villanet.VnBanners
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnLeader
import ceo.villa.matty.plugins.villanet.keptSeedAllowed
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Collections
import javax.crypto.spec.SecretKeySpec

/**
 * People kept on disk, beside the messages: the users the app has loaded, and the plugin's boards
 * and banners with their tags. Shown at once at the next start, then checked with the server.
 */
class PeopleKeptTest {
    private val dir: File = Files.createTempDirectory("matty-kept").toFile()
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    @After fun stop() { scope.cancel(); dir.deleteRecursively() }

    private fun alice() = User("u-alice", "alice", firstName = "Alice", email = "alice@example.test", lastPictureUpdate = 11, updateAt = 1_000)
    private fun bob() = User("u-bob", "bob", firstName = "Bob", lastPictureUpdate = 22, updateAt = 2_000)

    @Test
    fun whatIsKeptComesBackOnlyForItsServerAndKind() {
        val kept = KeptFiles(dir, "server-1", { true }) { key }
        kept.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = listOf(alice(), bob()).map(KeptPerson::of)))
        assertEquals(listOf(alice(), bob()).map(KeptPerson::of), kept.read(KEPT_PEOPLE, KeptPeople.serializer())?.users)
        // Encrypted: no name, no address on disk.
        val raw = dir.listFiles().orEmpty().filter { it.isFile }.joinToString("") { it.readBytes().toString(Charsets.ISO_8859_1) }
        assertFalse(raw.contains("alice") || raw.contains("example.test"))
        // Another server's id, or the file moved under another kind, doesn't open.
        assertNull(KeptFiles(dir, "server-2", { true }) { key }.read(KEPT_PEOPLE, KeptPeople.serializer()))
        kept.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = listOf(KeptPerson.of(alice()))))
        File(dir, "$KEPT_PEOPLE.kept").copyTo(File(dir, "$KEPT_VILLANET.kept"), overwrite = true)
        assertNull(kept.read(KEPT_VILLANET, KeptPlugin.serializer()))
    }

    @Test
    fun nothingIsKeptWhileKeepRecentMessagesIsOffOrWithoutAKey() {
        KeptFiles(dir, "s", { false }) { key }.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = listOf(KeptPerson.of(alice()))))
        KeptFiles(dir, "s", { true }) { null }.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = listOf(KeptPerson.of(alice()))))
        assertTrue(dir.listFiles().orEmpty().none { it.isFile })
        KeptFiles(dir, "s", { true }) { key }.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = listOf(KeptPerson.of(alice()))))
        assertNull(KeptFiles(dir, "s", { false }) { key }.read(KEPT_PEOPLE, KeptPeople.serializer()))
        // Inside the server's own messages folder, so whatever wipes those wipes these.
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue(app.contains("KeptFiles(File(File(chatsDir, safe), \"kept\"), serverId, { settings.value.keepMessages }) { sessionStore.cacheKey() }"))
    }

    @Test
    fun statusesAndAccountsAreNeverKept() {
        val people = KeptPeople.serializer().descriptor
        assertEquals(listOf("v", "users"), (0 until people.elementsCount).map { people.getElementName(it) })
        val plugin = KeptPlugin.serializer().descriptor
        assertEquals(listOf("v", "boards", "boardsTag", "banners", "bannersTag"), (0 until plugin.elementsCount).map { plugin.getElementName(it) })
    }

    // ---- the people ----

    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile private var usersAnswer: List<User> = emptyList()
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        asked += "${req.method} ${req.url.encodedPath}" + (req.url.encodedQuery?.let { "?$it" } ?: "")
        val body = when {
            req.url.encodedPath.endsWith("/users/ids") -> MattermostJson.encodeToString(ListSerializer(User.serializer()), usersAnswer)
            req.url.encodedPath.endsWith("/users/status/ids") -> "[]"
            else -> "{}"
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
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

    private fun waitFor(what: String, test: () -> Boolean) = runBlocking {
        assertNotNull(what, withTimeoutOrNull(5_000) { while (!test()) delay(10); true })
    }

    @Test
    fun thePeopleAreShownAtOnceThenCheckedAndKeptAgain() = runBlocking {
        val kept = KeptFiles(dir, "s", { true }) { key }
        kept.write(KEPT_PEOPLE, KeptPeople.serializer(), KeptPeople(users = listOf(alice(), bob()).map(KeptPerson::of)))
        val client = MattermostClient("https://chat.example.test", "token", http)
        val settings = AppSettings(object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs
        })
        val server = SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = "me", username = "me", sealedToken = "")
        val repo = ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope, kept = kept)

        repo.bringBackPeople()
        // At once, before the server has been asked anything.
        assertEquals("alice", repo.users.value["u-alice"]?.username)
        assertEquals(22L, repo.users.value["u-bob"]?.lastPictureUpdate)
        assertTrue(asked.isEmpty())

        // Once the session is up: only who changed since the newest kept, in one request.
        usersAnswer = listOf(bob().copy(nickname = "Bobby", lastPictureUpdate = 33, updateAt = 3_000))
        repo.ready.value = true
        waitFor("the kept people checked with the server") { asked.any { it == "POST /api/v4/users/ids?since=2000" } }
        waitFor("a change taken") { repo.users.value["u-bob"]?.lastPictureUpdate == 33L }
        assertEquals("alice", repo.users.value["u-alice"]?.username)

        // Kept again a moment later, as they are now.
        repo.keepPeopleSoon()
        waitFor("kept again") { kept.read(KEPT_PEOPLE, KeptPeople.serializer())?.users?.firstOrNull { it.id == "u-bob" }?.nickname == "Bobby" }
    }

    private fun repoOn(kept: KeptFiles): ChatRepository {
        val client = MattermostClient("https://chat.example.test", "token", http)
        val settings = AppSettings(object : ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = NoPrefs
        })
        val server = SavedServer(id = "s", url = "https://chat.example.test", name = "Chat", userId = "me", username = "me", sealedToken = "")
        return ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope, kept = kept)
    }

    private val holiday = """{"emoji":"palm_tree","text":"On holiday","duration":"dont_clear"}"""

    /** What a person's whole record says that the kept file must never hold. */
    private val neverKept = listOf("alice@example.test", "On holiday", "Europe/Paris", "system_admin", "fr_FR", "email", "locale", "roles", "props", "timezone")

    private fun keptText(kept: KeptFiles): String = kept.read(KEPT_PEOPLE, JsonObject.serializer()).toString()

    @Test
    fun aKeptPersonHoldsOnlyWhatTheScreensShow() = runBlocking {
        val kept = KeptFiles(dir, "s", { true }) { key }
        val repo = repoOn(kept)
        repo.users.value = mapOf("u-alice" to alice().copy(
            lastName = "Doe", nickname = "Ali", position = "Engineer", roles = "system_user system_admin", locale = "fr_FR",
            timezone = mapOf("useAutomaticTimezone" to "false", "manualTimezone" to "Europe/Paris"), props = mapOf("customStatus" to holiday),
            createAt = 5, deleteAt = 0,
        ))
        repo.keepPeopleSoon()
        waitFor("kept") { kept.read(KEPT_PEOPLE, JsonObject.serializer()) != null }
        val person = kept.read(KEPT_PEOPLE, JsonObject.serializer())!!["users"]!!.jsonArray.single().jsonObject
        // Names (and mentions by them), the picture's version, whether it is a bot, its position,
        // and the times its name colour and the check with the server go by.
        assertEquals(
            setOf("id", "username", "first_name", "last_name", "nickname", "position", "last_picture_update", "is_bot", "bot_description", "create_at", "update_at", "delete_at"),
            person.keys,
        )
        val text = keptText(kept)
        neverKept.forEach { assertFalse("$it is kept: $text", text.contains(it)) }
        assertTrue(text.contains("Ali") && text.contains("Engineer"))
    }

    @Test
    fun anOldFileOfWholeRecordsIsWrittenAgainWithoutThemAtOnce() = runBlocking {
        val kept = KeptFiles(dir, "s", { true }) { key }
        val whole = MattermostJson.parseToJsonElement(
            """{"v":1,"users":[{"id":"u-alice","username":"alice","first_name":"Alice","email":"alice@example.test","locale":"fr_FR",""" +
                """"roles":"system_user system_admin","props":{"customStatus":${MattermostJson.encodeToString(kotlinx.serialization.serializer<String>(), holiday)}},""" +
                """"timezone":{"manualTimezone":"Europe/Paris"},"last_picture_update":11,"update_at":1000}]}""",
        ).jsonObject
        kept.write(KEPT_PEOPLE, JsonObject.serializer(), whole)
        assertTrue(keptText(kept).contains("alice@example.test"))
        val repo = repoOn(kept)
        repo.bringBackPeople()
        assertEquals("Alice", repo.users.value["u-alice"]?.firstName)
        assertEquals(11L, repo.users.value["u-alice"]?.lastPictureUpdate)
        // Never brought back as it was, and gone from the device before anything else happens.
        assertEquals("", repo.users.value["u-alice"]?.email)
        assertNull(repo.users.value["u-alice"]?.customStatus)
        val text = keptText(kept)
        neverKept.forEach { assertFalse("$it is still kept: $text", text.contains(it)) }
        assertTrue(text.contains("Alice"))
    }

    @Test
    fun aKeptPersonIsAskedForWheneverTheAppWouldAskForThem() = runBlocking {
        val kept = KeptFiles(dir, "s", { true }) { key }
        val alice = MattermostJson.encodeToJsonElement(User.serializer(), alice()).jsonObject
            .filterKeys { it in setOf("id", "username", "first_name", "last_picture_update", "update_at") }
        kept.write(KEPT_PEOPLE, JsonObject.serializer(), JsonObject(mapOf("v" to kotlinx.serialization.json.JsonPrimitive(2), "users" to kotlinx.serialization.json.JsonArray(listOf(JsonObject(alice))))))
        val repo = repoOn(kept)
        repo.bringBackPeople()
        assertEquals("alice", repo.users.value["u-alice"]?.username)
        // Unchanged since it was kept: the check with the server brings nothing back.
        usersAnswer = emptyList()
        repo.ready.value = true
        waitFor("the kept people checked with the server") { asked.any { it == "POST /api/v4/users/ids?since=1000" } }
        // Somebody kept, as a message, a profile or a direct message asks for them: their whole
        // record, as it would have been asked for without the kept file.
        usersAnswer = listOf(alice().copy(props = mapOf("customStatus" to holiday)))
        repo.ensureUsers(listOf("u-alice"))
        waitFor("asked afresh") { asked.any { it == "POST /api/v4/users/ids" } }
        waitFor("their status shown") { repo.users.value["u-alice"]?.customStatus?.text == "On holiday" }
        // Loaded fresh, they replace the kept one and are not asked for again.
        asked.clear()
        repo.ensureUsers(listOf("u-alice"))
        delay(300)
        assertTrue(asked.toString(), asked.none { it.startsWith("POST /api/v4/users/ids") })
    }

    // ---- the boards and banners ----

    private fun boardsOf(version: String) = VnBoards(version = version, allTime = listOf(VnLeader(rank = 1, title = "Dave", seconds = 60, userId = "u-dave")))

    @Test
    fun keptBoardsShowAtOnceAndTheFirstLookAsksWithTheirTag() = runBlocking {
        val calls = Channel<String>(Channel.UNLIMITED)
        val held = MutableStateFlow(BoardsHeld())
        var answer: VnBoards? = null
        val shelf = BoardsShelf(
            scope = this, clock = { 5_000_000L },
            fetch = { sent -> calls.send(sent ?: "(no tag)"); answer?.let { VillaNetApi.Tagged(it, "\"t2\"") } },
            held = held, jitter = { 0.0 }, spreadMs = 1, retryMs = 60_000,
        )
        shelf.seed(boardsOf("v1"), "\"t1\"")
        assertEquals("v1", held.value.boards?.version)
        assertEquals("\"t1\"", shelf.heldTag)
        // Kept, not read: the first look asks, with the kept tag; "that one still" keeps it.
        shelf.lookedAt()
        assertEquals("\"t1\"", withTimeout(2_000) { calls.receive() })
        repeat(5) { yield() }
        assertEquals("v1", held.value.boards?.version)
        // A copy in hand is never replaced by a kept one.
        answer = boardsOf("v2")
        shelf.reload()
        assertEquals("\"t1\"", withTimeout(2_000) { calls.receive() })
        repeat(5) { yield() }
        shelf.seed(boardsOf("v0"), "\"t0\"")
        assertEquals("v2", held.value.boards?.version)
        assertEquals("\"t2\"", shelf.heldTag)
        shelf.close()
    }

    @Test
    fun aKeptCopyBehindTheSnapshotsWordIsReadAgain() = runBlocking {
        val calls = Channel<String>(Channel.UNLIMITED)
        val held = MutableStateFlow(BoardsHeld())
        val shelf = BoardsShelf(
            scope = this, clock = { 5_000_000L },
            fetch = { sent -> calls.send(sent ?: "(no tag)"); VillaNetApi.Tagged(boardsOf("v9"), "\"t9\"") },
            held = held, jitter = { 0.0 }, spreadMs = 1, retryMs = 60_000,
        )
        shelf.seed(boardsOf("v1"), "\"t1\"")
        shelf.follow("v9")
        assertEquals("\"t1\"", withTimeout(2_000) { calls.receive() })
        withTimeout(2_000) { while (held.value.boards?.version != "v9") yield() }
        shelf.close()
    }

    @Test
    fun keptBannersShowAtOnceAndTheFirstProfileAsks() = runBlocking {
        val calls = Channel<String>(Channel.UNLIMITED)
        val held = MutableStateFlow<VnBanners?>(null)
        val shelf = BannerShelf(scope = this, fetch = { sent -> calls.send(sent ?: "(no tag)"); null }, held = held, jitter = { 0.0 }, spreadMs = 1)
        val banners = VnBanners("w1", mapOf("u-bob" to VnBanner("aaaaaaaaaaaaaaaa", "image/png")))
        shelf.follow("w1")
        shelf.seed(banners, "\"b1\"")
        assertEquals(banners, held.value)
        assertEquals("\"b1\"", shelf.heldTag)
        // The snapshot's word is the kept copy's: still, the first profile asks once, with the tag.
        val open = launch { shelf.profileOpen() }
        assertEquals("\"b1\"", withTimeout(2_000) { calls.receive() })
        repeat(5) { yield() }
        assertEquals(banners, held.value)
        open.cancel()
        // Vouched for now: the next profile asks nothing.
        val again = launch { shelf.profileOpen() }
        assertNull(withTimeoutOrNull(50) { calls.receive() })
        again.cancel()
        // Not over a copy in hand.
        shelf.seed(VnBanners("w0"), "\"b0\"")
        assertEquals(banners, held.value)
    }

    @Test
    fun whatAnotherVersionKeptIsShownAndReadAgainInFull() = runBlocking {
        // As 0.1.41 wrote it: no word of the medals, the Snoopers or the achievements it knew nothing of.
        val old = """{"v":1,"boards":{"version":"w1","monthLabel":"November 2026"},"boardsTag":"\"b1\"","banners":{"version":"w2"},"bannersTag":"\"b2\""}"""
        val kept = MattermostJson.decodeFromString(KeptPlugin.serializer(), old).forThisVersion()
        assertEquals("w1", kept.boards?.version)
        assertEquals("w2", kept.banners?.version)
        assertNull(kept.boardsTag)
        assertNull(kept.bannersTag)
        val tags = Channel<String?>(Channel.UNLIMITED)
        val held = MutableStateFlow(BoardsHeld())
        // The server still has the boards of that tag, and says so to whoever sends it.
        val whole = VnBoards(version = "w1", monthLabel = "November 2026", watchBoards = true)
        val shelf = BoardsShelf(
            scope = this, clock = { 0L }, held = held,
            fetch = { tag -> tags.send(tag); if (tag == "\"b1\"") null else VillaNetApi.Tagged(whole, "\"b1\"") },
        )
        shelf.seed(kept.boards!!, kept.boardsTag)
        shelf.lookedAt()
        assertEquals("asked for in full", null, withTimeout(2_000) { tags.receive() })
        assertEquals(whole, withTimeout(2_000) { held.first { it.boards?.watchBoards == true } }.boards)
        assertEquals("kept with its tag from then on", "\"b1\"", shelf.heldTag)
        // What this version kept goes back under its tags.
        val own = KeptPlugin(boards = whole, boardsTag = "\"b1\"", banners = VnBanners("w2"), bannersTag = "\"b2\"")
        assertEquals(own, MattermostJson.decodeFromString(KeptPlugin.serializer(), MattermostJson.encodeToString(KeptPlugin.serializer(), own)).forThisVersion())
        assertTrue(File("src/main/java/ceo/villa/matty/plugins/villanet/VillaNetPlugin.kt").readText().contains("it.read(KEPT_VILLANET, KeptPlugin.serializer())?.forThisVersion()"))
    }

    @Test
    fun keptBoardsAndBannersWaitForAnAccessThatLetsTheReaderRead() {
        val ok = VnAccess(access = "linked", configured = true)
        assertTrue(keptSeedAllowed(ok, outdated = false, closed = false))
        assertTrue(keptSeedAllowed(ok.copy(access = "letIn"), outdated = false, closed = false))
        assertFalse(keptSeedAllowed(ok.copy(access = "locked"), outdated = false, closed = false))
        assertFalse(keptSeedAllowed(ok.copy(access = "unknown"), outdated = false, closed = false))
        assertFalse(keptSeedAllowed(ok.copy(configured = false), outdated = false, closed = false))
        assertFalse(keptSeedAllowed(ok, outdated = true, closed = false))
        assertFalse(keptSeedAllowed(ok, outdated = false, closed = true))
        val plugin = File("src/main/java/ceo/villa/matty/plugins/villanet/VillaNetPlugin.kt").readText()
        // Through the shelves (never past the snapshot's word), and written a moment after a change, off the main thread.
        assertTrue(plugin.contains("boardShelf?.seed(it, k.boardsTag)"))
        assertTrue(plugin.contains("bannerShelf?.seed(it, k.bannersTag)"))
        assertTrue(plugin.contains("delay(KEEP_SOON_MS)"))
    }
}
