package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.RowsSheet
import ceo.villa.matty.ui.components.SearchBox
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.rememberLinkWays
import ceo.villa.matty.ui.rememberListOnPage
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.theme.Matty

/**
 * Who has connected a Twitch, Steam or Hytale account, one service at a time, and who may not. All
 * of it works while a service is switched off, so that a connection can always be taken away.
 * [first]: the service it opens with.
 */
@Composable
internal fun AccountsPage(plugin: VillaNetPlugin, host: PluginHost, first: SignInService, onClose: () -> Unit) {
    var shown by rememberOnPage("service") { mutableStateOf(first.id) }
    val service = SignInService.of(shown) ?: SignInService.Twitch
    key(service) { ServicePage(plugin, host, service, onService = { shown = it.id }, onClose = onClose) }
}

@Composable
private fun ServicePage(plugin: VillaNetPlugin, host: PluginHost, service: SignInService, onService: (SignInService) -> Unit, onClose: () -> Unit) {
    val work = rememberWork(plugin, host)
    val read = rememberRead<VnConnections>(plugin, "accounts ${service.id}")
    val refreshes = remember { Refreshes() }
    KeepRead(plugin, host.repo, read, work, refreshes, "Couldn't read the ${service.title} accounts") { it.connections(service) }

    var query by rememberQuery("query ${service.id}")
    var chosen by remember { mutableStateOf<VnConnectedPerson?>(null) }
    var blocked by remember { mutableStateOf<VnConnectBlocked?>(null) }
    var asking by remember { mutableStateOf<Asking?>(null) }

    ModerationPage(
        ModerationTopic.Accounts.title, plugin.displayName(), Icons.Outlined.Link, read, refreshes, onClose,
        above = {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SignInService.entries.forEach { s -> ChipPill(s.title, selected = s == service, role = Role.Tab) { onService(s) } }
            }
        },
        list = rememberListOnPage("list ${service.id}"),
    ) { d ->
        if (d.problem.isNotBlank()) item(key = "problem") { PageLine(d.problem, error = true) }
        item(key = "head") { SectionLabel(connectionsHead(service, d), Modifier.padding(start = 16.dp, top = 8.dp)) }
        if (searchShown(d.people.size, query)) item(key = "search") { SearchBox(query, "Search names") { query = it } }
        val people = matching(d.people, query) { listOf(it.name, accountCalled(service, it), it.login) }
        if (people.isEmpty() && d.people.isNotEmpty()) item(key = "nobody") { PageLine("Nobody matches “${query.trim()}”.") }
        items(people, key = { "on:" + it.userId }) { p ->
            PersonRow(host, p.userId, connectedCalled(p), connectedLine(service, p), enabled = !work.busy) { chosen = p }
        }
        item(key = "blocked") { SectionLabel("Can't connect ${service.title}", Modifier.padding(start = 16.dp, top = 16.dp)) }
        if (d.blocked.isEmpty()) item(key = "noblocks") { PageLine("Nobody is blocked.") }
        items(d.blocked, key = { "no:" + it.userId }) { p ->
            PersonRow(host, p.userId, p.name.ifBlank { p.userId }, dayWords(p.since)?.let { "Since $it" }.orEmpty(), enabled = !work.busy) { blocked = p }
        }
    }

    chosen?.let { p -> AccountSheet(host, work, service, connectedCalled(p), p, profile = true, onAsk = { asking = it }) { chosen = null } }
    blocked?.let { p -> StoppedSheet(work, service, p.name.ifBlank { p.userId }, p.userId) { blocked = null } }
    AskFirst(asking, Icons.Outlined.LinkOff) { asking = null }
}

/** What can be done about the account [p] connected. [profile]: their profile is worth offering, as this isn't it. */
@Composable
internal fun AccountSheet(host: PluginHost, work: PageWork, service: SignInService, who: String, p: VnConnectedPerson, profile: Boolean, onAsk: (Asking) -> Unit, onDismiss: () -> Unit) {
    fun disconnect(block: Boolean) {
        onDismiss()
        onAsk(Asking(disconnectWords(service, who, block)) {
            work.run("off:${p.userId}", "Couldn't disconnect them") { it.disconnectPerson(service, p.userId, block); disconnectedWords(service, who, block) }
        })
    }
    RowsSheet(who, listOf(service.title, connectedLine(service, p)).filter { it.isNotEmpty() }.joinToString(" · "), onDismiss = onDismiss) {
        if (service == SignInService.Twitch) {
            twitchPageOf(p)?.let { page -> ActionRow(Icons.Outlined.OpenInBrowser, "Open their channel ${rememberLinkWays(page).app?.let { "in ${it.label}" } ?: "on Twitch"}") { onDismiss(); host.openUrl(page) } }
            ActionRow(Icons.Outlined.AllInclusive, if (p.allDay) "Not always on" else "Always on",
                if (p.allDay) "Their channel counts as live again when it is" else "Marks a channel that runs day and night: no live badge and no time on the air") {
                onDismiss()
                work.run("day:${p.userId}", "Couldn't change it") { it.markAllDay(p.userId, !p.allDay); if (p.allDay) "$who's channel is no longer marked as always on." else "$who's channel is marked as always on." }
            }
        }
        if (service == SignInService.Steam) steamPageOf(p)?.let { page -> ActionRow(Icons.Outlined.OpenInBrowser, "Open their profile on Steam") { onDismiss(); host.openUrl(page) } }
        if (profile && !p.deleted) ActionRow(Icons.Outlined.Person, "Open their profile") { onDismiss(); host.openUser(p.userId) }
        ActionRow(Icons.Outlined.LinkOff, "Disconnect", "They can connect again", tint = Matty.colors.destructive) { disconnect(block = false) }
        ActionRow(Icons.Outlined.Block, "Disconnect and block", "They can't connect again until you let them", tint = Matty.colors.destructive) { disconnect(block = true) }
    }
}

/** For somebody who may not connect an account of [service]. */
@Composable
internal fun StoppedSheet(work: PageWork, service: SignInService, who: String, userId: String, onDismiss: () -> Unit) =
    RowsSheet(who, "Can't connect ${service.title}", onDismiss = onDismiss) {
        ActionRow(Icons.Outlined.LockOpen, "Let them connect again") {
            onDismiss()
            work.run("on:$userId", "Couldn't unblock them") { it.blockConnecting(service, userId, false); "$who can connect ${service.title} again." }
        }
    }

/** For somebody who has connected no account of [service], and may. */
@Composable
internal fun NotConnectedSheet(work: PageWork, service: SignInService, who: String, userId: String, onAsk: (Asking) -> Unit, onDismiss: () -> Unit) =
    RowsSheet(who, "Hasn't connected ${service.title}", onDismiss = onDismiss) {
        ActionRow(Icons.Outlined.Block, "Stop them from connecting ${service.title}", tint = Matty.colors.destructive) {
            onDismiss()
            onAsk(Asking(blockConnectingWords(service, who)) {
                work.run("off:$userId", "Couldn't stop them") { it.blockConnecting(service, userId, true); "$who can't connect ${service.title} now." }
            })
        }
    }
