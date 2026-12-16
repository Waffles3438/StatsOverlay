package me.redth.statsoverlay.api;

import me.redth.statsoverlay.api.StatsProviderUtils.Provider;
import me.redth.statsoverlay.api.StatsProviderUtils.ResourceType;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class StatsProviderUtilsTest {
    private static final List<Provider> PLAYER_CYCLE = Arrays.asList(
            Provider.BORDIC, Provider.ABYSS, Provider.BORDIC, Provider.HYPIXEL, Provider.ABYSS, Provider.SHMEADO);
    private static final List<Provider> GUILD_CYCLE =
            Arrays.asList(Provider.ABYSS, Provider.SHMEADO, Provider.ABYSS, Provider.HYPIXEL, Provider.SHMEADO);

    private ExecutorService executor;
    private RecordingSleeper sleeper;
    private volatile Provider official;

    @Before
    public void setUp() {
        // Room for every step of both resources when slow steps overlap.
        executor = Executors.newFixedThreadPool(10);
        sleeper = new RecordingSleeper();
        official = Provider.HYPIXEL;
    }

    @After
    public void tearDown() {
        executor.shutdownNow();
    }

    @Test
    public void validatedResponseFeedsStatsAndProfileWithoutChangingData() {
        String player = "{\"player\":{\"displayname\":\"Player\",\"newPackageRank\":\"VIP\","
                + "\"achievements\":{\"bedwars_level\":12},\"stats\":{"
                + "\"Bedwars\":{\"final_kills_bedwars\":10,\"final_deaths_bedwars\":2},"
                + "\"Duels\":{\"kills\":5,\"deaths\":2,\"wins\":12,\"losses\":3}}}}";
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.ABYSS, player);
        client.responses(ResourceType.GUILD, Provider.ABYSS, "{\"tag\":\"CACHE\",\"tagColor\":\"GOLD\"}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", true);
        var data = result.getPlayer().getData();
        String original = data.toString();

        var bedwars = AbyssAPIUtils.parseBedwarsPlayerData(data);
        var duels = AbyssAPIUtils.parseDuelsPlayerData(data);
        var profile = AbyssAPIUtils.parsePlayerProfilePlayerData(data, result.getGuild().getData());

        assertEquals(12, bedwars.getBedwarsStar());
        assertEquals(5.0, bedwars.getBedwarsFKDR(), 0.0);
        assertEquals(2.5, duels.getDuelsKDR(), 0.0);
        assertEquals(4.0, duels.getDuelsWLR(), 0.0);
        assertEquals("Player", profile.getDisplayName());
        assertEquals("§a[VIP]", profile.getRank());
        assertEquals("§6[CACHE]", profile.getGuildTag());
        assertEquals(original, data.toString());
    }

    @Test
    public void playerAndGuildRunConcurrentlyAndKeepIndependentProviders() throws Exception {
        BlockingClient client = new BlockingClient();
        StatsProviderUtils.Coordinator coordinator = coordinator(client);
        Thread fetchThread = new Thread(() ->
                client.result = coordinator.fetch("Player", "uuid", true)
        );

        fetchThread.start();
        assertTrue(client.bothAbyssRequestsStarted.await(2, TimeUnit.SECONDS));
        client.releaseAbyssRequests.countDown();
        fetchThread.join(2000);

        assertFalse(fetchThread.isAlive());
        assertTrue(client.result.getPlayer().isSuccess());
        assertTrue(client.result.getGuild().isSuccess());
        assertSame(Provider.ABYSS, client.result.getPlayer().getProvider());
        assertSame(Provider.ABYSS, client.result.getGuild().getProvider());
        assertEquals(0, sleeper.waits.size());
    }

    @Test
    public void failedPlayerFallsBackWithoutDiscardingSuccessfulGuild() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "");
        client.responses(ResourceType.PLAYER, Provider.ABYSS, "{\"player\":{}}");
        client.responses(ResourceType.GUILD, Provider.ABYSS, "{\"tag\":\"ABYSS\"}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", true);

        assertTrue(result.getPlayer().isSuccess());
        assertTrue(result.getGuild().isSuccess());
        assertSame(Provider.ABYSS, result.getPlayer().getProvider());
        assertSame(Provider.ABYSS, result.getGuild().getProvider());
        assertEquals(1, client.calls(ResourceType.PLAYER, Provider.BORDIC));
        assertEquals(1, client.calls(ResourceType.PLAYER, Provider.ABYSS));
        assertEquals(1, client.calls(ResourceType.GUILD, Provider.ABYSS));
        assertEquals(0, client.calls(ResourceType.GUILD, Provider.SHMEADO));
        assertEquals(0, client.officialCalls());
        assertEquals(0, sleeper.waits.size());
    }

    @Test
    public void malformedNonEmptyPlayerFallsBackToAbyss() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "{malformed");
        client.responses(ResourceType.PLAYER, Provider.ABYSS, "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertTrue(result.getPlayer().isSuccess());
        assertSame(Provider.ABYSS, result.getPlayer().getProvider());
        assertEquals(1, client.calls(ResourceType.PLAYER, Provider.BORDIC));
        assertEquals(1, client.calls(ResourceType.PLAYER, Provider.ABYSS));
    }

    @Test
    public void guildsNeverAskBordic() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "{\"player\":{}}");

        coordinator(client).fetch("Player", "uuid", true);

        assertEquals(0, client.calls(ResourceType.GUILD, Provider.BORDIC));
        assertEquals(3 * GUILD_CYCLE.size(), client.order(ResourceType.GUILD).size());
    }

    @Test
    public void retriesOnlyTheMissingResource() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "{\"player\":{}}");
        // Cycle 1 fails at every step; cycle 2 succeeds at its first Shmeado step.
        client.responses(ResourceType.GUILD, Provider.ABYSS, "", "", "");
        client.responses(ResourceType.GUILD, Provider.SHMEADO, "", "", "{}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", true);

        assertTrue(result.getPlayer().isSuccess());
        assertTrue(result.getGuild().isSuccess());
        assertSame(Provider.BORDIC, result.getPlayer().getProvider());
        assertSame(Provider.SHMEADO, result.getGuild().getProvider());
        assertEquals(Collections.singletonList(Provider.BORDIC), client.order(ResourceType.PLAYER));
        assertEquals(3, client.calls(ResourceType.GUILD, Provider.ABYSS));
        assertEquals(3, client.calls(ResourceType.GUILD, Provider.SHMEADO));
        assertEquals(1, client.calls(ResourceType.GUILD, Provider.HYPIXEL));
        assertEquals(Collections.singletonList(1000L), new ArrayList<>(sleeper.waits));
    }

    @Test
    public void exhaustedGuildReturnsUnavailableAfterThreeCycles() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", true);

        assertTrue(result.getPlayer().isSuccess());
        assertTrue(result.getGuild().isUnavailable());
        assertEquals(6, client.calls(ResourceType.GUILD, Provider.ABYSS));
        assertEquals(6, client.calls(ResourceType.GUILD, Provider.SHMEADO));
        assertEquals(3, client.calls(ResourceType.GUILD, Provider.HYPIXEL));
        assertEquals(Arrays.asList(1000L, 1000L), new ArrayList<>(sleeper.waits));
    }

    @Test
    public void interruptionStopsBeforeTheNextCycle() {
        FakeClient client = new FakeClient();
        sleeper.interruptOnSleep = true;

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", true);

        assertTrue(result.isInterrupted());
        // Exactly one cycle of each resource ran.
        assertEquals(PLAYER_CYCLE, client.order(ResourceType.PLAYER));
        assertEquals(GUILD_CYCLE, client.order(ResourceType.GUILD));
    }

    @Test
    public void playerOnlyLookupDoesNotRequestGuild() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.ABYSS, "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertTrue(result.getPlayer().isSuccess());
        assertEquals(StatsProviderUtils.Status.NOT_REQUESTED, result.getGuild().getStatus());
        assertEquals(0, client.calls(ResourceType.GUILD, Provider.ABYSS));
        assertEquals(0, client.calls(ResourceType.GUILD, Provider.SHMEADO));
    }

    @Test
    public void guildOnlyLookupDoesNotRequestPlayer() {
        // An overlay entry already holds the player, so /bw only needs the guild.
        FakeClient client = new FakeClient();
        client.responses(ResourceType.GUILD, Provider.ABYSS, "{\"tag\":\"ABYSS\"}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false, true);

        assertTrue(result.getGuild().isSuccess());
        assertEquals(StatsProviderUtils.Status.NOT_REQUESTED, result.getPlayer().getStatus());
        assertFalse(result.isInterrupted());
        assertEquals(Collections.emptyList(), client.order(ResourceType.PLAYER));
    }

    // Fallback ordering

    @Test
    public void playerCyclesTryBordicAbyssBordicOfficialAbyssShmeado() {
        FakeClient client = new FakeClient();

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertTrue(result.getPlayer().isUnavailable());
        assertEquals(threeCycles(PLAYER_CYCLE), client.order(ResourceType.PLAYER));
        assertEquals(Arrays.asList(1000L, 1000L), new ArrayList<>(sleeper.waits));
    }

    @Test
    public void guildCyclesTryAbyssShmeadoAbyssOfficialShmeado() {
        FakeClient client = new FakeClient();

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false, true);

        assertTrue(result.getGuild().isUnavailable());
        assertEquals(threeCycles(GUILD_CYCLE), client.order(ResourceType.GUILD));
    }

    @Test
    public void officialApiIsSkippedWhenAScrapingStepAnswers() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "", "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertSame(Provider.BORDIC, result.getPlayer().getProvider());
        assertEquals(PLAYER_CYCLE.subList(0, 3), client.order(ResourceType.PLAYER));
        assertEquals(0, client.officialCalls());
    }

    @Test
    public void officialApiAnswersOnceEveryEarlierStepFailed() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.HYPIXEL, "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertSame(Provider.HYPIXEL, result.getPlayer().getProvider());
        // The answer ends the cycle, so the later Abyss and Shmeado steps never run.
        assertEquals(PLAYER_CYCLE.subList(0, 4), client.order(ResourceType.PLAYER));
        assertEquals(0, sleeper.waits.size());
    }

    @Test
    public void withoutAKeyTheOfficialStepUsesUrsaMinor() {
        official = Provider.URSA;
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.URSA, "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertSame(Provider.URSA, result.getPlayer().getProvider());
        assertEquals(Arrays.asList(Provider.BORDIC, Provider.ABYSS, Provider.BORDIC, Provider.URSA),
                client.order(ResourceType.PLAYER));
        assertEquals(0, client.calls(ResourceType.PLAYER, Provider.HYPIXEL));
    }

    @Test
    public void rejectedKeyMovesOnToAbyssInsteadOfUrsaMinor() {
        FakeClient client = new FakeClient();
        // HYPIXEL answers "" like a 403 for an invalid key.
        client.responses(ResourceType.PLAYER, Provider.ABYSS, "", "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertSame(Provider.ABYSS, result.getPlayer().getProvider());
        assertEquals(PLAYER_CYCLE.subList(0, 5), client.order(ResourceType.PLAYER));
        assertEquals(0, client.calls(ResourceType.PLAYER, Provider.URSA));
    }

    @Test
    public void shmeadoIsThePlayersLastResort() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.SHMEADO, "{\"player\":{}}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", false);

        assertSame(Provider.SHMEADO, result.getPlayer().getProvider());
        assertEquals(PLAYER_CYCLE, client.order(ResourceType.PLAYER));
    }

    @Test
    public void guildFallsBackToTheOfficialApiWhilePlayerUsesBordic() {
        FakeClient client = new FakeClient();
        client.responses(ResourceType.PLAYER, Provider.BORDIC, "{\"player\":{}}");
        client.responses(ResourceType.GUILD, Provider.HYPIXEL, "{\"tag\":\"OFFICIAL\"}");

        StatsProviderUtils.ProfileData result = coordinator(client).fetch("Player", "uuid", true);

        assertSame(Provider.BORDIC, result.getPlayer().getProvider());
        assertSame(Provider.HYPIXEL, result.getGuild().getProvider());
        assertEquals(0, client.calls(ResourceType.PLAYER, Provider.HYPIXEL));
        assertEquals(GUILD_CYCLE.subList(0, 4), client.order(ResourceType.GUILD));
    }

    @Test
    public void slowScrapingStepsNeverStartTheOfficialApiEarly() {
        AtomicInteger abyssRunning = new AtomicInteger();
        AtomicInteger abyssRunningWhenOfficialStarted = new AtomicInteger(-1);
        StatsProviderUtils.ProviderClient client = (resource, provider, username, uuid) -> {
            switch (provider) {
                case ABYSS:
                    abyssRunning.incrementAndGet();
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        abyssRunning.decrementAndGet();
                    }
                    return "";
                case HYPIXEL:
                    abyssRunningWhenOfficialStarted.set(abyssRunning.get());
                    return "{\"player\":{}}";
                default:
                    return "";
            }
        };

        // Hedges after 50 ms, far below Abyss's 300 ms.
        StatsProviderUtils.ProfileData result = hedgedCoordinator(client).fetch("Player", "uuid", false);

        assertSame(Provider.HYPIXEL, result.getPlayer().getProvider());
        assertEquals(0, abyssRunningWhenOfficialStarted.get());
    }

    // Hedging between scraping steps

    @Test
    public void slowBordicStartsAbyssAndTheFirstUsableAnswerWins() throws Exception {
        CountDownLatch bordicCancelled = new CountDownLatch(1);
        AtomicInteger abyssCalls = new AtomicInteger();
        StatsProviderUtils.ProviderClient client = (resource, provider, username, uuid) -> {
            if (provider == Provider.BORDIC) {
                try {
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    bordicCancelled.countDown();
                }
                return "";
            }
            if (provider == Provider.ABYSS) {
                abyssCalls.incrementAndGet();
                return "{\"player\":{\"displayname\":\"Abyss\"}}";
            }
            return "";
        };

        long started = System.nanoTime();
        StatsProviderUtils.ProfileData result = hedgedCoordinator(client).fetch("Player", "uuid", false);
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(result.getPlayer().isSuccess());
        assertSame(Provider.ABYSS, result.getPlayer().getProvider());
        assertEquals(1, abyssCalls.get());
        assertTrue("hedge did not cut the wait: " + elapsedMillis + " ms", elapsedMillis < 2000);
        // The losing Bordic request is cancelled rather than left running.
        assertTrue(bordicCancelled.await(2, TimeUnit.SECONDS));
        assertEquals(0, sleeper.waits.size());
    }

    @Test
    public void slowAbyssStillAnswersWhenTheHedgedStepFails() {
        StatsProviderUtils.ProviderClient client = (resource, provider, username, uuid) -> {
            if (provider != Provider.ABYSS) {
                return "";
            }
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                return "";
            }
            return "{\"player\":{\"displayname\":\"Abyss\"}}";
        };

        StatsProviderUtils.ProfileData result = hedgedCoordinator(client).fetch("Player", "uuid", false);

        assertTrue(result.getPlayer().isSuccess());
        assertSame(Provider.ABYSS, result.getPlayer().getProvider());
        assertEquals(0, sleeper.waits.size());
    }

    @Test
    public void hedgedCycleFailsOnlyAfterEveryStepFails() {
        ConcurrentHashMap<Provider, AtomicInteger> calls = new ConcurrentHashMap<>();
        StatsProviderUtils.ProviderClient client = (resource, provider, username, uuid) -> {
            calls.computeIfAbsent(provider, ignored -> new AtomicInteger()).incrementAndGet();
            if (provider == Provider.ABYSS) {
                try {
                    Thread.sleep(150);
                } catch (InterruptedException e) {
                    return "";
                }
            }
            return "";
        };

        StatsProviderUtils.ProfileData result = hedgedCoordinator(client).fetch("Player", "uuid", false);

        assertTrue(result.getPlayer().isUnavailable());
        assertEquals(6, calls.get(Provider.BORDIC).get());
        assertEquals(6, calls.get(Provider.ABYSS).get());
        assertEquals(3, calls.get(Provider.HYPIXEL).get());
        assertEquals(3, calls.get(Provider.SHMEADO).get());
        assertEquals(Arrays.asList(1000L, 1000L), new ArrayList<>(sleeper.waits));
    }

    @Test
    public void fastFirstStepsNeverStartFallbacks() throws Exception {
        AtomicInteger fallbackCalls = new AtomicInteger();
        StatsProviderUtils.ProviderClient client = (resource, provider, username, uuid) -> {
            if (resource == ResourceType.PLAYER && provider == Provider.BORDIC) {
                return "{\"player\":{}}";
            }
            if (resource == ResourceType.GUILD && provider == Provider.ABYSS) {
                return "{\"tag\":\"ABYSS\"}";
            }
            fallbackCalls.incrementAndGet();
            return "";
        };

        StatsProviderUtils.ProfileData result = hedgedCoordinator(client).fetch("Player", "uuid", true);
        // Leave time for a hedge that should not exist.
        Thread.sleep(150);

        assertTrue(result.getPlayer().isSuccess());
        assertTrue(result.getGuild().isSuccess());
        assertEquals(0, fallbackCalls.get());
    }

    // Cache generation and locking

    @Test
    public void invalidatedCacheGenerationRejectsLateCommit() {
        long generation = StatsProviderUtils.captureCacheGeneration();
        StatsProviderUtils.invalidateCacheGeneration();
        AtomicInteger commits = new AtomicInteger();

        assertFalse(StatsProviderUtils.commitIfCurrent(generation, () -> commits.incrementAndGet()));
        assertEquals(0, commits.get());
    }

    @Test
    public void samePlayerLookupsAreSerialized() throws Exception {
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        AtomicInteger order = new AtomicInteger();
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximumActive = new AtomicInteger();

        Runnable lookup = () -> StatsProviderUtils.withPlayerLock("Player", () -> {
            int current = active.incrementAndGet();
            while (true) {
                int previous = maximumActive.get();
                if (current <= previous || maximumActive.compareAndSet(previous, current)) {
                    break;
                }
            }

            if (order.incrementAndGet() == 1) {
                firstEntered.countDown();
                try {
                    releaseFirst.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            } else {
                secondEntered.countDown();
            }

            active.decrementAndGet();
        });

        Thread first = new Thread(lookup);
        Thread second = new Thread(lookup);

        first.start();
        assertTrue(firstEntered.await(1, TimeUnit.SECONDS));
        second.start();
        assertFalse(secondEntered.await(100, TimeUnit.MILLISECONDS));
        releaseFirst.countDown();
        first.join(2000);
        second.join(2000);

        assertFalse(first.isAlive());
        assertFalse(second.isAlive());
        assertEquals(0, secondEntered.getCount());
        assertEquals(1, maximumActive.get());
    }

    private StatsProviderUtils.Coordinator coordinator(StatsProviderUtils.ProviderClient client) {
        return new StatsProviderUtils.Coordinator(client, executor, sleeper, () -> official);
    }

    /** Hedges after 50 ms so slow-provider cases run quickly. */
    private StatsProviderUtils.Coordinator hedgedCoordinator(StatsProviderUtils.ProviderClient client) {
        return new StatsProviderUtils.Coordinator(client, executor, sleeper, () -> official, 50);
    }

    private static List<Provider> threeCycles(List<Provider> cycle) {
        List<Provider> expected = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            expected.addAll(cycle);
        }
        return expected;
    }

    private static String key(ResourceType resource, Provider provider) {
        return resource.name() + ":" + provider.name();
    }

    /** Answers from per-provider queues instantly; unscripted calls fail with "". */
    private static final class FakeClient implements StatsProviderUtils.ProviderClient {
        private final ConcurrentHashMap<String, Queue<String>> responses = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, AtomicInteger> calls = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<ResourceType, Queue<Provider>> order = new ConcurrentHashMap<>();

        void responses(ResourceType resource, Provider provider, String... values) {
            responses.put(key(resource, provider), new ConcurrentLinkedQueue<>(Arrays.asList(values)));
        }

        int calls(ResourceType resource, Provider provider) {
            AtomicInteger count = calls.get(key(resource, provider));
            return count == null ? 0 : count.get();
        }

        int officialCalls() {
            int total = 0;
            for (ResourceType resource : ResourceType.values()) {
                total += calls(resource, Provider.HYPIXEL) + calls(resource, Provider.URSA);
            }
            return total;
        }

        List<Provider> order(ResourceType resource) {
            Queue<Provider> providers = order.get(resource);
            return providers == null ? Collections.emptyList() : new ArrayList<>(providers);
        }

        @Override
        public String fetch(ResourceType resource, Provider provider, String username, String uuid) {
            calls.computeIfAbsent(key(resource, provider), ignored -> new AtomicInteger()).incrementAndGet();
            order.computeIfAbsent(resource, ignored -> new ConcurrentLinkedQueue<>()).add(provider);
            Queue<String> queue = responses.get(key(resource, provider));
            String response = queue == null ? "" : queue.poll();
            return response == null ? "" : response;
        }
    }

    private static final class BlockingClient implements StatsProviderUtils.ProviderClient {
        private final CountDownLatch bothAbyssRequestsStarted = new CountDownLatch(2);
        private final CountDownLatch releaseAbyssRequests = new CountDownLatch(1);
        private volatile StatsProviderUtils.ProfileData result;

        @Override
        public String fetch(ResourceType resource, Provider provider, String username, String uuid) {
            if (provider == Provider.ABYSS) {
                bothAbyssRequestsStarted.countDown();
                try {
                    if (!bothAbyssRequestsStarted.await(2, TimeUnit.SECONDS)) {
                        throw new AssertionError("Player and guild did not start concurrently");
                    }
                    releaseAbyssRequests.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return "";
                }
                return resource == ResourceType.PLAYER
                        ? "{\"player\":{}}"
                        : "{\"tag\":\"ABYSS\"}";
            }
            return "";
        }
    }

    private static final class RecordingSleeper implements StatsProviderUtils.Sleeper {
        private final Queue<Long> waits = new ConcurrentLinkedQueue<>();
        private volatile boolean interruptOnSleep;

        @Override
        public void sleep(long millis) throws InterruptedException {
            waits.add(millis);
            if (interruptOnSleep) {
                throw new InterruptedException();
            }
        }
    }
}
