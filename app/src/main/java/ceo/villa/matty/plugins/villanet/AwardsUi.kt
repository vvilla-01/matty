package ceo.villa.matty.plugins.villanet

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import ceo.villa.matty.container
import ceo.villa.matty.plugins.PluginHost
import ceo.villa.matty.plugins.personOf
import ceo.villa.matty.ui.TopChrome
import ceo.villa.matty.ui.chat.timeLabel
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.components.CenteredLoading
import ceo.villa.matty.ui.components.MattyCard
import ceo.villa.matty.ui.components.PillButton
import ceo.villa.matty.ui.components.PillIconButton
import ceo.villa.matty.ui.components.SectionLabel
import ceo.villa.matty.ui.components.nameColor
import ceo.villa.matty.ui.home.AwardBadges
import ceo.villa.matty.ui.home.HeaderLine
import ceo.villa.matty.ui.home.LevelChip
import ceo.villa.matty.ui.home.headerNameColor
import ceo.villa.matty.ui.home.levelShown
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.delay

// ---- the reader's own awards ----------------------------------------------------------------

/**
 * On [YouScreen] and the You board: the reader's awards, which of them show beside their name, and
 * how far each achievement is. Until it is [open], and not only passing in a swipe, nothing is
 * asked for: what is new since they last looked is marked once.
 */
@Composable
internal fun YouAwardsSection(plugin: VillaNetPlugin, host: PluginHost, open: Boolean = true) {
    val access by plugin.access.collectAsState()
    // Somebody let in only to watch has no awards of their own to choose from, and the server refuses them.
    if (!mayDo(access, CAN_AWARDS)) return
    val feature = plugin.awards
    if (open) DisposableEffect(feature) {
        feature.opened()
        onDispose { feature.left() }
    }
    val held by feature.held.collectAsState()
    val progress by feature.progress.collectAsState()
    val boardsHeld by plugin.boards.collectAsState()
    val boards = boardsHeld.boards
    val kinds = boards?.achievementKinds.orEmpty()

    SectionLabel("By your name")
    MattyCard(Modifier.fillMaxWidth()) {
        NamePreview(plugin, host, held)
        Spacer(Modifier.height(14.dp))
        AwardPicker(
            held, nameOf = { awardNameOf(it, kinds, boards?.fans.orEmpty()) },
            onChoose = feature::choose, onReload = feature::reload, onSaveAgain = feature::saveAgain,
        )
    }

    if (kinds.isNotEmpty()) {
        SectionLabel("Your achievements")
        MattyCard(Modifier.fillMaxWidth()) {
            ProgressList(
                progressRows(kinds, boards?.achievements?.firstOrNull { it.userId == host.repo.myId }?.have.orEmpty(), progress.rows, linked = access?.linked == true),
                trouble = progress.trouble.takeIf { progress.rows == null }, onReload = feature::readProgress,
            )
        }
    } else if (boards == null && boardsHeld.error != null) {
        SectionLabel("Your achievements")
        MattyCard(Modifier.fillMaxWidth()) {
            Trouble(plugin.repo?.failureText("Couldn't load the achievements", boardsHeld.error!!) ?: "Couldn't load the achievements") { plugin.reloadBoards() }
        }
    }
}

/** What went wrong, and a way to try it once more. */
@Composable
private fun Trouble(words: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(words, color = Matty.colors.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        PillButton("Try again", height = 40.dp, onClick = onRetry)
    }
}

/** The reader's name as a message of theirs has it, with the awards as they are chosen, before they are saved. */
@Composable
private fun NamePreview(plugin: VillaNetPlugin, host: PluginHost, held: AwardsHeld) {
    val c = Matty.colors
    val repo = host.repo
    val me by repo.me.collectAsState()
    val settings by LocalContext.current.container.settings.state.collectAsState()
    val facts = personOf(repo.myId)
    // Until the server has answered, what everybody sees beside their name already.
    val awards = held.mine?.let { VillaNetAwardLogic.beside(shownAwards(it.held, held.shown).map(VnAwardHeld::beside)) } ?: facts.awards
    val time = remember { timeLabel(System.currentTimeMillis()) }
    Row(
        Modifier.fillMaxWidth().clip(Matty.RowShape).background(c.background).padding(12.dp)
            .semantics(mergeDescendants = true) { },
    ) {
        Avatar(repo.avatarUrl(repo.myId), repo.nameOf(me), 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            HeaderLine(
                name = {
                    Text(repo.nameOf(me), style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = headerNameColor(facts.look, settings.colorfulNames, false, nameColor(repo.myId, c.isDark), c.title, c.background))
                },
                marks = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        levelShown(facts.level, me)?.let { LevelChip(it, c.textSecondary) }
                        AwardBadges(awards, 15.sp, leaves = 60.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(time, style = MaterialTheme.typography.labelSmall, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
            )
            Text("Going live in ten.", style = MaterialTheme.typography.bodyLarge, color = c.text)
        }
    }
}

/**
 * Which awards show beside the reader's name: Automatic, or up to four of their own choice in
 * their own order. Drawn from [state] alone. [nameOf] names an award chosen and not held now.
 */
@Composable
internal fun AwardPicker(state: AwardsHeld, nameOf: (String) -> String, onChoose: (List<String>?) -> Unit, onReload: () -> Unit, onSaveAgain: () -> Unit) {
    val c = Matty.colors
    val mine = state.mine
    if (mine == null) {
        if (state.trouble != null) Trouble(state.trouble, onReload) else CenteredLoading()
        return
    }
    val haptics = LocalHapticFeedback.current
    val saved = remember { booleanArrayOf(false) }
    val choice = state.shown
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Nothing is wrong with what they chose; it just can't be read, and nobody sees it meanwhile.
        if (!mine.readable) Text("Your choices could not be read just now, so your awards show automatically.", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
        // With nothing held there is nothing to choose, and the server keeps no such choice: it would go back to Automatic by itself.
        if (mayChoose(mine, choice)) SegmentedPill(listOf("Automatic", "My choice"), selected = if (choice == null) 0 else 1, modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(), onSelect = { at ->
            // A choice starts from what Automatic shows, so nothing changes until something is changed.
            if (at == 0 && choice != null) onChoose(null)
            else if (at == 1 && choice == null) onChoose(shownAwards(mine.held, null).map { it.id })
        })
        if (choice == null) {
            Text(
                if (mine.held.isEmpty()) "Nothing to show yet. Awards and achievements you earn will be here to choose from."
                else "Shows your places on the boards, Top Snooper and Best Clipper whenever you hold them.",
                color = c.textSecondary, style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Text(
                when {
                    choice.isEmpty() && mine.held.isEmpty() -> "Nothing to show yet. Awards and achievements you earn will be here to choose from."
                    choice.isEmpty() -> "Nothing beside your name. Press an award to add it."
                    choice.size >= AWARDS_SHOWN_MOST -> "Four is the most. Take one out to add another."
                    else -> "Up to four, in this order."
                },
                color = c.textSecondary, style = MaterialTheme.typography.bodySmall,
            )
            choice.forEachIndexed { i, id ->
                val award = mine.held.firstOrNull { it.id == id }
                ChosenAward(
                    at = i + 1, award = award, name = award?.let(::awardShort) ?: nameOf(id), first = i == 0, last = i == choice.lastIndex,
                    onMove = { by -> haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onChoose(moved(choice, id, by)) },
                    onRemove = { onChoose(toggled(choice, id)) },
                )
            }
            val rest = mine.held.filter { it.id !in choice }
            if (rest.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val room = choice.size < AWARDS_SHOWN_MOST
                rest.forEach { a -> AwardToAdd(a, fresh = a.id in state.fresh, enabled = room) { onChoose(toggled(choice, a.id)) } }
            }
        }
        // No room is kept for it until something is saved: that was a gap under the rest. From then on
        // it stays, so nothing moves with each change.
        if (state.save != AwardSave.None) saved[0] = true
        if (saved[0]) SaveLine(state.save, onSaveAgain)
    }
}

/** Whether there is a choice to make: something held, or one made while there was. */
internal fun mayChoose(mine: VnAwardsMine, choice: List<String>?): Boolean = choice != null || mine.held.isNotEmpty()

/** An award in a few words, for the picker: the server's own, or its label from a server that sends none. */
private fun awardShort(a: VnAwardHeld): String = a.short.ifBlank { a.label }

/** One of the chosen awards, in its place: its number, what it is, and a way to move it or take it out. */
@Composable
private fun ChosenAward(at: Int, award: VnAwardHeld?, name: String, first: Boolean, last: Boolean, onMove: (Int) -> Unit, onRemove: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.pill).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // One button moves it, so the name keeps its room on a narrow phone; a screen reader has both ways as actions.
        val actions = listOfNotNull(
            if (first) null else CustomAccessibilityAction("Move earlier") { onMove(-1); true },
            if (last) null else CustomAccessibilityAction("Move later") { onMove(1); true },
        )
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { customActions = actions }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$at", color = c.textSecondary, style = MaterialTheme.typography.labelLarge, modifier = Modifier.width(18.dp))
            // Kept where it was put for when it is theirs again; meanwhile it shows beside nobody's name.
            val art = award?.let { VillaNetAwardLogic.badge(it.beside) }
            Box(Modifier.size(24.dp).alpha(if (award == null) 0.4f else 1f)) { if (art != null) Mark(art, 24.dp) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).alpha(if (award == null) 0.7f else 1f)) {
                Text(name, color = c.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (award == null) Text(AWARD_NOT_HELD, color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        PillIconButton(Icons.Outlined.KeyboardArrowUp, "Move $name earlier", enabled = !first) { onMove(-1) }
        PillIconButton(Icons.Outlined.Close, "Take $name out", onClick = onRemove)
    }
}

/** One of the awards they hold and don't show: a press adds it at the end. */
@Composable
private fun AwardToAdd(a: VnAwardHeld, fresh: Boolean, enabled: Boolean, onAdd: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.heightIn(min = 48.dp).alpha(if (enabled) 1f else 0.45f).clip(RoundedCornerShape(24.dp)).background(c.pill)
            .clickable(enabled = enabled, onClickLabel = "Add", onClick = onAdd).padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VillaNetAwardLogic.badge(a.beside)?.let { Mark(it, 22.dp); Spacer(Modifier.width(8.dp)) }
        Text(awardShort(a), color = c.title, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (fresh) Text(
            "New", color = c.title, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false,
            modifier = Modifier.padding(start = 8.dp).background(c.accent.copy(alpha = 0.3f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** How the saving goes, in a line that a screen reader is told of as it changes. */
@Composable
private fun SaveLine(save: AwardSave, onAgain: () -> Unit) {
    val c = Matty.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when (save) {
                AwardSave.None -> ""
                AwardSave.Saving -> "Saving…"
                AwardSave.Saved -> "Saved. Everybody sees it within a few seconds."
                is AwardSave.Failed -> save.words
            },
            color = if (save is AwardSave.Failed) c.destructive else c.textSecondary, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (save is AwardSave.Failed) PillButton("Try again", height = 40.dp, onClick = onAgain)
    }
}

/** Each achievement with its coin, the way to its next step, and how far that is; or why the figures aren't here. */
@Composable
internal fun ProgressList(rows: List<StepProgress>, trouble: String?, onReload: () -> Unit) {
    val c = Matty.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.alpha(if (row.tier == 0) 0.45f else 1f)) { Mark(VillaNetAwardLogic.coin(row.kind.id, row.tier.coerceAtLeast(1)), 34.dp) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(row.title, color = c.title, style = MaterialTheme.typography.titleSmall)
                    val share by animateFloatAsState(row.share ?: 0f, label = "progress")
                    Box(Modifier.padding(top = 6.dp, bottom = 4.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(c.selected).clearAndSetSemantics {}) {
                        if (row.share != null) Box(Modifier.fillMaxWidth(share).fillMaxHeight().clip(CircleShape).background(c.accent))
                    }
                    // A space while the figure isn't known, so nothing moves when it comes.
                    Text(row.words ?: "\u00a0", color = c.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (trouble != null) Trouble(trouble, onReload)
    }
}

// ---- the biggest fan on a card ----------------------------------------------------------------

/** On a stream's card: who has watched its streamer the longest. */
@Composable
internal fun BiggestFanLine(plugin: VillaNetPlugin, s: VnStream) {
    val held by plugin.boards.collectAsState()
    val boards = held.boards
    val fan = remember(boards, s.userId, s.source, s.alwaysOn) { fanOnCard(boards, s) } ?: return
    val c = Matty.colors
    Row(
        Modifier.padding(top = 6.dp).clearAndSetSemantics { contentDescription = "Biggest fan ${fan.fan}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FanFace(plugin.repo?.avatarUrl(fan.fanId), fan.fan, 18.dp)
        Spacer(Modifier.width(8.dp))
        Text("Biggest fan · ", color = c.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false)
        Text(fan.fan, color = chosenNameColor(fan.fanId, c.background) ?: c.text, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The biggest fan to name on [s]'s card: its streamer's, while the server counts them. Never on a
 * 24/7 channel's card or a Twitch one, where nobody's watching here is counted.
 */
internal fun fanOnCard(boards: VnBoards?, s: VnStream): FanOf? =
    if (s.isTwitch || s.alwaysOn || s.userId.isEmpty()) null else VillaNetAwardLogic.biggestFan(boards, s.userId)

// ---- a new achievement --------------------------------------------------------------------------

/** How long a new achievement is told of. */
internal const val ACHIEVEMENT_NOTE_MS = 6_000L

/**
 * "New achievement: Streamed 100 hours", quietly, under the top bar of whatever is on screen, for
 * a few seconds; each step once, one after another. Only ever the reader's own. A tap opens
 * their page with the rest of them.
 */
@Composable
internal fun NewAchievementNote(plugin: VillaNetPlugin, host: PluginHost) {
    val news by plugin.awards.news.collectAsState()
    val held by plugin.boards.collectAsState()
    val step = news.firstOrNull()
    val kind = step?.let { s -> held.boards?.achievementKinds?.firstOrNull { it.id == s.family } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (step != null) LaunchedEffect(step) {
        // Its time counts only while Matty is in front: a step reached as the phone is put away is still told.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(ACHIEVEMENT_NOTE_MS)
            plugin.awards.told(step)
        }
    }
    // What is drawn as it slides away is what was there.
    val last = remember { arrayOfNulls<Pair<NewStep, VnAchievementKind>>(1) }
    if (step != null && kind != null) last[0] = step to kind
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 64.dp + TopChrome.barRoom, start = 16.dp, end = 16.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(step != null && kind != null, enter = slideInVertically { -it } + fadeIn(), exit = slideOutVertically { -it } + fadeOut()) {
            last[0]?.let { (s, k) ->
                AchievementPill(VillaNetAwardLogic.coin(k.id, s.tier), stepName(k, s.tier)) {
                    plugin.awards.told(s)
                    if (!plugin.awards.onScreen) host.openPanel(VILLANET_ID, mapOf(YOU_ARG to "1"))
                }
            }
        }
    }
}

@Composable
internal fun AchievementPill(coin: AwardMark.Art, name: String, onClick: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.widthIn(max = 420.dp).shadow(8.dp, RoundedCornerShape(28.dp)).clip(RoundedCornerShape(28.dp)).background(c.pill)
            .clickable(onClickLabel = "Your awards", onClick = onClick)
            .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "New achievement: $name" }
            .heightIn(min = 56.dp).padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(coin, 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f, fill = false).clearAndSetSemantics {}) {
            Text("New achievement", color = c.textSecondary, style = MaterialTheme.typography.labelMedium)
            Text(name, color = c.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
