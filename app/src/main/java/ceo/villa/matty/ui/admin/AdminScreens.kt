package ceo.villa.matty.ui.admin

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.os.PersistableBundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.HowToReg
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import ceo.villa.matty.container
import ceo.villa.matty.data.api.Session
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.User
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FieldHint
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.SwitchRow
import ceo.villa.matty.ui.home.PageColumn
import ceo.villa.matty.ui.lock.SecureWindow
import ceo.villa.matty.ui.profile.lastOnlineWords
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Closes the admin pages as soon as you are no longer a system admin (your role changed elsewhere). */
@Composable
private fun LeaveWhenNotAdmin(nav: Navigator) {
    val me by LocalRepo.current.me.collectAsState()
    val admin = me?.isSystemAdmin
    LaunchedEffect(admin) {
        if (admin != false) return@LaunchedEffect
        val left = withoutAdminPages(nav.stack)
        if (left.size != nav.stack.size) {
            nav.stack.clear()
            nav.stack.addAll(left)
        }
    }
}

/** "Deactivated", beside a name. */
@Composable
private fun DeactivatedTag() {
    Text(AdminWords.DEACTIVATED, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Matty.colors.title,
        modifier = Modifier.padding(start = 6.dp).background(Matty.colors.pill, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp))
}

/**
 * The Admin page, for system admins: what plugins put there (the Matty Plugin card), and People,
 * a search over every account, deactivated ones too, each opening its ManageUser page. The term
 * is the Navigator's [PeopleSearchTerm], so it is still there when a person's page is closed. So
 * are the people found and the list's place, while the search runs again for them.
 */
@Composable
fun AdminScreen(nav: Navigator) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val plugins by LocalContext.current.container.plugins.active.collectAsState()
    LeaveWhenNotAdmin(nav)
    var term by nav.peopleSearch::text
    val kept = rememberOnPage("found") { PeopleFound() }
    var found by kept::people
    var failed by remember { mutableStateOf<String?>(null) }
    // A moment after the last keystroke, and only the latest search counts (a new term cancels the last).
    LaunchedEffect(term) {
        val t = term.trim()
        // Back from a person's page they stay up while they are read again: something may have been done there.
        val again = found != null && kept.term == t
        if (!again) found = null
        failed = null
        if (t.isEmpty()) return@LaunchedEffect
        if (!again) delay(PEOPLE_SEARCH_DELAY_MS)
        try {
            found = peopleShown(repo.client.searchAllUsers(t, PEOPLE_SEARCH_LIMIT))
            kept.term = t
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!again) failed = refusalWords(e) ?: repo.failureText("Couldn't search", e)
        }
    }
    PageColumn(Modifier.fillMaxSize().background(c.background)) {
        item { FloatingTopBar(AdminWords.SERVER_ADMIN, subtitle = repo.siteName, onBack = { nav.pop() }) }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                plugins.forEach { p -> key(p.id) { p.AdminCard(nav) } }
            }
        }
        item { SectionLabel("People", Modifier.padding(start = 16.dp, top = 8.dp)) }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(24.dp)).background(c.pill).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Search, null, tint = c.textSecondary)
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    BasicTextField(term, { term = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text),
                        cursorBrush = SolidColor(c.accent), modifier = Modifier.fillMaxWidth()) { field ->
                        // Inside the field, so a screen reader says what it is for.
                        Box {
                            FieldHint(AdminWords.SEARCH_HINT, term.isEmpty(), lines = 2)
                            field()
                        }
                    }
                }
            }
        }
        val list = found
        val why = failed
        when {
            term.isBlank() -> {}
            why != null -> item { Text(why, color = c.dnd, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
            list == null -> item { CenteredLoading() }
            list.isEmpty() -> item {
                Text("Nobody matches “${term.trim()}”.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
            else -> items(list, key = { it.id }) { u ->
                Row(
                    Modifier.fillMaxWidth().clickable { nav.push(Route.ManageUser(u.id)) }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(repo.client.avatarUrl(u.id, u.lastPictureUpdate), repo.nameOf(u), 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(repo.nameOf(u), style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (u.deleteAt > 0) DeactivatedTag()
                        }
                        Text(listOf("@${u.username}", u.email).filter { it.isNotBlank() && it != "@" }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** A question asked before an action: [run] when it is confirmed. */
private class Ask(val title: String, val body: String, val confirm: String, val destructive: Boolean, val adminNote: String?, val run: () -> Unit)

/**
 * A system admin's page for somebody else's account: their sessions, a password, two-factor,
 * whether they are active, whether they are a system admin, and their teams. Drawn only from the
 * server's answer for them (`GET /users/{id}`), read when the page opens and after every action;
 * never for yourself or a bot. Every action asks first; a refusal is the server's sentence.
 */
@Composable
fun ManageUserScreen(nav: Navigator, userId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val plugins by LocalContext.current.container.plugins.active.collectAsState()
    LeaveWhenNotAdmin(nav)
    val self = userId == repo.myId
    var person by remember(userId) { mutableStateOf<User?>(null) }
    var readFailed by remember(userId) { mutableStateOf<String?>(null) }
    var sessions by remember(userId) { mutableStateOf<List<Session>?>(null) }
    var sessionsFailed by remember(userId) { mutableStateOf<String?>(null) }
    var teams by remember(userId) { mutableStateOf<List<Team>?>(null) }
    var teamsFailed by remember(userId) { mutableStateOf<String?>(null) }
    var reads by remember(userId) { mutableIntStateOf(0) }
    var busy by remember(userId) { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Ask?>(null) }
    var askingPassword by remember { mutableStateOf(false) }
    LaunchedEffect(userId, reads) {
        if (self) return@LaunchedEffect
        val u = try {
            repo.client.user(userId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            readFailed = refusalWords(e) ?: repo.failureText("Couldn't read this account", e)
            return@LaunchedEffect
        }
        person = u
        readFailed = null
        if (u.isBot) return@LaunchedEffect
        try {
            sessions = repo.client.userSessions(userId).sortedByDescending { it.lastActivityAt }
            sessionsFailed = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            sessionsFailed = refusalWords(e) ?: repo.failureText("Couldn't read their sessions", e)
        }
        try {
            teams = repo.client.teamsOf(userId).filter { it.deleteAt == 0L }.sortedBy { it.displayName.lowercase() }
            teamsFailed = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            teamsFailed = refusalWords(e) ?: repo.failureText("Couldn't read their teams", e)
        }
    }

    // On the session's scope, so it finishes even if the page closes; then they are read again.
    fun act(failure: String, block: suspend () -> String) {
        busy = true
        repo.scope.launch {
            val said = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refusalWords(e) ?: repo.failureText(failure, e)
            } finally {
                busy = false
                reads++
            }
            repo.emitNotice(said)
        }
    }

    val u = person
    val whom = manageWhom(userId, repo.myId, u)
    val name = if (u != null) repo.nameOf(u) else ""
    val note = if (u?.isSystemAdmin == true) AdminWords.isAdmin(name) else null
    fun ask(words: Pair<String, String>, confirm: String, destructive: Boolean, run: () -> Unit) {
        asking = Ask(words.first, words.second, confirm, destructive, note, run)
    }

    PageColumn(Modifier.fillMaxSize().background(c.background)) {
        item { FloatingTopBar(if (u != null && whom == ManageWhom.Somebody) name else "Manage", subtitle = repo.siteName, onBack = { nav.pop() }) }
        when (whom) {
            ManageWhom.Yourself -> item { EmptyState(Icons.Outlined.AdminPanelSettings, AdminWords.YOURSELF) }
            ManageWhom.Bot -> item { EmptyState(Icons.Outlined.AdminPanelSettings, AdminWords.BOT) }
            ManageWhom.Unknown -> item {
                val why = readFailed
                if (why == null) CenteredLoading()
                else EmptyState(Icons.Outlined.AdminPanelSettings, why) { PillButton("Try again") { reads++ } }
            }
            ManageWhom.Somebody -> if (u != null) {
                item {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(repo.client.avatarUrl(u.id, u.lastPictureUpdate), name, 64.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleLarge, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("@${u.username}", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                            if (u.email.isNotBlank()) Text(u.email, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                            Text(accountStateLine(u), style = MaterialTheme.typography.bodySmall, color = if (u.deleteAt > 0) c.dnd else c.textTertiary,
                                modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
                // ---- sessions
                item { SectionLabel("Signed in", Modifier.padding(start = 16.dp, top = 8.dp)) }
                val list = sessions
                val sessionsWhy = sessionsFailed
                when {
                    sessionsWhy != null -> item { Text(sessionsWhy, color = c.dnd, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
                    list == null -> item { CenteredLoading() }
                    list.isEmpty() -> item { Text("Not signed in anywhere.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
                    // No keys: a session's id is never kept anywhere, the saved state of a list included.
                    else -> items(list) { s ->
                        val device = sessionDeviceWords(s)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp).clip(Matty.RowShape).background(c.card).padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(device, style = MaterialTheme.typography.bodyLarge, color = c.text)
                                if (s.lastActivityAt > 0) Text("Last active " + lastOnlineWords(s.lastActivityAt, System.currentTimeMillis()).removePrefix("Last online "),
                                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                            }
                            if (sessionSignsOut(s) && s.id.isNotEmpty()) TextButton(enabled = !busy, onClick = {
                                ask(AdminWords.signOutOne(name, device), "Sign out", destructive = true) {
                                    act("Couldn't sign them out") { repo.client.revokeSession(userId, s.id); "$name is signed out of $device." }
                                }
                            }) { Text("Sign out", color = c.destructive) }
                        }
                    }
                }
                item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        PillButton("Sign out everywhere", icon = Icons.AutoMirrored.Outlined.Logout, enabled = !busy) {
                            ask(AdminWords.signOutEverywhere(name), "Sign out everywhere", destructive = true) {
                                act("Couldn't sign them out") { repo.client.revokeAllSessions(userId); "$name is signed out everywhere." }
                            }
                        }
                        Text(AdminWords.TOKENS_STAY, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp, start = 8.dp))
                    }
                }
                // ---- the account
                item { SectionLabel("Account", Modifier.padding(start = 16.dp, top = 8.dp)) }
                item {
                    MattyCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                        if (mayGetPassword(u)) {
                            if (u.email.isNotBlank()) AdminRow(Icons.Outlined.Email, "Send a reset email", u.email, enabled = !busy) {
                                val email = u.email
                                ask(AdminWords.resetEmail(name, email), "Send", destructive = false) {
                                    act("Couldn't send the email") { repo.client.sendPasswordReset(email); "A reset email is on its way to $email." }
                                }
                            }
                            AdminRow(Icons.Outlined.Password, "Set a new password", null, enabled = !busy) { askingPassword = true }
                        }
                        if (u.mfaActive) AdminRow(Icons.Outlined.Security, "Turn off two-factor", null, enabled = !busy) {
                            ask(AdminWords.mfaOff(name), "Turn off", destructive = true) {
                                act("Couldn't turn off two-factor") { repo.client.turnOffMfa(userId); "Two-factor is off for $name." }
                            }
                        }
                        if (u.deleteAt > 0) AdminRow(Icons.Outlined.HowToReg, "Reactivate", null, enabled = !busy) {
                            ask(AdminWords.reactivate(name), "Reactivate", destructive = false) {
                                act("Couldn't reactivate the account") { repo.client.setActive(userId, true); "$name is active again." }
                            }
                        } else AdminRow(Icons.Outlined.PersonOff, "Deactivate", null, destructive = true, enabled = !busy) {
                            ask(AdminWords.deactivate(name), "Deactivate", destructive = true) {
                                act("Couldn't deactivate the account") { repo.client.setActive(userId, false); "$name is deactivated." }
                            }
                        }
                        if (!isGuest(u)) {
                            val admin = u.isSystemAdmin
                            AdminRow(Icons.Outlined.AdminPanelSettings, if (admin) "Remove system admin" else "Make system admin", null, destructive = !admin, enabled = !busy) {
                                ask(if (admin) AdminWords.removeAdmin(name) else AdminWords.makeAdmin(name), if (admin) "Remove" else "Make admin", destructive = true) {
                                    act("Couldn't change their role") {
                                        // Their roles as the server has them now, word by word, never a copy from before.
                                        val fresh = repo.client.user(userId)
                                        repo.client.setRoles(userId, adminRoles(fresh.roles, admin = !admin))
                                        if (admin) "$name is no longer a system admin." else "$name is a system admin."
                                    }
                                }
                            }
                        }
                    }
                }
                // ---- what plugins have to manage about them
                item { Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { plugins.forEach { p -> key(p.id) { p.AdminUserCards(userId, nav) } } } }
                // ---- teams
                item { SectionLabel("Teams", Modifier.padding(start = 16.dp, top = 16.dp)) }
                val theirs = teams
                val teamsWhy = teamsFailed
                when {
                    teamsWhy != null -> item { Text(teamsWhy, color = c.dnd, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
                    theirs == null -> item { CenteredLoading() }
                    theirs.isEmpty() -> item { Text("In no team.", color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) }
                    else -> items(theirs, key = { "team:" + it.id }) { t ->
                        val team = t.displayName.ifBlank { t.name }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp).clip(Matty.RowShape).background(c.card).padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(team, style = MaterialTheme.typography.bodyLarge, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // Its words name the team only to a screen reader: a long name beside itself left no room for the team's own.
                            TextButton(enabled = !busy, modifier = Modifier.semantics { contentDescription = "Remove from $team" }, onClick = {
                                ask(AdminWords.removeFromTeam(name, team), "Remove", destructive = true) {
                                    act("Couldn't remove them from the team") { repo.client.removeFromTeam(t.id, userId); "$name is no longer in $team." }
                                }
                            }) { Text("Remove", color = c.destructive) }
                        }
                    }
                }
            }
        }
    }

    asking?.let { a ->
        MattyDialog(a.title, onDismiss = { asking = null }, icon = Icons.Outlined.AdminPanelSettings, actions = {
            TextButton(onClick = { asking = null }) { Text("Cancel") }
            TextButton(onClick = { asking = null; a.run() }) { Text(a.confirm, color = if (a.destructive) c.destructive else c.accent) }
        }) {
            a.adminNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.title, modifier = Modifier.padding(bottom = 8.dp)) }
            Text(a.body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
    // The window is kept out of screenshots, recordings and the app switcher from the moment the
    // password is asked for until its dialog closes: held here, outside the dialog, so the
    // dialog's own window has it from its first frame.
    if (askingPassword && u != null) {
        val activity = LocalContext.current as? Activity
        DisposableEffect(activity) {
            activity?.let { SecureWindow.hold(it) }
            onDispose { activity?.let { SecureWindow.release(it) } }
        }
        PasswordDialog(name, note, userId, onDone = { askingPassword = false; reads++ }, onClose = { askingPassword = false })
    }
}

/** A row of the Account card; [destructive] ones in the destructive colour. */
@Composable
private fun AdminRow(icon: ImageVector, label: String, hint: String?, destructive: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val c = Matty.colors
    ActionRow(icon, label, hint, tint = if (destructive) c.destructive else c.icon, enabled = enabled, onClick = onClick)
}

/**
 * Set a new password for [name]: typed, or made with Make one (shown, and copied on a tap as
 * sensitive). The text is plain state that is never saved, takes part in no autofill, is sent
 * once and cleared the moment the call returns or the dialog closes. With the switch on (as it
 * starts), they are then signed out everywhere.
 */
@Composable
private fun PasswordDialog(name: String, adminNote: String?, userId: String, onDone: () -> Unit, onClose: () -> Unit) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val ctx = LocalContext.current
    val autofill = LocalAutofillManager.current
    var text by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var signOut by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { autofill?.cancel() } }
    fun close() {
        if (sending) return
        autofill?.cancel(); text = ""
        onClose()
    }
    fun send() {
        val password = text
        if (password.isEmpty() || sending) return
        if (passwordTooLong(password)) { error = AdminWords.PASSWORD_TOO_LONG; return }
        sending = true
        error = null
        val andSignOut = signOut
        repo.scope.launch {
            try {
                val said = setPasswordThenSignOut(repo.client, userId, password, andSignOut) { autofill?.cancel(); text = "" }
                repo.emitNotice(said)
                sending = false
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = refusalWords(e) ?: repo.failureText("Couldn't set the password", e)
            } finally {
                sending = false
            }
        }
    }
    MattyDialog("Set a new password for $name", onDismiss = { close() }, icon = Icons.Outlined.Password, actions = {
        TextButton(onClick = { close() }) { Text("Cancel") }
        TextButton(onClick = { send() }, enabled = text.isNotEmpty() && !sending) { Text("Set password", color = if (text.isNotEmpty() && !sending) c.destructive else c.textTertiary) }
    }) {
        adminNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.title, modifier = Modifier.padding(bottom = 8.dp)) }
        TextField(
            value = text, onValueChange = { text = it; error = null }, singleLine = true, enabled = !sending,
            label = { Text("New password") },
            shape = RoundedCornerShape(28.dp),
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            trailingIcon = {
                IconButton(onClick = { show = !show }) {
                    Icon(if (show) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (show) "Hide password" else "Show password", tint = c.textSecondary)
                }
            },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = c.card, unfocusedContainerColor = c.card, disabledContainerColor = c.card,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
                cursorColor = c.accent, focusedTextColor = c.title, unfocusedTextColor = c.title,
                focusedLabelColor = c.textSecondary, unfocusedLabelColor = c.textSecondary,
            ),
            // Somebody else's password, not the admin's own: no password manager fills or saves it.
            modifier = Modifier.semantics { contentDataType = ContentDataType.None }.fillMaxWidth().heightIn(min = 56.dp),
        )
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !sending, onClick = { text = makePassword(repo.config.value); show = true; error = null }) { Text("Make one") }
            if (text.isNotEmpty()) TextButton(enabled = !sending, onClick = {
                val clip = ClipData.newPlainText("", text).apply {
                    description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                }
                ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip)
            }) { Text("Copy") }
        }
        SwitchRow("Also sign them out everywhere", null, signOut) { if (!sending) signOut = it }
        error?.let { Text(it, color = c.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
    }
}
