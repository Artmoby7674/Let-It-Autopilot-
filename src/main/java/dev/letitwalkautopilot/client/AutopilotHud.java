package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.block.AutopilotBlock;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.network.AutopilotNetwork.SetConfigPayload;
import dev.letitwalkautopilot.util.Steering;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

/**
 * The autopilot HUD, opened by right-clicking the block.
 *  - Right-click: next tab. Shift + right-click: previous tab.
 *  - Scroll: change the value of the current tab.
 *  - Left-click or Esc: close.
 * The tabs sit in a list on the left and the options of the active tab in a list on the right.
 * Both lists scroll smoothly and fade toward their edges. The whole HUD fades in and out. Grayscale only.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class AutopilotHud {
    private static final int TAB_MODE = 0;
    private static final String[] TAB_NAMES = {"Mode", "Behavior"};

    private static final int PANEL_WIDTH = 196;
    private static final int PANEL_HEIGHT = 74;
    private static final int TAB_COLUMN_WIDTH = 80;
    private static final int ROW_HEIGHT = 12;
    private static final int VISIBLE_ROWS = 5;
    private static final float FADE_SPEED = 0.18f;
    private static final float SCROLL_SPEED = 0.28f;
    private static final double MAX_OPEN_DISTANCE_SQ = 64;

    private static final int COLOR_PANEL = 0x0E0E0E;
    private static final int COLOR_BORDER = 0x8A8A8A;
    private static final int COLOR_DIVIDER = 0x5A5A5A;
    private static final int COLOR_BAR = 0x3C3C3C;
    private static final int COLOR_SELECTED = 0xFFFFFF;
    private static final int COLOR_IDLE = 0xA0A0A0;

    private static BlockPos pos;
    private static boolean open;
    private static float openAmount;

    private static int tab;
    private static int mode;
    private static int behavior;

    private static float tabScroll;
    private static float optionScroll;
    private static float optionTarget;

    private AutopilotHud() {
    }

    // ---------------------------------------------------------------- open / close

    /** Called on the client when a player right-clicks an autopilot. */
    public static void open(BlockPos blockPos) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return;
        }
        BlockEntity be = mc.level.getBlockEntity(blockPos);
        if (!(be instanceof AutopilotBlockEntity ap)) {
            return;
        }
        pos = blockPos.immutable();
        mode = ap.mode();
        behavior = Math.max(0, dev.letitwalkautopilot.network.BehaviorNames.names().indexOf(ap.behaviorName()));
        tab = TAB_MODE;
        tabScroll = tab;
        optionTarget = selectedOption();
        optionScroll = optionTarget;
        open = true;
    }

    private static void close() {
        open = false;
    }

    private static boolean visible() {
        return open || openAmount > 0.01f;
    }

    private static int selectedOption() {
        return tab == TAB_MODE ? mode : behavior;
    }

    private static String[] options() {
        if (tab == TAB_MODE) {
            return AutopilotBlockEntity.MODE_NAMES;
        }
        // Every behavior the server knows, its datapacks' included.
        return dev.letitwalkautopilot.network.BehaviorNames.names().stream()
                .map(dev.letitwalkautopilot.network.BehaviorNames::display).toArray(String[]::new);
    }

    // ---------------------------------------------------------------- input

    @SubscribeEvent
    public static void onInteraction(InputEvent.InteractionKeyMappingTriggered event) {
        if (!visible()) {
            return;
        }
        event.setCanceled(true);
        if (!open) {
            return;
        }
        if (event.isUseItem()) {
            int count = TAB_NAMES.length;
            tab = Screen.hasShiftDown() ? (tab + count - 1) % count : (tab + 1) % count;
            optionTarget = selectedOption();
        } else if (event.isAttack()) {
            close();
        }
    }

    @SubscribeEvent
    public static void onScroll(InputEvent.MouseScrollingEvent event) {
        if (!open) {
            return;
        }
        double dy = event.getScrollDeltaY();
        if (dy == 0) {
            return;
        }
        event.setCanceled(true);
        int step = dy < 0 ? 1 : -1; // scroll down = next
        int count = options().length;
        if (tab == TAB_MODE) {
            mode = clamp(mode + step, 0, count - 1);
        } else {
            behavior = clamp(behavior + step, 0, count - 1);
        }
        optionTarget = selectedOption();
        send();
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (open && event.getAction() == InputConstants.PRESS && event.getKey() == GLFW.GLFW_KEY_ESCAPE) {
            close();
        }
    }

    /** Closes the HUD if the player walks away or the block disappears. */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!open) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null || mc.player == null || pos == null
                || !(level.getBlockState(pos).getBlock() instanceof AutopilotBlock)
                || mc.player.distanceToSqr(Steering.worldCenter(level, pos)) > MAX_OPEN_DISTANCE_SQ) {
            close();
        }
    }

    private static void send() {
        if (pos != null) {
            java.util.List<String> names = dev.letitwalkautopilot.network.BehaviorNames.names();
            String name = names.get(clamp(behavior, 0, names.size() - 1));
            PacketDistributor.sendToServer(new SetConfigPayload(pos, mode, name));
        }
    }

    // ---------------------------------------------------------------- render

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        openAmount += ((open ? 1f : 0f) - openAmount) * FADE_SPEED;
        tabScroll += (tab - tabScroll) * SCROLL_SPEED;
        optionScroll += (optionTarget - optionScroll) * SCROLL_SPEED;
        if (!visible()) {
            return;
        }
        draw(GuiTextures.onTop(event.getGuiGraphics()), Minecraft.getInstance());
    }

    private static void draw(GuiGraphics g, Minecraft mc) {
        int left = g.guiWidth() - PANEL_WIDTH - 12;
        int top = g.guiHeight() / 2 - PANEL_HEIGHT / 2;
        float a = openAmount;

        // autopilot_hud.png (128x128), drawn at double size: the panel (98x37) at 0,0; the tab bar (36x6) at 0,40;
        // the option bar (53x6) at 0,48.
        GuiTextures.blitDouble(g, GuiTextures.AUTOPILOT_HUD, 128, 128, left, top, PANEL_WIDTH, PANEL_HEIGHT,
                0, 0, PANEL_WIDTH / 2, (PANEL_HEIGHT + 1) / 2, a);

        int listTop = top + (PANEL_HEIGHT - VISIBLE_ROWS * ROW_HEIGHT) / 2;
        drawList(g, mc, left + 4, listTop, TAB_COLUMN_WIDTH - 8, 40, TAB_NAMES, tabScroll, tab, a);
        drawList(g, mc, left + TAB_COLUMN_WIDTH + 6, listTop, PANEL_WIDTH - TAB_COLUMN_WIDTH - 10, 48,
                options(), optionScroll, selectedOption(), a);
    }

    /**
     * A smooth-scrolling list. The centred row is highlighted; rows further from the centre
     * fade out, and rows beyond the visible window are not drawn.
     */
    private static void drawList(GuiGraphics g, Minecraft mc, int x, int y, int width, int barV,
                                 String[] items, float scroll, int selected, float a) {
        int centreY = y + ((VISIBLE_ROWS - 1) / 2) * ROW_HEIGHT;
        GuiTextures.blitDouble(g, GuiTextures.AUTOPILOT_HUD, 128, 128, x, centreY - 1, width, ROW_HEIGHT,
                0, barV, (width + 1) / 2, ROW_HEIGHT / 2, a);
        for (int i = 0; i < items.length; i++) {
            float offset = i - scroll;
            float distance = Math.abs(offset);
            if (distance > VISIBLE_ROWS / 2f + 0.5f) {
                continue;
            }
            float alpha = Math.max(0f, 1f - distance * 0.5f) * a;
            if (alpha < 0.02f) {
                continue;
            }
            int rowY = centreY + Math.round(offset * ROW_HEIGHT);
            int color = i == selected && distance < 0.5f ? COLOR_SELECTED : COLOR_IDLE;
            String label = items[i];
            g.drawString(mc.font, label, x + 6, rowY, argb(alpha, color), false);
        }
    }

    /** Packs alpha (0-1) and an RGB colour into ARGB. Text drawn with alpha 0 would be opaque, so callers skip near-zero alpha. */
    private static int argb(float alpha, int rgb) {
        int alphaByte = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (alphaByte << 24) | (rgb & 0xFFFFFF);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
