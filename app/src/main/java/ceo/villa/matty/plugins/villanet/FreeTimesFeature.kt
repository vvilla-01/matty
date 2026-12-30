package ceo.villa.matty.plugins.villanet

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PluginHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The reader's hours being changed: [now] as they stand, [saved] as the server has them. For
 * somebody who never entered any, [now] begins with a working week in [zone].
 */
@Stable
internal class HoursDraft(val saved: VnHours, zone: String) {
    private val opened = if (saved.set) saved else firstHours(zone)
    var now by mutableStateOf(opened)
        private set

    /** What is on its way: [SAVING] or [REMOVING]; null for nothing. */
    var busy by mutableStateOf<String?>(null)
    var trouble by mutableStateOf<String?>(null)

    /** It is saved, or removed: the page has nothing left to do. */
    var done by mutableStateOf(false)

    /** Whether closing the page would lose something. */
    val changed: Boolean get() = !sameHours(now, opened)

    /** Whether there is something to save, and nothing the server is sure to refuse. */
    val savable: Boolean get() = (!saved.set || !sameHours(now, saved)) && now.shifts.all { it.days.isNotEmpty() }

    fun change(with: (VnHours) -> VnHours) {
        if (busy != null) return
        now = with(now)
        trouble = null
    }

    fun shift(at: Int, with: (VnShift) -> VnShift?) = change { h -> h.copy(shifts = h.shifts.changedAt(at, with)) }
    fun off(at: Int, with: (VnDaysOff) -> VnDaysOff?) = change { h -> h.copy(off = h.off.changedAt(at, with)) }

    companion object {
        const val SAVING = "save"
        const val REMOVING = "remove"
    }
}

/** This list with what is [at] a place changed, or gone for null. */
internal fun <T : Any> List<T>.changedAt(at: Int, with: (T) -> T?): List<T> = mapIndexedNotNull { i, it -> if (i == at) with(it) else it }

/** When everybody is free, for the Plans tab and the plan editor, and the reader's own hours. */
internal class FreeTimesFeature(plugin: VillaNetPlugin) : VillaNetFeature(plugin) {
    private val _free = MutableStateFlow<VnFreeTimes?>(null)
    /** As last answered; null before the first answer, and for a reader it isn't for. */
    val free: StateFlow<VnFreeTimes?> = _free

    private val _draft = MutableStateFlow<HoursDraft?>(null)
    /** The reader's hours while their page is open, or was left with something changed. */
    val draft: StateFlow<HoursDraft?> = _draft

    private val _unread = MutableStateFlow<String?>(null)
    /** Why the reader's hours couldn't be read; null while they can. */
    val unread: StateFlow<String?> = _unread

    /** Counts the reads: how many were asked for, and which of them is shown. */
    private var asked = 0
    private var shown = 0

    override fun forget() {
        _free.value = null
        _draft.value = null
        _unread.value = null
        hoursOver = false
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
        if (turn > shown) { shown = turn; _free.value = fresh }
    }

    /** What is known of a time without asking: that of the best time of one of the days. */
    fun knownAt(at: Long): VnFreeTimes? = _free.value?.let { f -> f.days.firstNotNullOfOrNull { d -> d.best?.takeIf { it.start == at } }?.let { taken(f, it) } }

    /** The same with who is free [at] a time, for the plan [plan] when it would move there; null when it couldn't be read. */
    suspend fun readAt(at: Long, plan: String?): VnFreeTimes? {
        val api = asking ?: return null
        return runCatchingCancellable { api.freeTimes(ZoneId.systemDefault().id, at, plan) }.getOrNull()
    }

    /** Whether the hours' page is over the panel it was opened from, which is then where it was once they close. */
    var hoursOver = false
        private set

    fun openHours(host: PluginHost) {
        hoursOver = true
        host.openPanel(VILLANET_ID, mapOf(HOURS_ARG to "1"))
    }

    /** The hours' page has gone from the screen. */
    fun hoursLeft() { hoursOver = false }

    /** The hours' page opened: they are read, unless something changed was left there. */
    suspend fun readHours() {
        fun left() = _draft.value.let { it != null && (it.changed || it.busy != null) }
        if (left()) return
        _unread.value = null
        var read: VnHours? = null
        val trouble = plugin.trying("Couldn’t read your hours") { read = it.myHours() }
        if (left()) return
        if (trouble == null) _draft.value = read?.let { HoursDraft(it, ZoneId.systemDefault().id) }
        else if (_draft.value == null) _unread.value = trouble
    }

    fun closeHours() { _draft.value = null }

    fun saveHours(d: HoursDraft) {
        if (d.savable) working(d, HoursDraft.SAVING, "Couldn’t save your hours") { it.saveHours(tidiedHours(d.now)) }
    }

    fun removeHours(d: HoursDraft) = working(d, HoursDraft.REMOVING, "Couldn’t remove your hours") { it.removeHours() }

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
                d.done = true
                if (_draft.value === d) _draft.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                d.trouble = refusalOf(r, failure, e)
            } finally {
                d.busy = null
            }
            if (d.done) read()
        }
    }
}
