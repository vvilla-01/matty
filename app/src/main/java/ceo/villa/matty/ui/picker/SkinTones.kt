package ceo.villa.matty.ui.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.data.emoji.EmojiStore
import ceo.villa.matty.data.emoji.SkinTone
import ceo.villa.matty.ui.theme.Matty

/** The hand that shows a tone. */
private fun hand(tone: SkinTone): String = EmojiStore.unicode(tone.of("wave")) ?: "\uD83D\uDC4B"

/** Beside the picker's search: a hand in the tone emoji are picked in, and a tap offers the others. */
@Composable
internal fun SkinToneButton(tone: SkinTone, modifier: Modifier = Modifier, onPick: (SkinTone) -> Unit) {
    val c = Matty.colors
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(c.pill).clickable(role = Role.Button, onClickLabel = "Change it") { open = true }
                .semantics { contentDescription = "Skin tone: ${tone.label}" },
            contentAlignment = Alignment.Center,
        ) { Text(hand(tone), fontSize = 22.sp, modifier = Modifier.clearAndSetSemantics {}) }
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = c.pill) {
            SkinTone.entries.forEach { t ->
                DropdownMenuItem(
                    text = { Text(t.label, color = c.text, style = MaterialTheme.typography.bodyLarge) },
                    leadingIcon = { Text(hand(t), fontSize = 20.sp, modifier = Modifier.clearAndSetSemantics {}) },
                    trailingIcon = if (t == tone) ({ Icon(Icons.Outlined.Check, null, tint = c.accent) }) else null,
                    modifier = Modifier.semantics { selected = t == tone },
                    onClick = { open = false; onPick(t) },
                )
            }
        }
    }
}
