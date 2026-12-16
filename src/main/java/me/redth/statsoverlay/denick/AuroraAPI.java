package me.redth.statsoverlay.denick;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Aurora's lookup of players by lifetime final kills or beds broken. */
public final class AuroraAPI {
    public static final String BASE_URL = "https://bordic.xyz/api/v2/resources/lookup/";

    public enum Counter {
        FINALS("finals", "final"),
        BEDS("beds", "bed");

        private final String path;
        private final String label;

        Counter(String path, String label) {
            this.path = path;
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** A player whose counter is {@code distance} away from the value asked for. */
    public record Candidate(String name, int distance) {
    }

    private AuroraAPI() {
    }

    /**
     * GET {base}{finals|beds}?key=KEY&value=N&range=R&max=M. Throws with a
     * readable message on failure; the key never appears in it.
     */
    public static List<Candidate> lookup(String baseUrl, Counter counter, int value, int range, int max, String key)
            throws IOException {
        String url = baseUrl + counter.path
                + "?key=" + URLEncoder.encode(key, StandardCharsets.UTF_8)
                + "&value=" + value
                + "&range=" + range
                + "&max=" + max;
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        try {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("User-Agent", "StatsOverlay");
            int status = connection.getResponseCode();
            if (status == 401 || status == 403) {
                throw new IOException("Aurora rejected the API key (HTTP " + status + ")");
            }
            if (status == 429) {
                throw new IOException("Aurora is rate limiting requests (HTTP 429)");
            }
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Aurora answered HTTP " + status);
            }
            try (InputStream in = connection.getInputStream()) {
                return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    /** Parses {success, data: [{name, distance}]}. */
    static List<Candidate> parse(String body) throws IOException {
        try {
            JsonObject root = new JsonParser().parse(body).getAsJsonObject();
            if (!root.has("success") || !root.get("success").getAsBoolean()) {
                throw new IOException("Aurora reported an unsuccessful lookup");
            }
            List<Candidate> candidates = new ArrayList<>();
            JsonElement data = root.get("data");
            if (data != null && data.isJsonArray()) {
                for (JsonElement element : (JsonArray) data) {
                    JsonObject entry = element.getAsJsonObject();
                    candidates.add(new Candidate(entry.get("name").getAsString(), Math.abs(entry.get("distance").getAsInt())));
                }
            }
            return candidates;
        } catch (RuntimeException e) {
            throw new IOException("Aurora sent an unreadable answer", e);
        }
    }
}
