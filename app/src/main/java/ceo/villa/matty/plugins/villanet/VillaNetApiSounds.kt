package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/*
 * The soundboard's routes: short sounds that people in voice play to everybody in their channel.
 * The server keeps the wait after a sound, says who may play and checks every sound it is given.
 */

/**
 * `GET /sounds`: the board as the reader sees it just now. [sounds] is null, and [limits] absent,
 * for somebody who is not in voice; [blocked] is an admin's word about the reader, which nothing
 * in voice undoes. Times are the server's clock, in ms, and 0 for none; [now] is what that clock
 * said as the server answered, 0 from one that doesn't tell (4.12.0 and older). [v] is the word the
 * snapshot's `soundboard` carries: another one means the list has changed.
 */
@Serializable
data class VnSoundBoard(
    val voice: VnSoundVoice = VnSoundVoice(),
    val bot: VnSoundBot = VnSoundBot(),
    val cooldownUntil: Long = 0,
    val busyUntil: Long = 0,
    val now: Long = 0,
    val v: String = "",
    val blocked: Boolean = false,
    val sounds: List<VnSound>? = null,
    val limits: VnSoundLimits? = null,
)

/**
 * Whether the reader is in voice ([in]), where, and whether a sound would play ([can]), with the
 * reason when it would not ([why]): not_in_voice, two_sessions, muted, deafened, suppressed,
 * not_registered, bot_offline or bot_cannot.
 */
@Serializable
data class VnSoundVoice(val `in`: Boolean = false, val channel: String = "", val can: Boolean = false, val why: String = "")

/** Whether the plugin can play into Mumble just now; with the admin's list, [line] says what is in the way. */
@Serializable
data class VnSoundBot(val ok: Boolean = false, val line: String = "")

@Serializable
data class VnSound(
    val id: String = "",
    val name: String = "",
    val emoji: VnSoundEmoji = VnSoundEmoji(),
    /** How long it is. */
    val ms: Long = 0,
    /** Who added it, as the server calls them. */
    val owner: String = "",
    val mine: Boolean = false,
)

/** A sound's emoji: [kind] "system" or "custom", and its [name] without colons. */
@Serializable
data class VnSoundEmoji(val kind: String = "", val name: String = "", val unified: String = "", val id: String = "")

/**
 * What the server allows: a sound's length, how many each person and the board may have, how many
 * the reader may still add ([left]), and the most bytes of one of a sound's packets.
 */
@Serializable
data class VnSoundLimits(
    val maxMs: Long = SOUND_MAX_MS,
    val perPerson: Int = SOUNDS_EACH,
    val total: Int = 0,
    val name: Int = SOUND_NAME_MOST,
    val left: Int = 0,
    val cooldownMs: Long = SOUND_COOLDOWN_MS,
    val packetBytes: Int = PACKET_BYTES_MEAN,
)

/** `POST /sounds/play`: the sound the reader started, on the server's clock, which said [now] as it answered (0 as for [VnSoundBoard]). */
@Serializable
data class VnSoundPlay(val startedAt: Long = 0, val endsAt: Long = 0, val cooldownUntil: Long = 0, val channel: String = "", val now: Long = 0)

@Serializable
data class VnSoundAdded(val id: String = "")

@Serializable
data class VnSoundsDeleted(val deleted: Int = 0)

/** `GET /takebacks`: how many sounds the reader has on the board, whether or not the board is on. */
@Serializable
data class VnTakebacks(val sounds: Int = 0)

/**
 * `GET /admin/sounds`, for system admins: every sound with who added it and how loud it is, and
 * who may not use the board. [readable] false: the stored list can't be read, and nothing can be
 * added or changed until it is started afresh.
 */
@Serializable
data class VnAdminSounds(
    val on: Boolean = false,
    val readable: Boolean = true,
    val bot: VnSoundBot = VnSoundBot(),
    val totals: Totals = Totals(),
    val sounds: List<VnAdminSound> = emptyList(),
    val blocked: List<VnSoundBlocked> = emptyList(),
) {
    @Serializable
    data class Totals(val sounds: Int = 0, val bytes: Long = 0, val people: Int = 0)
}

/** One sound in the admin's list. [ok] false: its stored bytes are damaged, and it can't be played. */
@Serializable
data class VnAdminSound(
    val id: String = "",
    val name: String = "",
    val emoji: VnSoundEmoji = VnSoundEmoji(),
    val ownerId: String = "",
    val owner: String = "",
    val ms: Long = 0,
    val ok: Boolean = true,
    /** When it was added. */
    val at: Long = 0,
)

@Serializable
data class VnSoundBlocked(val userId: String = "", val username: String = "", val name: String = "", val at: Long = 0)

/** `POST /admin/sounds/check`: whether the plugin can play into Mumble, asked of Mumble just now. */
@Serializable
data class VnSoundCheck(val ok: Boolean = false, val line: String = "")

internal suspend fun VillaNetApi.soundBoard(): VnSoundBoard = get("/sounds", VnSoundBoard.serializer())

internal suspend fun VillaNetApi.playSound(id: String): VnSoundPlay =
    post("/sounds/play?id=${enc(id)}", JsonObject(emptyMap()), VnSoundPlay.serializer()) ?: VnSoundPlay()

/** Adds a sound made on this phone: [section] is its packets as [packetSection] writes them. */
internal suspend fun VillaNetApi.addSound(name: String, emoji: VnSoundEmoji, section: ByteArray): VnSoundAdded =
    post("/sounds", soundAddBody(name, emoji, section), VnSoundAdded.serializer()) ?: VnSoundAdded()

/** The whole of [addSound]'s request: the server refuses a field it doesn't know. */
internal fun soundAddBody(name: String, emoji: VnSoundEmoji, section: ByteArray): JsonObject = buildJsonObject {
    put("name", name)
    emoji(emoji)
    put("packets", java.util.Base64.getEncoder().encodeToString(section))
}

internal suspend fun VillaNetApi.renameSound(id: String, name: String) {
    post<JsonObject>("/sounds/edit?id=${enc(id)}", buildJsonObject { put("name", name) }, null)
}

internal suspend fun VillaNetApi.setSoundEmoji(id: String, emoji: VnSoundEmoji) {
    post<JsonObject>("/sounds/edit?id=${enc(id)}", buildJsonObject { emoji(emoji) }, null)
}

private fun kotlinx.serialization.json.JsonObjectBuilder.emoji(emoji: VnSoundEmoji) {
    putJsonObject("emoji") { put("kind", emoji.kind); put("name", emoji.name) }
}

internal suspend fun VillaNetApi.removeSound(id: String) {
    post<JsonObject>("/sounds/remove?id=${enc(id)}", JsonObject(emptyMap()), null)
}

/** Takes every sound of the reader's off the board: works with the board off, and without a linked stream. */
internal suspend fun VillaNetApi.removeMySounds(): VnSoundsDeleted =
    post("/sounds/remove-mine", JsonObject(emptyMap()), VnSoundsDeleted.serializer()) ?: VnSoundsDeleted()

/** The packets of one of the reader's own sounds, to hear it without playing it to the channel. */
internal suspend fun VillaNetApi.mySoundPackets(id: String): ByteArray =
    bytes(req("/sounds/audio?id=${enc(id)}").get().build(), SOUND_AUDIO_MOST)

internal suspend fun VillaNetApi.takebacks(): VnTakebacks = get("/takebacks", VnTakebacks.serializer())

// ---- system admins ----------------------------------------------------------------------------

internal suspend fun VillaNetApi.adminSounds(): VnAdminSounds = get("/admin/sounds", VnAdminSounds.serializer())

internal suspend fun VillaNetApi.adminSoundPackets(id: String): ByteArray =
    bytes(req("/admin/sounds/audio?id=${enc(id)}").get().build(), SOUND_AUDIO_MOST)

internal suspend fun VillaNetApi.adminRemoveSound(id: String) {
    post<JsonObject>("/admin/sounds/remove?id=${enc(id)}", JsonObject(emptyMap()), null)
}

/** Stops [username] from playing, adding and changing sounds, or lets them again. The sounds they added stay. */
internal suspend fun VillaNetApi.blockFromSounds(username: String, blocked: Boolean) {
    post<JsonObject>("/admin/sounds/block", buildJsonObject { put("username", username); put("blocked", blocked) }, null)
}

internal suspend fun VillaNetApi.checkSoundBot(): VnSoundCheck =
    post("/admin/sounds/check", JsonObject(emptyMap()), VnSoundCheck.serializer()) ?: VnSoundCheck()

/** Starts an empty board in place of one that can't be read. The server refuses while the list can be read. */
internal suspend fun VillaNetApi.restartSounds() {
    post<JsonObject>("/admin/sounds/restart", JsonObject(emptyMap()), null)
}

/** More than any stored sound takes with its header: a longer answer isn't one. */
private const val SOUND_AUDIO_MOST = 64L * 1024
