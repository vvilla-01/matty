package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.FileInfo
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.session.SessionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Why a message is no longer sent by itself. */
@Serializable
enum class Held {
    /** The server said no ([Unsent.words]). */
    Refused,
    /** It may be on the server already, and the server's messages don't tell: the person decides. */
    Unclear,
    /** It waited longer than [UNSENT_BY_ITSELF_MS]: sending it now might surprise. */
    Old,
}

/**
 * A message that is not known to be on the server yet, with everything needed to send it as it
 * was written: the same id every time (the server gives back the message it already has for an id
 * it saw in the last half minute), its files, which are on the server already, and its props.
 */
@Serializable
data class Unsent(
    /** The id it goes out under, and the one its post has on this phone until the server has given it another. */
    val id: String,
    val channelId: String,
    val rootId: String = "",
    val message: String = "",
    val files: List<FileInfo> = emptyList(),
    val props: JsonObject? = null,
    /** When it was written, by this phone's clock. */
    val writtenAt: Long,
    /** The time it is shown with (see [pendingCreateAt]). */
    val shownAt: Long = writtenAt,
    /**
     * The time of the newest message the phone held of the channel when this was written, or of a
     * later one that is known to have gone before it, by the server's clock; 0: none.
     */
    val heard: Long = 0,
    /** When it may first have reached the server, by the server's clock; 0 when it never left the phone, or is known not to be there. */
    val triedAt: Long = 0,
    /** Null while it goes by itself as soon as the server can be reached. */
    val held: Held? = null,
    /** What the server said about it, in its own words. */
    val words: String? = null,
) {
    val fileIds: List<String> get() = files.map { it.id }
}

/**
 * One server's messages that are not sent yet: in memory for as long as the app runs (also while
 * another server is live), and in a file so that they are still there when it starts again.
 *
 * The file is encrypted (AES-GCM) with a random key of its own, which stands at its head sealed
 * like a session token is, so it opens on this phone only; the server is bound in, so it never
 * opens as another server's. It is not among the cached messages: a cache may be emptied by
 * Android at any time, and these exist nowhere else. While [enabled] is false (keeping messages is
 * switched off) nothing is on the disk, only in memory.
 *
 * A sealed key that can't be opened right now ([SessionStore.Unseal.Retry]) leaves the file as it
 * is, neither read nor written, until it can.
 */
class OutboxStore internal constructor(
    private val file: File?,
    private val serverId: String,
    private val enabled: () -> Boolean = { true },
    private val seal: (String) -> String = { it },
    private val unlock: (String) -> SessionStore.Unseal = { SessionStore.Unseal.Ok(it) },
    /** What the same account left unsent under an earlier sign-in ([Outboxes.signedInAgain]), until it is taken over. */
    private var earlier: OutboxStore? = null,
) {
    private val _items = MutableStateFlow<List<Unsent>>(emptyList())

    /** Oldest first. */
    val items: StateFlow<List<Unsent>> = _items

    private class Key(val sealed: String, val raw: SecretKeySpec)

    /** Everything below is touched only under this lock, off the main thread. */
    private val disk = Any()
    private var opened = file == null
    private var key: Key? = null
    private var written: List<Unsent>? = null
    /** The server was signed out of ([forget]). */
    @Volatile var closed = false
        private set

    operator fun get(id: String): Unsent? = _items.value.firstOrNull { it.id == id }

    fun add(item: Unsent) = _items.update { l -> if (closed || l.any { it.id == item.id }) l else l + item }

    /** Changes [id]; what it is afterwards, or null when it is no longer there. */
    fun change(id: String, how: (Unsent) -> Unsent): Unsent? {
        _items.update { l -> l.map { if (it.id == id) how(it) else it } }
        return get(id)
    }

    /** Whether any of [ids] was there. */
    fun remove(ids: Collection<String>): Boolean {
        val gone = ids.toHashSet()
        val had = _items.value.any { it.id in gone }
        if (had) _items.update { l -> l.filterNot { it.id in gone } }
        return had
    }

    /** Reads what an earlier run left, once; what was written meanwhile comes after it. */
    suspend fun open() = withContext(Dispatchers.IO) { synchronized(disk) { openNow() } }

    /** Puts the messages as they are now on the disk: when it returns they are there (or nothing is, see [enabled]). */
    suspend fun keep() = withContext(Dispatchers.IO) { synchronized(disk) { keepNow() } }

    /** The server is signed out: nothing of it stays, and nothing is kept again. */
    fun forget() {
        closed = true
        _items.value = emptyList()
    }

    /** After [forget], off the main thread: its file goes too. */
    internal fun deleteFile() {
        synchronized(disk) { file?.delete() }
    }

    private fun openNow() {
        if (closed) return
        if (!opened) readNow()
        if (opened) takeEarlier()
    }

    /** What waited in [earlier] goes on from here, before what was written since. Its file goes once this one has it. */
    private fun takeEarlier() {
        val e = earlier ?: return
        val left = synchronized(e.disk) { e.openNow(); if (e.opened) e._items.value else null } ?: return
        earlier = null
        _items.update { now -> left.filter { l -> now.none { it.id == l.id } } + now }
        keepNow()
        e.forget()
        e.deleteFile()
    }

    private fun readNow() {
        val f = file ?: return
        if (!f.isFile) { opened = true; ready(); return }
        val raw = runCatching { f.readBytes() }.getOrNull() ?: return
        val split = raw.indexOf('\n'.code.toByte())
        val head = if (split > 0) String(raw, 0, split, Charsets.UTF_8) else null
        val k = when (val u = head?.let(unlock)) {
            is SessionStore.Unseal.Ok -> runCatching { Key(head, SecretKeySpec(Base64.getDecoder().decode(u.token), "AES")) }.getOrNull()
            SessionStore.Unseal.Retry -> return
            else -> null
        }
        opened = true
        val left = k?.let { runCatching { read(it, raw, split + 1) }.getOrNull() }
        // Its key is gone for good, or it is not a whole file: there is nothing to bring back.
        if (left == null) { f.delete(); ready(); return }
        key = k
        written = left
        _items.update { now -> left.filter { l -> now.none { it.id == l.id } } + now }
    }

    /** Makes the key before the first message needs it: sealing one takes the phone's security chip a moment. */
    private fun ready() {
        if (enabled() && key == null) key = runCatching { newKey() }.getOrNull()
    }

    private fun keepNow() {
        val f = file ?: return
        if (closed) { f.delete(); return }
        openNow()
        if (!opened) return
        val now = _items.value
        if (!enabled() || now.isEmpty()) {
            f.delete()
            written = null
            return
        }
        if (now == written) return
        val k = key ?: runCatching { newKey() }.getOrNull()?.also { key = it } ?: return
        try {
            f.parentFile?.mkdirs()
            val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, k.raw, GCMParameterSpec(128, iv))
            cipher.updateAAD(bound())
            val body = cipher.doFinal(MattermostJson.encodeToString(LIST, now).toByteArray(Charsets.UTF_8))
            // Whole or not at all: written beside, then moved into place.
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.outputStream().use { it.write(k.sealed.toByteArray(Charsets.UTF_8)); it.write('\n'.code); it.write(iv); it.write(body) }
            if (tmp.renameTo(f)) written = now else tmp.delete()
            // Signed out while this was written.
            if (closed) f.delete()
        } catch (e: java.io.IOException) {
            // No room: the messages are still in memory, and the next change tries again.
        }
    }

    private fun read(k: Key, raw: ByteArray, at: Int): List<Unsent> {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, k.raw, GCMParameterSpec(128, raw, at, IV))
        cipher.updateAAD(bound())
        val plain = cipher.doFinal(raw, at + IV, raw.size - at - IV)
        return MattermostJson.decodeFromString(LIST, String(plain, Charsets.UTF_8))
    }

    private fun newKey(): Key {
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        // One line at the head of the file, whatever the sealing makes of it.
        return Key(seal(Base64.getEncoder().encodeToString(bytes)).filterNot { it == '\n' || it == '\r' }, SecretKeySpec(bytes, "AES"))
    }

    private fun bound() = "matty-unsent\u0000$serverId".toByteArray()

    private companion object {
        const val IV = 12
        val LIST = ListSerializer(Unsent.serializer())
    }
}

/** The unsent messages of every saved server, one file each in [dir], which no backup and no emptied cache touches. */
class Outboxes(
    private val dir: File,
    private val enabled: () -> Boolean,
    private val seal: (String) -> String,
    private val unlock: (String) -> SessionStore.Unseal,
) {
    private val stores = ConcurrentHashMap<String, OutboxStore>()

    private fun fileOf(serverId: String): File? = ceo.villa.matty.AppContainer.chatFolder(serverId)?.let { File(dir, "$it$SUFFIX") }

    fun of(serverId: String): OutboxStore = stores.getOrPut(serverId) { OutboxStore(fileOf(serverId), serverId, enabled, seal, unlock) }

    /**
     * The account of the saved server [from] was signed in to again, which saved it anew as [to]:
     * nobody signed out, so what waits to be sent goes on from there. Before [to]'s store is used.
     */
    fun signedInAgain(from: String, to: String) {
        val earlier = of(from)
        stores.remove(from)
        stores[to] = OutboxStore(fileOf(to), to, enabled, seal, unlock, earlier)
    }

    /**
     * What belongs to no server in [saved] goes: from memory at once, and from the disk by the
     * call it gives back, which is for another thread.
     */
    fun dropAllBut(saved: () -> Collection<String>): () -> Unit {
        val signedIn = saved()
        val gone = stores.keys.filter { it !in signedIn }.mapNotNull { stores.remove(it) }
        gone.forEach { it.forget() }
        return {
            gone.forEach { it.deleteFile() }
            // Listed before the saved servers are read again: a file is made only for a server
            // already saved, so one signed in meanwhile keeps its own.
            val names = dir.list()?.map { it.substringBefore('.') }.orEmpty()
            for (name in ceo.villa.matty.AppContainer.chatFoldersGone(names, saved())) {
                File(dir, "$name$SUFFIX").delete()
                File(dir, "$name$SUFFIX.tmp").delete()
            }
        }
    }

    /**
     * After keeping messages was switched on or off: every server's unsent messages are on the disk,
     * or none are. They all stay in memory until the app ends.
     */
    suspend fun followSetting(saved: Collection<String>) {
        saved.forEach { id -> of(id).run { open(); keep() } }
    }

    private companion object { const val SUFFIX = ".unsent" }
}
