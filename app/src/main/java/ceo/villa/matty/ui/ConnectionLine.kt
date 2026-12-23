package ceo.villa.matty.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.container
import ceo.villa.matty.data.net.ConnectionLost
import ceo.villa.matty.ui.theme.Matty

/** What there is to say of the live connection, null most of the time (see [ConnectionLost]). */
@Composable
fun connectionLostNow(): ConnectionLost? {
    val lost by LocalContext.current.container.sessions.connectionLost.collectAsState()
    return lost
}

/**
 * The room a list keeps at its far end for [ConnectionLine], so that its last row can be scrolled
 * clear of it: it eases in and out. With large text the line may take two rows.
 */
@Composable
fun connectionLineRoom(shown: Boolean): Dp {
    val density = LocalDensity.current
    val tall = with(density) { 24.dp + 20.sp.toDp() * (if (fontScale > 1.3f) 2 else 1) }
    val room by animateDpAsState(if (shown) tall else 0.dp, spring(stiffness = Spring.StiffnessMediumLow), label = "connectionRoom")
    return room
}

/**
 * A quiet line that says the live connection has been away for a while, floating like the typing
 * line: under a conversation's top pills, where the list runs on behind it, or above the tab pill
 * where that shows. It lies at the end of the list the reader is not at, so nothing moves when it
 * comes or goes. Not on other pages: a stream or a picture in full has the whole screen. Where
 * the server is on a local network Matty may not reach yet, it says so, and a tap asks for that.
 *
 * [shown]: whether this place is the one in view. A tap tries again at once, unless the phone has no
 * network. A screen reader hears it once, whichever places show it meanwhile ([SaidOnce]).
 */
@Composable
fun ConnectionLine(shown: Boolean, modifier: Modifier = Modifier) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val network = LocalContext.current.container.localNetwork
    val lost = connectionLostNow()
    val me = remember { Any() }
    val aloud = remember(lost, shown) { lineSaid.by(lost, me, shown) }
    // On its way out it keeps the words it had.
    var last by remember { mutableStateOf(lost) }
    SideEffect { if (lost != null) last = lost }
    AnimatedVisibility(shown && lost != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        val now = lost ?: last ?: return@AnimatedVisibility
        val tap = when (now) {
            ConnectionLost.Offline -> null
            ConnectionLost.Reconnecting -> "Try again"
            ConnectionLost.NotAllowed -> "Allow"
        }
        FlowRow(
            Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(18.dp)).background(c.pill)
                // Solid, so a tap on it never reaches what lies behind.
                .pointerInput(Unit) {}
                .semantics(mergeDescendants = true) { if (aloud) liveRegion = LiveRegionMode.Polite }
                .then(if (tap != null) Modifier.clickable(role = Role.Button, onClick = { if (now == ConnectionLost.NotAllowed) network.ask() else repo.socket.kick() }) else Modifier)
                .heightIn(min = 36.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            Text(now.words, style = MaterialTheme.typography.labelLarge, color = c.textSecondary, maxLines = 1)
            if (tap != null) Text(tap, style = MaterialTheme.typography.labelLarge, color = c.link, maxLines = 1)
        }
    }
}

/**
 * Which of the places showing a line has it read aloud: the first one, until it goes from there or
 * says something else. Going from the chat to the channel list and back, or into a thread, doesn't
 * have it read again.
 */
internal class SaidOnce {
    private var words: Any? = null
    private var reader: Any? = null

    /** Whether [who] has [says] read aloud. A place that isn't [shown] never does, but tells here that there is nothing to say any more. */
    fun by(says: Any?, who: Any, shown: Boolean): Boolean {
        if (says == null) { words = null; reader = null; return false }
        if (!shown) { if (reader === who) reader = null; return false }
        if (says != words) { words = says; reader = who }
        return reader === who
    }
}

private val lineSaid = SaidOnce()
