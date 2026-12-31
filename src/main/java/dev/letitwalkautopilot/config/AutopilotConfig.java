package dev.letitwalkautopilot.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Server-side tuning. Lives in config/letitwalk_autopilot-common.toml. */
public final class AutopilotConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue SPAWN_ENABLED;
    public static final ModConfigSpec.IntValue SPAWN_ONE_IN_CHUNK_LOADS;
    public static final ModConfigSpec.IntValue MAX_BLOCK_LIGHT;
    public static final ModConfigSpec.IntValue CLASS8_DEFEATS;
    public static final ModConfigSpec.IntValue DEFEATS_PER_CLASS;
    public static final ModConfigSpec.IntValue SPAWN_SPACING;
    public static final ModConfigSpec.IntValue CLEARED_RADIUS;
    public static final ModConfigSpec.IntValue PLAYER_SEARCH_RADIUS;
    public static final ModConfigSpec.DoubleValue TURN_SIGN;
    public static final ModConfigSpec.BooleanValue ALLOW_SWIMMING;
    public static final ModConfigSpec.DoubleValue MAX_TURN_DEGREES;
    public static final ModConfigSpec.IntValue MAX_BODY_BLOCKS;
    public static final ModConfigSpec.IntValue MAX_LEG_SEGMENT_BLOCKS;
    public static final ModConfigSpec.BooleanValue DIVING;
    public static final ModConfigSpec.DoubleValue RIGHTING_STRENGTH;
    public static final ModConfigSpec.BooleanValue FREEZE_PARKED_LEGS;
    public static final ModConfigSpec.BooleanValue HANGING_LIMB_SWING;
    public static final ModConfigSpec.BooleanValue STEAM_BOOST;
    public static final ModConfigSpec.DoubleValue STEAM_BOOST_SPEED;
    public static final ModConfigSpec.IntValue STEAM_BOOST_MAX_LEVEL;
    public static final ModConfigSpec.IntValue STEAM_BOOST_FULL_MASS;
    public static final ModConfigSpec.BooleanValue STEAM_EFFECTS;
    public static final ModConfigSpec.BooleanValue ARTICULATED_FEET;
    public static final ModConfigSpec.IntValue TOE_DROOP;
    public static final ModConfigSpec.BooleanValue BREAK_LOGS;
    public static final ModConfigSpec.IntValue LOG_BREAK_MASS;
    public static final ModConfigSpec.DoubleValue LOG_BREAK_ENERGY;
    public static final ModConfigSpec.BooleanValue FOOTPRINTS;
    public static final ModConfigSpec.IntValue GRASS_FOOTPRINT_MASS;
    public static final ModConfigSpec.IntValue STONE_FOOTPRINT_MASS;
    public static final ModConfigSpec.IntValue MAX_TURRET_BLOCKS;
    public static final ModConfigSpec.DoubleValue CANNON_RECOIL;
    public static final ModConfigSpec.DoubleValue TURRET_STIFFNESS;
    public static final ModConfigSpec.DoubleValue TURRET_DAMPING;
    public static final ModConfigSpec.DoubleValue TURRET_SPEED_LIGHT;
    public static final ModConfigSpec.DoubleValue TURRET_SPEED_HEAVY;
    public static final ModConfigSpec.DoubleValue TURRET_LIGHT_MASS;
    public static final ModConfigSpec.DoubleValue LIGHT_RELOAD_SECONDS;
    public static final ModConfigSpec.DoubleValue HEAVY_RELOAD_SECONDS;
    public static final ModConfigSpec.DoubleValue MISSILE_RELOAD_SECONDS;
    public static final ModConfigSpec.BooleanValue CANNON_AUTO_LOAD;
    public static final ModConfigSpec.DoubleValue CANNON_RELOAD_SECONDS;
    public static final ModConfigSpec.BooleanValue SHELL_CHUNK_LOADING;
    public static final ModConfigSpec.IntValue SHELL_MAX_DISTANCE;
    public static final ModConfigSpec.IntValue ANT_SEARCH_RADIUS;
    public static final ModConfigSpec.IntValue ANT_DELIVERY_RANGE;
    public static final ModConfigSpec.DoubleValue ANT_SPEED;
    public static final ModConfigSpec.BooleanValue CREATE_RADAR_MISSILES;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        b.push("spawn");
        SPAWN_ENABLED = b.comment("Allow the mechs in the mech list to spawn naturally when chunks load. Off by default.")
                .define("enabled", false);
        SPAWN_ONE_IN_CHUNK_LOADS = b.comment("Roughly 1 in N chunk loads rolls a spawn. Higher = rarer.")
                .defineInRange("oneInChunkLoads", 600, 1, 1_000_000);
        MAX_BLOCK_LIGHT = b.comment("Spawn only where block light is at or below this value (0-15).")
                .defineInRange("maxBlockLight", 7, 0, 15);
        DEFEATS_PER_CLASS = b.comment("Mechs start at size class 1. Every N wild mechs defeated in the world",
                        "(by anyone) unlocks the next size class, up to 7.")
                .defineInRange("defeatsPerClass", 2, 1, 1000);
        CLASS8_DEFEATS = b.comment("Wild mechs defeated in the world (by anyone) before size class 8 can spawn.")
                .defineInRange("class8Defeats", 20, 0, 10_000);
        SPAWN_SPACING = b.comment("No mech spawns within this many blocks of a living wild mech.")
                .defineInRange("spawnSpacing", 256, 0, 4096);
        CLEARED_RADIUS = b.comment("Defeating a wild mech stops ambushes within this many blocks of where it fell.")
                .defineInRange("clearedRadius", 192, 0, 4096);
        PLAYER_SEARCH_RADIUS = b.comment("Mechs only spawn within this many blocks of a player.")
                .defineInRange("playerRadius", 128, 16, 1024);
        b.pop();

        b.push("control");
        TURN_SIGN = b.comment("Manual override for the turn direction. The autopilot measures it on its own,",
                        "so leave this at 1.0 unless you need to force the opposite direction.")
                .defineInRange("turnSign", 1.0, -1.0, 1.0);
        ALLOW_SWIMMING = b.comment("Mechs without jet feet may swim when water is the only way (they always prefer",
                        "going around). Turn off if your mechs cannot climb back out of the water.")
                .define("allowSwimming", true);
        MAX_TURN_DEGREES = b.comment("Fastest the autopilot turns a mech, in degrees per second. Lower it if big mechs",
                        "fall over while turning (their legs cannot keep up).")
                .defineInRange("maxTurnDegreesPerSecond", 15.0, 1.0, 180.0);
        b.pop();

        b.push("walker");
        MAX_BODY_BLOCKS = b.comment("Most blocks a Let it Walk walker's body (hull and everything attached to the core)",
                        "may have when it assembles. Let it Walk's own limit is 4096. Very big walkers cost more TPS.")
                .defineInRange("maxBodyBlocks", 8192, 64, 65536);
        MAX_LEG_SEGMENT_BLOCKS = b.comment("Most blocks in one leg segment (between two joints, or a joint and the foot).",
                        "Let it Walk's own limit is 512.")
                .defineInRange("maxLegSegmentBlocks", 1024, 16, 16384);
        DIVING = b.comment("A swimming walker sinks to the bottom while its pilot holds the lower-body key, and walks there.",
                        "Jumping up to the surface makes it swim again.")
                .define("diving", true);
        RIGHTING_STRENGTH = b.comment("How hard a walker's body turns back level (and to its heading). Let it Walk uses 4.0;",
                        "lower is gentler and wobbles less, but a very low value lets the body lean more on rough ground.")
                .defineInRange("rightingStrength", 2.5, 0.5, 8.0);
        FREEZE_PARKED_LEGS = b.comment("Once a parked walker has fully lowered its body and every leg is planted, its legs",
                        "stop moving until it is unparked.")
                .define("freezeParkedLegs", true);
        HANGING_LIMB_SWING = b.comment("A leg hanging free (not touching the ground) swings under its own weight when the",
                        "body speeds up, slows down or turns.")
                .define("hangingLimbSwing", true);
        STEAM_BOOST = b.comment("A heated Create boiler against the back of a Walker Core unlocks a sixth gear. The core takes",
                        "its own share of the boiler's levels, like a steam engine does, and cannot use lava (jet feet,",
                        "jet mounts) while it runs on steam.")
                .define("steamBoost", true);
        STEAM_BOOST_SPEED = b.comment("How fast gear 6 is. Let it Walk's gear 5 is 5.5.")
                .defineInRange("steamBoostSpeed", 7.5, 5.5, 15.0);
        STEAM_BOOST_MAX_LEVEL = b.comment("Boiler levels the heaviest walkers need for gear 6 (a boiler goes up to 18).")
                .defineInRange("steamBoostMaxLevel", 9, 1, 18);
        STEAM_BOOST_FULL_MASS = b.comment("Weight at which a walker needs steamBoostMaxLevel. Lighter walkers need fewer levels.")
                .defineInRange("steamBoostFullMass", 5600, 1, 1_000_000);
        STEAM_EFFECTS = b.comment("Leg hinges and swivels puff steam while a walker walks in gear 6, and hiss when it stops.")
                .define("steamEffects", true);
        ARTICULATED_FEET = b.comment("Feet with a flat palm and toes. Going down a leg, the first part with a foot block is",
                        "the palm: the joint above it keeps it level. Leg hinges past the palm that lead to more foot",
                        "blocks are toes, which hang while the foot is up and bend to the ground when it lands.",
                        "Reassemble a walker after changing this.")
                .define("articulatedFeet", true);
        TOE_DROOP = b.comment("How far toes hang down while the foot is up, in degrees. A toe hinge given its own angle",
                        "with the Leg Positioner uses that instead.")
                .defineInRange("toeDroop", 35, 0, 60);
        BREAK_LOGS = b.comment("Heavy or fast walkers break the logs they run into, without drops. Never wild mechs, and",
                        "never in another player's claim (Open Parties and Claims).")
                .define("breakLogs", true);
        LOG_BREAK_MASS = b.comment("Weight from which a walker breaks logs at any speed.")
                .defineInRange("logBreakMass", 5500, 0, 1_000_000);
        LOG_BREAK_ENERGY = b.comment("Lighter walkers break logs too when half their weight times their speed (blocks per second)",
                        "squared reaches this. 25000 is a 5500 walker at 3 blocks per second, or a 2000 one at 5.")
                .defineInRange("logBreakEnergy", 25_000.0, 0.0, 1.0e9);
        FOOTPRINTS = b.comment("Heavy walkers leave footprints in the shape of their feet, under the same rules as breakLogs.")
                .define("footprints", true);
        GRASS_FOOTPRINT_MASS = b.comment("Weight from which feet turn grass blocks into coarse dirt.")
                .defineInRange("grassFootprintMass", 2000, 0, 1_000_000);
        STONE_FOOTPRINT_MASS = b.comment("Weight from which feet turn stone into cobblestone.")
                .defineInRange("stoneFootprintMass", 10_500, 0, 1_000_000);
        b.pop();

        b.push("weapons");
        MAX_TURRET_BLOCKS = b.comment("Most blocks a turret (everything built on a gun swivel) may have.")
                .defineInRange("maxTurretBlocks", 2048, 1, 65536);
        CANNON_RECOIL = b.comment("Kick of one WariumCE battle cannon or artillery shot on the structure it is built on, in",
                        "Warium's own recoil units (Warium's defaults: battle cannon 200, artillery 320). Warium's speed",
                        "scaling and its wariumBlockWeaponRecoil gamerule still apply. 0 keeps Warium's own values.")
                .defineInRange("cannonRecoil", 400.0, 0.0, 100000.0);
        TURRET_STIFFNESS = b.comment("How hard a gun swivel's motor holds its turret on the aim angle, per unit of the",
                        "turret's inertia. Higher resists recoil and pushes (springs, players) better. How fast turrets",
                        "turn is set by the turret speeds below, not by this.")
                .defineInRange("turretHoldStiffness", 200.0, 1.0, 5000.0);
        TURRET_DAMPING = b.comment("How much a gun swivel's motor resists turning speed, per unit of inertia. Raise it if",
                        "turrets overshoot and wobble.")
                .defineInRange("turretHoldDamping", 30.0, 0.0, 5000.0);
        TURRET_SPEED_LIGHT = b.comment("How fast a light turret turns, in degrees per second. Heavier turrets turn slower:",
                        "this divided by the square root of (their weight / turretLightWeight).")
                .defineInRange("turretSpeedLight", 240.0, 1.0, 3600.0);
        TURRET_SPEED_HEAVY = b.comment("The slowest any turret turns, in degrees per second, however heavy it is.")
                .defineInRange("turretSpeedHeavy", 30.0, 1.0, 3600.0);
        TURRET_LIGHT_MASS = b.comment("Weight up to which a turret counts as light and turns at turretSpeedLight, in",
                        "Sable's mass units (about 1 per ordinary block). Everything on the swivel counts, turrets on",
                        "top of it included.")
                .defineInRange("turretLightWeight", 10.0, 0.1, 100000.0);
        LIGHT_RELOAD_SECONDS = b.comment("Seconds before an empty machine gun, autocannon drum or smoke launcher on a walker or",
                        "ship is refilled from its ammo containers (WariumCE).")
                .defineInRange("lightReloadSeconds", 0.0, 0.0, 600.0);
        HEAVY_RELOAD_SECONDS = b.comment("Seconds before an empty battle cannon, artillery cannon or rocket pod is reloaded.")
                .defineInRange("heavyReloadSeconds", 0.0, 0.0, 600.0);
        MISSILE_RELOAD_SECONDS = b.comment("Seconds before an empty Spear rocket pod is reloaded.")
                .defineInRange("missileReloadSeconds", 0.0, 0.0, 600.0);
        CANNON_AUTO_LOAD = b.comment("Create Big Cannons cannons on a vehicle load themselves with AIO Shells from its ammo",
                        "containers, and are fired from the weapon list (no cannon mount needed).")
                .define("cannonAutoLoad", true);
        CANNON_RELOAD_SECONDS = b.comment("Seconds an empty Create Big Cannons cannon takes to load itself.")
                .defineInRange("cannonReloadSeconds", 5.0, 0.0, 600.0);
        SHELL_CHUNK_LOADING = b.comment("Keep the chunks under flying long-range shells loaded, so they keep flying past loaded",
                        "terrain and land there (the entity tag letitwalk_autopilot:long_range_shells: WariumCE artillery",
                        "and battle cannon shells). Each shot loads, and may generate, a strip of chunks along its path.")
                .define("shellChunkLoading", true);
        SHELL_MAX_DISTANCE = b.comment("How far (blocks, from where it was fired) a shell may keep chunks loaded. Past this it",
                        "stops at the edge of loaded terrain as usual.")
                .defineInRange("shellMaxDistance", 2560, 16, 65536);
        b.pop();

        b.push("courier_ant");
        ANT_SEARCH_RADIUS = b.comment("How far (blocks) a Courier Ant looks for packages lying on the ground.")
                .defineInRange("searchRadius", 32, 4, 128);
        ANT_DELIVERY_RANGE = b.comment("How far (blocks) a Courier Ant looks for its home frogport and walks to reach it.")
                .defineInRange("deliveryRange", 64, 8, 256);
        ANT_SPEED = b.comment("Courier Ant walking speed, in blocks per tick (0.12 is about 2.4 blocks a second).")
                .defineInRange("speed", 0.12, 0.02, 0.5);
        b.pop();

        b.push("compat");
        CREATE_RADAR_MISSILES = b.comment("With Create: Radars and WariumCE installed: vehicles that lock onto yours, and whoever",
                        "launches a guided Warium missile at it, show up on its Radar Warning Receiver and set off",
                        "its alarm. A Directional Jammer aimed at them throws off their radar-guided missiles (radar",
                        "spear, large radar missile). Heat seekers and laser-guided missiles ignore the jammer.")
                .define("createRadarMissiles", true);
        b.pop();

        SPEC = b.build();
    }

    private AutopilotConfig() {
    }
}
