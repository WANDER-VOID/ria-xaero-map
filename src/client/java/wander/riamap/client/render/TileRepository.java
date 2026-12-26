package wander.riamap.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.config.WorldProfile;
import wander.riamap.dynmap.DynmapClient;
import wander.riamap.dynmap.DynmapMap;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns Dynmap tile textures. Network + image decoding run off-thread; GPU uploads are drained on
 * the client thread in small batches.
 */
public final class TileRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger("ria-xaero-map/tiles");
    private static final int MAX_TEXTURES = 4096;

    private final Minecraft client;
    private final DynmapClient dynmap;
    private final WorldProfile profile;
    private final DynmapMap map;
    private final String world;
    private final int revalidateMinutes;

    private final Map<TileKey, TileTexture> textures = new ConcurrentHashMap<>();
    private final Set<TileKey> pending = ConcurrentHashMap.newKeySet();
    private final Queue<Upload> uploads = new ArrayDeque<>();
    private final AtomicInteger generation = new AtomicInteger();
    private boolean loggedUpload;
    private final AtomicInteger requested = new AtomicInteger();
    private final AtomicInteger uploaded = new AtomicInteger();
    private final AtomicInteger emptyResponses = new AtomicInteger();
    private final AtomicInteger frameRequests = new AtomicInteger();

    public static final class TileTexture {
        private final Identifier id;
        private final int width;
        private final int height;
        private final boolean empty;
        private volatile long lastUsed;

        private TileTexture(Identifier id, int width, int height, boolean empty, long lastUsed) {
            this.id = id;
            this.width = width;
            this.height = height;
            this.empty = empty;
            this.lastUsed = lastUsed;
        }

        public Identifier id() { return id; }
        public int width() { return width; }
        public int height() { return height; }
        public boolean empty() { return empty; }
        public long lastUsed() { return lastUsed; }
    }

    private record Upload(TileKey key, NativeImage image, int generation) {
    }

    public TileRepository(Minecraft client, DynmapClient dynmap, WorldProfile profile,
                          DynmapMap map, String world, int revalidateMinutes) {
        this.client = client;
        this.dynmap = dynmap;
        this.profile = profile;
        this.map = map;
        this.world = world;
        this.revalidateMinutes = Math.max(1, revalidateMinutes);
    }

    public Optional<TileTexture> texture(TileKey key) {
        TileTexture texture = textures.get(key);
        if (texture != null) {
            texture.lastUsed = System.currentTimeMillis();
            return texture.empty ? Optional.empty() : Optional.of(texture);
        }
        request(key);
        return Optional.empty();
    }

    public void refresh(java.util.Collection<TileKey> keys) {
        for (TileKey key : keys) {
            TileTexture texture = textures.remove(key);
            if (texture != null && texture.id() != null) {
                client.getTextureManager().release(texture.id());
            }
            pending.remove(key);
            dynmap.deleteCachedTile(profile, map, world, key.level(), key.tileX(), key.tileY());
            request(key, true);
        }
    }

    public void beginFrame() {
        frameRequests.set(0);
    }

    public void request(TileKey key) {
        request(key, false);
    }

    public void request(TileKey key, boolean force) {
        if (!force && textures.containsKey(key)) {
            return;
        }
        if (!pending.add(key)) {
            return;
        }
        if (!force && frameRequests.incrementAndGet() > 64) {
            pending.remove(key);
            return;
        }
        int requestCount = requested.incrementAndGet();
        if (requestCount % 50 == 0) {
            LOGGER.info("RIA tile requests={} pending={} textures={} uploaded={} empty={}",
                    requestCount, pending.size(), textures.size(), uploaded.get(), emptyResponses.get());
        }
        int currentGeneration = generation.get();
        dynmap.tile(profile, map, world, key.level(), key.tileX(), key.tileY(), revalidateMinutes, false, force)
                .whenComplete((tile, failure) -> {
                    pending.remove(key);
                    if (failure != null || tile == null || tile.bytes().length == 0
                            || currentGeneration != generation.get()) {
                        int n = emptyResponses.incrementAndGet();
                        if (n % 20 == 0) {
                            LOGGER.warn("RIA tile empty/failed responses={} last={} failure={}",
                                    n, key, failure == null ? "empty" : failure.toString());
                        }
                        return;
                    }
                    try {
                        NativeImage image = ImageDecode.decode(tile.bytes());
                        synchronized (uploads) {
                            uploads.add(new Upload(key, image, currentGeneration));
                        }
                    } catch (IOException | RuntimeException decodeFailure) {
                        LOGGER.warn("Failed to decode tile {}: {}", key, decodeFailure.toString());
                    }
                });
    }

    /** Must run on the client thread. */
    public void drainUploads(int budget) {
        for (int i = 0; i < budget; i++) {
            Upload upload;
            synchronized (uploads) {
                upload = uploads.poll();
            }
            if (upload == null) {
                return;
            }
            if (upload.generation() != generation.get()) {
                upload.image().close();
                continue;
            }
            if (upload.image().getWidth() <= 1 && upload.image().getHeight() <= 1) {
                upload.image().close();
                textures.put(upload.key(), new TileTexture(null, 1, 1, true, System.currentTimeMillis()));
                continue;
            }
            Identifier id = Identifier.fromNamespaceAndPath("ria-xaero-map",
                    "tiles/" + sanitize(profile.path) + "/" + map.name() + "/" + upload.key().level()
                            + "/" + upload.key().tileX() + "_" + upload.key().tileY());
            try {
                DynamicTexture texture = new DynamicTexture(() -> "ria-map-tile", upload.image());
                client.getTextureManager().register(id, texture);
                textures.put(upload.key(), new TileTexture(id, upload.image().getWidth(),
                        upload.image().getHeight(), false, System.currentTimeMillis()));
                int uploadedCount = uploaded.incrementAndGet();
                if (!loggedUpload || uploadedCount % 50 == 0) {
                    loggedUpload = true;
                    LOGGER.info("RIA tile texture uploaded: {} (total={})", id, uploadedCount);
                }
            } catch (RuntimeException uploadFailure) {
                upload.image().close();
                LOGGER.warn("Failed to upload tile {} ({})", upload.key(), uploadFailure.toString());
            }
        }
        evictIfNeeded();
    }

    private void evictIfNeeded() {
        if (textures.size() <= MAX_TEXTURES) {
            return;
        }
        List<Map.Entry<TileKey, TileTexture>> entries = new ArrayList<>(textures.entrySet());
        entries.sort(Comparator.comparingLong(entry -> entry.getValue().lastUsed()));
        Iterator<Map.Entry<TileKey, TileTexture>> iterator = entries.iterator();
        int toRemove = textures.size() - MAX_TEXTURES;
        while (iterator.hasNext() && toRemove > 0) {
            Map.Entry<TileKey, TileTexture> entry = iterator.next();
            TileTexture texture = entry.getValue();
            textures.remove(entry.getKey());
            if (texture.id() != null) {
                client.getTextureManager().release(texture.id());
            }
            toRemove--;
        }
    }

    public void clear() {
        generation.incrementAndGet();
        for (TileTexture texture : textures.values()) {
            if (texture.id() != null) {
                client.getTextureManager().release(texture.id());
            }
        }
        textures.clear();
        pending.clear();
        synchronized (uploads) {
            Upload upload;
            while ((upload = uploads.poll()) != null) {
                upload.image().close();
            }
        }
    }

    private static String sanitize(String value) {
        return value == null ? "world" : value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
    }
}
