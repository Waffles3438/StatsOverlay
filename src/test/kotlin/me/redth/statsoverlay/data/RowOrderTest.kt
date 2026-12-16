package me.redth.statsoverlay.data

import me.redth.statsoverlay.util.Achievements
import me.redth.statsoverlay.util.Bedwars
import me.redth.statsoverlay.util.PlayerObject
import me.redth.statsoverlay.util.Stats
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CompletableFuture

class RowOrderTest {
    private fun loaded(name: String, stars: Int, finals: Int) = Loaded(name, PlayerObject(Achievements(stars), Stats(Bedwars(
        finalKills = finals, finalDeaths = 1, kills = 0, deaths = 0,
        wins = 0, losses = 0, bedsBroken = 0, bedsLost = 0, winstreak = 0,
    ))))

    @Test
    fun `nicked rows come first, then loaded rows by the chosen stat, then loading rows`() {
        val rows = listOf(
            Loading("Waiting", CompletableFuture<Unit>()),
            loaded("Low", stars = 100, finals = 900),
            Nicked("Nick"),
            loaded("High", stars = 300, finals = 10),
        )

        assertEquals(listOf("Nick", "High", "Low", "Waiting"), rows.sortedWith(rowComparator(Column.STAR)).map { it.name })
        assertEquals(listOf("Nick", "Low", "High", "Waiting"), rows.sortedWith(rowComparator(Column.FINAL_KILLS)).map { it.name })
    }
}
