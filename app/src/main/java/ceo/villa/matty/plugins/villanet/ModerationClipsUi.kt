package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ceo.villa.matty.data.net.VideoStill
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.VideoControls
import ceo.villa.matty.ui.components.VideoPlayer
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage

/** How often the page looks again while it is open: a report, a clip or a stream may come at any time. */
private const val CLIPS_EVERY_MS = 30_000L

/** Every clip the server keeps, the reported ones first, and who may make them. None of it needs a stream of the admin's own. */
@Composable
internal fun ClipsPage(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val work = rememberWork(plugin, host)
    val read = rememberRead<VnClipsAdmin>(plugin, "clips")
    val refreshes = remember { Refreshes() }
    KeepRead(plugin, host.repo, read, work, refreshes, "Couldn't read the clips", everyMs = CLIPS_EVERY_MS) { it.clipsAdmin() }
    val now = rememberNow()

    var query by rememberQuery()
    var watching by rememberSaveable { mutableStateOf<String?>(null) }
    var person by remember { mutableStateOf<VnClipPerson?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }

    ModerationPage(ModerationTopic.Clips.title, plugin.displayName(), Icons.Outlined.ContentCut, read, refreshes, onClose) { d ->
        if (d.problem.isNotBlank()) item(key = "problem") { PageLine("Clips are not working: ${d.problem}", error = true) }
        if (d.halted.isNotBlank()) item(key = "halted") { PageLine("Clips have stopped saving: ${d.halted}", error = true) }
        val reported = reportedClips(d.clips)
        item(key = "reported") { SectionLabel(if (reported.isEmpty()) "Reported" else "Reported · ${reported.size}", Modifier.padding(start = 16.dp, top = 8.dp)) }
        if (reported.isEmpty()) item(key = "noreports") { PageLine("No clip is reported.") }
        items(reported, key = { "r:" + it.id }) { AdminClipRow(plugin, it, now, enabled = !work.busy) { watching = it.id } }

        item(key = "clips") { SectionLabel(clipsHead(d), Modifier.padding(start = 16.dp, top = 16.dp)) }
        if (d.clips.isEmpty()) item(key = "noclips") { PageLine("No clips are kept right now.") }
        if (searchShown(d.clips.size, query)) item(key = "search") { SearchBox(query, "Search clips by name or person") { query = it } }
        val others = matching(d.clips, query) { listOf(it.title, it.clipper.name, it.clipper.username, it.streamer.name, it.streamer.username, it.tag?.title.orEmpty()) }
            .filter { query.isNotBlank() || (it.reports ?: 0) == 0 }
        if (others.isEmpty() && d.clips.isNotEmpty()) item(key = "nomatch") { PageLine(if (query.isBlank()) "Every clip is reported." else "No clip matches “${query.trim()}”.") }
        items(others, key = { "c:" + it.id }) { AdminClipRow(plugin, it, now, enabled = !work.busy) { watching = it.id } }

        item(key = "people") { SectionLabel("People with clips", Modifier.padding(start = 16.dp, top = 16.dp)) }
        if (d.people.isEmpty()) item(key = "nopeople") { PageLine("Nobody has a clip or an upvote yet.") }
        val stopped = d.blocked.mapTo(HashSet()) { it.userId }
        items(d.people, key = { "p:" + it.userId }) { p ->
            PersonRow(host, p.userId, personCalled(p.displayName, p.username, p.userId), clipPersonLine(p) + if (p.userId in stopped) " · can't make clips" else "", enabled = !work.busy) { person = p }
        }

        item(key = "blocked") { SectionLabel("Can't make clips", Modifier.padding(start = 16.dp, top = 16.dp)) }
        if (d.blocked.isEmpty()) item(key = "noblocks") { PageLine("Nobody is blocked.") }
        items(d.blocked, key = { "b:" + it.userId }) { b ->
            PersonRow(host, b.userId, personCalled(b.displayName, b.username, b.userId), dayWords(b.blockedAt)?.let { "Since $it" }.orEmpty(), enabled = !work.busy) {
                person = d.people.firstOrNull { it.userId == b.userId } ?: VnClipPerson(b.userId, b.username, b.displayName)
            }
        }

        item(key = "kept") { SectionLabel("Kept for clipping now", Modifier.padding(start = 16.dp, top = 16.dp)) }
        if (d.recorders.isEmpty() && d.tails.isEmpty()) item(key = "norecorders") { PageLine("No stream is being kept right now.") }
        items(d.recorders, key = { "k:" + it.handle }) { r ->
            KeptRow(r.title, recorderWords(r), enabled = !work.busy) { asking = wiping(work, r.handle, r.title) }
        }
        items(d.tails, key = { "t:" + it.handle }) { t ->
            KeptRow(t.title, clipTailAdminWords(t, now), enabled = !work.busy) { asking = wiping(work, t.handle, t.title) }
        }
    }

    person?.let { p ->
        val stopped = read.value?.blocked?.any { it.userId == p.userId } == true
        val who = personCalled(p.displayName, p.username, p.userId)
        RowsSheet(who, if (p.clips > 0 || p.upvotes > 0) clipPersonLine(p) else null, onDismiss = { person = null }) {
            ActionRow(Icons.Outlined.Person, "Open their profile") { person = null; host.openUser(p.userId) }
            if (p.upvotes > 0) ActionRow(Icons.Outlined.RestartAlt, "Reset their score", "Their upvotes so far stop counting for Best Clipper", tint = Matty.colors.destructive) {
                person = null
                asking = Asking(resetScoreWords(who, p.upvotes)) { resetScore(work, p.userId, who) }
            }
            ClippingRow(stopped) { person = null; if (stopped) letClip(work, p.userId, who) else asking = Asking(blockClippingWords(who)) { stopClipping(work, p.userId, who) } }
        }
    }
    val open = read.value?.clips?.firstOrNull { it.id == watching }
    if (open != null) AdminClipViewer(
        plugin, open, now,
        stopped = open.clipper.userId.isNotEmpty() && read.value?.blocked?.any { it.userId == open.clipper.userId } == true,
        busy = work.busy, onAsk = { asking = it }, work = work, onClose = { watching = null },
    )
    // Deleted, by this admin or by somebody else: what was open has nothing to show.
    LaunchedEffect(read.value) { if (watching != null && read.value != null && open == null) watching = null }
    // Drawn after the viewer, so that its question opens over it.
    AskFirst(asking, Icons.Outlined.ContentCut) { asking = null }
}

private fun wiping(work: PageWork, handle: String, title: String): Asking {
    val stream = title.trim().ifEmpty { "that stream" }
    return Asking(wipeWords(stream)) { work.run("wipe", "Couldn't wipe it") { wipedWords(stream, it.wipeRecording(handle)) } }
}

internal fun stopClipping(work: PageWork, userId: String, who: String) = work.run("clip:$userId", "Couldn't stop them") { blockedClippingWords(who, it.blockClipping(userId)) }
internal fun letClip(work: PageWork, userId: String, who: String) = work.run("clip:$userId", "Couldn't let them clip again") { it.unblockClipping(userId); "$who can make clips again." }
internal fun resetScore(work: PageWork, userId: String, who: String) = work.run("score:$userId", "Couldn't reset their score") { it.resetClipScore(userId); "The score of $who starts again from nothing." }

/** Stops somebody clipping, or lets them again. [who]: their name, where the page is of a clip, which is of a streamer too. */
@Composable
internal fun ClippingRow(stopped: Boolean, enabled: Boolean = true, who: String = "them", onClick: () -> Unit) =
    if (stopped) ActionRow(Icons.Outlined.LockOpen, "Let $who clip again", "They can't make clips now", enabled = enabled, onClick = onClick)
    else ActionRow(Icons.Outlined.Block, "Stop $who from clipping", "Their drafts are thrown away, their clips stay", tint = Matty.colors.destructive, enabled = enabled, onClick = onClick)

@Composable
private fun KeptRow(title: String, line: String, enabled: Boolean, onWipe: () -> Unit) =
    ModerationRow(title.trim().ifEmpty { "A stream" }, line, enabled = enabled, openLabel = "Wipe what is kept", onOpen = onWipe) { Icon(Icons.Outlined.Videocam, null, tint = Matty.colors.icon, modifier = Modifier.size(24.dp)) }

@Composable
private fun AdminClipRow(plugin: VillaNetPlugin, clip: VnClip, now: Long, enabled: Boolean, onOpen: () -> Unit) {
    val reports = clip.reports ?: 0
    ModerationRow(clip.title.ifBlank { "Untitled clip" }, adminClipLine(clip, now), alert = reportWords(reports).takeIf { reports > 0 }, enabled = enabled, openLabel = "Watch and decide", onOpen = onOpen) {
        Box(Modifier.width(96.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Movie, null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(20.dp))
            AsyncImage(model = plugin.api?.adminClipPicture(clip), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** A clip's picture as an admin may load it, or a frame of its video when it has none. */
private fun VillaNetApi.adminClipPicture(clip: VnClip): Any =
    if (clip.thumb.isNotEmpty()) adminClipThumbUrl(clip.id, clip.thumb) else VideoStill("clip-${clip.id}", adminClipVideoUrl(clip.id), refusalPasses = true)

/** One clip, to watch and to decide about: its video, what is known of it, and what can be done, over the page it was opened from. */
@Composable
private fun AdminClipViewer(plugin: VillaNetPlugin, clip: VnClip, now: Long, stopped: Boolean, busy: Boolean, work: PageWork, onAsk: (Asking) -> Unit, onClose: () -> Unit) {
    val api = plugin.api ?: return
    val c = Matty.colors
    val close by rememberUpdatedState(onClose)
    var failed by remember(clip.id) { mutableStateOf(false) }
    var tries by remember(clip.id) { mutableIntStateOf(0) }
    // As it is now: its picture may be removed while it is open.
    val shown by rememberUpdatedState(clip)
    // Movable, so that turning the phone carries the player across instead of starting the clip over.
    val video = remember(api, clip.id) {
        movableContentOf { m: Modifier ->
            Box(m.aspectRatio(16f / 9f).background(Color.Black), contentAlignment = Alignment.Center) {
                if (failed) EmptyState(Icons.Outlined.Movie, "This clip didn't load") { PillButton("Try again") { failed = false; tries++ } }
                else androidx.compose.runtime.key(tries) {
                    val url = api.adminClipVideoUrl(clip.id)
                    VideoPlayer(url, api.mediaHeaders(url), Modifier.fillMaxSize(), startMs = clip.leadMs, controls = VideoControls.PlayPause, keepsPlayed = clipKept(clip), clippable = true, poster = api.adminClipPicture(shown), onError = { failed = true })
                }
            }
        }
    }
    LaunchedEffect(clip.id) { work.hush() }
    val title = clip.title.ifBlank { "Untitled clip" }
    val reports = clip.reports ?: 0
    val clipper = personCalled(clip.clipper.name.ifBlank { clip.clipper.displayName }, clip.clipper.username, clip.clipper.userId)
    val details: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            PillIconButton(Icons.Outlined.Close, "Close") { close() }
        }
        if (reports > 0) Text(reportWords(reports), style = MaterialTheme.typography.labelLarge, color = c.error)
        Text(adminClipLine(clip, now), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
        listOfNotNull(tagLine(clip.tag), goesWords(clip.expiresAt, now)?.replaceFirstChar { it.uppercase() }, clip.streamNote.trim().takeIf { it.isNotEmpty() }?.let { "“$it”" }).forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 2.dp))
        }
        // Said here too: the notice is behind this window.
        work.said?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.title, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
        Column(Modifier.padding(top = 8.dp)) {
            ClipAction(Icons.Outlined.DeleteOutline, "Delete this clip", null, busy) {
                onAsk(Asking(AskWords("Delete this clip?", clipDeleteWords(clip, admin = true), "Delete")) { work.run("delete", "Couldn't delete the clip") { plugin.deleteClip(clip); "Clip deleted." } })
            }
            if (reports > 0) ClipAction(Icons.Outlined.Flag, "Dismiss the reports", "The clip stays", busy, destructive = false) {
                onAsk(Asking(dismissWords(clip)) { work.run("dismiss", "Couldn't dismiss the reports") { it.dismissClipReports(clip.id); "The reports are cleared, and the clip stays." } })
            }
            if (clip.thumb.isNotEmpty()) ClipAction(Icons.Outlined.HideImage, "Remove its picture", "The clip stays", busy) {
                onAsk(Asking(removePictureWords(clip)) { work.run("picture", "Couldn't remove the picture") { it.removeClipPicture(clip.id); plugin.reloadClips(); "The clip's picture is gone." } })
            }
            if (clip.clipper.userId.isNotEmpty()) ClippingRow(stopped, enabled = !busy, who = clipper) {
                if (stopped) letClip(work, clip.clipper.userId, clipper) else onAsk(Asking(blockClippingWords(clipper)) { stopClipping(work, clip.clipper.userId, clipper) })
            }
        }
    }
    val card = Modifier.clip(Matty.DialogShape).background(c.pill).pointerInput(Unit) { detectTapGestures { } }
        .semantics { paneTitle = title; dismiss(label = "Close") { close(); true } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { close() } }.padding(12.dp), contentAlignment = Alignment.Center) {
            val side = 300.dp
            // Beside the video on a phone on its side, under it otherwise.
            if (maxWidth > maxHeight && maxWidth >= 600.dp) {
                val videoWidth = minOf(maxWidth - side, maxHeight * (16f / 9f))
                Row(card) {
                    video(Modifier.width(videoWidth))
                    Column(Modifier.width(side).height(videoWidth * (9f / 16f)).verticalScroll(rememberScrollState()).padding(16.dp)) { details() }
                }
            } else {
                val width = minOf(maxWidth, 720.dp)
                Column(Modifier.width(width).then(card)) {
                    video(Modifier.fillMaxWidth())
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp)) { details() }
                }
            }
        }
    }
}

@Composable
private fun ClipAction(icon: ImageVector, label: String, hint: String?, busy: Boolean, destructive: Boolean = true, onClick: () -> Unit) =
    ActionRow(icon, label, hint, tint = if (destructive) Matty.colors.destructive else Matty.colors.icon, enabled = !busy, onClick = onClick)
