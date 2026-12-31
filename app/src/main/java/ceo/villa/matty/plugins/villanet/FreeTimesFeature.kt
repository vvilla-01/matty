package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The reader's free times being changed: [now] as they stand, [saved] as the server has them, both
 * with the hours in which they are not free. For somebody who never entered any, [now] begins with
 * nothing chosen, on the clock of [zone].
 */
@Stable
internal class HoursDraft(val saved: VnHours, zone: String) {
    private val opened = if (saved.set) saved else VnHours(zone = zone, shifts = NEVER_FREE)
    var now by mutableStateOf(opened)
        private set

    /** The exact times while they are open in place of the week: when the reader is free. [now] goes with them. Null for the week. */
    var exact by mutableStateOf<List<VnShift>?>(null)
        private set

    /** What is on its way: [SAVING] or [REMOVING]; null for nothing. */
    var busy by mutableStateOf<String?>(null)
    var trouble by mutableStateOf<String?>(null)

    /** It is saved, or removed: the page has nothing left to do. */
    var done by mutableStateOf(false)

    /** Whether closing the page would lose something: also exact times that only want a day yet. */
    val changed: Boolean get() = !sameHours(now, opened) || exact.orEmpty().any { it.days.isEmpty() && it != anotherTime() }

    /** What there has to be before it can be saved, in words; null for nothing. */
    val needs: String? get() = hoursNeed(now, exact)

    /** Whether there is something to save, and nothing the server is sure to refuse. */
    val savable: Boolean get() = (!saved.set || changed) && needs == null

    fun change(with: (VnHours) -> VnHours) {
        if (busy != null) return
        now = with(now)
        trouble = null
    }

    /** [parts] of the week pressed: one, a whole day, or one part of every day. */
    fun press(parts: List<WeekPart>) = change { it.copy(shifts = FreeWeek.without(it.shifts).pressed(parts).shifts()) }

    /** The week as exact times, to be changed; with no time in it, a row to begin with. */
    fun openExact() { if (busy == null) exact = FreeWeek.without(now.shifts).times().ifEmpty { listOf(anotherTime()) } }

    /** Back to the week, with what was changed in the exact times. */
    fun closeExact() { if (busy == null) exact = null }

    /** The exact times changed: they are all there is, and everything outside them is not free. */
    fun times(with: (List<VnShift>) -> List<VnShift>) {
        val next = with(exact ?: return)
        change { exact = next; it.copy(shifts = FreeWeek.of(next).shifts()) }
    }

    fun off(at: Int, with: (VnDaysOff) -> VnDaysOff?) = change { h -> h.copy(off = h.off.changedAt(at, with)) }

    companion object {
        const val SAVING = "save"
        const val REMOVING = "remove"
    }
}

/** This list with what is [at] a place changed, or gone for null. */
internal fun <T : Any> List<T>.changedAt(at: Int, with: (T) -> T?): List<T> = mapIndexedNotNull { i, it -> if (i == at) with(it) else it }

/** When everybody is free, for the Plans tab and the plan editor, and the reader's own free times. */
internal class FreeTimesFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _free = MutableStateFlow<VnFreeTimes?>(null)
    /** As last answered; null before the first answer, and for a reader it isn't for. */
    val free: StateFlow<VnFreeTimes?> = _free

    private val _draft = MutableStateFlow<HoursDraft?>(null)
    /** The reader's free times while their page is open, or was left with something changed. */
    val draft: StateFlow<HoursDraft?> = _draft

    private val _unread = MutableStateFlow<String?>(null)
    /** Why the reader's free times couldn't be read; null while they can. */
    val unread: StateFlow<String?> = _unread

    private val _mine = MutableStateFlow<Boolean?>(null)
    /** Whether the reader is counted, after they saved theirs (true) or removed them (false) and until [free] says so itself; null for what it says. */
    val mine: StateFlow<Boolean?> = _mine

    private val _thanked = MutableStateFlow(false)
    /** The reader has just saved theirs for the first time, which Plans says once they are back there. */
    val thanked: StateFlow<Boolean> = _thanked

    /** Counts the reads: how many were asked for, and which of them is shown. */
    private var asked = 0
    private var shown = 0

    /** The reads up to this one were asked for before the reader's last save, and don't know of it. */
    private var before = 0

    override fun forget() {
        _free.value = null
        _draft.value = null
        _unread.value = null
        _mine.value = null
        _thanked.value = false
        shown = asked
    }

    override fun accessShown(access: VnAccess) {
        if (!mayDo(access, CAN_JOIN)) _free.value = null
    }

    /** Reads when everybody is free. One that fails leaves what is there, and so does one overtaken by a later. */
    suspend fun read() {
        val api = asking ?: return
        val turn = ++asked
        val fresh = runCatchingCancellable { api.freeTimes(ZoneId.systemDefault().id) }.getOrNull() ?: return
        if (turn <= shown) return
        shown = turn
        _free.value = fresh
        if (turn > before) _mine.value = null
    }

    /** What is known of a time without asking: that of the best time of one of the days. */
    fun knownAt(at: Long): VnFreeTimes? = _free.value?.let { f -> f.days.firstNotNullOfOrNull { d -> d.best?.takeIf { it.start == at } }?.let { taken(f, it) } }

    /** The same with who is free [at] a time, for the plan [plan] when it would move there; null when it couldn't be read. */
    suspend fun readAt(at: Long, plan: String?): VnFreeTimes? {
        val api = asking ?: return null
        return runCatchingCancellable { api.freeTimes(ZoneId.systemDefault().id, at, plan) }.getOrNull()
    }

    /** Plans, where it was said that they are counted now, was left. */
    fun thanksSaid() { _thanked.value = false }

    /** The page of the reader's free times opened: they are read, unless something changed was left there. */
    suspend fun readHours() {
        fun left() = _draft.value.let { it != null && (it.changed || it.busy != null) }
        if (left()) return
        _unread.value = null
        var read: VnHours? = null
        val trouble = plugin.trying("Couldn’t read your free times") { read = it.myHours() }?.let(::freeTimesSaid)
        if (left()) return
        if (trouble == null) _draft.value = read?.let { HoursDraft(it, ZoneId.systemDefault().id) }
        else if (_draft.value == null) _unread.value = trouble
    }

    fun closeHours() { _draft.value = null }

    fun saveHours(d: HoursDraft) {
        if (d.savable) working(d, HoursDraft.SAVING, "Couldn’t save your free times") { it.saveHours(tidiedHours(d.now)) }
    }

    fun removeHours(d: HoursDraft) = working(d, HoursDraft.REMOVING, "Couldn’t remove your free times") { it.removeHours() }

    /** On the session's scope, so that leaving the page can't cut it short. The free times are read again at once: the snapshot's word for them comes later. */
    private fun working(d: HoursDraft, what: String, failure: String, work: suspend (VillaNetApi) -> Unit) {
        if (d.busy != null || d.done) return
        val r = repo ?: return
        val api = asking
        if (api == null) { d.trouble = VillaNetApi.notAnswering(plugin.shownName); return }
        d.busy = what
        d.trouble = null
        r.scope.launch {
            try {
                work(api)
                if (repo === r) {
                    before = asked
                    _mine.value = what == HoursDraft.SAVING
                    _thanked.value = what == HoursDraft.SAVING && !d.saved.set
                }
                d.done = true
                if (_draft.value === d) _draft.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                d.trouble = freeTimesSaid(refusalOf(r, failure, e))
            } finally {
                d.busy = null
            }
            if (d.done) read()
        }
    }
}
