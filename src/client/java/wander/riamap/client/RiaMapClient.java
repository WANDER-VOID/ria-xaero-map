package wander.riamap.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wander.riamap.client.gui.RiaToolbar;
import wander.riamap.client.gui.WikiCardOverlay;
import wander.riamap.client.render.MarkerIconRepository;
import wander.riamap.client.render.RiaMapWaypoint;
import wander.riamap.client.render.RiaWaypoint;
import wander.riamap.client.render.TextureHacks;
import wander.riamap.client.render.MapShapeRenderer;
import wander.riamap.client.render.TileKey;
import wander.riamap.client.render.TileRepository;
import wander.riamap.client.render.WikiImageRepository;
import wander.riamap.config.RiaMapConfig;
import wander.riamap.config.WorldProfile;
import wander.riamap.dynmap.DynmapClient;
import wander.riamap.dynmap.DynmapMap;
import wander.riamap.dynmap.DynmapMarkerLayer;
import wander.riamap.dynmap.DynmapShape;
import wander.riamap.cache.DiskCache;
import wander.riamap.network.HttpFetcher;
import wander.riamap.render.MapViewPlanner;
import wander.riamap.render.WorldView;
import wander.riamap.wiki.WikiClient;
import xaero.map.icon.XaeroIcon;
import xaero.map.graphics.CustomRenderTypes;
import xaero.map.graphics.MapRenderHelper;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRendererProvider;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Client entrypoint, lifecycle and Xaero render/input bridge. */
public final class RiaMapClient implements ClientModInitializer {
    public static final String MOD_ID = "ria-xaero-map";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static RiaMapClient instance;

    private final Minecraft minecraft = Minecraft.getInstance();
    private RiaMapConfig config;
    private Path configPath;
    private HttpFetcher http;
    private HttpFetcher wikiHttp;
    private HttpFetcher iconHttp;
    private HttpFetcher tileHttp;
    private HttpFetcher prefetchHttp;
    private DiskCache cache;
    private DynmapClient dynmap;
    private WikiClient wiki;
    private RiaToolbar toolbar;
    private WikiCardOverlay cardOverlay;
    private volatile RiaRuntime runtime;
    private volatile WorldView lastWorldView;
    private int dimensionCheckTicker;
    private int tabProbeTicks;
    private boolean leftMouseWasDown;
    private String detectedWorldId;
    private boolean tabWorldUnsupported;
    private int debugTicker;
    private boolean loggedBaseLayerMatrix;
    private boolean loggedBaseAttempt;
    private boolean loggedBaseReady;
    private boolean loggedBasePose;
    private int baseDiagnosticTicker;
    private WikiImageRepository wikiImages;

    public static RiaMapClient get() {
        return instance;
    }

    @Override
    public void onInitializeClient() {
        instance = this;
        configPath = FabricLoader.getInstance().getConfigDir().resolve("ria-xaero-map.json");
        config = RiaMapConfig.load(configPath);
        toolbar = new RiaToolbar(this, config);
        cardOverlay = new WikiCardOverlay(this);

        Path cacheRoot = FabricLoader.getInstance().getGameDir().resolve("ria-xaero-map-cache");
        http = new HttpFetcher();
        wikiHttp = new HttpFetcher();
        iconHttp = new HttpFetcher();
        tileHttp = new HttpFetcher();
        prefetchHttp = new HttpFetcher();
        cache = new DiskCache(cacheRoot, (long) config.tileCacheMiB * 1024 * 1024);
        dynmap = new DynmapClient(http, iconHttp, tileHttp, prefetchHttp, cache, config.satelliteBaseUrl);
        wiki = new WikiClient(wikiHttp, cache, config.wikiBaseUrl, config.wikiCardCacheMinutes);
        wikiImages = new WikiImageRepository(minecraft, wikiHttp, cache);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(this::start));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(this::stop));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stop());
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick());
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof xaero.map.gui.GuiMap) {
                LOGGER.info("RIA screen mouse hook attached: {}", screen.getClass().getName());
                ScreenMouseEvents.allowMouseClick(screen).register((clickedScreen, event) -> {
                    LOGGER.info("RIA screen mouse event: ({}, {}) button={}",
                            event.x(), event.y(), event.button());
                    if (!isLeftButton(event.button())) {
                        return true;
                    }
                    return !handleScreenClick(clickedScreen, event.x(), event.y(), 0);
                });
            }
        });
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("riamap")
                        .then(ClientCommands.literal("status").executes(context -> {
                            context.getSource().sendFeedback(Component.literal(statusLine()));
                            return 1;
                        }))
                        .then(ClientCommands.literal("reload").executes(context -> {
                            RiaRuntime current = runtime;
                            if (current != null) {
                                current.refreshNow();
                                context.getSource().sendFeedback(Component.literal("RIA 地图数据刷新中"));
                            }
                            return 1;
                        }))
                        .then(ClientCommands.literal("world")
                                .then(ClientCommands.argument("id", StringArgumentType.word())
                                        .executes(context -> {
                                            String id = StringArgumentType.getString(context, "id");
                                            config.activeWorld = id;
                                            saveConfig();
                                            start();
                                            context.getSource().sendFeedback(Component.literal(
                                                    "RIA 地图世界切换为 " + id));
                                            return 1;
                                        })))));
    }

    private String statusLine() {
        RiaRuntime current = runtime;
        if (current == null) {
            return "RIA 地图未启用（server=" + serverAddress() + ", dimension=" + dimensionId() + "）";
        }
        return "RIA 地图: server=" + serverAddress() + ", dimension=" + dimensionId()
                + ", world=" + current.profile().id + ", map="
                + (current.map() == null ? "加载中" : current.map().name())
                + ", layers=" + current.layers().size();
    }

    private void start() {
        if (!config.enabled || minecraft.player == null) {
            return;
        }
        if (!isRiaDimension()) {
            LOGGER.info("RIA map: dimension '{}' is not overworld; skipping", dimensionId());
            stop();
            return;
        }
        tabProbeTicks = 60;
        String address = serverAddress();
        String serverName = serverName();
        String route = address + " " + serverName;
        String dimension = dimensionId();
        Optional<WorldProfile> profile = detectedWorldId == null
                ? config.resolveWorld(route, dimension)
                : config.worldById(detectedWorldId);
        if (profile.isEmpty()) {
            LOGGER.warn("RIA map: no world profile for server='{}' dimension='{}'", address, dimension);
            return;
        }
        if (address.isBlank() && "auto".equalsIgnoreCase(config.activeWorld)) {
            return;
        }
        boolean manual = !"auto".equalsIgnoreCase(config.activeWorld);
        if (!manual && !address.toLowerCase(Locale.ROOT).contains("ria.red")) {
            LOGGER.info("RIA map skipped: server '{}' is not RIA and no manual world is set", address);
            return;
        }
        stopRuntime();
        runtime = new RiaRuntime(minecraft, config, profile.get(), dynmap);
        runtime.start();
        if (config.debugOfflineMarkers) {
            try {
                java.nio.file.Path debug = FabricLoader.getInstance().getConfigDir()
                        .resolve("ria-markers-debug.json");
                runtime.acceptOfflineMarkers(java.nio.file.Files.readString(debug));
            } catch (Throwable failure) {
                LOGGER.warn("RIA offline marker debug load failed", failure);
            }
        }
        LOGGER.info("RIA map runtime started: server='{}' name='{}' dimension='{}' world='{}' path='{}'",
                address, serverName, dimension, profile.get().id, profile.get().path);
    }

    private void stop() {
        stopRuntime();
    }

    private void stopRuntime() {
        RiaRuntime current = runtime;
        runtime = null;
        lastWorldView = null;
        if (current != null) {
            current.close();
        }
    }

    private void tick() {
        RiaRuntime current = runtime;
        if (current != null) {
            current.tick();
        }
        wikiImages.drainUploads(2);
        if (minecraft.player != null && tabProbeTicks > 0) {
            tabProbeTicks--;
            if (tabProbeTicks % 20 == 0) {
                TabWorldDetector.Detection detection = TabWorldDetector.detect(minecraft);
                if (detection.known()) {
                    tabWorldUnsupported = false;
                    if (!detection.worldId().equals(detectedWorldId)) {
                        LOGGER.info("RIA tab world detected: world={} color=#{} text={}",
                                detection.worldId(), Integer.toHexString(detection.color() & 0xFFFFFF),
                                detection.text());
                        detectedWorldId = detection.worldId();
                        tabProbeTicks = 0;
                        stop();
                        start();
                    }
                } else if (TabWorldDetector.isSignalColor(detection.color())
                        && !detection.text().isBlank() && !tabWorldUnsupported) {
                    tabWorldUnsupported = true;
                    LOGGER.warn("RIA tab world unknown: color=#{} text={}; disabling map",
                            Integer.toHexString(detection.color() & 0xFFFFFF), detection.text());
                    detectedWorldId = null;
                    tabProbeTicks = 0;
                    stop();
                }
            }
        }
        if (!tabWorldUnsupported && ++dimensionCheckTicker % 40 == 0
                && minecraft.player != null) {
            if (!isRiaDimension()) {
                if (runtime != null) {
                    LOGGER.info("RIA map: leaving overworld, unloading map");
                    stop();
                }
                return;
            }
            if (runtime == null) {
                start();
                return;
            }
            Optional<WorldProfile> profile = detectedWorldId == null
                    ? config.resolveWorld(serverAddress(), dimensionId())
                    : config.worldById(detectedWorldId);
            if (profile.isPresent() && !profile.get().id.equals(runtime.profile().id)) {
                LOGGER.info("RIA map: dimension change detected '{}' -> world '{}'",
                        dimensionId(), profile.get().id);
                start();
            }
        }
        if (config.debugAutoOpenMap && current != null && current.map() != null
                && minecraft.gui.screen() == null && ++debugTicker > 120) {
            debugTicker = 0;
            try {
                xaero.map.WorldMapSession session = xaero.map.WorldMapSession.getCurrentSession();
                if (session != null && session.getMapProcessor() != null) {
                    minecraft.gui.setScreen(new xaero.map.gui.GuiMap(null, null,
                            session.getMapProcessor(), minecraft.player));
                    LOGGER.info("RIA debug: opened Xaero world map automatically");
                }
            } catch (Throwable failure) {
                LOGGER.warn("RIA debug: could not open world map", failure);
            }
        }
        if (current != null && minecraft.gui.screen() instanceof xaero.map.gui.GuiMap
                && config.debugWikiPage != null && !config.debugWikiPage.isBlank()
                && !cardOverlay.isOpen()) {
            cardOverlay.open(config.debugWikiPage);
        }
    }

    public void saveConfig() {
        config.save(configPath);
    }

    public RiaMapConfig config() {
        return config;
    }

    public WikiClient wiki() {
        return wiki;
    }

    public Minecraft minecraft() {
        return minecraft;
    }

    public Font font() {
        return minecraft.font;
    }

    public void execute(Runnable runnable) {
        minecraft.execute(runnable);
    }

    public RiaRuntime runtime() {
        return runtime;
    }

    public wander.riamap.client.gui.RiaToolbar toolbar() {
        return toolbar;
    }

    public wander.riamap.client.gui.WikiCardOverlay cardOverlay() {
        return cardOverlay;
    }

    // ---------------------------------------------------------------------------------------------
    // Xaero world map bridge
    // ---------------------------------------------------------------------------------------------

    public void renderWorldMap(GuiGraphicsExtractor graphics, double cameraX, double cameraZ,
                               double renderScale, double screenScale, int width, int height,
                               int mouseX, int mouseY) {
        if (!config.enabled || runtime == null) {
            return;
        }
        double scale = renderScale / (screenScale > 0 ? screenScale : 1.0);
        if (!(scale > 0) || width <= 0 || height <= 0) {
            return;
        }
        WorldView view = new WorldView(cameraX, cameraZ, scale, width, height);
        lastWorldView = view;
        MapShapeRenderer.render(graphics, view, runtime.layers(), config);
        toolbar.render(graphics, font(), mouseX, mouseY, width, runtime.layers(),
                runtime.profile().label, runtime.mapSummary(), runtime.error());
        cardOverlay.render(graphics, width, height, mouseX, mouseY);
    }

    private static boolean loggedBaseHook;

    public static void logBaseLayerHook() {
        if (!loggedBaseHook) {
            loggedBaseHook = true;
            LOGGER.info("RIA base layer hook invoked");
        }
    }

    /**
     * Draws the RIA tiles into Xaero's world-map framebuffer, before Xaero renders waypoints and
     * other map elements. Called from {@code MapElementRenderHandler.render} HEAD.
     */
    public void renderWorldMapBaseLayer(MultiTextureRenderTypeRendererProvider rendererProvider,
                                        PoseStack pose, double cameraX, double cameraZ,
                                        double scale, int width, int height) {
        if (!loggedBaseAttempt) {
            loggedBaseAttempt = true;
            LOGGER.info("RIA base attempt: enabled={} runtime={} map={} tiles={} scale={} overlay={}",
                    config.enabled, runtime != null, runtime != null && runtime.map() != null,
                    runtime != null && runtime.tiles() != null, scale, config.worldMapOverlay);
        }
        if (!config.enabled || runtime == null || !config.worldMapOverlay || runtime.map() == null
                || runtime.tiles() == null || !(scale > 0)) {
            return;
        }
        DynmapMap map = runtime.map();
        runtime.tiles().beginFrame();
        WorldView view = new WorldView(cameraX, cameraZ, scale, width, height);
        List<MapViewPlanner.TilePlacement> fine = MapViewPlanner.planTiles(view, map, 220);
        List<MapViewPlanner.TilePlacement> coarse = MapViewPlanner.planTilesAtLevel(
                view, map, map.maxLevel(), 256);
        if (++baseDiagnosticTicker % 120 == 0) {
            LOGGER.info("RIA base diagnostic: scale={} level={} fine={} coarse={} tiles={} camera=({}, {}) view={}x{}",
                    scale, map.levelForPixelsPerBlock(scale), fine.size(), coarse.size(),
                    runtime.tiles() != null, cameraX, cameraZ, width, height);
        }
        List<MapViewPlanner.TilePlacement> placements;
        if (map.levelForPixelsPerBlock(scale) < map.maxLevel()) {
            coarse.addAll(fine);
            placements = coarse;
        } else {
            placements = fine;
        }
        if (!loggedBaseLayerMatrix) {
            loggedBaseLayerMatrix = true;
            LOGGER.info("RIA base plan: placements={} coarse={} level={} tileWorld={} camera=({}, {}) view={}x{}",
                    placements.size(), placements.size() - fine.size(),
                    map.levelForPixelsPerBlock(scale),
                    map.tileWorldSize(map.levelForPixelsPerBlock(scale)), cameraX, cameraZ, width, height);
        }
        if (placements.isEmpty()) {
            return;
        }
        // Request the current (fine) level before coarse fallback tiles so zooming in never
        // spends the per-frame request budget on low-resolution parents.
        for (MapViewPlanner.TilePlacement placement : fine) {
            runtime.tiles().texture(new TileKey(placement.level(), placement.tileX(), placement.tileY()));
        }
        if (!loggedBasePose) {
            loggedBasePose = true;
            LOGGER.info("RIA base pose={} scale={} cam=({}, {}) view={}x{}", pose.last().pose(),
                    scale, cameraX, cameraZ, width, height);
        }
        MultiTextureRenderTypeRenderer renderer = null;
        boolean rendererReleased = false;
        pose.pushPose();
        try {
            pose.scale((float) (1.0 / scale), (float) (1.0 / scale), 1.0f);
            if (!loggedBaseLayerMatrix) {
                loggedBaseLayerMatrix = true;
                LOGGER.info("RIA base layer matrix={} scale={} viewport={}x{} tiles={}",
                        pose.last().pose(), scale, width, height, placements.size());
            }
            Matrix4f matrix = new Matrix4f(pose.last().pose());
            for (MapViewPlanner.TilePlacement placement : placements) {
                int drawLevel = placement.level();
                int drawX = placement.tileX();
                int drawY = placement.tileY();
                float u0 = 0.0f;
                float v0 = 0.0f;
                float u1 = 1.0f;
                float v1 = 1.0f;
                Optional<TileRepository.TileTexture> tile = runtime.tiles().texture(
                        new TileKey(drawLevel, drawX, drawY));
                if (tile.isEmpty()) {
                    // Dynmap-style fallback: use the parent tile sub-region while the exact
                    // level is still loading, so the viewport never goes black.
                    for (int level = drawLevel + 1; level <= map.maxLevel(); level++) {
                        int levelsUp = level - drawLevel;
                        int span = 1 << levelsUp;
                        int parentX = drawX >> levelsUp;
                        int parentY = drawY >> levelsUp;
                        tile = runtime.tiles().texture(new TileKey(level, parentX, parentY));
                        if (tile.isPresent()) {
                            int relX = drawX - (parentX << levelsUp);
                            int relY = drawY - (parentY << levelsUp);
                            u0 = relX / (float) span;
                            v0 = relY / (float) span;
                            u1 = (relX + 1) / (float) span;
                            v1 = (relY + 1) / (float) span;
                            break;
                        }
                    }
                }
                if (tile.isEmpty()) {
                    continue;
                }
                AbstractTexture texture = minecraft.getTextureManager().getTexture(tile.get().id());
                Object textureView = TextureHacks.textureView(texture);
                if (textureView == null) {
                    continue;
                }
                if (renderer == null) {
                    renderer = rendererProvider.getRenderer(CustomRenderTypes.GUI_BILINEAR);
                }
                float x = (float) (placement.left() - width / 2.0);
                float topY = (float) (placement.top() - height / 2.0);
                float bottomY = (float) (placement.bottom() - height / 2.0);
                float w = (float) (placement.right() - placement.left());
                drawBaseTile(matrix, renderer, textureView, x, topY, bottomY, w, u0, v0, u1, v1);
            }
            if (renderer != null) {
                rendererProvider.draw(renderer);
                rendererReleased = true;
            }
        } catch (Throwable failure) {
            LOGGER.error("RIA base layer draw failed", failure);
        } finally {
            pose.popPose();
            if (renderer != null && !rendererReleased) {
                try {
                    rendererProvider.draw(renderer);
                } catch (Throwable releaseFailure) {
                    LOGGER.debug("Failed to release base layer renderer", releaseFailure);
                }
            }
        }
    }

    private static void drawBaseTile(Matrix4f matrix, MultiTextureRenderTypeRenderer renderer,
                                     Object texture, float x, float topY, float bottomY,
                                     float width, float u0, float v0, float u1, float v1) {
        VertexConsumer buffer = TextureHacks.begin(renderer, texture);
        float y0 = bottomY;
        float y1 = topY;
        buffer.addVertex(matrix, x, y0, 0.0f).setColor(1.0f, 1.0f, 1.0f, 1.0f).setUv(u0, v1);
        buffer.addVertex(matrix, x + width, y0, 0.0f).setColor(1.0f, 1.0f, 1.0f, 1.0f).setUv(u1, v1);
        buffer.addVertex(matrix, x + width, y1, 0.0f).setColor(1.0f, 1.0f, 1.0f, 1.0f).setUv(u1, v0);
        buffer.addVertex(matrix, x, y1, 0.0f).setColor(1.0f, 1.0f, 1.0f, 1.0f).setUv(u0, v0);
    }

    public void refreshVisibleTiles() {
        RiaRuntime current = runtime;
        WorldView view = lastWorldView;
        if (current == null || current.map() == null || current.tiles() == null || view == null) {
            return;
        }
        java.util.Set<TileKey> keys = new java.util.HashSet<>();
        for (MapViewPlanner.TilePlacement placement : MapViewPlanner.planTiles(view, current.map(), 220)) {
            keys.add(new TileKey(placement.level(), placement.tileX(), placement.tileY()));
        }
        for (MapViewPlanner.TilePlacement placement : MapViewPlanner.planTilesAtLevel(
                view, current.map(), current.map().maxLevel(), 256)) {
            keys.add(new TileKey(placement.level(), placement.tileX(), placement.tileY()));
        }
        current.tiles().refresh(keys);
        LOGGER.info("RIA refresh requested for {} visible tiles", keys.size());
    }

    public WikiImageRepository wikiImages() {
        return wikiImages;
    }

    private void drawMarkers(GuiGraphicsExtractor graphics,
                             List<MapViewPlanner.MarkerPlacement> markers,
                             MarkerIconRepository icons) {
        // Deprecated: markers are now native Xaero waypoints.
    }

    private static boolean isLeftButton(int button) {
        String version = FabricLoader.getInstance().getModContainer("minecraft")
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("");
        // 26.3's ScreenMouseEvents reports GLFW's 1-based button id (left = 1).
        return version.startsWith("26.3") ? button == 1 : button == 0;
    }

    public double normalizeMouseX(double x) {
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        int scale = Math.max(1, minecraft.getWindow().getGuiScale());
        return x > guiWidth + 1 ? x / scale : x;
    }

    public double normalizeMouseY(double y) {
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        int scale = Math.max(1, minecraft.getWindow().getGuiScale());
        return y > guiHeight + 1 ? y / scale : y;
    }

    public boolean handleScreenClick(Object screen, double mouseX, double mouseY, int button) {
        if (button != 0 || !(screen instanceof xaero.map.gui.GuiMap map)) {
            return false;
        }
        double x = normalizeMouseX(mouseX);
        double y = normalizeMouseY(mouseY);
        LOGGER.info("RIA handleScreenClick: screen={} raw=({}, {}) normalized=({}, {}) card={} toolbar={}",
                screen.getClass().getSimpleName(), mouseX, mouseY, x, y,
                isCardOver(x, y), isToolbarOver(x, y));
        if (isCardOver(x, y) || isToolbarOver(x, y)) {
            boolean handled = handleWorldMapClick(x, y, button);
            LOGGER.info("RIA UI click handled={} at ({}, {})", handled, x, y);
            return handled;
        }
        var viewed = ((wander.riamap.client.mixin.GuiMapAccessor) map).riaMap$getViewed();
        LOGGER.info("RIA map click: viewed={} element={}", viewed != null,
                viewed == null || viewed.getElement() == null ? "null"
                        : viewed.getElement().getClass().getName());
        if (viewed == null || !(viewed.getElement() instanceof xaero.map.mods.gui.Waypoint waypoint)) {
            return false;
        }
        wander.riamap.client.render.RiaWaypoint source = null;
        if (waypoint instanceof wander.riamap.client.render.RiaMapWaypoint mapWaypoint) {
            source = mapWaypoint.source();
        } else if (waypoint.getOriginal() instanceof wander.riamap.client.render.RiaWaypoint original) {
            source = original;
        }
        if (source == null) {
            return false;
        }
        LOGGER.info("RIA screen waypoint clicked: '{}'", source.pageTitle());
        ((wander.riamap.client.mixin.GuiMapAccessor) map).riaMap$setCameraDestination(
                new int[]{(int) Math.floor(source.getX()), (int) Math.floor(source.getZ())});
        minecraft.getSoundManager().play(
                net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                        net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
        openWiki(source.pageTitle(), source.icon());
        return true;
    }

    public boolean isCardOver(double mouseX, double mouseY) {
        return cardOverlay.isOver(mouseX, mouseY);
    }

    public boolean isToolbarOver(double mouseX, double mouseY) {
        return toolbar.isOver(mouseX, mouseY);
    }

    public boolean handleWorldMapClick(double mouseX, double mouseY, int button) {
        if (toolbar.isOver(mouseX, mouseY)) {
            return toolbar.click(mouseX, mouseY, button);
        }
        if (cardOverlay.click(mouseX, mouseY, button)) {
            return true;
        }
        return toolbar.click(mouseX, mouseY, button);
    }

    public boolean handleWorldMapScroll(double mouseX, double mouseY, double amount) {
        return cardOverlay.scroll(mouseX, mouseY, amount);
    }

    public boolean handleKey(int keyCode) {
        if (keyCode == 256) {
            if (cardOverlay.isOpen()) {
                cardOverlay.close();
                return true;
            }
            return toolbar.escape();
        }
        return false;
    }

    public void clearScreenState() {
        cardOverlay.close();
        lastWorldView = null;
    }

    public List<xaero.common.minimap.waypoints.Waypoint> collectWaypoints() {
        RiaRuntime current = runtime;
        if (current == null) {
            return List.of();
        }
        return new java.util.ArrayList<>(current.visibleWaypoints());
    }

    public List<RiaWaypoint> worldMapWaypoints() {
        RiaRuntime current = runtime;
        if (current == null) {
            return List.of();
        }
        return current.visibleWaypoints();
    }

    public List<RiaMapWaypoint> mapWaypoints() {
        RiaRuntime current = runtime;
        return current == null ? List.of() : current.visibleMapWaypoints();
    }

    public net.minecraft.resources.Identifier iconId(String icon) {
        RiaRuntime current = runtime;
        return current == null || current.icons() == null ? null : current.icons().iconId(icon);
    }

    public List<DynmapMarkerLayer> layers() {
        RiaRuntime current = runtime;
        return current == null ? List.of() : current.layers();
    }

    public int iconTextureSize(net.minecraft.resources.Identifier id) {
        RiaRuntime current = runtime;
        return current == null || current.icons() == null ? 32 : current.icons().iconTextureSize(id);
    }

    public XaeroIcon xaeroIcon(String icon) {
        RiaRuntime current = runtime;
        if (current == null || current.icons() == null) {
            return null;
        }
        return current.icons().xaeroIcon(icon);
    }

    public void openWiki(String title, String icon) {
        if (config.wikiCardsEnabled) {
            cardOverlay.open(title, icon);
        }
    }

    public void openWiki(String title) {
        openWiki(title, "");
    }

    // ---------------------------------------------------------------------------------------------
    // Xaero minimap bridge
    // ---------------------------------------------------------------------------------------------

    public void renderMinimap(GuiGraphicsExtractor graphics, double playerX, double playerZ,
                              int left, int top, int size, int screenWidth, int screenHeight,
                              double xaeroZoom, boolean circular) {
        if (!config.enabled || runtime == null || !config.minimapOverlay || runtime.map() == null) {
            return;
        }
        double safeZoom = Double.isFinite(xaeroZoom) && xaeroZoom > 0 ? xaeroZoom : 1.0;
        double scale = size / (128.0 * safeZoom);
        double centerX = playerX - (left + size / 2.0 - screenWidth / 2.0) / scale;
        double centerZ = playerZ - (top + size / 2.0 - screenHeight / 2.0) / scale;
        WorldView view = new WorldView(centerX, centerZ, scale, screenWidth, screenHeight);
        DynmapMap map = runtime.map();
        List<MapViewPlanner.TilePlacement> placements = MapViewPlanner.planTiles(view, map, 64);
        graphics.enableScissor(left, top, left + size, top + size);
        try {
            for (MapViewPlanner.TilePlacement placement : placements) {
                Optional<TileRepository.TileTexture> texture = runtime.tiles().texture(
                        new TileKey(placement.level(), placement.tileX(), placement.tileY()));
                if (texture.isEmpty()) {
                    continue;
                }
                Identifier id = texture.get().id();
                int tileLeft = (int) Math.floor(placement.left());
                int tileTop = (int) Math.floor(placement.top());
                int tileRight = (int) Math.ceil(placement.right());
                int tileBottom = (int) Math.ceil(placement.bottom());
                if (circular) {
                    drawCircularTile(graphics, id, tileLeft, tileTop, tileRight, tileBottom,
                            left, top, size);
                } else {
                    graphics.blit(id, tileLeft, tileTop, tileRight, tileBottom,
                            0.0f, 1.0f, 0.0f, 1.0f);
                }
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private void drawCircularTile(GuiGraphicsExtractor graphics, Identifier id, int tileLeft,
                                  int tileTop, int tileRight, int tileBottom,
                                  int left, int top, int size) {
        double centerX = left + size / 2.0;
        double centerY = top + size / 2.0;
        double radius = size / 2.0;
        int startY = Math.max(tileTop, top);
        int endY = Math.min(tileBottom, top + size);
        for (int y = startY; y < endY; y += 2) {
            double dy = y + 1 - centerY;
            if (Math.abs(dy) >= radius) {
                continue;
            }
            double half = Math.sqrt(radius * radius - dy * dy);
            int rowLeft = (int) Math.max(tileLeft, Math.floor(centerX - half));
            int rowRight = (int) Math.min(tileRight, Math.ceil(centerX + half));
            if (rowRight <= rowLeft) {
                continue;
            }
            graphics.enableScissor(rowLeft, y, rowRight, Math.min(y + 2, endY));
            try {
                graphics.blit(id, tileLeft, tileTop, tileRight, tileBottom, 0.0f, 1.0f, 0.0f, 1.0f);
            } finally {
                graphics.disableScissor();
            }
        }
    }

    // ---------------------------------------------------------------------------------------------

    private String serverName() {
        ServerData server = minecraft.getCurrentServer();
        return server == null || server.name == null ? "" : server.name;
    }

    private String serverAddress() {
        ServerData server = minecraft.getCurrentServer();
        if (server == null || server.ip == null) {
            return "";
        }
        return server.ip;
    }

    private String dimensionId() {
        if (minecraft.player == null) {
            return "";
        }
        return minecraft.player.level().dimension().identifier().toString();
    }

    private boolean isRiaDimension() {
        String dimension = dimensionId().toLowerCase(java.util.Locale.ROOT);
        return dimension.endsWith(":overworld") || dimension.equals("overworld");
    }
}

