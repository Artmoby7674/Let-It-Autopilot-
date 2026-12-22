package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.spawn.MechList;
import dev.letitwalkautopilot.spawn.SavedBuilds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModContainer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The mod's config menu (Mods, Let It Autopilot, Config): the wild mech spawn list. Left, the mechs; right, the
 * selected one's settings. "Add saved build" picks one of the player's saved schematics or blueprints. Done writes
 * config/letitwalk_autopilot/mechs.json; "General settings" opens the mod's other settings.
 */
public class MechConfigScreen extends Screen {
    private static final int ROW = 14;
    private static final int TEXT = 0xFFFFFF;
    private static final int IDLE = 0xA0A0A0;
    private static final int WARN = 0xFFB050;

    private final Screen parent;
    private final ModContainer container;
    private final List<MechList.Entry> working;
    /** Mechs from datapacks (while a world is open): listed after the file's, read-only. */
    private final List<dev.letitwalkautopilot.data.DataMechs.DataMech> data = dev.letitwalkautopilot.data.DataMechs.all();
    /** Files of entries removed in this session: moved out of the schematics folder on Done. */
    private final List<String> removed = new ArrayList<>();
    private int selected;
    private int scroll;
    private String status = "";
    private int statusColor = IDLE;

    /** Copies made by "Add saved build" in this session: taken out again on Cancel. */
    private final List<String> copied = new ArrayList<>();
    /** The selected mech's saved build (looked up when the selection changes, not every frame). */
    @Nullable
    private SavedBuilds.Build source;
    private EditBox weight;
    private EditBox dimensions;
    private EditBox biomes;

    public MechConfigScreen(ModContainer container, Screen parent) {
        super(Component.literal("Let It Autopilot: wild mechs"));
        this.parent = parent;
        this.container = container;
        this.working = MechList.copy();
        this.selected = working.isEmpty() ? -1 : 0;
    }

    // ---------------------------------------------------------------- layout

    private int listX() {
        return 10;
    }

    private int listY() {
        return 32;
    }

    private int listW() {
        return Math.min(180, width / 2 - 20);
    }

    private int listRows() {
        return Math.max(3, (height - listY() - 40) / ROW);
    }

    private int edX() {
        return listX() + listW() + 14;
    }

    private int edW() {
        return Math.min(240, width - edX() - 10);
    }

    @Override
    protected void init() {
        int bottom = height - 28;
        addRenderableWidget(Button.builder(Component.literal("Add saved build"), b -> openAdd())
                .bounds(listX(), bottom, listW(), 20).build());
        int bw = (width - edX() - 10 - 8) / 3;
        addRenderableWidget(Button.builder(Component.literal("General settings"), b -> openGeneral())
                .bounds(edX(), bottom, Math.max(bw, 60), 20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> cancel())
                .bounds(edX() + bw + 4, bottom, Math.max(bw, 40), 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> saveAndClose())
                .bounds(edX() + 2 * (bw + 4), bottom, Math.max(bw, 40), 20).build());

        MechList.Entry e = current();
        if (e == null) {
            return;
        }
        int x = edX();
        int w = edW();
        int half = (w - 4) / 2;
        int y = listY() + 26;
        addRenderableWidget(CycleButton.onOffBuilder(e.enabled)
                .create(x, y, half, 20, Component.literal("Spawns"), (b, v) -> e.enabled = v));
        addRenderableWidget(CycleButton.<Integer>builder(v -> Component.literal(String.valueOf(v)))
                .withValues(List.of(1, 2, 3, 4, 5, 6, 7, 8)).withInitialValue(e.sizeClass)
                .create(x + half + 4, y, half, 20, Component.literal("Size class"), (b, v) -> e.sizeClass = v));
        y += 24;
        List<String> behaviors = new ArrayList<>(MechList.behaviors());
        if (!behaviors.contains(e.behaviorName())) {
            behaviors.add(e.behaviorName());   // from a datapack this game has not loaded
        }
        addRenderableWidget(CycleButton.<String>builder(v -> Component.literal(capital(v.replace('_', ' '))))
                .withValues(behaviors).withInitialValue(e.behaviorName())
                .create(x, y, half, 20, Component.literal("Behavior"), (b, v) -> e.behavior = MechList.behaviorIndex(v)));
        addRenderableWidget(CycleButton.onOffBuilder(e.water)
                .create(x + half + 4, y, half, 20, Component.literal("Over water"), (b, v) -> e.water = v));
        y += 34;
        weight = field(x + 70, y, w - 70, trim(e.weight), "1");
        y += 24;
        dimensions = field(x + 70, y, w - 70, String.join(", ", e.dimensions), "any");
        dimensions.setMaxLength(512);
        y += 24;
        biomes = field(x + 70, y, w - 70, String.join(", ", e.biomes), "any land biome");
        biomes.setMaxLength(1024);
        y += 30;
        source = SavedBuilds.source(e);
        Button update = addRenderableWidget(Button.builder(Component.literal("Update from save"), b -> update(e, source))
                .bounds(x, y, half, 20).build());
        update.active = source != null;
        addRenderableWidget(Button.builder(Component.literal("Remove"), b -> remove())
                .bounds(x + half + 4, y, half, 20).build());
    }

    private EditBox field(int x, int y, int w, String value, String hint) {
        EditBox box = new EditBox(font, x, y, w, 18, Component.empty());
        box.setMaxLength(64);
        box.setValue(value);
        box.setHint(Component.literal(hint).withStyle(s -> s.withColor(0x707070)));
        addRenderableWidget(box);
        return box;
    }

    @Nullable
    private MechList.Entry current() {
        return selected >= 0 && selected < working.size() ? working.get(selected) : null;
    }

    /** The selected datapack mech, or null. */
    @Nullable
    private dev.letitwalkautopilot.data.DataMechs.DataMech currentData() {
        int i = selected - working.size();
        return i >= 0 && i < data.size() ? data.get(i) : null;
    }

    private int rows() {
        return working.size() + data.size();
    }

    // ---------------------------------------------------------------- actions

    /** Takes the text fields' values into the selected entry. */
    private void commitFields() {
        MechList.Entry e = current();
        if (e == null || weight == null) {
            return;
        }
        try {
            e.weight = Math.max(0, Double.parseDouble(weight.getValue().trim().replace(',', '.')));
        } catch (NumberFormatException ignored) {
            // keep the old weight
        }
        e.dimensions = split(dimensions.getValue());
        e.biomes = split(biomes.getValue());
    }

    private static List<String> split(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.split("[,\\s]+")) {
            if (!s.isBlank()) {
                out.add(s.trim().toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    private void select(int index) {
        commitFields();
        selected = index;
        rebuildWidgets();
    }

    private void openAdd() {
        commitFields();
        Minecraft.getInstance().setScreen(new AddBuildScreen(this, working));
    }

    /** Called by the add screen with the build the player picked. */
    void add(SavedBuilds.Build build) {
        List<String> taken = new ArrayList<>();
        for (MechList.Entry e : working) {
            taken.add(e.file);
        }
        try {
            MechList.Entry e = new MechList.Entry();
            e.file = SavedBuilds.copyIn(build, null, taken);
            e.source = build.path();
            removed.remove(e.file);
            copied.add(e.file);
            working.add(e);
            selected = working.size() - 1;
            scroll = Math.max(0, selected - listRows() + 1);
            setStatus("Added " + e.name() + ": set it up, then press Done", TEXT);
        } catch (IOException ex) {
            LetItWalkAutopilot.LOGGER.warn("Could not copy {}", build.path(), ex);
            setStatus("Could not copy " + build.name() + ": " + ex.getMessage(), WARN);
        }
    }

    private void update(MechList.Entry e, @Nullable SavedBuilds.Build source) {
        if (source == null) {
            return;
        }
        try {
            SavedBuilds.copyIn(source, e.file, List.of());
            setStatus("Updated " + e.name() + " from " + source.path(), TEXT);
        } catch (IOException ex) {
            setStatus("Could not update: " + ex.getMessage(), WARN);
        }
    }

    private void remove() {
        MechList.Entry e = current();
        if (e == null) {
            return;
        }
        removed.add(e.file);
        working.remove(selected);
        selected = Math.min(selected, working.size() - 1);
        weight = null;
        setStatus("Removed " + e.name() + " (press Done to keep the change)", TEXT);
        rebuildWidgets();
    }

    private void cancel() {
        for (String f : copied) {
            SavedBuilds.retire(f);
        }
        onClose();
    }

    private void openGeneral() {
        commitFields();
        Minecraft.getInstance().setScreen(new net.neoforged.neoforge.client.gui.ConfigurationScreen(container, this));
    }

    private void saveAndClose() {
        commitFields();
        try {
            MechList.save(working);
            for (String f : removed) {
                if (working.stream().noneMatch(e -> e.file.equalsIgnoreCase(f))) {
                    SavedBuilds.retire(f);
                }
            }
            onClose();
        } catch (IOException ex) {
            LetItWalkAutopilot.LOGGER.warn("Could not save the mech list", ex);
            setStatus("Could not save: " + ex.getMessage(), WARN);
        }
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    private void setStatus(String text, int color) {
        status = text;
        statusColor = color;
    }

    // ---------------------------------------------------------------- drawing and input

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 8, TEXT);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.getSingleplayerServer() == null) {
            g.drawCenteredString(font, "On a server: this edits your own files. The server uses its own mechs.json.",
                    width / 2, 19, WARN);
        }

        // The spawn list.
        int x = listX();
        int y = listY();
        g.fill(x - 2, y - 2, x + listW() + 2, y + listRows() * ROW + 2, 0x80000000);
        if (rows() == 0) {
            g.drawString(font, "No mechs yet.", x + 4, y + 4, IDLE, false);
            g.drawString(font, "Press \"Add saved build\".", x + 4, y + 4 + ROW, IDLE, false);
        }
        for (int i = 0; i < listRows() && scroll + i < rows(); i++) {
            int index = scroll + i;
            boolean fromData = index >= working.size();
            MechList.Entry e = fromData ? data.get(index - working.size()).entry() : working.get(index);
            int ry = y + i * ROW;
            boolean hover = mouseX >= x && mouseX < x + listW() && mouseY >= ry && mouseY < ry + ROW;
            if (index == selected) {
                g.fill(x, ry, x + listW(), ry + ROW, 0xFF3C3C3C);
            } else if (hover) {
                g.fill(x, ry, x + listW(), ry + ROW, 0x40FFFFFF);
            }
            String tag = (fromData ? "  DP " : "  ") + e.sizeClass + " "
                    + e.behaviorName().substring(0, Math.min(3, e.behaviorName().length()));
            int tagW = font.width(tag);
            String label = fromData ? data.get(index - working.size()).name() : e.name();
            g.drawString(font, font.plainSubstrByWidth(label, listW() - 8 - tagW), x + 4, ry + 3,
                    e.enabled && !fromData ? TEXT : IDLE, false);
            g.drawString(font, tag, x + listW() - 4 - tagW, ry + 3, IDLE, false);
        }

        // The selected mech's settings.
        MechList.Entry e = current();
        dev.letitwalkautopilot.data.DataMechs.DataMech dm = currentData();
        int ex = edX();
        if (dm != null) {
            MechList.Entry d = dm.entry();
            int ly = listY();
            g.drawString(font, font.plainSubstrByWidth(dm.name(), edW()), ex, ly, TEXT, false);
            g.drawString(font, font.plainSubstrByWidth("From a datapack: " + dm.id(), edW()), ex, ly + 11, IDLE, false);
            String[] lines = {
                    "Spawns: " + (d.enabled ? "on" : "off") + "    Size class: " + d.sizeClass,
                    "Behavior: " + capital(d.behaviorName().replace('_', ' ')) + "    Over water: " + (d.water ? "on" : "off"),
                    "Weight: " + trim(d.weight),
                    "Dimensions: " + (d.dimensions.isEmpty() ? "any" : String.join(", ", d.dimensions)),
                    "Biomes: " + (d.biomes.isEmpty() ? "any land biome" : String.join(", ", d.biomes))};
            for (int i = 0; i < lines.length; i++) {
                g.drawString(font, font.plainSubstrByWidth(lines[i], edW()), ex, ly + 30 + i * 12, TEXT, false);
            }
            g.drawString(font, "Read-only: change it in its datapack.", ex, ly + 30 + lines.length * 12 + 8,
                    0x707070, false);
        } else if (e != null) {
            g.drawString(font, font.plainSubstrByWidth(e.name(), edW()), ex, listY(), TEXT, false);
            String from = source != null ? "From " + source.path() : e.source.isEmpty() ? "In the schematics folder"
                    : "Save not found: " + e.source;
            g.drawString(font, font.plainSubstrByWidth(from, edW()), ex, listY() + 11, IDLE, false);
            int fy = listY() + 26 + 24 + 34;
            g.drawString(font, "Weight", ex, fy + 5, IDLE, false);
            g.drawString(font, "Dimensions", ex, fy + 24 + 5, IDLE, false);
            g.drawString(font, "Biomes", ex, fy + 48 + 5, IDLE, false);
            g.drawString(font, "Ids or #tags, separated by commas. Empty: anywhere.", ex, fy + 72 - 4, 0x707070, false);
        } else {
            g.drawString(font, "Select a mech, or add one from your saved builds.", ex, listY(), IDLE, false);
            g.drawString(font, "Save it with the Schematic and Quill (not assembled)", ex, listY() + 16, 0x707070, false);
            g.drawString(font, "or with Sable Photomancy (assembled).", ex, listY() + 27, 0x707070, false);
        }
        if (!status.isEmpty()) {
            g.drawString(font, font.plainSubstrByWidth(status, width - 20), 10, height - 40, statusColor, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int x = listX();
        int y = listY();
        if (button == 0 && mouseX >= x && mouseX < x + listW() && mouseY >= y && mouseY < y + listRows() * ROW) {
            int index = scroll + (int) ((mouseY - y) / ROW);
            if (index < rows() && index != selected) {
                select(index);
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX < edX()) {
            scroll = Math.max(0, Math.min(Math.max(0, rows() - listRows()), scroll - (int) Math.signum(scrollY)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private static String capital(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
