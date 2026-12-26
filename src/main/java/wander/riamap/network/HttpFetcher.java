package wander.riamap.network;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Thin async wrapper over {@link HttpClient} with sane RIA defaults. */
public final class HttpFetcher implements AutoCloseable {
    public static final String USER_AGENT =
            "RIA-Xaero-Map/1.0 (Minecraft Fabric client; +https://wiki.ria.red)";

    private final HttpClient client;
    private final ExecutorService executor;
    private final long maxResponseBytes;

    public HttpFetcher() {
        this.executor = Executors.newFixedThreadPool(8, runnable -> {
            Thread thread = new Thread(runnable, "ria-map-http");
            thread.setDaemon(true);
            return thread;
        });
        this.client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .executor(executor)
                .build();
        this.maxResponseBytes = 16L * 1024 * 1024;
    }

    public record Result(int status, byte[] body, String etag, String lastModified, String contentType) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }

        public boolean notModified() {
            return status == 304;
        }
    }

    public CompletableFuture<Result> get(String url, String etag, String lastModified, Duration timeout) {
        HttpRequest.Builder builder;
        try {
            builder = HttpRequest.newBuilder(URI.create(url))
                    .GET()
                    .timeout(timeout == null ? Duration.ofSeconds(25) : timeout)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "*/*")
                    .header("Accept-Encoding", "identity");
        } catch (RuntimeException invalidUrl) {
            return CompletableFuture.failedFuture(invalidUrl);
        }
        if (etag != null && !etag.isBlank()) {
            builder.header("If-None-Match", etag);
        }
        if (lastModified != null && !lastModified.isBlank()) {
            builder.header("If-Modified-Since", lastModified);
        }
        return client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofByteArray())
                .thenApply(response -> {
                    byte[] body = response.body() == null ? new byte[0] : response.body();
                    if (body.length > maxResponseBytes) {
                        throw new IllegalStateException("response too large: " + body.length);
                    }
                    return new Result(response.statusCode(), body,
                            header(response, "ETag").orElse(null),
                            header(response, "Last-Modified").orElse(null),
                            header(response, "Content-Type").orElse(null));
                });
    }

    private static Optional<String> header(HttpResponse<?> response, String name) {
        return response.headers().firstValue(name);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
