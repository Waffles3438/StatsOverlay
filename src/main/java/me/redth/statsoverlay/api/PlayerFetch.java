package me.redth.statsoverlay.api;

import com.google.gson.JsonObject;
import me.redth.statsoverlay.util.PlayerJson;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * One GET of a Hypixel-shaped player answer, trimmed while it downloads.
 *
 * Asks for gzip (Hypixel and Bordic compress; Abyss doesn't) and reads the body
 * to its end without disconnecting, so the JDK reuses the connection for the
 * next request instead of opening a new TLS connection.
 */
public final class PlayerFetch {
    private static final Logger LOGGER = LogManager.getLogger("StatsOverlay");

    private PlayerFetch() {
    }

    /**
     * Returns the trimmed {"player": ...} as JSON text, or "" when the request
     * failed or the answer was unusable. {@code logName} names the provider in a
     * warning for non-200 answers, or is null to stay quiet.
     */
    public static String fetch(String url, Map<String, String> headers, int timeoutMillis, String logName) {
        JsonObject trimmed = fetchJson(url, headers, timeoutMillis, logName);
        return trimmed == null ? "" : trimmed.toString();
    }

    /** As {@link #fetch}, but returns the trimmed response, or null. */
    public static JsonObject fetchJson(String url, Map<String, String> headers, int timeoutMillis, String logName) {
        HttpURLConnection connection = null;
        boolean reusable = false;
        try {
            connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(timeoutMillis);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Accept-Encoding", "gzip");
            headers.forEach(connection::setRequestProperty);

            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                if (logName != null) {
                    // The URL never carries a key; Hypixel's goes in a header.
                    LOGGER.warn("{} answered HTTP {} for {}.", logName, status, url);
                }
                return null;
            }
            JsonObject trimmed;
            try (Reader reader = new InputStreamReader(body(connection), StandardCharsets.UTF_8)) {
                trimmed = PlayerJson.readTrimmed(reader);
            }
            // Closing after the last byte returns the connection to the JDK's keep-alive pool.
            reusable = true;
            return trimmed;
        } catch (IOException | RuntimeException e) {
            if (logName != null) {
                LOGGER.warn("{} request failed: {}", logName, e.toString());
            }
            return null;
        } finally {
            if (connection != null && !reusable) {
                connection.disconnect();
            }
        }
    }

    /** HttpURLConnection doesn't decompress on its own. */
    static InputStream body(HttpURLConnection connection) throws IOException {
        String encoding = connection.getContentEncoding();
        InputStream in = connection.getInputStream();
        return "gzip".equalsIgnoreCase(encoding) || "x-gzip".equalsIgnoreCase(encoding)
                ? new GZIPInputStream(in)
                : in;
    }
}
