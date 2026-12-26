package wander.riamap.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Persistent mod configuration. The layout intentionally mirrors the useful parts of the
 * SIMMC reference config while adding the RIA-specific world routing.
 */
public final class RiaMapConfig {
    public static final int CURRENT_SCHEMA = 1;

    public int schemaVersion = CURRENT_SCHEMA;

    /** Master switch; when false the mod does not touch Xaero at all. */
    public boolean enabled = true;
    public boolean worldMapOverlay = true;
    public boolean minimapOverlay = true;
    public boolean markersEnabled = true;
    public boolean markerLabels = false;
    public boolean playerMarkers = false;
    public boolean wikiCardsEnabled = true;

    /** auto | zth | naraku | houtu | eden (or any custom profile id). */
    public String activeWorld = "auto";

    public String satelliteBaseUrl = "https://satellite.ria.red/map/";
    public String wikiBaseUrl = "https://wiki.ria.red";

    public int configRefreshMinutes = 10;
    public int markerRefreshSeconds = 60;
    public int playerRefreshSeconds = 8;
    public int tileRevalidateMinutes = 43200;
    public int wikiCardCacheMinutes = 360;

    public int tileCacheMiB = 8192;
    public int markerIconCacheMiB = 64;
    public int maxConcurrentTileRequests = 12;
    public int maxConcurrentWikiRequests = 2;
    public boolean prefetchWholeMap = true;
    public int prefetchRadiusBlocks = 16000;

    /** Development helper: open the Xaero world map automatically after joining. */
    public boolean debugAutoOpenMap = false;
    /** Development helper: open this wiki card after the map is open. */
    public String debugWikiPage = "";
    /** Development helper: load marker JSON from config/ria-markers-debug.json. */
    public boolean debugOfflineMarkers = false;

    public List<WorldProfile> worlds = defaultWorlds();
    public Set<String> hiddenLayers = new LinkedHashSet<>();
    public Set<String> visibleLayers = new LinkedHashSet<>();

    public static RiaMapConfig defaults() {
        return new RiaMapConfig();
    }

    private static List<WorldProfile> defaultWorlds() {
        List<WorldProfile> list = new ArrayList<>();
        list.add(new WorldProfile("zth", "零洲", "_zth", "world",
                List.of("ria.red", "mc.ria.red", "zth"), List.of("minecraft:overworld"), true));
        list.add(new WorldProfile("naraku", "奈落洲", "_naraku", "world",
                List.of("naraku.ria.red"), List.of("*naraku*"), false));
        list.add(new WorldProfile("houtu", "后土", "_houtu", "world",
                List.of("houtu.ria.red"), List.of("*houtu*"), false));
        list.add(new WorldProfile("eden", "Eden", "_eden", "world",
                List.of("eden.ria.red"), List.of("*eden*"), false));
        return list;
    }

    public static RiaMapConfig load(Path path) {
        Gson gson = gson();
        if (path != null && Files.isRegularFile(path)) {
            try {
                String json = Files.readString(path, StandardCharsets.UTF_8);
                RiaMapConfig config = gson.fromJson(json, RiaMapConfig.class);
                if (config != null) {
                    config.sanitize();
                    return config;
                }
            } catch (IOException | RuntimeException failure) {
                backupBroken(path);
            }
        }
        RiaMapConfig config = defaults();
        config.save(path);
        return config;
    }

    public void save(Path path) {
        if (path == null) {
            return;
        }
        try {
            sanitize();
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path temp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temp, gson().toJson(this), StandardCharsets.UTF_8);
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailure) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // A broken config must never crash the game.
        }
    }

    private static void backupBroken(Path path) {
        try {
            Files.copy(path, path.resolveSibling(path.getFileName() + ".broken"),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
        }
    }

    public void sanitize() {
        if (schemaVersion <= 0) {
            schemaVersion = CURRENT_SCHEMA;
        }
        if (satelliteBaseUrl == null || satelliteBaseUrl.isBlank()) {
            satelliteBaseUrl = "https://satellite.ria.red/map/";
        }
        if (!satelliteBaseUrl.endsWith("/")) {
            satelliteBaseUrl = satelliteBaseUrl + "/";
        }
        if (wikiBaseUrl == null || wikiBaseUrl.isBlank()) {
            wikiBaseUrl = "https://wiki.ria.red";
        }
        while (wikiBaseUrl.endsWith("/")) {
            wikiBaseUrl = wikiBaseUrl.substring(0, wikiBaseUrl.length() - 1);
        }
        configRefreshMinutes = clamp(configRefreshMinutes, 1, 1440);
        markerRefreshSeconds = clamp(markerRefreshSeconds, 10, 3600);
        playerRefreshSeconds = clamp(playerRefreshSeconds, 3, 600);
        tileRevalidateMinutes = clamp(tileRevalidateMinutes, 43200, 43200);
        wikiCardCacheMinutes = clamp(wikiCardCacheMinutes, 10, 10080);
        tileCacheMiB = clamp(tileCacheMiB, 4096, 8192);
        markerIconCacheMiB = clamp(markerIconCacheMiB, 8, 1024);
        maxConcurrentTileRequests = clamp(maxConcurrentTileRequests, 1, 64);
        maxConcurrentWikiRequests = clamp(maxConcurrentWikiRequests, 1, 8);
        prefetchRadiusBlocks = clamp(prefetchRadiusBlocks, 512, 60000);
        if (worlds == null || worlds.isEmpty()) {
            worlds = defaultWorlds();
        }
        worlds.removeIf(profile -> profile == null || !profile.isUsable());
        if (worlds.isEmpty()) {
            worlds = defaultWorlds();
        }
        if (worlds.stream().noneMatch(profile -> profile.fallback)) {
            worlds.get(0).fallback = true;
        }
        boolean fallbackSeen = false;
        for (WorldProfile profile : worlds) {
            if (profile.fallback && fallbackSeen) {
                profile.fallback = false;
            } else if (profile.fallback) {
                fallbackSeen = true;
            }
            if (profile.flatMap == null || profile.flatMap.isBlank()) {
                profile.flatMap = "flat";
            }
            if (profile.dynmapWorld == null || profile.dynmapWorld.isBlank()) {
                profile.dynmapWorld = "world";
            }
        }
        if (hiddenLayers == null) {
            hiddenLayers = new LinkedHashSet<>();
        }
        if (visibleLayers == null) {
            visibleLayers = new LinkedHashSet<>();
        }
        if (activeWorld == null || activeWorld.isBlank()) {
            activeWorld = "auto";
        }
    }

    /** Resolves the world to display for a server address and dimension id. */
    public Optional<WorldProfile> resolveWorld(String serverAddress, String dimensionId) {
        String server = serverAddress == null ? "" : serverAddress;
        String dimension = dimensionId == null ? "" : dimensionId;
        if (!"auto".equalsIgnoreCase(activeWorld)) {
            for (WorldProfile profile : worlds) {
                if (profile.id.equalsIgnoreCase(activeWorld)) {
                    return Optional.of(profile);
                }
            }
        }
        for (WorldProfile profile : worlds) {
            if (!profile.fallback && profile.matchesDimension(dimension)) {
                return Optional.of(profile);
            }
        }
        for (WorldProfile profile : worlds) {
            if (!profile.fallback && profile.matchesServer(server)) {
                return Optional.of(profile);
            }
        }
        return worlds.stream().filter(profile -> profile.fallback).findFirst();
    }

    public Optional<WorldProfile> worldById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return worlds.stream().filter(profile -> profile.id.equalsIgnoreCase(id)).findFirst();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static Gson gson() {
        return new GsonBuilder().setPrettyPrinting().create();
    }
}
