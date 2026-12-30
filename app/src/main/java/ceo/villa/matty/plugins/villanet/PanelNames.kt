package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.container
import ceo.villa.matty.plugins.PersonAward
import ceo.villa.matty.plugins.PersonLook
import ceo.villa.matty.plugins.personOf
import ceo.villa.matty.ui.home.AwardBadges
import ceo.villa.matty.ui.home.chosenName
import ceo.villa.matty.ui.theme.Matty

// People's names in the plugin's own places (the cards, the boards, somebody's biggest fan): in
// the colour they chose, and with the awards they show.

/**
 * The colour [userId] chose for their name, as it reads on [surface]; null when they chose none,
 * or the reader has colorful names off. Unlike a chat, the panel gives nobody a colour of its own
 * choosing: a name nobody coloured is in the ordinary one.
 */
@Composable
internal fun chosenNameColor(userId: String, surface: Color): Color? {
    if (userId.isEmpty()) return null
    val settings by LocalContext.current.container.settings.state.collectAsState()
    return chosenNameIn(personOf(userId).look, settings.colorfulNames, surface)
}

internal fun chosenNameIn(look: PersonLook?, colorful: Boolean, surface: Color): Color? =
    if (colorful) chosenName(look, surface) else null

/** The least of its line a name keeps beside the awards after it. */
internal val PANEL_NAME_LEAST: Dp = 88.dp

/** A streamer's name on their card: in their colour, and [awards] after it as far as there is room. */
@Composable
internal fun StreamName(
    s: VnStream, awards: List<PersonAward>, modifier: Modifier = Modifier, surface: Color = Matty.colors.background,
    style: TextStyle = MaterialTheme.typography.titleSmall, plain: Color = Matty.colors.title, size: TextUnit = 15.sp,
) {
    val chosen = chosenNameColor(s.userId, surface)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(s.name, color = chosen ?: plain, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        AwardBadges(awards, size, leaves = PANEL_NAME_LEAST)
    }
}

/** The awards on a stream's card, as the server sends them with it. */
internal fun cardAwards(s: VnStream): List<PersonAward> = VillaNetAwardLogic.beside(s.awards)

/** Whose stream a clip is of and who clipped it, with the clapperboard after the clipper while it shows beside their name. */
@Composable
internal fun ClippedBy(plugin: VillaNetPlugin, clip: VnClip) {
    val snap by plugin.snapshot.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            clipByLine(clip), color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
        AwardBadges(clapperOf(snap, clip.clipper.userId), 14.sp, leaves = PANEL_NAME_LEAST)
    }
}

/** The Best Clipper's clapperboard for [userId], if it is among the awards they show: somebody who left it out of theirs has none here either. */
internal fun clapperOf(snap: VnSnapshot?, userId: String): List<PersonAward> =
    VillaNetAwardLogic.beside(snap?.people?.get(userId)?.awards.orEmpty().filter { it.kind == "clipper" })
