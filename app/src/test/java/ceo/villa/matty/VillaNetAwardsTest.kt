package ceo.villa.matty

import androidx.compose.ui.unit.dp
import ceo.villa.matty.data.api.MattermostJson
import ceo.villa.matty.plugins.villanet.AwardMark
import ceo.villa.matty.plugins.villanet.FanOf
import ceo.villa.matty.plugins.villanet.VillaNetAwardLogic
import ceo.villa.matty.plugins.villanet.VnAwardRow
import ceo.villa.matty.plugins.villanet.VnBoards
import ceo.villa.matty.plugins.villanet.VnRecord
import ceo.villa.matty.plugins.villanet.tilesInARow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A profile's awards. Which rows somebody has, in which order and under what title is the
 * server's to say (its awards_decide.go, held by its own tests and by boards.json in the
 * contract); what is checked here is what the app makes of rows it is given: a tile for each
 * award, its figures written out, how often they have it, and what is read aloud.
 */
class VillaNetAwardsTest {
    private val boards = MattermostJson.decodeFromString(VnBoards.serializer(), """
    {"version":"3f2a9c0d1e2f3a4b",
     "allTime":[{"rank":1,"title":"Dave","seconds":1483200,"userId":"dave","username":"dave","displayName":"Dave"},
                {"rank":2,"title":"Unnamed stream","seconds":900000},
                {"rank":3,"title":"Alice","seconds":712800,"userId":"alice","twitchSeconds":36000}],
     "month":[{"rank":1,"title":"Alice","seconds":43200,"userId":"alice"}],
     "monthLabel":"November 2026",
     "fans":[{"streamerId":"dave","streamer":"Dave","fanId":"alice","fan":"Alice","fanUsername":"alice","hours":41}],"fansOn":true,
     "people":{
       "dave":{"rows":[
         {"kind":"board","id":"alltime","rank":1,"title":"Champion","board":"All time","seconds":1483200},
         {"kind":"achievements","id":"achievements","rank":0,"title":"Achievements","steps":[
           {"id":"streamed","tier":4,"name":"Streamed 250 hours"},{"id":"podium","tier":2,"name":"On the podium 3 months"}]},
         {"kind":"months","id":"past","rank":1,"title":"Monthly champion","gold":["2026-09","2026-08"],"tallies":[{"rank":3,"months":["2026-05"]}]}]},
       "alice":{"rows":[
         {"kind":"board","id":"alltime","rank":3,"title":"Third place","board":"All time","seconds":712800},
         {"kind":"board","id":"month","rank":1,"title":"Champion","board":"November 2026","seconds":43200},
         {"kind":"board","id":"snooper","rank":1,"title":"Top Snooper","board":"All time","seconds":1101600,"doing":"watching others"},
         {"kind":"clipper","id":"clipper","rank":1,"title":"Best Clipper","upvotes":142,"clips":9},
         {"kind":"fan","id":"fan:dave","rank":1,"title":"Biggest fan of Dave","streamerId":"dave","streamer":"Dave","hours":41},
         {"kind":"achievements","id":"achievements","rank":0,"title":"Achievements","steps":[
           {"id":"streamed","tier":3,"name":"Streamed 100 hours"},{"id":"snooped","tier":4,"name":"Snooped 250 hours"},{"id":"thumbs","tier":3,"name":"100 thumbs up"}]}]},
       "dan":{"rows":[
         {"kind":"months","id":"past","rank":2,"title":"Monthly podium","tallies":[{"rank":2,"months":["2026-06"]},{"rank":3,"months":["2026-05","2026-04"]}]},
         {"kind":"marathon","id":"marathon","rank":2,"title":"Longest stream"}]}}}
    """)

    private fun tiles(uid: String, b: VnBoards? = boards) = VillaNetAwardLogic.tilesFor(b, uid)

    @Test fun dave() {
        val tiles = tiles("dave")
        // A coin for each achievement, a medal for each place in months that are over, and last his own fan.
        assertEquals(listOf("Champion", "Streamed 250 hours", "On the podium 3 months", "Monthly champion", "Monthly third place", "Biggest fan"), tiles.map { it.title })
        assertEquals("All time · 412h", tiles[0].detail)
        assertEquals("Champion for airtime, all time: 412 hours", tiles[0].says)
        assertEquals(listOf(1, 0, 0, 1, 3, 1), tiles.map { it.tint })
        assertEquals("Achievement", tiles[1].detail)
        assertEquals("Achievement: Streamed 250 hours", tiles[1].says)
        assertEquals(VillaNetAwardLogic.coin("streamed", 4), tiles[1].mark)
        // How often is the number on the tile's corner. Newest first, as sent: the app sorts nothing.
        assertEquals(listOf(1, 1, 1, 2, 1, 1), tiles.map { it.count })
        assertEquals("Sep\u00A02026, Aug\u00A02026", tiles[3].detail)
        assertEquals("Monthly champion, 2 months: Sep\u00A02026, Aug\u00A02026", tiles[3].says)
        assertEquals("Third place in 1 month: May\u00A02026", tiles[4].says)
        // The medal of a month that is over isn't this month's.
        assertEquals(AwardMark.Art(R.drawable.vn_stream_past_1), tiles[3].mark)
        assertEquals(AwardMark.Art(R.drawable.vn_stream_past_3), tiles[4].mark)
        val fan = tiles[5]
        assertEquals("Alice · 41 hours", fan.detail)
        assertEquals("Biggest fan: Alice, 41 hours", fan.says)
        assertEquals(FanOf("alice", "Alice", 41), fan.fan)
        // Six awards: his fan isn't one of his.
        assertEquals(6, VillaNetAwardLogic.held(tiles))
    }

    @Test fun alice() {
        val tiles = tiles("alice")
        assertEquals(
            listOf("Third place", "Champion", "Top Snooper", "Best Clipper", "Biggest fan of Dave", "Streamed 100 hours", "Snooped 250 hours", "100 thumbs up"),
            tiles.map { it.title },
        )
        assertEquals(
            listOf("All time · 198h", "November 2026 · 12h", "All time · 306h watching others", "All time · 142 upvotes on 9 clips", "41 hours watching"),
            tiles.take(5).map { it.detail },
        )
        assertEquals(
            listOf("Third place for airtime, all time: 198 hours", "Champion for airtime, November 2026: 12 hours", "Top Snooper, all time: 306 hours watching others",
                "Best Clipper, the most upvoted clips of all time: 142 upvotes on 9 clips", "Biggest fan of Dave: 41 hours watching"),
            tiles.take(5).map { it.says },
        )
        assertEquals(3, tiles[0].tint)
        assertTrue(tiles.all { it.count == 1 && it.fan == null })
        // Each can be picked, whatever it shares with another.
        for (uid in listOf("alice", "dave", "dan")) tiles(uid).let { all -> assertEquals(all.size, all.map { it.key }.toSet().size) }
    }

    @Test fun aPodiumWithNoWinAndARowThisAppHasNeverHeardOf() {
        val tiles = tiles("dan")
        // No month won: no tile for one.
        assertEquals(listOf("Monthly runner-up", "Monthly third place", "Longest stream"), tiles.map { it.title })
        assertEquals(listOf(1, 2, 1), tiles.map { it.count })
        assertEquals("May\u00A02026, Apr\u00A02026", tiles[1].detail)
        assertEquals("Third place in 2 months: May\u00A02026, Apr\u00A02026", tiles[1].says)
        // A kind a newer VillaNET sends is shown by what the server calls it, never dropped.
        assertEquals("Longest stream", tiles[2].says)
        assertNull(tiles[2].detail)
        assertEquals(AwardMark.Medal, tiles[2].mark)
    }

    @Test fun theFanOfSeveralHasOneTileForThem() {
        fun fan(of: String, hours: Long) = VnAwardRow(kind = "fan", id = "fan:$of", rank = 1, title = "Biggest fan of $of", streamerId = of, streamer = of, hours = hours)
        val rows = listOf(fan("Dave", 41), VnAwardRow(kind = "clipper", rank = 1, title = "Best Clipper", upvotes = 1, clips = 1), fan("Erin", 1))
        val tiles = tiles("x", VnBoards(people = mapOf("x" to VnRecord(rows))))
        assertEquals(listOf("Biggest fan of 2 streamers", "Best Clipper"), tiles.map { it.title })
        assertEquals(2, tiles[0].count)
        assertEquals("Dave · 41 hours\nErin · 1 hour", tiles[0].detail)
        assertEquals("Biggest fan of 2 streamers: Dave, 41 hours. Erin, 1 hour", tiles[0].says)
        assertEquals(3, VillaNetAwardLogic.held(tiles))
        // Of many, the first are named. All of them count.
        val many = tiles("x", VnBoards(people = mapOf("x" to VnRecord((1..30L).map { fan("S$it", 41 - it) })))).single()
        assertEquals(30, many.count)
        assertEquals(listOf("S5 · 36 hours", "and 25 more"), many.detail!!.lines().drop(4))
        assertTrue(many.says.endsWith("S5, 36 hours. and 25 more"))
    }

    @Test fun manyMonthsAreWrittenByYear() {
        assertEquals("", VillaNetAwardLogic.monthsInWords(emptyList()))
        assertEquals("Jan\u00A02027, Dec\u00A02026, Nov\u00A02026", VillaNetAwardLogic.monthsInWords(listOf("2027-01", "2026-12", "2026-11")))
        assertEquals("2027: Jan\n2026: Dec, Nov, May", VillaNetAwardLogic.monthsInWords(listOf("2027-01", "2026-12", "2026-11", "2026-05")))
        // What isn't a month is shown as it came.
        assertEquals("soon", VillaNetAwardLogic.monthsInWords(listOf("soon")))
    }

    @Test fun nobodyAndSwitches() {
        assertTrue(tiles("heidi").isEmpty())
        // Before the boards have been read there is nothing to show about anybody.
        assertTrue(tiles("dave", null).isEmpty())
        assertNull(VillaNetAwardLogic.biggestFan(null, "dave"))
        // A list of fans without the switch isn't trusted: biggest fans are off.
        assertNull(VillaNetAwardLogic.biggestFan(boards.copy(fansOn = false), "dave"))
        assertTrue(tiles("dave", boards.copy(fansOn = false)).none { it.fan != null })
    }

    @Test fun tilesFillTheirRow() {
        // A 320, a 360 and a 411 dp phone, and the widest sheet, less the margins of sheet and card.
        assertEquals(listOf(4, 5, 5, 9), listOf(260.dp, 300.dp, 351.dp, 580.dp).map(::tilesInARow))
        assertEquals(3, tilesInARow(40.dp))
    }

    @Test fun formatting() {
        assertEquals("0m", VillaNetAwardLogic.duration(0))
        assertEquals("45s", VillaNetAwardLogic.duration(45))
        assertEquals("59m", VillaNetAwardLogic.duration(3599))
        assertEquals("1h 30m", VillaNetAwardLogic.duration(5400))
        assertEquals("25h", VillaNetAwardLogic.duration(90000 + 60))
        assertEquals(2, (VillaNetAwardLogic.coin("ch-lofi", 7) as AwardMark.Art).studs)
        assertEquals(3, VillaNetAwardLogic.coin("ch-lofi", 8).studs)
    }
}
