package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.plugins.PluginInstall
import ceo.villa.matty.ui.admin.AdminWords
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.MattyDialog
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.profile.lastOnlineWords
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What the releases are called, whatever this server calls the plugin. */
private const val UPDATE_PRODUCT = "Matty Plugin"

/** One line of the Admin page's Matty Plugin card: [link] opens on a tap; [error] is said in the danger colour. */
internal data class UpdateCardLine(val text: String, val link: String? = null, val quiet: Boolean = false, val error: Boolean = false)

/**
 * Why a newer version cannot be installed from here, as the server names it ([missing]), in the
 * System Console card's words; "" for a reason this app does not know.
 */
internal fun missingWords(missing: String, version: String, platform: String): String = when (missing) {
    "unsigned" -> "This copy of $UPDATE_PRODUCT is not a signed release, so it does not install releases. Install $version by hand from its page."
    "asset" -> if (platform.isNotBlank()) "$UPDATE_PRODUCT $version has no bundle for this server’s platform ($platform)."
        else "$UPDATE_PRODUCT $version has no bundle for this server’s platform."
    "uploads" -> "Mattermost does not take plugin uploads here: in System Console > Plugins > Plugin Management, Enable Plugins and Enable Plugin Uploads must be on and Require Plugin Signature off."
    else -> ""
}

/**
 * The card's lines for [view] (`GET /admin/update`), in order: what runs; with updates off, that
 * they are off and nothing more; what the last look found and when ([ago] says when an instant
 * was), the release's page opening only when it is the page the app builds; why a newer version
 * cannot be installed from here; how many phones an install drops; the last trouble.
 */
internal fun updateCardLines(view: VnUpdateStatus, ago: (Long) -> String): List<UpdateCardLine> {
    val lines = mutableListOf(UpdateCardLine("This server runs $UPDATE_PRODUCT ${view.running}."))
    if (!view.enabled) {
        lines += UpdateCardLine(updatesOff(view.running))
        return lines
    }
    lines += when {
        view.lookedAt <= 0 -> UpdateCardLine("It has not looked yet.", quiet = true)
        view.latest.isBlank() -> UpdateCardLine("No release was found. Last looked: ${ago(view.lookedAt)}.", quiet = true)
        view.newer -> UpdateCardLine(
            "$UPDATE_PRODUCT ${view.latest} is out. Last looked: ${ago(view.lookedAt)}.",
            link = pluginReleasePageOf(view.latest).takeIf { releaseVersion(view.latest) && view.url == it },
        )
        else -> UpdateCardLine("This is the newest release. Last looked: ${ago(view.lookedAt)}.", quiet = true)
    }
    val install = view.install
    if (view.newer && view.latest.isNotBlank() && install != null) {
        if (!install.ready) {
            install.missing.map { missingWords(it, view.latest, view.platform) }.filter { it.isNotEmpty() }.forEach { lines += UpdateCardLine(it) }
        } else if (view.inVoice == 1) {
            lines += UpdateCardLine("1 phone is in voice through Matty and will be dropped.")
        } else if (view.inVoice > 1) {
            lines += UpdateCardLine("${view.inVoice} phones are in voice through Matty and will be dropped.")
        }
    }
    oneParagraph(view.trouble)?.let { trouble ->
        lines += UpdateCardLine(if (view.troubleAt > 0) "${ago(view.troubleAt)}: $trouble" else trouble, error = true)
    }
    return lines
}

/** What says that updates are off, on a server whose plugin is [running]: where the switch is depends on it. */
private fun updatesOff(running: String): String = if (settingsOffered(running)) AdminWords.UPDATES_OFF_HERE else AdminWords.UPDATES_OFF

/**
 * What the card says when Check now was refused: with updates turned off meanwhile (409), the
 * card's own sentence, as the server's speaks of a page Matty does not have; otherwise the
 * server's sentence (a look less than a minute ago: 429), or null when it gave none.
 */
internal fun checkNowRefusal(e: Throwable, running: String): String? = when {
    e is VillaNetException && e.status == 409 -> updatesOff(running)
    e is ceo.villa.matty.data.api.ServerError -> oneParagraph(e.serverMessage)
    else -> null
}

/**
 * The Admin page's Matty Plugin card, for a plugin from [INSTALL_SINCE]: how its updates stand
 * (`GET /admin/update`), Check now while Look for updates is on, and the Plugins screen's own
 * update line (the same install and the same question). Opening it, and every Check now that
 * answers, reads `/access` again as opening the Plugins screen does, so its offer follows.
 * [settings]: with a way to the updates' settings; not where the way back is that way.
 */
@Composable
internal fun AdminUpdateCard(plugin: VillaNetPlugin, host: PluginHost, settings: Boolean = true) {
    val access by plugin.access.collectAsState()
    val running = access?.version.orEmpty()
    val api = plugin.api ?: return
    if (running.isBlank() || olderThan(running, INSTALL_SINCE)) return
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    var view by remember(api) { mutableStateOf<VnUpdateStatus?>(null) }
    var readFailed by remember(api) { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var checkSaid by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<PluginInstall?>(null) }
    LaunchedEffect(api) {
        plugin.onPluginsShown()
        runCatchingCancellable { api.updateStatus() }
            .onSuccess { view = it; readFailed = null }
            .onFailure { e -> readFailed = oneParagraph((e as? ceo.villa.matty.data.api.ServerError)?.serverMessage) ?: host.repo.failureText("Couldn't read how updates stand", e) }
    }
    asking?.let { ask ->
        MattyDialog(ask.title, onDismiss = { asking = null }, icon = Icons.Outlined.SystemUpdate, actions = {
            TextButton(onClick = { asking = null }) { Text("Cancel") }
            TextButton(onClick = { asking = null; ask.start() }) { Text("Install") }
        }) {
            Text(ask.text, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
    val now = System.currentTimeMillis()
    val ago = { at: Long -> lastOnlineWords(at, now).removePrefix("Last online ") }
    MattyCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.SystemUpdate, null, tint = c.icon, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text(UPDATE_PRODUCT, style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.semantics { heading() })
        }
        Spacer(Modifier.padding(top = 6.dp))
        val v = view
        when {
            v != null -> updateCardLines(v, ago).forEach { line ->
                val link = line.link
                Text(
                    line.text, style = MaterialTheme.typography.bodySmall,
                    color = when { line.error -> c.dnd; link != null -> c.accent; line.quiet -> c.textTertiary; else -> c.textSecondary },
                    modifier = Modifier.padding(top = 2.dp).then(if (link != null) Modifier.clickable(role = Role.Button) { host.openUrl(link) } else Modifier),
                )
            }
            readFailed != null -> Text(readFailed.orEmpty(), style = MaterialTheme.typography.bodySmall, color = c.dnd)
            else -> Text("Reading how updates stand…", style = MaterialTheme.typography.bodySmall, color = c.textTertiary)
        }
        // The Plugins screen's own line: where an install stands, and Install, which asks first.
        val line = plugin.update()
        val offer = pluginUpdateOf(access?.update, running, admin = true)
        if (line != null) {
            if (offer == null || line.text != PluginInstaller.available(offer.version)) {
                Text(line.text, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
            }
            line.trouble?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.dnd, modifier = Modifier.padding(top = 2.dp)) }
        }
        checkSaid?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.dnd, modifier = Modifier.padding(top = 6.dp)) }
        val install = line?.install
        // Looking for updates is turned on in the plugin's settings, which this server has here.
        if (settings && v?.enabled == false && settingsOffered(running)) PillButton("Updates settings", Modifier.padding(top = 12.dp), height = 40.dp) {
            host.openAdmin(ADMIN_SETTINGS, "updates")
        }
        if (install != null || v?.enabled == true) {
            FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (v?.enabled == true) PillButton("Check now", loading = checking, height = 40.dp) {
                    checking = true
                    checkSaid = null
                    scope.launch {
                        try {
                            view = api.checkForUpdate()
                            plugin.onPluginsShown()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // Turned off meanwhile: the card says so itself, with the way to the switch.
                            if (e is VillaNetException && e.status == 409 && view != null) view = view?.copy(enabled = false)
                            else checkSaid = checkNowRefusal(e, running) ?: host.repo.failureText("Couldn't check for updates", e)
                        } finally {
                            checking = false
                        }
                    }
                }
                if (install != null) PillButton(if (offer != null) "Install ${offer.version}" else "Install", primary = true, height = 40.dp) { asking = install }
            }
        }
    }
}
