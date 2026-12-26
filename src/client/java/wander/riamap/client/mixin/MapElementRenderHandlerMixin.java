package wander.riamap.client.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.RiaMapClient;
import xaero.map.element.HoveredMapElementHolder;
import xaero.map.element.MapElementGraphics;
import xaero.map.element.MapElementRenderHandler;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRendererProvider;
import xaero.map.gui.GuiMap;
import xaero.lib.client.graphics.XaeroBufferProvider;

/**
 * Injects the RIA base-map tiles into Xaero's map FBO right before Xaero draws its map elements
 * (waypoints, players, claims). This keeps waypoints and all other Xaero elements above our tiles.
 */
@Mixin(value = MapElementRenderHandler.class, remap = false)
public abstract class MapElementRenderHandlerMixin {
    @Shadow(remap = false)
    protected MapElementGraphics guiGraphics;
    @org.spongepowered.asm.mixin.Unique
    private int hookTicker;

    @Inject(method = "render", at = @At("HEAD"), remap = false, require = 1, expect = 1)
    private void riaMap$renderBaseLayer(GuiMap mapScreen, XaeroBufferProvider bufferProvider,
                                        MultiTextureRenderTypeRendererProvider rendererProvider,
                                        double cameraX, double cameraZ, int width, int height,
                                        double screenSizeBasedScale, double scale,
                                        double playerDimDiv, double mouseX, double mouseZ,
                                        float brightness, boolean cave,
                                        HoveredMapElementHolder<?, ?> oldHovered,
                                        Minecraft minecraft, float partialTicks,
                                        CallbackInfoReturnable<HoveredMapElementHolder<?, ?>> callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return;
        }
        if (++hookTicker % 120 == 0) {
            RiaMapClient.LOGGER.info("RIA map element hook heartbeat #{}", hookTicker);
        }
        RiaMapClient.logBaseLayerHook();
        try {
            client.renderWorldMapBaseLayer(rendererProvider, guiGraphics.pose(),
                    cameraX, cameraZ, scale, width, height);
        } catch (Throwable failure) {
            RiaMapClient.LOGGER.error("World map base layer failed", failure);
        }
    }
}
