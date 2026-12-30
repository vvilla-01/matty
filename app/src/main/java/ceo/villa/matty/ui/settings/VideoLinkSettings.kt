package ceo.villa.matty.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.session.Settings
import ceo.villa.matty.data.session.YouTubeApp
import ceo.villa.matty.ui.LinkApp
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.SwitchRow
import ceo.villa.matty.ui.linkAppsInstalled
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.timesResumed

/** The choices for YouTube links where [there] are the apps installed: only what can be chosen, and what was [chosen] before. */
internal fun youTubeChoices(there: List<LinkApp>, chosen: YouTubeApp): List<Pair<YouTubeApp, String>> = listOfNotNull(
    YouTubeApp.Automatic to "Automatic",
    (YouTubeApp.OpenTubeX to "OpenTubeX").takeIf { LinkApp.OpenTubeX in there || chosen == YouTubeApp.OpenTubeX },
    (YouTubeApp.FreeTube to "FreeTube").takeIf { LinkApp.FreeTube in there || chosen == YouTubeApp.FreeTube },
    YouTubeApp.Usual to "YouTube or browser",
)

/** What the choice for YouTube links does, under its name in Settings. */
internal fun youTubeWords(there: List<LinkApp>, chosen: YouTubeApp): String {
    val app = when (chosen) {
        YouTubeApp.Automatic -> there.firstOrNull()
        YouTubeApp.Usual -> null
        else -> there.firstOrNull { it.name == chosen.name } ?: return "${chosen.name} isn't installed. Until it is, they open in the YouTube app or your browser"
    } ?: return "They open in the YouTube app, or in your browser without it"
    return "Videos, playlists and channels open in ${app.label}" +
        if (chosen == YouTubeApp.Automatic && there.size > 1) ". Automatic takes ${there.first().label} before ${there.last().label}" else ""
}

/** Where links to videos open. There only while an app is installed that Matty can hand them to. */
@Composable
internal fun VideoLinkRows(s: Settings, update: ((Settings) -> Settings) -> Unit) {
    val context = LocalContext.current
    val times = timesResumed()
    val there = remember(times) { linkAppsInstalled(context) }
    val otherSites = remember(times) { LinkApp.OpenTubeX in linkAppsInstalled(context, otherSites = true) }
    if (there.isEmpty()) return
    val c = Matty.colors
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp)) {
        Text("Open YouTube links in", style = MaterialTheme.typography.bodyLarge, color = c.text)
        Text(youTubeWords(there, s.youTubeApp), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        Spacer(Modifier.padding(top = 8.dp))
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            youTubeChoices(there, s.youTubeApp).forEach { (app, label) ->
                ChipPill(label, selected = s.youTubeApp == app, role = Role.RadioButton) { update { it.copy(youTubeApp = app) } }
            }
        }
    }
    if (otherSites) SwitchRow(
        "Open other video links in OpenTubeX",
        "Twitch, Rumble, Kick, Odysee, PeerTube, SoundCloud, TikTok and the other sites it plays. Hold a link down to open it somewhere else",
        s.openTubeXLinks,
    ) { v -> update { it.copy(openTubeXLinks = v) } }
}
