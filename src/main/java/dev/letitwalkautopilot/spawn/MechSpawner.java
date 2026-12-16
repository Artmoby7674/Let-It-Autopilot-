package dev.letitwalkautopilot.spawn;

import dev.letitwalk.content.WalkerCoreBlock;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.config.AutopilotConfig;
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
    private static final String SCHEMATIC_README = """
            # Mech schematics

            Put Create schematic files (.nbt) in this folder. Natural spawns pick one at random.

            ## File name

            `<behavior>_<feet>_<body>_<size>.nbt`, for example `aggressive_hover_spider_2.nbt`.

            - behavior: passive, aggressive, cautious, skittish or guardian
            - feet: optional `hover` (jet feet, so the mech can hover in combat)
            - body: any word describing the body, such as spider, biped or atat
            - size: size class 1 to 8. Higher classes are rarer and need more space.
              New worlds start with class 1. Defeating wild mechs (anyone, world-wide) unlocks bigger classes;
              class 8 needs the most defeats. See config/letitwalk_autopilot-common.toml.

            ## Defeats and safe areas

            - A wild mech is defeated when its autopilot block is broken, its Walker Core is wrecked or
              disassembled, or a player takes it over (autopilot screen or Walker Plan).
            - The area around a defeat never gets ambushes again, and no mech spawns near a living wild mech.

            ## Requirements

            - The schematic must contain a Walker Core and an autopilot block.
            - It spawns in the air above a chunk with a 2-block clear margin all around.
            - Mechs spawn already assembled, so they do not need a right-click.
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
            Path readme = dir.resolve("README.md");
            if (!Files.exists(readme)) {
                Files.writeString(readme, SCHEMATIC_README);
            }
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
        for (BlockPos p : BlockPos.betweenClosed(BlockPos.ZERO,
                new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1))) {
            if (accessor.getBlockState(p).getBlock() instanceof WalkerCoreBlock) {
                core = p.immutable();
            } else if (accessor.getBlockEntity(p) instanceof AutopilotBlockEntity be) {
                be.applyConfig(AutopilotBlockEntity.MODE_WANDER, profile.behavior());
                long id = level.random.nextLong();
                be.markWild(id, profile.sizeClass());
                world.seen(id, level.dimension().location().toString(), origin.getX() + size.getX() / 2.0,
                        origin.getZ() + size.getZ() / 2.0, profile.sizeClass(), level.getGameTime());
            }
        }
        if (core != null) {
            WalkerAssembler.assemble(level, plot.getCenterBlock().offset(core));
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
