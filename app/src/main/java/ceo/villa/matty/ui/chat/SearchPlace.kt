package ceo.villa.matty.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.theme.Matty

/** Under the search box: the one conversation searched in. A tap takes it off, and everything is searched. */
@Composable
internal fun SearchPlaceChip(name: String, onRemove: () -> Unit) {
    val c = Matty.colors
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp).heightIn(min = 40.dp).clip(RoundedCornerShape(20.dp)).background(c.pill)
            .clickable(onClickLabel = "Search everywhere", role = Role.Button, onClick = onRemove).padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("In $name", style = MaterialTheme.typography.labelLarge, color = c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        Icon(Icons.Outlined.Close, null, tint = c.textSecondary, modifier = Modifier.size(18.dp))
    }
}
