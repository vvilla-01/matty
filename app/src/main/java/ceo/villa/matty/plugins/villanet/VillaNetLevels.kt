package ceo.villa.matty.plugins.villanet

import ceo.villa.matty.data.runCatchingCancellable
import ceo.villa.matty.plugins.PersonFacts
import ceo.villa.matty.plugins.PersonLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** The first Matty Plugin with levels and profile looks: additions to contract 4, so the version says, never the contract. */
internal const val LEVELS_SINCE = "4.8.0"
internal const val LOOKS_SINCE = "4.8.0"

/** Whether the plugin that answered `GET /access` with [version] has levels. Not before it has said. */
internal fun levelsOffered(version: String?): Boolean = !version.isNullOrBlank() && !olderThan(version, LEVELS_SINCE)

/** Whether the plugin that answered `GET /access` with [version] has profile looks. Not before it has said. */
internal fun looksOffered(version: String?): Boolean = !version.isNullOrBlank() && !olderThan(version, LOOKS_SINCE)

/** Whether the snapshot's word for the looks ([looks]) says pictures behind names are on: only then is one offered. */
internal fun lookPicturesOffered(looks: VnLooksRef?): Boolean = looks?.pictures == true

/** After the snapshot says a list has changed, it is read a random share of this later, so everybody's apps don't ask at once. */
internal const val PEOPLE_SPREAD_MS = 3_000L

/** With no copy in hand, a read that failed is not tried again for this long after it, nor for the next gap after a second failure. */
internal const val PEOPLE_RETRY_MS = 15_000L

/** The longest the gap after failed reads grows to. */
internal const val PEOPLE_RETRY_MOST_MS = 120_000L

/** The gap after [failures] failed reads in a row (at least one): 15 s, doubled for each one more, at most 2 minutes. */
internal fun peopleRetryGap(failures: Int, retryMs: Long = PEOPLE_RETRY_MS): Long {
    var gap = retryMs
    repeat((failures - 1).coerceIn(0, 30)) { gap = minOf(gap * 2, PEOPLE_RETRY_MOST_MS) }
    return minOf(gap, PEOPLE_RETRY_MOST_MS)
}

/**
 * The app's copy of a list about people that the snapshot carries one word for (`GET /levels`,
 * `GET /looks`), shown beside names everywhere: in post headers, member rows and profiles.
 *
 * It is read with the tag of the copy in hand, so "unchanged" costs a few bytes:
 *
 *  - when the snapshot's word for it ([follow]) is not the copy's version: at once with no copy,
 *    and a random moment later ([spreadMs]) when there is one, since the word moves for every
 *    app at the same time; with Matty in the background, on coming back ([cameBack]). With no
 *    copy after a read that failed, not before a gap has passed ([peopleRetryGap]: 15 s, growing
 *    to 2 minutes while reads keep failing), and then a random moment later as well;
 *  - when something that shows it opens ([lookedAt]: a profile, the Boards tab) and the copy is
 *    behind the word or there is none.
 *
 * Nothing is read while [allowed] says no (the feature is off, or the plugin is older than it).
 * One read at a time; a read that fails keeps what there is. Not thread-safe: everything happens
 * on [scope]'s one thread. [clock] is in milliseconds and only ever compared with itself.
 */
internal class PeopleShelf<T : Any>(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val fetch: suspend (tag: String?) -> VillaNetApi.Tagged<T>?,
    /** Written here, read by the UI. */
    private val held: MutableStateFlow<T?>,
    private val versionOf: (T) -> String,
    private val allowed: () -> Boolean = { true },
    private val visible: () -> Boolean = { true },
    private val jitter: () -> Double = { Math.random() },
    private val spreadMs: Long = PEOPLE_SPREAD_MS,
    private val retryMs: Long = PEOPLE_RETRY_MS,
) {
    private var tag: String? = null

    /** Reads failed in a row, and when the last of them did, by [clock]: 0 and null since one succeeded. */
    private var failures = 0
    private var failedAt: Long? = null

    /** The snapshot's word, as last shown; null before the first. */
    private var word: String? = null
    private var reading: Job? = null
    private var following: Job? = null

    /** Asked to read again while a read was out: one more follows it. */
    private var again = false

    /** The word moved while Matty was in the background: read on coming back. */
    private var behindNow = false

    private fun copyVersion(): String? = held.value?.let(versionOf)

    /** The snapshot's word, each time a snapshot is shown. */
    fun follow(version: String?) {
        if (version.isNullOrEmpty()) return
        word = version
        if (copyVersion() == version) return
        if (!visible()) { behindNow = true; return }
        if (held.value == null) {
            // Not on every snapshot while the read keeps failing: after the gap, and spread as below.
            val failed = failedAt ?: return read()
            if (clock() - failed < peopleRetryGap(failures, retryMs)) return
        }
        if (following?.isActive == true) return
        following = scope.launch {
            delay((jitter().coerceIn(0.0, 1.0) * spreadMs).toLong())
            // A read already out may bring the word: wait for it, and read unless it did.
            reading?.join()
            if (copyVersion() != word) read()
        }
    }

    /** Something that shows the list has opened: read when there is no copy, or it is behind the word. */
    fun lookedAt() {
        if (held.value == null || (word != null && word != copyVersion())) read()
    }

    /** Matty came to the front: read if the word moved while it was away. */
    fun cameBack() {
        if (!behindNow) return
        behindNow = false
        if (word != null && word != copyVersion()) read()
    }

    /** The reader's own change, as its answer said it: shown at once, and the list read again behind it. */
    fun took(change: (T?) -> T?) {
        held.value = change(held.value)
        behind()
    }

    /** The copy in hand may be behind the server: read again, with its tag, so it costs nothing when it isn't. */
    fun behind() {
        if (reading?.isActive == true) again = true else read()
    }

    private fun read() {
        if (reading?.isActive == true || !allowed()) return
        reading = scope.launch {
            do {
                again = false
                runCatchingCancellable { fetch(if (held.value != null) tag else null) }.onSuccess { fresh ->
                    failures = 0
                    failedAt = null
                    if (fresh != null) {
                        tag = fresh.tag
                        held.value = fresh.value
                    }
                }.onFailure {
                    failures++
                    failedAt = clock()
                }
            } while (again && allowed())
        }
    }

    /** The feature went off, or the server was left: nothing of it stays to be shown. */
    fun clear() {
        reading?.cancel()
        following?.cancel()
        reading = null; following = null
        tag = null
        word = null
        again = false
        behindNow = false
        failures = 0
        failedAt = null
        held.value = null
    }
}

// ---- what is shown beside names ---------------------------------------------------------------

/**
 * Everybody's facts with their level and look beside them: [levels] by user id (null while levels
 * are off or not yet read, and then nobody has a level; otherwise everybody already in [base] who
 * is not listed is at 0), [looks] by user id (null while looks are off).
 */
internal fun withLevelsAndLooks(base: Map<String, PersonFacts>, levels: Map<String, Int>?, looks: Map<String, PersonLook>?): Map<String, PersonFacts> {
    if (levels == null && looks.isNullOrEmpty()) return base
    val ids = base.keys + levels?.keys.orEmpty() + looks?.keys.orEmpty()
    return ids.associateWith { id ->
        val f = base[id] ?: PersonFacts.None
        f.copy(level = if (levels == null) null else levels[id] ?: 0, look = looks?.get(id))
    }
}

/**
 * What somebody who is in none of the maps is shown as: at level 0 while levels are on and read
 * ([levelsOn]), and nothing otherwise.
 */
internal fun unlistedFacts(levelsOn: Boolean): PersonFacts? = if (levelsOn) PersonFacts(level = 0) else null

// ---- the level on a profile ---------------------------------------------------------------------

/** Somebody's level, in words: [title] "Level 3", [progress] 0 to 1 for the ring, and [toNext] and [standing] for who asks for more. */
internal data class RankWords(val title: String, val progress: Float, val toNext: String?, val standing: String) {
    /** Under [title] in the window the ring opens. */
    val lines: List<String> get() = listOfNotNull(toNext, standing.ifEmpty { null })
    /** The ring to a screen reader, which hears everything at once. */
    val said: String get() = (listOf(title) + lines).joinToString(". ")
}

/**
 * What a profile says of a level: the level from the list ([listed], 0 for somebody not on it) until the
 * server's figures ([person]) are in, and then theirs.
 */
internal fun rankWords(listed: Int, person: VnLevelPerson?): RankWords {
    if (person == null) return RankWords("Level $listed", 0f, null, "")
    val progress = if (person.nextXP > 0) (person.levelXP.toFloat() / person.nextXP).coerceIn(0f, 1f) else 0f
    val toNext = if (person.nextXP > 0) "${thousands(person.levelXP)} of ${thousands(person.nextXP)} XP to level ${person.level + 1}" else null
    val messages = if (person.messages == 1L) "1 message" else "${thousands(person.messages)} messages"
    val standing = if (person.rank > 0) "Rank ${person.rank} · $messages" else "Not ranked yet"
    return RankWords("Level ${person.level}", progress, toNext, standing)
}

/** A count the way the boards write it: 1,234. */
internal fun thousands(n: Long): String = "%,d".format(n)

/** The line under the Chat board when it shows fewer people than have any XP: "Top 10 of 42". */
internal fun chatBoardFoot(shown: Int, total: Int): String? = if (total > shown && shown > 0) "Top $shown of $total" else null
