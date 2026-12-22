package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A choice of awards is saved this long after its last change, so that putting four in order is one save. */
internal const val AWARDS_SAVE_MS = 800L

/** Which awards to show, by id and in order; null is Automatic. Told apart from any other by being itself. */
internal class AwardChoice(val ids: List<String>?)

/** Where the saving of a choice stands. */
internal sealed interface AwardSave {
    data object None : AwardSave
    data object Saving : AwardSave
    data object Saved : AwardSave
    /** It was not saved, and why; [choice] is what Try again asks for once more. */
    data class Failed(val words: String, val choice: AwardChoice) : AwardSave
}

/**
 * The reader's awards as the picker draws them: [mine] as the server last said it (null until it
 * has), the [choice] being made and not stored yet, how its [save] goes, why the last read failed
 * ([trouble]), and which awards are new since the picker was last opened ([fresh]).
 */
internal data class AwardsHeld(
    val mine: VnAwardsMine? = null,
    val choice: AwardChoice? = null,
    val save: AwardSave = AwardSave.None,
    val trouble: String? = null,
    val fresh: Set<String> = emptySet(),
) {
    /** What the picker shows as chosen: the choice being made, else the server's. Null is Automatic. */
    val shown: List<String>? get() = if (choice != null) choice.ids else mine?.show
}

/**
 * The reader's own awards while they look at them, and the saving of what they choose.
 *
 * A change is shown at once and saved a moment after the last one ([saveMs]), or at once when the
 * page is left or Matty minimised. One save is under way at a time; a change made meanwhile is
 * saved after it. What the server stored takes the choice's place unless something newer has been
 * chosen, and a save that fails puts the server's own back, says why, and keeps the choice for
 * Try again. It runs on [scope], the session's, so leaving the page never cuts a save short.
 *
 * Not thread-safe: everything happens on [scope]'s one thread.
 */
internal class AwardDesk(
    private val scope: CoroutineScope,
    /** Written here, read by the UI. */
    private val held: MutableStateFlow<AwardsHeld>,
    private val load: suspend () -> VnAwardsMine,
    private val store: suspend (List<String>?) -> VnAwardsShown,
    /** What to say of a failure: the app's words for it, or the server's own. */
    private val words: (String, Throwable) -> String,
    /** The awards held when the picker was last opened on this device, and where to note them. */
    private val seen: () -> Set<String>? = { null },
    private val note: (Set<String>) -> Unit = {},
    /** Says that a save failed when nobody is on the page to read it there. */
    private val tell: (String) -> Unit = {},
    private val saveMs: Long = AWARDS_SAVE_MS,
    /** How many places show the picker just now. */
    private var open: Int = 0,
) {
    private var reading: Job? = null
    private var waiting: Job? = null
    private var saving: Job? = null
    private var again = false

    /** The picker was opened and nothing has answered yet: the next answer says which awards are new. */
    private var unmarked = open > 0

    /** Choices stored so far: a read asked for before one was may answer with the choice it replaced. */
    private var stored = 0

    /** The page is on screen: the reader's awards are asked for afresh, whatever is in hand. */
    fun opened() {
        open++
        unmarked = true
        held.update { if (it.save == AwardSave.Saved) it.copy(save = AwardSave.None) else it }
        reload()
    }

    /** The boards have changed, so what the reader holds may have too: asked again while they are looking. */
    fun boardsMoved() { if (open > 0 && held.value.mine != null) reload() }

    /**
     * The reader may choose, as the server just said. A page that stayed on screen while what it
     * showed was let go of (the plugin was updated, or their access was gone for a while, with
     * Matty minimised) asks again: nothing else would.
     */
    fun allowed() {
        val now = held.value
        if (open > 0 && now.mine == null && now.trouble == null && reading?.isActive != true) reload()
    }

    /** Asks for the reader's awards again: Try again, after a read that failed. */
    fun reload() {
        reading?.cancel()
        val before = stored
        held.update { it.copy(trouble = null) }
        reading = scope.launch {
            runCatchingCancellable { load() }.onSuccess { answer ->
                held.update { now ->
                    // While a choice is being made or saved, or one has been stored since this was
                    // asked, only what they hold is taken from the answer.
                    val mine = now.mine
                    val behind = mine != null && (now.choice != null || stored != before)
                    now.copy(
                        mine = if (behind) mine.copy(held = answer.held) else answer,
                        fresh = if (unmarked) newAwards(answer.held, seen(), answer.show) else now.fresh,
                    )
                }
                if (unmarked) note(answer.held.mapTo(HashSet()) { it.id })
                unmarked = false
            }.onFailure { e -> held.update { it.copy(trouble = words(LOAD_FAILED, e)) } }
        }
    }

    /** The reader chose [ids] (null for Automatic). */
    fun choose(ids: List<String>?) {
        if (held.value.mine == null) return
        held.update { it.copy(choice = AwardChoice(ids), save = AwardSave.None) }
        waiting?.cancel()
        waiting = scope.launch { delay(saveMs); waiting = null; save() }
    }

    /** The page is left, or Matty minimised: what is waiting to be saved is saved now. */
    fun leaving() {
        if (waiting == null) return
        waiting?.cancel()
        waiting = null
        save()
    }

    /** The page has gone: what was said of the last save, and which awards were new, are not said again. */
    fun closed() {
        open = (open - 1).coerceAtLeast(0)
        leaving()
        if (open > 0) return
        held.update { it.copy(save = if (it.save is AwardSave.Saving) it.save else AwardSave.None, fresh = emptySet()) }
    }

    /** Saves once more what could not be saved. */
    fun retry() {
        val failed = held.value.save as? AwardSave.Failed ?: return
        held.update { it.copy(choice = failed.choice) }
        save()
    }

    private fun save() {
        if (saving?.isActive == true) { again = true; return }
        saving = scope.launch {
            do {
                again = false
                val wanted = held.value.choice ?: break
                held.update { it.copy(save = AwardSave.Saving) }
                runCatchingCancellable { store(wanted.ids) }.onSuccess { kept ->
                    stored++
                    held.update { now ->
                        val done = now.choice === wanted
                        now.copy(
                            mine = now.mine?.copy(show = kept.show, readable = true),
                            choice = if (done) null else now.choice,
                            save = if (done) AwardSave.Saved else now.save,
                        )
                    }
                }.onFailure { e ->
                    if (held.value.choice === wanted) {
                        val why = words(SAVE_FAILED, e)
                        held.update { it.copy(choice = null, save = if (open > 0) AwardSave.Failed(why, wanted) else AwardSave.None) }
                        if (open == 0) tell(why)
                    }
                }
            } while (again)
        }
    }

    /** The server was left, or the reader may no longer choose: nothing of theirs stays. */
    fun clear() {
        reading?.cancel(); waiting?.cancel(); saving?.cancel()
        reading = null; waiting = null; saving = null
        again = false
        unmarked = open > 0
        stored = 0
        held.value = AwardsHeld()
    }

    companion object {
        const val LOAD_FAILED = "Couldn't load your awards"
        const val SAVE_FAILED = "Couldn't save that"
    }
}
