package wander.riamap.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import xaero.map.element.HoveredMapElementHolder;
import xaero.map.gui.GuiMap;

@Mixin(value = GuiMap.class, remap = false)
public interface GuiMapAccessor {
    @Accessor(value = "viewed", remap = false)
    HoveredMapElementHolder<?, ?> riaMap$getViewed();

    @Accessor(value = "cameraDestination", remap = false)
    void riaMap$setCameraDestination(int[] destination);
}
