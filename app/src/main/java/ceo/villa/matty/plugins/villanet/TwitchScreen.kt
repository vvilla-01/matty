package ceo.villa.matty.plugins.villanet

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.DontMemoize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import ceo.villa.matty.data.net.toWebUrlOrNull
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.TakesWholeScreen
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.openInLinkApp
import ceo.villa.matty.ui.straysToLinkApp
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.toBrowser
import ceo.villa.matty.ui.twitchWords
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/*
 * A Twitch live watched inside Matty (Matty Plugin 4.6.0, while the server's admin has "Play
 * Twitch streams inside Matty" on): a screen of the panel's route, with a top bar and a WebView
 * that loads a page of the plugin's on this app's own server, which frames Twitch's official
 * player. Without the switch, or with an older plugin, Twitch opens outside ([openOutside]).
 */

/** The panel's argument that opens the Twitch screen for a channel (its Twitch login) in place of the panel. */
internal const val TWITCH_ARG = "twitch"

/** The channel's name, for the screen's top bar. */
internal const val TWITCH_NAME_ARG = "twitchName"

/** The first plugin version that serves the page Twitch's player is framed in. */
const val TWITCH_IN_APP_SINCE = "4.6.0"

/** What the screen says when the page could not be had, with the server's sentence after it when it gave one. */
internal const val TWITCH_FAILED = "Couldn't start the player"

private val TWITCH_LOGIN = Regex("^[a-z0-9_]{1,25}$")

/** Whether [login] is a Twitch login as the plugin checks them: the only kind that goes into an address. */
fun isTwitchLogin(login: String): Boolean = TWITCH_LOGIN.matches(login)

/** The channel's page on Twitch, or null for something that is not a login. */
fun twitchChannelUrl(login: String): String? = if (isTwitchLogin(login)) "https://www.twitch.tv/$login" else null

/** Whether a Twitch live plays inside Matty: the snapshot says the admin's switch is on, and the plugin is 4.6.0 or newer. */
fun twitchInApp(snap: VnSnapshot?, version: String?): Boolean =
    snap?.twitchEmbed == true && !version.isNullOrBlank() && !olderThan(version, TWITCH_IN_APP_SINCE)

/**
 * Whether a tap on a Twitch live plays it inside Matty for this reader: [twitchInApp], and the
 * reader may watch here (linked or let in). The server refuses the page to anybody else, so for
 * them Twitch opens outside.
 */
fun twitchInAppFor(snap: VnSnapshot?, access: VnAccess?): Boolean =
    access?.canWatch == true && twitchInApp(snap, access.version)

/**
 * Whether the server's refusal of the player's page means Twitch is to open outside instead: it
 * does not play Twitch inside Matty now (409: the switch is off, or its Site URL cannot frame
 * Twitch), or this reader may not watch here (403 `locked` or `watch_only`).
 */
internal fun twitchRefusalGoesOutside(e: Throwable): Boolean =
    e is VillaNetException && (e.status == 409 || (e.status == 403 && (e.code == "locked" || e.code == "watch_only")))

/** Whether the Twitch screen is the route on top, the only time closing it pops (it may be on its way out already). */
internal fun twitchOnTop(top: Route?): Boolean = top == null || (top as? Route.Plugin)?.args?.containsKey(TWITCH_ARG) == true

/**
 * What the Twitch screen holds outside Compose, so that every way out stops it at once, whatever
 * Compose's clock is doing (it stops while Matty is minimised, and an exit animation with it): the
 * player [V], the full-screen view the player asked for, and whether voice was told a stream
 * plays. Each is let go once: the full-screen view first, then the player, then voice.
 */
internal class TwitchHold<V : Any>(
    private val destroy: (V) -> Unit,
    private val streamOn: () -> Unit,
    private val streamOff: () -> Unit,
) {
    private var player: V? = null
    private var leaveFull: (() -> Unit)? = null
    private var streaming = false

    /** Whether the player's full-screen view is up: Back ends it before anything else. */
    var fullShown by mutableStateOf(false)
        private set

    /** A stream is about to play: voice is told, once. */
    fun started() {
        if (streaming) return
        streaming = true
        streamOn()
    }

    /** [view] is the player now. */
    fun playerIn(view: V) {
        player = view
        started()
    }

    /** The player's full-screen view is up; [leave] takes it down and tells the player. */
    fun fullIn(leave: () -> Unit) {
        endFull()
        leaveFull = leave
        fullShown = true
    }

    /** Ends the full-screen view, if one is up. */
    fun endFull() {
        val leave = leaveFull ?: return
        leaveFull = null
        fullShown = false
        leave()
    }

    /** [view] leaves the screen (its renderer died, or it is released): it goes, unless it went already. */
    fun playerOut(view: V) {
        if (player === view) stop()
    }

    /**
     * The player asks to show [full] over everything: any view up before comes down first; then it
     * goes over the whole [window] with the system bars aside, until [endFull]. Coming down, it
     * leaves the window, the bars come back unless the screen is [sideways] (the player fills it
     * then), and the player is told once ([hidden]). With no window, the player is told at once.
     */
    fun <F : Any> showFull(full: F, window: TwitchWindow<F>?, sideways: () -> Boolean, hidden: () -> Unit) {
        endFull()
        if (window == null) { hidden(); return }
        window.cover(full)
        fullIn {
            window.uncover(full)
            if (!sideways()) window.showBars()
            hidden()
        }
        window.hideBars()
    }

    /** Everything goes: the full-screen view, the player, and voice gets the audio back. */
    fun stop() {
        endFull()
        player?.let { player = null; destroy(it) }
        if (streaming) {
            streaming = false
            streamOff()
        }
    }
}

/** The window the player's full-screen view [F] goes on ([TwitchHold.showFull]). */
internal interface TwitchWindow<F> {
    /** Puts [full] over the whole window. */
    fun cover(full: F)
    /** Takes [full] off the window. */
    fun uncover(full: F)
    fun hideBars()
    fun showBars()
}

/** [activity]'s window as a [TwitchWindow]; null without one. */
private fun twitchWindow(activity: Activity?): TwitchWindow<View>? {
    val window = activity?.window ?: return null
    val decor = window.decorView as? ViewGroup ?: return null
    val bars = WindowCompat.getInsetsController(window, decor)
    return object : TwitchWindow<View> {
        override fun cover(full: View) {
            full.setBackgroundColor(android.graphics.Color.BLACK)
            decor.addView(full, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        override fun uncover(full: View) {
            runCatching { (full.parent as? ViewGroup)?.removeView(full) }
        }

        override fun hideBars() {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }

        override fun showBars() = bars.show(WindowInsetsCompat.Type.systemBars())
    }
}

/**
 * Whether Twitch may open outside Matty now, in place of the player: only while Matty is in
 * front ([state] at least STARTED). An answer that lands after Matty went to the background only
 * closes the screen.
 */
internal fun twitchGoesOutsideNow(state: Lifecycle.State): Boolean = state.isAtLeast(Lifecycle.State.STARTED)

/** Only for reading the path the server gave: never asked. */
private val SOMEWHERE = "https://somewhere.invalid/".toHttpUrl()

/**
 * The page to load for [answer], on [base] (the plugin's base on this app's own server, its
 * subpath kept): only when the host the page names to Twitch is this app's own server's (Twitch
 * plays only for the host of the page that frames it), and the answer is the player's route with a
 * ticket. Only the ticket is taken from it. Null otherwise, and Twitch then opens outside.
 */
internal fun twitchPlayerAddress(base: HttpUrl, answer: VnTwitchWatch): HttpUrl? {
    if (!answer.parent.equals(base.host, ignoreCase = true)) return null
    val given = SOMEWHERE.resolve(answer.url.trim()) ?: return null
    if (given.host != SOMEWHERE.host || given.encodedPath != "/plugins/$VILLANET_ID/api/v1/twitch/player") return null
    val t = given.queryParameter("t")?.takeIf { it.isNotEmpty() } ?: return null
    return base.newBuilder().addPathSegments("api/v1/twitch/player").addQueryParameter("t", t).build()
}

/** What becomes of a navigation in the player's WebView. */
enum class TwitchNav { Stay, Outside, Drop }

/**
 * A navigation to [target] from the player's [page]: inside the player's own frame, or the page
 * itself, it stays; any other page leaves through Android when it is https, as a link in a message
 * does, and goes nowhere otherwise (app schemes, intent:, market:, plain http).
 */
internal fun twitchNavigation(target: String, page: String, mainFrame: Boolean): TwitchNav {
    val to = target.toWebUrlOrNull()
    return when {
        !mainFrame -> TwitchNav.Stay
        to != null && to == page.toWebUrlOrNull() -> TwitchNav.Stay
        to?.isHttps == true -> TwitchNav.Outside
        else -> TwitchNav.Drop
    }
}

/**
 * Opens [url] (https only) outside Matty: in OpenTubeX where Settings has it take such links, else
 * with a view intent, so the Twitch app takes a Twitch address when it is installed; a Custom Tab
 * only when nothing else can. [toTwitch]: a way out of Twitch's own player, which leads to Twitch.
 */
internal fun openOutside(context: Context, url: String, toTwitch: Boolean = false) {
    if (url.toWebUrlOrNull()?.isHttps != true || !toTwitch && openInLinkApp(context, url)) return
    val uri = Uri.parse(url)
    val newTask = context !is Activity
    val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    if (newTask) view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val strays = straysToLinkApp(context, uri, picked = toTwitch)
    if (!strays) try { context.startActivity(view); return } catch (_: ActivityNotFoundException) {}
    runCatching {
        CustomTabsIntent.Builder().setShowTitle(true).build()
            .apply { if (newTask) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (strays) intent.toBrowser() }
            .launchUrl(context, uri)
    }
}

/**
 * The Twitch screen: back, the channel's name and "Open on Twitch" (or in OpenTubeX) over the player; sideways, the
 * player alone fills the screen. Opening it stops the plugin's own stream and tells voice a stream
 * is starting; it goes when Matty is minimised, and its WebView, with its sound, goes with it.
 */
@Composable
internal fun TwitchScreen(plugin: VillaNetPlugin, host: PluginHost, login: String, name: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val pop by rememberUpdatedState(onClose)
    val hold = remember {
        TwitchHold<WebView>(
            destroy = { it.destroyPlayer() },
            streamOn = { plugin.voice.streamStarting() },
            streamOff = { plugin.voice.streamStopped() },
        )
    }
    // Leaving ends the player's full screen at once, and pops only while this screen is on top.
    val close = @DontMemoize {
        hold.endFull()
        if (twitchOnTop((host as? Navigator)?.top)) pop()
    }
    val channel = twitchChannelUrl(login)
    // Each WebView asks for its page afresh (a ticket lasts two minutes): Try again counts one more.
    var tries by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf<String?>(null) }
    var trouble by remember { mutableStateOf<String?>(null) }
    var stopped by remember { mutableStateOf(false) }

    // A stream beside a call, as every stream: on the speaker the microphone is muted. The
    // plugin's own stream stops, so two never play at once.
    DisposableEffect(Unit) {
        plugin.stop()
        hold.started()
        onDispose { hold.stop() }
    }
    // Minimised, it closes: nothing would show it playing, or stop it. The player stops here and
    // not with the pop: Compose's clock stops with Matty, so the screen's exit would wait for its return.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                hold.stop()
                stopped = true
                close()
            }
        }
        lifecycle.addObserver(watch)
        onDispose { lifecycle.removeObserver(watch) }
    }
    // Where the server does not play it here, Twitch opens outside instead, while Matty is in front.
    val leave = @DontMemoize { url: String ->
        if (twitchGoesOutsideNow(lifecycle.currentState)) openOutside(context, url)
        close()
    }
    LaunchedEffect(tries) {
        page = null
        trouble = null
        stopped = false
        if (channel == null) { close(); return@LaunchedEffect }
        val version = plugin.access.value?.version.orEmpty()
        if (version.isNotBlank() && olderThan(version, TWITCH_IN_APP_SINCE)) { leave(channel); return@LaunchedEffect }
        try {
            val at = plugin.twitchPage(login)
            if (at == null) leave(channel) else page = at.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Where the server does not play it here, Twitch opens outside, as for an older plugin.
            if (twitchRefusalGoesOutside(e)) leave(channel)
            else trouble = plugin.repo?.failureText(TWITCH_FAILED, e) ?: TWITCH_FAILED
        }
    }

    val conf = LocalConfiguration.current
    val sideways = conf.screenWidthDp > conf.screenHeightDp
    // Sideways, the player fills the screen: the system bars step aside (a swipe brings them back),
    // and so does the server's system-wide notification.
    if (sideways) TakesWholeScreen()
    val activity = context as? Activity
    DisposableEffect(sideways) {
        val bars = activity?.window?.let { w -> WindowCompat.getInsetsController(w, w.decorView) }
        if (sideways) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        // The player's full screen keeps them aside until it ends.
        onDispose { if (sideways && !hold.fullShown) bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    // If the page asks for full screen, its view goes over the whole window, the system bars
    // aside, until the page leaves full screen, Back, closing, a dead renderer or Matty minimised.
    val sidewaysNow by rememberUpdatedState(sideways)
    val showFull = @DontMemoize { full: View, callback: WebChromeClient.CustomViewCallback ->
        hold.showFull(full, twitchWindow(activity), { sidewaysNow }) { callback.onCustomViewHidden() }
    }
    BackHandler(enabled = hold.fullShown) { hold.endFull() }
    // The screen stays on while the player is there.
    val view = LocalView.current
    val playing = page != null && !stopped
    DisposableEffect(playing) {
        view.keepScreenOn = playing
        onDispose { view.keepScreenOn = false }
    }

    val c = Matty.colors
    Column(Modifier.fillMaxSize().background(if (sideways) Color.Black else c.background)) {
        if (!sideways) FloatingTopBar(name.ifBlank { login }, onBack = { close() }) {
            if (channel != null) PillButton(twitchWords(channel), icon = Icons.AutoMirrored.Outlined.OpenInNew) { openOutside(context, channel) }
        }
        // Nothing is drawn over the player.
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black).then(if (sideways) Modifier else Modifier.navigationBarsPadding())) {
            val at = page
            val why = trouble
            when {
                stopped -> TwitchTrouble("The player stopped.") { tries++ }
                why != null -> TwitchTrouble(why) { tries++ }
                at == null -> CenteredLoading(Modifier.align(Alignment.Center))
                else -> key(tries) { TwitchPlayer(at, hold, onFull = showFull, onOutside = { openOutside(context, it, toTwitch = true) }, onGone = { stopped = true }) }
            }
        }
    }
}

@Composable
private fun TwitchTrouble(words: String, onAgain: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Matty.colors.background), contentAlignment = Alignment.Center) {
        EmptyState(Icons.Outlined.LiveTv, words, modifier = Modifier.padding(top = 8.dp)) {
            PillButton("Try again", primary = true, onClick = onAgain)
        }
    }
}

/**
 * The WebView: what Twitch's player needs (JavaScript, DOM storage, its cookies, for this WebView
 * only) and nothing else (no files, no content, no mixed content, no JavaScript interface, no
 * windows of its own). Every way out of [page] leaves through Android or nowhere
 * ([twitchNavigation]). If the page asks for full screen, its view goes over the whole window
 * ([onFull]). Its renderer dying takes only the player ([onGone]); [hold] destroys it once, when it
 * leaves the screen or Matty is minimised, and its sound stops then.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TwitchPlayer(
    page: String,
    hold: TwitchHold<WebView>,
    onFull: (View, WebChromeClient.CustomViewCallback) -> Unit,
    onOutside: (String) -> Unit,
    onGone: () -> Unit,
) {
    val full by rememberUpdatedState(onFull)
    val outside by rememberUpdatedState(onOutside)
    val gone by rememberUpdatedState(onGone)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                // It fills the space it is given. Without its own layout params it would be
                // WRAP_CONTENT, and a WebView then lays the page out 0 px high.
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                // Its state is never kept: a ticket lasts two minutes, and a new WebView asks again.
                isSaveEnabled = false
                setBackgroundColor(android.graphics.Color.BLACK)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setGeolocationEnabled(false)
                settings.safeBrowsingEnabled = true
                // The page's own viewport is honoured: the page sets its width and scale to the window,
                // laying itself out larger and scaled down where the window is smaller than Twitch's
                // player (400 by 300), so nothing here fits it again.
                settings.useWideViewPort = true
                // It was opened with a tap: it plays without another.
                settings.mediaPlaybackRequiresUserGesture = false
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url.toString()
                        return when (twitchNavigation(target, page, request.isForMainFrame)) {
                            TwitchNav.Stay -> false
                            TwitchNav.Outside -> { outside(target); true }
                            TwitchNav.Drop -> true
                        }
                    }

                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                        handler.cancel()
                    }

                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        // Handled: the player leaves (and this WebView is destroyed with it); Matty stays.
                        hold.playerOut(view)
                        gone()
                        return true
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback) = full(view, callback)

                    override fun onHideCustomView() = hold.endFull()

                    // The page's dialogs stay unshown, as without a chrome client: nothing is drawn over the player.
                    override fun onJsAlert(view: WebView, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }

                    override fun onJsConfirm(view: WebView, url: String?, message: String?, result: JsResult): Boolean { result.cancel(); return true }

                    override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean { result.cancel(); return true }
                }
                hold.playerIn(this)
                loadUrl(page)
            }
        },
        onRelease = { hold.playerOut(it) },
    )
}

/** Takes the WebView out and destroys it: what it plays stops, and the files it cached go. */
private fun WebView.destroyPlayer() {
    runCatching { stopLoading() }
    runCatching { onPause() }
    runCatching { (parent as? ViewGroup)?.removeView(this) }
    runCatching { clearCache(true) }
    runCatching { destroy() }
}
