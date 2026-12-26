package wander.riamap.client.render;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.cache.DiskCache;
import wander.riamap.network.HttpFetcher;

import java.io.IOException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Downloads wiki infobox images and turns them into GUI textures. */
public final class WikiImageRepository {
    private static final Logger LOGGER = LoggerFactory.getLogger("ria-xaero-map/wiki-images");
    private static final int MAX_IMAGES = 32;

    private final Minecraft client;
    private final HttpFetcher http;
    private final DiskCache cache;
    private final ExecutorService io;
    private final Map<String, TextureInfo> textures = new HashMap<>();
    private final Set<String> pending = new HashSet<>();
    private final Set<String> failed = new HashSet<>();
    private final Queue<Upload> uploads = new ArrayDeque<>();
    private final AtomicBoolean closed = new AtomicBoolean();

    public record TextureInfo(Identifier id, int width, int height) {
    }

    private record Upload(String url, NativeImage image) {
    }

    public WikiImageRepository(Minecraft client, HttpFetcher http, DiskCache cache) {
        this.client = client;
        this.http = http;
        this.cache = cache;
        this.io = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ria-map-wiki-images");
            thread.setDaemon(true);
            return thread;
        });
    }

    public TextureInfo texture(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        TextureInfo existing = textures.get(url);
        if (existing != null) {
            return existing;
        }
        if (!failed.contains(url)) {
            request(url);
        }
        return null;
    }

    private void request(String url) {
        if (closed.get() || !pending.add(url)) {
            return;
        }
        io.execute(() -> {
            try {
                String key = "wiki-images/" + sha1(url);
                Optional<DiskCache.Entry> cached = cache.read(key, "img");
                byte[] bytes = null;
                if (cached.isPresent() && cached.get().meta().isFresh(System.currentTimeMillis(),
                        Duration.ofHours(24).toMillis())) {
                    bytes = cached.get().bytes();
                } else {
                    HttpFetcher.Result result = http.get(url, null, null, Duration.ofSeconds(25)).join();
                    if (result.ok()) {
                        bytes = result.body();
                        cache.write(key, "img", bytes, new DiskCache.Meta(result.etag(),
                                result.lastModified(), System.currentTimeMillis(),
                                result.contentType(), bytes.length));
                    } else if (cached.isPresent()) {
                        bytes = cached.get().bytes();
                    }
                }
                if (bytes == null || bytes.length == 0) {
                    failed.add(url);
                    return;
                }
                NativeImage image = ImageDecode.decode(bytes);
                synchronized (uploads) {
                    uploads.add(new Upload(url, image));
                }
            } catch (IOException | RuntimeException failure) {
                failed.add(url);
                LOGGER.debug("Failed to load wiki image {}", url, failure);
            } finally {
                pending.remove(url);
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
                        "wiki_images/" + sha1(upload.url()));
                DynamicTexture texture = new DynamicTexture(() -> "ria-wiki-image", upload.image());
                setLinearFilter(texture);
                client.getTextureManager().register(id, texture);
                textures.put(upload.url(), new TextureInfo(id, upload.image().getWidth(),
                        upload.image().getHeight()));
                evictIfNeeded();
            } catch (RuntimeException failure) {
                upload.image().close();
                failed.add(upload.url());
            }
        }
    }

    private static void setLinearFilter(AbstractTexture texture) {
        try {
            Class<?> filterClass;
            try {
                filterClass = Class.forName("com.mojang.blaze3d.textures.FilterMode");
            } catch (ClassNotFoundException moved) {
                filterClass = Class.forName("com.mojang.renderpearl.api.textures.FilterMode");
            }
            Object linear = Enum.valueOf((Class<? extends Enum>) filterClass.asSubclass(Enum.class), "LINEAR");
            Object samplerCache = RenderSystem.getSamplerCache();
            Object sampler = samplerCache.getClass().getMethod("getRepeat", filterClass)
                    .invoke(samplerCache, linear);
            java.lang.reflect.Field field = AbstractTexture.class.getDeclaredField("sampler");
            field.setAccessible(true);
            field.set(texture, sampler);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Keep the texture's default sampler if reflection is unavailable.
        }
    }

    private void evictIfNeeded() {
        if (textures.size() <= MAX_IMAGES) {
            return;
        }
        var iterator = textures.entrySet().iterator();
        int toRemove = textures.size() - MAX_IMAGES;
        while (iterator.hasNext() && toRemove > 0) {
            Map.Entry<String, TextureInfo> entry = iterator.next();
            client.getTextureManager().release(entry.getValue().id());
            iterator.remove();
            toRemove--;
        }
    }

    public void clear() {
        closed.set(true);
        for (TextureInfo info : textures.values()) {
            client.getTextureManager().release(info.id());
        }
        textures.clear();
        pending.clear();
        failed.clear();
        synchronized (uploads) {
            Upload upload;
            while ((upload = uploads.poll()) != null) {
                upload.image().close();
            }
        }
    }

    private static String sha1(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                builder.append(Character.forDigit((b >> 4) & 0xF, 16));
                builder.append(Character.forDigit(b & 0xF, 16));
            }
            return builder.toString();
        } catch (Exception failure) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
