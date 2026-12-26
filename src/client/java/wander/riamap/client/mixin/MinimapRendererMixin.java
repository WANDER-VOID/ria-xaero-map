package wander.riamap.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wander.riamap.client.RiaMapClient;
import xaero.common.HudMod;
import xaero.hud.minimap.common.config.option.MinimapProfiledConfigOptions;
import xaero.hud.minimap.module.MinimapRenderer;
import xaero.hud.minimap.module.MinimapSession;
import xaero.hud.render.module.ModuleRenderContext;

/**
 * Draws the RIA base map below Xaero's minimap frame/icons/waypoints. Injecting before
 * {@code renderOutsidePip} mirrors the reference mod's proven hook.
 */
@Mixin(value = MinimapRenderer.class, remap = false)
public abstract class MinimapRendererMixin {
    @Inject(
            method = "render",
            at = @At(value = "INVOKE",
                    target = "Lxaero/common/minimap/render/MinimapRenderer;renderOutsidePip",
                    shift = At.Shift.BEFORE),
            remap = false, require = 1, expect = 1
    )
    private void riaMap$renderOverlay(MinimapSession session, ModuleRenderContext renderContext,
                                      GuiGraphicsExtractor graphics, float partialTicks,
                                      CallbackInfo callback) {
        RiaMapClient client = RiaMapClient.get();
        Minecraft minecraft = Minecraft.getInstance();
        if (client == null || minecraft.player == null) {
            return;
        }
        try {
            client.renderMinimap(graphics, minecraft.player.getX(), minecraft.player.getZ(),
                    renderContext.x, renderContext.y, renderContext.w,
                    renderContext.screenWidth, renderContext.screenHeight,
                    session.getProcessor().getMinimapZoom(), isCircular());
        } catch (Throwable failure) {
            RiaMapClient.LOGGER.error("Minimap overlay failed", failure);
        }
    }

    private static boolean isCircular() {
        try {
            Integer shape = HudMod.INSTANCE.getHudConfigs().getClientConfigManager()
                    .getEffective(MinimapProfiledConfigOptions.SHAPE);
            return shape == null || shape == 0;
        } catch (Throwable ignored) {
            return true;
        }
    }
}
