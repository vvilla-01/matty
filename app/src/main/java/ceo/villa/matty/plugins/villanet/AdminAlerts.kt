package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.AdminNews
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

/**
 * One thing on the server that needs a system admin's attention: [text], the server's own words
 * where it gave them, with the [files] it is about. [section] is where it is put right in the
 * plugin's settings (its key in the form, and its title), [card] the card of the status page that
 * says more, and [topic] the page about people where it is dealt with (reported clips).
 */
internal data class AdminAlert(
    val text: String, val section: AlertSection? = null, val card: StatusCard? = null, val files: List<String> = emptyList(), val topic: ModerationTopic? = null,
)

/** The sections of the plugin's settings the alerts point to, by the names they have there and in the System Console. */
internal enum class AlertSection(val key: String, val title: String) {
    Access("access", "Access"), Push("push", "Push notifications"), Voice("voice", "Mumble"), VoiceTalk("voicetalk", "Talking from Matty"),
    Birthdays("birthdays", "Birthdays"),
    Airtime("airtime", "Airtime and awards"), Clips("clips", "Clips"), Soundboard("soundboard", "Soundboard"),
    Twitch("twitch", "Twitch"), Steam("steam", "Steam"), Hytale("hytale", "Hytale"),
}

/** The first version of the plugin that has the settings of Talking from Matty in a section of their own. */
internal const val VOICE_TALK_SECTION_SINCE = "4.12.0"

/** Where the plugin at [version] has the settings of Talking from Matty: among Mumble's, until they got a section of their own. */
internal fun voiceTalkSection(version: String): AlertSection =
    if (version.isNotBlank() && olderThan(version, VOICE_TALK_SECTION_SINCE)) AlertSection.Voice else AlertSection.VoiceTalk

/** Where something is put right on a server whose settings are not to be had from here. */
internal fun consoleWords(section: AlertSection): String = "Put it right in System Console, Plugins, Matty, ${section.title}."

/**
 * What the plugin tells a system admin needs attention, in the web panel's order and words. [version] is the
 * plugin's, which says where some of its settings are. A newer version of the plugin is not among
 * them: the Admin page says that on its own card.
 */
internal fun adminAlerts(me: VnMe?, version: String = ""): List<AdminAlert> {
    if (me == null || !me.isAdmin) return emptyList()
    fun said(words: String, section: AlertSection, card: StatusCard? = null, lead: String = "", topic: ModerationTopic? = null) =
        asSentence(words).ifEmpty { null }?.let { AdminAlert(if (lead.isEmpty()) it else "$lead: $it", section, card, topic = topic) }
    return listOfNotNull(
        releaseAlertOf(me.releaseAlert),
        said(me.pushAlert, AlertSection.Push, StatusCard.Push, "Push notifications need attention"),
        said(me.letInAlert, AlertSection.Access, topic = ModerationTopic.Access),
        said(me.voiceTalkAlert, voiceTalkSection(version), StatusCard.Voice, "Talking from Matty is down"),
        said(me.voiceAlert, AlertSection.Voice, null, "The voice server is not answering"),
        said(me.birthdayAlert, AlertSection.Birthdays, null, "The birthday list could not be read, so nobody is being greeted"),
        me.airtimeAlert?.let { a ->
            AdminAlert(
                if (a.halted.isNotBlank()) "Airtime recording has stopped so the stored history is not overwritten: ${asSentence(a.halted)}"
                else "Recorded airtime is ${VillaNetAwardLogic.duration(a.missingSeconds)} short of the backup taken when the plugin last started" + (if (a.pluginVersion.isNotBlank()) " (version ${a.pluginVersion})" else "") + ".",
                AlertSection.Airtime, StatusCard.Airtime,
            )
        },
        said(me.clipsAlert, AlertSection.Clips, null, "Clips need attention", ModerationTopic.Clips),
        said(me.soundAlert, AlertSection.Soundboard),
        said(me.achievementsAlert, AlertSection.Airtime),
    ) + ledgerLines(me.ledgerAlert).map { AdminAlert(it, card = StatusCard.Airtime) } + listOfNotNull(
        said(me.twitch?.problem.orEmpty(), AlertSection.Twitch, null, "Twitch needs attention"),
        said(me.steam?.problem.orEmpty(), AlertSection.Steam, null, "Steam needs attention"),
        said(me.hytale?.problem.orEmpty(), AlertSection.Hytale, null, "Hytale needs attention"),
    )
}

/** The most of the files nobody signed that are named: the server names at most ten itself. */
private const val FILES_NAMED = 10

/** The plugin's own files against its signed release: not as signed, or signed with more beside them. */
private fun releaseAlertOf(alert: VnReleaseAlert?): AdminAlert? {
    if (alert == null) return null
    if (alert.problem.isNotBlank()) return AdminAlert(asSentence(alert.problem), card = StatusCard.AppCheck, files = listOfNotNull(oneParagraph(alert.file)))
    val n = alert.unlisted
    if (n <= 0) return null
    val files = alert.unlistedFiles.mapNotNull { oneParagraph(it) }.take(FILES_NAMED)
    val one = n == 1
    return AdminAlert(
        "This plugin is a signed release, and its folder on the server also holds ${if (one) "a file" else "$n files"} nobody signed. " +
            "Mattermost does not read ${if (one) "it" else "them"}, so the release still counts as signed. " +
            "If nobody here put ${if (one) "it" else "them"} there, find out how ${if (one) "it" else "they"} got there.",
        files = files + listOfNotNull((n - files.size).takeIf { it > 0 }?.let { "and $it more" }),
    )
}

// ---- a plugin that cannot say it all in one answer -------------------------------------------------

/** Of an answer about Twitch, Steam, Hytale, clips or the let-in list, only what is wrong with it. */
@Serializable
internal data class VnAdminTrouble(val enabled: Boolean = true, val problem: String = "", val halted: String = "")

/**
 * What needs attention on a plugin before 4.11.0, whose own answer about the reader is never asked
 * for (it holds their stream key): put together from what its admin routes say. What one of them
 * refuses or does not have is left out.
 */
internal suspend fun VillaNetApi.olderAdminNews(access: VnAccess): VnMe = coroutineScope {
    fun <T> ask(offered: Boolean = true, read: suspend VillaNetApi.() -> T) = async { if (offered) runCatchingCancellable { read() }.getOrNull() else null }
    fun trouble(path: String) = ask { get(path, VnAdminTrouble.serializer()) }
    val altered = access.release?.state == RELEASE_ALTERED
    val release = ask(altered) { release() }
    val push = ask(pushOffered(access.version)) { adminPush() }
    val voice = ask(voiceOffered(access.version)) { adminVoice() }
    val airtime = ask { adminAirtime() }
    val letIn = trouble("/admin/let-in")
    val clips = trouble("/admin/clips")
    val twitch = trouble("/admin/twitch")
    val steam = trouble("/admin/steam")
    val hytale = trouble("/admin/hytale")
    olderNewsOf(
        if (altered) release.await()?.reason.orEmpty() else null, push.await(), voice.await(), airtime.await(),
        letIn.await(), clips.await(), twitch.await(), steam.await(), hytale.await(),
    )
}

/** [olderAdminNews] from the answers in hand. [altered]: the plugin's files are not as signed, and why ("" when it didn't say). */
internal fun olderNewsOf(
    altered: String?, push: VnAdminPush?, voice: VnAdminVoice?, airtime: VnAirtimeStatus?,
    letIn: VnAdminTrouble? = null, clips: VnAdminTrouble? = null, twitch: VnAdminTrouble? = null, steam: VnAdminTrouble? = null, hytale: VnAdminTrouble? = null,
): VnMe = VnMe(
    isAdmin = true,
    releaseAlert = altered?.let { VnReleaseAlert(RELEASE_ALTERED, problem = releaseLineOf(RELEASE_ALTERED, "", it)?.text.orEmpty()) },
    pushAlert = push?.takeIf { it.on && !it.mattermost }?.let { it.mattermostProblem.ifBlank { "Mattermost's own push notifications are not on." } }.orEmpty(),
    voiceTalkAlert = voice?.takeIf { it.on }?.problem.orEmpty(),
    airtimeAlert = airtime?.takeIf { it.halted || it.backupAheadSeconds > 0 }?.let {
        VnAirtimeAlert(it.backupAheadSeconds, it.backupSavedAt, it.backupVersion, if (it.halted) it.haltedReason.ifBlank { "the server did not say why" } else "")
    },
    ledgerAlert = airtime?.let { VnLedgerAlert(it.fansResetAt, it.channelsResetAt) },
    letInAlert = letIn?.problem.orEmpty(),
    clipsAlert = clips?.let { it.problem.ifBlank { it.halted } }.orEmpty(),
    twitch = twitch?.takeIf { it.enabled }?.let { VnMeTwitch(problem = it.problem) },
    steam = steam?.takeIf { it.enabled }?.let { VnMeAccount(problem = it.problem) },
    hytale = hytale?.takeIf { it.enabled }?.let { VnMeAccount(problem = it.problem) },
)

/** What needs an admin's attention on the server in hand: from their own document, or from an older plugin's admin routes. */
internal class AdminNewsFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    /** Read when the Admin page opens, from a plugin that says it nowhere else. */
    private val _older = MutableStateFlow<VnMe?>(null)
    val older: StateFlow<VnMe?> = _older

    override fun forget() { _older.value = null }

    /** The Admin page opened: what it says is asked for again. */
    suspend fun look() {
        val access = plugin.access.value ?: return
        val api = asking ?: return
        if (meOffered(access.version)) { plugin.refreshMe(); return }
        val found = api.olderAdminNews(access)
        // Another server's, or a plugin updated meanwhile, says it itself.
        if (asking === api && !meOffered(plugin.access.value?.version)) _older.value = found
    }

    override fun accessShown(access: VnAccess) {
        if (meOffered(access.version)) _older.value = null
    }
}

/** The alerts as they stand now, for a system admin; empty for anybody else. */
@Composable
internal fun adminAlertsNow(plugin: VillaNetPlugin): List<AdminAlert> {
    val repo = plugin.repo ?: return emptyList()
    val self by repo.me.collectAsState()
    val me by plugin.me.collectAsState()
    val older by plugin.attention.older.collectAsState()
    val access by plugin.access.collectAsState()
    return if (self?.isSystemAdmin == true) adminAlerts(me ?: older, access?.version.orEmpty()) else emptyList()
}

/** What the quiet mark beside "Server admin" stands for: trouble first, then a newer version of the plugin. */
internal fun adminNewsOf(alerts: List<AdminAlert>, offer: Boolean): AdminNews? = when {
    alerts.isNotEmpty() -> AdminNews(if (alerts.size == 1) "1 thing needs attention" else "${alerts.size} things need attention", trouble = true)
    offer -> AdminNews("An update of $ADMIN_PRODUCT is available", trouble = false)
    else -> null
}

/** At the top of what the Admin page has of the plugin: what needs attention, and the way to where it is put right. */
@Composable
internal fun AdminAlertsCard(plugin: VillaNetPlugin, host: PluginHost) {
    val access by plugin.access.collectAsState()
    val version = access?.version.orEmpty()
    LaunchedEffect(plugin.api, version) { if (version.isNotBlank()) plugin.attention.look() }
    AlertsCard(adminAlertsNow(plugin), settings = settingsOffered(version), people = { openModeration(plugin, host, it) }) { page, of -> host.openAdmin(page, of) }
}

/** [settings]: this server's plugin has its settings to change from here. */
@Composable
private fun AlertsCard(alerts: List<AdminAlert>, settings: Boolean, people: (ModerationTopic) -> Unit, open: (page: String, of: String) -> Unit) {
    if (alerts.isEmpty()) return
    val c = Matty.colors
    MattyCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, null, tint = c.dnd, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Needs attention", style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.semantics { heading() })
                Text("Only system admins see this.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
        alerts.forEachIndexed { i, alert ->
            if (i > 0) HorizontalDivider(Modifier.padding(top = 10.dp), color = c.divider)
            Text(alert.text, style = MaterialTheme.typography.bodyMedium, color = c.text, modifier = Modifier.padding(top = 10.dp))
            alert.files.forEach { Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = c.textSecondary, modifier = Modifier.padding(top = 2.dp)) }
            val section = alert.section
            if (section != null && !settings) Text(consoleWords(section), style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            if (alert.topic != null || alert.card != null || section != null && settings) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                alert.topic?.let { topic -> TextButton(onClick = { people(topic) }) { Text(topic.title) } }
                alert.card?.let { card -> TextButton(onClick = { open(ADMIN_STATUS, card.section) }) { Text("${card.title} status") } }
                if (section != null && settings) TextButton(onClick = { open(ADMIN_SETTINGS, section.key) }) { Text("${section.title} settings") }
            }
        }
    }
}
