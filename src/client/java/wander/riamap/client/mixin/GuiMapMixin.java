package wander.riamap.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaMapWaypoint;
import wander.riamap.client.render.RiaWaypoint;
import xaero.map.element.HoveredMapElementHolder;
import xaero.map.gui.GuiMap;

/**
 * Hooks the top-most GUI pass of Xaero's world map. {@code renderPreDropdown} runs after the map
 * surface and Xaero's own UI have been extracted, which is exactly where an add-on overlay belongs.
 */
@Mixin(value = GuiMap.class, remap = false)
public abstract class GuiMapMixin {
    @Shadow(remap = false)
    private double cameraX;
    @Shadow(remap = false)
    private double cameraZ;
    @Shadow(remap = false)
    private double scale;
    @Shadow(remap = false)
    private int[] cameraDestination;
    @Shadow(remap = false)
    private double screenScale;
    @Shadow(remap = false)
    private HoveredMapElementHolder<?, ?> viewed;

    @Inject(method = "renderPreDropdown", at = @At("HEAD"), remap = false, require = 1, expect = 1)
    private void riaMap$renderOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                       float partialTicks, CallbackInfo callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client == null || client.minecraft().getWindow() == null) {
            return;
        }
        try {
            client.renderWorldMap(graphics, cameraX, cameraZ, scale, screenScale,
                    client.minecraft().getWindow().getGuiScaledWidth(),
                    client.minecraft().getWindow().getGuiScaledHeight(), mouseX, mouseY);
        } catch (Throwable failure) {
            RiaMapClient.LOGGER.error("World map overlay failed", failure);
        }
    }

    @Inject(method = "mouseScrolled", at = @At("HEAD"), cancellable = true, remap = false,
            require = 1, expect = 1)
    private void riaMap$mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical,
                                      CallbackInfoReturnable<Boolean> callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client != null && client.handleWorldMapScroll(mouseX, mouseY, vertical)) {
            callback.setReturnValue(true);
        }
    }

    @Inject(method = "keyPressed", at = @At("HEAD"), cancellable = true, remap = false,
            require = 1, expect = 1)
    private void riaMap$keyPressed(KeyEvent event, CallbackInfoReturnable<Boolean> callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client != null && client.handleKey(event.key())) {
            callback.setReturnValue(true);
        }
    }

    @Inject(method = "removed", at = @At("TAIL"), remap = false, require = 1, expect = 1)
    private void riaMap$removed(CallbackInfo callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client != null) {
            client.clearScreenState();
        }
    }
}
