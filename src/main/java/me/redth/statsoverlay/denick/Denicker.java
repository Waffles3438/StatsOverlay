package me.redth.statsoverlay.denick;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.mojang.authlib.GameProfile;
import me.redth.statsoverlay.config.ModConfig;
import me.redth.statsoverlay.data.FetchQueue;
import me.redth.statsoverlay.denick.AuroraAPI.Candidate;
import me.redth.statsoverlay.denick.AuroraAPI.Counter;
import me.redth.statsoverlay.util.ClientTasks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.PlayerInfo;
import net.minecraft.client.network.handler.ClientPlayNetworkHandler;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Skin and number denicking. Everything except the Aurora requests runs on the
 * client thread; Aurora answers are handed back to it before touching state.
 */
public final class Denicker {
    public static final Denicker INSTANCE = new Denicker();

    private static final Logger LOGGER = LogManager.getLogger("StatsOverlay");
    private static final String PREFIX = "§9[Denick] §r";

    /** Lower-case nick to real name. Kept across games so each nick is announced once. */
    private final Cache<String, String> resolved = CacheBuilder.newBuilder()
            .expireAfterWrite(2, TimeUnit.HOURS)
            .maximumSize(1000)
            .build();
    /** Number-denick progress per lower-case nick for the current game. */
    private Map<String, Progress> progress = new HashMap<>();

    private Denicker() {
    }

    /** The real name found for this nick, or null. Safe from any thread. */
    public String realName(String nick) {
        return nick == null ? null : resolved.getIfPresent(key(nick));
    }

    /** Clears per-game number-denick progress. */
    public void onWorldChange() {
        progress = new HashMap<>();
    }

    /** Once per game, after the tab list shows real names: skin-denick every nicked player. */
    public void onGameStarted() {
        if (!ModConfig.INSTANCE.getAutoSkinDenick()) {
            return;
        }
        for (PlayerInfo info : onlinePlayers()) {
            GameProfile profile = info.getProfile();
            if (SkinDenick.isNicked(profile) && realName(profile.getName()) == null) {
                String real = SkinDenick.realName(profile, NickSkins::isNickSkin);
                if (real != null) {
                    resolve(profile.getName(), real, "skin");
                }
            }
        }
    }

    /** /dn &lt;username&gt;: skin-denicks that tab-list player now. */
    public void denickNow(String name) {
        PlayerInfo info = findOnline(name);
        if (info == null) {
            ClientTasks.chat(PREFIX + "§c" + name + " isn't in the tab list.");
            return;
        }
        GameProfile profile = info.getProfile();
        if (!SkinDenick.isNicked(profile)) {
            ClientTasks.chat(PREFIX + "§7" + profile.getName() + " isn't nicked.");
            return;
        }
        String real = SkinDenick.realName(profile, NickSkins::isNickSkin);
        if (real == null) {
            ClientTasks.chat(PREFIX + "§7" + profile.getName() + " uses a Hypixel nick skin, so their skin doesn't reveal them.");
            return;
        }
        if (real.equalsIgnoreCase(realName(profile.getName()))) {
            // Already announced; repeat it because it was asked for.
            ClientTasks.chat(PREFIX + "§c" + profile.getName() + " §7is §a" + real + " §7(skin)");
            return;
        }
        resolve(profile.getName(), real, "skin");
    }

    /**
     * Server chat during a Bedwars game, colors stripped. A numbered final or
     * bed by an unresolved nick starts that counter's Aurora lookup.
     */
    public void onServerChat(String message) {
        NumberDenick.Counted counted = NumberDenick.parse(message);
        if (counted == null || !ModConfig.INSTANCE.getNumberDenick()) {
            return;
        }
        String apiKey = auroraKey();
        if (apiKey == null) {
            return; // Number denick is off without a key.
        }
        PlayerInfo info = findOnline(counted.player());
        if (info == null || !SkinDenick.isNicked(info.getProfile()) || realName(counted.player()) != null) {
            return;
        }

        String nick = info.getProfile().getName();
        Progress state = progress.computeIfAbsent(key(nick), ignored -> new Progress());
        if (state.has(counted.counter()) || state.inFlight(counted.counter())) {
            return;
        }
        state.setInFlight(counted.counter(), true);
        Map<String, Progress> game = progress;
        query(counted.counter(), counted.number(), apiKey, candidates -> {
            state.setInFlight(counted.counter(), false);
            if (game != progress || realName(nick) != null) {
                return; // The game ended, or another method found them first.
            }
            state.set(counted.counter(), counted.number(), candidates);
            if (state.finals != null && state.beds != null) {
                announce(nick, state);
            } else {
                // Only one number so far, and the other may never come (no bed broken, say),
                // so list who fits this one, as /dn fk or /dn bb would. Both numbers together
                // are still needed to resolve the nick.
                Counter other = counted.counter() == Counter.FINALS ? Counter.BEDS : Counter.FINALS;
                List<Candidate> closest = NumberDenick.closestFirst(candidates, maxResults());
                String subject = "§c" + nick + "§7's " + counted.counter().label() + " #" + counted.number();
                ClientTasks.chat(PREFIX + (closest.isEmpty()
                        ? "§7No players near " + subject + "."
                        : "§7Players near " + subject + ": " + formatClosest(closest) + " §8(a " + other.label() + " would confirm)"));
            }
        }, () -> state.setInFlight(counted.counter(), false));
    }

    /** /dn fk|bb &lt;n&gt;: one manual lookup, listing the closest players. */
    public void lookupNumber(Counter counter, int value) {
        String apiKey = auroraKey();
        if (apiKey == null) {
            ClientTasks.chat(PREFIX + "§cSet an Aurora API key in StatsOverlay → Denick first.");
            return;
        }
        int max = maxResults();
        query(counter, value, apiKey, candidates -> {
            List<Candidate> closest = NumberDenick.closestFirst(candidates, max);
            if (closest.isEmpty()) {
                ClientTasks.chat(PREFIX + "§7No players near " + counter.label() + " #" + value + ".");
                return;
            }
            ClientTasks.chat(PREFIX + "§7Players near " + counter.label() + " #" + value + ": " + formatClosest(closest));
        }, () -> { });
    }

    /** Exact matches in green, others in yellow with their distance. */
    private static String formatClosest(List<Candidate> closest) {
        return closest.stream()
                .map(c -> (c.distance() == 0 ? "§a" : "§e") + c.name() + (c.distance() == 0 ? "" : " §7(±" + c.distance() + ")"))
                .collect(Collectors.joining("§7, "));
    }

    private void announce(String nick, Progress state) {
        NumberDenick.Result result = NumberDenick.match(state.finals, state.beds, maxResults());
        String evidence = "final #" + state.finalsValue + ", bed #" + state.bedsValue;
        if (result.exact() != null) {
            resolve(nick, result.exact(), evidence);
        } else if (!result.close().isEmpty()) {
            ClientTasks.chat(PREFIX + "§7Close matches for §c" + nick + " §7(" + evidence + "): " + result.close().stream()
                    .map(m -> "§e" + m.name() + " §7(finals ±" + m.finalsDistance() + ", beds ±" + m.bedsDistance() + ")")
                    .collect(Collectors.joining("§7, ")));
        } else {
            ClientTasks.chat(PREFIX + "§7No player matches both counters of §c" + nick + " §7(" + evidence + ").");
        }
    }

    private void resolve(String nick, String real, String how) {
        resolved.put(key(nick), real);
        LOGGER.info("Denicked {} as {} ({}).", nick, real, how);
        ClientTasks.chat(PREFIX + "§c" + nick + " §7is §a" + real + " §7(" + how + ")");
        FetchQueue.INSTANCE.showRealName(nick, real);
    }

    /** Runs one Aurora lookup off the client thread and hands the answer back to it. */
    private void query(Counter counter, int value, String apiKey, Consumer<List<Candidate>> onAnswer, Runnable onFailure) {
        int range = counter == Counter.FINALS ? ModConfig.INSTANCE.getFinalsRange() : ModConfig.INSTANCE.getBedsRange();
        int max = maxResults();
        Minecraft client = Minecraft.getInstance();
        ClientTasks.runAsync(() -> {
            try {
                List<Candidate> candidates = AuroraAPI.lookup(AuroraAPI.BASE_URL, counter, value, range, max, apiKey);
                client.executeTask(() -> {
                    onAnswer.accept(candidates);
                    return null;
                });
            } catch (IOException e) {
                LOGGER.warn("Aurora {} lookup failed: {}", counter.label(), e.toString());
                ClientTasks.chat(PREFIX + "§cAurora " + counter.label() + " lookup failed: " + e.getMessage());
                client.executeTask(() -> {
                    onFailure.run();
                    return null;
                });
            }
        });
    }

    private static String auroraKey() {
        String key = ModConfig.INSTANCE.getAuroraApiKey().trim();
        return key.isEmpty() ? null : key;
    }

    private static int maxResults() {
        return Math.max(1, ModConfig.INSTANCE.getMaxResults());
    }

    private static Iterable<PlayerInfo> onlinePlayers() {
        ClientPlayNetworkHandler network = Minecraft.getInstance().getNetworkHandler();
        return network == null ? List.of() : network.getOnlinePlayers();
    }

    private static PlayerInfo findOnline(String name) {
        for (PlayerInfo info : onlinePlayers()) {
            if (name.equalsIgnoreCase(info.getProfile().getName())) {
                return info;
            }
        }
        return null;
    }

    private static String key(String nick) {
        return nick.toLowerCase(Locale.ROOT);
    }

    /** One nick's counters and Aurora answers this game. Client thread only. */
    private static final class Progress {
        private List<Candidate> finals;
        private List<Candidate> beds;
        private int finalsValue;
        private int bedsValue;
        private boolean finalsInFlight;
        private boolean bedsInFlight;

        boolean has(Counter counter) {
            return (counter == Counter.FINALS ? finals : beds) != null;
        }

        boolean inFlight(Counter counter) {
            return counter == Counter.FINALS ? finalsInFlight : bedsInFlight;
        }

        void setInFlight(Counter counter, boolean value) {
            if (counter == Counter.FINALS) {
                finalsInFlight = value;
            } else {
                bedsInFlight = value;
            }
        }

        void set(Counter counter, int value, List<Candidate> candidates) {
            if (counter == Counter.FINALS) {
                finalsValue = value;
                finals = candidates;
            } else {
                bedsValue = value;
                beds = candidates;
            }
        }
    }
}
