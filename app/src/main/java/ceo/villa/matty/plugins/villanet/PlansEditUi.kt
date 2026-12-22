package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Composable
import ceo.villa.matty.plugins.PluginHost

/** On the reader's own stream: what is on (a movie, a series, a game), and a way to say it. */
@Composable
internal fun WhatsOnSection(plugin: VillaNetPlugin, host: PluginHost, s: VnStream) {}

/** On a profile: the streams they have planned. */
@Composable
internal fun ProfilePlans(plugin: VillaNetPlugin, userId: String, host: PluginHost) {}

/** The plan editor and a title's details, over whatever is on screen while one is open. */
@Composable
internal fun PlansOverlay(plugin: VillaNetPlugin, host: PluginHost) {}
