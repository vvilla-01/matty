package ceo.villa.matty.plugins.villanet

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ceo.villa.matty.R
import ceo.villa.matty.plugins.PersonAward
import ceo.villa.matty.ui.components.Avatar
import ceo.villa.matty.ui.home.AwardPicture
import ceo.villa.matty.ui.theme.Matty
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch

/*
 * VillaNET awards on a profile. Which rows somebody's record has, in which order and under what
 * title is decided by the plugin (its awards_decide.go) and read from GET /boards, so a profile
 * reads the same here as in the browser without the app knowing a single rule about who holds
 * what. (Until VillaNET 3.6.0 the rules were ported here by hand from the web panel, and both
 * worked the record out of the snapshot.) What is left here is the app's own: a tile for each award
 * with its artwork, and its figures written the reader's way, a duration and a month in their locale.
 */

/** The badge art from the plugin's artwork/badges, bundled (the plugin serves no images). */
sealed interface AwardMark {
    data class Art(@DrawableRes val res: Int, val studs: Int = 0) : AwardMark
    data object Medal : AwardMark
}

/**
 * One award as a profile draws it: a square with its picture, how often they have it in the corner
 * when that is more than once, and the rest in words under the squares while it is the one picked.
 */
data class AwardTile(
    /** Which it is, whatever becomes of its place, its count or its words. */
    val key: String,
    val mark: AwardMark,
    val title: String,
    /** When and how much: "December · 35h", or the months. */
    val detail: String?,
    /** 1 gold, 2 silver, 3 bronze; 0 the neutral tint. */
    val tint: Int,
    /** All of it, for a screen reader. */
    val says: String,
    val count: Int = 1,
    /** Not an award of theirs: their own biggest fan, whose face stands for the picture. */
    val fan: FanOf? = null,
)

data class FanOf(val fanId: String, val fan: String, val hours: Long)

object VillaNetAwardLogic {
    private val TITLES = mapOf(1 to "Champion", 2 to "Runner-up", 3 to "Third place")
    private val MONTHLY_TITLES = mapOf(2 to "Monthly runner-up", 3 to "Monthly third place")
    private val ALLTIME = mapOf(1 to R.drawable.vn_stream_alltime_1, 2 to R.drawable.vn_stream_alltime_2, 3 to R.drawable.vn_stream_alltime_3)
    private val MONTHLY = mapOf(1 to R.drawable.vn_stream_monthly_1, 2 to R.drawable.vn_stream_monthly_2, 3 to R.drawable.vn_stream_monthly_3)
    private val PAST = mapOf(1 to R.drawable.vn_stream_past_1, 2 to R.drawable.vn_stream_past_2, 3 to R.drawable.vn_stream_past_3)
    private val COINS = mapOf(
        "streamed" to listOf(R.drawable.vn_ach_streamed_1, R.drawable.vn_ach_streamed_2, R.drawable.vn_ach_streamed_3, R.drawable.vn_ach_streamed_4, R.drawable.vn_ach_streamed_5, R.drawable.vn_ach_streamed_6),
        "snooped" to listOf(R.drawable.vn_ach_snooped_1, R.drawable.vn_ach_snooped_2, R.drawable.vn_ach_snooped_3, R.drawable.vn_ach_snooped_4, R.drawable.vn_ach_snooped_5, R.drawable.vn_ach_snooped_6),
        "podium" to listOf(R.drawable.vn_ach_podium_1, R.drawable.vn_ach_podium_2, R.drawable.vn_ach_podium_3, R.drawable.vn_ach_podium_4, R.drawable.vn_ach_podium_5, R.drawable.vn_ach_podium_6),
        "thumbs" to listOf(R.drawable.vn_ach_thumbs_1, R.drawable.vn_ach_thumbs_2, R.drawable.vn_ach_thumbs_3, R.drawable.vn_ach_thumbs_4, R.drawable.vn_ach_thumbs_5, R.drawable.vn_ach_thumbs_6),
        "channel" to listOf(R.drawable.vn_ach_channel_1, R.drawable.vn_ach_channel_2, R.drawable.vn_ach_channel_3, R.drawable.vn_ach_channel_4, R.drawable.vn_ach_channel_5, R.drawable.vn_ach_channel_6),
        // Matty's official apps: one step, so one coin.
        "android" to listOf(R.drawable.vn_ach_android_1),
        "plasma" to listOf(R.drawable.vn_ach_plasma_1),
    )

    private fun plural(n: Long, word: String) = "$n $word" + if (n == 1L) "" else "s"

    /** format.ts formatDuration. */
    fun duration(seconds: Long): String {
        val m = seconds / 60
        val h = m / 60
        return when {
            h == 0L -> when { seconds == 0L -> "0m"; m == 0L -> "${seconds}s"; else -> "${m}m" }
            h < 24 && m % 60 != 0L -> "${h}h ${m % 60}m"
            else -> "${h}h"
        }
    }

    /** badges.tsx glyphOf + the coin for a tier (7 and 8 are the tier-5 coin with studs). */
    fun coin(id: String, tier: Int): AwardMark.Art {
        val glyph = if (id in COINS) id else "channel"
        val list = COINS.getValue(glyph)
        return if (list.size == 1) AwardMark.Art(list[0])
        else if (tier >= 7) AwardMark.Art(list[4], studs = (tier - 5).coerceAtMost(3))
        else AwardMark.Art(list[tier.coerceIn(1, 6) - 1])
    }

    /**
     * The picture of one award beside a name. Null for one this app has no picture of (a kind a
     * newer plugin adds, a place there is no medal for): drawn as nothing, never as another award.
     */
    fun badge(a: VnAwardBeside): AwardMark.Art? = when (a.kind) {
        "alltime" -> ALLTIME[a.rank]?.let { AwardMark.Art(it) }
        "month" -> MONTHLY[a.rank]?.let { AwardMark.Art(it) }
        // A past month's medal has a star where this month's has its place, so neither is read as the other.
        "past" -> PAST[a.rank]?.let { AwardMark.Art(it) }
        "snooper" -> AwardMark.Art(R.drawable.vn_snoop_alltime_1)
        "clipper" -> AwardMark.Art(R.drawable.vn_clip_best)
        "fan" -> AwardMark.Art(R.drawable.vn_fan_biggest)
        "ach" -> if (a.family.isBlank() || a.tier < 1) null else coin(a.family, a.tier)
        else -> null
    }

    /** The awards the server puts beside a name, in its order, as the rest of the app draws them. */
    fun beside(awards: List<VnAwardBeside>): List<PersonAward> =
        if (awards.isEmpty()) emptyList() else awards.mapNotNull { a -> badge(a)?.let { PersonAward(it.res, it.studs, a.label) } }

    /** The medal of a place on the all-time board, on the month's, and on the Snoopers' all-time one; null for a place without one. */
    fun allTimeMedal(rank: Int): AwardMark.Art? = ALLTIME[rank]?.let { AwardMark.Art(it) }
    fun monthMedal(rank: Int): AwardMark.Art? = MONTHLY[rank]?.let { AwardMark.Art(it) }
    fun snooperMedal(rank: Int): AwardMark.Art? = if (rank == 1) AwardMark.Art(R.drawable.vn_snoop_alltime_1) else null

    /** "Runner-up in 2 months: Jun 2026, Apr 2026": a place in months that have ended, in words. */
    fun tallySaid(rank: Int, months: List<String>): String =
        "${TITLES[rank] ?: "Place $rank"} in " + plural(months.size.toLong(), "month") + ": " + months.joinToString { month(it) }

    private fun written(ym: String, skeleton: String, otherwise: String): String = runCatching {
        val loc = Locale.getDefault()
        val pattern = runCatching { android.text.format.DateFormat.getBestDateTimePattern(loc, skeleton) }.getOrDefault(otherwise)
        YearMonth.parse(ym).format(DateTimeFormatter.ofPattern(pattern, loc))
    }.getOrDefault(ym).replace(' ', '\u00A0')

    /** Intl {month:'short', year:'numeric'} equivalent: the locale decides the order ("Aug 2026", "2026年8月"). */
    private fun month(ym: String): String = written(ym, "yMMM", "MMM yyyy")

    /** The months of a medal: each with its year while there are few, and by year when there are more ("2026: Nov, Oct, Aug, May"). In the order sent, which is newest first. */
    fun monthsInWords(months: List<String>): String =
        if (months.size <= 3) months.joinToString { month(it) }
        else months.groupBy { it.substringBefore('-') }.entries.joinToString("\n") { (year, of) -> "$year: " + of.joinToString { written(it, "LLL", "LLL") } }

    /** The podium's artwork for a place; first place for a place the server could not mean. */
    private fun podium(art: Map<Int, Int>, rank: Int) = AwardMark.Art(art[rank] ?: art.getValue(1))

    /**
     * Somebody's record as the boards have it, a tile for each award: nothing for most people, and
     * nothing until the boards have been read. What they hold, its order and its titles are the
     * server's; a kind this app has never heard of is shown by its title alone. Last comes who
     * *their* biggest fan is, when they have one.
     */
    fun tilesFor(b: VnBoards?, uid: String): List<AwardTile> {
        val rows = b?.people?.get(uid)?.rows.orEmpty()
        val fans = rows.filter { it.kind == "fan" }
        return rows.flatMap { r -> if (r.kind == "fan" && fans.size > 1) (if (r === fans[0]) listOf(fanOfMany(fans)) else emptyList()) else tilesOf(r) } +
            listOfNotNull(biggestFan(b, uid)?.let { fan ->
                val hours = plural(fan.hours, "hour")
                AwardTile("own fan", AwardMark.Art(R.drawable.vn_fan_biggest), "Biggest fan", "${fan.fan} · $hours", 1, "Biggest fan: ${fan.fan}, $hours", fan = fan)
            })
    }

    /** How many awards [tiles] stand for: three months won are three, and their own fan is none of theirs. */
    fun held(tiles: List<AwardTile>): Int = tiles.sumOf { if (it.fan == null) it.count else 0 }

    private fun tilesOf(r: VnAwardRow): List<AwardTile> = when (r.kind) {
        "board" -> {
            val time = duration(r.seconds) + if (r.doing.isBlank()) "" else " ${r.doing}"
            val (art, said) = when (r.id) {
                "alltime" -> podium(ALLTIME, r.rank) to "${r.title} for airtime, all time"
                // By its name, as the server sends it: the boards can be from before the month ended.
                "month" -> podium(MONTHLY, r.rank) to "${r.title} for airtime, ${r.board}"
                else -> AwardMark.Art(R.drawable.vn_snoop_alltime_1) to "${r.title}, all time"
            }
            listOf(AwardTile(r.id, art, r.title, "${r.board} · $time", r.rank, "$said: ${durationSaid(r.seconds)} ${r.doing}".trim()))
        }
        "clipper" -> {
            val score = plural(r.upvotes.toLong(), "upvote") + " on " + plural(r.clips.toLong(), "clip")
            listOf(AwardTile(r.id, AwardMark.Art(R.drawable.vn_clip_best), r.title, "All time · $score", r.rank, "${r.title}, the most upvoted clips of all time: $score"))
        }
        "fan" -> {
            val time = plural(r.hours, "hour") + " watching"
            listOf(AwardTile("fan", AwardMark.Art(R.drawable.vn_fan_biggest), r.title, time, r.rank, "${r.title}: $time"))
        }
        "achievements" -> r.steps.map { AwardTile("step ${it.id}", coin(it.id, it.tier), it.name, "Achievement", 0, "Achievement: ${it.name}") }
        // A medal a place, with the star of a month that is over: this month's has its place there.
        "months" -> listOfNotNull(
            if (r.gold.isEmpty()) null
            else AwardTile("past 1", podium(PAST, 1), r.title, monthsInWords(r.gold), 1, "${r.title}, " + plural(r.gold.size.toLong(), "month") + ": " + r.gold.joinToString { month(it) }, count = r.gold.size),
        ) + r.tallies.filter { it.months.isNotEmpty() }.map { t ->
            AwardTile("past ${t.rank}", podium(PAST, t.rank), MONTHLY_TITLES[t.rank] ?: r.title, monthsInWords(t.months), t.rank, tallySaid(t.rank, t.months), count = t.months.size)
        }
        else -> listOf(AwardTile(r.id.ifBlank { r.title }, AwardMark.Medal, r.title, null, r.rank, r.title))
    }

    /** The biggest fan of more than one streamer has one tile for all of them. */
    private fun fanOfMany(rows: List<VnAwardRow>): AwardTile {
        val each = rows.map { (it.streamer.ifBlank { it.title }) to plural(it.hours, "hour") }
        val title = "Biggest fan of ${rows.size} streamers"
        // Of many, the first are named.
        val named = if (each.size > 6) each.take(5) else each
        val more = listOfNotNull(if (named.size < each.size) "and ${each.size - named.size} more" else null)
        return AwardTile("fan", AwardMark.Art(R.drawable.vn_fan_biggest), title, (named.map { (who, time) -> "$who · $time" } + more).joinToString("\n"), 1,
            "$title: " + (named.map { (who, time) -> "$who, $time" } + more).joinToString(". "), count = rows.size)
    }

    /** PopoverLive's separate row: who this streamer's biggest fan is. */
    fun biggestFan(b: VnBoards?, uid: String): FanOf? =
        if (b == null || !b.fansOn) null else b.fans.firstOrNull { it.streamerId == uid }?.let { FanOf(it.fanId, it.fan, it.hours) }

    fun hoursInWords(h: Long) = plural(h, "hour")
}

// ---- drawing ------------------------------------------------------------------------------

private val GOLD = Color(0xFFF2C94C)
private val INK = Color(0xFF102338)

private val AwardShape = RoundedCornerShape(16.dp)

/** Gold, silver or bronze. */
private fun metalOf(rank: Int) = when (rank) {
    2 -> Color(0xFFC7CFD9)
    3 -> Color(0xFFDB944F)
    else -> GOLD
}

private fun tintFor(rank: Int) = when (rank) {
    1 -> Color(0xFFF2C94C).copy(alpha = 0.18f)
    3 -> Color(0xFFDB944F).copy(alpha = 0.16f)
    else -> Color(0xFFC7CFD9).copy(alpha = 0.13f)
}

/** icons.tsx MedalIcon: a ribbon over a coin, in VillaNET red. */
private val MedalIcon: ImageVector by lazy {
    val stroke = SolidColor(VillaNetRedColor)
    ImageVector.Builder("vnMedal", 24.dp, 24.dp, 24f, 24f).apply {
        listOf("M8 3h8l-2.6 6.6M8 3l2.6 6.6", "M17.5 15.5a5.5 5.5 0 1 1 -11 0a5.5 5.5 0 1 1 11 0", "M12 13v5").forEach { d ->
            addPath(PathParser().parsePathString(d).toNodes(), stroke = stroke, strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
        }
    }.build()
}
private val VillaNetRedColor = Color(0xFFC8102E)

@Composable
internal fun Mark(mark: AwardMark, size: Dp) {
    when (mark) {
        AwardMark.Medal -> Image(rememberVectorPainter(MedalIcon), null, Modifier.size(size * 0.8f))
        is AwardMark.Art -> AwardPicture(mark.res, mark.studs, size)
    }
}

/** A biggest fan's face, in the gold ring with the heart on it, as everywhere they are named as one. */
@Composable
internal fun FanFace(url: String?, name: String, size: Dp) {
    Box(Modifier.size(size + 5.dp)) {
        Box(Modifier.size(size + 3.dp).background(GOLD, CircleShape).padding(1.5.dp)) { Avatar(url, name, size) }
        Icon(Icons.Filled.Favorite, null, tint = Color(0xFFE5484D),
            modifier = Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 4.dp).size(size / 2))
    }
}

/** The least a tile is wide; they grow to fill their row. */
private val TILE = 52.dp
private val TILE_GAP = 8.dp

/** How many tiles stand in a row [width] wide. */
internal fun tilesInARow(width: Dp): Int = ((width + TILE_GAP) / (TILE + TILE_GAP)).toInt().coerceAtLeast(3)

/**
 * The awards on someone's profile, in one card: a square for each, and under them what the picked
 * one is for, the first until another is tapped. Somebody's only award has its words beside it.
 * Nothing at all when they have none, and nothing until the boards have been read (the plugin
 * asks as the profile opens: [VillaNetPlugin.boardsLookedAt]).
 */
@Composable
fun VillaNetAwardList(boards: VnBoards?, userId: String, name: String, avatarUrl: (String) -> String) {
    val tiles = remember(boards, userId) { VillaNetAwardLogic.tilesFor(boards, userId) }
    if (tiles.isEmpty()) return
    val c = Matty.colors
    val held = VillaNetAwardLogic.held(tiles)
    // By its key, so that the boards can change while one is picked.
    var picked by rememberSaveable(userId) { mutableStateOf<String?>(null) }
    val at = tiles.indexOfFirst { it.key == picked }.coerceAtLeast(0)
    val words = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().clip(Matty.CardShape).background(c.pill).padding(start = 14.dp, top = 14.dp, end = 14.dp)) {
        Row(Modifier.padding(bottom = 10.dp).semantics(mergeDescendants = true) { heading() }) {
            Text("$name awards", style = MaterialTheme.typography.titleSmall, color = c.title, modifier = Modifier.weight(1f))
            if (held > 1) Text("$held", style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
        if (tiles.size == 1) Row(
            Modifier.fillMaxWidth().padding(bottom = 14.dp).clearAndSetSemantics { contentDescription = tiles[0].says },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AwardSquare(tiles[0], avatarUrl, Modifier.size(TILE + 4.dp))
            Spacer(Modifier.width(12.dp))
            AwardWords(tiles[0], Modifier.weight(1f))
        } else {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val across = tilesInARow(maxWidth)
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                    tiles.chunked(across).forEachIndexed { row, some ->
                        Row(horizontalArrangement = Arrangement.spacedBy(TILE_GAP)) {
                            some.forEachIndexed { i, tile ->
                                val on = row * across + i == at
                                AwardSquare(
                                    tile, avatarUrl,
                                    Modifier.weight(1f).aspectRatio(1f),
                                    picked = on,
                                    // The awards are the last thing on a profile: what one is for can be below the edge.
                                    onPick = { picked = tile.key; scope.launch { withFrameNanos {}; words.bringIntoView() } },
                                )
                            }
                            repeat(across - some.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            AwardWords(tiles[at], Modifier.fillMaxWidth().bringIntoViewRequester(words).padding(top = 12.dp, bottom = 14.dp))
        }
    }
}

/** An award's picture on gold, silver or bronze, with how often they have it on its corner. */
@Composable
private fun AwardSquare(tile: AwardTile, avatarUrl: (String) -> String, modifier: Modifier, picked: Boolean = false, onPick: (() -> Unit)? = null) {
    val c = Matty.colors
    Box(modifier) {
        BoxWithConstraints(
            // On a light card the tint alone would be no square at all.
            Modifier.fillMaxSize().clip(AwardShape).background(if (c.isDark) Color.Transparent else c.background).background(tintFor(tile.tint))
                .then(if (picked) Modifier.border(2.dp, c.accent, AwardShape) else Modifier)
                .then(if (onPick != null) Modifier.selectable(picked, role = Role.Tab, onClick = onPick).semantics { contentDescription = tile.says } else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            val across = maxWidth
            if (tile.fan == null) Mark(tile.mark, across * 0.62f)
            // Without what stands for a missing picture, a letter: the tile says the whole name.
            else Box(Modifier.clearAndSetSemantics {}) { FanFace(avatarUrl(tile.fan.fanId), tile.fan.fan, across * 0.52f) }
        }
        if (tile.count > 1) TileCount(tile.count, tile.tint, Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp))
    }
}

/** A number in a circle on a tile's corner, cut out of the card. It keeps its size with larger text, as the tile does; the words say it. */
@Composable
private fun TileCount(count: Int, rank: Int, modifier: Modifier) {
    val digits = with(LocalDensity.current) { 11.dp.toSp() }
    Box(
        modifier.background(Matty.colors.pill, CircleShape).padding(2.dp).defaultMinSize(18.dp, 18.dp).background(metalOf(rank), CircleShape).padding(horizontal = 5.dp).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) { Text(if (count > 99) "99+" else "$count", color = INK, fontSize = digits, lineHeight = digits, fontWeight = FontWeight.Bold, maxLines = 1) }
}

/** What the picked award is for, and when. */
@Composable
private fun AwardWords(tile: AwardTile, modifier: Modifier) {
    val c = Matty.colors
    Column(modifier) {
        Text(tile.title, style = MaterialTheme.typography.titleSmall, color = c.title)
        val detail = tile.detail ?: return@Column
        // The fan in the colour they chose for their name, when they chose one.
        val chosen = tile.fan?.let { chosenNameColor(it.fanId, c.pill) }
        Text(
            buildAnnotatedString {
                if (tile.fan != null && chosen != null) { withStyle(SpanStyle(color = chosen)) { append(tile.fan.fan) }; append(detail.removePrefix(tile.fan.fan)) } else append(detail)
            },
            style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
        )
    }
}
