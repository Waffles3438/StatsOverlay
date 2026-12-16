package me.redth.statsoverlay.denick;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import me.redth.statsoverlay.denick.AuroraAPI.Candidate;
import me.redth.statsoverlay.denick.AuroraAPI.Counter;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class AuroraAPITest {
    private HttpServer server;
    private String baseUrl;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String body = "";

    @Before
    public void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/lookup/", this::respond);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/lookup/";
    }

    @After
    public void tearDown() {
        server.stop(0);
    }

    @Test
    public void lookupSendsTheQueryAndReadsCandidates() throws IOException {
        body = "{\"success\":true,\"data\":[{\"name\":\"RealName\",\"distance\":0},{\"name\":\"Other\",\"distance\":-2}]}";

        List<Candidate> candidates = AuroraAPI.lookup(baseUrl, Counter.FINALS, 1234, 5, 10, "k&y");

        assertEquals(Arrays.asList(new Candidate("RealName", 0), new Candidate("Other", 2)), candidates);
        assertEquals("/lookup/finals?key=k%26y&value=1234&range=5&max=10", requests.get(0));
    }

    @Test
    public void bedsUseTheirOwnPath() throws IOException {
        body = "{\"success\":true,\"data\":[]}";

        assertTrue(AuroraAPI.lookup(baseUrl, Counter.BEDS, 7, 0, 1, "key").isEmpty());
        assertTrue(requests.get(0).startsWith("/lookup/beds?"));
    }

    @Test
    public void rejectedKeyFailsWithoutRevealingIt() {
        status = 403;

        String message = failure(() -> AuroraAPI.lookup(baseUrl, Counter.FINALS, 1, 0, 1, "secret-key"));

        assertEquals("Aurora rejected the API key (HTTP 403)", message);
        assertFalse(message.contains("secret-key"));
    }

    @Test
    public void unsuccessfulOrUnreadableAnswersFail() {
        body = "{\"success\":false}";
        failure(() -> AuroraAPI.lookup(baseUrl, Counter.FINALS, 1, 0, 1, "key"));

        body = "<html>";
        failure(() -> AuroraAPI.lookup(baseUrl, Counter.FINALS, 1, 0, 1, "key"));

        status = 500;
        assertEquals("Aurora answered HTTP 500", failure(() -> AuroraAPI.lookup(baseUrl, Counter.FINALS, 1, 0, 1, "key")));
    }

    private interface Lookup {
        void run() throws IOException;
    }

    private static String failure(Lookup lookup) {
        try {
            lookup.run();
        } catch (IOException e) {
            return e.getMessage();
        }
        fail("Expected the lookup to fail");
        return null;
    }

    private void respond(HttpExchange exchange) throws IOException {
        requests.add(exchange.getRequestURI().getRawPath() + "?" + exchange.getRequestURI().getRawQuery());
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
