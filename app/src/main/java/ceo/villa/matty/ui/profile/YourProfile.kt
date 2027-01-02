package ceo.villa.matty.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import ceo.villa.matty.container
import ceo.villa.matty.data.api.User
import ceo.villa.matty.data.api.oneLineName
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SavingSheet
import ceo.villa.matty.ui.components.sheetVerticalScroll
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch

/** What nicknames do: both Matty apps show them first. Mattermost's own apps go by the server's choice (its TeammateNameDisplay), which may leave them out. */
internal fun nicknameHint(nameDisplay: String?): String = when (nameDisplay) {
    "username", "full_name" -> "This is what people see in chats in the Matty apps. In the browser this server shows ${if (nameDisplay == "username") "usernames" else "full names"}."
    else -> "This is what people see in chat. Leave it empty to use your full name."
}

/** Your names under the one that heads the page ([shown], the one people see): your username, your nickname and your full name. */
internal fun otherNames(u: User, shown: String): String =
    (listOf("@${u.username}") + listOf(oneLineName(u.nickname), oneLineName(u.fullName)).filter { it.isNotEmpty() && it != shown }.distinct()).joinToString(" · ")

/** What a sheet on Your profile changes. */
private enum class ProfileWords { Name, About }

/**
 * Your profile: who you are as others see it, where a tap on any part changes it (the banner, the
 * picture, your name, the line about you), and under it what plugins add (VillaNET: your look).
 * Each change is saved by itself, so the page has nothing to save and nothing to lose.
 */
@Composable
fun YourProfileScreen(nav: Navigator) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val me by repo.me.collectAsState()
    val statuses by repo.statuses.collectAsState()
    val avatarVersion by repo.avatarVersion.collectAsState()
    val plugins by LocalContext.current.container.plugins.active.collectAsState()
    val pickAvatar = rememberAvatarPicker()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var changing by remember { mutableStateOf<ProfileWords?>(null) }
    val u = me ?: return
    Column(
        Modifier.fillMaxSize().background(c.background).verticalScroll(rememberScrollState()).navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FloatingTopBar("Your profile", onBack = { nav.pop() })
        // No wider than the You page and the profile sheet, so the band is theirs too.
        Column(Modifier.widthIn(max = BottomSheetDefaults.SheetMaxWidth).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)) {
            Column(Modifier.clip(Matty.CardShape).background(c.card).padding(bottom = 8.dp)) {
                ProfileBand(u.id, nav, plugins, inView = nav.top == Route.EditProfile && lifecycle.isAtLeast(Lifecycle.State.STARTED)) { top ->
                    Box(Modifier.padding(start = 16.dp, top = top)) {
                        Box(Modifier.background(c.card, CircleShape).circleClick(50.dp, "Change picture", pickAvatar).padding(6.dp)) {
                            Avatar(repo.client.avatarUrl(u.id, maxOf(u.lastPictureUpdate, avatarVersion)), repo.nameOf(u), 88.dp, status = statuses[u.id] ?: "online", ringColor = c.card)
                        }
                        CameraBadge(Modifier.align(Alignment.TopEnd).padding(top = 4.dp), onClick = pickAvatar)
                    }
                }
                // Why the last change to your banner failed, when it did.
                Box(Modifier.padding(horizontal = 16.dp)) { plugins.forEach { p -> androidx.compose.runtime.key(p.id) { p.ProfileBannerNote(u.id, nav) } } }
                TapToChange("Change your name", { changing = ProfileWords.Name }) {
                    Column(Modifier.weight(1f)) {
                        Text(repo.nameOf(u), style = MaterialTheme.typography.headlineSmall, color = c.title, fontWeight = FontWeight.SemiBold)
                        Text(otherNames(u, repo.nameOf(u)), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                    }
                }
                TapToChange("Change the line about you", { changing = ProfileWords.About }) {
                    Text(u.position.ifBlank { "Add a line about you" }, color = if (u.position.isBlank()) c.textSecondary else c.text,
                        style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
            }
            plugins.forEach { p -> androidx.compose.runtime.key(p.id) { p.YourProfile(nav) } }
        }
    }
    when (changing) {
        ProfileWords.Name -> NameSheet(u) { changing = null }
        ProfileWords.About -> AboutSheet(u) { changing = null }
        null -> {}
    }
    // After the page, as on the You page, which leaves it to this one while it is open: not while it slides away.
    if (Route.EditProfile in nav.stack) ProfileOvers(u.id, nav, plugins)
}

/** A part of your profile that a tap changes: what it is now, and a pencil after it. */
@Composable
private fun TapToChange(label: String, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(Matty.RowShape).clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        Spacer(Modifier.width(12.dp))
        Icon(Icons.Outlined.Edit, null, tint = Matty.colors.textSecondary, modifier = Modifier.size(18.dp))
    }
}

/** Your nickname and your full name. */
@Composable
private fun NameSheet(u: User, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val config by repo.config.collectAsState()
    val nick = rememberTyped(u.nickname)
    val first = rememberTyped(u.firstName)
    val last = rememberTyped(u.lastName)
    val changed = nick.words != u.nickname || first.words != u.firstName || last.words != u.lastName
    WordsSheet("Your name", changed, onDismiss, save = { repo.updateProfile(firstName = first.words, lastName = last.words, nickname = nick.words) }) { focus, send ->
        Field(nick, "Nickname", 64, Modifier.fillMaxWidth().focusRequester(focus))
        Text(nicknameHint(config["TeammateNameDisplay"]), color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(first, "First name", 64, Modifier.weight(1f))
            Field(last, "Last name", 64, Modifier.weight(1f), onDone = send)
        }
    }
}

/** The line about you. */
@Composable
private fun AboutSheet(u: User, onDismiss: () -> Unit) {
    val repo = LocalRepo.current
    val about = rememberTyped(u.position)
    WordsSheet("About you", about.words != u.position, onDismiss, save = { repo.updateProfile(position = about.words) }) { focus, _ ->
        Field(about, "A line about you", 128, Modifier.fillMaxWidth().focusRequester(focus), lines = 4)
    }
}

/**
 * What is typed in a field, from [now] with the cursor after it. Outside the sheet, whose window
 * (and all in it) a density change builds afresh. Not kept past the process, which this page isn't
 * either: words found again days later would open their sheet by themselves.
 */
@Composable
private fun rememberTyped(now: String): MutableState<TextFieldValue> = remember { mutableStateOf(TextFieldValue(now, TextRange(now.length))) }

private val MutableState<TextFieldValue>.words: String get() = value.text.trim()

/** One field of a [WordsSheet], for at most [max] characters: on to the next one from the keyboard, or [onDone] from the last. */
@Composable
private fun Field(typed: MutableState<TextFieldValue>, label: String, max: Int, modifier: Modifier, lines: Int = 1, onDone: (() -> Unit)? = null) {
    val c = Matty.colors
    OutlinedTextField(
        typed.value, { typed.value = it.copy(text = it.text.take(max)) }, label = { Text(label) }, singleLine = lines == 1, maxLines = lines, shape = Matty.FieldShape,
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
        keyboardOptions = KeyboardOptions(
            capitalization = if (lines == 1) KeyboardCapitalization.Words else KeyboardCapitalization.Sentences,
            imeAction = if (lines > 1) ImeAction.Default else if (onDone != null) ImeAction.Done else ImeAction.Next,
        ),
        keyboardActions = KeyboardActions(onDone = onDone?.let { { it() } }),
        modifier = modifier,
    )
}

/**
 * A sheet that changes some words of your profile: its [title], the fields, and Save. All of it
 * scrolls, so a field shows over the keyboard on a phone on its side too. It closes once the
 * server has taken them; a refusal is said in it, with what was typed still there.
 */
@Composable
private fun WordsSheet(title: String, changed: Boolean, onDismiss: () -> Unit, save: suspend () -> Unit, fields: @Composable ColumnScope.(focus: FocusRequester, send: () -> Unit) -> Unit) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var busy by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    val failure = "Couldn't save your profile"
    val send: () -> Unit = {
        if (changed && !busy) {
            busy = true
            refused = null
            scope.launch {
                val taken = repo.runAction(failure) {
                    try {
                        save()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        refused = repo.failureText(failure, e)
                        throw e
                    }
                } != null
                // It goes even if something stops it on its way down.
                if (taken) try { sheet.hide() } finally { onDismiss() } else busy = false
            }
        }
    }
    SavingSheet(held = busy, sheet, onDismiss) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Column(Modifier.fillMaxWidth().sheetVerticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = c.title, modifier = Modifier.padding(start = 4.dp, bottom = 12.dp).semantics { heading() })
            fields(focus, send)
            refused?.let {
                Text(it, color = c.destructive, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
            }
            Spacer(Modifier.height(16.dp))
            PillButton("Save", primary = true, enabled = changed, loading = busy, height = 52.dp, modifier = Modifier.fillMaxWidth(), onClick = send)
        }
    }
}
