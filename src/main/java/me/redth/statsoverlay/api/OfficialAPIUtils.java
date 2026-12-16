package me.redth.statsoverlay.api;

import com.google.gson.JsonObject;
import me.redth.statsoverlay.config.ModConfig;
import me.redth.statsoverlay.util.PlayerJson;
import me.redth.statsoverlay.util.UrsaMinor;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * The official Hypixel API: Hypixel itself with the key from the API tab, or
 * Ursa Minor's proxy of it when no key is set or "Use Hypixel API" is off.
 */
public final class OfficialAPIUtils {
    private static final Logger LOGGER = LogManager.getLogger("StatsOverlay");
    private static final String HYPIXEL_PLAYER_URL = "https://api.hypixel.net/v2/player?uuid=";
    private static final String HYPIXEL_GUILD_URL = "https://api.hypixel.net/v2/guild?player=";
    // Matches the overlay's original 5 s, so a stalled request frees its thread sooner.
    private static final int TIMEOUT_MILLIS = 5000;

    private OfficialAPIUtils() {
    }

    /** The official provider the current settings select. */
    public static StatsProviderUtils.Provider selectedProvider() {
        return select(ModConfig.INSTANCE.getUseHypixelAPI(), ModConfig.INSTANCE.getHypixelApiKey());
    }

    static StatsProviderUtils.Provider select(boolean useHypixelApi, String apiKey) {
        return useHypixelApi && apiKey != null && !apiKey.isBlank()
                ? StatsProviderUtils.Provider.HYPIXEL
                : StatsProviderUtils.Provider.URSA;
    }

    /** Fetches one player for the overlay. Returns the trimmed response, or null on failure. */
    public static JsonObject fetchPlayer(StatsProviderUtils.Provider provider, UUID uuid) {
        if (provider == StatsProviderUtils.Provider.HYPIXEL) {
            return PlayerFetch.fetchJson(HYPIXEL_PLAYER_URL + uuid, hypixelHeaders(), TIMEOUT_MILLIS, "Hypixel API");
        }
        try {
            return UrsaMinor.INSTANCE.fetch("player/" + compact(uuid.toString()), OfficialAPIUtils::readPlayer);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Player request through Ursa Minor failed: {}", e.toString());
            return null;
        }
    }

    /**
     * One request without retries. Returns a trimmed player response ({"player": ...}),
     * a normalized guild ({"tag", "tagColor"} or {}), or "" when the request failed.
     */
    static String fetch(StatsProviderUtils.ResourceType resource, StatsProviderUtils.Provider provider, String uuid) {
        if (resource == StatsProviderUtils.ResourceType.PLAYER) {
            JsonObject player = fetchPlayer(provider, UUID.fromString(uuid));
            return player == null ? "" : player.toString();
        }
        try {
            String body = provider == StatsProviderUtils.Provider.HYPIXEL
                    ? getHypixelText(HYPIXEL_GUILD_URL + uuid)
                    : UrsaMinor.INSTANCE.fetch("guild/" + compact(uuid), OfficialAPIUtils::readText);
            return ShmeadoAPIUtils.parsePlayerGuildResponse(body);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Guild request through {} failed: {}", provider, e.toString());
            return "";
        }
    }

    private static Map<String, String> hypixelHeaders() {
        return Map.of("User-Agent", "StatsOverlay", "API-Key", ModConfig.INSTANCE.getHypixelApiKey().trim());
    }

    private static String compact(String uuid) {
        return uuid.replace("-", "");
    }

    private static JsonObject readPlayer(InputStream in) {
        return PlayerJson.readTrimmed(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    private static String readText(InputStream in) {
        try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** Guild answers are small, so they are read whole. */
    private static String getHypixelText(String url) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        boolean reusable = false;
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(TIMEOUT_MILLIS);
            connection.setRequestProperty("Accept-Encoding", "gzip");
            hypixelHeaders().forEach(connection::setRequestProperty);
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                // 403: invalid key, 429: rate limited. The key itself is never logged.
                LOGGER.warn("Hypixel API answered HTTP {} for {}.", status, url);
                return "";
            }
            String body;
            try (InputStream in = PlayerFetch.body(connection)) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            reusable = true;
            return body;
        } finally {
            if (!reusable) {
                connection.disconnect();
            }
        }
    }
}
