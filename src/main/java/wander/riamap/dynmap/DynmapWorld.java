package wander.riamap.dynmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** One Dynmap world entry (RIA: a single world named {@code world} per satellite path). */
public final class DynmapWorld {
    private final String name;
    private final String title;
    private final int seaLevel;
    private final List<DynmapMap> maps;

    private DynmapWorld(String name, String title, int seaLevel, List<DynmapMap> maps) {
        this.name = name;
        this.title = title;
        this.seaLevel = seaLevel;
        this.maps = List.copyOf(maps);
    }

    public String name() {
        return name;
    }

    public String title() {
        return title;
    }

    public int seaLevel() {
        return seaLevel;
    }

    public List<DynmapMap> maps() {
        return maps;
    }

    public DynmapMap map(String name) {
        if (name != null) {
            for (DynmapMap map : maps) {
                if (map.name().equalsIgnoreCase(name)) {
                    return map;
                }
            }
        }
        return null;
    }

    /** Best top-down map, preferring the configured {@code preferredName}, then "flat". */
    public DynmapMap topDownMap(String preferredName) {
        DynmapMap preferred = map(preferredName);
        if (preferred != null && preferred.isTopDown()) {
            return preferred;
        }
        DynmapMap flat = map("flat");
        if (flat != null && flat.isTopDown()) {
            return flat;
        }
        for (DynmapMap map : maps) {
            if (map.isTopDown()) {
                return map;
            }
        }
        return preferred != null ? preferred : (maps.isEmpty() ? null : maps.get(0));
    }

    static DynmapWorld parse(JsonObject object) {
        String name = string(object, "name", "world");
        String title = string(object, "title", name);
        int seaLevel = object.has("sealevel") ? object.get("sealevel").getAsInt() : 63;
        List<DynmapMap> maps = new ArrayList<>();
        JsonElement mapsElement = object.get("maps");
        if (mapsElement != null && mapsElement.isJsonArray()) {
            JsonArray array = mapsElement.getAsJsonArray();
            for (JsonElement element : array) {
                if (element.isJsonObject()) {
                    maps.add(parseMap(element.getAsJsonObject()));
                }
            }
        }
        return new DynmapWorld(name, title, seaLevel, maps);
    }

    private static DynmapMap parseMap(JsonObject object) {
        String name = string(object, "name", "map");
        String prefix = string(object, "prefix", "");
        String title = string(object, "title", name);
        String format = string(object, "image-format", "png");
        int tileScale = object.has("tilescale") ? object.get("tilescale").getAsInt() : 0;
        double scale = object.has("scale") ? object.get("scale").getAsDouble() : 1.0;
        int zoomOut = object.has("mapzoomout") ? object.get("mapzoomout").getAsInt() : 1;
        int zoomIn = object.has("mapzoomin") ? object.get("mapzoomin").getAsInt() : 0;
        double[] matrix = new double[9];
        JsonElement matrixElement = object.get("worldtomap");
        if (matrixElement != null && matrixElement.isJsonArray()) {
            JsonArray array = matrixElement.getAsJsonArray();
            for (int i = 0; i < Math.min(9, array.size()); i++) {
                matrix[i] = array.get(i).getAsDouble();
            }
        }
        return new DynmapMap(name, prefix, title, format, tileScale, scale, zoomOut, zoomIn, matrix);
    }

    private static String string(JsonObject object, String key, String fallback) {
        if (object.has(key) && !object.get(key).isJsonNull()) {
            return object.get(key).getAsString();
        }
        return fallback;
    }
}
