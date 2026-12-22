package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * The routes of the reader's own stream and of the accounts they connect.
 */

/**
 * `GET` and `POST /me/profile`: what Broadcast Box holds of the reader's stream. While it can't be
 * had, [available] is false and [message] says why, in the server's words.
 */
@Serializable
data class VnStreamProfile(
    val available: Boolean = false,
    /** The stream's title. */
    val motd: String = "",
    /** Whether Broadcast Box lists the stream. While it doesn't, the plugin can't see it go live. */
    val isPublic: Boolean = true,
    val message: String = "",
)

/** `PUT /clips/streamer`: the switch that was changed, as it now stands. */
@Serializable
data class VnClipsStreamerSet(val allowed: Boolean? = null, val downloads: Boolean? = null)

/** `POST /clips/wipe`. */
@Serializable
data class VnClipsWiped(val ok: Boolean = false, val draftsRemoved: Int = 0)

/** `POST /{service}/app-connect`: the page to sign in on ([url]) and the address its answer comes back to ([finishAt]), good for [expiresIn] seconds. */
@Serializable
data class VnAppConnect(val url: String = "", val finishAt: String = "", val expiresIn: Long = 0)

/** `POST /{service}/app-finish`: the account that is connected now, as `GET /me` shows it. */
@Serializable
data class VnAppFinish(val ok: Boolean = false, val account: Account? = null) {
    /** Twitch gives [login] and [displayName], Steam and Hytale [name]. */
    @Serializable
    data class Account(val login: String = "", val displayName: String = "", val name: String = "") {
        val shown: String get() = displayName.ifBlank { login.ifBlank { name } }
    }
}

/** Asks Broadcast Box each time, through the server: once per opening, never in a loop. */
internal suspend fun VillaNetApi.streamProfile(): VnStreamProfile = get("/me/profile", VnStreamProfile.serializer())

/**
 * Sets the stream's title, or clears it with "". The server always saves the stream as listed,
 * whatever is asked, so this is also how a stream hidden in Broadcast Box is listed again.
 */
internal suspend fun VillaNetApi.saveStreamTitle(title: String): VnStreamProfile =
    post("/me/profile", buildJsonObject { put("motd", title); put("isPublic", true) }, VnStreamProfile.serializer())
        ?: VnStreamProfile(available = true, motd = title)

/** Whether clips may be made of the reader's stream. Off also drops what is held, and the drafts made from it. */
internal suspend fun VillaNetApi.allowClipsOfMyStream(on: Boolean): VnClipsStreamerSet =
    put("/clips/streamer", buildJsonObject { put("allow", on) }, VnClipsStreamerSet.serializer()) ?: VnClipsStreamerSet(allowed = on)

/** Whether clips of the reader's stream may be downloaded, those already made too. */
internal suspend fun VillaNetApi.allowDownloadsOfMyClips(on: Boolean): VnClipsStreamerSet =
    put("/clips/streamer", buildJsonObject { put("downloads", on) }, VnClipsStreamerSet.serializer()) ?: VnClipsStreamerSet(downloads = on)

/** Drops what is held of the stream under [handle], and the drafts made from it. Clips already shared stay. */
internal suspend fun VillaNetApi.wipeHeldStream(handle: String): VnClipsWiped =
    post("/clips/wipe?handle=${enc(handle)}", JsonObject(emptyMap()), VnClipsWiped.serializer()) ?: VnClipsWiped(ok = true)

internal suspend fun VillaNetApi.appConnect(service: SignInService): VnAppConnect =
    post("/${service.id}/app-connect", JsonObject(emptyMap()), VnAppConnect.serializer()) ?: VnAppConnect()

/** [query] is what came after the question mark of the address the sign-in came back to, exactly as it was. */
internal suspend fun VillaNetApi.appFinish(service: SignInService, query: String): VnAppFinish =
    post("/${service.id}/app-finish", buildJsonObject { put("query", query) }, VnAppFinish.serializer()) ?: VnAppFinish(ok = true)

internal suspend fun VillaNetApi.disconnectAccount(service: SignInService) {
    delete<JsonObject>("/${service.id}/link", null)
}

/** The reader has read that their account was connected by somebody else. */
internal suspend fun VillaNetApi.dismissAccountNotice(service: SignInService) {
    post<JsonObject>("/${service.id}/notice", JsonObject(emptyMap()), null)
}
