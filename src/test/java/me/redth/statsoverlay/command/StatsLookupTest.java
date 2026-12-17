package me.redth.statsoverlay.command;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.redth.statsoverlay.api.StatsProviderUtils;
import me.redth.statsoverlay.util.PlayerDataCache;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class StatsLookupTest {
    private static final JsonObject PLAYER = new JsonParser().parse(
            "{\"player\":{\"displayname\":\"Player\",\"newPackageRank\":\"VIP\","
                    + "\"achievements\":{\"bedwars_level\":12},\"stats\":{"
                    + "\"Bedwars\":{\"final_kills_bedwars\":10,\"final_deaths_bedwars\":2},"
                    + "\"Duels\":{\"kills\":5,\"deaths\":2,\"wins\":12,\"losses\":3}}}}").getAsJsonObject();

    @Test
    public void oneEntryServesTheProfileAndBothModes() {
        JsonObject guild = new JsonParser().parse("{\"tag\":\"TAG\",\"tagColor\":\"GOLD\"}").getAsJsonObject();

        StatsLookup.Snapshot snapshot = StatsLookup.snapshot(
                new PlayerDataCache.Entry(PLAYER, StatsProviderUtils.Provider.ABYSS, guild));

        assertEquals(12, snapshot.bedwars().getBedwarsStar());
        // /d prints from the same entry as /bw without another request.
        assertEquals(2.5, snapshot.duels().getDuelsKDR(), 0.0);
        assertEquals("§6[TAG]", snapshot.profile().getGuildTag());
        assertEquals("§a[VIP]", snapshot.profile().getRank());
    }

    @Test
    public void overlayEntryWithoutAGuildStillParses() {
        StatsLookup.Snapshot snapshot = StatsLookup.snapshot(
                new PlayerDataCache.Entry(PLAYER, StatsProviderUtils.Provider.HYPIXEL, null));

        assertEquals("", snapshot.profile().getGuildTag());
        assertEquals(12, snapshot.bedwars().getBedwarsStar());
    }

    @Test
    public void bordicNullFieldsReadAsMissing() {
        // Shape of Bordic's answer for iAT3: fields without a value are JSON null.
        JsonObject bordic = new JsonParser().parse(
                "{\"success\":true,\"player\":{\"displayname\":\"iAT3\",\"newPackageRank\":\"MVP_PLUS\","
                        + "\"packageRank\":null,\"monthlyPackageRank\":\"NONE\",\"rank\":null,"
                        + "\"rankPlusColor\":\"BLACK\",\"monthlyRankColor\":\"AQUA\",\"networkExp\":111440866,"
                        + "\"stats\":{\"Bedwars\":{\"final_kills_bedwars\":12283,\"final_deaths_bedwars\":1441,"
                        + "\"winstreak\":null},\"Duels\":{\"kills\":21923,\"deaths\":5214,\"wins\":23289,"
                        + "\"losses\":5418,\"current_winstreak\":null}},"
                        + "\"achievements\":{\"bedwars_level\":647}}}").getAsJsonObject();
        StatsLookup.Snapshot snapshot = StatsLookup.snapshot(
                new PlayerDataCache.Entry(bordic, StatsProviderUtils.Provider.BORDIC, new JsonObject()));
        assertEquals("iAT3", snapshot.profile().getDisplayName());
        assertEquals("§b[MVP§0+§b]", snapshot.profile().getRank());
        assertEquals(647, snapshot.bedwars().getBedwarsStar());
        assertEquals(8.52, snapshot.bedwars().getBedwarsFKDR(), 0.0);
        assertEquals(-1, snapshot.bedwars().getBedwarsWinStreak());
        assertEquals(-1, snapshot.duels().getDuelsCWS());
        assertEquals(4.2, snapshot.duels().getDuelsKDR(), 0.0);
    }

    @Test
    public void realZeroWinstreakAndBestOverallWinstreakAreRead() {
        // gamerboy80's Duels fields from Abyss, with the winstreak API on.
        JsonObject abyss = new JsonParser().parse(
                "{\"player\":{\"displayname\":\"gamerboy80\",\"achievements\":{\"bedwars_level\":1},"
                        + "\"stats\":{\"Bedwars\":{\"winstreak\":0},\"Duels\":{\"deaths\":1,"
                        + "\"current_winstreak\":0,\"best_overall_winstreak\":47}}}}").getAsJsonObject();
        StatsLookup.Snapshot snapshot = StatsLookup.snapshot(
                new PlayerDataCache.Entry(abyss, StatsProviderUtils.Provider.ABYSS, new JsonObject()));
        assertEquals(0, snapshot.bedwars().getBedwarsWinStreak());
        assertEquals(0, snapshot.duels().getDuelsCWS());
        assertEquals(47, snapshot.duels().getDuelsBWS());
    }

    @Test
    public void playerWithoutHypixelStatsHasNoDisplayName() {
        JsonObject nobody = new JsonParser().parse("{\"player\":null}").getAsJsonObject();

        StatsLookup.Snapshot snapshot = StatsLookup.snapshot(
                new PlayerDataCache.Entry(nobody, StatsProviderUtils.Provider.ABYSS, new JsonObject()));

        assertNull(snapshot.profile().getDisplayName());
        assertEquals(-1, snapshot.bedwars().getBedwarsStar());
    }
}
