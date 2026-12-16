package me.redth.statsoverlay.command;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import me.redth.statsoverlay.api.AbyssAPIUtils;
import me.redth.statsoverlay.api.StatsProviderUtils;
import me.redth.statsoverlay.playerData.Bedwars;
import me.redth.statsoverlay.playerData.Duels;
import me.redth.statsoverlay.playerData.PlayerProfile;
import me.redth.statsoverlay.util.ClientTasks;
import me.redth.statsoverlay.util.PlayerDataCache;
import me.redth.statsoverlay.util.PlayerUuidResolver;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.UUID;
import java.util.function.Function;

/** Lookup shared by /bw and /d, backed by the player cache the overlay also uses. */
final class StatsLookup {
    private static final Logger LOGGER = LogManager.getLogger("StatsOverlay");

    enum Mode {
        BEDWARS("Bedwars"),
        DUELS("Duels");

        private final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    /** Parsed views of one cached player; a mode's stats are null when they could not be parsed. */
    record Snapshot(PlayerProfile profile, Bedwars bedwars, Duels duels) {
        private Object stats(Mode mode) {
            return mode == Mode.BEDWARS ? bedwars : duels;
        }
    }

    interface Printer {
        void print(String username, Snapshot snapshot);
    }

    private StatsLookup() {
    }

    /** Looks up the local player. Call on the client thread. */
    static void self(Mode mode, Printer printer) {
        // Session.getProfile() parses the UUID on every call; read it once.
        GameProfile session = Minecraft.getInstance().getSession().getProfile();
        String username = session.getName();
        UUID uuid = session.getId();
        ClientTasks.runAsync(() -> fetchAndPrint(username, uuid, mode, printer));
    }

    /** Looks up a named player. Call on the client thread. */
    static void named(String username, Mode mode, Printer printer) {
        GameProfile localProfile = PlayerUuidResolver.findLocalProfile(username);
        ClientTasks.runAsync(() -> {
            if (username == null || username.isEmpty()) {
                ClientTasks.chat("Invalid player");
                return;
            }

            String uuid = PlayerUuidResolver.INSTANCE.resolveUuid(username, localProfile);
            if (uuid == null) {
                ClientTasks.chat("Invalid player");
                return;
            }
            fetchAndPrint(username, UUID.fromString(uuid), mode, printer);
        });
    }

    private static void fetchAndPrint(String username, UUID uuid, Mode mode, Printer printer) {
        // The overlay, /bw and /d share one request per player: whoever comes
        // second waits here and then finds the player cached by the first.
        StatsProviderUtils.withPlayerLock(PlayerDataCache.lockKey(uuid), () -> {
            Snapshot snapshot = load(username, uuid, mode);
            if (snapshot != null) {
                printer.print(username, snapshot);
            }
        });
    }

    /** Returns cached or freshly fetched data, or null after reporting a failure. */
    private static Snapshot load(String username, UUID uuid, Mode mode) {
        // Keep the entry so expiration during a request cannot invalidate printing.
        PlayerDataCache.Entry cached = PlayerDataCache.INSTANCE.get(uuid);
        boolean needPlayer = cached == null;
        // Overlay entries have no guild; fetch only the guild for those.
        boolean needGuild = cached == null || cached.guild() == null;
        PlayerDataCache.Entry entry;
        if (!needGuild) {
            LOGGER.info("Using cached {} data for {} from {}.", mode.label, username, cached.playerProvider());
            entry = cached;
        } else {
            entry = fetch(username, uuid, cached, needPlayer);
            if (entry == null) {
                return null;
            }
        }

        Snapshot snapshot = snapshot(entry);
        if (snapshot.profile() == null || snapshot.stats(mode) == null) {
            ClientTasks.chat("Something went wrong while fetching stats for " + username + ". Please try again.");
            return null;
        }
        return snapshot;
    }

    /** Fetches what the cached entry lacks and stores the result, or returns null after reporting a failure. */
    private static PlayerDataCache.Entry fetch(String username, UUID uuid, PlayerDataCache.Entry cached, boolean needPlayer) {
        long generation = StatsProviderUtils.captureCacheGeneration();
        StatsProviderUtils.ProfileData profileData =
                StatsProviderUtils.fetchProfileData(username, uuid.toString(), needPlayer, true);
        if (profileData.isInterrupted()) {
            return null;
        }

        StatsProviderUtils.ResourceResult playerData = profileData.getPlayer();
        if (needPlayer && !playerData.isSuccess()) {
            LOGGER.warn("Player data was unavailable for {} after all provider cycles.", username);
            ClientTasks.chat("Something went wrong while fetching stats for " + username + ". Please try again.");
            return null;
        }

        StatsProviderUtils.ResourceResult guildData = profileData.getGuild();
        JsonObject guild = guildData.isSuccess() ? guildData.getData() : new JsonObject();
        if (guildData.isUnavailable()) {
            LOGGER.warn("Guild data was unavailable for {}; showing stats without a guild tag.", username);
            ClientTasks.chat(username + " guild data is unavailable; showing stats without a guild tag.");
        }

        PlayerDataCache.Entry entry = needPlayer
                ? new PlayerDataCache.Entry(playerData.getData(), playerData.getProvider(), guild)
                : cached.withGuild(guild);
        // Null when the cache was cleared while this request ran.
        return PlayerDataCache.INSTANCE.put(uuid, generation, entry) ? entry : null;
    }

    /**
     * Parses one cached player into every view. A player response holds both
     * modes' stats, so /bw and /d print from the same entry.
     */
    static Snapshot snapshot(PlayerDataCache.Entry entry) {
        JsonObject player = entry.player();
        JsonObject guild = entry.guild() == null ? new JsonObject() : entry.guild();
        return new Snapshot(
                parse("profile", player, json -> AbyssAPIUtils.parsePlayerProfilePlayerData(json, guild)),
                parse("Bedwars stats", player, AbyssAPIUtils::parseBedwarsPlayerData),
                parse("Duels stats", player, AbyssAPIUtils::parseDuelsPlayerData)
        );
    }

    private static <T> T parse(String what, JsonObject player, Function<JsonObject, T> parser) {
        try {
            return parser.apply(player);
        } catch (RuntimeException e) {
            // An unexpected value in one mode must not discard the other mode.
            LOGGER.warn("Could not parse {} from the player response.", what, e);
            return null;
        }
    }
}
