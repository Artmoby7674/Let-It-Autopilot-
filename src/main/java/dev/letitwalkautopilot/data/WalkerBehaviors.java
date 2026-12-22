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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How walkers act, from data/&lt;namespace&gt;/letitwalk_autopilot/behaviors/*.json. The file name is the behavior's
 * name (used in mechs.json, the config menu and /autopilot spawn); a datapack file with the same name replaces ours.
 * <pre>
 * {
 *   "hunts": false,            // wild: goes after players that come within aggro_range
 *   "fights_back": false,      // shot at: goes after the shooter (player or walker) instead of running
 *   "fires_guns": false,       // its guns shoot at targets on their own
 *   "aggro_range": 48,         // blocks
 *   "leash": 96,               // a chased player this far away got away
 *   "flee_seconds": 20,        // how long it runs when shot (if it does not fight back)
 *   "flee_distance": 40,
 *   "keep_distance": 1.0,      // following: stops this many thirds of its size away (1.5: keeps further back)
 *   "avoid_players": 0,        // following: backs off when a player is this close (0: never)
 *   "home_range": 0            // wandering: stays within this many blocks of where it started (0: roams)
 * }
 * </pre>
 * The five built-in ones (passive, aggressive, cautious, skittish, guardian) are always there, even without data.
 */
public final class WalkerBehaviors extends SimpleJsonResourceReloadListener {
    public static final List<String> BUILT_IN = List.of("passive", "aggressive", "cautious", "skittish", "guardian");

    public record Behavior(String name, boolean hunts, boolean fightsBack, boolean firesGuns, double aggroRange,
                           double leash, int fleeTicks, double fleeDistance, double keepDistance, double avoidPlayers,
                           double homeRange) {
        public String display() {
            return name.isEmpty() ? name : Character.toUpperCase(name.charAt(0)) + name.substring(1).replace('_', ' ');
        }
    }

    private static final Map<String, Behavior> DEFAULTS = new LinkedHashMap<>();

    static {
        DEFAULTS.put("passive", new Behavior("passive", false, false, false, 48, 96, 400, 40, 1, 0, 0));
        DEFAULTS.put("aggressive", new Behavior("aggressive", true, true, true, 48, 96, 400, 40, 1, 0, 0));
        DEFAULTS.put("cautious", new Behavior("cautious", false, false, false, 48, 96, 400, 40, 1.5, 0, 0));
        DEFAULTS.put("skittish", new Behavior("skittish", false, false, false, 48, 96, 400, 40, 1.5, 8, 0));
        DEFAULTS.put("guardian", new Behavior("guardian", false, false, false, 48, 96, 400, 40, 1, 0, 24));
    }

    private static volatile Map<String, Behavior> behaviors = DEFAULTS;

    public WalkerBehaviors() {
        super(new Gson(), LetItWalkAutopilot.MODID + "/behaviors");
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        Map<String, Behavior> out = new LinkedHashMap<>(DEFAULTS);
        List<String> extra = new ArrayList<>();
        files.forEach((id, json) -> {
            String name = id.getPath().toLowerCase(Locale.ROOT);
            try {
                JsonObject o = json.getAsJsonObject();
                Behavior d = DEFAULTS.getOrDefault(name, DEFAULTS.get("passive"));
                out.put(name, new Behavior(name,
                        GsonHelper.getAsBoolean(o, "hunts", d.hunts()),
                        GsonHelper.getAsBoolean(o, "fights_back", d.fightsBack()),
                        GsonHelper.getAsBoolean(o, "fires_guns", d.firesGuns()),
                        GsonHelper.getAsDouble(o, "aggro_range", d.aggroRange()),
                        GsonHelper.getAsDouble(o, "leash", d.leash()),
                        (int) Math.round(GsonHelper.getAsDouble(o, "flee_seconds", d.fleeTicks() / 20.0) * 20),
                        GsonHelper.getAsDouble(o, "flee_distance", d.fleeDistance()),
                        GsonHelper.getAsDouble(o, "keep_distance", d.keepDistance()),
                        GsonHelper.getAsDouble(o, "avoid_players", d.avoidPlayers()),
                        GsonHelper.getAsDouble(o, "home_range", d.homeRange())));
                if (!DEFAULTS.containsKey(name)) {
                    extra.add(name);
                }
            } catch (RuntimeException e) {
                LetItWalkAutopilot.LOGGER.error("Bad walker behavior {}: {}", id, e.getMessage());
            }
        });
        // Built-in ones first, in their usual order, then the rest by name.
        Map<String, Behavior> ordered = new LinkedHashMap<>();
        BUILT_IN.forEach(n -> ordered.put(n, out.get(n)));
        extra.stream().sorted().forEach(n -> ordered.put(n, out.get(n)));
        behaviors = ordered;
        LetItWalkAutopilot.LOGGER.info("Loaded {} walker behaviors", ordered.size());
    }

    /** The behavior with this name, or passive if there is none. */
    public static Behavior get(String name) {
        Behavior b = behaviors.get(name == null ? "" : name.toLowerCase(Locale.ROOT));
        return b != null ? b : behaviors.get("passive");
    }

    public static boolean exists(String name) {
        return name != null && behaviors.containsKey(name.toLowerCase(Locale.ROOT));
    }

    /** All names: the built-in ones first. */
    public static List<String> names() {
        return List.copyOf(behaviors.keySet());
    }
}
