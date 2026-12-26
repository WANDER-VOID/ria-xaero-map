package wander.riamap.dynmap;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynmapMarkersParserTest {
    @Test
    void parsesRiaMarkerSets() throws IOException {
        String json = Files.readString(Path.of("src/test/resources/fixtures/zth-markers.json"),
                StandardCharsets.UTF_8);
        List<DynmapMarkerLayer> layers = new DynmapMarkersParser().parse(json);
        assertEquals(8, layers.size());

        DynmapMarkerLayer tori = layers.stream()
                .filter(layer -> layer.id().equals("Tori"))
                .findFirst().orElseThrow();
        assertEquals("共鸣地标", tori.label());
        assertEquals(288, tori.pointCount());
        assertTrue(!tori.hiddenByDefault());

        Optional<DynmapShape.Point> fengmanlou = tori.shapes().stream()
                .filter(shape -> shape instanceof DynmapShape.Point)
                .map(shape -> (DynmapShape.Point) shape)
                .filter(point -> point.label().equals("风满楼"))
                .findFirst();
        assertTrue(fengmanlou.isPresent());
        assertEquals(7941.0, fengmanlou.get().x());
        assertEquals(10824.0, fengmanlou.get().z());
        assertEquals("N1", fengmanlou.get().icon());

        DynmapMarkerLayer border = layers.stream()
                .filter(layer -> layer.id().equals("chunky.markerset"))
                .findFirst().orElseThrow();
        assertEquals(1, border.shapes().size());
        assertTrue(border.shapes().get(0) instanceof DynmapShape.Circle);
        assertEquals(15600.0, ((DynmapShape.Circle) border.shapes().get(0)).xRadius());
    }

    @Test
    void parsesColors() {
        assertEquals(0xFFFF0000, DynmapMarkersParser.parseColorString("#FF0000", 0));
        assertEquals(0xFF112233, DynmapMarkersParser.parseColorString("#FF112233", 0));
        assertEquals(0xFFFF0000, DynmapMarkersParser.parseColorString("rgb(255, 0, 0)", 0));
    }
}
