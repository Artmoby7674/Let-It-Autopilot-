package dev.letitwalkautopilot.spawn;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Builds the player saved in this game folder: Create schematics ({@code schematics/}, from the Schematic and Quill)
 * and Sable Photomancy blueprints ({@code Sable-Schematics/}). Used by the config menu to add mechs to the spawn list.
 */
public final class SavedBuilds {
    /** A saved build. {@code path} is relative to the game folder. */
    public record Build(String path, String name, boolean blueprint, boolean hasCore, long modified) {
    }

    private SavedBuilds() {
    }

    public static Path gameDir() {
        return FMLPaths.GAMEDIR.get();
    }

    /** Every saved build, newest first. */
    public static List<Build> scan() {
        List<Build> out = new ArrayList<>();
        for (String folder : new String[]{"schematics", "Sable-Schematics"}) {
            Path dir = gameDir().resolve(folder);
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(dir, 4)) {
                for (Path p : files.toList()) {
                    String n = p.getFileName().toString();
                    if (!Files.isRegularFile(p) || !n.toLowerCase(Locale.ROOT).endsWith(".nbt")) {
                        continue;
                    }
                    Build b = read(p);
                    if (b != null) {
                        out.add(b);
                    }
                }
            } catch (IOException e) {
                LetItWalkAutopilot.LOGGER.warn("Could not list saved builds in {}", dir, e);
            }
        }
        out.sort(Comparator.comparingLong(Build::modified).reversed());
        return out;
    }

    private static Build read(Path p) {
        try {
            CompoundTag tag = NbtIo.readCompressed(p, NbtAccounter.create(64L * 1024 * 1024));
            boolean blueprint = MechSpawner.isBlueprint(tag);
            boolean core;
            if (blueprint) {
                core = false;
                for (Tag s : tag.getList("sub_levels", Tag.TAG_COMPOUND)) {
                    if (hasCore(((CompoundTag) s).getList("block_palette", Tag.TAG_COMPOUND))) {
                        core = true;
                        break;
                    }
                }
            } else if (tag.contains("blocks")) {
                core = hasCore(tag.getList("palette", Tag.TAG_COMPOUND));
                for (Tag pal : tag.getList("palettes", Tag.TAG_LIST)) {
                    core |= hasCore((ListTag) pal);
                }
            } else {
                return null;   // not a schematic or blueprint
            }
            String name = p.getFileName().toString();
            return new Build(gameDir().relativize(p).toString().replace('\\', '/'),
                    name.substring(0, name.length() - 4), blueprint, core,
                    Files.getLastModifiedTime(p).toMillis());
        } catch (IOException | RuntimeException e) {
            return null;   // unreadable: not listed
        }
    }

    private static boolean hasCore(ListTag palette) {
        for (Tag t : palette) {
            if (t instanceof CompoundTag c && "let_it_walk:walker_core".equals(c.getString("Name"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Copies a saved build into the schematics folder as {@code fileName} (replacing an older copy). The name is made
     * safe and unique among {@code taken} when {@code fileName} is null. Returns the file name used.
     */
    public static String copyIn(Build build, String fileName, List<String> taken) throws IOException {
        Path dir = MechSpawner.schematicFolder();
        Files.createDirectories(dir);
        String name = fileName;
        if (name == null) {
            String base = build.name().replaceAll("[^A-Za-z0-9_.-]", "_");
            name = base + ".nbt";
            for (int i = 2; taken.stream().anyMatch(name::equalsIgnoreCase) || Files.exists(dir.resolve(name)); i++) {
                name = base + "_" + i + ".nbt";
            }
        }
        Files.copy(gameDir().resolve(build.path()), dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        return name;
    }

    /** Takes a mech's schematic out of the schematics folder (into schematics/removed, so nothing is lost). */
    public static void retire(String fileName) {
        Path dir = MechSpawner.schematicFolder();
        Path f = dir.resolve(fileName);
        if (!Files.isRegularFile(f)) {
            return;
        }
        try {
            Path removed = dir.resolve("removed");
            Files.createDirectories(removed);
            Files.move(f, removed.resolve(fileName), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not move {} out of the schematics folder", f, e);
        }
    }

    /** The saved build a list entry was copied from, if it is still there. */
    public static Build source(MechList.Entry e) {
        if (e.source == null || e.source.isEmpty()) {
            return null;
        }
        Path p = gameDir().resolve(e.source);
        return Files.isRegularFile(p) ? read(p) : null;
    }
}
