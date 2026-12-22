package ceo.villa.matty.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.api.TeamInvite
import ceo.villa.matty.data.api.listedTeams
import ceo.villa.matty.data.api.invitedTeam
import ceo.villa.matty.data.net.TransportPolicy
import ceo.villa.matty.data.repo.attempt
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MoreRow
import ceo.villa.matty.ui.components.PagedLoad
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val TEAM_PAGE = 60

/** The last part of an invitation's address on a Mattermost server. */
private const val INVITE_PATH = "/signup_user_complete"

/**
 * The invitation in an address of this server ([site], the address it is used at), null when it is
 * something else: another page, or another server's.
 */
internal fun inviteInLink(link: String, site: HttpUrl): TeamInvite? {
    val url = link.trim().toHttpUrlOrNull() ?: return null
    if (!TransportPolicy.sameOrigin(url, site)) return null
    if (url.encodedPath.trimEnd('/') != site.encodedPath.trimEnd('/') + INVITE_PATH) return null
    url.queryParameter("t")?.trim()?.takeIf { it.isNotEmpty() }?.let { return TeamInvite.Token(it) }
    return url.queryParameter("id")?.trim()?.takeIf { InviteCode.matches(it) }?.let { TeamInvite.Id(it) }
}

private val InviteCode = Regex("[a-z0-9]{26}")

/** What was pasted into the invitation field: the invitation in it, or what is wrong with it. */
internal sealed interface PastedInvite {
    data class Fits(val invite: TeamInvite) : PastedInvite
    data class Wrong(val why: String) : PastedInvite
}

/** Reads [text]: a whole invitation link, with or without its https, or the bare code out of one. */
internal fun pastedInvite(text: String, site: HttpUrl): PastedInvite {
    val t = text.trim()
    if (InviteCode.matches(t)) return PastedInvite.Fits(TeamInvite.Id(t))
    val link = if ("://" in t) t else "${site.scheme}://$t"
    inviteInLink(link, site)?.let { return PastedInvite.Fits(it) }
    val url = link.toHttpUrlOrNull()
    return PastedInvite.Wrong(
        if (url != null && url.host != site.host && url.encodedPath.trimEnd('/').endsWith(INVITE_PATH)) "This invitation is for ${url.host}, another server. Add that server first."
        else "This isn't an invitation link of this server.",
    )
}

/** The teams the reader can join by themselves, and a place for an invitation to one that isn't listed ([link]: one that was tapped). */
@Composable
fun TeamsScreen(nav: Navigator, link: String = "") {
    val repo = LocalRepo.current
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    val mine by repo.teams.collectAsState()
    val teams = remember { PagedLoad<Team>(TEAM_PAGE) { it.id } }
    var tries by remember { mutableIntStateOf(0) }
    var joining by remember { mutableStateOf<String?>(null) }
    val why = { e: Throwable -> repo.failureText("Couldn't load the teams", e) }
    LaunchedEffect(tries) { teams.first(why) { page -> repo.client.listedTeams(page, TEAM_PAGE) } }
    // Closes on the channel list of the team, as picking it in the rail does.
    fun arrive() { nav.stack.clear(); nav.teamJoined() }
    PageColumn(Modifier.fillMaxSize().background(c.background)) {
        item { FloatingTopBar("Teams", subtitle = repo.siteName, onBack = { nav.pop() }) }
        item {
            InviteCard(link, repo.client.origin, enabled = joining == null,
                teamOf = { invite -> runCatchingCancellable { repo.client.invitedTeam(invite) }.getOrNull()?.let { it.displayName.ifBlank { it.name } } },
                join = { invite -> repo.attempt("Couldn't join the team") { repo.joinTeam(invite) }.also { if (it == null) arrive() } })
        }
        item { SectionLabel("Teams on this server", Modifier.padding(start = 16.dp, top = 8.dp)) }
        val list = teams.items
        val failed = teams.failed
        when {
            failed != null -> item { LoadFailed(Icons.Outlined.Groups, failed) { tries++ } }
            list == null -> item { CenteredLoading() }
            else -> {
                val held = mine.mapTo(HashSet()) { it.id }
                val shown = list.filter { it.deleteAt == 0L }
                if (shown.all { it.id in held } && !teams.more) item {
                    EmptyState(Icons.Outlined.Groups, "No other teams to join", "Teams you need an invitation for aren't listed here.")
                }
                items(shown, key = { it.id }) { t ->
                    TeamRow(t, joined = t.id in held, busy = joining == t.id, enabled = joining == null) {
                        if (t.id in held) { repo.selectTeam(t.id); arrive() } else {
                            joining = t.id
                            scope.launch {
                                val done = repo.runAction("Couldn't join the team") { repo.joinTeam(t.id) }
                                joining = null
                                if (done != null) arrive()
                            }
                        }
                    }
                }
                if (teams.more) item(key = "more") { MoreRow(teams) { teams.next(why) { page -> repo.client.listedTeams(page, TEAM_PAGE) } } }
            }
        }
    }
}

@Composable
private fun TeamRow(t: Team, joined: Boolean, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Matty.colors
    val name = t.displayName.ifBlank { t.name }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))) { TeamIcon(t) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (t.description.isNotBlank()) Text(t.description, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        PillButton(if (joined) "Open" else "Join", Modifier.semantics { contentDescription = if (joined) "Open $name" else "Join $name" },
            primary = !joined, enabled = enabled || busy, loading = busy, height = 40.dp, onClick = onClick)
    }
}

/**
 * Joins with an invitation: its link, pasted or tapped. [teamOf] names the team it is for, where
 * the server says so, before anything is joined; [join] gives back why it couldn't, null when it did.
 */
@Composable
private fun InviteCard(link: String, site: HttpUrl, enabled: Boolean, teamOf: suspend (TeamInvite.Id) -> String?, join: suspend (TeamInvite) -> String?) {
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    // Not in the saved state: an invitation lets whoever has it in, so it isn't written down anywhere.
    var typed by remember(link) { mutableStateOf(link) }
    var wrong by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var team by remember { mutableStateOf<String?>(null) }
    val code = (pastedInvite(typed, site) as? PastedInvite.Fits)?.invite as? TeamInvite.Id
    LaunchedEffect(code) {
        team = null
        if (code != null) team = teamOf(code)
    }
    fun send() {
        if (typed.isBlank() || busy || !enabled) return
        when (val read = pastedInvite(typed, site)) {
            is PastedInvite.Wrong -> wrong = read.why
            is PastedInvite.Fits -> {
                busy = true
                wrong = null
                scope.launch { try { wrong = join(read.invite) } finally { busy = false } }
            }
        }
    }
    MattyCard(Modifier.padding(16.dp).fillMaxWidth()) {
        SectionLabel("Join with an invitation")
        OutlinedTextField(
            typed, { typed = it; wrong = null }, label = { Text("Invitation link") }, singleLine = true, enabled = !busy, isError = wrong != null, shape = Matty.FieldShape,
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { send() }),
            modifier = Modifier.fillMaxWidth(),
        )
        wrong?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.destructive, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) }
        team?.let { Text("An invitation to $it", style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) }
        Spacer(Modifier.height(10.dp))
        PillButton("Join", primary = true, enabled = enabled && typed.isNotBlank(), loading = busy, onClick = ::send)
    }
}
