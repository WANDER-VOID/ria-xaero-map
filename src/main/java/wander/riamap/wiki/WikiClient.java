package wander.riamap.wiki;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import wander.riamap.cache.DiskCache;
import wander.riamap.network.HttpFetcher;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** MediaWiki client for RIA's wiki. Fetches the parsed HTML and turns it into a {@link WikiCard}. */
public final class WikiClient implements AutoCloseable {
    private final HttpFetcher http;
    private final DiskCache cache;
    private final String baseUrl;
    private final int cacheMinutes;
    private final ExecutorService io;
    private final WikiCardParser parser = new WikiCardParser();

    public WikiClient(HttpFetcher http, DiskCache cache, String baseUrl, int cacheMinutes) {
        this.http = http;
        this.cache = cache;
        this.baseUrl = trimSlash(baseUrl);
        this.cacheMinutes = Math.max(10, cacheMinutes);
        this.io = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "ria-map-wiki");
            thread.setDaemon(true);
            return thread;
        });
    }

    public String baseUrl() {
        return baseUrl;
    }

    public CompletableFuture<WikiCard> card(String pageTitle) {
        String requested = pageTitle == null ? "" : pageTitle.trim();
        if (requested.isEmpty()) {
            return CompletableFuture.completedFuture(WikiCard.notFound("", baseUrl, "空页面标题"));
        }
        return CompletableFuture.supplyAsync(() -> fetchCard(requested), io);
    }

    private WikiCard fetchCard(String requested) {
        try {
            JsonObject parse = fetchParse(requested);
            if (parse == null) {
                String suggestion = search(requested);
                if (suggestion != null && !suggestion.equals(requested)) {
                    JsonObject redirected = fetchParse(suggestion);
                    if (redirected != null) {
                        WikiCard card = parseCard(redirected, suggestion);
                        return new WikiCard(card.title(), card.subtitle(), card.pageTitle(),
                                card.pageUrl(), card.sections(), card.lead(), card.leadSegments(),
                                card.imageUrl(), true, "原页面不存在，已匹配：" + suggestion);
                    }
                }
                return WikiCard.notFound(requested, pageUrl(baseUrl, requested),
                        "Wiki 中没有找到「" + requested + "」页面");
            }
            return parseCard(parse, requested);
        } catch (RuntimeException failure) {
            return WikiCard.notFound(requested, pageUrl(baseUrl, requested),
                    "Wiki 请求失败：" + safeMessage(failure));
        }
    }

    private WikiCard parseCard(JsonObject parse, String requested) {
        String html = parse.has("text") && !parse.get("text").isJsonNull()
                ? parse.get("text").getAsString() : "";
        String actualTitle = parse.has("title") && !parse.get("title").isJsonNull()
                ? parse.get("title").getAsString() : requested;
        WikiCard card = parser.parse(html, actualTitle, baseUrl);
        if (card.title() == null || card.title().isBlank()) {
            card = new WikiCard(actualTitle, card.subtitle(), actualTitle, pageUrl(baseUrl, actualTitle),
                    card.sections(), card.lead(), card.leadSegments(), card.imageUrl(),
                    card.found(), card.note());
        }
        return card;
    }

    private JsonObject fetchParse(String title) {
        String url = baseUrl + "/api.php?action=parse&page=" + encode(title)
                + "&prop=text&format=json&formatversion=2&redirects=1&disablelimitreport=1&disableeditsection=1";
        Optional<byte[]> body = cachedGet(url, "wiki/" + sha1(title), Duration.ofMinutes(cacheMinutes));
        if (body.isEmpty() || body.get().length == 0) {
            return null;
        }
        JsonObject root = JsonParser.parseString(new String(body.get(), StandardCharsets.UTF_8)).getAsJsonObject();
        JsonElement error = root.get("error");
        if (error != null && error.isJsonObject()) {
            return null;
        }
        JsonElement parse = root.get("parse");
        return parse != null && parse.isJsonObject() ? parse.getAsJsonObject() : null;
    }

    private String search(String query) {
        String url = baseUrl + "/api.php?action=query&list=search&srsearch=" + encode(query)
                + "&srlimit=1&format=json&formatversion=2";
        Optional<byte[]> body = cachedGet(url, "wiki-search/" + sha1(query), Duration.ofMinutes(cacheMinutes));
        if (body.isEmpty()) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(new String(body.get(), StandardCharsets.UTF_8)).getAsJsonObject();
            JsonElement queryElement = root.get("query");
            if (queryElement == null || !queryElement.isJsonObject()) {
                return null;
            }
            JsonElement searchElement = queryElement.getAsJsonObject().get("search");
            if (searchElement == null || !searchElement.isJsonArray() || searchElement.getAsJsonArray().isEmpty()) {
                return null;
            }
            JsonObject first = searchElement.getAsJsonArray().get(0).getAsJsonObject();
            return first.has("title") ? first.get("title").getAsString() : null;
        } catch (RuntimeException failure) {
            return null;
        }
    }

    private Optional<byte[]> cachedGet(String url, String key, Duration ttl) {
        Optional<DiskCache.Entry> cached = cache.read(key, "json");
        if (cached.isPresent() && cached.get().meta().isFresh(System.currentTimeMillis(), ttl.toMillis())) {
            return Optional.of(cached.get().bytes());
        }
        try {
            DiskCache.Meta previous = cached.map(DiskCache.Entry::meta).orElse(null);
            HttpFetcher.Result result = http.get(url,
                    previous == null ? null : previous.etag(),
                    previous == null ? null : previous.lastModified(),
                    Duration.ofSeconds(20)).join();
            if (result.notModified() && cached.isPresent()) {
                cache.touch(key, "json", previous.refreshed(System.currentTimeMillis()));
                return Optional.of(cached.get().bytes());
            }
            if (result.ok()) {
                cache.write(key, "json", result.body(), new DiskCache.Meta(result.etag(),
                        result.lastModified(), System.currentTimeMillis(), result.contentType(),
                        result.body() == null ? 0 : result.body().length));
                return Optional.of(result.body());
            }
        } catch (RuntimeException failure) {
            if (cached.isPresent()) {
                return Optional.of(cached.get().bytes());
            }
        }
        return cached.map(DiskCache.Entry::bytes);
    }

    public static String pageUrl(String baseUrl, String title) {
        return trimSlash(baseUrl) + "/wiki/" + encode(title.replace(' ', '_'));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String sha1(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));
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

    private static String trimSlash(String value) {
        String result = value == null || value.isBlank() ? "https://wiki.ria.red" : value.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String safeMessage(Throwable failure) {
        String message = failure.getMessage();
        if (message == null || message.isBlank()) {
            return failure.getClass().getSimpleName();
        }
        return message.length() > 120 ? message.substring(0, 120) : message;
    }

    @Override
    public void close() {
        io.shutdownNow();
    }
}
