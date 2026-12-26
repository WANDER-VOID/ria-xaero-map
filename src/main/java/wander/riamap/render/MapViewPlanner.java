package wander.riamap.render;

import wander.riamap.config.RiaMapConfig;
import wander.riamap.dynmap.DynmapMap;
import wander.riamap.dynmap.DynmapMarkerLayer;
import wander.riamap.dynmap.DynmapShape;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Computes which Dynmap tiles/markers are visible for a {@link WorldView}. */
public final class MapViewPlanner {
    public record TilePlacement(int level, int tileX, int tileY,
                                double left, double top, double right, double bottom) {
    }

    public record MarkerPlacement(DynmapShape.Point point, double centerX, double centerY, int size) {
        public double left() {
            return centerX - size / 2.0;
        }

        public double top() {
            return centerY - size / 2.0;
        }

        public boolean contains(double x, double y) {
            double half = size / 2.0 + 2;
            return Math.abs(x - centerX) <= half && Math.abs(y - centerY) <= half;
        }
    }

    private MapViewPlanner() {
    }

    public static int chooseLevel(WorldView view, DynmapMap map, int maxTiles) {
        int level = map.levelForPixelsPerBlock(view.scale());
        while (level < map.maxLevel()) {
            long count = countTiles(view, map, level);
            if (count <= maxTiles) {
                return level;
            }
            level++;
        }
        return level;
    }

    public static List<TilePlacement> planTiles(WorldView view, DynmapMap map, int maxTiles) {
        int level = chooseLevel(view, map, maxTiles);
        return planTilesAtLevel(view, map, level, maxTiles);
    }

    public static List<TilePlacement> planTilesAtLevel(WorldView view, DynmapMap map, int level,
                                                       int maxTiles) {
        double tileWorld = map.tileWorldSize(level);
        if (!(tileWorld > 0)) {
            return List.of();
        }
        int tileXA = map.tileIndex(view.minWorldX(), level);
        int tileXB = map.tileIndex(view.maxWorldX(), level);
        int tileYA = map.tileIndexZ(view.minWorldZ(), level);
        int tileYB = map.tileIndexZ(view.maxWorldZ(), level);
        int minTileX = Math.min(tileXA, tileXB) - 1;
        int maxTileX = Math.max(tileXA, tileXB) + 1;
        int minTileY = Math.min(tileYA, tileYB) - 1;
        int maxTileY = Math.max(tileYA, tileYB) + 1;
        List<TilePlacement> tiles = new ArrayList<>();
        for (int tileX = minTileX; tileX <= maxTileX; tileX++) {
            for (int tileY = minTileY; tileY <= maxTileY; tileY++) {
                double left = view.screenX(map.tileMinX(tileX, level));
                double right = view.screenX(map.tileMaxX(tileX, level));
                double top = view.screenY(map.tileMinZ(tileY, level));
                double bottom = view.screenY(map.tileMaxZ(tileY, level));
                if (right < -64 || left > view.width() + 64 || bottom < -64 || top > view.height() + 64) {
                    continue;
                }
                tiles.add(new TilePlacement(level, tileX, tileY,
                        Math.min(left, right), Math.min(top, bottom),
                        Math.max(left, right), Math.max(top, bottom)));
            }
        }
        return tiles;
    }

    private static long countTiles(WorldView view, DynmapMap map, int level) {
        double tileWorld = map.tileWorldSize(level);
        if (!(tileWorld > 0)) {
            return Long.MAX_VALUE;
        }
        long width = (long) Math.ceil(view.width() / (tileWorld * view.scale())) + 3;
        long height = (long) Math.ceil(view.height() / (tileWorld * view.scale())) + 3;
        return Math.max(0, width) * Math.max(0, height);
    }

    public static List<MarkerPlacement> planMarkers(WorldView view, List<DynmapMarkerLayer> layers,
                                                     RiaMapConfig config, int maxMarkers) {
        List<MarkerPlacement> markers = new ArrayList<>();
        if (!config.markersEnabled || layers == null) {
            return markers;
        }
        for (DynmapMarkerLayer layer : layers) {
            if (!LayerSelection.isVisible(layer, config)) {
                continue;
            }
            for (DynmapShape shape : layer.shapes()) {
                if (!(shape instanceof DynmapShape.Point point)) {
                    continue;
                }
                if (!withinZoom(point, config)) {
                    continue;
                }
                double x = view.screenX(point.x());
                double y = view.screenY(point.z());
                if (x < -40 || y < -40 || x > view.width() + 40 || y > view.height() + 40) {
                    continue;
                }
                int size = Math.max(14, Math.min(26, point.iconWidth()));
                markers.add(new MarkerPlacement(point, x, y, size));
                if (markers.size() >= maxMarkers) {
                    return markers;
                }
            }
        }
        return markers;
    }

    private static boolean withinZoom(DynmapShape.Point point, RiaMapConfig config) {
        // Dynmap zoom thresholds are relative to its own zoom range; ignore them for now.
        return true;
    }

    public static MarkerPlacement hitTest(List<MarkerPlacement> markers, double x, double y) {
        MarkerPlacement best = null;
        double bestDistance = Double.MAX_VALUE;
        for (MarkerPlacement marker : markers) {
            if (!marker.contains(x, y)) {
                continue;
            }
            double dx = marker.centerX() - x;
            double dy = marker.centerY() - y;
            double distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = marker;
            }
        }
        return best;
    }

    public static boolean isVisible(DynmapShape.Point point, Set<String> visibleLayers) {
        return visibleLayers == null || visibleLayers.isEmpty();
    }
}
