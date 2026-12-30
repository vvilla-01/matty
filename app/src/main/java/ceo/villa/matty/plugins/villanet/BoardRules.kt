package ceo.villa.matty.plugins.villanet

// What the Boards tab shows and in which order, worked out from `GET /boards`. Everybody's place
// is the server's; here is only which boards there are to look at, and how their figures read.

/** The boards, in the order of their tabs. [name] is what the last one looked at is remembered by. */
internal enum class BoardTab(val label: String) {
    Streamers("Streamers"), Snoopers("Snoopers"), Clippers("Clippers"), Chat("Chat"), Achievements("Achievements"), You("You"),
}

/**
 * The boards there are. Streamers always. Snoopers while its board is switched on, so it can say
 * that nobody has watched yet, and Clippers while clips are on ([clipsOn]) or somebody is the Best
 * Clipper. Chat while levels are on ([chatOn]), Achievements while there are any to reach, and
 * You for a reader who has awards of their own ([own]).
 */
internal fun boardTabs(b: VnBoards, clipsOn: Boolean, chatOn: Boolean, own: Boolean): List<BoardTab> = listOfNotNull(
    BoardTab.Streamers,
    BoardTab.Snoopers.takeIf { b.watchBoards || b.watchMonth.isNotEmpty() || b.watchAllTime.isNotEmpty() },
    BoardTab.Clippers.takeIf { clipsOn || b.bestClipper != null },
    BoardTab.Chat.takeIf { chatOn },
    BoardTab.Achievements.takeIf { b.achievementKinds.isNotEmpty() },
    BoardTab.You.takeIf { own },
)

/** The boards there are to look at in what is in hand, the Chat board while levels are on; none before the panel has both. */
internal fun boardsNow(snap: VnSnapshot?, boards: VnBoards?, access: VnAccess?): List<BoardTab> =
    if (snap == null || boards == null) emptyList()
    else boardTabs(boards, clipsOn = snap.clips?.enabled == true, chatOn = snap.levels != null && levelsOffered(access?.version), own = mayDo(access, CAN_AWARDS))

/**
 * The board to open on: the one last looked at ([last], a tab's name) while it is still there,
 * otherwise the first with anybody on it.
 */
internal fun boardOpened(tabs: List<BoardTab>, last: String?, b: VnBoards): BoardTab {
    tabs.firstOrNull { it.name == last }?.let { return it }
    return tabs.firstOrNull { tab ->
        when (tab) {
            BoardTab.Streamers -> b.month.isNotEmpty() || b.allTime.isNotEmpty() || b.monthMedals.isNotEmpty()
            BoardTab.Snoopers -> b.watchMonth.isNotEmpty() || b.watchAllTime.isNotEmpty()
            BoardTab.Clippers -> b.bestClipper != null
            BoardTab.Achievements -> b.achievements.isNotEmpty()
            else -> false
        }
    } ?: BoardTab.Streamers
}

/** "3 streamers · 3h 30m between them": the line under an hours board's name. The hours are those of the rows it shows. */
internal fun hoursBoardSub(leaders: List<VnLeader>, total: Int, one: String): String =
    counted(maxOf(total, leaders.size).toLong(), one) + " · " + VillaNetAwardLogic.duration(leaders.sumOf { it.seconds }) + " between them"

/** "Showing the top 10 of 25.", under a board that names fewer than are on it; null when it names them all. */
internal fun boardFoot(shown: Int, total: Int): String? = if (shown > 0 && total > shown) "Showing the top $shown of $total." else null

/** The line under the Chat board's name: "Top 10 of 25", or "4 people · 9,120 XP between them" when it names them all. */
internal fun chatBoardSub(rows: List<VnChatRow>, total: Int): String =
    chatBoardFoot(rows.size, total) ?: (counted(maxOf(total, rows.size).toLong(), "person", "people") + " · ${thousands(rows.sumOf { it.xp.coerceAtLeast(0) })} XP between them")

/** The part of a board's row that is filled: [value] beside the first's ([most]). A little even for a little. */
internal fun boardShare(value: Long, most: Long): Float = if (most <= 0) 0f else (value.toFloat() / most).coerceIn(0.02f, 1f)

/** "2h 10m of it on Twitch": how much of a streamer's time was there; null when none was. */
internal fun twitchPart(l: VnLeader): String? = if (l.twitchSeconds > 0) "${VillaNetAwardLogic.duration(l.twitchSeconds)} of it on Twitch" else null

/** What a screen reader hears of a time: "2 hours 10 minutes". */
internal fun durationSaid(seconds: Long): String {
    val m = seconds / 60
    val h = m / 60
    return when {
        m == 0L -> counted(seconds, "second")
        h == 0L -> counted(m, "minute")
        h < 24 && m % 60 != 0L -> counted(h, "hour") + " " + counted(m % 60, "minute")
        else -> counted(h, "hour")
    }
}

/** "1st", "2nd", "11th": a place, for a screen reader. */
internal fun ordinal(n: Int): String {
    val end = if (n % 100 in 11..13) "th" else when (n % 10) { 1 -> "st"; 2 -> "nd"; 3 -> "rd"; else -> "th" }
    return "$n$end"
}

/** A person's name on a board from what the server sent of it. */
internal fun boardName(displayName: String, username: String): String =
    displayName.ifBlank { if (username.isBlank()) "Somebody" else "@$username" }

/** One person's podiums in months that have ended: [places] holds the months of first, second and third, newest first. */
internal data class MedalRow(val userId: String, val name: String, val places: List<List<String>>)

/** The table of monthly medals: most wins first, then most second places, then thirds, then by name. */
internal fun medalRows(medals: List<VnMonthMedals>): List<MedalRow> = medals
    .map { m -> MedalRow(m.userId, boardName(m.displayName, m.username), listOf(m.gold, m.silver, m.bronze).map { it.sortedDescending() }) }
    .filter { row -> row.places.any { it.isNotEmpty() } }
    .sortedWith(
        compareByDescending<MedalRow> { it.places[0].size }.thenByDescending { it.places[1].size }.thenByDescending { it.places[2].size }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.userId },
    )

/** "Podium finishes in months that have ended · 3 months": each month once, however many stood on its podium. */
internal fun medalsSub(rows: List<MedalRow>): String =
    "Podium finishes in months that have ended · " + counted(rows.flatMapTo(HashSet()) { it.places.flatten() }.size.toLong(), "month")

/** Each streamer's biggest fan, the most hours first. */
internal fun fanRows(fans: List<VnFan>): List<VnFan> =
    fans.sortedWith(compareByDescending<VnFan> { it.hours }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.streamer })

/** One step of an achievement's ladder, and who stands on it. */
internal data class Rung(val tier: Int, val step: Long, val people: List<VnAchiever>)

/** A family's ladder, the highest step first, each with the people whose highest step it is. */
internal fun ladder(kind: VnAchievementKind, holders: List<VnAchiever>): List<Rung> {
    val at = holders.groupBy { it.tierOf(kind) }
    return kind.tiers.mapIndexed { i, step -> Rung(i + 1, step, at[i + 1].orEmpty()) }.reversed()
}

/** The highest step of [kind] anybody has reached; 0 for nobody. */
internal fun highestStep(kind: VnAchievementKind, holders: List<VnAchiever>): Int = holders.maxOfOrNull { it.tierOf(kind) } ?: 0

/** "Hours streamed · 4 people". */
internal fun familySub(kind: VnAchievementKind, holders: List<VnAchiever>): String =
    familyCounts(kind) + " · " + counted(holders.count { it.tierOf(kind) > 0 }.toLong(), "person", "people")

/** A step past the last there is counts as the last, so somebody the server put there still stands on the ladder. */
private fun VnAchiever.tierOf(kind: VnAchievementKind): Int = (have.firstOrNull { it.id == kind.id }?.tier ?: 0).coerceIn(0, kind.tiers.size)
