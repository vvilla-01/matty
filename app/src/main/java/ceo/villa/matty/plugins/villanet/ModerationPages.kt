package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.ManageAccounts
import androidx.compose.material.icons.outlined.MilitaryTech
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.data.repo.ChatRepository
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.admin.refusalWords
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ConfirmDialog
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.LoadFailed
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.Pill
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.home.PageColumn
import ceo.villa.matty.ui.rememberListOnPage
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The panel's route with this among its arguments is one of a system admin's pages about people: [ModerationTopic] by its id, or their list. */
internal const val MODERATION_ARG = "people"
/** Whose accounts [ModerationTopic.Accounts] opens with: a [SignInService] by its id. */
internal const val MODERATION_SERVICE = "service"

/** What a system admin looks after about people, each with a page of its own. [since]: the first plugin that can. */
internal enum class ModerationTopic(val id: String, val title: String, val hint: String, val icon: ImageVector, val since: String? = null) {
    Access("access", "Who may watch", "Let people in, take them off, unlink a stream", Icons.Outlined.LockOpen),
    Clips("clips", "Clips and reports", "Reported clips first, and who may make clips", Icons.Outlined.ContentCut),
    Stills("stills", "Preview pictures", "What shows on the live cards, and who may share", Icons.Outlined.Image),
    Sounds("sounds", "Sounds", "Everybody's sounds, and who may not use the soundboard", Icons.Outlined.MusicNote),
    Accounts("accounts", "Connected accounts", "Twitch, Steam and Hytale", Icons.Outlined.Link),
    Levels("levels", "Chat levels", "Change or take away somebody's XP", Icons.Outlined.MilitaryTech, LEVELS_SINCE),
    Announcements("announcements", "Announcements", "Write, schedule and post them", Icons.Outlined.Campaign, ANNOUNCE_SINCE);

    /** Whether the plugin that answered with [version] has it. */
    fun offered(version: String?): Boolean = since == null || (!version.isNullOrBlank() && !olderThan(version, since))

    companion object { fun of(id: String?): ModerationTopic? = entries.firstOrNull { it.id == id } }
}

internal const val MODERATION_TITLE = "People and moderation"

/** The way in, among the plugin's pages on the Admin page. */
@Composable
internal fun ModerationEntry(plugin: VillaNetPlugin, host: PluginHost) =
    ActionRow(Icons.Outlined.ManageAccounts, MODERATION_TITLE, "Who may watch, clips and reports, sounds, accounts, levels and announcements") { openModeration(plugin, host, null) }

/** Opens [topic]'s page, or (null) their list. The sounds have a sheet, the same one the soundboard opens. [service]: whose accounts. */
internal fun openModeration(plugin: VillaNetPlugin, host: PluginHost, topic: ModerationTopic?, service: SignInService? = null) =
    if (topic == ModerationTopic.Sounds) plugin.sounds.adminSheet.value = true
    else host.openPanel(VILLANET_ID, listOfNotNull(MODERATION_ARG to topic?.id.orEmpty(), service?.let { MODERATION_SERVICE to it.id }).toMap())

/** The page [args] name, unless something stands in the way of them all. It closes as soon as the reader is no longer a system admin; the server refuses anybody else in any case. */
@Composable
internal fun ModerationScreen(plugin: VillaNetPlugin, host: PluginHost, args: Map<String, String>, onClose: () -> Unit) {
    val me by host.repo.me.collectAsState()
    val admin = me?.isSystemAdmin
    LaunchedEffect(admin) { if (admin == false) onClose() }
    Column(Modifier.fillMaxSize().background(Matty.colors.background)) {
        if (admin != true) {
            FloatingTopBar(MODERATION_TITLE, onBack = onClose, titleLines = 2)
            if (admin == null) CenteredLoading()
            return@Column
        }
        val topic = ModerationTopic.of(args[MODERATION_ARG])
        if (adminHeldBack(plugin, topic?.title ?: MODERATION_TITLE, onClose)) return@Column
        when (topic) {
            null, ModerationTopic.Sounds -> TopicList(plugin, host, onClose)
            ModerationTopic.Access -> AccessPage(plugin, host, onClose)
            ModerationTopic.Clips -> ClipsPage(plugin, host, onClose)
            ModerationTopic.Stills -> StillsPage(plugin, host, onClose)
            ModerationTopic.Accounts -> AccountsPage(plugin, host, SignInService.of(args[MODERATION_SERVICE].orEmpty()) ?: SignInService.Twitch, onClose)
            ModerationTopic.Levels -> LevelsPage(plugin, host, onClose)
            ModerationTopic.Announcements -> AnnouncementsPage(plugin, host, onClose)
        }
    }
}

@Composable
private fun TopicList(plugin: VillaNetPlugin, host: PluginHost, onClose: () -> Unit) {
    val access by plugin.access.collectAsState()
    val me by plugin.me.collectAsState()
    // How many clips are reported is in the reader's own document.
    LaunchedEffect(plugin) { plugin.refreshMe() }
    PageColumn(Modifier.fillMaxSize().semantics { paneTitle = MODERATION_TITLE }) {
        item(key = "top") { FloatingTopBar(MODERATION_TITLE, subtitle = plugin.displayName(), onBack = onClose, titleLines = 2) }
        item(key = "topics") {
            MattyCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), padding = PaddingValues(8.dp)) {
                ModerationTopic.entries.forEach { t ->
                    val offered = t.offered(access?.version)
                    val alert = when (t) {
                        ModerationTopic.Clips -> me?.clipsAlert
                        ModerationTopic.Access -> me?.letInAlert
                        else -> null
                    }?.trim()?.ifEmpty { null }
                    ActionRow(
                        t.icon, t.title, if (offered) alert ?: t.hint else "This needs Matty Plugin ${t.since} or newer on the server.",
                        enabled = offered,
                    ) { openModeration(plugin, host, t) }
                }
            }
        }
    }
}

// ---- reading and doing ----------------------------------------------------------------------------

/**
 * What a page shows of the server: the newest answer. One that can't be read again leaves what was
 * there, with [failed] to say so; an older answer never lands on a newer one.
 */
@Stable
internal class PageRead<T : Any> {
    var value by mutableStateOf<T?>(null)
        private set
    var failed by mutableStateOf<String?>(null)
        private set
    private var round = 0

    suspend fun read(why: (Throwable) -> String, load: suspend () -> T) {
        val mine = ++round
        runCatchingCancellable { load() }
            .onSuccess { if (mine == round) { value = it; failed = null } }
            .onFailure { if (mine == round) failed = why(it) }
    }

    /** What a change answered: newer than any read still on its way. */
    fun took(now: T) {
        round++
        value = now
        failed = null
    }
}

/**
 * What is being done from a page, one thing at a time. It runs on the session's scope, so leaving
 * the page doesn't cut it short, and what came of it is a notice.
 */
@Stable
internal class PageWork(private val plugin: VillaNetPlugin, private val repo: ChatRepository) {
    /** What is being done now, by the key it was started with; null for nothing. */
    var doing by mutableStateOf<String?>(null)
        private set
    /** Moves when something was done or refused: either way the page reads its list again. */
    var turns by mutableIntStateOf(0)
        private set
    val busy get() = doing != null
    /** What the last of it came to, for a dialog that covers the notice; null while something is being done, and until then. */
    var said by mutableStateOf<String?>(null)
        private set

    fun hush() { said = null }

    /** [work] gives back what to say it did. A refusal is the server's sentence, else [failure]. */
    fun run(key: String, failure: String, work: suspend (VillaNetApi) -> String?) {
        if (doing != null) return
        val api = plugin.asking ?: return repo.emitNotice(VillaNetApi.notAnswering(plugin.shownName))
        doing = key
        said = null
        repo.scope.launch {
            val words = try {
                work(api)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                refusalOf(repo, failure, e)
            } finally {
                doing = null
                turns++
                plugin.personDesk.changed()
            }
            said = words
            words?.let(repo::emitNotice)
        }
    }
}

/**
 * The username of [userId], for the routes that take no id. Always asked of the server: a name this
 * phone holds may have been given up since and be somebody else's now, and the change would land on them.
 */
internal suspend fun usernameOf(repo: ChatRepository, userId: String): String =
    repo.client.user(userId).username.ifBlank { throw java.io.IOException("No username") }

/** The server's own sentence for a refusal, else what is known of [failure]. */
internal fun refusalOf(repo: ChatRepository, failure: String, e: Throwable): String = refusalWords(e) ?: repo.failureText(failure, e)

@Composable
internal fun rememberWork(plugin: VillaNetPlugin, host: PluginHost): PageWork = remember(plugin, host.repo) { PageWork(plugin, host.repo) }

/** What a page reads. It stays under [name] while another page lies over it ([rememberOnPage]). */
@Composable
internal fun <T : Any> rememberRead(plugin: VillaNetPlugin, name: String): PageRead<T> = rememberOnPage(name, plugin.api) { PageRead() }

/** What is searched for on a page. It stays, as the list does, while somebody's account is open over the page. */
@Composable
internal fun rememberQuery(name: String = "query"): MutableState<String> = rememberOnPage(name) { mutableStateOf("") }

/** A page's own turn of its Refresh button, and whether the pull's circle shows. */
@Stable
internal class Refreshes {
    var asked by mutableIntStateOf(0)
        private set
    var showing by mutableStateOf(false)

    fun ask() { showing = true; asked++ }
}

/** Reads as the page opens, each time Matty comes back to the front, after everything done from it, on Refresh, and every [everyMs]. */
@Composable
internal fun <T : Any> KeepRead(plugin: VillaNetPlugin, repo: ChatRepository, read: PageRead<T>, work: PageWork, refreshes: Refreshes, failure: String, everyMs: Long? = null, load: suspend (VillaNetApi) -> T) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(read, work.turns, refreshes.asked, owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                read.read({ refusalOf(repo, failure, it) }) { load(plugin.asking ?: throw NotAnswering(plugin.shownName)) }
                refreshes.showing = false
                delay(everyMs ?: break)
            }
        }
    }
}

/** The plugin isn't there to be asked: it is away, or out of step with this app. */
internal class NotAnswering(name: String) : java.io.IOException(VillaNetApi.notAnswering(name)), ceo.villa.matty.data.api.ServerError {
    override val serverMessage: String = VillaNetApi.notAnswering(name)
}

/**
 * One page: its bar with Refresh, and [content] of what was read, which stays up while it is read
 * again and when that fails. Before the first answer it says that it is coming, or why it isn't.
 */
@Composable
internal fun <T : Any> ModerationPage(
    title: String, subtitle: String, icon: ImageVector, read: PageRead<T>, refreshes: Refreshes, onClose: () -> Unit,
    /** Under the bar whatever the server said: the page's own choices. */
    above: (@Composable () -> Unit)? = null,
    list: LazyListState = rememberListOnPage(),
    content: LazyListScope.(T) -> Unit,
) {
    PullToRefreshBox(isRefreshing = refreshes.showing && read.value != null, onRefresh = { refreshes.ask() }, modifier = Modifier.fillMaxSize()) {
        PageColumn(Modifier.fillMaxSize().semantics { paneTitle = title }, list) {
            item(key = "top") {
                FloatingTopBar(title, subtitle = subtitle, onBack = onClose, titleLines = 2) {
                    Spacer(Modifier.width(8.dp))
                    Pill { PillIconButton(Icons.Outlined.Refresh, "Refresh") { refreshes.ask() } }
                }
            }
            if (above != null) item(key = "above") { above() }
            val now = read.value
            val why = read.failed
            when {
                now != null -> {
                    if (why != null) item(key = "stale") { PageLine(why, error = true) }
                    content(now)
                }
                why != null -> item(key = "failed") { LoadFailed(icon, why) { refreshes.ask() } }
                else -> item(key = "loading") { CenteredLoading() }
            }
        }
    }
}

/** A quiet sentence on a page; [error] ones are spoken as they appear. */
@Composable
internal fun PageLine(text: String, error: Boolean = false, modifier: Modifier = Modifier) {
    val c = Matty.colors
    Row(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).then(if (error) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)) {
        if (error) {
            Icon(Icons.Outlined.ErrorOutline, null, tint = c.error, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = if (error) c.error else c.textSecondary)
    }
}

/** A row about one person or thing. It opens what can be done about it ([onOpen]), or is only to read (null). [trailing]: a button at its end, or in large text under the words, which it would leave no room for. */
@Composable
internal fun ModerationRow(
    title: String, line: String, modifier: Modifier = Modifier, alert: String? = null, enabled: Boolean = true, openLabel: String = "Options", onOpen: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null, leading: @Composable () -> Unit,
) {
    val c = Matty.colors
    val under = trailing != null && LocalDensity.current.fontScale > 1.3f
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp).clip(Matty.RowShape).background(c.card)
            .then(if (onOpen != null) Modifier.clickable(enabled = enabled, onClickLabel = openLabel, role = Role.Button, onClick = onOpen) else Modifier.semantics(mergeDescendants = true) {})
            .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (alert != null) Text(alert, style = MaterialTheme.typography.labelMedium, color = c.error)
            if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            // Its words begin where the ones over it do.
            if (under) Box(Modifier.offset(x = (-12).dp)) { trailing() }
        }
        if (!under) trailing?.invoke()
    }
}

/** A person's row: [name] is said with it, the picture is not. */
@Composable
internal fun PersonRow(host: PluginHost, userId: String, name: String, line: String, enabled: Boolean = true, trailing: (@Composable () -> Unit)? = null, onOpen: (() -> Unit)?) =
    ModerationRow(name, line, enabled = enabled, onOpen = onOpen, trailing = trailing) { Avatar(if (userId.isNotEmpty()) host.repo.avatarUrl(userId) else null, name, 40.dp) }

/** Something that waits for a yes: the words, and what to do then. */
internal class Asking(val words: AskWords, val run: () -> Unit)

/** The question [ask] is, if any. */
@Composable
internal fun AskFirst(ask: Asking?, icon: ImageVector = Icons.Outlined.AdminPanelSettings, onDismiss: () -> Unit) {
    if (ask != null) ConfirmDialog(ask.words.title, ask.words.body, ask.words.confirm, icon, ask.words.destructive, onDismiss = onDismiss) { onDismiss(); ask.run() }
}
