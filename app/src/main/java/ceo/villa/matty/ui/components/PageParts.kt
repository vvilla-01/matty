package ceo.villa.matty.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.NoticesHere
import ceo.villa.matty.ui.theme.Matty
import kotlinx.coroutines.launch

/**
 * What a bare text field is for, inside it: seen while the field is [empty], and there for a screen
 * reader all the time, so that a filled field still has a name beside the words in it.
 */
@Composable
fun FieldHint(hint: String, empty: Boolean, lines: Int = 1) {
    Text(hint, color = Matty.colors.textTertiary, style = MaterialTheme.typography.bodyLarge, maxLines = if (empty) lines else 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.drawWithContent { if (empty) drawContent() })
}

/** The search field above a page's list, with a cross that empties it. */
@Composable
fun SearchBox(query: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val c = Matty.colors
    val focus = LocalFocusManager.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(24.dp)).background(c.pill)
            .heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Search, null, tint = c.textSecondary)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            query, onChange, singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.text), cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            modifier = Modifier.weight(1f),
        ) { field ->
            // Inside the field, so a screen reader says what it is for.
            Box {
                FieldHint(hint, query.isEmpty())
                field()
            }
        }
        if (query.isNotEmpty()) Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { onChange("") }, contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Close, "Clear", tint = c.textSecondary, modifier = Modifier.size(20.dp))
        } else Spacer(Modifier.width(12.dp))
    }
}

/** Asks before something that can't simply be taken back: what happens, in [body], and a button that names it. */
@Composable
fun ConfirmDialog(title: String, body: String, confirm: String, icon: ImageVector? = null, destructive: Boolean = true, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = Matty.colors
    MattyDialog(title, onDismiss = onDismiss, icon = icon, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = onConfirm) { Text(confirm, color = if (destructive) c.destructive else c.accent) }
    }) {
        Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary,
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
    }
}

/** A sheet of rows about one thing, named by its [title]. With [notices] the app's notices are drawn over its foot, for one that stays open while something it began goes on. */
@Composable
fun RowsSheet(title: String, subtitle: String? = null, onDismiss: () -> Unit, notices: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val c = Matty.colors
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = c.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        Box {
            Column(Modifier.sheetVerticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = c.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp).semantics { heading() })
                if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 8.dp))
                Spacer(Modifier.padding(top = 8.dp))
                content()
            }
            if (notices) NoticesHere(Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

/**
 * A sheet with something to save. While it is [held] (what was chosen is on its way to the server,
 * or was taken and the sheet is sliding away) nothing else closes it: not Back, a tap beside it or
 * a swipe. So what was chosen is still there should the server refuse it.
 */
@Composable
fun SavingSheet(held: Boolean, sheet: SheetState, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onDismiss, sheetState = sheet, sheetGesturesEnabled = !held,
    properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !held, shouldDismissOnClickOutside = !held),
    containerColor = Matty.colors.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), content = content,
)

/**
 * Asks for some words: a name, or something longer ([lines] over 1). [problem] says what is wrong
 * with them as they are typed, null when nothing is. [save] does it and gives back why it couldn't
 * (null: done): that shows here, and what was typed stays.
 */
@Composable
fun WordsDialog(
    title: String, label: String, confirm: String,
    initial: String = "", icon: ImageVector? = null, hint: String? = null,
    lines: Int = 1, max: Int, length: (String) -> Int = { it.trim().let { t -> t.codePointCount(0, t.length) } },
    problem: (String) -> String?,
    keyboard: KeyboardType = KeyboardType.Text,
    onDismiss: () -> Unit,
    save: suspend (String) -> String?,
) {
    val c = Matty.colors
    val scope = rememberCoroutineScope()
    var typed by rememberSaveable { mutableStateOf(initial) }
    var touched by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val wrong = problem(typed)
    val send = {
        if (wrong == null && !busy) {
            busy = true
            refused = null
            scope.launch {
                try { refused = save(typed) } finally { busy = false }
                if (refused == null) onDismiss()
            }
        }
    }
    MattyDialog(title, onDismiss = { if (!busy) onDismiss() }, icon = icon, actions = {
        TextButton(onClick = onDismiss) { Text("Cancel") }
        TextButton(onClick = { send() }, enabled = wrong == null && !busy) { Text(if (busy) "Saving" else confirm) }
    }) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            // Said below once something was typed: an empty field needs no telling off.
            val said = refused ?: wrong?.takeIf { touched }
            OutlinedTextField(
                typed, { typed = it; touched = true; refused = null }, label = { Text(label) }, singleLine = lines == 1, maxLines = lines, enabled = !busy,
                isError = said != null, shape = Matty.FieldShape,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.accent, unfocusedBorderColor = c.rim),
                keyboardOptions = KeyboardOptions(
                    capitalization = if (lines > 1) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                    keyboardType = keyboard,
                    imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default,
                ),
                keyboardActions = KeyboardActions(onDone = { send() }),
                // How long a number may be is nothing to count along with.
                supportingText = if (keyboard == KeyboardType.Number) null else { { Text("${length(typed)} / $max") } },
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            if (said != null) Text(said, style = MaterialTheme.typography.bodySmall, color = c.destructive,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
    }
}
