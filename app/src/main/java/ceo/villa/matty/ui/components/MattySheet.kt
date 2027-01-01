package ceo.villa.matty.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import ceo.villa.matty.ui.theme.Matty

/**
 * Matty's bottom sheet: Material's, in the card's colour, and with a height that stays the same while
 * a finger pulls it down. Every sheet is one of these, as any of them can be about as high as the screen.
 *
 * Material keeps what is in a sheet clear of the status bar, by room above it that closes as the
 * sheet goes down. A sheet that only just fills the screen with that room got lower with every step
 * of the finger, so the place it rests at moved too, and Material put the sheet back there at once.
 * Pulled slowly, such a profile went down by a few dp and jumped up again, over and over, and never
 * got lower. [steadyHeight] says what is done about it.
 */
@Composable
fun MattySheet(
    onDismiss: () -> Unit,
    sheet: SheetState,
    gestures: Boolean = true,
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheet, sheetGesturesEnabled = gestures, properties = properties, dragHandle = dragHandle,
        containerColor = Matty.colors.card, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        // The bars of the sheet's own window, as Material takes them.
        val insets = WindowInsets.safeDrawing
        Column(
            Modifier.fillMaxWidth().layout { measurable, constraints ->
                val inside = measurable.measure(constraints)
                layout(inside.width, steadyHeight(inside.height, constraints.maxHeight, insets.getTop(this), sheet.down())) { inside.place(0, 0) }
            },
            content = content,
        )
    }
}

/** How far down from the top of the screen the sheet is, in pixels. Material doesn't know until it was first measured, and takes that for 0. */
private fun SheetState.down(): Int = try { requireOffset().toInt() } catch (_: IllegalStateException) { 0 }

/**
 * How high what is in a sheet says it is, [content] high with at most [room] to be in, when the
 * sheet is [down] from the top of the screen and the status bar is [bar] high. Going down gives the
 * sheet back the room above its content, as much as it went down and no more than the bar. What is
 * left under the content is less than that only for a sheet that fills the screen where it rests: it
 * keeps filling it, by what it was given back. That is out of sight, below the screen's edge.
 */
internal fun steadyHeight(content: Int, room: Int, bar: Int, down: Int): Int =
    if (room - content < minOf(bar, down)) room else content
