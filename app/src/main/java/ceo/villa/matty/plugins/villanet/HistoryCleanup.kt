package ceo.villa.matty.plugins.villanet

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// The nightly cleanup of old messages, for system admins (4.8.0): what the server says of it, the
// three things that can be asked of it, and what to say. The server decides everything: what a
// count found, whether a confirmation stands, when the next run is. Only its nightly run deletes.

/** The first plugin with the history cleanup. */
internal const val HISTORY_SINCE = "4.8.0"

internal fun historyOffered(version: String): Boolean = version.isNotBlank() && !olderThan(version, HISTORY_SINCE)

/** `GET /admin/history`, and the answer of everything asked of it. */
@Serializable
data class VnHistory(
    val on: Boolean = false,
    val databaseProblem: String = "",
    /** Mattermost keeps its files on its own disk: only then can files of deleted messages go too. */
    val filesLocal: Boolean = false,
    val values: VnHistoryValues = VnHistoryValues(),
    val lineProblem: String = "",
    /** The time zone the hour is read in; "Local" is the server's own. */
    val zone: String = "",
    val zoneKnown: Boolean = true,
    val hour: Int = 0,
    val count: VnHistoryCount? = null,
    /** The settings are still those the count was made with. */
    val countMatches: Boolean = false,
    val confirmation: VnHistoryConfirmation? = null,
    val voided: VnHistoryVoided? = null,
    val nextRun: Long = 0,
    val paused: Boolean = false,
    val running: VnHistoryRun? = null,
    val runs: List<VnHistoryRun> = emptyList(),
    /** The server's clock. */
    val now: Long = 0,
)

@Serializable
data class VnHistoryValues(
    val days: Int = 0,
    /** all | listed | except */
    val scope: String = "",
    val channels: List<VnHistoryLine> = emptyList(),
    /** Direct and group messages too. */
    val dms: Boolean = false,
    val keepPinnedThreads: Boolean = false,
    /** remove | keep */
    val files: String = "",
)

@Serializable
data class VnHistoryLine(val line: String = "", val id: String = "")

@Serializable
data class VnHistoryCount(
    /** counting | done | failed */
    val state: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val tally: VnHistoryTally? = null,
    val error: String = "",
)

@Serializable
data class VnHistoryTally(
    val messages: Long = 0,
    val replies: Long = 0,
    val files: Long = 0,
    val fileBytes: Long = 0,
    val keptPinned: Long = 0,
    val keptNewer: Long = 0,
    val archived: Long = 0,
    val archivedMessages: Long = 0,
    /** How many channels lose messages; [channels] names at most fifty of them. */
    val channelCount: Int = 0,
    val channels: List<VnHistoryChannel> = emptyList(),
)

@Serializable
data class VnHistoryChannel(val id: String = "", val name: String = "", val messages: Long = 0)

@Serializable
data class VnHistoryConfirmation(val byName: String = "", val at: Long = 0, val countAt: Long = 0, val messages: Long = 0)

@Serializable
data class VnHistoryVoided(val reason: String = "", val at: Long = 0)

@Serializable
data class VnHistoryRun(
    /** The night it was for, as the server writes it ("22 Dec"). */
    val night: String = "",
    val start: Long = 0,
    val values: VnHistoryValues = VnHistoryValues(),
    val tally: VnHistoryTally = VnHistoryTally(),
    val finished: Boolean = false,
    val stopped: String = "",
    val notStarted: String = "",
    val errors: List<String> = emptyList(),
)

internal suspend fun VillaNetApi.history(): VnHistory = get("/admin/history", VnHistory.serializer())
/** Counts what would go. It deletes nothing. */
internal suspend fun VillaNetApi.countHistory(): VnHistory? = post("/admin/history/count", buildJsonObject { }, VnHistory.serializer())
/** Lets the nightly runs delete, for the count that started at [startedAt] and no other. */
internal suspend fun VillaNetApi.confirmHistory(startedAt: Long): VnHistory? =
    post("/admin/history/confirm", buildJsonObject { put("startedAt", startedAt) }, VnHistory.serializer())
internal suspend fun VillaNetApi.pauseHistory(paused: Boolean): VnHistory? =
    post("/admin/history/pause", buildJsonObject { put("paused", paused) }, VnHistory.serializer())

// ---- words ---------------------------------------------------------------------------------------

/** A moment in the cleanup's own time zone, where its hour is read: "Tue 22 Dec, 03:00". A zone this phone does not know is the reader's. */
internal fun historyWhen(at: Long, zone: String, locale: Locale = Locale.getDefault()): String {
    val where = if (zone.isBlank() || zone == "Local") ZoneId.systemDefault() else runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())
    return DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", locale).format(Instant.ofEpochMilli(at).atZone(where))
}

/** What the page starts with: whether old messages are deleted each night. */
internal fun historyHead(v: VnHistory): String = when {
    v.confirmation == null -> "Nothing is deleted."
    v.paused -> "Runs are paused."
    else -> "Old messages are deleted each night."
}

/** What a count found: what goes, and its files. */
internal fun historyGoes(t: VnHistoryTally): String {
    if (t.messages <= 0) return "Nothing would be deleted."
    val replies = if (t.replies > 0) " (${counted(t.replies, "reply", "replies")} among them)" else ""
    val channels = counted((if (t.channelCount > 0) t.channelCount else t.channels.size).toLong(), "channel")
    val files = if (t.files > 0) ", with ${counted(t.files, "file")} (${bytesWords(t.fileBytes)})" else ""
    return "${counted(t.messages, "message")}$replies would be deleted in $channels$files."
}

/** What stays of the old messages, and why; "" when nothing does. */
internal fun historyStays(t: VnHistoryTally): String {
    val parts = listOfNotNull(
        t.keptPinned.takeIf { it > 0 }?.let { "${counted(it, "old message stays", "old messages stay")} for a pinned message" },
        t.keptNewer.takeIf { it > 0 }?.let { "${if (t.keptPinned > 0) "$it" else counted(it, "old message")} ${if (it == 1L) "stays" else "stay"} under a newer reply" },
        t.archived.takeIf { it > 0 }?.let { "${counted(it, "archived channel is", "archived channels are")} left alone (${counted(t.archivedMessages, "old message")})" },
    )
    if (parts.isEmpty()) return ""
    return (if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()) + "."
}

/** How old a count may be and still be confirmed, as the server has it. */
internal const val HISTORY_COUNT_FRESH_MS = 24 * 60 * 60 * 1000L

private fun fresh(c: VnHistoryCount, now: Long) = now - (if (c.endedAt > 0) c.endedAt else c.startedAt) <= HISTORY_COUNT_FRESH_MS

/** How long a count may say it is under way before another may start, as the server has it: one the server stopped in the middle of never ends. */
internal const val HISTORY_COUNT_STUCK_MS = 60 * 60 * 1000L

/** Whether a count is under way, and not merely left behind as one. */
internal fun historyCounting(v: VnHistory): Boolean =
    v.count?.state == "counting" && (v.count.startedAt <= 0 || v.now - v.count.startedAt < HISTORY_COUNT_STUCK_MS)

/** Whether something can be counted now. */
internal fun historyCanCount(v: VnHistory): Boolean = v.on && v.databaseProblem.isBlank() && !historyCounting(v)

/**
 * Whether there is anything to confirm: a finished count less than a day old, made with the
 * settings in force, not confirmed yet, and started after the last confirmation was voided.
 */
internal fun historyCanConfirm(v: VnHistory): Boolean {
    val c = v.count ?: return false
    return v.on && v.databaseProblem.isBlank() && v.lineProblem.isBlank() && v.countMatches && c.state == "done" && c.tally != null &&
        fresh(c, v.now) && v.confirmation?.countAt != c.startedAt && (v.voided == null || c.startedAt > v.voided.at)
}

/** Whether to look again soon: while a count or a run is under way. */
internal fun historyBusy(v: VnHistory): Boolean = v.running != null || historyCounting(v)

/** How it stands, top to bottom. */
internal fun historyLines(v: VnHistory): List<AdminLine> = buildList {
    if (!v.on) add(AdminLine("History cleanup is off."))
    if (v.databaseProblem.isNotBlank()) add(AdminLine(asSentence(v.databaseProblem), Tone.Error))
    if (v.lineProblem.isNotBlank()) add(AdminLine(asSentence(v.lineProblem), Tone.Error))
    if (!v.zoneKnown) add(AdminLine("The time zone is not known, so the server's own time zone is used.", Tone.Warning))
    if (v.values.files == "remove" && !v.filesLocal) add(AdminLine("Files of deleted messages stay where they are: Mattermost does not keep its files on its own disk.", Tone.Warning))
    if (v.paused) add(AdminLine("Paused. No run starts until you tap Resume.", Tone.Warning))
    v.running?.let { add(AdminLine("Running now, since ${historyWhen(it.start, v.zone)}.")) }

    val confirmed = v.confirmation
    if (confirmed != null) {
        val who = if (confirmed.byName.isBlank()) "an admin" else "@${confirmed.byName}"
        add(AdminLine("Confirmed by $who on ${historyWhen(confirmed.at, v.zone)}, when about ${counted(confirmed.messages, "message was", "messages were")} to go."))
        if (v.on && v.nextRun > 0 && !v.paused && v.running == null) {
            add(AdminLine(if (v.nextRun <= v.now) "The next run starts any moment now." else "The next run starts ${historyWhen(v.nextRun, v.zone)}."))
        }
    } else if (v.voided != null) {
        // A count made since then needs no other; one still under way only has to finish.
        val next = when {
            historyCanConfirm(v) -> " The new count can be confirmed."
            historyCounting(v) && (v.count?.startedAt ?: 0) > v.voided.at -> ""
            else -> " Count and confirm again."
        }
        add(AdminLine("The confirmation no longer holds, because ${oneParagraph(v.voided.reason).orEmpty().trimEnd('.').ifEmpty { "something changed" }}.$next", Tone.Warning))
    } else if (v.on) add(AdminLine("Not confirmed. Nothing is deleted until you count and confirm."))

    val c = v.count ?: return@buildList
    val tally = c.tally
    when {
        historyCounting(v) -> add(AdminLine("Counting…", Tone.Quiet))
        c.state == "counting" -> add(AdminLine("The last count did not finish. Count again.", Tone.Error))
        c.state == "failed" -> add(AdminLine("The count did not finish because ${oneParagraph(c.error)?.trimEnd('.') ?: "something went wrong"}. Count again.", Tone.Error))
        tally != null -> {
            add(AdminLine("Counted ${historyWhen(c.startedAt, v.zone)}: ${historyGoes(tally)}"))
            historyStays(tally).takeIf { it.isNotEmpty() }?.let { add(AdminLine(it, Tone.Quiet)) }
            if (v.confirmation == null) {
                if (!v.countMatches) add(AdminLine("The settings changed since this count. Count again before you confirm.", Tone.Warning))
                else if (!fresh(c, v.now)) add(AdminLine("This count is more than a day old. Count again.", Tone.Warning))
            }
        }
    }
}

/** What the settings say goes, and what stays. */
internal fun historyRules(v: VnHistory): List<String> = buildList {
    val r = v.values
    val hour = "%02d:00".format(Locale.ROOT, v.hour.coerceIn(0, 23))
    val zone = if (v.zone.isBlank() || v.zone == "Local") "the server's time" else "${v.zone} time"
    add("Messages older than ${counted(r.days.toLong(), "day")} go, in a run each night at $hour, $zone.")
    val named = r.channels.map { it.line }.filter { it.isNotBlank() }
    add(when (r.scope) {
        "listed" -> if (named.isEmpty()) "Only in the channels listed, and none is." else "Only in these channels: ${named.joinToString(", ")}."
        "except" -> if (named.isEmpty()) "In every channel." else "In every channel but these: ${named.joinToString(", ")}."
        else -> "In every channel."
    })
    add(if (r.dms) "In direct and group messages too." else "Direct and group messages stay.")
    add(if (r.keepPinnedThreads) "Pinned messages stay, and a thread with one stays whole." else "Pinned messages stay.")
    add(if (r.files == "remove") "Files of deleted messages are removed from the server's disk." else "Files of deleted messages are left on the server's disk.")
}

/** What Confirm asks first: what it lets happen, and what that is now. */
internal fun historyConfirmWords(v: VnHistory): String {
    val tally = v.count?.tally ?: VnHistoryTally()
    return listOf(
        "From the next night on, each night deletes messages older than ${counted(v.values.days.toLong(), "day")}. There is no undo.",
        "By the last count: ${historyGoes(tally).replaceFirstChar { it.lowercase() }}",
        historyStays(tally),
    ).filter { it.isNotEmpty() }.joinToString("\n\n")
}

internal const val HISTORY_CONFIRMED = "Confirmed. Runs start from the next night on."

/** The notice after Pause or Resume, from what the server sent back. */
internal fun historyPauseWords(v: VnHistory): String = when {
    v.paused -> "Paused. A run under way stops now."
    v.confirmation != null -> "Resumed. Runs start again from the next night on."
    else -> "Resumed. Nothing runs until a count is confirmed."
}

/** One run of the log, in a line. */
internal fun historyRunLine(run: VnHistoryRun): String {
    if (run.notStarted.isNotBlank()) return "${run.night}: did not start. ${asSentence(run.notStarted)}"
    val files = if (run.values.files == "remove") ", ${counted(run.tally.files, "file")} removed" else ""
    val end = if (run.finished) "Finished." else "Stopped because ${oneParagraph(run.stopped)?.trimEnd('.') ?: "it was stopped"}."
    val failed = if (run.errors.isEmpty()) "" else " ${counted(run.errors.size.toLong(), "delete")} failed."
    return "${run.night}: ${counted(run.tally.messages, "message")} deleted$files. $end$failed"
}
