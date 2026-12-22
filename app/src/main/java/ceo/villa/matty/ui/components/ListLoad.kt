package ceo.villa.matty.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import ceo.villa.matty.data.runCatchingCancellable

/**
 * A list a page asks the server for: still coming ([items] and [failed] both null), here
 * ([items], which may be empty), or not to be had ([failed], the sentence that says why).
 * A failure is never an empty list, which would say there is nothing there.
 */
class ListLoad<T> {
    var items by mutableStateOf<List<T>?>(null)
        private set
    var failed by mutableStateOf<String?>(null)
        private set

    /**
     * Asks with [load]. What was held stays up until the answer, and goes if it is a failure,
     * which [why] puts in words. Called off midway (the page was left, a newer ask replaced this
     * one), it says nothing.
     */
    suspend fun read(why: (Throwable) -> String, load: suspend () -> List<T>) {
        failed = null
        runCatchingCancellable { load() }
            .onSuccess { items = it }
            .onFailure { items = null; failed = why(it) }
    }
}

/** In place of a list that could not be loaded: [why], and a button that asks again. */
@Composable
fun LoadFailed(icon: ImageVector, why: String, onRetry: () -> Unit) =
    EmptyState(icon, why) { PillButton("Try again", onClick = onRetry) }
