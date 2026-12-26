package wander.riamap.client.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Tiny, unified 16x16 line icons drawn with GUI rectangles. Transparent background, one-pixel
 * outline style, so they stay readable at any GUI scale without loading external textures.
 */
public final class LayerIconPainter {
    public static final int SIZE = 16;
    private static final int ACCENT = 0xFFC0504D;

    private LayerIconPainter() {
    }

    public static String iconForLayer(String id, String label) {
        return switch (id) {
            case "chunky.markerset" -> "border";
            case "Tori" -> "tori";
            case "monthly_builds" -> "build";
            case "SRailTranits", "RailTranits" -> "rail";
            case "SRailTransitsStations", "TransferTransitsStations" -> "station";
            case "RailTransitsStations" -> "private_station";
            case "markers" -> "markers";
            default -> {
                if (label != null && (label.contains("地标") || label.contains("鸟居"))) {
                    yield "tori";
                }
                if (label != null && (label.contains("铁") || label.contains("线"))) {
                    yield "rail";
                }
                yield "dot";
            }
        };
    }

    public static void draw(GuiGraphicsExtractor graphics, String icon, int x, int y, int color) {
        int frame = color;
        int dim = withAlpha(frame, 0.55f);
        switch (icon) {
            case "map" -> map(graphics, x, y, frame);
            case "minimap" -> minimap(graphics, x, y, frame);
            case "markers" -> marker(graphics, x, y, frame);
            case "border" -> border(graphics, x, y, frame, dim);
            case "tori" -> tori(graphics, x, y, frame, dim);
            case "build" -> build(graphics, x, y, frame);
            case "rail" -> rail(graphics, x, y, frame, dim);
            case "station" -> station(graphics, x, y, frame, dim, false);
            case "private_station" -> station(graphics, x, y, frame, dim, true);
            case "dot" -> dot(graphics, x + 5, y + 5, 6, frame);
            default -> border(graphics, x, y, frame, dim);
        }
    }

    private static void map(GuiGraphicsExtractor g, int x, int y, int c) {
        frame(g, x, y, 16, 16, c);
        g.fill(x + 5, y + 1, x + 6, y + 15, c);
        g.fill(x + 10, y + 1, x + 11, y + 15, c);
        g.fill(x + 1, y + 5, x + 15, y + 6, c);
        g.fill(x + 1, y + 10, x + 15, y + 11, c);
        g.fill(x + 7, y + 7, x + 9, y + 9, ACCENT);
    }

    private static void minimap(GuiGraphicsExtractor g, int x, int y, int c) {
        frame(g, x + 2, y + 2, 12, 12, c);
        g.fill(x + 5, y + 5, x + 8, y + 8, withAlpha(c, 0.4f));
        g.fill(x + 9, y + 9, x + 12, y + 12, ACCENT);
    }

    private static void marker(GuiGraphicsExtractor g, int x, int y, int c) {
        dot(g, x + 4, y + 2, 8, c);
        g.fill(x + 7, y + 9, x + 9, y + 13, c);
        g.fill(x + 6, y + 12, x + 10, y + 13, c);
        g.fill(x + 7, y + 13, x + 9, y + 14, c);
        g.fill(x + 6, y + 4, x + 8, y + 6, ACCENT);
    }

    private static void border(GuiGraphicsExtractor g, int x, int y, int c, int dim) {
        for (int i = 1; i < 15; i += 3) {
            g.fill(x + i, y + 1, x + i + 2, y + 2, c);
            g.fill(x + i, y + 14, x + i + 2, y + 15, c);
            g.fill(x + 1, y + i, x + 2, y + i + 2, c);
            g.fill(x + 14, y + i, x + 15, y + i + 2, c);
        }
        g.fill(x + 4, y + 4, x + 5, y + 5, dim);
        g.fill(x + 11, y + 11, x + 12, y + 12, dim);
    }

    private static void tori(GuiGraphicsExtractor g, int x, int y, int c, int dim) {
        g.fill(x + 2, y + 2, x + 14, y + 3, c);
        g.fill(x + 3, y + 5, x + 13, y + 6, c);
        g.fill(x + 4, y + 6, x + 5, y + 14, c);
        g.fill(x + 11, y + 6, x + 12, y + 14, c);
        g.fill(x + 1, y + 3, x + 2, y + 5, dim);
        g.fill(x + 14, y + 3, x + 15, y + 5, dim);
        g.fill(x + 7, y + 3, x + 9, y + 5, ACCENT);
    }

    private static void build(GuiGraphicsExtractor g, int x, int y, int c) {
        g.fill(x + 7, y + 1, x + 9, y + 4, c);
        g.fill(x + 4, y + 4, x + 12, y + 6, c);
        g.fill(x + 2, y + 8, x + 14, y + 9, c);
        frame(g, x + 3, y + 9, 10, 6, c);
        g.fill(x + 5, y + 11, x + 7, y + 15, withAlpha(c, 0.4f));
        g.fill(x + 9, y + 11, x + 11, y + 15, withAlpha(c, 0.4f));
    }

    private static void rail(GuiGraphicsExtractor g, int x, int y, int c, int dim) {
        g.fill(x + 4, y + 1, x + 5, y + 15, c);
        g.fill(x + 11, y + 1, x + 12, y + 15, c);
        for (int i = 2; i < 15; i += 3) {
            g.fill(x + 4, y + i, x + 12, y + i + 1, dim);
        }
    }

    private static void station(GuiGraphicsExtractor g, int x, int y, int c, int dim, boolean diagonal) {
        frame(g, x + 2, y + 4, 12, 9, c);
        g.fill(x + 6, y + 7, x + 10, y + 10, ACCENT);
        g.fill(x + 7, y + 2, x + 9, y + 4, c);
        if (diagonal) {
            line(g, x + 2, y + 13, x + 13, y + 2, dim);
        }
    }

    private static void dot(GuiGraphicsExtractor g, int x, int y, int size, int c) {
        int radius = size / 2;
        for (int dy = -radius; dy <= radius; dy++) {
            int half = (int) Math.sqrt(Math.max(0, radius * radius - dy * dy));
            g.fill(x + radius - half, y + radius + dy, x + radius + half + 1, y + radius + dy + 1, c);
        }
    }

    private static void frame(GuiGraphicsExtractor g, int x, int y, int width, int height, int c) {
        g.fill(x, y, x + width, y + 1, c);
        g.fill(x, y + height - 1, x + width, y + height, c);
        g.fill(x, y, x + 1, y + height, c);
        g.fill(x + width - 1, y, x + width, y + height, c);
    }

    private static void line(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int c) {
        int steps = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= steps; i++) {
            double t = steps == 0 ? 0 : (double) i / steps;
            int x = (int) Math.round(x0 + (x1 - x0) * t);
            int y = (int) Math.round(y0 + (y1 - y0) * t);
            g.fill(x, y, x + 1, y + 1, c);
        }
    }

    private static int withAlpha(int color, float factor) {
        int alpha = Math.max(0, Math.min(255, (int) (((color >>> 24) & 0xFF) * factor)));
        return (alpha << 24) | (color & 0x00FFFFFF);
    }
}
