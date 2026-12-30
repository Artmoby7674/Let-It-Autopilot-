package dev.letitwalkautopilot.spawn;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.neoforged.fml.loading.FMLPaths;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * The mechs that spawn in the wild: {@code config/letitwalk_autopilot/mechs.json}, one entry per schematic in the
 * schematics folder, with its own spawn settings. Edited in game from the mod's config menu (Mods, Let It Autopilot,
 * Config), or by hand. Schematics already in the folder with the old naming rules
 * ({@code <behavior>_<body>_<size>.nbt}) are added on their own the first time the list is read.
 */
public final class MechList {
    /** The behaviors that can be picked (built-in ones first, then datapack ones). */
    public static List<String> behaviors() {
        return dev.letitwalkautopilot.data.WalkerBehaviors.names();
    }
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** One schematic's spawn settings. */
    public static final class Entry {
        /** File name in the schematics folder, e.g. {@code mecha1.nbt}. */
        public String file;
        /** Where it was copied from (relative to the game folder), to update it from a newer save; may be empty. */
        public String source = "";
        public boolean enabled = true;
        /** A behavior name (built in or from a datapack). */
        public String behavior = "aggressive";
        /** 1 (small, from the start) to 8 (huge, late). */
        public int sizeClass = 1;
        /** How often it is picked compared with others of the same size class (1 = normal). */
        public double weight = 1;
        /** Dimension ids it may spawn in; empty: any. */
        public List<String> dimensions = new ArrayList<>(List.of("minecraft:overworld"));
        /** Biome ids or #tags it may spawn in; empty: any land biome. */
        public List<String> biomes = new ArrayList<>();
        /** Whether it may spawn over oceans and rivers. */
        public boolean water;

        public String name() {
            return file.endsWith(".nbt") ? file.substring(0, file.length() - 4) : file;
        }

        public String behaviorName() {
            return behavior == null || behavior.isBlank() ? "aggressive" : behavior;
        }

        public MechProfile profile() {
            return new MechProfile(file, behavior, false, name(), sizeClass);
        }
    }

    /** The file is there but could not be read (a typo): it is kept aside before anything is written over it. */
    private static boolean unreadable;
    private static List<Entry> cache;
    private static FileTime cacheTime;

    private MechList() {
    }

    public static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve(LetItWalkAutopilot.MODID).resolve("mechs.json");
    }

    /** The list as saved (re-read when the file changes). Never null. */
    public static synchronized List<Entry> get() {
        Path f = file();
        try {
            FileTime time = Files.exists(f) ? Files.getLastModifiedTime(f) : null;
            if (cache != null && java.util.Objects.equals(time, cacheTime)) {
                return cache;
            }
            List<Entry> list = time == null ? new ArrayList<>() : read(f);
            if (adoptLegacy(list) || time == null) {
                save(list);
                time = Files.getLastModifiedTime(f);
            }
            cache = list;
            cacheTime = time;
            unreadable = false;
        } catch (IOException | RuntimeException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not read {}: no wild mechs from it until it is fixed", f, e);
            cache = new ArrayList<>();
            cacheTime = null;
            unreadable = true;
        }
        return cache;
    }

    /** A copy to edit (the config menu); write it back with {@link #save}. */
    public static List<Entry> copy() {
        List<Entry> out = new ArrayList<>();
        for (Entry e : get()) {
            out.add(GSON.fromJson(GSON.toJson(e), Entry.class));
        }
        return out;
    }

    @Nullable
    public static Entry find(String name) {
        for (Entry e : get()) {
            if (e.name().equalsIgnoreCase(name) || e.file.equalsIgnoreCase(name)) {
                return e;
            }
        }
        return null;
    }

    public static synchronized void save(List<Entry> list) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("_help", "Wild mechs. Each entry is a schematic in the schematics folder next to this file. "
                + "behavior: passive, aggressive, cautious, skittish, guardian or one a datapack adds. sizeClass: 1 (spawns from the start) "
                + "to 8 (needs many mechs defeated). weight: how often it is picked (1 = normal). dimensions / biomes: "
                + "where it may spawn (empty = anywhere; biomes may be ids or #tags). water: may spawn over oceans "
                + "and rivers. Easiest to edit in game: Mods > Let It Autopilot > Config.");
        JsonArray mechs = new JsonArray();
        for (Entry e : list) {
            JsonObject o = GSON.toJsonTree(e).getAsJsonObject();
            o.addProperty("behavior", e.behaviorName());
            mechs.add(o);
        }
        root.add("mechs", mechs);
        Path f = file();
        Files.createDirectories(f.getParent());
        if (unreadable && Files.exists(f)) {
            Path aside = f.resolveSibling("mechs.json.bak");
            Files.copy(f, aside, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            LetItWalkAutopilot.LOGGER.warn("{} could not be read: the old file is kept as {}", f, aside);
        }
        // Written next to it first, so a crash halfway never leaves half a file.
        Path fresh = f.resolveSibling("mechs.json.new");
        Files.writeString(fresh, GSON.toJson(root), StandardCharsets.UTF_8);
        Files.move(fresh, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        unreadable = false;
        cache = null;
    }

    private static List<Entry> read(Path f) throws IOException {
        JsonObject root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
        List<Entry> out = new ArrayList<>();
        if (root.has("mechs")) {
            for (JsonElement el : root.getAsJsonArray("mechs")) {
                Entry e = parseEntry(el.getAsJsonObject(), null);
                if (e != null) {
                    out.add(e);
                }
            }
        }
        return out;
    }

    /** One mech's settings from JSON; file overrides the "file" key when given. Null if it names no file. */
    @org.jetbrains.annotations.Nullable
    public static Entry parseEntry(JsonObject json, @org.jetbrains.annotations.Nullable String file) {
        JsonObject o = json.deepCopy();
        String behavior = o.has("behavior") ? o.get("behavior").getAsString() : "aggressive";
        o.remove("behavior");
        Entry e = GSON.fromJson(o, Entry.class);
        if (e == null) {
            return null;
        }
        if (file != null) {
            e.file = file;
        }
        if (e.file == null || e.file.isBlank()) {
            return null;
        }
        e.behavior = behaviorIndex(behavior);
        e.sizeClass = Math.max(1, Math.min(8, e.sizeClass));
        e.weight = Math.max(0, e.weight);
        if (e.dimensions == null) {
            e.dimensions = new ArrayList<>();
        }
        if (e.biomes == null) {
            e.biomes = new ArrayList<>();
        }
        if (e.source == null) {
            e.source = "";
        }
        return e;
    }

    /** A behavior name as written in a file: lower case; unknown ones are kept (a datapack may add them later). */
    public static String behaviorIndex(String name) {
        String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        return n.isEmpty() ? "aggressive" : n;
    }

    /** Adds schematics named with the old rules that the list does not have yet. True if any were added. */
    private static boolean adoptLegacy(List<Entry> list) {
        Path dir = MechSpawner.schematicFolder();
        if (!Files.isDirectory(dir)) {
            return false;
        }
        boolean added = false;
        try (Stream<Path> files = Files.list(dir)) {
            for (Path p : files.toList()) {
                String name = p.getFileName().toString();
                if (!name.toLowerCase(Locale.ROOT).endsWith(".nbt")
                        || list.stream().anyMatch(e -> e.file.equalsIgnoreCase(name))) {
                    continue;
                }
                Optional<MechProfile> parsed = MechProfile.parse(name);
                if (parsed.isEmpty()) {
                    continue;
                }
                Entry e = new Entry();
                e.file = name;
                e.behavior = parsed.get().behavior();
                e.sizeClass = parsed.get().sizeClass();
                e.dimensions = new ArrayList<>();   // they spawned anywhere before
                list.add(e);
                added = true;
            }
        } catch (IOException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not list mech schematics", e);
        }
        return added;
    }
}
