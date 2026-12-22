package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.ant.CourierAntMenu;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

/**
 * The Courier Ant's screen. The title bar is its name, which can be edited: the name is its frogport address, like a
 * frogport's. The package it carries sits in the slot, and the player inventory is below.
 * <p>
 * textures/gui/courier_ant.png (256 x 256):
 * <ul>
 *     <li>0,0 (184 x 88): main panel. Title bar 0..15 (the name is typed there), slot frame at 78,27 (18 x 18),
 *     bottom bar 56..87 with the confirm button at 144,62 (22 x 20)</li>
 *     <li>184,62 (22 x 20): the confirm button when hovered</li>
 * </ul>
 * The player inventory below it is vanilla's own (the lower part of textures/gui/container/generic_54.png), so
 * resource packs change it too.
 */
public class CourierAntScreen extends AbstractContainerScreen<CourierAntMenu> {
    public static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(MODID, "textures/gui/courier_ant.png");
    private static final int PANEL_W = 184;
    private static final int PANEL_H = 88;
    /** Vanilla's chest texture: its lower part (176 x 96 at 0,126) is the player inventory. */
    private static final ResourceLocation VANILLA_INVENTORY =
            ResourceLocation.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final int INV_W = 176;
    private static final int INV_H = 96;
    private static final int INV_TEX_V = 126;
    private static final int BUTTON_X = 144;
    private static final int BUTTON_Y = 62;
    private static final int BUTTON_W = 22;
    private static final int BUTTON_H = 20;

    private EditBox name;
    private String sentName;

    public CourierAntScreen(CourierAntMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = PANEL_W;
        imageHeight = CourierAntMenu.INVENTORY_PANEL_Y + INV_H;
    }

    @Override
    protected void init() {
        super.init();
        String current = menu.ant != null && menu.ant.hasCustomName() ? menu.ant.getCustomName().getString() : "";
        sentName = current;
        name = new EditBox(font, leftPos + 8, topPos + 4, PANEL_W - 16, 10,
                Component.translatable("gui.letitwalk_autopilot.courier_ant.address"));
        name.setBordered(false);
        name.setMaxLength(50);
        name.setTextColor(0xFFFFFF);
        name.setResponder(v -> centreName());
        name.setValue(current);
        name.setHint(Component.translatable("gui.letitwalk_autopilot.courier_ant.hint"));
        addRenderableWidget(name);
        centreName();
    }

    /** Keeps the name centred in the title bar: the box is as wide as its text (or hint), around the middle. */
    private void centreName() {
        if (name == null) {
            return;
        }
        String shown = name.getValue().isEmpty()
                ? Component.translatable("gui.letitwalk_autopilot.courier_ant.hint").getString() : name.getValue();
        int w = Math.min(PANEL_W - 16, font.width(shown) + 6);
        name.setWidth(w);
        name.setX(leftPos + PANEL_W / 2 - (w - 6) / 2);
    }

    @Override
    protected void renderBg(GuiGraphics g, float partial, int mouseX, int mouseY) {
        g.blit(TEXTURE, leftPos, topPos, 0, 0, PANEL_W, PANEL_H, 256, 256);
        boolean hover = overButton(mouseX, mouseY);
        g.blit(TEXTURE, leftPos + BUTTON_X, topPos + BUTTON_Y, hover ? 184 : BUTTON_X, BUTTON_Y, BUTTON_W, BUTTON_H,
                256, 256);
        g.blit(VANILLA_INVENTORY, leftPos + CourierAntMenu.INVENTORY_PANEL_X, topPos + CourierAntMenu.INVENTORY_PANEL_Y,
                0, INV_TEX_V, INV_W, INV_H, 256, 256);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mouseX, int mouseY) {
        g.drawString(font, playerInventoryTitle, CourierAntMenu.INVENTORY_PANEL_X + 8,
                CourierAntMenu.INVENTORY_PANEL_Y + 3, 0x404040, false);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        super.render(g, mouseX, mouseY, partial);
        renderTooltip(g, mouseX, mouseY);
        if (overButton(mouseX, mouseY)) {
            g.renderTooltip(font, Component.translatable("gui.letitwalk_autopilot.courier_ant.confirm"),
                    mouseX, mouseY);
        }
    }

    private boolean overButton(double x, double y) {
        return x >= leftPos + BUTTON_X && x < leftPos + BUTTON_X + BUTTON_W
                && y >= topPos + BUTTON_Y && y < topPos + BUTTON_Y + BUTTON_H;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && overButton(x, y)) {
            sendName();
            onClose();
            return true;
        }
        return super.mouseClicked(x, y, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (name.isFocused()) {
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                sendName();
                name.setFocused(false);
                return true;
            }
            if (key != GLFW.GLFW_KEY_ESCAPE) {
                // Typing must not trigger the inventory key or drop items.
                name.keyPressed(key, scan, modifiers);
                return true;
            }
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public void removed() {
        sendName();   // closing the screen keeps the typed name, like renaming a frogport
        super.removed();
    }

    private void sendName() {
        if (menu.ant == null || name == null) {
            return;
        }
        String value = name.getValue().trim();
        if (!value.equals(sentName)) {
            sentName = value;
            PacketDistributor.sendToServer(new AutopilotNetwork.SetAntAddressPayload(menu.ant.getId(), value));
        }
    }
}
