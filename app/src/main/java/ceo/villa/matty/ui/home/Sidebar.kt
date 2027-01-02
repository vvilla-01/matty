package ceo.villa.matty.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.LayoutDirection
import ceo.villa.matty.ui.RailDirect
import ceo.villa.matty.ui.RailDiscover
import ceo.villa.matty.ui.RailPage
import ceo.villa.matty.ui.RailPlugins
import ceo.villa.matty.ui.railSelection
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.R
import ceo.villa.matty.container
import ceo.villa.matty.data.api.Channel
import ceo.villa.matty.data.api.Team
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.repo.CATEGORY_DIRECT
import ceo.villa.matty.data.repo.isFavorite
import ceo.villa.matty.data.repo.sidebarSections
import ceo.villa.matty.data.repo.unseenCategories
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.Navigator
import ceo.villa.matty.ui.Route
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CountBadge
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.SubcomposeAsyncImage
import kotlinx.coroutines.delay

/** The vertical team rail, Discord's server list. */
@Composable
fun ServerRail(nav: Navigator, modifier: Modifier = Modifier) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val teams by repo.teams.collectAsState()
    val current by repo.currentTeamId.collectAsState()
    val channels by repo.channels.collectAsState()
    val members by repo.members.collectAsState()
    val crt = threadsCollapsed()
    val dmMentions = remember(channels, members, crt) {
        channels.values.filter { it.isDmOrGm }.sumOf { repo.unreadOf(it, members[it.id], crt).let { u -> if (u.muted) 0L else if (it.isDirect && u.unread) maxOf(1L, u.mentions) else u.mentions } }
    }
    val unreads = remember(channels, members, crt) { repo.teamUnreads(channels.values, members, crt) }
    val page = nav.railPages.current
    val selected = railSelection(current, page)
    val list = rememberLazyListState()
    WhenListLeaves { list.requestScrollToItem(0) }
    val keys = remember(teams) { listOf(RailDirect, RailDivider) + teams.map { it.id } + listOf(RailDiscover, RailPlugins) }
    val bar = remember { RailBar(selected) }
    LaunchedEffect(selected) { bar.moveTo(selected, list, keys) }
    val barColor = c.title
    LazyColumn(
        modifier.width(RailWidth).fillMaxHeight().statusBarsPadding()
            .drawWithContent { drawContent(); bar.draw(this, list, keys, barColor) },
        state = list,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp + ceo.villa.matty.ui.BottomChrome.listSpace),
    ) {
        item(key = RailDirect) {
            RailItem(selected = selected == RailDirect, unread = false, mentions = dmMentions.toInt(), onClick = { nav.selectSpace(null) }) { sel ->
                Box(Modifier.fillMaxSize().background(if (sel) c.accent else c.pill), contentAlignment = Alignment.Center) {
                    Image(painterResource(R.drawable.ic_launcher_foreground), "Direct messages", modifier = Modifier.size(52.dp),
                        colorFilter = ColorFilter.tint(if (sel) c.onAccent else c.icon))
                }
            }
        }
        item(key = RailDivider) { HorizontalDivider(Modifier.width(32.dp), color = c.selected, thickness = 2.dp) }
        items(teams, key = { it.id }) { t ->
            val u = unreads[t.id]
            RailItem(selected = selected == t.id, unread = u?.unread == true, mentions = u?.mentions?.toInt() ?: 0, onClick = { nav.selectSpace(t.id) }) { _ -> TeamIcon(t) }
        }
        item(key = RailDiscover) {
            RailItem(selected = selected == RailDiscover, unread = false, mentions = 0, onClick = { nav.openRailPage(RailPage.Discover) }) { _ ->
                Box(Modifier.fillMaxSize().background(c.pill), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Explore, "Discover", tint = c.online)
                }
            }
        }
        item(key = RailPlugins) {
            RailItem(selected = selected == RailPlugins, unread = false, mentions = 0, onClick = { nav.openRailPage(RailPage.Plugins) }) { _ ->
                Box(Modifier.fillMaxSize().background(c.pill), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Extension, "Plugins", tint = c.icon)
                }
            }
        }
    }
}

/** The rail's width, and the gap the channel list keeps after it, in every layout. */
val RailWidth = 72.dp
val ChannelPanelGap = 8.dp

private const val RailDivider = "rail:divider"

/**
 * The rail's one selection bar, sliding from button to button on a spring with a little bounce.
 * Where it is comes from the list's own layout as it is drawn, so it follows the rail's scrolling
 * and moves without the rail recomposing: only [progress] animates, and only the drawing reads it.
 */
private class RailBar(initial: String) {
    private var from: String = initial
    /** How far from [from]'s button the slide set off (it may have been mid-way to another). */
    private var fromDelta = 0f
    private var to: String = initial
    private val progress = Animatable(1f)

    /** The middle of [key]'s button in the list's own space, or a place just off the end it's beyond. */
    private fun centre(state: LazyListState, keys: List<String>, key: String): Float? {
        val info = state.layoutInfo
        info.visibleItemsInfo.firstOrNull { it.key == key }?.let { return it.offset - info.viewportStartOffset + it.size / 2f }
        val index = keys.indexOf(key)
        val first = info.visibleItemsInfo.firstOrNull() ?: return null
        if (index < 0) return null
        val height = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        return if (index < first.index) -height / 4 else height + height / 4
    }

    private fun place(state: LazyListState, keys: List<String>): Pair<Float, Float>? {
        val target = centre(state, keys, to) ?: return null
        val start = centre(state, keys, from)?.plus(fromDelta) ?: target
        return start + (target - start) * progress.value to start
    }

    suspend fun moveTo(key: String, state: LazyListState, keys: List<String>) {
        if (key == to) return
        // From wherever the bar is now, mid-slide too, so it never jumps.
        val now = place(state, keys)?.first
        val was = centre(state, keys, to)
        fromDelta = if (now != null && was != null) now - was else 0f
        from = to
        to = key
        progress.snapTo(0f)
        progress.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow))
    }

    fun draw(scope: ContentDrawScope, state: LazyListState, keys: List<String>, color: Color) = with(scope) {
        val (y, start) = place(state, keys) ?: return@with
        val p = progress.value
        // The selected mark's 40dp, stretched a little mid-way and settling back on arrival.
        val stretch = minOf(kotlin.math.abs(y - start), 24.dp.toPx()) * (4 * p * (1 - p)).coerceAtLeast(0f)
        val length = 40.dp.toPx() + stretch
        val w = 4.dp.toPx()
        // Rounded on the inner side only: the outer half is cut off at the rail's edge.
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - w else -w
        clipRect(0f, 0f, size.width, size.height) {
            drawRoundRect(color, topLeft = Offset(x, y - length / 2), size = Size(2 * w, length), cornerRadius = CornerRadius(w))
        }
    }
}

@Composable
private fun RailItem(selected: Boolean, unread: Boolean, mentions: Int, onClick: () -> Unit, content: @Composable (Boolean) -> Unit) {
    val c = Matty.colors
    // Discord's morph: circles become squircles when selected. A pill on the left marks an
    // unread team; the selected one's is the rail's travelling bar (see RailBar).
    val radius by animateDpAsState(if (selected) 16.dp else 26.dp, label = "radius")
    val pill by animateDpAsState(if (unread && !selected) 8.dp else 0.dp, label = "pill")
    Box(Modifier.width(RailWidth).height(52.dp)) {
        Box(Modifier.align(Alignment.CenterStart).width(4.dp).height(pill).background(c.title, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
        Box(Modifier.align(Alignment.Center).size(52.dp).clip(RoundedCornerShape(radius)).clickable(onClick = onClick)) { content(selected) }
        if (mentions > 0) CountBadge(mentions, Modifier.align(Alignment.BottomEnd).padding(end = 6.dp))
    }
}

@Composable
internal fun TeamIcon(t: Team) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val initials = t.displayName.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase()
    if (t.lastTeamIconUpdate > 0) {
        Box(Modifier.fillMaxSize().background(c.pill), contentAlignment = Alignment.Center) {
            Text(initials, color = c.title)
            coil3.compose.AsyncImage(model = repo.client.teamIconUrl(t.id, t.lastTeamIconUpdate), contentDescription = t.displayName,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    } else {
        Box(Modifier.fillMaxSize().background(c.pill), contentAlignment = Alignment.Center) {
            Text(initials, color = c.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ---- channel sidebar ----------------------------------------------------------------------

/**
 * Whether threads are collapsed for the reader ([ceo.villa.matty.data.repo.ChatRepository.collapsedThreads]), followed
 * as it changes: the list stays built, and the setting may be changed on the website meanwhile.
 */
@Composable
private fun threadsCollapsed(): Boolean {
    val repo = LocalRepo.current
    val prefs by repo.preferences.collectAsState()
    val config by repo.config.collectAsState()
    return remember(prefs, config) { repo.collapsedThreads }
}

/** How long a covered list waits before it follows the chat to another team, or to the direct messages. */
private const val FOLLOW_MS = 1000L

@Composable
fun ChannelSidebar(nav: Navigator, modifier: Modifier = Modifier) {
    val repo = LocalRepo.current
    val current by repo.currentTeamId.collectAsState()
    // A conversation opened elsewhere (a tapped notification, a link) brings its team's list. Covered by the
    // chat (OverlappingPanels), that isn't built in the very frame that opens the conversation, but soon after.
    val inSight = LocalListInSight.current
    var shown by remember { mutableStateOf(current) }
    if (inSight) shown = current
    LaunchedEffect(current, inSight) { if (!inSight) { delay(FOLLOW_MS); shown = current } }
    Box(modifier.fillMaxSize().padding(end = ChannelPanelGap).statusBarsPadding().padding(top = 8.dp)
        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(Matty.colors.card)) {
        shown.let { if (it == null) DmSidebar(nav) else TeamSidebar(nav, it) }
    }
}

/**
 * What a list of this panel keeps free at its end, so that its last row scrolls clear of the tab
 * pill: the pill's own 78dp over the navigation bar (three buttons are taller than the gesture
 * bar), a gap, and whatever floats above the pill.
 */
@Composable
private fun roomForTabs(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 94.dp + ceo.villa.matty.ui.BottomChrome.listSpace

@Composable
private fun SearchPill(text: String, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(40.dp).clip(RoundedCornerShape(20.dp)).background(c.pill)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TeamSidebar(nav: Navigator, teamId: String) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val teams by repo.teams.collectAsState()
    val channels by repo.channels.collectAsState()
    val members by repo.members.collectAsState()
    val cats by repo.categories.collectAsState()
    val threads by repo.threads.collectAsState()
    val team = teams.firstOrNull { it.id == teamId }
    val users by repo.users.collectAsState()
    val folds by repo.sidebar.folds.collectAsState()
    val crt = threadsCollapsed()
    val all = cats[teamId].orEmpty()
    // People name the direct messages in it, for a category from A to Z.
    val categories = remember(all, channels, users, teamId) { sidebarSections(all, channels, teamId, repo::channelTitle) }
    val listed = all.any { it.type != CATEGORY_DIRECT }
    var categoryHeld by remember { mutableStateOf<String?>(null) }
    var conversationHeld by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    // Another conversation opened over it (a tapped notification) takes an open menu away with the list,
    // which begins at its top each time it shows.
    WhenListLeaves { categoryHeld = null; conversationHeld = null; list.requestScrollToItem(0) }
    // What the server's modules add after the categories (VillaNET: its voice channels), each asked under its own key.
    val plugins by LocalContext.current.container.plugins.active.collectAsState()
    val sections = plugins.mapNotNull { p -> androidx.compose.runtime.key(p.id) { p.sidebarSection(nav, teamId) } }
    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = roomForTabs())) {
        item {
            // As tall without the button (a server without categories, or before they are read) as with it.
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 8.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(team?.displayName.orEmpty(), style = MaterialTheme.typography.titleLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(repo.siteName, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                }
                // Beside the team's name, as in Matty Plasma.
                if (listed) PillIconButton(Icons.Outlined.Tune, "Edit categories", tint = c.textSecondary) { nav.push(Route.Categories(teamId)) }
            }
            SearchPill("Search ${team?.displayName.orEmpty()}") { nav.push(Route.Search()) }
            ceo.villa.matty.ui.chat.UnsentNote(nav)
            Spacer(Modifier.height(10.dp))
            if (crt) {
                val unreadThreads = threads.count { it.unreadReplies > 0 }
                SidebarRow(
                    icon = { Icon(Icons.Outlined.Forum, null, tint = if (unreadThreads > 0) c.title else c.textSecondary, modifier = Modifier.size(20.dp)) },
                    name = "Threads", unread = unreadThreads > 0, mentions = threads.sumOf { it.unreadMentions }, selected = false, muted = false,
                    said = unreadSaid(unreadThreads > 0, threads.sumOf { it.unreadMentions }),
                ) { nav.openActivity(ceo.villa.matty.ui.activity.ActivityPage.THREADS) }
            }
        }
        categories.forEach { (cat, inside) ->
            // The channels of a server without categories, or while they can't be read: a plain list.
            if (!listed) {
                items(inside, key = { it.id }) { ch -> ChannelRow(nav, ch, crt) { conversationHeld = ch.id } }
                return@forEach
            }
            val isCollapsed = folds[cat.id] ?: cat.collapsed
            // One that only stands in for the server's own has nothing to change.
            val known = all.any { it.id == cat.id }
            item(key = "cat:${cat.id}") {
                SidebarCategoryHeader(categoryTitle(cat), isCollapsed, onHold = if (known) ({ categoryHeld = cat.id }) else null) {
                    if (known) repo.sidebar.fold(teamId, cat.id, !isCollapsed)
                }
            }
            if (inside.isEmpty() && !isCollapsed) item(key = "none:${cat.id}") {
                Text("Nothing here yet. Hold a conversation to move it.", style = MaterialTheme.typography.bodySmall, color = c.textTertiary,
                    modifier = Modifier.padding(start = 32.dp, end = 16.dp, top = 2.dp, bottom = 6.dp))
            }
            items(inside, key = { "${cat.id}:${it.id}" }) { ch ->
                val u = repo.unreadOf(ch, members[ch.id], crt)
                // Collapsed categories still show unread channels, like Mattermost and Discord.
                AnimatedVisibility(!isCollapsed || u.unread || u.mentions > 0 || nav.channelId == ch.id,
                    enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    val hold = { conversationHeld = ch.id }
                    if (ch.isDmOrGm) DmRow(nav, ch, crt, small = true, onHold = hold) else ChannelRow(nav, ch, crt, hold)
                }
            }
        }
        for (section in sections) section(this)
    }
    categoryHeld?.let { id -> CategoryMenu(nav, teamId, id, unseen = remember(all, categories) { unseenCategories(all, categories) }) { categoryHeld = null } }
    conversationHeld?.let { id -> ConversationMenu(nav, id) { conversationHeld = null } }
}

@Composable
private fun ChannelRow(nav: Navigator, ch: Channel, crt: Boolean, onHold: () -> Unit) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val members by repo.members.collectAsState()
    val u = repo.unreadOf(ch, members[ch.id], crt)
    val icon = when {
        ch.isPrivate -> Icons.Outlined.Lock
        ch.isGroup -> Icons.Outlined.Groups
        else -> Icons.Outlined.Tag
    }
    SidebarRow(
        icon = { Icon(icon, null, tint = if (u.unread && !u.muted) c.title else c.textTertiary, modifier = Modifier.size(20.dp)) },
        name = repo.channelTitle(ch),
        unread = u.unread && !u.muted, mentions = u.mentions.toInt(), selected = nav.openChannelId == ch.id, muted = u.muted, onHold = onHold,
        said = unreadSaid(u.unread && !u.muted, u.mentions.toInt()),
    ) { nav.selectChannel(ch.id) }
}

/** Holding a row or a header of the channel list opens what can be done with it; null where there is nothing. */
@Composable
private fun Modifier.sidebarTap(onClickLabel: String? = null, onHold: (() -> Unit)?, onClick: () -> Unit): Modifier {
    if (onHold == null) return clickable(onClickLabel = onClickLabel, onClick = onClick)
    val haptics = LocalHapticFeedback.current
    val settings by LocalContext.current.container.settings.state.collectAsState()
    return combinedClickable(onClickLabel = onClickLabel, onLongClickLabel = "More options", hapticFeedbackEnabled = false, onLongClick = {
        if (settings.haptics) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        onHold()
    }, onClick = onClick)
}

/** A category's header in the channel list: its name in capitals and a chevron that folds it. */
@Composable
internal fun SidebarCategoryHeader(title: String, collapsed: Boolean, onHold: (() -> Unit)? = null, onToggle: () -> Unit) {
    val c = Matty.colors
    val rot by animateFloatAsState(if (collapsed) -90f else 0f, label = "chev")
    Row(
        Modifier.fillMaxWidth().sidebarTap(if (collapsed) "Expand" else "Collapse", onHold, onToggle)
            .semantics { heading(); stateDescription = if (collapsed) "Collapsed" else "Expanded" }
            .padding(start = 12.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ExpandMore, null, tint = c.textTertiary, modifier = Modifier.size(16.dp).rotate(rot))
        Spacer(Modifier.width(4.dp))
        Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = c.textSecondary, fontWeight = FontWeight.SemiBold)
    }
}

/** What is new in a conversation, for a screen reader: null when nothing is. In a [direct] message every new one counts. */
internal fun unreadSaid(unread: Boolean, count: Int, direct: Boolean = false): String? = when {
    count > 0 && direct -> if (count == 1) "1 new message" else "$count new messages"
    count > 0 -> if (count == 1) "Unread, 1 mention" else "Unread, $count mentions"
    unread -> "Unread"
    else -> null
}

/** One row of the channel list: an icon, the name (and a line under it), and its marks at the end. */
@Composable
internal fun SidebarRow(
    icon: @Composable () -> Unit,
    name: String,
    unread: Boolean,
    mentions: Int,
    selected: Boolean,
    muted: Boolean,
    subtitle: String? = null,
    /** In place of [subtitle], for a line that's more than words (a DM's status line). */
    subtitleContent: (@Composable () -> Unit)? = null,
    /** Drawn at the end, before the muted mark and the count (a voice channel's "2/4"). */
    trailing: (@Composable () -> Unit)? = null,
    /** What holding the row opens. */
    onHold: (() -> Unit)? = null,
    /** What a screen reader says for the name's weight and the count ([unreadSaid]). */
    said: String? = null,
    onClick: () -> Unit,
) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).clip(Matty.RowShape)
            .background(if (selected) c.selected else Color.Transparent)
            // Sized (and so clipped) outside the padding: the badges on an avatar's rim overhang it.
            .sidebarTap(onHold = onHold, onClick = onClick)
            // What the weight of the name and the row's fill say to the eye.
            .semantics { if (selected) this.selected = true; if (said != null) stateDescription = said }.animateContentSize().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = when { selected || unread -> c.title; muted -> c.textTertiary; else -> c.textSecondary },
                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (subtitleContent != null) subtitleContent()
            else if (subtitle != null) Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = c.textTertiary)
        }
        trailing?.invoke()
        if (muted) Icon(Icons.Outlined.NotificationsOff, "Muted", tint = c.textTertiary, modifier = Modifier.size(16.dp))
        if (mentions > 0) { Spacer(Modifier.width(6.dp)); CountBadge(mentions, if (said != null) Modifier.clearAndSetSemantics {} else Modifier) }
    }
}

// ---- direct messages ----------------------------------------------------------------------

@Composable
fun DmSidebar(nav: Navigator) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val channels by repo.channels.collectAsState()
    val cats by repo.categories.collectAsState()
    val crt = threadsCollapsed()
    val (favorites, list) = remember(channels, cats) {
        channels.values.filter { it.isDmOrGm }.sortedByDescending { it.lastPostAt }.partition { isFavorite(cats, it) }
    }
    var held by remember { mutableStateOf<String?>(null) }
    val rows = rememberLazyListState()
    WhenListLeaves { held = null; rows.requestScrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), rows, contentPadding = PaddingValues(bottom = roomForTabs())) {
        item {
            Text("Direct messages", style = MaterialTheme.typography.titleLarge, color = c.title,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp))
            SearchPill("Find or start a conversation") { nav.push(Route.NewMessage) }
            ceo.villa.matty.ui.chat.UnsentNote(nav)
            Spacer(Modifier.height(8.dp))
        }
        if (list.isEmpty() && favorites.isEmpty()) item {
            Text("No conversations yet. Start one with anyone on ${repo.siteName}.", color = c.textSecondary,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
        }
        if (favorites.isNotEmpty()) {
            item(key = "favorites") { DmLabel("Favorites") }
            items(favorites, key = { it.id }) { ch -> DmRow(nav, ch, crt) { held = ch.id } }
            if (list.isNotEmpty()) item(key = "others") { DmLabel("Other conversations") }
        }
        items(list, key = { it.id }) { ch -> DmRow(nav, ch, crt) { held = ch.id } }
    }
    held?.let { id -> ConversationMenu(nav, id) { held = null } }
}

/** A header in the list of direct messages, as a category's in a team's list, but with nothing to fold. */
@Composable
private fun DmLabel(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = Matty.colors.textSecondary, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() })
}

@Composable
fun DmRow(
    nav: Navigator, ch: Channel,
    /** Whether threads are collapsed: what is unread in a conversation is counted without them then. */
    crt: Boolean,
    large: Boolean = false,
    /** Among a team's channels, whose rows are lower. */
    small: Boolean = false,
    onHold: (() -> Unit)? = null,
) {
    val repo = LocalRepo.current
    val c = Matty.colors
    val users by repo.users.collectAsState()
    val statuses by repo.statuses.collectAsState()
    val members by repo.members.collectAsState()
    val other = ch.otherUserId(repo.myId)
    val user = other?.let { users[it] }
    val u = repo.unreadOf(ch, members[ch.id], crt)
    // A group has nobody to say it about.
    val facts = ceo.villa.matty.plugins.personOf(if (ch.isGroup) null else other)
    val live = facts.live
    // A custom status ends by the clock: a row that has one looks at it again when the list, kept behind the
    // chat, shows. Only such a row, as each that asks is composed again at every opening.
    if (!user?.props?.get("customStatus").isNullOrBlank()) LocalListInSight.current
    val custom = ownStatus(user, facts)
    val activity = facts.activity
    // A DM's line is the member list's (custom status, what they're playing, live); a group's says who.
    val statusLine = !ch.isGroup && hasStatusLine(custom, live, activity)
    val subtitle = when {
        ch.isGroup -> "${ch.displayName.count { it == ',' } + 1} members"
        statusLine -> null
        user?.isBot == true -> "Bot"
        else -> null
    }
    val selected = nav.openChannelId == ch.id
    val count = if (ch.isDirect && u.unread && !u.muted) maxOf(1, u.mentions.toInt()) else u.mentions.toInt()
    SidebarRow(
        icon = {
            val size = if (large) 44.dp else if (small) 28.dp else 36.dp
            if (ch.isGroup) Box(Modifier.size(size).background(c.pill, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Groups, null, tint = c.icon, modifier = Modifier.size(20.dp))
            } else Avatar(other?.let { repo.avatarUrl(it) }, repo.channelTitle(ch), size,
                // Cut out of the row behind them: the open conversation's row is highlighted.
                status = other?.let { statuses[it] ?: "offline" }, ringColor = if (selected) c.selected else c.card, live = live,
                voice = facts.voice)
        },
        name = repo.channelTitle(ch), unread = u.unread && !u.muted,
        mentions = count, said = unreadSaid(u.unread && !u.muted, count, direct = ch.isDmOrGm),
        selected = selected, muted = u.muted, subtitle = subtitle,
        subtitleContent = if (statusLine) { { StatusLine(custom, live, activity, c.textTertiary) } } else null,
        onHold = onHold,
    ) { nav.selectChannel(ch.id) }
}
