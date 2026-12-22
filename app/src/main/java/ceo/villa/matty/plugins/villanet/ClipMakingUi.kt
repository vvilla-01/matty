package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Composable
import ceo.villa.matty.plugins.PluginHost

/** The scissors among the playing stream's controls ([overPicture]: on the full-screen picture); nothing while it can't be clipped. */
@Composable
internal fun ClipButton(plugin: VillaNetPlugin, s: VnStream, overPicture: Boolean = false) {}

/** In the live feed: the ends of streams that have stopped and can still be clipped. */
@Composable
internal fun ClipTailsSection(plugin: VillaNetPlugin, snap: VnSnapshot) {}

/** The clip editor, over whatever is on screen while a clip is being made. */
@Composable
internal fun ClipMakingOverlay(plugin: VillaNetPlugin, host: PluginHost) {}
