package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.mixin.CreativeScreenAccessor;
import dev.letitwalkautopilot.mixin.ItemPickerMenuAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ContainerScreenEvent;

import java.util.ArrayList;
import java.util.List;

/**
 * The addon's items sit at the end of Let it Walk's creative tab, starting on a fresh row under a dark grey banner
 * that takes a row of its own.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class CreativeBanner {
    private static final String TITLE = "Let it Walk! Autopilot";
    private static final int COLUMNS = 9;
    private static final int COLOR_BANNER = 0xFF2E2E2E;
    private static final int COLOR_EDGE = 0xFF1A1A1A;
    private static final int COLOR_LINE = 0xFF4A4A4A;
    private static final int COLOR_TEXT = 0xFFD8D8D8;

    /** The banner's row in the padded list, or -1 when there is none. */
    private static int bannerRow = -1;

    private CreativeBanner() {
    }

    private static boolean liwTab(CreativeModeTab tab) {
        return tab != null && BuiltInRegistries.CREATIVE_MODE_TAB.getResourceKey(tab)
                .map(AutopilotBlocks.LIW_TAB::equals).orElse(false);
    }

    /** Moves the addon's items to a fresh row after an empty banner row. */
    public static void pad(CreativeModeInventoryScreen screen) {
        bannerRow = -1;
        if (!liwTab(CreativeScreenAccessor.letitwalkAutopilot$selectedTab())) {
            return;
        }
        List<ItemStack> items = screen.getMenu().items;
        List<ItemStack> ours = new ArrayList<>();
        List<ItemStack> theirs = new ArrayList<>();
        for (ItemStack stack : items) {
            boolean mine = !stack.isEmpty()
                    && LetItWalkAutopilot.MODID.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace());
            (mine ? ours : theirs).add(stack);
        }
        if (ours.isEmpty()) {
            return;
        }
        items.clear();
        items.addAll(theirs);
        while (items.size() % COLUMNS != 0) {
            items.add(ItemStack.EMPTY);
        }
        bannerRow = items.size() / COLUMNS;
        for (int i = 0; i < COLUMNS; i++) {
            items.add(ItemStack.EMPTY);
        }
        items.addAll(ours);
        screen.getMenu().scrollTo(((CreativeScreenAccessor) screen).letitwalkAutopilot$scroll());
    }

    @SubscribeEvent
    public static void onForeground(ContainerScreenEvent.Render.Foreground event) {
        if (bannerRow < 0 || !(event.getContainerScreen() instanceof CreativeModeInventoryScreen screen)
                || !liwTab(CreativeScreenAccessor.letitwalkAutopilot$selectedTab())) {
            return;
        }
        float scroll = ((CreativeScreenAccessor) screen).letitwalkAutopilot$scroll();
        int first = ((ItemPickerMenuAccessor) screen.getMenu()).letitwalkAutopilot$rowForScroll(scroll);
        int row = bannerRow - first;
        if (row < 0 || row > 4) {
            return;
        }
        GuiGraphics g = event.getGuiGraphics();
        int x = 9;
        int y = 18 + row * 18;
        int w = 160;
        int h = 16;
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);   // over the empty slots
        g.fill(x, y, x + w, y + h, COLOR_BANNER);
        g.fill(x, y, x + w, y + 1, COLOR_LINE);
        g.fill(x, y + h - 1, x + w, y + h, COLOR_EDGE);
        g.drawString(Minecraft.getInstance().font, TITLE, x + 5, y + 4, COLOR_TEXT, false);
        g.pose().popPose();
    }
}
