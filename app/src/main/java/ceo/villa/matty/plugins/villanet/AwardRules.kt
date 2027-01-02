package ceo.villa.matty.plugins.villanet

// The little the app itself works out about awards. Who holds what, and what goes beside
// anybody's name, the server decides. What is left is what a choice being made will look like
// before it is saved (by the rule the server then applies to it), the words of an achievement's
// ladder, and which new step there is to tell the reader of.

/** The most awards anybody shows beside their name. */
internal const val AWARDS_SHOWN_MOST = 4

/** What Automatic shows, whichever of them are held, in this order. */
internal val AWARDS_AUTOMATIC = listOf("alltime", "month", "snooper", "clipper")

/** What the picker says of an award somebody chose and doesn't hold just now. */
internal const val AWARD_NOT_HELD = "Not yours right now"

/** The name of step [tier] of [kind] ("Streamed 100 hours"): the server's words; past the last step, the last one's. */
internal fun stepName(kind: VnAchievementKind, tier: Int): String =
    kind.names.getOrNull(minOf(kind.names.size, tier).coerceAtLeast(1) - 1)?.ifBlank { null } ?: kind.name

/** A step in a word, for a ladder: "250 h", "6 months", "100"; for what is done once and has the one, "Added" free times, a "Connected" account and an "Official" app. */
internal fun stepShort(kind: VnAchievementKind, step: Long): String = when (kind.unit) {
    "months" -> counted(step, "month")
    "thumbs" -> "$step"
    "once" -> "Added"
    "account" -> "Connected"
    "app" -> "Official"
    else -> "$step h"
}

/** The unit of [count] of [kind], as in "62 of 100 hours". */
internal fun unitOf(kind: VnAchievementKind, count: Long): String = when (kind.unit) {
    "months" -> if (count == 1L) "month" else "months"
    "thumbs" -> "thumbs up"
    else -> if (count == 1L) "hour" else "hours"
}

/** What a family is listed under: "On air", "Podium", or a service's, an official app's or a 24/7 channel's own name. */
internal fun familyHead(kind: VnAchievementKind): String = when (kind.id) {
    "streamed" -> "On air"
    "snooped" -> "Snooper"
    "podium" -> "Podium"
    "thumbs" -> "Clipper"
    else -> kind.name
}

/** What a family counts, said under its head. */
internal fun familyCounts(kind: VnAchievementKind): String = when (kind.id) {
    "streamed" -> "Hours streamed"
    "snooped" -> "Hours watching others"
    "podium" -> "Months ended on a podium"
    "thumbs" -> "Thumbs up on their clips"
    "freetimes" -> "Added their free times"
    "steam", "twitch", "hytale" -> "Connected their ${kind.name} account"
    "android", "plasma" -> "Opened the official app"
    else -> "Hours watching"
}

/** What the Achievements board says while nobody has one: the quickest of [kinds] there is. */
internal fun quickest(kinds: List<VnAchievementKind>): String = when {
    kinds.any { it.unit == "once" } -> "The quickest is adding your free times."
    kinds.any { it.unit == "app" } -> "The quickest is opening the official Matty app."
    else -> "The first comes at 10 hours streamed or watched."
}

/**
 * What [choice] would show beside the reader's name out of all they hold ([held]). Null is
 * Automatic. One chosen and not held now is left out here and kept in the choice, so it comes
 * back where it was put. Never more than [AWARDS_SHOWN_MOST].
 */
internal fun shownAwards(held: List<VnAwardHeld>, choice: List<String>?): List<VnAwardHeld> =
    (choice?.distinct()?.take(AWARDS_SHOWN_MOST) ?: AWARDS_AUTOMATIC).mapNotNull { id -> held.firstOrNull { it.id == id } }

/**
 * The awards marked as new in the picker: held now, not chosen, and not held when the picker was
 * last opened on this device ([seen]; null for never opened, when nothing is new).
 */
internal fun newAwards(held: List<VnAwardHeld>, seen: Set<String>?, choice: List<String>?): Set<String> =
    if (seen == null) emptySet() else held.map { it.id }.filterTo(HashSet()) { it !in seen && it !in choice.orEmpty() }

/** What an award chosen and not held now is called, from its id. */
internal fun awardNameOf(id: String, kinds: List<VnAchievementKind>, fans: List<VnFan>): String = when (id) {
    "alltime" -> "All-time place"
    "month" -> "This month's place"
    "snooper" -> "Top Snooper"
    "clipper" -> "Best Clipper"
    "past" -> "Monthly champion"
    else -> when {
        id.startsWith("fan:") -> fans.firstOrNull { it.streamerId == id.removePrefix("fan:") }?.let { "Biggest fan of ${it.streamer}" } ?: "Biggest fan"
        else -> kinds.firstOrNull { "ach:${it.id}" == id }?.let(::familyHead) ?: "An award"
    }
}

/** [choice] with [id] added at the end, or taken out when it is in it; as it was when there is no room for one more. */
internal fun toggled(choice: List<String>, id: String): List<String> = when {
    id in choice -> choice - id
    choice.size >= AWARDS_SHOWN_MOST -> choice
    else -> choice + id
}

/** [choice] with [id] one place earlier ([by] -1) or later (1); as it was when it is already at that end. */
internal fun moved(choice: List<String>, id: String, by: Int): List<String> {
    val from = choice.indexOf(id)
    val to = from + by
    if (from < 0 || to !in choice.indices) return choice
    return choice.toMutableList().apply { add(to, removeAt(from)) }
}

/** How far along one family the reader is: [tier] steps reached, and [value] of the [next] step (0 once there is none left). */
internal data class StepProgress(val kind: VnAchievementKind, val tier: Int, val value: Long?, val next: Long, val linked: Boolean = true) {
    /** The share of the way to the next step, by the same figures as [words]; null while they aren't known. */
    val share: Float? get() = when {
        value == null -> null
        next <= 0 -> 1f
        else -> (value.toFloat() / next).coerceIn(0f, 1f)
    }

    /**
     * "62 of 100 hours", or that there is nothing left to reach; null while the figures aren't
     * known. Free times are added, an account is connected and an app is opened, or they aren't,
     * so there it is what to do. Only a [linked] reader can connect an account.
     * Whoever reads this has Matty for Android open, so what that one waits for is the server's
     * check of it.
     */
    val words: String? get() = when {
        value == null -> null
        next <= 0 -> "All done"
        kind.unit == "once" -> "Add your free times to get it"
        kind.unit == "account" -> if (linked) "Connect your ${kind.name} account to get it" else "Link your stream, then connect your ${kind.name} account to get it"
        kind.id == "android" -> "Yours once this phone's Matty passes the app check in Settings > Verification"
        kind.unit == "app" -> "Open the official app on your computer to get it"
        else -> "$value of $next ${unitOf(kind, next)}"
    }

    /** The step the reader is at, or the first one when they are at none. */
    val title: String get() = if (tier > 0) stepName(kind, tier) else "Next: ${stepName(kind, 1)}"
}

/**
 * The reader's own progress, family by family: from [progress] once the server has answered, and
 * until then (null) only the step the boards say they hold ([have]), with no figure, rather than
 * "0 of 10 hours" for somebody at 250. [linked] is whether the reader has linked their stream.
 */
internal fun progressRows(kinds: List<VnAchievementKind>, have: List<VnStepHeld>, progress: List<VnProgress>?, linked: Boolean = true): List<StepProgress> = kinds.map { kind ->
    if (progress == null) StepProgress(kind, have.firstOrNull { it.id == kind.id }?.tier ?: 0, null, 0, linked)
    else {
        val mine = progress.firstOrNull { it.id == kind.id }
        val value = (mine?.value ?: 0).coerceAtLeast(0)
        StepProgress(kind, kind.tiers.count { value >= it }, value, mine?.next ?: kind.tiers.firstOrNull() ?: 0, linked)
    }
}

/** One step to tell the reader of. */
internal data class NewStep(val family: String, val tier: Int)

/**
 * Which new steps there are to say, one for each family that has one, in the catalogue's order,
 * and what to remember afterwards. [seen] is the highest step ever noted here for this reader,
 * by family; null the first time. The first sight of a reader says nothing, so steps from long
 * ago don't arrive in a burst; nor does the first sight of a family (one switched on since); and
 * a figure that dips and comes back is not said twice.
 */
internal fun stepsToSay(seen: Map<String, Int>?, kinds: List<VnAchievementKind>, have: List<VnStepHeld>): Pair<Map<String, Int>, List<NewStep>> {
    val keep = LinkedHashMap(seen.orEmpty())
    val says = ArrayList<NewStep>()
    for (kind in kinds) {
        val tier = have.firstOrNull { it.id == kind.id }?.tier ?: 0
        val before = seen?.get(kind.id)
        if (before != null && tier > before) says += NewStep(kind.id, tier)
        keep[kind.id] = maxOf(keep[kind.id] ?: 0, tier)
    }
    return keep to says
}

/** "1 month", "6 months": [n] of [one]. */
internal fun counted(n: Long, one: String, many: String = one + "s"): String = "$n ${if (n == 1L) one else many}"
