package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.AutopilotNetwork.WeaponFirePayload;
import dev.letitwalkautopilot.network.AutopilotNetwork.WeaponGroup;
import dev.letitwalkautopilot.network.WeaponListClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * The pilot's weapon list, shown on the left while piloting a walker that has weapons. Its weapons are grouped by
 * kind, after a "None" row. Shift + W: previous kind. Shift + X: next kind (by the letter on the key, so it works on
 * any keyboard layout). With a kind selected, left click fires it (and does nothing else); with None, left click is
 * left as it was. Nothing shows and the keys do nothing on a walker without weapons.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class WeaponSelect {
    private static final int PANEL_WIDTH = 150;
    private static final int ROW_HEIGHT = 12;
    private static final int VISIBLE_ROWS = 5;
    private static final int TITLE_HEIGHT = 12;
    private static final int PANEL_HEIGHT = TITLE_HEIGHT + VISIBLE_ROWS * ROW_HEIGHT + 6;
    private static final float FADE_SPEED = 0.18f;
    private static final float SCROLL_SPEED = 0.28f;

    private static final int COLOR_PANEL = 0x0E0E0E;
    private static final int COLOR_BORDER = 0x8A8A8A;
    private static final int COLOR_BAR = 0x3C3C3C;
    private static final int COLOR_SELECTED = 0xFFFFFF;
    private static final int COLOR_IDLE = 0xA0A0A0;
    private static final int COLOR_FIRING = 0xFF5A5A;

    /** Selected row: 0 is None, then the walker's kinds in order. */
    private static int selected;
    private static String selectedId = "";
    private static float scroll;
    private static float shown;
    private static boolean held;
    private static String sentId = "";
    private static boolean sentHeld;

    private WeaponSelect() {
    }

    /** Whether a weapon kind is selected while piloting, so left click fires it. */
    public static boolean armed() {
        return PilotInput.isActive() && !selectedId.isEmpty() && !WeaponListClient.groups().isEmpty();
    }

    private static boolean available() {
        return PilotInput.isActive() && !WeaponListClient.groups().isEmpty();
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() != InputConstants.PRESS || mc.screen != null || !available()
                || (event.getModifiers() & GLFW.GLFW_MOD_SHIFT) == 0) {
            return;
        }
        String letter = letter(event.getKey(), event.getScanCode());
        if ("w".equals(letter)) {
            select(selected - 1);
        } else if ("x".equals(letter)) {
            select(selected + 1);
        }
    }

    /** The letter printed on a key in the current layout, lower case (or null). */
    private static String letter(int key, int scanCode) {
        String name = GLFW.glfwGetKeyName(key, scanCode);
        if (name != null) {
            return name.toLowerCase(java.util.Locale.ROOT);
        }
        return key == GLFW.GLFW_KEY_W ? "w" : key == GLFW.GLFW_KEY_X ? "x" : null;
    }

    private static void select(int row) {
        List<WeaponGroup> groups = WeaponListClient.groups();
        selected = Math.max(0, Math.min(groups.size(), row));
        selectedId = selected == 0 ? "" : groups.get(selected - 1).id();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!PilotInput.isActive()) {
            WeaponListClient.clear();
        }
        // Keep the selection on its kind when the list changes; None if the kind is gone.
        List<WeaponGroup> groups = WeaponListClient.groups();
        int row = 0;
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).id().equals(selectedId)) {
                row = i + 1;
            }
        }
        selected = row;
        if (row == 0) {
            selectedId = "";
        }
        held = armed() && mc.screen == null && mc.mouseHandler.isMouseGrabbed() && physicallyDown(mc);
        if (!selectedId.equals(sentId) || held != sentHeld) {
            if (mc.getConnection() != null) {
                PacketDistributor.sendToServer(new WeaponFirePayload(selectedId, held));
            }
            sentId = selectedId;
            sentHeld = held;
        }
    }

    /** Whether the attack button (left click by default) is physically down; Let it Walk clears the key itself. */
    private static boolean physicallyDown(Minecraft mc) {
        InputConstants.Key key = mc.options.keyAttack.getKey();
        long window = mc.getWindow().getWindow();
        if (key.equals(InputConstants.UNKNOWN)) {
            return false;
        }
        return key.getType() == InputConstants.Type.MOUSE
                ? GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS
                : InputConstants.isKeyDown(window, key.getValue());
    }

    // ---------------------------------------------------------------- render

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        boolean show = available() && !mc.options.hideGui;
        shown += ((show ? 1f : 0f) - shown) * FADE_SPEED;
        scroll += (selected - scroll) * SCROLL_SPEED;
        if (shown < 0.02f) {
            return;
        }
        draw(event.getGuiGraphics(), mc, shown);
    }

    private static void draw(GuiGraphics g, Minecraft mc, float a) {
        List<WeaponGroup> groups = WeaponListClient.groups();
        int left = 12;
        int top = g.guiHeight() / 2 - PANEL_HEIGHT / 2;
        g.fill(left, top, left + PANEL_WIDTH, top + PANEL_HEIGHT, argb(0.8f * a, COLOR_PANEL));
        g.fill(left, top, left + PANEL_WIDTH, top + 1, argb(0.9f * a, COLOR_BORDER));
        g.fill(left, top + PANEL_HEIGHT - 1, left + PANEL_WIDTH, top + PANEL_HEIGHT, argb(0.9f * a, COLOR_BORDER));
        g.drawString(mc.font, "Weapons", left + 6, top + 4, argb(a, COLOR_IDLE), false);
        String keys = "Shift+W / X";
        g.drawString(mc.font, keys, left + PANEL_WIDTH - 6 - mc.font.width(keys), top + 4, argb(0.6f * a, COLOR_IDLE),
                false);

        int x = left + 4;
        int width = PANEL_WIDTH - 8;
        int centreY = top + TITLE_HEIGHT + 3 + ((VISIBLE_ROWS - 1) / 2) * ROW_HEIGHT;
        g.fill(x, centreY - 2, x + width, centreY + ROW_HEIGHT - 2, argb(0.9f * a, COLOR_BAR));
        for (int i = 0; i <= groups.size(); i++) {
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
            boolean current = i == selected && distance < 0.5f;
            int color = current ? (held ? COLOR_FIRING : COLOR_SELECTED) : COLOR_IDLE;
            String label = i == 0 ? "None" : label(groups.get(i - 1));
            g.drawString(mc.font, mc.font.plainSubstrByWidth(label, width - 12), x + 6, rowY, argb(alpha, color), false);
        }
    }

    private static String label(WeaponGroup group) {
        ResourceLocation id = ResourceLocation.tryParse(group.id());
        String name = id == null ? group.id() : BuiltInRegistries.BLOCK.get(id).getName().getString();
        return group.count() > 1 ? name + " ×" + group.count() : name;
    }

    private static int argb(float alpha, int rgb) {
        int alphaByte = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (alphaByte << 24) | (rgb & 0xFFFFFF);
    }
}
