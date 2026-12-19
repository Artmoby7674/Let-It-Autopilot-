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

            Wild mechs spawn from Create schematics in `config/letitwalk_autopilot/schematics/`. You can add your own.

            ## Adding a mech

            1. Build the mech with a Walker Core, but do NOT assemble it (do not right-click the core yet).
            2. Save it with Create's Schematic and Quill. The file goes to the game's `schematics` folder.
            3. Copy the `.nbt` file into `config/letitwalk_autopilot/schematics/`.
            4. Rename it following the naming rules below. Files with a wrong name are ignored.

            An autopilot block is optional: if the schematic has none, one is added next to the Walker Core.

            ## Naming rules

            ```
            <behavior>_<feet>_<body>_<size>.nbt
            ```

            Parts are separated by underscores, in lower or upper case.

            | Part     | Required | Values |
            |----------|----------|--------|
            | behavior | yes      | `passive`, `aggressive`, `cautious`, `skittish` or `guardian` |
            | feet     | no       | `hover` if the mech has Jet Feet (only a label: jet feet are detected on their own) |
            | body     | yes      | Any word or words, e.g. `spider`, `biped`, `big_crawler` |
            | size     | yes      | Size class, a number from 1 to 8 |

            Examples:

            - `passive_spider_1.nbt`: a small, harmless spider.
            - `aggressive_hover_biped_4.nbt`: a hunting biped with jet feet.
            - `guardian_artcorp_crawler_6.nbt`: a large crawler guarding its spawn point (the body is `artcorp_crawler`).

            ## Behaviors

            - **passive**: wanders around. Runs away when shot.
            - **aggressive**: hunts players who come within 48 blocks and gives up if they get far enough away.
              Shooting it makes it go after the shooter.
            - **cautious**: wanders, keeping more distance from what it approaches. Runs away when shot.
            - **skittish**: runs away from players who come close, and when shot.
            - **guardian**: stays near where it spawned and walks back if it strays. Runs away when shot.

            ## Size classes

            The size class is how big and dangerous you consider the mech. Pick it yourself, from 1 (small) to 8 (huge).

            - A new world only spawns class 1 mechs.
            - Every 2 wild mechs defeated in the world (by anyone) unlocks the next class, up to 7.
            - Class 8 needs 20 defeats.
            - An aggressive mech giving up a chase counts against progress, so sizes can go back down.
            - Among the unlocked classes, bigger ones spawn less often.

            These numbers can be changed in `config/letitwalk_autopilot-common.toml`, under `[spawn]`.

            ## Defeating a mech

            A wild mech counts as defeated when its autopilot is broken, its Walker Core is wrecked or disassembled, or
            a player takes it over (autopilot screen or Walker Plan). No new mechs spawn near where it fell.
            """;
    private static final String SCHEMATIC_README = """
            Put mech schematics (.nbt) here. See ../guide.md for how to make them and how to name them.
            """;

    private static final int ATTEMPT_INTERVAL_TICKS = 20;
    private static final int MAX_PENDING = 8;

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
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        PendingSpawn next = pending.poll();
        if (next == null) {
            return;
        }
        cooldown = ATTEMPT_INTERVAL_TICKS;
        MinecraftServer server = event.getServer();
        ServerLevel level = server.getLevel(next.dimension());
        if (level != null) {
            try {
                attempt(server, level, next.chunk());
            } catch (IOException e) {
                LetItWalkAutopilot.LOGGER.warn("Could not read a mech schematic", e);
            }
        }
    }

    private void attempt(MinecraftServer server, ServerLevel level, ChunkPos chunkPos) throws IOException {
        if (!level.hasChunk(chunkPos.x, chunkPos.z)) {
            return;
        }
        List<ServerPlayer> near = new ArrayList<>();
        Vec3 centre = Vec3.atCenterOf(chunkPos.getWorldPosition().offset(8, 64, 8));
        double radius = AutopilotConfig.PLAYER_SEARCH_RADIUS.get();
        for (ServerPlayer p : level.players()) {
            if (p.position().distanceTo(centre) <= radius) {
                near.add(p);
            }
        }
        if (near.isEmpty()) {
            return;
        }

        MechWorldData world = MechWorldData.get(server);
        String dim = level.dimension().location().toString();
        double cx = chunkPos.getMiddleBlockX();
        double cz = chunkPos.getMiddleBlockZ();
        if (world.isCleared(dim, cx, cz) || world.hasLiveMechNear(dim, cx, cz, level.getGameTime())) {
            return;   // a defeated mech made this area safe, or a wild mech already lives here
        }
        List<Choice> options = candidates(world);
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
        var biome = level.getBiome(spawnPos);
        if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER)) {
            return;
        }

        CompoundTag tag = NbtIo.readCompressed(choice.file(), NbtAccounter.unlimitedHeap());
        StructureTemplate template = new StructureTemplate();
        template.load(level.holderLookup(Registries.BLOCK), tag);
        Vec3i size = template.getSize();
        BlockPos origin = new BlockPos(x - size.getX() / 2, y, z - size.getZ() / 2);

        if (!hasGapAround(level, origin, size)) {
            return;
        }

        spawnSublevel(level, template, origin, size, choice.profile(), world);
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
            be.applyConfig(AutopilotBlockEntity.MODE_WANDER, profile.behavior(), false);
            long id = level.random.nextLong();
            be.markWild(id, profile.sizeClass());
            world.seen(id, level.dimension().location().toString(), origin.getX() + size.getX() / 2.0,
                    origin.getZ() + size.getZ() / 2.0, profile.sizeClass(), level.getGameTime());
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

    private record Choice(Path file, MechProfile profile, double weight) {
    }

    /** Schematics small enough for the world's progress so far (shared by all players). */
    private static List<Choice> candidates(MechWorldData world) {
        List<Choice> out = new ArrayList<>();
        int maxClass = world.maxSizeClass();
        for (Path file : listSchematics()) {
            Optional<MechProfile> profile = MechProfile.parse(file.getFileName().toString());
            if (profile.isEmpty()) {
                continue;
            }
            MechProfile p = profile.get();
            if (p.sizeClass() > maxClass) {
                continue;
            }
            // Bigger mechs are rarer.
            out.add(new Choice(file, p, 1.0 / p.sizeClass()));
        }
        return out;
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
