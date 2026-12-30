package ceo.villa.matty.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.chat.siteOf
import ceo.villa.matty.ui.chat.webAddressOf
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.theme.Matty

/**
 * A link that leaves Matty, waiting for the person's yes: to a browser, or ([inApp]) to YouTube or Spotify when that is
 * installed. With [app], to the one that was picked for it.
 */
data class OutsideLink(val url: String, val inApp: Boolean = false, val app: LinkApp? = null)

/**
 * Whether [url] is asked about before it opens: with "Ask before opening links" [on], every web
 * address but this server's own. Mail and phone numbers open an app that asks for itself.
 */
internal fun asksBefore(url: String, on: Boolean, own: (String) -> Boolean): Boolean =
    on && siteOf(url) != null && !own(url)

/** The site an address really goes to, as a browser names it (another alphabet's look-alike as its xn-- name). */
internal fun realHost(url: String): String = siteOf(url) ?: url

/**
 * Whether [url], written out, says by itself where it goes: its real site comes first, in the
 * letters a browser names it with. Not one with a name before an @, or a look-alike.
 */
internal fun saysItsSite(url: String): Boolean {
    val real = webAddressOf(url)?.host ?: return false
    val written = url.trim().substringAfter("://", "").takeWhile { it !in "/\\?#" }
    return written.replace(Regex(":\\d+$"), "").equals(real, ignoreCase = true)
}

/** What a button that opens a link in [app] says. */
internal fun openWords(app: LinkApp?): String = if (app == null || app == LinkApp.Usual) "Open" else "Open in ${app.label}"

/** The [others] ways to open a link, a row for each. [site]: where the link goes, when nothing beside the rows says so. */
@Composable
internal fun OtherWays(others: List<LinkApp>, site: String? = null, onPick: (LinkApp) -> Unit) = others.forEach { app ->
    if (app == LinkApp.Usual) ActionRow(Icons.AutoMirrored.Outlined.OpenInNew, "Open elsewhere", if (site == null) "In the site's own app or your browser" else "$site, in its own app or your browser") { onPick(app) }
    else ActionRow(Icons.Outlined.PlayCircle, openWords(app), site) { onPick(app) }
}

/** The question itself: the site first, then the whole address. */
@Composable
fun OutsideLinkDialog(link: OutsideLink, onOpen: () -> Unit, onDismiss: () -> Unit) {
    MattyDialog("Open link?", onDismiss = onDismiss, icon = Icons.Outlined.Link, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = onOpen) { Text(openWords(link.app ?: rememberLinkWays(link.url).app)) }
    }) {
        val c = Matty.colors
        Text("This link goes to ${realHost(link.url)}.", style = MaterialTheme.typography.bodyLarge, color = c.title, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(link.url.trim(), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 6, overflow = TextOverflow.Ellipsis)
    }
}
