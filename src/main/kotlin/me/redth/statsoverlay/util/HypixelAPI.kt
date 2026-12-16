package me.redth.statsoverlay.util

import com.google.gson.Gson
import com.google.gson.JsonObject
import me.redth.statsoverlay.api.OfficialAPIUtils
import me.redth.statsoverlay.api.StatsProviderUtils
import org.apache.logging.log4j.LogManager
import java.util.*


/** The overlay's stats: the shared player cache, filled from the official API (Hypixel with a key, otherwise Ursa Minor). */
object HypixelAPI {
    private val gson = Gson()
    private val logger = LogManager.getLogger("StatsOverlay")

    fun clearCache() {
        PlayerDataCache.INSTANCE.clear()
    }

    fun getStatsOrCached(uuid: UUID): PlayerResponse? {
        val json = getPlayerJson(uuid) ?: return null
        return runCatching {
            gson.fromJson(json, PlayerResponse::class.java)
        }.onFailure { exception ->
            exception.printStackTrace()
        }.getOrNull()
    }

    // Under the player's lock, so a /bw or /d lookup of the same player waits for this
    // request and reuses it instead of sending its own (and the other way round).
    private fun getPlayerJson(uuid: UUID): JsonObject? {
        var result: JsonObject? = null
        StatsProviderUtils.withPlayerLock(PlayerDataCache.lockKey(uuid)) {
            val cached = PlayerDataCache.INSTANCE.get(uuid)
            if (cached != null) {
                result = cached.player()
                return@withPlayerLock
            }
            val generation = StatsProviderUtils.captureCacheGeneration()
            val provider = OfficialAPIUtils.selectedProvider()
            val json = OfficialAPIUtils.fetchPlayer(provider, uuid) ?: return@withPlayerLock
            logger.info("Overlay player data for {} came from {}.", uuid, provider)
            PlayerDataCache.INSTANCE.put(uuid, generation, PlayerDataCache.Entry(json, provider, null))
            result = json
        }
        return result
    }
}
