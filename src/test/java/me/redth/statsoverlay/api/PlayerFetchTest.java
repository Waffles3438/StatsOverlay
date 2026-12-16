package me.redth.statsoverlay.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlayerFetchTest {
    private static final String PLAYER = "{\"success\":true,\"player\":{\"displayname\":\"Player\",\"karma\":5,"
            + "\"achievements\":{\"bedwars_level\":12},\"stats\":{\"Bedwars\":{\"wins_bedwars\":3,\"coins\":9},\"SkyWars\":{}}}}";
    private static final String TRIMMED =
            "{\"player\":{\"displayname\":\"Player\",\"achievements\":{\"bedwars_level\":12},\"stats\":{\"Bedwars\":{\"wins_bedwars\":3}}}}";

    private HttpServer server;
    private String baseUrl;
    private final List<Integer> clientPorts = new CopyOnWriteArrayList<>();
    private final List<String> acceptEncodings = new CopyOnWriteArrayList<>();
    private final List<String> apiKeys = new CopyOnWriteArrayList<>();

    @Before
    public void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/plain", exchange -> respond(exchange, 200, PLAYER.getBytes(StandardCharsets.UTF_8), false));
        server.createContext("/gzip", exchange -> respond(exchange, 200, gzip(PLAYER), true));
        server.createContext("/limited", exchange -> respond(exchange, 429, new byte[0], false));
        server.createContext("/failed", exchange -> respond(exchange, 200,
                "{\"success\":false,\"cause\":\"Invalid API key\"}".getBytes(StandardCharsets.UTF_8), false));
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @After
    public void tearDown() {
        server.stop(0);
    }

    @Test
    public void gzipAnswersAreDecompressedAndTrimmed() {
        assertEquals(TRIMMED, PlayerFetch.fetch(baseUrl + "/gzip", Map.of(), 5000, null));
        assertEquals("gzip", acceptEncodings.get(0));
    }

    @Test
    public void plainAnswersAreTrimmedToo() {
        assertEquals(TRIMMED, PlayerFetch.fetch(baseUrl + "/plain", Map.of("API-Key", "secret"), 5000, null));
        assertEquals("secret", apiKeys.get(0));
    }

    @Test
    public void sequentialRequestsReuseOneConnection() {
        for (String path : new String[] {"/gzip", "/gzip", "/plain"}) {
            assertEquals(TRIMMED, PlayerFetch.fetch(baseUrl + path, Map.of(), 5000, null));
        }
        // The same client port means no new TCP (or, for HTTPS, TLS) handshake.
        assertEquals(3, clientPorts.size());
        assertEquals(clientPorts.get(0), clientPorts.get(1));
        assertEquals(clientPorts.get(0), clientPorts.get(2));
    }

    @Test
    public void rateLimitsAndUnsuccessfulAnswersFail() {
        assertEquals("", PlayerFetch.fetch(baseUrl + "/limited", Map.of(), 5000, null));
        assertEquals("", PlayerFetch.fetch(baseUrl + "/failed", Map.of(), 5000, null));
        assertEquals("", PlayerFetch.fetch("http://127.0.0.1:1/unreachable", Map.of(), 1000, null));
    }

    @Test
    public void trimmedAnswerIsFarSmallerThanTheOriginal() {
        String trimmed = PlayerFetch.fetch(baseUrl + "/plain", Map.of(), 5000, null);
        assertFalse(trimmed.contains("karma"));
        assertTrue(trimmed.length() < PLAYER.length());
    }

    private void respond(HttpExchange exchange, int status, byte[] body, boolean gzip) throws IOException {
        clientPorts.add(exchange.getRemoteAddress().getPort());
        String encoding = exchange.getRequestHeaders().getFirst("Accept-Encoding");
        acceptEncodings.add(encoding == null ? "" : encoding);
        String key = exchange.getRequestHeaders().getFirst("API-Key");
        apiKeys.add(key == null ? "" : key);
        if (gzip) {
            exchange.getResponseHeaders().add("Content-Encoding", "gzip");
        }
        exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static byte[] gzip(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return bytes.toByteArray();
    }
}
