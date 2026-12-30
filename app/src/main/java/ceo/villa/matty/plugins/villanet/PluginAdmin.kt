package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.BottomChrome
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.FloatingTopBar
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.home.PageMaxWidth
import ceo.villa.matty.ui.theme.Matty

// What a system admin has of the plugin in Matty: its settings, how it stands, and the cleanup of
// old messages. Reached from the Admin page; every one of them asks a route only admins may ask.

/** The panel's route with this among its arguments is one of the plugin's admin pages, by the names below. */
internal const val PLUGIN_ADMIN_ARG = "pluginAdmin"
/** What the page is opened at: a section of the settings, or one card of the status page. For the history cleanup, [ADMIN_SETTINGS] when it was opened from there. */
internal const val PLUGIN_ADMIN_OF = "of"

internal const val ADMIN_SETTINGS = "settings"
internal const val ADMIN_STATUS = "status"
internal const val ADMIN_HISTORY = "history"
/** The pages about people ([ModerationTopic]), which open by themselves. */
internal const val ADMIN_PEOPLE = "people"

/** What the plugin and its releases are called, whatever this server calls it. */
internal const val ADMIN_PRODUCT = "Matty Plugin"

internal fun PluginHost.openAdmin(page: String, of: String? = null) =
    openPanel(VILLANET_ID, listOfNotNull(PLUGIN_ADMIN_ARG to page, of?.let { PLUGIN_ADMIN_OF to it }).toMap())

/** One of the plugin's admin pages, for as long as the reader is an admin and the server takes this Matty. */
@Composable
internal fun PluginAdminScreen(plugin: VillaNetPlugin, host: PluginHost, args: Map<String, String>, onClose: () -> Unit) {
    val self by host.repo.me.collectAsState()
    val theirs by plugin.outdated.collectAsState()
    val refused by plugin.appRefused.collectAsState()
    val page = args[PLUGIN_ADMIN_ARG].orEmpty()
    val notAdmin = self?.isSystemAdmin == false
    // Nothing the server said to an admin, and nothing typed for it, outlives the right to see it.
    LaunchedEffect(notAdmin, theirs, refused) {
        if (notAdmin || theirs != null || refused != null) plugin.settings.editing?.forget()
        if (notAdmin) onClose()
    }
    if (notAdmin) return
    if (adminHeldBack(plugin, when (page) { ADMIN_SETTINGS -> SETTINGS_TITLE; ADMIN_HISTORY -> HISTORY_TITLE; else -> STATUS_TITLE }, onClose)) return
    when {
        page == ADMIN_SETTINGS -> PluginSettingsScreen(plugin, host, args[PLUGIN_ADMIN_OF], onClose)
        page == ADMIN_HISTORY -> HistoryCleanupScreen(plugin, host, fromSettings = args[PLUGIN_ADMIN_OF] == ADMIN_SETTINGS, onClose)
        else -> PluginStatusScreen(plugin, host, args[PLUGIN_ADMIN_OF], onClose)
    }
}

/**
 * What stands in the way of every admin page of the plugin, drawn under [title] in place of the
 * page: plugin and app are out of step, or the server refuses this Matty. False when nothing
 * does, and nothing is drawn.
 */
@Composable
internal fun adminHeldBack(plugin: VillaNetPlugin, title: String, onClose: () -> Unit): Boolean {
    val old = plugin.outdated.collectAsState().value
    val why = plugin.appRefused.collectAsState().value
    when {
        old != null -> AdminFrame(title, onClose) { EmptyState(Icons.Outlined.SystemUpdate, "Matty Plugin needs an update", outOfStepWords(old)) }
        why != null -> AdminFrame(title, onClose) {
            EmptyState(Icons.Outlined.Security, "${plugin.displayName()} is for the official Matty app", why) {
                PillButton("Try again", icon = Icons.Outlined.Refresh) { plugin.askAgain() }
            }
        }
    }
    return old != null || why != null
}

/**
 * The frame of the plugin's admin pages: the bar, [header] that stays above what scrolls, the page
 * itself, and [bottom] under it, clear of the keyboard and of the player bar that floats over pages.
 */
@Composable
internal fun AdminFrame(
    title: String, onBack: () -> Unit, subtitle: String? = ADMIN_PRODUCT, scroll: ScrollState = rememberScrollState(),
    actions: @Composable RowScope.() -> Unit = {},
    header: (@Composable () -> Unit)? = null,
    bottom: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bar = if (BottomChrome.barInStartColumn) 0.dp else BottomChrome.barSpace
    Column(
        Modifier.fillMaxSize().background(Matty.colors.background).semantics { paneTitle = title }.imePadding().navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FloatingTopBar(title, subtitle = subtitle, onBack = onBack, modifier = Modifier.widthIn(max = PageMaxWidth), titleLines = 2, actions = actions)
        Column(Modifier.widthIn(max = PageMaxWidth).weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            header?.invoke()
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll)
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + if (bottom == null) bar else 0.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
            )
        }
        if (bottom != null) Box(
            Modifier.widthIn(max = PageMaxWidth).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).padding(bottom = bar),
        ) { bottom() }
    }
}

/** What the plugin has on the Admin page: what needs attention, the ways to its pages, and its updates. */
@Composable
internal fun PluginAdminCards(plugin: VillaNetPlugin, host: PluginHost) {
    val access by plugin.access.collectAsState()
    if (plugin.api == null) return
    val version = access?.version.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AdminAlertsCard(plugin, host)
        MattyCard(padding = PaddingValues(8.dp)) {
            val old = version.isNotBlank() && olderThan(version, SETTINGS_SINCE)
            ActionRow(Icons.Outlined.Tune, SETTINGS_TITLE, if (old) SETTINGS_NEEDED else "Every setting of $ADMIN_PRODUCT on this server", enabled = !old) {
                host.openAdmin(ADMIN_SETTINGS)
            }
            ActionRow(Icons.Outlined.MonitorHeart, STATUS_TITLE, "Push notifications, voice, the app check, airtime and remembered titles") {
                host.openAdmin(ADMIN_STATUS)
            }
            ModerationEntry(plugin, host)
            if (historyOffered(version)) ActionRow(Icons.Outlined.AutoDelete, HISTORY_TITLE, "What is kept, what goes each night, and what went") {
                host.openAdmin(ADMIN_HISTORY)
            }
        }
        AdminUpdateCard(plugin, host)
    }
}
