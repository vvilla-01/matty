package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// What the plugin says of awards beyond a profile's rows: the rest of `GET /boards`, and the
// reader's own (`/awards/mine`, `/awards/display`, `/achievements/mine`). The server decides who
// holds what; nothing here works it out again.

/** Somebody's places in the months that have ended, each a list of months ("YYYY-MM"). */
@Serializable
data class VnMonthMedals(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val gold: List<String> = emptyList(),
    val silver: List<String> = emptyList(),
    val bronze: List<String> = emptyList(),
)

/** The Best Clipper: their score, since when they hold it (ms), and the clip of theirs with the most upvotes. */
@Serializable
data class VnBestClipper(
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val upvotes: Int = 0,
    val clips: Int = 0,
    val since: Long = 0,
    val bestClip: VnClipRef? = null,
)

/** A clip by its id alone: what it is called is asked for (`GET /clips/clip`) by those who may watch it. */
@Serializable
data class VnClipRef(val id: String = "")

/** One family of achievements: what it counts ([unit]: hours, months, thumbs, once for what is done and stays done, or app for an official app), its steps, and each step's name. */
@Serializable
data class VnAchievementKind(
    val id: String = "",
    val name: String = "",
    val unit: String = "",
    val tiers: List<Long> = emptyList(),
    val names: List<String> = emptyList(),
)

/** Somebody who holds achievements: the highest step of each family they have any of. */
@Serializable
data class VnAchiever(
    val userId: String = "",
    val displayName: String = "",
    val username: String = "",
    val have: List<VnStepHeld> = emptyList(),
)

@Serializable
data class VnStepHeld(val id: String = "", val tier: Int = 0)

/**
 * `GET /awards/mine`: every award the reader holds, in the picker's order, and the ones they chose
 * to show beside their name ([show], by id; null for Automatic, empty for none). [readable] false:
 * the server couldn't read their choice just now, and everybody sees Automatic meanwhile.
 */
@Serializable
data class VnAwardsMine(
    val show: List<String>? = null,
    val readable: Boolean = true,
    val held: List<VnAwardHeld> = emptyList(),
)

/** One award the reader holds: [VnAwardBeside]'s fields, and [short], its few words for the picker. */
@Serializable
data class VnAwardHeld(
    val id: String = "",
    val kind: String = "",
    val rank: Int = 0,
    val family: String = "",
    val tier: Int = 0,
    val label: String = "",
    val short: String = "",
) {
    val beside: VnAwardBeside get() = VnAwardBeside(id, kind, rank, family, tier, label)
}

/** `POST /awards/display`'s answer: the choice as the server stored it (null for Automatic). */
@Serializable
data class VnAwardsShown(val show: List<String>? = null)

/** `GET /achievements/mine`: how far the reader is along each family. */
@Serializable
data class VnAchievementsMine(val progress: List<VnProgress> = emptyList())

/** [value] so far in the family [id], and the step after it ([next]; 0 once every step is reached). */
@Serializable
data class VnProgress(val id: String = "", val value: Long = 0, val next: Long = 0)

internal suspend fun VillaNetApi.awardsMine(): VnAwardsMine = get("/awards/mine", VnAwardsMine.serializer())

/** Shows [ids] beside the reader's name, in that order (none of them when empty), or what Automatic picks for null. */
internal suspend fun VillaNetApi.showAwards(ids: List<String>?): VnAwardsShown =
    post("/awards/display", awardsShownBody(ids), VnAwardsShown.serializer()) ?: VnAwardsShown(ids)

/** The whole of [showAwards]' request: the server refuses a field it doesn't know. */
internal fun awardsShownBody(ids: List<String>?): JsonObject =
    JsonObject(mapOf("show" to (ids?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)))

internal suspend fun VillaNetApi.achievementsMine(): VnAchievementsMine = get("/achievements/mine", VnAchievementsMine.serializer())
