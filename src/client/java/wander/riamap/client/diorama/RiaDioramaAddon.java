package wander.riamap.client.diorama;

import dev.diorama.api.DimensionId;
import dev.diorama.api.DioramaAddon;
import dev.diorama.api.DioramaApi;
import dev.diorama.api.LayerContent;
import dev.diorama.api.MapLayer;
import dev.diorama.api.Marker;
import dev.diorama.api.ResourceId;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaWaypoint;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** Optional Diorama map integration. Loaded only when Diorama is present. */
public final class RiaDioramaAddon implements DioramaAddon {
    private static final Logger LOGGER = LoggerFactory.getLogger("ria-xaero-map/diorama");

    private DioramaApi api;
    private MapLayer layer;
    private Object shownWorld;
    private String shownSignature = "";

    private Object animatedScreen;
    private double targetU;
    private double targetV;
    private boolean animating;
    private Field centerUField;
    private Field centerVField;
    private Field followingField;

    @Override
    public void onReady(DioramaApi api) {
        this.api = api;
        this.layer = api.openLayer("ria-markers");
        LOGGER.info("RIA Diorama addon ready: api={} layer={}", api.apiVersion(), layer.name());
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen.getClass().getName().equals("dev.diorama.MapScreen")) {
                attachMapScreen(screen);
            }
        });
    }

    private void attachMapScreen(Screen screen) {
        try {
            centerUField = screen.getClass().getDeclaredField("centerU");
            centerVField = screen.getClass().getDeclaredField("centerV");
            followingField = screen.getClass().getDeclaredField("following");
            centerUField.setAccessible(true);
            centerVField.setAccessible(true);
            followingField.setAccessible(true);
            LOGGER.info("RIA Diorama map hooks attached: {}", screen.getClass().getName());
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LOGGER.warn("RIA Diorama map fields unavailable", failure);
            return;
        }
        ScreenEvents.afterExtract(screen).register((current, graphics, mouseX, mouseY, partialTicks) -> {
            RiaMapClient client = RiaMapClient.get();
            if (client == null) {
                return;
            }
            client.toolbar().renderAt(graphics, Minecraft.getInstance().font, mouseX, mouseY,
                    current.width, client.layers(), "", "", "", 22);
            client.cardOverlay().render(graphics, current.width, current.height, mouseX, mouseY);
        });
        ScreenMouseEvents.allowMouseClick(screen).register((current, event) ->
                !handleMapClick(current, event));
    }

    private boolean handleMapClick(Screen screen, MouseButtonEvent event) {
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return false;
        }
        double x = event.x();
        double y = event.y();
        if (client.cardOverlay().isOver(x, y)) {
            return client.cardOverlay().click(x, y, event.button());
        }
        if (client.toolbar().isOver(x, y)) {
            return client.toolbar().click(x, y, event.button());
        }
        if (!isLeftButton(event.button())) {
            return false;
        }
        RiaWaypoint hit = markerAt(screen, client, x, y);
        if (hit == null) {
            return false;
        }
        LOGGER.info("RIA Diorama marker clicked: {}", hit.pageTitle());
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        client.openWiki(hit.pageTitle(), hit.icon());
        centerOn(screen, hit);
        return true;
    }

    private RiaWaypoint markerAt(Screen screen, RiaMapClient client, double mouseX, double mouseY) {
        if (client.runtime() == null) {
            return null;
        }
        try {
            Field viewField = screen.getClass().getDeclaredField("lastView");
            viewField.setAccessible(true);
            Object view = viewField.get(screen);
            if (view == null) {
                return null;
            }
            Method screenX = view.getClass().getMethod("screenX", double.class);
            Method screenY = view.getClass().getMethod("screenY", double.class);
            RiaWaypoint best = null;
            double bestDistance = 81;
            for (RiaWaypoint waypoint : client.runtime().visibleWaypoints()) {
                double u = projectU(waypoint.getX() + 0.5, waypoint.getZ() + 0.5);
                double v = projectV(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5);
                double sx = ((Number) screenX.invoke(view, u)).doubleValue();
                double sy = ((Number) screenY.invoke(view, v)).doubleValue();
                double dx = mouseX - sx;
                double dy = mouseY - sy;
                double distance = dx * dx + dy * dy;
                if (distance <= bestDistance) {
                    bestDistance = distance;
                    best = waypoint;
                }
            }
            return best;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return null;
        }
    }

    private void centerOn(Screen screen, RiaWaypoint waypoint) {
        try {
            if (centerUField == null || centerVField == null) {
                attachMapScreen(screen);
            }
            targetU = projectU(waypoint.getX() + 0.5, waypoint.getZ() + 0.5);
            targetV = projectV(waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5);
            if (followingField != null) {
                followingField.setBoolean(screen, false);
            }
            animatedScreen = screen;
            animating = true;
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LOGGER.debug("RIA Diorama center failed", failure);
        }
    }

    private void tick() {
        animate();
        if (api == null || layer == null || !layer.isOpen()) {
            return;
        }
        var world = api.world().orElse(null);
        if (world == null) {
            shownWorld = null;
            shownSignature = "";
            return;
        }
        RiaMapClient client = RiaMapClient.get();
        List<RiaWaypoint> waypoints = client == null || client.runtime() == null
                ? List.of() : client.runtime().visibleWaypoints();
        StringBuilder signature = new StringBuilder();
        for (RiaWaypoint waypoint : waypoints) {
            signature.append(waypoint.getName()).append('|').append(waypoint.getX()).append('|')
                    .append(waypoint.getY()).append('|').append(waypoint.getZ()).append('|')
                    .append(waypoint.layerId()).append(';');
        }
        String nextSignature = signature.toString();
        if (world.equals(shownWorld) && nextSignature.equals(shownSignature)) {
            return;
        }
        shownWorld = world;
        shownSignature = nextSignature;
        LayerContent.Builder content = LayerContent.builder();
        int added = 0;
        for (RiaWaypoint waypoint : waypoints) {
            if (added >= 1024) {
                break;
            }
            try {
                Marker.Builder marker = Marker.builder(DimensionId.OVERWORLD,
                                waypoint.getX() + 0.5, waypoint.getY(), waypoint.getZ() + 0.5)
                        .rgb(RiaWaypoint.colorFor(waypoint.layerId()))
                        .label("");
                String icon = sanitizeIcon(waypoint.icon());
                if (!icon.isEmpty()) {
                    marker.icon(ResourceId.of("ria-xaero-map", "zth/" + icon));
                }
                content.add(marker.size(11).build());
                added++;
            } catch (RuntimeException failure) {
                LOGGER.debug("RIA Diorama marker skipped: {}", waypoint.getName(), failure);
            }
        }
        layer.replace(content.build());
        LOGGER.info("RIA Diorama markers: {} (total={}, world={})", added, waypoints.size(), world);
    }

    private void animate() {
        if (!animating || animatedScreen == null) {
            return;
        }
        if (Minecraft.getInstance().gui.screen() != animatedScreen) {
            animating = false;
            animatedScreen = null;
            return;
        }
        try {
            double currentU = centerUField.getDouble(animatedScreen);
            double currentV = centerVField.getDouble(animatedScreen);
            double nextU = currentU + (targetU - currentU) * 0.22;
            double nextV = currentV + (targetV - currentV) * 0.22;
            if (Math.abs(targetU - nextU) < 0.001 && Math.abs(targetV - nextV) < 0.001) {
                nextU = targetU;
                nextV = targetV;
                animating = false;
            }
            centerUField.setDouble(animatedScreen, nextU);
            centerVField.setDouble(animatedScreen, nextV);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            animating = false;
        }
    }

    private static double projectU(double x, double z) {
        try {
            Class<?> projection = Class.forName("dev.diorama.Projection");
            return ((Number) projection.getMethod("u", double.class, double.class)
                    .invoke(null, x, z)).doubleValue();
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return x;
        }
    }

    private static double projectV(double x, double y, double z) {
        try {
            Class<?> projection = Class.forName("dev.diorama.Projection");
            return ((Number) projection.getMethod("v", double.class, double.class, double.class)
                    .invoke(null, x, y, z)).doubleValue();
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return z;
        }
    }

    private static boolean isLeftButton(int button) {
        String version = net.fabricmc.loader.api.FabricLoader.getInstance()
                .getModContainer("minecraft")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("");
        return version.startsWith("26.3") ? button == 1 : button == 0;
    }

    private static String sanitizeIcon(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (char c : value.toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                result.append(c);
            }
        }
        return result.toString();
    }
}
