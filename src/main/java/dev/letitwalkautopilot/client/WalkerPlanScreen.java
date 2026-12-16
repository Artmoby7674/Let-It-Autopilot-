package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.path.WalkerPlanData;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

/**
 * Client-only editor for a {@link WalkerPlanData}.
 * Two tabs: "Patrol" (ordered nodes, add the player's current position, remove) and
 * "Attack" (target X/Z, radius, seconds, and a toggle). Common: timeout, Done, Cancel.
 * Done passes a copy of the edited plan to the callback and closes the screen. No packets are sent here.
 * Grayscale, matching the autopilot HUD.
 */
public final class WalkerPlanScreen extends Screen {
    private static final int TAB_PATROL = 0;
    private static final int TAB_ATTACK = 1;
    private static final String[] TAB_NAMES = {"Patrol", "Attack"};

    private static final int PANEL_WIDTH = 220;
    private static final int PANEL_HEIGHT = 190;
    private static final int CONTENT_TOP = 32;
    private static final int ROW_HEIGHT = 16;
    private static final int VISIBLE_ROWS = 5;
    private static final int REMOVE_WIDTH = 60;
    private static final int FIELD_ROW_HEIGHT = 22;
    private static final int FIELD_X = 110;
    private static final int FIELD_WIDTH = 100;
    private static final int FIELD_HEIGHT = 16;
    private static final int MAX_NUMBER_CHARS = 7;

    private static final int COLOR_PANEL = 0x0E0E0E;
    private static final int COLOR_BORDER = 0x8A8A8A;
    private static final int COLOR_BAR = 0x3C3C3C;
    private static final int COLOR_TEXT = 0xFFFFFF;
    private static final int COLOR_IDLE = 0xA0A0A0;

    private final WalkerPlanData working;
    private final Consumer<WalkerPlanData> onDone;
    private final Consumer<WalkerPlanData> onPlaceInWorld;

    private int tab = TAB_PATROL;
    private int patrolScroll;

    private Button[] tabButtons = new Button[TAB_NAMES.length];
    private final Button[] removeButtons = new Button[VISIBLE_ROWS];
    private Button addNodeButton;
    private Button placeNodesButton;
    private EditBox attackXBox;
    private EditBox attackZBox;
    private EditBox attackRadiusBox;
    private EditBox attackSecondsBox;
    private Button useAttackButton;
    private EditBox timeoutBox;

    /**
     * @param initial the plan to edit; it is copied, so the caller's object is not modified
     * @param onDone  receives the edited plan when Done is pressed
     */
    public WalkerPlanScreen(WalkerPlanData initial, Consumer<WalkerPlanData> onDone) {
        this(initial, onDone, null);
    }

    /** @param onPlaceInWorld receives the plan when "Place in world" is pressed; null hides that button */
    public WalkerPlanScreen(WalkerPlanData initial, Consumer<WalkerPlanData> onDone,
                            Consumer<WalkerPlanData> onPlaceInWorld) {
        super(Component.literal("Walker Plan"));
        this.working = initial == null ? WalkerPlanData.empty() : initial.copy();
        this.onDone = Objects.requireNonNull(onDone, "onDone");
        this.onPlaceInWorld = onPlaceInWorld;
    }

    // ---------------------------------------------------------------- layout

    private int left() {
        return this.width / 2 - PANEL_WIDTH / 2;
    }

    private int top() {
        return this.height / 2 - PANEL_HEIGHT / 2;
    }

    @Override
    protected void init() {
        commitFields(); // keep typed values if the screen is resized and init runs again
        clearWidgets();

        int left = left();
        int top = top();
        int tabWidth = (PANEL_WIDTH - 24) / 2;
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int index = i;
            tabButtons[i] = addRenderableWidget(Button.builder(Component.literal(tabLabel(i)),
                            b -> selectTab(index))
                    .bounds(left + 8 + i * (tabWidth + 4), top + 6, tabWidth, 18)
                    .build());
        }

        int listTop = top + CONTENT_TOP;
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            final int row = i;
            removeButtons[i] = addRenderableWidget(Button.builder(Component.literal("Remove"),
                            b -> removeNode(patrolScroll + row))
                    .bounds(left + PANEL_WIDTH - 10 - REMOVE_WIDTH, listTop + i * ROW_HEIGHT + 1, REMOVE_WIDTH, 14)
                    .build());
        }
        int half = (PANEL_WIDTH - 24) / 2;
        addNodeButton = addRenderableWidget(Button.builder(Component.literal("Add here"),
                        b -> addPlayerNode())
                .bounds(left + 10, listTop + VISIBLE_ROWS * ROW_HEIGHT + 4,
                        onPlaceInWorld == null ? PANEL_WIDTH - 20 : half, 18)
                .build());
        placeNodesButton = addRenderableWidget(Button.builder(Component.literal("Place in world"),
                        b -> onPlacePressed())
                .bounds(left + 14 + half, listTop + VISIBLE_ROWS * ROW_HEIGHT + 4, half, 18)
                .build());

        int fieldTop = top + CONTENT_TOP;
        attackXBox = addRenderableWidget(numberBox(left + FIELD_X, fieldTop, working.attackX()));
        attackZBox = addRenderableWidget(numberBox(left + FIELD_X, fieldTop + FIELD_ROW_HEIGHT, working.attackZ()));
        attackRadiusBox = addRenderableWidget(numberBox(left + FIELD_X, fieldTop + 2 * FIELD_ROW_HEIGHT,
                working.attackRadius()));
        attackSecondsBox = addRenderableWidget(numberBox(left + FIELD_X, fieldTop + 3 * FIELD_ROW_HEIGHT,
                working.attackSeconds()));
        useAttackButton = addRenderableWidget(Button.builder(useAttackLabel(), b -> toggleAttack())
                .bounds(left + 10, fieldTop + 4 * FIELD_ROW_HEIGHT, PANEL_WIDTH - 20, 18)
                .build());

        timeoutBox = addRenderableWidget(numberBox(left + FIELD_X, top + 140, working.timeoutSeconds()));

        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onDonePressed())
                .bounds(left + 10, top + PANEL_HEIGHT - 24, FIELD_WIDTH, 18)
                .build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose())
                .bounds(left + PANEL_WIDTH - 10 - FIELD_WIDTH, top + PANEL_HEIGHT - 24, FIELD_WIDTH, 18)
                .build());

        applyTabVisibility();
    }

    private EditBox numberBox(int x, int y, int value) {
        EditBox box = new EditBox(this.font, x, y, FIELD_WIDTH, FIELD_HEIGHT, Component.empty());
        box.setMaxLength(MAX_NUMBER_CHARS);
        box.setFilter(s -> s.isEmpty() || s.equals("-") || s.matches("-?\\d{0,6}"));
        box.setValue(Integer.toString(value));
        return box;
    }

    // ---------------------------------------------------------------- tabs and state

    private String tabLabel(int index) {
        return index == tab ? "> " + TAB_NAMES[index] + " <" : TAB_NAMES[index];
    }

    private Component useAttackLabel() {
        return Component.literal((working.hasAttack() ? "[X] " : "[ ] ") + "Use attack target");
    }

    private void selectTab(int index) {
        commitFields();
        tab = index;
        setFocused(null);
        applyTabVisibility();
    }

    private void applyTabVisibility() {
        boolean patrol = tab == TAB_PATROL;
        for (int i = 0; i < TAB_NAMES.length; i++) {
            tabButtons[i].setMessage(Component.literal(tabLabel(i)));
        }
        addNodeButton.visible = patrol;
        placeNodesButton.visible = patrol && onPlaceInWorld != null;
        attackXBox.visible = !patrol;
        attackZBox.visible = !patrol;
        attackRadiusBox.visible = !patrol;
        attackSecondsBox.visible = !patrol;
        useAttackButton.visible = !patrol;
        useAttackButton.setMessage(useAttackLabel());
        refreshPatrolRows();
    }

    /** Shows only the remove buttons for rows that exist in the current scroll window. */
    private void refreshPatrolRows() {
        int count = working.patrolNodes().size();
        int maxScroll = Math.max(0, count - VISIBLE_ROWS);
        patrolScroll = Math.max(0, Math.min(patrolScroll, maxScroll));
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            removeButtons[i].visible = tab == TAB_PATROL && patrolScroll + i < count;
        }
    }

    private void addPlayerNode() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            return;
        }
        working.addPatrolNode(player.getBlockX(), player.getBlockZ());
        patrolScroll = Math.max(0, working.patrolNodes().size() - VISIBLE_ROWS);
        refreshPatrolRows();
    }

    private void removeNode(int index) {
        working.removePatrolNode(index);
        refreshPatrolRows();
    }

    private void toggleAttack() {
        working.setHasAttack(!working.hasAttack());
        useAttackButton.setMessage(useAttackLabel());
    }

    /** Copies the text fields into the working plan. Unparseable input keeps the previous value. */
    private void commitFields() {
        if (attackXBox == null) {
            return;
        }
        working.setAttackX(parseInt(attackXBox.getValue(), working.attackX()));
        working.setAttackZ(parseInt(attackZBox.getValue(), working.attackZ()));
        working.setAttackRadius(parseInt(attackRadiusBox.getValue(), working.attackRadius()));
        working.setAttackSeconds(parseInt(attackSecondsBox.getValue(), working.attackSeconds()));
        working.setTimeoutSeconds(parseInt(timeoutBox.getValue(), working.timeoutSeconds()));
    }

    private static int parseInt(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void onDonePressed() {
        commitFields();
        WalkerPlanData result = working.copy();
        onClose(); // closes this screen first so a callback can open another one
        onDone.accept(result);
    }

    private void onPlacePressed() {
        commitFields();
        WalkerPlanData result = working.copy();
        onClose();
        onPlaceInWorld.accept(result);
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (tab == TAB_PATROL && scrollY != 0 && working.patrolNodes().size() > VISIBLE_ROWS) {
            patrolScroll -= scrollY < 0 ? -1 : 1;
            refreshPatrolRows();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    // ---------------------------------------------------------------- render

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int left = left();
        int top = top();

        super.render(g, mouseX, mouseY, partialTick);   // draws renderBackground (panel) first, then the widgets

        if (tab == TAB_PATROL) {
            drawPatrolRows(g, left, top);
        } else {
            drawAttackLabels(g, left, top);
        }
        g.drawString(this.font, "Timeout (s)", left + 10, top + 144, COLOR_IDLE, false);
    }

    /** Drawn by Screen.render before the widgets, so the panel sits under the buttons and is not blurred over. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int left = left();
        int top = top();
        g.fill(0, 0, this.width, this.height, argb(0.5f, 0x000000));
        g.fill(left, top, left + PANEL_WIDTH, top + PANEL_HEIGHT, argb(0.9f, COLOR_PANEL));
        g.fill(left, top, left + PANEL_WIDTH, top + 1, argb(0.9f, COLOR_BORDER));
        g.fill(left, top + PANEL_HEIGHT - 1, left + PANEL_WIDTH, top + PANEL_HEIGHT, argb(0.9f, COLOR_BORDER));
        g.fill(left, top, left + 1, top + PANEL_HEIGHT, argb(0.9f, COLOR_BORDER));
        g.fill(left + PANEL_WIDTH - 1, top, left + PANEL_WIDTH, top + PANEL_HEIGHT, argb(0.9f, COLOR_BORDER));
    }

    private void drawPatrolRows(GuiGraphics g, int left, int top) {
        int x = left + 10;
        int y0 = top + CONTENT_TOP;
        int rowWidth = PANEL_WIDTH - 20 - REMOVE_WIDTH - 6;
        var nodes = working.patrolNodes();
        if (nodes.isEmpty()) {
            g.drawString(this.font, "No patrol nodes", x + 4, y0 + 4, COLOR_IDLE, false);
            return;
        }
        for (int i = 0; i < VISIBLE_ROWS; i++) {
            int index = patrolScroll + i;
            if (index >= nodes.size()) {
                break;
            }
            int y = y0 + i * ROW_HEIGHT;
            int[] node = nodes.get(index);
            g.fill(x, y, x + rowWidth, y + ROW_HEIGHT - 2, argb(0.9f, COLOR_BAR));
            g.drawString(this.font, node[0] + ", " + node[1], x + 4, y + 3, COLOR_TEXT, false);
        }
    }

    private void drawAttackLabels(GuiGraphics g, int left, int top) {
        int fieldTop = top + CONTENT_TOP;
        String[] labels = {"X", "Z", "Radius", "Seconds"};
        for (int i = 0; i < labels.length; i++) {
            g.drawString(this.font, labels[i], left + 10, fieldTop + i * FIELD_ROW_HEIGHT + 4, COLOR_IDLE, false);
        }
    }

    private static int argb(float alpha, int rgb) {
        int alphaByte = Math.max(0, Math.min(255, Math.round(alpha * 255f)));
        return (alphaByte << 24) | (rgb & 0xFFFFFF);
    }
}
