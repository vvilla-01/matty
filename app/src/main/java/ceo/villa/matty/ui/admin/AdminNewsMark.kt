package ceo.villa.matty.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ceo.villa.matty.plugins.MattyPlugin
import ceo.villa.matty.ui.theme.Matty

/** A quiet dot beside the way to the Admin page, for each of [plugins] that has something waiting there for a system admin. */
@Composable
internal fun AdminNewsMarks(plugins: List<MattyPlugin>) {
    val c = Matty.colors
    plugins.forEach { p ->
        key(p.id) {
            p.adminNews()?.let { news ->
                Box(
                    Modifier.padding(horizontal = 8.dp).size(8.dp).background(if (news.trouble) c.dnd else c.accent, CircleShape)
                        .semantics { contentDescription = news.says },
                )
            }
        }
    }
}
