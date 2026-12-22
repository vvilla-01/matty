package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostList
import ceo.villa.matty.data.repo.ChatCache
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.PagedTo
import ceo.villa.matty.data.repo.Timeline
import ceo.villa.matty.data.repo.pageMissing
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.ui.chat.JUMP_MAX
import ceo.villa.matty.ui.chat.JUMP_PAGE
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Collections
import javax.crypto.spec.SecretKeySpec

/**
 * A jump to a message further back pages the channel's timeline back, 200 messages a page, until
 * the message is there, and no further than 1,000 messages: the timeline stays one stretch from
 * the newest message back.
 */
class LoadUntilTest {
    private val base = "https://chat.example.test"
    private val channel = "c".padEnd(26, '0')
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    /** The channel's messages, oldest first: message i was posted at 1,000 + i. */
    private var all: List<Post> = emptyList()
    /** The channel's pages asked for, as their query. */
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** The channel's newest page, and what changed since, answer 504 while these are set. */
    @Volatile private var newestFails = false
    @Volatile private var sinceFails = false

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        if (path.endsWith("/channels/$channel/posts")) {
            asked += req.url.encodedQuery.orEmpty()
        }
        val since = req.url.queryParameter("since")?.toLong()
        val fails = path.endsWith("/channels/$channel/posts") &&
            (if (since != null) sinceFails else newestFails && req.url.queryParameter("before") == null)
        val body = when {
            fails -> "{}"
            path.endsWith("/channels/$channel/posts") && since != null -> {
                // What changed since takes a moment to answer, as over a network.
                Thread.sleep(300)
                val page = all.filter { it.updateAt > since }
                MattermostJson.encodeToString(PostList.serializer(), PostList(order = page.reversed().map { it.id }, posts = page.associateBy { it.id }))
            }
            path.endsWith("/channels/$channel/posts") -> {
                val per = req.url.queryParameter("per_page")!!.toInt()
                val before = req.url.queryParameter("before")
                val end = if (before == null) all.size else all.indexOfFirst { it.id == before }
                val page = all.subList(maxOf(0, end - per), maxOf(0, end))
                MattermostJson.encodeToString(PostList.serializer(), PostList(order = page.reversed().map { it.id }, posts = page.associateBy { it.id }))
            }
            path.endsWith("/users/ids") || path.endsWith("/users/status/ids") || path.endsWith("/users/usernames") -> "[]"
            else -> "{}"
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(if (fails) 504 else 200).message("OK")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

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

    private val dir: File = Files.createTempDirectory("matty-load-until").toFile()
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val cache = ChatCache(dir, { true }) { key }

    @After fun stop() { scope.cancel(); dir.deleteRecursively() }

    private fun id(i: Int) = "p" + i.toString().padStart(25, '0')

    /** A channel of [count] messages by Alice, Bob and Carol, opened at its newest 60 as the chat opens it. */
    private fun opened(count: Int): ChatRepository {
        val who = listOf("u-alice", "u-bob", "u-carol")
        all = (0 until count).map { i -> Post(id = id(i), createAt = 1_000L + i, updateAt = 1_000L + i, userId = who[i % 3], channelId = channel, message = "message $i") }
        val client = MattermostClient(base, "token", http)
        val server = SavedServer(id = "s", url = base, name = "Chat", userId = "u-erin", username = "erin", sealedToken = "")
        val r = ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope)
        r.ready.value = true
        r.channels.value = mapOf(channel to Channel(id = channel))
        val newest = all.takeLast(60)
        r.posts.value = newest.associateBy { it.id }
        r.timelines.value = mapOf(channel to Timeline(order = newest.reversed().map { it.id }, hasMoreOlder = count > 60, loaded = true))
        return r
    }

    /** A channel of [count] messages whose timeline is not in memory, with messages kept on the device. */
    private fun withCache(count: Int): ChatRepository {
        all = (0 until count).map { i -> Post(id = id(i), createAt = 1_000L + i, updateAt = 1_000L + i, userId = "u-alice", channelId = channel, message = "message $i") }
        val client = MattermostClient(base, "token", http)
        val server = SavedServer(id = "s", url = base, name = "Chat", userId = "u-erin", username = "erin", sealedToken = "")
        val r = ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope, cache)
        r.ready.value = true
        r.channels.value = mapOf(channel to Channel(id = channel))
        return r
    }

    /** Messages 190 to 249 kept on the device in an earlier session, brought up to date at 1,249. */
    private fun savedCopy() = cache.write(channel, ChatCache.Snapshot(
        collapsed = false, posts = all.subList(190, 250).reversed(), users = emptyList(), hasMoreOlder = true, watermark = 1_249, savedAt = 1,
    ))

    private fun order(r: ChatRepository) = r.timelines.value.getValue(channel).order

    /** No holes: the timeline is the channel's newest messages, newest first, one after another. */
    private fun assertOneStretch(r: ChatRepository) {
        val o = order(r)
        assertEquals(all.reversed().take(o.size).map { it.id }, o)
    }

    @Test
    fun aMessageAlreadyInTheWindowNeedsNoPage() = runBlocking {
        val r = opened(500)
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadUntil(channel, id(470), 1_470) })
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aChannelJustOpenedIsWaitedForBeforePaging() = runBlocking {
        val r = opened(500)
        val held = r.timelines.value
        // A channel opened with the jump: no timeline yet, then its newest page on its way.
        r.timelines.value = emptyMap()
        val paged = async { r.loadUntil(channel, id(300), 1_300) }
        yield()
        assertFalse(paged.isCompleted)
        r.timelines.value = mapOf(channel to Timeline(loading = true))
        yield()
        assertFalse(paged.isCompleted)
        r.timelines.value = held
        assertEquals(PagedTo.Found, withTimeout(10_000) { paged.await() })
        assertEquals(1, asked.size)
        assertOneStretch(r)
    }

    @Test
    fun aMessageFurtherBackIsPagedToTwoHundredAtATime() = runBlocking {
        val r = opened(1_500)
        // 60 held, then 200 and 200: message 1,100 is in the second page.
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadUntil(channel, id(1_100), 1_000L + 1_100) })
        assertEquals(2, asked.size)
        assertTrue(asked.all { "per_page=$JUMP_PAGE" in it })
        assertTrue(asked[0], "before=${id(1_440)}" in asked[0])
        assertTrue(asked[1], "before=${id(1_240)}" in asked[1])
        assertEquals(460, order(r).size)
        assertOneStretch(r)
        assertTrue(r.timelines.value.getValue(channel).hasMoreOlder)
    }

    @Test
    fun pagingStopsAtAThousandMessages() = runBlocking {
        val r = opened(3_000)
        assertEquals(PagedTo.TooFar, withTimeout(10_000) { r.loadUntil(channel, id(5), 1_005) })
        assertEquals(JUMP_MAX / JUMP_PAGE, asked.size)
        assertEquals(5, asked.size)
        assertEquals(60 + JUMP_MAX, order(r).size)
        assertOneStretch(r)
    }

    @Test
    fun aMessageNotInTheChannelsListStopsAtTheChannelsStart() = runBlocking {
        val r = opened(300)
        // Not known when it was posted: paged to the start (a last, short page), then not there.
        assertEquals(PagedTo.NotThere, withTimeout(10_000) { r.loadUntil(channel, "gone".padEnd(26, '0')) })
        assertEquals(2, asked.size)
        assertEquals(300, order(r).size)
        assertFalse(r.timelines.value.getValue(channel).hasMoreOlder)
        assertOneStretch(r)
    }

    @Test
    fun aMessageOlderThanWhatIsHeldButMissingIsNotPagedFor() = runBlocking {
        val r = opened(2_000)
        // A reply under collapsed threads, say: posted after the oldest message held, yet not in the list.
        assertEquals(PagedTo.NotThere, withTimeout(10_000) { r.loadUntil(channel, "reply".padEnd(26, '0'), 1_000L + 1_950) })
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aJumpToAMessageNewerThanTheSavedCopyFindsIt() = runBlocking {
        val r = withCache(300)
        savedCopy()
        // As the chat does: the channel opens from its saved copy, and the jump asks for message 280,
        // posted after that copy was saved, while the channel is still asking what changed since.
        val open = launch { r.openChannel(channel) }
        val result = withTimeout(10_000) { r.loadUntil(channel, id(280), 1_280) }
        open.join()
        assertEquals(PagedTo.Found, result)
        assertOneStretch(r)
        assertTrue("never paged back for it", asked.none { "per_page=$JUMP_PAGE" in it })
    }

    @Test
    fun aMessageNewerThanTheNewestHeldIsCaughtUpTo() = runBlocking {
        val r = opened(300)
        // Held: messages 190 to 249, live; 250 to 299 were posted while the socket was away.
        val held = all.subList(190, 250)
        r.posts.value = held.associateBy { it.id }
        r.timelines.value = mapOf(channel to Timeline(order = held.reversed().map { it.id }, hasMoreOlder = true, loaded = true))
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadUntil(channel, id(280), 1_280) })
        assertEquals(1, asked.size)
        assertTrue(asked.single(), "since=1249" in asked.single())
        assertOneStretch(r)
    }

    @Test
    fun aJumpWhoseCatchUpFailsSaysSoInsteadOfNotThere() = runBlocking {
        val r = withCache(300)
        savedCopy()
        sinceFails = true
        val open = launch { r.openChannel(channel) }
        assertEquals(PagedTo.Failed, withTimeout(10_000) { r.loadUntil(channel, id(280), 1_280) })
        open.join()
    }

    @Test
    fun aJumpWhileTheSavedCopyIsBehindCatchesUpFirst() = runBlocking {
        val r = withCache(300)
        savedCopy()
        // The channel opened from its saved copy while the server could not be reached: it is still behind.
        sinceFails = true
        r.openChannel(channel)
        sinceFails = false
        asked.clear()
        // When message 280 was posted is not known: only what changed since brings it.
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadUntil(channel, id(280), 0) })
        assertEquals(asked.toString(), 1, asked.count { "since=" in it })
        assertTrue("never paged back for it", asked.none { "per_page=$JUMP_PAGE" in it })
        assertOneStretch(r)
    }

    @Test
    fun aJumpToASavedMessageNeedsNoCatchUp() = runBlocking {
        val r = withCache(300)
        savedCopy()
        // Opened from its saved copy, and the server still cannot be reached.
        sinceFails = true
        r.openChannel(channel)
        asked.clear()
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadUntil(channel, id(220), 1_220) })
        assertTrue(asked.toString(), asked.none { "since=" in it })
    }

    @Test
    fun aJumpWhoseChannelFailsToLoadEnds() = runBlocking {
        val r = withCache(300)
        newestFails = true
        // The jump asks first; then the channel's newest page is asked for, and fails.
        val jump = async { r.loadUntil(channel, id(250), 1_250) }
        yield()
        r.openChannel(channel)
        assertFalse(r.timelines.value.getValue(channel).loaded)
        assertEquals("ended by the failed load, long before the wait's limit", PagedTo.Failed, withTimeout(5_000) { jump.await() })
        // A later load (a reconnect, say) does not bring the ended jump back.
        newestFails = false
        r.refreshChannel(channel)
        assertTrue(r.timelines.value.getValue(channel).loaded)
        assertEquals(PagedTo.Failed, jump.await())
    }

    @Test
    fun aJumpIntoAChannelThatAlreadyFailedToLoadEndsInTime() = runBlocking {
        val r = withCache(300)
        newestFails = true
        r.openChannel(channel)
        val t = r.timelines.value.getValue(channel)
        assertFalse(t.loaded || t.loading)
        // Nothing loads it again: the jump ends at its limit.
        assertEquals(PagedTo.Failed, withTimeout(5_000) { r.loadUntil(channel, id(250), 1_250, waitMs = 1_000) })
    }

    @Test
    fun aPageThatDoesNotComeEndsTheJump() {
        // loadOlder leaves the timeline as it was when its page fails (logged on the phone).
        val held = Timeline(order = listOf(id(3), id(2)), hasMoreOlder = true, loaded = true)
        assertTrue(pageMissing(held, held.copy()))
        assertFalse("a page came", pageMissing(held, held.copy(order = held.order + id(1))))
        assertFalse("the channel's start", pageMissing(held, held.copy(hasMoreOlder = false)))
        assertFalse("still on its way", pageMissing(held, held.copy(loading = true)))
        assertFalse("started afresh", pageMissing(held, held.copy(order = listOf(id(9)))))
        val source = java.io.File("src/main/java/ceo/villa/matty/data/repo/ChatRepository.kt").readText()
        assertTrue(source.contains("if (pageMissing(t, now)) return PagedTo.Failed"))
    }
}
