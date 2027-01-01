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
import kotlin.math.roundToInt

/**
 * Matty's bottom sheet: Material's, in the card's colour, and with a height that stays the same while
 * a finger pulls it down. Every sheet is one of these, as any of them can be about as high as the screen.
 *
 * Material keeps what is in a sheet clear of the status bar, by room above it that closes as the
 * sheet goes down. A sheet that only just fills the screen with that room got lower with every step
 * of the finger, so the place it rests at moved too, and Material put the sheet back there at once.
 * Pulled slowly, such a profile went down by a few dp and jumped up again, over and over, and never
 * got lower. [SheetRoom] says what is done about it.
 *
 * A sheet that is to be as high with little in it as with much, such as one with a search box over a
 * list, names its [share] of the room there is, and what is in it fills that. Never with
 * fillMaxHeight(0.9f) inside: that leaves a part of the room the status bar takes too.
 */
@Composable
fun MattySheet(
    onDismiss: () -> Unit,
    sheet: SheetState,
    gestures: Boolean = true,
    properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    share: Float? = null,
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
                val room = SheetRoom(constraints.maxHeight, insets.getTop(this), sheet.down())
                val fixed = share?.let { room.share(it) }
                val inside = measurable.measure(constraints.copy(minHeight = fixed ?: 0, maxHeight = fixed ?: room.most))
                layout(inside.width, room.high(inside.height)) { inside.place(0, 0) }
            },
            content = content,
        )
    }
}

/** How far down from the top of the screen the sheet is, in pixels. Material doesn't know until it was first measured, and takes that for 0. */
private fun SheetState.down(): Int = try { requireOffset().toInt() } catch (_: IllegalStateException) { 0 }

/**
 * The room for what is in a sheet, with [now] left for it when the sheet is [down] from the top of
 * the screen and the status bar is [bar] high. Going down gives a sheet back the room above its
 * content, as much as it went down and no more than the bar. What is in it isn't given that, so
 * nothing in it changes under the finger.
 */
internal class SheetRoom(private val now: Int, bar: Int, down: Int) {
    private val whole = now + maxOf(0, bar - down)

    /** As high as the content can be: what is in view of it with the sheet at the very top. */
    val most = maxOf(0, whole - bar)

    /** The height of a sheet that takes this [part] of the screen. */
    fun share(part: Float) = minOf((whole * part).roundToInt(), most)

    /**
     * How high the sheet is told its content is. One that is filled reaches the top of the screen,
     * and keeps its height on the way down by what it was given back. That is under the content, and
     * out of sight, below the screen's edge. Any other rests below the bar, and was given all back.
     */
    fun high(content: Int) = if (content < most) content else now
}
