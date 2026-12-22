package dev.letitwalkautopilot.data;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.spawn.MechList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Wild mechs shipped in datapacks: data/&lt;namespace&gt;/letitwalk_autopilot/mechs/&lt;name&gt;.json with the same
 * settings as an entry of mechs.json (enabled, behavior, sizeClass, weight, dimensions, biomes, water), next to the
 * build itself, &lt;name&gt;.nbt (a Create schematic or a Sable Photomancy blueprint). "schematic" can point at another
 * file in that folder instead, e.g. {@code "schematic": "mypack:big/spider"}. They spawn alongside the mechs.json ones;
 * /autopilot spawn knows them as &lt;name&gt; (slashes written as dots).
 */
public final class DataMechs extends SimpleJsonResourceReloadListener {
    private static final String FOLDER = LetItWalkAutopilot.MODID + "/mechs";

    public record DataMech(ResourceLocation id, String name, MechList.Entry entry, CompoundTag schematic) {
    }

    private static volatile List<DataMech> mechs = List.of();

    public DataMechs() {
        super(new Gson(), FOLDER);
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        List<DataMech> out = new ArrayList<>();
        files.forEach((id, json) -> {
            try {
                JsonObject o = json.getAsJsonObject();
                ResourceLocation schematic = o.has("schematic")
                        ? ResourceLocation.parse(GsonHelper.getAsString(o, "schematic")) : id;
                ResourceLocation file = schematic.withPath(FOLDER + "/" + schematic.getPath() + ".nbt");
                Optional<Resource> res = manager.getResource(file);
                if (res.isEmpty()) {
                    LetItWalkAutopilot.LOGGER.error("Datapack mech {}: no schematic at data/{}/{}", id,
                            file.getNamespace(), file.getPath());
                    return;
                }
                CompoundTag tag;
                try (InputStream in = res.get().open()) {
                    tag = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
                }
                String name = id.getPath().replace('/', '.');
                MechList.Entry entry = MechList.parseEntry(o, name + ".nbt");
                if (entry != null) {
                    out.add(new DataMech(id, name, entry, tag));
                }
            } catch (Exception e) {
                LetItWalkAutopilot.LOGGER.error("Bad datapack mech {}: {}", id, e.getMessage());
            }
        });
        mechs = List.copyOf(out);
        LetItWalkAutopilot.LOGGER.info("Loaded {} datapack wild mechs", out.size());
    }

    public static List<DataMech> all() {
        return mechs;
    }

    @Nullable
    public static DataMech find(String name) {
        for (DataMech m : mechs) {
            if (m.name().equalsIgnoreCase(name) || m.id().toString().equalsIgnoreCase(name)) {
                return m;
            }
        }
        return null;
    }
}
