package wander.riamap.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaIconRegistry;
import xaero.map.element.MapElementGraphics;
import xaero.map.icon.XaeroIcon;
import xaero.map.mods.gui.WaypointSymbolCreator;

/** Replaces Xaero's character symbol with the original Dynmap marker icon for RIA waypoints. */
@Mixin(value = WaypointSymbolCreator.class, remap = false)
public abstract class WaypointSymbolCreatorMixin {
    @Inject(method = "getSymbolTexture", at = @At("HEAD"), cancellable = true, remap = false,
            require = 1, expect = 1)
    private void riaMap$customIcon(MapElementGraphics graphics, String symbol,
                                   CallbackInfoReturnable<XaeroIcon> callback) {
        String icon = RiaIconRegistry.icon(symbol);
        if (icon == null) {
            return;
        }
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return;
        }
        XaeroIcon xaeroIcon = client.xaeroIcon(icon);
        if (xaeroIcon != null) {
            callback.setReturnValue(xaeroIcon);
        }
    }
}
