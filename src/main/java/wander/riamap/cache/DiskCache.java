package wander.riamap.cache;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Small file cache with a JSON sidecar per entry (ETag / Last-Modified / fetch time).
 * All writes are atomic and all paths stay inside the cache root.
 */
public final class DiskCache {
    private static final Gson GSON = new GsonBuilder().create();

    private final Path root;
    private final long maxBytes;

    public DiskCache(Path root, long maxBytes) {
        this.root = root.toAbsolutePath().normalize();
        this.maxBytes = Math.max(16L * 1024 * 1024, maxBytes);
    }

    public Path root() {
        return root;
    }

    public record Meta(String etag, String lastModified, long fetchedAtEpochMs, String contentType, long length) {
        public boolean isFresh(long nowEpochMs, long ttlMs) {
            return fetchedAtEpochMs > 0 && nowEpochMs - fetchedAtEpochMs < ttlMs;
        }

        public Meta refreshed(long nowEpochMs) {
            return new Meta(etag, lastModified, nowEpochMs, contentType, length);
        }
    }

    public record Entry(byte[] bytes, Meta meta) {
    }

    public Optional<Entry> read(String key, String extension) {
        Path file = pathFor(key, extension);
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            byte[] bytes = Files.readAllBytes(file);
            Meta meta = readMeta(file);
            if (meta == null) {
                meta = new Meta(null, null, Files.getLastModifiedTime(file).toMillis(),
                        null, bytes.length);
            }
            return Optional.of(new Entry(bytes, meta));
        } catch (IOException failure) {
            return Optional.empty();
        }
    }

    public void write(String key, String extension, byte[] bytes, Meta meta) {
        Path file = pathFor(key, extension);
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(temp, bytes);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailure) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            writeMeta(file, meta);
        } catch (IOException ignored) {
        }
    }

    public void touch(String key, String extension, Meta meta) {
        Path file = pathFor(key, extension);
        if (Files.isRegularFile(file)) {
            writeMeta(file, meta);
        }
    }

    public void delete(String key, String extension) {
        Path file = pathFor(key, extension);
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".meta.json"));
        } catch (IOException ignored) {
        }
    }

    public boolean has(String key, String extension) {
        return Files.isRegularFile(pathFor(key, extension));
    }

    public Path pathFor(String key, String extension) {
        String suffix = extension == null || extension.isBlank() ? "bin" : extension;
        Path path = root;
        for (String segment : safeSegments(key)) {
            path = path.resolve(segment);
        }
        return path.resolveSibling(path.getFileName() + "." + suffix);
    }

    private static List<String> safeSegments(String key) {
        List<String> segments = new ArrayList<>();
        if (key == null) {
            return List.of("invalid");
        }
        for (String raw : key.split("/")) {
            String segment = sanitize(raw);
            if (!segment.isEmpty()) {
                segments.add(segment);
            }
            if (segments.size() >= 10) {
                break;
            }
        }
        if (segments.isEmpty()) {
            segments.add("root");
        }
        return segments;
    }

    private static String sanitize(String raw) {
        StringBuilder builder = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length() && builder.length() < 96; i++) {
            char c = raw.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_' || c == '.' || c == '(' || c == ')') {
                builder.append(c);
            } else {
                builder.append('_');
            }
        }
        String value = builder.toString();
        if (value.equals(".") || value.equals("..")) {
            return "_";
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private Meta readMeta(Path file) {
        Path meta = file.resolveSibling(file.getFileName() + ".meta.json");
        if (!Files.isRegularFile(meta)) {
            return null;
        }
        try {
            return GSON.fromJson(Files.readString(meta, StandardCharsets.UTF_8), Meta.class);
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    private void writeMeta(Path file, Meta meta) {
        if (meta == null) {
            return;
        }
        try {
            Path metaFile = file.resolveSibling(file.getFileName() + ".meta.json");
            Path temp = metaFile.resolveSibling(metaFile.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(meta), StandardCharsets.UTF_8);
            try {
                Files.move(temp, metaFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailure) {
                Files.move(temp, metaFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
        }
    }

    /** Deletes oldest entries until the cache fits {@code maxBytes}. Safe to call from a worker. */
    public void prune() {
        if (!Files.isDirectory(root)) {
            return;
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(root)) {
            stream.filter(Files::isRegularFile)
                    .filter(path -> !path.getFileName().toString().endsWith(".meta.json"))
                    .forEach(files::add);
        } catch (IOException failure) {
            return;
        }
        long total = 0;
        List<Path> sorted = new ArrayList<>(files);
        for (Path file : files) {
            try {
                total += Files.size(file);
            } catch (IOException ignored) {
            }
        }
        if (total <= maxBytes) {
            return;
        }
        sorted.sort(Comparator.comparingLong(DiskCache::lastModified));
        for (Path file : sorted) {
            if (total <= maxBytes) {
                break;
            }
            try {
                long size = Files.size(file);
                Files.deleteIfExists(file);
                Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".meta.json"));
                total -= size;
            } catch (IOException ignored) {
            }
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException failure) {
            return Long.MAX_VALUE;
        }
    }
}
