package wander.riamap.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import wander.riamap.client.RiaMapClient;
import wander.riamap.config.RiaMapConfig;
import wander.riamap.dynmap.DynmapMarkerLayer;
import wander.riamap.render.LayerSelection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One flat row of icon-only map controls. There is no title, no frame and no minimap toggle:
 * Xaero's own settings button keeps the top-left corner.
 */
public final class RiaToolbar {
    private static final int BAR_X = 30;
    private static final int BAR_Y = 6;
    private int barY = BAR_Y;
    private static final int ICON_W = 17;
    private static final int ICON_H = 18;
    private static final int GAP = 5;
    private static final int TEXT = 0xFFF2EEE6;
    private static final int BORDER = 0x60FFFFFF;
    private static final int INACTIVE = 0xFF9A9A9A;

    private static final Set<String> RAIL_LAYERS = Set.of(
            "RailTranits", "RailTransits",
            "SRailTranits", "SRailTransits",
            "RailTransitsStations", "RailTranitsStations",
            "SRailTransitsStations", "TransferTransitsStations"
    );

    private record Hit(String id, int x, int y, int w, int h,
                       List<String> layers, boolean mapToggle, String tooltip) {
    }

    private final RiaMapClient client;
    private final RiaMapConfig config;
    private final List<Hit> hits = new ArrayList<>();

    public RiaToolbar(RiaMapClient client, RiaMapConfig config) {
        this.client = client;
        this.config = config;
    }

    public void renderAt(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY,
                         int screenWidth, List<DynmapMarkerLayer> layers, String worldLabel,
                         String status, String error, int y) {
        int old = barY;
        barY = y;
        try {
            render(graphics, font, mouseX, mouseY, screenWidth, layers, worldLabel, status, error);
        } finally {
            barY = old;
        }
    }

    public void render(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY,
                       int screenWidth, List<DynmapMarkerLayer> layers, String worldLabel,
                       String status, String error) {
        hits.clear();
        int x = BAR_X;

        x = addMapButton(graphics, font, x, mouseX, mouseY);
        x = addRefreshButton(graphics, font, x, mouseX, mouseY);

        Set<String> known = new HashSet<>();
        x = addGroup(graphics, font, "border", "世界边界", x, layers, known, mouseX, mouseY,
                List.of("chunky.markerset"));
        x = addGroup(graphics, font, "build", "月建", x, layers, known, mouseX, mouseY,
                List.of("monthly_builds"));
        x = addGroup(graphics, font, "tori", "共鸣地标", x, layers, known, mouseX, mouseY,
                List.of("Tori"));
        x = addGroup(graphics, font, "dot", "标记点", x, layers, known, mouseX, mouseY,
                List.of("markers"));

        List<String> railIds = new ArrayList<>();
        for (DynmapMarkerLayer layer : layers) {
            if (RAIL_LAYERS.contains(layer.id())) {
                railIds.add(layer.id());
            }
        }
        if (!railIds.isEmpty()) {
            known.addAll(railIds);
            x = addGroup(graphics, font, "rail", "铁路（线路 / 车站 / 私铁车站）", x,
                    layers, known, mouseX, mouseY, railIds);
        }

        // Preserve any future layer as its own toggle instead of silently dropping it.
        for (DynmapMarkerLayer layer : layers) {
            if (known.contains(layer.id())) {
                continue;
            }
            String name = layer.id();
            x = addGroup(graphics, font, "dot", name, x, layers, known, mouseX, mouseY,
                    List.of(layer.id()));
        }
    }

    private int addMapButton(GuiGraphicsExtractor graphics, Font font, int x,
                             int mouseX, int mouseY) {
        boolean hovered = isHovered(x, mouseX, mouseY);
        drawIcon(graphics, "map", x, hovered, config.worldMapOverlay);
        hits.add(new Hit("map", x, barY, ICON_W, ICON_H,
                List.of(), true, "卫星底图（最底层）"));
        if (hovered) {
            drawTooltip(graphics, font, "卫星底图（最底层）", mouseX, mouseY);
        }
        return x + ICON_W + GAP;
    }

    private int addRefreshButton(GuiGraphicsExtractor graphics, Font font, int x,
                                  int mouseX, int mouseY) {
        boolean hovered = isHovered(x, mouseX, mouseY);
        drawIcon(graphics, "refresh", x, hovered, true);
        hits.add(new Hit("refresh", x, barY, ICON_W, ICON_H,
                List.of(), false, "刷新当前视野瓦片（重新请求并覆盖缓存）"));
        if (hovered) {
            drawTooltip(graphics, font, "刷新当前视野瓦片（重新请求并覆盖缓存）", mouseX, mouseY);
        }
        return x + ICON_W + GAP;
    }

    private int addGroup(GuiGraphicsExtractor graphics, Font font, String icon, String tooltip,
                         int x, List<DynmapMarkerLayer> layers, Set<String> known,
                         int mouseX, int mouseY, List<String> layerIds) {
        List<DynmapMarkerLayer> present = new ArrayList<>();
        for (DynmapMarkerLayer layer : layers) {
            if (layerIds.contains(layer.id())) {
                present.add(layer);
            }
        }
        if (present.isEmpty()) {
            return x;
        }
        known.addAll(layerIds);
        boolean anyVisible = present.stream().anyMatch(layer -> LayerSelection.isVisible(layer, config));
        boolean hovered = isHovered(x, mouseX, mouseY);
        drawIcon(graphics, icon, x, hovered, anyVisible);
        hits.add(new Hit(icon, x, barY, ICON_W, ICON_H,
                new ArrayList<>(new LinkedHashSet<>(layerIds)), false, tooltip));
        if (hovered) {
            drawTooltip(graphics, font, tooltip, mouseX, mouseY);
        }
        return x + ICON_W + GAP;
    }

    private boolean isHovered(int x, int mouseX, int mouseY) {
        return mouseX >= x && mouseX < x + ICON_W
                && mouseY >= barY && mouseY < barY + ICON_H;
    }

    private void drawIcon(GuiGraphicsExtractor graphics, String icon, int x,
                                 boolean hovered, boolean active) {
        int y = barY - (hovered ? 1 : 0);
        Identifier id = LayerIconTextures.get(icon, !active);
        if (id != null) {
            graphics.blit(id, x, y, x + ICON_W, y + ICON_H, 0.0f, 1.0f, 0.0f, 1.0f);
        } else {
            LayerIconPainter.draw(graphics, icon, x, y,
                    active ? TEXT : INACTIVE);
        }
    }

    public boolean isOver(double mouseX, double mouseY) {
        for (Hit hit : hits) {
            if (mouseX >= hit.x() && mouseX < hit.x() + hit.w()
                    && mouseY >= hit.y() && mouseY < hit.y() + hit.h()) {
                return true;
            }
        }
        return false;
    }

    public boolean click(double mouseX, double mouseY, int button) {
        if (button != 0) {
            return false;
        }
        for (Hit hit : hits) {
            if (mouseX >= hit.x() && mouseX < hit.x() + hit.w()
                    && mouseY >= hit.y() && mouseY < hit.y() + hit.h()) {
                playClickSound();
                if (hit.id().equals("refresh")) {
                    client.refreshVisibleTiles();
                    return true;
                }
                if (hit.mapToggle()) {
                    config.worldMapOverlay = !config.worldMapOverlay;
                    client.saveConfig();
                    return true;
                }
                toggleLayers(hit.layers());
                return true;
            }
        }
        return false;
    }

    private static void playClickSound() {
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    private void toggleLayers(List<String> ids) {
        boolean allVisible = true;
        for (String id : ids) {
            if (!isVisible(id)) {
                allVisible = false;
                break;
            }
        }
        for (String id : ids) {
            setVisible(id, !allVisible);
        }
        client.saveConfig();
    }

    private boolean isVisible(String layerId) {
        List<DynmapMarkerLayer> layers = client.layers();
        for (DynmapMarkerLayer layer : layers) {
            if (layer.id().equals(layerId)) {
                return LayerSelection.isVisible(layer, config);
            }
        }
        return false;
    }

    private void setVisible(String layerId, boolean visible) {
        if (config.hiddenLayers == null) {
            config.hiddenLayers = new HashSet<>();
        }
        if (config.visibleLayers == null) {
            config.visibleLayers = new HashSet<>();
        }
        if (visible) {
            config.hiddenLayers.remove(layerId);
            config.visibleLayers.add(layerId);
        } else {
            config.visibleLayers.remove(layerId);
            config.hiddenLayers.add(layerId);
        }
    }

    public boolean escape() {
        return false;
    }

    private static void drawTooltip(GuiGraphicsExtractor graphics, Font font, String text,
                                    int mouseX, int mouseY) {
        if (text == null || text.isBlank()) {
            return;
        }
        int width = font.width(text) + 8;
        int x = Math.min(mouseX + 8, Minecraft.getInstance().getWindow().getGuiScaledWidth() - width - 2);
        int y = mouseY + 10;
        graphics.fill(x, y, x + width, y + 14, 0xF0101010);
        graphics.fill(x, y, x + width, y + 1, BORDER);
        graphics.text(font, text, x + 4, y + 3, TEXT, false);
    }
}
