package wander.riamap.dynmap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynmapMapTest {
    private static String fixture(String name) throws IOException {
        return Files.readString(Path.of("src/test/resources/fixtures", name), StandardCharsets.UTF_8);
    }

    @Test
    void parsesRiaFlatMapAndAddressesTiles() throws IOException {
        DynmapConfiguration configuration = DynmapConfiguration.parse(fixture("zth-configuration.json"));
        DynmapWorld world = configuration.world("world");
        assertNotNull(world);
        DynmapMap map = world.topDownMap("flat");
        assertNotNull(map);
        assertEquals("flat", map.name());
        assertTrue(map.isTopDown());
        assertEquals(4.0, map.pixelsPerBlock(), 1.0e-9);
        assertEquals(5, map.maxLevel());
        assertEquals("jpg", map.imageFormat());

        // 风满楼 is at x=7941 z=10824 on RIA's ZTH map.
        int tileX = map.tileIndex(7941, 0);
        int tileY = map.tileIndexZ(10824, 0);
        assertEquals(248, tileX);
        assertEquals(-339, tileY);
        assertEquals("flat/7_-11/248_-339.jpg", map.tileName(tileX, tileY, 0));

        int levelTwoX = map.tileIndex(7941, 2);
        int levelTwoY = map.tileIndexZ(10824, 2);
        assertEquals(62, levelTwoX);
        assertEquals(-84, levelTwoY);
        assertEquals("flat/7_-11/zz_248_-336.jpg", map.tileName(levelTwoX, levelTwoY, 2));

        assertEquals(128.0, map.tileWorldSize(2), 1.0e-9);
        assertEquals(32.0, map.tileWorldSize(0), 1.0e-9);
    }

    @Test
    void selectsResolutionLevelForScreenScale() throws IOException {
        DynmapConfiguration configuration = DynmapConfiguration.parse(fixture("zth-configuration.json"));
        DynmapMap map = configuration.world("world").topDownMap("flat");
        assertEquals(0, map.levelForPixelsPerBlock(8.0));
        assertEquals(2, map.levelForPixelsPerBlock(1.0));
        assertEquals(3, map.levelForPixelsPerBlock(0.5));
        assertEquals(5, map.levelForPixelsPerBlock(0.1));
    }

    @Test
    void tileBoundsAreOrderedForNegativeZAxis() throws IOException {
        DynmapConfiguration configuration = DynmapConfiguration.parse(fixture("zth-configuration.json"));
        DynmapMap map = configuration.world("world").topDownMap("flat");
        double minX = map.tileMinX(248, 0);
        double maxX = map.tileMaxX(248, 0);
        double minZ = map.tileMinZ(-339, 0);
        double maxZ = map.tileMaxZ(-339, 0);
        assertTrue(minX < maxX);
        assertTrue(minZ < maxZ);
        assertEquals(7941, (minX + maxX) / 2, 16.0);
        assertEquals(10824, (minZ + maxZ) / 2, 16.0);
    }
}
