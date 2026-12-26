package wander.riamap.dynmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Parses RIA's {@code tiles/_markers_/marker_{world}.json}. */
public final class DynmapMarkersParser {

    public List<DynmapMarkerLayer> parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonElement setsElement = root.get("sets");
        if (setsElement == null || !setsElement.isJsonObject()) {
            return List.of();
        }
        List<DynmapMarkerLayer> layers = new ArrayList<>();
        for (var entry : setsElement.getAsJsonObject().entrySet()) {
            if (!entry.getValue().isJsonObject()) {
                continue;
            }
            JsonObject set = entry.getValue().getAsJsonObject();
            String id = entry.getKey();
            String label = string(set, "label", id);
            boolean hidden = bool(set, "hide", false);
            int priority = integer(set, "layerprio", 0);
            List<DynmapShape> shapes = new ArrayList<>();

            JsonObject markers = object(set, "markers");
            if (markers != null) {
                for (var markerEntry : markers.entrySet()) {
                    if (!markerEntry.getValue().isJsonObject()) {
                        continue;
                    }
                    DynmapShape.Point point = parsePoint(markerEntry.getKey(), markerEntry.getValue().getAsJsonObject());
                    if (point != null) {
                        shapes.add(point);
                    }
                }
            }

            JsonObject lines = object(set, "lines");
            if (lines != null) {
                for (var lineEntry : lines.entrySet()) {
                    if (!lineEntry.getValue().isJsonObject()) {
                        continue;
                    }
                    DynmapShape.Line line = parseLine(lineEntry.getKey(), lineEntry.getValue().getAsJsonObject());
                    if (line != null) {
                        shapes.add(line);
                    }
                }
            }

            JsonObject areas = object(set, "areas");
            if (areas != null) {
                for (var areaEntry : areas.entrySet()) {
                    if (!areaEntry.getValue().isJsonObject()) {
                        continue;
                    }
                    DynmapShape.Area area = parseArea(areaEntry.getKey(), areaEntry.getValue().getAsJsonObject());
                    if (area != null) {
                        shapes.add(area);
                    }
                }
            }

            JsonObject circles = object(set, "circles");
            if (circles != null) {
                for (var circleEntry : circles.entrySet()) {
                    if (!circleEntry.getValue().isJsonObject()) {
                        continue;
                    }
                    DynmapShape.Circle circle = parseCircle(circleEntry.getKey(), circleEntry.getValue().getAsJsonObject());
                    if (circle != null) {
                        shapes.add(circle);
                    }
                }
            }

            if (!shapes.isEmpty()) {
                layers.add(new DynmapMarkerLayer(id, label, hidden, priority, shapes));
            }
        }
        layers.sort((a, b) -> Integer.compare(b.priority(), a.priority()));
        return List.copyOf(layers);
    }

    private DynmapShape.Point parsePoint(String id, JsonObject object) {
        String label = string(object, "label", "");
        if (label.isBlank()) {
            label = string(object, "name", id);
        }
        double x = number(object, "x", Double.NaN);
        double z = number(object, "z", Double.NaN);
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return null;
        }
        double y = number(object, "y", 64);
        String icon = sanitizeIcon(string(object, "icon", "default"));
        int width = 16;
        int height = 16;
        String dim = string(object, "dim", "");
        int separator = dim.toLowerCase(Locale.ROOT).indexOf('x');
        if (separator > 0) {
            try {
                width = Integer.parseInt(dim.substring(0, separator).trim());
                height = Integer.parseInt(dim.substring(separator + 1).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        String description = object.has("desc") && !object.get("desc").isJsonNull()
                ? object.get("desc").getAsString() : "";
        return new DynmapShape.Point(id, label, x, y, z, icon,
                Math.max(1, Math.min(256, width)), Math.max(1, Math.min(256, height)),
                description, integer(object, "minzoom", -1), integer(object, "maxzoom", -1));
    }

    private DynmapShape.Line parseLine(String id, JsonObject object) {
        double[] xs = doubleArray(object, "x");
        double[] zs = doubleArray(object, "z");
        if (xs.length < 2 || xs.length != zs.length) {
            return null;
        }
        return new DynmapShape.Line(id, string(object, "label", ""), xs, zs,
                color(object, "color", 0xFFFF0000), number(object, "weight", 2.0),
                clamp01(number(object, "opacity", 1.0)),
                integer(object, "minzoom", -1), integer(object, "maxzoom", -1));
    }

    private DynmapShape.Area parseArea(String id, JsonObject object) {
        double[] xs = doubleArray(object, "x");
        double[] zs = doubleArray(object, "z");
        if (xs.length < 3 || xs.length != zs.length) {
            return null;
        }
        return new DynmapShape.Area(id, string(object, "label", ""), xs, zs,
                number(object, "ytop", 0), number(object, "ybottom", 0),
                color(object, "color", 0xFF000000), color(object, "fillcolor", 0x22000000),
                clamp01(number(object, "opacity", 1.0)), clamp01(number(object, "fillopacity", 0.35)),
                integer(object, "minzoom", -1), integer(object, "maxzoom", -1));
    }

    private DynmapShape.Circle parseCircle(String id, JsonObject object) {
        double x = number(object, "x", Double.NaN);
        double z = number(object, "z", Double.NaN);
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return null;
        }
        return new DynmapShape.Circle(id, string(object, "label", ""), x, z,
                Math.max(0.5, number(object, "xr", number(object, "xradius", 1))),
                Math.max(0.5, number(object, "zr", number(object, "zradius", 1))),
                color(object, "color", 0xFFFF0000), color(object, "fillcolor", 0x22FF0000),
                clamp01(number(object, "opacity", 1.0)), clamp01(number(object, "fillopacity", 0.2)),
                integer(object, "minzoom", -1), integer(object, "maxzoom", -1));
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private static String string(JsonObject object, String key, String fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsString();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static double number(JsonObject object, String key, double fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsDouble();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static int integer(JsonObject object, String key, int fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsInt();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static boolean bool(JsonObject object, String key, boolean fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            return element.getAsBoolean();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private static double[] doubleArray(JsonObject object, String key) {
        JsonElement element = object.get(key);
        if (element == null || !element.isJsonArray()) {
            return new double[0];
        }
        JsonArray array = element.getAsJsonArray();
        double[] values = new double[array.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = array.get(i).getAsDouble();
        }
        return values;
    }

    private static int color(JsonObject object, String key, int fallback) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        try {
            if (element.getAsJsonPrimitive().isString()) {
                return parseColorString(element.getAsString(), fallback);
            }
            int value = element.getAsInt();
            if ((value & 0xFF000000) == 0) {
                value |= 0xFF000000;
            }
            return value;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    /** Parses {@code #RRGGBB}, {@code #AARRGGBB} and {@code rgb(...)} style colors. */
    public static int parseColorString(String text, int fallback) {
        if (text == null) {
            return fallback;
        }
        String value = text.trim();
        if (value.startsWith("rgb")) {
            int open = value.indexOf('(');
            int close = value.lastIndexOf(')');
            if (open >= 0 && close > open) {
                String[] parts = value.substring(open + 1, close).split(",");
                if (parts.length >= 3) {
                    try {
                        int r = clamp255(Integer.parseInt(parts[0].trim()));
                        int g = clamp255(Integer.parseInt(parts[1].trim()));
                        int b = clamp255(Integer.parseInt(parts[2].trim()));
                        int a = parts.length >= 4
                                ? (int) Math.round(Double.parseDouble(parts[3].trim()) * 255) : 255;
                        return (clamp255(a) << 24) | (r << 16) | (g << 8) | b;
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            return fallback;
        }
        if (value.startsWith("#")) {
            value = value.substring(1);
        }
        try {
            long parsed = Long.parseLong(value, 16);
            if (value.length() == 6) {
                parsed |= 0xFF000000L;
            } else if (value.length() == 8) {
                // #AARRGGBB as used by Dynmap/LiveAtlas
            } else if (value.length() == 3) {
                int r = (int) ((parsed >> 8) & 0xF) * 17;
                int g = (int) ((parsed >> 4) & 0xF) * 17;
                int b = (int) (parsed & 0xF) * 17;
                parsed = 0xFF000000L | (r << 16) | (g << 8) | b;
            } else {
                return fallback;
            }
            return (int) parsed;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static int clamp255(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private static double clamp01(double value) {
        return Math.max(0, Math.min(1, value));
    }

    private static String sanitizeIcon(String icon) {
        if (icon == null || icon.isBlank()) {
            return "default";
        }
        StringBuilder safe = new StringBuilder(icon.length());
        for (int i = 0; i < icon.length(); i++) {
            char c = icon.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == '/') {
                safe.append(c);
            }
        }
        String value = safe.toString();
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        while (value.contains("..")) {
            value = value.replace("..", ".");
        }
        return value.isBlank() ? "default" : value;
    }
}
