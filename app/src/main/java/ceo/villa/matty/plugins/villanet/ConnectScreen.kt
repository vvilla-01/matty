package ceo.villa.matty.plugins.villanet

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import ceo.villa.matty.BuildConfig
import ceo.villa.matty.data.api.ServerError
import ceo.villa.matty.data.net.NetErrors
import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.chat.siteOf
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.lock.SecureWindow
import ceo.villa.matty.ui.login.wipeWebSession
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import okhttp3.HttpUrl
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/*
 * Connecting a Twitch, Steam or Hytale account inside Matty: a screen of the panel's route that
 * says what connecting shows, opens the service's own sign-in page in a WebView, and catches the
 * address that page ends at without loading it. The server finishes from there ([AccountSignIn]).
 */

/** The panel's argument that opens this screen in place of the panel, with the service's [SignInService.id]. */
internal const val CONNECT_ARG = "connect"

/** Whether this screen is the route on top, the only time it closes itself (it may be on its way out already). */
internal fun connectOnTop(top: Route?): Boolean = top == null || (top as? Route.Plugin)?.args?.containsKey(CONNECT_ARG) == true

/** A developer's own server, which may stand in for a service: debug builds only. */
private fun devServer(url: HttpUrl): Boolean = BuildConfig.DEBUG && TransportPolicy.isDevHost(url.host)

/** What [AccountSignIn] asks, of the server it began with and no other. */
private class PluginSignIn(private val plugin: VillaNetPlugin, private val service: SignInService, private val server: HttpUrl) : SignInAsks {
    private var asked: VillaNetApi? = null

    override suspend fun begin(): VnAppConnect {
        val a = plugin.asking?.takeIf { TransportPolicy.sameOrigin(it.base, server) } ?: throw IOException("Not attached")
        asked = a
        return a.appConnect(service)
    }

    override suspend fun finish(query: String): String {
        val a = asked?.takeIf { plugin.api === it } ?: throw IOException("Not attached")
        val answer = a.appFinish(service, query)
        plugin.refreshMe()
        plugin.resync()
        return answer.account?.shown.orEmpty()
    }

    override suspend fun connectedNow(): HeldNow? = if (plugin.refreshMe()) HeldNow(connectedAs(plugin.me.value, service)) else null

    // The page already says that nothing is connected: the server's sentence is said by itself.
    override fun words(e: Throwable): String =
        (e as? ServerError)?.serverMessage ?: plugin.repo?.failureText("Couldn't connect ${service.title}", e) ?: VillaNetApi.notAnswering(plugin.shownName)

    override fun refused(e: Throwable): Boolean = signInRefused(e)

    override fun tell(words: String) { plugin.repo?.emitNotice(words) }
}

@Composable
internal fun ConnectScreen(plugin: VillaNetPlugin, host: PluginHost, service: SignInService, onClose: () -> Unit) {
    val signIn = remember(plugin, service) {
        val server = host.repo.client.origin
        AccountSignIn(
            service, PluginSignIn(plugin, service, server), host.repo.scope, server,
            clock = SystemClock::elapsedRealtime, devHost = ::devServer, allowed = TransportPolicy::isAllowed,
        )
    }
    DisposableEffect(signIn) { onDispose { signIn.leave() } }
    val pop by rememberUpdatedState(onClose)
    val close = remember(host) { { if (connectOnTop((host as? Navigator)?.top)) pop() } }
    val phase = signIn.phase
    val me by plugin.me.collectAsState()
    // Connected already, or after all: nothing to do here.
    val settled = connectSettled(phase, connectedAs(me, service) != null)
    LaunchedEffect(settled) { if (settled) close() }
    LaunchedEffect(phase) {
        // Phones sleep through a delay: what is left is asked of the clock each time.
        if (phase is SignInPhase.Window) while (!signIn.expire()) delay(signIn.left())
        if (phase == SignInPhase.Done) close()
    }
    var pageHost by remember(phase) { mutableStateOf((phase as? SignInPhase.Window)?.url?.let(::shownHost).orEmpty()) }
    // Back closes the service's page first, so what became of the sign-in is said.
    BackHandler(enabled = phase is SignInPhase.Window) { signIn.closed() }
    val title = "Connect ${service.title}"
    Column(Modifier.fillMaxSize().background(Matty.colors.background).semantics { paneTitle = title }) {
        // There is no address bar: whose page it is stands here.
        FloatingTopBar(title, subtitle = if (phase is SignInPhase.Window) pageHost else plugin.displayName(), hostUnder = phase is SignInPhase.Window, onBack = {
            if (phase is SignInPhase.Window) signIn.closed() else close()
        })
        if (phase is SignInPhase.Window) {
            KeepOutOfCaptures()
            key(phase) {
                SignInPage(
                    service, phase, Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding(),
                    onHost = { pageHost = it }, onCaught = signIn::caught, onFailed = signIn::failed, onSay = host.repo::emitNotice,
                )
            }
        } else ConnectBody(service, phase, plugin.displayName(), onBegin = signIn::begin, onClose = close, modifier = Modifier.weight(1f))
    }
}

/** A password is typed here, as on Matty's own sign-in screen: no screenshots, recordings or casts of it. */
@Composable
internal fun KeepOutOfCaptures() {
    val activity = LocalContext.current as? Activity ?: return
    DisposableEffect(activity) {
        SecureWindow.hold(activity)
        onDispose { SecureWindow.release(activity) }
    }
}

/** Everything but the service's page: what connecting means, the waits, and how it ended. */
@Composable
internal fun ConnectBody(service: SignInService, phase: SignInPhase, name: String, onBegin: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val c = Matty.colors
    Box(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (phase == SignInPhase.Finishing || phase == SignInPhase.Done) {
                CenteredLoading(Modifier.padding(top = 48.dp))
                Text(
                    "Finishing with ${service.title}…", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.align(Alignment.CenterHorizontally).semantics { liveRegion = LiveRegionMode.Polite },
                )
                return@Column
            }
            val over = phase as? SignInPhase.Over
            if (over != null) MattyCard(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(if (over.unsure) "No answer" else "${service.title} is not connected", style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.semantics { heading() })
                Text(over.words, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
                if (over.hint.isNotEmpty()) Text(over.hint, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
            } else MattyCard(Modifier.fillMaxWidth()) {
                Text("Connect your ${service.title} account?", style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.semantics { heading() })
                (connectWords(service, name) + windowWords(service)).forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(top = 10.dp))
                }
            }
            if (over?.again != false) PillButton(
                if (over != null) "Start again" else "Continue on ${service.title}", primary = true, loading = phase == SignInPhase.Asking,
                modifier = Modifier.fillMaxWidth(), height = 56.dp, onClick = onBegin,
            )
            PillButton(if (over != null) "Close" else "Cancel", modifier = Modifier.fillMaxWidth(), height = 56.dp, onClick = onClose)
        }
    }
}

/** The host of [url] for the top bar, in the letters it is asked for with, so a look-alike shows as one. */
private fun shownHost(url: String): String = siteOf(url).orEmpty()

/**
 * The service's own page. It has what a sign-in page needs (JavaScript, storage, cookies) and
 * nothing else: no JavaScript bridge, no files, no content, nothing unencrypted, no windows of its
 * own, and no downloads. It begins with no cookies, and everything it kept goes with it.
 *
 * The address the sign-in ends at is caught in two places, since neither sees every way there: a
 * redirect or a link asks [WebViewClient.shouldOverrideUrlLoading], and a first load that didn't
 * asks [WebViewClient.shouldInterceptRequest], on another thread. Loaded, it would be spent on the
 * server with nothing connected; if the page still starts there, that is what is said.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SignInPage(
    service: SignInService, at: SignInPhase.Window, modifier: Modifier,
    onHost: (String) -> Unit, onCaught: (String) -> Unit, onFailed: (String) -> Unit, onSay: (String) -> Unit,
) {
    val shownAt by rememberUpdatedState(onHost)
    val answer by rememberUpdatedState(onCaught)
    val fail by rememberUpdatedState(onFailed)
    val say by rememberUpdatedState(onSay)
    var loading by remember { mutableStateOf(true) }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    // Without its own layout params it would be WRAP_CONTENT, and lay the page out 0 px high.
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    // Nothing of a sign-in goes into the screen's saved state.
                    isSaveEnabled = false
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.setSupportMultipleWindows(false)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setGeolocationEnabled(false)
                    settings.safeBrowsingEnabled = true
                    val cookies = CookieManager.getInstance()
                    cookies.setAcceptThirdPartyCookies(this, service.framesNeedCookies)
                    val main = Handler(Looper.getMainLooper())
                    val caught = AtomicBoolean(false)
                    // The page the window is on its way to, for telling its own certificate from a picture's.
                    var heading = at.url
                    var arrived = false
                    // Whether there is a page to stay on when the next one can't be opened.
                    var anything = false
                    fun catch(query: String) { if (caught.compareAndSet(false, true)) main.post { answer(query) } }
                    fun giveUp(words: String) { if (!caught.get()) fail(words) }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val target = request.url.toString()
                            if (caught.get()) return true
                            return when (signInStep(target, at.finishAt, request.isForMainFrame, TransportPolicy::isAllowed)) {
                                SignInStep.Go -> { if (request.isForMainFrame) { heading = target; arrived = false }; false }
                                SignInStep.Finish -> { catch(signInAnswer(target, at.finishAt).orEmpty()); true }
                                SignInStep.Unsafe -> {
                                    if (anything) say(UNENCRYPTED) else giveUp(UNENCRYPTED)
                                    true
                                }
                                SignInStep.Drop -> true
                            }
                        }

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            if (!request.isForMainFrame) return null
                            val query = signInAnswer(request.url.toString(), at.finishAt) ?: return null
                            catch(query)
                            // An empty page in its place: the address is never asked for.
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }

                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            if (caught.get()) return
                            if (signInAnswer(url, at.finishAt) != null) {
                                view.stopLoading()
                                return giveUp("Matty couldn't take ${service.title}'s answer, so nothing was connected. Start again.")
                            }
                            arrived = true
                            loading = true
                            shownAt(shownHost(url))
                        }

                        override fun onPageCommitVisible(view: WebView, url: String) { anything = true; loading = false }

                        override fun onPageFinished(view: WebView, url: String) { loading = false }

                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                            handler.cancel()
                            // Only the page itself ends the sign-in: a picture on it may go without.
                            if (!arrived || error.url == heading) giveUp(NetErrors.UNTRUSTED_CERT)
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) giveUp("Couldn't open ${service.title}'s page. Check your connection and start again.")
                        }

                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            giveUp("${service.title}'s page stopped working. Start again.")
                            return true
                        }
                    }
                    // Cookies another page left behind go first: this sign-in begins as nobody.
                    WebStorage.getInstance().deleteAllData()
                    tag = LIVE
                    cookies.removeAllCookies {
                        if (tag == LIVE) {
                            oweWebWipe(context, true)
                            loadUrl(at.url)
                        }
                    }
                }
            },
            onRelease = {
                it.tag = null
                (it.parent as? ViewGroup)?.removeView(it)
                val app = it.context.applicationContext
                wipeWebSession(it)
                // Said once the cookies are really gone. (In turn: one opened meanwhile owes again after this.)
                CookieManager.getInstance().apply { removeAllCookies { flush(); oweWebWipe(app, false) } }
            },
        )
        if (loading) CenteredLoading(Modifier.align(Alignment.Center))
    }
}

/**
 * Matty stopped with the page still open can't clear what the page kept. The clean-up of the web
 * views as Matty starts (AppContainer.migrate) then does it: [owed] from when a page opens until
 * everything it kept is gone.
 */
private fun oweWebWipe(context: Context, owed: Boolean) {
    context.getSharedPreferences("matty_migrations", Context.MODE_PRIVATE).edit().putBoolean("webview_wiped_v1", !owed).apply()
}

private const val UNENCRYPTED = "Matty blocked an unencrypted page during the sign-in."

/** On the WebView until it is let go: cookies may be cleared only after that, and it then loads nothing. */
private const val LIVE = "live"
