package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.Post
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.theme.Matty
import ceo.villa.matty.ui.theme.VillaNetRedOnBlack
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

// ---- plans --------------------------------------------------------------------------------

private fun planTime(ms: Long): String {
    val d = Date(ms)
    return planDay(ms, System.currentTimeMillis(), java.time.ZoneId.systemDefault()) + " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(d)
}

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

@Composable
internal fun PlanChip(plugin: VillaNetPlugin, p: VnPlan) {
    val c = Matty.colors
    Column(Modifier.width(248.dp).clip(Matty.CardShape).background(c.card).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (p.category == "movie") Icons.Outlined.Movie else Icons.Outlined.CalendarMonth, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(planTime(p.startsAt), color = c.textSecondary, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
        Spacer(Modifier.height(6.dp))
        Text(p.title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("by ${p.who}", color = c.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            JoinButton(plugin, p)
        }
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

@Composable
private fun JoinButton(plugin: VillaNetPlugin, p: VnPlan) {
    val me by plugin.access.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val myId = plugin.repo?.me?.collectAsState()?.value?.id.orEmpty()
    val joined = myId.isNotEmpty() && p.joined.orEmpty().any { it.userId == myId }
    val mine = myId.isNotEmpty() && p.userId == myId
    when (joinPillOf(mine = mine, mayJoin = mayDo(me, CAN_JOIN), full = p.full, joined = joined)) {
        JoinPill.Yours -> Text("Your plan", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
        JoinPill.Going -> Text("${p.joined.orEmpty().size} going", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelLarge)
        JoinPill.Full -> Text("Full", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.semantics { contentDescription = "${p.title} is full" })
        JoinPill.Join, JoinPill.Leave -> PillButton(if (joined) "In ✓" else "Join", primary = !joined, height = 36.dp, loading = busy, modifier = Modifier.minimumInteractiveComponentSize()) {
            busy = true
            val repo = plugin.repo
            scope.launch {
                repo?.runAction(if (joined) "Couldn't leave the plan" else "Couldn't join the plan") {
                    plugin.api?.joinPlan(p.id, !joined)
                    // The change is pushed; this only asks whether it has landed (nearly always
                    // "unchanged"), for the day the socket is down.
                    plugin.refreshStreams()
                }
                busy = false
            }
        }
    }
}

@Composable
internal fun PlansTab(plugin: VillaNetPlugin, snap: VnSnapshot?, snapError: String?, highlight: String?, top: Dp, bottom: Dp) {
    if (snap == null) { SnapshotPending(plugin, snapError, Icons.Outlined.CalendarMonth, top); return }
    val plans = snap.schedule.sortedBy { it.startsAt }
    if (plans.isEmpty()) { PanelMessage(Icons.Outlined.CalendarMonth, "Nothing planned", "Plans made in ${plugin.displayName()} on the web show up here.", top); return }
    val c = Matty.colors
    val state = rememberLazyStaggeredGridState()
    // Opened from a plan posted in a chat: that one, scrolled to.
    LaunchedEffect(highlight) { plans.indexOfFirst { it.id == highlight }.takeIf { it >= 0 }?.let { state.scrollToItem(it) } }
    // One column upright, two side by side when there's room.
    LazyVerticalStaggeredGrid(
        StaggeredGridCells.Adaptive(320.dp), state = state,
        contentPadding = PaddingValues(start = 16.dp, top = top, end = 16.dp, bottom = bottom),
        verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(plans, key = { it.id }) { p ->
            MattyCard(Modifier.fillMaxWidth().border(if (p.id == highlight) 2.dp else 0.dp, if (p.id == highlight) VillaNetRedOnBlack else Color.Transparent, Matty.CardShape)) {
                Text(planTime(p.startsAt), color = VillaNetRedOnBlack, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Text(p.title, color = c.title, style = MaterialTheme.typography.titleMedium)
                Text("${p.who} · ${p.category.replaceFirstChar { it.uppercase() }}", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                p.media?.takeIf { it.overview.isNotBlank() }?.let { Text(it.overview, color = c.textTertiary, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    p.joined.orEmpty().take(6).forEachIndexed { i, w ->
                        Avatar(if (w.userId.isNotEmpty()) plugin.repo?.avatarUrl(w.userId) else null, w.who, 26.dp,
                            modifier = Modifier.offset(x = (-8 * i).dp).border(2.dp, c.card, CircleShape))
                    }
                    Spacer(Modifier.weight(1f))
                    JoinButton(plugin, p)
                }
            }
        }
    }
}

@Composable
fun PlanPostCard(plugin: VillaNetPlugin, post: Post, host: PluginHost) {
    val c = Matty.colors
    val id = post.prop("villanet_plan_id").orEmpty()
    val snap by plugin.snapshot.collectAsState()
    val plan = snap?.schedule?.firstOrNull { it.id == id }
    val startsAt = plan?.startsAt ?: post.prop("villanet_plan_starts_at")?.toLongOrNull() ?: 0
    // Live by the server's own account of who is on the air (never their 24/7 channel).
    val liveNow = plan != null && !snap?.people?.get(plan.userId)?.live.isNullOrEmpty() && startsAt <= System.currentTimeMillis()
    Column(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(Matty.CardShape).background(c.card)
            .clickable { host.openPanel(VILLANET_ID, mapOf("plan" to id)) }.padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📅 ${plugin.displayName()} plan", color = c.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            if (liveNow) LiveBadge()
        }
        Spacer(Modifier.height(6.dp))
        if (plan == null) {
            Text(if (snap == null) "Loading…" else "This plan has ended or was cancelled", color = c.textTertiary, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(plan.title, color = c.title, style = MaterialTheme.typography.titleMedium)
            Text("${planTime(plan.startsAt)} · ${plan.who}", color = VillaNetRedOnBlack, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${plan.joined.orEmpty().size} going", color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                JoinButton(plugin, plan)
            }
        }
    }
}
