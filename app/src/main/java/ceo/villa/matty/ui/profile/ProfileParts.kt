package ceo.villa.matty.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ceo.villa.matty.data.api.CustomStatus
import ceo.villa.matty.ui.chat.EmojiGlyph
import ceo.villa.matty.ui.theme.Matty

/**
 * The band of somebody without a banner, in their own colour [base]: deep on the dark looks and
 * soft on the light one, and as clear-edged at its foot as a banner is.
 */
internal fun bandBrush(base: Color, dark: Boolean): Brush =
    if (dark) Brush.linearGradient(listOf(lerp(base, Color.Black, 0.38f), lerp(base, Color.Black, 0.68f)))
    else Brush.linearGradient(listOf(lerp(base, Color.White, 0.08f), lerp(base, Color.White, 0.42f)))

/**
 * What somebody says of themselves just now, beside their picture as if they said it: its corner
 * by the picture is the bubble's own. Two lines, and the rest at a tap when there is more.
 */
@Composable
internal fun StatusBubble(status: CustomStatus, userId: String, modifier: Modifier = Modifier) {
    val c = Matty.colors
    var open by rememberSaveable(userId) { mutableStateOf(false) }
    var cut by remember(status.text) { mutableStateOf(false) }
    Row(
        modifier.clip(RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp)).background(c.pill)
            .then(if (cut || open) Modifier.clickable(onClickLabel = if (open) "Show less" else "Show more") { open = !open } else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        // Beside the first line, also of a long one.
        verticalAlignment = if (open) Alignment.Top else Alignment.CenterVertically,
    ) {
        if (status.emoji.isNotBlank()) EmojiGlyph(status.emoji, 18.dp)
        if (status.emoji.isNotBlank() && status.text.isNotBlank()) Spacer(Modifier.width(8.dp))
        if (status.text.isNotBlank()) Text(
            status.text, color = c.text, style = MaterialTheme.typography.bodyMedium,
            maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) cut = it.hasVisualOverflow },
        )
    }
}

/**
 * One of the things to do with somebody, on their profile: its icon over its word, in a row where
 * each is as wide as the others. [primary] is the one most people came for, in the accent, or in
 * [colors] (a fill and what stands on it): the person's own.
 */
@Composable
internal fun ProfileAction(label: String, icon: ImageVector, modifier: Modifier = Modifier, primary: Boolean = false, colors: Pair<Color, Color>? = null, onClick: () -> Unit) {
    val c = Matty.colors
    val fill = if (primary) colors?.first ?: c.accent else c.selected
    val ink = if (primary) colors?.second ?: c.onAccent else c.title
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).background(fill).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 6.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(22.dp))
        // Three stand side by side: with very large text the word gives way a little, and stays whole.
        val style = MaterialTheme.typography.labelMedium
        Text(label, color = ink, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp))
    }
}
