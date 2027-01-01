package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable

/**
 * The first plugin that answers `GET /me?key=no`: the reader's own document without their stream
 * key. An older one ignores the word and would send the key, so it is never asked, and what is
 * drawn from [VnMe] is not offered there. See [meOffered].
 */
internal const val ME_SINCE = "4.11.0"

/** Whether a plugin of [version] may be asked for [VnMe]. */
internal fun meOffered(version: String?): Boolean = !version.isNullOrBlank() && !olderThan(version, ME_SINCE)

/** What to say in place of something that needs [VnMe] on a server whose plugin is older. */
internal const val ME_NEEDED = "This needs Matty Plugin $ME_SINCE or newer on the server."

/**
 * `GET /me?key=no`: what the plugin holds of the reader themself, beyond [VnAccess]. The stream
 * key is not in it, and this app never asks for it: a secret that isn't in memory can't leak.
 * (The web panel's own settings in the same document are not read either.)
 */
@Serializable
data class VnMe(
    /** Would still be let in after unlinking (on the let-in list, or a member); null when not linked. */
    val alsoLetIn: Boolean? = null,
    /** Would be a member after unlinking: Let everybody in is on. */
    val alsoMember: Boolean = false,
    /** The reader's own linked stream is on the air. */
    val linkedLive: Boolean = false,
    /** Which titles can be looked up; null when the reader isn't linked. */
    val media: VnLookups? = null,
    /** What others may do with clips of the reader's stream; null when not linked, or not known just now. */
    val clipsStreamer: VnClipsStreamer? = null,
    /** Whether the reader's streams have a chat; null when not linked, while the server has none, and before 4.17.0. */
    val streamChat: VnMeStreamChat? = null,
    /** The reader's own connections, linked or not; null while a service is off and nothing of theirs is held. */
    val twitch: VnMeTwitch? = null,
    val steam: VnMeAccount? = null,
    val hytale: VnMeAccount? = null,
    // What a system admin is told needs attention; all empty for anybody else.
    val isAdmin: Boolean = false,
    val airtimeAlert: VnAirtimeAlert? = null,
    val voiceAlert: String = "",
    val birthdayAlert: String = "",
    val clipsAlert: String = "",
    val letInAlert: String = "",
    val soundAlert: String = "",
    val achievementsAlert: String = "",
    val ledgerAlert: VnLedgerAlert? = null,
    val releaseAlert: VnReleaseAlert? = null,
    val pushAlert: String = "",
    val voiceTalkAlert: String = "",
    val updateAlert: VnUpdateWord? = null,
)

/** Which titles the plugin can look up: movies and series, games on Steam, games on IGDB as well. */
@Serializable
data class VnLookups(val movies: Boolean = false, val games: Boolean = false, val igdb: Boolean = false)

/** [allowed]: the stream is kept for clipping. [downloads]: clips of it may be downloaded; null while the server's admin allows no downloads at all. */
@Serializable
data class VnClipsStreamer(val allowed: Boolean = false, val downloads: Boolean? = null)

@Serializable
data class VnMeTwitch(
    /** Connect can be offered. */
    val available: Boolean = false,
    /** While connected. */
    val login: String = "",
    val displayName: String = "",
    val live: Boolean = false,
    /** An admin blocked this person from connecting. */
    val blocked: Boolean = false,
    /** Their account was connected by somebody else. */
    val lost: VnTwitchLost? = null,
    /** For system admins. */
    val problem: String = "",
)

@Serializable
data class VnTwitchLost(val login: String = "", val at: Long = 0)

/** The reader's own Steam or Hytale connection. */
@Serializable
data class VnMeAccount(
    val available: Boolean = false,
    val connected: Boolean = false,
    val name: String = "",
    val url: String = "",
    /** Steam: the profile isn't public, so nothing can be said of games. */
    val hidden: Boolean = false,
    val blocked: Boolean = false,
    val lost: VnAccountLost? = null,
    val problem: String = "",
)

@Serializable
data class VnAccountLost(val name: String = "", val at: Long = 0)

@Serializable
data class VnAirtimeAlert(val missingSeconds: Long = 0, val backupTaken: Long = 0, val pluginVersion: String = "", val halted: String = "")

@Serializable
data class VnLedgerAlert(val fansResetAt: Long = 0, val channelsResetAt: Long = 0)

@Serializable
data class VnReleaseAlert(
    val state: String = "", val problem: String = "", val file: String = "", val unlisted: Int = 0, val unlistedFiles: List<String> = emptyList(),
)

/** The reader's own document, asked for without their stream key ([ME_SINCE]). */
internal suspend fun VillaNetApi.me(): VnMe = get("/me?key=no", VnMe.serializer())
