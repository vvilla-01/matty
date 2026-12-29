package ceo.villa.matty.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.session.SystemWideNotification
import ceo.villa.matty.ui.chat.InlineMarkdown
import ceo.villa.matty.ui.chat.Markdown
import ceo.villa.matty.ui.chat.readable
import ceo.villa.matty.ui.chat.shownText
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.sheetVerticalScroll
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** What it is called wherever it is named: Mattermost's own words, as the Matty Plugin's announcements are something else. */
internal const val SYSTEM_WIDE = "System-wide notification"

/** How much of the text the bar reads, which shows two lines of it: more than fits on the widest screen. */
internal const val BAR_READS = 1_000

/** How much of it the sheet reads: as much as Mattermost's longest message. The admin's box has no limit at all. */
internal const val SHEET_READS = 16_383

/** What is at the top of the screen, for whatever else has to know. */
object TopChrome {
    /** Room the system-wide notification's bar takes under the status bar, 0 while there is none. */
    var barRoom by mutableStateOf(0.dp)
        internal set

    /** How many views have the whole screen now ([TakesWholeScreen]). */
    internal var wholeScreens by mutableIntStateOf(0)
}

/** The view this is called in has the whole screen (a stream in full): the bar isn't there meanwhile, and leaves no gap. */
@Composable
fun TakesWholeScreen() = DisposableEffect(Unit) {
    TopChrome.wholeScreens++
    onDispose { TopChrome.wholeScreens-- }
}

/** The text as the bar has it: on one line, and no more of it than the bar reads. */
internal fun barText(text: String): String = readable(text, BAR_READS).replace(Regex("\\s+"), " ").trim()

/** The text as the sheet has it, with its line breaks. */
internal fun sheetText(text: String): String = readable(text, SHEET_READS).replace("\r\n", "\n").trim()

/**
 * What a screen reader says of the bar: its words without the signs of Markdown. An emoji of the
 * server's own is its name, whether its picture is known yet or not, as other words would be read
 * aloud again; one without a letter is no emoji but a time ("22:00: we're back").
 */
internal fun barSaid(barText: String): String = "$SYSTEM_WIDE: " + shownText(Markdown.parseInlines(barText)) {
    EmojiStore.unicode(it) ?: if (it.any(Char::isLetter)) it.replace('_', ' ') else ":$it:"
}

/**
 * Whether typing leaves the bar no room: in a [window] this high, the [keyboard] up in it, or the
 * [popup] of the server's emoji in the keyboard's place, which takes about half. The status bar, a
 * conversation's top pills, its message box and a message to answer need some 240dp; under 300 the
 * bar would push the pills onto the box, and the words being written behind them. That is a phone
 * held sideways, or half a screen; a phone held upright has room for all of it.
 */
internal fun typingNeedsTheRoom(window: Dp, keyboard: Dp, popup: Boolean): Boolean =
    (keyboard > 0.dp || popup) && (window - keyboard) / (if (popup) 2 else 1) < 300.dp

/** [typingNeedsTheRoom] now. Told by where the keyboard is going, so the bar moves along with it and not after it. */
@Composable
private fun typingTakesItsRoom(): Boolean {
    val takes = with(LocalDensity.current) {
        typingNeedsTheRoom(
            LocalWindowInfo.current.containerSize.height.toDp(), WindowInsets.imeAnimationTarget.getBottom(this).toDp(),
            BottomChrome.popups.isNotEmpty(),
        )
    }
    // Over a moment later: when the keyboard takes its place back from the emoji popup there is
    // neither for a few frames, and the bar isn't to look in between them.
    val took by produceState(takes, takes) { if (!takes) delay(250); value = takes }
    return takes || took
}

private val notificationSaid = SaidOnce()

/**
 * A server's pages ([content]) and its admin's system-wide notification above them, when there is one
 * to show. The pages move down by the bar's height. They go on leaving the strip of the status bar
 * empty, and the bar sits right below that strip, so it covers nothing of them (a conversation's top
 * pills, the server's name, the rail).
 *
 * The bar and the pages are measured together, so a page is never drawn where it doesn't stay: the
 * notification is known before the first of them is ([ceo.villa.matty.data.repo.ChatRepository.ready]),
 * and at a start both are simply there. One that comes or goes later slides, and the pages with it.
 *
 * [covered]: pictures lie over all of this, the bar included. Nothing moves beneath them, as they grow
 * out of their place in the page; only a screen reader is told of the pictures alone.
 *
 * Where typing leaves no room for the bar ([typingNeedsTheRoom]) it steps aside until that is done.
 */
@Composable
internal fun SystemWideRoom(nav: Navigator, covered: Boolean, content: @Composable () -> Unit) {
    val repo = LocalRepo.current
    val density = LocalDensity.current
    val statusBar = WindowInsets.statusBars
    val now by repo.systemWide.showing.collectAsState()
    val aside = typingTakesItsRoom()
    val shown = now != null && TopChrome.wholeScreens == 0 && !aside
    val me = remember { Any() }
    // Once, and not again on another page, after typing or the lock, or in an activity made again.
    val aloud = remember(now, shown, covered) { notificationSaid.by(now?.let { repo.server.id to it.text }, me, shown && !covered) }
    // On its way out it keeps the words it had.
    val last = remember { arrayOfNulls<SystemWideNotification>(1) }
    now?.let { last[0] = it }
    DisposableEffect(Unit) { onDispose { TopChrome.barRoom = 0.dp } }
    Layout({
        Box { content() }
        Box(
            (if (covered) Modifier.clearAndSetSemantics {} else Modifier).onSizeChanged { TopChrome.barRoom = with(density) { it.height.toDp() } },
        ) {
            // Taken away whole for a view that has the screen, and back at once after it: nothing slides then.
            if (TopChrome.wholeScreens == 0) AnimatedVisibility(now != null && !aside, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                last[0]?.let { n -> SystemWideBar(n, aloud, onOpen = { if (now != null) nav.notificationOpen = true }, onDismiss = { repo.systemWide.dismiss(n) }) }
            }
        }
    }) { (pages, bar), space ->
        val strip = bar.measure(Constraints(maxWidth = space.maxWidth, maxHeight = space.maxHeight))
        val under = pages.measure(Constraints.fixed(space.maxWidth, space.maxHeight - strip.height))
        layout(space.maxWidth, space.maxHeight) {
            under.place(0, strip.height)
            strip.place(0, statusBar.getTop(this@Layout))
        }
    }
}

/**
 * The bar: Mattermost's, in the shape of Matty's own pills. A tap anywhere on it shows all of the
 * text ([SystemWideSheet]), whose links only work there; the cross puts it away where the admin
 * allows that.
 */
@Composable
private fun SystemWideBar(n: SystemWideNotification, aloud: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val c = Matty.colors
    val colors = remember(n.color, n.textColor, c.background) { barColors(n, c.background) }
    val text = remember(n.text) { barText(n.text) }
    val said = remember(text) { barSaid(text) }
    // A phone on its side has little height for a second line, and more room in the first.
    val lines = if (LocalConfiguration.current.screenHeightDp < 480) 1 else 2
    val shape = RoundedCornerShape(20.dp)
    CompositionLocalProvider(LocalContentColor provides colors.ink) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp)
                .clip(shape).background(colors.ground)
                // In the page's own colour it would be words with nothing round them.
                .then(if (contrast(colors.ground, c.background) < 1.2) Modifier.border(1.dp, c.rim, shape) else Modifier)
                // Solid, so a tap on it never reaches what lies behind.
                .pointerInput(Unit) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Show all of it", onClick = onOpen)
                    .semantics { contentDescription = said; if (aloud) liveRegion = LiveRegionMode.Polite }
                    .heightIn(min = 48.dp).padding(start = 14.dp, end = if (n.dismissible) 4.dp else 16.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Info, null, Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                InlineMarkdown(
                    text, MaterialTheme.typography.bodyMedium, colors.ink, Modifier.weight(1f).clearAndSetSemantics {},
                    maxLines = lines, interactive = false, lit = false, ownGround = true,
                )
            }
            if (n.dismissible) Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Close, "Dismiss $SYSTEM_WIDE", Modifier.size(20.dp)) }
        }
    }
}

/**
 * All of the notification's text, while [Navigator.notificationOpen]: with its line breaks, and links
 * that work as those of a message do. It follows the server while it is open, and goes when the
 * notification does. Only words, never a picture: one written in it is a link to it.
 */
@Composable
internal fun SystemWideSheet(nav: Navigator) {
    if (!nav.notificationOpen) return
    val repo = LocalRepo.current
    val c = Matty.colors
    val now by repo.systemWide.showing.collectAsState()
    val close = { nav.notificationOpen = false }
    val last = remember { arrayOfNulls<SystemWideNotification>(1) }
    now?.let { last[0] = it }
    val n = last[0]
    if (n == null) {
        // It went while the lock was over it: nothing to come back to.
        SideEffect(close)
        return
    }
    val sheet = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    // Dismissed, or switched off by the admin: it slides away with the words it had.
    LaunchedEffect(now == null) { if (now == null) try { sheet.hide() } finally { close() } }
    // A link into this server opens beneath the sheet, which steps aside for it, also where that is open
    // already (a message of the very thread it lies over); any other leaves it where it was.
    LaunchedEffect(Unit) {
        fun place() = Triple(nav.pageAsked, nav.showChatSignal, nav.profileUserId)
        val from = place()
        snapshotFlow(::place).first { it != from }
        try { sheet.hide() } finally { close() }
    }
    val colors = remember(n.color, n.textColor, c.card) { barColors(n, c.card) }
    val text = remember(n.text) { sheetText(n.text) }
    ModalBottomSheet(onDismissRequest = close, sheetState = sheet, containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).background(colors.ground, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), tint = colors.ink)
                }
                Spacer(Modifier.width(12.dp))
                Text(SYSTEM_WIDE, style = MaterialTheme.typography.titleMedium, color = c.title, modifier = Modifier.semantics { heading() })
            }
            Spacer(Modifier.height(14.dp))
            // The words scroll, and the button stays under them however many there are.
            Column(Modifier.weight(1f, fill = false).sheetVerticalScroll(rememberScrollState())) {
                InlineMarkdown(text, MaterialTheme.typography.bodyLarge, c.text, lit = false)
            }
            if (n.dismissible) {
                Spacer(Modifier.height(20.dp))
                PillButton("Dismiss", Modifier.fillMaxWidth()) { repo.systemWide.dismiss(n) }
            }
            // "You're not in ~channel", for a link that leads nowhere.
            NoticesHere()
        }
    }
}
