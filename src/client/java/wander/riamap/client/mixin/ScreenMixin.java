package wander.riamap.client.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaMapWaypoint;
import wander.riamap.client.render.RiaWaypoint;
import xaero.map.element.HoveredMapElementHolder;
import xaero.map.gui.GuiMap;
import xaero.map.mods.gui.Waypoint;

/** Screen-level fallback ensures clicks work on both 26.2 and 26.3. */
@Mixin(value = Screen.class, remap = false)
public abstract class ScreenMixin {
    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true, remap = false,
            require = 1, expect = 1)
    private void riaMap$screenClick(MouseButtonEvent event, boolean doubleClick,
                                    CallbackInfoReturnable<Boolean> callback) {
        if (!((Object) this instanceof GuiMap)) {
            return;
        }
        RiaMapClient client = RiaMapClient.get();
        if (client == null || event.button() != 0) {
            return;
        }
        double mouseX = client.normalizeMouseX(event.x());
        double mouseY = client.normalizeMouseY(event.y());
        if (client.isCardOver(mouseX, mouseY) || client.isToolbarOver(mouseX, mouseY)) {
            client.handleWorldMapClick(mouseX, mouseY, event.button());
            callback.setReturnValue(true);
            return;
        }
        HoveredMapElementHolder<?, ?> viewed = ((GuiMapAccessor) this).riaMap$getViewed();
        if (viewed == null || !(viewed.getElement() instanceof Waypoint waypoint)) {
            return;
        }
        RiaWaypoint source = null;
        if (waypoint instanceof RiaMapWaypoint mapWaypoint) {
            source = mapWaypoint.source();
        } else if (waypoint.getOriginal() instanceof RiaWaypoint original) {
            source = original;
        }
        if (source == null) {
            return;
        }
        RiaMapClient.LOGGER.info("RIA waypoint clicked: '{}'", source.pageTitle());
        ((GuiMapAccessor) this).riaMap$setCameraDestination(new int[]{
                (int) Math.floor(source.getX()), (int) Math.floor(source.getZ())});
        Minecraft.getInstance().getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
        client.openWiki(source.pageTitle(), source.icon());
        callback.setReturnValue(true);
    }
}
