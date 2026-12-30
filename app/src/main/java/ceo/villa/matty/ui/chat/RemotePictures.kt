package ceo.villa.matty.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.container
import ceo.villa.matty.data.api.MattermostClient
import ceo.villa.matty.data.api.PostImage
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.theme.Matty

/**
 * Whether the picture at [url] waits for a tap: it is another site's, and pictures from other
 * sites don't load by themselves ([remote] off). The same through the server's image proxy, which
 * would ask that site just as well ([own] is [MattermostClient.isOwnPicture]). The server's own
 * files, emoji and avatars always load.
 */
internal fun pictureWaits(url: String, remote: Boolean, tapped: Boolean, own: (String) -> Boolean): Boolean =
    !remote && !tapped && !own(url.trim())

/**
 * What the server measured of the picture at [url], in a message whose pictures measure [images]; null
 * when it measured nothing. While its image proxy is on, every picture's address in a message leads
 * through it. A message loaded later gives the sizes under those addresses too, but one posted just now
 * still under the pictures' own: Mattermost measures it first and changes the addresses after.
 */
internal fun measureOf(url: String, images: Map<String, PostImage>, client: MattermostClient): PostImage? =
    images[url] ?: client.behindProxy(url)?.let { images[it] }

/** The shape (width over height) the server [measured], null when it measured none. */
internal fun shapeOf(measured: PostImage?): Float? =
    measured?.takeIf { it.width > 0 && it.height > 0 }?.let { it.width.toFloat() / it.height }

/** A picture with a side shorter than this is a small one, as Mattermost has it: an icon, a badge. */
private const val SMALL_PICTURE = 48

/**
 * Whether a picture with words beside it, at [url], is drawn below them, as the GIF in "look ![](…)" is.
 * One the server hasn't measured ([size] null) is: a GIF sent just now comes without. A small one isn't,
 * as it belongs in its sentence, nor is a drawing (SVG, a badge mostly), which Mattermost only links to.
 */
internal fun standsApart(url: String, size: PostImage?): Boolean {
    if (size != null && (size.format == "svg" || size.width in 1 until SMALL_PICTURE || size.height in 1 until SMALL_PICTURE)) return false
    val path = url.substringBefore('?').substringBefore('#')
    return !path.endsWith(".svg", true) && !path.endsWith(".svgz", true)
}

/** [standsApart] for a message whose pictures measure [images]. One that is never loaded doesn't: its words link to it. */
internal fun apartIn(images: Map<String, PostImage>, client: MattermostClient, proxy: Boolean): (url: String) -> Boolean =
    { url -> standsApart(url, measureOf(url, images, client)) && standsApart(client.behindProxy(url) ?: url, null) && client.proxiedImage(url, proxy) != null }

/** [apartIn] for what is drawn here. Without [images] (a channel's header, a dialog) the text is no message, and none does. */
@Composable
internal fun rememberApart(images: Map<String, PostImage>?): (url: String) -> Boolean {
    val repo = LocalRepo.current
    val proxy = repo.imageProxyEnabled
    return remember(images, repo, proxy) { if (images == null) { _ -> false } else apartIn(images, repo.client, proxy) }
}

/** The pictures tapped since Matty started: each stays shown, wherever it is drawn again. In memory only. */
object TappedPictures {
    private const val MOST = 500
    private val shown = mutableStateMapOf<String, Unit>()

    operator fun contains(url: String): Boolean = shown.containsKey(url)
    fun add(url: String) {
        if (shown.size >= MOST) shown.clear()
        shown[url] = Unit
    }
    fun clear() = shown.clear()
}

/** [pictureWaits] for a picture in a message, following the switch and the taps. */
@Composable
internal fun rememberPictureWaits(url: String): Boolean {
    val repo = LocalRepo.current
    val settings by LocalContext.current.container.settings.state.collectAsState()
    return pictureWaits(url, settings.remotePictures, url in TappedPictures, repo.client::isOwnPicture)
}

/**
 * Where a small picture beside a message loads from (a bot's face, a card's corner, a video's
 * still); null, and no request, for an address that isn't loaded, and for another site's while
 * those wait: there is nothing to tap on something that small.
 */
@Composable
internal fun rememberSidePicture(url: String?): String? {
    val repo = LocalRepo.current
    val waits = url != null && rememberPictureWaits(url)
    return remember(url, waits) { if (url == null || waits) null else repo.client.proxiedImage(url, repo.imageProxyEnabled) }
}

/** What stands in a picture's place until it is tapped: whose it is, and what a tap does. */
@Composable
internal fun WaitingPicture(url: String, modifier: Modifier = Modifier) {
    val c = Matty.colors
    val from = LocalRepo.current.client.behindProxy(url) ?: url
    Column(modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Tap to load", style = MaterialTheme.typography.labelLarge, color = c.title, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(webAddressOf(from)?.host ?: "Another site", style = MaterialTheme.typography.labelSmall, color = c.textSecondary, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Whether GIF search is offered: the server has it on, and pictures from other sites load here (it shows nothing else). */
@Composable
internal fun gifsOffered(repo: ChatRepository): Boolean {
    val settings by LocalContext.current.container.settings.state.collectAsState()
    return repo.gifEnabled && settings.remotePictures
}
