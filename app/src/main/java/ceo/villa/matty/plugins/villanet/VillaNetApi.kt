package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.data.api.shallowJson
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.data.net.text
import ceo.villa.matty.data.net.toWebUrlOrNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** The id of the Matty plugin, the server plugin this module speaks for. */
const val VILLANET_ID = "ceo.villa.matty"

/**
 * The id the plugin had before 4.0.0, when it was VillaNET. Kept only for what was posted
 * under it: links that name it open the same clips and plans as links that name [VILLANET_ID].
 */
const val PREDECESSOR_ID = "ceo.villa.villanet"

/** The plugin's own name: what to call it until the server says, and when it says nothing. */
const val PRODUCT_NAME = "Matty"

/** What to call the plugin wherever a person reads it: the server's name for it, or [PRODUCT_NAME]. */
fun nameOf(access: VnAccess?): String = access?.name?.trim().orEmpty().ifEmpty { PRODUCT_NAME }

// ---- models (field names follow webapp/src/types.ts of the plugin) ---------------------------

/**
 * `GET /access`: the reader's access, and which plugin is answering. It is the one read about
 * the reader that every screen needs, and the one a player repeats while it plays. A link and an
 * unlink answer with the same two facts, so whoever made the change has no need to ask.
 *
 * (Who the reader is, their name and whether they're an admin come from the Mattermost session.
 * What the plugin holds of the reader besides is `/me`, which also carries their stream key: it is
 * asked for without the key, from a plugin that can leave it out, or not at all ([VnMe]). A secret
 * that isn't in memory can't leak from it.)
 */
@Serializable
data class VnAccess(
    /** linked | letIn | locked | unknown */
    val access: String = "unknown",
    val configured: Boolean = false,
    /** Which client contract the server speaks (the plugin's contract/README.md). */
    val contract: Int = 0,
    /** The plugin's own version ("4.0.0"), to name in a notice. */
    val version: String = "",
    /**
     * What this server calls the plugin, to say wherever a person reads it; "" when it didn't say
     * (a link's answer doesn't). Read it through [nameOf], which supplies [PRODUCT_NAME].
     */
    val name: String = "",
    /** Whether this plugin is a signed release; null when it didn't say (a link's answer doesn't). See [VnRelease]. */
    val release: VnReleaseWord? = null,
    /** What the app check is set to here, and what it found for this session; null when it didn't say. */
    val app: VnAppWord? = null,
    /** Whether this server takes push registrations (from 4.1.0), with the key to register with; null when it didn't say. */
    val push: VnPushWord? = null,
    /** Whether people may talk in voice channels from here (from 4.3.0); null when it didn't say or voice is off. */
    val voice: VnVoiceWord? = null,
    /**
     * A newer release of the plugin than the one running (from 4.4.0): only to a system admin,
     * and only while the server's admin has it look for one; null otherwise.
     */
    val update: VnUpdateWord? = null,
    /**
     * Whether this server notes when each person was last connected (from 4.6.0, only while its
     * admin has it on): `GET /people/seen` answers then. See [lastSeenOffered].
     */
    val lastSeen: Boolean = false,
    /**
     * The address streaming software publishes to (from 4.8.0), for a reader who may watch, while
     * the server's admin has set one; "" otherwise. Read it through [whipShown].
     */
    val whip: String = "",
    /**
     * Whether the reader is let in because the server lets every member in (from 4.8.0). [access]
     * is still "letIn"; this and [can] are the only difference.
     */
    val everybody: Boolean = false,
    /** What a reader let in by that setting may do besides watching ([CAN_VOTE], [CAN_JOIN]). See [mayDo]. */
    val can: List<String> = emptyList(),
    /** The copies this server keeps of pictures from other sites (from 4.12.0); null when it keeps none or didn't say. */
    val pictures: VnPicturesWord? = null,
    /** Whether this server asks Giphy in the app's place, for the GIF picker (from 4.14.0, on unless its admin switched it off). */
    val gifSearch: Boolean = false,
    /**
     * What there is to offer the reader about a bearer token this server makes (from 4.15.0); null when
     * there is nothing, on a server that makes none, and in a link's answer. See [VnPublishKeyWord].
     */
    val publishKey: VnPublishKeyWord? = null,
) {
    val canWatch get() = access == "linked" || access == "letIn"
    val linked get() = access == "linked"

    companion object {
        /**
         * The contract revision this app is written against, and the first version of the plugin
         * that spoke it: the plugin's contract/contract.json, which VillaNetContractTest holds
         * these to.
         */
        const val CONTRACT = 4
        const val SINCE = "4.0.0"
    }
}

/**
 * What `/access` says of a bearer token this server makes, for the reader alone (4.15.0). What is
 * offered follows these three words and nothing else: never [VnAccess.whip] or the plugin's version.
 */
@Serializable
data class VnPublishKeyWord(
    /** The reader has linked no stream, and one press makes them one. See [setUpOffered]. */
    val canMake: Boolean = false,
    /** The stream the reader has linked was made here: its token can be shown, copied and replaced. */
    val made: Boolean = false,
    /** Beside [made]: the token is another one than the reader was last shown, and the old one no longer works. */
    val replaced: Boolean = false,
)

/**
 * What `/access` says of the copies this server keeps of pictures from other sites (4.12.0), at
 * `GET /picture?url=`: [except] is the sites it leaves alone, each with everything under it.
 */
@Serializable
data class VnPicturesWord(val except: List<String> = emptyList())

/** Where the plugin of [client]'s server answers with its copies: see [VnPicturesWord]. */
internal fun pictureRoute(client: MattermostClient): HttpUrl = "${client.baseUrl}/plugins/$VILLANET_ID/api/v1/picture".toHttpUrl()

/** Where the plugin of [client]'s server answers in Giphy's place: see [VnAccess.gifSearch]. */
internal fun gifRoute(client: MattermostClient): HttpUrl = "${client.baseUrl}/plugins/$VILLANET_ID/api/v1/gifs".toHttpUrl()

/** All the snapshot says of the levels while they are on (4.8.0): a word that moves whenever `GET /levels` would say something else. */
@Serializable
data class VnLevelsRef(val version: String = "")

/**
 * `GET /levels` (4.8.0): everybody who has earned any XP, by user id, with their level (0
 * included). Somebody not listed is at level 0. Read with the tag of the copy in hand.
 */
@Serializable
data class VnLevels(
    val version: String = "",
    val people: Map<String, Int> = emptyMap(),
)

/**
 * `GET /levels/person?id=` (4.8.0): what a profile says of a level, worked out by the server. [xp] is the
 * total, [levelXP] the XP inside the current level, [nextXP] what the current level needs in all,
 * [rank] the place by XP among everybody listed (0 for somebody not listed), [messages] the
 * messages that counted.
 */
@Serializable
data class VnLevelPerson(
    val level: Int = 0,
    val xp: Long = 0,
    val levelXP: Long = 0,
    val nextXP: Long = 0,
    val rank: Int = 0,
    val messages: Long = 0,
)

/** A row of the Chat board in `GET /boards` (4.8.0): the other boards' row, with [xp] and [level] for the seconds. */
@Serializable
data class VnChatRow(
    val rank: Int = 0,
    val title: String = "",
    val xp: Long = 0,
    val level: Int = 0,
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
)

/**
 * All the snapshot says of the profile looks while they are on (4.8.0): a word that moves whenever
 * `GET /looks` would say something else, and whether pictures behind names are on too ([pictures],
 * absent while they are off).
 */
@Serializable
data class VnLooksRef(val version: String = "", val pictures: Boolean = false)

/** `GET /looks` (4.8.0): everybody who has chosen a look, by user id. Read with the tag of the copy in hand. */
@Serializable
data class VnLooks(
    val version: String = "",
    val people: Map<String, VnLook> = emptyMap(),
)

/**
 * Somebody's look as the server made it readable: every colour `#rrggbb`, each absent when not
 * chosen. [nameOnDark] is drawn on a surface whose relative luminance is under 0.18, [nameOnLight]
 * on any other; the accents the same way. [text] comes with a [background] or a [picture]: every
 * word on such a row is drawn in it (and the name too, for a reader with colorful names off).
 * [chosenBackground] (from 4.11.1) is the background as it was chosen, only when the server had to
 * move it for the words to be read: [background] is then the shade it moved it to.
 */
@Serializable
data class VnLook(
    val name: String? = null,
    val nameOnDark: String? = null,
    val nameOnLight: String? = null,
    val background: String? = null,
    val accent: String? = null,
    val accentOnDark: String? = null,
    val accentOnLight: String? = null,
    val text: String? = null,
    val picture: VnLookPicture? = null,
    val chosenBackground: String? = null,
)

/** The picture behind somebody's name: [v] a fingerprint of it, [type] "jpeg", "webp" or "gif", and for a GIF the part that shows. */
@Serializable
data class VnLookPicture(
    val v: String = "",
    val type: String = "",
    /** `[x, y, w, h]` in fractions of the picture, read with [bannerCropOf]; kept as it came. */
    val crop: kotlinx.serialization.json.JsonElement? = null,
)

/**
 * `update` in `GET /access`: the newer release's version, its page (which the app opens only when
 * it is the page the app builds: [pluginUpdateOf]), and whether a system admin can install it from
 * the app ([install], from 4.4.0; missing is false).
 */
@Serializable
data class VnUpdateWord(val version: String = "", val url: String = "", val install: Boolean = false)

/**
 * `GET /admin/update` (from 4.4.0), a system admin's view of the plugin's updates, as the System
 * Console's card reads it: whether Look for updates is on, the running version, this server's
 * platform, the newest release seen and its page, when it last looked, its last trouble, and
 * while a newer one is known whether it can be installed from here and how many phones are in
 * voice. Matty's Admin page shows it ([updateCardLines]).
 */
@Serializable
data class VnUpdateStatus(
    val enabled: Boolean = false,
    val running: String = "",
    val platform: String = "",
    val latest: String = "",
    val newer: Boolean = false,
    val url: String = "",
    val lookedAt: Long = 0,
    val trouble: String = "",
    val troubleAt: Long = 0,
    val install: VnUpdateInstall? = null,
    val inVoice: Int = 0,
)

/** Whether a bundle of the newer release can be had from here, and when not, every reason, in order. */
@Serializable
data class VnUpdateInstall(val ready: Boolean = false, val missing: List<String> = emptyList())

/** `release` in `GET /access`: what the plugin found of its own folder, which the app verifies for itself ([VnRelease]). */
@Serializable
data class VnReleaseWord(
    /** signed | unsigned | altered */
    val state: String = "",
    val version: String = "",
)

/**
 * `GET /release`: the release this plugin presents, the manifest and both signatures over it,
 * whenever it has a release folder. The app never takes [state] for it: see [releaseVerdictOf].
 */
@Serializable
data class VnRelease(
    val state: String = "",
    val version: String = "",
    /** With "altered": what the plugin found not as signed. */
    val reason: String = "",
    /** The manifest's text: its UTF-8 bytes (ASCII) are what is signed. */
    val manifest: String = "",
    /** RSASSA-PSS (SHA-512) over the manifest, base64. */
    val rsa: String = "",
    /** ML-DSA-87 over the manifest, base64. */
    val mldsa87: String = "",
)

/**
 * `app` in `GET /access`, for the session asking: [check] is the server's setting (off | report
 * | require), [state] what it found (verified | unverified | none), [reason] why, in its words;
 * and the server's [minimum] Matty.
 */
@Serializable
data class VnAppWord(
    val check: String = "",
    val state: String = "",
    val reason: String = "",
    /** With verified: only the development build of the plugin would pass it (an emulator, a debug build). */
    val development: Boolean = false,
    /** The app's version code the verdict was for, as Android attested it. */
    val versionCode: Long = 0,
    /**
     * The oldest Matty this server takes (from 4.4.0), `N.N.N`, for everybody; "" when none is
     * set. An app older than it closes the server: see [ceo.villa.matty.data.session.AppNeedKeeper].
     */
    val minimum: String = "",
)

/**
 * `push` in `GET /access` (from 4.1.0): [state] is "on" or "off" ("" when it didn't say); [key],
 * while on, the server's VAPID public key (87 characters), which the distributor is given as
 * `vapid` and the server as `key`; [reason], while off, the server's sentence to show.
 */
@Serializable
data class VnPushWord(val state: String = "", val key: String = "", val reason: String = "") {
    val on: Boolean get() = state == "on"
}

/**
 * `voice` in `GET /access` (from 4.3.0, while the server has voice on): [talk] is "on" while a
 * phone may join a voice channel and talk, "off" otherwise, with [reason], the server's sentence,
 * when it has one to give. [tcp] (from 4.8.0): the server also takes voice over TCP just now.
 */
@Serializable
data class VnVoiceWord(val talk: String = "", val reason: String = "", val tcp: Boolean = false) {
    val on: Boolean get() = talk == "on"
}

/** The first plugin version that hears a `bye` on the data channel `voice`, and may take voice over TCP. */
const val VOICE_BYE_SINCE = "4.8.0"

/** Whether the plugin at [version] ends a session at once on the phone's `bye` (see [VOICE_BYE]). */
fun voiceByeOffered(version: String?): Boolean = !version.isNullOrBlank() && !olderThan(version, VOICE_BYE_SINCE)

/**
 * Whether a voice connection to the server [access] describes may use TCP candidates: a plugin of
 * 4.8.0 or newer that says `voice.tcp` just now. Otherwise only UDP, as the server listens on UDP alone.
 */
fun voiceTcpOn(access: VnAccess?): Boolean =
    access != null && voiceByeOffered(access.version) && access.voice?.tcp == true

/** The phone's one message on the data channel `voice` (from 4.8.0): it leaves, now. */
const val VOICE_BYE = """{"type":"bye"}"""

/** How long the HTTP join may take in all: the server's own work on a join ends well within it. */
const val VOICE_JOIN_CALL_MS = 30_000L

/** The first plugin version with voice channels: before it, `voice` in `/access` and the `/voice` routes don't exist. */
const val VOICE_SINCE = "4.3.0"

/** Whether the plugin at [version] has voice channels at all (whether a phone may talk is `voice.talk`). */
fun voiceOffered(version: String?): Boolean = !version.isNullOrBlank() && !olderThan(version, VOICE_SINCE)

/** Whether a phone may join and talk on the server [access] describes: 4.3.0 or newer, and `voice.talk` on. */
fun voiceTalkOn(access: VnAccess?): Boolean = access != null && voiceOffered(access.version) && access.voice?.on == true

/** The first plugin version that sends pushes: before it, `push` and the `/me/push` routes don't exist. */
const val PUSH_SINCE = "4.1.0"

/** Whether the plugin at [version] can send pushes at all (whether it does is `push.state`). */
fun pushOffered(version: String?): Boolean = !version.isNullOrBlank() && !olderThan(version, PUSH_SINCE)

/** `PUT /me/push`: this session's UnifiedPush address, its two keys, and the key it was registered with. */
@Serializable
data class VnPushRegistration(val endpoint: String, val p256dh: String, val auth: String, val key: String) {
    override fun toString() = "VnPushRegistration"
}

/**
 * How this session's push registration stands, the answer of every `/me/push` route:
 * [state] none | pending | confirmed | refused | failing | refresh; [host] the push server's host;
 * [status] what it answered (with refused); [kind] how sending fails (with failing:
 * unreachable | address | certificate | answer); [since] when the state began (Unix ms).
 */
@Serializable
data class VnPushState(
    val state: String = "",
    val host: String = "",
    val status: Int = 0,
    val kind: String = "",
    val since: Long = 0,
)

/** `POST /app/challenge`: a challenge for this session, good for one answer until [expires] (ms). */
@Serializable
data class VnAppChallenge(val challenge: String = "", val expires: Long = 0)

/** `POST /app/attest`'s body. [claims] is the app's own word about itself, kept beside the verdict and never decided by. */
@Serializable
data class VnAttestRequest(val challenge: String, val origin: String, val chain: List<String>, val claims: VnAppClaims)

@Serializable
data class VnAppClaims(
    @kotlinx.serialization.SerialName("package") val packageName: String = "",
    val versionCode: Long = 0,
    val currentSigner: String = "",
    val history: List<String> = emptyList(),
    val hybrid: Boolean = false,
)

/** `POST /app/attest`'s answer: the verdict for this session, as `GET /access` will say it. */
@Serializable
data class VnAttestAnswer(
    val state: String = "",
    val reason: String = "",
    val development: Boolean = false,
    val versionCode: Long = 0,
    val expires: Long = 0,
)

/** `GET /people/seen` (from 4.6.0): when the server last saw [id] connected, in ms; 0 when it never has since it began noting. */
@Serializable
data class VnSeen(val id: String = "", val seen: Long = 0)

/** `POST /clips/download-ticket`: a ticket for one download, as an address whose `t` alone the app takes. */
@Serializable
data class VnClipTicket(val url: String = "")

/**
 * `POST /twitch/watch` (from 4.6.0): the page that plays a Twitch channel inside Matty, as a path
 * from the server's base ([url]), and the host that page names to Twitch as its parent ([parent]).
 * See [twitchPlayerAddress].
 */
@Serializable
data class VnTwitchWatch(val url: String = "", val parent: String = "")

/**
 * One person in the snapshot's index, with the server's rules already applied: what a screen
 * showing that person anywhere (a post, the member list, a profile) needs, in one lookup.
 */
@Serializable
data class VnPersonFacts(
    /** The handle of the card that stands for them while they're on the air; empty when they aren't. */
    val live: String = "",
    /** "open", or "muted" when every voice session of theirs is; empty when they aren't in voice. */
    val voice: String = "",
    /** The custom status VillaNET is holding for them: "live" or "birthday"; empty when it's their own. */
    val badge: String = "",
    /** The awards drawn beside their name, in order, at most four: their own choice, or the server's. */
    val awards: List<VnAwardBeside> = emptyList(),
)

/** One award beside a name: what to draw ([kind] and its rank or tier) and [label], what a screen reader hears. */
@Serializable
data class VnAwardBeside(
    val id: String = "",
    /** alltime | month | past | snooper | clipper | fan | ach */
    val kind: String = "",
    /** The crown's and the calendars' place, 1 to 3; a past month's best; 0 otherwise. */
    val rank: Int = 0,
    /** An achievement: its family's id, and how many steps. */
    val family: String = "",
    val tier: Int = 0,
    val label: String = "",
)

/**
 * `GET /accounts` (VillaNET 3.4.0): everyone's connected Steam and Hytale accounts, and from Matty
 * Plugin 4.14.0 their Twitch channels, in one answer, for the member list, DMs and profiles. Linked and let-in readers only; locked ones get a 403.
 */
@Serializable
data class VnAccounts(
    /** Changes only when [people] does. */
    val v: String = "",
    val steam: VnSteamService = VnSteamService(),
    val hytale: VnHytaleService = VnHytaleService(),
    val twitch: VnTwitchService = VnTwitchService(),
    /** By Mattermost user id; empty, never absent, when nobody is connected. */
    val people: Map<String, VnPersonAccounts> = emptyMap(),
)

@Serializable
data class VnSteamService(
    val on: Boolean = false,
    /** A good read from Steam in the last five minutes: only then are statuses (and games) given. */
    val fresh: Boolean = false,
)

@Serializable
data class VnHytaleService(val on: Boolean = false)

@Serializable
data class VnHytaleStatus(val name: String = "")

@Serializable
data class VnTwitchService(val on: Boolean = false)

/** Whose Twitch channel somebody connected, live there or not: [login] is what its address is made of, [name] how Twitch writes it. */
@Serializable
data class VnTwitchChannel(val login: String = "", val name: String = "")

@Serializable
data class VnPersonAccounts(
    val steam: VnSteamStatus? = null,
    val hytale: VnHytaleStatus? = null,
    val twitch: VnTwitchChannel? = null,
    /** What they're doing, in a line, as VillaNET decides it once for every client. See [personsOf]. */
    val activity: VnActivity? = null,
)

/**
 * "Playing ELDEN RING", or "Streaming ELDEN RING" when their own stream is of that very game.
 * The server puts the game Steam reports and what the stream says together (by Steam's own id for
 * the game where it has one); the app prints the answer and compares nothing itself.
 */
@Serializable
data class VnActivity(
    /** playing | streaming */
    val kind: String = "",
    /** The game. Empty only with "playing", for a game Steam doesn't name. */
    val title: String = "",
    /** Who names it: steam | panel (the stream's own "What's on?") | twitch */
    val source: String = "",
)

@Serializable
data class VnSteamStatus(
    val name: String = "",
    /** Built by the server from the SteamID: https://steamcommunity.com/profiles/<id> */
    val url: String = "",
    /** online | busy | away | offline, or "" while Steam's read isn't fresh. */
    val state: String = "",
    /** Steam reports a game for a public profile. [game] may be empty even then. */
    val inGame: Boolean = false,
    val game: String? = null,
)

@Serializable
data class VnSnapshot(
    val streams: List<VnStream> = emptyList(),
    /** When to read the boards again ([VnBoards]): absent only before the server's first poll. */
    val boards: VnBoardsRef? = null,
    val schedule: List<VnPlan> = emptyList(),
    val voice: VnVoice? = null,
    /** By user id; always sent, empty when nobody is live, in voice or wearing a badge. See [personsOf]. */
    val people: Map<String, VnPersonFacts> = emptyMap(),
    val fetchedAt: Long = 0,
    val configured: Boolean = false,
    val error: String = "",
    /** Left out by the server when previews are off. */
    val livePreviews: Boolean = false,
    val twitchOn: Boolean = false,
    val twitchEmbed: Boolean = false,
    val clips: VnClipsInfo? = null,
    /** When to read the banners again ([VnBanners]): the one word the snapshot says of them. */
    val banners: VnBannersRef? = null,
    /** While levels are on (4.8.0): when to read `GET /levels` again. Absent while they are off. */
    val levels: VnLevelsRef? = null,
    /** While profile looks are on (4.8.0): when to read `GET /looks` again. Absent while they are off. */
    val looks: VnLooksRef? = null,
    /** The held ends of streams that have stopped, newest first, which those who were watching may still clip for a while. */
    val clipTails: List<VnClipTail> = emptyList(),
    /** While the soundboard is on and the voice server answers: when to read `GET /sounds` again. */
    val soundboard: VnSoundboardRef? = null,
    /** How the server takes pictures: absent from a plugin older than that word (up to 4.11.1). See [webpTaken], [webpPhotosTaken]. */
    val pictures: VnPictures? = null,
    /** When to read `GET /free-times` again (4.14.0). A plugin that has no free times sends none. */
    val freeTimes: VnFreeTimesRef? = null,
)

/**
 * What the snapshot says of pictures: the [types] the picture routes take besides those they always
 * took, what else [photos] in messages may be there (absent where the plugin can't put Mattermost's
 * previews of them right), and whether the server's admin is trying [avif] (absent while not). The
 * plugin makes its own AVIF copies, of stills and clip pictures: nobody ever sends it one.
 */
@Serializable
data class VnPictures(val types: List<String> = emptyList(), val photos: List<String> = emptyList(), val avif: Boolean = false)

/** Whether a still banner, or picture behind a name, may be sent as a WebP to the server that says [s]. */
internal fun webpTaken(s: VnSnapshot?): Boolean = s?.pictures?.types.orEmpty().contains("image/webp")

/** Whether a photo in a message may be a WebP on the server that says [s]. */
internal fun webpPhotosTaken(s: VnSnapshot?): Boolean = s?.pictures?.photos.orEmpty().contains("image/webp")

/** The held end of a stream that has stopped ([reason]: "ended" or "dropped"), clippable until [until] (ms). */
@Serializable
data class VnClipTail(
    val handle: String = "",
    val title: String = "",
    val userId: String = "",
    val reason: String = "",
    val endedAt: Long = 0,
    val until: Long = 0,
    val heldMs: Long = 0,
)

/** All the snapshot says of the soundboard: a word that moves whenever the board does. */
@Serializable
data class VnSoundboardRef(val v: String = "")

/** All the snapshot says of the banners: a word that moves whenever anybody's is set, replaced or taken away. */
@Serializable
data class VnBannersRef(val version: String = "")

/**
 * `GET /banners` (VillaNET 3.7.0): who has a profile banner, and which picture it is. Read when a
 * profile opens and the snapshot's word ([VnBannersRef]) is not this copy's [version].
 */
@Serializable
data class VnBanners(
    val version: String = "",
    /** By user id; empty, never absent, when nobody has one. */
    val people: Map<String, VnBanner> = emptyMap(),
)

/** Somebody's banner: [v] is a fingerprint of its bytes, so a new picture is a new address. */
@Serializable
data class VnBanner(
    val v: String = "",
    /** image/jpeg | image/png | image/webp | image/gif */
    val type: String = "",
    /**
     * From VillaNET 3.8.0, the part that shows, `[x, y, w, h]` in fractions of the picture: read
     * with [bannerCropOf], which takes anything it can't use as none (the middle shows). Kept as
     * it came, so a crop the app can't read never stops the list being read.
     */
    val crop: kotlinx.serialization.json.JsonElement? = null,
)

/** All the snapshot says of the boards: a word that moves when anything in them but a board's seconds does. */
@Serializable
data class VnBoardsRef(val version: String = "")

/**
 * `GET /boards` (VillaNET 3.6.0): the airtime boards and everybody's record. They rode the
 * snapshot until then; a board's seconds tick for as long as anybody is on the air, so the whole
 * snapshot went to every connection once a minute to say so. Now they are read when somebody
 * looks at a board or a profile, with the tag of the copy in hand, and the snapshot says in one
 * word ([VnBoardsRef]) when anything else in them has changed. Open to every signed-in reader.
 *
 * The app decides nothing about who holds what: the rows of a person's record come decided, in
 * order, each with its title and its facts ([VnAwardRow]), and the app gives them their artwork
 * and writes the figures the reader's way.
 */
@Serializable
data class VnBoards(
    val version: String = "",
    val allTime: List<VnLeader> = emptyList(),
    val month: List<VnLeader> = emptyList(),
    /** The month in progress, by name ("November 2026"); empty while the boards are off. */
    val monthLabel: String = "",
    /** Each streamer's biggest fan; empty, with [fansOn] false, while biggest fans are off. */
    val fans: List<VnFan> = emptyList(),
    val fansOn: Boolean = false,
    /** By user id, for everybody who holds anything; empty, never absent, when nobody does. */
    val people: Map<String, VnRecord> = emptyMap(),
    /** The Chat board while levels are on (4.8.0): the ten with the most XP. Absent while nobody has any. */
    val chat: List<VnChatRow> = emptyList(),
    /** How many people have any XP, of whom [chat] shows the first ten. */
    val chatTotal: Int = 0,
    /** How many are on each airtime board, of whom [allTime] and [month] name the first. */
    val allTimeTotal: Int = 0,
    val monthTotal: Int = 0,
    /** Everybody's podiums in the months that have ended. */
    val monthMedals: List<VnMonthMedals> = emptyList(),
    /** Whether the Snoopers' boards (hours spent watching others) are on: off is no board, on with nobody on it is an empty one. */
    val watchBoards: Boolean = false,
    val watchMonth: List<VnLeader> = emptyList(),
    val watchAllTime: List<VnLeader> = emptyList(),
    val watchMonthTotal: Int = 0,
    val watchAllTimeTotal: Int = 0,
    /** Whose clips have the most upvotes, all time; null while nobody's have any. */
    val bestClipper: VnBestClipper? = null,
    /** The achievements there are, in the catalogue's order; empty while they are off. */
    val achievementKinds: List<VnAchievementKind> = emptyList(),
    /** Who holds which steps of them. */
    val achievements: List<VnAchiever> = emptyList(),
)

/** Somebody's whole record, as their profile shows it, whatever they show beside their name. */
@Serializable
data class VnRecord(val rows: List<VnAwardRow> = emptyList())

/**
 * One row of a record. Only the facts of its own [kind] are sent, and none is formatted:
 * seconds are seconds, and months are "YYYY-MM", newest first.
 */
@Serializable
data class VnAwardRow(
    /** board | clipper | fan | achievements | months */
    val kind: String = "",
    /** alltime | month | snooper | clipper | fan:<streamer id> | achievements | past */
    val id: String = "",
    /** The place that tints the row and picks its artwork: 1 to 3, and 0 for the achievements. */
    val rank: Int = 0,
    val title: String = "",
    // A place on a board: which, how long, and what the time was spent on when it wasn't streaming.
    val board: String = "",
    val seconds: Long = 0,
    val doing: String = "",
    // The Best Clipper's score.
    val upvotes: Int = 0,
    val clips: Int = 0,
    // A biggest fan: of whom, and for how long.
    val streamerId: String = "",
    val streamer: String = "",
    val hours: Long = 0,
    /** The achievements, one step a family, in the catalogue's order. */
    val steps: List<VnAwardStep> = emptyList(),
    /** The months won, and second and third places, whichever there are. */
    val gold: List<String> = emptyList(),
    val tallies: List<VnAwardTally> = emptyList(),
)

@Serializable
data class VnAwardStep(val id: String = "", val tier: Int = 0, val name: String = "")

@Serializable
data class VnAwardTally(val rank: Int = 0, val months: List<String> = emptyList())

@Serializable
data class VnFan(val streamerId: String = "", val streamer: String = "", val fanId: String = "", val fan: String = "", val hours: Long = 0)

@Serializable
data class VnStream(
    val handle: String,
    val title: String = "",
    val motd: String = "",
    val paused: Boolean = false,
    val alwaysOn: Boolean = false,
    val viewers: Int = 0,
    val bitrate: Long = 0,
    val streamStart: String = "",
    val videoTracks: Int = 0,
    val audioTracks: Int = 0,
    val userId: String = "",
    val username: String = "",
    val displayName: String = "",
    val stillVersion: String = "",
    val pictureVersion: String = "",
    val thumbnailVersion: String = "",
    val previewVersion: String = "",
    val watchers: List<VnWatcher>? = null,
    val others: Int = 0,
    val nowPlaying: VnNowPlaying? = null,
    val source: String = "",
    val twitchLogin: String = "",
    val twitchCategory: String = "",
    val coveredBy: String = "",
    /** This Broadcast Box stream's person is also live on Twitch, under this login. */
    val alsoTwitch: String = "",
    /** The awards on its card: the streamer's, as beside their name. */
    val awards: List<VnAwardBeside> = emptyList(),
    /** How the stream was matched to its person: "manual" (they linked it), "username" (a guess by name), "twitch", "" for nobody. */
    val linkSource: String = "",
    /** When the picture under [stillVersion] was taken (RFC 3339). */
    val stillAt: String = "",
    /** Where clipping it stands: starting | ready | failed | unsupported | full | queued | off; empty while clips are off. */
    val clip: String = "",
    /** While ready: from when (ms) what was streamed is held. */
    val clipFrom: Long = 0,
    /** Until when (ms) the held end of an earlier run of it can still be clipped; 0 for none. */
    val clipTail: Long = 0,
    /** Whoever watches it can write beside it (from 4.17.0): see [VnStreamChat]. */
    val chat: Boolean = false,
) {
    val isTwitch get() = source == "twitch"
    val name get() = displayName.ifBlank { title.ifBlank { username } }
}

@Serializable
data class VnWatcher(val userId: String = "", val who: String = "")

@Serializable
data class VnNowPlaying(val category: String = "", val title: String = "", val media: VnMedia? = null)

@Serializable
data class VnMedia(
    val ref: String = "",
    val kind: String = "",
    val title: String = "",
    val year: String = "",
    val overview: String = "",
    /** One line about it: how long, how many seasons, the genres. */
    val facts: String = "",
    val link: String = "",
    val source: String = "",
)

@Serializable
data class VnLeader(val rank: Int = 0, val title: String = "", val seconds: Long = 0, val userId: String = "", val twitchSeconds: Long = 0)

@Serializable
data class VnPlan(
    val id: String,
    val title: String = "",
    val startsAt: Long = 0,
    val category: String = "",
    val userId: String = "",
    val who: String = "",
    val media: VnMedia? = null,
    val joined: List<VnWatcher>? = null,
    /**
     * No room for anybody else, by the server's own count of the places taken: the Join it would
     * refuse. Never counted here from [joined], which leaves out people whose accounts are gone.
     */
    val full: Boolean = false,
)

/**
 * The snapshot's voice roster: whether the plugin is connected to the voice server, its channels
 * (from 4.3.0) in tree order (a parent before its children), and everybody in them.
 */
@Serializable
data class VnVoice(
    val connected: Boolean = false,
    val channels: List<VnVoiceChannel> = emptyList(),
    val people: List<VnVoicePerson> = emptyList(),
)

/**
 * One channel on the voice server: [id] 0 is the root; [parent] is null for the root, and for a
 * shown channel whose parent is not shown; [max] 0 is no limit.
 */
@Serializable
data class VnVoiceChannel(
    val id: Int = 0,
    val name: String = "",
    val parent: Int? = null,
    val depth: Int = 0,
    val max: Int = 0,
)

/**
 * Somebody on the voice server. [session] is the voice server's number for this connection,
 * [channel] the channel's id; [muted] covers muted, self muted, deafened and suppressed, [deaf]
 * deafened or self deafened; [phone] when they are there through Matty, whose [userId] is then
 * the Mattermost account that joined.
 */
@Serializable
data class VnVoicePerson(
    val name: String = "",
    val userId: String = "",
    val muted: Boolean = false,
    val session: Long = 0,
    val channel: Int = 0,
    val deaf: Boolean = false,
    val phone: Boolean = false,
)

/** `POST /voice/join`'s answer: the server's SDP, and this phone's place on the voice server. */
@Serializable
data class VnVoiceJoined(val sdp: String = "", val session: Long = 0, val channel: Int = 0, val name: String = "") {
    override fun toString() = "VnVoiceJoined(session=$session, channel=$channel)"
}

/** `POST /voice/move`'s answer. */
@Serializable
data class VnVoiceMoved(val channel: Int = 0)

/** `POST /voice/state`'s answer. */
@Serializable
data class VnVoiceSelfState(val muted: Boolean = false, val deafened: Boolean = false)

/**
 * One message on the `voice` data channel, which only the server speaks on: who is being heard
 * ([talking]), this session's place ([self]), or that the session is over ([end], with [reason]).
 */
@Serializable
data class VnVoiceSignal(
    val talking: List<Long>? = null,
    val self: VnVoiceSelf? = null,
    val end: String? = null,
    val reason: String = "",
)

/**
 * `self` on the data channel: this session's channel, whether the voice server's admin muted it,
 * whether it may not speak there, and whether the voice server holds it self muted and self
 * deafened (its own word, which a plugin before 4.4.0 doesn't send: false).
 */
@Serializable
data class VnVoiceSelf(
    val channel: Int = 0,
    val muted: Boolean = false,
    val suppressed: Boolean = false,
    val selfMuted: Boolean = false,
    val selfDeafened: Boolean = false,
)

/** `POST /voice/join`'s body. */
internal fun voiceJoinBody(channel: Int, muted: Boolean, deafened: Boolean, sdp: String): JsonObject = buildJsonObject {
    put("channel", channel)
    put("muted", muted || deafened)
    put("deafened", deafened)
    put("sdp", sdp)
}

/** `POST /voice/state`'s body: deafened is always muted too. */
internal fun voiceStateBody(muted: Boolean, deafened: Boolean): JsonObject = buildJsonObject {
    put("muted", muted || deafened)
    put("deafened", deafened)
}

@Serializable
data class VnClipsInfo(
    val enabled: Boolean = false,
    val lengthSeconds: Int = 0,
    val retentionDays: Int = 0,
    val count: Int = 0,
    /** When the newest clip was made (ms); 0 when there is none. Older than it was: a clip has gone. */
    val newest: Long = 0,
    /** Changes whenever a clip, a title, a picture or a count does: what the app's copies are good for. */
    val version: String = "",
    /** While the server keeps its 3 most upvoted clips past their time (Matty Plugin 4.7.0 on); absent otherwise. */
    val keepTop: Boolean = false,
    /** While the server shares every new clip in the main chat by itself, as whoever made it; absent otherwise. */
    val shareNew: Boolean = false,
)

@Serializable
data class VnPerson(val userId: String = "", val username: String = "", val displayName: String = "", val name: String = "")

@Serializable
data class VnTag(
    val category: String = "",
    val title: String = "",
    /** The title found by a lookup (no overview, no facts); null for one only typed. */
    val media: VnMedia? = null,
)

@Serializable
data class VnClip(
    val id: String,
    val title: String = "",
    val createdAt: Long = 0,
    val expiresAt: Long = 0,
    val durationMs: Long = 0,
    val leadMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val thumb: String = "",
    val clipper: VnPerson = VnPerson(),
    val streamer: VnPerson = VnPerson(),
    val tag: VnTag? = null,
    val upvotes: Int = 0,
    val voted: Boolean = false,
    val mine: Boolean = false,
    val canVote: Boolean = false,
    val canDelete: Boolean = false,
    val canShare: Boolean = true,
    val canDownload: Boolean = false,
    /** Whether the reader may report it to the admins: not their own, and not a reader let in only to watch. */
    val canReport: Boolean = false,
    /** The reader has reported it already; the server counts each person once, and there is no taking it back. */
    val reported: Boolean = false,
    /** Its place among the 3 most upvoted clips the server keeps (1 to 3); 0 when it is not one of them. */
    val top: Int = 0,
    /** Of the reader's own stream: with [mine], what Yours shows. */
    val ofMyStream: Boolean = false,
    /** The stream's title as it was when the clip was made. */
    val streamNote: String = "",
    /** The size of the file, for the download. */
    val bytes: Long = 0,
    /** How many people have reported it: only in a system admin's own view of the clips. */
    val reports: Int? = null,
    /** Where the server shared it by itself as it was published: only in the answer to that. */
    val sharedTo: VnSharedTo? = null,
    /** Instead of [sharedTo], when it was to be shared and couldn't be. */
    val notShared: Boolean = false,
)

/** The post the server made of a new clip in the main chat. */
@Serializable
data class VnSharedTo(
    val channelName: String = "",
    /** The channel's team, for somebody in several: each has a channel of that name. */
    val teamName: String = "",
)

@Serializable
data class VnClips(val clips: List<VnClip> = emptyList())

@Serializable
data class VnClipCard(
    val id: String = "",
    val title: String = "",
    val createdAt: Long = 0,
    /** When the clip goes, as the server counts it (ms). 0 when it didn't say. */
    val expiresAt: Long = 0,
    val durationMs: Long = 0,
    val thumb: String = "",
    val clipper: VnPerson = VnPerson(),
    val streamer: VnPerson = VnPerson(),
    val tag: VnTag? = null,
    val upvotes: Int = 0,
    val voted: Boolean = false,
    val canVote: Boolean = false,
    /** As [VnClip.top]. */
    val top: Int = 0,
)

@Serializable
data class VnCards(val cards: Map<String, VnClipCard?> = emptyMap())

@Serializable
data class VnVote(val upvotes: Int = 0, val voted: Boolean = false)

/**
 * A refusal, the same from every route: [error] is the sentence to show (the server's wording is
 * the only wording), [code] a stable word for what was refused, and [retryAfterMs], with a refusal
 * that is about time, how long until asking again can work.
 */
@Serializable
data class VnError(
    val error: String = "",
    val code: String = "",
    val retryAfterMs: Long = 0,
    /** A refused change of the plugin's settings: which setting, and what to confirm before saving. */
    val setting: String = "",
    val warnings: List<String> = emptyList(),
)

/**
 * [serverMessage] is the server's own sentence, null when what came back wasn't a refusal of
 * VillaNET's (no answer, a proxy's page): only then does the app use words of its own.
 */
class VillaNetException(
    val code: String,
    message: String,
    val status: Int,
    override val serverMessage: String? = null,
    val retryAfterMs: Long = 0,
    /** As [VnError.setting] and [VnError.warnings]. */
    val setting: String = "",
    val warnings: List<String> = emptyList(),
) : IOException(message), ceo.villa.matty.data.api.ServerError {
    /** Whether Mattermost, or something before it, answered because the plugin isn't running ([pluginAway]). */
    val notRunning: Boolean get() = code.isEmpty() && serverMessage == null && pluginAway(status)
    override val appWords: String? get() = message.takeIf { notRunning }
}

/**
 * Whether an answer of [status] without the plugin's own words means that it isn't running: a
 * plugin that is off or starting again is Mattermost's bare 404, one that broke down over the
 * request a bare 500, and with all plugins off it is a 501. The plugin's own refusals, a route it
 * doesn't have among them, always say why.
 */
internal fun pluginAway(status: Int): Boolean = status == 404 || status == 500 || status == 501 || status == 503

/** The routes a server that requires the app check still answers a Matty that has not passed it. */
private val APP_CHECK_EXEMPT = setOf("/access", "/me", "/release", "/app/challenge", "/app/attest")

/**
 * Whether the app check gates the route at [path] (under `/api/v1`, query left off): every
 * route but the lock screen's, the release's and the two the app proves itself with.
 */
internal fun appCheckGated(path: String): Boolean = path.startsWith("/") && path !in APP_CHECK_EXEMPT

/** The routes the plugin answers with its AVIF copy while the server's admin tries AVIF ([VnPictures.avif]), to whoever names that type. */
private val AVIF_ROUTES = setOf("/stills", "/clips/thumb")
private const val AVIF_TOO = "image/avif,image/webp,*/*"

/**
 * Hears the app check's refusals of what is loaded with the session outside [VillaNetApi]: the
 * stills, thumbnails, pictures and banners the image loader fetches. Each [VillaNetApi] that
 * listens ([VillaNetApi.hearMedia]) hears those of its own plugin's routes. Stills and thumbnails
 * are asked for with the word that an AVIF will do as well.
 */
object PluginMediaRefusals {
    private val listening = java.util.concurrent.CopyOnWriteArrayList<VillaNetApi>()

    internal fun add(api: VillaNetApi) { listening.addIfAbsent(api) }
    internal fun remove(api: VillaNetApi) { listening.remove(api) }

    /** For the media client: a 403 from a listening plugin's routes is read for the app check. */
    val interceptor = Interceptor { chain ->
        val asked = chain.request()
        val response = chain.proceed(
            if (listening.any { it.owns(asked.url) && it.takesAvif(asked.url) }) asked.newBuilder().header("Accept", AVIF_TOO).build() else asked,
        )
        if (response.code == 403 && listening.isNotEmpty()) {
            val url = response.request.url
            listening.firstOrNull { it.owns(url) }?.mediaRefused(response.peekBody(4096).string())
        }
        response
    }
}

/**
 * REST client for the VillaNET plugin, riding on the Mattermost session. [onLocked] hears of every
 * answer that says this reader may not watch (on whichever thread the call ran): what the app
 * holds about them is then behind, and whoever owns that asks again. [onAppCheck] hears, on the
 * same terms, of every request refused for the app check ([APP_UNVERIFIED], with the server's
 * sentence) and of every answer to a route the check gates (null: see [appCheckGated]).
 * [onOutdated] hears, on the same terms, of every request refused for this app being older than
 * the server takes ([APP_OUTDATED], with the server's sentence).
 */
class VillaNetApi(
    private val mm: MattermostClient,
    /** What this server calls the plugin just now, for the app's own words about an answer. */
    private val name: () -> String = { PRODUCT_NAME },
    private val onAppCheck: VillaNetApi.(refused: String?) -> Unit = {},
    private val onOutdated: VillaNetApi.(sentence: String?) -> Unit = {},
    private val onLocked: () -> Unit = {},
) {
    val base = "${mm.baseUrl}/plugins/$VILLANET_ID"
    internal val api = "$base/api/v1"
    internal val json = "application/json; charset=utf-8".toMediaType()

    // What every route is asked with. The routes of one feature are extensions of this class beside
    // that feature (VillaNetApiClips.kt, for one), made of these.

    internal fun req(path: String) = Request.Builder().url(api + path)
        .header("X-Requested-With", "XMLHttpRequest")
        .apply { mm.token?.let { header("Authorization", "Bearer $it") } }

    internal suspend fun <T> run(r: Request, ser: KSerializer<T>?): T? = exchange(r, ser).second

    /** The status code too, for the calls where 200 and 201 mean different things. */
    internal suspend fun <T> exchange(r: Request, ser: KSerializer<T>?, http: OkHttpClient = mm.apiHttp): Pair<Int, T?> = withContext(Dispatchers.IO) {
        mm.newCall(r, http).execute().use { resp ->
            val body = resp.text()
            if (!resp.isSuccessful) throw refusal(resp.code, body)
            answered(r)
            resp.code to (if (ser == null || body.isBlank()) null else MattermostJson.decodeFromString(ser, shallowJson(body)))
        }
    }

    /**
     * As [exchange], and the call is cancelled on the wire (OkHttp's `Call.cancel`) when the
     * calling coroutine is cancelled while it is out: for the request that is given up while it
     * waits. What was already written may still reach the server.
     */
    internal suspend fun <T> exchangeAborting(r: Request, ser: KSerializer<T>?): Pair<Int, T?> = coroutineScope {
        val call = mm.newCall(r)
        val over = AtomicBoolean(false)
        val abort = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { if (!over.get()) call.cancel() }
        }
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { resp ->
                    val body = resp.text()
                    if (!resp.isSuccessful) throw refusal(resp.code, body)
                    answered(r)
                    resp.code to (if (ser == null || body.isBlank()) null else MattermostJson.decodeFromString(ser, shallowJson(body)))
                }
            }
        } catch (e: IOException) {
            // Cancelled because nobody waits for it any more: that is a cancellation, not a failure.
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            over.set(true)
            abort.cancel()
        }
    }

    private val apiUrl = api.toWebUrlOrNull()

    /** Whether [url] is one of this plugin's routes. */
    internal fun owns(url: HttpUrl): Boolean {
        val own = apiUrl ?: return false
        return url.scheme == own.scheme && url.host == own.host && url.port == own.port &&
            url.encodedPath.startsWith(own.encodedPath + "/")
    }

    /** Whether [url], one of this plugin's routes, may be answered with an AVIF. */
    internal fun takesAvif(url: HttpUrl): Boolean = url.encodedPath.removePrefix(apiUrl?.encodedPath.orEmpty()) in AVIF_ROUTES

    /**
     * From now on, the refusals of the pictures loaded from this plugin are heard as its own
     * requests' are ([onAppCheck]); the function given back stops that.
     */
    fun hearMedia(): () -> Unit {
        PluginMediaRefusals.add(this)
        return { PluginMediaRefusals.remove(this) }
    }

    /** A picture of this plugin's refused 403 with [body]: heard if it was for the app check, or for this app's version. */
    internal fun mediaRefused(body: String) {
        val err = runCatching { MattermostJson.decodeFromString(VnError.serializer(), body) }.getOrNull() ?: return
        if (err.code == APP_UNVERIFIED) onAppCheck(err.error.trim().ifBlank { null } ?: "${name()} returned 403")
        if (err.code == APP_OUTDATED) onOutdated(err.error.trim().ifBlank { null })
    }

    /** [r] was answered: if the app check gates its route, the server holds this Matty good enough for it. */
    private fun answered(r: Request) {
        if (appCheckGated(r.url.encodedPath.substringAfter("/plugins/$VILLANET_ID/api/v1", ""))) onAppCheck(null)
    }

    /**
     * Every refusal is one body ([VnError]). [fallback] is what to say when the answer isn't one
     * of VillaNET's at all.
     */
    private fun refusal(status: Int, body: String, fallback: String = if (pluginAway(status)) notRunning(name()) else "${name()} returned $status"): VillaNetException {
        val err = runCatching { MattermostJson.decodeFromString(VnError.serializer(), body) }.getOrNull()
        val reason = err?.error?.trim()?.ifBlank { null }
        if (err?.code == "locked" || err?.code == "watch_only") onLocked()
        if (err?.code == APP_UNVERIFIED) onAppCheck(reason ?: fallback)
        if (err?.code == APP_OUTDATED) onOutdated(reason)
        return VillaNetException(err?.code.orEmpty(), reason ?: fallback, status, reason, err?.retryAfterMs ?: 0, err?.setting.orEmpty(), err?.warnings.orEmpty())
    }

    /** An answer, with the tag it came under. */
    class Tagged<T>(val value: T, val tag: String?)

    /**
     * A read the server can answer with "you already have it". [tag] is the tag the copy in hand
     * came under (from this route's ETag, or pushed with the streams event); null comes back when
     * that copy is still what the server would send (304), which costs a few bytes instead of
     * the whole document sent, decoded and compared to learn the same.
     */
    internal suspend fun <T> conditional(path: String, tag: String?, ser: KSerializer<T>): Tagged<T>? = withContext(Dispatchers.IO) {
        val request = req(path).get().apply { if (!tag.isNullOrEmpty()) header("If-None-Match", tag) }.build()
        mm.newCall(request).execute().use { resp ->
            if (resp.code == 304) { answered(request); return@use null }
            val body = resp.text()
            if (!resp.isSuccessful) throw refusal(resp.code, body)
            answered(request)
            Tagged(MattermostJson.decodeFromString(ser, shallowJson(body)), resp.header("ETag"))
        }
    }

    /**
     * A clip or plan share. VillaNET posts a new card (201), or, when the same person shared the
     * same thing into the same channel in the last minute, answers with that earlier post (200)
     * and posts nothing, even if that post has since been deleted.
     */
    internal suspend fun share(path: String, body: JsonObject): VnShare {
        val (code, res) = exchange(req(path).post(body.toString().toRequestBody(json)).build(), VnShareResponse.serializer())
        return VnShare(res?.postId.orEmpty(), repeat = code == 200)
    }

    internal suspend fun <T> get(path: String, ser: KSerializer<T>): T = run(req(path).get().build(), ser)!!
    internal suspend fun <T> post(path: String, body: JsonObject, ser: KSerializer<T>?): T? =
        run(req(path).post(body.toString().toRequestBody(json)).build(), ser)
    internal suspend fun <T> put(path: String, body: JsonObject, ser: KSerializer<T>?): T? =
        run(req(path).put(body.toString().toRequestBody(json)).build(), ser)
    internal suspend fun <T> patch(path: String, body: JsonObject, ser: KSerializer<T>?): T? =
        run(req(path).patch(body.toString().toRequestBody(json)).build(), ser)
    internal suspend fun <T> delete(path: String, ser: KSerializer<T>?): T? = run(req(path).delete().build(), ser)

    /** The snapshot, or null when the one held under [tag] is still current. */
    suspend fun streams(tag: String? = null): Tagged<VnSnapshot>? = conditional("/streams", tag, VnSnapshot.serializer())
    /** Everyone's connected accounts, or null when the answer held under [tag] is still current. */
    suspend fun accounts(tag: String? = null): Tagged<VnAccounts>? = conditional("/accounts", tag, VnAccounts.serializer())

    /** The boards and everybody's record: read when somebody looks, with the tag of the copy in hand. */
    suspend fun boards(tag: String? = null): Tagged<VnBoards>? = conditional("/boards", tag, VnBoards.serializer())
    /** Who has a banner: read when a profile opens, with the tag of the copy in hand. */
    suspend fun banners(tag: String? = null): Tagged<VnBanners>? = conditional("/banners", tag, VnBanners.serializer())

    /**
     * Makes [bytes] the reader's banner, sent as they are under [type] (image/webp where
     * [webpTaken], image/jpeg, image/png or image/gif): the server checks them and keeps them
     * unchanged, so a GIF stays animated.
     */
    internal suspend fun setBanner(bytes: ByteArray, type: String, crop: WireCrop? = null): VnBanner =
        // The part that shows (VillaNET 3.8.0), kept with the picture it arrives with.
        run(req("/me/banner" + (crop?.let { "?crop=${it.text}" } ?: "")).post(bytes.toRequestBody(type.toMediaType())).build(), VnBanner.serializer()) ?: VnBanner()

    /**
     * Changes the part of the reader's banner that shows, or clears it with null, without sending
     * the picture again (VillaNET 3.8.0; for a GIF, which the phone can't cut), as long as it is
     * still the picture [v] the part was chosen for. See [bannerCropBody].
     */
    internal suspend fun setBannerCrop(crop: WireCrop?, v: String?): VnBanner {
        val body = bannerCropBody(crop, v)
        return run(req("/me/banner/crop").put(body.toRequestBody(json)).build(), VnBanner.serializer()) ?: VnBanner()
    }

    /**
     * Somebody's banner as it is stored (for adjusting the part of a GIF that shows): loaded as a
     * picture, so with the session token only and no X-Requested-With, and no more than the
     * largest banner VillaNET keeps.
     */
    suspend fun bannerBytes(userId: String, v: String): ByteArray = pictureBytes(bannerUrl(userId, v), BANNER_GIF_MAX_BYTES)

    internal suspend fun pictureBytes(url: String, most: Long): ByteArray =
        bytes(Request.Builder().url(url).apply { mediaHeaders(url).forEach { (k, value) -> header(k, value) } }.get().build(), most)

    /** What [r] answers with, whatever it is, and no more than [most] of it. */
    internal suspend fun bytes(r: Request, most: Long): ByteArray = reading(r) { input, _ ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > most) throw IOException("The answer is larger than it can be")
            out.write(buf, 0, n)
        }
        out.toByteArray()
    }

    /** Gives [read] what [r] answers with while it is open, on the IO dispatcher, and its length (-1 when not said). */
    internal suspend fun <T> reading(r: Request, read: (InputStream, Long) -> T): T = withContext(Dispatchers.IO) {
        mm.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) throw refusal(resp.code, resp.text())
            answered(r)
            val body = resp.body ?: throw IOException("No answer")
            read(body.byteStream(), body.contentLength())
        }
    }

    /** Takes the reader's own banner away; never metered, and fine when there was none. */
    suspend fun removeMyBanner() { run<Unit>(req("/me/banner").delete().build(), null) }

    /** A system admin taking [userId]'s banner away. */
    suspend fun removeBanner(userId: String) { run<Unit>(req("/admin/banner?user=${enc(userId)}").delete().build(), null) }

    /** Everybody's level (4.8.0), or null when the copy held under [tag] is still current. */
    suspend fun levels(tag: String? = null): Tagged<VnLevels>? = conditional("/levels", tag, VnLevels.serializer())

    /** What [userId]'s profile says of their level (4.8.0). */
    suspend fun levelPerson(userId: String): VnLevelPerson = get("/levels/person?id=${enc(userId)}", VnLevelPerson.serializer())

    /** Everybody's look (4.8.0), or null when the copy held under [tag] is still current. */
    suspend fun looks(tag: String? = null): Tagged<VnLooks>? = conditional("/looks", tag, VnLooks.serializer())

    /** Sets the reader's colours ([lookBody]): the look as it will be drawn comes back. */
    internal suspend fun setLook(body: String): VnLook =
        run(req("/me/look").put(body.toRequestBody(json)).build(), VnLook.serializer()) ?: VnLook()

    /** Takes the reader's colours away; never metered, and fine when there were none. */
    suspend fun clearLook() { run<Unit>(req("/me/look").delete().build(), null) }

    /** A system admin taking [userId]'s look and picture away. */
    suspend fun removeLook(userId: String) { run<Unit>(req("/admin/look?user=${enc(userId)}").delete().build(), null) }

    /** Makes [bytes] the picture behind the reader's name, as a banner is sent ([setBanner]); a GIF with the part that shows. */
    internal suspend fun setLookPicture(bytes: ByteArray, type: String, crop: WireCrop? = null) {
        run<Unit>(req("/me/look/picture" + (crop?.let { "?crop=${it.text}" } ?: "")).post(bytes.toRequestBody(type.toMediaType())).build(), null)
    }

    /** Changes the part of the reader's GIF behind their name that shows, as [setBannerCrop] does. */
    internal suspend fun setLookPictureCrop(crop: WireCrop?, v: String?) {
        run<Unit>(req("/me/look/picture/crop").put(bannerCropBody(crop, v).toRequestBody(json)).build(), null)
    }

    /** Takes the picture behind the reader's name away. */
    suspend fun removeLookPicture() { run<Unit>(req("/me/look/picture").delete().build(), null) }

    /** The picture behind somebody's name, stored as it was sent, as [bannerBytes] reads a banner (for adjusting a GIF's part). */
    suspend fun lookPictureBytes(userId: String, v: String): ByteArray = pictureBytes(lookPictureUrl(userId, v), ROW_SHAPE.gifMaxBytes)

    /** When the server last saw [userId] connected (from 4.6.0, while its admin has it note that). */
    suspend fun seen(userId: String): VnSeen = get("/people/seen?id=${enc(userId)}", VnSeen.serializer())

    /** The reader's access, and which VillaNET this is. */
    suspend fun access(): VnAccess = get("/access", VnAccess.serializer())

    /** The release this plugin presents, with its manifest and both signatures when it has them. */
    suspend fun release(): VnRelease = get("/release", VnRelease.serializer())

    /** A challenge for this session's app check (no body). */
    suspend fun appChallenge(): VnAppChallenge =
        run(req("/app/challenge").post(ByteArray(0).toRequestBody(null)).build(), VnAppChallenge.serializer()) ?: VnAppChallenge()

    /** The attestation for that challenge, and the server's verdict on it. */
    suspend fun appAttest(body: VnAttestRequest): VnAttestAnswer =
        run(req("/app/attest").post(MattermostJson.encodeToString(VnAttestRequest.serializer(), body).toRequestBody(json)).build(), VnAttestAnswer.serializer()) ?: VnAttestAnswer()

    /**
     * Link (unlock) with a Broadcast Box bearer token. The token is sent once and never kept. The
     * answer is the reader's access now (and their stream name, which is not decoded).
     */
    suspend fun link(token: String): VnAccess = post("/me/link", buildJsonObject { put("token", token) }, VnAccess.serializer()) ?: VnAccess()
    /** Take the link back. Never metered, like every takeback: it works however many tokens were mistyped first. */
    suspend fun unlink(): VnAccess = run(req("/me/link").delete().build(), VnAccess.serializer()) ?: VnAccess()

    // ---- push notifications (from 4.1.0) ------------------------------------------------------

    /**
     * Gives the server this session's UnifiedPush address and keys: "confirmed" when it already
     * holds exactly these, "pending" when a `hello` is on its way to the address.
     */
    suspend fun pushRegister(body: VnPushRegistration): VnPushState =
        run(req("/me/push").put(MattermostJson.encodeToString(VnPushRegistration.serializer(), body).toRequestBody(json)).build(), VnPushState.serializer()) ?: VnPushState()

    /** Answers the `hello` with its nonce. A [VillaNetException] coded [PUSH_CONFLICT] is a hello since superseded. */
    suspend fun pushConfirm(nonce: String): VnPushState =
        post("/me/push/confirm", buildJsonObject { put("nonce", nonce) }, VnPushState.serializer()) ?: VnPushState()

    /** How this session's registration stands. */
    suspend fun pushState(): VnPushState = get("/me/push", VnPushState.serializer())

    /** Takes this session's registration away; never metered, and fine when there was none. */
    suspend fun pushForget(): VnPushState = run(req("/me/push").delete().build(), VnPushState.serializer()) ?: VnPushState()

    /** Asks for a `test` push to this session's confirmed registration. */
    suspend fun pushTest(): VnPushState =
        run(req("/me/push/test").post(ByteArray(0).toRequestBody(null)).build(), VnPushState.serializer()) ?: VnPushState()

    suspend fun clips(): List<VnClip> = get("/clips", VnClips.serializer()).clips
    /** One clip. A [VillaNetException] coded [CLIP_GONE] (410) is the only answer that means it's gone. */
    suspend fun clip(id: String): VnClip = get("/clips/clip?id=${enc(id)}", VnClip.serializer())
    suspend fun clipCards(ids: List<String>): Map<String, VnClipCard?> =
        get("/clips/cards?ids=${ids.joinToString(",")}", VnCards.serializer()).cards
    suspend fun vote(id: String, up: Boolean): VnVote =
        post("/clips/vote?id=$id", buildJsonObject { put("up", up) }, VnVote.serializer())!!
    /** Reports clip [id] to the server's admins. Reporting it again changes nothing, and is no refusal. */
    suspend fun reportClip(id: String) {
        post<Unit>("/clips/report?id=${enc(id)}", buildJsonObject { }, null)
    }
    suspend fun shareClip(id: String, channelId: String): VnShare =
        share("/clips/share?id=$id", buildJsonObject { put("channelId", channelId) })
    suspend fun joinPlan(id: String, join: Boolean) {
        post<Unit>("/schedule/join", buildJsonObject { put("id", id); put("join", join) }, null)
    }
    suspend fun sharePlan(id: String, channelId: String): VnShare =
        share("/schedule/share", buildJsonObject { put("id", id); put("channelId", channelId) })

    // ---- a clip downloaded (linked readers, while the server's admin allows downloads) ------------

    /** A ticket for one download of clip [id], good for a minute. */
    suspend fun clipDownloadTicket(id: String): VnClipTicket =
        post("/clips/download-ticket", buildJsonObject { put("id", id) }, VnClipTicket.serializer()) ?: VnClipTicket()

    /**
     * Downloads clip [id] and gives [save] the file while it is open: its name as the server says
     * it (sanitised: [clipFileName]), its length (-1 when not said) and its bytes as they come.
     * The ticket's `t` alone is taken and asked for here; the server's redirect to the file is
     * followed by this app, never by the client, and only to this plugin's download route on this
     * server's exact origin ([clipDownloadNext]). Both loads carry the session token only. A
     * refusal throws with the server's sentence ([VillaNetException]).
     */
    internal suspend fun <T> downloadClip(id: String, save: (name: String, length: Long, body: InputStream) -> T): T {
        val t = ticketValue(clipDownloadTicket(id).url) ?: throw IOException("No download ticket")
        val own = base.toHttpUrl()
        val first = own.newBuilder().addPathSegments("api/v1/clips/download").addQueryParameter("t", t).build()
        return withContext(Dispatchers.IO) {
            val address = load(first).use { resp ->
                if (resp.code != 303) throw downloadRefusal(resp)
                answered(resp.request)
                clipDownloadNext(own, resp.request.url, resp.header("Location")) ?: throw IOException("The download pointed somewhere else")
            }
            load(address).use { resp ->
                if (resp.code != 200) throw downloadRefusal(resp)
                answered(resp.request)
                val body = resp.body ?: throw IOException("No file")
                save(clipFileName(resp.header("Content-Disposition"), id), body.contentLength(), body.byteStream())
            }
        }
    }

    /** [url] loaded as a download: the session token only (never X-Requested-With), and no redirect followed. */
    private suspend fun load(url: HttpUrl): Response =
        mm.newCall(Request.Builder().url(url).apply { mediaHeaders(url.toString()).forEach { (k, v) -> header(k, v) } }.get().build()).execute()

    /**
     * A download step that did not answer as it should: the usual refusal when the body is one,
     * the plain page's sentence when it is that (a spent ticket, a clip gone), and the app's own
     * words otherwise.
     */
    private fun downloadRefusal(resp: Response): IOException {
        val body = resp.peekBody(4096).string()
        if (resp.isSuccessful || resp.isRedirect) return IOException("The download answered ${resp.code}")
        val err = runCatching { MattermostJson.decodeFromString(VnError.serializer(), body) }.getOrNull()
        if (err != null && (err.error.isNotBlank() || err.code.isNotBlank())) return refusal(resp.code, body)
        val plain = if (resp.header("Content-Type").orEmpty().startsWith("text/plain")) {
            body.trim().lineSequence().firstOrNull()?.trim()?.take(300)?.ifBlank { null }
        } else null
        return VillaNetException("", plain ?: "${name()} returned ${resp.code}", resp.code, plain)
    }

    // ---- Twitch inside Matty (from 4.6.0, while the server's admin has it on) ---------------------

    /** The page that plays Twitch channel [login] inside Matty, and the host it names to Twitch. */
    suspend fun twitchWatch(login: String): VnTwitchWatch =
        post("/twitch/watch", buildJsonObject { put("login", login) }, VnTwitchWatch.serializer()) ?: VnTwitchWatch()

    /**
     * WHEP offer/answer exchange, proxied by the plugin to Broadcast Box. Refused like any other
     * call: with the server's sentence and its code ("not_live", "rate_limited", "locked"…).
     */
    suspend fun whep(handle: String, offerSdp: String): String = withContext(Dispatchers.IO) {
        val r = req("/whep").header("X-Stream-Handle", handle)
            .post(offerSdp.toRequestBody("application/sdp".toMediaType())).build()
        mm.newCall(r).execute().use { resp ->
            val body = resp.text(SDP_MOST_BYTES)
            if (!resp.isSuccessful) throw refusal(resp.code, body, "Could not start the stream (${resp.code}).")
            answered(r)
            body
        }
    }

    // ---- voice channels (from 4.3.0) -----------------------------------------------------------

    /**
     * Joins voice channel [channel] with this phone's WebRTC offer, muted or deafened as asked; the
     * answer is the server's SDP and this phone's session. A join by somebody who already has a
     * voice session takes it over. Refused like any other call ([VillaNetException]).
     */
    suspend fun voiceJoin(channel: Int, muted: Boolean, deafened: Boolean, sdp: String): VnVoiceJoined =
        exchange(req("/voice/join").post(voiceJoinBody(channel, muted, deafened, sdp).toString().toRequestBody(json)).build(), VnVoiceJoined.serializer(), voiceJoinHttp).second
            ?: VnVoiceJoined()

    /** The client for [voiceJoin]: the whole call, the server's answer included, is over within [VOICE_JOIN_CALL_MS]. */
    internal val voiceJoinHttp by lazy { mm.apiHttp.newBuilder().callTimeout(VOICE_JOIN_CALL_MS, TimeUnit.MILLISECONDS).build() }

    /** Moves this phone's voice session to [channel]. */
    suspend fun voiceMove(channel: Int): VnVoiceMoved =
        post("/voice/move", buildJsonObject { put("channel", channel) }, VnVoiceMoved.serializer()) ?: VnVoiceMoved(channel)

    /**
     * Says whether this phone is muted or deafened (deafened is muted too). Cancelled while it is
     * out, the request is cancelled on the wire too.
     */
    suspend fun voiceState(muted: Boolean, deafened: Boolean): VnVoiceSelfState =
        exchangeAborting(req("/voice/state").post(voiceStateBody(muted, deafened).toString().toRequestBody(json)).build(), VnVoiceSelfState.serializer()).second
            ?: VnVoiceSelfState(muted || deafened, deafened)

    /**
     * Leaves voice; fine when there was no session. Cancelled while it is out, the request is
     * cancelled on the wire too (a join again gives up the leave's tries).
     */
    suspend fun voiceLeave() { exchangeAborting<Unit>(req("/voice/leave").post(JsonObject(emptyMap()).toString().toRequestBody(json)).build(), null) }

    // ---- updates (from 4.4.0) ------------------------------------------------------------------

    /**
     * The client for [updateBundle]: the plugin fetches and checks the release first, which can
     * take minutes (its own download gives up after two), and the whole call is over within
     * [BUNDLE_CALL_MINUTES].
     */
    internal val bundleHttp by lazy {
        mm.apiHttp.newBuilder().readTimeout(BUNDLE_READ_MINUTES, TimeUnit.MINUTES).callTimeout(BUNDLE_CALL_MINUTES, TimeUnit.MINUTES).build()
    }

    /** How the plugin's updates stand, for a system admin (the Admin page's card). */
    suspend fun updateStatus(): VnUpdateStatus = get("/admin/update", VnUpdateStatus.serializer())

    /** Check now: a look on GitHub now, at most once a minute for the whole server; answers with the card as it then stands. */
    suspend fun checkForUpdate(): VnUpdateStatus =
        post("/admin/update/check", JsonObject(emptyMap()), VnUpdateStatus.serializer()) ?: VnUpdateStatus()

    /** The request for the checked bundle of the newest release the plugin knows (system admins only). */
    internal fun updateBundleRequest(): Request = req("/admin/update/bundle").post(ByteArray(0).toRequestBody(null)).build()

    /**
     * Asks for the checked bundle of the newest release and gives [read] the answer's body while
     * it is open, with the length it says (-1 when it does not) and the version the plugin says
     * it is (`X-Matty-Update-Version`, null when it says none), so that the body goes to a file
     * as it comes and never sits in memory whole. Refused like any other call ([VillaNetException]).
     */
    suspend fun updateBundle(read: (InputStream, Long, String?) -> Unit) = withContext(Dispatchers.IO) {
        val r = updateBundleRequest()
        bundleHttp.newCall(r).execute().use { resp ->
            if (!resp.isSuccessful) throw refusal(resp.code, resp.peekBody(REFUSAL_MAX_BYTES).string())
            answered(r)
            val body = resp.body ?: throw IOException("No bundle")
            body.byteStream().use { read(it, body.contentLength(), resp.header(BUNDLE_VERSION_HEADER)) }
        }
    }

    internal fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun stillUrl(s: VnStream) = "$api/stills?handle=${enc(s.handle)}&v=${enc(s.stillVersion)}"
    fun thumbnailUrl(s: VnStream) = "$api/channel/thumbnail?handle=${enc(s.handle)}&v=${enc(s.thumbnailVersion)}"
    fun pictureUrl(s: VnStream) = "$api/channel/picture?handle=${enc(s.handle)}&v=${enc(s.pictureVersion)}"
    fun twitchPreviewUrl(s: VnStream) = "$api/twitch/preview?handle=${enc(s.handle)}&v=${enc(s.previewVersion)}"
    /** Loaded as a picture (no X-Requested-With): see [mediaHeaders]. */
    fun bannerUrl(userId: String, v: String) = "$api/banner?user=${enc(userId)}&v=${enc(v)}"
    fun lookPictureUrl(userId: String, v: String) = "$api/look/picture?user=${enc(userId)}&v=${enc(v)}"
    fun clipThumbUrl(id: String, v: String) = "$api/clips/thumb?id=$id&v=${enc(v)}"
    fun clipVideoUrl(id: String) = "$api/clips/video?id=$id"

    /**
     * What to show for the clip [id], for the image loader: its picture, or, when the server has
     * none for it ([thumb] is empty), a frame of its own video.
     */
    fun clipPicture(id: String, thumb: String): Any =
        if (thumb.isNotEmpty()) clipThumbUrl(id, thumb) else VideoStill("clip-$id", clipVideoUrl(id), refusalPasses = true)
    fun mediaImageUrl(ref: String, size: String = "thumb") = "$api/media/image?ref=${enc(ref)}&size=$size"
    val iconUrl get() = "$base/static/brand/icon"
    val logoUrl get() = "$base/static/brand/logo"

    /** For playing a clip: the session token and nothing else (TransportPolicy.mediaHeaders). */
    fun mediaHeaders(url: String): Map<String, String> = ceo.villa.matty.data.net.TransportPolicy.mediaHeaders(url, mm.origin, mm.token)

    companion object {
        private val BEARER = Regex("^bearer(?:\\s+|$)", RegexOption.IGNORE_CASE)
        private val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)

        /** Trim, and take one leading "Bearer " off, as the server does. */
        fun cleanToken(raw: String): String {
            val t = raw.trim()
            val m = BEARER.find(t)
            return if (m != null && m.range.first == 0) t.substring(m.value.length).trim() else t
        }

        fun looksLikeToken(text: String) = UUID.matches(cleanToken(text))

        /** How long the bundle's answer may keep the app waiting for its next bytes, in minutes. */
        internal const val BUNDLE_READ_MINUTES = 3L

        /** The longest the bundle's whole call may take, in minutes. */
        internal const val BUNDLE_CALL_MINUTES = 4L

        /** The most of a refusal's body that is read. */
        private const val REFUSAL_MAX_BYTES = 16L * 1024
        /** The most of an answer to [whep]: it is a few KB, and is gone through again each time the picture is switched. */
        private const val SDP_MOST_BYTES = 256L * 1024

        /** The code of a clip that has expired or been deleted (410): the only answer that means so. */
        const val CLIP_GONE = "clip_gone"

        /**
         * The code of a refusal of a Matty whose session has not passed the app check, while the
         * server requires it (403): the sentence says why.
         */
        const val APP_UNVERIFIED = "app_unverified"

        /**
         * The code of a refusal of a Matty older than the server's minimum (403, from 4.4.0), on
         * every route but `/access`, `/me`, `/release`, the app check's two, `DELETE /me/push` and
         * `POST /voice/leave`: the sentence names the minimum.
         */
        const val APP_OUTDATED = "app_outdated"

        /** The push routes' refusal while push is off on the server (503): the sentence says why. */
        const val PUSH_UNAVAILABLE = "unavailable"

        /** A push registration made with a key that is not the server's (400): read `/access` again. */
        const val PUSH_KEY = "push_key"

        /** A confirm with a nonce that is not the latest, or too old (409): a superseded hello. */
        const val PUSH_CONFLICT = "conflict"

        /** The app's own words, for when the plugin (called [name] on this server) said nothing at all. */
        fun notAnswering(name: String) = "$name is not answering. Try again in a moment."

        /** And for when the server is there, but its plugin (called [name]) isn't running on it ([pluginAway]). */
        fun notRunning(name: String) = "The $name plugin isn't running on this server right now."

        /**
         * What to say for a link or an unlink that failed: the server's own sentence. It words
         * every refusal, and the app keeps no copy of its sentences; [notAnswering] is for no
         * sentence at all (offline, the plugin restarting, somebody else's error page).
         */
        fun lockCopy(serverText: String?, name: String): String = serverText?.trim().orEmpty().ifBlank { notAnswering(name) }
    }
}

@Serializable
data class VnShareResponse(val postId: String = "", val channelId: String = "")

/** [repeat]: nothing new was posted; VillaNET answered with the same share from the last minute. */
data class VnShare(val postId: String, val repeat: Boolean)
