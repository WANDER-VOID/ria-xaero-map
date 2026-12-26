package wander.riamap.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.render.RiaMapWaypoint;
import xaero.map.mods.gui.Waypoint;
import xaero.map.mods.gui.WaypointReader;
import xaero.map.mods.gui.WaypointRenderContext;

/** Makes RIA's 32x32 icon hitbox match the icon instead of Xaero's flag-sized hitbox. */
@Mixin(value = WaypointReader.class, remap = false)
public abstract class WaypointReaderMixin {
    @Inject(method = "getInteractionBoxLeft", at = @At("RETURN"), cancellable = true,
            remap = false, require = 1, expect = 1)
    private void riaMap$left(Waypoint waypoint, WaypointRenderContext context, float partialTicks,
                             CallbackInfoReturnable<Integer> callback) {
        if (waypoint instanceof RiaMapWaypoint) {
            callback.setReturnValue(-16);
        }
    }

    @Inject(method = "getInteractionBoxRight", at = @At("RETURN"), cancellable = true,
            remap = false, require = 1, expect = 1)
    private void riaMap$right(Waypoint waypoint, WaypointRenderContext context, float partialTicks,
                              CallbackInfoReturnable<Integer> callback) {
        if (waypoint instanceof RiaMapWaypoint) {
            callback.setReturnValue(16);
        }
    }

    @Inject(method = "getInteractionBoxTop", at = @At("RETURN"), cancellable = true,
            remap = false, require = 1, expect = 1)
    private void riaMap$top(Waypoint waypoint, WaypointRenderContext context, float partialTicks,
                            CallbackInfoReturnable<Integer> callback) {
        if (waypoint instanceof RiaMapWaypoint) {
            callback.setReturnValue(-16);
        }
    }

    @Inject(method = "getInteractionBoxBottom", at = @At("RETURN"), cancellable = true,
            remap = false, require = 1, expect = 1)
    private void riaMap$bottom(Waypoint waypoint, WaypointRenderContext context, float partialTicks,
                               CallbackInfoReturnable<Integer> callback) {
        if (waypoint instanceof RiaMapWaypoint) {
            callback.setReturnValue(16);
        }
    }
}
