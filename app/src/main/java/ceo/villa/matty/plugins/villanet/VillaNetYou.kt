package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.home.PageColumn
import ceo.villa.matty.ui.theme.Matty

/** The panel's route with this among its arguments is [YouScreen]. */
internal const val YOU_ARG = "you"

/**
 * The reader's own page of the plugin, as the web panel's You tab: their stream and what is on it, the
 * accounts they connected, the awards they show, and the sounds they added. Each section is in its own
 * feature's file and draws nothing when it has nothing for this reader.
 */
@Composable
internal fun YouScreen(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    DisposableEffect(plugin) {
        plugin.setVisible(true)
        onDispose { plugin.setVisible(false) }
    }
    // What the page is about is asked for as it opens, whatever was known.
    LaunchedEffect(plugin) { plugin.refreshMe() }
    PageColumn(Modifier.fillMaxSize().background(Matty.colors.background).semantics { paneTitle = YOU_TITLE }) {
        item(key = "top") { FloatingTopBar(YOU_TITLE, subtitle = plugin.displayName(), onBack = onClose, titleLines = 2) }
        item(key = "stream") { YouSection { YouStreamSection(plugin, host) } }
        item(key = "whatson") { YouSection { YouWhatsOnSection(plugin, host) } }
        item(key = "accounts") { YouSection { YouAccountsSection(plugin, host) } }
        item(key = "awards") { YouSection { YouAwardsSection(plugin, host) } }
        item(key = "sounds") { YouSection { YouSoundsSection(plugin, host) } }
    }
}

internal const val YOU_TITLE = "Your stream and accounts"

@Composable
private fun YouSection(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
