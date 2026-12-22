package dev.letitwalkautopilot.data;

import com.google.gson.JsonElement;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A list of block ids and #tags from a data file, e.g. {@code ["#mypack:cannons", "minecraft:dispenser"]}. */
public record BlockMatch(Set<ResourceLocation> ids, List<TagKey<Block>> tags) {
    public static final BlockMatch NONE = new BlockMatch(Set.of(), List.of());

    public static BlockMatch parse(JsonElement json) {
        if (json == null || json.isJsonNull()) {
            return NONE;
        }
        List<String> values = new ArrayList<>();
        if (json.isJsonArray()) {
            json.getAsJsonArray().forEach(e -> values.add(e.getAsString()));
        } else {
            values.add(json.getAsString());
        }
        Set<ResourceLocation> ids = new HashSet<>();
        List<TagKey<Block>> tags = new ArrayList<>();
        for (String v : values) {
            String s = v.trim();
            boolean tag = s.startsWith("#");
            ResourceLocation rl = ResourceLocation.tryParse(tag ? s.substring(1) : s);
            if (rl == null) {
                throw new IllegalArgumentException("Bad block id or tag: " + v);
            }
            if (tag) {
                tags.add(TagKey.create(Registries.BLOCK, rl));
            } else {
                ids.add(rl);
            }
        }
        return new BlockMatch(ids, tags);
    }

    public boolean isEmpty() {
        return ids.isEmpty() && tags.isEmpty();
    }

    public boolean test(BlockState state) {
        for (TagKey<Block> t : tags) {
            if (state.is(t)) {
                return true;
            }
        }
        return !ids.isEmpty() && ids.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()));
    }
}
