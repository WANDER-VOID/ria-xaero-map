package wander.riamap.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import xaero.map.icon.XaeroIcon;
import xaero.map.icon.XaeroIconAtlas;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.config.WorldProfile;
import wander.riamap.dynmap.DynmapClient;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Loads and owns Dynmap marker icon textures. */
public final class MarkerIconRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger("ria-xaero-map/icons");

    private final Minecraft client;
    private final DynmapClient dynmap;
    private final WorldProfile profile;
    private final Map<String, Identifier> textures = new ConcurrentHashMap<>();
    private final Map<String, XaeroIcon> xaeroIcons = new ConcurrentHashMap<>();
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final Set<String> bundledPending = ConcurrentHashMap.newKeySet();
    private final Map<Identifier, Integer> textureSizes = new ConcurrentHashMap<>();
    private final Queue<Upload> uploads = new ArrayDeque<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private Identifier fallback;
    private boolean loggedSuccess;

    private record Upload(String icon, NativeImage image) {
    }

    public MarkerIconRepository(Minecraft client, DynmapClient dynmap, WorldProfile profile) {
        this.client = client;
        this.dynmap = dynmap;
        this.profile = profile;
    }

    public Identifier fallback() {
        if (fallback == null) {
            fallback = generateFallback();
        }
        return fallback;
    }

    public Identifier texture(String icon) {
        if (icon == null || icon.isBlank()) {
            return fallback();
        }
        Identifier existing = textures.get(icon);
        if (existing != null) {
            return existing;
        }
        if (loadBundled(icon)) {
            return fallback();
        }
        if (!failed.contains(icon)) {
            request(icon);
        }
        return fallback();
    }

    private boolean loadBundled(String icon) {
        if (!bundledPending.add(icon)) {
            return true;
        }
        try {
            Identifier resourceId = Identifier.fromNamespaceAndPath("ria-xaero-map",
                    "textures/marker_icons/" + sanitize(profile.path) + "/" + sanitize(icon) + ".png");
            var resource = client.getResourceManager().getResource(resourceId);
            if (resource.isEmpty()) {
                bundledPending.remove(icon);
                return false;
            }
            try (var stream = resource.get().open()) {
                NativeImage image = ImageDecode.decode(stream.readAllBytes());
                synchronized (uploads) {
                    uploads.add(new Upload(icon, image));
                }
                LOGGER.info("RIA bundled marker icon queued: {}", icon);
                return true;
            }
        } catch (Throwable failure) {
            bundledPending.remove(icon);
            LOGGER.warn("RIA bundled marker icon failed: {} ({})", icon, failure.toString());
            return false;
        }
    }

    private void request(String icon) {
        if (closed.get() || !pending.add(icon)) {
            return;
        }
        failed.remove(icon);
        dynmap.icon(profile, icon, 24 * 60).whenComplete((bytes, failure) -> {
            pending.remove(icon);
            if (closed.get() || failure != null || bytes == null || bytes.length == 0) {
                failed.add(icon);
                LOGGER.warn("RIA marker icon failed: {} ({})", icon,
                        failure == null ? "empty response" : failure.toString());
                return;
            }
            try {
                NativeImage image = ImageDecode.decode(bytes);
                synchronized (uploads) {
                    uploads.add(new Upload(icon, image));
                }
            } catch (IOException | RuntimeException decodeFailure) {
                failed.add(icon);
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
            if (closed.get()) {
                upload.image().close();
                continue;
            }
            try {
                Identifier id = Identifier.fromNamespaceAndPath("ria-xaero-map",
                        "marker_icons/" + sanitize(profile.path) + "/" + sanitize(upload.icon()));
                DynamicTexture texture = new DynamicTexture(() -> "ria-map-icon", upload.image());
                client.getTextureManager().register(id, texture);
                textures.put(upload.icon(), id);
                textureSizes.put(id, upload.image().getWidth());
                LOGGER.info("RIA marker icon loaded: {} -> {}", upload.icon(), id);
            } catch (RuntimeException uploadFailure) {
                upload.image().close();
                failed.add(upload.icon());
                LOGGER.warn("Failed to upload marker icon {} ({})", upload.icon(), uploadFailure.toString());
            }
        }
    }

    public Identifier iconId(String icon) {
        return icon == null ? null : textures.get(icon);
    }

    public int iconTextureSize(Identifier id) {
        return textureSizes.getOrDefault(id, 32);
    }

    public Optional<Identifier> loaded(String icon) {
        return Optional.ofNullable(textures.get(icon));
    }

    public XaeroIcon xaeroIcon(String icon) {
        if (icon == null) {
            return null;
        }
        XaeroIcon existing = xaeroIcons.get(icon);
        if (existing != null) {
            return existing;
        }
        Identifier id = textures.get(icon);
        if (id == null) {
            texture(icon);
            return null;
        }
        AbstractTexture texture = client.getTextureManager().getTexture(id);
        if (texture == null) {
            return null;
        }
        Object gpuTexture = texture.getTexture();
        if (gpuTexture == null) {
            return null;
        }
        int width;
        try {
            width = (int) gpuTexture.getClass().getMethod("getWidth", int.class).invoke(gpuTexture, 0);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return null;
        }
        XaeroIcon created;
        try {
            XaeroIconAtlas.Builder builder = XaeroIconAtlas.Builder.begin()
                    .setIconWidth(width)
                    .setWidth(width);
            for (java.lang.reflect.Method method : builder.getClass().getMethods()) {
                if (!method.getName().equals("setPreparedTexture")) {
                    continue;
                }
                method.invoke(builder, gpuTexture);
                break;
            }
            created = builder.build().createIcon();
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return null;
        }
        xaeroIcons.put(icon, created);
        return created;
    }

    public void clear() {
        closed.set(true);
        for (Identifier id : textures.values()) {
            client.getTextureManager().release(id);
        }
        textures.clear();
        xaeroIcons.clear();
        textureSizes.clear();
        pending.clear();
        failed.clear();
        synchronized (uploads) {
            Upload upload;
            while ((upload = uploads.poll()) != null) {
                upload.image().close();
            }
        }
        if (fallback != null) {
            client.getTextureManager().release(fallback);
            fallback = null;
        }
    }

    private Identifier generateFallback() {
        NativeImage image = new NativeImage(16, 16, true);
        int border = 0xFF3A2A20;
        int fill = 0xFFC0504D;
        int highlight = 0xFFFFF0E0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                double dx = x - 7.5;
                double dy = y - 7.5;
                double distance = Math.sqrt(dx * dx + dy * dy);
                if (distance <= 6.6 && distance > 5.2) {
                    image.setPixel(x, y, border);
                } else if (distance <= 5.2) {
                    image.setPixel(x, y, distance <= 2.4 ? highlight : fill);
                } else {
                    image.setPixel(x, y, 0);
                }
            }
        }
        Identifier id = Identifier.fromNamespaceAndPath("ria-xaero-map", "marker_icons/_fallback");
        DynamicTexture texture = new DynamicTexture(() -> "ria-map-fallback-icon", image);
        client.getTextureManager().register(id, texture);
        return id;
    }

    private static NativeImage flipVertical(NativeImage source) {
        int width = source.getWidth();
        int height = source.getHeight();
        NativeImage flipped = new NativeImage(width, height, true);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                flipped.setPixel(x, height - 1 - y, source.getPixel(x, y));
            }
        }
        source.close();
        return flipped;
    }

    private static String sanitize(String value) {
        return value == null ? "world" : value.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
    }
}
