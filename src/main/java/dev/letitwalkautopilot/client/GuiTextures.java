package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * The UI background images (in assets/letitwalk_autopilot/textures/gui, 256x256 sheets) and drawing them faded.
 * Each sheet keeps its panel at the top left and its selection bars below it; see each file's layout in the screens.
 */
public final class GuiTextures {
    public static final ResourceLocation AUTOPILOT_HUD = tex("autopilot_hud");
    public static final ResourceLocation WEAPON_SELECT = tex("weapon_select");
    public static final ResourceLocation WALKER_PLAN = tex("walker_plan");

    private GuiTextures() {
    }

    /**
     * Call before drawing on the HUD: other mods may have covered the screen with a see-through layer closer to the
     * player (flashes, tints), which would hide everything drawn after it. This forgets how close they were.
     */
    public static GuiGraphics onTop(GuiGraphics g) {
        g.flush();
        RenderSystem.depthMask(true);
        RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, net.minecraft.client.Minecraft.ON_OSX);
        return g;
    }

    private static ResourceLocation tex(String name) {
        return ResourceLocation.fromNamespaceAndPath(LetItWalkAutopilot.MODID, "textures/gui/" + name + ".png");
    }

    /** Draws part of a 256x256 sheet, its own transparency kept and everything faded by {@code alpha} (0-1). */
    public static void blit(GuiGraphics g, ResourceLocation sheet, int x, int y, int u, int v, int w, int h, float alpha) {
        blit(g, sheet, 256, 256, x, y, u, v, w, h, alpha);
    }

    /**
     * Draws part of a sheet at twice its size: each texture pixel covers 2x2 screen pixels. u, v, w and h are in
     * texture pixels; the drawn size is 2w x 2h (the width or height given overrides that, for odd fits).
     */
    public static void blitDouble(GuiGraphics g, ResourceLocation sheet, int sheetW, int sheetH, int x, int y,
                                  int drawW, int drawH, int u, int v, int w, int h, float alpha) {
        if (alpha <= 0.002f) {
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.setColor(1f, 1f, 1f, alpha);
        g.blit(sheet, x, y, drawW, drawH, u, v, w, h, sheetW, sheetH);
        g.setColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }

    /** One element on a sheet: where it is and how big. */
    public record Sprite(ResourceLocation sheet, int sheetW, int sheetH, int u, int v, int w, int h) {
        public void draw(GuiGraphics g, int x, int y) {
            blit(g, sheet, sheetW, sheetH, x, y, u, v, w, h, 1f);
        }
    }

    /** Draws part of a sheet of any size. */
    public static void blit(GuiGraphics g, ResourceLocation sheet, int sheetW, int sheetH, int x, int y, int u, int v,
                            int w, int h, float alpha) {
        if (alpha <= 0.002f) {
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.setColor(1f, 1f, 1f, alpha);
        g.blit(sheet, x, y, u, v, w, h, sheetW, sheetH);
        g.setColor(1f, 1f, 1f, 1f);
        RenderSystem.disableBlend();
    }
}
