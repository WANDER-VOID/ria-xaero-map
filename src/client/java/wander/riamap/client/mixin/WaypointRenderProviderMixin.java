package wander.riamap.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaMapWaypoint;
import xaero.map.element.render.ElementRenderLocation;
import xaero.map.mods.gui.Waypoint;
import xaero.map.mods.gui.WaypointRenderContext;
import xaero.map.mods.gui.WaypointRenderProvider;

import java.util.Collections;
import java.util.Iterator;

/** Same approach as MapLink: append custom map elements to Xaero's fullscreen waypoint provider. */
@Mixin(value = WaypointRenderProvider.class, remap = false)
public abstract class WaypointRenderProviderMixin {
    @Unique
    private Iterator<RiaMapWaypoint> riaMap$iterator;
    @Unique
    private boolean riaMap$originalHadNext;
    @Unique
    private boolean riaMap$logged;
    @Unique
    private int riaMap$lastCount = -1;

    @Inject(method = "begin*", at = @At("HEAD"), remap = false, require = 1, expect = 1)
    private void riaMap$begin(ElementRenderLocation location, WaypointRenderContext context,
                              CallbackInfo callback) {
        RiaMapClient client = RiaMapClient.get();
        java.util.List<wander.riamap.client.render.RiaMapWaypoint> list = client == null
                ? java.util.List.of() : client.mapWaypoints();
        riaMap$iterator = list.iterator();
        if (riaMap$lastCount != list.size()) {
            riaMap$lastCount = list.size();
            RiaMapClient.LOGGER.info("RIA fullscreen provider begin: {} waypoints", list.size());
        }
    }

    @Inject(method = "hasNext*", at = @At("RETURN"), cancellable = true, remap = false,
            require = 1, expect = 1)
    private void riaMap$hasNext(ElementRenderLocation location, WaypointRenderContext context,
                                CallbackInfoReturnable<Boolean> callback) {
        riaMap$originalHadNext = callback.getReturnValue();
        callback.setReturnValue(riaMap$originalHadNext || riaMap$iterator.hasNext());
    }

    @Inject(method = "getNext*", at = @At("HEAD"), cancellable = true, remap = false,
            require = 1, expect = 1)
    private void riaMap$getNext(ElementRenderLocation location, WaypointRenderContext context,
                                CallbackInfoReturnable<Waypoint> callback) {
        if (riaMap$originalHadNext) {
            riaMap$originalHadNext = false;
            return;
        }
        if (riaMap$iterator.hasNext()) {
            callback.setReturnValue(riaMap$iterator.next());
        }
    }

    @Inject(method = "end*", at = @At("HEAD"), remap = false, require = 1, expect = 1)
    private void riaMap$end(ElementRenderLocation location, WaypointRenderContext context,
                            CallbackInfo callback) {
        riaMap$originalHadNext = false;
        riaMap$iterator = null;
    }
}
