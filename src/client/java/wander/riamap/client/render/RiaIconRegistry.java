package wander.riamap.client.render;

import java.util.HashMap;
import java.util.Map;

/** Stable short symbol codes so Xaero's symbol atlas can be mapped back to a Dynmap icon name. */
public final class RiaIconRegistry {
    private static final Map<String, String> ICON_TO_CODE = new HashMap<>();
    private static final Map<String, String> CODE_TO_ICON = new HashMap<>();

    private RiaIconRegistry() {
    }

    public static synchronized String code(String icon) {
        if (icon == null || icon.isBlank()) {
            return null;
        }
        String existing = ICON_TO_CODE.get(icon);
        if (existing != null) {
            return existing;
        }
        String code = "R" + Integer.toString(icon.hashCode() & 0x7FFF, 36).toUpperCase(java.util.Locale.ROOT);
        ICON_TO_CODE.put(icon, code);
        CODE_TO_ICON.put(code, icon);
        return code;
    }

    public static synchronized String icon(String code) {
        return code == null ? null : CODE_TO_ICON.get(code);
    }
}
