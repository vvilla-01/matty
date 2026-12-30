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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.theme.Matty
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

/** One line of [ProfileNow]: what it is and a line about it. */
@Composable
private fun ProfileLine(icon: ImageVector, title: String, line: String, tint: Color, modifier: Modifier = Modifier) {
    val c = Matty.colors
    Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 8.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(c.selected, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line.isNotEmpty()) Text(line, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Where somebody is just now, in one card on their profile: in voice (a tap opens the channel; everybody
 * signed in may see who is there), and in a game on Steam, which only a reader who may watch is shown:
 * the server sends the games to nobody else, and what was held goes as the lock closes. The accounts
 * they connected are the icons beside their @username ([LinkedAccountIcons]). No game art: that lives
 * on Steam's servers, which VillaNET doesn't relay. Nothing at all while there is nothing to say.
 */
@Composable
internal fun ProfileNow(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val snap by plugin.snapshot.collectAsState()
    val outdated by plugin.outdated.collectAsState()
    val held by plugin.accounts.collectAsState()
    val accounts = held.takeIf { access?.canWatch == true }
    val voice = voiceHere(snap, userId)?.takeIf { outdated == null }
    val game = steamGameOf(accounts, userId)
    if (voice == null && game == null) return
    val c = Matty.colors
    Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.pill).padding(vertical = 4.dp)) {
        if (voice != null) {
            val open = voice.channel?.let { id -> Modifier.clickable(onClickLabel = "Voice channel", role = Role.Button) { openVoiceChannel(plugin, host, id) } } ?: Modifier
            // Only the channel: a game they are in has the next line.
            ProfileLine(voiceIcon(voice.state), voiceWords(voice), voiceDetail(voice, null), tint = c.online, modifier = open)
        }
        if (game != null) ProfileLine(Icons.Outlined.SportsEsports, game.ifEmpty { "In a game" }, if (game.isEmpty()) "On Steam" else "Playing on Steam", tint = c.online)
    }
}

/**
 * The icons of the services somebody connected, small and quiet, right after their @username. One
 * button: a tap lists the accounts, each with its name there, and opens or copies the one picked.
 * Only for a reader who may watch, as [ProfileNow]'s games are.
 */
@Composable
internal fun LinkedAccountIcons(plugin: VillaNetPlugin, userId: String, host: PluginHost, modifier: Modifier = Modifier) {
    val access by plugin.access.collectAsState()
    val held by plugin.accounts.collectAsState()
    val accounts = remember(held, access?.canWatch, userId) { linkedAccounts(held.takeIf { access?.canWatch == true }, userId) }
    if (accounts.isEmpty()) return
    val c = Matty.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var open by remember(userId) { mutableStateOf(false) }
    // As tall as the @username beside them at any text size.
    val size = with(LocalDensity.current) { 16.sp.toDp() }
    Box(modifier) {
        Row(
            Modifier.clip(CircleShape).clickable(onClickLabel = "See the accounts", role = Role.Button) { open = true }.padding(horizontal = 4.dp, vertical = 2.dp)
                .semantics(mergeDescendants = true) { contentDescription = linkedSaid(accounts) },
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) { accounts.forEach { Icon(serviceIcon(it.service), null, tint = c.textSecondary, modifier = Modifier.size(size)) } }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(24.dp), containerColor = c.pill) {
            accounts.forEach { account ->
                DropdownMenuItem(
                    text = {
                        Column(Modifier.widthIn(max = 220.dp)) {
                            Text(account.name, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(account.line, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    leadingIcon = { Icon(serviceIcon(account.service), null, tint = c.icon, modifier = Modifier.size(20.dp)) },
                    onClick = {
                        open = false
                        when {
                            // Android says itself that it was copied.
                            account.url == null -> clipboard.setText(AnnotatedString(account.name))
                            // OpenTubeX or Twitch's app when it is there.
                            account.service == SignInService.Twitch -> openOutside(context, account.url)
                            else -> host.openUrl(account.url)
                        }
                    },
                )
            }
        }
    }
}
