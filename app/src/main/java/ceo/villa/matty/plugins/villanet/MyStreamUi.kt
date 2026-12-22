package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Composable
import ceo.villa.matty.plugins.PluginHost

/** On [YouScreen]: the reader's stream, its title, what others may do with clips of it, linking and unlinking. */
@Composable
internal fun YouStreamSection(plugin: VillaNetPlugin, host: PluginHost) {}

/** On [YouScreen]: the Twitch, Steam and Hytale accounts the reader connected. */
@Composable
internal fun YouAccountsSection(plugin: VillaNetPlugin, host: PluginHost) {}

/** At the top of the live feed: what the reader should know of their own stream just now. */
@Composable
internal fun MyStreamNotices(plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot) {}

/** Under the player when the stream playing is the reader's own. */
@Composable
internal fun MyStreamControls(plugin: VillaNetPlugin, host: PluginHost, s: VnStream) {}
