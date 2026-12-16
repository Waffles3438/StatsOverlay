package me.redth.statsoverlay.api;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class OfficialAPIUtilsTest {
    @Test
    public void hypixelIsUsedOnlyWithAnEnabledKey() {
        assertSame(StatsProviderUtils.Provider.HYPIXEL, OfficialAPIUtils.select(true, "key"));
        assertSame(StatsProviderUtils.Provider.URSA, OfficialAPIUtils.select(true, ""));
        assertSame(StatsProviderUtils.Provider.URSA, OfficialAPIUtils.select(true, "   "));
        assertSame(StatsProviderUtils.Provider.URSA, OfficialAPIUtils.select(false, "key"));
    }

    @Test
    public void guildAnswersUseTheSharedNormalizedShape() {
        assertEquals("{\"tag\":\"TAG\",\"tagColor\":\"GOLD\"}", ShmeadoAPIUtils.parsePlayerGuildResponse(
                "{\"success\":true,\"guild\":{\"name\":\"Guild\",\"tag\":\"TAG\",\"tagColor\":\"GOLD\"}}"));
        assertEquals("{}", ShmeadoAPIUtils.parsePlayerGuildResponse("{\"success\":true,\"guild\":null}"));
        assertEquals("", ShmeadoAPIUtils.parsePlayerGuildResponse("{\"success\":false}"));
    }
}
