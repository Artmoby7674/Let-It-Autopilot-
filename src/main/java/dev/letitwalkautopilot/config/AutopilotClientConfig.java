package dev.letitwalkautopilot.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Each player's own settings (config/letitwalk_autopilot-client.toml): how the sights look and behave. */
public final class AutopilotClientConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.IntValue SIGHT_RANGE;
    public static final ModConfigSpec.DoubleValue ZOOM;
    public static final ModConfigSpec.ConfigValue<String> SIGHT_COLOR;
    public static final ModConfigSpec.ConfigValue<String> LEAD_COLOR;
    public static final ModConfigSpec.DoubleValue SIGHT_SCALE;
    public static final ModConfigSpec.IntValue DIM_OPACITY;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("sights");
        SIGHT_RANGE = b.comment("How far (blocks) the sights reach: the aim point, the landing dots. Past the loaded",
                        "terrain they use Distant Horizons' far terrain when it is installed.")
                .defineInRange("sightRange", 1024, 64, 8192);
        ZOOM = b.comment("How much the zoom keys (Toggle Zoom / Hold Zoom, while aiming) magnify.")
                .defineInRange("zoom", 4.0, 1.5, 16.0);
        SIGHT_COLOR = b.comment("Colour of the sight and the landing dots, as hex RRGGBB.")
                .define("sightColor", "FFFFFF", AutopilotClientConfig::isColor);
        LEAD_COLOR = b.comment("Colour of the lead circle and its dots, as hex RRGGBB.")
                .define("leadColor", "FFFFFF", AutopilotClientConfig::isColor);
        SIGHT_SCALE = b.comment("Size of the sight, the lead circle and the dots (1 is the normal text size).")
                .defineInRange("sightScale", 1.0, 0.5, 4.0);
        DIM_OPACITY = b.comment("Opacity (0-255) of the faded marks: guns not in the selected weapon group, and the",
                        "limit ghost.")
                .defineInRange("dimOpacity", 96, 16, 255);
        b.pop();
        SPEC = b.build();
    }

    private AutopilotClientConfig() {
    }

    private static boolean isColor(Object o) {
        return o instanceof String s && s.matches("#?[0-9a-fA-F]{6}");
    }

    /** A colour setting as 0xRRGGBB, white when unreadable. */
    public static int color(ModConfigSpec.ConfigValue<String> value) {
        if (!SPEC.isLoaded()) {
            return 0xFFFFFF;
        }
        try {
            return Integer.parseInt(value.get().replace("#", ""), 16) & 0xFFFFFF;
        } catch (RuntimeException e) {
            return 0xFFFFFF;
        }
    }
}
