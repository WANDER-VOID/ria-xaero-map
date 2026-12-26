package wander.riamap.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.RenderPipelines;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import wander.riamap.client.RiaMapClient;
import wander.riamap.client.render.RiaMapWaypoint;
import xaero.map.element.MapElementGraphics;
import xaero.map.icon.XaeroIcon;
import xaero.map.mods.gui.Waypoint;
import xaero.map.mods.gui.WaypointRenderer;
import xaero.map.mods.gui.WaypointSymbolCreator;

/**
 * MapLink-style custom icon: wrap the actual {@code getSymbolTexture} call and return the
 * Dynmap icon for RIA map waypoints. The enclosing waypoint is passed as an extra handler arg.
 */
@Mixin(value = WaypointRenderer.class, remap = false)
public abstract class WaypointRendererMixin {
    private boolean logged;

    @Inject(method = "renderElementShadow", at = @At("HEAD"), cancellable = true,
            remap = false, require = 1, expect = 1)
    private void riaMap$noShadow(Waypoint waypoint, boolean hovered, float optionalScale,
                                 double partialX, double partialY,
                                 xaero.map.element.render.ElementRenderInfo renderInfo,
                                 MapElementGraphics graphics,
                                 xaero.lib.client.graphics.XaeroBufferProvider bufferProvider,
                                 xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRendererProvider rendererProvider,
                                 CallbackInfo callback) {
        if (waypoint instanceof RiaMapWaypoint) {
            callback.cancel();
        }
    }

    @Inject(method = "renderElement", at = @At("HEAD"), cancellable = true,
            remap = false, require = 1, expect = 1)
    private void riaMap$renderIconOnly(Waypoint waypoint, boolean hovered, double depth,
                                       float scale, double partialX, double partialY,
                                       xaero.map.element.render.ElementRenderInfo renderInfo,
                                       MapElementGraphics graphics,
                                       xaero.lib.client.graphics.XaeroBufferProvider bufferProvider,
                                       xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRendererProvider rendererProvider,
                                       CallbackInfoReturnable<Boolean> callback) {
        if (!(waypoint instanceof RiaMapWaypoint riaWaypoint)) {
            return;
        }
        RiaMapClient client = RiaMapClient.get();
        if (client == null) {
            return;
        }
        net.minecraft.resources.Identifier id = client.iconId(riaWaypoint.source().icon());
        if (id == null) {
            return;
        }
        int textureSize = client.iconTextureSize(id);
        PoseStack pose = graphics.pose();
        pose.pushPose();
        try {
            pose.translate((float) partialX, (float) partialY - (hovered ? 1.0f : 0.0f), 0.0f);
            float mapScale = 1.0f / Math.max(0.0001f, scale);
            float iconScale = 32.0f / textureSize;
            pose.scale(mapScale * iconScale, mapScale * iconScale, 1.0f);
            graphics.blit(id, -textureSize / 2, -textureSize / 2, 0, textureSize,
                    textureSize, textureSize, textureSize, 0, textureSize,
                    RenderPipelines.GUI_TEXTURED);
        } finally {
            pose.popPose();
        }
        callback.setReturnValue(false);
        callback.cancel();
    }
    @WrapOperation(
            method = "renderElement*",
            at = @At(value = "INVOKE",
                    target = "Lxaero/map/mods/gui/WaypointSymbolCreator;getSymbolTexture(Lxaero/map/element/MapElementGraphics;Ljava/lang/String;)Lxaero/map/icon/XaeroIcon;"),
            remap = false, require = 1, expect = 1
    )
    private XaeroIcon riaMap$customIcon(WaypointSymbolCreator creator, MapElementGraphics graphics,
                                        String symbol, Operation<XaeroIcon> original, Waypoint waypoint) {
        if (waypoint instanceof RiaMapWaypoint riaWaypoint) {
            RiaMapClient client = RiaMapClient.get();
            if (client != null) {
                XaeroIcon icon = client.xaeroIcon(riaWaypoint.source().icon());
                if (!logged) {
                    logged = true;
                    RiaMapClient.LOGGER.info("RIA custom icon first: {} -> {}", riaWaypoint.source().icon(),
                            icon != null);
                }
                if (icon != null) {
                    return icon;
                }
            }
        }
        return original.call(creator, graphics, symbol);
    }

    @ModifyExpressionValue(method = "renderElement*", at = @At(value = "INVOKE",
            target = "Lxaero/map/mods/gui/Waypoint;getSymbol()Ljava/lang/String;", ordinal = 0),
            remap = false, require = 1, expect = 1)
    private String riaMap$symbol(String original, Waypoint waypoint) {
        // MapLink uses a blank-ish placeholder so the icon is the only visible marker.
        return waypoint instanceof RiaMapWaypoint ? " " : original;
    }

    @ModifyVariable(method = "renderElement*", at = @At("STORE"), ordinal = 1,
            name = "renderBackground", remap = false, require = 1, expect = 1)
    private boolean riaMap$background(boolean original, Waypoint waypoint, boolean hovered) {
        return waypoint instanceof RiaMapWaypoint ? hovered : original;
    }

    @WrapOperation(method = "renderElement*", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(FFF)V", ordinal = 1),
            remap = false, require = 1, expect = 1)
    private static void riaMap$iconTranslate(PoseStack poseStack, float x, float y, float z,
                                             Operation<Void> original, Waypoint waypoint,
                                             boolean hovered) {
        if (waypoint instanceof RiaMapWaypoint) {
            original.call(poseStack, -15.0f, hovered ? -41.0f : -12.0f, z);
        } else {
            original.call(poseStack, x, y, z);
        }
    }

    @WrapOperation(method = "renderElement*", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/vertex/PoseStack;scale(FFF)V", ordinal = 1),
            remap = false, require = 1, expect = 1)
    private static void riaMap$iconScale(PoseStack poseStack, float x, float y, float z,
                                         Operation<Void> original, Waypoint waypoint,
                                         boolean hovered) {
        if (waypoint instanceof RiaMapWaypoint) {
            original.call(poseStack, 0.9f, 0.9f, z);
        } else {
            original.call(poseStack, x, y, z);
        }
    }
}
