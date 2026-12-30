package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.core.snap
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.VillaNetRed
import ceo.villa.matty.ui.twitchWords
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest

/**
 * What somebody is up to, under who they are: on the air, then in voice and in a game in one card,
 * what they plan to stream, and the awards they hold.
 */
@Composable
fun VillaNetProfileExtras(plugin: VillaNetPlugin, userId: String, host: PluginHost) {
    val snap by plugin.snapshot.collectAsState()
    // Their record is with the boards, which the plugin asks about as a profile opens (if its
    // copy is a minute old) and keeps: most profiles open with it already in hand.
    val boards by plugin.boards.collectAsState()
    LaunchedEffect(plugin, userId) { plugin.boardsProfileOpen() }
    // The card that stands for them while they're on the air: the server says which.
    val live = snap?.people?.get(userId)?.live.orEmpty()
    val s = if (live.isEmpty()) null else snap?.streams?.firstOrNull { it.handle == live }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BannerTrouble(plugin, userId)
        if (s != null) LiveCard(plugin, s, snap?.livePreviews == true, host)
        ProfileNow(plugin, userId, host)
        ProfilePlans(plugin, userId, host)
        // Trophies show whether or not the person is live.
        VillaNetAwardList(boards.boards, userId, plugin.displayName()) { id -> host.repo.avatarUrl(id) }
    }
}

/**
 * On the air: the stream's picture, as on its card in the panel, then what is on. A tap anywhere but
 * on the title, the cover or Twitch watches, which the button at the end of the row says. Without a
 * picture (previews off, none taken yet, one that didn't load, or a reader who may not watch, whom the
 * server gives none) the badge stands beside the words.
 */
@Composable
private fun LiveCard(plugin: VillaNetPlugin, s: VnStream, livePreviews: Boolean, host: PluginHost) {
    val c = Matty.colors
    val access by plugin.access.collectAsState()
    val newest = plugin.api?.takeIf { access?.canWatch == true }?.let { cardPictureUrl(it, s, livePreviews) }
    // The last one that loaded, for when a newer one doesn't.
    var good by remember(s.handle) { mutableStateOf<String?>(null) }
    var failed by remember(newest) { mutableStateOf(false) }
    val picture = if (failed) good else newest
    val pictured = picture != null
    Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(LiveRed.copy(alpha = 0.14f))) {
        // Start the stream, then open the panel; the profile sheet slides away by itself.
        // Twitch on its own screen when the server allows it (it slides away for that too), else on Twitch.
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { plugin.watching.watchFrom(host, s, inPanel = false) }) {
            if (pictured) Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                LivePicture(
                    picture, s.handle, Modifier.fillMaxSize(), onLoaded = { good = it },
                    onFailed = { if (it == good) good = null; failed = true },
                )
                Box(Modifier.padding(10.dp)) { if (s.paused) GlassBadge("Paused", Icons.Outlined.Pause) else LiveBadge() }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, top = if (pictured) 12.dp else 14.dp, end = 14.dp, bottom = if (s.motd.isBlank()) 14.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    // Large text puts the words under the badge.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        if (!pictured) LiveBadge()
                        Text("Live on ${if (s.isTwitch) "Twitch" else plugin.displayName()}", color = c.title, style = MaterialTheme.typography.titleSmall)
                    }
                    Spacer(Modifier.height(if (pictured) 2.dp else 4.dp))
                    Text(profileLiveLine(s, rememberNow()), color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                OnNowCover(plugin, s, Modifier.padding(start = 8.dp))
                Spacer(Modifier.width(10.dp))
                // All of it is what is pressed; this says so.
                Text("Watch", color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.background(VillaNetRed, CircleShape).padding(horizontal = 16.dp, vertical = 9.dp))
            }
        }
        // Under the part a tap watches from: what a tap in the title opens is its own.
        FoldedTitle(host, s, Modifier.padding(start = 10.dp, end = 10.dp, bottom = 6.dp))
        alsoTwitchUrl(s)?.let { page -> AlsoOnTwitch(page) }
    }
}

/** The picture of the stream [handle]. A new one is taken every so often while the profile is open: the last stays until it is in. */
@Composable
private fun LivePicture(url: String, handle: String, modifier: Modifier, onLoaded: (String) -> Unit, onFailed: (String) -> Unit) {
    val context = LocalPlatformContext.current
    var last by remember(handle) { mutableStateOf<MemoryCache.Key?>(null) }
    val request = remember(url) { ImageRequest.Builder(context).data(url).placeholderMemoryCacheKey(last).build() }
    AsyncImage(
        model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier,
        onSuccess = { last = it.result.memoryCacheKey; onLoaded(url) }, onError = { onFailed(url) },
    )
}

/** Under "Live on" on a profile: what is on, how long they have been live, and how many watch. Their title has lines of its own. */
internal fun profileLiveLine(s: VnStream, now: Long): String =
    listOfNotNull(if (s.paused) "Paused" else null, s.nowPlaying?.let(::onNowWords), uptimeOf(s, now)?.let { "Live for $it" }, watchingWords(s))
        .ifEmpty { listOf(s.title) }.joinToString(" · ")

@Composable
private fun AlsoOnTwitch(page: String) {
    val context = LocalContext.current
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = twitchWords(page), role = Role.Button) { openOutside(context, page) }.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(ALSO_ON_TWITCH, color = c.title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, tint = c.icon, modifier = Modifier.size(18.dp))
    }
}
