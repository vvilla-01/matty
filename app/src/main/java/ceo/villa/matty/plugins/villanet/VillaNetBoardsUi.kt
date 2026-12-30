package ceo.villa.matty.plugins.villanet

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import ceo.villa.matty.plugins.PersonAward
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.EmptyState
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.home.AwardBadges
import ceo.villa.matty.ui.home.LevelChip
import ceo.villa.matty.ui.theme.Matty
import coil3.compose.AsyncImage
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

// ---- boards -------------------------------------------------------------------------------

/** Where the boards are scrolled to: each its own list, and the row of their chips, which is one for them all. */
@Stable
internal class BoardsPlace(val chips: ScrollState, private val lists: Map<BoardTab, LazyListState>) {
    fun list(board: BoardTab): LazyListState = lists.getValue(board)

    /** How far [board]'s list has moved the room it keeps for the chips from where that begins; null once it is scrolled away. */
    fun chipsAt(board: BoardTab): Int? = list(board).layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.offset
}

@Composable
internal fun rememberBoardsPlace(): BoardsPlace {
    val chips = rememberScrollState()
    val lists = BoardTab.entries.associateWith { rememberLazyListState() }
    return remember(chips) { BoardsPlace(chips, lists) }
}

/** One board, a page of the panel; null while the boards aren't read, which it says. [onClip] opens a clip. */
@Composable
internal fun BoardPage(
    plugin: VillaNetPlugin, host: PluginHost, snap: VnSnapshot?, snapError: String?, pages: PanelPages, board: BoardTab?, place: BoardsPlace,
    top: Dp, bottom: Dp, onClip: (String) -> Unit,
) {
    val held by plugin.boards.collectAsState()
    if (snap == null) { SnapshotPending(plugin, snapError, Icons.Outlined.EmojiEvents, top); return }
    val boards = held.boards
    if (boards == null || board == null) {
        val failed = held.error
        if (failed == null || boards != null) CenteredLoading(Modifier.padding(top = top))
        else PanelMessage(Icons.Outlined.EmojiEvents, "The boards aren't loading", plugin.repo?.failureText("Couldn't load the boards", failed) ?: "Couldn't load the boards", top) {
            PillButton("Try again") { plugin.reloadBoards() }
        }
        return
    }
    val access by plugin.access.collectAsState()
    val me = host.repo.myId
    // A readable column, centred when the window is wide.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = BOARD_WIDTH).fillMaxWidth(), state = place.list(board),
            contentPadding = PaddingValues(start = 16.dp, top = top, end = 16.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // The chips are over the pages, in the room this leaves them: see [BoardsOver].
            if (pages.boards.size > 1) item(key = "chips") { Spacer(Modifier.height(CHIPS_HEIGHT)) }
            when (board) {
                BoardTab.Streamers -> streamers(host, snap, boards, me)
                BoardTab.Snoopers -> snoopers(host, snap, boards, me, nameOf(access))
                BoardTab.Clippers -> item(key = "clipper") {
                    ClipperBoard(host, boards.bestClipper, me) { id ->
                        if (access?.canWatch == true) BestClipLine(plugin, id, snap.clips?.version, onClip)
                    }
                }
                BoardTab.Chat -> chat(host, snap, boards, me)
                BoardTab.Achievements -> achievements(host, boards, me)
                BoardTab.You -> item(key = "you") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { YouAwardsSection(plugin, host, open = pages.board == board) }
                }
            }
        }
    }
}

/**
 * Over the panel's pages while a board is on screen: the boards' chips, one row for them all. It
 * comes in from Plans with the first board and scrolls up and down with the open one, but from one
 * board to the next only the boards move, and the next chip lights up.
 */
@Composable
internal fun BoardsOver(plugin: VillaNetPlugin, pages: PanelPages, place: BoardsPlace, top: Dp) {
    if (!pages.boardsShow) return
    // The boards are not in the snapshot: the plugin reads them as the panel opens, and again
    // each minute while one is on screen, since their seconds tick.
    DisposableEffect(plugin) {
        plugin.boardsShown(true)
        onDispose { plugin.boardsShown(false) }
    }
    // Boards opens the board last looked at, on this device: one that a swipe came to as well.
    val board = pages.board
    val held by plugin.boards.collectAsState()
    LaunchedEffect(board, held.boards, pages.boards) { if (board != null && board != pages.byButton()) plugin.awards.notes.board = board.name }
    // One board needs no chips, and until there are any there is nothing to choose.
    val tabs = pages.boards
    if (tabs.size < 2) return
    val nearest = pages.nearest ?: tabs.first()
    val scrolled = place.list(board ?: nearest)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        BoardChips(
            tabs, nearest, board, place.chips,
            Modifier.widthIn(max = BOARD_WIDTH).fillMaxWidth()
                .layout { chips, room ->
                    val p = chips.measure(room)
                    layout(p.width, p.height) {
                        val at = pages.strip.at
                        val from = floor(at).toInt()
                        // Each board has them as high up as its list is scrolled: on the way, from where one has them to where the other does.
                        val gone = -top.roundToPx() - p.height
                        fun up(page: Int) = pages.boardAt(page)?.let(place::chipsAt) ?: gone
                        val y = if (at <= BOARDS) up(BOARDS) else lerp(up(from), up(ceil(at).toInt()), at - from)
                        if (y > gone) p.placeRelative(((BOARDS - at).coerceAtLeast(0f) * pages.strip.width).roundToInt(), top.roundToPx() + y)
                    }
                }
                // Read before the board they choose, and a finger on them scrolls it as anywhere else.
                .semantics { isTraversalGroup = true; traversalIndex = -1f }
                .scrollable(scrolled, Orientation.Vertical, reverseDirection = true)
                .padding(horizontal = 16.dp),
        ) { to ->
            // The chips stay where the finger found them.
            if (board != null && to != board) place.list(board).let { place.list(to).requestScrollToItem(it.firstVisibleItemIndex, it.firstVisibleItemScrollOffset) }
            pages.goTo(to)
        }
    }
}

/** As wide as a board gets. */
private val BOARD_WIDTH = 640.dp

/** The boards' chips with what is over and under them: the room each board's list leaves for them. */
private val CHIPS_HEIGHT = 50.dp

/**
 * The boards' own tabs, which scroll sideways when they are wider than the phone, to the window's
 * edge. The [chosen] one is always in view, and the start of the next one with it: cut off just
 * after a tab, nothing would say that there are more.
 */
@Composable
private fun BoardChips(tabs: List<BoardTab>, chosen: BoardTab, open: BoardTab?, row: ScrollState, modifier: Modifier, onChoose: (BoardTab) -> Unit) {
    val widths = remember { mutableStateMapOf<BoardTab, Int>() }
    val density = LocalDensity.current
    val start = with(density) { 16.dp.roundToPx() + tabs.takeWhile { it != chosen }.sumOf { (widths[it] ?: 0) + 8.dp.roundToPx() } }
    val end = start + (widths[chosen] ?: 0)
    // By the row's own state, not a BringIntoViewRequester: that offers what the row has no room for
    // to what is around it, as a finger's scroll does, and around it a swipe turns the panel's pages.
    // Again once the board is [open]: a finger that turned the page from this very row held it until then.
    LaunchedEffect(start, end, row.viewportSize, open) {
        if (row.viewportSize > 0 && chosen in widths) {
            val to = inView(row.value, row.viewportSize, start, end, with(density) { TAB_PEEK.roundToPx() }).coerceIn(0, row.maxValue)
            if (to != row.value) row.animateScrollTo(to)
        }
    }
    Row(
        modifier.bleed(16.dp).height(CHIPS_HEIGHT).horizontalScroll(row).selectableGroup().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { t ->
            Box(Modifier.onSizeChanged { widths[t] = it.width }) { ChipPill(t.label, selected = chosen == t, role = Role.Tab) { onChoose(t) } }
        }
    }
}

/** How far a row that shows [view] pixels from [now] on has to be scrolled to show what lies at [start] to [end], and [peek] on either side. */
internal fun inView(now: Int, view: Int, start: Int, end: Int, peek: Int): Int = when {
    start - peek < now -> start - peek
    end + peek > now + view -> end + peek - view
    else -> now
}

/** How much of the tabs beside the chosen one is in view with it. */
private val TAB_PEEK = 32.dp

/** A board's name, and what it comes to in a line. */
@Composable
private fun BoardHead(title: String, sub: String?, modifier: Modifier = Modifier) {
    val c = Matty.colors
    Column(modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 4.dp)) {
        Text(title, color = c.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        if (sub != null) Text(sub, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun BoardNote(text: String) {
    Text(text, color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
}

private fun LazyListScope.nobody(title: String, body: String? = null) = item(key = "nobody") { EmptyState(Icons.Outlined.EmojiEvents, title, body) }

/**
 * The awards somebody shows beside their name, on a board that draws [but] itself: a crown is not
 * drawn twice on the row it was won with.
 */
internal fun boardAwards(snap: VnSnapshot, userId: String, but: String? = null): List<PersonAward> =
    VillaNetAwardLogic.beside(snap.people?.get(userId)?.awards.orEmpty().filter { it.id != but })

/** One board of hours: its name and total, everybody on it with the leader's time as the measure, and how many more there are. */
private fun LazyListScope.hoursBoard(
    key: String, title: String, leaders: List<VnLeader>, total: Int, one: String, host: PluginHost, snap: VnSnapshot, me: String,
    award: String? = null, medal: (Int) -> AwardMark.Art? = { null }, medalSaid: String? = null,
) {
    if (leaders.isEmpty()) return
    item(key = "$key-head") { BoardHead(title, hoursBoardSub(leaders, total, one)) }
    val most = leaders.maxOf { it.seconds }
    itemsIndexed(leaders, key = { i, _ -> "$key-$i" }) { _, l ->
        PersonRow(
            host, l.userId, l.title, mine = l.userId.isNotEmpty() && l.userId == me,
            awards = boardAwards(snap, l.userId, but = award),
            figure = VillaNetAwardLogic.duration(l.seconds), figureSaid = durationSaid(l.seconds),
            // The Twitch part is already in the total.
            below = twitchPart(l), share = boardShare(l.seconds, most),
        ) { Place(l.rank, medal(l.rank), medalSaid) }
    }
    boardFoot(leaders.size, total)?.let { foot -> item(key = "$key-foot") { BoardNote(foot) } }
}

private fun LazyListScope.streamers(host: PluginHost, snap: VnSnapshot, b: VnBoards, me: String) {
    val medals = medalRows(b.monthMedals)
    if (b.month.isEmpty() && b.allTime.isEmpty() && medals.isEmpty()) {
        nobody("Nobody has streamed yet", "Stream here to get on the board.")
        return
    }
    hoursBoard("month", b.monthLabel.ifBlank { "This month" }, b.month, b.monthTotal, "streamer", host, snap, me, award = "month", medal = VillaNetAwardLogic::monthMedal)
    hoursBoard("all", "All time", b.allTime, b.allTimeTotal, "streamer", host, snap, me, award = "alltime", medal = VillaNetAwardLogic::allTimeMedal)
    // What was won in the months that are over, after what is being won now.
    if (medals.isNotEmpty()) {
        item(key = "medals-head") { BoardHead("Monthly medals", medalsSub(medals)) }
        itemsIndexed(medals, key = { i, _ -> "medals-$i" }) { _, row -> MedalsRow(host, row, mine = row.userId.isNotEmpty() && row.userId == me) }
    }
}

private fun LazyListScope.snoopers(host: PluginHost, snap: VnSnapshot, b: VnBoards, me: String, name: String) {
    if (b.watchMonth.isEmpty() && b.watchAllTime.isEmpty()) nobody("Nobody has snooped yet")
    hoursBoard("watch-month", b.monthLabel.ifBlank { "This month" }, b.watchMonth, b.watchMonthTotal, "snooper", host, snap, me)
    // The one medal here is the Top Snooper's.
    hoursBoard("watch-all", "All time", b.watchAllTime, b.watchAllTimeTotal, "snooper", host, snap, me,
        award = "snooper", medal = VillaNetAwardLogic::snooperMedal, medalSaid = "Top Snooper")
    item(key = "watch-note") {
        BoardNote("Time spent watching other people's streams here, by people who have linked their stream and, while an admin lets everybody in, by every member. Several at once count once. Your own stream and 24/7 channels never count.")
    }
    if (b.fansOn) {
        item(key = "fans-head") { BoardHead("Biggest fans", "Who has watched each streamer most in $name, counted while the cards show who is watching.") }
        val rows = fanRows(b.fans)
        if (rows.isEmpty()) item(key = "fans-none") { BoardNote("Nobody has watched anybody for an hour yet.") }
        itemsIndexed(rows, key = { i, _ -> "fans-$i" }) { _, f -> FanRow(host, f, me) }
    }
}

private fun LazyListScope.chat(host: PluginHost, snap: VnSnapshot, b: VnBoards, me: String) {
    if (b.chat.isEmpty()) {
        nobody("Nobody has XP yet", "Messages in channels earn it.")
        return
    }
    item(key = "chat-head") { BoardHead("Most XP", chatBoardSub(b.chat, b.chatTotal)) }
    val most = b.chat.maxOf { it.xp }
    itemsIndexed(b.chat, key = { i, _ -> "chat-$i" }) { _, l -> ChatBoardRow(host, snap, l, me, most) }
}

private fun LazyListScope.achievements(host: PluginHost, b: VnBoards, me: String) {
    if (b.achievements.isEmpty()) {
        nobody("Nobody has an achievement yet", "The first comes at 10 hours streamed or watched.")
        return
    }
    itemsIndexed(b.achievementKinds, key = { i, _ -> "ladder-$i" }) { _, kind -> LadderCard(host, kind, b.achievements, me) }
}

// ---- rows ---------------------------------------------------------------------------------

/** How a row of a board is laid out and pressed; the reader's own is lit. */
@Composable
private fun BoardRow(mine: Boolean, onClick: (() -> Unit)?, content: @Composable RowScope.() -> Unit) {
    val c = Matty.colors
    val lit = if (mine) Modifier.background(c.accent.copy(alpha = 0.14f)).border(1.dp, c.accent.copy(alpha = 0.55f), Matty.RowShape) else Modifier
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).then(lit)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = "Open profile", onClick = onClick) else Modifier.semantics(mergeDescendants = true) {})
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, content = content,
    )
}

/** Opens [userId]'s profile, or null for a row that is nobody's account. */
private fun profileOf(host: PluginHost, userId: String): (() -> Unit)? = if (userId.isEmpty()) null else ({ host.openUser(userId) })

/** A place on a board: its medal, when it has one, or its number. */
@Composable
private fun Place(rank: Int, medal: AwardMark.Art?, medalSaid: String? = null) {
    val said = ordinal(rank) + if (medal != null && medalSaid != null) ", $medalSaid" else ""
    Box(Modifier.width(36.dp).clearAndSetSemantics { contentDescription = said }, contentAlignment = Alignment.CenterStart) {
        if (medal != null) Mark(medal, 30.dp)
        else Text("$rank", color = Matty.colors.textSecondary, style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
    }
}

/** "You", on the reader's own row. */
@Composable
private fun YouMark() {
    val c = Matty.colors
    Text(
        "You", color = c.title, maxLines = 1, softWrap = false,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold),
        modifier = Modifier.padding(start = 6.dp).background(c.accent.copy(alpha = 0.3f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** Somebody's name on a board: in the colour they chose, then [after], the awards they show, and "You" for the reader. */
@Composable
private fun BoardName(name: String, userId: String, mine: Boolean, awards: List<PersonAward>, modifier: Modifier = Modifier, after: @Composable () -> Unit = {}) {
    val c = Matty.colors
    val chosen = chosenNameColor(userId, c.background)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = chosen ?: c.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (mine) YouMark()
        after()
        AwardBadges(awards, 14.sp, leaves = PANEL_NAME_LEAST)
    }
}

/** How far a row's figure is of the leader's. Said by the figure itself, so not read out. */
@Composable
private fun ShareBar(share: Float, modifier: Modifier = Modifier) {
    val c = Matty.colors
    Box(modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.selected).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(c.accent))
    }
}

/** A person on a board: [lead] (their place), who they are, their [figure], the bar beside the leader's, and a line [below]. */
@Composable
private fun PersonRow(
    host: PluginHost, userId: String, name: String, mine: Boolean, awards: List<PersonAward>, figure: String, figureSaid: String,
    below: String?, share: Float, afterName: @Composable () -> Unit = {}, lead: @Composable () -> Unit,
) {
    val c = Matty.colors
    // In large text the figure goes under the name, which it would otherwise leave no room for.
    val under = LocalDensity.current.fontScale > 1.3f
    val amount: @Composable (Modifier) -> Unit = { m ->
        Text(figure, color = c.textSecondary, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, modifier = m.semantics { contentDescription = figureSaid })
    }
    BoardRow(mine, profileOf(host, userId)) {
        lead()
        Avatar(if (userId.isNotEmpty()) host.repo.avatarUrl(userId) else null, name, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BoardName(name, userId, mine, awards, Modifier.weight(1f), afterName)
                if (!under) amount(Modifier.padding(start = 8.dp))
            }
            if (under) amount(Modifier)
            ShareBar(share, Modifier.padding(top = 5.dp))
            if (below != null) Text(below, color = c.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 3.dp))
        }
    }
}

/** A row of the Chat board: the place, who, their level, and their XP. No medals: a level is not a place. */
@Composable
private fun ChatBoardRow(host: PluginHost, snap: VnSnapshot, l: VnChatRow, me: String, most: Long) {
    val c = Matty.colors
    val xp = "${thousands(l.xp)} XP"
    PersonRow(
        host, l.userId, l.title.ifBlank { boardName(l.displayName, l.username) }, mine = l.userId.isNotEmpty() && l.userId == me,
        awards = boardAwards(snap, l.userId), figure = xp, figureSaid = xp, below = null, share = boardShare(l.xp, most),
        afterName = { LevelChip(l.level, c.textSecondary) },
    ) { Place(l.rank, null) }
}

/** Somebody's podiums in the months that have ended, as a calendar and a count for each place they took. */
@Composable
private fun MedalsRow(host: PluginHost, row: MedalRow, mine: Boolean) {
    // In large text the counts go under the name, which they would otherwise leave no room for.
    val under = LocalDensity.current.fontScale > 1.3f
    BoardRow(mine, profileOf(host, row.userId)) {
        Avatar(if (row.userId.isNotEmpty()) host.repo.avatarUrl(row.userId) else null, row.name, 32.dp)
        Spacer(Modifier.width(10.dp))
        if (under) Column(Modifier.weight(1f)) {
            BoardName(row.name, row.userId, mine, emptyList())
            Row(verticalAlignment = Alignment.CenterVertically) { row.places.forEachIndexed { i, months -> if (months.isNotEmpty()) MedalCount(i + 1, months) } }
        } else {
            BoardName(row.name, row.userId, mine, emptyList(), Modifier.weight(1f))
            // A place never taken keeps its column, empty, so the three line up down the list.
            row.places.forEachIndexed { i, months -> MedalCount(i + 1, months, Modifier.widthIn(min = 46.dp).padding(start = 6.dp)) }
        }
    }
}

@Composable
private fun MedalCount(rank: Int, months: List<String>, modifier: Modifier = Modifier.padding(end = 10.dp)) {
    Row(
        modifier.clearAndSetSemantics { if (months.isNotEmpty()) contentDescription = VillaNetAwardLogic.tallySaid(rank, months) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (months.isEmpty()) return@Row
        VillaNetAwardLogic.monthMedal(rank)?.let { Mark(it, 20.dp) }
        Text("×${months.size}", color = Matty.colors.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 2.dp))
    }
}

/** A streamer's biggest fan: the fan, whose, and for how long. Lit for the reader on either side of it. */
@Composable
private fun FanRow(host: PluginHost, f: VnFan, me: String) {
    val c = Matty.colors
    BoardRow(mine = me.isNotEmpty() && (f.fanId == me || f.streamerId == me), profileOf(host, f.fanId)) {
        FanFace(if (f.fanId.isNotEmpty()) host.repo.avatarUrl(f.fanId) else null, f.fan, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            BoardName(f.fan, f.fanId, mine = me.isNotEmpty() && f.fanId == me, awards = emptyList())
            val whose = chosenNameColor(f.streamerId, c.background) ?: c.text
            Text(
                buildAnnotatedString {
                    append("Biggest fan of ")
                    withStyle(SpanStyle(color = whose)) { append(f.streamer) }
                },
                color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Text("${f.hours} h", color = c.textSecondary, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = VillaNetAwardLogic.hoursInWords(f.hours) })
    }
}

/** The one Best Clipper, their score, and [best], their most upvoted clip's line; or that nobody holds it. */
@Composable
private fun ClipperBoard(host: PluginHost, holder: VnBestClipper?, me: String, best: @Composable (String) -> Unit) {
    val c = Matty.colors
    Column(Modifier.fillMaxWidth()) {
        BoardHead("Best Clipper", "Most upvotes on their clips, all time. A tie keeps the holder.")
        if (holder == null) {
            EmptyState(Icons.Outlined.EmojiEvents, "Nobody holds it yet", "The upvotes on people's clips decide it.")
            return@Column
        }
        val name = boardName(holder.displayName, holder.username)
        val mine = holder.userId.isNotEmpty() && holder.userId == me
        BoardRow(mine, profileOf(host, holder.userId)) {
            VillaNetAwardLogic.badge(VnAwardBeside(kind = "clipper"))?.let { Box(Modifier.width(36.dp)) { Mark(it, 30.dp) } }
            Avatar(if (holder.userId.isNotEmpty()) host.repo.avatarUrl(holder.userId) else null, name, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                BoardName(name, holder.userId, mine, awards = emptyList())
                Text(clipperScore(holder.upvotes, holder.clips), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        holder.bestClip?.id?.takeIf { it.isNotEmpty() }?.let { best(it) }
    }
}

/** "142 upvotes · 9 clips". */
internal fun clipperScore(upvotes: Int, clips: Int): String =
    counted(upvotes.toLong().coerceAtLeast(0), "upvote") + " · " + counted(clips.toLong().coerceAtLeast(0), "clip")

/**
 * The Best Clipper's best clip, with Watch. What it is called and its count are asked for as the
 * board is shown, and again when the clips have changed ([version]); until they are here, and for
 * a clip that has gone or can't be read, there is no line at all.
 */
@Composable
private fun BestClipLine(plugin: VillaNetPlugin, id: String, version: String?, onWatch: (String) -> Unit) {
    val c = Matty.colors
    val clip by produceState<VnClip?>(null, plugin, id, version) {
        when (val answer = plugin.openClip(id)) {
            is ClipOpen.Found -> value = answer.clip
            // It didn't answer, which says nothing of the clip: what is shown stays.
            is ClipOpen.Failed -> {}
            else -> value = null
        }
    }
    val shown = clip?.takeIf { it.id == id } ?: return
    val title = shown.title.ifBlank { "Untitled clip" }
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(Matty.RowShape).background(c.card)
            .clickable(onClickLabel = "Watch") { onWatch(id) }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
            AsyncImage(model = plugin.api?.clipPicture(shown.id, shown.thumb), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Icon(Icons.Outlined.PlayArrow, null, tint = Color.White, modifier = Modifier.size(28.dp).background(Color(0x99000000), CircleShape).padding(3.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Their best clip", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            Text(title, color = c.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = counted(shown.upvotes.toLong(), "upvote") }, verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ThumbUp, null, tint = c.textSecondary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("${shown.upvotes}", color = c.textSecondary, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** One family of achievements as a ladder: its coin at the highest step anybody holds, what it counts, and who stands on each step. */
@Composable
private fun LadderCard(host: PluginHost, kind: VnAchievementKind, holders: List<VnAchiever>, me: String) {
    val c = Matty.colors
    MattyCard(Modifier.fillMaxWidth().padding(bottom = 6.dp), padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Mark(VillaNetAwardLogic.coin(kind.id, highestStep(kind, holders).coerceAtLeast(1)), 34.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(familyHead(kind), color = c.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(familySub(kind, holders), color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(8.dp))
        ladder(kind, holders).forEach { rung -> RungRow(host, kind, rung, me) }
    }
}

/** The people named on a step before the rest are counted; a tap shows them all. */
internal const val RUNG_PEOPLE = 24

@Composable
private fun ColumnScope.RungRow(host: PluginHost, kind: VnAchievementKind, rung: Rung, me: String) {
    val c = Matty.colors
    var all by rememberSaveable(kind.id, rung.tier) { mutableStateOf(false) }
    // A step nobody has reached stays, quieter: the ladder says how far it goes.
    Row(Modifier.fillMaxWidth().align(Alignment.Start).heightIn(min = 36.dp).padding(vertical = 2.dp).alpha(if (rung.people.isEmpty()) 0.6f else 1f)) {
        Row(
            Modifier.heightIn(min = 32.dp).widthIn(min = 104.dp).clearAndSetSemantics { contentDescription = stepName(kind, rung.tier) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Mark(VillaNetAwardLogic.coin(kind.id, rung.tier), 22.dp)
            Spacer(Modifier.width(8.dp))
            Text(stepShort(kind, rung.step), color = c.text, style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(8.dp))
        if (rung.people.isEmpty()) {
            Box(Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) { Text("Nobody yet", color = c.textTertiary, style = MaterialTheme.typography.bodySmall) }
        } else FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val shown = if (all) rung.people else rung.people.take(RUNG_PEOPLE)
            shown.forEach { p -> RungPerson(host, p, mine = p.userId.isNotEmpty() && p.userId == me) }
            if (shown.size < rung.people.size) Box(
                Modifier.heightIn(min = 32.dp).clip(CircleShape).clickable { all = true }.padding(horizontal = 8.dp), contentAlignment = Alignment.Center,
            ) { Text("${rung.people.size - shown.size} more", color = c.textSecondary, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
private fun RungPerson(host: PluginHost, p: VnAchiever, mine: Boolean) {
    val c = Matty.colors
    val name = boardName(p.displayName, p.username)
    Row(
        Modifier.heightIn(min = 32.dp).clip(CircleShape).background(if (mine) c.accent.copy(alpha = 0.3f) else Color.Transparent)
            .clickable(enabled = p.userId.isNotEmpty(), onClickLabel = "Open profile") { host.openUser(p.userId) }
            .semantics { if (mine) contentDescription = "$name, you" }
            .padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(if (p.userId.isNotEmpty()) host.repo.avatarUrl(p.userId) else null, name, 20.dp)
        Spacer(Modifier.width(6.dp))
        Text(name, color = if (mine) c.title else c.text, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.widthIn(max = 160.dp))
    }
}
