package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.MattermostJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

// The bot's announcements (4.8.0), for system admins: `/admin/announcements` and what is under it,
// as docs/announcements.md of the plugin writes them down.

/** The first plugin whose bot posts announcements. */
internal const val ANNOUNCE_SINCE = "4.8.0"

/** One field of a card: a small heading and what stands under it. [short]: beside the next one where there is room. */
@Serializable
data class VnCardField(val title: String = "", val value: String = "", val short: Boolean = false)

/** The card under a message, as Mattermost draws a message attachment. Every part may be left out. */
@Serializable
data class VnCard(
    /** "#1c58d9". */
    val color: String = "",
    val pretext: String = "",
    val authorName: String = "",
    val authorIcon: String = "",
    val authorLink: String = "",
    val title: String = "",
    val titleLink: String = "",
    val text: String = "",
    val fields: List<VnCardField> = emptyList(),
    val image: String = "",
    val thumb: String = "",
    val footer: String = "",
    val footerIcon: String = "",
)

internal const val ANNOUNCE_ONCE = "once"
internal const val ANNOUNCE_DAYS = "days"
internal const val ANNOUNCE_WEEKLY = "weekly"
internal const val ANNOUNCE_MONTHLY = "monthly"

@Serializable
data class VnAnnounceSchedule(
    /** [ANNOUNCE_ONCE], [ANNOUNCE_DAYS], [ANNOUNCE_WEEKLY] or [ANNOUNCE_MONTHLY]. */
    val kind: String = ANNOUNCE_WEEKLY,
    /** The time zone the dates and the time are in, "Europe/London". */
    val zone: String = "",
    /** The day it is posted on, or the first one: "2026-10-05". For [ANNOUNCE_MONTHLY] also which weekday of the month: here the first Monday. */
    val date: String = "",
    /** "09:00". */
    val time: String = "",
    /** Every so many days, for [ANNOUNCE_DAYS]. */
    val every: Int = 0,
    /** For [ANNOUNCE_WEEKLY]: 0 is Sunday. */
    val weekdays: List<Int> = emptyList(),
    /** The last day; "" for none. */
    val end: String = "",
)

/** An announcement, and (all of the last block) what the server says of it. */
@Serializable
data class VnAnnouncement(
    /** "" for one that isn't saved yet. */
    val id: String = "",
    val name: String = "",
    val paused: Boolean = false,
    /** The channels it is posted in, by id. */
    val channels: List<String> = emptyList(),
    val message: String = "",
    val card: VnCard = VnCard(),
    /** Who is notified: "" for nobody, "here" or "channel". */
    val notify: String = "",
    val schedule: VnAnnounceSchedule = VnAnnounceSchedule(),
    val removePrevious: Boolean = false,
    val pinNewest: Boolean = false,
    /** When it is posted next (ms); null when it isn't. */
    val next: Long? = null,
    /** Its schedule has no time left. */
    val finished: Boolean = false,
    /** The newest copy, or why there is none. */
    val last: VnAnnounceCopy? = null,
    /** Whether it is the one the plugin came with, unchanged. */
    val readyMade: Boolean = false,
    /** "Team / Channel" by id; "" for one that can't be found. */
    val channelNames: Map<String, String> = emptyMap(),
)

/** One line of an announcement's history. */
@Serializable
data class VnAnnounceCopy(
    val at: Long = 0,
    /** The time it was due, for one that was missed. */
    val `for`: Long = 0,
    /** "scheduled", "late" or "now". */
    val how: String = "",
    /** "posted", "failed", "missed", "removed" or "claimed". */
    val state: String = "",
    val channel: String = "",
    val post: String = "",
    val note: String = "",
    val edited: Long = 0,
    val pinned: Boolean = false,
)

/** [raw] is the announcement exactly as the server sent it: what this app has no name for goes back with a change. */
internal data class Announcement(val view: VnAnnouncement, val raw: JsonObject)

@Serializable
private data class AnnounceListSent(val on: Boolean = false, val zone: String = "", val announcements: List<JsonObject> = emptyList())

/** Every announcement. [on]: the bot posts them. [zone]: the reader's own time zone in Mattermost, "" when it has none. */
internal data class AnnounceList(val on: Boolean, val zone: String, val announcements: List<Announcement>)

@Serializable
private data class AnnounceSavedSent(val announcement: JsonObject = JsonObject(emptyMap()), val warnings: List<String> = emptyList(), val edited: Int = 0)

/** What saving did: the announcement as it is now, what to know about it, and in how many channels the last copy was changed too. */
internal data class AnnounceSaved(val announcement: Announcement, val warnings: List<String>, val edited: Int)

@Serializable
private data class CopiesSent(val copies: List<VnAnnounceCopy> = emptyList(), val channelNames: Map<String, String> = emptyMap())

/** The last copies, newest first, with the names of the channels in them. */
internal data class AnnounceHistory(val copies: List<VnAnnounceCopy>, val channelNames: Map<String, String>)

@Serializable
data class VnAnnounceChannel(val id: String = "", val name: String = "", val private: Boolean = false)

/** [note]: what to say when nothing was found. */
@Serializable
data class VnAnnounceChannels(val channels: List<VnAnnounceChannel> = emptyList(), val note: String = "")

@Serializable
private data class WarningsSent(val warnings: List<String> = emptyList())

@Serializable
private data class PictureSent(val url: String = "")

private const val ANNOUNCEMENTS = "/admin/announcements"

private fun announcementOf(raw: JsonObject) = Announcement(MattermostJson.decodeFromJsonElement(VnAnnouncement.serializer(), raw), raw)
private fun AnnounceSavedSent?.told(): AnnounceSaved =
    (this ?: throw IOException("No announcement")).let { AnnounceSaved(announcementOf(it.announcement), it.warnings, it.edited) }

internal suspend fun VillaNetApi.announcements(): AnnounceList =
    get(ANNOUNCEMENTS, AnnounceListSent.serializer()).let { AnnounceList(it.on, it.zone, it.announcements.map(::announcementOf)) }

/** Saves [a], a new one or a change of [was]. With [editLast] the last copy in each channel is changed with it. */
internal suspend fun VillaNetApi.saveAnnouncement(a: VnAnnouncement, was: JsonObject?, editLast: Boolean): AnnounceSaved {
    val body = buildJsonObject { put("announcement", announcementSent(a, was)); if (a.id.isNotEmpty()) put("editLast", editLast) }
    return (if (a.id.isEmpty()) post(ANNOUNCEMENTS, body, AnnounceSavedSent.serializer()) else put(ANNOUNCEMENTS, body, AnnounceSavedSent.serializer())).told()
}

/** Copies already posted stay. */
internal suspend fun VillaNetApi.deleteAnnouncement(id: String) { delete<Unit>("$ANNOUNCEMENTS?id=${enc(id)}", null) }

internal suspend fun VillaNetApi.pauseAnnouncement(id: String, paused: Boolean): AnnounceSaved =
    post("$ANNOUNCEMENTS/pause", buildJsonObject { put("id", id); put("paused", paused) }, AnnounceSavedSent.serializer()).told()

/** Sends [a] as it stands to the reader's own messages, notifying nobody; it need not be saved. Gives back what to know about it. */
internal suspend fun VillaNetApi.testAnnouncement(a: VnAnnouncement, was: JsonObject?): List<String> =
    post("$ANNOUNCEMENTS/test", buildJsonObject { put("announcement", announcementSent(a, was)) }, WarningsSent.serializer())?.warnings.orEmpty()

/** Posts it in every channel at once, paused or not. */
internal suspend fun VillaNetApi.postAnnouncementNow(id: String): List<VnAnnounceCopy> =
    post("$ANNOUNCEMENTS/now", buildJsonObject { put("id", id) }, CopiesSent.serializer())?.copies.orEmpty()

internal suspend fun VillaNetApi.announceHistory(id: String): AnnounceHistory =
    get("$ANNOUNCEMENTS/history?id=${enc(id)}", CopiesSent.serializer()).let { AnnounceHistory(it.copies, it.channelNames) }

/** Channels to post in: public ones by their name, a private one only as "team/channel". */
internal suspend fun VillaNetApi.announceChannels(words: String): VnAnnounceChannels =
    get("$ANNOUNCEMENTS/channels?q=${enc(words)}", VnAnnounceChannels.serializer())

/** Keeps a picture for a card and gives back its address, which anybody who has it can open. */
internal suspend fun VillaNetApi.uploadAnnouncePicture(bytes: ByteArray, mime: String): String =
    run(req("$ANNOUNCEMENTS/image").post(bytes.toRequestBody(mime.toMediaType())).build(), PictureSent.serializer())?.url?.takeIf { it.isNotBlank() } ?: throw IOException("No address")

// ---- what is sent ---------------------------------------------------------------------------------

/**
 * [a] as it is sent. The server takes the whole of it and keeps nothing of before, so what [was]
 * says that this app doesn't know (a part a newer plugin added) is sent back as it came; what the
 * server only says of it is not sent.
 */
internal fun announcementSent(a: VnAnnouncement, was: JsonObject?): JsonObject {
    val now = MattermostJson.encodeToJsonElement(VnAnnouncement.serializer(), a).jsonObject
    val known = (now.keys - SAID_ONLY).associateWith { now.getValue(it) }.toMutableMap()
    for (part in listOf("card", "schedule")) known[part] = JsonObject(unknown(was?.get(part), now.getValue(part).jsonObject.keys) + now.getValue(part).jsonObject)
    return JsonObject(unknown(was, now.keys + SAID_ONLY) + known)
}

/** What the server says about an announcement and takes from nobody. */
private val SAID_ONLY = setOf("next", "finished", "last", "readyMade", "channelNames", "dueFrom", "madeBy", "madeAt", "changedBy", "changedAt")

private fun unknown(sent: JsonElement?, known: Set<String>): Map<String, JsonElement> = (sent as? JsonObject).orEmpty().filterKeys { it !in known }
