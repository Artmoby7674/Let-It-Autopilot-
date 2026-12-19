package dev.letitwalkautopilot.client.ant;

import com.mojang.blaze3d.platform.NativeImage;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;

import java.awt.Color;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

/**
 * Dyed versions of the Courier Ant texture, made once per colour from the normal texture.
 * <p>
 * Only the back (the abdomen cube's area of the texture) is changed, and only its coloured pixels: grey pixels are
 * left alone. Each coloured pixel takes the dye's hue and saturation, and keeps its own light and dark relative to
 * the rest of the back, so the shading of the original art stays, the way each wool colour has its own texture
 * rather than a tint.
 */
public final class CourierAntTextures {
    /** The back cube's box-UV area in the texture: 6 x 6 x 7 at 0,0. */
    private static final int BACK_U = 0;
    private static final int BACK_V = 0;
    private static final int BACK_W = 2 * (7 + 6);
    private static final int BACK_H = 7 + 6;
    /** Pixels less saturated than this count as grey and are not recoloured. */
    private static final float MIN_SATURATION = 0.35f;

    private static final Map<Integer, ResourceLocation> CACHE = new HashMap<>();

    private CourierAntTextures() {
    }

    public static ResourceLocation get(int color) {
        if (color < 0 || color >= 16) {
            return CourierAntRenderer.TEXTURE;
        }
        return CACHE.computeIfAbsent(color, CourierAntTextures::make);
    }

    private static ResourceLocation make(int color) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(MODID, "dynamic/courier_ant_" + color);
        try (InputStream in = Minecraft.getInstance().getResourceManager()
                .open(CourierAntRenderer.TEXTURE)) {
            NativeImage image = NativeImage.read(in);
            recolor(image, DyeColor.byId(color).getTextureDiffuseColor());
            Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(image));
            return id;
        } catch (Exception e) {
            LetItWalkAutopilot.LOGGER.warn("Could not make the dyed Courier Ant texture", e);
            return CourierAntRenderer.TEXTURE;
        }
    }

    private static void recolor(NativeImage image, int dyeRgb) {
        float[] dye = Color.RGBtoHSB((dyeRgb >> 16) & 255, (dyeRgb >> 8) & 255, dyeRgb & 255, null);
        int w = Math.min(BACK_U + BACK_W, image.getWidth());
        int h = Math.min(BACK_V + BACK_H, image.getHeight());
        // Average saturation and brightness of the coloured pixels, so each pixel keeps its shade relative to them.
        double satSum = 0;
        double valSum = 0;
        double valMax = 0;
        int count = 0;
        for (int y = BACK_V; y < h; y++) {
            for (int x = BACK_U; x < w; x++) {
                float[] hsb = hsb(image.getPixelRGBA(x, y));
                if (hsb != null && hsb[1] >= MIN_SATURATION) {
                    satSum += hsb[1];
                    valSum += hsb[2];
                    valMax = Math.max(valMax, hsb[2]);
                    count++;
                }
            }
        }
        if (count == 0) {
            return;
        }
        double meanSat = satSum / count;
        // Brightness scale: bring the average to the dye's brightness, but never past white for the brightest pixel,
        // so light dyes (white, yellow) keep their shading instead of washing out.
        double valScale = Math.min(dye[2] / (valSum / count), 1 / Math.max(valMax, 1e-3));
        for (int y = BACK_V; y < h; y++) {
            for (int x = BACK_U; x < w; x++) {
                int abgr = image.getPixelRGBA(x, y);
                float[] hsb = hsb(abgr);
                if (hsb == null || hsb[1] < MIN_SATURATION) {
                    continue;
                }
                // Keep the saturation of the original back. Dyes paler than it (white, greys, black) lower it in
                // proportion, so they stay neutral.
                float sat = (float) (hsb[1] * Math.min(1, dye[1] / meanSat));
                float val = (float) Math.min(1, hsb[2] * valScale);
                int rgb = Color.HSBtoRGB(dye[0], sat, val);
                int r = (rgb >> 16) & 255;
                int g = (rgb >> 8) & 255;
                int b = rgb & 255;
                image.setPixelRGBA(x, y, (abgr & 0xFF000000) | (b << 16) | (g << 8) | r);
            }
        }
    }

    /** HSB of a NativeImage pixel (ABGR), or null if it is transparent. */
    private static float[] hsb(int abgr) {
        if (((abgr >>> 24) & 255) == 0) {
            return null;
        }
        return Color.RGBtoHSB(abgr & 255, (abgr >> 8) & 255, (abgr >> 16) & 255, null);
    }
}
