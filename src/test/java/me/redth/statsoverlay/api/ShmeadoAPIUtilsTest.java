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

    /** The rank tag /bw prints for a minimal Shmeado page with this rank. */
    private static String rankTag(String rank, String plusColor) {
        String page = "<title>Player's Stats | Shmeado</title>"
                + "rank:{rank:`" + rank + "`,rankPlusColor:`" + plusColor + "`,monthlyRankColor:``}";
        JsonObject root = new JsonParser().parse(ShmeadoAPIUtils.parsePlayerStatsPage("Player", page)).getAsJsonObject();
        return AbyssAPIUtils.parsePlayerProfilePlayerData(root, new JsonObject()).getRank();
    }
}
