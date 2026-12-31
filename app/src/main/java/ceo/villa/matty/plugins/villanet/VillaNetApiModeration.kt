package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.RequestBody.Companion.toRequestBody

// What a system admin asks and changes about people: who may watch, points, clips, preview pictures
// and connected accounts (the plugin's contract/README.md, "For system admins"). The server answers
// only a system admin, whatever the lock and whether or not they have linked a stream. Every time is
// in milliseconds, but for the preview pictures', which are RFC 3339.

// ---- who may watch --------------------------------------------------------------------------------

/** The account behind an entry of the let-in list still stands. Only then can the entry be made again once it is taken off. */
internal const val LET_IN_ACTIVE = "active"
internal const val LET_IN_DEACTIVATED = "deactivated"
internal const val LET_IN_GONE = "gone"

@Serializable
data class VnLetInPerson(
    val userId: String = "",
    val username: String = "",
    /** "" when it only repeats the username. */
    val name: String = "",
    val at: Long = 0,
    /** Who let them in. */
    val byUsername: String = "",
    /** [LET_IN_ACTIVE], [LET_IN_DEACTIVATED] or [LET_IN_GONE]. */
    val state: String = "",
)

/** `GET /admin/let-in`: the people let in to watch who need no stream of their own, by username. */
@Serializable
data class VnLetInList(
    val people: List<VnLetInPerson> = emptyList(),
    val count: Int = 0,
    val max: Int = 0,
    /** What is wrong with the list, for an admin; "" when nothing is. */
    val problem: String = "",
    /** A newer plugin wrote the list: this one won't change it. */
    val readOnly: Boolean = false,
)

/** [added] is false for somebody who was on the list already; [linked] says they have a stream of their own linked. */
@Serializable
data class VnLetInAdded(val added: Boolean = false, val linked: Boolean = false)

/**
 * What unlinking somebody did. [letIn]: they can still watch, by the list or ([member]) because everybody may.
 * From a server that makes bearer tokens (4.15.0) also what became of theirs.
 */
@Serializable
data class VnUnlinkedPerson(
    val wasLinked: Boolean = false,
    val letIn: Boolean = false,
    val member: Boolean = false,
    /** They can't set up streaming here until an admin allows it again ([allowSetUp]). */
    val blocked: Boolean = false,
    /** The token of their stream was made here. */
    val made: Boolean = false,
    /** Beside [made]: that token is worth nothing already. Until then the server goes on trying. */
    val replaced: Boolean = false,
)

/**
 * `GET /admin/publish-keys` (4.15.0): whether this server makes people's bearer tokens ([on]), and
 * whom an admin unlinked and has not allowed to set up streaming since ([blocked], the latest first).
 * From 4.16.0 also everybody who has linked a stream or had one made ([people], by username).
 */
@Serializable
data class VnPublishKeys(val on: Boolean = false, val made: Int = 0, val blocked: List<VnLetInPerson> = emptyList(), val people: List<VnStreamPerson> = emptyList())

/** Somebody who has a stream. No admin is ever sent its token. */
@Serializable
data class VnStreamPerson(
    val userId: String = "",
    val username: String = "",
    /** "" when it only repeats the username. */
    val name: String = "",
    /** [LET_IN_ACTIVE], [LET_IN_DEACTIVATED] or [LET_IN_GONE]. */
    val state: String = "",
    /** The stream's name on Broadcast Box. */
    val streamKey: String = "",
    /** The server looks after its token: the person can look at it, and it is replaced when their password changes. */
    val made: Boolean = false,
    /** It was set up by hand, and can be taken over ([takeStreamsOver]). */
    val canTake: Boolean = false,
    /** Its token can be replaced ([resetToken]). */
    val canReset: Boolean = false,
    /** Why it can't be taken over, in a sentence, or "". */
    val why: String = "",
    /** Another stream of theirs, looked after until now, whose token stops working when this one is taken over, or "". */
    val ends: String = "",
) {
    /** It is taken over with everybody's: nobody loses another stream by that. */
    val takenWithAll: Boolean get() = canTake && ends.isBlank()
}

/** What resetting a token did: whether the server tells the person. It can't tell somebody who has unlinked their stream. */
@Serializable
data class VnTokenReset(val told: Boolean = true)

/** What taking streams over did: how many it took, and who wasn't, with why. */
@Serializable
data class VnTakenStreams(val taken: Int = 0, val failed: List<VnNotTaken> = emptyList())

@Serializable
data class VnNotTaken(val userId: String = "", val username: String = "", val error: String = "")

internal suspend fun VillaNetApi.letInList(): VnLetInList = get("/admin/let-in", VnLetInList.serializer())

internal suspend fun VillaNetApi.letIn(username: String): VnLetInAdded =
    post("/admin/let-in", buildJsonObject { put("username", username) }, VnLetInAdded.serializer()) ?: VnLetInAdded(added = true)

/** Somebody who is not on the list is no refusal. */
internal suspend fun VillaNetApi.takeOffLetIn(userId: String) { delete<Unit>("/admin/let-in?userId=${enc(userId)}", null) }

/** Where the server makes bearer tokens it has Broadcast Box replace theirs before it answers, which can take as long as any call about one. */
internal suspend fun VillaNetApi.unlinkPerson(username: String): VnUnlinkedPerson =
    exchange(
        req("/admin/unlink").post(buildJsonObject { put("username", username) }.toString().toRequestBody(json)).build(),
        VnUnlinkedPerson.serializer(), publishKeyHttp(),
    ).second ?: VnUnlinkedPerson(wasLinked = true)

/** Nothing at all from a plugin older than the route, which answers that it has none. */
internal suspend fun VillaNetApi.publishKeys(): VnPublishKeys = try {
    get("/admin/publish-keys", VnPublishKeys.serializer())
} catch (e: VillaNetException) {
    if (e.status == 404) VnPublishKeys() else throw e
}

/** Lets somebody an admin unlinked set up streaming again. Somebody who was not kept from it is no refusal. */
internal suspend fun VillaNetApi.allowSetUp(userId: String) { delete<Unit>("/admin/publish-keys?userId=${enc(userId)}", null) }

/** Has the server look after the stream of [userId], which was set up by hand, or with null after every one it can. The stream and its token stay as they are. */
internal suspend fun VillaNetApi.takeStreamsOver(userId: String?): VnTakenStreams =
    exchange(
        req("/admin/publish-keys/take-over").post(buildJsonObject { if (userId == null) put("all", true) else put("userId", userId) }.toString().toRequestBody(json)).build(),
        VnTakenStreams.serializer(), publishKeyHttp(),
    ).second ?: VnTakenStreams()

/** Gives somebody another bearer token. The answer doesn't hold it: it is for them to look at. */
internal suspend fun VillaNetApi.resetToken(userId: String): VnTokenReset =
    exchange(
        req("/admin/publish-keys/reset").post(buildJsonObject { put("userId", userId) }.toString().toRequestBody(json)).build(),
        VnTokenReset.serializer(), publishKeyHttp(),
    ).second ?: VnTokenReset()

/** The first plugin whose settings a client may read and change (`/admin/settings/form`). */
internal const val SETTINGS_FORM_SINCE = "4.10.0"

private const val LET_EVERYBODY_IN = "LetEverybodyIn"

/** Only as much of the settings as one switch needs. */
@Serializable
private data class SettingsSeen(val revision: String = "", val sections: List<Section> = emptyList()) {
    @Serializable data class Section(val settings: List<Setting> = emptyList())
    @Serializable data class Setting(val key: String = "", val value: kotlinx.serialization.json.JsonElement? = null)
}

@Serializable
private data class SettingsSaved(val warning: String = "", val form: SettingsSeen = SettingsSeen())

/**
 * The setting that lets every member watch without a stream of their own: whether it is [on], and the
 * [revision] of the settings a change is made from.
 */
internal data class LetEverybodyIn(val on: Boolean, val revision: String, val warning: String = "")

private fun SettingsSeen.letEverybodyIn(warning: String = ""): LetEverybodyIn? {
    val value = sections.asSequence().flatMap { it.settings }.firstOrNull { it.key == LET_EVERYBODY_IN }?.value as? JsonPrimitive
    return value?.booleanOrNull?.let { LetEverybodyIn(it, revision, warning) }
}

/** Null on a plugin that has no such setting. */
internal suspend fun VillaNetApi.letEverybodyIn(): LetEverybodyIn? = get("/admin/settings/form", SettingsSeen.serializer()).letEverybodyIn()

/** Turns the setting [on]. Settings changed since [was] was read are a refusal, and nothing is saved. */
internal suspend fun VillaNetApi.setLetEverybodyIn(was: LetEverybodyIn, on: Boolean): LetEverybodyIn {
    val body = buildJsonObject {
        put("revision", was.revision)
        putJsonObject("changes") { put(LET_EVERYBODY_IN, on) }
        put("confirm", false)
    }
    val saved = put("/admin/settings/form", body, SettingsSaved.serializer())
    return saved?.form?.letEverybodyIn(saved.warning) ?: was.copy(on = on)
}

// ---- points and levels ----------------------------------------------------------------------------

/** `GET` and `POST /admin/levels` (4.8.0): how much there is, the first ten, and after a change what it did ([message]). */
@Serializable
data class VnLevelsAdmin(
    val enabled: Boolean = false,
    /** How many people have any XP. */
    val people: Int = 0,
    val xp: Long = 0,
    val messages: Long = 0,
    val top: List<VnChatRow> = emptyList(),
    val message: String = "",
)

/** The most XP one person can have. */
internal const val XP_MOST = 1_000_000_000L

internal suspend fun VillaNetApi.levelsAdmin(): VnLevelsAdmin = get("/admin/levels", VnLevelsAdmin.serializer())

/** Gives somebody exactly [xp], whatever they had. */
internal suspend fun VillaNetApi.setXp(username: String, xp: Long): VnLevelsAdmin =
    levelsChange(buildJsonObject { put("action", "set"); put("username", username); put("xp", xp) })

/** Takes all of somebody's XP away. */
internal suspend fun VillaNetApi.resetXp(username: String): VnLevelsAdmin =
    levelsChange(buildJsonObject { put("action", "reset"); put("username", username) })

private suspend fun VillaNetApi.levelsChange(body: JsonObject): VnLevelsAdmin =
    post("/admin/levels", body, VnLevelsAdmin.serializer()) ?: levelsAdmin()

// ---- clips ----------------------------------------------------------------------------------------

/** Somebody with clips or upvotes: how many clips are kept, how much room they take, and the upvotes that count. */
@Serializable
data class VnClipPerson(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val clips: Int = 0,
    val bytes: Long = 0,
    val upvotes: Int = 0,
)

@Serializable
data class VnClipBlocked(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val blockedAt: Long = 0,
)

/** A stream being kept for clipping right now. */
@Serializable
data class VnClipRecorder(
    val handle: String = "",
    val title: String = "",
    /** "ready" once some of it is held; "starting", "queued", "failed", "full", "unsupported" or "off" while nothing is. */
    val state: String = "",
    val heldSeconds: Double = 0.0,
    val reason: String = "",
)

/** What `GET /admin/clips` says of every clip: the most reported first, then the newest. */
@Serializable
data class VnClipsAdmin(
    val clips: List<VnClip> = emptyList(),
    val people: List<VnClipPerson> = emptyList(),
    val blocked: List<VnClipBlocked> = emptyList(),
    val recorders: List<VnClipRecorder> = emptyList(),
    val tails: List<VnClipTail> = emptyList(),
    /** Why clips are not working; "" when they are. */
    val problem: String = "",
    /** Why the plugin has stopped writing down clips; "" when it hasn't. */
    val halted: String = "",
    val usedBytes: Long = 0,
    val limitBytes: Long = 0,
)

/** How many drafts went with what was done. */
@Serializable
data class VnDraftsGone(val draftsRemoved: Int = 0)

internal suspend fun VillaNetApi.clipsAdmin(): VnClipsAdmin = get("/admin/clips", VnClipsAdmin.serializer())

/** The reports of clip [id] are done with: it stays, and is reported no more. */
internal suspend fun VillaNetApi.dismissClipReports(id: String) { delete<Unit>("/admin/clips/reports?id=${enc(id)}", null) }

internal suspend fun VillaNetApi.removeClipPicture(id: String) { delete<Unit>("/admin/clips/thumb?id=${enc(id)}", null) }

/** Stops somebody making clips, and throws away the drafts they have. Their clips stay. */
internal suspend fun VillaNetApi.blockClipping(userId: String): Int =
    post("/admin/clips/block", buildJsonObject { put("userId", userId) }, VnDraftsGone.serializer())?.draftsRemoved ?: 0

internal suspend fun VillaNetApi.unblockClipping(userId: String) { delete<Unit>("/admin/clips/block?userId=${enc(userId)}", null) }

/** The upvotes somebody's clips have had so far stop counting for Best Clipper. */
internal suspend fun VillaNetApi.resetClipScore(userId: String) {
    post<Unit>("/admin/clips/reset-score", buildJsonObject { put("userId", userId) }, null)
}

/** Throws away what is kept of the stream [handle] for clipping, live or after it ended, and every draft cut from it. */
internal suspend fun VillaNetApi.wipeRecording(handle: String): Int =
    post("/admin/clips/wipe?handle=${enc(handle)}", JsonObject(emptyMap()), VnDraftsGone.serializer())?.draftsRemoved ?: 0

/** A clip as an admin watches it: they need not have linked a stream, as the panel's own address asks. */
internal fun VillaNetApi.adminClipVideoUrl(id: String): String = "$api/admin/clips/video?id=${enc(id)}"

internal fun VillaNetApi.adminClipThumbUrl(id: String, v: String): String = "$api/admin/clips/thumb?id=${enc(id)}&v=${enc(v)}"

// ---- preview pictures -----------------------------------------------------------------------------

/** A picture showing on a stream's card now, and who shared it. */
@Serializable
data class VnStillAdmin(
    val handle: String = "",
    val title: String = "",
    val version: String = "",
    val at: String = "",
    val byUserId: String = "",
    val byUsername: String = "",
    val byDisplayName: String = "",
)

@Serializable
data class VnStillBlocked(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val blockedAt: String = "",
)

@Serializable
data class VnStillsAdmin(val stills: List<VnStillAdmin> = emptyList(), val blocked: List<VnStillBlocked> = emptyList())

internal suspend fun VillaNetApi.stillsAdmin(): VnStillsAdmin = get("/admin/stills", VnStillsAdmin.serializer())

/** Takes the preview picture of the stream [handle] down. One that has gone already is no refusal. */
internal suspend fun VillaNetApi.removeStill(handle: String) {
    try {
        delete<Unit>("/admin/stills?handle=${enc(handle)}", null)
    } catch (e: VillaNetException) {
        if (e.status != 404) throw e
    }
}

/** Stops somebody sharing preview pictures, and takes down all of theirs. */
internal suspend fun VillaNetApi.blockStills(userId: String) {
    post<Unit>("/admin/stills/block", buildJsonObject { put("userId", userId) }, null)
}

internal suspend fun VillaNetApi.unblockStills(userId: String) { delete<Unit>("/admin/stills/block?userId=${enc(userId)}", null) }

internal fun VillaNetApi.stillAdminUrl(s: VnStillAdmin): String = "$api/stills?handle=${enc(s.handle)}&v=${enc(s.version)}"

// ---- connected accounts ---------------------------------------------------------------------------

/**
 * Somebody who connected an account, in whichever of the three services' words. What Steam says
 * somebody is doing is never in it.
 */
@Serializable
data class VnConnectedPerson(
    val userId: String = "",
    /** What Mattermost calls them; "" when it has no such account, or could not say. */
    val name: String = "",
    val login: String = "",
    val twitchName: String = "",
    val steamName: String = "",
    val hytaleName: String = "",
    /** Their Steam profile. */
    val url: String = "",
    val since: Long = 0,
    /** Live on Twitch now. */
    val live: Boolean = false,
    /** Twitch: their channel is always on, so it is no news that it is live. */
    val allDay: Boolean = false,
    /** False for a deactivated or deleted Mattermost account. Twitch doesn't say. */
    val active: Boolean = true,
    val deleted: Boolean = false,
)

@Serializable
data class VnConnectBlocked(val userId: String = "", val name: String = "", val since: Long = 0)

/** `GET /admin/twitch`, `/admin/steam` and `/admin/hytale`, as far as the people in them go. */
@Serializable
data class VnConnections(
    /** People may connect accounts of this service. */
    val enabled: Boolean = false,
    /** What went wrong the last time, for an admin; "" when nothing did. */
    val problem: String = "",
    val people: List<VnConnectedPerson> = emptyList(),
    val blocked: List<VnConnectBlocked> = emptyList(),
)

internal suspend fun VillaNetApi.connections(service: SignInService): VnConnections = get("/admin/${service.id}", VnConnections.serializer())

/** Takes somebody's account away, and with [block] stops them connecting one again. Nobody connected is no refusal. */
internal suspend fun VillaNetApi.disconnectPerson(service: SignInService, userId: String, block: Boolean) {
    delete<Unit>("/admin/${service.id}?user=${enc(userId)}" + if (block) "&block=1" else "", null)
}

/** Stops somebody connecting (which disconnects them too), or lets them again. */
internal suspend fun VillaNetApi.blockConnecting(service: SignInService, userId: String, blocked: Boolean) {
    post<Unit>("/admin/${service.id}/block", buildJsonObject { put("userId", userId); put("blocked", blocked) }, null)
}

/** Marks somebody's Twitch channel as one that is always on. */
internal suspend fun VillaNetApi.markAllDay(userId: String, allDay: Boolean) {
    post<Unit>("/admin/twitch/allday", buildJsonObject { put("userId", userId); put("allDay", allDay) }, null)
}
