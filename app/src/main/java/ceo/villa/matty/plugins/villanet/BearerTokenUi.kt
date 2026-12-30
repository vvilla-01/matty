package ceo.villa.matty.plugins.villanet

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.lock.SecureWindow
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What was pressed about the token, while the server is asked for it. */
internal enum class TokenPress { Show, Copy, New }

/**
 * The reader's bearer token on [YouScreen]: what was pressed about it, and the token itself while it can
 * be read. The open page has it ([rememberTokenCard]), above its rows: a row scrolled out of sight takes
 * nothing with it that is on its way, and leaving the page ends all of it, but for a new token
 * ([MyStreamFeature.token]).
 *
 * The token is a password. It is asked for only when a button that says so is pressed, held here alone,
 * and only for as long as it can be read ([hide]).
 */
@Stable
internal class TokenCard(
    private val scope: CoroutineScope,
    private val ask: suspend (renew: Boolean) -> TokenAnswer,
    private val toClipboard: (String) -> Unit,
    private val seen: () -> Unit,
    private val inFront: () -> Boolean,
) {
    var token by mutableStateOf<String?>(null)
        private set
    var press by mutableStateOf<TokenPress?>(null)
        private set
    var trouble by mutableStateOf<String?>(null)
        private set
    var copied by mutableStateOf(false)
        private set
    /** The token came while nobody could read it, and was dropped: one more press shows it. */
    var missed by mutableStateOf(false)
        private set
    /** That there is a new token, said here for as long as the page is open: the server says so only until it has answered with it. */
    var news by mutableStateOf<String?>(null)
        private set

    private var onScreen = false

    /** The token can be seen where it stands on the page ([on]), or no longer. */
    fun drawn(on: Boolean) { onScreen = on; if (!on) hide() }

    fun hide() { token = null }

    fun told(words: String) { news = words }

    fun copyForgotten() { copied = false }

    fun show() { if (token != null) hide() else start(TokenPress.Show) }

    fun copy() { token?.let { trouble = null; took(it) } ?: start(TokenPress.Copy) }

    fun renew() = start(TokenPress.New)

    private fun start(what: TokenPress) {
        if (press != null) return
        press = what
        trouble = null
        copied = false
        missed = false
        // The one that can be read is about to be worth nothing.
        if (what == TokenPress.New) hide()
        scope.launch {
            when (val answer = ask(what == TokenPress.New)) {
                is TokenAnswer.Refused -> trouble = answer.words
                is TokenAnswer.Here -> came(what, answer)
            }
            press = null
        }
    }

    private fun came(what: TokenPress, answer: TokenAnswer.Here) {
        if (answer.replaced) news = TOKEN_REPLACED
        when {
            what == TokenPress.Copy -> took(answer.token)
            // Matty has left the front meanwhile, or the row the screen.
            !onScreen || !inFront() -> missed = true
            else -> {
                token = answer.token
                // The one they asked for themselves is before them.
                if (what == TokenPress.New) news = null
                seen()
            }
        }
    }

    private fun took(token: String) {
        toClipboard(token)
        copied = true
        seen()
    }
}

/**
 * The [TokenCard] of the page this is called on, for as long as the page is open and the token is of the
 * same link. The token goes after [TOKEN_SHOWN_MS] and when Matty leaves the front, is never saved with
 * the page, and no screenshot or recording can be made while it can be read.
 */
@Composable
internal fun rememberTokenCard(plugin: VillaNetPlugin): TokenCard {
    val mine = plugin.myStream
    val access by plugin.access.collectAsState()
    val unseen by mine.unseen.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val card = remember(plugin, tokenMadeHere(access)) {
        TokenCard(
            scope, ask = { mine.token(renew = it) }, toClipboard = { copySecret(context, it) }, seen = mine::tokenSeen,
            inFront = { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
        )
    }
    val news = tokenNews(access, unseen)
    LaunchedEffect(card, news) { if (news != null) card.told(news) }
    // One that can be read as the server says so is the old one, which is not to be read or copied any more.
    val old = tokenReplaced(access)
    LaunchedEffect(card, old) { if (old) card.hide() }
    KeepSecret(card)
    return card
}

@Composable
private fun KeepSecret(card: TokenCard) {
    val activity = LocalActivity.current
    LaunchedEffect(card, card.token) { if (card.token != null) { delay(TOKEN_SHOWN_MS); card.hide() } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { card.hide() }
    if (card.token != null && activity != null) DisposableEffect(activity) {
        SecureWindow.hold(activity)
        onDispose { SecureWindow.release(activity) }
    }
}

/**
 * A row of [YouScreen], for a reader whose bearer token the server made: the address to stream to, the
 * token behind dots, and a new one in its place. A copy of the token is marked as a secret.
 *
 * [toToken]: the page was opened for it, so it is brought into view, and [onThere] says it is there.
 */
@Composable
internal fun BearerToken(plugin: VillaNetPlugin, card: TokenCard, access: VnAccess, toToken: Boolean, onThere: () -> Unit) {
    val unseen by plugin.myStream.unseen.collectAsState()
    // Asked for from this page before it was left and opened again: it is still being made.
    val renewing by plugin.myStream.renewing.collectAsState()
    var asking by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    DisposableEffect(card) { onDispose { card.drawn(false) } }
    LaunchedEffect(card, card.copied) { if (card.copied) { delay(COPIED_MS); card.copyForgotten() } }

    (tokenNews(access, unseen) ?: card.news)?.let { NoticeCard(Icons.Outlined.Key, it, action = null) {} }

    val into = remember { BringIntoViewRequester() }
    LaunchedEffect(toToken) { if (toToken) { withFrameNanos {}; into.bringIntoView(); onThere() } }
    MattyCard(Modifier.fillMaxWidth().bringIntoViewRequester(into), padding = RowsPadding) {
        BearerTokenBody(
            whipShown(access), card.token, card.press ?: TokenPress.New.takeIf { renewing }, card.copied, card.trouble, card.missed,
            // The row goes on far below the token, with the clips of the stream: that it is on screen does not say that the token is.
            Modifier.onVisibilityChanged(minFractionVisible = 0.25f, callback = card::drawn),
            onAddress = { clipboard.setText(AnnotatedString(it)) }, onShow = card::show, onCopy = card::copy, onNew = { asking = true },
        )
    }
    if (asking) ConfirmDialog(NEW_TOKEN_TITLE, NEW_TOKEN_BODY, NEW_TOKEN, Icons.Outlined.Key, destructive = false, onDismiss = { asking = false }) {
        asking = false
        card.renew()
    }
}

/**
 * [address]: where to stream to, null when the server's admin has set none. [token]: null while it stands
 * behind dots. [missed]: it came and could not be read, so there is a word on how to see it. [tokenAt]:
 * of the place where either stands.
 */
@Composable
internal fun BearerTokenBody(
    address: String?, token: String?, press: TokenPress?, copied: Boolean, trouble: String?, missed: Boolean, tokenAt: Modifier,
    onAddress: (String) -> Unit, onShow: () -> Unit, onCopy: () -> Unit, onNew: () -> Unit,
) {
    val c = Matty.colors
    val small = MaterialTheme.typography.labelMedium
    // In as far as the row under it, as the card with the stream's title has it.
    Column(Modifier.padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 6.dp)) {
        if (address != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Stream to", style = small, color = c.textSecondary)
                    Text(address, style = MaterialTheme.typography.bodyMedium, color = c.text)
                }
                // Android shows its own word that it was copied.
                PillIconButton(Icons.Outlined.ContentCopy, "Copy the address") { onAddress(address) }
            }
            Spacer(Modifier.height(8.dp))
        }
        Text("Bearer token", style = small, color = c.textSecondary)
        val fixed = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)
        Box(tokenAt) {
            if (token == null) Text(DOTS, style = fixed, color = c.text, modifier = Modifier.semantics { contentDescription = "Hidden" })
            else SecretSelection { Text(token, style = fixed, color = c.text) }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (token == null) "Show" else "Hide", enabled = press == null || press == TokenPress.Show, loading = press == TokenPress.Show, onClick = onShow)
            PillButton(if (copied) "Copied" else "Copy", enabled = press == null || press == TokenPress.Copy, loading = press == TokenPress.Copy, onClick = onCopy)
        }
        if (trouble != null || missed) Text(
            trouble ?: TOKEN_MISSED, style = MaterialTheme.typography.bodySmall, color = if (trouble != null) c.error else c.text,
            modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(tokenHint(address != null), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 10.dp))
    }
    ActionRow(Icons.Outlined.Autorenew, NEW_TOKEN, if (press == TokenPress.New) "Working…" else null, enabled = press == null, onClick = onNew)
}

/** [secret] on the clipboard, marked so that Android shows dots for it and keyboards leave it out of what they remember. */
private fun copySecret(context: Context, secret: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", secret).also(::markSecret))
}

private fun markSecret(clip: ClipData) {
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
}

/** [content] can be selected, and what is copied from there by Android's own menu is marked as [copySecret] marks it. */
@Composable
private fun SecretSelection(content: @Composable () -> Unit) {
    val clipboard = LocalClipboard.current
    val marking = remember(clipboard) {
        object : Clipboard by clipboard {
            override suspend fun setClipEntry(clipEntry: ClipEntry?) = clipboard.setClipEntry(clipEntry?.also { markSecret(it.clipData) })
        }
    }
    CompositionLocalProvider(LocalClipboard provides marking) { SelectionContainer { content() } }
}

private const val DOTS = "••••••••••••"

/** How long the button says that the token was copied. */
private const val COPIED_MS = 2_500L
