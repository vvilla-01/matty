package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.home.PageColumn
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.theme.Matty

/** The panel's route with this among its arguments is [YouScreen]. */
internal const val YOU_ARG = "you"

/** The value of [YOU_ARG] that opens the page where the reader's bearer token is shown. */
private const val YOU_TOKEN = "token"

/** The value of [YOU_ARG] that opens [ConnectedAccountsScreen]. */
internal const val YOU_ACCOUNTS = "accounts"

/** Opens the reader's own page at their bearer token, which the server made. */
internal fun openToken(host: PluginHost) = host.openPanel(VILLANET_ID, mapOf(YOU_ARG to YOU_TOKEN))

/**
 * The reader's own page of the plugin, as the web panel's You tab: their stream and what is on it, the
 * accounts they connected, the awards they show, and the sounds they added. Each section is in its own
 * feature's file and draws nothing when it has nothing for this reader.
 */
@Composable
internal fun YouScreen(plugin: VillaNetPlugin, host: PluginHost, args: Map<String, String>, onClose: () -> Unit) {
    DisposableEffect(plugin) {
        plugin.setVisible(true)
        onDispose { plugin.setVisible(false) }
    }
    // What the page is about is asked for as it opens, whatever was known.
    LaunchedEffect(plugin) { plugin.refreshMe() }
    // Opened for the token, or it was made from this very page: it is brought into view, once,
    // and not again when the reader comes back from a page over this one.
    var toToken by rememberOnPage("to token") { mutableStateOf(args[YOU_ARG] == YOU_TOKEN) }
    val setUp by plugin.myStream.toToken.collectAsState()
    LaunchedEffect(setUp) { if (setUp && plugin.myStream.takeToToken()) toToken = true }
    // Held up here: its row goes from the list when it is scrolled out of sight.
    val token = rememberTokenCard(plugin)
    PageColumn(Modifier.fillMaxSize().background(Matty.colors.background).semantics { paneTitle = YOU_TITLE }) {
        item(key = "top") { FloatingTopBar(YOU_TITLE, subtitle = plugin.displayName(), onBack = onClose, titleLines = 2) }
        item(key = "stream") { YouSection { YouStreamSection(plugin, host, token, toToken) { toToken = false } } }
        item(key = "whatson") { YouSection { YouWhatsOnSection(plugin, host) } }
        item(key = "accounts") { YouSection { YouAccountsSection(plugin, host) } }
        item(key = "awards") { YouSection { YouAwardsSection(plugin, host) } }
        item(key = "sounds") { YouSection { YouSoundsSection(plugin, host) } }
    }
}

internal const val YOU_TITLE = "Your stream and accounts"

internal const val ACCOUNTS_TITLE = "Connected accounts"

/** The part of [YouScreen] that people look for outside the panel, as a page of its own: it opens from the You tab. */
@Composable
internal fun ConnectedAccountsScreen(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    DisposableEffect(plugin) {
        plugin.setVisible(true)
        onDispose { plugin.setVisible(false) }
    }
    LaunchedEffect(plugin) { plugin.refreshMe() }
    PageColumn(Modifier.fillMaxSize().background(Matty.colors.background).semantics { paneTitle = ACCOUNTS_TITLE }) {
        item(key = "top") { FloatingTopBar(ACCOUNTS_TITLE, subtitle = plugin.displayName(), onBack = onClose, titleLines = 2) }
        item(key = "accounts") { YouSection { YouAccountsSection(plugin, host, alone = true) } }
    }
}

/** On the You tab: the way to [ConnectedAccountsScreen], where this server has any service to connect an account of. */
@Composable
internal fun ConnectedAccountsRow(plugin: VillaNetPlugin, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val accounts by plugin.accounts.collectAsState()
    val me by plugin.me.collectAsState()
    val hint = accountsHint(accounts.takeIf { access?.canWatch == true && meOffered(access?.version) }, me) ?: return
    ActionRow(Icons.Outlined.Link, ACCOUNTS_TITLE, hint) { host.openPanel(VILLANET_ID, mapOf(YOU_ARG to YOU_ACCOUNTS)) }
}

@Composable
private fun YouSection(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
