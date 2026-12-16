package me.redth.statsoverlay.util;

import com.google.common.base.Ticker;
import com.google.gson.JsonObject;
import me.redth.statsoverlay.api.StatsProviderUtils;
import org.junit.Before;
import org.junit.Test;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PlayerDataCacheTest {
    private static final UUID PLAYER = UUID.fromString("87654321-4321-4321-8321-cba987654321");

    private final AtomicLong elapsedNanos = new AtomicLong();
    private PlayerDataCache cache;

    @Before
    public void setUp() {
        cache = new PlayerDataCache(new Ticker() {
            @Override
            public long read() {
                return elapsedNanos.get();
            }
        });
    }

    @Test
    public void overlayEntryIsReusedByTheCommandsAndGainsAGuild() {
        PlayerDataCache.Entry overlay = entry(StatsProviderUtils.Provider.HYPIXEL, null);
        assertTrue(cache.put(PLAYER, StatsProviderUtils.captureCacheGeneration(), overlay));

        PlayerDataCache.Entry cached = cache.get(PLAYER);
        assertEquals(overlay, cached);
        assertNull(cached.guild());

        JsonObject guild = new JsonObject();
        assertTrue(cache.put(PLAYER, StatsProviderUtils.captureCacheGeneration(), cached.withGuild(guild)));
        assertEquals(overlay.player(), cache.get(PLAYER).player());
        assertSame(guild, cache.get(PLAYER).guild());
    }

    @Test
    public void entriesExpireFiveMinutesAfterTheyWereWritten() {
        cache.put(PLAYER, StatsProviderUtils.captureCacheGeneration(), entry(StatsProviderUtils.Provider.ABYSS, null));

        elapsedNanos.set(TimeUnit.MINUTES.toNanos(5) - 1);
        assertTrue(cache.get(PLAYER) != null);
        elapsedNanos.incrementAndGet();
        assertNull(cache.get(PLAYER));
    }

    @Test
    public void clearingDropsEntriesAndLateResults() {
        cache.put(PLAYER, StatsProviderUtils.captureCacheGeneration(), entry(StatsProviderUtils.Provider.ABYSS, null));
        long inFlight = StatsProviderUtils.captureCacheGeneration();

        cache.clear();

        assertNull(cache.get(PLAYER));
        assertFalse(cache.put(PLAYER, inFlight, entry(StatsProviderUtils.Provider.SHMEADO, null)));
        assertNull(cache.get(PLAYER));
    }

    private static PlayerDataCache.Entry entry(StatsProviderUtils.Provider provider, JsonObject guild) {
        JsonObject root = new JsonObject();
        root.add("player", new JsonObject());
        return new PlayerDataCache.Entry(root, provider, guild);
    }
}
