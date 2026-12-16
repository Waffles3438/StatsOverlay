package me.redth.statsoverlay.util;

import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.gson.JsonObject;
import me.redth.statsoverlay.api.StatsProviderUtils;

import java.util.UUID;

/**
 * The one player cache shared by the overlay, /bw, /d and denicking.
 *
 * Entries are keyed by UUID and hold Hypixel-shaped JSON, which every provider
 * returns, so whichever feature fetched a player first serves the others.
 * Entries expire five minutes after they were written.
 */
public final class PlayerDataCache {
    public static final PlayerDataCache INSTANCE = new PlayerDataCache(Ticker.systemTicker());

    /**
     * One player's data.
     *
     * @param player         the player response, {"player": {...}} or {"player": null}
     * @param playerProvider the provider that answered for the player
     * @param guild          the normalized guild ({"tag", "tagColor"} or {}), or null if not fetched yet;
     *                       the overlay doesn't need guilds, so its entries leave this null
     */
    public record Entry(JsonObject player, StatsProviderUtils.Provider playerProvider, JsonObject guild) {
        public Entry withGuild(JsonObject guild) {
            return new Entry(player, playerProvider, guild);
        }
    }

    private final Cache<UUID, Entry> entries;

    PlayerDataCache(Ticker ticker) {
        entries = StatsCache.create(ticker);
    }

    public Entry get(UUID uuid) {
        return entries.getIfPresent(uuid);
    }

    /**
     * Stores an entry, trimmed to the fields StatsOverlay reads, unless the cache was
     * cleared after {@code generation} was captured.
     * Call while holding {@link StatsProviderUtils#withPlayerLock} for this player.
     */
    public boolean put(UUID uuid, long generation, Entry entry) {
        Entry trimmed = new Entry(PlayerJson.trim(entry.player()), entry.playerProvider(), entry.guild());
        return StatsProviderUtils.commitIfCurrent(generation, () -> entries.put(uuid, trimmed));
    }

    /** Drops every entry and any results from lookups still in flight. */
    public void clear() {
        StatsProviderUtils.invalidateCacheGeneration();
        entries.invalidateAll();
    }

    public void cleanUp() {
        entries.cleanUp();
    }

    /** Lock key for one player, shared by the overlay and the commands. */
    public static String lockKey(UUID uuid) {
        return uuid.toString();
    }
}
