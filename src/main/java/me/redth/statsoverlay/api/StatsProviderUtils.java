package me.redth.statsoverlay.api;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Coordinates the /bw and /d player and guild requests across the providers.
 *
 * Player and guild data are independent resources with their own order, and
 * the first usable answer of a cycle wins:
 * players try Bordic, Abyss, Bordic, the official API, Abyss, then Shmeado;
 * guilds try Abyss, Shmeado, Abyss, the official API, then Shmeado.
 * The official API is Hypixel when a key is set and enabled, otherwise Ursa
 * Minor. When a scraping step is slower than that provider normally is, the
 * next scraping step starts alongside it. The official step never starts
 * early: it runs only once every earlier step of the cycle has failed, so the
 * commands use it as little as possible. Missing resources are retried on
 * their own after an interruptible wait.
 */
public final class StatsProviderUtils {
    private static final int MAX_CYCLES = 3;
    private static final long WAIT_BETWEEN_CYCLES_MILLIS = 1000L;
    private static final String ABYSS_PLAYER_URL = "http://api.abyssoverlay.com/player?uuid=";
    private static final String ABYSS_GUILD_URL = "http://api.abyssoverlay.com/guild?uuid=";
    // Keyless, Hypixel-shaped and ~3 KB per player. Answers are cached for up to 10 minutes.
    // It has no guild endpoint and omits Duels best_overall_winstreak and the rank "prefix".
    private static final String BORDIC_PLAYER_URL = "https://api.bordic.xyz/v3/cache/hypixel?uuid=";
    private static final String USER_AGENT = "node-ao/2.0.3";
    private static final Logger LOGGER = LogManager.getLogger("StatsOverlay");
    private static final Map<String, LockEntry> LOOKUP_LOCKS = new HashMap<>();
    private static final Object CACHE_GENERATION_LOCK = new Object();
    private static long CACHE_GENERATION;

    /** The order tried within one cycle; null stands for the official API. */
    private static final Provider[] PLAYER_STEPS =
            {Provider.BORDIC, Provider.ABYSS, Provider.BORDIC, null, Provider.ABYSS, Provider.SHMEADO};
    private static final Provider[] GUILD_STEPS =
            {Provider.ABYSS, Provider.SHMEADO, Provider.ABYSS, null, Provider.SHMEADO};

    /**
     * One virtual thread per HTTP request. A request that loses the race is
     * cancelled, and interrupting a virtual thread blocked on a socket closes
     * that socket, so abandoned requests end early instead of holding a thread.
     */
    private static final ExecutorService REQUEST_EXECUTOR = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("statsoverlay-api-", 1).factory());

    /** Bounds load on the provider APIs when many players are checked at once. */
    private static final Semaphore REQUEST_PERMITS = new Semaphore(8);

    private static final ProviderClient HTTP_PROVIDER_CLIENT = new ProviderClient() {
        @Override
        public String fetch(ResourceType resource, Provider provider, String username, String uuid) {
            try {
                REQUEST_PERMITS.acquire();
            } catch (InterruptedException e) {
                // Cancelled while queued because another provider already answered.
                Thread.currentThread().interrupt();
                return "";
            }
            try {
                return fetchNow(resource, provider, username, uuid);
            } finally {
                REQUEST_PERMITS.release();
            }
        }

        private String fetchNow(ResourceType resource, Provider provider, String username, String uuid) {
            switch (provider) {
                case BORDIC:
                    // Player-only; 404 ("No data found") comes back as "" and counts as a failed step.
                    return PlayerFetch.fetch(BORDIC_PLAYER_URL + uuid.replace("-", ""),
                            Map.of("User-Agent", "StatsOverlay"), 15000, null);
                case ABYSS:
                    if (resource == ResourceType.PLAYER) {
                        // Trimmed while downloading, so the ~500 KB answer is never held whole.
                        return PlayerFetch.fetch(ABYSS_PLAYER_URL + uuid, Map.of("User-Agent", USER_AGENT), 15000, null);
                    }
                    return normalizeAbyssGuildResponse(AbyssAPIUtils.fetchPlayerDataOnce(ABYSS_GUILD_URL + uuid, USER_AGENT));
                case SHMEADO:
                    return resource == ResourceType.PLAYER
                            ? ShmeadoAPIUtils.fetchPlayerStatsJsonOnce(username)
                            : ShmeadoAPIUtils.fetchPlayerGuildJsonOnce(uuid);
                default:
                    return OfficialAPIUtils.fetch(resource, provider, uuid);
            }
        }
    };

    private static final Coordinator PROFILE_COORDINATOR = new Coordinator(
            HTTP_PROVIDER_CLIENT, REQUEST_EXECUTOR, Thread::sleep, OfficialAPIUtils::selectedProvider);

    private StatsProviderUtils() {
    }

    /**
     * Serializes lookups for one player across the overlay and the commands
     * while allowing different players to fetch concurrently.
     */
    public static void withPlayerLock(String key, Runnable action) {
        String lockKey = key.toLowerCase(Locale.ROOT);
        LockEntry entry;
        synchronized (LOOKUP_LOCKS) {
            entry = LOOKUP_LOCKS.computeIfAbsent(lockKey, ignored -> new LockEntry());
            entry.references++;
        }

        entry.lock.lock();
        try {
            action.run();
        } finally {
            entry.lock.unlock();
            synchronized (LOOKUP_LOCKS) {
                if (--entry.references == 0) {
                    LOOKUP_LOCKS.remove(lockKey, entry);
                }
            }
        }
    }

    /** Returns the cache generation captured before a lookup begins. */
    public static long captureCacheGeneration() {
        synchronized (CACHE_GENERATION_LOCK) {
            return CACHE_GENERATION;
        }
    }

    /**
     * Commits cache mutations only if the cache was not invalidated while the
     * network request was running.
     */
    public static boolean commitIfCurrent(long generation, Runnable action) {
        synchronized (CACHE_GENERATION_LOCK) {
            if (generation != CACHE_GENERATION) {
                return false;
            }
            action.run();
            return true;
        }
    }

    /** Invalidates results from all lookups that are currently in flight. */
    public static void invalidateCacheGeneration() {
        synchronized (CACHE_GENERATION_LOCK) {
            CACHE_GENERATION++;
        }
    }

    public enum Provider {
        /** Player stats only. */
        BORDIC,
        ABYSS,
        SHMEADO,
        /** The official Hypixel API with the key from the API tab. */
        HYPIXEL,
        /** Polyfrost's Ursa Minor proxy of the official Hypixel API. */
        URSA;

        public boolean isOfficial() {
            return this == HYPIXEL || this == URSA;
        }
    }

    public enum ResourceType {
        PLAYER,
        GUILD
    }

    public enum Status {
        SUCCESS,
        UNAVAILABLE,
        INTERRUPTED,
        NOT_REQUESTED
    }

    /** Result for one independent player or guild resource. */
    public static final class ResourceResult {
        private final ResourceType resource;
        private final String json;
        private final JsonObject data;
        private final Provider provider;
        private final Status status;

        private ResourceResult(ResourceType resource, String json, JsonObject data, Provider provider, Status status) {
            this.resource = resource;
            this.json = json;
            this.data = data;
            this.provider = provider;
            this.status = status;
        }

        public ResourceType getResource() {
            return resource;
        }

        public String getJson() {
            return json;
        }

        /** The validated response, shared by the read-only stats/profile parsers. */
        public JsonObject getData() { return data; }

        public Provider getProvider() {
            return provider;
        }

        public Status getStatus() {
            return status;
        }

        public boolean isSuccess() {
            return status == Status.SUCCESS;
        }

        public boolean isUnavailable() {
            return status == Status.UNAVAILABLE;
        }

        public boolean isInterrupted() {
            return status == Status.INTERRUPTED;
        }
    }

    /** Combined result that retains the provider selected for each resource. */
    public static final class ProfileData {
        private final ResourceResult player;
        private final ResourceResult guild;
        private final boolean interrupted;

        private ProfileData(ResourceResult player, ResourceResult guild, boolean interrupted) {
            this.player = player;
            this.guild = guild;
            this.interrupted = interrupted;
        }

        public ResourceResult getPlayer() {
            return player;
        }

        public ResourceResult getGuild() {
            return guild;
        }

        public boolean isInterrupted() {
            return interrupted || player.isInterrupted() || guild.isInterrupted();
        }
    }

    /**
     * Fetches the requested resources. Player and guild calls run independently
     * and may use different providers.
     */
    public static ProfileData fetchProfileData(String username, String uuid, boolean needPlayer, boolean needGuild) {
        return PROFILE_COORDINATOR.fetch(username, uuid, needPlayer, needGuild);
    }

    /**
     * Injectable coordinator used by production code and deterministic tests.
     */
    static final class Coordinator {
        private final ProviderClient providerClient;
        private final ExecutorService executor;
        private final Sleeper sleeper;
        private final Supplier<Provider> officialProvider;
        private final HedgeDelay hedgeDelay;

        Coordinator(ProviderClient providerClient, ExecutorService executor, Sleeper sleeper,
                    Supplier<Provider> officialProvider) {
            this(providerClient, executor, sleeper, officialProvider, StatsProviderUtils::normalHedgeMillis);
        }

        /** Uses one hedge delay for every step, so slow-provider tests run quickly. */
        Coordinator(ProviderClient providerClient, ExecutorService executor, Sleeper sleeper,
                    Supplier<Provider> officialProvider, long hedgeMillis) {
            this(providerClient, executor, sleeper, officialProvider, (resource, provider) -> hedgeMillis);
        }

        private Coordinator(ProviderClient providerClient, ExecutorService executor, Sleeper sleeper,
                            Supplier<Provider> officialProvider, HedgeDelay hedgeDelay) {
            this.providerClient = providerClient;
            this.executor = executor;
            this.sleeper = sleeper;
            this.officialProvider = officialProvider;
            this.hedgeDelay = hedgeDelay;
        }

        ProfileData fetch(String username, String uuid, boolean needGuild) {
            return fetch(username, uuid, true, needGuild);
        }

        ProfileData fetch(String username, String uuid, boolean needPlayer, boolean needGuild) {
            ResourceResult player = needPlayer ? unavailable(ResourceType.PLAYER) : notRequested(ResourceType.PLAYER);
            ResourceResult guild = needGuild ? unavailable(ResourceType.GUILD) : notRequested(ResourceType.GUILD);
            boolean playerMissing = needPlayer;
            boolean guildMissing = needGuild;
            // Read the setting once so a lookup doesn't switch providers halfway.
            Provider official = officialProvider.get();
            Provider[][] steps = new Provider[ResourceType.values().length][];
            steps[ResourceType.PLAYER.ordinal()] = withOfficial(PLAYER_STEPS, official);
            steps[ResourceType.GUILD.ordinal()] = withOfficial(GUILD_STEPS, official);

            for (int cycle = 1; cycle <= MAX_CYCLES && (playerMissing || guildMissing); cycle++) {
                if (Thread.currentThread().isInterrupted()) {
                    return interruptedProfile(player, guild);
                }

                Round round = new Round(username, uuid, cycle, steps);
                if (playerMissing) {
                    round.start(ResourceType.PLAYER);
                }
                if (guildMissing) {
                    round.start(ResourceType.GUILD);
                }

                try {
                    round.await();
                } catch (InterruptedException e) {
                    round.cancelAll();
                    Thread.currentThread().interrupt();
                    return interruptedProfile(player, guild);
                }

                if (playerMissing) {
                    player = round.result(ResourceType.PLAYER);
                }
                if (guildMissing) {
                    guild = round.result(ResourceType.GUILD);
                }

                playerMissing = needPlayer && !player.isSuccess();
                guildMissing = needGuild && !guild.isSuccess();

                if ((playerMissing || guildMissing) && cycle < MAX_CYCLES) {
                    try {
                        sleeper.sleep(WAIT_BETWEEN_CYCLES_MILLIS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return interruptedProfile(player, guild);
                    }
                }
            }

            if (Thread.currentThread().isInterrupted()) {
                return interruptedProfile(player, guild);
            }
            return new ProfileData(player, guild, false);
        }

        private static Provider[] withOfficial(Provider[] template, Provider official) {
            Provider[] steps = new Provider[template.length];
            for (int i = 0; i < steps.length; i++) {
                steps[i] = template[i] == null ? official : template[i];
            }
            return steps;
        }

        private String fetchSafely(
                ResourceType resource,
                Provider provider,
                String username,
                String uuid
        ) {
            try {
                return providerClient.fetch(resource, provider, username, uuid);
            } catch (Exception e) {
                LOGGER.warn(
                        "{} request through {} failed on the current attempt.",
                        resourceName(resource),
                        provider,
                        e
                );
                return "";
            }
        }

        /**
         * One cycle for the resources that are still missing. Only this
         * coordinating thread reads or changes the request state; the request
         * threads report through the queue.
         */
        private final class Round {
            private final String username;
            private final String uuid;
            private final int cycle;
            private final Provider[][] steps;
            private final BlockingQueue<Attempt> completed = new LinkedBlockingQueue<>();
            private final Request[] requests = new Request[ResourceType.values().length];

            private Round(String username, String uuid, int cycle, Provider[][] steps) {
                this.username = username;
                this.uuid = uuid;
                this.cycle = cycle;
                this.steps = steps;
            }

            private void start(ResourceType resource) {
                Request request = new Request(resource, steps[resource.ordinal()]);
                requests[resource.ordinal()] = request;
                startNextStep(request);
            }

            /** Returns once every started resource has an answer or every step failed. */
            private void await() throws InterruptedException {
                while (true) {
                    boolean pending = false;
                    long waitNanos = Long.MAX_VALUE;
                    long now = System.nanoTime();
                    for (Request request : requests) {
                        if (request == null || request.result != null) {
                            continue;
                        }
                        pending = true;
                        if (request.hedgeAt == Long.MAX_VALUE) {
                            continue;
                        }
                        long remaining = request.hedgeAt - now;
                        if (remaining > 0) {
                            waitNanos = Math.min(waitNanos, remaining);
                        } else {
                            LOGGER.info(
                                    "{} request through {} is slow on cycle {}; starting {} in parallel.",
                                    resourceName(request.resource),
                                    request.steps[request.nextStep - 1],
                                    cycle,
                                    request.steps[request.nextStep]
                            );
                            startNextStep(request);
                            // The new step may have its own hedge deadline.
                            if (request.hedgeAt != Long.MAX_VALUE) {
                                waitNanos = Math.min(waitNanos, Math.max(0, request.hedgeAt - System.nanoTime()));
                            }
                        }
                    }

                    if (!pending) {
                        return;
                    }

                    Attempt attempt = waitNanos == Long.MAX_VALUE
                            ? completed.take()
                            : completed.poll(waitNanos, TimeUnit.NANOSECONDS);
                    if (attempt != null) {
                        accept(attempt);
                    }
                }
            }

            private void accept(Attempt attempt) {
                Request request = requests[attempt.resource().ordinal()];
                if (request.result != null) {
                    // A slower step of a request that already has an answer.
                    return;
                }

                if (attempt.data() != null) {
                    request.result = success(attempt.resource(), attempt.json(), attempt.data(), attempt.provider());
                    LOGGER.info(
                            "{} data for {} came from {} on cycle {}.",
                            capitalized(request.resource),
                            username,
                            attempt.provider(),
                            cycle
                    );
                    for (Future<?> future : request.futures) {
                        cancel(future);
                    }
                    return;
                }

                request.inFlight--;
                Provider[] steps = request.steps;
                boolean stepsLeft = request.nextStep < steps.length;
                // A failed step means the next one can start now, except the official API,
                // which waits until every earlier step of the cycle has failed.
                if (stepsLeft && (!steps[request.nextStep].isOfficial() || request.inFlight == 0)) {
                    LOGGER.info(
                            "{} request failed through {} on cycle {}; trying {}.",
                            capitalized(request.resource),
                            attempt.provider(),
                            cycle,
                            steps[request.nextStep]
                    );
                    startNextStep(request);
                } else if (!stepsLeft && request.inFlight == 0) {
                    LOGGER.info(
                            "{} request was unavailable through every provider on cycle {}.",
                            capitalized(request.resource),
                            cycle
                    );
                    request.result = unavailable(request.resource);
                }
            }

            private void startNextStep(Request request) {
                Provider[] steps = request.steps;
                Provider provider = steps[request.nextStep++];
                request.inFlight++;
                request.futures.add(submit(request.resource, provider));
                boolean canHedge = request.nextStep < steps.length && !steps[request.nextStep].isOfficial();
                request.hedgeAt = canHedge
                        ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(hedgeDelay.millis(request.resource, provider))
                        : Long.MAX_VALUE;
            }

            private ResourceResult result(ResourceType resource) {
                return requests[resource.ordinal()].result;
            }

            private void cancelAll() {
                for (Request request : requests) {
                    if (request != null) {
                        for (Future<?> future : request.futures) {
                            cancel(future);
                        }
                    }
                }
            }

            private Future<?> submit(ResourceType resource, Provider provider) {
                return executor.submit(() -> {
                    String response = "";
                    JsonObject data = null;
                    try {
                        response = fetchSafely(resource, provider, username, uuid);
                        data = parseUsableResponse(resource, response);
                    } finally {
                        // Report even after an Error so await() can never wait forever.
                        completed.add(new Attempt(resource, provider, response, data));
                    }
                });
            }
        }

        private static final class Request {
            private final ResourceType resource;
            private final Provider[] steps;
            private final List<Future<?>> futures = new ArrayList<>();
            private int nextStep;
            private int inFlight;
            /** When the latest step counts as slow; Long.MAX_VALUE when the next step can't start early. */
            private long hedgeAt = Long.MAX_VALUE;
            private ResourceResult result;

            private Request(ResourceType resource, Provider[] steps) {
                this.resource = resource;
                this.steps = steps;
            }
        }

        /** One provider's answer; data is null when the response was unusable. */
        private record Attempt(ResourceType resource, Provider provider, String json, JsonObject data) {
        }
    }

    /**
     * How long a step may take before the next step starts alongside it.
     * Measured in December 2026 (3 players, 2 rounds): Bordic player 28-59 ms
     * cached and 200-330 ms uncached; Abyss player 1.7-2.5 s (~500 KB), guild
     * 0.2 s; Shmeado player 1.1-1.4 s and guild 0.2 s when it isn't refusing a
     * burst. The official API's timings were not measured; it uses Abyss's limit.
     */
    private static long normalHedgeMillis(ResourceType resource, Provider provider) {
        if (resource == ResourceType.GUILD) {
            return 1500L;
        }
        switch (provider) {
            case BORDIC:
                return 1000L;
            case SHMEADO:
                return 4000L;
            default:
                return 3500L;
        }
    }

    private static final class LockEntry {
        private final ReentrantLock lock = new ReentrantLock();
        // All reference changes are under LOOKUP_LOCKS' monitor.
        private int references;
    }

    interface ProviderClient {
        String fetch(ResourceType resource, Provider provider, String username, String uuid);
    }

    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    private interface HedgeDelay {
        long millis(ResourceType resource, Provider provider);
    }

    private static ResourceResult success(ResourceType resource, String json, JsonObject data, Provider provider) {
        return new ResourceResult(resource, json, data, provider, Status.SUCCESS);
    }

    private static ResourceResult unavailable(ResourceType resource) {
        return new ResourceResult(resource, null, null, null, Status.UNAVAILABLE);
    }

    private static ResourceResult interrupted(ResourceType resource) {
        return new ResourceResult(resource, null, null, null, Status.INTERRUPTED);
    }

    private static ResourceResult notRequested(ResourceType resource) {
        return new ResourceResult(resource, null, null, null, Status.NOT_REQUESTED);
    }

    private static ProfileData interruptedProfile(ResourceResult player, ResourceResult guild) {
        return new ProfileData(keepIfDone(player), keepIfDone(guild), true);
    }

    private static ResourceResult keepIfDone(ResourceResult result) {
        return result.isSuccess() || result.getStatus() == Status.NOT_REQUESTED
                ? result
                : interrupted(result.getResource());
    }

    private static void cancel(Future<?> future) {
        if (future != null && !future.isDone()) {
            future.cancel(true);
        }
    }

    /** Returns the response as JSON if it is a usable player or guild answer, otherwise null. */
    static JsonObject parseUsableResponse(ResourceType resource, String response) {
        if (!hasResponse(response)) {
            return null;
        }
        try {
            JsonElement root = new JsonParser().parse(response);
            if (!root.isJsonObject()) {
                return null;
            }
            if (resource == ResourceType.GUILD) {
                return root.getAsJsonObject();
            }
            JsonElement player = root.getAsJsonObject().get("player");
            return player != null && (player.isJsonNull() || player.isJsonObject()) ? root.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean hasResponse(String response) {
        return response != null && !response.isEmpty();
    }

    private static String resourceName(ResourceType resource) {
        return resource.name().toLowerCase(Locale.ROOT);
    }

    private static String capitalized(ResourceType resource) {
        String name = resourceName(resource);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private static String normalizeAbyssGuildResponse(String response) {
        if (!hasResponse(response)) {
            return "";
        }
        try {
            JsonObject root = new JsonParser().parse(response).getAsJsonObject();
            boolean hasSuccess = root.has("success");
            if (hasSuccess && !root.get("success").getAsBoolean()) {
                return "";
            }

            JsonObject source;
            if (root.has("guild")) {
                if (root.get("guild").isJsonNull()) {
                    return "{}";
                }
                source = root.getAsJsonObject("guild");
            } else if (root.has("tag") || root.has("tagColor")) {
                source = root;
            } else if (hasSuccess) {
                return "{}";
            } else {
                return "";
            }

            JsonObject result = new JsonObject();
            if (source.has("tag") && !source.get("tag").isJsonNull()) {
                result.addProperty("tag", source.get("tag").getAsString());
            }
            if (source.has("tagColor") && !source.get("tagColor").isJsonNull()) {
                result.addProperty("tagColor", source.get("tagColor").getAsString());
            }
            return result.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
