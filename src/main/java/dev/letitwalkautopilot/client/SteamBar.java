package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.letitwalkautopilot.network.SteamClient;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * Hot air rising through Let it Walk's gear bar: it fills the bar from the bottom as the boiler builds pressure, and
 * glows white hot in gear 6. Uses the pattern Create Aeronautics draws on hot envelopes when that mod is there, and a
 * plain glow when not.
 */
public final class SteamBar {
    private static final ResourceLocation HOT_AIR =
            ResourceLocation.fromNamespaceAndPath("aeronautics", "textures/special/heat_overlay.png");
    /** The slots of the bar's texture: from and to, in pixels from its left. */
    private static final int[][] SLOTS = {{3, 34}, {38, 69}, {73, 86}, {96, 109}, {113, 144}, {148, 179}};
    private static final int SLOT_TOP = 9;
    private static final int SLOT_HEIGHT = 5;

    private static float shown;
    private static long last;

    private SteamBar() {
    }

    public static void draw(GuiGraphics graphics, int filled, boolean boosted) {
        long now = Util.getMillis();
        float dt = Math.min(0.25F, (now - last) / 1000F);
        last = now;
        shown += (SteamClient.pressure() - shown) * (1 - (float) Math.exp(-4 * dt));
        int height = Math.round(shown * SLOT_HEIGHT);
        if (height <= 0) {
            return;
        }
        int left = graphics.guiWidth() / 2 - 91;
        int bottom = graphics.guiHeight() - 22 - 16 + SLOT_TOP + SLOT_HEIGHT;
        boolean pattern = Minecraft.getInstance().getResourceManager().getResource(HOT_AIR).isPresent();
        int glow = boosted ? 0xFFFF9A3C : 0x90E07A30;
        float strength = boosted ? 0.95F : 0.45F;
        int scroll = (int) (now / (boosted ? 60 : 110) % 16);   // whole pixels, rising
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        for (int[] slot : SLOTS) {
            int to = Math.min(slot[1], filled);
            if (to <= slot[0]) {
                continue;
            }
            int x = left + slot[0];
            graphics.fill(x, bottom - height, left + to, bottom, glow);
            if (pattern) {
                graphics.setColor(1, 1, 1, strength);
                graphics.blit(HOT_AIR, x, bottom - height, slot[0], scroll + SLOT_HEIGHT - height, to - slot[0], height, 16, 16);
                graphics.setColor(1, 1, 1, 1);
            } else {
                graphics.fill(x, bottom - height, left + to, bottom, boosted ? 0xB0FFFFFF : 0x50FFFFFF);
            }
        }
    }
}
