package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.ChannelMember
import ceo.villa.matty.data.api.CustomEmoji
import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostEmbed
import ceo.villa.matty.data.api.PostList
import ceo.villa.matty.data.api.PostMetadata
import ceo.villa.matty.data.api.Reaction
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.WsEvent
import ceo.villa.matty.data.repo.AHEAD_CHANNELS
import ceo.villa.matty.data.repo.AHEAD_EVERY_MS
import ceo.villa.matty.data.repo.AHEAD_PICTURES
import ceo.villa.matty.data.repo.AHEAD_VIDEOS
import ceo.villa.matty.data.repo.aheadVideos
import ceo.villa.matty.data.net.Measured
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.data.net.VideoStills
import ceo.villa.matty.data.net.measuredOf
import ceo.villa.matty.data.repo.ChatCache
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.PictureBudget
import ceo.villa.matty.data.repo.preloadEach
import ceo.villa.matty.data.repo.Timeline
import ceo.villa.matty.data.repo.aheadChannels
import ceo.villa.matty.data.repo.aheadPictures
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.Settings
import ceo.villa.matty.data.net.preloadAllowed
import ceo.villa.matty.ui.chat.olderMargin
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.spec.SecretKeySpec

/**
 * Load ahead: while Matty is in front, the newest page of the conversations most likely to be
 * opened next goes to the disk cache only (never into what is on screen, so nothing is read or
 * unread by it), an open conversation keeps one older page in hand, and pictures are fetched
 * ahead on a network that is not metered.
 */
class LoadAheadTest {
    private val base = "https://chat.example.test"
    private val dir: File = Files.createTempDirectory("matty-ahead").toFile()
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    /** Every request, as "METHOD path?query", with when it was made. */
    private val asked: MutableList<Pair<String, Long>> = Collections.synchronizedList(ArrayList())
    /** Each channel's newest page, by channel id. */
    private val pages = HashMap<String, PostList>()
    /** While set for a channel, its page waits for the latch before it is answered. */
    @Volatile private var hold: Pair<String, CountDownLatch>? = null
    @Volatile private var holding: CountDownLatch? = null
    /** While the teams are read. */
    @Volatile private var onTeams: () -> Unit = {}

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        val line = "${req.method} $path" + (req.url.encodedQuery?.let { "?$it" } ?: "")
        asked += line to System.nanoTime() / 1_000_000
        val body = when {
            path.matches(Regex(".*/channels/[a-z0-9]+/posts")) -> {
                val channel = path.substringAfter("/channels/").substringBefore("/posts")
                hold?.takeIf { it.first == channel }?.let { (_, latch) -> holding?.countDown(); latch.await(5, TimeUnit.SECONDS) }
                val page = if (req.url.queryParameter("before") != null) PostList() else pages[channel] ?: PostList()
                MattermostJson.encodeToString(PostList.serializer(), page)
            }
            path.endsWith("/users/me/teams") -> "[]".also { onTeams() }
            path.endsWith("/users/ids") || path.endsWith("/users/status/ids") || path.endsWith("/users/usernames") -> "[]"
            else -> "{}"
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    /** The phone's settings, in memory. */
    private class MapPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()
        override fun getAll(): Map<String, *> = values
        override fun getString(key: String?, defValue: String?) = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = values[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int) = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = values[key] as? Boolean ?: defValue
        override fun contains(key: String?) = key in values
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?) = apply { values[key!!] = value }
            override fun putStringSet(key: String?, value: MutableSet<String>?) = apply { values[key!!] = value }
            override fun putInt(key: String?, value: Int) = apply { values[key!!] = value }
            override fun putLong(key: String?, value: Long) = apply { values[key!!] = value }
            override fun putFloat(key: String?, value: Float) = apply { values[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { values[key!!] = value }
            override fun remove(key: String?) = apply { values.remove(key) }
            override fun clear() = apply { values.clear() }
            override fun commit() = true
            override fun apply() {}
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private val settings = AppSettings(object : ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = MapPrefs()
    })
    @Volatile private var keepOn = true
    private val cache = ChatCache(dir, { keepOn }) { key }
    private val preloaded: MutableList<List<String>> = Collections.synchronizedList(ArrayList())
    /** Each round's budget, as the repository handed it over. */
    private val budgets: MutableList<PictureBudget> = Collections.synchronizedList(ArrayList())
    /** The pictures actually fetched, one by one, through the same rules as ImagePreloads. */
    private val fetched: MutableList<String> = Collections.synchronizedList(ArrayList())
    @Volatile private var onPicture: suspend (String) -> Unit = {}
    /** The videos each round asked to have measured, and those actually measured, in order with the pictures. */
    private val toMeasure: MutableList<List<VideoStill>> = Collections.synchronizedList(ArrayList())
    private val measureBudgets: MutableList<PictureBudget> = Collections.synchronizedList(ArrayList())
    /** Videos whose shape the phone already knows. */
    @Volatile private var knownVideos: Set<String> = emptySet()
    @Volatile private var now = 10_000_000L

    private fun repo(): ChatRepository {
        val client = MattermostClient(base, "token", http)
        val server = SavedServer(id = "s", url = base, name = "Chat", userId = "me", username = "me", sealedToken = "")
        return ChatRepository(
            server, client, MattermostSocket(client, http, scope), settings, scope, cache,
            preloadPictures = { urls, budget, wanted ->
                preloaded += urls
                budgets += budget
                preloadEach(urls, budget, wanted) { u -> fetched += u; onPicture(u) }
            },
            videoShapeKnown = { it in knownVideos },
            measureVideos = { videos, budget, wanted ->
                toMeasure += videos
                measureBudgets += budget
                preloadEach(videos, budget, wanted) { v -> fetched += "measure:" + v.fileId; onPicture("measure:" + v.fileId) }
            },
            clock = { now },
        ).also { it.ready.value = true; it.appInForeground = true }
    }

    @After fun stop() { scope.cancel(); dir.deleteRecursively() }

    private fun id(name: String) = name.padEnd(26, '0')

    private fun page(channel: String, vararg at: Long, author: String = "u-alice", meta: PostMetadata = PostMetadata()): PostList {
        val posts = at.map { t -> Post(id = "p-${channel.take(8)}-$t", createAt = t, updateAt = t, userId = author, channelId = channel, message = "hello at $t", metadata = meta) }
        return PostList(order = posts.sortedByDescending { it.createAt }.map { it.id }, posts = posts.associateBy { it.id })
    }

    private fun postsAsked(): List<String> = synchronized(asked) { asked.map { it.first }.filter { "/posts" in it && "/channels/" in it } }

    @Test
    fun theSwitchIsOnByDefaultAndKept() {
        assertTrue(Settings().loadAhead)
        assertTrue(settings.value.loadAhead)
        settings.update { it.copy(loadAhead = false) }
        assertFalse(settings.value.loadAhead)
        val source = File("src/main/java/ceo/villa/matty/data/session/AppSettings.kt").readText()
        assertTrue(source.contains("loadAhead = p.getBoolean(\"load_ahead\", true)"))
        assertTrue(source.contains(".putBoolean(\"load_ahead\", s.loadAhead)"))
    }

    @Test
    fun unreadConversationsComeFirstThenTheMostRecentlyViewed() {
        val ch = listOf("quiet", "unread", "recent", "older", "open", "never", "gone", "left").associateWith { Channel(id = id(it), lastPostAt = 100) }.toMutableMap()
        ch["never"] = Channel(id = id("never"), lastPostAt = 0)
        ch["gone"] = Channel(id = id("gone"), lastPostAt = 100, deleteAt = 5)
        val members = mapOf(
            "quiet" to 50L, "unread" to 10L, "recent" to 300L, "older" to 200L, "open" to 400L, "never" to 500L, "gone" to 600L,
        ).map { (name, viewed) -> id(name) to ChannelMember(channelId = id(name), lastViewedAt = viewed) }.toMap()
        val picked = aheadChannels(ch.values, members, open = setOf(id("open"))) { c, _ -> c.id == id("unread") }
        // Unread first; then by when each was last viewed; never one on screen, one with nothing
        // in it, an archived one, or one the reader isn't a member of.
        assertEquals(listOf("unread", "recent", "older", "quiet").map(::id), picked.map { it.id })
        val many = (1..30).map { Channel(id = id("c$it"), lastPostAt = 1) }
        assertEquals(AHEAD_CHANNELS, aheadChannels(many, many.associate { it.id to ChannelMember(it.id) }, emptySet()) { _, _ -> false }.size)
        assertEquals(12, AHEAD_CHANNELS)
    }

    @Test
    fun theNewestPagesGoToTheDiskOnlyOneAfterAnother() = runBlocking {
        val r = repo()
        val unread = id("unread"); val recent = id("recent"); val older = id("older"); val open = id("open")
        r.channels.value = listOf(unread, recent, older, open).associateWith { Channel(id = it, lastPostAt = 300, totalMsgCount = 3) }
        val members = mapOf(
            unread to ChannelMember(unread, lastViewedAt = 10, msgCount = 1),
            recent to ChannelMember(recent, lastViewedAt = 300, msgCount = 3),
            older to ChannelMember(older, lastViewedAt = 200, msgCount = 3),
            open to ChannelMember(open, lastViewedAt = 400, msgCount = 3),
        )
        r.members.value = members
        r.timelines.value = mapOf(open to Timeline(order = emptyList(), loaded = true))
        listOf(unread, recent, older, open).forEach { pages[it] = page(it, 100, 200, 300) }

        val job = r.loadAhead()
        assertNotNull(job)
        withTimeout(10_000) { job!!.join() }

        assertEquals("unread first, then by last viewed; never the open one",
            listOf(unread, recent, older), postsAsked().map { it.substringAfter("/channels/").substringBefore("/posts") })
        // About every 250 ms, never all at once.
        val times = synchronized(asked) { asked.filter { "/channels/" in it.first && "/posts" in it.first }.map { it.second } }
        assertTrue("paced: $times", times.zipWithNext().all { (a, b) -> b - a >= 200 })
        // On disk, with a real watermark…
        val kept = cache.read(unread)
        assertEquals(3, kept?.posts?.size)
        assertEquals(300L, kept?.watermark)
        // …and nowhere in memory: nothing on screen, nothing read, nothing unread changed.
        assertEquals(setOf(open), r.timelines.value.keys)
        assertTrue(r.posts.value.isEmpty())
        assertEquals(members, r.members.value)
        assertFalse(synchronized(asked) { asked.any { "/view" in it.first } })
    }

    @Test
    fun aConversationNotNewerThanWhatIsKeptIsNotAskedAgain() = runBlocking {
        val r = repo()
        val same = id("same"); val newer = id("newer")
        cache.write(same, ChatCache.Snapshot(collapsed = false, posts = page(same, 500).ordered(), users = emptyList(), hasMoreOlder = true, watermark = 500, savedAt = 1))
        cache.write(newer, ChatCache.Snapshot(collapsed = false, posts = page(newer, 500).ordered(), users = emptyList(), hasMoreOlder = true, watermark = 500, savedAt = 1))
        r.channels.value = mapOf(same to Channel(id = same, lastPostAt = 500), newer to Channel(id = newer, lastPostAt = 600))
        r.members.value = mapOf(same to ChannelMember(same, lastViewedAt = 9), newer to ChannelMember(newer, lastViewedAt = 8))
        pages[newer] = page(newer, 500, 600)
        withTimeout(10_000) { r.loadAhead()!!.join() }
        assertEquals(listOf(newer), postsAsked().map { it.substringAfter("/channels/").substringBefore("/posts") })
        assertEquals(600L, cache.read(newer)?.watermark)
    }

    @Test
    fun nothingIsFetchedAheadWithoutKeptMessagesInTheBackgroundOrSwitchedOff() = runBlocking {
        val c = id("chan")
        fun setUp(r: ChatRepository) {
            r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
            r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        }
        pages[c] = page(c, 100)
        // "Keep recent messages" off: the pages would only be thrown away.
        keepOn = false
        repo().also(::setUp).loadAhead()?.join()
        keepOn = true
        // In the background.
        val back = repo().also(::setUp)
        back.appInForeground = false
        assertNull(back.loadAhead())
        // Switched off.
        settings.update { it.copy(loadAhead = false) }
        assertNull(repo().also(::setUp).loadAhead())
        settings.update { it.copy(loadAhead = true) }
        // A server closed behind the update page.
        val closed = repo().also(::setUp)
        closed.appNeeds.refused("Update Matty", "p")
        if (closed.appNeed.value != null) assertNull(closed.loadAhead())
        assertTrue("nothing was asked: ${postsAsked()}", postsAsked().isEmpty())
        assertNull(cache.read(c))
    }

    @Test
    fun aDeletionWhileThePageIsOutDropsTheWrite() = runBlocking {
        val r = repo()
        val c = id("chan")
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 200))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        val p = page(c, 100, 200)
        pages[c] = p
        val release = CountDownLatch(1)
        holding = CountDownLatch(1)
        hold = c to release
        val job = r.loadAhead()!!
        assertTrue(holding!!.await(5, TimeUnit.SECONDS))
        // The newest message is deleted while its page is on the way.
        val gone = p.ordered().first()
        r.handle(WsEvent("post_deleted", buildJsonObject { put("post", MattermostJson.encodeToString(Post.serializer(), gone.copy(deleteAt = 300))) }, buildJsonObject { put("channel_id", c) }, 3))
        release.countDown()
        withTimeout(10_000) { job.join() }
        assertNull("nothing that could hold the deleted message is written", cache.read(c))
    }

    @Test
    fun comingToTheFrontLoadsAheadAtMostEveryFiveMinutes() = runBlocking {
        val r = repo()
        val c = id("chan")
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        pages[c] = page(c, 100)
        withTimeout(10_000) { r.loadAhead()!!.join() }
        now += AHEAD_EVERY_MS - 1
        assertNull(r.cameToFront())
        now += 1
        assertNotNull(r.cameToFront())
        assertEquals(5 * 60_000L, AHEAD_EVERY_MS)
        val source = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue("the session manager tells the repository the app came to the front", source.contains("repo.cameToFront()"))
    }

    @Test
    fun theirPicturesAreFetchedAheadFromTheServerOnly() = runBlocking {
        val r = repo()
        val c = id("chan")
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        r.users.value = mapOf("u-alice" to User("u-alice", "alice", lastPictureUpdate = 7))
        val meta = PostMetadata(files = listOf(FileInfo(id = "f1", mimeType = "image/png", hasPreviewImage = true)))
        pages[c] = page(c, 100, meta = meta)
        withTimeout(10_000) { r.loadAhead()!!.join() }
        val urls = preloaded.flatten()
        assertTrue(urls.toString(), "$base/api/v4/users/u-alice/image?_=7" in urls)
        assertTrue(urls.toString(), "$base/api/v4/files/f1/preview" in urls)
    }

    @Test
    fun whichPicturesAndHowMany() {
        val origin = "https://chat.example.test"
        val og = { image: String -> PostEmbed("opengraph", "https://news.example.org/a", buildJsonObject { put("title", "News"); put("images", buildJsonArray { add(buildJsonObject { put("secure_url", image) }) }) }) }
        val posts = listOf(
            Post(id = "a", userId = "u-bob", message = "look :party_parrot: and :smile:", metadata = PostMetadata(
                files = listOf(FileInfo(id = "f-pic", mimeType = "image/jpeg", hasPreviewImage = true), FileInfo(id = "f-gif", mimeType = "image/gif", hasPreviewImage = true), FileInfo(id = "f-moves", mimeType = "image/webp", hasPreviewImage = true), FileInfo(id = "f-doc", mimeType = "application/pdf")),
                embeds = listOf(og("https://news.example.org/pic.jpg"), og("$origin/api/v4/image?url=x")),
                emojis = listOf(CustomEmoji(id = "e-cat", name = "cat")),
                reactions = listOf(Reaction(userId = "u-carol", postId = "a", emojiName = "dance")),
            )),
        )
        val custom = mapOf("party_parrot" to CustomEmoji(id = "e-pp", name = "party_parrot"), "dance" to CustomEmoji(id = "e-dance", name = "dance"))
        fun pictures(previews: Boolean) = aheadPictures(
            posts, custom,
            avatar = { u -> if (u == "u-dave") null else "$origin/u/$u" },
            preview = { f -> "$origin/f/$f" },
            emoji = { e -> "$origin/e/$e" },
            linkImage = { u -> u.takeIf { previews && it.startsWith(origin) } },
        )
        val all = pictures(previews = true)
        assertEquals(
            listOf("$origin/u/u-bob", "$origin/f/f-pic", "$origin/e/e-cat", "$origin/e/e-dance", "$origin/e/e-pp", "$origin/api/v4/image?url=x").sorted(),
            all.sorted(),
        )
        // Link previews off: none of theirs; and never another site's.
        assertFalse(pictures(previews = false).any { "image?url" in it || "news.example.org" in it })
        // At most 60 a round.
        val crowd = (1..100).map { Post(id = "p$it", userId = "u$it") }
        assertEquals(AHEAD_PICTURES, aheadPictures(crowd, emptyMap(), { "x/$it" }, { it }, { it }, { null }).size)
        assertEquals(60, AHEAD_PICTURES)
    }

    @Test
    fun picturesOnlyOnANetworkThatIsNotMeteredOutsideBatterySaver() {
        assertTrue(preloadAllowed(metered = false, powerSave = false))
        assertFalse(preloadAllowed(metered = true, powerSave = false))
        assertFalse(preloadAllowed(metered = false, powerSave = true))
        assertFalse("no network at all", preloadAllowed(metered = null, powerSave = false))
    }

    @Test
    fun anOpenConversationKeepsOneOlderPageAhead() = runBlocking {
        assertEquals(60, olderMargin(loadAhead = true))
        assertEquals(24, olderMargin(loadAhead = false))
        val c = id("chan")
        pages[c] = page(c, *(1L..60L).toList().toLongArray())
        val r = repo()
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 60))
        r.openChannel(c)
        assertNotNull("the next older page, right after the first", withTimeoutOrNull(5_000) {
            while (postsAsked().none { "before=" in it }) kotlinx.coroutines.delay(10); true
        })
        // Switched off: only what the screen asks for.
        settings.update { it.copy(loadAhead = false) }
        val c2 = id("other")
        pages[c2] = page(c2, *(1L..60L).toList().toLongArray())
        asked.clear()
        repo().openChannel(c2)
        Thread.sleep(400)
        assertFalse(postsAsked().any { "before=" in it })
        val screen = File("src/main/java/ceo/villa/matty/ui/chat/ChatScreen.kt").readText()
        assertTrue(screen.contains("state.layoutInfo.totalItemsCount - olderMargin(settings.loadAhead)"))
    }

    @Test
    fun theSwitchIsInTheChatSectionAndSaysWhatItNeeds() {
        val screen = File("src/main/java/ceo/villa/matty/ui/settings/SettingsScreen.kt").readText()
        val chat = screen.substringAfter("SectionLabel(\"Chat\")").substringBefore("SectionLabel(\"Voice\")")
        assertTrue(chat.contains("SwitchRow(\"Load ahead\", \"While Matty is open, the newest messages of your unread and recent conversations are fetched before you open them, and their pictures on a network that isn't metered, outside Battery Saver. Messages only while Keep recent messages is on\", s.loadAhead)"))
    }

    private fun withPictures(r: ChatRepository, c: String, count: Int, at: Long = 100) {
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = at))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        val meta = PostMetadata(files = (1..count).map { FileInfo(id = "f$at-$it", mimeType = "image/png", hasPreviewImage = true) })
        pages[c] = page(c, at, meta = meta)
    }

    @Test
    fun goingToTheBackgroundStopsTheRoundAndItsPictures() = runBlocking {
        val r = repo()
        val c = id("chan")
        withPictures(r, c, count = 5)
        // Matty goes to the background while the second picture is on its way.
        onPicture = { if (fetched.size == 2) r.appInForeground = false }
        val job = r.loadAhead()!!
        withTimeout(10_000) { job.join() }
        assertEquals("no picture after Matty went to the background: $fetched", 2, fetched.size)
        // Switched off while the pictures are on their way: the same.
        fetched.clear()
        val r2 = repo()
        withPictures(r2, id("other"), count = 5)
        onPicture = { if (fetched.size == 1) settings.update { it.copy(loadAhead = false) } }
        withTimeout(10_000) { r2.loadAhead()!!.join() }
        settings.update { it.copy(loadAhead = true) }
        assertEquals(fetched.toString(), 1, fetched.size)
    }

    @Test
    fun mattysScreenStoppingStopsTheRoundBeforeTheProcessCountsAsInTheBackground() = runBlocking {
        val r = repo()
        val c = id("chan")
        withPictures(r, c, count = 5)
        // Home is pressed while the second picture is on its way: the activity stops at once, and
        // Android counts the process as in the background only about 0.7 s later.
        onPicture = { if (fetched.size == 2) r.screenShown = false }
        val job = r.loadAhead()!!
        withTimeout(10_000) { job.join() }
        assertEquals("no picture after the screen stopped: $fetched", 2, fetched.size)
        assertTrue("the process still counts as in front", r.appInForeground)
        // Nothing starts while the screen is stopped; shown again, a round may start.
        now += AHEAD_EVERY_MS
        assertNull(r.loadAhead())
        assertNull(r.cameToFront())
        r.screenShown = true
        assertNotNull(r.cameToFront())
        // The activity tells the session manager, which tells the session on screen and each new one;
        // a plugin's thumbnails ahead follow the same rule.
        val activity = File("src/main/java/ceo/villa/matty/MainActivity.kt").readText()
        assertTrue(activity.contains("override fun onStart() {\n        super.onStart()\n        container.sessions.onScreen(true)"))
        assertTrue(activity.contains("override fun onStop() {\n        super.onStop()\n        if (!isChangingConfigurations) container.sessions.onScreen(false)"))
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue(app.contains("_current.value?.screenShown = shown"))
        assertTrue(app.contains("repo.screenShown = screenShown"))
        val plugin = File("src/main/java/ceo/villa/matty/plugins/villanet/VillaNetPlugin.kt").readText()
        val ahead = plugin.substring(plugin.indexOf("private fun loadAhead(a: VillaNetApi)"))
        val end = ahead.indexOf("\n    }\n")
        val body = ahead.substring(0, end)
        assertFalse(body, "appInForeground" in body)
        assertEquals(body, 3, Regex("r\\.aheadInFront").findAll(body).count())
    }

    @Test
    fun theRoundIsCancelledAtOnceWithAPictureOnItsWay() = runBlocking {
        // The picture being fetched stops too, not only the ones after it: the round's job is
        // cancelled the moment Matty goes to the background, or its screen stops.
        val stops = listOf<Pair<String, (ChatRepository) -> Unit>>(
            "background" to { it.appInForeground = false },
            "screen" to { it.screenShown = false },
        )
        for ((name, stop) in stops) {
            fetched.clear()
            val reached = kotlinx.coroutines.CompletableDeferred<Unit>()
            val never = kotlinx.coroutines.CompletableDeferred<Unit>()
            onPicture = { reached.complete(Unit); never.await() }
            val r = repo()
            withPictures(r, id(name), count = 5)
            val job = r.loadAhead()!!
            // The first picture is on its way, and the round's job has been handed back.
            withTimeout(10_000) { reached.await() }
            assertFalse(name, job.isCancelled)
            stop(r)
            assertTrue("$name: the round is cancelled with its picture on its way", job.isCancelled)
            withTimeout(10_000) { job.join() }
            assertEquals("$name: $fetched", 1, fetched.size)
        }
    }

    @Test
    fun oneRoundFetchesAtMostSixtyPicturesWhoeverAsksForThem() = runBlocking {
        val budget = PictureBudget()
        val got = ArrayList<String>()
        preloadEach((1..40).map { "https://chat.example.test/a/$it" }, budget, { true }) { got += it }
        preloadEach((1..40).map { "https://chat.example.test/b/$it" }, budget, { true }) { got += it }
        assertEquals("the conversations' pictures and a plugin's share one round's 60", AHEAD_PICTURES, got.size)
        // The session's first round shares the budget made with the session, which a plugin may
        // already have taken from; each later round has a budget of its own.
        val r = repo()
        val c = id("chan")
        val first = r.aheadBudget
        withPictures(r, c, count = 2, at = 100)
        withTimeout(10_000) { r.loadAhead()!!.join() }
        assertTrue(budgets.last() === first)
        withPictures(r, c, count = 2, at = 200)
        withTimeout(10_000) { r.loadAhead()!!.join() }
        assertEquals(2, budgets.size)
        assertTrue("a new round, a new budget", budgets.last() !== first)
        assertTrue("which the plugins take from", budgets.last() === r.aheadBudget)
    }

    @Test
    fun whichVideosAreMeasuredAndHowMany() {
        val posts = listOf(
            Post(id = "a", userId = "u-bob", metadata = PostMetadata(files = listOf(
                FileInfo(id = "v-bare", mimeType = "video/mp4"),
                FileInfo(id = "v-webm", extension = "webm", mimeType = "audio/webm"),
                FileInfo(id = "v-sized", mimeType = "video/mp4", width = 1920, height = 1080),
                FileInfo(id = "v-known", mimeType = "video/quicktime"),
                FileInfo(id = "f-pic", mimeType = "image/jpeg", hasPreviewImage = true),
                FileInfo(id = "f-song", mimeType = "audio/mpeg"),
            ))),
            // The same video in another post is measured once.
            Post(id = "b", userId = "u-carol", metadata = PostMetadata(files = listOf(FileInfo(id = "v-bare", mimeType = "video/mp4")))),
        )
        val videos = aheadVideos(posts, known = { it == "v-known" }, url = { "$base/api/v4/files/$it" })
        assertEquals(listOf(VideoStill("v-bare", "$base/api/v4/files/v-bare"), VideoStill("v-webm", "$base/api/v4/files/v-webm")), videos)
        // At most 12 a round, the known ones not counted.
        val crowd = (1..30).map { Post(id = "p$it", metadata = PostMetadata(files = listOf(FileInfo(id = "v$it", mimeType = "video/mp4")))) }
        val some = aheadVideos(crowd, known = { it == "v1" }, url = { it })
        assertEquals(AHEAD_VIDEOS, some.size)
        assertEquals("v2", some.first().fileId)
        assertEquals(12, AHEAD_VIDEOS)
    }

    @Test
    fun aVideoWhoseHeaderCantBeReadIsNotReadAgainUntilMattyStartsAgain() {
        // A cut connection says nothing about the video; an unreadable header or one past its budget does.
        assertEquals(Measured.Size(1080, 1920), measuredOf(1080 to 1920, interrupted = false, starved = false))
        assertEquals(Measured.Again, measuredOf(null, interrupted = true, starved = false))
        assertEquals(Measured.Again, measuredOf(1080 to 1920, interrupted = true, starved = true))
        assertEquals(Measured.Unreadable, measuredOf(null, interrupted = false, starved = false))
        assertEquals(Measured.Unreadable, measuredOf(1080 to 1920, interrupted = false, starved = true))
        val prefs = MapPrefs()
        val stills = VideoStills({ okhttp3.OkHttpClient() }, prefs)
        val posts = listOf("v-bad", "v-cut", "v-good").map { Post(id = it, metadata = PostMetadata(files = listOf(FileInfo(id = it, mimeType = "video/mp4")))) }
        fun round() = aheadVideos(posts, stills::nothingToMeasure, { it }, limit = 1).map { it.fileId }
        assertEquals(listOf("v-bad"), round())
        stills.record("v-bad", Measured.Unreadable)
        // Its slot goes to the next one; a cut read keeps its place and is read again.
        assertEquals(listOf("v-cut"), round())
        stills.record("v-cut", Measured.Again)
        assertEquals(listOf("v-cut"), round())
        stills.record("v-cut", Measured.Size(1080, 1920))
        assertEquals(listOf("v-good"), round())
        assertEquals(1080f / 1920f, stills.aspect("v-cut"))
        // Kept in memory only: Matty started again reads it again; so does a wipe.
        assertTrue(VideoStills({ okhttp3.OkHttpClient() }, prefs).let { !it.nothingToMeasure("v-bad") })
        stills.forget()
        assertEquals(listOf("v-bad"), round())
        // The still is not given up on: a still taken later still measures it.
        assertFalse(stills.known("v-bad"))
        val code = File("src/main/java/ceo/villa/matty/data/net/VideoStills.kt").readText()
        assertTrue(code.contains("readSize(source).let { measuredOf(it, source.interrupted, source.starved) }"))
        // Whatever the read came to is kept, an unreadable header too: the last thing measure() does.
        assertTrue(code.contains("        }\n        record(still.fileId, measured)\n    }\n"))
        assertTrue(code.contains("if (nothingToMeasure(still.fileId) || !TransportPolicy.isAllowed(still.url)) return"))
    }

    @Test
    fun theirVideosAreMeasuredFirstFromTheSameBudgetAsThePictures() = runBlocking {
        val r = repo()
        val c = id("chan")
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        knownVideos = setOf("v-known")
        val files = listOf(FileInfo(id = "v1", mimeType = "video/mp4"), FileInfo(id = "v-known", mimeType = "video/mp4"), FileInfo(id = "v-sized", mimeType = "video/mp4", width = 1280, height = 720)) +
            (1..70).map { FileInfo(id = "f$it", mimeType = "image/png", hasPreviewImage = true) }
        pages[c] = page(c, 100, meta = PostMetadata(files = files))
        withTimeout(10_000) { r.loadAhead()!!.join() }
        assertEquals(listOf(listOf(VideoStill("v1", "$base/api/v4/files/v1"))), toMeasure.toList())
        assertTrue("one budget for the round", measureBudgets.single() === budgets.single())
        assertEquals("measured before any picture: $fetched", "measure:v1", fetched.first())
        assertEquals("the video counts as one of the 60", AHEAD_PICTURES, fetched.size)
    }

    @Test
    fun noVideoIsMeasuredInTheBackgroundOrSwitchedOff() = runBlocking {
        val meta = PostMetadata(files = listOf(FileInfo(id = "v1", mimeType = "video/mp4"), FileInfo(id = "v2", mimeType = "video/mp4")))
        val r = repo()
        val c = id("chan")
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        r.users.value = mapOf("u-alice" to User("u-alice", "alice", lastPictureUpdate = 7))
        pages[c] = page(c, 100, meta = meta)
        // Matty goes to the background while the first one is measured: no second one, and no picture.
        onPicture = { if (it == "measure:v1") r.appInForeground = false }
        val job = r.loadAhead()!!
        withTimeout(10_000) { job.join() }
        assertEquals(listOf("measure:v1"), fetched.toList())
        // Load ahead switched off: nothing at all.
        val r2 = repo()
        r2.channels.value = r.channels.value
        r2.members.value = r.members.value
        fetched.clear()
        toMeasure.clear()
        settings.update { it.copy(loadAhead = false) }
        assertNull(r2.loadAhead())
        assertTrue(toMeasure.isEmpty() && fetched.isEmpty())
    }

    @Test
    fun theVideosAreMeasuredByTheSameRulesAsThePictures() {
        val preloads = File("src/main/java/ceo/villa/matty/data/net/ImagePreloads.kt").readText()
        assertTrue(preloads.contains("preloadEach(videos, budget, { wanted() && allowed() }) { video -> stills().measure(video) }"))
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue(app.contains("videoShapeKnown = c.videoStills::nothingToMeasure,"))
        assertTrue(app.contains("measureVideos = { videos, budget, wanted -> c.preloads.measure(videos, budget, wanted) },"))
        assertTrue(app.contains("ceo.villa.matty.data.net.ImagePreloads(app, { imageLoader }) { videoStills }"))
    }

    @Test
    fun thePluginsThumbnailsStopInTheBackgroundAndShareTheRound() {
        val preloads = File("src/main/java/ceo/villa/matty/data/net/ImagePreloads.kt").readText()
        assertTrue(preloads.contains("preloadEach(urls, budget, { wanted() && allowed() })"))
        val app = File("src/main/java/ceo/villa/matty/MattyApp.kt").readText()
        assertTrue(app.contains("preloadPictures = { urls, budget, wanted -> c.preloads.load(urls, budget, wanted) },"))
        val plugin = File("src/main/java/ceo/villa/matty/plugins/villanet/VillaNetPlugin.kt").readText()
        assertTrue(plugin.contains("c.preloads.load(thumbs, r.aheadBudget) { api === a && repo === r && r.aheadInFront && c.settings.value.loadAhead }"))
        val back = plugin.substringAfter("override fun onForeground(foreground: Boolean) {").substringBefore("\n    }\n")
        assertTrue("minimised, the thumbnails stop at once", back.contains("if (!foreground) thumbsAhead?.cancel()"))
    }

    @Test
    fun linkPreviewPicturesAreFetchedAheadOnlyWhileLinkPreviewsAreOn() = runBlocking {
        // The server's own copy of a link preview's picture, so only the switch decides.
        val image = "$base/static/og-picture.png"
        val og = PostEmbed("opengraph", "https://news.example.org/a", buildJsonObject {
            put("title", "News"); put("images", buildJsonArray { add(buildJsonObject { put("secure_url", image) }) })
        })
        for (previews in listOf(false, true)) {
            settings.update { it.copy(linkPreviews = previews) }
            preloaded.clear()
            val r = repo()
            val c = id(if (previews) "on" else "off")
            r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
            r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
            pages[c] = page(c, 100, meta = PostMetadata(embeds = listOf(og)))
            withTimeout(10_000) { r.loadAhead()!!.join() }
            assertEquals("link previews ${if (previews) "on" else "off"}: ${preloaded.flatten()}", previews, image in preloaded.flatten())
        }
        settings.update { it.copy(linkPreviews = true) }
    }

    @Test
    fun anEditWhileThePageIsOutDropsTheWrite() = runBlocking {
        val r = repo()
        val c = id("chan")
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 200))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 1))
        val p = page(c, 100, 200)
        pages[c] = p
        val release = CountDownLatch(1)
        holding = CountDownLatch(1)
        hold = c to release
        val job = r.loadAhead()!!
        assertTrue(holding!!.await(5, TimeUnit.SECONDS))
        // The newest message is edited while its page is on the way.
        val edited = p.ordered().first().let { it.copy(message = "edited", updateAt = 300, editAt = 300) }
        r.handle(WsEvent("post_edited", buildJsonObject { put("post", MattermostJson.encodeToString(Post.serializer(), edited)) }, buildJsonObject { put("channel_id", c) }, 3))
        release.countDown()
        withTimeout(10_000) { job.join() }
        assertNull("nothing that holds the message as it was is written", cache.read(c))
    }

    @Test
    fun aConversationOpenedFromWhatWasKeptGetsItsOlderPageAhead() = runBlocking {
        val c = id("chan")
        val kept = page(c, *(41L..100L).toList().toLongArray())
        cache.write(c, ChatCache.Snapshot(collapsed = false, posts = kept.ordered(), users = emptyList(), hasMoreOlder = true, watermark = 100, savedAt = 1))
        pages[c] = kept
        val r = repo()
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 100))
        r.openChannel(c)
        assertTrue("shown from what was kept", r.timelines.value[c]?.order?.isNotEmpty() == true)
        assertNotNull("the next older page, right after: ${postsAsked()}", withTimeoutOrNull(5_000) {
            while (postsAsked().none { "before=" in it }) kotlinx.coroutines.delay(10); true
        })
    }

    @Test
    fun whatIsKeptSaysWhereMessagesMayBeMissing() = runBlocking {
        val c = id("chan")
        val r = repo()
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 200))
        // The connection was lost after the first; the second came by itself on the next one.
        val kept = ChatCache.Snapshot(collapsed = false, posts = page(c, 100, 200).ordered(), users = emptyList(), hasMoreOlder = false, watermark = 100, savedAt = 1, gap = 100)
        cache.write(c, kept)
        val release = CountDownLatch(1)
        holding = CountDownLatch(1)
        hold = c to release
        val opening = launch(Dispatchers.IO) { r.openChannel(c) }
        assertTrue(holding!!.await(5, TimeUnit.SECONDS))
        assertEquals(mapOf(c to 100L), r.gaps.value)
        // Kept again, still not knowing what was missed.
        val live = page(c, 300).ordered().first()
        r.handle(WsEvent("posted", buildJsonObject { put("post", MattermostJson.encodeToString(Post.serializer(), live)) }, buildJsonObject { put("channel_id", c) }, 3))
        assertNotNull(withTimeoutOrNull(5_000) { while (cache.read(c)?.posts?.size != 3) kotlinx.coroutines.delay(20); true })
        assertEquals(100L, cache.read(c)!!.gap)
        pages[c] = page(c, 150)
        release.countDown()
        withTimeout(10_000) { opening.join() }
        assertEquals(emptyMap<String, Long>(), r.gaps.value)
        assertEquals(listOf(300L, 200L, 150L, 100L), r.timelines.value[c]!!.order.map { r.posts.value[it]!!.createAt })
        assertNotNull(withTimeoutOrNull(5_000) { while (cache.read(c)?.posts?.size != 4) kotlinx.coroutines.delay(20); true })
        assertNull(cache.read(c)!!.gap)
    }

    @Test
    fun whatIsDeletedWhileMattyCatchesUpDoesNotComeBackFromTheDisk() = runBlocking {
        val (c, other) = id("chan") to id("other")
        val r = repo()
        r.channels.value = listOf(c, other).associateWith { Channel(id = it, lastPostAt = 300) }
        pages[c] = page(c, 100, 200, 300)
        r.openChannel(c)
        r.openChannel(other)
        assertNotNull(withTimeoutOrNull(5_000) { while (cache.read(c)?.posts?.size != 3) kotlinx.coroutines.delay(20); true })
        val gone = pages[c]!!.ordered()[1].copy(deleteAt = 400, updateAt = 400)
        // Told of before the list is dropped, too late for what is kept to be written again.
        onTeams = { r.handle(WsEvent("post_deleted", buildJsonObject { put("post", MattermostJson.encodeToString(Post.serializer(), gone)) }, buildJsonObject { put("channel_id", c) }, 3)) }
        r.resync()
        assertNull(r.timelines.value[c])
        assertEquals(3, cache.read(c)!!.posts.size)
        pages[c] = PostList(order = listOf(gone.id), posts = mapOf(gone.id to gone))
        r.openChannel(c)
        assertEquals(listOf(300L, 100L), r.timelines.value[c]!!.order.map { r.posts.value[it]!!.createAt })
        assertNotNull(withTimeoutOrNull(5_000) { while (cache.read(c)?.posts?.size != 2) kotlinx.coroutines.delay(20); true })
    }

    // ---- the people in what is kept ----

    /** The text [channelId]'s kept file holds, opened with the key. */
    private fun plain(channelId: String): String {
        val raw = File(dir, "$channelId.bin").readBytes()
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(channelId.toByteArray())
        return String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }

    /** Alice's whole record, as the server sends it. */
    private fun alice() = User(
        id = "u-alice", username = "alice", firstName = "Alice", email = "alice@example.test", roles = "system_user system_admin",
        locale = "fr_FR", timezone = mapOf("useAutomaticTimezone" to "false", "manualTimezone" to "Europe/Paris"),
        props = mapOf("customStatus" to """{"emoji":"palm_tree","text":"On holiday","duration":"dont_clear"}"""),
        lastPictureUpdate = 11, createAt = 5, updateAt = 1_000,
    )

    @Test
    fun aRoundKeepsItsWritersOnlyAsKeptPeople() = runBlocking {
        val r = repo()
        val c = id("chan")
        r.users.value = mapOf("u-alice" to alice())
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 300))
        r.members.value = mapOf(c to ChannelMember(c, lastViewedAt = 9))
        pages[c] = page(c, 100, 200, 300)
        withTimeout(10_000) { r.loadAhead()!!.join() }
        val text = plain(c)
        assertTrue(text, text.contains("\"alice\"") && text.contains("\"Alice\""))
        for (never in listOf("alice@example.test", "On holiday", "palm_tree", "Europe/Paris", "system_admin", "fr_FR")) {
            assertFalse("$never is kept: $text", text.contains(never))
        }
        // Each person only as a kept person: nothing else is there, not even empty.
        val person = MattermostJson.parseToJsonElement(text).let { (it as kotlinx.serialization.json.JsonObject)["users"] as kotlinx.serialization.json.JsonArray }
            .single() as kotlinx.serialization.json.JsonObject
        val keptKeys = ceo.villa.matty.data.repo.KeptPerson.serializer().descriptor.let { d -> (0 until d.elementsCount).map { d.getElementName(it) }.toSet() }
        assertEquals(keptKeys, person.keys)
    }

    @Test
    fun peopleBroughtBackWithAConversationAreAskedForAgain() = runBlocking {
        val c = id("chan")
        val kept = page(c, 100, 200)
        cache.write(c, ChatCache.Snapshot(collapsed = false, posts = kept.ordered(), users = listOf(alice()), hasMoreOlder = false, watermark = 200, savedAt = 1))
        pages[c] = kept
        val r = repo()
        r.channels.value = mapOf(c to Channel(id = c, lastPostAt = 200))
        r.openChannel(c)
        // Her name and picture at once, from what was kept.
        assertEquals("alice", r.users.value["u-alice"]?.username)
        assertEquals(11L, r.users.value["u-alice"]?.lastPictureUpdate)
        assertEquals("", r.users.value["u-alice"]?.email)
        // The server's answer brought nothing (as when it cannot be reached): she is still as kept,
        // so whatever asks for her next asks the server for her whole record.
        assertNotNull(withTimeoutOrNull(5_000) { while (synchronized(asked) { asked.none { it.first.endsWith("/users/ids") } }) kotlinx.coroutines.delay(10); true })
        asked.clear()
        r.ensureUsers(listOf("u-alice"))
        assertNotNull("asked for afresh: $asked", withTimeoutOrNull(5_000) {
            while (synchronized(asked) { asked.none { it.first == "POST /api/v4/users/ids" } }) kotlinx.coroutines.delay(10); true
        })
    }

    @Test
    fun theNoticesSayWhatGoingToTheBackgroundStops() {
        fun doc(name: String) = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "docs/$name") }.first { it.isFile }
            .readText().replace(Regex("\\s+"), " ")
        val privacy = doc("PRIVACY.md")
        val features = doc("FEATURES.md")
        // Reads already on their way finish: nothing more is asked, and no more pictures fetched.
        for (text in listOf(privacy, features)) assertFalse(text.contains("stops as soon as Matty goes to the background"))
        assertTrue(privacy.contains("Once Matty is in the background, loading ahead asks for nothing more and fetches no more pictures; answers already on their way may still arrive."))
        assertTrue(features.contains("once Matty is in the background, nothing more is asked ahead and no more pictures are fetched"))
    }
}
