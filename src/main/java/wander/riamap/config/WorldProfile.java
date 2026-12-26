package wander.riamap.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One RIA "world" as exposed by the satellite Dynmap installation.
 *
 * <p>A world bundles the web-map path ({@code _zth}), the Dynmap world name ({@code world})
 * and the in-game dimensions / server addresses that select it.</p>
 */
public final class WorldProfile {
    public String id = "";
    public String label = "";
    /** Satellite sub-path, including leading underscore, without trailing slash. */
    public String path = "";
    public String dynmapWorld = "world";
    public String flatMap = "flat";
    public String surfaceMap = "surface";
    /** Server address fragments that select this world (case-insensitive, {@code *} wildcard). */
    public List<String> serverPatterns = new ArrayList<>();
    /** Dimension id fragments that select this world (case-insensitive, {@code *} wildcard). */
    public List<String> dimensionPatterns = new ArrayList<>();
    /** Used when nothing else matches. */
    public boolean fallback = false;

    public WorldProfile() {
    }

    public WorldProfile(String id, String label, String path, String dynmapWorld,
                        List<String> serverPatterns, List<String> dimensionPatterns, boolean fallback) {
        this.id = id;
        this.label = label;
        this.path = path;
        this.dynmapWorld = dynmapWorld;
        this.serverPatterns = new ArrayList<>(serverPatterns);
        this.dimensionPatterns = new ArrayList<>(dimensionPatterns);
        this.fallback = fallback;
    }

    public WorldProfile copy() {
        WorldProfile copy = new WorldProfile(id, label, path, dynmapWorld,
                serverPatterns, dimensionPatterns, fallback);
        copy.flatMap = flatMap;
        copy.surfaceMap = surfaceMap;
        return copy;
    }

    public boolean matchesDimension(String dimensionId) {
        return matchesAny(dimensionPatterns, dimensionId);
    }

    public boolean matchesServer(String address) {
        if (matchesAny(serverPatterns, address)) {
            return true;
        }
        String candidate = address == null ? "" : address.toLowerCase(Locale.ROOT);
        if ("naraku".equalsIgnoreCase(id)) {
            return candidate.contains("naraku") || candidate.contains("奈落");
        }
        if ("houtu".equalsIgnoreCase(id)) {
            return candidate.contains("houtu") || candidate.contains("后土");
        }
        return false;
    }

    private static boolean matchesAny(List<String> patterns, String value) {
        if (patterns == null || value == null) {
            return false;
        }
        String candidate = value.toLowerCase(Locale.ROOT);
        if (candidate.startsWith("auto-")) {
            candidate = candidate.substring("auto-".length());
        }
        for (String raw : patterns) {
            if (raw == null) {
                continue;
            }
            String pattern = raw.trim().toLowerCase(Locale.ROOT);
            if (pattern.isEmpty()) {
                continue;
            }
            if (pattern.indexOf('*') < 0) {
                if (candidate.contains(pattern)) {
                    return true;
                }
            } else if (globMatches(pattern, candidate)) {
                return true;
            }
        }
        return false;
    }

    private static boolean globMatches(String pattern, String candidate) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') {
                regex.append(".*");
            } else if ("\\.[]{}()+-^$|?".indexOf(c) >= 0) {
                regex.append('\\').append(c);
            } else {
                regex.append(c);
            }
        }
        return java.util.regex.Pattern.compile(regex.toString()).matcher(candidate).find();
    }

    public String baseUrl(String satelliteBaseUrl) {
        String base = satelliteBaseUrl.endsWith("/") ? satelliteBaseUrl : satelliteBaseUrl + "/";
        return base + path + "/";
    }

    public boolean isUsable() {
        return id != null && !id.isBlank() && path != null && !path.isBlank();
    }
}
