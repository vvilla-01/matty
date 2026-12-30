package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EventBusy
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.chat.timeLabel
import ceo.villa.matty.ui.components.ActionRow
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.MarkedImage
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.sheetVerticalScroll
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import java.time.ZoneId

internal val PosterShape = RoundedCornerShape(8.dp)

/** The time, kept to the half minute while it is on screen: what says "in 40 min" must not stand still. */
@Composable
internal fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(30_000)
            }
        }
    }
    return now
}

/** The icon of what kind of thing a stream is about; a calendar when nobody said. */
internal fun categoryIcon(category: String): ImageVector = when (category) {
    KIND_MOVIE -> Icons.Outlined.Movie
    KIND_GAME -> Icons.Outlined.SportsEsports
    else -> Icons.Outlined.CalendarMonth
}

/**
 * The picture of the title [ref], as the plugin relays it, over the icon of its kind: what stays
 * when there is no picture, and when the server doesn't give it. Says nothing to a screen reader:
 * the title is always written beside it. [inChat] it has the mark of a message's pictures.
 */
@Composable
internal fun TitlePicture(
    plugin: VillaNetPlugin, ref: String, category: String, size: String, modifier: Modifier,
    shape: Shape = PosterShape, iconSize: Dp = 20.dp, inChat: Boolean = false, onFailed: () -> Unit = {},
) {
    val c = Matty.colors
    val url = if (ref.isEmpty()) null else plugin.asking?.mediaImageUrl(ref, size)
    var failed by remember(url) { mutableStateOf(false) }
    Box(modifier.clip(shape).background(c.selected), contentAlignment = Alignment.Center) {
        Icon(categoryIcon(category), null, tint = c.icon, modifier = Modifier.size(iconSize))
        if (url != null && !failed && inChat) MarkedImage(url, onError = { failed = true; onFailed() })
        else if (url != null && !failed) AsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            onError = { failed = true; onFailed() },
        )
    }
}

/** The people of a plan as small faces, its host first, the rest counted. Their names are written beside them. */
@Composable
internal fun PlanFaces(host: PluginHost, p: VnPlan, ring: Color, modifier: Modifier = Modifier) {
    val people = listOf(VnWatcher(p.userId, p.who)) + p.joined.orEmpty()
    val faces = people.take(4)
    Row(modifier.clearAndSetSemantics {}, verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
            faces.forEach { w ->
                Avatar(if (w.userId.isNotEmpty()) host.repo.avatarUrl(w.userId) else null, w.who, 26.dp, modifier = Modifier.border(2.dp, ring, CircleShape))
            }
        }
        if (people.size > faces.size) Text("+${people.size - faces.size}", color = Matty.colors.textSecondary, style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 6.dp))
    }
}

/** "Fri Oct 17, 20:00 · in 3 days", or that it is on. */
internal fun planLine(startsAt: Long, now: Long, live: Boolean): String =
    "${planDate(startsAt)}, ${timeLabel(startsAt)} · " + if (live) "live now" else planAway(startsAt, now, ZoneId.systemDefault())

/** "Tomorrow · 20:00", "In 40 min · 20:00". */
internal fun planWhen(p: VnPlan, now: Long, live: Boolean): String = planLead(p.startsAt, now, ZoneId.systemDefault(), live) + " · " + timeLabel(p.startsAt)

/** The reader's place in the plugin and on the server, as a plan's buttons need them. */
@Composable
internal fun planTools(plugin: VillaNetPlugin, p: VnPlan): PlanTools {
    val access by plugin.access.collectAsState()
    val self = plugin.repo?.me?.collectAsState()?.value
    return planToolsOf(mine = !self?.id.isNullOrEmpty() && p.userId == self?.id, admin = self?.isSystemAdmin == true, linked = access?.linked == true)
}

/**
 * All there is to say of a planned stream, or of what is on a stream: the picture, the title with
 * its facts, when, who is in, and what may be done with it. A plan is followed while the sheet is
 * open, so a change of its time or of who is in shows here too.
 */
@Composable
internal fun TitleSheet(plugin: VillaNetPlugin, host: PluginHost, about: TitleShown) {
    val snap by plugin.snapshot.collectAsState()
    val now = rememberNow()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val close = { plugin.plans.closeShown() }
    ModalBottomSheet(
        onDismissRequest = close, sheetState = sheet, containerColor = Matty.colors.card,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.sheetVerticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            when (about) {
                is TitleShown.OfPlan -> {
                    val id = about.last.id
                    val listed = snap?.schedule?.firstOrNull { it.id == id }
                    PlanDetails(plugin, host, about, listed ?: about.last, listed = listed != null || snap == null, snap, now)
                }
                is TitleShown.OnStream -> {
                    val s = snap?.streams?.firstOrNull { it.handle == about.handle }
                    val on = s?.nowPlaying ?: about.last
                    val details = titleDetails(on.title, on.category, on.media)
                    TitleHead(plugin, details, live = s != null)
                    Spacer(Modifier.height(12.dp))
                    Text(if (s?.nowPlaying != null) "On ${about.who}'s stream now" else "Was on ${about.who}'s stream", color = Matty.colors.accent, style = MaterialTheme.typography.labelLarge)
                    TitleBody(host, details)
                }
            }
        }
    }
}

@Composable
private fun PlanDetails(plugin: VillaNetPlugin, host: PluginHost, about: TitleShown.OfPlan, p: VnPlan, listed: Boolean, snap: VnSnapshot?, now: Long) {
    val c = Matty.colors
    val plans = plugin.plans
    val access by plugin.access.collectAsState()
    val word by plans.word.collectAsState()
    val watch = if (listed) planWatchOf(p, snap?.people.orEmpty(), now) else null
    val details = titleDetails(p.title, p.category, p.media)
    TitleHead(plugin, details, live = watch != null)
    Spacer(Modifier.height(12.dp))
    if (listed) Text(planLine(p.startsAt, now, watch != null), color = c.accent, style = MaterialTheme.typography.labelLarge)
    else Text(planCardSentence(if (now >= p.startsAt + PLAN_LISTED_MS) PlanState.Ended else PlanState.Cancelled).orEmpty(),
        color = c.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (listed) FlowRow(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        if (watch != null) PillButton("Watch ${watch.who}", icon = Icons.Outlined.PlayArrow, primary = true) { plans.watch(host, watch.handle, p.id, about.inPanel) }
        // A reader who still has to unlock is offered the stream alone, which takes them to the lock.
        if (access?.canWatch == true) JoinButton(plugin, p, height = 48.dp)
    }
    word?.takeIf { it.planId == p.id }?.let {
        Text(it.words, color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
    TitleBody(host, details) {
        val people = listOf(VnWatcher(p.userId, p.who)) + p.joined.orEmpty()
        Text("Who's in · ${people.size}", style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() })
        people.forEachIndexed { i, w -> PersonRow(host, w, planned = i == 0) { plans.closeShown(); host.openUser(w.userId) } }
    }
    val tools = planTools(plugin, p)
    if (listed && tools.any) Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        if (tools.share) ActionRow(Icons.AutoMirrored.Outlined.Send, "Share to a channel") { plans.askShare(p) }
        if (tools.change) ActionRow(Icons.Outlined.Edit, "Change plan") { plans.change(p) }
        if (tools.cancel) ActionRow(Icons.Outlined.EventBusy, "Cancel plan", tint = c.destructive) { plans.askCancel(p) }
    }
}

@Composable
private fun PersonRow(host: PluginHost, w: VnWatcher, planned: Boolean, onOpen: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(enabled = w.userId.isNotEmpty(), onClickLabel = "Open profile", role = Role.Button, onClick = onOpen).heightIn(min = 48.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(if (w.userId.isNotEmpty()) host.repo.avatarUrl(w.userId) else null, w.who, 36.dp, ringColor = c.card)
        Spacer(Modifier.width(12.dp))
        Text(w.who, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (planned) Text("Planned it", style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
    }
}

/** The wide picture, the cover, and what the title is. Plain words where the server has no pictures to give. */
@Composable
private fun TitleHead(plugin: VillaNetPlugin, d: TitleDetails, live: Boolean) {
    val c = Matty.colors
    var wideFailed by remember(d.ref) { mutableStateOf(false) }
    if (d.ref.isNotEmpty() && !wideFailed) {
        Box(Modifier.fillMaxWidth()) {
            TitlePicture(plugin, d.ref, d.category, "backdrop", Modifier.fillMaxWidth().aspectRatio(16f / 9f), shape = VideoShape, iconSize = 40.dp) { wideFailed = true }
            if (live) Box(Modifier.align(Alignment.TopStart).padding(12.dp)) { LiveBadge() }
        }
        Spacer(Modifier.height(16.dp))
    }
    Row {
        TitlePicture(plugin, d.ref, d.category, "cover", Modifier.width(84.dp).aspectRatio(2f / 3f), shape = RoundedCornerShape(12.dp), iconSize = 32.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (d.kind.isNotEmpty()) Text(d.kind, color = c.textSecondary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f, fill = false))
                if (live && (d.ref.isEmpty() || wideFailed)) { Spacer(Modifier.width(8.dp)); LiveBadge() }
            }
            Text(d.headline, color = c.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (d.about.isNotEmpty()) Text(d.about, color = c.text, style = MaterialTheme.typography.bodyMedium)
            if (d.facts.isNotEmpty()) Text(d.facts, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** What the title is about, [between], and where it can be read about, with who the details are from. */
@Composable
private fun TitleBody(host: PluginHost, d: TitleDetails, between: @Composable () -> Unit = {}) {
    val c = Matty.colors
    if (d.overview.isNotEmpty()) Text(d.overview, color = c.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp))
    between()
    d.link?.let { link ->
        Spacer(Modifier.height(12.dp))
        ActionRow(Icons.AutoMirrored.Outlined.OpenInNew, "Open on ${link.name}") { host.openUrl(link.url) }
    }
    if (d.source.isNotEmpty()) Text("Data from ${d.source}", color = c.textTertiary, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 8.dp, top = 8.dp))
}

/** The cover of what is on [s], which opens its details. Nothing on a stream that says nothing, or whose title has no picture. */
@Composable
internal fun OnNowCover(plugin: VillaNetPlugin, s: VnStream, modifier: Modifier = Modifier) {
    val np = s.nowPlaying ?: return
    val ref = np.media?.ref?.ifEmpty { null } ?: return
    Box(
        modifier.size(48.dp).clip(PosterShape).clickable(onClickLabel = "Details", role = Role.Button) { plugin.plans.show(s) }
            .semantics { contentDescription = onNowWords(np) },
        contentAlignment = Alignment.Center,
    ) { TitlePicture(plugin, ref, np.category, tallSize(ref), Modifier.size(32.dp, 48.dp), iconSize = 18.dp) }
}

/** Under the stream being watched: what is on, and a tap for its details. */
@Composable
internal fun OnNowLine(plugin: VillaNetPlugin, s: VnStream) {
    val np = s.nowPlaying ?: return
    val c = Matty.colors
    // Somebody's own words are all there is to them; a title that was looked up has more.
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(enabled = np.media != null, onClickLabel = "Details", role = Role.Button) { plugin.plans.show(s) }
            .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TitlePicture(plugin, np.media?.ref.orEmpty(), np.category, tallSize(np.media?.ref.orEmpty()), Modifier.size(28.dp, 40.dp), iconSize = 18.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(onNowWords(np), color = c.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            np.media?.facts?.takeIf { it.isNotBlank() }?.let { Text(it, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}
