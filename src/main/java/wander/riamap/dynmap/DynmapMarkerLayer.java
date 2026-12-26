package wander.riamap.dynmap;

import java.util.List;

/** One Dynmap marker set ("layer" in the UI). */
public record DynmapMarkerLayer(String id, String label, boolean hiddenByDefault, int priority,
                                List<DynmapShape> shapes) {
    public DynmapMarkerLayer {
        shapes = List.copyOf(shapes);
    }

    public int pointCount() {
        int count = 0;
        for (DynmapShape shape : shapes) {
            if (shape instanceof DynmapShape.Point) {
                count++;
            }
        }
        return count;
    }
}
