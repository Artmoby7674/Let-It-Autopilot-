package dev.letitwalkautopilot.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.letitwalk.client.PilotInput;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.network.AutopilotNetwork.WeaponFirePayload;
import dev.letitwalkautopilot.network.AutopilotNetwork.WeaponGroup;
import dev.letitwalkautopilot.network.GunSight;
import dev.letitwalkautopilot.network.WeaponListClient;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * The pilot's weapon list, shown on the left while piloting a walker that has weapons. Its weapons are grouped by
 * kind, after a "None" row; the keys for the previous and next kind are in {@link WeaponKeys}. With a kind selected, left click fires it (and does nothing else); with None, left click is
 * left as it was. Nothing shows and the keys do nothing on a walker without weapons. Using a controller with gun
 * swivels bound to it shows the same list, for the guns on those turrets.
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

    /** The selected weapon group (a gun block id), or "" for None. */
    public static String selectedId() {
        return selectedId;
    }

    /** At the guns: piloting a walker, or using a controller with gun swivels bound to it. */
    private static boolean atGuns() {
        return PilotInput.isActive() || GunSight.controlling();
    }

    /** Whether a weapon kind is selected while at the guns, so left click fires it. */
    public static boolean armed() {
        return atGuns() && !selectedId.isEmpty() && !WeaponListClient.groups().isEmpty();
    }

    private static boolean available() {
        return atGuns() && !WeaponListClient.groups().isEmpty();
    }

    private static boolean previousDown;
    private static boolean nextDown;

    /**
     * The list's keys are read from the keyboard and mouse themselves, every frame: typewriters swallow key presses
     * before the game hears of them, and mouse buttons are not key presses at all.
     */
    @SubscribeEvent
    public static void onFrame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        boolean listening = mc.screen == null && mc.isWindowActive() && available();
        WeaponKeys.Set keys = WeaponKeys.current();
        boolean previous = listening && pressed(mc, keys.previous());
        boolean next = listening && pressed(mc, keys.next());
        if (previous && !previousDown) {
            select(selected - 1);
        } else if (next && !nextDown) {
            select(selected + 1);
        }
        previousDown = previous;
        nextDown = next;
    }

    /** Whether a key is physically down with its modifier. */
    static boolean pressed(Minecraft mc, KeyMapping mapping) {
        return mapping.getKeyModifier().isActive(KeyConflictContext.IN_GAME) && down(mc, mapping.getKey());
    }

    /** Left click with a weapon selected at a controller only fires: no swing, and no other mod takes the click. */
    @SubscribeEvent(priority = net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void onAttack(InputEvent.InteractionKeyMappingTriggered event) {
        if (event.isAttack() && !PilotInput.isActive() && armed()) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    private static void select(int row) {
        List<WeaponGroup> groups = WeaponListClient.groups();
        selected = Math.max(0, Math.min(groups.size(), row));
        selectedId = selected == 0 ? "" : groups.get(selected - 1).id();
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!atGuns()) {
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
            // Without a connection: the server forgot this player as they left, so it starts from None too.
            sentId = selectedId;
            sentHeld = held;
        }
    }

    /** Whether the attack button (left click by default) is physically down; Let it Walk clears the key itself. */
    private static boolean physicallyDown(Minecraft mc) {
        return down(mc, mc.options.keyAttack.getKey());
    }

    static boolean down(Minecraft mc, InputConstants.Key key) {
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
        draw(GuiTextures.onTop(event.getGuiGraphics()), mc, shown);
    }

    private static void draw(GuiGraphics g, Minecraft mc, float a) {
        List<WeaponGroup> groups = WeaponListClient.groups();
        int left = 12;
        int top = g.guiHeight() / 2 - PANEL_HEIGHT / 2;
        // weapon_select.png: the panel (150x78) at 0,0; the selection bar (142x12) at 0,80.
        GuiTextures.blit(g, GuiTextures.WEAPON_SELECT, left, top, 0, 0, PANEL_WIDTH, PANEL_HEIGHT, a);
        g.drawString(mc.font, "Weapons", left + 6, top + 4, argb(a, COLOR_IDLE), false);
        String keys = mc.font.plainSubstrByWidth(keys(), PANEL_WIDTH - 18 - mc.font.width("Weapons"));
        g.drawString(mc.font, keys, left + PANEL_WIDTH - 6 - mc.font.width(keys), top + 4, argb(0.6f * a, COLOR_IDLE),
                false);

        int x = left + 4;
        int width = PANEL_WIDTH - 8;
        int centreY = top + TITLE_HEIGHT + 3 + ((VISIBLE_ROWS - 1) / 2) * ROW_HEIGHT;
        GuiTextures.blit(g, GuiTextures.WEAPON_SELECT, x, centreY - 2, 0, 80, width, ROW_HEIGHT, a);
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
            int room = width - 12;
            if (i > 0) {
                room -= status(g, mc, groups.get(i - 1), x + width - 6, rowY, alpha);
            }
            g.drawString(mc.font, mc.font.plainSubstrByWidth(label, room), x + 6, rowY, argb(alpha, color), false);
        }
    }

    /** A big cannon's reload circle or warning at the right end of its row. Returns the width it takes. */
    private static int status(GuiGraphics g, Minecraft mc, WeaponGroup group, int right, int y, float alpha) {
        String key = switch (group.state()) {
            case WeaponGroup.TOO_LONG -> "too_long";
            case WeaponGroup.NO_AMMO -> "no_ammo";
            case WeaponGroup.HAND_LOADED -> "hand_loaded";
            default -> null;
        };
        int taken = 0;
        if (group.left() > 0 && mc.level != null) {
            circle(g, right - 4f, y + 3.5f, 4f, 1.5f, done(mc, group), alpha, COLOR_SELECTED);
            taken = 12;
        }
        if (key != null) {
            String text = Component.translatable("gui.letitwalk_autopilot.cannon." + key).getString();
            int w = mc.font.width(text);
            g.drawString(mc.font, text, right - taken - w, y, argb(alpha, COLOR_FIRING), false);
            taken += w + 4;
        }
        return taken;
    }

    /**
     * The loading circle around the sight, while a selected big cannon loads.
     */
    static void loadingAround(GuiGraphics g, Minecraft mc, float cx, float cy, float scale, int rgb) {
        for (WeaponGroup group : WeaponListClient.groups()) {
            if (group.left() > 0 && group.id().equals(selectedId) && mc.level != null) {
                circle(g, cx, cy, 16f * scale, 1.5f * scale, done(mc, group), 1f, rgb);
            }
        }
    }

    /** How far the next cannon is loaded, from 0 to 1. */
    private static float done(Minecraft mc, WeaponGroup group) {
        float since = mc.level.getGameTime() - WeaponListClient.receivedAt()
                + mc.getTimer().getGameTimeDeltaPartialTick(false);
        return Math.max(0f, Math.min(1f, 1f - (group.left() - since) / Math.max(1, group.total())));
    }

    /** A ring that draws itself clockwise from the top as {@code done} goes from 0 to 1, over a dim full ring. */
    private static void circle(GuiGraphics g, float cx, float cy, float radius, float thick, float done, float alpha,
                               int rgb) {
        ring(g, cx, cy, radius, thick, 1f, argb(0.3f * alpha, COLOR_IDLE));
        ring(g, cx, cy, radius, thick, done, argb(alpha, rgb));
    }

    /**
     * Drawn into the GUI's own buffer, like its panels and text.
     */
    private static void ring(GuiGraphics g, float cx, float cy, float radius, float thick, float share, int color) {
        if (share <= 0f) {
            return;
        }
        int steps = Math.max(1, Math.round((radius > 8 ? 64 : 32) * share));
        var matrix = g.pose().last().pose();
        var buffer = g.bufferSource().getBuffer(RenderType.gui());
        float inner = radius - thick;
        for (int i = 0; i < steps; i++) {
            double from = 2 * Math.PI * share * i / steps;
            double to = 2 * Math.PI * share * (i + 1) / steps;
            float sin0 = (float) Math.sin(from), cos0 = (float) -Math.cos(from);
            float sin1 = (float) Math.sin(to), cos1 = (float) -Math.cos(to);
            // The same way round as GuiGraphics.fill, or the quads face away and are not drawn.
            buffer.addVertex(matrix, cx + radius * sin0, cy + radius * cos0, 0).setColor(color);
            buffer.addVertex(matrix, cx + inner * sin0, cy + inner * cos0, 0).setColor(color);
            buffer.addVertex(matrix, cx + inner * sin1, cy + inner * cos1, 0).setColor(color);
            buffer.addVertex(matrix, cx + radius * sin1, cy + radius * cos1, 0).setColor(color);
        }
    }

    /** The list's keys as they are set now, for the panel's title: "Shift+Z / X". */
    private static String keys() {
        WeaponKeys.Set set = WeaponKeys.current();
        String previous = key(set.previous(), true);
        String next = key(set.next(), set.next().getKeyModifier() != set.previous().getKeyModifier());
        return previous.isEmpty() ? next : next.isEmpty() ? previous : previous + " / " + next;
    }

    private static String key(KeyMapping mapping, boolean withModifier) {
        if (mapping.isUnbound()) {
            return "";
        }
        String modifier = !withModifier ? "" : switch (mapping.getKeyModifier()) {
            case SHIFT -> "Shift+";
            case CONTROL -> "Ctrl+";
            case ALT -> "Alt+";
            case NONE -> "";
        };
        return modifier + mapping.getKey().getDisplayName().getString();
    }

    private static String label(WeaponGroup group) {
        ResourceLocation id = ResourceLocation.tryParse(group.id());
        String name = group.id().equals("cbc") ? Component.translatable("gui.letitwalk_autopilot.cannon").getString()
                : id == null ? group.id() : BuiltInRegistries.BLOCK.get(id).getName().getString();
        return group.count() > 1 ? name + " ×" + group.count() : name;
    }

    private static int argb(float alpha, int rgb) {
        int alphaByte = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (alphaByte << 24) | (rgb & 0xFFFFFF);
    }
}
