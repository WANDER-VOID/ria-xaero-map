package wander.riamap.client.diorama;

import dev.diorama.api.DioramaApi;
import dev.diorama.api.MapView;
import dev.diorama.api.ScreenPos;
import dev.diorama.api.ViewPlace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaWaypoint;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

/** RIA's map screen drawn over Diorama's MapView: markers, toolbar and Wiki cards. */
public final class RiaDioramaScreen extends Screen {
    private static final Logger LOGGER = LoggerFactory.getLogger("ria-xaero-map/diorama");
    private final DioramaApi api;
    private final MapView view;
    private final List<MarkerHit> hits = new ArrayList<>();
    private final double cameraX;
    private final double cameraY;
    private final double cameraZ;
    private double zoom = 0.5;

    private record MarkerHit(RiaWaypoint waypoint, double x, double y) {
    }

    public RiaDioramaScreen(DioramaApi api, Screen parent) {
        super(Component.literal("RIA Diorama Map"));
        this.api = api;
        Minecraft minecraft = Minecraft.getInstance();
        this.cameraX = minecraft.player == null ? 0 : minecraft.player.getX();
        this.cameraY = minecraft.player == null ? 64 : minecraft.player.getY();
        this.cameraZ = minecraft.player == null ? 0 : minecraft.player.getZ();
        this.view = api.openView(EnumSet.of(MapView.Part.PLAYER));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                   float partialTicks) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTicks);
        ViewPlace place = place();
        boolean drawn = view.render(graphics, place, partialTicks);
        if (!drawn) {
            graphics.text(font, Component.literal("Diorama map unavailable"), 20, 20, 0xFFFFFFFF, true);
            return;
        }
        hits.clear();
        RiaMapClient client = RiaMapClient.get();
        if (client != null && client.runtime() != null) {
            for (RiaWaypoint waypoint : client.runtime().visibleWaypoints()) {
                try {
                    ScreenPos pos = view.project(place, waypoint.getX() + 0.5, waypoint.getY(),
                            waypoint.getZ() + 0.5);
                    double sx = pos.x();
                    double sy = pos.y();
                    hits.add(new MarkerHit(waypoint, sx, sy));
                    if (mouseX >= sx - 16 && mouseX <= sx + 16 && mouseY >= sy - 16 && mouseY <= sy + 16) {
                        graphics.fill((int) sx - 18, (int) sy - 18, (int) sx + 18, (int) sy + 18,
                                0x66FFFFFF);
                    }
                } catch (RuntimeException ignored) {
                    // Marker outside the supported coordinate range.
                }
            }
            client.toolbar().render(graphics, font, mouseX, mouseY, width,
                    client.layers(), "", "", "");
            client.cardOverlay().render(graphics, width, height, mouseX, mouseY);
        }
    }

    private ViewPlace place() {
        return ViewPlace.builder(0, 0, width, height)
                .center(cameraX, cameraY, cameraZ).zoom(zoom).build();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return super.mouseClicked(event, doubleClick);
        }
        double x = event.x();
        double y = event.y();
        if (client.cardOverlay().isOver(x, y)) {
            return client.cardOverlay().click(x, y, event.button())
                    || super.mouseClicked(event, doubleClick);
        }
        if (client.toolbar().isOver(x, y)) {
            return client.toolbar().click(x, y, event.button());
        }
        if (event.button() == 0 || event.button() == 1) {
            for (MarkerHit hit : hits) {
                if (Math.abs(x - hit.x()) <= 16 && Math.abs(y - hit.y()) <= 16) {
                    LOGGER.info("RIA Diorama marker clicked: {}", hit.waypoint().pageTitle());
                    Minecraft.getInstance().getSoundManager().play(
                            SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    client.openWiki(hit.waypoint().pageTitle(), hit.waypoint().icon());
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        zoom = Math.max(0.0625, Math.min(16, zoom * Math.pow(1.25, vertical)));
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (event.key() == 256) {
            onClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        view.close();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
