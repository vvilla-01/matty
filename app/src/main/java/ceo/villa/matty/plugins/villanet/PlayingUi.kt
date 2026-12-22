package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Who is in a game on Steam now, by game, for the panel's live feed: empty for a reader who may not
 * watch, who is sent nobody's games. Names are the ones Mattermost shows, asked for where the app
 * doesn't have them yet.
 */
@Composable
internal fun playingNow(plugin: VillaNetPlugin, repo: ChatRepository): List<PlayingGroup> {
    val access by plugin.access.collectAsState()
    val accounts by plugin.accounts.collectAsState()
    val playing = remember(accounts, access?.canWatch) { if (access?.canWatch == true) inGameNow(accounts) else emptyMap() }
    val names by remember(repo, playing) { repo.users.map { namesOf(repo, playing.keys) }.distinctUntilChanged() }.collectAsState(namesOf(repo, playing.keys))
    LaunchedEffect(playing.keys) { if (playing.isNotEmpty()) repo.ensureUsers(playing.keys) }
    return remember(playing, names) { playingGroups(playing) { names[it] } }
}

private fun namesOf(repo: ChatRepository, ids: Set<String>): Map<String, String> {
    val known = repo.users.value
    return ids.mapNotNull { id -> known[id]?.takeIf { it.username.isNotEmpty() }?.let { id to repo.nameOf(it) } }.toMap()
}

/** The games being played, side by side: each with who plays it. A tap opens that person, or the list of them. */
@Composable
internal fun PlayingRow(host: PluginHost, groups: List<PlayingGroup>, gutter: Dp, modifier: Modifier = Modifier) {
    val c = Matty.colors
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LazyRow(modifier, contentPadding = PaddingValues(horizontal = gutter), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(groups, key = { it.key }) { g ->
            val one = g.people.singleOrNull()
            Row(
                Modifier.widthIn(max = 280.dp).clip(Matty.RowShape).background(c.pill)
                    .clickable(onClickLabel = if (one != null) "Profile" else "Who is playing", role = Role.Button) { if (one != null) host.openUser(one.userId) else open = g.key }
                    .semantics(mergeDescendants = true) { contentDescription = g.said }
                    .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.SportsEsports, null, tint = c.icon, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(g.title, color = c.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(g.names, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    // Followed while it is open; closed by itself once nobody plays it any more.
    groups.firstOrNull { it.key == open }?.let { g ->
        RowsSheet(g.title, "Playing on Steam now", onDismiss = { open = null }) {
            g.people.forEach { p -> WatcherRow(host, p.userId, p.name) { open = null; host.openUser(p.userId) } }
        }
    }
}

// ---- on a profile ---------------------------------------------------------------------------------------

/** One line of a card on a profile: what it is, a line about it, and what stands at its end. */
@Composable
private fun ProfileLine(icon: ImageVector, title: String, line: String, tint: Color = Matty.colors.title, modifier: Modifier = Modifier, end: (@Composable () -> Unit)? = null) {
    val c = Matty.colors
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(c.selected, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end?.let { Spacer(Modifier.width(8.dp)); it() }
    }
}

/** Somebody in voice, on their profile: how they are heard, the channel, and what they are playing; a tap opens the channel. Everybody signed in may see who is in voice. */
@Composable
internal fun ProfileVoice(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val snap by plugin.snapshot.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val accounts by plugin.accounts.collectAsState()
    val v = voiceHere(snap, userId)?.takeIf { outdated == null } ?: return
    val open = v.channel?.let { id -> Modifier.clickable(onClickLabel = "Voice channel", role = Role.Button) { openVoiceChannel(plugin, host, id) } } ?: Modifier
    ProfileLine(
        voiceIcon(v.state), voiceWords(v), voiceDetail(v, steamGameOf(accounts, userId)), tint = Matty.colors.online,
        modifier = Modifier.clip(Matty.CardShape).background(Matty.colors.pill).then(open).semantics(mergeDescendants = true) {},
    )
}

/**
 * The accounts somebody connected, on their profile: Steam (while they aren't in a game, which has a
 * card of its own) and their Hytale username, to copy. Only for a reader who may watch: the server
 * sends them to nobody else, and what was held goes as the lock closes.
 */
@Composable
internal fun ProfileAccounts(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val accounts by plugin.accounts.collectAsState()
    if (access?.canWatch != true) return
    val steam = steamRowOf(accounts, userId)
    val hytale = hytaleNameOf(accounts, userId)
    if (steam == null && hytale == null) return
    val c = Matty.colors
    Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.pill).padding(vertical = 4.dp)) {
        if (steam != null) ProfileLine(Icons.Outlined.SportsEsports, steam.name, steam.line, tint = if (steam.online) c.title else c.textTertiary, end = steam.url?.let { { SteamPage(host, it, steam.name) } })
        if (hytale != null) ProfileLine(Icons.Outlined.SportsEsports, hytale, "Hytale username") { CopyName(hytale) }
    }
}

/** Opens a Steam profile, whose address was checked by [steamProfileUrl]. */
@Composable
internal fun SteamPage(host: PluginHost, url: String, name: String) =
    RoundButton(Icons.AutoMirrored.Outlined.OpenInNew, if (name.isBlank() || name == "Steam") "Their Steam profile" else "$name's Steam profile") { host.openUrl(url) }

@Composable
private fun CopyName(name: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(name) { mutableStateOf(false) }
    LaunchedEffect(copied) { if (copied) { delay(COPIED_MS); copied = false } }
    // Android says itself that it was copied; the tick is for the eye.
    RoundButton(if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy, if (copied) "Copied" else "Copy their Hytale username") {
        clipboard.setText(AnnotatedString(name))
        copied = true
    }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    val c = Matty.colors
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(40.dp).background(c.selected, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = c.title, modifier = Modifier.size(18.dp)) }
    }
}

private const val COPIED_MS = 2_000L
