package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage

/** A live stream's picture is replaced every so often, so the page looks again while it is open. */
private const val STILLS_EVERY_MS = 30_000L

/** The preview pictures on the live cards now, and who may not share them. */
@Composable
internal fun StillsPage(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val work = rememberWork(plugin, host)
    val read = rememberRead<VnStillsAdmin>(plugin, "stills")
    val refreshes = remember { Refreshes() }
    KeepRead(plugin, host.repo, read, work, refreshes, "Couldn't read the preview pictures", everyMs = STILLS_EVERY_MS) { it.stillsAdmin() }
    val now = rememberNow()

    var chosen by remember { mutableStateOf<VnStillAdmin?>(null) }
    var blocked by remember { mutableStateOf<VnStillBlocked?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }

    ModerationPage(ModerationTopic.Stills.title, plugin.displayName(), Icons.Outlined.Image, read, refreshes, onClose) { d ->
        item(key = "head") { SectionLabel(stillsHead(d), Modifier.padding(start = 16.dp, top = 8.dp)) }
        if (d.stills.isEmpty()) item(key = "none") { PageLine("None are showing on the live cards right now.") }
        items(d.stills, key = { "s:" + it.handle }) { s ->
            ModerationRow(s.title.ifBlank { "A stream" }, stillLine(s, now), enabled = !work.busy, onOpen = { chosen = s }) { StillPicture(plugin, s, Modifier.width(112.dp)) }
        }
        item(key = "blocked") { SectionLabel("Can't share preview pictures", Modifier.padding(start = 16.dp, top = 16.dp)) }
        if (d.blocked.isEmpty()) item(key = "noblocks") { PageLine("Nobody is blocked.") }
        items(d.blocked, key = { "b:" + it.userId }) { b ->
            PersonRow(host, b.userId, personCalled(b.displayName, b.username, b.userId), dayWords(momentOf(b.blockedAt))?.let { "Since $it" }.orEmpty(), enabled = !work.busy) { blocked = b }
        }
    }

    chosen?.let { s ->
        val who = stillSharer(s)
        RowsSheet(s.title.ifBlank { "A stream" }, stillLine(s, now), onDismiss = { chosen = null }) {
            StillPicture(plugin, s, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp))
            ActionRow(Icons.Outlined.HideImage, "Take it down", "$who may share another", tint = Matty.colors.destructive) {
                chosen = null
                asking = Asking(removeStillWords(s)) { work.run("still", "Couldn't take the picture down") { it.removeStill(s.handle); "The picture is gone." } }
            }
            if (s.byUserId.isNotEmpty()) {
                if (read.value?.blocked?.none { it.userId == s.byUserId } != false) SharingRow(stopped = false, who = who) {
                    chosen = null
                    asking = Asking(blockStillsWords(who)) { stopSharing(work, s.byUserId, who) }
                }
                ActionRow(Icons.Outlined.Person, "Open the profile of $who") { chosen = null; host.openUser(s.byUserId) }
            }
        }
    }
    blocked?.let { b ->
        val who = personCalled(b.displayName, b.username, b.userId)
        RowsSheet(who, "Can't share preview pictures", onDismiss = { blocked = null }) { SharingRow(stopped = true) { blocked = null; letShare(work, b.userId, who) } }
    }
    AskFirst(asking, Icons.Outlined.HideImage) { asking = null }
    // Its stream ended, or somebody took it down.
    LaunchedEffect(read.value) { chosen?.let { s -> if (read.value?.stills?.none { it.handle == s.handle } == true) chosen = null } }
}

internal fun stopSharing(work: PageWork, userId: String, who: String) = work.run("still:$userId", "Couldn't stop them") { it.blockStills(userId); "$who can't share preview pictures now." }
internal fun letShare(work: PageWork, userId: String, who: String) = work.run("still:$userId", "Couldn't let them share again") { it.unblockStills(userId); "$who can share preview pictures again." }

/** Stops somebody sharing preview pictures, or lets them again. [who]: their name, where the page is of somebody else's stream. */
@Composable
internal fun SharingRow(stopped: Boolean, enabled: Boolean = true, who: String = "them", onClick: () -> Unit) =
    if (stopped) ActionRow(Icons.Outlined.LockOpen, "Let them share previews again", "They can't share preview pictures now", enabled = enabled, onClick = onClick)
    else ActionRow(Icons.Outlined.Block, "Stop $who from sharing previews", "Everything they have shared comes down", tint = Matty.colors.destructive, enabled = enabled, onClick = onClick)

@Composable
private fun StillPicture(plugin: VillaNetPlugin, s: VnStillAdmin, modifier: Modifier) {
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        Icon(Icons.Outlined.Image, null, tint = Color.White.copy(alpha = 0.4f), modifier = Modifier.size(20.dp))
        AsyncImage(model = plugin.api?.stillAdminUrl(s), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}
