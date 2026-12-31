package dev.letitwalkautopilot.spawn;

import dev.letitwalk.content.WalkerCoreBlock;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.config.AutopilotConfig;
import net.minecraft.core.Direction;
import dev.letitwalk.walker.WalkerAssembler;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.plot.ServerLevelPlot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.resources.ResourceKey;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Natural mech spawning. A chunk load rolls a chance; a successful roll is queued and handled a few ticks later.
 * The spawn picks a schematic from config/letitwalk_autopilot/schematics, checks the air is clear with a 2-block gap,
 * then creates it directly as an assembled sub-level (no blocks placed in the world, no right-click).
 */
public final class MechSpawner {
    private static final int GAP = 2;
    private static final String GUIDE = """
            # Let it Walk! Autopilot: custom mechs

            Wild mechs spawn from the mechs in `config/letitwalk_autopilot/mechs.json`. Each one is a schematic in
            `config/letitwalk_autopilot/schematics/` with its own spawn settings.

            **Natural spawning is off by default.** Turn on "Natural Spawning" under Wild Mech Spawning in the mod's
            general settings, or set `enabled = true` under `[spawn]` in `config/letitwalk_autopilot-common.toml`.

            ## Adding a mech (in game)

            1. Build the mech with a Walker Core. Either leave it unassembled and save it with Create's Schematic and
               Quill, or assemble it and save it with Sable Photomancy.
            2. Press Esc, open Mods, pick Let It Autopilot and press Config.
            3. Press "Add saved build", pick your save, then set its behavior, size class and where it may spawn.
            4. Press Done. The save is copied into the schematics folder and the mech can spawn right away if natural spawning is on.

            If you save the build again later, select it and press "Update from save".

            An autopilot block is optional: if the mech has none, one is added next to the Walker Core.

            ## Settings

            | Setting    | Meaning |
            |------------|---------|
            | enabled    | Whether it spawns at all (`/autopilot spawn` works either way) |
            | behavior   | `passive`, `aggressive`, `cautious`, `skittish` or `guardian` |
            | sizeClass  | 1 (small, from the start) to 8 (huge, late), see below |
            | weight     | How often it is picked compared with the others (1 = normal, 2 = twice as often) |
            | dimensions | Dimension ids it may spawn in, e.g. `minecraft:overworld` (empty: any) |
            | biomes     | Biome ids or `#tags` it may spawn in, e.g. `minecraft:desert`, `#minecraft:is_forest` (empty: any land) |
            | water      | Whether it may spawn over oceans and rivers |

            Old schematics named `<behavior>_<body>_<size>.nbt` in the folder are added to the list on their own.

            ## Behaviors

            - **passive**: wanders around. Runs away when shot.
            - **aggressive**: hunts players who come within 48 blocks and gives up if they get far enough away.
              Shooting it makes it go after the shooter.
            - **cautious**: wanders, keeping more distance from what it approaches. Runs away when shot.
            - **skittish**: runs away from players who come close, and when shot.
            - **guardian**: stays near where it spawned and walks back if it strays. Runs away when shot.

            Datapacks can change these or add new ones: `data/<namespace>/letitwalk_autopilot/behaviors/<name>.json`
            (see the mod's own files for every setting). New behaviors show up in the config menu after `/reload`.

            ## Mechs in datapacks

            A datapack can ship wild mechs too: `data/<namespace>/letitwalk_autopilot/mechs/<name>.json` with the same
            settings as an entry of `mechs.json` (no `file`), and the build next to it as `<name>.nbt`. They spawn
            along with the ones listed here, and `/autopilot spawn <name>` spawns one.

            ## Size classes

            The size class is how big and dangerous you consider the mech. Pick it yourself, from 1 (small) to 8 (huge).

            - A new world only spawns class 1 mechs.
            - Every 2 wild mechs defeated in the world (by anyone) unlocks the next class, up to 7.
            - Class 8 needs 20 defeats.
            - An aggressive mech giving up a chase counts against progress, so sizes can go back down.
            - Among the unlocked classes, bigger ones spawn less often.

            These numbers can be changed in `config/letitwalk_autopilot-common.toml`, under `[spawn]`.

            ## Spawning one on demand

            Operators can spawn a wild mech right away, to test fights:

            ```
            /autopilot spawn <schematic> [<x y z>] [<behavior>]
            ```

            The schematic is the file name without `.nbt` (tab completes). Without a position the mech lands in front
            of you. A behavior replaces the one in the file name. Size class, light, biome and spacing rules do not
            apply, and the mech counts as a normal wild mech.

            ## Defeating a mech

            A wild mech counts as defeated when its autopilot is broken, its Walker Core is wrecked or disassembled, or
            a player takes it over (autopilot screen or Walker Plan). No new mechs spawn near where it fell.
            """;
    private static final String SCHEMATIC_README = """
            Put mech schematics (.nbt) here. See ../guide.md for how to make them and how to name them.
            """;

    private static final int ATTEMPT_INTERVAL_TICKS = 20;
    private static final int MAX_PENDING = 32;

    private final Deque<PendingSpawn> pending = new ArrayDeque<>();
    private int cooldown;

    private record PendingSpawn(ResourceKey<Level> dimension, ChunkPos chunk) {
    }

    public static Path schematicFolder() {
        return FMLPaths.CONFIGDIR.get().resolve(LetItWalkAutopilot.MODID).resolve("schematics");
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (!AutopilotConfig.SPAWN_ENABLED.get() || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        if (level.random.nextInt(AutopilotConfig.SPAWN_ONE_IN_CHUNK_LOADS.get()) != 0) {
            return;
        }
        if (pending.size() < MAX_PENDING) {
            pending.add(new PendingSpawn(level.dimension(), event.getChunk().getPos()));
        }
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        Path dir = schematicFolder();
        try {
            Files.createDirectories(dir);
            // Rewritten every start so they always match this version of the mod.
            writeIfChanged(dir.resolve("README.md"), SCHEMATIC_README);
            writeIfChanged(dir.getParent().resolve("guide.md"), GUIDE);
        } catch (IOException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not create the mech schematic folder", e);
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        AutopilotBlockEntity.tickPendingDefeats();
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (pending.isEmpty()) {
            return;
        }
        cooldown = ATTEMPT_INTERVAL_TICKS;
        MinecraftServer server = event.getServer();
        // Chunks load at the edge of the view, farther than mechs may spawn: each waits until a player comes near
        // enough, or its chunk unloads again.
        PendingSpawn next = null;
        for (java.util.Iterator<PendingSpawn> it = pending.iterator(); it.hasNext() && next == null; ) {
            PendingSpawn p = it.next();
            ServerLevel in = server.getLevel(p.dimension());
            if (in == null || !in.hasChunk(p.chunk().x, p.chunk().z)) {
                it.remove();
            } else if (playerNear(in, p.chunk())) {
                it.remove();
                next = p;
            }
        }
        if (next == null) {
            return;
        }
        ServerLevel level = server.getLevel(next.dimension());
        if (level != null) {
            try {
                attempt(server, level, next.chunk());
            } catch (IOException | RuntimeException e) {
                LetItWalkAutopilot.LOGGER.warn("Could not spawn a mech", e);
            }
        }
    }

    /** Whether a player is within the spawn radius of a chunk, seen from above (they may be up high or deep down). */
    private static boolean playerNear(ServerLevel level, ChunkPos chunk) {
        double radius = AutopilotConfig.PLAYER_SEARCH_RADIUS.get();
        for (ServerPlayer p : level.players()) {
            if (!p.isSpectator() && Math.hypot(p.getX() - chunk.getMiddleBlockX(), p.getZ() - chunk.getMiddleBlockZ()) <= radius) {
                return true;
            }
        }
        return false;
    }

    private void attempt(MinecraftServer server, ServerLevel level, ChunkPos chunkPos) throws IOException {
        if (!level.hasChunk(chunkPos.x, chunkPos.z)) {
            return;
        }
        if (!playerNear(level, chunkPos)) {
            return;
        }

        MechWorldData world = MechWorldData.get(server);
        String dim = level.dimension().location().toString();
        double cx = chunkPos.getMiddleBlockX();
        double cz = chunkPos.getMiddleBlockZ();
        if (world.isCleared(dim, cx, cz) || world.hasLiveMechNear(dim, cx, cz, level.getGameTime())) {
            return;   // a defeated mech made this area safe, or a wild mech already lives here
        }
        List<Choice> options = candidates(world, level);
        if (options.isEmpty()) {
            return;
        }
        Choice choice = pick(options, level);

        int x = chunkPos.getMinBlockX() + level.random.nextInt(16);
        int z = chunkPos.getMinBlockZ() + level.random.nextInt(16);
        int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        int y = surface + 12 + level.random.nextInt(24);
        BlockPos spawnPos = new BlockPos(x, y, z);

        if (level.getBrightness(LightLayer.BLOCK, spawnPos) > AutopilotConfig.MAX_BLOCK_LIGHT.get()) {
            return;
        }
        if (!biomeAllowed(choice.entry(), level.getBiome(spawnPos))) {
            return;
        }

        CompoundTag tag = choice.load().get();
        if (isBlueprint(tag)) {
            if (!MechBlueprints.available()) {
                return;
            }
            Vec3i size = MechBlueprints.size(tag);
            BlockPos origin = new BlockPos(x - size.getX() / 2, y, z - size.getZ() / 2);
            if (!hasGapAround(level, origin, size)) {
                return;
            }
            MechBlueprints.spawn(level, tag, x + 0.5, y, z + 0.5, choice.profile(), world);
            return;
        }
        StructureTemplate template = new StructureTemplate();
        template.load(level.holderLookup(Registries.BLOCK), tag);
        Vec3i size = template.getSize();
        BlockPos origin = new BlockPos(x - size.getX() / 2, y, z - size.getZ() / 2);

        if (!hasGapAround(level, origin, size)) {
            return;
        }

        spawnSublevel(level, template, origin, size, choice.profile(), world);
    }

    /** A Sable Photomancy blueprint (an assembled walker saved with its parts) rather than a Create schematic. */
    static boolean isBlueprint(CompoundTag tag) {
        return tag.contains("sub_levels") && !tag.contains("blocks");
    }

    /**
     * Creates the mech directly as a sub-level, the way Create Hostile Skies does: allocate a sub-level at the spawn
     * point, copy the schematic into its plot, then set it up. No blocks are placed in the world.
     */
    private static void spawnSublevel(ServerLevel level, StructureTemplate template, BlockPos origin, Vec3i size,
                                      MechProfile profile, MechWorldData world) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
        Pose3d pose = new Pose3d();
        pose.position().set(origin.getX(), origin.getY(), origin.getZ());
        ServerSubLevel sub = (ServerSubLevel) container.allocateNewSubLevel(pose);

        ServerLevelPlot plot = sub.getPlot();
        ChunkPos base = plot.getCenterChunk();
        for (int cx = 0; cx <= size.getX() / 16; cx++) {
            for (int cz = 0; cz <= size.getZ() / 16; cz++) {
                plot.newEmptyChunk(new ChunkPos(base.x + cx, base.z + cz));
            }
        }
        var accessor = plot.getEmbeddedLevelAccessor();
        template.placeInWorld(accessor, BlockPos.ZERO, BlockPos.ZERO, new StructurePlaceSettings(), level.random,
                Block.UPDATE_CLIENTS);
        sub.updateLastPose();

        BlockPos core = null;
        BlockPos autopilot = null;
        BlockPos max = new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1);
        for (BlockPos p : BlockPos.betweenClosed(BlockPos.ZERO, max)) {
            if (accessor.getBlockState(p).getBlock() instanceof WalkerCoreBlock) {
                core = p.immutable();
            } else if (autopilot == null && accessor.getBlockEntity(p) instanceof AutopilotBlockEntity) {
                autopilot = p.immutable();
            }
        }
        if (core == null) {
            LetItWalkAutopilot.LOGGER.warn("Mech schematic {} has no Walker Core", profile.fileName());
        } else if (autopilot == null) {
            // Player-made schematics need not include an autopilot: add one in a free spot touching the core.
            autopilot = freeSpotNear(accessor, core, max);
            if (autopilot != null) {
                accessor.setBlock(autopilot, AutopilotBlocks.AUTOPILOT.get().defaultBlockState(), Block.UPDATE_CLIENTS);
            } else {
                LetItWalkAutopilot.LOGGER.warn("Mech schematic {} has no room for an autopilot next to its core",
                        profile.fileName());
            }
        }
        if (autopilot != null && accessor.getBlockEntity(autopilot) instanceof AutopilotBlockEntity be) {
            makeWild(level, be, profile, world, origin.getX() + size.getX() / 2.0, origin.getZ() + size.getZ() / 2.0);
        }
        if (core != null) {
            WalkerAssembler.assemble(level, plot.getCenterBlock().offset(core));
        }
    }

    /**
     * An air spot inside the schematic box for an added autopilot: next to the core if possible (above first, then
     * the sides, then below), otherwise the closest air within 2 blocks that touches a block, so it joins the hull.
     */
    private static BlockPos freeSpotNear(net.minecraft.world.level.LevelAccessor accessor, BlockPos core, BlockPos max) {
        java.util.function.Predicate<BlockPos> inside = p -> p.getX() >= 0 && p.getY() >= 0 && p.getZ() >= 0
                && p.getX() <= max.getX() && p.getY() <= max.getY() && p.getZ() <= max.getZ();
        Direction[] order = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
                Direction.DOWN};
        for (Direction d : order) {
            BlockPos p = core.relative(d);
            if (inside.test(p) && accessor.isEmptyBlock(p)) {
                return p;
            }
        }
        BlockPos best = null;
        double bestDist = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(core.offset(-2, -2, -2), core.offset(2, 2, 2))) {
            if (!inside.test(p) || !accessor.isEmptyBlock(p)) {
                continue;
            }
            boolean touches = false;
            for (Direction d : Direction.values()) {
                touches |= !accessor.isEmptyBlock(p.relative(d));
            }
            double dist = p.distSqr(core);
            if (touches && dist < bestDist) {
                best = p.immutable();
                bestDist = dist;
            }
        }
        return best;
    }

    private static void writeIfChanged(Path file, String text) throws IOException {
        if (!Files.exists(file) || !Files.readString(file).equals(text)) {
            Files.writeString(file, text);
        }
    }

    /** True when the schematic box plus a 2-block margin is completely air. */
    private static boolean hasGapAround(ServerLevel level, BlockPos origin, Vec3i size) {
        BlockPos min = origin.offset(-GAP, -GAP, -GAP);
        BlockPos max = origin.offset(size.getX() - 1 + GAP, size.getY() - 1 + GAP, size.getZ() - 1 + GAP);
        if (min.getY() < level.getMinBuildHeight() || max.getY() >= level.getMaxBuildHeight()) {
            return false;
        }
        for (BlockPos p : BlockPos.betweenClosed(min, max)) {
            BlockState state = level.getBlockState(p);
            if (!state.isAir()) {
                return false;
            }
        }
        return true;
    }

    private record Choice(Loader load, MechProfile profile, double weight, MechList.Entry entry) {
    }

    /** Reads a mech's build: from its file, or the copy a datapack loaded. */
    private interface Loader {
        CompoundTag get() throws IOException;
    }

    /**
     * The spawn list's enabled mechs that may spawn in this dimension and are small enough for the world's progress
     * so far (shared by all players).
     */
    private static List<Choice> candidates(MechWorldData world, ServerLevel level) {
        List<Choice> out = new ArrayList<>();
        int maxClass = world.maxSizeClass();
        String dim = level.dimension().location().toString();
        for (MechList.Entry e : MechList.get()) {
            if (!e.enabled || e.weight <= 0 || e.sizeClass > maxClass
                    || !e.dimensions.isEmpty() && e.dimensions.stream().noneMatch(d -> d.trim().equals(dim))) {
                continue;
            }
            Path file = schematicFolder().resolve(e.file);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            // Bigger mechs are rarer.
            out.add(new Choice(() -> NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()), e.profile(),
                    e.weight / e.sizeClass, e));
        }
        for (dev.letitwalkautopilot.data.DataMechs.DataMech m : dev.letitwalkautopilot.data.DataMechs.all()) {
            MechList.Entry e = m.entry();
            if (!e.enabled || e.weight <= 0 || e.sizeClass > maxClass
                    || !e.dimensions.isEmpty() && e.dimensions.stream().noneMatch(d -> d.trim().equals(dim))) {
                continue;
            }
            out.add(new Choice(() -> m.schematic().copy(), e.profile(), e.weight / e.sizeClass, e));
        }
        return out;
    }

    /** Whether a mech may spawn in this biome: its list (ids or #tags), or any land biome when the list is empty. */
    private static boolean biomeAllowed(MechList.Entry e, net.minecraft.core.Holder<Biome> biome) {
        if (e.biomes.isEmpty()) {
            return e.water || !biome.is(BiomeTags.IS_OCEAN) && !biome.is(BiomeTags.IS_RIVER);
        }
        for (String b : e.biomes) {
            String id = b.trim();
            if (id.startsWith("#")) {
                var rl = net.minecraft.resources.ResourceLocation.tryParse(id.substring(1));
                if (rl != null && biome.is(net.minecraft.tags.TagKey.create(Registries.BIOME, rl))) {
                    return true;
                }
            } else if (biome.unwrapKey().map(k -> k.location().toString().equals(id)).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    private static Choice pick(List<Choice> options, ServerLevel level) {
        double total = 0;
        for (Choice c : options) {
            total += c.weight();
        }
        double roll = level.random.nextDouble() * total;
        for (Choice c : options) {
            roll -= c.weight();
            if (roll <= 0) {
                return c;
            }
        }
        return options.get(options.size() - 1);
    }

    /** Sets an autopilot up as a wild mech's and counts the mech as living in the world. */
    static void makeWild(ServerLevel level, AutopilotBlockEntity be, MechProfile profile, MechWorldData world,
                         double x, double z) {
        be.applyConfig(AutopilotBlockEntity.MODE_WANDER, profile.behavior());
        long id = level.random.nextLong();
        be.markWild(id, profile.sizeClass());
        world.seen(id, level.dimension().location().toString(), x, z, profile.sizeClass(), level.getGameTime());
    }

    /** The names (without .nbt) of the schematics in the folder. */
    public static List<String> schematicNames() {
        List<String> out = new ArrayList<>();
        for (Path file : listSchematics()) {
            String name = file.getFileName().toString();
            out.add(name.substring(0, name.length() - 4));
        }
        for (dev.letitwalkautopilot.data.DataMechs.DataMech m : dev.letitwalkautopilot.data.DataMechs.all()) {
            if (!out.contains(m.name())) {
                out.add(m.name());
            }
        }
        out.sort(null);
        return out;
    }

    /**
     * Spawns a wild mech from a named schematic right away, skipping the natural spawn's chance, size class, light,
     * biome and spacing checks (for /autopilot spawn). With no position it lands on the ground a little in front of
     * {@code from}, looking along {@code yaw}. {@code behavior} below 0 keeps the one in the file name. Returns an
     * error to show, or null once spawned.
     */
    @org.jetbrains.annotations.Nullable
    public static String spawnNamed(ServerLevel level, String name, @org.jetbrains.annotations.Nullable BlockPos at,
                                    Vec3 from, float yaw, @org.jetbrains.annotations.Nullable String behavior)
            throws IOException {
        Path file = null;
        for (Path f : listSchematics()) {
            String n = f.getFileName().toString();
            if (n.equalsIgnoreCase(name) || n.equalsIgnoreCase(name + ".nbt")) {
                file = f;
            }
        }
        dev.letitwalkautopilot.data.DataMechs.DataMech dataMech =
                file == null ? dev.letitwalkautopilot.data.DataMechs.find(name) : null;
        if (file == null && dataMech == null) {
            return "No schematic named " + name + " in config/letitwalk_autopilot/schematics or a datapack";
        }
        String fileName = file != null ? file.getFileName().toString() : dataMech.entry().file;
        // Its settings from the spawn list (or datapack), else from an old-style name, else an aggressive class 1 mech.
        MechList.Entry entry = file != null ? MechList.find(fileName) : dataMech.entry();
        MechProfile profile = entry != null ? entry.profile()
                : MechProfile.parse(fileName).orElse(new MechProfile(fileName, "aggressive", false, name, 1));
        if (behavior != null) {
            profile = new MechProfile(profile.fileName(), behavior, profile.hover(), profile.body(), profile.sizeClass());
        }
        CompoundTag tag = file != null ? NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap())
                : dataMech.schematic().copy();
        boolean blueprint = isBlueprint(tag);
        if (blueprint && !MechBlueprints.available()) {
            return fileName + " is a Sable Photomancy blueprint, but Sable Photomancy is not installed";
        }
        StructureTemplate template = null;
        Vec3i size;
        if (blueprint) {
            size = MechBlueprints.size(tag);
        } else {
            template = new StructureTemplate();
            template.load(level.holderLookup(Registries.BLOCK), tag);
            size = template.getSize();
        }
        if (size.getX() <= 0 || size.getY() <= 0 || size.getZ() <= 0) {
            return fileName + " is empty";
        }
        BlockPos centre;
        if (at != null) {
            centre = at;
        } else {
            // In front of the player, far enough that the mech does not land on them.
            double ahead = Math.max(size.getX(), size.getZ()) / 2.0 + 6;
            double rad = Math.toRadians(yaw);
            int x = (int) Math.floor(from.x - Math.sin(rad) * ahead);
            int z = (int) Math.floor(from.z + Math.cos(rad) * ahead);
            centre = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 2, z);
        }
        if (blueprint) {
            return MechBlueprints.spawn(level, tag, centre.getX() + 0.5, centre.getY(), centre.getZ() + 0.5, profile,
                    MechWorldData.get(level.getServer()));
        }
        BlockPos origin = new BlockPos(centre.getX() - size.getX() / 2, centre.getY(), centre.getZ() - size.getZ() / 2);
        spawnSublevel(level, template, origin, size, profile, MechWorldData.get(level.getServer()));
        return null;
    }

    private static List<Path> listSchematics() {
        Path dir = schematicFolder();
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(f -> f.getFileName().toString().endsWith(".nbt")).toList();
        } catch (IOException e) {
            LetItWalkAutopilot.LOGGER.warn("Could not list mech schematics", e);
            return List.of();
        }
    }
}
