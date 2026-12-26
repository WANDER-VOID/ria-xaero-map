package wander.riamap.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;

/** Reads the coloured bullet in front of the local player's tab-list entry. */
public final class TabWorldDetector {
    private static final org.slf4j.Logger LOGGER =
            org.slf4j.LoggerFactory.getLogger("ria-xaero-map/tab");
    private static String lastReported = "";
    public record Detection(String worldId, int color, String text) {
        public boolean known() {
            return worldId != null;
        }
    }

    private TabWorldDetector() {
    }

    public static Detection detect(Minecraft minecraft) {
        if (minecraft == null || minecraft.player == null || minecraft.getConnection() == null) {
            return new Detection(null, -1, "");
        }
        PlayerInfo info = minecraft.getConnection().getPlayerInfo(minecraft.player.getUUID());
        if (info == null) {
            return new Detection(null, -1, "");
        }
        Component display = info.getTabListDisplayName();
        if (display == null) {
            return new Detection(null, -1, "");
        }
        int[] color = {-1};
        String text = display.getString();
        StringBuilder raw = new StringBuilder();
        display.getVisualOrderText().accept((index, style, codePoint) -> {
            if (raw.length() < 80) {
                raw.append(Integer.toHexString(codePoint)).append(':')
                        .append(style.getColor() == null ? "-"
                                : Integer.toHexString(style.getColor().getValue()))
                        .append(' ');
            }
            if (Character.isWhitespace(codePoint)) {
                return true;
            }
            TextColor textColor = style.getColor();
            if (textColor != null && isSignalColor(textColor.getValue())) {
                color[0] = textColor.getValue();
                return false;
            }
            return true;
        });
        if (color[0] == -1 && info.getTeam() != null && info.getTeam().getColor().isPresent()) {
            int teamColor = info.getTeam().getColor().get().rgb();
            if (isSignalColor(teamColor)) {
                color[0] = teamColor;
            }
        }
        String report = text + " | " + raw;
        if (!report.equals(lastReported)) {
            lastReported = report;
            LOGGER.info("RIA tab entry: text={} raw={}", text, raw);
        }
        String world = classify(color[0]);
        return new Detection(world, color[0], text);
    }

    /** White/black/gray tab text is the name or an uncolored placeholder, not a world dot. */
    public static boolean isSignalColor(int color) {
        int rgb = color & 0xFFFFFF;
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        int max = Math.max(red, Math.max(green, blue));
        int min = Math.min(red, Math.min(green, blue));
        return max - min >= 45 && max >= 80;
    }

    private static String classify(int color) {
        if (color == -1) {
            return null;
        }
        int rgb = color & 0xFFFFFF;
        int red = (rgb >> 16) & 0xFF;
        int green = (rgb >> 8) & 0xFF;
        int blue = rgb & 0xFF;
        // Red: #FF5555 / #FF0000
        if (red > green + 45 && red > blue + 45 && red > 120) {
            return "naraku";
        }
        // Light purple: #B37FEB / #AA00AA / #A020F0
        if (blue > red + 25 && blue > green + 25 && blue > 130) {
            return "houtu";
        }
        // Aqua/cyan: #55FFFF / #00FFFF
        if (green > red + 45 && blue > red + 45 && green > 120) {
            return "zth";
        }
        return null;
    }
}
