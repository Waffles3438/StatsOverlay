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
    public void playerWithoutHypixelStatsHasNoDisplayName() {
        JsonObject nobody = new JsonParser().parse("{\"player\":null}").getAsJsonObject();

        StatsLookup.Snapshot snapshot = StatsLookup.snapshot(
                new PlayerDataCache.Entry(nobody, StatsProviderUtils.Provider.ABYSS, new JsonObject()));

        assertNull(snapshot.profile().getDisplayName());
        assertEquals(-1, snapshot.bedwars().getBedwarsStar());
    }
}
