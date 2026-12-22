package ceo.villa.matty.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.theme.Matty

/**
 * The app's notices ("Shared to #general", "Couldn't vote: …"), drawn at the foot of the app. A
 * window over the app hides them there, dimmed or altogether, so one that has something to tell
 * draws them itself with [NoticesHere], and the app's own place leaves them to it meanwhile. One
 * still showing when that window closes goes on at the foot of the app.
 */
class Notices {
    val state = SnackbarHostState()

    /** How many windows over the app draw them now. */
    internal var windows by mutableIntStateOf(0)
}

val LocalNotices = staticCompositionLocalOf<Notices?> { null }

@Composable
internal fun NoticeHost(notices: Notices, modifier: Modifier = Modifier) = SnackbarHost(notices.state, modifier) { data ->
    Snackbar(data, shape = RoundedCornerShape(20.dp), containerColor = Matty.colors.selected, contentColor = Matty.colors.title)
}

/** The app's notices in the window this is drawn in, for as long as it's there. */
@Composable
fun NoticesHere(modifier: Modifier = Modifier) {
    val notices = LocalNotices.current ?: return
    DisposableEffect(notices) {
        notices.windows++
        onDispose { notices.windows-- }
    }
    NoticeHost(notices, modifier)
}
