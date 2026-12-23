package ceo.villa.matty.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.LocalActions
import ceo.villa.matty.ui.LocalMessageLongPress
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage

/** YouTube's red and Spotify's green, for small marks only. */
private val YouTubeRed = Color(0xFFFF0000)
private val SpotifyGreen = Color(0xFF1DB954)

/** The card [card] is drawn as: a YouTube or a Spotify one. */
@Composable
fun MediaCardView(card: MediaCard) {
    when (val link = card.link) {
        is MediaLink.YouTube -> YouTubeCard(card, link)
        is MediaLink.Spotify -> SpotifyCard(card, link)
    }
}

/**
 * The preview's own picture, as every link preview's picture loads (through the server's image
 * proxy when it is on); null, and no request, for an address that isn't loaded.
 */
@Composable
private fun rememberPicture(card: MediaCard): String? {
    val repo = LocalRepo.current
    // Another site's picture, while those wait for a tap: the card is drawn without it.
    val waits = card.picture?.let { rememberPictureWaits(it) } == true
    return remember(card.picture, waits) { if (waits) null else card.picture?.let { repo.client.proxiedImage(it, repo.imageProxyEnabled) } }
}

/** A video: its picture at 16:9 with a play mark, the title under it. The whole card opens it. */
@Composable
private fun YouTubeCard(card: MediaCard, link: MediaLink.YouTube) {
    val c = Matty.colors
    val actions = LocalActions.current
    val longPress = LocalMessageLongPress.current
    val src = rememberPicture(card)
    Column(
        Modifier.widthIn(max = 320.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card)
            .combinedClickable(onClickLabel = "Open in YouTube", onClick = { actions.openInApp(link.canonical) }, onLongClick = longPress)
            .semantics(mergeDescendants = true) {},
    ) {
        // Dark under the picture, so a card without one is a dark tile with the play mark; Crop
        // trims the bars a thumbnail carries above and below.
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF141414))) {
            if (src != null) AsyncImage(model = src, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.Center).size(52.dp).background(YouTubeRed, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(32.dp))
            }
            val tag = when (link.kind) {
                MediaLink.YouTube.Kind.Shorts -> "Shorts"
                MediaLink.YouTube.Kind.Live -> "Live"
                else -> null
            }
            if (tag != null) Text(
                tag, color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleSmall, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(YouTubeRed, CircleShape))
                Spacer(Modifier.width(6.dp))
                Text("YouTube", style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            }
        }
    }
}

/** A song, album, playlist or podcast: square artwork, the title, who and what, a play mark. The whole card opens it. */
@Composable
private fun SpotifyCard(card: MediaCard, link: MediaLink.Spotify) {
    val c = Matty.colors
    val actions = LocalActions.current
    val longPress = LocalMessageLongPress.current
    val src = rememberPicture(card)
    val subtitle = remember(card.og.description) { spotifySubtitle(card.og.description) }
    Row(
        Modifier.widthIn(max = 320.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card)
            .combinedClickable(onClickLabel = "Open in Spotify", onClick = { actions.openInApp(link.canonical) }, onLongClick = longPress)
            .semantics(mergeDescendants = true) {}
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The artwork is square whatever size the page gives for it; the note shows until it is in.
        Box(Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(SpotifyGreen.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.MusicNote, null, tint = SpotifyGreen, modifier = Modifier.size(32.dp))
            if (src != null) AsyncImage(model = src, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleSmall, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(link.kindLabel, style = MaterialTheme.typography.labelSmall, color = c.textTertiary, maxLines = 1)
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(40.dp).background(SpotifyGreen, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(26.dp))
        }
    }
}
