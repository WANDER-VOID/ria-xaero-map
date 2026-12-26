package wander.riamap.render;

import wander.riamap.config.RiaMapConfig;
import wander.riamap.dynmap.DynmapMarkerLayer;

import java.util.HashSet;
import java.util.Set;

/** Resolves the effective visibility of Dynmap marker layers from the user config. */
public final class LayerSelection {
    private LayerSelection() {
    }

    public static boolean isVisible(DynmapMarkerLayer layer, RiaMapConfig config) {
        Set<String> hidden = config.hiddenLayers == null ? Set.of() : config.hiddenLayers;
        Set<String> visible = config.visibleLayers == null ? Set.of() : config.visibleLayers;
        if (hidden.contains(layer.id())) {
            return false;
        }
        if (visible.contains(layer.id())) {
            return true;
        }
        return !layer.hiddenByDefault();
    }

    public static void toggle(RiaMapConfig config, DynmapMarkerLayer layer) {
        if (config.hiddenLayers == null) {
            config.hiddenLayers = new HashSet<>();
        }
        if (config.visibleLayers == null) {
            config.visibleLayers = new HashSet<>();
        }
        if (isVisible(layer, config)) {
            config.visibleLayers.remove(layer.id());
            config.hiddenLayers.add(layer.id());
        } else {
            config.hiddenLayers.remove(layer.id());
            config.visibleLayers.add(layer.id());
        }
    }
}
