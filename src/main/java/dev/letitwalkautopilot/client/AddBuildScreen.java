package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.spawn.MechList;
import dev.letitwalkautopilot.spawn.SavedBuilds;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Picks one of the player's saved builds (Create schematics and Sable Photomancy blueprints) to add as a wild mech.
 * Newest first; builds without a Walker Core are marked, and those already in the list are shown greyed out.
 */
public class AddBuildScreen extends Screen {
    private static final int ROW = 14;

    private final MechConfigScreen parent;
    private final List<String> added = new ArrayList<>();
    private final List<SavedBuilds.Build> all;
    private List<SavedBuilds.Build> shown;
    private EditBox search;
    private int scroll;

    AddBuildScreen(MechConfigScreen parent, List<MechList.Entry> current) {
        super(Component.literal("Add a saved build"));
        this.parent = parent;
        for (MechList.Entry e : current) {
            added.add(e.source);
        }
        this.all = SavedBuilds.scan();
        this.shown = all;
    }

    private int listX() {
        return width / 2 - listW() / 2;
    }

    private int listW() {
        return Math.min(320, width - 20);
    }

    private int listY() {
        return 50;
    }

    private int rows() {
        return Math.max(3, (height - listY() - 40) / ROW);
    }

    @Override
    protected void init() {
        search = new EditBox(font, listX(), 26, listW(), 18, Component.literal("Search"));
        search.setHint(Component.literal("Search saved builds").withStyle(s -> s.withColor(0x707070)));
        search.setResponder(this::filter);
        addRenderableWidget(search);
        setInitialFocus(search);
        addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(width / 2 - 50, height - 28, 100, 20).build());
    }

    private void filter(String text) {
        String q = text.toLowerCase(Locale.ROOT).trim();
        shown = q.isEmpty() ? all : all.stream().filter(b -> b.path().toLowerCase(Locale.ROOT).contains(q)).toList();
        scroll = 0;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFF);
        int x = listX();
        int y = listY();
        g.fill(x - 2, y - 2, x + listW() + 2, y + rows() * ROW + 2, 0x80000000);
        if (shown.isEmpty()) {
            g.drawString(font, all.isEmpty() ? "No saved builds in schematics/ or Sable-Schematics/."
                    : "Nothing matches.", x + 4, y + 4, 0xA0A0A0, false);
        }
        for (int i = 0; i < rows() && scroll + i < shown.size(); i++) {
            SavedBuilds.Build b = shown.get(scroll + i);
            int ry = y + i * ROW;
            boolean taken = added.contains(b.path());
            if (!taken && mouseX >= x && mouseX < x + listW() && mouseY >= ry && mouseY < ry + ROW) {
                g.fill(x, ry, x + listW(), ry + ROW, 0x40FFFFFF);
            }
            String kind = (b.blueprint() ? "Photomancy" : "Schematic") + (b.hasCore() ? "" : ", no Walker Core")
                    + (taken ? ", added" : "");
            int kw = font.width(kind);
            int color = taken ? 0x707070 : 0xFFFFFF;
            g.drawString(font, font.plainSubstrByWidth(b.path(), listW() - 12 - kw), x + 4, ry + 3, color, false);
            g.drawString(font, kind, x + listW() - 4 - kw, ry + 3,
                    taken ? 0x707070 : b.hasCore() ? 0xA0A0A0 : 0xFFB050, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int x = listX();
        int y = listY();
        if (button == 0 && mouseX >= x && mouseX < x + listW() && mouseY >= y && mouseY < y + rows() * ROW) {
            int index = scroll + (int) ((mouseY - y) / ROW);
            if (index < shown.size() && !added.contains(shown.get(index).path())) {
                parent.add(shown.get(index));
                onClose();
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll = Math.max(0, Math.min(Math.max(0, shown.size() - rows()), scroll - (int) Math.signum(scrollY)));
        return true;
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }
}
