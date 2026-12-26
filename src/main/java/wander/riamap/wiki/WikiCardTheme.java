package wander.riamap.wiki;

/** Visual theme for a resonance landmark card, derived from the N1-N4 flag level. */
public record WikiCardTheme(int headerTop, int headerBottom, int paper, int border,
                            int accent, int accentDark, int headerText, int link) {
    private static final WikiCardTheme WHITE = new WikiCardTheme(
            0xFFFCFBF8, 0xFFE7E0D5, 0xFFFFFDFB, 0xFFBDB6AA,
            0xFF9E9385, 0xFF655D52, 0xFF3D3832, 0xFF2F6FCB);
    private static final WikiCardTheme PINK = new WikiCardTheme(
            0xFFF7C9D6, 0xFFE38AA3, 0xFFFFF6F8, 0xFFD898AA,
            0xFFD26B86, 0xFF9C3F57, 0xFF3B2028, 0xFFB53A5A);
    private static final WikiCardTheme RED = new WikiCardTheme(
            0xFFD76A63, 0xFFA83232, 0xFFFFF8F2, 0xFF9C3A35,
            0xFFC0504D, 0xFF7E2A28, 0xFFFFFFFF, 0xFFB33A32);
    private static final WikiCardTheme ORANGE = new WikiCardTheme(
            0xFFF2B36B, 0xFFC96725, 0xFFFFFAF2, 0xFFC58A4A,
            0xFFD2742B, 0xFF8D4A1B, 0xFF3A2515, 0xFFB35A22);
    private static final WikiCardTheme DEFAULT = RED;

    public static WikiCardTheme forIcon(String icon) {
        String value = icon == null ? "" : icon.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (value) {
            case "N1" -> WHITE;
            case "N2" -> PINK;
            case "N3" -> RED;
            case "N4" -> ORANGE;
            default -> DEFAULT;
        };
    }

    public static WikiCardTheme forLevelText(String level) {
        String value = level == null ? "" : level.trim();
        if (value.contains("白")) {
            return WHITE;
        }
        if (value.contains("准") || value.contains("粉")) {
            return PINK;
        }
        if (value.contains("赤") || value.contains("橙")) {
            return ORANGE;
        }
        if (value.contains("标") || value.contains("红")) {
            return RED;
        }
        return DEFAULT;
    }

    public int lerpHeader(float t) {
        return lerp(headerTop, headerBottom, t);
    }

    private static int lerp(int from, int to, float t) {
        int a = Math.round(((from >>> 24) & 0xFF) * (1 - t) + ((to >>> 24) & 0xFF) * t);
        int r = Math.round(((from >> 16) & 0xFF) * (1 - t) + ((to >> 16) & 0xFF) * t);
        int g = Math.round(((from >> 8) & 0xFF) * (1 - t) + ((to >> 8) & 0xFF) * t);
        int b = Math.round((from & 0xFF) * (1 - t) + (to & 0xFF) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }
}
