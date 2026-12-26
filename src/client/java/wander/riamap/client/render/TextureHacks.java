package wander.riamap.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import xaero.map.graphics.renderer.multitexture.MultiTextureRenderTypeRenderer;

import java.lang.reflect.Method;

/**
 * Cross-26.x texture bridge. Minecraft 26.3 moved the GPU texture classes to a different package;
 * the mod is compiled against 26.2 and calls these methods reflectively so one jar keeps working.
 */
public final class TextureHacks {
    private TextureHacks() {
    }

    public static Object textureView(AbstractTexture texture) {
        if (texture == null) {
            return null;
        }
        try {
            Method method = texture.getClass().getMethod("getTextureView");
            return method.invoke(texture);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return null;
        }
    }

    public static VertexConsumer begin(MultiTextureRenderTypeRenderer renderer, Object textureView) {
        if (renderer == null || textureView == null) {
            throw new IllegalArgumentException("renderer/texture missing");
        }
        try {
            // The parameter type differs between 26.2 (GpuTextureView) and 26.3 (a moved type),
            // and the runtime object is often a concrete backend class. Match by assignability.
            for (Method method : renderer.getClass().getMethods()) {
                if (!method.getName().equals("begin") || method.getParameterCount() != 1) {
                    continue;
                }
                Class<?> parameter = method.getParameterTypes()[0];
                if (parameter.isInstance(textureView)) {
                    return (VertexConsumer) method.invoke(renderer, textureView);
                }
            }
            throw new NoSuchMethodException("begin(" + textureView.getClass().getName() + ")");
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to begin Xaero multi-texture renderer", failure);
        }
    }
}
