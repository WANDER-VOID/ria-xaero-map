package wander.riamap.dynmap;

/** A geometric element from a Dynmap marker set. */
public sealed interface DynmapShape permits DynmapShape.Point, DynmapShape.Line, DynmapShape.Area, DynmapShape.Circle {
    String id();

    String label();

    int minZoom();

    int maxZoom();

    /** A Dynmap point marker, usually rendered with an icon from {@code _markers_/}. */
    record Point(String id, String label, double x, double y, double z, String icon,
                 int iconWidth, int iconHeight, String description,
                 int minZoom, int maxZoom) implements DynmapShape {
    }

    record Line(String id, String label, double[] xs, double[] zs,
                int color, double weight, double opacity,
                int minZoom, int maxZoom) implements DynmapShape {
    }

    record Area(String id, String label, double[] xs, double[] zs,
                double yTop, double yBottom, int color, int fillColor,
                double opacity, double fillOpacity,
                int minZoom, int maxZoom) implements DynmapShape {
    }

    record Circle(String id, String label, double x, double z,
                  double xRadius, double zRadius, int color, int fillColor,
                  double opacity, double fillOpacity,
                  int minZoom, int maxZoom) implements DynmapShape {
    }
}
