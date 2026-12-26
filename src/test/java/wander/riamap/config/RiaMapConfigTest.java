package wander.riamap.config;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RiaMapConfigTest {
    @Test
    void routesServersAndDimensionsToSatelliteWorlds() {
        RiaMapConfig config = RiaMapConfig.defaults();
        assertEquals("zth", config.resolveWorld("mc.ria.red:25565", "minecraft:overworld")
                .orElseThrow().id);
        assertEquals("naraku", config.resolveWorld("mc.ria.red:25565", "ria:naraku")
                .orElseThrow().id);
        assertEquals("houtu", config.resolveWorld("mc.ria.red:25565", "ria:houtu")
                .orElseThrow().id);
        assertEquals("naraku", config.resolveWorld("naraku.ria.red:25565", "minecraft:overworld")
                .orElseThrow().id);
    }

    @Test
    void manualWorldOverrideWins() {
        RiaMapConfig config = RiaMapConfig.defaults();
        config.activeWorld = "houtu";
        assertEquals("houtu", config.resolveWorld("mc.ria.red", "minecraft:overworld")
                .orElseThrow().id);
    }

    @Test
    void sanitizeClampsAndRepairs() {
        RiaMapConfig config = RiaMapConfig.defaults();
        config.tileCacheMiB = -5;
        config.markerRefreshSeconds = 0;
        config.worlds = List.of();
        config.activeWorld = "";
        config.sanitize();
        assertEquals(4096, config.tileCacheMiB);
        assertEquals(10, config.markerRefreshSeconds);
        assertEquals(4, config.worlds.size());
        assertEquals("auto", config.activeWorld);
        assertTrue(config.worlds.stream().anyMatch(profile -> profile.fallback));
    }

    @Test
    void globMatching() {
        WorldProfile profile = new WorldProfile("x", "X", "_x", "world",
                List.of("*.ria.red"), List.of("*naraku*"), false);
        assertTrue(profile.matchesServer("mc.ria.red:25565"));
        assertTrue(profile.matchesDimension("ria:naraku_overworld"));
        assertFalse(profile.matchesDimension("minecraft:overworld"));
    }
}
