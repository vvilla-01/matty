package ceo.villa.matty.ui.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ceo.villa.matty.MainActivity
import ceo.villa.matty.container
import ceo.villa.matty.data.session.SavedServer
import ceo.villa.matty.data.session.SessionStore
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.AskServerUnreads
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.ServerUnreadBadge
import ceo.villa.matty.ui.components.rememberServerName
import ceo.villa.matty.ui.lock.AppLock
import ceo.villa.matty.ui.rememberServerSwitch
import ceo.villa.matty.ui.theme.Matty

/**
 * The saved servers on the You page: what waits on each, a tap to switch, and for each its own
 * menu to rename it or sign out of it, whether or not it is the one on screen.
 */
@Composable
fun ServersCard(nav: Navigator) {
    val repo = LocalRepo.current
    val ctx = LocalContext.current
    val container = ctx.container
    val c = Matty.colors
    val servers by container.sessionStore.servers.collectAsState()
    val serverSwitch = rememberServerSwitch(repo)
    // By id, so a question open over a turned phone still names the right one.
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by rememberSaveable { mutableStateOf<String?>(null) }
    if (servers.size > 1) AskServerUnreads()
    MattyCard(Modifier.fillMaxWidth(), padding = PaddingValues(8.dp)) {
        servers.forEach { s ->
            ServerRow(
                s, active = s.id == repo.server.id,
                onOpen = { if (s.id != repo.server.id) serverSwitch.ask { container.sessions.switchTo(s.id) } },
                onRename = { renaming = s.id }, onSignOut = { leaving = s.id },
            )
        }
        ActionRow(Icons.Outlined.Add, "Add a server") { serverSwitch.ask { nav.push(Route.AddServer) } }
        // Asked first, as from the server's own menu: what is unsent and kept on the phone goes with it.
        ActionRow(Icons.AutoMirrored.Outlined.Logout, "Sign out of ${rememberServerName(repo)}", tint = c.destructive) { leaving = repo.server.id }
    }
    serverSwitch.Question()
    servers.firstOrNull { it.id == renaming }?.let { s ->
        RenameServerDialog(s, onDismiss = { renaming = null }) { name -> container.sessionStore.rename(s.id, name); renaming = null }
    }
    servers.firstOrNull { it.id == leaving }?.let { s ->
        SignOutOfDialog(s, onDismiss = { leaving = null }) {
            leaving = null
            // A notification tap that waits for that server's unlock goes with it.
            (ctx as? MainActivity)?.pendingIntent?.let { pending ->
                val intent = pending.value
                if (intent != null && AppLock.waiting.waitsElsewhere(intent, repo.server.id) && AppLock.waiting.signedOut(intent, s.id)) pending.value = null
            }
            container.sessions.signOutOf(s.id)
        }
    }
}

@Composable
private fun ServerRow(s: SavedServer, active: Boolean, onOpen: () -> Unit, onRename: () -> Unit, onSignOut: () -> Unit) {
    val c = Matty.colors
    var menu by remember { mutableStateOf(false) }
    ActionRow(Icons.Outlined.Dns, s.shownName, "@${s.username} · ${s.url.removePrefix("https://")}", trailing = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (active) Icon(Icons.Outlined.Check, "Active", tint = c.accent) else ServerUnreadBadge(s)
            Box {
                PillIconButton(Icons.Outlined.MoreVert, "More for ${s.shownName}") { menu = true }
                DropdownMenu(menu, { menu = false }, shape = RoundedCornerShape(24.dp), containerColor = c.pill) {
                    DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = c.icon) }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(
                        text = { Text("Sign out", color = c.destructive) }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = c.destructive) },
                        onClick = { menu = false; onSignOut() },
                    )
                }
            }
        }
    }, onClick = onOpen)
}

/** The person's own name for a server, kept on this phone: useful with two servers that call themselves the same. */
@Composable
private fun RenameServerDialog(s: SavedServer, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val c = Matty.colors
    var text by rememberSaveable(s.id) { mutableStateOf(s.shownName) }
    MattyDialog("Rename server", onDismiss = onDismiss, icon = Icons.Outlined.Edit, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = { onSave(text) }) { Text("Save") }
    }) {
        OutlinedTextField(
            text, { text = it.take(SessionStore.MAX_LABEL) }, singleLine = true, label = { Text("Name") }, placeholder = { Text(s.name) }, shape = Matty.FieldShape, modifier = Modifier.fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
        )
        Spacer(Modifier.padding(top = 6.dp))
        Text("Only you see this name, on this phone. Leave it empty for the server's own.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
    }
}

/** What signing out takes from the phone, with the messages nobody but this phone has. */
internal fun signOutWords(unsent: Int): String = "Its messages and notifications are removed from this phone." + when (unsent) {
    0 -> ""
    1 -> " 1 message that isn't sent yet is lost."
    else -> " $unsent messages that aren't sent yet are lost."
}

@Composable
private fun SignOutOfDialog(s: SavedServer, onDismiss: () -> Unit, onSignOut: () -> Unit) {
    val store = LocalContext.current.container.outboxes.let { remember(s.id) { it.of(s.id) } }
    // A server that wasn't opened since the app started has them on the disk only.
    LaunchedEffect(store) { store.open() }
    val unsent by store.items.collectAsState()
    MattyDialog("Sign out of ${s.shownName}?", onDismiss = onDismiss, icon = Icons.AutoMirrored.Outlined.Logout, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = onSignOut) { Text("Sign out", color = Matty.colors.destructive) }
    }) {
        Text(signOutWords(unsent.size), style = MaterialTheme.typography.bodyMedium, color = Matty.colors.textSecondary)
    }
}
