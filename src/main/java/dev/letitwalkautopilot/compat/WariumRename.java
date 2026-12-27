package dev.letitwalkautopilot.compat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Warium 1.4.0 renames the mod and many of its blocks and items, which would empty every world and schematic made with
 * WariumCE. This tells the game which new name each old one became (NeoForge registry aliases), so saved blocks, items,
 * machines and entities load as their new versions.
 *
 * <p>It only acts when the new mod is there and the old one is not. The old names are kept in
 * {@code warium_old_names.json}. A name is matched to the same name, else to one that only differs in underscores,
 * else to a single nearly identical one no other name claims (a fixed typo). Names given by the player in
 * {@code config/letitwalk_autopilot/warium_names.json} come first. What could not be matched is written to
 * {@code warium_names_report.txt} next to it, and the title screen warns before a world is opened.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, bus = EventBusSubscriber.Bus.MOD)
public final class WariumRename {
    /** The new mod's name: Warium Overhaul already looks for it. */
    private static final String NEW = "warium";
    private static final String CURRENT = "wariumce";
    /** Every name the mod has gone by before, for saves of either. */
    private static final List<String> OLD = List.of(CURRENT, "crusty_chunks");
    /** Losing one of these from a save matters; a missing sound or particle does not. */
    private static final Set<String> SAVED = Set.of("minecraft:block", "minecraft:item", "minecraft:entity_type",
            "minecraft:block_entity_type", "minecraft:fluid");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile List<String> unmatched = List.of();

    private WariumRename() {
    }

    /** Blocks, items and entities of the old mod with no new name yet ("block battle_cannon_breech"). */
    public static List<String> unmatched() {
        return unmatched;
    }

    private static Path folder() {
        return FMLPaths.CONFIGDIR.get().resolve(LetItWalkAutopilot.MODID);
    }

    @SubscribeEvent
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(WariumRename::apply);
    }

    private static Set<String> names(Registry<?> registry, String namespace) {
        Set<String> out = new HashSet<>();
        for (ResourceLocation id : registry.keySet()) {
            if (id.getNamespace().equals(namespace)) {
                out.add(id.getPath());
            }
        }
        return out;
    }

    static void apply() {
        if (names(BuiltInRegistries.BLOCK, NEW).isEmpty() || !names(BuiltInRegistries.BLOCK, CURRENT).isEmpty()) {
            return;
        }
        try {
            convert(oldNames(), playerNames());
        } catch (IOException | RuntimeException e) {
            LetItWalkAutopilot.LOGGER.error("Could not convert old Warium names", e);
            unmatched = List.of("everything (see the log)");
        }
    }

    private static Map<String, List<String>> oldNames() throws IOException {
        try (InputStream in = WariumRename.class.getResourceAsStream("/warium_old_names.json")) {
            if (in == null) {
                throw new IOException("warium_old_names.json is missing");
            }
            return GSON.fromJson(new InputStreamReader(in, StandardCharsets.UTF_8),
                    new TypeToken<Map<String, List<String>>>() { }.getType());
        }
    }

    /** The player's own "old name": "new name" pairs, without the mod's name in front (it is ignored if given). */
    private static Map<String, String> playerNames() throws IOException {
        Path file = folder().resolve("warium_names.json");
        if (!Files.exists(file)) {
            Files.createDirectories(folder());
            Files.writeString(file, "{\n}\n");
            return Map.of();
        }
        Map<String, String> out = new HashMap<>();
        try (Reader in = Files.newBufferedReader(file)) {
            Map<String, String> given = GSON.fromJson(in, new TypeToken<Map<String, String>>() { }.getType());
            if (given != null) {
                given.forEach((from, to) -> out.put(path(from), path(to)));
            }
        } catch (JsonParseException e) {
            LetItWalkAutopilot.LOGGER.error("{} is not valid, ignoring it", file, e);
        }
        return out;
    }

    private static String path(String name) {
        return name.substring(name.indexOf(':') + 1).trim().toLowerCase(Locale.ROOT);
    }

    private static void convert(Map<String, List<String>> old, Map<String, String> player) throws IOException {
        List<String> missing = new ArrayList<>();
        Map<String, String> renamed = new TreeMap<>();
        int same = 0;
        for (Map.Entry<String, List<String>> entry : old.entrySet()) {
            Registry<?> registry = BuiltInRegistries.REGISTRY.get(ResourceLocation.parse(entry.getKey()));
            if (registry == null) {
                continue;
            }
            String kind = path(entry.getKey());
            Map<String, String> found = match(entry.getValue(), names(registry, NEW), player);
            for (String name : entry.getValue()) {
                String now = found.get(name);
                if (now == null) {
                    if (SAVED.contains(entry.getKey())) {
                        missing.add(kind + " " + name);
                    }
                    continue;
                }
                for (String mod : OLD) {
                    registry.addAlias(ResourceLocation.fromNamespaceAndPath(mod, name),
                            ResourceLocation.fromNamespaceAndPath(NEW, now));
                }
                if (now.equals(name)) {
                    same++;
                } else {
                    renamed.put(kind + " " + name, now);
                }
            }
        }
        unmatched = List.copyOf(missing);
        LetItWalkAutopilot.LOGGER.info("Old Warium names: {} kept, {} renamed, {} without a new name", same,
                renamed.size(), missing.size());

        StringBuilder report = new StringBuilder("Old Warium names and what they load as now.\n\n");
        report.append("No new name found (these would vanish from worlds): ").append(missing.size()).append('\n');
        missing.forEach(m -> report.append("  ").append(m).append('\n'));
        report.append("\nTo fix one, add a line to warium_names.json: \"old name\": \"new name\"\n");
        report.append("\nRenamed (check these): ").append(renamed.size()).append('\n');
        renamed.forEach((from, to) -> report.append("  ").append(from).append(" -> ").append(to).append('\n'));
        report.append("\nSame name: ").append(same).append('\n');
        Files.createDirectories(folder());
        Files.writeString(folder().resolve("warium_names_report.txt"), report.toString());
    }

    /** Old name to new name, surest matches first, so a guess never takes a name that belongs to another. */
    static Map<String, String> match(List<String> old, Set<String> now, Map<String, String> player) {
        Map<String, String> out = new HashMap<>();
        Set<String> free = new HashSet<>(now);
        for (String name : old) {
            String given = player.get(name);
            if (given != null && now.contains(given)) {
                out.put(name, given);
                free.remove(given);
            }
        }
        for (String name : old) {
            if (!out.containsKey(name) && now.contains(name)) {
                out.put(name, name);
                free.remove(name);
            }
        }
        for (int most = 0; most <= 2; most++) {   // underscores only, then one letter off, then two
            Map<String, String> step = new HashMap<>();
            Map<String, Integer> wanted = new HashMap<>();
            for (String name : old) {
                if (out.containsKey(name)) {
                    continue;
                }
                String only = null;
                int hits = 0;
                for (String candidate : free) {
                    if (near(plain(name), plain(candidate), most)) {
                        only = candidate;
                        hits++;
                    }
                }
                if (hits == 1) {
                    step.put(name, only);
                    wanted.merge(only, 1, Integer::sum);
                }
            }
            step.forEach((from, to) -> {
                if (wanted.get(to) == 1) {
                    out.put(from, to);
                    free.remove(to);
                }
            });
        }
        return out;
    }

    private static String plain(String name) {
        return name.replace("_", "");
    }

    /** Whether two names are at most {@code most} letters apart. Numbers must agree: era_1 is not era_2. */
    private static boolean near(String a, String b, int most) {
        if (most == 0 || a.length() < 8) {
            return a.equals(b);
        }
        if (Math.abs(a.length() - b.length()) > most || !a.replaceAll("\\D", "").equals(b.replaceAll("\\D", ""))) {
            return false;
        }
        int[] row = new int[b.length() + 1];
        for (int j = 0; j < row.length; j++) {
            row[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j < row.length; j++) {
                int above = row[j];
                row[j] = Math.min(Math.min(row[j], row[j - 1]) + 1,
                        diagonal + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diagonal = above;
            }
        }
        return row[b.length()] <= most;
    }
}
