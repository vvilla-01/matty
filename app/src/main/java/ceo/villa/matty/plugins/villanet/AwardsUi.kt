package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Composable
import ceo.villa.matty.plugins.PluginHost

/** On [YouScreen]: the reader's awards, which of them show beside their name, and how far each achievement is. */
@Composable
internal fun YouAwardsSection(plugin: VillaNetPlugin, host: PluginHost) {}

/** On a stream's card: who has watched its streamer the longest. */
@Composable
internal fun BiggestFanLine(plugin: VillaNetPlugin, s: VnStream) {}
