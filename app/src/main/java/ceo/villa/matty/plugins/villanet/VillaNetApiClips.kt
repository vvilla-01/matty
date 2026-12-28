package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A draft cut from a stream that is on the air. */
internal const val DRAFT_LIVE = "live"

/** A draft cut from the held end of a stream that stopped. */
internal const val DRAFT_TAIL = "tail"

/** [VnDraft.state] of a draft that can be watched, trimmed and published. */
internal const val DRAFT_READY = "ready"
/** [VnDraft.state] while the server makes the clip of it. */
internal const val DRAFT_PUBLISHING = "publishing"
/** [VnDraft.state] once it is a clip: the server lists it a few minutes more, for an answer that got lost. */
internal const val DRAFT_PUBLISHED = "published"

/**
 * The last stretch of a stream, cut by one press of the scissors and waiting for its clipper to
 * choose a part of it. Nobody but its clipper is ever told of it, and it goes by itself at
 * [expiresAt]. The clip made of it keeps its id.
 */
@Serializable
data class VnDraft(
    val id: String = "",
    val handle: String = "",
    /** [DRAFT_LIVE] or [DRAFT_TAIL]. */
    val source: String = "",
    /** [DRAFT_READY], [DRAFT_PUBLISHING] or [DRAFT_PUBLISHED]. */
    val state: String = "",
    val createdAt: Long = 0,
    val expiresAt: Long = 0,
    /** When what it shows was streamed (ms). */
    val startAt: Long = 0,
    val durationMs: Long = 0,
    val requestedMs: Long = 0,
    /** The recording had not been going for as long as a press takes. */
    val partial: Boolean = false,
    /** Less of it fitted than a press takes. */
    val truncated: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    val bytes: Long = 0,
    val hasThumb: Boolean = false,
    val streamer: VnPerson = VnPerson(),
    /** The stream's title as it was. */
    val streamNote: String = "",
    val tag: VnTag? = null,
    /** The clip made of it, once published. */
    val clipId: String = "",
    /** As [VnClip.sharedTo] and [VnClip.notShared], once published. */
    val sharedTo: VnSharedTo? = null,
    val notShared: Boolean = false,
    /** How the stream had stopped, for a [DRAFT_TAIL]: "ended" or "dropped". */
    val tailReason: String = "",
)

@Serializable
data class VnDrafts(val drafts: List<VnDraft> = emptyList())

/** The first plugin that makes a clip's picture itself, and better than the app can: see [setDraftPicture]. */
internal const val CLIP_PICTURE_SINCE = "4.10.0"

/** Whether a plugin of [version] waits for the app to send a new clip's picture. */
internal fun clipPictureOwed(version: String?): Boolean = !version.isNullOrBlank() && olderThan(version, CLIP_PICTURE_SINCE)

/**
 * The client for the two calls that cut a video before they answer: the server may wait a while
 * for its turn, and a long clip takes it some seconds more.
 */
private fun VillaNetApi.cuttingHttp(): OkHttpClient =
    bundleHttp.newBuilder().readTimeout(CUT_READ_SECONDS, TimeUnit.SECONDS).callTimeout(CUT_CALL_SECONDS, TimeUnit.SECONDS).build()

private const val CUT_READ_SECONDS = 75L
private const val CUT_CALL_SECONDS = 90L

/** Cuts the last stretch of the stream [handle], live or its held end ([source]), into a draft. */
internal suspend fun VillaNetApi.makeDraft(handle: String, source: String): VnDraft {
    val body = buildJsonObject { put("handle", handle); put("source", source) }
    val request = req("/clips/drafts").post(body.toString().toRequestBody(json)).build()
    return exchange(request, VnDraft.serializer(), cuttingHttp()).second?.takeIf { isClipId(it.id) } ?: throw IOException("No draft")
}

/** The reader's drafts, newest first: ready, being published, or published a moment ago. */
internal suspend fun VillaNetApi.drafts(): List<VnDraft> = get("/clips/drafts", VnDrafts.serializer()).drafts.filter { isClipId(it.id) }

/** Throws a draft away. One that has gone already is no refusal. */
internal suspend fun VillaNetApi.discardDraft(id: String) { delete<Unit>("/clips/draft?id=${enc(id)}", null) }

/** A draft's video, for its clipper only: loaded with the session token, as a clip's is. */
internal fun VillaNetApi.draftVideoUrl(id: String): String = "$api/clips/draft/video?id=${enc(id)}"

/** The picture of the clip to be, a small JPEG. Only a plugin older than [CLIP_PICTURE_SINCE] waits for it. */
internal suspend fun VillaNetApi.setDraftPicture(id: String, jpeg: ByteArray) {
    run<Unit>(req("/clips/draft/thumb?id=${enc(id)}").put(jpeg.toRequestBody("image/jpeg".toMediaType())).build(), null)
}

/** Publishes the part of draft [id] from [inMs] to [outMs] as a clip called [title] ("" for no name). */
internal suspend fun VillaNetApi.publishDraft(id: String, title: String, inMs: Long, outMs: Long): VnClip {
    val body = buildJsonObject { put("title", title); put("inMs", inMs); put("outMs", outMs) }
    val request = req("/clips/draft/publish?id=${enc(id)}").post(body.toString().toRequestBody(json)).build()
    return exchange(request, VnClip.serializer(), cuttingHttp()).second ?: throw IOException("No clip")
}

/** Deletes clip [id], for its clipper, its streamer or an admin who has linked a stream. One already gone is no refusal. */
internal suspend fun VillaNetApi.deleteClip(id: String) { delete<Unit>("/clips/clip?id=${enc(id)}", null) }

/** Deletes clip [id] as a system admin, who need not have linked a stream. */
internal suspend fun VillaNetApi.deleteClipAsAdmin(id: String) { delete<Unit>("/admin/clips/clip?id=${enc(id)}", null) }
