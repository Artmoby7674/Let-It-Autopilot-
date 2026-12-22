package dev.letitwalkautopilot.data;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Guns the walker's own targeting fires, from data/&lt;namespace&gt;/letitwalk_autopilot/weapons/*.json:
 * <pre>
 * {
 *   "blocks": ["#letitwalk_autopilot:warium/fire_small"],  // block ids or #tags this profile covers
 *   "size": "small",           // small, medium or large: which targets it shoots (large guns wait for big walkers)
 *   "range": 64,               // blocks
 *   "pulse_blocks": ["#letitwalk_autopilot:warium/fire_pulse"],  // of those, the ones fired by a redstone pulse
 *   "pulse_gap": 10,           // least ticks between two pulses
 *   "hold": 6,                 // ticks a held trigger stays on
 *   "priority": 1              // when several profiles cover a block, the highest wins (default: the size, 1-3)
 * }
 * </pre>
 * A datapack replaces one of ours by using the same namespace and path, or adds guns from other mods with new files.
 */
public final class WeaponProfiles extends SimpleJsonResourceReloadListener {
    public static final String[] SIZES = {"", "small", "medium", "large"};
    private static final double[] DEFAULT_RANGE = {0, 64, 96, 160};

    public record Profile(ResourceLocation id, BlockMatch blocks, int tier, double range, BlockMatch pulseBlocks,
                          int pulseGap, int hold, int priority) {
    }

    private static volatile List<Profile> profiles = List.of();

    public WeaponProfiles() {
        super(new Gson(), LetItWalkAutopilot.MODID + "/weapons");
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        List<Profile> out = new ArrayList<>();
        files.forEach((id, json) -> {
            try {
                JsonObject o = json.getAsJsonObject();
                String size = GsonHelper.getAsString(o, "size", "small").toLowerCase(Locale.ROOT);
                int tier = switch (size) {
                    case "small" -> 1;
                    case "medium" -> 2;
                    case "large" -> 3;
                    default -> throw new IllegalArgumentException("size must be small, medium or large, not " + size);
                };
                out.add(new Profile(id, BlockMatch.parse(o.get("blocks")), tier,
                        GsonHelper.getAsDouble(o, "range", DEFAULT_RANGE[tier]),
                        BlockMatch.parse(o.get("pulse_blocks")),
                        Math.max(1, GsonHelper.getAsInt(o, "pulse_gap", 10)),
                        Math.max(1, GsonHelper.getAsInt(o, "hold", 6)),
                        GsonHelper.getAsInt(o, "priority", tier)));
            } catch (RuntimeException e) {
                LetItWalkAutopilot.LOGGER.error("Bad weapon profile {}: {}", id, e.getMessage());
            }
        });
        out.sort(Comparator.comparingInt(Profile::priority).reversed());
        profiles = List.copyOf(out);
        LetItWalkAutopilot.LOGGER.info("Loaded {} walker weapon profiles", out.size());
    }

    /** The profile covering this block, or null if it is no walker gun. */
    @Nullable
    public static Profile of(BlockState state) {
        for (Profile p : profiles) {
            if (p.blocks().test(state)) {
                return p;
            }
        }
        return null;
    }

    public static boolean any() {
        return !profiles.isEmpty();
    }

    /** The longest range of the guns of this size (1-3), or the built-in default when there are none. */
    public static double range(int tier) {
        double best = 0;
        for (Profile p : profiles) {
            if (p.tier() == tier) {
                best = Math.max(best, p.range());
            }
        }
        return best > 0 ? best : DEFAULT_RANGE[Math.max(1, Math.min(3, tier))];
    }

    /** The longest range of any gun. */
    public static double maxRange() {
        double best = 0;
        for (Profile p : profiles) {
            best = Math.max(best, p.range());
        }
        return best > 0 ? best : DEFAULT_RANGE[3];
    }
}
