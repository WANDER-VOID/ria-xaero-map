package wander.riamap.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import wander.riamap.client.RiaMapClient;
import xaero.common.minimap.waypoints.Waypoint;
import xaero.hud.minimap.waypoint.WaypointCollector;

import java.util.List;

/** Feeds RIA markers into Xaero's waypoint collector so they render as native waypoints. */
@Mixin(value = WaypointCollector.class, remap = false)
public abstract class WaypointCollectorMixin {
    @Inject(method = "collect", at = @At("HEAD"), remap = false, require = 1, expect = 1)
    private void riaMap$collect(List<Waypoint> destination, CallbackInfo callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return;
        }
        List<Waypoint> riaWaypoints = client.collectWaypoints();
        if (!riaWaypoints.isEmpty()) {
            destination.addAll(riaWaypoints);
        }
    }
}
