package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.shallowJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The newest stretch of each conversation, kept on the device. Opening a channel (or scrolling
 * back up it after a restart) then shows at once instead of waiting on the network, and the
 * server is only asked what changed since.
 *
 * What's kept is private, so it is treated like the session: encrypted (AES-GCM) with a key that
 * only ever sits on disk wrapped by the Android Keystore, in the app's own cache directory (which
 * Android may clear when it's short of room: it is only a cache), capped in size, and wiped on
 * sign-out. With no key to hand (a Keystore hiccup) nothing is read or written. The people in it
 * are kept as [KeptPerson] only, never as the server's whole record of them.
 */
class ChatCache(private val dir: File, private val enabled: () -> Boolean, private val key: () -> SecretKey?) {

    data class Snapshot(
        /** Whether replies were folded into threads when this was saved: a different timeline otherwise. */
        val collapsed: Boolean,
        /** Newest first, as the timeline has them, with no gaps but the one at [gap]. */
        val posts: List<Post>,
        /**
         * Whoever wrote or reacted to them, so names and pictures are there straight away too. Read
         * back, these are only what [KeptPerson] holds, the threads' participants among them.
         */
        val users: List<User>,
        val hasMoreOlder: Boolean,
        /** The latest change the server has reported for this channel (a post's update time): what to ask "since". */
        val watermark: Long,
        val savedAt: Long,
        /** After this time some may be missing: the connection had been lost, and what changed since had not come yet. */
        val gap: Long? = null,
    )

    /**
     * A [Snapshot] as the file holds it: the people as [KeptPerson], and each thread's
     * participants by id only, beside its post instead of inside it.
     */
    @Serializable
    private data class Kept(
        val v: Int = VERSION,
        val collapsed: Boolean,
        val posts: List<Post>,
        val participants: Map<String, List<String>> = emptyMap(),
        val users: List<KeptPerson>,
        val hasMoreOlder: Boolean,
        val watermark: Long,
        val savedAt: Long,
        val gap: Long? = null,
    )

    private fun kept(s: Snapshot): Kept {
        val people = LinkedHashMap<String, KeptPerson>()
        fun keep(u: User) { if (u.id.isNotEmpty() && u.username.isNotEmpty()) people.putIfAbsent(u.id, KeptPerson.of(u)) }
        s.users.forEach(::keep)
        val participants = HashMap<String, List<String>>()
        val posts = s.posts.map { p ->
            val them = p.participants ?: return@map p
            them.forEach(::keep)
            participants[p.id] = them.map { it.id }
            p.copy(participants = null)
        }
        return Kept(
            collapsed = s.collapsed, posts = posts, participants = participants, users = people.values.toList(),
            hasMoreOlder = s.hasMoreOlder, watermark = s.watermark, savedAt = s.savedAt, gap = s.gap,
        )
    }

    private fun snapshot(k: Kept): Snapshot {
        val people = k.users.map { it.toUser() }
        val byId = people.associateBy { it.id }
        val posts = k.posts.map { p -> k.participants[p.id]?.let { ids -> p.copy(participants = ids.map { byId[it] ?: User(it) }) } ?: p }
        return Snapshot(
            collapsed = k.collapsed, posts = posts, users = people,
            hasMoreOlder = k.hasMoreOlder, watermark = k.watermark, savedAt = k.savedAt, gap = k.gap,
        )
    }

    private fun file(channelId: String): File? = if (SAFE_ID.matches(channelId)) File(dir, "$channelId.bin") else null

    fun read(channelId: String): Snapshot? {
        if (!enabled()) return null
        val f = file(channelId)?.takeIf { it.isFile } ?: return null
        val k = key() ?: return null
        return try {
            val raw = f.readBytes()
            if (raw.size <= IV) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw, 0, IV))
            // The channel is bound in: a file moved or renamed to another channel's won't open.
            cipher.updateAAD(channelId.toByteArray())
            val plain = cipher.doFinal(raw, IV, raw.size - IV)
            val kept = MattermostJson.decodeFromString(Kept.serializer(), shallowJson(String(plain, Charsets.UTF_8)))
            // Written by an older version, which kept people's whole records: gone.
            if (kept.v != VERSION) { f.delete(); return null }
            snapshot(kept)
        } catch (e: Exception) {
            // Another key, a torn write: it's a cache, so it's simply gone.
            f.delete()
            null
        }
    }

    /** Under the lock [dropOtherVersions] decides each file under. */
    @Synchronized
    fun write(channelId: String, snapshot: Snapshot) {
        if (!enabled()) return
        val f = file(channelId) ?: return
        val k = key() ?: return
        try {
            dir.mkdirs()
            val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, iv))
            cipher.updateAAD(channelId.toByteArray())
            val sealed = cipher.doFinal(MattermostJson.encodeToString(Kept.serializer(), kept(snapshot)).toByteArray(Charsets.UTF_8))
            // Whole or not at all: written beside, then moved into place.
            val tmp = File(dir, "$channelId.tmp")
            tmp.outputStream().use { it.write(iv); it.write(sealed) }
            if (!tmp.renameTo(f)) tmp.delete()
        } catch (e: Exception) {
            f.delete()
        }
    }

    fun remove(channelId: String) { file(channelId)?.delete() }

    /** Whether anything can be kept just now: keeping is on and the key is there. */
    fun usable(): Boolean = enabled() && key() != null

    /**
     * [write], unless [abandon] says by the time it would that the page no longer holds (a message
     * in it was deleted or edited meanwhile, its conversation was opened). Decided under the same
     * lock as [forgetPost], so a deletion is either seen here or applied after this write.
     * Whether it was written.
     */
    @Synchronized
    fun writeUnless(channelId: String, snapshot: Snapshot, abandon: () -> Boolean): Boolean {
        if (abandon()) return false
        write(channelId, snapshot)
        return true
    }

    /**
     * Takes one message out of what's kept for [channelId]: it was deleted on the server while
     * that conversation wasn't open, and a deleted message mustn't sit on the device waiting to
     * be shown again. (For an open conversation the timeline is saved afresh without it.)
     */
    @Synchronized
    fun forgetPost(channelId: String, postId: String) {
        val snapshot = read(channelId) ?: return
        // With its replies, where those are kept inline: a thread goes with the message that started it.
        val left = snapshot.posts.filterNot { it.id == postId || it.rootId == postId }
        if (left.size == snapshot.posts.size) return
        if (left.isEmpty()) remove(channelId) else write(channelId, snapshot.copy(posts = left))
    }

    fun clear() { dir.deleteRecursively() }

    /**
     * Deletes every conversation file that does not open as [VERSION], read or not: an older
     * version kept people's whole records in them. Each file is decided and deleted under the
     * lock [write] takes, so one written meanwhile is never the one deleted. Whether every file
     * was looked at: not while keeping is off or there is no key.
     */
    fun dropOtherVersions(): Boolean {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".bin") } ?: return true
        for (f in files) synchronized(this) {
            if (f.isFile) {
                if (!enabled()) return false
                val k = key() ?: return false
                if (keptVersion(f, k, f.name.removeSuffix(".bin").toByteArray()) != VERSION) f.delete()
            }
        }
        return true
    }

    /** Keeps the most recently used conversations within [MAX_BYTES] and [MAX_FILES]; the rest go. */
    fun prune() {
        val files = dir.listFiles { f -> f.isFile }?.sortedByDescending { it.lastModified() } ?: return
        var total = 0L
        files.forEachIndexed { i, f ->
            total += f.length()
            if (i >= MAX_FILES || total > MAX_BYTES || f.name.endsWith(".tmp")) f.delete()
        }
    }

    companion object {
        /** The version of the file written now: a file of another is dropped when read, or by [dropOlderKeptOnce]. */
        const val VERSION = 2
        /** How many of a conversation's newest messages are kept. */
        const val MAX_POSTS = 400
        private const val MAX_FILES = 200
        private const val MAX_BYTES = 96L * 1024 * 1024
        private const val IV = 12
        private val SAFE_ID = Regex("^[a-z0-9]{20,40}$")
    }
}

/**
 * Once for one server's messages folder, off the main thread: what an older version kept there
 * goes, read or not ([ChatCache.dropOtherVersions], and the [KEPT_PEOPLE] file of another
 * version than [KEPT_PEOPLE_VERSION]). Nothing of the current version is deleted. [done] says
 * whether it has finished before; [finished] is called only once every file has been looked at,
 * so a process that ends half-way, or a start without the key, runs it again the next time.
 */
fun dropOlderKeptOnce(cache: ChatCache, people: KeptFiles?, done: () -> Boolean, finished: () -> Unit) {
    if (done()) return
    val conversations = cache.dropOtherVersions()
    val kept = people?.dropUnlessVersion(KEPT_PEOPLE, KEPT_PEOPLE_VERSION) ?: true
    if (conversations && kept) finished()
}

/**
 * The version (its `v`) a kept file [f] says it is, opened with [key] and bound to [bound]; null
 * when it does not open or says none.
 */
internal fun keptVersion(f: File, key: SecretKey, bound: ByteArray): Int? = try {
    val raw = f.readBytes()
    if (raw.size <= 12) null else {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw, 0, 12))
        cipher.updateAAD(bound)
        val plain = String(cipher.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
        MattermostJson.parseToJsonElement(shallowJson(plain)).jsonObject["v"]?.jsonPrimitive?.intOrNull
    }
} catch (e: Exception) {
    null
}
