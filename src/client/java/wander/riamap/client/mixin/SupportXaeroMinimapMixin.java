package wander.riamap.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaWaypoint;
import xaero.common.minimap.waypoints.Waypoint;
import xaero.map.mods.SupportXaeroMinimap;

import java.util.ArrayList;
import java.util.List;

/**
 * Xaero's fullscreen map does not use {@code WaypointCollector}; it iterates
 * {@code SupportXaeroMinimap.getWaypoints()}. Append the RIA waypoints there so they render on the
 * world map as well as on the minimap/HUD.
 */
@Mixin(value = SupportXaeroMinimap.class, remap = false)
public abstract class SupportXaeroMinimapMixin {
    @Inject(method = "getWaypoints", at = @At("RETURN"), remap = false, require = 1, expect = 1)
    private void riaMap$appendWaypoints(CallbackInfoReturnable<ArrayList<xaero.map.mods.gui.Waypoint>> callback) {
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return;
        }
        List<RiaWaypoint> ours = client.worldMapWaypoints();
        ArrayList<xaero.map.mods.gui.Waypoint> list = callback.getReturnValue();
        if (list == null || ours.isEmpty()) {
            return;
        }
        for (RiaWaypoint riaWaypoint : ours) {
            boolean present = false;
            for (xaero.map.mods.gui.Waypoint existing : list) {
                Object original = existing.getOriginal();
                if (original == riaWaypoint) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                list.add(((SupportXaeroMinimap) (Object) this)
                        .convertWaypoint((Waypoint) riaWaypoint, false, "RIA", 1.0));
            }
        }
    }
}
