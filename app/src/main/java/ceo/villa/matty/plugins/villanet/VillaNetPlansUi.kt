package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.RectangleShape
import ceo.villa.matty.ui.components.PillIconButton
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.key
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.timeLabel
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.rememberGridOnPage
import ceo.villa.matty.ui.rememberOnPage
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch

// ---- plans --------------------------------------------------------------------------------

/**
 * The day a plan is on, by the calendar where the phone is: "Today", "Tomorrow", the weekday for
 * the rest of the coming week, a date beyond (and for anything already past). By calendar days,
 * not by hours from now: 23:30 tonight is today, 00:30 is tomorrow, though an hour apart.
 */
internal fun planDay(ms: Long, now: Long, zone: java.time.ZoneId): String {
    val day = java.time.Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when (val ahead = java.time.temporal.ChronoUnit.DAYS.between(today, day)) {
        0L -> "Today"
        1L -> "Tomorrow"
        in 2L..6L -> day.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())
        else -> ceo.villa.matty.ui.chat.dateLabel(ms)
    }
}

/** A plan in Up next: its cover, when, what and who, with Watch once somebody in it is on. A tap opens all there is to say of it. */
@Composable
internal fun PlanChip(plugin: VillaNetPlugin, host: PluginHost, p: VnPlan, people: Map<String, VnPersonFacts>, now: Long) {
    val c = Matty.colors
    val access by plugin.access.collectAsState()
    val watch = planWatchOf(p, people, now)
    val ref = p.media?.ref.orEmpty()
    Column(
        Modifier.width(280.dp).clip(Matty.CardShape).background(c.card)
            .clickable(onClickLabel = "Details") { plugin.plans.show(p, inPanel = true) }.padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TitlePicture(plugin, ref, p.category, tallSize(ref), Modifier.size(44.dp, 66.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(planWhen(p, now, watch != null), color = if (watch != null) c.accent else c.textSecondary, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(p.title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("by ${p.who}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PlanFaces(host, p, ring = c.card)
            Spacer(Modifier.weight(1f))
            if (watch != null) WatchPlanButton(plugin, host, p, watch, inPanel = true)
            else if (access?.canWatch == true) JoinButton(plugin, p)
        }
    }
}

/** Opens the stream of whoever of [p] is on the air. */
@Composable
internal fun WatchPlanButton(plugin: VillaNetPlugin, host: PluginHost, p: VnPlan, watch: PlanWatch, inPanel: Boolean) {
    PillButton("Watch", primary = true, height = 36.dp, icon = Icons.Outlined.PlayArrow,
        modifier = Modifier.minimumInteractiveComponentSize().semantics { contentDescription = "Watch ${watch.who} now" }) {
        plugin.plans.watch(host, watch.handle, p.id, inPanel)
    }
}

/** What a plan offers the reader, beside its name. */
internal enum class JoinPill { Yours, Going, Full, Join, Leave }

/**
 * The owner's plan is theirs. Somebody in it can always leave: leaving is open to anybody signed
 * in, so one who has since unlinked can still take their name off. Joining is for a reader who
 * [mayJoin] (linked, or let in with the server's word that they may: [mayDo]), and not when the
 * plan is [full] by the server's own count of the places taken (never the names counted here):
 * the Join it would refuse isn't offered. Anybody else sees who's going.
 */
internal fun joinPillOf(mine: Boolean, mayJoin: Boolean, full: Boolean, joined: Boolean): JoinPill = when {
    mine -> JoinPill.Yours
    joined -> JoinPill.Leave
    !mayJoin -> JoinPill.Going
    full -> JoinPill.Full
    else -> JoinPill.Join
}

/**
 * Join, or the way out for somebody who is in. What went wrong is a notice (in the plan's own
 * sheet, a line there), or with [onTrouble] the caller's to show; it is given null as a try begins.
 */
@Composable
internal fun JoinButton(plugin: VillaNetPlugin, p: VnPlan, height: Dp = 36.dp, onTrouble: ((String?) -> Unit)? = null) {
    val me by plugin.access.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val myId = plugin.repo?.me?.collectAsState()?.value?.id.orEmpty()
    val joined = myId.isNotEmpty() && p.joined.orEmpty().any { it.userId == myId }
    val mine = myId.isNotEmpty() && p.userId == myId
    when (joinPillOf(mine = mine, mayJoin = mayDo(me, CAN_JOIN), full = p.full, joined = joined)) {
        JoinPill.Yours -> Text("Your plan", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
        JoinPill.Going -> Text("${p.joined.orEmpty().size + 1} going", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
        JoinPill.Full -> Text("Full", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { contentDescription = "${p.title} is full" })
        JoinPill.Join, JoinPill.Leave -> PillButton(
            if (joined) "In ✓" else "Join", primary = !joined, height = height, loading = busy,
            modifier = Modifier.minimumInteractiveComponentSize().semantics { contentDescription = if (joined) "You are in on ${p.title}. Leave it" else "Join ${p.who} on ${p.title}" },
        ) {
            busy = true
            onTrouble?.invoke(null)
            scope.launch {
                try {
                    val trouble = plugin.plans.join(p, !joined, quiet = onTrouble != null)
                    if (trouble != null) onTrouble?.invoke(trouble)
                } finally {
                    busy = false
                }
            }
        }
    }
}

/** For a reader whose stream is linked: planning is for streamers. */
@Composable
private fun PlanButton(plugin: VillaNetPlugin) {
    PillButton("Plan a stream", icon = Icons.Outlined.Add, primary = true) { plugin.plans.planNew() }
}

@Composable
internal fun PlansTab(plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot?, snapError: String?, highlight: String?, top: Dp, bottom: Dp) {
    if (snap == null) { SnapshotPending(plugin, snapError, Icons.Outlined.CalendarMonth, top); return }
    val access by plugin.access.collectAsState()
    val linked = access?.linked == true
    val now = rememberNow()
    val plans = plansListed(snap.schedule, now)
    // A link to a plan that has since gone says so, rather than opening on others without a word.
    val gone = highlight != null && isPlanId(highlight) && plans.none { it.id == highlight }
    // When everybody is free stands on top of them all, and of nothing planned as well.
    val freeTimes = freeTimesOffered(access, snap)
    if (freeTimes) KeepFreeTimes(plugin, snap, now, answering = snapError == null)
    DisposableEffect(plugin) { onDispose { plugin.freeTimes.thanksSaid() } }
    val zone = java.time.ZoneId.systemDefault()
    if (plans.isEmpty() && !freeTimes) {
        PanelMessage(Icons.Outlined.CalendarMonth, NOTHING_PLANNED, nothingPlannedWords(gone, linked), top, action = if (linked) { { PlanButton(plugin) } } else null)
        return
    }
    val state = rememberGridOnPage("plans")
    // Its row grows as the first answer comes. Over a plan that a link names it comes with the answer
    // instead: a list keeps its place under a row that is new, so that plan isn't pushed out of sight.
    val free by plugin.freeTimes.free.collectAsState()
    val over = freeTimes && (free != null || plans.none { it.id == highlight })
    val before = (if (over) 1 else 0) + (if (linked) 1 else 0) + (if (gone) 1 else 0)
    // Opened from a plan posted in a chat: that one, scrolled to. Once: back from another tab, the list is where it was left.
    var found by rememberOnPage("plan found") { mutableStateOf<String?>(null) }
    LaunchedEffect(highlight) {
        if (found != highlight) plans.indexOfFirst { it.id == highlight }.takeIf { it >= 0 }?.let { state.scrollToItem(it + before); found = highlight }
    }
    // One column upright, two side by side when there's room.
    LazyVerticalStaggeredGrid(
        StaggeredGridCells.Adaptive(320.dp), state = state,
        contentPadding = PaddingValues(start = 16.dp, top = top, end = 16.dp, bottom = bottom),
        verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (over) item(key = "free", span = StaggeredGridItemSpan.FullLine) { FreeTimesCard(plugin, host, linked, zone) }
        if (plans.isEmpty()) {
            item(key = "none", span = StaggeredGridItemSpan.FullLine) {
                EmptyState(Icons.Outlined.CalendarMonth, NOTHING_PLANNED, nothingPlannedWords(gone, linked), action = if (linked) { { PlanButton(plugin) } } else null)
            }
            return@LazyVerticalStaggeredGrid
        }
        if (linked) item(key = "plan", span = StaggeredGridItemSpan.FullLine) { Row { PlanButton(plugin) } }
        if (gone) item(key = "gone", span = StaggeredGridItemSpan.FullLine) {
            Text(PLAN_GONE, color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 8.dp))
        }
        items(plans, key = { it.id }) { p -> PlanCardRow(plugin, host, p, planWatchOf(p, snap.people, now), now, marked = p.id == highlight) }
    }
}

private const val PLAN_GONE = "That plan has ended or was cancelled."
private const val NOTHING_PLANNED = "Nothing planned"

private fun nothingPlannedWords(gone: Boolean, linked: Boolean): String = when {
    gone -> PLAN_GONE
    linked -> "Say what you will stream and when, and everybody sees it here."
    else -> "When a streamer plans something, it shows up here."
}

/** One plan of the Plans tab: everything at a glance, and a tap for the rest. */
@Composable
private fun PlanCardRow(plugin: VillaNetPlugin, host: PluginHost, p: VnPlan, watch: PlanWatch?, now: Long, marked: Boolean) {
    val c = Matty.colors
    val ref = p.media?.ref.orEmpty()
    Column(
        Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.card)
            .border(if (marked) 2.dp else 0.dp, if (marked) c.accent else Color.Transparent, Matty.CardShape)
            .clickable(onClickLabel = "Details") { plugin.plans.show(p, inPanel = true) }
            .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 8.dp),
    ) {
        Row {
            TitlePicture(plugin, ref, p.category, tallSize(ref), Modifier.size(56.dp, 84.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(planWhen(p, now, watch != null), color = c.accent, style = MaterialTheme.typography.labelLarge)
                Text(p.title, color = c.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(listOf(p.who, planCompany(p.joined.orEmpty())).filter { it.isNotBlank() }.joinToString(" "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // Which title it is: in full when the plan is called something else.
                val about = p.media?.let { m -> if (titleDetails(p.title, p.category, m).about.isEmpty()) listOf(titleKindWords(m.kind), m.year).filter { it.isNotBlank() }.joinToString(" · ") else titleLine(m) } ?: titleKindWords("", p.category)
                if (about.isNotEmpty()) Text(about, color = c.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PlanMenu(plugin, p)
        }
        p.media?.takeIf { it.overview.isNotBlank() }?.let { Text(it.overview, color = c.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, end = 8.dp)) }
        Spacer(Modifier.height(10.dp))
        FlowRow(Modifier.fillMaxWidth().padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            PlanFaces(host, p, ring = c.card, modifier = Modifier.weight(1f))
            if (watch != null) WatchPlanButton(plugin, host, p, watch, inPanel = true)
            JoinButton(plugin, p)
        }
    }
}

/** What else may be done with [p]: changed, shared, cancelled, by whoever may. Nothing for anybody else. */
@Composable
private fun PlanMenu(plugin: VillaNetPlugin, p: VnPlan) {
    val c = Matty.colors
    val tools = planTools(plugin, p)
    if (!tools.any) return
    var open by remember { mutableStateOf(false) }
    Box {
        PillIconButton(Icons.Outlined.MoreVert, "More about ${p.title}") { open = true }
        DropdownMenu(open, { open = false }, shape = RoundedCornerShape(24.dp), containerColor = c.pill) {
            if (tools.share) DropdownMenuItem(
                text = { Text("Share to a channel", color = c.title) }, leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Send, null, tint = c.icon) },
                onClick = { open = false; plugin.plans.askShare(p) },
            )
            if (tools.change) DropdownMenuItem(
                text = { Text("Change plan", color = c.title) }, leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = c.icon) },
                onClick = { open = false; plugin.plans.change(p) },
            )
            if (tools.cancel) DropdownMenuItem(
                text = { Text("Cancel plan", color = c.destructive) }, leadingIcon = { Icon(Icons.Outlined.EventBusy, null, tint = c.destructive) },
                onClick = { open = false; plugin.plans.askCancel(p) },
            )
        }
    }
}

/**
 * A plan posted in a chat. The post holds only which plan it is and when it starts; the rest is
 * the snapshot's, as it is now, so the card follows a change and says when the plan has gone.
 */
@Composable
fun PlanPostCard(plugin: VillaNetPlugin, post: Post, host: PluginHost) {
    val id = post.prop("villanet_plan_id").orEmpty()
    // Not a post the plugin made: its words are all there is to it.
    if (!isPlanId(id)) { Text(post.message, color = Matty.colors.text, style = MaterialTheme.typography.bodyMedium); return }
    val snap by plugin.snapshot.collectAsState()
    val access by plugin.access.collectAsState()
    val now = rememberNow()
    val card = planCardOf(id, post.prop("villanet_plan_starts_at")?.toLongOrNull() ?: 0, snap, now)
    VillaNetColors {
        val c = Matty.colors
        val p = card.plan
        val tap = when {
            p != null -> Modifier.clickable(onClickLabel = "Details") { plugin.plans.show(p, inPanel = false) }
            // Nothing in hand yet, or the plugin isn't answering: the panel says which.
            card.state == PlanState.Waiting -> Modifier.clickable(onClickLabel = "Open ${plugin.displayName()}") { host.openPanel(VILLANET_ID, mapOf("plan" to id)) }
            else -> Modifier
        }
        val live = card.state == PlanState.Live
        val ref = p?.media?.ref.orEmpty()
        Column(Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(Matty.CardShape).background(c.card).then(tap)) {
            if (p != null && ref.isNotEmpty()) TitlePicture(plugin, ref, p.category, "backdrop", Modifier.fillMaxWidth().aspectRatio(2f), shape = RectangleShape, iconSize = 36.dp, inChat = true)
            Column(Modifier.padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${plugin.displayName()} plan", color = c.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    if (live) LiveBadge()
                }
                Spacer(Modifier.height(6.dp))
                if (p == null) {
                    Text(planCardSentence(card.state).orEmpty(), color = c.textTertiary, style = MaterialTheme.typography.bodyMedium)
                    if (card.state == PlanState.Waiting && card.startsAt > 0) Text("${planDate(card.startsAt)}, ${timeLabel(card.startsAt)}", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(categoryIcon(p.category), titleKindWords("", p.category).ifEmpty { null }, tint = c.icon, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(p.title, color = c.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    Text(planLine(p.startsAt, now, live), color = c.accent, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 2.dp))
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        PlanFaces(host, p, ring = c.card)
                        Spacer(Modifier.width(8.dp))
                        Text(listOf(p.who, planCompany(p.joined.orEmpty())).filter { it.isNotBlank() }.joinToString(" "), color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    // Somebody who still has to unlock is offered the stream alone, once it is on: Watch takes them to the lock.
                    if (card.watch != null || access?.canWatch == true) FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        card.watch?.let { WatchPlanButton(plugin, host, p, it, inPanel = false) }
                        if (access?.canWatch == true) JoinButton(plugin, p)
                    }
                }
            }
        }
    }
}
