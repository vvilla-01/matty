package ceo.villa.matty.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ceo.villa.matty.container
import ceo.villa.matty.data.session.Settings
import ceo.villa.matty.data.session.YouTubeApp

/** Where a link to something to watch or hear can open, and the packages an app comes as (each is in the manifest's queries). */
enum class LinkApp(val label: String, internal val packages: List<String> = emptyList()) {
    OpenTubeX(
        "OpenTubeX",
        listOf("org.opentubex.app", "org.opentubex.app.nightly", "org.opentubex.app.alpha", "org.opentubex.app.lite", "org.opentubex.app.nightly.lite"),
    ),
    FreeTube("FreeTube", listOf("io.freetubeapp.freetube")),
    /** As every other link: the site's own app or a browser, as Android has it. */
    Usual(""),
}

/** How a link opens: [app] with a tap (null: [LinkApp.Usual]), and the [others] there are for it. */
internal data class LinkWays(val app: LinkApp?, val others: List<LinkApp>)

/** The ways to open [link] where [there] are the apps installed that play it. */
internal fun waysOf(link: VideoLink, there: List<LinkApp>, s: Settings): LinkWays {
    val app = when {
        !link.youTube -> LinkApp.OpenTubeX.takeIf { link.media && s.openTubeXLinks }
        s.youTubeApp == YouTubeApp.Automatic -> there.firstOrNull()
        else -> s.youTubeApp.app
    }?.takeIf { it in there }
    return LinkWays(app, there.filter { it != app } + listOfNotNull(LinkApp.Usual.takeIf { app != null }))
}

private val YouTubeApp.app: LinkApp?
    get() = when (this) {
        YouTubeApp.OpenTubeX -> LinkApp.OpenTubeX
        YouTubeApp.FreeTube -> LinkApp.FreeTube
        YouTubeApp.Automatic, YouTubeApp.Usual -> null
    }

/** OpenTubeX Lite has no yt-dlp: it plays YouTube and nothing else. */
internal fun playsOtherSites(pkg: String): Boolean = pkg in LinkApp.OpenTubeX.packages && !pkg.endsWith(".lite")

private fun installed(context: Context, pkg: String): Boolean = try {
    context.packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0)).enabled
} catch (_: PackageManager.NameNotFoundException) { false }

private val DEFAULT_ONLY get() = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())

/** OpenTubeX's own screen: every one of its packages has it under this name. Its others that take a share save or download it. */
private const val OPENTUBEX_SCREEN = "org.opentubex.app.MainActivity"

/** Those of these apps that are installed, for YouTube, or for the [otherSites] too. */
internal fun linkAppsInstalled(context: Context, otherSites: Boolean = false): List<LinkApp> =
    LinkApp.entries.filter { app -> app.packages.any { (!otherSites || playsOtherSites(it)) && installed(context, it) } }

/**
 * How [link] is handed to this app, or null when it isn't installed or doesn't play it. OpenTubeX takes
 * only a part of the addresses it plays as links (Android then finds no activity for the others), and any
 * of them when it is shared with it. A YouTube link it is shared opens a menu there, so that one is never shared.
 */
private fun LinkApp.intent(context: Context, link: VideoLink): Intent? = packages.firstNotNullOfOrNull { pkg ->
    if (!installed(context, pkg) || !link.youTube && !playsOtherSites(pkg)) return@firstNotNullOfOrNull null
    val view = Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg)
    // Always one screen by its name: where several take it, Android would ask which.
    val screen = context.packageManager.queryIntentActivities(view, DEFAULT_ONLY).firstOrNull()?.activityInfo?.name
    val intent = when {
        screen != null -> view.setClassName(pkg, screen)
        link.youTube -> null
        else -> Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link.url).setClassName(pkg, OPENTUBEX_SCREEN)
            .takeIf { context.packageManager.resolveActivity(it, DEFAULT_ONLY) != null }
    }
    intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

private fun linkWays(context: Context, link: VideoLink, s: Settings): LinkWays =
    waysOf(link, LinkApp.entries.filter { it.intent(context, link) != null }, s)

/** Opens [link] in this app. False when the app didn't take it. */
internal fun LinkApp.open(context: Context, link: VideoLink): Boolean {
    val intent = intent(context, link) ?: return false
    return try { context.startActivity(intent); true }
    catch (_: ActivityNotFoundException) { false }
    catch (_: SecurityException) { false }
}

/** Opens [url] in the app that such links open in, as Settings has it. False when it is to open as every other link. */
internal fun openInLinkApp(context: Context, url: String): Boolean {
    val link = videoLinkOf(url) ?: return false
    return linkWays(context, link, context.container.settings.value).app?.open(context, link) == true
}

/**
 * Whether Android would give [uri] to one of these apps after all, though it is to open the usual way: [picked] for this
 * link, or in Settings. The person can let an app open such links in Android's own settings. Those hold for a link that
 * Settings says nothing of (a post).
 */
internal fun straysToLinkApp(context: Context, uri: Uri, picked: Boolean): Boolean {
    val link = videoLinkOf(uri.toString()) ?: return false
    if (!link.media && !picked) return false
    val taker = context.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE), DEFAULT_ONLY)
    return LinkApp.entries.any { taker?.activityInfo?.packageName in it.packages }
}

/** Goes to the browser, whichever app Android has for the address. */
internal fun Intent.toBrowser() { selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE) }

/** How often this screen came to the front: an app can be installed or removed in between. */
@Composable
internal fun timesResumed(): Int {
    var times by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { times++ }
    return times
}

/** The ways to open [url] now. None but a plain tap for null and for a link that isn't to something to watch. */
@Composable
internal fun rememberLinkWays(url: String?): LinkWays {
    val context = LocalContext.current
    val s by context.container.settings.state.collectAsState()
    val times = timesResumed()
    return remember(url, s.youTubeApp, s.openTubeXLinks, times) {
        url?.let(::videoLinkOf)?.let { linkWays(context, it, s) } ?: LinkWays(null, emptyList())
    }
}

/** What a button that opens a Twitch [channel] outside Matty says. */
@Composable
internal fun twitchWords(channel: String?): String = rememberLinkWays(channel).app?.let { "Open in ${it.label}" } ?: "Open on Twitch"
