package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.core.snap
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.VillaNetRedOnBlack

/**
 * Discord's "Playing a game" on a profile: the game they're in on Steam, and their Steam profile.
 * Only while they're in one, and never for a reader VillaNET hasn't let in. No game art: that lives
 * on Steam's servers, which VillaNET doesn't relay.
 */
@Composable
private fun SteamPlayingCard(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val me by plugin.access.collectAsState()
    val accounts by plugin.accounts.collectAsState()
    if (me?.canWatch != true) return
    val game = steamGameOf(accounts, userId) ?: return
    val steam = accounts?.people?.get(userId)?.steam ?: return
    val c = Matty.colors
    // Built by VillaNET from the SteamID; anything else isn't followed.
    val profile = steam.url.takeIf { it.startsWith("https://steamcommunity.com/profiles/") }
    Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.pill).padding(14.dp)) {
        Text("PLAYING A GAME", color = c.textSecondary, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(c.selected), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.SportsEsports, null, tint = c.title, modifier = Modifier.size(26.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(game.ifEmpty { "In a game" }, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (steam.name.isNotBlank()) "on Steam · ${steam.name}" else "on Steam", color = c.textSecondary,
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (profile != null) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(c.selected).clickable { host.openUrl(profile) }
                        .semantics { contentDescription = if (steam.name.isBlank()) "Their Steam profile" else "${steam.name}'s Steam profile"; role = Role.Button },
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = c.title, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
fun VillaNetProfileExtras(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val snap by plugin.snapshot.collectAsState()
    // Their record is with the boards, which the plugin asks about as a profile opens (if its
    // copy is a minute old) and keeps: most profiles open with it already in hand.
    val boards by plugin.boards.collectAsState()
    LaunchedEffect(plugin, userId) { plugin.boardsProfileOpen() }
    val c = Matty.colors
    // The card that stands for them while they're on the air: the server says which.
    val live = snap?.people?.get(userId)?.live.orEmpty()
    val s = if (live.isEmpty()) null else snap?.streams?.firstOrNull { it.handle == live }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BannerTrouble(plugin, userId)
        if (s != null) Row(
            Modifier.fillMaxWidth().clip(Matty.CardShape).background(LiveRed.copy(alpha = 0.14f))
                .clickable {
                    // Start the stream, then open the panel; the profile sheet slides away by itself.
                    // Twitch on its own screen when the server allows it (it slides away for that too), else on Twitch.
                    if (s.isTwitch) plugin.openTwitch(host, s)
                    else { plugin.play(s.handle); host.openPanel(VILLANET_ID) }
                }.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveBadge()
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Live on ${plugin.displayName()}", color = c.title, style = MaterialTheme.typography.titleSmall)
                Text(listOf(s.nowPlaying?.let(::onNowWords).orEmpty(), s.motd.ifBlank { s.title }).filter { it.isNotBlank() }.joinToString(" · "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
            OnNowCover(plugin, s, Modifier.padding(end = 4.dp))
            Text("Watch", color = VillaNetRedOnBlack, style = MaterialTheme.typography.labelLarge)
        }
        ProfilePlans(plugin, userId, host)
        SteamPlayingCard(plugin, userId, host)
        // Trophies show whether or not the person is live.
        VillaNetAwardList(boards.boards, userId, plugin.displayName()) { id -> host.repo.avatarUrl(id) }
    }
}
