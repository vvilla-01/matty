package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import java.time.LocalDate
import java.time.ZoneId

/** The most announcements the server keeps. */
private const val ANNOUNCEMENTS_MOST = 100

/** How often the list looks again while it is open: when one is posted next moves as it is posted. */
private const val ANNOUNCEMENTS_EVERY_MS = 30_000L

/** The bot's announcements, or, while one is being written, its editor. */
@Composable
internal fun AnnouncementsPage(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val draft by plugin.announcing.draft.collectAsState()
    val writing = draft
    if (writing != null) key(writing) { AnnounceEditor(plugin, host, writing) }
    else AnnouncementList(plugin, host, onClose)
}

@Composable
private fun AnnouncementList(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val work = rememberWork(plugin, host)
    // Kept with the page only until one is saved: the list from before would open it as it was, to be saved over the new one.
    val read = rememberRead<AnnounceList>(plugin, "announcements ${plugin.announcing.saves}")
    val refreshes = remember { Refreshes() }
    KeepRead(plugin, host.repo, read, work, refreshes, "Couldn't read the announcements", everyMs = ANNOUNCEMENTS_EVERY_MS) { it.announcements() }
    val now = rememberNow()

    var chosen by remember(read) { mutableStateOf<Announcement?>(null) }
    var history by remember { mutableStateOf<VnAnnouncement?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }

    ModerationPage(ModerationTopic.Announcements.title, plugin.displayName(), Icons.Outlined.Campaign, read, refreshes, onClose) { d ->
        if (!d.on) item(key = "off") { PageLine(AnnounceWords.OFF) }
        item(key = "new") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                PillButton("New announcement", icon = Icons.Outlined.Add, primary = true, enabled = !work.busy && d.announcements.size < ANNOUNCEMENTS_MOST) {
                    val zone = zoneOf(d.zone) ?: ZoneId.systemDefault()
                    plugin.announcing.write(blankAnnouncement(zone.id, LocalDate.now(zone)))
                }
                if (d.announcements.size >= ANNOUNCEMENTS_MOST) Text("There is room for $ANNOUNCEMENTS_MOST. Delete one first.", style = MaterialTheme.typography.bodySmall,
                    color = Matty.colors.textSecondary, modifier = Modifier.padding(start = 8.dp, top = 6.dp))
            }
        }
        item(key = "head") { SectionLabel(if (d.announcements.isEmpty()) "None yet" else counted(d.announcements.size.toLong(), "announcement"), Modifier.padding(start = 16.dp, top = 8.dp)) }
        if (d.announcements.isEmpty()) item(key = "none") { PageLine("An announcement is a message the bot posts in the channels you choose, once or again and again.") }
        items(d.announcements, key = { "a:" + it.view.id }) { a ->
            val v = a.view
            ModerationRow(v.name, listOfNotNull(stateWords(v, d.on, now), scheduleWords(v.schedule), channelsWords(v), AnnounceWords.READY_MADE.takeIf { v.readyMade }).joinToString("\n"), enabled = !work.busy, onOpen = { chosen = a }) {
                Icon(if (v.paused) Icons.Outlined.PauseCircleOutline else Icons.Outlined.Campaign, null, tint = Matty.colors.icon, modifier = Modifier.size(24.dp))
            }
        }
    }

    chosen?.let { a ->
        val v = a.view
        val on = read.value?.on == true
        RowsSheet(v.name, scheduleWords(v.schedule), onDismiss = { chosen = null }) {
            ActionRow(Icons.Outlined.Edit, "Change it") { chosen = null; plugin.announcing.write(v, a) }
            ActionRow(if (v.paused) Icons.Outlined.PlayCircleOutline else Icons.Outlined.PauseCircleOutline, if (v.paused) "Resume" else "Pause",
                if (v.paused) "It is posted from its next time on" else "It isn't posted until you resume it") {
                chosen = null
                work.run("pause", if (v.paused) "Couldn't resume it" else "Couldn't pause it") { pausedWords(it.pauseAnnouncement(v.id, !v.paused).announcement.view) }
            }
            ActionRow(Icons.AutoMirrored.Outlined.Send, "Post now", if (on) null else "Posting announcements is off on this server", enabled = on) {
                chosen = null
                asking = Asking(postNowWords(v)) { work.run("now", "Couldn't post it") { postedNowWords(v.name, it.postAnnouncementNow(v.id)) } }
            }
            ActionRow(Icons.Outlined.History, "History", v.last?.let { copyWords(it, v.channelNames[it.channel].orEmpty(), v.schedule.zone, now) } ?: "Nothing was posted yet") { chosen = null; history = v }
            ActionRow(Icons.Outlined.ContentCopy, "Duplicate") { chosen = null; plugin.announcing.write(duplicateOf(v), like = a.raw) }
            ActionRow(Icons.Outlined.DeleteOutline, "Delete", tint = Matty.colors.destructive) {
                chosen = null
                asking = Asking(deleteAnnouncementWords(v)) { work.run("delete", "Couldn't delete it") { it.deleteAnnouncement(v.id); "Deleted “${v.name}”." } }
            }
        }
    }
    history?.let { HistorySheet(plugin, host, it, now) { history = null } }
    AskFirst(asking, Icons.Outlined.Campaign) { asking = null }
}

/** What was posted of [a] and what became of it, the newest first. A tap on a copy that stands opens it. */
@Composable
private fun HistorySheet(plugin: VillaNetPlugin, host: PluginHost, a: VnAnnouncement, now: Long, onDismiss: () -> Unit) {
    val c = Matty.colors
    // Not kept with the page: the next sheet is about another announcement.
    val read = remember(plugin.api) { PageRead<AnnounceHistory>() }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(read, a.id, tries) {
        read.read({ refusalOf(host.repo, "Couldn't read the history", it) }) { (plugin.asking ?: throw java.io.IOException("Not attached")).announceHistory(a.id) }
    }
    RowsSheet("History of ${a.name}", "The last 50 copies are kept. Times are in ${zoneShown(a.schedule.zone)}.", onDismiss) {
        val h = read.value
        val why = read.failed
        when {
            h == null && why != null -> LoadFailed(Icons.Outlined.History, why) { tries++ }
            h == null -> CenteredLoading()
            h.copies.isEmpty() -> Text("Nothing was posted yet.", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(8.dp))
            else -> h.copies.forEach { copy ->
                val opens = copy.state == "posted" && POST_ID.matches(copy.post)
                Row(
                    Modifier.fillMaxWidth().clip(Matty.RowShape)
                        .then(if (opens) Modifier.clickable(onClickLabel = "Open the message", role = Role.Button) { onDismiss(); host.openUrl("/_redirect/pl/${copy.post}") } else Modifier)
                        .heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(copyWords(copy, h.channelNames[copy.channel].orEmpty(), a.schedule.zone, now), style = MaterialTheme.typography.bodyMedium,
                        color = if (copy.state == "failed" || copy.state == "missed") c.error else c.text, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

private val POST_ID = Regex("[a-z0-9]{26}")
