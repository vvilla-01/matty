package ceo.villa.matty.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import ceo.villa.matty.AppContainer
import ceo.villa.matty.container
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.plugins.Ongoing
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.theme.Matty

/**
 * What leaving [from] for another server ends, for the question asked first; null when nothing
 * goes on there. One server is live at a time, so its voice channel and its stream go with it.
 */
internal fun switchWarning(on: Ongoing?, from: String): String? = when {
    on == null || (!on.voice && !on.watching) -> null
    on.voice && on.watching -> "You're in a voice channel and watching a stream on $from. Both end when you switch to another server."
    on.voice -> "You're in a voice channel on $from. You leave it when you switch to another server."
    else -> "You're watching a stream on $from. It stops when you switch to another server."
}

/** A switch to another server that asks first when it would end a call or a stream. Draw [Question] where it is used. */
@Stable
class ServerSwitch(private val c: AppContainer, private val repo: ChatRepository) {
    private class Asked(val words: String, val go: () -> Unit, val stay: () -> Unit)
    private var asked by mutableStateOf<Asked?>(null)

    /** Does [go] at once when nothing would end, else once the person says yes; [stay] when they say no. */
    fun ask(stay: () -> Unit = {}, go: () -> Unit) {
        val on = c.plugins.active.value.mapNotNull { it.ongoing() }.reduceOrNull { a, b -> Ongoing(a.voice || b.voice, a.watching || b.watching) }
        val words = switchWarning(on, repo.siteName)
        if (words == null) go() else asked = Asked(words, go, stay)
    }

    @Composable
    fun Question() {
        val a = asked ?: return
        fun no() { asked = null; a.stay() }
        MattyDialog("Switch servers?", onDismiss = { no() }, icon = Icons.Outlined.SwapHoriz, actions = {
            TextButton(onClick = { no() }) { Text("Stay here") }
            TextButton(onClick = { asked = null; a.go() }) { Text("Switch") }
        }) {
            Text(a.words, style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary)
        }
    }
}

@Composable
fun rememberServerSwitch(repo: ChatRepository): ServerSwitch {
    val c = LocalContext.current.container
    return remember(repo) { ServerSwitch(c, repo) }
}
