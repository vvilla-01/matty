package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.RequestBody.Companion.toRequestBody

/*
 * The plugin's routes for planned streams, for what is on a stream, and for looking titles up
 * (server/community_api.go, plan_share.go, nowplaying.go and media_api.go). Planning, changing a
 * plan, saying what is on and looking up are for linked readers; cancelling and taking down are
 * open, so that somebody who has since unlinked can still take back what they said.
 */

/** One title a search found. [ref] is all a plan is saved with: the plugin looks the rest up itself. */
@Serializable
data class VnTitle(
    val ref: String = "",
    /** movie | tv | game */
    val kind: String = "",
    val title: String = "",
    val year: String = "",
    /** What kind of thing it is, in the server's words ("TV series"). */
    val label: String = "",
)

/**
 * `POST /media/search`: at most eight titles. [unavailable] is a sentence in place of results
 * while this kind of title can't be looked up on this server; [incomplete] names a source
 * ("Steam" or "IGDB") that was asked and didn't answer in time.
 */
@Serializable
data class VnTitles(val results: List<VnTitle> = emptyList(), val unavailable: String = "", val incomplete: String = "")

/** `POST /schedule`: the new plan's id. */
@Serializable
data class VnPlanAdded(val ok: Boolean = false, val id: String = "")

/** Every answer of `/nowplaying`: what the reader said is on their stream, or nothing. */
@Serializable
data class VnOnNow(val nowPlaying: VnNowPlaying? = null)

/** A plan as `POST /schedule` takes it, and, with its [id], `POST /schedule/edit`. A plan with no title picked leaves `media` out. */
internal fun planBody(title: String, startsAt: Long, category: String, media: String?, id: String? = null): JsonObject = buildJsonObject {
    if (id != null) put("id", id)
    put("title", title)
    put("startsAt", startsAt)
    put("category", category)
    if (!media.isNullOrEmpty()) put("media", media)
}

/** `POST /nowplaying`'s body: the kind and the words are both needed. */
internal fun onNowBody(category: String, title: String, media: String?): JsonObject = buildJsonObject {
    put("category", category)
    put("title", title)
    if (!media.isNullOrEmpty()) put("media", media)
}

/** `POST /media/search`'s body, which takes these two fields and no others. */
internal fun titleSearchBody(kind: String, query: String): JsonObject = buildJsonObject {
    put("kind", kind)
    put("q", query)
}

/** Plans a stream; the answer is the new plan's id. */
internal suspend fun VillaNetApi.planStream(title: String, startsAt: Long, category: String, media: String?): String =
    post("/schedule", planBody(title, startsAt, category, media), VnPlanAdded.serializer())?.id.orEmpty()

/** Changes the reader's own plan [id] to these. The same title as before keeps the details the plugin has of it. */
internal suspend fun VillaNetApi.changePlan(id: String, title: String, startsAt: Long, category: String, media: String?) {
    post<Unit>("/schedule/edit", planBody(title, startsAt, category, media, id), null)
}

/** Cancels plan [id]: the reader's own, or anybody's for a system admin. The answer is the same when there was nothing to cancel. */
internal suspend fun VillaNetApi.cancelPlan(id: String) {
    post<Unit>("/schedule/remove", buildJsonObject { put("id", id) }, null)
}

/** What the reader said is on, which their card carries only while they are live. */
internal suspend fun VillaNetApi.onNow(): VnNowPlaying? = get("/nowplaying", VnOnNow.serializer()).nowPlaying

internal suspend fun VillaNetApi.sayOnNow(category: String, title: String, media: String?): VnNowPlaying? =
    post("/nowplaying", onNowBody(category, title, media), VnOnNow.serializer())?.nowPlaying

internal suspend fun VillaNetApi.takeOnNowDown() { delete("/nowplaying", VnOnNow.serializer()) }

/**
 * Titles called [query]: movies and series for [kind] "movie", games for "game". Cancelled while it
 * is out (the words have changed), the request is cancelled on the wire too.
 */
internal suspend fun VillaNetApi.searchTitles(kind: String, query: String): VnTitles =
    exchangeAborting(req("/media/search").post(titleSearchBody(kind, query).toString().toRequestBody(json)).build(), VnTitles.serializer()).second ?: VnTitles()
