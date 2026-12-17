package me.redth.statsoverlay.util;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.redth.statsoverlay.api.AbyssAPIUtils;
import me.redth.statsoverlay.playerData.Bedwars;
import me.redth.statsoverlay.playerData.Duels;
import me.redth.statsoverlay.playerData.PlayerProfile;
import org.junit.Test;

import java.io.StringReader;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

public class PlayerJsonTest {
    private static final String BEDWARS = "\"Bedwars\":{\"final_kills_bedwars\":1200,\"final_deaths_bedwars\":300,"
            + "\"kills_bedwars\":5000,\"deaths_bedwars\":4000,\"wins_bedwars\":800,\"losses_bedwars\":400,"
            + "\"beds_broken_bedwars\":900,\"beds_lost_bedwars\":450,\"winstreak\":7,"
            + "\"eight_one_wins_bedwars\":12,\"favourites_2\":\"a,b,c\",\"packages\":[\"x\",\"y\"]}";
    private static final String DUELS = "\"Duels\":{\"wins\":1500,\"losses\":500,\"kills\":1700,\"deaths\":600,"
            + "\"current_winstreak\":3,\"best_overall_winstreak\":40,\"uhc_duel_wins\":20}";
    private static final String PROFILE = "\"displayname\":\"Player\",\"newPackageRank\":\"MVP_PLUS\","
            + "\"rankPlusColor\":\"DARK_GREEN\",\"monthlyPackageRank\":\"SUPERSTAR\",\"monthlyRankColor\":\"AQUA\","
            + "\"networkExp\":12345678.5,\"karma\":99999,\"socialMedia\":{\"links\":{\"DISCORD\":\"x\"}}";

    /** Shapes the parsers treat differently: missing sections, empty sections, no player. */
    private static final List<String> RESPONSES = Arrays.asList(
            "{\"success\":true,\"player\":{" + PROFILE + ",\"achievements\":{\"bedwars_level\":350,\"general_wins\":5},"
                    + "\"stats\":{" + BEDWARS + "," + DUELS + ",\"SkyWars\":{\"wins\":3}}}}",
            "{\"player\":{" + PROFILE + ",\"rank\":\"YOUTUBER\",\"prefix\":\"§6[MOJANG]\",\"achievements\":{},\"stats\":{" + BEDWARS + "}}}",
            "{\"player\":{" + PROFILE + ",\"stats\":{" + DUELS + "}}}",
            "{\"player\":{\"displayname\":\"Fresh\",\"achievements\":{\"bedwars_level\":1},\"stats\":{\"Bedwars\":{},\"Duels\":{}}}}",
            "{\"player\":{\"displayname\":\"NoStats\"}}",
            "{\"player\":{}}",
            "{\"success\":true,\"player\":null}");

    @Test
    public void everyParserReadsTheSameFromTrimmedResponses() {
        for (String json : RESPONSES) {
            JsonObject full = new JsonParser().parse(json).getAsJsonObject();
            JsonObject trimmed = PlayerJson.trim(full);

            assertEquals(json, describe(full), describe(trimmed));
            // The overlay's Kotlin model.
            Gson gson = new Gson();
            assertEquals(json, gson.fromJson(full, PlayerResponse.class), gson.fromJson(trimmed, PlayerResponse.class));
        }
    }

    @Test
    public void trimmingWhileReadingMatchesTrimmingAParsedResponse() {
        for (String json : RESPONSES) {
            JsonObject full = new JsonParser().parse(json).getAsJsonObject();

            JsonObject streamed = PlayerJson.readTrimmed(new StringReader(json));

            assertEquals(json, PlayerJson.trim(full), streamed);
            assertEquals(json, describe(full), describe(streamed));
        }
    }

    @Test
    public void unusableAnswersReadAsNull() {
        for (String json : Arrays.asList(
                "{\"success\":false,\"cause\":\"Invalid API key\"}",
                // Bordic's 404 body.
                "{\"success\":false,\"cause\":\"No data found [uuid]\"}",
                "{\"success\":false,\"player\":{\"displayname\":\"X\"}}",
                "{\"success\":true}",
                "{\"player\":\"text\"}",
                "{\"player\":{\"displayname\":",
                "[]",
                "not json",
                "")) {
            assertNull(json, PlayerJson.readTrimmed(new StringReader(json)));
        }
    }

    @Test
    public void bordicAndNickAnswersStayUsable() {
        String bordic = "{\"success\":true,\"lastUpdated\":1797322265205,\"player\":{\"displayname\":\"Player\","
                + "\"achievements\":{\"bedwars_level\":1635},\"stats\":{\"Bedwars\":{\"final_kills_bedwars\":105157}}}}";
        JsonObject read = PlayerJson.readTrimmed(new StringReader(bordic));
        assertEquals(1635, read.getAsJsonObject("player").getAsJsonObject("achievements").get("bedwars_level").getAsInt());
        assertFalse(read.toString().contains("lastUpdated"));

        assertEquals("{\"player\":null}", PlayerJson.readTrimmed(new StringReader("{\"success\":true,\"player\":null}")).toString());
    }

    @Test
    public void unusedFieldsAreDroppedAndTheOriginalIsUnchanged() {
        JsonObject full = new JsonParser().parse(RESPONSES.get(0)).getAsJsonObject();
        String original = full.toString();

        String trimmed = PlayerJson.trim(full).toString();

        assertEquals(original, full.toString());
        for (String dropped : Arrays.asList("karma", "socialMedia", "SkyWars", "packages", "eight_one_wins_bedwars",
                "uhc_duel_wins", "general_wins", "success")) {
            assertFalse(dropped, trimmed.contains(dropped));
        }
    }

    private static String describe(JsonObject root) {
        Bedwars b = AbyssAPIUtils.parseBedwarsPlayerData(root);
        Duels d = AbyssAPIUtils.parseDuelsPlayerData(root);
        PlayerProfile p = AbyssAPIUtils.parsePlayerProfilePlayerData(root, new JsonObject());
        return String.join("|",
                "bw", "" + b.getBedwarsStar(), "" + b.getBedwarsFinalKills(), "" + b.getBedwarsBedBreaks(),
                "" + b.getBedwarsWins(), "" + b.getBedwarsWinStreak(), "" + b.getBedwarsFKDR(),
                "" + b.getBedwarsWLR(), "" + b.getBedwarsBBLR(),
                "duels", "" + d.getDuelsKills(), "" + d.getDuelsDeaths(), "" + d.getDuelsWins(), "" + d.getDuelsCWS(),
                "" + d.getDuelsBWS(), "" + d.getDuelsWLR(), "" + d.getDuelsKDR(), "" + d.getLevel(),
                "profile", "" + p.getDisplayName(), "" + p.getRank(), "" + p.getGuildTag());
    }
}
