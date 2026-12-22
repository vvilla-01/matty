package ceo.villa.matty.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.container
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.session.QuickReaction
import ceo.villa.matty.data.session.doubleTapEmoji
import ceo.villa.matty.data.session.quickReactions
import ceo.villa.matty.ui.LocalRepo
import ceo.villa.matty.ui.chat.EmojiGlyph
import ceo.villa.matty.ui.chat.rememberQuickReactions
import ceo.villa.matty.ui.components.ChipPill
import ceo.villa.matty.ui.components.sheetVerticalScroll
import ceo.villa.matty.ui.picker.ExpressionPicker
import ceo.villa.matty.ui.theme.Matty

/** The Chat card's two rows about reactions: what a double tap adds, and what stands ready in a message's menu. */
@Composable
internal fun ReactionSettingsRows() {
    val container = LocalContext.current.container
    val repo = LocalRepo.current
    val s by container.settings.state.collectAsState()
    val choices by container.reactions.state.collectAsState()
    val customs by repo.customEmojis.collectAsState()
    val own = choices.doubleTap[repo.server.id]
    val now = remember(own, s.doubleTapReaction, customs) { doubleTapEmoji(own, s.doubleTapReaction, customs.mapValues { it.value.id }, EmojiStore::unicode) }
    var pickDoubleTap by rememberSaveable { mutableStateOf(false) }
    var quick by rememberSaveable { mutableStateOf(false) }
    ReactionRow(
        "Double-tap reaction",
        when {
            own == null -> "Double-tap any message to react with it"
            now != null -> "Double-tap any message to react with it. This one is ${repo.siteName}'s own, so it is for this server only"
            customs.isEmpty() -> "${repo.siteName}'s emoji haven't loaded yet"
            else -> "The emoji you chose is no longer on ${repo.siteName}. Choose another"
        },
        onClick = { pickDoubleTap = true },
    ) { now?.let { EmojiGlyph(it, 28.dp) } }
    ReactionRow("Quick reactions", "The six emoji at the top of a message's menu", onClick = { quick = true }) {}
    if (pickDoubleTap) ExpressionPicker(false, false, { e ->
        val custom = if (EmojiStore.isKnown(e)) null else customs[e]
        // One of the server's own is for this server; any other is for all of them.
        if (custom != null) container.reactions.setDoubleTap(repo.server.id, "@" + custom.id)
        else {
            container.reactions.setDoubleTap(repo.server.id, null)
            container.settings.update { it.copy(doubleTapReaction = e) }
        }
        pickDoubleTap = false
    }, null) { pickDoubleTap = false }
    if (quick) QuickReactionsSheet { quick = false }
}

@Composable
private fun ReactionRow(title: String, hint: String, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val c = Matty.colors
    Row(Modifier.fillMaxWidth().clip(Matty.RowShape).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.text)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        trailing()
    }
}

/**
 * The six places, for this server or for all of them. A place keeps the emoji pinned to it; the
 * others show what is used most lately. The picker takes the sheet's place while it is open.
 */
@Composable
private fun QuickReactionsSheet(onDismiss: () -> Unit) {
    val c = Matty.colors
    val container = LocalContext.current.container
    val repo = LocalRepo.current
    val s by container.settings.state.collectAsState()
    val choices by container.reactions.state.collectAsState()
    val customs by repo.customEmojis.collectAsState()
    var everywhere by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableIntStateOf(-1) }
    val here = rememberQuickReactions(repo)
    val shared = remember(choices, s.recentEmojis, s.doubleTapReaction) {
        quickReactions(choices.shared, emptyList(), s.doubleTapReaction, s.recentEmojis, emptyMap(), EmojiStore::unicode)
    }
    val scope = if (everywhere) null else repo.server.id
    // Two names of one emoji ("+1" and "thumbsup") are one emoji.
    val same = { pin: String -> EmojiStore.unicode(pin) ?: pin }
    if (picking >= 0) {
        ExpressionPicker(false, false, { e ->
            val custom = if (EmojiStore.isKnown(e)) null else customs[e]
            if (custom == null || scope != null) container.reactions.pin(scope, picking, custom?.let { "@" + it.id } ?: e, same)
            picking = -1
        }, null, serverEmoji = !everywhere) { picking = -1 }
        return
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.fillMaxWidth().sheetVerticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
            Text("Quick reactions", style = MaterialTheme.typography.titleMedium, color = c.title)
            Spacer(Modifier.height(4.dp))
            Text("Tap a place to pin an emoji to it. A place without a pin shows what you used last.", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            Spacer(Modifier.height(14.dp))
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipPill("This server", selected = !everywhere, role = Role.RadioButton) { everywhere = false }
                ChipPill("All servers", selected = everywhere, role = Role.RadioButton) { everywhere = true }
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (if (everywhere) shared else here).forEachIndexed { i, q ->
                    ReactionPlace(i, q, onPick = { picking = i }, onUnpin = { container.reactions.pin(scope, i, "", same) })
                }
            }
            if (!everywhere && here.any { it.missing }) {
                Spacer(Modifier.height(10.dp))
                // Before the server's emoji are in, one of its own can't be told from one that is gone.
                Text(
                    if (customs.isEmpty()) "${repo.siteName}'s emoji haven't loaded yet, so others stand in for them."
                    else "An emoji you pinned is no longer on ${repo.siteName}, so another stands in for it.",
                    style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (everywhere) "Pins for all servers show wherever a server has none of its own." else "Pins for this server go before the ones for all servers.",
                style = MaterialTheme.typography.bodySmall, color = c.textTertiary,
            )
        }
    }
}

/** What a screen reader says of a place. */
internal fun placeWords(index: Int, q: QuickReaction): String =
    "Place ${index + 1}, ${q.name.replace('_', ' ')}" + when {
        q.missing -> ", standing in for a pin that is gone"
        q.pinned -> ", pinned"
        q.shared -> ", pinned for all servers"
        else -> ""
    }

@Composable
private fun ReactionPlace(index: Int, q: QuickReaction, onPick: () -> Unit, onUnpin: () -> Unit) {
    val c = Matty.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(if (q.pinned) c.selected else c.pill)
                .clickable(role = Role.Button, onClickLabel = if (q.pinned) "Change or unpin it" else "Pin an emoji here") { if (q.pinned) menu = true else onPick() }
                .semantics { contentDescription = placeWords(index, q) },
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.clearAndSetSemantics {}) { EmojiGlyph(q.name, 26.dp) } }
        if (q.pinned) Box(Modifier.align(Alignment.TopEnd).size(18.dp).background(c.card, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PushPin, null, tint = if (q.missing) c.textTertiary else c.accent, modifier = Modifier.size(12.dp))
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }, containerColor = c.pill) {
            DropdownMenuItem(text = { Text("Choose another", color = c.text) }, onClick = { menu = false; onPick() })
            DropdownMenuItem(text = { Text("Unpin", color = c.text) }, onClick = { menu = false; onUnpin() })
        }
    }
}
