package wander.riamap.client.render;

import com.mojang.blaze3d.platform.NativeImage;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * Minecraft's {@link NativeImage#read(byte[])} only handles PNG. RIA's flat Dynmap map is JPEG,
 * so decode with ImageIO and re-encode to PNG for the native image loader.
 */
public final class ImageDecode {
    private ImageDecode() {
    }

    public static NativeImage decode(byte[] bytes) throws IOException {
        try {
            return NativeImage.read(bytes);
        } catch (IOException | RuntimeException notPng) {
            BufferedImage buffered = ImageIO.read(new ByteArrayInputStream(bytes));
            if (buffered == null) {
                throw new IOException("Unsupported image data");
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(buffered, "png", png);
            return NativeImage.read(png.toByteArray());
        }
    }
}
