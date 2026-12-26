package wander.riamap.client;

import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.client.render.MarkerIconRepository;
import wander.riamap.client.render.RiaMapWaypoint;
import wander.riamap.client.render.RiaWaypoint;
import wander.riamap.client.render.TileRepository;
import wander.riamap.config.RiaMapConfig;
import wander.riamap.config.WorldProfile;
import wander.riamap.dynmap.DynmapClient;
import wander.riamap.dynmap.DynmapConfiguration;
import wander.riamap.dynmap.DynmapMap;
import wander.riamap.dynmap.DynmapMarkerLayer;
import wander.riamap.dynmap.DynmapShape;
import wander.riamap.dynmap.DynmapWorld;
import wander.riamap.render.LayerSelection;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runtime state for one connected RIA world. */
public final class RiaRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger("ria-xaero-map/runtime");

    private final Minecraft client;
    private final RiaMapConfig config;
    private final WorldProfile profile;
    private final DynmapClient dynmap;
    private final ScheduledExecutorService scheduler;
    private final AtomicBoolean closed = new AtomicBoolean();

    private volatile DynmapWorld world;
    private volatile DynmapMap map;
    private volatile List<DynmapMarkerLayer> layers = List.of();
    private volatile List<DynmapClient.Player> players = List.of();
    private volatile TileRepository tiles;
    private volatile MarkerIconRepository icons;
    private volatile String error;
    private final Map<String, DynmapMarkerLayer> layerById = new HashMap<>();
    private final Map<String, RiaWaypoint> waypointCache = new HashMap<>();
    private final Map<RiaWaypoint, RiaMapWaypoint> mapWaypointCache = new HashMap<>();
    private volatile List<RiaWaypoint> waypointList = List.of();
    private boolean prefetchRunning;
    private String prefetchMapKey;
    private int prefetchTileX;
    private int prefetchTileY;
    private int prefetchMinX;
    private int prefetchMaxX;
    private int prefetchMinY;
    private int prefetchMaxY;

    public RiaRuntime(Minecraft client, RiaMapConfig config, WorldProfile profile, DynmapClient dynmap) {
        this.client = client;
        this.config = config;
        this.profile = profile;
        this.dynmap = dynmap;
        this.icons = new MarkerIconRepository(client, dynmap, profile);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ria-map-runtime");
            thread.setDaemon(true);
            return thread;
        });
    }

    public WorldProfile profile() {
        return profile;
    }

    public DynmapMap map() {
        return map;
    }

    public DynmapWorld world() {
        return world;
    }

    public List<DynmapMarkerLayer> layers() {
        return layers;
    }

    public List<DynmapClient.Player> players() {
        return players;
    }

    public TileRepository tiles() {
        return tiles;
    }

    public MarkerIconRepository icons() {
        return icons;
    }

    public String error() {
        return error;
    }

    public String mapSummary() {
        DynmapMap current = map;
        if (current == null) {
            return "等待卫星地图…";
        }
        return current.title() + " · " + current.pixelsPerBlock() + "→"
                + current.pixelsPerBlock(current.maxLevel()) + " px/块";
    }

    public void start() {
        scheduler.execute(this::refreshConfiguration);
        scheduler.scheduleWithFixedDelay(this::refreshMarkers,
                Math.max(5, config.markerRefreshSeconds), Math.max(10, config.markerRefreshSeconds),
                TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(this::refreshPlayers,
                2, Math.max(3, config.playerRefreshSeconds), TimeUnit.SECONDS);
        scheduler.scheduleWithFixedDelay(this::refreshConfiguration,
                Math.max(1, config.configRefreshMinutes), Math.max(1, config.configRefreshMinutes),
                TimeUnit.MINUTES);
        scheduler.scheduleWithFixedDelay(this::prefetchWholeMap,
                30, Math.max(10, config.tileRevalidateMinutes), TimeUnit.MINUTES);
    }

    private void refreshConfiguration() {
        if (closed.get()) {
            return;
        }
        dynmap.configuration(profile, config.configRefreshMinutes).whenComplete((configuration, failure) -> {
            if (closed.get()) {
                return;
            }
            if (failure != null) {
                error = "无法读取卫星地图配置：" + failure.getMessage();
                LOGGER.warn("Failed to load Dynmap configuration for {}", profile.id, failure);
                return;
            }
            applyConfiguration(configuration);
        });
    }

    private void applyConfiguration(DynmapConfiguration configuration) {
        DynmapWorld resolved = configuration.world(profile.dynmapWorld);
        if (resolved == null) {
            error = "卫星地图没有世界：" + profile.dynmapWorld;
            return;
        }
        DynmapMap resolvedMap = resolved.topDownMap(profile.flatMap);
        if (resolvedMap == null || !resolvedMap.isTopDown()) {
            error = "卫星地图没有可用的平面图层";
            return;
        }
        boolean changed = map == null || !map.name().equals(resolvedMap.name())
                || tiles == null;
        world = resolved;
        map = resolvedMap;
        error = null;
        if (changed) {
            LOGGER.info("RIA world '{}' satellite world='{}' map='{}' scale={} levels={}",
                    profile.id, resolved.name(), resolvedMap.name(), resolvedMap.pixelsPerBlock(),
                    resolvedMap.maxLevel());
            TileRepository previous = tiles;
            tiles = new TileRepository(client, dynmap, profile, resolvedMap, resolved.name(),
                    config.tileRevalidateMinutes);
            if (previous != null) {
                client.execute(previous::clear);
            }
            scheduler.execute(this::prefetchWholeMap);
        }
        refreshMarkers();
    }

    private void refreshMarkers() {
        if (closed.get() || world == null) {
            return;
        }
        dynmap.markers(profile, world.name(), config.markerRefreshSeconds).whenComplete((result, failure) -> {
            if (closed.get()) {
                return;
            }
            if (failure != null) {
                LOGGER.warn("RIA marker refresh failed", failure);
                return;
            }
            LOGGER.info("RIA marker JSON loaded: {} layers", result.size());
            layers = result;
            rebuildWaypoints(result);
            if (!result.isEmpty()) {
                LOGGER.info("RIA markers loaded: {} layers ({} points)", result.size(),
                        result.stream().mapToInt(DynmapMarkerLayer::pointCount).sum());
            }
        });
    }

    public void acceptOfflineMarkers(String json) {
        try {
            List<DynmapMarkerLayer> parsed = new wander.riamap.dynmap.DynmapMarkersParser().parse(json);
            layers = parsed;
            rebuildWaypoints(parsed);
            LOGGER.info("RIA offline markers loaded: {} layers", parsed.size());
        } catch (Throwable failure) {
            LOGGER.error("RIA offline marker parse failed", failure);
        }
    }

    private void refreshPlayers() {
        if (closed.get() || !config.playerMarkers || world == null) {
            return;
        }
        dynmap.players(profile, world.name()).whenComplete((result, failure) -> {
            if (!closed.get() && failure == null) {
                players = result;
            }
        });
    }

    /** Runs every client tick on the render thread. */
    public void tick() {
        icons.drainUploads(3);
        TileRepository currentTiles = tiles;
        if (currentTiles != null) {
            currentTiles.drainUploads(64);
        }
    }

    public void refreshNow() {
        if (closed.get()) {
            return;
        }
        refreshConfiguration();
        refreshMarkers();
    }

    /**
     * Warms the disk cache for the whole rendered map at the coarsest zoom. That makes the
     * full-map base layer appear instantly even for areas Xaero has never explored.
     */
    private void prefetchWholeMap() {
        if (closed.get() || !config.prefetchWholeMap) {
            return;
        }
        DynmapMap currentMap = map;
        DynmapWorld currentWorld = world;
        if (currentMap == null || currentWorld == null || prefetchRunning) {
            return;
        }
        if (client.gui.screen() != null) {
            scheduler.schedule(this::prefetchWholeMap, 5, TimeUnit.SECONDS);
            return;
        }
        int level = currentMap.maxLevel();
        double tileWorld = currentMap.tileWorldSize(level);
        if (!(tileWorld > 0)) {
            return;
        }
        String key = profile.id + "|" + currentMap.name() + "|" + level;
        if (!key.equals(prefetchMapKey)) {
            prefetchMapKey = key;
            double radius = worldBorderRadius();
            prefetchMinX = (int) Math.floor(-radius / tileWorld);
            prefetchMaxX = (int) Math.ceil(radius / tileWorld);
            prefetchMinY = prefetchMinX;
            prefetchMaxY = prefetchMaxX;
            prefetchTileX = prefetchMinX;
            prefetchTileY = prefetchMinY;
        }
        prefetchRunning = true;
        int levelForRun = level;
        scheduler.execute(() -> {
            int processed = 0;
            try {
                while (processed < 64 && !closed.get() && prefetchTileX <= prefetchMaxX) {
                    dynmap.tile(profile, currentMap, currentWorld.name(), levelForRun,
                            prefetchTileX, prefetchTileY, config.tileRevalidateMinutes, true)
                            .exceptionally(failure -> null);
                    processed++;
                    prefetchTileY++;
                    if (prefetchTileY > prefetchMaxY) {
                        prefetchTileY = prefetchMinY;
                        prefetchTileX++;
                    }
                }
            } finally {
                prefetchRunning = false;
            }
            if (!closed.get() && prefetchTileX <= prefetchMaxX) {
                scheduler.schedule(this::prefetchWholeMap, 2, TimeUnit.SECONDS);
            } else {
                LOGGER.info("RIA full-map prefetch finished");
            }
        });
    }

    private double worldBorderRadius() {
        double radius = Math.max(512, config.prefetchRadiusBlocks);
        for (DynmapMarkerLayer layer : layers) {
            for (DynmapShape shape : layer.shapes()) {
                if (shape instanceof DynmapShape.Circle circle) {
                    radius = Math.max(radius, Math.max(circle.xRadius(), circle.zRadius()));
                }
            }
        }
        return radius;
    }

    private void rebuildWaypoints(List<DynmapMarkerLayer> newLayers) {
        synchronized (waypointCache) {
            layerById.clear();
            for (DynmapMarkerLayer layer : newLayers) {
                layerById.put(layer.id(), layer);
            }
            List<RiaWaypoint> built = new ArrayList<>();
            for (DynmapMarkerLayer layer : newLayers) {
                for (DynmapShape shape : layer.shapes()) {
                    if (!(shape instanceof DynmapShape.Point point)) {
                        continue;
                    }
                    String key = layer.id() + "|" + point.id();
                    try {
                        RiaWaypoint waypoint = waypointCache.get(key);
                        if (waypoint == null) {
                            waypoint = new RiaWaypoint(point, layer.id(),
                                    RiaWaypoint.symbolFor(layer.id()), RiaWaypoint.colorFor(layer.id()));
                            waypointCache.put(key, waypoint);
                        } else {
                            waypoint.update(point);
                        }
                        built.add(waypoint);
                    } catch (Throwable failure) {
                        LOGGER.error("RIA waypoint build failed: layer={} id={} label={}",
                                layer.id(), point.id(), point.label(), failure);
                    }
                }
            }
            waypointList = List.copyOf(built);
            LOGGER.info("RIA waypoint rebuild: layers={} shapes->points={}", newLayers.size(), built.size());
        }
        client.execute(() -> {
            try {
                if (xaero.map.mods.SupportMods.xaeroMinimap != null) {
                    xaero.map.mods.SupportMods.xaeroMinimap.requestWaypointsRefresh();
                }
            } catch (Throwable ignored) {
            }
        });
    }

    /** Waypoints for the currently enabled layers. Called from the waypoint collector each frame. */
    public List<RiaMapWaypoint> visibleMapWaypoints() {
        List<RiaWaypoint> visible = visibleWaypoints();
        List<RiaMapWaypoint> result = new ArrayList<>(visible.size());
        for (RiaWaypoint waypoint : visible) {
            result.add(mapWaypointCache.computeIfAbsent(waypoint, RiaMapWaypoint::new));
        }
        return result;
    }

    private int lastLoggedVisible = -1;

    public List<RiaWaypoint> visibleWaypoints() {
        List<RiaWaypoint> all = waypointList;
        if (all.isEmpty()) {
            if (lastLoggedVisible != 0) {
                lastLoggedVisible = 0;
                LOGGER.info("RIA visible waypoints: 0 (markersEnabled={}, total={})",
                        config.markersEnabled, all.size());
            }
            return List.of();
        }
        List<RiaWaypoint> visible = new ArrayList<>(all.size());
        for (RiaWaypoint waypoint : all) {
            DynmapMarkerLayer layer = layerById.get(waypoint.layerId());
            if (layer != null && LayerSelection.isVisible(layer, config)) {
                visible.add(waypoint);
            }
        }
        return visible;
    }

    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }        scheduler.shutdownNow();
        TileRepository currentTiles = tiles;
        MarkerIconRepository currentIcons = icons;
        tiles = null;
        client.execute(() -> {
            if (currentTiles != null) {
                currentTiles.clear();
            }
            currentIcons.clear();
        });
    }
}
