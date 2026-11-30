package ceo.villa.matty.data.repo

import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.User
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The kind of [KeptFiles] file that holds the people the app has loaded ([KeptPeople]). */
const val KEPT_PEOPLE = "people"

/** How many people are kept at most. */
const val KEPT_USERS_MAX = 2000

/** A change is written this long after it, once however many follow it. */
const val KEEP_SOON_MS = 1_500L

/**
 * The version of [KeptPeople] written now: a file of an older one is written again at once when
 * read, and one of another version is deleted by [dropOlderKeptOnce].
 */
const val KEPT_PEOPLE_VERSION = 2

/**
 * The people the app has loaded on a server, each as [KeptPerson]. Not whether they are online:
 * that is asked afresh every time.
 */
@Serializable
data class KeptPeople(val v: Int = KEPT_PEOPLE_VERSION, val users: List<KeptPerson> = emptyList())

/**
 * What is kept of one person: only what the app shows of somebody before the server's own record
 * of them is in: their names (which mentions go by too), their position, the version of their
 * picture, whether they are a bot (and its description), and when the account was made, last
 * changed and deactivated (what their name colour and the check with the server go by). Never
 * their email address, roles, language, time zone or custom status: anything that shows those
 * asks for the person's whole record first, as it would without this file ([ChatRepository.ensureUsers]).
 */
@Serializable
data class KeptPerson(
    val id: String,
    val username: String = "",
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String = "",
    val nickname: String = "",
    val position: String = "",
    @SerialName("last_picture_update") val lastPictureUpdate: Long = 0,
    @SerialName("is_bot") val isBot: Boolean = false,
    @SerialName("bot_description") val botDescription: String = "",
    @SerialName("create_at") val createAt: Long = 0,
    @SerialName("update_at") val updateAt: Long = 0,
    @SerialName("delete_at") val deleteAt: Long = 0,
) {
    fun toUser(): User = User(
        id = id, username = username, firstName = firstName, lastName = lastName, nickname = nickname, position = position,
        lastPictureUpdate = lastPictureUpdate, isBot = isBot, botDescription = botDescription,
        createAt = createAt, updateAt = updateAt, deleteAt = deleteAt,
    )

    companion object {
        fun of(u: User): KeptPerson = KeptPerson(
            id = u.id, username = u.username, firstName = u.firstName, lastName = u.lastName, nickname = u.nickname, position = u.position,
            lastPictureUpdate = u.lastPictureUpdate, isBot = u.isBot, botDescription = u.botDescription,
            createAt = u.createAt, updateAt = u.updateAt, deleteAt = u.deleteAt,
        )
    }
}

/**
 * What one server's session keeps on the device beside its messages ([ChatCache]): one file of
 * each kind, in that server's own messages folder, so whatever wipes the messages (a sign-out,
 * "Keep recent messages" switched off) wipes these too. Encrypted (AES-GCM) with the messages'
 * key; the server and the kind are bound in, so a file never opens as another server's or as
 * another kind. Nothing is read or written while keeping messages is off or there is no key.
 */
class KeptFiles(
    private val dir: File,
    private val serverId: String,
    private val enabled: () -> Boolean,
    private val key: () -> SecretKey?,
) {
    private fun file(kind: String): File? = if (KIND.matches(kind)) File(dir, "$kind.kept") else null

    private fun bound(kind: String) = "matty-kept\u0000$serverId\u0000$kind".toByteArray()

    fun <T> read(kind: String, serializer: KSerializer<T>): T? {
        if (!enabled()) return null
        val f = file(kind)?.takeIf { it.isFile } ?: return null
        val k = key() ?: return null
        return try {
            val raw = f.readBytes()
            if (raw.size <= IV) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw, 0, IV))
            cipher.updateAAD(bound(kind))
            val plain = cipher.doFinal(raw, IV, raw.size - IV)
            MattermostJson.decodeFromString(serializer, String(plain, Charsets.UTF_8))
        } catch (e: Exception) {
            // Another key, another server, a torn write: it's a cache, so it's simply gone.
            f.delete()
            null
        }
    }

    /** Under one lock for every server and kind, which [dropUnlessVersion] decides under too. */
    fun <T> write(kind: String, serializer: KSerializer<T>, value: T) {
        synchronized(LOCK) {
            if (!enabled()) return
            val f = file(kind) ?: return
            val k = key() ?: return
            try {
                dir.mkdirs()
                val iv = ByteArray(IV).also { SecureRandom().nextBytes(it) }
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, iv))
                cipher.updateAAD(bound(kind))
                val sealed = cipher.doFinal(MattermostJson.encodeToString(serializer, value).toByteArray(Charsets.UTF_8))
                // Whole or not at all: written beside, then moved into place.
                val tmp = File(dir, "$kind.tmp")
                tmp.outputStream().use { it.write(iv); it.write(sealed) }
                if (!tmp.renameTo(f)) tmp.delete()
            } catch (e: Exception) {
                f.delete()
            }
        }
    }

    fun remove(kind: String) { file(kind)?.delete() }

    /**
     * Deletes the [kind] file unless it opens as [version], read or not: one of another version
     * may hold what is no longer kept. Decided and deleted under the lock [write] takes, so a
     * file written meanwhile is never the one deleted. Whether it was looked at: not while
     * keeping is off or there is no key.
     */
    fun dropUnlessVersion(kind: String, version: Int): Boolean {
        synchronized(LOCK) {
            val f = file(kind)?.takeIf { it.isFile } ?: return true
            if (!enabled()) return false
            val k = key() ?: return false
            if (keptVersion(f, k, bound(kind)) != version) f.delete()
            return true
        }
    }

    private companion object {
        const val IV = 12
        val LOCK = Any()
        val KIND = Regex("^[a-z]{1,20}$")
    }
}
