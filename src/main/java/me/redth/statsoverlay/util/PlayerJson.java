package me.redth.statsoverlay.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.Reader;
import java.util.Set;

/**
 * Cuts a Hypixel-shaped player response down to the fields StatsOverlay reads.
 *
 * A full response is 0.4-0.6 MB of JSON and 3.5-6 MB once parsed; the fields
 * below are a few KB. Sections are kept whenever the original had them, even if
 * none of their fields remain, because the parsers treat a missing section
 * ("never played Bedwars") differently from a section with missing fields.
 *
 * {@link #readTrimmed} does this while reading, so a full response is never
 * built in memory; {@link #trim} does it to a response that already was.
 * Both produce the same result.
 *
 * Reading a new field? Add it here, or it will be missing from cached players.
 */
public final class PlayerJson {
    /** Profile: AbyssAPIUtils.parsePlayerProfilePlayerData. Level: parseDuelsPlayerData. */
    private static final Set<String> PLAYER_FIELDS = Set.of(
            "displayname", "newPackageRank", "rankPlusColor", "monthlyPackageRank", "monthlyRankColor",
            "rank", "prefix", "networkExp");
    private static final Set<String> ACHIEVEMENT_FIELDS = Set.of("bedwars_level");
    /** AbyssAPIUtils.parseBedwarsPlayerData and the overlay's Bedwars class. */
    private static final Set<String> BEDWARS_FIELDS = Set.of(
            "final_kills_bedwars", "final_deaths_bedwars", "kills_bedwars", "deaths_bedwars",
            "wins_bedwars", "losses_bedwars", "beds_broken_bedwars", "beds_lost_bedwars", "winstreak");
    /** AbyssAPIUtils.parseDuelsPlayerData. */
    private static final Set<String> DUELS_FIELDS = Set.of(
            "wins", "losses", "kills", "deaths", "current_winstreak", "best_overall_winstreak");

    private PlayerJson() {
    }

    // Trimming a parsed response

    /** Returns a trimmed copy of {"player": ...}; the argument is not changed. */
    public static JsonObject trim(JsonObject root) {
        JsonObject result = new JsonObject();
        JsonElement player = root.get("player");
        if (player == null || !player.isJsonObject()) {
            result.add("player", player == null ? JsonNull.INSTANCE : player);
            return result;
        }

        JsonObject source = player.getAsJsonObject();
        JsonObject trimmed = pick(source, PLAYER_FIELDS);
        copySection(source, trimmed, "achievements", ACHIEVEMENT_FIELDS);
        JsonElement stats = source.get("stats");
        if (stats != null) {
            if (stats.isJsonObject()) {
                JsonObject trimmedStats = new JsonObject();
                copySection(stats.getAsJsonObject(), trimmedStats, "Bedwars", BEDWARS_FIELDS);
                copySection(stats.getAsJsonObject(), trimmedStats, "Duels", DUELS_FIELDS);
                trimmed.add("stats", trimmedStats);
            } else {
                trimmed.add("stats", stats); // Unexpected shape: keep it so parsers fail the same way.
            }
        }
        result.add("player", trimmed);
        return result;
    }

    private static void copySection(JsonObject from, JsonObject to, String name, Set<String> fields) {
        JsonElement section = from.get(name);
        if (section != null) {
            to.add(name, section.isJsonObject() ? pick(section.getAsJsonObject(), fields) : section);
        }
    }

    private static JsonObject pick(JsonObject from, Set<String> fields) {
        JsonObject to = new JsonObject();
        for (String field : fields) {
            JsonElement value = from.get(field);
            if (value != null) {
                to.add(field, value);
            }
        }
        return to;
    }

    // Trimming while reading

    /**
     * Reads a player response and returns its trimmed {"player": ...}, or null
     * when the answer is unusable: "success" is false, there is no "player", the
     * player is neither an object nor null, or the JSON is unreadable. Fields that
     * aren't kept are skipped without being built.
     */
    public static JsonObject readTrimmed(Reader in) {
        try {
            JsonReader reader = new JsonReader(in);
            reader.setLenient(true); // As JsonParser.parse, which this replaces.
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                return null;
            }
            reader.beginObject();
            boolean failed = false;
            boolean hasPlayer = false;
            JsonElement player = null;
            while (reader.hasNext()) {
                String name = reader.nextName();
                if (name.equals("success") && reader.peek() == JsonToken.BOOLEAN) {
                    failed |= !reader.nextBoolean();
                } else if (name.equals("player")) {
                    hasPlayer = true;
                    JsonToken token = reader.peek();
                    if (token == JsonToken.NULL) {
                        reader.nextNull();
                        player = JsonNull.INSTANCE; // No Hypixel player, such as a nick.
                    } else if (token == JsonToken.BEGIN_OBJECT) {
                        player = readPlayer(reader);
                    } else {
                        reader.skipValue();
                        player = null;
                    }
                } else {
                    reader.skipValue();
                }
            }
            if (failed || !hasPlayer || player == null) {
                return null;
            }
            JsonObject root = new JsonObject();
            root.add("player", player);
            return root;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static JsonObject readPlayer(JsonReader reader) throws IOException {
        JsonObject player = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (PLAYER_FIELDS.contains(name)) {
                player.add(name, JsonParser.parseReader(reader));
            } else if (name.equals("achievements")) {
                player.add(name, readSection(reader, ACHIEVEMENT_FIELDS));
            } else if (name.equals("stats")) {
                player.add(name, readStats(reader));
            } else {
                reader.skipValue();
            }
        }
        reader.endObject();
        return player;
    }

    private static JsonElement readStats(JsonReader reader) throws IOException {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            return JsonParser.parseReader(reader); // Unexpected shape, kept as trim() keeps it.
        }
        JsonObject stats = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (name.equals("Bedwars")) {
                stats.add(name, readSection(reader, BEDWARS_FIELDS));
            } else if (name.equals("Duels")) {
                stats.add(name, readSection(reader, DUELS_FIELDS));
            } else {
                reader.skipValue(); // Every other game's stats.
            }
        }
        reader.endObject();
        return stats;
    }

    private static JsonElement readSection(JsonReader reader, Set<String> fields) throws IOException {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) {
            return JsonParser.parseReader(reader);
        }
        JsonObject section = new JsonObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (fields.contains(name)) {
                section.add(name, JsonParser.parseReader(reader));
            } else {
                reader.skipValue();
            }
        }
        reader.endObject();
        return section;
    }
}
