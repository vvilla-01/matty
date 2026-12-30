package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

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

/**
 * `POST /me/publish-key/show` and `/new`: the bearer token of the reader's stream, made here. It is a
 * password: whoever has it streams as the reader. So this is no data class, whose words for itself
 * would have the token in them. (The address in the same answer is [VnAccess.whip], and isn't read.)
 */
@Serializable
class VnBearerToken(
    val token: String = "",
    /** It is another one than the reader was last shown, and nothing else says so once this has been answered. */
    val replaced: Boolean = false,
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

/**
 * The client for the calls about a bearer token the server makes ([unlinkPerson] is one, as it has that
 * token replaced): it asks Broadcast Box several things for each, one person at a time, and gives up
 * after 45 seconds.
 */
internal fun VillaNetApi.publishKeyHttp(): OkHttpClient =
    bundleHttp.newBuilder().readTimeout(PUBLISH_KEY_READ_SECONDS, TimeUnit.SECONDS).callTimeout(PUBLISH_KEY_CALL_SECONDS, TimeUnit.SECONDS).build()

private const val PUBLISH_KEY_READ_SECONDS = 60L
private const val PUBLISH_KEY_CALL_SECONDS = 75L

/** How long the reader's access is waited for once their stream is set up. It is read again soon in any case. */
private const val ACCESS_WAIT_MS = 6_000L

/** None of them takes a body. */
private suspend fun <T> VillaNetApi.publishKey(path: String, ser: KSerializer<T>): T? =
    exchange(req("/me/publish-key$path").post(ByteArray(0).toRequestBody()).build(), ser, publishKeyHttp()).second

/**
 * Has the server make the reader a stream of their own and link it: the reader's access after that.
 * Asked again, it changes nothing. It answers as a link does, without the address to stream to and
 * without saying that the token was made here. Both are needed where the token is shown, so the
 * access is read as well; should that fail, what was asked for is known to be done all the same.
 */
internal suspend fun VillaNetApi.setUpStreaming(): VnAccess {
    val now = publishKey("", VnAccess.serializer()) ?: VnAccess()
    if (!now.linked) return now
    val whole = withTimeoutOrNull(ACCESS_WAIT_MS) { runCatchingCancellable { exchangeAborting(req("/access").build(), VnAccess.serializer()).second }.getOrNull() }
    return whole?.takeIf { it.linked } ?: now.copy(publishKey = VnPublishKeyWord(made = true))
}

/** The bearer token of the reader's stream, only for a press that asks for it. */
internal suspend fun VillaNetApi.bearerToken(): VnBearerToken = theToken(publishKey("/show", VnBearerToken.serializer()))

/** A new bearer token in the old one's place, which can't start a stream from then on. */
internal suspend fun VillaNetApi.newBearerToken(): VnBearerToken = theToken(publishKey("/new", VnBearerToken.serializer()))

/** Whether the server may have heard what was asked for though [e] came of it: not when it was never reached. */
internal fun maybeAsked(e: Exception): Boolean = e !is UnknownHostException && e !is ConnectException

private fun theToken(answer: VnBearerToken?): VnBearerToken = answer?.takeIf { it.token.isNotBlank() } ?: throw IOException("No token")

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
