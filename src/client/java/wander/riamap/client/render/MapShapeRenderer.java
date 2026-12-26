package wander.riamap.client.render;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import wander.riamap.config.RiaMapConfig;
import wander.riamap.dynmap.DynmapMarkerLayer;
import wander.riamap.dynmap.DynmapShape;
import wander.riamap.render.LayerSelection;
import wander.riamap.render.WorldView;

import java.util.ArrayList;
import java.util.List;

/** Draws Dynmap circles/lines/areas (e.g. the world border) as a GUI overlay. */
public final class MapShapeRenderer {
    private MapShapeRenderer() {
    }

    public static void render(GuiGraphicsExtractor graphics, WorldView view,
                              List<DynmapMarkerLayer> layers, RiaMapConfig config) {
        if (layers == null || layers.isEmpty()) {
            return;
        }
        // Shapes are only useful on zoomed-out views; drawing them while zoomed in is the
        // expensive case (a huge world-border arc) and caused render-thread stalls.
        if (view.scale() > 0.5) {
            return;
        }
        for (DynmapMarkerLayer layer : layers) {
            if (!LayerSelection.isVisible(layer, config)) {
                continue;
            }
            for (DynmapShape shape : layer.shapes()) {
                if (shape instanceof DynmapShape.Circle circle) {
                    drawCircle(graphics, view, circle);
                } else if (shape instanceof DynmapShape.Line line) {
                    drawLine(graphics, view, line);
                } else if (shape instanceof DynmapShape.Area area) {
                    drawArea(graphics, view, area);
                }
            }
        }
    }

    private static void drawCircle(GuiGraphicsExtractor graphics, WorldView view,
                                   DynmapShape.Circle circle) {
        int color = withAlpha(circle.color(), circle.opacity());
        int points = 48;
        double previousX = 0;
        double previousY = 0;
        for (int i = 0; i <= points; i++) {
            double angle = Math.PI * 2.0 * i / points;
            double x = view.screenX(circle.x() + Math.cos(angle) * circle.xRadius());
            double y = view.screenY(circle.z() + Math.sin(angle) * circle.zRadius());
            if (i > 0) {
                line(graphics, view, previousX, previousY, x, y, color);
            }
            previousX = x;
            previousY = y;
        }
    }

    private static void drawLine(GuiGraphicsExtractor graphics, WorldView view, DynmapShape.Line line) {
        int color = withAlpha(line.color(), line.opacity());
        double[] xs = line.xs();
        double[] zs = line.zs();
        for (int i = 1; i < xs.length; i++) {
            line(graphics, view, view.screenX(xs[i - 1]), view.screenY(zs[i - 1]),
                    view.screenX(xs[i]), view.screenY(zs[i]), color);
        }
    }

    private static void drawArea(GuiGraphicsExtractor graphics, WorldView view, DynmapShape.Area area) {
        int outline = withAlpha(area.color(), area.opacity());
        int fill = withAlpha(area.fillColor(), area.fillOpacity());
        double[] xs = area.xs();
        double[] zs = area.zs();
        if (xs.length < 3 || xs.length != zs.length) {
            return;
        }
        double[] screenX = new double[xs.length];
        double[] screenZ = new double[zs.length];
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < xs.length; i++) {
            screenX[i] = view.screenX(xs[i]);
            screenZ[i] = view.screenY(zs[i]);
            minY = Math.min(minY, screenZ[i]);
            maxY = Math.max(maxY, screenZ[i]);
        }
        // Simple scanline fill; enough for display-only territory overlays.
        int startY = Math.max(-1, (int) Math.floor(minY));
        int endY = Math.min(view.height() + 1, (int) Math.ceil(maxY));
        if (endY - startY <= 800) {
            List<Double> intersections = new ArrayList<>();
            for (int y = startY; y < endY; y++) {
                intersections.clear();
                for (int i = 0, j = xs.length - 1; i < xs.length; j = i++) {
                    double yi = screenZ[i];
                    double yj = screenZ[j];
                    if ((yi > y) != (yj > y)) {
                        double t = (y - yi) / (yj - yi);
                        intersections.add(screenX[i] + t * (screenX[j] - screenX[i]));
                    }
                }
                intersections.sort(Double::compareTo);
                for (int i = 0; i + 1 < intersections.size(); i += 2) {
                    int x0 = (int) Math.floor(intersections.get(i));
                    int x1 = (int) Math.ceil(intersections.get(i + 1));
                    if (x1 > x0) {
                        graphics.fill(x0, y, x1, y + 1, fill);
                    }
                }
            }
        }
        for (int i = 0, j = xs.length - 1; i < xs.length; j = i++) {
            line(graphics, view, screenX[j], screenZ[j], screenX[i], screenZ[i], outline);
        }
    }

    private static void line(GuiGraphicsExtractor graphics, WorldView view,
                             double x0, double y0, double x1, double y1, int color) {
        int ix0 = (int) Math.round(x0);
        int iy0 = (int) Math.round(y0);
        int ix1 = (int) Math.round(x1);
        int iy1 = (int) Math.round(y1);
        if ((ix0 < 0 && ix1 < 0) || (ix0 > view.width() && ix1 > view.width())
                || (iy0 < 0 && iy1 < 0) || (iy0 > view.height() && iy1 > view.height())) {
            return;
        }
        int[] clipped = clip(ix0, iy0, ix1, iy1, 0, 0, view.width(), view.height());
        if (clipped == null) {
            return;
        }
        ix0 = clipped[0];
        iy0 = clipped[1];
        ix1 = clipped[2];
        iy1 = clipped[3];
        int dx = Math.abs(ix1 - ix0);
        int dy = Math.abs(iy1 - iy0);
        int steps = Math.max(dx, dy);
        if (steps > 300) {
            steps = 300;
        }
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : (double) i / steps;
            int x = (int) Math.round(ix0 + (ix1 - ix0) * t);
            int y = (int) Math.round(iy0 + (iy1 - iy0) * t);
            graphics.fill(x, y, x + 1, y + 1, color);
        }
    }

    private static int[] clip(int x0, int y0, int x1, int y1, int minX, int minY, int maxX, int maxY) {
        double dx = x1 - x0;
        double dy = y1 - y0;
        double[] range = {0.0, 1.0};
        if (!clipTest(-dx, x0 - minX, range) || !clipTest(dx, maxX - x0, range)
                || !clipTest(-dy, y0 - minY, range) || !clipTest(dy, maxY - y0, range)) {
            return null;
        }
        return new int[]{
                (int) Math.round(x0 + range[0] * dx),
                (int) Math.round(y0 + range[0] * dy),
                (int) Math.round(x0 + range[1] * dx),
                (int) Math.round(y0 + range[1] * dy)
        };
    }

    private static boolean clipTest(double p, double q, double[] range) {
        if (p == 0) {
            return q >= 0;
        }
        double r = q / p;
        if (p < 0) {
            if (r > range[1]) {
                return false;
            }
            if (r > range[0]) {
                range[0] = r;
            }
        } else {
            if (r < range[0]) {
                return false;
            }
            if (r < range[1]) {
                range[1] = r;
            }
        }
        return true;
    }

    private static int withAlpha(int color, double opacity) {
        int alpha = (int) Math.round(Math.max(0, Math.min(1, opacity)) * ((color >>> 24) & 0xFF));
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
