package ceo.villa.matty.plugins.villanet

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.ui.graphics.vector.ImageVector
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.dateLabel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

// How the plugin stands on the server, for system admins: the answers of its /admin routes, and
// what they come to in words, as the cards of the System Console say it.

// ---- what the server answers -------------------------------------------------------------------

/** `GET /admin/push` (4.1.0): counts by push server, never anything of a person's. */
@Serializable
data class VnAdminPush(
    val on: Boolean = false,
    /** The push key is loaded: phones can register. */
    val ready: Boolean = false,
    /** Mattermost itself decides to push at all; if not, [mattermostProblem] says why. */
    val mattermost: Boolean = false,
    val mattermostProblem: String = "",
    val people: Int = 0,
    val devices: Int = 0,
    val hosts: List<VnAdminPushHost> = emptyList(),
    /** More people than are counted: the counts are of the most recent. */
    val full: Boolean = false,
    /** Lines of the list of push servers that were left out. */
    val problem: String = "",
    /** Pushes not sent since the plugin started, by why. */
    val dropped: Map<String, Long> = emptyMap(),
)

@Serializable
data class VnAdminPushHost(
    val host: String = "", val devices: Int = 0, val working: Int = 0, val waiting: Int = 0, val failing: Int = 0, val refused: Int = 0,
    val failingSince: Long = 0,
)

/** `GET /admin/voice` (4.3.0): the voice port, the voice server and its certificate, and how many talk from Matty (never who). */
@Serializable
data class VnAdminVoice(
    val on: Boolean = false,
    val connected: Boolean = false,
    val port: Int = 0,
    val open: Boolean = false,
    val addresses: List<String> = emptyList(),
    val problem: String = "",
    val talking: Int = 0,
    val noBudget: Boolean = false,
    val tcp: Boolean = false,
    val tcpOpen: Boolean = false,
    val tcpProblem: String = "",
    val certificate: VnAdminCertificate? = null,
    val refused: String = "",
    val refusedAt: Long = 0,
    /** Lines of Channels to show that name no channel, that name several, and that are too long; and how many lines past the most are not used. */
    val unmatched: List<String> = emptyList(),
    val several: List<VnAdminSeveral> = emptyList(),
    val tooLong: List<String> = emptyList(),
    val dropped: Int = 0,
)

@Serializable
data class VnAdminCertificate(val name: String = "", val passed: Boolean = false, val problem: String = "", val refuse: Boolean = false, val until: Long = 0)

@Serializable
data class VnAdminSeveral(val line: String = "", val paths: List<String> = emptyList(), val more: Int = 0)

/**
 * `GET /admin/appcheck` (4.4.0): what the check is set to, the oldest Matty taken, and who proved
 * a genuine Matty. What else is held of a session (its id, the phone's security level, what the app
 * says of itself) is not read.
 */
@Serializable
data class VnAdminAppCheck(
    /** off | report | require */
    val check: String = "",
    val minimum: String = "",
    /** setting | latest, or "" for none. */
    val minimumFrom: String = "",
    /** The minimum goes by what each Matty says of itself. */
    val byWord: Boolean = false,
    val latest: VnAdminLatest? = null,
    val problem: String = "",
    val people: List<VnAppCheckPerson> = emptyList(),
)

@Serializable
data class VnAdminLatest(val version: String = "", val lookedAt: Long = 0, val trouble: String = "", val troubleAt: Long = 0)

@Serializable
data class VnAppCheckPerson(val userId: String = "", val username: String = "", val sessions: List<VnAppCheckSession> = emptyList())

@Serializable
data class VnAppCheckSession(
    val verified: Boolean = false,
    val development: Boolean = false,
    val reason: String = "",
    val at: Long = 0,
    val versionCode: Long = 0,
    /** The version the app said as it proved itself. */
    val said: String = "",
    /** It was taken once, and is not under the settings as they are now. */
    val stale: Boolean = false,
    val desktop: Boolean = false,
    /** A computer's fingerprint, in hex; "" for a phone. */
    val computer: String = "",
)

/** `GET /admin/airtime/status`: sums only; the hours themselves are held by stream key, and are never asked for. */
@Serializable
data class VnAirtimeStatus(
    val recording: Boolean = false,
    val readable: Boolean = false,
    val recordedSeconds: Long = 0,
    val streamers: Int = 0,
    val months: Int = 0,
    val halted: Boolean = false,
    val haltedReason: String = "",
    val quarantined: List<String> = emptyList(),
    val hasBackup: Boolean = false,
    val backupSavedAt: Long = 0,
    val backupVersion: String = "",
    val backupSeconds: Long = 0,
    val backupStreamers: Int = 0,
    val backupAheadSeconds: Long = 0,
    val twitchSeparate: Boolean = false,
    val fansResetAt: Long = 0,
    val channelsResetAt: Long = 0,
)

/** `POST /admin/airtime`: how many streamers it changed, and the server's sentence. */
@Serializable
data class VnAirtimeResult(val changed: Int = 0, val message: String = "")

/** `GET /admin/media/cache`: the titles looked up and remembered, and the pictures kept with them. */
@Serializable
data class VnMediaCache(
    val titles: Int = 0,
    val searches: Int = 0,
    /** Titles a provider said do not exist. */
    val missing: Int = 0,
    val bytes: Long = 0,
    val limitBytes: Long = 0,
    val oldest: Long = 0,
    /** Null from a server that keeps no pictures at all. */
    val picturesKept: Boolean? = null,
    val pictureProblem: String = "",
    val pictures: Int = 0,
    val pictureBytes: Long = 0,
    val pictureLimitBytes: Long = 0,
)

@Serializable
data class VnMediaForgotten(val forgotten: Int = 0, val picturesForgotten: Int = 0)

internal suspend fun VillaNetApi.adminPush(): VnAdminPush = get("/admin/push", VnAdminPush.serializer())
internal suspend fun VillaNetApi.adminVoice(): VnAdminVoice = get("/admin/voice", VnAdminVoice.serializer())
internal suspend fun VillaNetApi.adminAppCheck(): VnAdminAppCheck = get("/admin/appcheck", VnAdminAppCheck.serializer())
/** Looks for the newest Matty now (once a minute, and only while the minimum is the latest release). */
internal suspend fun VillaNetApi.adminAppLatest(): VnAdminAppCheck =
    post("/admin/appcheck/latest", buildJsonObject { }, VnAdminAppCheck.serializer()) ?: VnAdminAppCheck()
internal suspend fun VillaNetApi.adminAirtime(): VnAirtimeStatus = get("/admin/airtime/status", VnAirtimeStatus.serializer())
/** Puts back what the backup has more of; it takes nothing away. */
internal suspend fun VillaNetApi.restoreAirtime(): VnAirtimeResult =
    post("/admin/airtime", buildJsonObject { put("mode", "restore") }, VnAirtimeResult.serializer()) ?: VnAirtimeResult()
internal suspend fun VillaNetApi.adminMediaCache(): VnMediaCache = get("/admin/media/cache", VnMediaCache.serializer())
internal suspend fun VillaNetApi.forgetMediaCache(): VnMediaForgotten = delete("/admin/media/cache", VnMediaForgotten.serializer()) ?: VnMediaForgotten()

/** The setting that lists the computers that may use Matty: their fingerprints, one a line. */
private const val COMPUTERS_SETTING = "AppCheckComputers"

/**
 * Adds [computer] to the approved computers, through the settings as they are now (4.10.0). False
 * when the server has no such setting to change, or the computer is on the list already.
 */
internal suspend fun VillaNetApi.approveComputer(computer: String): Boolean {
    val read = settingsReadOf(settingsForm()) ?: return false
    val field = read.field(COMPUTERS_SETTING)?.takeIf { it.kind == SettingKind.LongText } ?: return false
    val list = withComputer(field.value, computer) ?: return false
    saveSettings(settingsBody(read, mapOf(field.key to list), confirm = false))
    return true
}

/** [list] with [computer] on a line of its own, or null when it is there already (colons and case don't count). */
internal fun withComputer(list: String, computer: String): String? {
    fun plain(s: String) = s.filter { it.isLetterOrDigit() }.lowercase()
    if (list.lines().any { plain(it) == plain(computer) }) return null
    return if (list.isBlank()) fingerprintWords(computer) else list.trimEnd('\n', '\r') + "\n" + fingerprintWords(computer)
}

// ---- words ---------------------------------------------------------------------------------------

internal enum class Tone { Plain, Quiet, Warning, Error }

/** One line of a card, and how it is worn. */
internal data class AdminLine(val text: String, val tone: Tone = Tone.Plain)

/** The server's words as a sentence: one paragraph, with a full stop whatever they ended with. */
internal fun asSentence(words: String): String {
    val plain = oneParagraph(words).orEmpty()
    return if (plain.isEmpty() || plain.last() in ".!?…") plain else "$plain."
}

/** "a", "a and b", "a, b and c". */
private fun spoken(items: List<String>): String =
    if (items.size <= 1) items.joinToString("") else items.dropLast(1).joinToString(", ") + " and " + items.last()

/** How many things a sentence names before it counts the rest. */
private const val NAMED_AT_MOST = 5

private fun spokenAtMost(items: List<String>, more: Int = 0): String {
    val named = items.take(NAMED_AT_MOST)
    val rest = items.size - named.size + more
    return if (rest > 0) "${named.joinToString(", ")} and $rest more" else spoken(named)
}

private fun count(n: Int, one: String, many: String = one + "s") = counted(n.toLong(), one, many)

// Push notifications.

internal fun pushHead(v: VnAdminPush): String {
    if (v.devices <= 0) return "No phone is registered for push notifications here."
    fun part(of: (VnAdminPushHost) -> Int, words: String) = v.hosts.sumOf(of).takeIf { it > 0 }?.let { "$it $words" }
    val parts = listOfNotNull(
        part({ it.working }, "working"), part({ it.waiting }, "waiting for their first push"), part({ it.failing }, "failing"), part({ it.refused }, "refused"),
    )
    return "${count(v.devices, "phone")} of ${count(v.people, "person", "people")}" + if (parts.isEmpty()) "" else ": ${parts.joinToString(", ")}"
}

internal fun pushLines(v: VnAdminPush): List<AdminLine> = buildList {
    add(when {
        !v.on -> AdminLine("Push notifications are off: no Matty can register for them here, and none is sent.")
        !v.ready -> AdminLine("Push notifications are on, but this server's push key is not ready yet, so no Matty can register. Refresh in a moment.", Tone.Error)
        v.mattermost -> AdminLine("Push notifications are on: each Matty registered here gets a push whenever Mattermost decides to push to that person.")
        else -> AdminLine("Push notifications are on, but none go out, because Mattermost decides to push to nobody.", Tone.Error)
    })
    if (v.mattermost) add(AdminLine("Mattermost's own push notifications are on.", Tone.Quiet))
    else add(AdminLine(asSentence(v.mattermostProblem).ifEmpty { "Mattermost's own push notifications are not on." }, if (v.on) Tone.Error else Tone.Quiet))
    if (v.problem.isNotBlank()) add(AdminLine(asSentence(v.problem), Tone.Error))
    if (v.full) add(AdminLine("More than 5000 people have registered a phone: these counts are of the most recent 5000.", Tone.Quiet))
}

/** Beside a push server's host: its phones, then each state it has any of. */
internal fun pushHostLine(h: VnAdminPushHost, now: Long): String = listOfNotNull(
    count(h.devices, "phone"),
    h.working.takeIf { it > 0 }?.let { "$it working" },
    h.waiting.takeIf { it > 0 }?.let { "$it waiting for the first push" },
    h.failing.takeIf { it > 0 }?.let { "$it failing" + if (h.failingSince > 0) " since ${agoWords(h.failingSince, now)}" else "" },
    h.refused.takeIf { it > 0 }?.let { "$it refused" },
).joinToString(" · ")

/** What refused and failing mean, said once under the push servers when any has them; and what was not sent. */
internal fun pushTroubleLines(v: VnAdminPush): List<AdminLine> = buildList {
    if (v.hosts.any { it.refused > 0 }) add(AdminLine("Refused: that push server answered that this server may not send there. Those phones are tried again about once an hour, and work again by themselves once one push goes through. An ntfy server must let anybody publish to topics that start with \"up\".", Tone.Quiet))
    if (v.hosts.any { it.failing > 0 }) add(AdminLine("Failing: that push server could not be reached, or did not take the pushes. Those phones are tried again at most every ten minutes, and work again by themselves once one push goes through.", Tone.Quiet))
    val dropped = v.dropped.filter { it.value > 0 }.entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
    if (dropped.isNotEmpty()) add(AdminLine("Not sent since the plugin last started on this server: ${dropped.joinToString("; ") { "${it.value} ${droppedWords(it.key)}" }}.", Tone.Quiet))
}

/** The server's word for why a push was not sent; one this app does not know is said as it came. */
private fun droppedWords(why: String): String = when (why) {
    "other plugin" -> "made by another plugin, such as Calls"
    "queue full" -> "more than the queues hold"
    "too many for one phone" -> "too many at once for one phone"
    "too many waiting to try again" -> "too many waiting to be tried again"
    "switched off" -> "waiting when push notifications were switched off"
    "store" -> "the push records could not be read"
    else -> why
}

// Talking from Matty.

private const val CHANNELS_SETTING = "Channels to show"

internal fun voiceLines(v: VnAdminVoice, now: Long): List<AdminLine> {
    val shown = voiceChannelLines(v)
    val certificate = listOfNotNull(v.certificate?.let { certificateLine(it) })
    if (!v.on) return listOf(AdminLine("Talking from Matty is off: the app shows who is in voice, and nobody can join a channel from it.")) + certificate + shown
    return buildList {
        add(when {
            v.open && v.addresses.isEmpty() -> AdminLine("Phones reach this server on UDP port ${v.port}.")
            v.open -> AdminLine("Phones reach this server on UDP port ${v.port}, at ${spoken(v.addresses)}.")
            v.problem.isNotBlank() -> AdminLine("Nobody can join from Matty: ${asSentence(v.problem)}", Tone.Error)
            else -> AdminLine("The voice port ${v.port} is not open yet. Refresh in a moment.", Tone.Quiet)
        })
        if (v.open && v.tcp) add(when {
            v.tcpOpen -> AdminLine("Phones on a network that lets no UDP through reach it on TCP port ${v.port}.")
            v.tcpProblem.isNotBlank() -> AdminLine("Voice over TCP is not working: ${asSentence(v.tcpProblem)}", Tone.Error)
            else -> AdminLine("The TCP port ${v.port} is not open yet. Refresh in a moment.", Tone.Quiet)
        })
        add(if (v.connected) AdminLine("The voice server is connected.", Tone.Quiet) else AdminLine("The voice server is not connected, so nobody can join from Matty until it is.", Tone.Error))
        addAll(certificate)
        add(when {
            v.talking <= 0 -> AdminLine("Nobody is talking from Matty through this server now.")
            v.talking == 1 -> AdminLine("1 person is talking from Matty through this server now.")
            else -> AdminLine("${v.talking} people are talking from Matty through this server now.")
        })
        add(AdminLine(
            if (v.noBudget) "The voice server's autoban is marked as off, so Matty connects to it as often as people join."
            else "Matty opens at most 8 connections to the voice server in any two minutes, below the autoban of a Mumble server as it comes.", Tone.Quiet,
        ))
        if (v.refused.isNotBlank()) add(AdminLine("The voice server last turned somebody away${if (v.refusedAt > 0) " ${agoWords(v.refusedAt, now)}" else ""}: ${asSentence(v.refused)}", Tone.Quiet))
        addAll(shown)
    }
}

/** What the last connection made of the voice server's certificate. */
private fun certificateLine(c: VnAdminCertificate): AdminLine {
    if (c.passed) {
        val until = if (c.until > 0) " It ends on ${dayInUtc(c.until)}." else ""
        val next = if (c.refuse) " A server that fails is refused." else " You can now choose to refuse a server that fails."
        return AdminLine("The voice server's certificate passed the check for ${c.name}.$until$next")
    }
    val why = asSentence(c.problem).ifEmpty { "The server did not say why." }
    val means = if (c.refuse) "Matty refuses it, so voice is off." else "Voice works all the same, because a server that fails is not refused."
    return AdminLine("The voice server's certificate did not pass the check for ${c.name}: $why $means", Tone.Error)
}

private fun dayInUtc(at: Long): String = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.getDefault()).format(Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC))

/** The lines of Channels to show that do not do what they were written for. */
private fun voiceChannelLines(v: VnAdminVoice): List<AdminLine> = buildList {
    val unmatched = v.unmatched.filter { it.isNotBlank() }
    if (unmatched.isNotEmpty()) add(AdminLine(
        "${spokenAtMost(unmatched.map { "\"$it\"" })} in $CHANNELS_SETTING ${if (unmatched.size == 1) "matches" else "match"} no channel on the voice server.", Tone.Error,
    ))
    val long = v.tooLong.filter { it.isNotBlank() }
    if (long.isNotEmpty()) add(AdminLine(
        "${spokenAtMost(long.map { "\"$it\"" })} in $CHANNELS_SETTING ${if (long.size == 1) "is longer than 256 characters, so it is not used" else "are longer than 256 characters, so they are not used"}.", Tone.Error,
    ))
    if (v.dropped > 0) add(AdminLine("Only the first 200 lines of $CHANNELS_SETTING are used; ${v.dropped} more ${if (v.dropped == 1) "is" else "are"} not.", Tone.Error))
    val several = v.several.filter { it.line.isNotBlank() && it.paths.isNotEmpty() }
    several.take(NAMED_AT_MOST).forEach { add(AdminLine("\"${it.line}\" in $CHANNELS_SETTING matches more than one channel: ${spokenAtMost(it.paths, it.more)}.", Tone.Quiet)) }
    val rest = several.size - NAMED_AT_MOST
    if (rest > 0) add(AdminLine("$rest more ${if (rest == 1) "line" else "lines"} in $CHANNELS_SETTING ${if (rest == 1) "matches" else "match"} more than one channel.", Tone.Quiet))
}

// The app check.

internal enum class VerdictState(val label: String) { Verified("Verified"), NotVerified("Not verified"), Stale("No longer accepted") }

/** One sign-in's verdict, with whose it is. */
internal data class VerdictRow(val userId: String, val username: String, val session: VnAppCheckSession) {
    val state: VerdictState get() = when { session.stale -> VerdictState.Stale; session.verified -> VerdictState.Verified; else -> VerdictState.NotVerified }
    /** A computer that proved it holds its key, and does not pass: an admin may put it on the list. */
    val canApprove: Boolean get() = session.desktop && session.computer.isNotBlank() && state != VerdictState.Verified
}

/** Every sign-in's verdict, newest first. */
internal fun verdictRows(v: VnAdminAppCheck): List<VerdictRow> =
    v.people.flatMap { p -> p.sessions.map { VerdictRow(p.userId, p.username, it) } }.sortedByDescending { it.session.at }

internal fun appCheckHead(v: VnAdminAppCheck): String {
    val rows = verdictRows(v)
    if (rows.isEmpty()) return "No Matty has a verdict here: none has been checked yet, or every verdict has expired."
    fun part(state: VerdictState, words: String) = rows.count { it.state == state }.takeIf { it > 0 }?.let { "$it $words" }
    val parts = listOfNotNull(part(VerdictState.Verified, "verified"), part(VerdictState.NotVerified, "not verified"), part(VerdictState.Stale, "no longer accepted"))
    return "${count(rows.size, "sign-in")} of ${count(v.people.size, "person", "people")}: ${parts.joinToString(", ")}"
}

internal fun appCheckLines(v: VnAdminAppCheck, now: Long): List<AdminLine> = buildList {
    add(AdminLine(when (v.check) {
        "off" -> "The check is off: no Matty is asked to prove itself."
        "require" -> "Each Matty proves itself when it opens, and one that has not passed is refused everywhere but its lock screen."
        else -> "Each Matty proves itself when it opens, and what it found is shown to that person and here. The check refuses nobody."
    }))
    if (v.minimumFrom == "latest") {
        val latest = v.latest ?: VnAdminLatest()
        add(AdminLine(
            if (latest.version.isNotBlank()) "The oldest Matty this server answers: ${latest.version}, the latest release." + if (latest.lookedAt > 0) " Last looked: ${agoWords(latest.lookedAt, now)}." else ""
            else "Minimum Matty version is the latest release, and this server does not know it yet, so no minimum is in force.",
        ))
        if (latest.trouble.isNotBlank()) add(AdminLine((if (latest.troubleAt > 0) "The last look, ${agoWords(latest.troubleAt, now)}, failed: " else "The last look failed: ") + asSentence(latest.trouble), Tone.Error))
    } else if (v.minimum.isNotBlank()) add(AdminLine("The oldest Matty this server answers: ${v.minimum}."))
    if (v.minimum.isNotBlank()) add(AdminLine(
        if (v.byWord) "The minimum goes by what each Matty says of itself, so a changed copy can say any version. While the check refuses a Matty that fails, it goes by what the phone proved."
        else "The minimum goes by what each phone proved in its check.", Tone.Quiet,
    ))
    if (v.problem.isNotBlank()) add(AdminLine(asSentence(v.problem), Tone.Error))
}

/** What a verdict is worth, said where the verdicts are. */
internal const val VERDICT_MEANS = "Verified means Android's secure hardware vouched for that sign-in: the official Matty, on a phone whose bootloader is locked and whose system is verified. " +
    "On a computer it means less: Matty showed a signed release and, while approval is needed, that computer is on the list. It does not show what the computer runs. " +
    "A verdict lasts 30 days, or until that sign-in ends."

/** The version a verdict is of: what the app said, with the version code the phone attested. */
internal fun verdictVersion(s: VnAppCheckSession): String = when {
    s.said.isNotBlank() -> "Matty ${s.said}" + if (s.versionCode > 0) " (${s.versionCode})" else ""
    s.versionCode > 0 -> "Version code ${s.versionCode}"
    else -> ""
}

/** A computer's fingerprint as people read it, and as the list of approved computers takes it: "12:34:AB". */
internal fun fingerprintWords(computer: String): String = computer.filter { it.isLetterOrDigit() }.uppercase(Locale.ROOT).chunked(2).joinToString(":")

/** What the server's check of the plugin's own files says ([VnRelease], or `/access`'s word for it). */
internal fun releaseLineOf(state: String, version: String, reason: String): AdminLine? {
    val v = if (version.isBlank()) "" else " $version"
    return when (state) {
        "" -> null
        RELEASE_SIGNED -> AdminLine("This plugin is a signed release of $ADMIN_PRODUCT$v.", Tone.Quiet)
        RELEASE_UNSIGNED -> AdminLine("This plugin is not a signed release: a development build, or somebody's own build of $ADMIN_PRODUCT$v.", Tone.Quiet)
        RELEASE_ALTERED -> AdminLine("This plugin's files are altered. They are not as the signed release of $ADMIN_PRODUCT$v has them" + (oneParagraph(reason)?.let { ": ${it.trimEnd('.')}" } ?: "") + ".", Tone.Error)
        else -> AdminLine("This plugin's release could not be told: the server says \"$state\".", Tone.Error)
    }
}

// Recorded airtime.

internal fun airtimeHead(v: VnAirtimeStatus): String =
    if (!v.readable) "The stored airtime could not be read."
    else "${VillaNetAwardLogic.duration(v.recordedSeconds)} recorded across ${count(v.streamers, "stream")}" + if (v.months > 0) " and ${count(v.months, "month")}." else "."

internal fun airtimeLines(v: VnAirtimeStatus, now: Long): List<AdminLine> = buildList {
    if (v.halted) add(AdminLine("Recording has stopped so the stored history is not overwritten: ${asSentence(v.haltedReason)}", Tone.Error))
    if (v.backupAheadSeconds > 0) add(AdminLine("Recorded airtime is ${VillaNetAwardLogic.duration(v.backupAheadSeconds)} short of the backup. Restore backup puts back what is missing and takes nothing away.", Tone.Warning))
    add(AdminLine(
        if (v.hasBackup) "Backed up ${agoWords(v.backupSavedAt, now)} by version ${v.backupVersion.ifBlank { "?" }}: ${VillaNetAwardLogic.duration(v.backupSeconds)} across ${count(v.backupStreamers, "stream")}."
        else "No backup yet. One is taken every time the plugin starts.", Tone.Quiet,
    ))
    if (!v.recording && !v.halted) add(AdminLine("Recording is switched off: nothing new is counted, and what is counted is kept.", Tone.Quiet))
    if (v.twitchSeparate) add(AdminLine("Twitch hours are kept separately.", Tone.Quiet))
    ledgerLines(VnLedgerAlert(v.fansResetAt, v.channelsResetAt)).forEach { add(AdminLine(it, Tone.Warning)) }
    if (v.quarantined.isNotEmpty()) add(AdminLine("Kept aside because it could not be read: ${v.quarantined.joinToString(", ")}.", Tone.Error))
}

/** What the fan and 24/7 channel hours say: a list that could not be read was started again from zero, on the day it happened. */
internal fun ledgerLines(alert: VnLedgerAlert?): List<String> = listOfNotNull(
    alert?.fansResetAt?.takeIf { it > 0 }?.let { "The biggest-fan hours couldn't be read on ${dateLabel(it, long = true)}, so they were started again from zero." },
    alert?.channelsResetAt?.takeIf { it > 0 }?.let { "The 24/7 channel hours couldn't be read on ${dateLabel(it, long = true)}, so they were started again from zero." },
)

/** What the notice after a restore says. */
internal fun restoredWords(r: VnAirtimeResult): String = "${asSentence(r.message).ifEmpty { "Airtime restored from the backup." }} ${count(r.changed, "streamer")} updated."

// Remembered titles.

private fun remembered(v: VnMediaCache) = v.titles + v.searches + v.missing

/** Whether there is anything to forget. */
internal fun mediaHeld(v: VnMediaCache): Boolean = remembered(v) > 0 || v.pictures > 0

internal fun mediaHead(v: VnMediaCache): String {
    if (remembered(v) == 0) return if (v.bytes == 0L) "Nothing remembered yet." else "Nothing remembered."
    val what = listOfNotNull(count(v.titles, "title"), count(v.searches, "search", "searches"), v.missing.takeIf { it > 0 }?.let { count(it, "title not found", "titles not found") })
    val oldest = if (v.oldest > 0) ", the oldest from ${dateLabel(v.oldest)}" else ""
    return "Remembering ${spoken(what)} (${bytesWords(v.bytes)} of ${bytesWords(v.limitBytes)})$oldest."
}

internal fun mediaLines(v: VnMediaCache): List<AdminLine> = listOfNotNull(when {
    v.picturesKept == null -> null
    v.picturesKept == false -> AdminLine(
        if (v.pictureProblem.isNotBlank()) "Pictures are kept in memory only: ${asSentence(v.pictureProblem)}"
        else "Pictures are kept in memory only, because Mattermost's file storage is not local.", Tone.Quiet,
    )
    v.pictures == 0 -> AdminLine("No pictures kept on this server's disk.", Tone.Quiet)
    else -> AdminLine("Keeping ${count(v.pictures, "picture")} on this server's disk (${bytesWords(v.pictureBytes)} of ${bytesWords(v.pictureLimitBytes)}).", Tone.Quiet)
})

/** A size in words; nothing at all is said as such. */
internal fun bytesWords(bytes: Long): String = sizeWords(bytes) ?: "0 KB"

internal fun forgottenWords(f: VnMediaForgotten): String {
    val parts = listOfNotNull(
        f.forgotten.takeIf { it > 0 }?.let { count(it, "remembered entry", "remembered entries") },
        f.picturesForgotten.takeIf { it > 0 }?.let { count(it, "picture") },
    )
    return if (parts.isEmpty()) "There was nothing to forget." else "Forgot ${spoken(parts)}."
}

// ---- where things are ----------------------------------------------------------------------------

/** The cards of the status page, by the name each is opened with, which is also its section of the settings ([settingsAt]). */
internal enum class StatusCard(val section: String, val title: String, val icon: ImageVector, val since: String?) {
    Push("push", "Push notifications", Icons.Outlined.NotificationsActive, PUSH_SINCE),
    Voice("voice", "Talking from Matty", Icons.Outlined.Mic, VOICE_SINCE),
    AppCheck("appcheck", "App check", Icons.Outlined.Security, APP_CHECK_CARD_SINCE),
    Airtime("airtime", "Recorded airtime", Icons.Outlined.Schedule, null),
    Media("media", "Remembered titles", Icons.Outlined.Movie, null);

    /** Whether the plugin at [version] has what this card shows; one whose version isn't known is asked. */
    fun offered(version: String): Boolean = since == null || version.isBlank() || !olderThan(version, since)

    /** The section of the settings that this card's own are in, with the plugin at [version]. */
    fun settingsAt(version: String): String = if (this == Voice) voiceTalkSection(version).key else section
}

/** The first plugin whose app check has its results for admins, with the oldest Matty it takes. */
internal const val APP_CHECK_CARD_SINCE = "4.4.0"

/** Where in Matty something is that the settings only name as being in the System Console. */
internal data class AdminPlace(val page: String, val of: String?, val icon: ImageVector, val service: SignInService? = null) {
    fun open(plugin: VillaNetPlugin, host: PluginHost) =
        if (page == ADMIN_PEOPLE) openModeration(plugin, host, ModerationTopic.of(of), service) else host.openAdmin(page, of)
}

/**
 * Where the thing the settings' [section] calls [name] is in Matty, or null when it is in the
 * System Console alone. Known by both, so that a card added to a section later is never taken for
 * one of these.
 */
internal fun adminPlaceOf(section: String, name: String): AdminPlace? = when (section to name) {
    "push" to "Status" -> placeOf(StatusCard.Push)
    // In the Mumble section until the plugin gave it a section of its own.
    "voice" to "Talking from Matty", "voicetalk" to "Talking from Matty" -> placeOf(StatusCard.Voice)
    "appcheck" to "Results" -> placeOf(StatusCard.AppCheck)
    "airtime" to "Recorded airtime" -> placeOf(StatusCard.Airtime)
    "media" to "Remembered titles" -> placeOf(StatusCard.Media)
    "updates" to "Status" -> AdminPlace(ADMIN_STATUS, STATUS_UPDATES, Icons.Outlined.SystemUpdate)
    "access" to "Let in without a token" -> placeOf(ModerationTopic.Access)
    "clips" to "Clips on the server" -> placeOf(ModerationTopic.Clips)
    "panel" to "Preview pictures in use" -> placeOf(ModerationTopic.Stills)
    "soundboard" to "Sounds on the server" -> placeOf(ModerationTopic.Sounds)
    "twitch" to "Twitch connections" -> placeOf(ModerationTopic.Accounts, SignInService.Twitch)
    "steam" to "Steam connections" -> placeOf(ModerationTopic.Accounts, SignInService.Steam)
    "hytale" to "Hytale connections" -> placeOf(ModerationTopic.Accounts, SignInService.Hytale)
    "levels" to "XP on the server" -> placeOf(ModerationTopic.Levels)
    "announcements" to "Announcements" -> placeOf(ModerationTopic.Announcements)
    "history" to "Count and confirm" -> AdminPlace(ADMIN_HISTORY, ADMIN_SETTINGS, Icons.Outlined.AutoDelete)
    else -> null
}

/** The status page with only the card of the plugin's updates. */
internal const val STATUS_UPDATES = "updates"

private fun placeOf(card: StatusCard) = AdminPlace(ADMIN_STATUS, card.section, card.icon)
private fun placeOf(topic: ModerationTopic, service: SignInService? = null) = AdminPlace(ADMIN_PEOPLE, topic.id, topic.icon, service)
