package wander.riamap.dynmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import wander.riamap.cache.DiskCache;
import wander.riamap.config.WorldProfile;
import wander.riamap.network.HttpFetcher;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Downloads and caches the RIA satellite Dynmap data (configuration, marker sets, tiles, icons,
 * player positions). All methods are async; parsing happens off the render thread.
 */
public final class DynmapClient implements AutoCloseable {
    private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger("ria-xaero-map/tiles");
    private final HttpFetcher http;
    private final HttpFetcher iconHttp;
    private final HttpFetcher tileHttp;
    private final HttpFetcher prefetchHttp;
    private final DiskCache cache;
    private final ExecutorService io;
    private final ExecutorService prefetchIo;
    private final ExecutorService parse;
    private final String base;
    private final ConcurrentHashMap<String, Boolean> inflightTiles = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger cacheHits = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.atomic.AtomicInteger cacheMisses = new java.util.concurrent.atomic.AtomicInteger();
    private final DynmapMarkersParser markersParser = new DynmapMarkersParser();

    public DynmapClient(HttpFetcher http, HttpFetcher iconHttp, HttpFetcher tileHttp,
                        HttpFetcher prefetchHttp, DiskCache cache, String satelliteBaseUrl) {
        this.http = http;
        this.iconHttp = iconHttp;
        this.tileHttp = tileHttp;
        this.prefetchHttp = prefetchHttp;
        this.cache = cache;
        this.base = satelliteBaseUrl.endsWith("/") ? satelliteBaseUrl : satelliteBaseUrl + "/";
        this.io = Executors.newFixedThreadPool(12, runnable -> {
            Thread thread = new Thread(runnable, "ria-map-cache-io");
            thread.setDaemon(true);
            return thread;
        });
        this.prefetchIo = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "ria-map-prefetch");
            thread.setDaemon(true);
            return thread;
        });
        this.parse = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "ria-map-parse");
            thread.setDaemon(true);
            return thread;
        });
        io.execute(cache::prune);
    }

    public record Tile(byte[] bytes, boolean fromCache) {
    }

    public record Player(String name, double x, double y, double z, double health, double armor) {
    }

    public CompletableFuture<DynmapConfiguration> configuration(WorldProfile profile, int ttlMinutes) {
        String url = profile.baseUrl(base) + "up/configuration";
        String key = "config/" + profile.path;
        return fetchCached(http, url, key, "json", Duration.ofMinutes(ttlMinutes), false)
                .thenApplyAsync(body -> DynmapConfiguration.parse(new String(body,
                        java.nio.charset.StandardCharsets.UTF_8)), parse);
    }

    public CompletableFuture<List<DynmapMarkerLayer>> markers(WorldProfile profile, String world,
                                                              int ttlSeconds) {
        String url = profile.baseUrl(base) + "tiles/_markers_/marker_" + world + ".json";
        String key = "markers/" + profile.path + "/" + world;
        return fetchCached(http, url, key, "json", Duration.ofSeconds(ttlSeconds), false)
                .thenApplyAsync(body -> markersParser.parse(new String(body,
                        java.nio.charset.StandardCharsets.UTF_8)), parse);
    }

    public CompletableFuture<List<Player>> players(WorldProfile profile, String world) {
        String url = profile.baseUrl(base) + "up/world/" + world + "/" + System.currentTimeMillis();
        String key = "players/" + profile.path + "/" + world;
        return fetchCached(http, url, key, "json", Duration.ofSeconds(3), false)
                .thenApplyAsync(DynmapClient::parsePlayers, parse);
    }

    public CompletableFuture<Tile> tile(WorldProfile profile, DynmapMap map, String world,
                                        int level, int tileX, int tileY, int ttlMinutes) {
        return tile(profile, map, world, level, tileX, tileY, ttlMinutes, false, false);
    }

    public CompletableFuture<Tile> tile(WorldProfile profile, DynmapMap map, String world,
                                        int level, int tileX, int tileY, int ttlMinutes,
                                        boolean background) {
        return tile(profile, map, world, level, tileX, tileY, ttlMinutes, background, false);
    }

    public CompletableFuture<Tile> tile(WorldProfile profile, DynmapMap map, String world,
                                        int level, int tileX, int tileY, int ttlMinutes,
                                        boolean background, boolean force) {
        String relative = map.tileName(tileX, tileY, level);
        String key = "tiles/" + profile.path + "/" + world + "/" + relative;
        if (key.endsWith(".jpg") || key.endsWith(".png")) {
            key = key.substring(0, key.lastIndexOf('.'));
        }
        String ext = map.imageFormat();
        String url = profile.baseUrl(base) + "tiles/" + world + "/" + relative;
        long ttlMs = TimeUnit.MINUTES.toMillis(Math.max(1, ttlMinutes));
        String cacheKey = key;
        return CompletableFuture.supplyAsync(() -> {
            Optional<DiskCache.Entry> cached = force ? Optional.empty() : cache.read(cacheKey, ext);
            if (cached.isPresent()) {
                int hits = cacheHits.incrementAndGet();
                if (hits == 1 || hits % 100 == 0) {
                    LOGGER.info("RIA tile cache hits={} misses={}", hits, cacheMisses.get());
                }
                DiskCache.Entry entry = cached.get();
                if (!entry.meta().isFresh(System.currentTimeMillis(), ttlMs)) {
                    refreshTileInBackground(background ? prefetchHttp : tileHttp, url, cacheKey, ext, entry.meta());
                }
                return new Tile(entry.bytes(), true);
            }
            int misses = cacheMisses.incrementAndGet();
            if (misses == 1 || misses % 50 == 0) {
                LOGGER.info("RIA tile cache miss #{}: {}", misses, url);
            }
            byte[] bytes = downloadTile(background ? prefetchHttp : tileHttp, url, cacheKey, ext);
            return new Tile(bytes, false);
        }, background ? prefetchIo : io);
    }

    public void deleteCachedTile(WorldProfile profile, DynmapMap map, String world,
                                 int level, int tileX, int tileY) {
        String relative = map.tileName(tileX, tileY, level);
        String key = "tiles/" + profile.path + "/" + world + "/" + relative;
        if (key.endsWith(".jpg") || key.endsWith(".png")) {
            key = key.substring(0, key.lastIndexOf('.'));
        }
        cache.delete(key, map.imageFormat());
    }

    public CompletableFuture<byte[]> icon(WorldProfile profile, String icon, int ttlMinutes) {
        String safe = icon == null || icon.isBlank() ? "default" : icon;
        if (safe.endsWith(".png")) {
            safe = safe.substring(0, safe.length() - 4);
        }
        String url = profile.baseUrl(base) + "tiles/_markers_/" + safe + ".png";
        String key = "icons/" + profile.path + "/" + safe;
        String stableKey = key;
        return fetchCached(iconHttp, url, stableKey, "png", Duration.ofMinutes(ttlMinutes), false);
    }

    private void refreshTileInBackground(HttpFetcher fetcher, String url, String key, String ext, DiskCache.Meta previous) {
        if (inflightTiles.putIfAbsent(key, Boolean.TRUE) != null) {
            return;
        }
        io.execute(() -> {
            try {
                HttpFetcher.Result result = fetcher.get(url, previous.etag(), previous.lastModified(),
                        Duration.ofSeconds(25)).join();
                if (result.notModified()) {
                    cache.touch(key, ext, previous.refreshed(System.currentTimeMillis()));
                } else if (result.ok()) {
                    cache.write(key, ext, result.body(), meta(result, System.currentTimeMillis()));
                }
            } catch (RuntimeException ignored) {
            } finally {
                inflightTiles.remove(key);
            }
        });
    }

    private byte[] downloadTile(HttpFetcher fetcher, String url, String key, String ext) {
        if (inflightTiles.putIfAbsent(key, Boolean.TRUE) != null) {
            // Another worker is already downloading; do not block the render pipeline, just miss this frame.
            return new byte[0];
        }
        try {
            HttpFetcher.Result result = fetcher.get(url, null, null, Duration.ofSeconds(25)).join();
            if (!result.ok()) {
                return new byte[0];
            }
            cache.write(key, ext, result.body(), meta(result, System.currentTimeMillis()));
            return result.body();
        } catch (RuntimeException failure) {
            return new byte[0];
        } finally {
            inflightTiles.remove(key);
        }
    }

    private CompletableFuture<byte[]> fetchCached(HttpFetcher fetcher, String url, String key, String ext,
                                                  Duration ttl, boolean force) {
        long ttlMs = ttl.toMillis();
        return CompletableFuture.supplyAsync(() -> {
            Optional<DiskCache.Entry> cached = cache.read(key, ext);
            if (cached.isPresent() && !force && cached.get().meta().isFresh(System.currentTimeMillis(), ttlMs)) {
                return cached.get().bytes();
            }
            try {
                DiskCache.Meta previous = cached.map(DiskCache.Entry::meta).orElse(null);
                HttpFetcher.Result result = fetcher.get(url,
                        previous == null ? null : previous.etag(),
                        previous == null ? null : previous.lastModified(),
                        Duration.ofSeconds(25)).join();
                if (result.notModified() && cached.isPresent()) {
                    cache.touch(key, ext, previous.refreshed(System.currentTimeMillis()));
                    return cached.get().bytes();
                }
                if (result.ok()) {
                    cache.write(key, ext, result.body(), meta(result, System.currentTimeMillis()));
                    return result.body();
                }
            } catch (RuntimeException failure) {
                if (cached.isPresent()) {
                    return cached.get().bytes();
                }
                throw failure;
            }
            if (cached.isPresent()) {
                return cached.get().bytes();
            }
            throw new IllegalStateException("HTTP request failed: " + url);
        }, io);
    }

    private static DiskCache.Meta meta(HttpFetcher.Result result, long now) {
        return new DiskCache.Meta(result.etag(), result.lastModified(), now,
                result.contentType(), result.body() == null ? 0 : result.body().length);
    }

    private static List<Player> parsePlayers(byte[] body) {
        List<Player> players = new ArrayList<>();
        if (body == null || body.length == 0) {
            return players;
        }
        JsonObject root = JsonParser.parseString(new String(body,
                java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        JsonElement playersElement = root.get("players");
        if (playersElement == null || !playersElement.isJsonArray()) {
            return players;
        }
        JsonArray array = playersElement.getAsJsonArray();
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject object = element.getAsJsonObject();
            String name = object.has("name") ? object.get("name").getAsString() : "?";
            double x = object.has("x") ? object.get("x").getAsDouble() : 0;
            double y = object.has("y") ? object.get("y").getAsDouble() : 64;
            double z = object.has("z") ? object.get("z").getAsDouble() : 0;
            double health = object.has("health") ? object.get("health").getAsDouble() : 20;
            double armor = object.has("armor") ? object.get("armor").getAsDouble() : 0;
            players.add(new Player(name, x, y, z, health, armor));
        }
        return players;
    }

    public static String normalizedPath(String path) {
        return path == null ? "" : path.toLowerCase(Locale.ROOT);
    }

    @Override
    public void close() {
        io.shutdownNow();
        prefetchIo.shutdownNow();
        parse.shutdownNow();
    }
}
