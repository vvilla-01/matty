package ceo.villa.matty

import android.content.ContextWrapper
import android.content.SharedPreferences
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.MattermostSocket
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.PostList
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.repo.PagedTo
import ceo.villa.matty.data.session.AppSettings
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.ui.chat.JUMP_MAX
import ceo.villa.matty.ui.chat.JUMP_PAGE
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import java.util.Collections

/**
 * A jump to a reply further down a long thread than its first page pages the thread on, 200 posts
 * a page, from the last post of the latest page, until the reply is there, and no further than
 * 1,000 posts past that first page.
 */
class ThreadPagingTest {
    private val base = "https://chat.example.test"
    private val channel = "c".padEnd(26, '0')
    private val root = "t".padEnd(26, '0')
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, _ -> })

    /** The thread's replies, oldest first: reply i was posted at 1,000 + i, after the root at 1,000. */
    private var replies: List<Post> = emptyList()
    private val rootPost = Post(id = root, createAt = 1_000L, updateAt = 1_000L, userId = "u-alice", channelId = channel, message = "the root")
    /** The thread's pages asked for, as their query. */
    private val asked: MutableList<String> = Collections.synchronizedList(ArrayList())
    /** Pages after the first answer 504 while set. */
    @Volatile private var laterPagesFail = false
    /** While set, the server pays no heed to where a page should begin and answers the first page again. */
    @Volatile private var pagesStandStill = false

    /** As Mattermost answers the thread route going down: the root, then the posts after the one given, oldest first. */
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        val path = req.url.encodedPath
        var code = 200
        val body = when {
            path.endsWith("/posts/$root/thread") -> {
                asked += req.url.encodedQuery.orEmpty()
                assertEquals("down", req.url.queryParameter("direction"))
                val per = req.url.queryParameter("perPage")!!.toInt()
                val fromPost = req.url.queryParameter("fromPost")?.takeUnless { pagesStandStill }
                val fromAt = if (pagesStandStill) 0L else req.url.queryParameter("fromCreateAt")?.toLong() ?: 0L
                if (fromPost != null && laterPagesFail) {
                    code = 504; "{}"
                } else {
                    val rows = (listOf(rootPost) + replies).filter { p ->
                        fromPost == null || p.createAt > fromAt || (p.createAt == fromAt && p.id > fromPost)
                    }
                    val page = rows.take(per)
                    val list = listOf(rootPost) + page.filter { it.id != root }
                    MattermostJson.encodeToString(PostList.serializer(), PostList(
                        order = list.map { it.id }, posts = list.associateBy { it.id }, hasNext = rows.size > per,
                    ))
                }
            }
            path.endsWith("/users/ids") || path.endsWith("/users/status/ids") || path.endsWith("/users/usernames") -> "[]"
            else -> "{}"
        }
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("OK")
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

    @After fun stop() = scope.cancel()

    private fun id(i: Int) = "r" + i.toString().padStart(25, '0')

    /** A thread of [count] replies by Bob, Carol and Dave, loaded as the thread view loads it. */
    private fun loaded(count: Int): ChatRepository = runBlocking {
        val who = listOf("u-bob", "u-carol", "u-dave")
        replies = (1..count).map { i -> Post(id = id(i), createAt = 1_000L + i, updateAt = 1_000L + i, userId = who[i % 3], channelId = channel, rootId = root, message = "reply $i") }
        val client = MattermostClient(base, "token", http)
        val server = SavedServer(id = "s", url = base, name = "Chat", userId = "u-erin", username = "erin", sealedToken = "")
        val r = ChatRepository(server, client, MattermostSocket(client, http, scope), settings, scope)
        r.ready.value = true
        r.channels.value = mapOf(channel to Channel(id = channel))
        r.loadThread(root)
        r
    }

    private fun order(r: ChatRepository) = r.threadOrders.value.getValue(root)

    /** No holes: the thread's posts held are its root and its oldest replies, one after another. */
    private fun assertOneStretch(r: ChatRepository) {
        val held = order(r)
        assertEquals((listOf(rootPost) + replies).take(held.size).map { it.id }.toSet(), held.toSet())
    }

    @Test
    fun theThreadsFirstPageIsTwoHundredPosts() {
        val r = loaded(300)
        assertEquals(200, order(r).size)
        assertTrue(asked.single(), "perPage=200" in asked.single())
        assertFalse("fromPost" in asked.single())
    }

    @Test
    fun aReplyBeyondTheFirstPageIsPagedTo() = runBlocking {
        val r = loaded(300)
        assertFalse(id(250) in order(r))
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadThreadUntil(root, id(250)) })
        assertTrue(id(250) in order(r))
        // From the last post of the first page: reply 199, posted at 1,199.
        assertEquals(2, asked.size)
        assertTrue(asked[1], "fromPost=${id(199)}" in asked[1])
        assertTrue(asked[1], "fromCreateAt=1199" in asked[1])
        assertTrue(asked[1], "perPage=$JUMP_PAGE" in asked[1])
        assertTrue(asked[1], "collapsedThreads=true" in asked[1])
        assertEquals(301, order(r).size)
        assertOneStretch(r)
    }

    @Test
    fun aReplyAlreadyHeldNeedsNoPage() = runBlocking {
        val r = loaded(300)
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadThreadUntil(root, id(150)) })
        assertEquals(1, asked.size)
    }

    @Test
    fun pagingStopsAtAThousandPostsPastTheFirstPage() = runBlocking {
        val r = loaded(3_000)
        assertEquals(PagedTo.TooFar, withTimeout(10_000) { r.loadThreadUntil(root, id(2_500)) })
        assertEquals(1 + JUMP_MAX / JUMP_PAGE, asked.size)
        assertEquals(200 + JUMP_MAX, order(r).size)
        assertOneStretch(r)
    }

    @Test
    fun aReplyNotInTheThreadStopsAtItsEnd() = runBlocking {
        val r = loaded(300)
        assertEquals(PagedTo.NotThere, withTimeout(10_000) { r.loadThreadUntil(root, "gone".padEnd(26, '0')) })
        assertEquals(2, asked.size)
        assertEquals(301, order(r).size)
        // A whole thread is not asked again.
        assertEquals(PagedTo.NotThere, withTimeout(10_000) { r.loadThreadUntil(root, "gone".padEnd(26, '0')) })
        assertEquals(2, asked.size)
    }

    @Test
    fun aShortThreadIsWholeAfterItsFirstPage() = runBlocking {
        val r = loaded(150)
        assertEquals(PagedTo.NotThere, withTimeout(10_000) { r.loadThreadUntil(root, "gone".padEnd(26, '0')) })
        assertEquals(1, asked.size)
    }

    @Test
    fun aReplyThatArrivedMeanwhileDoesNotMoveWherePagingGoesOn() = runBlocking {
        val r = loaded(300)
        // Reply 300 arrived over the socket after the first page came.
        r.posts.value = r.posts.value + (id(300) to replies.last())
        r.threadOrders.value = r.threadOrders.value + (root to order(r) + id(300))
        assertEquals(PagedTo.Found, withTimeout(10_000) { r.loadThreadUntil(root, id(250)) })
        assertTrue(asked[1], "fromPost=${id(199)}" in asked[1])
        assertEquals(301, order(r).size)
        assertOneStretch(r)
    }

    @Test
    fun aPageThatDoesNotMoveOnEndsTheThread() = runBlocking {
        val r = loaded(300)
        pagesStandStill = true
        // The next page is the first one again, still saying more follow: nothing new past reply 199.
        assertEquals(PagedTo.NotThere, withTimeout(10_000) { r.loadThreadUntil(root, id(250)) })
        assertEquals(2, asked.size)
        assertEquals(200, order(r).size)
    }

    @Test
    fun aPageThatDoesNotComeEndsTheJump() = runBlocking {
        val r = loaded(300)
        laterPagesFail = true
        assertEquals(PagedTo.Failed, withTimeout(10_000) { r.loadThreadUntil(root, id(250)) })
        assertEquals(200, order(r).size)
    }

    @Test
    fun aThreadThatNeverLoadedEndsTheJump() = runBlocking {
        val r = loaded(300)
        assertEquals(PagedTo.Failed, withTimeout(10_000) { r.loadThreadUntil("other".padEnd(26, '0'), id(250)) })
    }
}
