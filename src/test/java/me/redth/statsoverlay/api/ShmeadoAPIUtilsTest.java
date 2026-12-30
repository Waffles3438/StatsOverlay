package me.redth.statsoverlay.api;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ShmeadoAPIUtilsTest {
    @Test
    public void youtubeRankShowsWhicheverWayThePageWritesIt() {
        // jeb_'s page writes "YOUTUBER"; "YOUTUBE" was the only spelling handled before.
        for (String rank : new String[] {"YOUTUBER", "YOUTUBE"}) {
            assertEquals(rank, "§c[§fYOUTUBE§c]", rankTag(rank, "None"));
        }
    }

    @Test
    public void purchasedRanksAreUnchanged() {
        assertEquals("§b[MVP§2+§b]", rankTag("MVP+", "DARK_GREEN"));
        assertEquals("§a[VIP]", rankTag("VIP", "None"));
        assertEquals("§7", rankTag("NONE", "None"));
    }

    @Test
    public void zeroWinstreaksReadAsMissing() {
        // iAT3's page with the winstreak API off: Shmeado writes 0, not nothing.
        JsonObject hidden = statsPage("winstreak:0,final_kills_bedwars:12283", "current_winstreak:0,best_overall_winstreak:0,wins:5");
        assertEquals(-1, AbyssAPIUtils.parseBedwarsPlayerData(hidden).getBedwarsWinStreak());
        assertEquals(-1, AbyssAPIUtils.parseDuelsPlayerData(hidden).getDuelsCWS());
        assertEquals(-1, AbyssAPIUtils.parseDuelsPlayerData(hidden).getDuelsBWS());
        assertEquals(12283, AbyssAPIUtils.parseBedwarsPlayerData(hidden).getBedwarsFinalKills());

        // gamerboy80's page with the API on.
        JsonObject shown = statsPage("winstreak:1,final_kills_bedwars:10", "current_winstreak:2,best_overall_winstreak:47,wins:5");
        assertEquals(1, AbyssAPIUtils.parseBedwarsPlayerData(shown).getBedwarsWinStreak());
        assertEquals(2, AbyssAPIUtils.parseDuelsPlayerData(shown).getDuelsCWS());
        assertEquals(47, AbyssAPIUtils.parseDuelsPlayerData(shown).getDuelsBWS());
    }

    @Test
    public void invalidNamePageCountsAsAFailedStep() {
        // Shmeado has answered this for gamerboy80, who has stats.
        String page = "<title>Player Stats | Shmeado</title><p>Invalid Name/UUID</p>";
        assertEquals("", ShmeadoAPIUtils.parsePlayerStatsPage("gamerboy80", page));
    }

    private static JsonObject statsPage(String bedwars, String duels) {
        String page = "<title>Player's Stats | Shmeado</title>bedwars_level:647,"
                + "bedwars:{" + bedwars + "},duels:{" + duels + "}";
        return new JsonParser().parse(ShmeadoAPIUtils.parsePlayerStatsPage("Player", page)).getAsJsonObject();
    }

    /** The rank tag /bw prints for a minimal Shmeado page with this rank. */
    private static String rankTag(String rank, String plusColor) {
        String page = "<title>Player's Stats | Shmeado</title>"
                + "rank:{rank:`" + rank + "`,rankPlusColor:`" + plusColor + "`,monthlyRankColor:``}";
        JsonObject root = new JsonParser().parse(ShmeadoAPIUtils.parsePlayerStatsPage("Player", page)).getAsJsonObject();
        return AbyssAPIUtils.parsePlayerProfilePlayerData(root, new JsonObject()).getRank();
    }
}
