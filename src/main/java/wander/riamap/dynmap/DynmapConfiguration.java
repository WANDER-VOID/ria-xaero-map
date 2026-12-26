package wander.riamap.dynmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;

/** Parsed {@code /up/configuration} response. */
public final class DynmapConfiguration {
    private final List<DynmapWorld> worlds;
    private final long updateRateMillis;

    private DynmapConfiguration(List<DynmapWorld> worlds, long updateRateMillis) {
        this.worlds = List.copyOf(worlds);
        this.updateRateMillis = updateRateMillis;
    }

    public List<DynmapWorld> worlds() {
        return worlds;
    }

    public long updateRateMillis() {
        return updateRateMillis;
    }

    public DynmapWorld world(String name) {
        if (name != null) {
            for (DynmapWorld world : worlds) {
                if (world.name().equalsIgnoreCase(name)) {
                    return world;
                }
            }
        }
        return worlds.isEmpty() ? null : worlds.get(0);
    }

    public static DynmapConfiguration parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        List<DynmapWorld> worlds = new ArrayList<>();
        JsonElement worldsElement = root.get("worlds");
        if (worldsElement != null && worldsElement.isJsonArray()) {
            JsonArray array = worldsElement.getAsJsonArray();
            for (JsonElement element : array) {
                if (element.isJsonObject()) {
                    worlds.add(DynmapWorld.parse(element.getAsJsonObject()));
                }
            }
        }
        if (worlds.isEmpty()) {
            throw new JsonParseException("Dynmap configuration contains no worlds");
        }
        long updateRate = root.has("updaterate") ? (long) root.get("updaterate").getAsDouble() : 3000L;
        return new DynmapConfiguration(worlds, Math.max(1000L, updateRate));
    }
}
